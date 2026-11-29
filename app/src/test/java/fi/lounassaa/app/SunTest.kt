package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SunTest {
    private val lat = 67.6020
    private val lon = 24.1530
    private val zone = ZoneId.of("Europe/Helsinki")

    private fun minutesOfDay(i: java.time.Instant) = i.atZone(zone).let { it.hour * 60 + it.minute }

    @Test
    fun akaslompoloLateNovember() {
        val d = Sun.day(LocalDate.of(2026, 11, 25), lat, lon)
        assertEquals(SunState.NORMAL, d.state)
        assertEquals((10 * 60 + 17).toDouble(), minutesOfDay(d.rise!!).toDouble(), 2.0)
        assertEquals((14 * 60 + 2).toDouble(), minutesOfDay(d.set!!).toDouble(), 2.0)
    }

    /** NOAA: last sunrise 14.12. (about 15 min of sun), first sunrise again 29.12. */
    @Test
    fun polarNightStartsAndEnds() {
        assertEquals(LocalDate.of(2026, 12, 15), Sun.nextState(LocalDate.of(2026, 11, 25), SunState.POLAR_NIGHT, lat, lon))
        assertEquals(LocalDate.of(2026, 12, 29), Sun.stateEnds(LocalDate.of(2026, 12, 20), SunState.POLAR_NIGHT, lat, lon))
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
        val text = Sun.headerText(LocalDate.of(2026, 11, 25), lat, lon, zone)
        assertTrue(text, text.startsWith("Aurinko 10.1") && text.contains("kaamos alkaa 15.12."))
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
