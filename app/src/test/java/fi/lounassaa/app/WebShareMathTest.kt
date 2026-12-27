package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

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
    fun ids() {
        assertEquals(WebShareMath.OUT_ID, WebShareMath.roleId(1))
        assertEquals(WebShareMath.IN_ID, WebShareMath.roleId(2))
    }

    @Test
    fun startFrom() {
        val now = 1_000_000_000L
        assertEquals(now - 100, WebShareMath.startFrom(now - 100, now, 1000))
        assertEquals(now - 1000, WebShareMath.startFrom(0, now, 1000))
    }
}
