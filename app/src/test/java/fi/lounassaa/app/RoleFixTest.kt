package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** ONE-TIME, removable with RoleFix (see there). */
class RoleFixTest {
    private val h = 3600_000L
    private val now = 1_766_000_000_000L - 1_766_000_000_000L % RoleFix.BUCKET_MS

    /** Readings every minute from [from] to [to] (ms) with temperature [t]. */
    private fun series(vararg parts: Triple<Long, Long, Double>) = parts.flatMap { (from, to, t) ->
        (from until to step 60_000L).map { it to t }
    }

    @Test
    fun noSwapKeepsCurrentRoles() {
        val out = series(Triple(now - 48 * h, now, -8.0))
        val ind = series(Triple(now - 48 * h, now, 21.0))
        assertEquals(listOf(RoleFix.Segment(Long.MIN_VALUE, Long.MAX_VALUE, RoleFix.State.CURRENT)), RoleFix.segments(out, ind, now))
        assertEquals(1, RoleFix.segments(emptyList(), ind, now).size)
    }

    @Test
    fun swapWithHoursInTheSameRoom() {
        // Until -30 h: the current outdoor sensor was indoors (21 °C) and the indoor one outdoors (-6 °C).
        // -30…-26 h: both in the same room. Since -26 h: as now.
        val swapEnd = now - 30 * h
        val newStart = now - 26 * h
        val out = series(Triple(now - 72 * h, swapEnd, 21.0), Triple(swapEnd, newStart, 19.0), Triple(newStart, now, -7.0))
        val ind = series(Triple(now - 72 * h, swapEnd, -6.0), Triple(swapEnd, newStart, 20.0), Triple(newStart, now, 22.0))
        val s = RoleFix.segments(out, ind, now)
        assertEquals(
            listOf(
                RoleFix.Segment(Long.MIN_VALUE, swapEnd, RoleFix.State.SWAPPED),
                RoleFix.Segment(swapEnd, newStart, RoleFix.State.NONE),
                RoleFix.Segment(newStart, Long.MAX_VALUE, RoleFix.State.CURRENT),
            ),
            s
        )
    }

    @Test
    fun shortWarmSpellsDoNotCount() {
        // A 40-minute stretch where outdoors is warmer than indoors is not a swap
        val out = series(Triple(now - 24 * h, now - 10 * h, -2.0), Triple(now - 10 * h, now - 10 * h + 40 * 60_000L, 30.0),
            Triple(now - 10 * h + 40 * 60_000L, now, -2.0))
        val ind = series(Triple(now - 24 * h, now, 21.0))
        assertEquals(1, RoleFix.segments(out, ind, now).size)
        assertEquals(RoleFix.State.CURRENT, RoleFix.segments(out, ind, now)[0].state)
    }

    @Test
    fun onlyTheLast45DaysCount() {
        // A "swap" 60 days ago (a hot summer) is outside the window
        val old = now - 60 * 24 * h
        val out = series(Triple(old, old + 5 * h, 30.0), Triple(now - 24 * h, now, -5.0))
        val ind = series(Triple(old, old + 5 * h, 22.0), Triple(now - 24 * h, now, 21.0))
        assertEquals(1, RoleFix.segments(out, ind, now).size)
    }
}
