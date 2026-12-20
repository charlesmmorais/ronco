package io.github.charlesmmorais.ronco.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.charlesmmorais.ronco.RoncoApp
import io.github.charlesmmorais.ronco.obd.DtcKind
import io.github.charlesmmorais.ronco.obd.Reading
import io.github.charlesmmorais.ronco.session.ConnState
import io.github.charlesmmorais.ronco.ui.*
import io.github.charlesmmorais.ronco.ui.theme.*

@Composable
fun DashboardScreen(app: RoncoApp, onConnect: () -> Unit, onOpenDiagnostics: () -> Unit) {
    val s = app.session
    val state by s.state.collectAsStateWithLifecycle()
    val live by s.live.collectAsStateWithLifecycle()
    val insights by s.insights.collectAsStateWithLifecycle()
    val trip by s.trip.collectAsStateWithLifecycle()
    val diag by s.diagnostics.collectAsStateWithLifecycle()
    val prefs by app.settings.prefs.collectAsStateWithLifecycle()
    fun v(k: String) = live[k]?.value

    val driving = prefs.drivingMode && (v("speed") ?: 0.0) > 5
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        ConnectionBar(state, onConnect, s::disconnect)
        if (state !is ConnState.Connected) { Onboarding(prefs.simulator, prefs.adapterName); return@Column }

        if (driving) { DrivingView(live, insights.firstOrNull()); return@Column }

        Spacer(Modifier.height(12.dp))
        val codes = diag.dtcs.map { it.code }.distinct()
        val stored = diag.dtcs.filter { it.kind == DtcKind.STORED }.map { it.code }.distinct().size
        if (diag.dtcs.isNotEmpty()) {
            Card(
                Modifier.fillMaxWidth().clickable(onClick = onOpenDiagnostics),
                colors = CardDefaults.cardColors(containerColor = Atencao.copy(alpha = 0.14f))
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CarCrash, null, tint = Atencao)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${codes.size} código(s) de falha" + if (stored > 0) " · $stored confirmado(s)" else "", fontWeight = FontWeight.SemiBold)
                        Text(codes.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Filled.ChevronRight, null)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        insights.forEach { InsightCard(it, Modifier.padding(bottom = 8.dp)) }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GaugeTile("Rotação", v("rpm"), "rpm", 0.0, 7000.0, Modifier.weight(1f), warnAbove = 6200.0)
            GaugeTile("Velocidade", v("speed"), "km/h", 0.0, 180.0, Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GaugeTile("Temp. do motor", v("coolant_temp"), "°C", 40.0, 130.0, Modifier.weight(1f), warnAbove = 105.0)
            GaugeTile("Bateria", v("battery") ?: v("module_voltage"), "V", 10.0, 16.0, Modifier.weight(1f), decimals = 1, warnBelow = 12.0)
        }
        SectionTitle("Consumo")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Agora", v("kml")?.let { "%.1f".format(it) } ?: (v("fuel_lph")?.let { "%.1f".format(it) } ?: "—"),
                if (v("kml") != null) "km/L" else "L/h", Modifier.weight(1f))
            StatTile("Viagem", trip?.kmPerLiter?.let { "%.1f".format(it) } ?: "—", "km/L", Modifier.weight(1f))
            StatTile("Distância", trip?.let { "%.1f".format(it.distanceKm) } ?: "0", "km", Modifier.weight(1f))
        }
        SectionTitle("Motor")
        val rows = listOf("engine_load", "throttle", "stft_b1", "ltft_b1", "maf", "map", "intake_temp", "timing_advance",
            "lambda_b1s1", "o2_b1s2_v", "fuel_level", "toyota_cvt_temp", "oil_temp", "ambient_temp")
            .mapNotNull { live[it] } + live.values.filter { it.key.startsWith("custom_") }
        rows.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                pair.forEach { r -> StatTile(r.name, fmt(r), r.unit, Modifier.weight(1f), color = trimColor(r)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Text("${live.size} leituras · perfil ${s.profile.displayName}", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

private fun fmt(r: Reading) = when {
    r.unit in setOf("V", "λ", "φ", "g/s") -> "%.2f".format(r.value)
    r.key.contains("ft_") -> "%+.1f".format(r.value)
    else -> "%.0f".format(r.value)
}

private fun trimColor(r: Reading) = if (r.key.contains("ft_b1") && kotlin.math.abs(r.value) > 10) Atencao else null

@Composable
private fun DrivingView(live: Map<String, Reading>, alert: io.github.charlesmmorais.ronco.obd.Insight?) {
    Spacer(Modifier.height(16.dp))
    alert?.let { InsightCard(it) }
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("%.0f".format(live["speed"]?.value ?: 0.0), fontSize = 120.sp, fontWeight = FontWeight.Bold)
        Text("km/h", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Big("${"%.0f".format(live["coolant_temp"]?.value ?: 0.0)}°", "motor")
            Big(live["kml"]?.let { "%.1f".format(it.value) } ?: "—", "km/L")
            Big("%.0f".format(live["rpm"]?.value ?: 0.0), "rpm")
        }
        Spacer(Modifier.height(24.dp))
        Text("Modo direção: toque nada, os alertas são falados.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Big(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 40.sp, fontWeight = FontWeight.SemiBold)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ColumnScope.Onboarding(simulator: Boolean, adapter: String?) {
    Spacer(Modifier.height(24.dp))
    Icon(Icons.Filled.Speed, null, Modifier.size(56.dp).align(Alignment.CenterHorizontally), tint = Laranja)
    Text("Seu mecânico de bolso", Modifier.fillMaxWidth().padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    Spacer(Modifier.height(20.dp))
    val steps = if (simulator) listOf(
        "Modo simulador ligado: os dados são de um Yaris fictício.",
        "Toque em Conectar para ver o painel, os códigos e o mecânico funcionando.",
        "Desligue o simulador em Ajustes quando estiver no carro."
    ) else listOf(
        "Encaixe o adaptador ELM327 na tomada OBD2 (embaixo do painel, à esquerda do volante).",
        "Ligue a ignição (ou o motor). Parear o adaptador nas configurações de Bluetooth do Android, PIN 1234 ou 0000.",
        if (adapter == null) "Em Ajustes, escolha o adaptador pareado." else "Adaptador escolhido: $adapter.",
        "Toque em Conectar."
    )
    steps.forEachIndexed { i, t ->
        Row(Modifier.padding(vertical = 6.dp)) {
            Text("${i + 1}", Modifier.width(28.dp), color = Laranja, fontWeight = FontWeight.Bold)
            Text(t)
        }
    }
}
