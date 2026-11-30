package fi.lounassaa.app

import android.content.Context
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime
import java.util.concurrent.Executors
import javax.xml.parsers.DocumentBuilderFactory

enum class WarnLevel { YELLOW, ORANGE, RED }

data class WarnArea(val name: String, val polygon: List<Pair<Double, Double>>)

data class Warning(
    val event: String,
    val level: WarnLevel,
    val onset: Long,
    val expires: Long,
    val headline: String,
    val areas: List<WarnArea>,
    val description: String = "",
    val instruction: String = "",
    val impacts: String = "",
    val probability: String = "",
) {
    val polygons: List<List<Pair<Double, Double>>> get() = areas.map { it.polygon }
}

/**
 * Official weather warnings for Finland: Finnish Meteorological Institute open CAP feed
 * (CC BY 4.0, source must be credited). Yr/MET Norway warnings cover Norway only.
 */
object Warnings {
    const val FEED = "https://alerts.fmi.fi/cap/feed/atom_fi-FI.xml"
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile var all: List<Warning> = emptyList()
    @Volatile var version = 0
    /** Last successful fetch of the feed; 0 = not yet. */
    @Volatile var lastOk = 0L
    @Volatile private var lastTry = 0L

    // ---------- simulation (Dev page) ----------

    @Volatile private var simulated: List<Warning> = emptyList()
    @Volatile private var simulatedUntil = 0L

    fun simulating(now: Long) = now < simulatedUntil && simulated.isNotEmpty()

    /** Real warnings plus any simulated ones that are still running. */
    fun current(now: Long): List<Warning> = if (simulating(now)) all + simulated else all

    private val simEvents = listOf(
        "Pakkasvaroitus", "Maastopalovaroitus", "Hellevaroitus", "Jalankulkusää", "Sadevaroitus",
        "Raju ukonilma", "Liikennesää", "Tuulivaroitus", "UV-tiedote",
    )

    /** 2–5 random warnings over the given place for 10 minutes; some in effect now, some starting later. */
    fun simulate(lat: Double, lon: Double, minutes: Int = 10) {
        val now = System.currentTimeMillis()
        val r = java.util.Random()
        val n = 2 + r.nextInt(4)
        val square = listOf(lat - 0.5 to lon - 1.0, lat + 0.5 to lon - 1.0, lat + 0.5 to lon + 1.0, lat - 0.5 to lon + 1.0, lat - 0.5 to lon - 1.0)
        simulated = simEvents.shuffled(r).take(n).map { ev ->
            val later = r.nextInt(3) == 0
            val onset = if (later) now + (2 + r.nextInt(18)) * 3600_000L else now - 3600_000L
            Warning(
                ev, WarnLevel.values()[r.nextInt(3)], onset, onset + 24 * 3600_000L, "$ev (simulaatio)",
                listOf(WarnArea("Simuloitu alue", square)),
                "Simuloitu varoitus testausta varten. Varsinaisessa varoituksessa tässä on Ilmatieteen laitoksen kuvaus tilanteesta.",
                "", "Tyypilliset vaikutukset kuvataan tässä.", "${30 + r.nextInt(60)}%",
            )
        }
        simulatedUntil = now + minutes * 60_000L
        version++
    }

    fun stopSimulation() {
        simulated = emptyList()
        simulatedUntil = 0L
        version++
    }

    private fun Element.children(name: String): List<Element> {
        val out = ArrayList<Element>()
        var n = firstChild
        while (n != null) {
            if (n is Element && (n.localName ?: n.nodeName).substringAfter(':') == name) out.add(n)
            n = n.nextSibling
        }
        return out
    }

    private fun Element.text(name: String): String = children(name).firstOrNull()?.textContent?.trim() ?: ""

    private fun time(s: String): Long = try {
        OffsetDateTime.parse(s).toInstant().toEpochMilli()
    } catch (e: Exception) {
        0L
    }

    fun parsePolygon(s: String): List<Pair<Double, Double>> = s.trim().split(Regex("\\s+")).mapNotNull { p ->
        val ll = p.split(",")
        if (ll.size == 2) ll[0].toDoubleOrNull()?.let { a -> ll[1].toDoubleOrNull()?.let { b -> a to b } } else null
    }

    /** Parses the Atom feed with embedded CAP alerts; Finnish info blocks only, cancellations dropped. */
    fun parseFeed(xml: ByteArray): List<Warning> {
        val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = f.newDocumentBuilder().parse(ByteArrayInputStream(xml))
        val alerts = doc.getElementsByTagNameNS("*", "alert")
        val out = ArrayList<Warning>()
        for (i in 0 until alerts.length) {
            val alert = alerts.item(i) as Element
            if (alert.text("msgType") == "Cancel") continue
            for (info in alert.children("info")) {
                if (info.text("language") != "fi-FI") continue
                val color = info.children("parameter").firstOrNull { it.text("valueName") == "color" }?.text("value") ?: ""
                val level = when (color.lowercase()) {
                    "red" -> WarnLevel.RED
                    "orange" -> WarnLevel.ORANGE
                    else -> when (info.text("severity")) {
                        "Extreme" -> WarnLevel.RED
                        "Severe" -> WarnLevel.ORANGE
                        else -> WarnLevel.YELLOW
                    }
                }
                val areas = info.children("area").flatMap { a ->
                    a.children("polygon").map { WarnArea(a.text("areaDesc"), parsePolygon(it.textContent)) }
                }.filter { it.polygon.size >= 3 }
                val params = info.children("parameter").associate { it.text("valueName") to it.text("value") }
                val prob = params["probability"]?.let { p -> if (p.isNotBlank()) p + (params["probabilityUom"] ?: "") else "" } ?: ""
                out.add(
                    Warning(
                        info.text("event"), level, time(info.text("onset").ifEmpty { info.text("effective") }),
                        time(info.text("expires")), info.text("headline"), areas,
                        info.text("description"), info.text("instruction"), params["typicalImpacts"] ?: "", prob,
                    )
                )
            }
        }
        return out
    }

    /** Ray casting; polygon points are (lat, lon). */
    fun contains(poly: List<Pair<Double, Double>>, lat: Double, lon: Double): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val (yi, xi) = poly[i]
            val (yj, xj) = poly[j]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Area names of the warning that contain the place. */
    fun areasAt(w: Warning, lat: Double, lon: Double): List<String> =
        w.areas.filter { contains(it.polygon, lat, lon) }.map { it.name }.filter { it.isNotBlank() }.distinct()

    /** Warnings for the place that are in effect now or start within [aheadMs], most severe first, one per event. */
    fun forPlace(list: List<Warning>, lat: Double, lon: Double, now: Long, aheadMs: Long = 24 * 3600_000L): List<Warning> =
        list.filter { w -> w.expires > now && w.onset < now + aheadMs && w.polygons.any { contains(it, lat, lon) } }
            .sortedWith(compareByDescending<Warning> { it.level }.thenBy { it.onset })
            .distinctBy { it.event }

    fun maybeFetch(ctx: Context, screenOn: Boolean) {
        val now = System.currentTimeMillis()
        val every = if (screenOn) 20 * 60_000L else 2 * 3600_000L
        if (now - lastTry < every) return
        lastTry = now
        val c = ctx.applicationContext
        exec.execute {
            try {
                val conn = URL(FEED).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                conn.setRequestProperty("User-Agent", "Lounassaa/0.1 github.com/egades14/weatherapp")
                val bytes = try {
                    if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
                    conn.inputStream.use { it.readBytes() }
                } finally {
                    conn.disconnect()
                }
                all = parseFeed(bytes)
                lastOk = System.currentTimeMillis()
                version++
            } catch (e: Exception) {
                Db.get(c).logError("varoitukset_haku", e.javaClass.simpleName + ": " + e.message)
            }
        }
    }
}
