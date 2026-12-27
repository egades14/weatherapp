package fi.lounassaa.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One outdoor reading for the web page (role 1; indoor readings are never shared). */
data class ShareRow(
    val ts: Long, val role: Int, val temp: Double, val hum: Double, val pres: Double,
    val volt: Double?, val rssi: Int?,
)

/** One outdoor hour for the web page's history: [hour] is the hour's start (ms); null where nothing was measured. */
data class HourRow(val hour: Long, val avg: Double?, val min: Double?, val max: Double?, val rain: Double?)

/** The web page share (WebShare): the pure, unit tested parts. */
object WebShareMath {
    /** A fixed id in place of the outdoor sensor's address: the series stays whole when the sensor is changed. */
    const val OUT_ID = "00:00:00:00:00:01"

    /** The web app's address with the page key: …/exec?k=KEY. */
    fun viewUrl(base: String, key: String): String {
        val b = base.trim()
        return b + (if (b.contains('?')) "&" else "?") + "k=" + key
    }

    /** One summary row [day, min, max, mean] with two decimals; the mean kept between min and max. */
    fun summaryRow(day: LocalDate, min: Double, max: Double, mean: Double): List<Any> {
        fun r(v: Double) = Math.round(v * 100) / 100.0
        val lo = r(min)
        val hi = r(max)
        return listOf(day.toString(), lo, hi, r(mean).coerceIn(lo, hi))
    }

    /** Where to start after a pause: the newest row sent, but at most [maxBackMs] back from [now]. */
    fun startFrom(sent: Long, now: Long, maxBackMs: Long): Long = maxOf(sent, now - maxBackMs)

    const val HOUR = 3_600_000L

    /**
     * Finished hours [from]…[to] (hour starts) from hourly buckets (timestamp at the bucket's middle, as
     * Db.roleBuckets gives them) and observed rain (timestamp at the hour's end, as Db.rainHours).
     */
    fun hourRows(buckets: List<Bucket>, rain: List<Pair<Long, Double>>, from: Long, to: Long): List<HourRow> {
        val temps = buckets.associateBy { it.ts - HOUR / 2 }
        val mm = rain.associate { it.first - HOUR to it.second }
        return (temps.keys + mm.keys)
            .filter { it >= from && it + HOUR <= to }
            .toSortedSet()
            .map { h ->
                val b = temps[h]
                HourRow(h, b?.avg, b?.min, b?.max, mm[h])
            }
    }

    /** Readings as means of [stepMs] (timestamp at the middle): a lighter curve for the page. */
    fun thin(points: List<Pair<Long, Double>>, stepMs: Long): List<Pair<Long, Double>> =
        points.groupBy { it.first / stepMs }.toSortedMap()
            .map { (b, ps) -> b * stepMs + stepMs / 2 to ps.sumOf { it.second } / ps.size }

    /**
     * The night whose lowest the day view shows: before 09 the night going on (18 yesterday → now,
     * "Tämä yö alin"), from 09 on the night that ended (18 yesterday → 09 today, "Viime yö alin").
     */
    fun nightWindow(now: Long, zone: ZoneId = ZoneId.systemDefault()): Triple<Long, Long, String> {
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val day = t.toLocalDate()
        val from = day.minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        return if (t.hour < 9) Triple(from, now, "Tämä yö alin")
        else Triple(from, day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(), "Viime yö alin")
    }

    /**
     * Where the hourly history continues: from the first measured hour at first, later a few hours before
     * the next unsent one ([sent]), so rain observed late reaches the page too. No 10-day limit: the
     * tablet keeps all its history.
     */
    fun hoursFrom(sent: Long, first: Long): Long {
        val start = if (sent > 0L) sent - 3 * HOUR else first
        return start - Math.floorMod(start, HOUR)
    }
}
