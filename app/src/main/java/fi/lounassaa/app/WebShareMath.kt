package fi.lounassaa.app

import java.time.LocalDate

/** One outdoor reading for the web page (role 1; indoor readings are never shared). */
data class ShareRow(
    val ts: Long, val role: Int, val temp: Double, val hum: Double, val pres: Double,
    val volt: Double?, val rssi: Int?,
)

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
}
