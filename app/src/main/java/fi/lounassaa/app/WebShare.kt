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
 */
object WebShare {
    private const val EVERY = 5 * 60_000L
    private const val RETRY = 10 * 60_000L
    /** How far back is sent: after a pause, and again once a day. A RuuviTag keeps about 10 days in memory. */
    private const val BACK = 10 * 86_400_000L
    private const val CHUNK = 1000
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
        forecast(c, now)?.let { body.put("forecast", it) }
        val today = LocalDate.now(zone).toEpochDay()
        val withSummary = Prefs.webSummaryDay(c) != today
        if (withSummary) body.put("summary", summary(db, now, zone))
        val res = ScriptPost.post(c, body)
        if (rows.isNotEmpty()) Prefs.setWebShareSent(c, rows.last().ts)
        backlog = rows.size >= CHUNK
        if (withSummary) {
            Prefs.setWebSummaryDay(c, today)
            // Once a day the last 10 days again (as long as a RuuviTag's memory): rows filled in from the
            // sensors' memory get there too (the web app skips the rows it already has)
            Prefs.setWebShareSent(c, minOf(Prefs.webShareSent(c), now - BACK))
            backlog = true
        }
        val view = res.optString("view", "")
        if (view.isNotEmpty()) Prefs.setWebViewUrl(c, WebShareMath.viewUrl(Prefs.backupUrl(c), view))
        val stored = res.optInt("stored", 0)
        Prefs.setWebShareResult(c, System.currentTimeMillis(), "ok, $stored uutta lukemaa" + if (withSummary) ", yhteenveto" else "")
        if (withSummary || stored > 100) db.logEvent("jako", "lähetetty $stored lukemaa" + if (withSummary) " ja yhteenveto" else "")
    }

    /** The newest forecast for the next 48 hours as {fetched, hours: [[t, temp, symbol, mm]]}; null if none. */
    private fun forecast(c: Context, now: Long): JSONObject? {
        if (!Prefs.hasPlace(c)) return null
        val db = Db.get(c)
        val fetched = db.latestForecastFetch(Prefs.lat(c), Prefs.lon(c))
        if (fetched <= 0L) return null
        val hours = db.forecast(fetched, now - 3_600_000L, now + 48 * 3_600_000L)
        if (hours.isEmpty()) return null
        return JSONObject().put("fetched", fetched / 1000).put("hours", JSONArray().apply {
            for (h in hours) put(JSONArray().put(h.ts / 1000).put(h.temp)
                .put(h.symbol.lowercase().filter { it in 'a'..'z' || it == '_' }.take(48))
                .put(if (h.precip.isNaN()) 0.0 else h.precip))
        })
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
