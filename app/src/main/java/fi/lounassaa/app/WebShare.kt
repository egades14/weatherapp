package fi.lounassaa.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

/**
 * The tablet's weather on the web page (build 137), through the same Apps Script web app as the backup
 * and with its key: every 5 minutes the new outdoor readings (without the marked spikes, under a fixed id
 * instead of the sensor's address), the forecast and, once a day, the outdoor summary of
 * every finished day (lowest, highest, mean, as in the history view). After a pause up to 10 days of
 * readings is caught up a thousand rows a minute, and once a day the last 10 days are sent again
 * (build 139), so rows filled in later from a sensor's memory reach the page too. The web app answers with the page's key, so Settings
 * can show the link. Off: the web app is told to stop showing the data. Delete: the web app removes it.
 * Indoor readings (build 138: removed), the sensor's battery and signal (build 140) and the diary are
 * never sent.
 *
 * Build 141: the page mirrors the day view. Every send also carries the outdoor panel (the values above
 * the outdoor chart and the chart's 24 + 24 h: readings, forecast then and now, precipitation, observed
 * rain) and the weather warnings in effect for the place (name, level, times; no areas or texts), and the
 * hourly outdoor history (mean, lowest, highest, rain) for any date range on the page: all of it once,
 * a month per send, then the new hours. Nothing derived from the place itself (its name, sun times,
 * night shading, northern lights shown in the dark) goes to the page.
 */
object WebShare {
    private const val EVERY = 5 * 60_000L
    private const val RETRY = 10 * 60_000L
    /** How far back is sent: after a pause, and again once a day. A RuuviTag keeps about 10 days in memory. */
    private const val BACK = 10 * 86_400_000L
    private const val CHUNK = 1000
    /** Hourly history per send while catching up: about a month. */
    private const val HOURS_CHUNK = 31 * 86_400_000L
    private const val PANEL_STEP = 5 * 60_000L
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile var busy = false
        private set
    @Volatile private var lastOk = 0L
    @Volatile private var lastFail = 0L
    @Volatile private var backlog = false

    /** Called every minute by the service. */
    fun maybeRun(ctx: Context) {
        val c = ctx.applicationContext
        if (busy || !Backup.configured(c)) return
        val now = System.currentTimeMillis()
        if (now - lastFail < RETRY) return
        val on = Prefs.webShare(c)
        if (!on && !Prefs.webShareOffPending(c)) return
        if (on && !backlog && now - lastOk < EVERY) return
        busy = true
        exec.execute {
            try {
                if (on) send(c, now) else sendOff(c)
                lastOk = System.currentTimeMillis()
            } catch (e: Exception) {
                lastFail = System.currentTimeMillis()
                val msg = e.message ?: e.javaClass.simpleName
                Prefs.setWebShareResult(c, lastFail, "virhe: $msg")
                Db.get(c).logError("jako", msg)
            } finally {
                busy = false
            }
        }
    }

    /** Sharing on or off from Settings; off is told to the web app at once (and again until it gets through). */
    fun setEnabled(c: Context, on: Boolean) {
        Prefs.setWebShare(c, on)
        Prefs.setWebShareOffPending(c, !on)
        if (on) Prefs.setWebSummaryDay(c, 0L)
        lastFail = 0L
        lastOk = 0L
        maybeRun(c)
    }

    /** Removes the tablet's data from the web page and turns sharing off; [done] gets the result text. */
    fun delete(ctx: Context, done: (Boolean, String) -> Unit) {
        val c = ctx.applicationContext
        exec.execute {
            val (ok, msg) = try {
                ScriptPost.post(c, JSONObject().put("key", Prefs.backupKey(c)).put("action", "shareDelete"))
                Prefs.setWebShare(c, false)
                Prefs.setWebShareOffPending(c, false)
                Prefs.setWebShareSent(c, 0L)
                Prefs.setWebSummaryDay(c, 0L)
                Prefs.setWebHoursSent(c, 0L)
                Prefs.setWebShareResult(c, System.currentTimeMillis(), "tiedot poistettu sivulta")
                Db.get(c).logEvent("jako", "tiedot poistettu sivulta, jako pois")
                true to "Tiedot poistettiin nettisivulta, ja jako on pois päältä."
            } catch (e: Exception) {
                Db.get(c).logError("jako", "poisto: ${e.message}")
                false to "Poisto epäonnistui: ${e.message ?: e.javaClass.simpleName}"
            }
            done(ok, msg)
        }
    }

    private fun base(c: Context) = JSONObject()
        .put("key", Prefs.backupKey(c))
        .put("action", "share")
        .put("format", 1)

    private fun sendOff(c: Context) {
        ScriptPost.post(c, base(c).put("enabled", false))
        Prefs.setWebShareOffPending(c, false)
        Prefs.setWebShareResult(c, System.currentTimeMillis(), "jako lopetettu")
        Db.get(c).logEvent("jako", "pois päältä")
    }

    private fun send(c: Context, now: Long) {
        val db = Db.get(c)
        val zone = ZoneId.systemDefault()
        val from = WebShareMath.startFrom(Prefs.webShareSent(c), now, BACK)
        val rows = db.shareRows(from, CHUNK)
        val body = base(c)
            .put("build", try { Updater.installedBuild(c) } catch (e: Exception) { 0L })
            .put("names", JSONObject().put(WebShareMath.OUT_ID, "Ulkona"))
            .put("rows", JSONArray().apply {
                for (r in rows) if (r.role == Db.ROLE_OUT) put(JSONArray().put(r.ts / 1000).put(WebShareMath.OUT_ID)
                    .put(r.temp).put(r.hum).put(r.pres)
                    // No battery voltage or signal strength: the sensor's details stay off the page (build 140)
                    .put(JSONObject.NULL).put(JSONObject.NULL))
            })
        body.put("panel", panel(c, db, now, zone))
        val hours = hours(c, db, now)
        if (hours != null) body.put("hours", hours.second)
        val today = LocalDate.now(zone).toEpochDay()
        val withSummary = Prefs.webSummaryDay(c) != today
        if (withSummary) body.put("summary", summary(db, now, zone))
        val res = ScriptPost.post(c, body)
        if (rows.isNotEmpty()) Prefs.setWebShareSent(c, rows.last().ts)
        backlog = rows.size >= CHUNK
        if (hours != null) {
            Prefs.setWebHoursSent(c, hours.first)
            if (hours.first < now - now % WebShareMath.HOUR) backlog = true
        }
        if (withSummary) {
            Prefs.setWebSummaryDay(c, today)
            // Once a day the last 10 days again (as long as a RuuviTag's memory): rows filled in from the
            // sensors' memory get there too (the web app skips the rows it already has)
            Prefs.setWebShareSent(c, minOf(Prefs.webShareSent(c), now - BACK))
            if (Prefs.webHoursSent(c) > 0L) Prefs.setWebHoursSent(c, minOf(Prefs.webHoursSent(c), now - BACK))
            backlog = true
        }
        val view = res.optString("view", "")
        if (view.isNotEmpty()) Prefs.setWebViewUrl(c, WebShareMath.viewUrl(Prefs.backupUrl(c), view))
        val stored = res.optInt("stored", 0)
        Prefs.setWebShareResult(c, System.currentTimeMillis(), "ok, $stored uutta lukemaa" + if (withSummary) ", yhteenveto" else "")
        if (withSummary || stored > 100) db.logEvent("jako", "lähetetty $stored lukemaa" + if (withSummary) " ja yhteenveto" else "")
    }

    /**
     * Hourly outdoor history from where the page's history ends, at most a month: (the next hour to
     * send, [[hour start s, mean, lowest, highest, rain mm]]). Null when there is nothing to send.
     */
    private fun hours(c: Context, db: Db, now: Long): Pair<Long, JSONArray>? {
        val first = db.firstRoleTs(Db.ROLE_OUT) ?: return null
        val from = WebShareMath.hoursFrom(Prefs.webHoursSent(c), first)
        val thisHour = now - Math.floorMod(now, WebShareMath.HOUR)
        val to = minOf(thisHour, from + HOURS_CHUNK)
        if (to <= from) return null
        val rows = WebShareMath.hourRows(
            db.roleBuckets(Db.ROLE_OUT, from, to - 1, WebShareMath.HOUR),
            db.rainHours(from, to - WebShareMath.HOUR),
            from, to,
        )
        return to to JSONArray().apply {
            for (r in rows) put(JSONArray().put(r.hour / 1000).put(num(r.avg)).put(num(r.min)).put(num(r.max)).put(num(r.rain)))
        }
    }

    private fun num(v: Double?): Any = if (v == null || v.isNaN()) JSONObject.NULL else Math.round(v * 100) / 100.0

    private fun kind(k: PrecipKind) = when (k) {
        PrecipKind.RAIN -> "rain"
        PrecipKind.SLEET -> "sleet"
        PrecipKind.SNOW -> "snow"
    }

    /**
     * The day view's outdoor panel for the page: the values above the outdoor chart (last night's lowest,
     * tonight's forecast lowest, today's highest, forecast now with precipitation, the precipitation
     * line) and the chart's 24 h back and forward. No place name, sun times or night shading.
     */
    private fun panel(c: Context, db: Db, now: Long, zone: ZoneId): JSONObject {
        val start = now - CHART_HOURS * 3_600_000L
        val end = now + CHART_HOURS * 3_600_000L
        val place = Prefs.hasPlace(c)
        val lat = Prefs.lat(c)
        val lon = Prefs.lon(c)
        val latest = if (place) db.latestForecastFetch(lat, lon) else 0L
        val fc = if (latest > 0) db.forecast(latest, now - 2 * 3_600_000L, now + 48 * 3_600_000L) else emptyList()
        val past = if (place) db.pastForecast(start, now, lat, lon) else emptyList()
        val out = JSONObject().put("t", now / 1000)

        // The night's hours go with the values, so the page notes them as the app does
        val (nFrom, nTo, nLabel) = NightHours.measured(now, zone)
        out.put("nightHours", NightHours.TEXT)
        db.roleTemps(Db.ROLE_OUT, nFrom, nTo).minByOrNull { it.second }?.let {
            out.put("night", JSONObject().put("label", nLabel).put("temp", num(it.second)).put("t", it.first / 1000))
        } ?: out.put("night", JSONObject().put("label", nLabel))
        Weather.nightMin(fc, now)?.let { out.put("nightFc", JSONObject().put("temp", num(it.temp)).put("t", it.ts / 1000)) }
        val midnight = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        db.roleTemps(Db.ROLE_OUT, midnight, now).maxByOrNull { it.second }?.let {
            out.put("dayMax", JSONObject().put("temp", num(it.second)).put("t", it.first / 1000))
        }
        val nc = Weather.nowcast?.takeIf { place && kotlin.math.abs(it.lat - lat) < 0.001 && kotlin.math.abs(it.lon - lon) < 0.001 }
        Weather.tempAt(fc, now)?.let { out.put("fcNow", num(it)) }
        val pn = Weather.precipNow(nc, fc, now)
        val pnText = Weather.precipNowText(pn, fc.lastOrNull { it.ts <= now })
        if (pnText.isNotEmpty()) out.put("precipNow", JSONObject().put("text", pnText).put("wet", pn != null && pn >= 0.05))
        Weather.precipText(nc, fc, now)?.let { out.put("precipText", it) }

        out.put("chart", JSONObject()
            .put("start", start / 1000).put("end", end / 1000)
            .put("measured", JSONArray().apply {
                for ((t, v) in WebShareMath.thin(db.roleTemps(Db.ROLE_OUT, start, now), PANEL_STEP)) put(JSONArray().put(t / 1000).put(num(v)))
            })
            .put("past", JSONArray().apply { for (p in past) put(JSONArray().put(p.ts / 1000).put(num(p.temp))) })
            .put("forecast", JSONArray().apply {
                for (p in fc) put(JSONArray().put(p.ts / 1000).put(num(p.temp))
                    .put(if (p.precip.isNaN()) JSONObject.NULL else num(p.precip)).put(kind(Weather.kindFor(p))))
            })
            // Observed rain with its type from the hour's temperature, as the chart colours it
            .put("rain", JSONArray().apply {
                val measured = db.roleTemps(Db.ROLE_OUT, start, now)
                val pastTemps = past.map { it.ts to it.temp }
                for ((t, mm) in db.rainHours(start, now)) put(JSONArray().put(t / 1000).put(num(mm))
                    .put(kind(Weather.kindFor("", RainMath.hourTemp(measured, pastTemps, t)))))
            }))

        // Official warnings for the place as the day view lists them (never the simulation): only the
        // name, level and times, since the areas and texts would tell where the place is
        out.put("warnings", JSONArray().apply {
            if (place) for (w in Warnings.forPlace(Warnings.all, lat, lon, now)) put(JSONObject()
                .put("event", w.event.take(80))
                .put("level", w.level.name.lowercase())
                .put("onset", w.onset / 1000)
                .put("expires", w.expires / 1000))
        })
        return out
    }

    /** Every finished day's outdoor lowest, highest and mean, from hourly buckets as in the history view. */
    private fun summary(db: Db, now: Long, zone: ZoneId): JSONArray {
        val out = JSONArray()
        val first = db.firstRoleTs(Db.ROLE_OUT) ?: return out
        val today = LocalDate.now(zone)
        val end = today.atStartOfDay(zone).toInstant().toEpochMilli()
        if (first >= end) return out
        val hourly = db.roleBuckets(Db.ROLE_OUT, first, end - 1, 3_600_000L)
        for (b in History.perDay(hourly, zone)) {
            val day = Instant.ofEpochMilli(b.ts).atZone(zone).toLocalDate()
            if (!day.isBefore(today)) continue
            out.put(JSONArray(WebShareMath.summaryRow(day, b.min, b.max, b.avg)))
        }
        return out
    }
}
