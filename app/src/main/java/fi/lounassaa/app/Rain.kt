package fi.lounassaa.app

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Observed rain for the history chart: the Finnish Meteorological Institute's hourly amounts (open
 * data, CC BY 4.0) from the station nearest the place that measures rain. Snow counts as its water.
 * The last two days are fetched every hour (late values get filled in); the past back to the first
 * measurement is filled a week per minute until done. Changing the place starts over.
 */
object Rain {
    private const val UA = "Saaasema/0.1 github.com/egades14/weatherapp"
    private const val EVERY = RainMath.HOUR
    private const val RECENT = 48 * RainMath.HOUR
    private const val RETRY = 10 * 60_000L
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var lastRecent = 0L
    @Volatile private var lastFail = 0L
    @Volatile private var busy = false
    @Volatile var version = 0

    private fun sp(c: Context) = c.getSharedPreferences("lounassaa", Context.MODE_PRIVATE)

    /** Called every minute by the service. */
    fun maybeRun(ctx: Context) {
        val c = ctx.applicationContext
        if (busy || !Prefs.hasPlace(c)) return
        val now = System.currentTimeMillis()
        if (now - lastFail < RETRY) return
        busy = true
        exec.execute {
            try {
                run(c, now)
            } finally {
                busy = false
            }
        }
    }

    private fun run(c: Context, now: Long) {
        val db = Db.get(c)
        val lat = Prefs.lat(c)
        val lon = Prefs.lon(c)
        val place = "$lat,$lon"
        val s = sp(c)
        if (s.getString("rainPlace", null) != place) {
            // New place: the old station's rain does not belong to it
            db.clearRain()
            s.edit().putString("rainPlace", place).putLong("rainDoneFrom", now).apply()
            lastRecent = 0L
        }
        try {
            if (now - lastRecent >= EVERY) {
                val n = fetch(db, lat, lon, now - RECENT, now)
                lastRecent = now
                db.logEvent("sade", "viimeiset 48 h: $n tuntia")
                return
            }
            val first = db.firstRoleTs(Db.ROLE_OUT) ?: return
            val (from, to) = RainMath.nextChunk(s.getLong("rainDoneFrom", now), first) ?: return
            val n = fetch(db, lat, lon, from, to)
            s.edit().putLong("rainDoneFrom", from).apply()
            val fmt = java.text.SimpleDateFormat("d.M.yyyy", java.util.Locale("fi", "FI"))
            db.logEvent("sade", "täytetty ${fmt.format(java.util.Date(from))} alkaen: $n tuntia")
        } catch (e: Exception) {
            lastFail = System.currentTimeMillis()
            db.logError("sade", e.javaClass.simpleName + ": " + e.message)
        }
    }

    /** Fetches [from]…[to] and stores the nearest station's hours; widens the area once if none measured. */
    private fun fetch(db: Db, lat: Double, lon: Double, from: Long, to: Long): Int {
        var hours = emptyList<RainMath.Obs>()
        for (span in doubleArrayOf(0.5, 1.5)) {
            hours = RainMath.nearest(RainMath.observations(Fmi.parseSimple(get(RainMath.url(lat, lon, span, from, to)))), lat, lon)
            if (hours.isNotEmpty()) break
        }
        if (hours.isNotEmpty()) {
            db.insertRain(hours)
            version++
        }
        return hours.size
    }

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept-Encoding", "gzip")
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        try {
            if (conn.responseCode != 200) throw java.io.IOException("HTTP ${conn.responseCode}")
            val stream = if ("gzip".equals(conn.contentEncoding, true)) java.util.zip.GZIPInputStream(conn.inputStream) else conn.inputStream
            return stream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
