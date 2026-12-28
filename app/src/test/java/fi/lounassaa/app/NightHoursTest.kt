package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class NightHoursTest {
    private val hki = ZoneId.of("Europe/Helsinki")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(hki).toInstant().toEpochMilli()

    @Test
    fun measured() {
        assertEquals(Triple(at("2026-12-09T22:00"), at("2026-12-10T05:30"), "Tämä yö alin"),
            NightHours.measured(at("2026-12-10T05:30"), hki))
        assertEquals(Triple(at("2026-12-09T22:00"), at("2026-12-10T07:00"), "Viime yö alin"),
            NightHours.measured(at("2026-12-10T07:00"), hki))
        assertEquals(Triple(at("2026-12-09T22:00"), at("2026-12-10T07:00"), "Viime yö alin"),
            NightHours.measured(at("2026-12-10T23:15"), hki))
    }

    @Test
    fun coming() {
        assertEquals(at("2026-12-10T05:30") to at("2026-12-10T07:00"), NightHours.coming(at("2026-12-10T05:30"), hki))
        assertEquals(at("2026-12-10T22:00") to at("2026-12-11T07:00"), NightHours.coming(at("2026-12-10T10:47"), hki))
        assertEquals(at("2026-12-10T23:15") to at("2026-12-11T07:00"), NightHours.coming(at("2026-12-10T23:15"), hki))
        // Summer time ends on the night: still 22 → 07 on the clock
        assertEquals(at("2026-10-24T22:00") to at("2026-10-25T07:00"), NightHours.coming(at("2026-10-24T12:00"), hki))
    }
}
