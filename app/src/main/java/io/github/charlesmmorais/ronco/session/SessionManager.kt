package io.github.charlesmmorais.ronco.session

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import io.github.charlesmmorais.ronco.bt.BluetoothSppTransport
import io.github.charlesmmorais.ronco.data.*
import io.github.charlesmmorais.ronco.obd.*
import io.github.charlesmmorais.ronco.service.ObdService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.Locale

sealed interface ConnState {
    data object Disconnected : ConnState
    data class Connecting(val step: String) : ConnState
    data class Connected(val info: VehicleInfo, val simulated: Boolean) : ConnState
    data class Failed(val message: String) : ConnState
}

data class TripSnapshot(val startedAt: Long, val distanceKm: Double, val fuelLiters: Double, val kmPerLiter: Double?, val avgSpeed: Double)

data class DiagnosticSnapshot(
    val dtcs: List<Dtc> = emptyList(),
    val freezeFrame: FreezeFrame? = null,
    val monitors: MonitorStatus? = null,
    val readAt: Long? = null,
)

/**
 * Dono da conexão com o carro (um por app). Mantém o laço de leitura, as viagens, a linha de base,
 * os alertas e oferece operações sob demanda para as telas e para a IA.
 */
class SessionManager(
    private val context: Context,
    private val settings: Settings,
    private val db: RoncoDb,
    private val dtcDb: DtcDatabase,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var transport: ObdTransport? = null
    var client: ObdClient? = null; private set
    private var loopJob: Job? = null
    /** Fábrica do simulador (os testes de tela trocam por um com relógio fixo). */
    var simulatorFactory: () -> ObdTransport = { SimulatedElm() }

    private val _state = MutableStateFlow<ConnState>(ConnState.Disconnected)
    val state: StateFlow<ConnState> = _state.asStateFlow()
    private val _live = MutableStateFlow<Map<String, Reading>>(emptyMap())
    val live: StateFlow<Map<String, Reading>> = _live.asStateFlow()
    private val _insights = MutableStateFlow<List<Insight>>(emptyList())
    val insights: StateFlow<List<Insight>> = _insights.asStateFlow()
    private val _trip = MutableStateFlow<TripSnapshot?>(null)
    val trip: StateFlow<TripSnapshot?> = _trip.asStateFlow()
    private val _diag = MutableStateFlow(DiagnosticSnapshot())
    val diagnostics: StateFlow<DiagnosticSnapshot> = _diag.asStateFlow()

    val profile: VehicleProfile get() = VehicleProfiles.byId(settings.current.profileId)
    val dtcDatabase get() = dtcDb
    val isConnected get() = _state.value is ConnState.Connected

    private var engine = InsightEngine()
    private var milOn = false
    private var tts: TextToSpeech? = null
    private val spokenAt = mutableMapOf<String, Long>()

    // ---------- conexão ----------

    @SuppressLint("MissingPermission")
    fun connect() {
        if (_state.value is ConnState.Connecting || isConnected) return
        val prefs = settings.current
        scope.launch {
            try {
                _state.value = ConnState.Connecting("Abrindo conexão")
                val t: ObdTransport = if (prefs.simulator) simulatorFactory() else {
                    val address = prefs.adapterAddress ?: throw IllegalStateException("Escolha o adaptador em Ajustes")
                    val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                        ?: throw IllegalStateException("Este aparelho não tem Bluetooth")
                    if (!adapter.isEnabled) throw IllegalStateException("Ligue o Bluetooth")
                    _state.value = ConnState.Connecting("Conectando a ${prefs.adapterName ?: address}")
                    BluetoothSppTransport.connect(adapter, address)
                }
                transport = t
                val c = ObdClient(Elm327(t))
                val info = c.connect(profile) { _state.value = ConnState.Connecting(it) }
                // Sugere o perfil pelo VIN se o usuário ainda estiver no genérico
                if (profile.id == GenericProfile.id) {
                    val s = VehicleProfiles.suggest(info.vin)
                    if (s.id != GenericProfile.id) settings.update { it.copy(profileId = s.id) }
                }
                client = c
                engine = InsightEngine(loadBaseline())
                _state.value = ConnState.Connected(info, prefs.simulator)
                if (!prefs.simulator) startService()
                loopJob = scope.launch { pollLoop(c, info) }
                launch { runCatching { refreshDiagnostics() } }
            } catch (e: Exception) {
                cleanup()
                _state.value = ConnState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun disconnect() {
        scope.launch {
            loopJob?.cancelAndJoin()
            finishTrip()
            cleanup()
            _state.value = ConnState.Disconnected
        }
    }

    private suspend fun cleanup() {
        transport?.close(); transport = null; client = null
        _live.value = emptyMap(); _insights.value = emptyList()
        saveBaseline()
        context.stopService(Intent(context, ObdService::class.java))
    }

    private fun startService() {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, ObdService::class.java)) }
    }

    // ---------- laço de leitura ----------

    private var tripAcc: TripAccumulator? = null
    private var engineOffSince: Long? = null

    private suspend fun pollLoop(c: ObdClient, info: VehicleInfo) {
        val defs = Pids.all.filter { it.pid in info.supportedPids }
        val fast = defs.filter { it.key in Pids.fastKeys }
        val slow = defs.filterNot { it.key in Pids.fastKeys }
        var slowIdx = 0
        var lastBattery = 0L; var lastExtended = 0L; var lastMonitors = 0L; var lastBaselineSave = System.currentTimeMillis()
        val values = mutableMapOf<String, Reading>()
        try {
            while (currentCoroutineContext().isActive) {
                val now = System.currentTimeMillis()
                val batch = fast + List(minOf(3, slow.size)) { slow[(slowIdx + it) % slow.size] }
                slowIdx += 3
                c.readPids(batch).forEach { values[it.key] = it }
                if (now - lastBattery > 10_000) {
                    c.batteryVoltage()?.let { values["battery"] = Reading("battery", "Bateria", it, "V", now) }
                    lastBattery = now
                }
                if (now - lastExtended > 5_000) {
                    val extra = profile.extendedPids + db.customPids().list().mapNotNull { it.toExtendedOrNull() }
                    for (p in extra) runCatching { c.readExtended(p) }.getOrNull()?.let { values[it.key] = it }
                    lastExtended = now
                }
                if (now - lastMonitors > 30_000) {
                    c.readMonitors()?.let { milOn = it.milOn }
                    lastMonitors = now
                }
                val v = values.mapValues { it.value.value }
                derived(v, now)?.let { (lph, kml) ->
                    values["fuel_lph"] = Reading("fuel_lph", "Consumo", lph, "L/h", now)
                    if (kml != null) values["kml"] = Reading("kml", "Consumo instantâneo", kml, "km/L", now) else values.remove("kml")
                }
                _live.value = values.toMap()
                val vv = values.mapValues { it.value.value }
                updateTrip(vv, now)
                engine.learn(vv)
                val ins = engine.evaluate(vv, milOn, vv["run_time"])
                _insights.value = ins
                speak(ins)
                if (now - lastBaselineSave > 60_000) { saveBaseline(); lastBaselineSave = now }
                if (transport is SimulatedElm) delay(250)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            finishTrip()
            cleanup()
            _state.value = ConnState.Failed("Conexão perdida: ${e.message}")
        }
    }

    private fun derived(v: Map<String, Double>, now: Long): Pair<Double, Double?>? {
        val p = profile
        val lph = FuelCalculator.litersPerHour(v, FuelMix(settings.current.ethanolShare), p.displacementLiters, p.volumetricEfficiency) ?: return null
        return lph to FuelCalculator.kmPerLiter(v["speed"] ?: 0.0, lph)
    }

    private suspend fun updateTrip(v: Map<String, Double>, now: Long) {
        val rpm = v["rpm"] ?: return
        if (rpm > 0) {
            engineOffSince = null
            val t = tripAcc ?: TripAccumulator(now).also { tripAcc = it }
            t.update(now, v["speed"], v["fuel_lph"], v["coolant_temp"])
            _trip.value = TripSnapshot(t.startedAt, t.distanceKm, t.fuelLiters, t.kmPerLiter, t.averageSpeed)
        } else {
            val since = engineOffSince ?: now.also { engineOffSince = it }
            if (now - since > 20_000) finishTrip()
        }
    }

    private suspend fun finishTrip() {
        val t = tripAcc ?: return
        tripAcc = null; _trip.value = null
        val end = System.currentTimeMillis()
        if (t.distanceKm < 0.1 && end - t.startedAt < 60_000) return
        db.trips().insert(
            TripEntity(
                startedAt = t.startedAt, endedAt = end, distanceKm = t.distanceKm, fuelLiters = t.fuelLiters,
                kmPerLiter = t.kmPerLiter, avgSpeed = t.averageSpeed, maxSpeed = t.maxSpeed, idleSeconds = t.idleSeconds,
                maxCoolant = t.maxCoolant, ethanolShare = settings.current.ethanolShare, simulated = settings.current.simulator,
            )
        )
    }

    // ---------- linha de base ----------

    private suspend fun loadBaseline(): Map<String, BaselineStat> =
        db.baselines().forProfile(baselineProfileId()).associate { it.key to BaselineStat(it.key, it.n, it.mean, it.m2) }

    private suspend fun saveBaseline() {
        val snap = engine.baselineSnapshot
        if (snap.isEmpty()) return
        db.baselines().upsert(snap.values.map { BaselineEntity(baselineProfileId(), it.key, it.n, it.mean, it.m2) })
    }

    /** O simulador aprende numa linha de base separada para não contaminar a do carro. */
    private fun baselineProfileId() = if (settings.current.simulator) "simulador" else profile.id

    suspend fun resetBaseline() {
        db.baselines().reset(baselineProfileId()); engine = InsightEngine()
    }

    // ---------- alertas por voz ----------

    private fun speak(list: List<Insight>) {
        if (!settings.current.voiceAlerts) return
        val now = System.currentTimeMillis()
        val target = list.firstOrNull { it.severity >= Severity.WARNING && now - (spokenAt[it.id] ?: 0) > 10 * 60_000 } ?: return
        spokenAt[target.id] = now
        val engine = tts ?: TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) tts?.language = Locale("pt", "BR")
        }.also { tts = it }
        engine.speak(target.title, TextToSpeech.QUEUE_ADD, null, target.id)
    }

    // ---------- operações sob demanda ----------

    private fun requireClient() = client ?: throw IllegalStateException("Conecte ao carro primeiro")

    suspend fun refreshDiagnostics(): DiagnosticSnapshot {
        val c = requireClient()
        val dtcs = c.readDtcs()
        val mon = c.readMonitors()
        val ff = if (dtcs.any { it.kind == DtcKind.STORED }) c.readFreezeFrame() else null
        mon?.let { milOn = it.milOn }
        recordDtcs(dtcs)
        return DiagnosticSnapshot(dtcs, ff, mon, System.currentTimeMillis()).also { _diag.value = it }
    }

    private suspend fun recordDtcs(list: List<Dtc>) {
        val now = System.currentTimeMillis()
        for (d in list) {
            val open = db.dtcEvents().open(d.code, d.kind.name)
            if (open == null) db.dtcEvents().insert(DtcEventEntity(code = d.code, kind = d.kind.name, firstSeen = now, lastSeen = now))
            else db.dtcEvents().update(open.copy(lastSeen = now))
        }
    }

    suspend fun clearDtcs(): Boolean {
        val ok = requireClient().clearDtcs()
        if (ok) {
            db.dtcEvents().clearAll(System.currentTimeMillis())
            milOn = false
            refreshDiagnostics()
        }
        return ok
    }

    suspend fun readRaw(header: String?, command: String): IntArray? = requireClient().readRaw(header, command)

    fun adapterLog(): List<String> = client?.elm?.log?.toList() ?: emptyList()

    fun describe(d: Dtc): DtcInfo = dtcDb.lookup(d, profile)
}

private fun CustomPidEntity.toExtendedOrNull(): ExtendedPid? = runCatching {
    ExtendedPid("custom_$id", name, unit, header?.ifBlank { null }, command, formula, min, max, experimental = true)
}.getOrNull()

fun CustomPidEntity.toExtended(): ExtendedPid =
    ExtendedPid("custom_$id", name, unit, header?.ifBlank { null }, command, formula, min, max, experimental = true)
