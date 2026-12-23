package fi.lounassaa.app

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Calendar
import java.util.concurrent.Executors

data class Release(val build: Long, val url: String, val sha256: String?)

/**
 * Update check against the repository's GitHub releases, every 6 hours and from the Dev page.
 * Silent update (Android 12+, once the user has let Lounassää install apps): the APK is downloaded
 * and checked (SHA-256 from GitHub, package name, build number) and installed between 3 and 5 at
 * night with Android's package installer, without asking once Lounassää installed the previous
 * version itself; the first time Android asks for one confirmation. Without the permission the
 * old way below is used. Builds 43–47 installed themselves too and got Play Protect's "Harmful app
 * blocked"; this is tried again on a test tablet before any build with it is marked stable.
 * Every build is published as a test version (a prerelease); a build is marked stable (latest) by
 * hand with the Promote workflow once it has run on a test tablet. A tablet follows the stable
 * builds, or with "Testiversiot" on the Dev page also the test versions.
 * The old way, without the permission: a notification and a button in the main view start a
 * download with Android's download manager, whose notification opens Android's installer.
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

    private const val READY_FILE = "paivitys.apk"
    @Volatile private var lastInstallTry = 0L

    /** Silent update is possible: Android 12+ and Lounassää may install apps. */
    fun canInstallSilently(c: Context): Boolean =
        Build.VERSION.SDK_INT >= 31 && c.packageManager.canRequestPackageInstalls()

    /** The app that installed the current version (silent only when it is Lounassää itself). */
    @Suppress("DEPRECATION")
    fun installer(c: Context): String? = try {
        if (Build.VERSION.SDK_INT >= 30) c.packageManager.getInstallSourceInfo(c.packageName).installingPackageName
        else c.packageManager.getInstallerPackageName(c.packageName)
    } catch (e: Exception) {
        null
    }

    /** One line for the Dev page and the backup's tila.json. */
    fun silentStatus(c: Context): String = when {
        Build.VERSION.SDK_INT < 31 -> "hiljainen asennus ei mahdollinen (Android ${Build.VERSION.RELEASE})"
        !c.packageManager.canRequestPackageInstalls() -> "hiljainen asennus pois (ei asennuslupaa)"
        installer(c) == c.packageName -> "hiljainen asennus käytössä"
        else -> "hiljainen asennus käytössä; seuraava päivitys pyytää kerran hyväksynnän"
    }

    private fun inNightWindow(): Boolean = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 3..4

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

    /** From the service once a minute: a downloaded update is installed between 3 and 5. */
    fun maybeInstall(c: Context) {
        val now = System.currentTimeMillis()
        if (busy || now - lastInstallTry < 3600_000L || !inNightWindow()) return
        val ready = Prefs.updateReady(c)
        if (ready <= installedBuild(c) || !canInstallSilently(c)) return
        lastInstallTry = now
        val app = c.applicationContext
        exec.execute {
            try {
                install(app, File(app.filesDir, READY_FILE), ready)
            } catch (e: Exception) {
                failed(app, "asennus: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /**
     * The update button (main view, Dev page): silently when possible, now; otherwise the download
     * that Android's installer finishes. Call on the main thread.
     */
    fun update(c: Context) {
        val rel = availableRelease ?: return
        if (!canInstallSilently(c)) {
            download(c)
            return
        }
        val app = c.applicationContext
        android.widget.Toast.makeText(c, "Asennetaan build ${rel.build}…", android.widget.Toast.LENGTH_SHORT).show()
        exec.execute {
            try {
                install(app, fetchApk(app, rel), rel.build)
            } catch (e: Exception) {
                failed(app, "päivitys: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** Downloads and checks the APK of [rel] once; returns the file ready to install. */
    private fun fetchApk(c: Context, rel: Release): File {
        val f = File(c.filesDir, READY_FILE)
        if (Prefs.updateReady(c) == rel.build && f.exists()) return f
        Prefs.setUpdateReady(c, 0L)
        val tmp = File(c.filesDir, "$READY_FILE.osa")
        val conn = (URL(rel.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", UA)
        }
        try {
            if (conn.responseCode != 200) throw RuntimeException("lataus HTTP ${conn.responseCode}")
            val md = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { inp ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        md.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (rel.sha256 != null && !hex.equals(rel.sha256, ignoreCase = true)) {
                tmp.delete()
                throw RuntimeException("tarkistussumma ei täsmää")
            }
        } finally {
            conn.disconnect()
        }
        @Suppress("DEPRECATION")
        val info = c.packageManager.getPackageArchiveInfo(tmp.path, 0) ?: throw RuntimeException("APK ei kelpaa")
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        if (info.packageName != c.packageName || code != rel.build) {
            tmp.delete()
            throw RuntimeException("väärä paketti ${info.packageName} build $code")
        }
        if (!tmp.renameTo(f)) throw RuntimeException("tallennus epäonnistui")
        Prefs.setUpdateReady(c, rel.build)
        Db.get(c).logEvent("päivitys", "build ${rel.build} ladattu ja tarkistettu")
        return f
    }

    /** Hands the APK to Android's package installer; the result comes to InstallResultReceiver. */
    private fun install(c: Context, f: File, build: Long) {
        if (!f.exists()) throw RuntimeException("ladattu tiedosto puuttuu")
        val pi = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setSize(f.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            f.inputStream().use { inp ->
                s.openWrite("lounassaa.apk", 0, f.length()).use { out ->
                    inp.copyTo(out)
                    s.fsync(out)
                }
            }
            Prefs.setUpdateInstalling(c, build)
            Prefs.setUpdateResult(c, "${stamp()} asennetaan build $build")
            Db.get(c).logEvent("päivitys", "asennetaan build $build")
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val done = Intent(c, InstallResultReceiver::class.java).putExtra("build", build)
            s.commit(PendingIntent.getBroadcast(c, 5, done, flags).intentSender)
        }
    }

    private fun stamp(): String = java.text.SimpleDateFormat("d.M. HH:mm", java.util.Locale("fi", "FI")).format(java.util.Date())

    /** A silent update failed: recorded, and the old way (notification, download) is offered. */
    fun failed(c: Context, msg: String) {
        Prefs.setUpdateInstalling(c, 0L)
        Prefs.setUpdateResult(c, "${stamp()} VIRHE: $msg")
        Db.get(c).logError("päivitys", msg)
        if (available > 0) notify(c, available)
    }

    /** Android wants the user to confirm (the first silent update): a notification opens the dialog. */
    fun askConfirmation(c: Context, confirm: Intent?, build: Long) {
        Prefs.setUpdateResult(c, "${stamp()} build $build odottaa hyväksyntää")
        Db.get(c).logEvent("päivitys", "build $build: Android pyytää hyväksynnän")
        if (confirm == null) return
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Päivitykset", NotificationManager.IMPORTANCE_DEFAULT))
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Hyväksy päivitys")
            .setContentText("Lounassää build $build on valmis asennettavaksi. Napauta ja valitse Päivitä.")
            .setContentIntent(PendingIntent.getActivity(c, 6, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
        }
        // Not at night: the dialog would wait on a dark screen
        if (!inNightWindow()) {
            try {
                c.startActivity(confirm)
            } catch (e: Exception) {
            }
        }
    }

    /** After an update (MY_PACKAGE_REPLACED): records it and, after a silent one, reopens the main view. */
    fun onReplaced(c: Context) {
        val have = installedBuild(c)
        val pending = Prefs.updateInstalling(c)
        Prefs.setUpdateResult(c, "${stamp()} build $have asennettu" + if (pending == have) " (hiljaa)" else "")
        Db.get(c).logEvent("päivitys", "build $have asennettu")
        if (Prefs.updateReady(c) <= have) {
            Prefs.setUpdateReady(c, 0L)
            File(c.filesDir, READY_FILE).delete()
        }
        if (pending > 0L) {
            Prefs.setUpdateInstalling(c, 0L)
            if (pending == have && !Night.isNight(c)) Night.launch(c, DayActivity::class.java, wake = false)
        }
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
                    val silent = canInstallSilently(c)
                    if (available != rel.build) {
                        db.logEvent("päivitys", "build ${rel.build} saatavilla ($channel)")
                        if (!silent) notify(c, rel.build)
                    }
                    availableRelease = rel
                    available = rel.build
                    // Silent: download and check now, install at night (maybeInstall)
                    if (silent) {
                        try {
                            fetchApk(c, rel)
                        } catch (e: Exception) {
                            failed(c, "lataus: ${e.javaClass.simpleName}: ${e.message}")
                        }
                    }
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

/** Android's package installer reports how a silent update went. */
class InstallResultReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val build = intent.getLongExtra("build", 0L)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                Updater.askConfirmation(c, confirm, build)
            }
            PackageInstaller.STATUS_SUCCESS -> Db.get(c).logEvent("päivitys", "build $build: asennus onnistui")
            else -> Updater.failed(c, "build $build: tila $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""}".trim())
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
