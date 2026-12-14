package fi.lounassaa.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Test vectors and plausibility limits shared with the recorder firmware and the web app
 * (shared/ruuvi-vectors.json at the repository root). Values are changed there, not here.
 */
object SharedVectors {
    val json: JSONObject by lazy {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "shared/ruuvi-vectors.json") }
            .firstOrNull { it.isFile }
            ?: throw AssertionError("shared/ruuvi-vectors.json not found above " + File("").absolutePath)
        JSONObject(file.readText())
    }

    fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun objects(key: String): List<JSONObject> = json.getJSONArray(key).let { a: JSONArray ->
        List(a.length()) { a.getJSONObject(it) }
    }
}

class RuuviParserTest {
    @Test
    fun validVectors() {
        val valid = SharedVectors.objects("valid")
        assertTrue("valid vectors", valid.size >= 3)
        for (v in valid) {
            val name = v.getString("name")
            val r = RuuviParser.parseV5(SharedVectors.hex(v.getString("hex")))
            assertNotNull(name, r)
            r!!
            assertEquals("$name tempC", v.getDouble("tempC"), r.tempC, 1e-4)
            assertEquals("$name humidity", v.getDouble("humidity"), r.humidity, 1e-4)
            assertEquals("$name pressureHpa", v.getDouble("pressureHpa"), r.pressureHpa, 1e-4)
            assertEquals("$name voltage", v.getDouble("voltage"), r.voltage, 1e-4)
            assertEquals("$name txPowerDbm", v.getInt("txPowerDbm"), r.txPowerDbm)
            assertEquals("$name movement", v.getInt("movement"), r.movement)
            assertEquals("$name seq", v.getInt("seq"), r.seq)
        }
    }

    @Test
    fun invalidVectors() {
        val invalid = SharedVectors.objects("invalid")
        assertTrue("invalid vectors", invalid.size >= 5)
        for (v in invalid) {
            assertNull(v.getString("name"), RuuviParser.parseV5(SharedVectors.hex(v.getString("hex"))))
        }
    }
}

class PlausibleTest {
    private fun r(t: Double = 20.0, h: Double = 50.0, p: Double = 1000.0, v: Double = 3.0) =
        RuuviReading(t, h, p, v, 4, 0, 1)

    private fun lim(key: String) = SharedVectors.json.getJSONObject("limits").getDouble(key)

    @Test
    fun acceptsNormalValues() {
        assertNull(Plausible.check(r()))
        assertNull(Plausible.check(r(t = -45.0)))
    }

    /** The app uses the shared limits: the limit itself is accepted, a little beyond it is rejected. */
    @Test
    fun limitsMatchSharedFile() {
        val e = 0.01
        assertNull(Plausible.check(r(t = lim("tempMinC"))))
        assertNotNull(Plausible.check(r(t = lim("tempMinC") - e)))
        assertNull(Plausible.check(r(t = lim("tempMaxC"))))
        assertNotNull(Plausible.check(r(t = lim("tempMaxC") + e)))
        assertNull(Plausible.check(r(h = lim("humidityMin"))))
        assertNotNull(Plausible.check(r(h = lim("humidityMin") - e)))
        assertNull(Plausible.check(r(h = lim("humidityMax"))))
        assertNotNull(Plausible.check(r(h = lim("humidityMax") + e)))
        assertNull(Plausible.check(r(p = lim("pressureMinHpa"))))
        assertNotNull(Plausible.check(r(p = lim("pressureMinHpa") - e)))
        assertNull(Plausible.check(r(p = lim("pressureMaxHpa"))))
        assertNotNull(Plausible.check(r(p = lim("pressureMaxHpa") + e)))
        assertNull(Plausible.check(r(v = lim("voltageMinV"))))
        assertNotNull(Plausible.check(r(v = lim("voltageMinV") - e)))
        assertNull(Plausible.check(r(v = lim("voltageMaxV"))))
        assertNotNull(Plausible.check(r(v = lim("voltageMaxV") + e)))
    }
}
