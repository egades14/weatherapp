package fi.lounassaa.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class Season(val from: LocalDate, val to: LocalDate, val days: Set<DayOfWeek>, val hours: String)
data class Exception1(val date: LocalDate, val hours: String?, val closed: Boolean)
data class MenuSource(val type: String, val url: String)

data class Restaurant(
    val id: String,
    val name: String,
    val village: String,
    val text: String,
    val price: String,
    val seasons: List<Season>,
    val exceptions: List<Exception1>,
    val menu: MenuSource?,
    val unverified: Boolean,
    val note: String,
)

/** What the panel shows for one restaurant today. */
data class LunchToday(val r: Restaurant, val hours: String, val dish: String?, val failed: Boolean)

/** Result of reading a restaurant's own menu page for one day. */
data class MenuResult(val date: LocalDate, val dish: String?, val ok: Boolean, val fetched: Long)

/**
 * Lunch data. Restaurant rules come from config/restaurants.json in the public repository (fetched
 * twice a day, bundled copy as fallback). Static rules give season, weekdays, hours and price; an
 * "html" menu source is read for today's dish where a restaurant publishes one.
 */
object Lunch {
    /**
     * The lunch list is switched off from build 129: the weather rating buttons are in its place.
     * The code stays; true brings back the panel, the settings section, the fetching and the notice.
     */
    const val ENABLED = false

    const val CONFIG_URL = "https://raw.githubusercontent.com/egades14/weatherapp/main/config/restaurants.json"
    /** Weekly menus collected by the scheduled task (approved via pull request). */
    const val MENUS_URL = "https://raw.githubusercontent.com/egades14/weatherapp/main/config/menus.json"
    private const val UA = "Lounassaa/0.1 github.com/egades14/weatherapp"
    private val exec = Executors.newSingleThreadExecutor()
    private val dayNames = listOf("ma", "ti", "ke", "to", "pe", "la", "su")

    @Volatile private var restaurants: List<Restaurant>? = null
    @Volatile var version = 0
    @Volatile private var lastConfigTry = 0L
    @Volatile private var lastMenusTry = 0L
    /** restaurant id -> date -> dish text, from menus.json; past dates are dropped. */
    @Volatile private var weekly: Map<String, Map<LocalDate, String>>? = null
    val menus = ConcurrentHashMap<String, MenuResult>()
    private val lastMenuTry = ConcurrentHashMap<String, Long>()

    // ---------- parsing (pure) ----------

    fun parseDays(s: String): Set<DayOfWeek> {
        val out = HashSet<DayOfWeek>()
        for (part in s.lowercase().split(",")) {
            val p = part.trim()
            if (p.isEmpty()) continue
            val range = p.split("-", "–")
            val a = dayNames.indexOf(range[0].trim())
            val b = if (range.size > 1) dayNames.indexOf(range[1].trim()) else a
            if (a < 0 || b < 0) continue
            var i = a
            while (true) {
                out.add(DayOfWeek.of(i + 1))
                if (i == b) break
                i = (i + 1) % 7
            }
        }
        return out
    }

    fun parseConfig(json: String): List<Restaurant> {
        val arr = JSONObject(json).getJSONArray("restaurants")
        val out = ArrayList<Restaurant>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val seasons = ArrayList<Season>()
            o.optJSONArray("seasons")?.let { sa ->
                for (j in 0 until sa.length()) {
                    val s = sa.getJSONObject(j)
                    seasons.add(
                        Season(
                            LocalDate.parse(s.getString("from")), LocalDate.parse(s.getString("to")),
                            parseDays(s.optString("days", "ma-su")), s.optString("hours", "")
                        )
                    )
                }
            }
            val exceptions = ArrayList<Exception1>()
            o.optJSONArray("exceptions")?.let { ea ->
                for (j in 0 until ea.length()) {
                    val e = ea.getJSONObject(j)
                    exceptions.add(
                        Exception1(
                            LocalDate.parse(e.getString("date")),
                            e.optString("hours", "").ifEmpty { null }, e.optBoolean("closed", false)
                        )
                    )
                }
            }
            val menu = o.optJSONObject("menu")?.let { MenuSource(it.optString("type"), it.optString("url")) }
            out.add(
                Restaurant(
                    o.getString("id"), o.getString("name"), o.optString("village"), o.optString("text"),
                    o.optString("price"), seasons, exceptions, menu, o.optBoolean("unverified", false), o.optString("note")
                )
            )
        }
        return out
    }

    /** Opening hours today, or null when there is no lunch today. No seasons = always (hours unknown). */
    fun hoursOn(r: Restaurant, date: LocalDate): String? {
        val ex = r.exceptions.firstOrNull { it.date == date }
        if (ex?.closed == true) return null
        if (r.seasons.isEmpty()) return ex?.hours ?: ""
        val s = r.seasons.firstOrNull { !date.isBefore(it.from) && !date.isAfter(it.to) && date.dayOfWeek in it.days }
            ?: return null
        return ex?.hours ?: s.hours
    }

    /** Today's dish from page text with lines like "Ti 2.12.2025 Kana & Riisi". */
    fun extractDay(text: String, date: LocalDate): String? {
        val d = date.dayOfMonth
        val m = date.monthValue
        val re = Regex("(^|\\s)0?$d\\.0?$m\\.(${date.year})?(\\s|$)")
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for ((i, line) in lines.withIndex()) {
            val hit = re.find(line) ?: continue
            val rest = line.substring(hit.range.last + 1).trim().trimStart('-', '–', ':').trim()
            if (rest.isNotEmpty()) return rest
            return lines.getOrNull(i + 1)
        }
        return null
    }

    /** Page HTML to plain lines (block tags become line breaks). */
    fun htmlToText(html: String): String {
        val noScripts = html.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
        val breaks = noScripts.replace(Regex("(?i)<br\\s*/?>|</(p|div|li|h\\d|tr)>"), "\n")
        val stripped = breaks.replace(Regex("<[^>]+>"), " ")
        return decodeEntities(stripped).lines().joinToString("\n") { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
    }

    private fun decodeEntities(s: String): String {
        var t = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#8211;", "–")
            .replace("&auml;", "ä").replace("&ouml;", "ö").replace("&Auml;", "Ä").replace("&Ouml;", "Ö")
            .replace("&aring;", "å").replace("&lt;", "<").replace("&gt;", ">").replace("&#039;", "'")
        t = Regex("&#(\\d+);").replace(t) { it.groupValues[1].toInt().toChar().toString() }
        return t
    }

    fun parseMenus(json: String, today: LocalDate): Map<String, Map<LocalDate, String>> {
        val menus = JSONObject(json).optJSONObject("menus") ?: return emptyMap()
        val out = HashMap<String, Map<LocalDate, String>>()
        for (id in menus.keys()) {
            val days = menus.optJSONObject(id)?.optJSONObject("days") ?: continue
            val m = HashMap<LocalDate, String>()
            for (d in days.keys()) {
                val date = try { LocalDate.parse(d) } catch (e: Exception) { continue }
                if (date.isBefore(today)) continue
                val text = days.optString(d).trim()
                if (text.isNotEmpty()) m[date] = text
            }
            if (m.isNotEmpty()) out[id] = m
        }
        return out
    }

    private fun menusFile(c: Context) = File(c.filesDir, "menus.json")

    private fun weekly(c: Context): Map<String, Map<LocalDate, String>> {
        val today = LocalDate.now()
        weekly?.let { w -> return w.mapValues { (_, m) -> m.filterKeys { !it.isBefore(today) } } }
        val text = try { menusFile(c).takeIf { it.exists() }?.readText() } catch (e: Exception) { null }
        val w = text?.let { try { parseMenus(it, today) } catch (e: Exception) { null } } ?: emptyMap()
        weekly = w
        return w
    }

    private fun fetchMenus(c: Context) {
        try {
            val text = get(MENUS_URL)
            val w = parseMenus(text, LocalDate.now())
            // Store only what is still current: old lists are not kept on the tablet.
            menusFile(c).writeText(text)
            weekly = w
            version++
        } catch (e: Exception) {
            Db.get(c).logError("lounaslistat_haku", e.javaClass.simpleName + ": " + e.message)
        }
    }

    // ---------- config ----------

    private fun cacheFile(c: Context) = File(c.filesDir, "restaurants.json")

    /** When the restaurant data was last fetched successfully; 0 = never (only the bundled copy). */
    fun lastConfigOk(c: Context): Long = cacheFile(c).let { if (it.exists()) it.lastModified() else 0L }

    fun restaurants(c: Context): List<Restaurant> {
        restaurants?.let { return it }
        val text = try {
            cacheFile(c).takeIf { it.exists() }?.readText()
        } catch (e: Exception) {
            null
        } ?: c.assets.open("restaurants.json").bufferedReader().use { it.readText() }
        val list = try {
            parseConfig(text)
        } catch (e: Exception) {
            Db.get(c).logError("ravintolat_asetus", e.javaClass.simpleName + ": " + e.message)
            parseConfig(c.assets.open("restaurants.json").bufferedReader().use { it.readText() })
        }
        restaurants = list
        Db.get(c).syncRestaurants(list)
        return list
    }

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", UA)
        try {
            if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** Called once a minute from the service; does the network work only when due. */
    fun maybeRefresh(ctx: Context) {
        val c = ctx.applicationContext
        val now = System.currentTimeMillis()
        if (now - lastConfigTry > 12 * 3600_000L) {
            lastConfigTry = now
            exec.execute { fetchConfig(c) }
        }
        val today = LocalDate.now()
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        // Weekly menus: hourly 7–15 (new lists arrive on Mondays once approved), otherwise every 6 h
        val menusEvery = if (hour in 7..15) 3600_000L else 6 * 3600_000L
        if (now - lastMenusTry > menusEvery) {
            lastMenusTry = now
            exec.execute { fetchMenus(c) }
        }
        menus.entries.removeIf { it.value.date.isBefore(today) }
        for (r in restaurants(c)) {
            val src = r.menu ?: continue
            if (src.type != "html" || hoursOn(r, today) == null) continue
            val have = menus[r.id]
            val last = lastMenuTry[r.id] ?: 0L
            val due = have == null || have.date != today ||
                (hour in 6..14 && !(have.ok && have.dish != null) && now - last > 2 * 3600_000L)
            if (!due || now - last < 10 * 60_000L) continue
            lastMenuTry[r.id] = now
            exec.execute { fetchMenu(c, r, today) }
        }
    }

    private fun fetchConfig(c: Context) {
        try {
            val text = get(CONFIG_URL)
            val list = parseConfig(text)
            cacheFile(c).writeText(text)
            restaurants = list
            Db.get(c).syncRestaurants(list)
            version++
        } catch (e: Exception) {
            Db.get(c).logError("ravintolat_haku", e.javaClass.simpleName + ": " + e.message)
        }
    }

    private fun fetchMenu(c: Context, r: Restaurant, date: LocalDate) {
        val now = System.currentTimeMillis()
        try {
            val dish = extractDay(htmlToText(get(r.menu!!.url)), date)
            menus[r.id] = MenuResult(date, dish, true, now)
        } catch (e: Exception) {
            menus[r.id] = MenuResult(date, null, false, now)
            Db.get(c).logError("lounaslista_haku", "${r.id}: " + e.javaClass.simpleName + ": " + e.message)
        }
        version++
    }

    /**
     * Restaurants with lunch on [date], in the user's order, hidden ones left out. The dish comes from
     * the weekly menus file, or for today from the restaurant's own page.
     */
    fun forDate(c: Context, date: LocalDate = LocalDate.now()): List<LunchToday> {
        val byId = restaurants(c).associateBy { it.id }
        val w = weekly(c)
        val today = LocalDate.now()
        return Db.get(c).restaurantOrder().filter { !it.hidden }.mapNotNull { o ->
            val r = byId[o.id] ?: return@mapNotNull null
            val hours = hoursOn(r, date) ?: return@mapNotNull null
            val fromWeek = w[r.id]?.get(date)
            val m = if (date == today) menus[r.id]?.takeIf { it.date == date } else null
            LunchToday(r, hours, fromWeek ?: m?.dish, fromWeek == null && r.menu != null && m != null && !m.ok)
        }
    }

    fun dayLabel(d: DayOfWeek) = dayNames[d.value - 1]
}
