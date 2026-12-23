package fi.lounassaa.app

import android.content.Context
import java.util.concurrent.Executors

/**
 * Marks short jumps and excursions (Spikes) in the outdoor and indoor series as readings.spike, every 10 minutes
 * from the service. Each role is checked up to 30 minutes ago, because a reading is judged by the
 * readings after it too; the first run goes through the whole history a few days at a time. Rows
 * read later from a sensor's memory rewind the check to them. The readings themselves are kept.
 */
object SpikeFilter {
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false
    @Volatile private var lastRun = 0L
    private const val INTERVAL_MS = 10 * 60_000L
    private const val CHUNK_MS = 3 * 24 * 3600_000L
    /** Raised when the rules change: the whole history is then judged again. 2: excursions (build 126). */
    private const val VERSION = 2

    fun maybeRun(c: Context) {
        val now = System.currentTimeMillis()
        if (busy || now - lastRun < INTERVAL_MS) return
        lastRun = now
        busy = true
        val app = c.applicationContext
        exec.execute {
            try {
                run(app)
            } catch (e: Exception) {
                Db.get(app).logError("suodatus", e.javaClass.simpleName + ": " + e.message)
            } finally {
                busy = false
            }
        }
    }

    /** Rows from [ts] on have changed (memory rows): check them again. */
    fun rewind(c: Context, ts: Long) {
        val back = ts - Spikes.MAX_EXCURSION_MS - 2 * Spikes.HALF_WINDOW_MS
        for (role in listOf(Db.ROLE_OUT, Db.ROLE_IN)) {
            val done = Prefs.spikeDone(c, role)
            if (done > back) Prefs.setSpikeDone(c, role, back)
        }
    }

    private fun run(c: Context) {
        val db = Db.get(c)
        if (Prefs.spikeVersion(c) < VERSION) {
            for (role in listOf(Db.ROLE_OUT, Db.ROLE_IN)) Prefs.setSpikeDone(c, role, 0L)
            Prefs.setSpikeVersion(c, VERSION)
        }
        val until = System.currentTimeMillis() - Spikes.HALF_WINDOW_MS
        var marked = 0
        for (role in listOf(Db.ROLE_OUT, Db.ROLE_IN)) {
            var done = Prefs.spikeDone(c, role)
            if (done == 0L) done = (db.firstRoleTs(role) ?: continue) - 1
            while (done < until) {
                val to = minOf(done + CHUNK_MS, until)
                // An excursion is seen only when it ends, so the last 8 hours before [done] are judged again
                val redo = done - Spikes.MAX_EXCURSION_MS
                val rows = db.roleRows(role, redo - Spikes.MAX_EXCURSION_MS, to + Spikes.HALF_WINDOW_MS)
                val ts = LongArray(rows.size) { rows[it].ts }
                val v = DoubleArray(rows.size) { rows[it].temp }
                val flags = Spikes.all(ts, v)
                val changes = rows.indices
                    .filter { rows[it].ts > redo && rows[it].ts <= to && rows[it].spike != flags[it] }
                    .map { rows[it] to flags[it] }
                db.setSpikes(changes)
                marked += changes.count { it.second && it.first.ts > done }
                done = to
                Prefs.setSpikeDone(c, role, done)
            }
        }
        if (marked > 0) db.logEvent("suodatus", "$marked lyhyttä hyppyä merkitty")
    }
}
