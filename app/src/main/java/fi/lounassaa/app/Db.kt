package fi.lounassaa.app

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StoredReading(
    val mac: String,
    val ts: Long,
    val tempC: Double,
    val humidity: Double,
    val pressureHpa: Double,
    val voltage: Double,
    val rssi: Int,
)

class Db private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx.applicationContext, "lounassaa.db", null, 12) {
    private val app: Context = ctx.applicationContext

    companion object {
        /** readings.src of rows read from a tag's memory to fill a gap (TagSync). */
        const val SRC_MEMORY = 1
        /** readings.role: what the row measured. Null: neither (a sensor with no role, or unknown). */
        const val ROLE_OUT = 1
        const val ROLE_IN = 2
        fun roleName(role: Int?): String = when (role) { ROLE_OUT -> "ulko"; ROLE_IN -> "sisä"; else -> "" }
        /** Name given to a sensor when it is added: like Ruuvi's own app, the last 4 characters of the address. */
        fun defaultName(mac: String): String = "Ruuvi " + mac.replace(":", "").takeLast(4).uppercase()
        @Volatile private var inst: Db? = null
        fun get(c: Context): Db = inst ?: synchronized(this) {
            inst ?: Db(c).also { inst = it }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE readings(" +
                "ts INTEGER NOT NULL, mac TEXT NOT NULL, temp REAL, hum REAL, pres REAL, " +
                "volt REAL, rssi INTEGER, seq INTEGER, src INTEGER, role INTEGER, spike INTEGER, PRIMARY KEY(ts, mac))"
        )
        db.execSQL("CREATE TABLE events(ts INTEGER NOT NULL, kind TEXT NOT NULL, info TEXT)")
        createSensors(db)
        createForecast(db)
        createNamedays(db)
        createRestaurantOrder(db)
        createAurora(db)
        createRatings(db)
        createDiary(db)
        createRain(db)
    }

    /** Aurora observations: magnetometer station, activity (nT), observed and forecast level 0–2. */
    private fun createAurora(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE aurora(ts INTEGER PRIMARY KEY, station TEXT, activity REAL, level INTEGER NOT NULL, forecast INTEGER NOT NULL)")
    }

    @Synchronized
    fun insertAurora(ts: Long, station: String, activity: Double, level: Int, forecast: Int) {
        writableDatabase.insertWithOnConflict("aurora", null, ContentValues().apply {
            put("ts", ts); put("station", station); put("activity", activity); put("level", level); put("forecast", forecast)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Observed aurora levels since [ts], oldest first. */
    @Synchronized
    fun auroraSince(ts: Long): List<Pair<Long, Int>> = readableDatabase.rawQuery(
        "SELECT ts, level FROM aurora WHERE ts >= ? ORDER BY ts", arrayOf(ts.toString())
    ).use { cur ->
        val out = ArrayList<Pair<Long, Int>>()
        while (cur.moveToNext()) out.add(cur.getLong(0) to cur.getInt(1))
        out
    }

    private fun createRestaurantOrder(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE restaurant_order(id TEXT PRIMARY KEY, pos INTEGER NOT NULL, hidden INTEGER NOT NULL, isnew INTEGER NOT NULL)")
    }

    private fun createNamedays(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE namedays(md TEXT PRIMARY KEY, names TEXT NOT NULL)")
    }

    private fun createForecast(db: SQLiteDatabase) {
        // One row per forecast hour per fetch, kept permanently (yesterday's forecast, accuracy comparison).
        db.execSQL(
            "CREATE TABLE forecast(fetched INTEGER NOT NULL, ts INTEGER NOT NULL, temp REAL, " +
                "precip REAL, symbol TEXT, lat REAL, lon REAL, PRIMARY KEY(fetched, ts))"
        )
    }

    /** Forecasts are compared only within the same place (about 100 m). */
    private val samePlace = "ABS(lat - ?) < 0.001 AND ABS(lon - ?) < 0.001"

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) db.execSQL("CREATE INDEX IF NOT EXISTS forecast_ts ON forecast(ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createForecast(db)
        if (oldVersion < 4) createNamedays(db)
        if (oldVersion < 5) createRestaurantOrder(db)
        if (oldVersion < 6) createAurora(db)
        // src: null = heard by the tablet, SRC_MEMORY = read afterwards from the tag's own memory
        if (oldVersion < 7) db.execSQL("ALTER TABLE readings ADD COLUMN src INTEGER")
        if (oldVersion < 8) {
            db.execSQL("ALTER TABLE readings ADD COLUMN role INTEGER")
            createSensors(db)
            migrateRoles(db)
        }
        // spike: 1 = a short jump (Spikes, SpikeFilter); left out of charts and lowest/highest, kept in the data
        if (oldVersion < 9) db.execSQL("ALTER TABLE readings ADD COLUMN spike INTEGER")
        if (oldVersion < 10) createRatings(db)
        if (oldVersion < 11) createDiary(db)
        if (oldVersion < 12) createRain(db)
        if (oldVersion == 2) {
            db.execSQL("ALTER TABLE forecast ADD COLUMN lat REAL")
            db.execSQL("ALTER TABLE forecast ADD COLUMN lon REAL")
            // Old rows had no place; drop them and fetch again for the chosen place
            db.execSQL("DELETE FROM forecast")
        }
    }

    @Synchronized
    fun insertForecast(fetched: Long, points: List<FcPoint>, lat: Double, lon: Double) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            for (p in points) {
                val v = ContentValues().apply {
                    put("fetched", fetched)
                    put("ts", p.ts)
                    put("temp", p.temp)
                    if (!p.precip.isNaN()) put("precip", p.precip)
                    put("symbol", p.symbol)
                    put("lat", lat)
                    put("lon", lon)
                }
                w.insertWithOnConflict("forecast", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    @Synchronized
    fun latestForecastFetch(lat: Double, lon: Double): Long = readableDatabase.rawQuery(
        "SELECT MAX(fetched) FROM forecast WHERE $samePlace", arrayOf(lat.toString(), lon.toString())
    ).use {
        if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
    }

    /** The fetch closest to [ts], if one exists within [tolerance] ms. */
    @Synchronized
    fun forecastFetchNear(ts: Long, tolerance: Long, lat: Double, lon: Double): Long = readableDatabase.rawQuery(
        "SELECT fetched FROM forecast WHERE fetched BETWEEN ? AND ? AND $samePlace " +
            "GROUP BY fetched ORDER BY ABS(fetched - ?) LIMIT 1",
        arrayOf((ts - tolerance).toString(), (ts + tolerance).toString(), lat.toString(), lon.toString(), ts.toString())
    ).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    @Synchronized
    fun forecast(fetched: Long, from: Long, to: Long): List<FcPoint> {
        val out = ArrayList<FcPoint>()
        readableDatabase.rawQuery(
            "SELECT ts, temp, precip, symbol FROM forecast WHERE fetched = ? AND ts BETWEEN ? AND ? ORDER BY ts",
            arrayOf(fetched.toString(), from.toString(), to.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    FcPoint(
                        c.getLong(0), c.getDouble(1),
                        if (c.isNull(2)) Double.NaN else c.getDouble(2), c.getString(3) ?: ""
                    )
                )
            }
        }
        return out
    }

    /**
     * The forecast as it stood before each past hour: for every hour in [from, to], the value from the
     * latest fetch made before that hour. Builds the past part of the forecast curve.
     */
    @Synchronized
    fun pastForecast(from: Long, to: Long, lat: Double, lon: Double): List<FcPoint> {
        val out = ArrayList<FcPoint>()
        val a = lat.toString()
        val b = lon.toString()
        readableDatabase.rawQuery(
            "SELECT f.ts, f.temp FROM forecast f WHERE f.ts BETWEEN ? AND ? AND ABS(f.lat - ?) < 0.001 AND ABS(f.lon - ?) < 0.001 " +
                "AND f.fetched = (SELECT MAX(g.fetched) FROM forecast g WHERE g.ts = f.ts AND g.fetched <= f.ts " +
                "AND ABS(g.lat - ?) < 0.001 AND ABS(g.lon - ?) < 0.001) ORDER BY f.ts",
            arrayOf(from.toString(), to.toString(), a, b, a, b)
        ).use { c -> while (c.moveToNext()) out.add(FcPoint(c.getLong(0), c.getDouble(1), Double.NaN, "")) }
        return out
    }

    /** Temperatures measured in [role] (ROLE_OUT, ROLE_IN), whichever sensor had the role at the time. */
    @Synchronized
    fun roleTemps(role: Int, from: Long, to: Long): List<Pair<Long, Double>> {
        val out = ArrayList<Pair<Long, Double>>()
        readableDatabase.rawQuery(
            "SELECT ts, temp FROM readings WHERE role = ? AND ts BETWEEN ? AND ? AND temp IS NOT NULL AND spike IS NULL ORDER BY ts",
            arrayOf(role.toString(), from.toString(), to.toString())
        ).use { c -> while (c.moveToNext()) out.add(c.getLong(0) to c.getDouble(1)) }
        return out
    }

    @Synchronized
    /** Readings in [role] in [from]…[to] grouped into [bucket] ms: (bucket middle, mean, min, max). */
    fun roleBuckets(role: Int, from: Long, to: Long, bucket: Long): List<Bucket> {
        val out = ArrayList<Bucket>()
        readableDatabase.rawQuery(
            // Bucket size written into the query as an integer, so the division stays an integer division
            "SELECT ts / $bucket AS b, AVG(temp), MIN(temp), MAX(temp) FROM readings " +
                "WHERE role = ? AND ts BETWEEN ? AND ? AND temp IS NOT NULL AND spike IS NULL GROUP BY b ORDER BY b",
            arrayOf(role.toString(), from.toString(), to.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(Bucket(c.getLong(0) * bucket + bucket / 2, c.getDouble(1), c.getDouble(2), c.getDouble(3)))
            }
        }
        return out
    }

    /** Times (ms) of the stored readings of [mac] in [from]…[to], oldest first. */
    @Synchronized
    fun readingTimes(mac: String, from: Long, to: Long): LongArray {
        val out = ArrayList<Long>()
        readableDatabase.rawQuery(
            "SELECT ts FROM readings WHERE mac = ? AND ts BETWEEN ? AND ? ORDER BY ts",
            arrayOf(mac, from.toString(), to.toString())
        ).use { c -> while (c.moveToNext()) out.add(c.getLong(0)) }
        return out.toLongArray()
    }

    /**
     * Entries read from the tag's memory, marked with [SRC_MEMORY]; a row that exists already is
     * kept as it is. Returns the number of rows added.
     */
    @Synchronized
    fun insertMemoryRows(mac: String, rows: List<TagLog.Entry>): Int {
        val w = writableDatabase
        var added = 0
        w.beginTransaction()
        try {
            for (e in rows) {
                val v = ContentValues().apply {
                    put("ts", e.ts)
                    put("mac", mac)
                    put("temp", e.tempC)
                    if (e.humidity != null) put("hum", e.humidity)
                    if (e.pressureHpa != null) put("pres", e.pressureHpa)
                    put("src", SRC_MEMORY)
                    // The role the sensor had before the gap
                    w.rawQuery(
                        "SELECT role FROM readings WHERE mac = ? AND ts < ? ORDER BY ts DESC LIMIT 1",
                        arrayOf(mac, e.ts.toString())
                    ).use { c -> if (c.moveToFirst() && !c.isNull(0)) put("role", c.getInt(0)) }
                }
                if (w.insertWithOnConflict("readings", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) added++
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
        return added
    }

    fun insertReading(ts: Long, mac: String, r: RuuviReading, rssi: Int, role: Int?) {
        val v = ContentValues().apply {
            put("ts", ts)
            put("mac", mac)
            put("temp", r.tempC)
            put("hum", r.humidity)
            put("pres", r.pressureHpa)
            put("volt", r.voltage)
            put("rssi", rssi)
            put("seq", r.seq)
            if (role != null) put("role", role)
        }
        writableDatabase.insertWithOnConflict("readings", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---- The user's weather ratings (Rating) ----

    /** Every tap: when, the period and its date, and the rating (-1 ikävä, 0 ookoo, 1 hyvä). */
    private fun createRatings(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE ratings(ts INTEGER NOT NULL, day TEXT NOT NULL, period INTEGER NOT NULL, value INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX ratings_day ON ratings(day, period, ts)")
    }

    @Synchronized
    fun addRating(ts: Long, day: java.time.LocalDate, period: Rating.Period, value: Int) {
        writableDatabase.execSQL(
            "INSERT INTO ratings(ts, day, period, value) VALUES(?, ?, ?, ?)",
            arrayOf<Any>(ts, day.toString(), period.code, value)
        )
    }

    /** The latest rating given for [period] of [day], or null. */
    @Synchronized
    fun rating(day: java.time.LocalDate, period: Rating.Period): Int? =
        readableDatabase.rawQuery(
            "SELECT value FROM ratings WHERE day = ? AND period = ? ORDER BY ts DESC LIMIT 1",
            arrayOf(day.toString(), period.code.toString())
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else null }

    /** The rating of every rated period whose date is in [fromDay]…[toDay]: (date, period, latest value). */
    @Synchronized
    fun ratingPeriods(fromDay: java.time.LocalDate, toDay: java.time.LocalDate): List<Triple<java.time.LocalDate, Rating.Period, Int>> {
        val out = ArrayList<Triple<java.time.LocalDate, Rating.Period, Int>>()
        readableDatabase.rawQuery(
            "SELECT day, period, value FROM ratings r WHERE day BETWEEN ? AND ? " +
                "AND ts = (SELECT MAX(ts) FROM ratings q WHERE q.day = r.day AND q.period = r.period) ORDER BY day, period",
            arrayOf(fromDay.toString(), toDay.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val d = runCatching { java.time.LocalDate.parse(c.getString(0)) }.getOrNull() ?: continue
                val p = Rating.Period.of(c.getInt(1)) ?: continue
                out.add(Triple(d, p, c.getInt(2)))
            }
        }
        return out
    }

    // ---- Sharing to the web page (WebShare) ----

    /** Outdoor rows after [since] without the marked spikes, oldest first, at most [limit]. Indoor never leaves the tablet. */
    @Synchronized
    fun shareRows(since: Long, limit: Int): List<ShareRow> {
        val out = ArrayList<ShareRow>()
        readableDatabase.rawQuery(
            "SELECT ts, role, temp, hum, pres, volt, rssi FROM readings WHERE role = 1 AND ts > ? " +
                "AND temp IS NOT NULL AND hum IS NOT NULL AND pres IS NOT NULL AND spike IS NULL ORDER BY ts LIMIT ?",
            arrayOf(since.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(ShareRow(
                    c.getLong(0), c.getInt(1), c.getDouble(2), c.getDouble(3), c.getDouble(4),
                    if (c.isNull(5)) null else c.getDouble(5), if (c.isNull(6)) null else c.getInt(6),
                ))
            }
        }
        return out
    }

    // ---- Observed rain (Rain): one row per hour, ts = end of the hour ----

    private fun createRain(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE rain(ts INTEGER PRIMARY KEY, mm REAL NOT NULL, lat REAL, lon REAL)")
    }

    @Synchronized
    fun insertRain(hours: List<RainMath.Obs>) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            for (o in hours) {
                w.execSQL("INSERT OR REPLACE INTO rain(ts, mm, lat, lon) VALUES(?, ?, ?, ?)", arrayOf<Any>(o.ts, o.mm, o.lat, o.lon))
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    @Synchronized
    fun clearRain() = writableDatabase.execSQL("DELETE FROM rain")

    /** Hourly rain (end of hour, mm) for hours ending in [start]…[end] + 1 h. */
    @Synchronized
    fun rainHours(start: Long, end: Long): List<Pair<Long, Double>> = readableDatabase.rawQuery(
        "SELECT ts, mm FROM rain WHERE ts > ? AND ts <= ? ORDER BY ts", arrayOf(start.toString(), (end + 3600_000L).toString())
    ).use { c ->
        val out = ArrayList<Pair<Long, Double>>()
        while (c.moveToNext()) out.add(c.getLong(0) to c.getDouble(1))
        out
    }

    // ---- Diary (DiaryActivity): one entry per day ----

    private fun createDiary(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE diary(day TEXT PRIMARY KEY, text TEXT NOT NULL, updated INTEGER NOT NULL)")
    }

    @Synchronized
    fun diary(day: java.time.LocalDate): String? =
        readableDatabase.rawQuery("SELECT text FROM diary WHERE day = ?", arrayOf(day.toString()))
            .use { c -> if (c.moveToFirst()) c.getString(0) else null }

    /** Saves [day]'s entry; an empty one is removed, so the day drops off the list. */
    @Synchronized
    fun setDiary(day: java.time.LocalDate, text: String) {
        if (text.isBlank()) writableDatabase.execSQL("DELETE FROM diary WHERE day = ?", arrayOf<Any>(day.toString()))
        else writableDatabase.execSQL(
            "INSERT OR REPLACE INTO diary(day, text, updated) VALUES(?, ?, ?)",
            arrayOf<Any>(day.toString(), text, System.currentTimeMillis())
        )
    }

    /** All entries, newest first. */
    @Synchronized
    fun diaryDays(): List<Pair<java.time.LocalDate, String>> {
        val out = ArrayList<Pair<java.time.LocalDate, String>>()
        readableDatabase.rawQuery("SELECT day, text FROM diary ORDER BY day DESC", null).use { c ->
            while (c.moveToNext()) runCatching { java.time.LocalDate.parse(c.getString(0)) }.getOrNull()?.let { out.add(it to c.getString(1)) }
        }
        return out
    }

    // ---- Sensors: own sensors with names, hidden ones ----

    /** A sensor added in the settings, with its current name. */
    data class Sensor(val mac: String, val name: String)

    private fun createSensors(db: SQLiteDatabase) {
        // own: added by the user; hidden: not shown and not stored
        db.execSQL(
            "CREATE TABLE sensors(mac TEXT PRIMARY KEY, own INTEGER NOT NULL DEFAULT 0, " +
                "hidden INTEGER NOT NULL DEFAULT 0, added INTEGER NOT NULL)"
        )
        // Names with the time they apply from; a correction replaces them all (from 0)
        db.execSQL("CREATE TABLE sensor_names(mac TEXT NOT NULL, from_ts INTEGER NOT NULL, name TEXT NOT NULL, PRIMARY KEY(mac, from_ts))")
    }

    /**
     * Version 8: rows get their role. The current outdoor and indoor sensors become own sensors, and
     * RoleFix (ONE-TIME, removable after 27.12.2026) works out whether they swapped places earlier.
     */
    private fun migrateRoles(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        val out = Prefs.outdoor(app)
        val ind = Prefs.indoor(app)
        for (mac in listOfNotNull(out, ind).distinct()) {
            db.execSQL("INSERT OR IGNORE INTO sensors(mac, own, hidden, added) VALUES(?, 1, 0, ?)", arrayOf<Any>(mac, now))
            db.execSQL("INSERT OR IGNORE INTO sensor_names(mac, from_ts, name) VALUES(?, 0, ?)", arrayOf<Any>(mac, defaultName(mac)))
        }
        fun temps(mac: String): List<Pair<Long, Double>> {
            val l = ArrayList<Pair<Long, Double>>()
            db.rawQuery("SELECT ts, temp FROM readings WHERE mac = ? AND temp IS NOT NULL ORDER BY ts", arrayOf(mac))
                .use { c -> while (c.moveToNext()) l.add(c.getLong(0) to c.getDouble(1)) }
            return l
        }
        val segments = if (out != null && ind != null && out != ind) RoleFix.segments(temps(out), temps(ind), now)
        else listOf(RoleFix.Segment(Long.MIN_VALUE, Long.MAX_VALUE, RoleFix.State.CURRENT))
        for (s in segments) {
            val (o, i) = when (s.state) {
                RoleFix.State.CURRENT -> ROLE_OUT to ROLE_IN
                RoleFix.State.SWAPPED -> ROLE_IN to ROLE_OUT
                RoleFix.State.NONE -> continue
            }
            if (out != null) db.execSQL("UPDATE readings SET role = ? WHERE mac = ? AND ts >= ? AND ts < ?", arrayOf<Any>(o, out, s.from, s.to))
            if (ind != null && ind != out) db.execSQL("UPDATE readings SET role = ? WHERE mac = ? AND ts >= ? AND ts < ?", arrayOf<Any>(i, ind, s.from, s.to))
        }
        val fmt = java.text.SimpleDateFormat("d.M. HH:mm", java.util.Locale("fi", "FI"))
        fun t(ms: Long) = if (ms == Long.MIN_VALUE || ms == Long.MAX_VALUE) "…" else fmt.format(java.util.Date(ms))
        val text = if (segments.size == 1) "ei vaihtoa: vanhoille riveille nykyiset roolit"
        else "vaihto havaittu: " + segments.joinToString(", ") { s ->
            "${t(s.from)}–${t(s.to)} " + when (s.state) {
                RoleFix.State.CURRENT -> "kuten nyt"
                RoleFix.State.SWAPPED -> "päinvastoin"
                RoleFix.State.NONE -> "ei roolia"
            }
        }
        db.execSQL("INSERT INTO events(ts, kind, info) VALUES(?, 'roolit', ?)", arrayOf<Any>(now, text))
    }

    @Synchronized
    fun sensors(): List<Sensor> {
        val out = ArrayList<Sensor>()
        readableDatabase.rawQuery(
            "SELECT s.mac, (SELECT name FROM sensor_names n WHERE n.mac = s.mac ORDER BY from_ts DESC LIMIT 1) " +
                "FROM sensors s WHERE own = 1 AND hidden = 0 ORDER BY added, mac", null
        ).use { c -> while (c.moveToNext()) out.add(Sensor(c.getString(0), c.getString(1) ?: defaultName(c.getString(0)))) }
        return out
    }

    @Synchronized
    fun hiddenMacs(): Set<String> {
        val out = HashSet<String>()
        readableDatabase.rawQuery("SELECT mac FROM sensors WHERE hidden = 1", null).use { c -> while (c.moveToNext()) out.add(c.getString(0)) }
        return out
    }

    @Synchronized
    fun addSensor(mac: String, name: String) {
        val w = writableDatabase
        val now = System.currentTimeMillis()
        w.execSQL("INSERT OR IGNORE INTO sensors(mac, own, hidden, added) VALUES(?, 1, 0, ?)", arrayOf<Any>(mac, now))
        w.execSQL("UPDATE sensors SET own = 1, hidden = 0 WHERE mac = ?", arrayOf<Any>(mac))
        w.execSQL("DELETE FROM sensor_names WHERE mac = ?", arrayOf<Any>(mac))
        w.execSQL("INSERT INTO sensor_names(mac, from_ts, name) VALUES(?, 0, ?)", arrayOf<Any>(mac, name))
    }

    /**
     * [wholeHistory]: a correction, the name applies to all the sensor's rows; otherwise the sensor
     * moved and the new name applies from now on (the old one stays for the earlier rows).
     */
    @Synchronized
    fun renameSensor(mac: String, name: String, wholeHistory: Boolean) {
        val w = writableDatabase
        if (wholeHistory) {
            w.execSQL("DELETE FROM sensor_names WHERE mac = ?", arrayOf<Any>(mac))
            w.execSQL("INSERT INTO sensor_names(mac, from_ts, name) VALUES(?, 0, ?)", arrayOf<Any>(mac, name))
        } else {
            w.execSQL("INSERT OR REPLACE INTO sensor_names(mac, from_ts, name) VALUES(?, ?, ?)", arrayOf<Any>(mac, System.currentTimeMillis(), name))
        }
    }

    /**
     * Forgets a sensor: off the sensor list, not listed among the found ones and its new readings not
     * stored. Its readings and names stay: they are history.
     */
    @Synchronized
    fun forgetSensor(mac: String) {
        val w = writableDatabase
        w.execSQL("INSERT OR IGNORE INTO sensors(mac, own, hidden, added) VALUES(?, 0, 1, ?)", arrayOf<Any>(mac, System.currentTimeMillis()))
        w.execSQL("UPDATE sensors SET own = 0, hidden = 1 WHERE mac = ?", arrayOf<Any>(mac))
    }

    @Synchronized
    fun unhideAll() {
        writableDatabase.execSQL("UPDATE sensors SET hidden = 0 WHERE hidden = 1")
    }

    /** A row of a role series for the spike filter. */
    data class RoleRow(val ts: Long, val mac: String, val temp: Double, val spike: Boolean)

    /** All rows in [role] in [from]…[to], spikes included, oldest first. */
    @Synchronized
    fun roleRows(role: Int, from: Long, to: Long): List<RoleRow> {
        val out = ArrayList<RoleRow>()
        readableDatabase.rawQuery(
            "SELECT ts, mac, temp, spike FROM readings WHERE role = ? AND ts BETWEEN ? AND ? AND temp IS NOT NULL ORDER BY ts",
            arrayOf(role.toString(), from.toString(), to.toString())
        ).use { c -> while (c.moveToNext()) out.add(RoleRow(c.getLong(0), c.getString(1), c.getDouble(2), !c.isNull(3))) }
        return out
    }

    /** Oldest time in [role], or null. */
    @Synchronized
    fun firstRoleTs(role: Int): Long? =
        readableDatabase.rawQuery("SELECT MIN(ts) FROM readings WHERE role = ?", arrayOf(role.toString()))
            .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    /** Sets or clears the spike mark of rows (ts, mac). */
    @Synchronized
    fun setSpikes(rows: List<Pair<RoleRow, Boolean>>) {
        if (rows.isEmpty()) return
        val w = writableDatabase
        w.beginTransaction()
        try {
            for ((r, spike) in rows) {
                w.execSQL("UPDATE readings SET spike = ? WHERE ts = ? AND mac = ?", arrayOf<Any?>(if (spike) 1 else null, r.ts, r.mac))
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    /** All names with the time they apply from, for the backup's tila.json. */
    @Synchronized
    fun sensorNames(): List<Triple<String, Long, String>> {
        val out = ArrayList<Triple<String, Long, String>>()
        readableDatabase.rawQuery("SELECT mac, from_ts, name FROM sensor_names ORDER BY mac, from_ts", null)
            .use { c -> while (c.moveToNext()) out.add(Triple(c.getString(0), c.getLong(1), c.getString(2))) }
        return out
    }

    @Synchronized
    fun logEvent(kind: String, info: String = "") {
        val v = ContentValues().apply {
            put("ts", System.currentTimeMillis())
            put("kind", kind)
            put("info", info)
        }
        writableDatabase.insert("events", null, v)
    }

    /** Errors are events whose kind starts with VIRHE_. */
    fun logError(kind: String, info: String = "") = logEvent("VIRHE_$kind", info)

    @Synchronized
    fun errorCountSince(sinceTs: Long): Long = DatabaseUtils.queryNumEntries(
        readableDatabase, "events", "kind LIKE 'VIRHE\\_%' ESCAPE '\\' AND ts >= ?", arrayOf(sinceTs.toString())
    )

    @Synchronized
    fun recentErrors(n: Int): List<String> = queryEvents("WHERE kind LIKE 'VIRHE\\_%' ESCAPE '\\'", n)

    data class RestOrder(val id: String, val pos: Int, val hidden: Boolean, val isNew: Boolean)

    @Synchronized
    fun restaurantOrder(): List<RestOrder> {
        val out = ArrayList<RestOrder>()
        readableDatabase.rawQuery("SELECT id, pos, hidden, isnew FROM restaurant_order ORDER BY pos", null).use { c ->
            while (c.moveToNext()) out.add(RestOrder(c.getString(0), c.getInt(1), c.getInt(2) != 0, c.getInt(3) != 0))
        }
        return out
    }

    /**
     * First run: all restaurants in config order, unverified ones hidden. Later: restaurants that are
     * new in the config go to the end, hidden and marked new.
     */
    @Synchronized
    fun syncRestaurants(list: List<Restaurant>) {
        val existing = restaurantOrder()
        val known = existing.map { it.id }.toSet()
        val first = existing.isEmpty()
        var pos = (existing.maxOfOrNull { it.pos } ?: -1) + 1
        val w = writableDatabase
        for (r in list) {
            if (r.id in known) continue
            w.insert("restaurant_order", null, ContentValues().apply {
                put("id", r.id)
                put("pos", pos++)
                put("hidden", if (first) (if (r.unverified) 1 else 0) else 1)
                put("isnew", if (first) 0 else 1)
            })
        }
    }

    @Synchronized
    fun setRestaurantOrder(ids: List<String>) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            ids.forEachIndexed { i, id ->
                w.update("restaurant_order", ContentValues().apply { put("pos", i) }, "id = ?", arrayOf(id))
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    @Synchronized
    fun setRestaurantHidden(id: String, hidden: Boolean) {
        writableDatabase.update("restaurant_order", ContentValues().apply {
            put("hidden", if (hidden) 1 else 0)
            put("isnew", 0)
        }, "id = ?", arrayOf(id))
    }

    @Synchronized
    fun replaceNamedays(map: Map<String, List<String>>) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            w.delete("namedays", null, null)
            for ((md, names) in map) {
                w.insert("namedays", null, ContentValues().apply {
                    put("md", md)
                    put("names", names.joinToString(","))
                })
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    @Synchronized
    fun namedays(md: String): List<String> = readableDatabase.rawQuery(
        "SELECT names FROM namedays WHERE md = ?", arrayOf(md)
    ).use { if (it.moveToFirst()) it.getString(0).split(",").filter { n -> n.isNotBlank() } else emptyList() }

    @Synchronized
    fun namedayCounts(): Pair<Long, Long> {
        val days = DatabaseUtils.queryNumEntries(readableDatabase, "namedays")
        var names = 0L
        readableDatabase.rawQuery("SELECT names FROM namedays", null).use { c ->
            while (c.moveToNext()) names += c.getString(0).split(",").count { it.isNotBlank() }
        }
        return days to names
    }

    @Synchronized
    fun clearReadings(): Int = writableDatabase.delete("readings", null, null)

    @Synchronized
    fun count(): Long = DatabaseUtils.queryNumEntries(readableDatabase, "readings")

    @Synchronized
    fun latestPerTag(): List<StoredReading> {
        val out = ArrayList<StoredReading>()
        readableDatabase.rawQuery(
            // Heard readings only: rows from a tag's memory have no voltage or signal
            "SELECT mac, ts, temp, hum, pres, volt, rssi FROM readings r " +
                "WHERE src IS NULL AND ts = (SELECT MAX(ts) FROM readings WHERE mac = r.mac AND src IS NULL) ORDER BY mac",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    StoredReading(
                        c.getString(0), c.getLong(1), c.getDouble(2), c.getDouble(3),
                        c.getDouble(4), c.getDouble(5), c.getInt(6)
                    )
                )
            }
        }
        return out
    }

    @Synchronized
    fun recentEvents(n: Int): List<String> = queryEvents("", n)

    /** The newest event of [kind] ("time  kind  info"), or null. */
    fun lastEvent(kind: String): String? = queryEvents("WHERE kind = '" + kind.replace("'", "''") + "'", 1).firstOrNull()

    private fun queryEvents(where: String, n: Int): List<String> {
        val fmt = SimpleDateFormat("d.M. HH:mm:ss", Locale("fi", "FI"))
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT ts, kind, info FROM events $where ORDER BY ts DESC, rowid DESC LIMIT ?",
            arrayOf(n.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val info = c.getString(2) ?: ""
                out.add(fmt.format(Date(c.getLong(0))) + "  " + c.getString(1) + if (info.isEmpty()) "" else "  $info")
            }
        }
        return out
    }
}
