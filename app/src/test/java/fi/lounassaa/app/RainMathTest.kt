package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RainMathTest {
    private val zone = ZoneId.of("Europe/Helsinki")
    private fun ms(y: Int, mo: Int, d: Int, h: Int) = LocalDateTime.of(y, mo, d, h, 0).atZone(zone).toInstant().toEpochMilli()

    private fun element(lat: Double, lon: Double, time: String, param: String, value: String) = """
        <wfs:member><BsWfs:BsWfsElement gml:id="x"><BsWfs:Location><gml:Point><gml:pos>$lat $lon </gml:pos></gml:Point></BsWfs:Location>
        <BsWfs:Time>$time</BsWfs:Time><BsWfs:ParameterName>$param</BsWfs:ParameterName><BsWfs:ParameterValue>$value</BsWfs:ParameterValue>
        </BsWfs:BsWfsElement></wfs:member>"""

    @Test
    fun parsesAndPicksNearestMeasuringStation() {
        // Helsinki stations (public reference)
        val xml = "<wfs:FeatureCollection>" +
            element(60.17523, 24.94459, "2026-12-20T00:00:00Z", "r_1h", "NaN") +
            element(60.17523, 24.94459, "2026-12-20T01:00:00Z", "r_1h", "NaN") +
            element(60.20307, 24.96131, "2026-12-20T01:00:00Z", "r_1h", "0.4") +
            element(60.20307, 24.96131, "2026-12-20T00:00:00Z", "r_1h", "-1.0") +
            element(60.32937, 24.97274, "2026-12-20T00:00:00Z", "r_1h", "2.0") +
            "</wfs:FeatureCollection>"
        val obs = RainMath.observations(Fmi.parseSimple(xml))
        assertEquals(3, obs.size)
        // The nearest station (Kaisaniemi) measured nothing, so the next nearest is used
        val near = RainMath.nearest(obs, 60.17, 24.94)
        assertEquals(listOf(0.0, 0.4), near.map { it.mm })
        assertTrue(near.all { it.lat == 60.20307 })
        assertTrue(near[0].ts < near[1].ts)
        assertEquals(emptyList<RainMath.Obs>(), RainMath.nearest(emptyList(), 60.17, 24.94))
    }

    @Test
    fun urlHasBoxAndWholeHours() {
        val u = RainMath.url(60.17, 24.94, 0.5, ms(2026, 12, 20, 2) + 1234, ms(2026, 12, 20, 5) + 59_000)
        assertTrue(u, u.contains("bbox=23.94,59.67,25.94,60.67"))
        assertTrue(u, u.contains("starttime=2026-12-20T00:00:00Z&endtime=2026-12-20T03:00:00Z"))
        assertTrue(u, u.contains("parameters=r_1h"))
    }

    @Test
    fun chunksGoBackToTheFirstMeasurement() {
        val first = ms(2026, 12, 1, 12)
        var done = ms(2026, 12, 16, 12)
        val got = ArrayList<Pair<Long, Long>>()
        while (true) {
            val c = RainMath.nextChunk(done, first) ?: break
            assertTrue(c.second - c.first <= RainMath.CHUNK)
            got += c
            done = c.first
        }
        assertEquals(3, got.size)
        assertEquals(first - RainMath.HOUR, got.last().first)
        assertNull(RainMath.nextChunk(first - RainMath.HOUR, first))
    }

    @Test
    fun barsPerHourAndPerDay() {
        val hours = listOf(ms(2026, 12, 20, 23) to 1.0, ms(2026, 12, 21, 0) to 2.0, ms(2026, 12, 21, 1) to 0.5)
        val hourly = RainMath.bars(hours, false, zone)
        assertEquals(RainBar(ms(2026, 12, 20, 22), ms(2026, 12, 20, 23), 1.0), hourly[0])
        val daily = RainMath.bars(hours, true, zone)
        // The hour ending at midnight belongs to the day before
        assertEquals(2, daily.size)
        assertEquals(RainBar(ms(2026, 12, 20, 0), ms(2026, 12, 21, 0), 3.0), daily[0])
        assertEquals(0.5, daily[1].mm, 1e-9)
    }

    @Test
    fun scale() {
        assertEquals(2.0, RainMath.scaleTop(0.3, false), 0.0)
        assertEquals(5.0, RainMath.scaleTop(3.1, false), 0.0)
        assertEquals(10.0, RainMath.scaleTop(4.0, true), 0.0)
        assertEquals(20.0, RainMath.scaleTop(12.0, true), 0.0)
        assertEquals(50.0, RainMath.scaleTop(31.0, true), 0.0)
    }

    @Test
    fun hourTemp() {
        val end = ms(2026, 12, 10, 14)
        val m = 60_000L
        val measured = listOf(end - 70 * m to 5.0, end - 50 * m to -1.0, end - 10 * m to -2.0, end to -3.0)
        // The readings of the hour ending at end (its start excluded, its end included)
        assertEquals(-2.0, RainMath.hourTemp(measured, emptyList(), end), 1e-9)
        // No readings: the forecast then nearest the hour's middle
        val past = listOf(end - 3 * 60 * m to 9.0, end - 60 * m to 0.5, end to 1.0)
        assertEquals(0.5, RainMath.hourTemp(emptyList(), past, end), 1e-9)
        assertTrue(RainMath.hourTemp(emptyList(), emptyList(), end).isNaN())
    }
}
