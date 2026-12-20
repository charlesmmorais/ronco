package io.github.charlesmmorais.ronco.ui.screens

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.charlesmmorais.ronco.RoncoApp
import io.github.charlesmmorais.ronco.bt.BluetoothSppTransport
import io.github.charlesmmorais.ronco.obd.VehicleProfiles
import io.github.charlesmmorais.ronco.ui.SectionTitle
import kotlinx.coroutines.launch

@SuppressLint("MissingPermission")
@Composable
fun SettingsScreen(app: RoncoApp, requestBt: (() -> Unit) -> Unit, onLab: () -> Unit, onLog: () -> Unit) {
    val prefs by app.settings.prefs.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var apiKey by remember { mutableStateOf("") }
    var keySaved by remember { mutableStateOf(app.mechanic.hasApiKey) }
    var model by remember { mutableStateOf(prefs.model) }
    var confirmReset by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Ajustes", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

        SectionTitle("Adaptador")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Modo simulador"); Text("Dados de um Yaris fictício, para testar sem o carro", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(prefs.simulator, { v -> app.settings.update { it.copy(simulator = v) } })
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {
            requestBt {
                val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                devices = BluetoothSppTransport.bondedDevices(adapter).map { (it.name ?: "Sem nome") to it.address }
            }
        }, modifier = Modifier.fillMaxWidth(), enabled = !prefs.simulator) {
            Icon(Icons.Filled.Bluetooth, null); Spacer(Modifier.width(6.dp))
            Text(prefs.adapterName?.let { "Adaptador: $it" } ?: "Escolher adaptador pareado")
        }

        SectionTitle("Carro")
        VehicleProfiles.all.forEach { p ->
            Row(Modifier.fillMaxWidth().clickable { app.settings.update { it.copy(profileId = p.id) } }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                RadioButton(prefs.profileId == p.id, { app.settings.update { it.copy(profileId = p.id) } })
                Text(p.displayName)
            }
        }
        Text("Outros carros entram como novos perfis nas próximas versões. O perfil genérico já funciona com qualquer carro OBD2.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        SectionTitle("Direção")
        ToggleRow("Alertas por voz", "Fala os alertas importantes (superaquecimento, bateria…)", prefs.voiceAlerts) { v -> app.settings.update { it.copy(voiceAlerts = v) } }
        ToggleRow("Modo direção", "Tela simplificada com o carro em movimento", prefs.drivingMode) { v -> app.settings.update { it.copy(drivingMode = v) } }

        SectionTitle("Mecânico IA (Claude)")
        Text(if (keySaved) "Chave da API cadastrada (guardada cifrada no aparelho)." else "Sem chave: o mecânico funciona no modo offline, só com a base local de códigos.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(apiKey, { apiKey = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Chave da API da Anthropic") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(), placeholder = { Text("sk-ant-…") })
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { app.secrets.apiKey = apiKey; apiKey = ""; keySaved = app.mechanic.hasApiKey }, enabled = apiKey.isNotBlank()) { Text("Salvar chave") }
            if (keySaved) OutlinedButton(onClick = { app.secrets.apiKey = null; keySaved = false }) { Text("Remover") }
        }
        OutlinedTextField(model, { model = it; app.settings.update { p -> p.copy(model = it.trim()) } }, Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text("Modelo") }, singleLine = true)

        SectionTitle("Avançado")
        NavRow(Icons.Filled.Science, "Laboratório de PIDs", "PIDs personalizados e testes de leitura", onLab)
        NavRow(Icons.Filled.Terminal, "Log do adaptador", "Últimos comandos trocados com o ELM327", onLog)
        NavRow(Icons.Filled.RestartAlt, "Zerar o aprendizado", "Esquece o “normal” aprendido deste carro") { confirmReset = true }

        Spacer(Modifier.height(24.dp))
        Text("Ronco 0.1.0 · somente leitura: o app nunca altera a programação do carro. A única escrita é apagar códigos, com sua confirmação.",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    devices?.let { list ->
        AlertDialog(
            onDismissRequest = { devices = null },
            title = { Text("Adaptadores pareados") },
            text = {
                if (list.isEmpty()) Text("Nenhum aparelho pareado. Pareie o ELM327 nas configurações de Bluetooth do Android (PIN 1234 ou 0000) e volte aqui.")
                else Column {
                    list.forEach { (name, addr) ->
                        Column(Modifier.fillMaxWidth().clickable {
                            app.settings.update { it.copy(adapterAddress = addr, adapterName = name) }; devices = null
                        }.padding(vertical = 10.dp)) {
                            Text(name, fontWeight = FontWeight.Medium)
                            Text(addr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { devices = null }) { Text("Fechar") } },
        )
    }
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text("Zerar o aprendizado?") },
        text = { Text("O app volta a aprender do zero o comportamento normal deste carro em marcha lenta. Use depois de um conserto que mudou o funcionamento do motor.") },
        confirmButton = { TextButton(onClick = { confirmReset = false; scope.launch { app.session.resetBaseline() } }) { Text("Zerar") } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun ToggleRow(title: String, subtitle: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange)
    }
}

@Composable
private fun NavRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Filled.ChevronRight, null)
    }
}

@Composable
fun LogScreen(app: RoncoApp, onBack: () -> Unit) {
    val lines = remember { app.session.adapterLog().reversed() }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
            Text("Log do adaptador", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (lines.isEmpty()) Text("Sem comandos ainda. Conecte ao carro.")
            lines.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.padding(vertical = 3.dp)) }
        }
    }
}
