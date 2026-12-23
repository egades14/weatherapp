package fi.lounassaa.app

/**
 * ONE-TIME: works out from the measurements when the outdoor and indoor sensors swapped places, so
 * that the rows stored before readings.role existed (database version 8) get the right role.
 * Before version 8 the charts showed each sensor's whole history under its current role, and after
 * the move in December 2026 the sensors' places were the other way round.
 *
 * REMOVE: this file, RoleFixTest and the call in Db.onUpgrade can be deleted on 27.12.2026 or any
 * time after that, once the next version is done (CLAUDE.md, Ylläpito). Db.onUpgrade then gives the
 * old rows the current roles, as it does now when no swap is found.
 *
 * How: both sensors' temperatures in 10-minute means. Where the current indoor sensor is clearly
 * (at least 5 °C) warmer than the current outdoor one for at least an hour, the roles were as now;
 * where it is clearly colder for an hour, the other way round. Between a stretch of one kind and a
 * stretch of the other (for example hours with both sensors in the same room) the role is left
 * empty, because neither sensor measured outdoors or indoors for sure. Only the last 45 days are
 * looked at: in summer the outdoor sensor can be warmer than indoors for hours.
 */
object RoleFix {
    enum class State { CURRENT, SWAPPED, NONE }

    /** [from] inclusive, [to] exclusive, ms. The first starts at Long.MIN_VALUE and the last ends at Long.MAX_VALUE. */
    data class Segment(val from: Long, val to: Long, val state: State)

    const val BUCKET_MS = 10 * 60_000L
    const val CLEAR_C = 5.0
    const val SUSTAIN = 6
    const val WINDOW_MS = 45L * 24 * 3600_000L

    /**
     * Segments of the time line; [out] and [ind] are (ms, °C) of the sensors that are now the outdoor
     * and indoor sensor. One CURRENT segment covering everything when no swap shows in the data.
     */
    fun segments(out: List<Pair<Long, Double>>, ind: List<Pair<Long, Double>>, now: Long): List<Segment> {
        val all = listOf(Segment(Long.MIN_VALUE, Long.MAX_VALUE, State.CURRENT))
        val since = now - WINDOW_MS
        fun means(s: List<Pair<Long, Double>>): Map<Long, Double> = s.filter { it.first >= since }
            .groupBy { Math.floorDiv(it.first, BUCKET_MS) }
            .mapValues { (_, v) -> v.sumOf { it.second } / v.size }
        val o = means(out)
        val i = means(ind)
        val buckets = o.keys.intersect(i.keys).sorted()
        // Sign per bucket: +1 indoor clearly warmer (as now), -1 clearly colder (swapped), 0 unclear
        val sign = buckets.map { b ->
            val d = i.getValue(b) - o.getValue(b)
            if (d >= CLEAR_C) 1 else if (d <= -CLEAR_C) -1 else 0
        }
        // Sustained runs: at least SUSTAIN buckets in a row with the same non-zero sign
        data class Run(val first: Int, val last: Int, val state: State)
        val runs = ArrayList<Run>()
        var k = 0
        while (k < sign.size) {
            if (sign[k] == 0) { k++; continue }
            var e = k
            while (e + 1 < sign.size && sign[e + 1] == sign[k]) e++
            if (e - k + 1 >= SUSTAIN) runs.add(Run(k, e, if (sign[k] > 0) State.CURRENT else State.SWAPPED))
            k = e + 1
        }
        if (runs.none { it.state == State.SWAPPED }) return all
        // Between runs of the same state that state; between different states nothing; outside the
        // first and last run the state of that run.
        val out2 = ArrayList<Segment>()
        fun start(idx: Int) = buckets[idx] * BUCKET_MS
        fun end(idx: Int) = (buckets[idx] + 1) * BUCKET_MS
        var from = Long.MIN_VALUE
        for ((n, r) in runs.withIndex()) {
            val next = runs.getOrNull(n + 1)
            if (next == null) {
                out2.add(Segment(from, Long.MAX_VALUE, r.state))
            } else if (next.state == r.state) {
                continue
            } else {
                out2.add(Segment(from, end(r.last), r.state))
                out2.add(Segment(end(r.last), start(next.first), State.NONE))
                from = start(next.first)
            }
        }
        return out2.filter { it.to > it.from }
    }
}
