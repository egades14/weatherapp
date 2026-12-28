package fi.lounassaa.app

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.cos

/** A rain bar in the history chart: [start]…[end] ms and the amount in mm. */
data class RainBar(val start: Long, val end: Long, val mm: Double)

/** Observed rain (Rain): the pure, unit tested parts. */
object RainMath {
    const val HOUR = 3600_000L
    /** FMI gives at most a week of observations per query; a little less, to be safe. */
    const val CHUNK = 6 * 86_400_000L

    /** One hour's rain at a station; [ts] is the end of the hour. */
    data class Obs(val lat: Double, val lon: Double, val ts: Long, val mm: Double)

    /**
     * The hourly query (r_1h, the rain of the hour ending at each full hour) for all stations in a box
     * around the place: [span] degrees of latitude each way, twice that of longitude.
     */
    fun url(lat: Double, lon: Double, span: Double, from: Long, to: Long): String {
        val a = Instant.ofEpochMilli(from).truncatedTo(ChronoUnit.HOURS)
        val b = Instant.ofEpochMilli(to).truncatedTo(ChronoUnit.HOURS)
        fun f(v: Double) = String.format(java.util.Locale.ROOT, "%.2f", v)
        return "https://opendata.fmi.fi/wfs?service=WFS&version=2.0.0&request=getFeature" +
            "&storedquery_id=fmi::observations::weather::simple&timestep=60&parameters=r_1h" +
            "&bbox=${f(lon - 2 * span)},${f(lat - span)},${f(lon + 2 * span)},${f(lat + span)}" +
            "&starttime=$a&endtime=$b"
    }

    /** FMI values → hourly amounts. A negative amount (no rain) counts as 0. */
    fun observations(values: List<Fmi.Value>): List<Obs> =
        values.filter { it.param == "r_1h" }.map { Obs(it.lat, it.lon, it.ts, maxOf(0.0, it.value)) }

    /** The amounts of the station nearest the place that measured any; empty if none did. */
    fun nearest(obs: List<Obs>, lat: Double, lon: Double): List<Obs> {
        val st = obs.map { it.lat to it.lon }.distinct().minByOrNull { dist2(it.first, it.second, lat, lon) }
            ?: return emptyList()
        return obs.filter { it.lat == st.first && it.lon == st.second }.sortedBy { it.ts }
    }

    private fun dist2(a: Double, b: Double, c: Double, d: Double): Double {
        val dx = (b - d) * cos(Math.toRadians((a + c) / 2))
        return (a - c) * (a - c) + dx * dx
    }

    /**
     * The next older piece to fetch when filling the past: up to [CHUNK] ending at [doneFrom] (the
     * oldest time fetched so far), not before [first] (the first measurement). Null when done.
     */
    fun nextChunk(doneFrom: Long, first: Long): Pair<Long, Long>? {
        val start = maxOf(first - HOUR, doneFrom - CHUNK)
        return if (start >= doneFrom) null else start to doneFrom
    }

    /** Bars for the chart: one per hour, or with [daily] one per calendar day (the day's sum). */
    fun bars(hours: List<Pair<Long, Double>>, daily: Boolean, zone: ZoneId = ZoneId.systemDefault()): List<RainBar> {
        if (!daily) return hours.map { (ts, mm) -> RainBar(ts - HOUR, ts, mm) }
        return hours.groupBy { Instant.ofEpochMilli(it.first - HOUR).atZone(zone).toLocalDate() }
            .toSortedMap()
            .map { (day, hs) ->
                RainBar(
                    day.atStartOfDay(zone).toInstant().toEpochMilli(),
                    day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                    hs.sumOf { it.second },
                )
            }
    }

    /** The top of the rain scale (mm): at least 2 mm an hour or 10 mm a day, rounded up to 1, 2 or 5 × 10ⁿ. */
    fun scaleTop(peak: Double, daily: Boolean): Double {
        val min = if (daily) 10.0 else 2.0
        if (peak <= min) return min
        var step = 1.0
        while (true) {
            for (m in doubleArrayOf(1.0, 2.0, 5.0)) if (m * step >= peak) return m * step
            step *= 10
        }
    }

    /**
     * The mean outdoor temperature of the hour ending at [end] (ms), from the readings [measured], else
     * the forecast-then [past] nearest the hour's middle, else NaN. Gives observed rain its type
     * (water, sleet, snow) by the same temperature rule as a forecast without a symbol (build 145).
     */
    fun hourTemp(measured: List<Pair<Long, Double>>, past: List<Pair<Long, Double>>, end: Long): Double {
        val from = end - 3_600_000L
        val inHour = measured.filter { it.first > from && it.first <= end }
        if (inHour.isNotEmpty()) return inHour.sumOf { it.second } / inHour.size
        val mid = from + 1_800_000L
        return past.filter { kotlin.math.abs(it.first - mid) <= 1_800_000L }.minByOrNull { kotlin.math.abs(it.first - mid) }?.second ?: Double.NaN
    }
}
