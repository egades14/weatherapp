package fi.lounassaa.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Backup to a Google Drive folder through a small Google Apps Script web app (web/Code.gs in the
 * repository) that runs as the folder's owner and writes the files there. The tablet needs only the web
 * app's address and a shared secret, both stored on the tablet only.
 *
 * Every night after 3.00: one file per finished day for the measurements and one for the log, each
 * written once and never overwritten (so a bad day cannot spoil older backups), and status.json with
 * the current state and settings, replaced each time. A day already sent that later gets rows from a
 * sensor's own memory (TagSync) gets those rows in mittaukset-PVM-paikkaus.csv, replaced when more come.
 */
object Backup {
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile var busy = false
        private set
    /** Days per run at most, oldest first, so a long backlog is sent over a few nights. */
    private const val MAX_DAYS = 14
    private const val FIRST_DAYS = 30L
    private const val RETRY_MS = 3600_000L
    @Volatile private var lastTry = 0L

    fun configured(c: Context) = Prefs.backupUrl(c).isNotBlank() && Prefs.backupKey(c).isNotBlank()

    /**
     * From the service once a minute: runs after 3.00 if today's backup is not done yet, and sends
     * patch files whenever there are any.
     */
    fun maybeRun(c: Context) {
        if (!configured(c) || busy) return
        val now = System.currentTimeMillis()
        if (now - lastTry < RETRY_MS) return
        val due = Prefs.backupDoneDay(c) < LocalDate.now().toEpochDay() &&
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) >= 3
        if (!due && Prefs.backupPatchDays(c).isEmpty()) return
        lastTry = now
        run(c.applicationContext, patchesOnly = !due) { }
    }

    /** Runs a backup now ([patchesOnly]: only the patch files); [report] gets one line (any thread). */
    fun run(c: Context, patchesOnly: Boolean = false, report: (String) -> Unit) {
        if (!configured(c)) {
            report("Varmuuskopion osoitetta ei ole asetettu")
            return
        }
        if (busy) {
            report("Varmuuskopio on jo käynnissä")
            return
        }
        busy = true
        exec.execute {
            val db = Db.get(c)
            try {
                val zone = ZoneId.systemDefault()
                val today = LocalDate.now(zone)
                val last = Prefs.backupSentThrough(c)
                var day = if (last > 0) LocalDate.ofEpochDay(last + 1) else today.minusDays(FIRST_DAYS)
                var files = 0
                var days = 0
                while (!patchesOnly && day.isBefore(today) && days < MAX_DAYS) {
                    val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
                    val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
                    send(c, "mittaukset-$day.csv", readingsCsv(db, from, to, zone), replace = false)
                    send(c, "loki-$day.csv", logCsv(db, from, to, zone), replace = false)
                    files += 2
                    ratingsCsv(db, from, to, zone)?.let {
                        send(c, "arviot-$day.csv", it, replace = false)
                        files++
                    }
                    Prefs.setBackupSentThrough(c, day.toEpochDay())
                    day = day.plusDays(1)
                    days++
                }
                files += sendPatches(c, db, zone)
                if (!patchesOnly) {
                    send(c, "tila.json", status(c).toString(2), replace = true)
                    files++
                    if (!day.isBefore(today)) Prefs.setBackupDoneDay(c, today.toEpochDay())
                }
                if (!patchesOnly || files > 0) {
                    Prefs.setBackupResult(c, System.currentTimeMillis(), "ok, $files tiedostoa")
                    db.logEvent("varmuuskopio", "$files tiedostoa")
                }
                report("Varmuuskopioitu: $files tiedostoa")
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                Prefs.setBackupResult(c, System.currentTimeMillis(), "VIRHE: $msg")
                db.logError("varmuuskopio", msg)
                report("Varmuuskopio epäonnistui: $msg")
            } finally {
                busy = false
            }
        }
    }

    /**
     * Days already sent that have since got rows from a sensor's memory: those rows of the day as
     * mittaukset-PVM-paikkaus.csv, replaced each time, so it always has all of them. The mark is
     * removed before reading, so rows added meanwhile mark the day again and go in the next run.
     */
    private fun sendPatches(c: Context, db: Db, zone: ZoneId): Int {
        var files = 0
        for (d in Prefs.backupPatchDays(c)) {
            Prefs.removeBackupPatchDay(c, d)
            // Not sent yet: the day's own file will have the rows
            if (d > Prefs.backupSentThrough(c)) continue
            val day = LocalDate.ofEpochDay(d)
            val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
            try {
                send(c, "mittaukset-$day-paikkaus.csv", readingsCsv(db, from, to, zone, memoryOnly = true), replace = true)
            } catch (e: Exception) {
                Prefs.addBackupPatchDays(c, listOf(d))
                throw e
            }
            files++
        }
        return files
    }

    /** [memoryOnly]: only the rows read from a sensor's memory (patch files). */
    private fun readingsCsv(db: Db, from: Long, to: Long, zone: ZoneId, memoryOnly: Boolean = false): String {
        // The recorder's columns and the role (ulko, sisä or empty) at the end
        val sb = StringBuilder("aika;anturi;lampotila;kosteus;paine;jannite;rssi;rooli\n")
        val memory = if (memoryOnly) " AND src = ${Db.SRC_MEMORY}" else ""
        db.readableDatabase.rawQuery(
            "SELECT ts, mac, temp, hum, pres, volt, rssi, role FROM readings WHERE ts BETWEEN ? AND ?$memory ORDER BY ts, mac",
            arrayOf(from.toString(), to.toString())
        ).use { cur ->
            while (cur.moveToNext()) {
                sb.append(Instant.ofEpochMilli(cur.getLong(0)).atZone(zone).toLocalDateTime()).append(';')
                    .append(cur.getString(1)).append(';')
                for (k in 2..5) {
                    if (!cur.isNull(k)) sb.append(String.format(Locale.ROOT, "%.2f", cur.getDouble(k)))
                    sb.append(';')
                }
                if (!cur.isNull(6)) sb.append(cur.getInt(6))
                sb.append(';').append(Db.roleName(if (cur.isNull(7)) null else cur.getInt(7)))
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    /** The weather ratings tapped during the day, or null when there were none. */
    private fun ratingsCsv(db: Db, from: Long, to: Long, zone: ZoneId): String? {
        val sb = StringBuilder("aika;jakson_paiva;jakso;arvio;sanana\n")
        var rows = 0
        db.readableDatabase.rawQuery(
            "SELECT ts, day, period, value FROM ratings WHERE ts BETWEEN ? AND ? ORDER BY ts",
            arrayOf(from.toString(), to.toString())
        ).use { cur ->
            while (cur.moveToNext()) {
                val period = Rating.Period.of(cur.getInt(2))
                sb.append(Instant.ofEpochMilli(cur.getLong(0)).atZone(zone).toLocalDateTime()).append(';')
                    .append(cur.getString(1)).append(';')
                    .append(period?.hours ?: cur.getInt(2).toString()).append(';')
                    .append(cur.getInt(3)).append(';')
                    .append(Rating.word(cur.getInt(3))).append('\n')
                rows++
            }
        }
        return if (rows == 0) null else sb.toString()
    }

    private fun logCsv(db: Db, from: Long, to: Long, zone: ZoneId): String {
        val sb = StringBuilder("aika;tapahtuma;tieto\n")
        db.readableDatabase.rawQuery(
            "SELECT ts, kind, info FROM events WHERE ts BETWEEN ? AND ? ORDER BY ts",
            arrayOf(from.toString(), to.toString())
        ).use { cur ->
            while (cur.moveToNext()) {
                val info = (cur.getString(2) ?: "").replace('\n', ' ').replace(';', ',')
                sb.append(Instant.ofEpochMilli(cur.getLong(0)).atZone(zone).toLocalDateTime()).append(';')
                    .append(cur.getString(1)).append(';').append(info).append('\n')
            }
        }
        return sb.toString()
    }

    /** Current state and settings (read when setting the tablet up again). */
    private fun status(c: Context): JSONObject {
        val now = System.currentTimeMillis()
        val db = Db.get(c)
        return JSONObject().apply {
            put("aika", Instant.ofEpochMilli(now).toString())
            put("versio", try { Updater.installedBuild(c) } catch (e: Exception) { 0L })
            put("seuranta", ScanService.running)
            put("ilmoitukset", JSONArray(Health.notices(c, now).map { "${it.text}: ${it.detail}" }))
            put("anturit", JSONArray(db.latestPerTag().map {
                JSONObject().put("mac", it.mac).put("viimeksi", Instant.ofEpochMilli(it.ts).toString())
                    .put("lampotila", it.tempC)
            }))
            put("asetukset", JSONObject().apply {
                put("paikka", Prefs.placeName(c))
                put("lat", if (Prefs.hasPlace(c)) Prefs.lat(c) else JSONObject.NULL)
                put("lon", if (Prefs.hasPlace(c)) Prefs.lon(c) else JSONObject.NULL)
                put("ulkoanturi", Prefs.outdoor(c) ?: JSONObject.NULL)
                put("sisaanturi", Prefs.indoor(c) ?: JSONObject.NULL)
                put("yotila", Prefs.nightEnabled(c))
                put("yoAlkaa", Night.hhmm(Prefs.nightStart(c)))
                put("yoPaattyy", Night.hhmm(Prefs.nightEnd(c)))
                put("teema", Prefs.theme(c))
                put("korostettavatNimet", Namedays.highlights(c).joinToString(", ") { it.emoji + " " + it.name })
                put("ravintolat", JSONArray(db.restaurantOrder().map { JSONObject().put("id", it.id).put("piilotettu", it.hidden) }))
            })
            put("muistihaku", TagSync.status(c))
            put("anturiNimet", JSONArray(Db.get(c).sensorNames().map { (mac, from, name) ->
                JSONObject().put("anturi", mac).put("alkaen", if (from == 0L) "" else Instant.ofEpochMilli(from).toString()).put("nimi", name)
            }))
            put("paivitys", JSONObject()
                .put("kanava", if (Prefs.testUpdates(c)) "testiversiot" else "vakaat")
                .put("saatavilla", Updater.available)
                .put("hiljainen", Updater.silentStatus(c))
                .put("asentaja", Updater.installer(c) ?: "")
                .put("tulos", Prefs.updateResult(c)))
            val errors = db.recentErrors(30)
            put("viimeisimmatVirheet", JSONArray(errors))
        }
    }

    /** One file to the web app. Apps Script answers a POST with a redirect to the result. */
    private fun send(c: Context, name: String, content: String, replace: Boolean) {
        val body = JSONObject()
            .put("key", Prefs.backupKey(c))
            .put("device", Prefs.backupDevice(c))
            .put("name", name)
            .put("replace", replace)
            .put("content", content)
            .toString().toByteArray(Charsets.UTF_8)
        var conn = (URL(Prefs.backupUrl(c)).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            instanceFollowRedirects = false
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        conn.outputStream.use { it.write(body) }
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
    }
}
