package io.github.charlesmmorais.ronco.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.charlesmmorais.ronco.RoncoApp
import io.github.charlesmmorais.ronco.obd.Dtc
import io.github.charlesmmorais.ronco.obd.DtcKind
import io.github.charlesmmorais.ronco.report.PdfReport
import io.github.charlesmmorais.ronco.session.ConnState
import io.github.charlesmmorais.ronco.ui.*
import io.github.charlesmmorais.ronco.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DiagnosticsScreen(app: RoncoApp, onConnect: () -> Unit, onAsk: (String) -> Unit) {
    val s = app.session
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by s.state.collectAsStateWithLifecycle()
    val diag by s.diagnostics.collectAsStateWithLifecycle()
    var loading by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val connected = state is ConnState.Connected

    fun run(block: suspend () -> Unit) = scope.launch {
        loading = true
        try { block() } catch (e: Exception) { Toast.makeText(ctx, e.message ?: "Erro", Toast.LENGTH_LONG).show() }
        loading = false
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        ConnectionBar(state, onConnect, s::disconnect)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { run { s.refreshDiagnostics() } }, enabled = connected && !loading, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Ler códigos")
            }
            OutlinedButton(onClick = {
                run {
                    val st = s.state.value
                    val file = withContext(Dispatchers.IO) {
                        PdfReport.build(ctx, s, (st as? ConnState.Connected)?.info, s.diagnostics.value, s.live.value, s.insights.value)
                    }
                    PdfReport.share(ctx, file)
                }
            }, enabled = diag.readAt != null && !loading, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.PictureAsPdf, null); Spacer(Modifier.width(6.dp)); Text("Relatório")
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))

        if (diag.readAt == null) {
            Text(if (connected) "Toque em Ler códigos." else "Conecte ao carro para ler os códigos.",
                Modifier.padding(top = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }

        diag.monitors?.let { m ->
            Card(Modifier.fillMaxWidth().padding(top = 12.dp), colors = CardDefaults.cardColors(containerColor =
                (if (m.milOn) Atencao else Ok).copy(alpha = 0.12f))) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (m.milOn) Icons.Filled.Warning else Icons.Filled.CheckCircle, null, tint = if (m.milOn) Atencao else Ok)
                    Spacer(Modifier.width(12.dp))
                    Text(if (m.milOn) "Luz de injeção acesa" else "Luz de injeção apagada", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        val grouped = diag.dtcs.groupBy { it.code }.values.sortedBy { g -> g.minOf { it.kind.ordinal } }
        SectionTitle(if (grouped.isEmpty()) "Nenhum código de falha" else "Códigos de falha (${grouped.size})")
        grouped.forEach { g -> DtcCard(app, g, onAsk) }

        diag.freezeFrame?.let { ff ->
            SectionTitle("Freeze frame — quando ${ff.triggerDtc} foi gravado")
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(14.dp)) {
                    ff.readings.forEach {
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(it.name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${if (it.value % 1.0 == 0.0 || it.value >= 100) "%.0f".format(it.value) else "%.1f".format(it.value)} ${it.unit}", fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }

        diag.monitors?.let { m ->
            SectionTitle("Monitores de prontidão")
            Text(if (m.readyForInspection) "Pronto para inspeção de emissões." else "Ainda há monitores incompletos — rode mais alguns dias (cidade e estrada) antes de uma inspeção.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            m.monitors.filter { it.supported }.forEach {
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (it.complete) Icons.Filled.CheckCircle else Icons.Filled.Pending, null, tint = if (it.complete) Ok else Atencao, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp)); Text(it.name)
                }
            }
        }

        if (diag.dtcs.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            OutlinedButton(onClick = { confirmClear = true }, enabled = connected && !loading, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Critico)) {
                Icon(Icons.Filled.DeleteSweep, null); Spacer(Modifier.width(6.dp)); Text("Apagar códigos")
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Apagar os códigos?") },
        text = {
            Text("• Faça com a ignição ligada e o motor desligado.\n" +
                "• Apagar não conserta nada: se o defeito continuar, a luz volta.\n" +
                "• Os monitores de prontidão zeram e o freeze frame é perdido — gere o relatório antes se for levar à oficina.\n" +
                "• Evite apagar logo antes de uma inspeção veicular.")
        },
        confirmButton = { TextButton(onClick = { confirmClear = false; run { if (s.clearDtcs()) Toast.makeText(ctx, "Códigos apagados", Toast.LENGTH_SHORT).show() } }) { Text("Apagar", color = Critico) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun DtcCard(app: RoncoApp, group: List<Dtc>, onAsk: (String) -> Unit) {
    val d = group.first()
    val info = remember(d) { app.session.describe(d) }
    val sev = dtcSeverityColor(info.severity)
    Card(Modifier.fillMaxWidth().padding(bottom = 10.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.code, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = sev)
                Spacer(Modifier.width(10.dp))
                group.map { it.kind }.distinct().sortedBy { it.ordinal }.forEach { k ->
                    Pill(k.label, if (k == DtcKind.PENDING) Info else sev)
                    Spacer(Modifier.width(6.dp))
                }
                Pill(info.severityLabel, sev)
            }
            Text(info.description, Modifier.padding(top = 6.dp), fontWeight = FontWeight.Medium)
            Text(info.canDrive, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall)
            if (info.causes.isNotEmpty()) Text("Causas comuns: " + info.causes.joinToString(" · "), Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            info.brandNote?.let { Text(it, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = Laranja) }
            TextButton(onClick = { onAsk("Me explica o código ${d.code} no meu carro: o que pode ser, o que eu verifico primeiro e se posso continuar rodando.") },
                contentPadding = PaddingValues(0.dp)) {
                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Perguntar ao mecânico")
            }
        }
    }
}
