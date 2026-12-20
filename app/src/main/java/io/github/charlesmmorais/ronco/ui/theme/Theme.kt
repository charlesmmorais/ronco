package io.github.charlesmmorais.ronco.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import io.github.charlesmmorais.ronco.obd.Severity

val Laranja = Color(0xFFFF8A3D)
val Critico = Color(0xFFFF4D4F)
val Atencao = Color(0xFFFFB020)
val Info = Color(0xFF4DA3FF)
val Ok = Color(0xFF3DDC84)

private val Dark = darkColorScheme(
    primary = Laranja, onPrimary = Color(0xFF1A0E05),
    secondary = Color(0xFF8FB3C9), background = Color(0xFF101214), surface = Color(0xFF16191D),
    surfaceVariant = Color(0xFF1F2328), surfaceContainer = Color(0xFF1A1D21), surfaceContainerHigh = Color(0xFF22262B),
    onBackground = Color(0xFFE8EAED), onSurface = Color(0xFFE8EAED), onSurfaceVariant = Color(0xFFA3AAB3),
    outline = Color(0xFF3A4048), error = Critico,
)
private val Light = lightColorScheme(primary = Color(0xFFD9611A), secondary = Color(0xFF3F6A85), error = Critico)

fun Severity.color(): Color = when (this) { Severity.CRITICAL -> Critico; Severity.WARNING -> Atencao; Severity.INFO -> Info }
fun dtcSeverityColor(s: Int): Color = when (s) { 0 -> Info; 1 -> Atencao; 2 -> Laranja; else -> Critico }

@Composable
fun RoncoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Dark /* app de carro: sempre escuro no MVP */, content = content)
}

@Suppress("unused") private val keepLight = Light
