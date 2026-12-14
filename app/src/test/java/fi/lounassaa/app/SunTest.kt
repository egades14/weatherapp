package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Reference places are public towns unrelated to any user (rule: no user locations in the repo).
 * Expected values from the astral library (NOAA algorithm).
 */
class SunTest {
    // Sodankylä
    private val lat = 67.367
    private val lon = 26.629
    // Utsjoki
    private val nLat = 69.908
    private val nLon = 27.028
    private val zone = ZoneId.of("Europe/Helsinki")

    private fun minutesOfDay(i: java.time.Instant) = i.atZone(zone).let { it.hour * 60 + it.minute }

    @Test
    fun sodankylaLateNovember() {
        val d = Sun.day(LocalDate.of(2026, 11, 25), lat, lon)
        assertEquals(SunState.NORMAL, d.state)
        assertEquals((10 * 60 + 2).toDouble(), minutesOfDay(d.rise!!).toDouble(), 2.0)
        assertEquals((13 * 60 + 57).toDouble(), minutesOfDay(d.set!!).toDouble(), 2.0)
    }

    /** Utsjoki: no sunrise from 26.11.2026, first sunrise again 17.1.2027. */
    @Test
    fun polarNightStartsAndEnds() {
        assertEquals(LocalDate.of(2026, 11, 26), Sun.nextState(LocalDate.of(2026, 11, 15), SunState.POLAR_NIGHT, nLat, nLon))
        assertEquals(LocalDate.of(2027, 1, 17), Sun.stateEnds(LocalDate.of(2026, 12, 20), SunState.POLAR_NIGHT, nLat, nLon))
    }

    @Test
    fun ouluHasNoPolarNight() {
        val oulu = Sun.day(LocalDate.of(2026, 12, 21), 65.0121, 25.4651)
        assertEquals(SunState.NORMAL, oulu.state)
        val text = Sun.headerText(LocalDate.of(2026, 11, 29), 65.0121, 25.4651, zone)
        assertTrue(text, !text.contains("kaamos"))
    }

    @Test
    fun midnightSunInSummer() {
        assertEquals(SunState.MIDNIGHT_SUN, Sun.day(LocalDate.of(2027, 6, 21), lat, lon).state)
    }

    @Test
    fun headerTextShowsPolarNightAhead() {
        val text = Sun.headerText(LocalDate.of(2026, 11, 20), nLat, nLon, zone)
        assertTrue(text, text.startsWith("Aurinko 10.3") && text.contains("kaamos alkaa 26.11."))
    }

    @Test
    fun winterHalf() {
        assertTrue(Sun.isWinterHalf(LocalDate.of(2026, 11, 29)))
        assertTrue(Sun.isWinterHalf(LocalDate.of(2027, 3, 20)))
        assertTrue(!Sun.isWinterHalf(LocalDate.of(2027, 3, 23)))
        assertTrue(!Sun.isWinterHalf(LocalDate.of(2027, 6, 21)))
        assertTrue(Sun.isWinterHalf(LocalDate.of(2026, 9, 22)))
        assertTrue(!Sun.isWinterHalf(LocalDate.of(2026, 9, 19)))
    }
}
