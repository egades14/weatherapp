package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class WebShareMathTest {
    @Test
    fun viewUrl() {
        assertEquals("https://script.google.com/macros/s/X/exec?k=abc", WebShareMath.viewUrl("https://script.google.com/macros/s/X/exec", "abc"))
        assertEquals("https://h/exec?a=1&k=abc", WebShareMath.viewUrl(" https://h/exec?a=1 ", "abc"))
    }

    @Test
    fun summaryRow() {
        assertEquals(listOf<Any>("2026-12-09", -15.12, -9.0, -12.35), WebShareMath.summaryRow(LocalDate.of(2026, 12, 9), -15.123, -8.999, -12.349))
        // Rounding never puts the mean outside the band
        assertEquals(-3.0, WebShareMath.summaryRow(LocalDate.of(2026, 12, 9), -3.004, -3.001, -2.9999)[3])
    }

    @Test
    fun startFrom() {
        val now = 1_000_000_000L
        assertEquals(now - 100, WebShareMath.startFrom(now - 100, now, 1000))
        assertEquals(now - 1000, WebShareMath.startFrom(0, now, 1000))
    }

    private val hki = ZoneId.of("Europe/Helsinki")
    private fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(hki).toInstant().toEpochMilli()

    @Test
    fun hourRows() {
        val h = WebShareMath.HOUR
        val t0 = at("2026-12-10T10:00")
        val buckets = listOf(
            Bucket(t0 + h / 2, -5.0, -6.0, -4.0),
            Bucket(t0 + 2 * h + h / 2, -7.0, -8.0, -6.5),
            Bucket(t0 + 3 * h + h / 2, -9.0, -9.5, -8.0), // the hour going on: not yet
        )
        // Rain of the hour ending at the timestamp
        val rain = listOf(t0 + 2 * h to 0.4, t0 + 3 * h to 1.2)
        assertEquals(
            listOf(
                HourRow(t0, -5.0, -6.0, -4.0, null),
                HourRow(t0 + h, null, null, null, 0.4),
                HourRow(t0 + 2 * h, -7.0, -8.0, -6.5, 1.2),
            ),
            WebShareMath.hourRows(buckets, rain, t0, t0 + 3 * h + 20 * 60_000L),
        )
    }

    @Test
    fun thin() {
        val t = at("2026-12-10T10:00")
        val pts = listOf(t to -5.0, t + 60_000 to -6.0, t + 5 * 60_000 to -7.0)
        assertEquals(listOf(t + 150_000 to -5.5, t + 450_000 to -7.0), WebShareMath.thin(pts, 5 * 60_000L))
    }

    @Test
    fun nightWindow() {
        val (a, b, l) = WebShareMath.nightWindow(at("2026-12-10T07:30"), hki)
        assertEquals(at("2026-12-09T18:00"), a)
        assertEquals(at("2026-12-10T07:30"), b)
        assertEquals("Tämä yö alin", l)
        val (c, d, m) = WebShareMath.nightWindow(at("2026-12-10T15:00"), hki)
        assertEquals(at("2026-12-09T18:00"), c)
        assertEquals(at("2026-12-10T09:00"), d)
        assertEquals("Viime yö alin", m)
    }

    @Test
    fun hoursFrom() {
        val h = WebShareMath.HOUR
        val t = at("2026-12-10T10:00")
        // At first from the first measured hour, later three hours before the next unsent one
        assertEquals(t, WebShareMath.hoursFrom(0L, t + 25 * 60_000L))
        assertEquals(t - 3 * h, WebShareMath.hoursFrom(t, 0L))
    }
}
