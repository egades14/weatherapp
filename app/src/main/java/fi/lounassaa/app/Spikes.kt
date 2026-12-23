package fi.lounassaa.app

/**
 * Readings that are not the place's temperature. Short jumps in a temperature series, for example when a sensor is carried past a warm room: a
 * reading is a spike when it differs from the median of the readings within 30 minutes on both
 * sides by more than max(1.5 °C, 3 × the spread around that median). A jump that lasts longer than
 * about half the window, or a real change that stays, moves the median with it and is kept.
 * Readings with fewer than 3 neighbours on either side are not judged (the newest 30 minutes wait
 * until the readings after them exist). No Android code here, so it is unit tested; SpikeFilter
 * marks the rows (readings.spike), and the charts, history and lowest/highest leave them out.
 */
object Spikes {
    const val HALF_WINDOW_MS = 30 * 60_000L
    const val MIN_DEV_C = 1.5
    const val K = 3.0
    const val MIN_SIDE = 3

    /** Flags for indices [from] until [to] of the series [ts] (sorted, ms) and [v]. */
    fun flags(ts: LongArray, v: DoubleArray, from: Int = 0, to: Int = ts.size): BooleanArray {
        val out = BooleanArray(maxOf(0, to - from))
        var lo = 0
        var hi = 0
        val buf = DoubleArray(ts.size)
        for (i in from until to) {
            while (ts[i] - ts[lo] > HALF_WINDOW_MS) lo++
            if (hi < i) hi = i
            while (hi + 1 < ts.size && ts[hi + 1] - ts[i] <= HALF_WINDOW_MS) hi++
            if (i - lo < MIN_SIDE || hi - i < MIN_SIDE) continue
            val n = hi - lo + 1
            for (j in 0 until n) buf[j] = v[lo + j]
            java.util.Arrays.sort(buf, 0, n)
            val med = median(buf, n)
            for (j in 0 until n) buf[j] = Math.abs(v[lo + j] - med)
            java.util.Arrays.sort(buf, 0, n)
            val mad = median(buf, n)
            out[i - from] = Math.abs(v[i] - med) > maxOf(MIN_DEV_C, K * 1.4826 * mad)
        }
        return out
    }

    private fun median(a: DoubleArray, n: Int): Double = if (n % 2 == 1) a[n / 2] else (a[n / 2 - 1] + a[n / 2]) / 2

    // ---- Excursions: a sensor taken somewhere else for up to 8 hours (a car, a sauna) ----

    /** A jump: the 15-minute median after a reading differs from the 15 minutes before by this much. */
    const val JUMP_C = 6.0
    const val JUMP_WINDOW_MS = 15 * 60_000L
    /** An excursion lasts at most this long; a longer change is taken as real. */
    const val MAX_EXCURSION_MS = 8 * 3600_000L
    /** Back where it was: within max(3 °C, half the first jump) of the level before it. */
    const val RETURN_MIN_C = 3.0

    /** [depart]: first reading off the old level; [arrive]: first reading at the new level. */
    private class Jump(val i: Int, val size: Double, val before: Double, val after: Double, val depart: Int, val arrive: Int)

    /** How close to a level counts as being at it, when finding where a jump starts and ends. */
    private const val LEVEL_C = 1.5

    /**
     * Flags readings during an excursion: an abrupt jump (at least [JUMP_C] between the 15 minutes
     * before and after) followed within [MAX_EXCURSION_MS] by an abrupt jump the other way that
     * brings the readings back near the level before the first one. Weather does not change that
     * abruptly and back; a sensor carried into a car or indoors and back does. A sensor moved for
     * good, or for longer than 8 hours, is kept.
     */
    fun excursions(ts: LongArray, v: DoubleArray): BooleanArray {
        val out = BooleanArray(ts.size)
        val jumps = jumps(ts, v)
        var k = 0
        while (k < jumps.size) {
            val a = jumps[k]
            val tol = maxOf(RETURN_MIN_C, Math.abs(a.size) / 2)
            var back = -1
            for (m in k + 1 until jumps.size) {
                val b = jumps[m]
                if (ts[b.i] - ts[a.i] > MAX_EXCURSION_MS) break
                if (Math.signum(b.size) != Math.signum(a.size) && Math.abs(b.after - a.before) <= tol) {
                    back = m
                    break
                }
            }
            if (back < 0) {
                k++
                continue
            }
            for (j in jumps[k].depart until jumps[back].arrive) out[j] = true
            k = back + 1
        }
        return out
    }

    /** One jump per cluster of readings where the before/after medians differ by at least [JUMP_C]. */
    private fun jumps(ts: LongArray, v: DoubleArray): List<Jump> {
        val n = ts.size
        val size = DoubleArray(n)
        val before = DoubleArray(n)
        val after = DoubleArray(n)
        val ok = BooleanArray(n)
        val buf = DoubleArray(n)
        var lo = 0
        var hi = 0
        for (i in 0 until n) {
            while (ts[i] - ts[lo] > JUMP_WINDOW_MS) lo++
            if (hi < i) hi = i
            while (hi + 1 < n && ts[hi + 1] - ts[i] < JUMP_WINDOW_MS) hi++
            // before: [lo, i), after: [i, hi]
            if (i - lo < MIN_SIDE || hi - i + 1 < MIN_SIDE) continue
            for (j in lo until i) buf[j - lo] = v[j]
            java.util.Arrays.sort(buf, 0, i - lo)
            before[i] = median(buf, i - lo)
            for (j in i..hi) buf[j - i] = v[j]
            java.util.Arrays.sort(buf, 0, hi - i + 1)
            after[i] = median(buf, hi - i + 1)
            size[i] = after[i] - before[i]
            ok[i] = Math.abs(size[i]) >= JUMP_C
        }
        val out = ArrayList<Jump>()
        var i = 0
        while (i < n) {
            if (!ok[i]) {
                i++
                continue
            }
            var best = i
            var e = i
            while (e + 1 < n && ok[e + 1] && Math.signum(size[e + 1]) == Math.signum(size[i])) {
                e++
                if (Math.abs(size[e]) > Math.abs(size[best])) best = e
            }
            // The medians differ over a stretch; the jump itself is where the readings leave the old level
            var depart = i
            while (depart < n - 1 && Math.abs(v[depart] - before[best]) <= LEVEL_C) depart++
            var arrive = i
            while (arrive < n - 1 && Math.abs(v[arrive] - after[best]) > LEVEL_C) arrive++
            out.add(Jump(best, size[best], before[best], after[best], depart, arrive))
            i = e + 1
        }
        return out
    }

    /** Both kinds; what SpikeFilter marks. */
    fun all(ts: LongArray, v: DoubleArray): BooleanArray {
        val a = flags(ts, v)
        val b = excursions(ts, v)
        return BooleanArray(ts.size) { a[it] || b[it] }
    }
}
