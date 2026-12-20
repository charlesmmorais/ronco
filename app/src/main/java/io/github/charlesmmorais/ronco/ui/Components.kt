package io.github.charlesmmorais.ronco.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.charlesmmorais.ronco.obd.Insight
import io.github.charlesmmorais.ronco.obd.Severity
import io.github.charlesmmorais.ronco.session.ConnState
import io.github.charlesmmorais.ronco.ui.theme.*

/** Mostrador com arco de 240°, valor grande e faixa de alerta opcional. */
@Composable
fun GaugeTile(
    label: String, value: Double?, unit: String, min: Double, max: Double,
    modifier: Modifier = Modifier, decimals: Int = 0, warnAbove: Double? = null, warnBelow: Double? = null,
) {
    val alarm = value != null && ((warnAbove != null && value >= warnAbove) || (warnBelow != null && value <= warnBelow))
    val accent = if (alarm) Atencao else MaterialTheme.colorScheme.primary
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.15f).padding(10.dp), contentAlignment = Alignment.Center) {
            val track = MaterialTheme.colorScheme.surfaceVariant
            Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                val stroke = 9.dp.toPx()
                val d = minOf(size.width, size.height * 1.2f) - stroke
                val tl = Offset((size.width - d) / 2, (size.height - d) / 2 + stroke)
                drawArc(track, 150f, 240f, false, tl, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Round))
                if (value != null) {
                    val f = ((value - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()
                    drawArc(accent, 150f, 240f * f, false, tl, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Round))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    value?.let { if (decimals == 0) "%.0f".format(it) else "%.${decimals}f".format(it) } ?: "—",
                    fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = if (alarm) Atencao else MaterialTheme.colorScheme.onSurface
                )
                Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(label, Modifier.align(Alignment.BottomCenter), style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun StatTile(label: String, value: String, unit: String, modifier: Modifier = Modifier, color: Color? = null) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = color ?: MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(4.dp))
                Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
    }
}

@Composable
fun InsightCard(i: Insight, modifier: Modifier = Modifier) {
    val c = i.severity.color()
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = c.copy(alpha = 0.12f))) {
        Row(Modifier.padding(12.dp)) {
            Icon(
                when (i.severity) { Severity.CRITICAL -> Icons.Filled.Dangerous; Severity.WARNING -> Icons.Filled.Warning; else -> Icons.Filled.Info },
                null, tint = c, modifier = Modifier.padding(end = 10.dp, top = 2.dp)
            )
            Column {
                Text(i.title, fontWeight = FontWeight.SemiBold)
                Text(i.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun ConnectionBar(state: ConnState, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    val (text, color) = when (state) {
        is ConnState.Connected -> (if (state.simulated) "Simulador · ${state.info.protocol}" else state.info.protocol) to Ok
        is ConnState.Connecting -> state.step to Atencao
        is ConnState.Failed -> state.message to Critico
        ConnState.Disconnected -> "Desconectado" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(color))
        Spacer(Modifier.width(10.dp))
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        when (state) {
            is ConnState.Connected -> TextButton(onClick = onDisconnect) { Text("Desconectar") }
            is ConnState.Connecting -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else -> Button(onClick = onConnect) { Icon(Icons.Filled.Bluetooth, null); Spacer(Modifier.width(6.dp)); Text("Conectar") }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(top = 18.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
fun Pill(text: String, color: Color) {
    Text(text, Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp),
        color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
}
