package fi.lounassaa.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Feedback from the settings (build 144): a text and its writing time go through the backup's web app
 * (action "feedback", the backup key) to the end of the feedback file in Drive. Without a connection
 * the text waits in the settings and is sent with the next minute's tick. The text is the writer's own:
 * it never goes to the logs, the backup files or the web page.
 */
object Feedback {
    const val MAX_CHARS = 2000
    private const val RETRY_MS = 10 * 60_000L
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var lastTry = 0L

    /** The text as it is sent: line breaks unified, trimmed, at most [MAX_CHARS]; null if empty. */
    fun clean(text: String): String? =
        text.replace("\r\n", "\n").replace('\r', '\n').trim().take(MAX_CHARS).ifEmpty { null }

    /** Queues [text] and sends the queue now; [done] (any thread) gets the result line. */
    fun send(c: Context, text: String, done: (String) -> Unit) {
        val t = clean(text) ?: return done("Palaute on tyhjä")
        if (Prefs.backupUrl(c).isEmpty()) return done("Palautteen lähetys tarvitsee varmuuskopion asetukset")
        synchronized(this) {
            val q = queue(c)
            q.put(JSONObject().put("t", System.currentTimeMillis() / 1000).put("text", t))
            Prefs.setFeedbackQueue(c, q.toString())
        }
        exec.execute { done(flush(c)) }
    }

    /** From the service's tick: retries waiting feedback every 10 minutes. */
    fun maybeRun(c: Context) {
        val now = System.currentTimeMillis()
        if (Prefs.feedbackQueue(c).isEmpty() || now - lastTry < RETRY_MS || Prefs.backupUrl(c).isEmpty()) return
        lastTry = now
        exec.execute { flush(c) }
    }

    private fun queue(c: Context): JSONArray =
        try { JSONArray(Prefs.feedbackQueue(c).ifEmpty { "[]" }) } catch (e: Exception) { JSONArray() }

    /** Sends the waiting feedback oldest first; stops at the first failure and keeps the rest. */
    private fun flush(c: Context): String {
        lastTry = System.currentTimeMillis()
        var sent = 0
        while (true) {
            val item = synchronized(this) { queue(c).optJSONObject(0) } ?: break
            try {
                ScriptPost.post(c, JSONObject()
                    .put("action", "feedback")
                    .put("key", Prefs.backupKey(c))
                    .put("build", Updater.installedBuild(c))
                    .put("t", item.optLong("t"))
                    .put("text", item.optString("text")))
            } catch (e: Exception) {
                // Only the error, never the text
                Db.get(c).logError("palaute", e.message ?: e.javaClass.simpleName)
                return if (sent > 0) "Palautetta lähetetty, osa odottaa: ${e.message}"
                else "Palaute tallennettiin ja lähetetään, kun yhteys toimii (${e.message})"
            }
            synchronized(this) {
                val q = queue(c)
                val rest = JSONArray()
                for (i in 1 until q.length()) rest.put(q.get(i))
                Prefs.setFeedbackQueue(c, if (rest.length() == 0) "" else rest.toString())
            }
            sent++
        }
        return if (sent > 0) "Kiitos, palaute lähetetty" else "Ei lähetettävää palautetta"
    }
}
