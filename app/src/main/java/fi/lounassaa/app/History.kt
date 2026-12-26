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

/** A rated period on the time line: [start]…[end] ms and the rating (Rating.GOOD, OK, BAD). */
data class RatedSpan(val start: Long, val end: Long, val value: Int)

/** History shown in the charts instead of the 24 + 24 h view. */
class HistoryData(
    val start: Long,
    val end: Long,
    val label: String,
    val outdoor: List<Bucket>,
    val indoor: List<Bucket>,
    val bucketMs: Long,
    val dark: List<Pair<Long, Long>>,
    /** One point per calendar day (mean, lowest, highest), for ranges over two weeks. */
    val daily: Boolean = false,
    /** The user's weather ratings in the range (Rating), drawn in the outdoor chart. */
    val ratings: List<RatedSpan> = emptyList(),
    /** Observed rain (Rain): hourly bars, or daily sums when [daily]. */
    val rain: List<RainBar> = emptyList(),
)

/**
 * History range: last 7, 30 or 365 days, or a chosen date range. Saved as text in the preferences:
 * "7", "30", "365" or "c:<first epoch day>:<last epoch day>".
 */
object History {
    private val FI = Locale("fi", "FI")
    private const val POINTS = 420
    private const val DAY = 86_400_000L
    /** Longer ranges are shown per day: daily mean with the day's lowest and highest. */
    private const val DAILY_FROM = 14 * DAY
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
        val daily = end - start > DAILY_FROM
        val b = if (daily) DAY else bucketMs(start, end)
        val db = Db.get(c)
        // By role, so a sensor that moved or was replaced does not mix outdoor and indoor history
        fun series(role: Int): List<Bucket> =
            if (daily) perDay(db.roleBuckets(role, start, end, 3600_000L), zone) else db.roleBuckets(role, start, end, b)
        val out = series(Db.ROLE_OUT)
        val ind = series(Db.ROLE_IN)
        // Night shading only while single nights stay readable
        val dark = if (end - start <= 31 * 86_400_000L && Prefs.hasPlace(c)) Sun.darkIntervals(start, end, Prefs.lat(c), Prefs.lon(c), zone) else emptyList()
        val ratings = db.ratingPeriods(
            Instant.ofEpochMilli(start).atZone(zone).toLocalDate().minusDays(1),
            Instant.ofEpochMilli(end).atZone(zone).toLocalDate(),
        ).mapNotNull { (day, period, value) ->
            val (a, z) = Rating.bounds(day, period)
            val s = a.atZone(zone).toInstant().toEpochMilli()
            val e = z.atZone(zone).toInstant().toEpochMilli()
            if (e <= start || s >= end) null else RatedSpan(maxOf(s, start), minOf(e, end), value)
        }
        val rain = RainMath.bars(db.rainHours(start, end), daily, zone)
            .filter { it.end > start && it.start < end && it.mm > 0.0 }
        return HistoryData(start, end, label(start, end, zone), out, ind, b, dark, daily, ratings, rain)
    }

    /** Hourly buckets → one per calendar day at noon: mean of the hours, the day's lowest and highest. */
    fun perDay(hourly: List<Bucket>, zone: ZoneId = ZoneId.systemDefault()): List<Bucket> =
        hourly.groupBy { Instant.ofEpochMilli(it.ts - 1_800_000L).atZone(zone).toLocalDate() }
            .toSortedMap()
            .map { (day, hs) ->
                Bucket(
                    day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
                    hs.sumOf { it.avg } / hs.size, hs.minOf { it.min }, hs.maxOf { it.max },
                )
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
        /** Daily lowest and highest as two lines (Dev setting) instead of a band. */
        asLines: Boolean = false, maxLine: Paint? = null, minLine: Paint? = null,
        /** Weather ratings: a faint tint behind the curve (up to a month) and a coloured strip along the bottom. */
        ratings: List<RatedSpan>? = null,
        /** Rain bars at the bottom (above the rating strip) with their own mm scale on the right. */
        rain: List<RainBar>? = null,
    ) {
        val span = (h.end - h.start).toFloat()
        fun x(ts: Long) = left + (ts - h.start) / span * (right - left)
        val lo = if (buckets.isEmpty()) minLo else minOf(minLo, kotlin.math.floor(buckets.minOf { it.min } / 5.0) * 5)
        val hi = if (buckets.isEmpty()) minHi else maxOf(minHi, kotlin.math.ceil(buckets.maxOf { it.max } / 5.0) * 5)
        fun y(v: Double) = bottom - ((v - lo) / (hi - lo)).toFloat() * (bottom - top)

        for ((a, b) in h.dark) c.drawRect(maxOf(left, x(a)), top, minOf(right, x(b)), bottom, dark)
        val tint = Paint()
        if (ratings != null && h.end - h.start <= 31 * DAY) {
            for (r in ratings) {
                tint.color = (ratingColor(r.value) and 0xffffff) or (0x22 shl 24)
                c.drawRect(x(r.start), top, x(r.end), bottom, tint)
            }
        }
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
        // Rain: bars up to 30 % of the height from just above the rating strip, scale on the right
        val stripH = if (ratings != null) ui.pxF(10f) else 0f
        if (!rain.isNullOrEmpty()) {
            val base = bottom - stripH
            val maxH = (bottom - top) * 0.3f
            val topMm = RainMath.scaleTop(rain.maxOf { it.mm }, h.daily)
            val gapPx = ui.pxF(1f)
            tint.color = RAIN
            for (r in rain) {
                val l = x(maxOf(r.start, h.start))
                val rr = x(minOf(r.end, h.end))
                val bw = rr - l
                val x0 = if (bw > 3 * gapPx) l + gapPx else l
                val x1 = if (bw > 3 * gapPx) rr - gapPx else maxOf(rr, l + 1f)
                c.drawRect(x0, base - (r.mm / topMm).toFloat().coerceAtMost(1f) * maxH, x1, base, tint)
            }
            val unit = if (h.daily) "mm/vrk" else "mm/h"
            val ax = right + ui.pxF(6f)
            c.drawLine(right, base - maxH, right + ui.pxF(4f), base - maxH, grid)
            c.drawText(String.format(FI, "%.0f", topMm), ax, base - maxH + label.textSize / 3, label)
            c.drawText(unit, ax, base - maxH + label.textSize * 1.3f, label)
        }
        // Rating strip along the bottom, under the curve; at least a pixel wide, so single periods show over a year
        if (ratings != null) {
            val sh = ui.pxF(10f)
            for (r in ratings) {
                tint.color = ratingColor(r.value)
                c.drawRect(x(r.start), bottom - sh, maxOf(x(r.end), x(r.start) + 1f), bottom, tint)
            }
        }
        if (buckets.isEmpty()) {
            val msg = "Ei mittauksia tältä ajalta"
            c.drawText(msg, (left + right - label.measureText(msg)) / 2, (top + bottom) / 2, label)
            return
        }
        // Daily values: the day's lowest–highest as a band (or two lines) under the mean line.
        // A gap longer than two buckets breaks the line.
        val gap = h.bucketMs * 2 + 1
        var i = 0
        while (i < buckets.size) {
            var j = i
            while (j + 1 < buckets.size && buckets[j + 1].ts - buckets[j].ts <= gap) j++
            val run = buckets.subList(i, j + 1)
            if (run.size > 1) {
                if (h.daily && asLines && maxLine != null && minLine != null) {
                    val hp = Path()
                    val lp2 = Path()
                    run.forEachIndexed { k, b ->
                        if (k == 0) { hp.moveTo(x(b.ts), y(b.max)); lp2.moveTo(x(b.ts), y(b.min)) }
                        else { hp.lineTo(x(b.ts), y(b.max)); lp2.lineTo(x(b.ts), y(b.min)) }
                    }
                    c.drawPath(hp, maxLine)
                    c.drawPath(lp2, minLine)
                } else if (h.daily) {
                    val bp = Path()
                    run.forEachIndexed { k, b -> if (k == 0) bp.moveTo(x(b.ts), y(b.max)) else bp.lineTo(x(b.ts), y(b.max)) }
                    for (b in run.asReversed()) bp.lineTo(x(b.ts), y(b.min))
                    bp.close()
                    c.drawPath(bp, band)
                }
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

    /** Rain bars: light blue, partly transparent so the curve and grid show through. */
    const val RAIN = 0xb34aa3ff.toInt()

    /** The same colours as the rating buttons. */
    fun ratingColor(value: Int): Int = when (value) {
        Rating.GOOD -> 0xff2f8f4e.toInt()
        Rating.BAD -> 0xffb23b42.toInt()
        else -> 0xffb0862a.toInt()
    }
}
