package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ThemeTest {
    private fun d(y: Int, m: Int, day: Int) = LocalDate.of(y, m, day)

    @Test
    fun christmasSeasonWrapsNewYear() {
        val t = ThemeId.CHRISTMAS
        assertFalse(t.inSeason(d(2026, 11, 30)))
        assertTrue(t.inSeason(d(2026, 12, 1)))
        assertTrue(t.inSeason(d(2026, 12, 31)))
        assertTrue(t.inSeason(d(2027, 1, 6)))
        assertFalse(t.inSeason(d(2027, 1, 7)))
        assertTrue(ThemeId.DEFAULT.inSeason(d(2026, 7, 1)))
    }

    @Test
    fun christmasEndsOnEpiphany() {
        val t = ThemeId.CHRISTMAS
        assertEquals(d(2027, 1, 6), t.seasonEnd(d(2026, 11, 29)))
        assertEquals(d(2027, 1, 6), t.seasonEnd(d(2026, 12, 24)))
        assertEquals(d(2027, 1, 6), t.seasonEnd(d(2027, 1, 6)))
        assertEquals(d(2028, 1, 6), t.seasonEnd(d(2027, 1, 7)))
        assertNull(ThemeId.DEFAULT.seasonEnd(d(2026, 12, 24)))
    }

    /** Text colours on the Christmas card colour meet WCAG AA (4.5:1). */
    @Test
    fun christmasTextContrast() {
        val card = 0x14301f
        for (fg in listOf(0xf7f3e6, 0xc3d1c4, 0xe8c15a, 0xc9d1d9, 0x4aa3ff, 0xff9a3c, 0xc792ea, 0x5ec8e5, 0xffd166)) {
            assertTrue("%06x".format(fg), contrast(fg, card) >= 4.5)
        }
        for (fg in listOf(0xf7f3e6, 0xc3d1c4, 0xe8c15a)) assertTrue(contrast(fg, 0x0c1d16) >= 4.5)
    }

    private fun lum(rgb: Int): Double {
        fun ch(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch(rgb shr 16 and 255) + 0.7152 * ch(rgb shr 8 and 255) + 0.0722 * ch(rgb and 255)
    }

    private fun contrast(a: Int, b: Int): Double {
        val x = lum(a) + 0.05
        val y = lum(b) + 0.05
        return maxOf(x, y) / minOf(x, y)
    }
}

class HealthTest {
    @Test
    fun batteryLimitDependsOnTemperature() {
        // The tablet's own battery: at most 20 % and not charging
        assertTrue(Health.deviceBatteryLow(20, charging = false))
        assertTrue(Health.deviceBatteryLow(3, charging = false))
        assertFalse(Health.deviceBatteryLow(21, charging = false))
        assertFalse(Health.deviceBatteryLow(15, charging = true))
        assertTrue(Health.lowBattery(2.45, 5.0))
        assertFalse(Health.lowBattery(2.55, 5.0))
        assertFalse(Health.lowBattery(2.45, -5.0))
        assertTrue(Health.lowBattery(2.25, -5.0))
        assertFalse(Health.lowBattery(2.1, -25.0))
        assertTrue(Health.lowBattery(1.95, -25.0))
    }
}

class ParseTimeTest {
    @Test
    fun typedTimes() {
        assertEquals(23 * 60, parseTime("23.00"))
        assertEquals(23 * 60, parseTime("23:00"))
        assertEquals(23 * 60, parseTime("2300"))
        assertEquals(6 * 60 + 30, parseTime("6.30"))
        assertEquals(6 * 60 + 30, parseTime("630"))
        assertEquals(6 * 60, parseTime("6"))
        assertNull(parseTime("24.00"))
        assertNull(parseTime("12.60"))
        assertNull(parseTime("abc"))
    }
}

class HistoryTest {
    private val zone = java.time.ZoneId.of("Europe/Helsinki")
    private val now = java.time.ZonedDateTime.of(2026, 11, 30, 18, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun presetsEndNow() {
        val (s, e) = History.resolve("7", now, zone)!!
        assertEquals(now, e)
        assertEquals(7 * 86_400_000L, e - s)
    }

    @Test
    fun customRangeCoversWholeDaysAndStopsNow() {
        val from = java.time.LocalDate.of(2026, 11, 1).toEpochDay()
        val to = java.time.LocalDate.of(2026, 11, 30).toEpochDay()
        val (s, e) = History.resolve("c:$from:$to", now, zone)!!
        assertEquals(java.time.ZonedDateTime.of(2026, 11, 1, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), s)
        assertEquals(now, e)
        assertEquals("1.11.–30.11.2026", History.label(s, e, zone))
        assertNull(History.resolve("rubbish", now, zone))
    }

    @Test
    fun ticksByLength() {
        val week = History.ticks(now - 7 * 86_400_000L, now, zone)
        assertEquals(7, week.size)
        assertTrue(week.first().second.matches(Regex("(ma|ti|ke|to|pe|la|su) \\d+\\.\\d+\\.")))
        val year = History.ticks(now - 365 * 86_400_000L, now, zone)
        assertEquals(12, year.size)
        assertTrue(year.any { it.second == "tammi" })
        assertTrue(History.bucketMs(now - 7 * 86_400_000L, now) >= 60_000L)
    }
}

class PerDayTest {
    @Test
    fun hourlyToDaily() {
        val zone = java.time.ZoneId.of("Europe/Helsinki")
        val d0 = java.time.LocalDate.of(2026, 11, 29).atStartOfDay(zone).toInstant().toEpochMilli()
        val hours = (0 until 48).map { h ->
            val t = if (h < 24) -10.0 + h else -20.0 + h % 24
            Bucket(d0 + h * 3600_000L + 1_800_000L, t, t - 1, t + 1)
        }
        val days = History.perDay(hours, zone)
        assertEquals(2, days.size)
        assertEquals(-11.0, days[0].min, 0.001)
        assertEquals(14.0, days[0].max, 0.001)
        assertEquals(-21.0, days[1].min, 0.001)
    }
}

class CabinSkyTest {
    @Test
    fun sunElevationAtNoonAndMidnight() {
        // Helsinki, midsummer: about 53° at solar noon, just below the horizon at midnight
        val noon = java.time.Instant.parse("2026-06-21T10:20:00Z").toEpochMilli()
        val e = Sun.elevation(noon, 60.17, 24.94)
        assertTrue("noon $e", e in 51.0..54.0)
        val night = java.time.Instant.parse("2026-06-21T22:20:00Z").toEpochMilli()
        assertTrue("midnight", Sun.elevation(night, 60.17, 24.94) in -8.0..0.0)
        // Utsjoki in December: the sun stays below the horizon at noon
        val kaamos = java.time.Instant.parse("2026-12-20T10:00:00Z").toEpochMilli()
        assertTrue("kaamos", Sun.elevation(kaamos, 69.908, 27.028) < 0)
    }

    @Test
    fun moonPhase() {
        // Full moon 24.12.2026 ~01:28 UTC, new moon 9.12.2026 ~00:52 UTC
        val full = CabinSky.moonPhase(java.time.Instant.parse("2026-12-24T01:28:00Z").toEpochMilli())
        assertTrue("full $full", kotlin.math.abs(full - 0.5) < 0.04)
        val new = CabinSky.moonPhase(java.time.Instant.parse("2026-12-09T00:52:00Z").toEpochMilli())
        assertTrue("new $new", new < 0.04 || new > 0.96)
    }

    @Test
    fun everyPresetRenders() {
        for ((name, sky) in CabinSky.PRESETS) {
            val ci = CabinInterior(64, 40, false, sky)
            ci.render(0.7)
            assertTrue(name, ci.pixels.toSet().size > 20)
        }
    }
}
