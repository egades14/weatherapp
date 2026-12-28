package fi.lounassaa.app

import android.bluetooth.BluetoothDevice
import android.content.Context
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class Seen(val ts: Long, val r: RuuviReading, val rssi: Int)

/** Latest advertisement per tag, held in memory (service and UI share the process). */
object Live {
    val latest = ConcurrentHashMap<String, Seen>()
    /** The device object of each tag's latest advertisement, for connecting to it (TagSync). */
    val devices = ConcurrentHashMap<String, BluetoothDevice>()
    /** Sensors hidden in the settings: not listed and not stored. */
    val hidden: MutableSet<String> = ConcurrentHashMap.newKeySet()
}

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("lounassaa", Context.MODE_PRIVATE)
    fun outdoor(c: Context): String? = sp(c).getString("outdoor", null)
    fun indoor(c: Context): String? = sp(c).getString("indoor", null)
    fun setOutdoor(c: Context, mac: String?) = sp(c).edit().putString("outdoor", mac).apply()
    fun setIndoor(c: Context, mac: String?) = sp(c).edit().putString("indoor", mac).apply()
    /**
     * Forecast location, chosen with the place search and stored on this device only. There is no
     * default: locations never go into the public repository. Without one, lat/lon are NaN and
     * nothing that needs a place is fetched or computed.
     */
    fun hasPlace(c: Context): Boolean = lat(c).isFinite() && lon(c).isFinite()
    fun lat(c: Context): Double = sp(c).getString("placeLat", null)?.toDoubleOrNull() ?: Double.NaN
    fun lon(c: Context): Double = sp(c).getString("placeLon", null)?.toDoubleOrNull() ?: Double.NaN
    fun placeName(c: Context): String = sp(c).getString("placeName", null) ?: "Paikka valitsematta"
    fun setPlace(c: Context, p: Place) = sp(c).edit()
        .putString("placeName", p.name)
        .putString("placeLat", p.lat.toString())
        .putString("placeLon", p.lon.toString())
        .apply()
    fun highlightsRaw(c: Context): String = sp(c).getString("highlights", "") ?: ""
    fun setHighlightsRaw(c: Context, v: String) = sp(c).edit().putString("highlights", v).apply()
    /** Night mode on (default). Off: no screen-off at night and no morning wake-up. */
    fun nightEnabled(c: Context): Boolean = sp(c).getBoolean("nightEnabled", true)
    fun setNightEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("nightEnabled", v).apply()
    fun nightStart(c: Context): Int = sp(c).getInt("nightStart", 23 * 60)
    fun nightEnd(c: Context): Int = sp(c).getInt("nightEnd", 6 * 60 + 30)
    fun setNightStart(c: Context, m: Int) = sp(c).edit().putInt("nightStart", m).apply()
    fun setNightEnd(c: Context, m: Int) = sp(c).edit().putInt("nightEnd", m).apply()
    fun testNightStart(c: Context): Long = sp(c).getLong("testNightStart", 0L)
    fun testNightEnd(c: Context): Long = sp(c).getLong("testNightEnd", 0L)
    fun setTestNight(c: Context, start: Long, end: Long) =
        sp(c).edit().putLong("testNightStart", start).putLong("testNightEnd", end).apply()
    fun theme(c: Context): String = sp(c).getString("theme", "DEFAULT") ?: "DEFAULT"
    fun snowCaps(c: Context) = sp(c).getBoolean("snowCaps", false)
    fun setSnowCaps(c: Context, v: Boolean) = sp(c).edit().putBoolean("snowCaps", v).apply()
    /** History range for the charts: "7", "30", "365" or "c:<first epoch day>:<last epoch day>". */
    fun historyRange(c: Context): String? = sp(c).getString("historyRange", null)
    fun setHistoryRange(c: Context, v: String) = sp(c).edit().putString("historyRange", v).apply()
    /** History: daily lowest and highest as two lines instead of a band (Dev setting). */
    fun historyLines(c: Context) = sp(c).getBoolean("historyLines", false)
    /** Weather ratings shown in the history view (build 132); the history view's button hides them. */
    fun historyRatings(c: Context) = sp(c).getBoolean("historyRatings", true)
    fun setHistoryRatings(c: Context, v: Boolean) = sp(c).edit().putBoolean("historyRatings", v).apply()
    fun setHistoryLines(c: Context, v: Boolean) = sp(c).edit().putBoolean("historyLines", v).apply()
    /** Christmas ornament colour choices, "0,0,0,0". */
    fun ornamentColors(c: Context): String = sp(c).getString("ornamentColors", "") ?: ""
    fun setOrnamentColors(c: Context, v: String) = sp(c).edit().putString("ornamentColors", v).apply()
    // Sharing to the web page (WebShare, build 137) through the same web app as the backup
    fun webShare(c: Context) = sp(c).getBoolean("webShare", true)
    fun setWebShare(c: Context, v: Boolean) = sp(c).edit().putBoolean("webShare", v).apply()
    /** The "off" still has to reach the web app. */
    fun webShareOffPending(c: Context) = sp(c).getBoolean("webShareOffPending", false)
    fun setWebShareOffPending(c: Context, v: Boolean) = sp(c).edit().putBoolean("webShareOffPending", v).apply()
    /** Time (ms) of the newest reading sent; 0 = none yet. */
    fun webShareSent(c: Context) = sp(c).getLong("webShareSent", 0L)
    fun setWebShareSent(c: Context, v: Long) = sp(c).edit().putLong("webShareSent", v).apply()
    /** Epoch day whose summary has been sent; 0 = none yet. */
    /** Web page share: the next outdoor hour not yet sent to the page's history (0: none sent). */
    fun webHoursSent(c: Context) = sp(c).getLong("webHoursSent", 0L)
    fun setWebHoursSent(c: Context, v: Long) = sp(c).edit().putLong("webHoursSent", v).apply()
    fun webSummaryDay(c: Context) = sp(c).getLong("webSummaryDay", 0L)
    fun setWebSummaryDay(c: Context, v: Long) = sp(c).edit().putLong("webSummaryDay", v).apply()
    /** The page's address (with its key) as the web app gave it; only on the tablet. */
    fun webViewUrl(c: Context): String = sp(c).getString("webViewUrl", "") ?: ""
    fun setWebViewUrl(c: Context, v: String) = sp(c).edit().putString("webViewUrl", v).apply()
    /** Feedback waiting to be sent (Feedback): a JSON list of {t, text}; empty when none. */
    fun feedbackQueue(c: Context): String = sp(c).getString("feedbackQueue", "") ?: ""
    fun setFeedbackQueue(c: Context, v: String) = sp(c).edit().putString("feedbackQueue", v).apply()
    fun webShareResultAt(c: Context) = sp(c).getLong("webShareResultAt", 0L)
    fun webShareResult(c: Context): String = sp(c).getString("webShareResult", "") ?: ""
    fun setWebShareResult(c: Context, at: Long, text: String) =
        sp(c).edit().putLong("webShareResultAt", at).putString("webShareResult", text).apply()

    // Backup to Google Drive through an Apps Script web app; address and secret only on the tablet
    fun backupUrl(c: Context): String = sp(c).getString("backupUrl", "") ?: ""
    fun backupKey(c: Context): String = sp(c).getString("backupKey", "") ?: ""
    fun backupDevice(c: Context): String = sp(c).getString("backupDevice", "sääasema") ?: "sääasema"
    fun setBackup(c: Context, url: String, key: String, device: String) =
        sp(c).edit().putString("backupUrl", url).putString("backupKey", key).putString("backupDevice", device).apply()
    /** Last finished day (epoch day) whose files have been sent; 0 = none yet. */
    fun backupSentThrough(c: Context): Long = sp(c).getLong("backupSentThrough", 0L)
    fun setBackupSentThrough(c: Context, d: Long) = sp(c).edit().putLong("backupSentThrough", d).apply()
    fun backupDoneDay(c: Context): Long = sp(c).getLong("backupDoneDay", 0L)
    fun setBackupDoneDay(c: Context, d: Long) = sp(c).edit().putLong("backupDoneDay", d).apply()
    fun backupResultAt(c: Context): Long = sp(c).getLong("backupResultAt", 0L)
    fun backupResult(c: Context): String = sp(c).getString("backupResult", "") ?: ""
    fun setBackupResult(c: Context, at: Long, text: String) =
        sp(c).edit().putLong("backupResultAt", at).putString("backupResult", text).apply()
    /** Days (epoch days) already backed up that have since got rows from a tag's memory (TagSync). */
    @Synchronized
    fun backupPatchDays(c: Context): Set<Long> =
        (sp(c).getString("backupPatchDays", "") ?: "").split(',').mapNotNull { it.trim().toLongOrNull() }.toSortedSet()
    @Synchronized
    fun addBackupPatchDays(c: Context, days: Collection<Long>) =
        sp(c).edit().putString("backupPatchDays", (backupPatchDays(c) + days).sorted().joinToString(",")).apply()
    @Synchronized
    fun removeBackupPatchDay(c: Context, day: Long) =
        sp(c).edit().putString("backupPatchDays", (backupPatchDays(c) - day).sorted().joinToString(",")).apply()
    /** Follow the test versions too, not only the stable builds (Updater). */
    fun testUpdates(c: Context): Boolean = sp(c).getBoolean("testUpdates", false)
    fun setTestUpdates(c: Context, on: Boolean) = sp(c).edit().putBoolean("testUpdates", on).apply()
    /** Silent update: build of the downloaded and checked APK, build being installed, latest result. */
    fun updateReady(c: Context): Long = sp(c).getLong("updateReady", 0L)
    fun setUpdateReady(c: Context, build: Long) = sp(c).edit().putLong("updateReady", build).apply()
    fun updateInstalling(c: Context): Long = sp(c).getLong("updateInstalling", 0L)
    fun setUpdateInstalling(c: Context, build: Long) = sp(c).edit().putLong("updateInstalling", build).commit()
    fun updateResult(c: Context): String = sp(c).getString("updateResult", "") ?: ""
    fun setUpdateResult(c: Context, text: String) = sp(c).edit().putString("updateResult", text).apply()
    /** State of filling gaps from a tag's memory, JSON (TagSync.State). */
    fun tagSync(c: Context, mac: String): String? = sp(c).getString("tagSync:$mac", null)
    fun setTagSync(c: Context, mac: String, json: String) = sp(c).edit().putString("tagSync:$mac", json).apply()
    fun clearTagSync(c: Context, mac: String) = sp(c).edit().remove("tagSync:$mac").apply()
    /** Spike filter: rows of each role up to this time (ms) are checked (SpikeFilter). */
    fun spikeDone(c: Context, role: Int): Long = sp(c).getLong("spikeDone:$role", 0L)
    fun setSpikeDone(c: Context, role: Int, ms: Long) = sp(c).edit().putLong("spikeDone:$role", ms).apply()
    fun spikeVersion(c: Context): Int = sp(c).getInt("spikeVersion", 1)
    fun setSpikeVersion(c: Context, v: Int) = sp(c).edit().putInt("spikeVersion", v).commit()
    /** Test button in the main view's corner (Christmas timers to 3 s). */
    /** The "3 s" button in the main view; hidden unless turned on from the Dev page (build 128). */
    fun testButton(c: Context) = sp(c).getBoolean("testButtonOn", false)
    /** The cabin's weather: 0 the real one, otherwise a fixed sky from [CabinSky.PRESETS] (index + 1). */
    fun cabinWeather(c: Context) = sp(c).getInt("cabinWeather", 0)
    fun setCabinWeather(c: Context, v: Int) = sp(c).edit().putInt("cabinWeather", v).apply()
    fun setTestButton(c: Context, v: Boolean) = sp(c).edit().putBoolean("testButtonOn", v).apply()
    fun tinsel(c: Context) = sp(c).getBoolean("tinsel", false)
    fun setTinsel(c: Context, v: Boolean) = sp(c).edit().putBoolean("tinsel", v).apply()
    /** Last day (epoch day) the saved theme stays on; −1 = no end. */
    fun themeUntil(c: Context): Long = sp(c).getLong("themeUntil", -1L)
    fun setTheme(c: Context, v: String, until: Long) =
        sp(c).edit().putString("theme", v).putLong("themeUntil", until).apply()
    fun autostart(c: Context): Boolean = sp(c).getBoolean("autostart", false)
    fun setAutostart(c: Context, v: Boolean) = sp(c).edit().putBoolean("autostart", v).apply()
}

object Fmt {
    private val fi = Locale("fi", "FI")
    fun temp(v: Double): String = String.format(fi, "%.1f °C", v)
    fun hum(v: Double): String = String.format(fi, "%.0f %%", v)
    fun pres(v: Double): String = String.format(fi, "%.0f hPa", v)
    fun volt(v: Double): String = String.format(fi, "%.2f V", v)
    fun age(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 90 -> "$s s sitten"
            s < 5400 -> "${s / 60} min sitten"
            else -> "${s / 3600} h sitten"
        }
    }
}
