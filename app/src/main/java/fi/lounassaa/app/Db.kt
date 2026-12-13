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
    SQLiteOpenHelper(ctx.applicationContext, "lounassaa.db", null, 7) {

    companion object {
        /** readings.src of rows read from a tag's memory to fill a gap (TagSync). */
        const val SRC_MEMORY = 1
        @Volatile private var inst: Db? = null
        fun get(c: Context): Db = inst ?: synchronized(this) {
            inst ?: Db(c).also { inst = it }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE readings(" +
                "ts INTEGER NOT NULL, mac TEXT NOT NULL, temp REAL, hum REAL, pres REAL, " +
                "volt REAL, rssi INTEGER, seq INTEGER, src INTEGER, PRIMARY KEY(ts, mac))"
        )
        db.execSQL("CREATE TABLE events(ts INTEGER NOT NULL, kind TEXT NOT NULL, info TEXT)")
        createForecast(db)
        createNamedays(db)
        createRestaurantOrder(db)
        createAurora(db)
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

    @Synchronized
    fun temps(mac: String, from: Long, to: Long): List<Pair<Long, Double>> {
        val out = ArrayList<Pair<Long, Double>>()
        readableDatabase.rawQuery(
            "SELECT ts, temp FROM readings WHERE mac = ? AND ts BETWEEN ? AND ? ORDER BY ts",
            arrayOf(mac, from.toString(), to.toString())
        ).use { c -> while (c.moveToNext()) out.add(c.getLong(0) to c.getDouble(1)) }
        return out
    }

    @Synchronized
    /** Readings of [mac] in [from]…[to] grouped into [bucket] ms: (bucket middle, mean, min, max). */
    fun buckets(mac: String, from: Long, to: Long, bucket: Long): List<Bucket> {
        val out = ArrayList<Bucket>()
        readableDatabase.rawQuery(
            // Bucket size written into the query as an integer, so the division stays an integer division
            "SELECT ts / $bucket AS b, AVG(temp), MIN(temp), MAX(temp) FROM readings " +
                "WHERE mac = ? AND ts BETWEEN ? AND ? AND temp IS NOT NULL GROUP BY b ORDER BY b",
            arrayOf(mac, from.toString(), to.toString())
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
                }
                if (w.insertWithOnConflict("readings", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) added++
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
        return added
    }

    fun insertReading(ts: Long, mac: String, r: RuuviReading, rssi: Int) {
        val v = ContentValues().apply {
            put("ts", ts)
            put("mac", mac)
            put("temp", r.tempC)
            put("hum", r.humidity)
            put("pres", r.pressureHpa)
            put("volt", r.voltage)
            put("rssi", rssi)
            put("seq", r.seq)
        }
        writableDatabase.insertWithOnConflict("readings", null, v, SQLiteDatabase.CONFLICT_REPLACE)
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
