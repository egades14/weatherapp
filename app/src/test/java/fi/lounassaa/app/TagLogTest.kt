package fi.lounassaa.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagLogTest {
    private fun hex(s: String) = SharedVectors.hex(s.replace(" ", ""))
    private fun u32(v: Long) = String.format("%08X", v and 0xFFFFFFFFL)

    /** One log notification: 3A <quantity> 10, time (s), value. */
    private fun frame(quantity: Int, timeS: Long, value: Long) =
        hex("3A" + String.format("%02X", quantity) + "10" + u32(timeS) + u32(value))

    private val t0 = 1_765_599_960L // seconds, on a minute boundary
    private val min = 60_000L

    @Test
    fun requestLayout() {
        // The example times on Ruuvi's log read page: 0x5D6740ED and 0x5D57FEAD
        assertArrayEquals(hex("3A3A11 5D6740ED 5D57FEAD"), TagLog.request(0x5D6740EDL, 0x5D57FEADL))
        assertEquals(11, TagLog.request(t0, t0 - 3600).size)
    }

    @Test
    fun collectsValuesAndEnds() {
        val c = TagLog.Collector()
        assertEquals(TagLog.Status.MORE, c.accept(hex("05" + "12FC5394C37C0004FFFC040CAC364200CDCBB8334C884F")))
        assertEquals(0, c.values)
        assertEquals(TagLog.Status.MORE, c.accept(frame(0x30, t0, 0x0000098D)))
        assertEquals(TagLog.Status.MORE, c.accept(frame(0x31, t0, 5000)))
        assertEquals(TagLog.Status.MORE, c.accept(frame(0x32, t0, 100_498)))
        assertEquals(TagLog.Status.MORE, c.accept(frame(0x30, t0 + 300, 0xFFFFF8AC)))
        assertEquals(TagLog.Status.MORE, c.accept(frame(0x31, t0 + 300, 0xFFFFFFFF)))
        assertEquals(TagLog.Status.MORE, c.accept(frame(0x32, t0 + 300, 0xFFFFFFFF)))
        assertEquals(TagLog.Status.END, c.accept(hex("3A3A10 FFFFFFFF FFFFFFFF")))
        assertEquals(6, c.values)
        assertEquals(t0 + 300, c.lastS)
        val e = c.entries()
        assertEquals(2, e.size)
        assertEquals(t0 * 1000, e[0].ts)
        assertEquals(24.45, e[0].tempC, 1e-9)
        assertEquals(50.0, e[0].humidity!!, 1e-9)
        assertEquals(1004.98, e[0].pressureHpa!!, 1e-9)
        assertEquals(-18.76, e[1].tempC, 1e-9)
        assertNull(e[1].humidity)
        assertNull(e[1].pressureHpa)
    }

    @Test
    fun errorAndSeveralFramesInOneNotification() {
        assertEquals(TagLog.Status.ERROR, TagLog.Collector().accept(hex("3A3AF0 FFFFFFFF FFFFFFFF")))
        val c = TagLog.Collector()
        val both = frame(0x30, t0, 2000) + frame(0x31, t0, 4000)
        assertEquals(TagLog.Status.MORE, c.accept(both))
        assertEquals(2, c.values)
        assertEquals(TagLog.Status.END, c.accept(frame(0x32, t0, 99_000) + hex("3A3A10 FFFFFFFF FFFFFFFF")))
        assertEquals(1, c.entries().size)
    }

    @Test
    fun dropsZeroImpossibleAndUnfinishedEntries() {
        val c = TagLog.Collector()
        // All zero: left out as in Ruuvi's app
        c.accept(frame(0x30, t0, 0)); c.accept(frame(0x31, t0, 0)); c.accept(frame(0x32, t0, 0))
        // Impossible humidity and temperature
        c.accept(frame(0x30, t0 + 300, 2000)); c.accept(frame(0x31, t0 + 300, 15_000))
        c.accept(frame(0x30, t0 + 600, 9000))
        // Good
        c.accept(frame(0x30, t0 + 900, -1234)); c.accept(frame(0x31, t0 + 900, 8000)); c.accept(frame(0x32, t0 + 900, 101_000))
        // Newest: temperature only so far
        c.accept(frame(0x30, t0 + 1200, 500))
        assertEquals(listOf((t0 + 900) * 1000, (t0 + 1200) * 1000), c.entries().map { it.ts })
        assertEquals(listOf((t0 + 900) * 1000), c.entries(completeOnly = true).map { it.ts })
        // Unknown quantity and other types are ignored
        assertEquals(TagLog.Status.MORE, c.accept(frame(0x40, t0, 1)))
        assertEquals(TagLog.Status.MORE, c.accept(hex("3A3011 00000000 00000000")))
    }

    @Test
    fun findsGaps() {
        val times = longArrayOf(0, min, 2 * min, 12 * min, 23 * min, 24 * min)
        // Exactly 10 minutes is not a gap, 11 is
        assertEquals(listOf(TagLog.Gap(12 * min, 23 * min)), TagLog.gaps(times))
        assertTrue(TagLog.gaps(LongArray(0)).isEmpty())
        assertTrue(TagLog.gaps(longArrayOf(5)).isEmpty())
    }

    @Test
    fun decidesWhenToFetch() {
        val now = 20L * 24 * 3600_000L
        val short = TagLog.Gap(now - 5 * 3600_000L, now - 5 * 3600_000L + 15 * min)
        val long = TagLog.Gap(now - 3 * 3600_000L, now - 2 * 3600_000L)
        assertNull(TagLog.fetchStart(emptyList(), now, 0L, force = true))
        // A short gap alone waits, unless asked
        assertNull(TagLog.fetchStart(listOf(short), now, 0L, force = false))
        assertEquals(short.from - TagLog.START_MARGIN_MS, TagLog.fetchStart(listOf(short), now, 0L, force = true))
        // A long gap starts a fetch from the earliest gap
        assertEquals(short.from - TagLog.START_MARGIN_MS, TagLog.fetchStart(listOf(short, long), now, 0L, force = false))
        // Gaps that a successful fetch covered are not fetched again
        assertNull(TagLog.fetchStart(listOf(short, long), now, long.to + 1, force = false))
        assertEquals(long.from - TagLog.START_MARGIN_MS, TagLog.fetchStart(listOf(short, long), now, short.to, force = false))
        // Beyond the tag's memory: only the part inside it
        val old = TagLog.Gap(now - TagLog.MEMORY_MS - 3600_000L, now - TagLog.MEMORY_MS + 3600_000L)
        assertEquals(now - TagLog.MEMORY_MS, TagLog.fetchStart(listOf(old), now, 0L, force = false))
        assertNull(TagLog.fetchStart(listOf(TagLog.Gap(0, 3600_000L)), now, 0L, force = true))
    }

    @Test
    fun storesOnlyInsideGaps() {
        val base = t0 * 1000
        // Heard every minute until 0 min, then nothing until 60 min, then every minute again
        val times = (longArrayOf(-2 * min, -min, 0) + longArrayOf(60 * min, 61 * min)).map { base + it }.toLongArray()
        // The tag's memory: every 5 minutes at 30 s past the minute, from before the gap to after it
        val entries = (-10..70 step 5).map { m ->
            TagLog.Entry(base + m * min + 30_000, 1.0 + m, 80.0, 1000.0)
        }
        val rows = TagLog.toStore(entries, times)
        // The entry 30 s after the last reading is too close; every 5 minutes after that until 55 min
        assertEquals((5..55 step 5).map { base + it * min }, rows.map { it.ts })
        assertEquals(6.0, rows.first().tempC, 1e-9)
        // Nothing outside the gap: before it, after it or past the newest reading
        assertTrue(rows.all { it.ts > base && it.ts < base + 60 * min })
        // Run again with the rows stored: nothing more
        val after = (times.toList() + rows.map { it.ts }).sorted().toLongArray()
        assertTrue(TagLog.toStore(entries, after).isEmpty())
        assertTrue(TagLog.gaps(after).isEmpty())
    }

    @Test
    fun clearanceAtTheEdges() {
        val base = t0 * 1000
        val times = longArrayOf(base, base + 30 * min)
        val e = { m: Long -> TagLog.Entry(base + m, 0.5, null, null) }
        val rows = TagLog.toStore(listOf(e(3 * min), e(2 * min + 59_000), e(27 * min), e(27 * min + 30_000)), times)
        // 3 min exactly is far enough; 2 min 59 s floors to 2 min; 27 min 30 s floors to 27 min (one a minute)
        assertEquals(listOf(base + 3 * min, base + 27 * min), rows.map { it.ts })
    }

    @Test
    fun firmwareVersions() {
        assertEquals(true, TagLog.supportsLog("3.28.12"))
        assertEquals(true, TagLog.supportsLog("Ruuvi FW v3.31.1+default"))
        assertEquals(true, TagLog.supportsLog("v3.29.0"))
        assertEquals(true, TagLog.supportsLog("4.0.0"))
        assertEquals(false, TagLog.supportsLog("v3.28.11"))
        assertEquals(false, TagLog.supportsLog("2.5.9"))
        assertNull(TagLog.supportsLog("Ruuvi FW"))
    }

    /** Memory entries use the same shared limits as advertisements; a missing value is allowed. */
    @Test
    fun memoryLimitsMatchSharedFile() {
        fun lim(key: String) = SharedVectors.json.getJSONObject("limits").getDouble(key)
        val e = 0.01
        assertNull(Plausible.checkValues(lim("tempMinC"), null, null))
        assertNotNull(Plausible.checkValues(lim("tempMinC") - e, null, null))
        assertNull(Plausible.checkValues(lim("tempMaxC"), 50.0, 1000.0))
        assertNotNull(Plausible.checkValues(lim("tempMaxC") + e, 50.0, 1000.0))
        assertNull(Plausible.checkValues(0.0, lim("humidityMax"), null))
        assertNotNull(Plausible.checkValues(0.0, lim("humidityMax") + e, null))
        assertNotNull(Plausible.checkValues(0.0, lim("humidityMin") - e, null))
        assertNull(Plausible.checkValues(0.0, null, lim("pressureMinHpa")))
        assertNotNull(Plausible.checkValues(0.0, null, lim("pressureMinHpa") - e))
        assertNotNull(Plausible.checkValues(0.0, null, lim("pressureMaxHpa") + e))
        assertNotNull(Plausible.checkValues(Double.NaN, null, null))
        assertFalse(Plausible.checkValues(-30.0, 90.0, 990.0) != null)
    }
}
