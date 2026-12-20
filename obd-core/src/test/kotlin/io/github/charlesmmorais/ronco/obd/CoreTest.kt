package io.github.charlesmmorais.ronco.obd

import kotlinx.coroutines.test.runTest
import kotlin.test.*

class FakeTransport(private val responses: Map<String, String>) : ObdTransport {
    override suspend fun send(command: String, timeoutMs: Long) = responses[command] ?: "OK\r\r"
    override fun close() {}
}

class ElmParsingTest {
    private val elm = Elm327(FakeTransport(emptyMap()))

    @Test fun singleFrameWithHeaders() {
        val r = elm.parse("7E8 04 41 0C 1A F8\r\r") as ElmResult.Ok
        assertEquals("7E8", r.messages[0].ecu)
        assertContentEquals(intArrayOf(0x41, 0x0C, 0x1A, 0xF8), r.messages[0].data)
    }

    @Test fun multiFrameVin() {
        val raw = "7E8 10 14 49 02 01 39 42 52\r7E8 21 42 44 33 48 45 30 4C\r7E8 22 30 31 32 33 34 35 36\r\r"
        val m = (elm.parse(raw) as ElmResult.Ok).messages.single()
        assertEquals(20, m.data.size)
        assertEquals("9BRBD3HE0L0123456", m.data.drop(3).map { it.toChar() }.joinToString(""))
    }

    @Test fun twoEcusAreSeparated() {
        val r = elm.parse("7E9 06 41 00 18 00 00 00\r7E8 06 41 00 BE 3F A8 13\r") as ElmResult.Ok
        assertEquals(listOf("7E8", "7E9"), r.messages.map { it.ecu })
    }

    @Test fun errorsAndNoData() {
        assertIs<ElmResult.NoData>(elm.parse("SEARCHING...\rNO DATA\r"))
        assertIs<ElmResult.Error>(elm.parse("UNABLE TO CONNECT\r"))
        assertIs<ElmResult.Error>(elm.parse("?\r"))
    }
}

class DecoderTest {
    @Test fun dtcDecoding() {
        assertEquals("P0171", DtcDecoder.decode(0x01, 0x71))
        assertEquals("P0420", DtcDecoder.decode(0x04, 0x20))
        assertEquals("C0035", DtcDecoder.decode(0x40, 0x35))
        assertEquals("U0100", DtcDecoder.decode(0xC1, 0x00))
        assertEquals("B1234", DtcDecoder.decode(0x92, 0x34))
        assertNull(DtcDecoder.decode(0, 0))
        assertEquals(listOf("P0171", "P0420"), DtcDecoder.parseList(intArrayOf(0x43, 2, 0x01, 0x71, 0x04, 0x20), isCan = true))
        assertEquals(listOf("P0171"), DtcDecoder.parseList(intArrayOf(0x43, 0x01, 0x71, 0, 0, 0, 0), isCan = false))
    }

    @Test fun pidFormulas() {
        assertEquals(1726.0, Pids.byPid.getValue(0x0C).decode(intArrayOf(0x1A, 0xF8)))
        assertEquals(90.0, Pids.byPid.getValue(0x05).decode(intArrayOf(130)))
        assertEquals(0.0, Pids.byPid.getValue(0x07).decode(intArrayOf(128)))
        assertEquals(14.1, Pids.byPid.getValue(0x42).decode(intArrayOf(0x37, 0x14)), 0.001)
    }

    @Test fun monitors() {
        val s = MonitorDecoder.decode(intArrayOf(0x82, 0x07, 0x65, 0x05))
        assertTrue(s.milOn); assertEquals(2, s.dtcCount); assertFalse(s.compressionIgnition)
        val cat = s.monitors.first { it.name == "Catalisador" }
        assertTrue(cat.supported); assertFalse(cat.complete)
        val evap = s.monitors.first { it.name.startsWith("Sistema evaporativo") }
        assertTrue(evap.supported); assertFalse(evap.complete)
    }

    @Test fun formulas() {
        assertEquals(1726.0, Formula("((A*256)+B)/4").evaluate(intArrayOf(0x1A, 0xF8)))
        assertEquals(50.0, Formula("A-40").evaluate(intArrayOf(90)))
        assertEquals(15.0, Formula("A&0x0F").evaluate(intArrayOf(0xFF)))
        assertEquals(-5.0, Formula("-(A+B)").evaluate(intArrayOf(2, 3)))
        assertEquals(2, Formula("A*256+B").bytesNeeded)
        assertFailsWith<IllegalArgumentException> { Formula("A+") }
        assertFailsWith<IllegalArgumentException> { Formula("A $ B") }
        assertFailsWith<IllegalArgumentException> { Formula("C").evaluate(intArrayOf(1)) }
    }

    @Test fun extendedPidIsReadOnly() {
        assertFailsWith<IllegalArgumentException> { ExtendedPid("x", "x", "", null, "2E0101", "A") } // escrita
        assertFailsWith<IllegalArgumentException> { ExtendedPid("x", "x", "", null, "3101", "A") }   // rotina
        ExtendedPid("x", "x", "", "7E1", "2182", "A-40")
    }
}

class FuelTest {
    @Test fun stoichiometry() {
        assertEquals(12.9, FuelMix.GASOLINE.stoichAfr, 0.01)
        assertEquals(8.4, FuelMix.ETHANOL.stoichAfr, 0.01)
        val half = FuelMix(0.5)
        assertTrue(half.stoichAfr in 10.0..11.0)
        val mix = FuelMix.afterFill(FuelMix.GASOLINE, 10.0, FuelMix.ETHANOL, 30.0)
        assertEquals(0.75, mix.ethanolShare, 1e-9)
    }

    @Test fun consumptionFromMaf() {
        // 10 g/s de ar com gasolina ≈ 3,7 L/h
        val lph = FuelCalculator.litersPerHour(mapOf("maf" to 10.0, "rpm" to 2000.0), FuelMix.GASOLINE, 1.329, 0.88)!!
        assertEquals(3.70, lph, 0.05)
        val kml = FuelCalculator.kmPerLiter(80.0, lph)!!
        assertTrue(kml in 20.0..23.0)
        // sem MAF: speed-density
        val sd = FuelCalculator.litersPerHour(mapOf("rpm" to 2000.0, "map" to 50.0, "intake_temp" to 30.0), FuelMix.GASOLINE, 1.329, 0.88)
        assertNotNull(sd); assertTrue(sd in 1.0..6.0)
    }

    @Test fun trip() {
        val t = TripAccumulator(0)
        var time = 0L
        t.update(time, 0.0, 0.8, 90.0)
        repeat(3600) { time += 1000; t.update(time, 60.0, 4.0, 90.0) }
        assertEquals(60.0, t.distanceKm, 0.1)
        assertEquals(15.0, t.kmPerLiter!!, 0.1)
    }

    @Test fun advisor() {
        val v = FuelAdvisor.compare(6.0, 4.0, null, null)
        assertEquals("Etanol", v.best) // 4/6 = 0,67 < 0,70
        assertEquals("Gasolina", FuelAdvisor.compare(6.0, 4.5, 14.0, 9.5).best)
    }
}

class InsightTest {
    @Test fun rules() {
        val e = InsightEngine()
        assertEquals(Severity.CRITICAL, e.evaluate(mapOf("coolant_temp" to 115.0)).first().severity)
        assertTrue(e.evaluate(mapOf("rpm" to 800.0, "battery" to 12.4)).any { it.id == "charging_low" })
        assertTrue(e.evaluate(mapOf("rpm" to 800.0, "ltft_b1" to 14.0, "stft_b1" to 3.0)).any { it.id == "lean" })
        assertTrue(e.evaluate(mapOf("rpm" to 800.0, "ltft_b1" to 2.0, "battery" to 14.0)).isEmpty())
    }

    @Test fun baselineFlagsOutlier() {
        val e = InsightEngine()
        val r = java.util.Random(1)
        repeat(500) { e.learn(mapOf("speed" to 0.0, "rpm" to 760 + r.nextGaussian() * 10, "coolant_temp" to 90.0)) }
        assertTrue(e.evaluate(mapOf("speed" to 0.0, "rpm" to 765.0, "coolant_temp" to 90.0)).none { it.id.startsWith("baseline") })
        assertTrue(e.evaluate(mapOf("speed" to 0.0, "rpm" to 1050.0, "coolant_temp" to 90.0)).any { it.id == "baseline_rpm" })
    }
}

class SimulatorEndToEndTest {
    @Test fun fullSession() = runTest {
        var now = 1_000_000L
        val sim = SimulatedElm(clock = { now })
        val client = ObdClient(Elm327(sim)) { now }
        val steps = mutableListOf<String>()
        val info = client.connect(ToyotaYaris13) { steps += it }
        assertEquals("9BRBD3HE0L0123456", info.vin)
        assertTrue(info.protocol.contains("CAN 11"))
        assertEquals(listOf("7E8", "7E9"), info.ecus)
        assertTrue(0x0C in info.supportedPids && 0x44 in info.supportedPids && 0x34 in info.supportedPids)
        assertSame(ToyotaYaris13, VehicleProfiles.suggest(info.vin))

        now += 45_000 // acelerando
        val r = client.readPids(Pids.all.filter { it.pid in info.supportedPids }).associateBy { it.key }
        assertTrue(r.getValue("speed").value > 10)
        assertTrue(r.getValue("rpm").value > 1000)
        assertEquals(8.6, r.getValue("ltft_b1").value, 0.5)

        val dtcs = client.readDtcs()
        assertEquals(setOf("P0171", "P0420"), dtcs.filter { it.kind == DtcKind.STORED }.map { it.code }.toSet())
        assertEquals(listOf("P0128"), dtcs.filter { it.kind == DtcKind.PENDING }.map { it.code })

        val mon = client.readMonitors()!!
        assertTrue(mon.milOn); assertEquals(2, mon.dtcCount)

        val ff = client.readFreezeFrame()!!
        assertEquals("P0171", ff.triggerDtc)
        assertEquals(2150.0, ff.readings.first { it.key == "rpm" }.value)

        val cvt = client.readExtended(ToyotaYaris13.extendedPids.first())!!
        assertTrue(cvt.value in 30.0..90.0)

        assertEquals(14.1, client.batteryVoltage()!!, 0.01)
        assertTrue(client.clearDtcs())
        assertTrue(client.readDtcs().isEmpty())
        assertFalse(client.readMonitors()!!.milOn)
        assertFailsWith<IllegalArgumentException> { client.readRaw("7E0", "0400") }
    }
}
