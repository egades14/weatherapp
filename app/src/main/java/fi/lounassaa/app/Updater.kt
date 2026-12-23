package fi.lounassaa.app

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class Release(val build: Long, val url: String, val sha256: String?)

/**
 * Update check against the repository's GitHub releases, every 6 hours and from the Dev page.
 * Every build is published as a test version (a prerelease); a build is marked stable (latest) by
 * hand with the Promote workflow once it has run on a test tablet. A tablet follows the stable
 * builds, or with "Testiversiot" on the Dev page also the test versions.
 * The app does not download or install anything itself (Play Protect treats a sideloaded app that
 * installs APKs as harmful). When a newer build exists it shows a notification and a button in the
 * main view; both start a download with Android's download manager, whose notification opens
 * Android's installer.
 */
object Updater {
    const val API = "https://api.github.com/repos/egades14/weatherapp/releases/latest"
    /** All releases, newest first, test versions included. */
    const val LIST = "https://api.github.com/repos/egades14/weatherapp/releases?per_page=30"
    private const val UA = "Lounassaa/0.1 github.com/egades14/weatherapp"
    private const val CHANNEL = "update"
    private const val NOTIFICATION_ID = 7
    private const val INTERVAL_MS = 6 * 3600_000L
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var lastCheck = 0L
    @Volatile var busy = false

    /** Newest build on GitHub when it is newer than the installed one; 0 = none known. */
    @Volatile var available = 0L
        private set
    /** The release of [available], for its download address. */
    @Volatile var availableRelease: Release? = null
        private set

    /** The newest build-N release in GitHub's list of releases, test versions included, drafts not. */
    fun parseNewest(json: String): Release? {
        val a = JSONArray(json)
        var best: Release? = null
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (o.optBoolean("draft")) continue
            val r = parseRelease(o.toString()) ?: continue
            if (best == null || r.build > best.build) best = r
        }
        return best
    }

    fun parseRelease(json: String): Release? {
        val o = JSONObject(json)
        val build = o.optString("tag_name").removePrefix("build-").toLongOrNull() ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (!a.optString("name").endsWith(".apk")) continue
            val digest = a.optString("digest", "").removePrefix("sha256:").ifBlank { null }
            return Release(build, a.getString("browser_download_url"), digest)
        }
        return null
    }

    @Suppress("DEPRECATION")
    fun installedBuild(c: Context): Long {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    /** From the service once a minute: a check every 6 hours. */
    fun maybeCheck(c: Context) {
        val now = System.currentTimeMillis()
        if (now - lastCheck < INTERVAL_MS) return
        lastCheck = now
        check(c.applicationContext) { }
    }

    /** Checks GitHub; [report] gets one short status line (any thread). */
    fun check(c: Context, report: (String) -> Unit) {
        if (busy) {
            report("Tarkistus on jo käynnissä")
            return
        }
        busy = true
        exec.execute {
            val db = Db.get(c)
            try {
                val test = Prefs.testUpdates(c)
                val rel = (if (test) parseNewest(get(LIST)) else parseRelease(get(API)))
                    ?: throw RuntimeException("julkaisua ei löytynyt")
                val have = installedBuild(c)
                val channel = if (test) "testiversiot" else "vakaat"
                if (rel.build <= have) {
                    available = 0L
                    availableRelease = null
                    cancelNotification(c)
                    db.logEvent("päivitys", "ajan tasalla (build $have, $channel)")
                    report("Uusin versio on jo asennettu (build $have, $channel)")
                } else {
                    if (available != rel.build) {
                        db.logEvent("päivitys", "build ${rel.build} saatavilla ($channel)")
                        notify(c, rel.build)
                    }
                    availableRelease = rel
                    available = rel.build
                    report("Build ${rel.build} saatavilla")
                }
            } catch (e: Exception) {
                db.logError("päivitys", e.javaClass.simpleName + ": " + e.message)
                report("Tarkistus epäonnistui: ${e.message}")
            } finally {
                busy = false
            }
        }
    }

    @Volatile private var downloading = 0L

    /**
     * Downloads the newest APK to Downloads with Android's download manager. Its "download complete"
     * notification opens Android's installer, which asks for confirmation; this app installs nothing.
     */
    fun download(c: Context) {
        val rel = availableRelease ?: return
        val build = rel.build
        if (downloading == build) {
            android.widget.Toast.makeText(c, "Build $build latautuu jo", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val req = DownloadManager.Request(Uri.parse(rel.url))
            .setTitle("Lounassää build $build")
            .setDescription("Asenna napauttamalla, kun lataus on valmis")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .addRequestHeader("User-Agent", UA)
        val name = "lounassaa-build-$build.apk"
        if (Build.VERSION.SDK_INT >= 29) {
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        } else {
            req.setDestinationInExternalFilesDir(c, Environment.DIRECTORY_DOWNLOADS, name)
        }
        try {
            val id = c.getSystemService(DownloadManager::class.java).enqueue(req)
            c.getSharedPreferences("lounassaa", Context.MODE_PRIVATE).edit()
                .putLong("updateDownloadId", id).putLong("updateDownloadBuild", build).apply()
            downloading = build
            cancelNotification(c)
            Db.get(c).logEvent("päivitys", "ladataan build $build")
            android.widget.Toast.makeText(c, "Ladataan build $build. Lataukset aukeavat, kun lataus on valmis: asenna napauttamalla tiedostoa.", android.widget.Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Db.get(c).logError("päivitys", "lataus: ${e.javaClass.simpleName}")
            // Fallback: the browser
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /**
     * Our download finished: open the Downloads view, where tapping the APK starts Android's installer
     * (with the file manager as the installing app, so this app needs no install permission).
     * A notification does the same if the view cannot be opened right now.
     */
    fun downloadComplete(c: Context, id: Long) {
        val sp = c.getSharedPreferences("lounassaa", Context.MODE_PRIVATE)
        if (id != sp.getLong("updateDownloadId", -1L)) return
        val build = sp.getLong("updateDownloadBuild", 0L)
        downloading = 0L
        val dm = c.getSystemService(DownloadManager::class.java)
        val ok = dm.query(DownloadManager.Query().setFilterById(id)).use { cur ->
            cur.moveToFirst() && cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
        }
        val db = Db.get(c)
        if (!ok) {
            db.logError("päivitys", "lataus epäonnistui (build $build)")
            return
        }
        db.logEvent("päivitys", "build $build ladattu")
        val view = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Päivitykset", NotificationManager.IMPORTANCE_DEFAULT))
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Päivitys ladattu")
            .setContentText("Avaa Lataukset ja asenna napauttamalla lounassaa-build-$build.apk")
            .setContentIntent(PendingIntent.getActivity(c, 4, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
        }
        try {
            c.startActivity(view)
        } catch (e: Exception) {
            db.logError("päivitys", "Latauksia ei voitu avata: ${e.javaClass.simpleName}")
        }
    }

    private fun notify(c: Context, build: Long) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Päivitykset", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getBroadcast(
            c, 3, Intent(c, DownloadUpdateReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Uusi versio saatavilla")
            .setContentText("Lounassää build $build. Lataa napauttamalla.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
            // Notifications not allowed; the main view still shows the update button
        }
    }

    private fun cancelNotification(c: Context) {
        c.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    private fun get(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}

/** Tap on the "new version" notification: start the download. */
class DownloadUpdateReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        Updater.download(c)
    }
}

/** Android's download manager reports a finished download. */
class DownloadDoneReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        if (id >= 0) Updater.downloadComplete(c, id)
    }
}
