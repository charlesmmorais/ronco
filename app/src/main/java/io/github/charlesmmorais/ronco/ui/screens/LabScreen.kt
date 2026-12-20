package io.github.charlesmmorais.ronco.ui.screens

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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.charlesmmorais.ronco.RoncoApp
import io.github.charlesmmorais.ronco.data.CustomPidEntity
import io.github.charlesmmorais.ronco.obd.ExtendedPid
import io.github.charlesmmorais.ronco.obd.Formula
import io.github.charlesmmorais.ronco.ui.SectionTitle
import io.github.charlesmmorais.ronco.ui.theme.*
import kotlinx.coroutines.launch

/** PIDs personalizados no estilo Torque — é por aqui que o app aprende carros novos. */
@Composable
fun LabScreen(app: RoncoApp, onBack: () -> Unit) {
    val custom by app.db.customPids().all().collectAsStateWithLifecycle(emptyList())
    val live by app.session.live.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("") }
    var header by remember { mutableStateOf("7E1") }
    var command by remember { mutableStateOf("2182") }
    var formula by remember { mutableStateOf("A-40") }
    var result by remember { mutableStateOf<String?>(null) }

    fun build(): ExtendedPid = ExtendedPid("teste", name.ifBlank { "Teste" }, unit, header.trim().ifBlank { null }, command.trim().uppercase(), formula.trim())

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
            Text("Laboratório de PIDs", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        Text("Leia valores fora do padrão OBD2 (modos 21/22 do fabricante). Só serviços de leitura são aceitos: 01, 02, 09, 21 e 22. " +
            "Na fórmula, A é o primeiro byte de dados depois do eco do pedido.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        SectionTitle("Do perfil do carro")
        app.session.profile.extendedPids.forEach { p ->
            Card(Modifier.fillMaxWidth().padding(bottom = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(12.dp)) {
                    Row { Text(p.name, Modifier.weight(1f), fontWeight = FontWeight.Medium); Text(live[p.key]?.let { "%.1f %s".format(it.value, p.unit) } ?: "—") }
                    Text("${p.header ?: "7DF"} · ${p.command} · ${p.formula}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                    if (p.note.isNotBlank()) Text(p.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        SectionTitle("Seus PIDs")
        if (custom.isEmpty()) Text("Nenhum ainda.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        custom.forEach { c ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontWeight = FontWeight.Medium)
                    Text("${c.header ?: "7DF"} · ${c.command} · ${c.formula}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
                Text(live["custom_${c.id}"]?.let { "%.1f %s".format(it.value, c.unit) } ?: "—")
                IconButton(onClick = { scope.launch { app.db.customPids().delete(c) } }) { Icon(Icons.Filled.Delete, "Apagar") }
            }
        }

        SectionTitle("Novo PID")
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nome") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(header, { header = it }, Modifier.weight(1f), label = { Text("Cabeçalho") }, singleLine = true)
            OutlinedTextField(command, { command = it }, Modifier.weight(1f), label = { Text("Pedido (hex)") }, singleLine = true)
            OutlinedTextField(unit, { unit = it }, Modifier.weight(0.8f), label = { Text("Unid.") }, singleLine = true)
        }
        OutlinedTextField(formula, { formula = it }, Modifier.fillMaxWidth(), label = { Text("Fórmula") }, singleLine = true,
            supportingText = { Text("Ex.: A-40 · ((A*256)+B)/4 · (A&0x7F)") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                scope.launch {
                    result = try {
                        val p = build()
                        val raw = app.session.readRaw(p.header, p.command)
                        if (raw == null) "Sem resposta (NO DATA)."
                        else "Bytes: " + raw.joinToString(" ") { "%02X".format(it) } + "\nResultado: " + "%.2f".format(Formula(p.formula).evaluate(raw)) + " " + p.unit
                    } catch (e: Exception) { "Erro: ${e.message}" }
                }
            }, enabled = app.session.isConnected) { Icon(Icons.Filled.PlayArrow, null); Text("Testar") }
            Button(onClick = {
                result = try {
                    val p = build()
                    scope.launch { app.db.customPids().upsert(CustomPidEntity(key = "", name = p.name, unit = p.unit, header = p.header, command = p.command, formula = p.formula, min = 0.0, max = 255.0)) }
                    name = ""; "Salvo. Ele aparece no painel em até 5 s."
                } catch (e: Exception) { "Erro: ${e.message}" }
            }, enabled = name.isNotBlank()) { Text("Salvar") }
        }
        result?.let { Text(it, Modifier.padding(top = 10.dp), fontFamily = FontFamily.Monospace, color = if (it.startsWith("Erro")) Critico else Ok) }
    }
}
