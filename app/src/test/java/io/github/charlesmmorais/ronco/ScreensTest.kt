package io.github.charlesmmorais.ronco

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.charlesmmorais.ronco.data.TripEntity
import io.github.charlesmmorais.ronco.obd.SimulatedElm
import io.github.charlesmmorais.ronco.session.ConnState
import io.github.charlesmmorais.ronco.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Percorre o app conectado ao simulador do Yaris e grava as telas em build/screens/.
 * Também funciona como teste de fumaça da interface inteira.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xxhdpi")
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val out = "build/screens"

    private fun shot(name: String) { rule.waitForIdle(); rule.onRoot().captureRoboImage("$out/$name.png") }

    private fun waitUntil(timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "tempo esgotado" }
            Thread.sleep(100); rule.mainClock.advanceTimeBy(100)
        }
        rule.waitForIdle()
    }

    private fun tab(label: String) { rule.onAllNodesWithText(label).onFirst().performClick(); rule.waitForIdle() }

    @Test fun telas() {
        val app = rule.activity.application as RoncoApp
        app.settings.update { it.copy(simulator = true, drivingMode = false, voiceAlerts = false) }
        val frozen = System.currentTimeMillis()
        app.session.simulatorFactory = { SimulatedElm(clock = { frozen }, startAtSecond = 460.0) }
        runBlocking {
            val now = System.currentTimeMillis()
            listOf(Triple(38.4, 13.6, 0.0), Triple(12.1, 9.8, 1.0), Triple(5.3, 8.7, 1.0), Triple(61.0, 15.2, 0.0)).forEachIndexed { i, (km, kml, eth) ->
                val start = now - (i + 1) * 86_400_000L
                app.db.trips().insert(TripEntity(0, start, start + (km / 40 * 3_600_000).toLong(), km, km / kml, kml, 40.0, 110.0, 300.0, 92.0, eth, true))
            }
        }
        shot("01_inicio")

        rule.onNodeWithText("Conectar").performClick()
        waitUntil { app.session.state.value is ConnState.Connected && app.session.live.value.size > 15 }
        waitUntil { app.session.diagnostics.value.readAt != null }
        Thread.sleep(2500); rule.mainClock.advanceTimeBy(2500)
        shot("02_painel")
        rule.onRoot().performTouchInput { swipeUp(startY = bottom * 0.85f, endY = top + 10f) }
        shot("03_painel_motor")

        tab("Diagnóstico")
        rule.onNodeWithText("Ler códigos").performClick()
        Thread.sleep(800); rule.mainClock.advanceTimeBy(800)
        shot("04_diagnostico")
        rule.onRoot().performTouchInput { swipeUp(startY = bottom * 0.85f, endY = top + 10f) }
        shot("05_diagnostico_monitores")

        tab("Mecânico")
        rule.onNodeWithText("Por que a luz de injeção acendeu?").performClick()
        waitUntil { app.mechanic.messages.value.size >= 3 }
        shot("06_mecanico")

        tab("Viagens")
        shot("07_viagens")

        tab("Ajustes")
        shot("08_ajustes")
        rule.onNodeWithText("Laboratório de PIDs").performScrollTo().performClick()
        Thread.sleep(6000); rule.mainClock.advanceTimeBy(6000)
        shot("09_laboratorio")
        rule.activity.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

        app.settings.update { it.copy(drivingMode = true) }
        tab("Painel")
        shot("10_modo_direcao")
        assertTrue(app.session.state.value is ConnState.Connected)
    }
}
