package fi.lounassaa.app

/**
 * Short jumps in a temperature series, for example when a sensor is carried past a warm room: a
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
}
