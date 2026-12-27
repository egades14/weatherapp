package fi.lounassaa.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * A POST to the Apps Script web app (the backup address). Apps Script answers with a redirect to the
 * result, which is followed by hand. Returns the answer; throws if it is not {"ok": true}.
 */
object ScriptPost {
    fun post(c: Context, body: JSONObject): JSONObject {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        var conn = (URL(Prefs.backupUrl(c)).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            instanceFollowRedirects = false
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        conn.outputStream.use { it.write(bytes) }
        var code = conn.responseCode
        var hops = 0
        while (code in 300..399 && hops < 4) {
            val loc = conn.getHeaderField("Location") ?: break
            conn.disconnect()
            conn = (URL(loc).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
            }
            code = conn.responseCode
            hops++
        }
        val text = try {
            (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        } finally {
            conn.disconnect()
        }
        if (code !in 200..299) throw RuntimeException("HTTP $code")
        val res = try { JSONObject(text) } catch (e: Exception) { throw RuntimeException("outo vastaus: ${text.take(80)}") }
        if (!res.optBoolean("ok")) throw RuntimeException(res.optString("error", "tuntematon virhe"))
        return res
    }
}
