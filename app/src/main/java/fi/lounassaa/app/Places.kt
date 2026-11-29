package fi.lounassaa.app

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

data class PlaceResults(val places: List<Place>, val fromOsm: Boolean, val error: String? = null)

/**
 * Place search for the forecast location. Android's own geocoder first (no key), OpenStreetMap
 * Nominatim as fallback. Searches run only when the user presses the button (Nominatim forbids
 * search-as-you-type) and Nominatim results carry OpenStreetMap attribution.
 */
object Places {
    private val exec = Executors.newSingleThreadExecutor()
    private val fi = Locale("fi", "FI")

    fun search(ctx: Context, query: String, done: (PlaceResults) -> Unit) {
        val c = ctx.applicationContext
        exec.execute {
            val q = query.trim()
            val res = try {
                val g = geocoder(c, q)
                if (g.isNotEmpty()) PlaceResults(g, false) else PlaceResults(nominatim(q), true)
            } catch (e: Exception) {
                try {
                    PlaceResults(nominatim(q), true)
                } catch (e2: Exception) {
                    Db.get(c).logError("paikkahaku", e2.javaClass.simpleName + ": " + e2.message)
                    PlaceResults(emptyList(), false, "Haku epäonnistui: ${e2.message}")
                }
            }
            done(res)
        }
    }

    private fun label(a: Address): Place? {
        if (!a.hasLatitude() || !a.hasLongitude()) return null
        val name = a.locality ?: a.featureName ?: a.subAdminArea ?: a.adminArea ?: return null
        val detail = listOfNotNull(a.subAdminArea, a.adminArea, a.countryName)
            .filter { it != name }.distinct().joinToString(", ")
        return Place(name, detail, a.latitude, a.longitude)
    }

    @Suppress("DEPRECATION")
    private fun geocoder(c: Context, q: String): List<Place> {
        if (!Geocoder.isPresent()) return emptyList()
        val g = Geocoder(c, fi)
        val list: List<Address> = if (Build.VERSION.SDK_INT >= 33) {
            val latch = java.util.concurrent.CountDownLatch(1)
            var out: List<Address>? = null
            g.getFromLocationName(q, 8, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: MutableList<Address>) {
                    out = addresses
                    latch.countDown()
                }
                override fun onError(errorMessage: String?) {
                    latch.countDown()
                }
            })
            latch.await(15, java.util.concurrent.TimeUnit.SECONDS)
            out ?: emptyList()
        } else {
            g.getFromLocationName(q, 8) ?: emptyList()
        }
        return list.mapNotNull { label(it) }.distinctBy { "${it.name}|${it.detail}" }
    }

    private fun nominatim(q: String): List<Place> {
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&accept-language=fi&q=" +
            URLEncoder.encode(q, "UTF-8")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", "Lounassaa/0.1 github.com/egades14/weatherapp")
        try {
            if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
            return parseNominatim(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    fun parseNominatim(json: String): List<Place> {
        val arr = JSONArray(json)
        val out = ArrayList<Place>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val parts = o.optString("display_name").split(", ")
            out.add(
                Place(
                    o.optString("name").ifEmpty { parts.first() },
                    parts.drop(1).takeLast(3).joinToString(", "),
                    o.getString("lat").toDouble(),
                    o.getString("lon").toDouble(),
                )
            )
        }
        return out
    }

    fun coordText(p: Place): String = String.format(fi, "%.4f° N, %.4f° E", p.lat, p.lon)
}
