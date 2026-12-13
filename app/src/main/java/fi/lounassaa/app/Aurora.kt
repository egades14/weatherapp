package fi.lounassaa.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Northern lights. Observed: from the Finnish Meteorological Institute's magnetometers (open data, CC BY
 * 4.0), the station nearest the place, every 10 minutes while it is dark there: auroras go with a
 * disturbed magnetic field, as in FMI's own aurora service. Forecast: NOAA SWPC's 3-day Kp forecast,
 * every 3 hours. Both become the same three levels: 0 none, 1 possible (usually dim), 2 likely.
 * Each observation is stored with the level forecast for that moment.
 */
object Aurora {
    private const val UA = "Lounassaa/0.1 github.com/egades14/weatherapp"
    private const val OBS_EVERY = 10 * 60_000L
    private const val KP_EVERY = 3 * 3600_000L
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var lastObsTry = 0L
    @Volatile private var lastKpTry = 0L
    @Volatile var version = 0

    /** FMI's magnetometer stations (IAGA code, latitude, longitude). */
    data class Station(val code: String, val lat: Double, val lon: Double)

    val STATIONS = listOf(
        Station("KEV", 69.76, 27.01), Station("MAS", 69.46, 23.70), Station("KIL", 69.02, 20.79),  // privacy:allow public FMI station
        Station("IVA", 68.56, 27.29), Station("MUO", 68.02, 23.53), Station("PEL", 66.90, 24.08),  // privacy:allow public FMI station
        Station("RAN", 65.90, 26.41), Station("OUJ", 64.52, 27.23), Station("MEK", 62.77, 30.97),  // privacy:allow public FMI station
        Station("HAN", 62.25, 26.60), Station("NUR", 60.50, 24.65), Station("TAR", 58.26, 26.46),  // privacy:allow public FMI station
    )

    // ---------- pure, unit tested ----------

    fun nearest(lat: Double, lon: Double): Station = STATIONS.minBy { dist2(it.lat, it.lon, lat, lon) }

    private fun dist2(a: Double, b: Double, c: Double, d: Double): Double {
        val dx = (b - d) * cos(Math.toRadians((a + c) / 2))
        return (a - c) * (a - c) + dx * dx
    }

    /** One magnetometer value: where, when, which component, nT. */
    data class MagValue(val lat: Double, val lon: Double, val ts: Long, val param: String, val value: Double)

    private val element = Regex("<BsWfs:BsWfsElement.*?</BsWfs:BsWfsElement>", RegexOption.DOT_MATCHES_ALL)
    private val pos = Regex("<gml:pos>\\s*([-0-9.]+)\\s+([-0-9.]+)\\s*</gml:pos>")
    private val time = Regex("<BsWfs:Time>([^<]+)</BsWfs:Time>")
    private val name = Regex("<BsWfs:ParameterName>([^<]+)</BsWfs:ParameterName>")
    private val value = Regex("<BsWfs:ParameterValue>([^<]+)</BsWfs:ParameterValue>")

    /** FMI WFS "simple" features. */
    fun parseMagnetometer(xml: String): List<MagValue> = element.findAll(xml).mapNotNull { m ->
        val s = m.value
        val p = pos.find(s) ?: return@mapNotNull null
        val t = time.find(s)?.groupValues?.get(1) ?: return@mapNotNull null
        val n = name.find(s)?.groupValues?.get(1) ?: return@mapNotNull null
        val v = value.find(s)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
        if (v.isNaN()) return@mapNotNull null
        MagValue(p.groupValues[1].toDouble(), p.groupValues[2].toDouble(), java.time.Instant.parse(t).toEpochMilli(), n, v)
    }.toList()

    /**
     * The magnetometer query for the 15 minutes up to [now], all stations. The end time is given:
     * without it FMI ends the interval at the start of the current hour, and refuses a start time
     * after that (HTTP 400), so from a quarter past every hour no observation came at all.
     */
    fun observationUrl(now: Long): String {
        val end = java.time.Instant.ofEpochMilli(now).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        val from = end.minus(15, java.time.temporal.ChronoUnit.MINUTES)
        return "https://opendata.fmi.fi/wfs?service=WFS&version=2.0.0&request=getFeature" +
            "&storedquery_id=fmi::observations::magnetometer::simple&timestep=1" +
            "&parameters=MAGNX_PT1M_AVG,MAGNY_PT1M_AVG&starttime=$from&endtime=$end"
    }

    /**
     * Magnetic activity (nT): how much the horizontal field swung in the last 10 minutes of [values]
     * (one station's X and Y). Null with too little data.
     */
    fun activity(values: List<MagValue>): Double? {
        val latest = values.maxOfOrNull { it.ts } ?: return null
        val win = values.filter { it.ts > latest - 10 * 60_000L }
        val x = win.filter { it.param.startsWith("MAGNX") }.map { it.value }
        val y = win.filter { it.param.startsWith("MAGNY") }.map { it.value }
        if (x.size < 5 || y.size < 5) return null
        val rx = x.max() - x.min()
        val ry = y.max() - y.min()
        return sqrt(rx * rx + ry * ry)
    }

    /**
     * Level from activity at a station: the further south, the smaller the swing that goes with auroras
     * in its sky. Estimates in the spirit of FMI's two thresholds (their values are not published).
     */
    fun levelFromActivity(stationLat: Double, act: Double): Int {
        val north = ((stationLat - 60.0) / 8.0).coerceIn(0.0, 1.0)
        val possible = 20 + 10 * north
        val likely = 60 + 30 * north
        return if (act >= likely) 2 else if (act >= possible) 1 else 0
    }

    /** Level from a Kp forecast at latitude [lat]: in Lapland Kp 2 / 4, in the south Kp 4 / 6. */
    fun levelFromKp(kp: Double, lat: Double): Int {
        val possible = (2.0 + (67.0 - lat) * 2.0 / 7.0).coerceIn(1.5, 5.0)
        return if (kp >= possible + 2) 2 else if (kp >= possible) 1 else 0
    }

    /** NOAA's planetary Kp forecast: (start of the 3-hour block, Kp), estimated and predicted only. */
    fun parseKp(json: String): List<Pair<Long, Double>> {
        val a = JSONArray(json)
        val out = ArrayList<Pair<Long, Double>>()
        for (i in 0 until a.length()) {
            val e = a.get(i)
            val (tag, kp, kind) = when (e) {
                is JSONObject -> Triple(e.optString("time_tag"), e.optDouble("kp", Double.NaN), e.optString("observed"))
                is JSONArray -> if (i == 0) continue else Triple(e.optString(0), e.optString(1).toDoubleOrNull() ?: Double.NaN, e.optString(2))
                else -> continue
            }
            if (kp.isNaN() || kind == "observed") continue
            val ts = runCatching { java.time.LocalDateTime.parse(tag.replace(' ', 'T')).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }.getOrNull() ?: continue
            out.add(ts to kp)
        }
        return out
    }

    // ---------- state ----------

    private fun sp(c: Context) = c.getSharedPreferences("lounassaa", Context.MODE_PRIVATE)

    /** The latest Kp forecast, kept across restarts. */
    fun kpForecast(c: Context): List<Pair<Long, Double>> =
        (sp(c).getString("kpForecast", "") ?: "").split(';').mapNotNull {
            val p = it.split(':')
            if (p.size == 2) (p[0].toLongOrNull() ?: return@mapNotNull null) to (p[1].toDoubleOrNull() ?: return@mapNotNull null) else null
        }

    /** Forecast level at [ts] for the place. */
    fun forecastLevel(c: Context, ts: Long, kp: List<Pair<Long, Double>> = kpForecast(c)): Int {
        if (!Prefs.hasPlace(c)) return 0
        val block = kp.lastOrNull { it.first <= ts && ts < it.first + 3 * 3600_000L } ?: return 0
        return levelFromKp(block.second, Prefs.lat(c))
    }

    /** Observed level now (an observation from the last 25 minutes), 0 if none. */
    fun levelNow(c: Context): Int {
        val now = System.currentTimeMillis()
        return Db.get(c).auroraSince(now - 25 * 60_000L).lastOrNull()?.second ?: 0
    }

    /**
     * Levels per hour start from [start] to [end]: observed (highest observation in the hour, up to
     * now) and forecast (from the current hour on). Hours without either are left out.
     */
    fun hours(c: Context, start: Long, end: Long, now: Long): Pair<Map<Long, Int>, Map<Long, Int>> {
        val obs = Db.get(c).auroraSince(start)
        val kp = kpForecast(c)
        val seen = HashMap<Long, Int>()
        val ahead = HashMap<Long, Int>()
        var h = start - Math.floorMod(start, 3600_000L)
        while (h < end) {
            if (h <= now) {
                val o = obs.filter { it.first >= h && it.first < h + 3600_000L }.maxOfOrNull { it.second } ?: 0
                if (o > 0) seen[h] = o
            }
            if (h + 3600_000L > now) {
                val f = forecastLevel(c, maxOf(h, now), kp)
                if (f > 0) ahead[h] = f
            }
            h += 3600_000L
        }
        return seen to ahead
    }

    // ---------- fetching ----------

    /** Called every minute by the service: magnetometers every 10 min while dark, the Kp forecast every 3 h. */
    fun maybeFetch(ctx: Context) {
        val now = System.currentTimeMillis()
        val c = ctx.applicationContext
        if (now - lastKpTry >= KP_EVERY) {
            lastKpTry = now
            exec.execute { fetchKp(c) }
        }
        if (now - lastObsTry >= OBS_EVERY && Prefs.hasPlace(c) && Sun.elevation(now, Prefs.lat(c), Prefs.lon(c)) < -6.0) {
            lastObsTry = now
            exec.execute { fetchObservation(c) }
        }
    }

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept-Encoding", "gzip")
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            if (conn.responseCode != 200) throw java.io.IOException("HTTP ${conn.responseCode}")
            val stream = if ("gzip".equals(conn.contentEncoding, true)) java.util.zip.GZIPInputStream(conn.inputStream) else conn.inputStream
            return stream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchKp(c: Context) {
        val db = Db.get(c)
        try {
            val kp = parseKp(get("https://services.swpc.noaa.gov/products/noaa-planetary-k-index-forecast.json"))
            if (kp.isEmpty()) return
            sp(c).edit().putString("kpForecast", kp.joinToString(";") { "${it.first}:${it.second}" }).apply()
            version++
            db.logEvent("revontuliennuste", "Kp enintään ${"%.1f".format(java.util.Locale.ROOT, kp.maxOf { it.second })}")
        } catch (e: Exception) {
            db.logError("revontuliennuste", e.javaClass.simpleName + ": " + e.message)
        }
    }

    private fun fetchObservation(c: Context) {
        val db = Db.get(c)
        try {
            val now = System.currentTimeMillis()
            val lat = Prefs.lat(c)
            val lon = Prefs.lon(c)
            // Minutes not measured yet come back as NaN and are skipped by the parser
            val all = parseMagnetometer(get(observationUrl(now)))
            // All stations come back: take the one nearest the place
            val here = all.map { it.lat to it.lon }.distinct().minByOrNull { dist2(it.first, it.second, lat, lon) }
            val mine = if (here == null) emptyList() else all.filter { it.lat == here.first && it.lon == here.second }
            val st = here?.let { nearest(it.first, it.second) } ?: nearest(lat, lon)
            val act = activity(mine)
            if (act == null) {
                db.logEvent("revontulet", "${st.code}: ei tuoreita mittauksia")
                return
            }
            val lvl = levelFromActivity(st.lat, act)
            db.insertAurora(now, st.code, act, lvl, forecastLevel(c, now))
            version++
            db.logEvent("revontulet", "${st.code} ${act.toInt()} nT → " + listOf("ei", "mahdollisia", "todennäköisiä")[lvl])
        } catch (e: Exception) {
            db.logError("revontulet", e.javaClass.simpleName + ": " + e.message)
        }
    }
}
