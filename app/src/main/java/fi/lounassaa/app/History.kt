package fi.lounassaa.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** One time bucket of readings: mean, lowest and highest. */
data class Bucket(val ts: Long, val avg: Double, val min: Double, val max: Double)

/** History shown in the charts instead of the 24 + 24 h view. */
class HistoryData(
    val start: Long,
    val end: Long,
    val label: String,
    val outdoor: List<Bucket>,
    val indoor: List<Bucket>,
    val bucketMs: Long,
    val dark: List<Pair<Long, Long>>,
)

/**
 * History range: last 7, 30 or 365 days, or a chosen date range. Saved as text in the preferences:
 * "7", "30", "365" or "c:<first epoch day>:<last epoch day>".
 */
object History {
    private val FI = Locale("fi", "FI")
    private const val POINTS = 420
    private val MONTHS = listOf("tammi", "helmi", "maalis", "huhti", "touko", "kesä", "heinä", "elo", "syys", "loka", "marras", "joulu")
    private val WEEKDAYS = listOf("ma", "ti", "ke", "to", "pe", "la", "su")

    fun saved(c: Context): String? = Prefs.historyRange(c)

    /** (start, end) in ms for a saved range; the end is never later than [now]. */
    fun resolve(range: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long>? {
        range.toLongOrNull()?.let { days -> return now - days * 86_400_000L to now }
        val p = range.split(":")
        if (p.size != 3 || p[0] != "c") return null
        val from = p[1].toLongOrNull() ?: return null
        val to = p[2].toLongOrNull() ?: return null
        val s = LocalDate.ofEpochDay(from).atStartOfDay(zone).toInstant().toEpochMilli()
        val e = LocalDate.ofEpochDay(to).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return s to minOf(e, now)
    }

    fun label(start: Long, end: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val a = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        val b = Instant.ofEpochMilli(end - 1).atZone(zone).toLocalDate()
        val left = if (a.year == b.year) "${a.dayOfMonth}.${a.monthValue}." else "${a.dayOfMonth}.${a.monthValue}.${a.year}"
        return "$left–${b.dayOfMonth}.${b.monthValue}.${b.year}"
    }

    /** Bucket size giving about [POINTS] points, rounded to whole minutes, at least 1 min. */
    fun bucketMs(start: Long, end: Long): Long = maxOf(60_000L, (end - start) / POINTS / 60_000L * 60_000L)

    /** Loads the history (call off the main thread). */
    fun load(c: Context, range: String, now: Long): HistoryData? {
        val zone = ZoneId.systemDefault()
        val (start, end) = resolve(range, now, zone) ?: return null
        if (end <= start) return null
        val b = bucketMs(start, end)
        val db = Db.get(c)
        val out = Prefs.outdoor(c)?.let { db.buckets(it, start, end, b) } ?: emptyList()
        val ind = Prefs.indoor(c)?.let { db.buckets(it, start, end, b) } ?: emptyList()
        // Night shading only while single nights stay readable
        val dark = if (end - start <= 31 * 86_400_000L) Sun.darkIntervals(start, end, Prefs.lat(c), Prefs.lon(c), zone) else emptyList()
        return HistoryData(start, end, label(start, end, zone), out, ind, b, dark)
    }

    /**
     * Time ticks for the x axis, with labels: every 6 h up to 2 days, days up to 10 days, Mondays up to
     * 10 weeks, otherwise months.
     */
    fun ticks(start: Long, end: Long, zone: ZoneId = ZoneId.systemDefault()): List<Pair<Long, String>> {
        val span = end - start
        val out = ArrayList<Pair<Long, String>>()
        if (span <= 2 * 86_400_000L) {
            var t = Instant.ofEpochMilli(start).atZone(zone).withMinute(0).withSecond(0).withNano(0)
            while (t.toInstant().toEpochMilli() <= end) {
                val ms = t.toInstant().toEpochMilli()
                if (ms >= start && t.hour % 6 == 0) out += ms to String.format(FI, "%02d", t.hour)
                t = t.plusHours(1)
            }
            return out
        }
        var d = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        val last = Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
        while (!d.isAfter(last)) {
            val ms = d.atStartOfDay(zone).toInstant().toEpochMilli()
            if (ms in start..end) {
                when {
                    span <= 10 * 86_400_000L -> out += ms to "${WEEKDAYS[d.dayOfWeek.value - 1]} ${d.dayOfMonth}.${d.monthValue}."
                    span <= 70 * 86_400_000L -> if (d.dayOfWeek.value == 1) out += ms to "${d.dayOfMonth}.${d.monthValue}."
                    else -> if (d.dayOfMonth == 1) out += ms to MONTHS[d.monthValue - 1]
                }
            }
            d = d.plusDays(1)
        }
        return out
    }

    /**
     * Draws a history plot: night shading, temperature grid with labels on the left, time lines (with
     * labels below when [xLabels]), the low–high band and the mean line. The range is at least
     * [minLo]…[minHi] °C, widened in 5° steps.
     */
    fun drawPlot(
        c: Canvas, ui: Ui, h: HistoryData, buckets: List<Bucket>,
        left: Float, right: Float, top: Float, bottom: Float,
        minLo: Double, minHi: Double, xLabels: Boolean,
        line: Paint, band: Paint, grid: Paint, hourLine: Paint, label: Paint, dark: Paint,
    ) {
        val span = (h.end - h.start).toFloat()
        fun x(ts: Long) = left + (ts - h.start) / span * (right - left)
        val lo = if (buckets.isEmpty()) minLo else minOf(minLo, kotlin.math.floor(buckets.minOf { it.min } / 5.0) * 5)
        val hi = if (buckets.isEmpty()) minHi else maxOf(minHi, kotlin.math.ceil(buckets.maxOf { it.max } / 5.0) * 5)
        fun y(v: Double) = bottom - ((v - lo) / (hi - lo)).toFloat() * (bottom - top)

        for ((a, b) in h.dark) c.drawRect(maxOf(left, x(a)), top, minOf(right, x(b)), bottom, dark)
        var gv = lo
        while (gv <= hi + 0.01) {
            val yy = y(gv)
            c.drawLine(left, yy, right, yy, grid)
            val s = String.format(FI, "%.0f°", gv).replace('-', '−')
            c.drawText(s, left - ui.pxF(8f) - label.measureText(s), yy + label.textSize / 3, label)
            gv += 5.0
        }
        for ((ts, text) in ticks(h.start, h.end)) {
            val xx = x(ts)
            c.drawLine(xx, top, xx, bottom, hourLine)
            c.drawLine(xx, bottom, xx, bottom + ui.pxF(5f), grid)
            c.drawLine(xx, top - ui.pxF(5f), xx, top, grid)
            if (xLabels) c.drawText(text, xx - label.measureText(text) / 2, bottom + ui.pxF(22f), label)
        }
        if (buckets.isEmpty()) {
            val msg = "Ei mittauksia tältä ajalta"
            c.drawText(msg, (left + right - label.measureText(msg)) / 2, (top + bottom) / 2, label)
            return
        }
        // Low–high band over a window of 1/60 of the span (at least one bucket), so it shows how much the
        // temperature varied around each moment; mean line on top. A gap longer than two buckets breaks them.
        val half = maxOf(h.bucketMs, (h.end - h.start) / 60) / 2
        val lows = DoubleArray(buckets.size)
        val highs = DoubleArray(buckets.size)
        var a = 0
        var z = 0
        for (k in buckets.indices) {
            while (buckets[a].ts < buckets[k].ts - half) a++
            while (z + 1 < buckets.size && buckets[z + 1].ts <= buckets[k].ts + half) z++
            var mn = Double.MAX_VALUE
            var mx = -Double.MAX_VALUE
            for (q in a..z) {
                mn = minOf(mn, buckets[q].min)
                mx = maxOf(mx, buckets[q].max)
            }
            lows[k] = mn
            highs[k] = mx
        }
        val gap = h.bucketMs * 2 + 1
        var i = 0
        while (i < buckets.size) {
            var j = i
            while (j + 1 < buckets.size && buckets[j + 1].ts - buckets[j].ts <= gap) j++
            val run = buckets.subList(i, j + 1)
            if (run.size > 1) {
                val bp = Path()
                for (k in i..j) if (k == i) bp.moveTo(x(buckets[k].ts), y(highs[k])) else bp.lineTo(x(buckets[k].ts), y(highs[k]))
                for (k in j downTo i) bp.lineTo(x(buckets[k].ts), y(lows[k]))
                bp.close()
                c.drawPath(bp, band)
                val lp = Path()
                run.forEachIndexed { k, b -> if (k == 0) lp.moveTo(x(b.ts), y(b.avg)) else lp.lineTo(x(b.ts), y(b.avg)) }
                c.drawPath(lp, line)
            } else {
                val b = run[0]
                c.drawCircle(x(b.ts), y(b.avg), line.strokeWidth, line)
            }
            i = j + 1
        }
    }
}
