package fi.lounassaa.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

enum class SunState { NORMAL, POLAR_NIGHT, MIDNIGHT_SUN }

data class SunDay(val date: LocalDate, val state: SunState, val rise: Instant?, val set: Instant?) {
    val lengthMinutes: Long
        get() = when (state) {
            SunState.POLAR_NIGHT -> 0
            SunState.MIDNIGHT_SUN -> 24 * 60
            SunState.NORMAL -> if (rise != null && set != null) (set.toEpochMilli() - rise.toEpochMilli()) / 60_000 else 0
        }
}

/**
 * Sunrise and sunset on the device (NOAA solar calculator algorithm, upper limb with refraction,
 * zenith 90.833°). Handles polar night and midnight sun.
 */
object Sun {
    private const val ZENITH = 90.833

    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)
    private fun julianCentury(jd: Double) = (jd - 2451545.0) / 36525.0

    private fun geomMeanLong(t: Double): Double {
        var l = 280.46646 + t * (36000.76983 + t * 0.0003032)
        l %= 360.0
        return if (l < 0) l + 360 else l
    }

    private fun geomMeanAnomaly(t: Double) = 357.52911 + t * (35999.05029 - 0.0001537 * t)
    private fun eccentricity(t: Double) = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)

    private fun eqOfCenter(t: Double): Double {
        val m = rad(geomMeanAnomaly(t))
        return sin(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2 * m) * (0.019993 - 0.000101 * t) + sin(3 * m) * 0.000289
    }

    private fun apparentLong(t: Double): Double {
        val trueLong = geomMeanLong(t) + eqOfCenter(t)
        return trueLong - 0.00569 - 0.00478 * sin(rad(125.04 - 1934.136 * t))
    }

    private fun obliquity(t: Double): Double {
        val seconds = 21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))
        val e0 = 23.0 + (26.0 + seconds / 60.0) / 60.0
        return e0 + 0.00256 * cos(rad(125.04 - 1934.136 * t))
    }

    private fun declination(t: Double) = deg(asin(sin(rad(obliquity(t))) * sin(rad(apparentLong(t)))))

    /** Equation of time in minutes. */
    private fun equationOfTime(t: Double): Double {
        val eps = obliquity(t)
        val l0 = rad(geomMeanLong(t))
        val e = eccentricity(t)
        val m = rad(geomMeanAnomaly(t))
        var y = tan(rad(eps) / 2)
        y *= y
        val et = y * sin(2 * l0) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * l0) -
            0.5 * y * y * sin(4 * l0) - 1.25 * e * e * sin(2 * m)
        return deg(et) * 4.0
    }

    /** cos of the hour angle; > 1: sun stays below the horizon, < -1: stays above. */
    private fun hourAngleArg(lat: Double, dec: Double, zenith: Double): Double =
        cos(rad(zenith)) / (cos(rad(lat)) * cos(rad(dec))) - tan(rad(lat)) * tan(rad(dec))

    /** Minutes after 00:00 UTC of [jd0] (Julian day at 0h UTC), or null when the event does not happen. */
    private fun eventUtc(jd0: Double, lat: Double, lon: Double, rising: Boolean, zenith: Double): Double? {
        var minutes = 720.0 - 4.0 * lon
        repeat(3) {
            val t = julianCentury(jd0 + minutes / 1440.0)
            val arg = hourAngleArg(lat, declination(t), zenith)
            if (arg > 1.0 || arg < -1.0) return null
            val ha = deg(acos(arg)) * if (rising) 1 else -1
            minutes = 720.0 - 4.0 * (lon + ha) - equationOfTime(t)
        }
        return minutes
    }

    /** The sun's elevation in degrees (geometric, no refraction) at [ms] for [lat], [lon]. */
    fun elevation(ms: Long, lat: Double, lon: Double): Double {
        val t = julianCentury(ms / 86_400_000.0 + 2440587.5)
        val dec = declination(t)
        val minutesUtc = Math.floorMod(ms, 86_400_000L) / 60_000.0
        val ha = (minutesUtc + equationOfTime(t) + 4 * lon) / 4 - 180
        val cosZ = sin(rad(lat)) * sin(rad(dec)) + cos(rad(lat)) * cos(rad(dec)) * cos(rad(ha))
        return 90 - deg(acos(cosZ.coerceIn(-1.0, 1.0)))
    }

    fun day(date: LocalDate, lat: Double, lon: Double): SunDay {
        val jd0 = date.toEpochDay() + 2440587.5
        val noon = julianCentury(jd0 + (720.0 - 4.0 * lon) / 1440.0)
        val arg = hourAngleArg(lat, declination(noon), ZENITH)
        if (arg > 1.0) return SunDay(date, SunState.POLAR_NIGHT, null, null)
        if (arg < -1.0) return SunDay(date, SunState.MIDNIGHT_SUN, null, null)
        val midnightUtc = date.toEpochDay() * 86_400_000L
        fun at(min: Double?) = min?.let { Instant.ofEpochMilli(midnightUtc + (it * 60_000).toLong()) }
        return SunDay(date, SunState.NORMAL, at(eventUtc(jd0, lat, lon, true, ZENITH)), at(eventUtc(jd0, lat, lon, false, ZENITH)))
    }

    /** First date after [from] (within [maxDays]) whose state is [state], or null. */
    fun nextState(from: LocalDate, state: SunState, lat: Double, lon: Double, maxDays: Int = 366): LocalDate? {
        for (i in 1..maxDays) {
            val d = from.plusDays(i.toLong())
            if (day(d, lat, lon).state == state) return d
        }
        return null
    }

    /** First date after [from] whose state differs from [state]. */
    fun stateEnds(from: LocalDate, state: SunState, lat: Double, lon: Double, maxDays: Int = 120): LocalDate? {
        for (i in 1..maxDays) {
            val d = from.plusDays(i.toLong())
            if (day(d, lat, lon).state != state) return d
        }
        return null
    }

    /** Within 91 days (about three months) of the winter solstice, 21 December. */
    fun isWinterHalf(d: LocalDate): Boolean {
        val days = listOf(d.year - 1, d.year).minOf { y ->
            abs(java.time.temporal.ChronoUnit.DAYS.between(LocalDate.of(y, 12, 21), d))
        }
        return days <= 91
    }

    private fun dm(d: LocalDate) = "${d.dayOfMonth}.${d.monthValue}."

    private fun dur(min: Long): String {
        val h = min / 60
        val m = min % 60
        return if (h == 0L) "$m min" else "$h h $m min"
    }

    /** Header line, e.g. "Aurinko 10.17–14.02 · päivän pituus 3 h 45 min (−9 min) · kaamos alkaa 14.12." */
    fun headerText(today: LocalDate, lat: Double, lon: Double, zone: ZoneId): String {
        val d = day(today, lat, lon)
        val y = day(today.minusDays(1), lat, lon)
        val hhmm = java.time.format.DateTimeFormatter.ofPattern("H.mm").withZone(zone)
        val parts = ArrayList<String>()
        when (d.state) {
            SunState.POLAR_NIGHT -> {
                parts += "Kaamos"
                stateEnds(today, SunState.POLAR_NIGHT, lat, lon)?.let { parts += "aurinko nousee ${dm(it)}" }
            }
            SunState.MIDNIGHT_SUN -> {
                parts += "Yötön yö"
                stateEnds(today, SunState.MIDNIGHT_SUN, lat, lon)?.let { parts += "aurinko laskee ${dm(it)}" }
            }
            SunState.NORMAL -> {
                val rise = d.rise?.let { hhmm.format(it) } ?: "–"
                val set = d.set?.let { hhmm.format(it) } ?: "–"
                parts += "Aurinko $rise–$set"
                val diff = d.lengthMinutes - y.lengthMinutes
                val sign = if (diff < 0) "−" else "+"
                parts += "päivän pituus ${dur(d.lengthMinutes)} ($sign${abs(diff)} min)"
                val pn = nextState(today, SunState.POLAR_NIGHT, lat, lon, 45)
                val ms = nextState(today, SunState.MIDNIGHT_SUN, lat, lon, 45)
                if (pn != null) parts += "kaamos alkaa ${dm(pn)}"
                else if (ms != null) parts += "yötön yö alkaa ${dm(ms)}"
            }
        }
        return parts.joinToString(" · ")
    }

    /** Periods when the sun is below the horizon within [start, end], for shading the chart. */
    fun darkIntervals(start: Long, end: Long, lat: Double, lon: Double, zone: ZoneId): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var date = Instant.ofEpochMilli(start).atZone(zone).toLocalDate().minusDays(1)
        val last = Instant.ofEpochMilli(end).atZone(zone).toLocalDate().plusDays(1)
        while (!date.isAfter(last)) {
            val d0 = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val d1 = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val s = day(date, lat, lon)
            when (s.state) {
                SunState.POLAR_NIGHT -> out += d0 to d1
                SunState.MIDNIGHT_SUN -> {}
                SunState.NORMAL -> {
                    s.rise?.let { out += d0 to it.toEpochMilli() }
                    s.set?.let { out += it.toEpochMilli() to d1 }
                }
            }
            date = date.plusDays(1)
        }
        return out.mapNotNull { (a, b) ->
            val a2 = maxOf(a, start)
            val b2 = minOf(b, end)
            if (b2 > a2) a2 to b2 else null
        }
    }

    /** Sunrise (true) and sunset (false) instants within [start, end]. */
    fun events(start: Long, end: Long, lat: Double, lon: Double, zone: ZoneId): List<Pair<Long, Boolean>> {
        val out = ArrayList<Pair<Long, Boolean>>()
        var date = Instant.ofEpochMilli(start).atZone(zone).toLocalDate().minusDays(1)
        val last = Instant.ofEpochMilli(end).atZone(zone).toLocalDate().plusDays(1)
        while (!date.isAfter(last)) {
            val s = day(date, lat, lon)
            s.rise?.toEpochMilli()?.let { if (it in start..end) out += it to true }
            s.set?.toEpochMilli()?.let { if (it in start..end) out += it to false }
            date = date.plusDays(1)
        }
        return out.sortedBy { it.first }
    }
}
