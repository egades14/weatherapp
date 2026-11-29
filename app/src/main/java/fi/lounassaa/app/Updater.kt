package fi.lounassaa.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.Executors

data class Release(val build: Long, val url: String, val sha256: String?)

/**
 * Self-update from the repository's GitHub releases. Checked once a day at about 4 a.m. (screen off)
 * and from the Dev page. Android accepts the update only if it is signed with the same key.
 * The first update needs a tap on Android's confirmation; after that this app is the installer of
 * record and later updates can install without a tap (Android 12+).
 */
object Updater {
    const val API = "https://api.github.com/repos/egades14/weatherapp/releases/latest"
    private const val UA = "Lounassaa/0.1 github.com/egades14/weatherapp"
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var lastDailyCheck: LocalDate? = null
    @Volatile var busy = false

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

    fun canInstall(c: Context): Boolean = c.packageManager.canRequestPackageInstalls()

    /** From the service once a minute: one check a day between 4 and 5 a.m. */
    fun maybeDaily(c: Context) {
        val today = LocalDate.now()
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (hour != 4 || lastDailyCheck == today) return
        lastDailyCheck = today
        check(c.applicationContext) { }
    }

    /** Checks, downloads, verifies and starts the install. [report] gets short status lines (any thread). */
    fun check(c: Context, report: (String) -> Unit) {
        if (busy) {
            report("Päivitys on jo käynnissä")
            return
        }
        busy = true
        exec.execute {
            val db = Db.get(c)
            try {
                val rel = parseRelease(get(API)) ?: throw RuntimeException("julkaisua ei löytynyt")
                val have = installedBuild(c)
                if (rel.build <= have) {
                    db.logEvent("päivitys", "ajan tasalla (build $have)")
                    report("Uusin versio on jo asennettu (build $have)")
                    return@execute
                }
                if (!canInstall(c)) {
                    db.logError("päivitys", "ei lupaa asentaa sovelluksia")
                    report("Build ${rel.build} saatavilla, mutta asennuslupa puuttuu. Salli se asetuksista.")
                    return@execute
                }
                report("Ladataan build ${rel.build}…")
                val file = File(c.cacheDir, "update.apk")
                download(rel.url, file)
                if (rel.sha256 != null) {
                    val sum = sha256(file)
                    if (!sum.equals(rel.sha256, ignoreCase = true)) {
                        file.delete()
                        throw RuntimeException("tarkiste ei täsmää")
                    }
                }
                db.logEvent("päivitys", "asennetaan build ${rel.build}")
                report("Asennetaan build ${rel.build}")
                install(c, file)
            } catch (e: Exception) {
                db.logError("päivitys", e.javaClass.simpleName + ": " + e.message)
                report("Päivitys epäonnistui: ${e.message}")
            } finally {
                busy = false
            }
        }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 60_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", UA)
    }

    private fun get(url: String): String {
        val conn = open(url)
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String, to: File) {
        val conn = open(url)
        try {
            if (conn.responseCode != 200) throw RuntimeException("lataus HTTP ${conn.responseCode}")
            conn.inputStream.use { input -> to.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun install(c: Context, apk: File) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("lounassaa.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val sender = PendingIntent.getBroadcast(c, id, Intent(c, UpdateReceiver::class.java), flags).intentSender
            s.commit(sender)
        }
    }
}

/** Result of an install session: asks for confirmation when Android requires it, logs the outcome. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val db = Db.get(c)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                db.logEvent("päivitys", "odottaa vahvistusta")
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { c.startActivity(it) }
            }
            PackageInstaller.STATUS_SUCCESS -> db.logEvent("päivitys", "asennettu")
            else -> db.logError("päivitys", "tila $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}
