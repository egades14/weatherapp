package fi.lounassaa.app

import java.time.LocalDate

/** One reading for the web page: role 1 outdoor, 2 indoor. */
data class ShareRow(
    val ts: Long, val role: Int, val temp: Double, val hum: Double, val pres: Double,
    val volt: Double?, val rssi: Int?,
)

/** The web page share (WebShare): the pure, unit tested parts. */
object WebShareMath {
    /** Fixed ids in place of the sensors' addresses: the series stay whole when a sensor is changed. */
    const val OUT_ID = "00:00:00:00:00:01"
    const val IN_ID = "00:00:00:00:00:02"

    fun roleId(role: Int): String = if (role == Db.ROLE_IN) IN_ID else OUT_ID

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
