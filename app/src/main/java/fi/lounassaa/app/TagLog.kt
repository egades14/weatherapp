package fi.lounassaa.app

/**
 * Filling gaps in the measurements from a RuuviTag's own memory: the request, the replies and the
 * choice of what to store. No Android code here, so all of it is unit tested; the Bluetooth
 * connection is in TagSync.
 *
 * Protocol (Ruuvi "log read" over the Nordic UART service, firmware 3.28.12 and later): the tablet
 * writes 11 bytes to RX: 3A 3A 11, the current time and the start time, both uint32 big-endian
 * seconds. The tag answers on TX with one 11-byte notification per value: 3A 30 10 temperature
 * (int32, 0.01 °C), 3A 31 10 humidity (uint32, 0.01 %) and 3A 32 10 pressure (uint32, Pa), each with
 * the time (uint32 s, already converted with the current time given) and the value. FFFFFFFF as a
 * humidity or pressure means no value. Eight FF bytes after the header end the log, type F0 is an
 * error (the tag gives up after 5 minutes; a new request continues from the last time received), and
 * notifications starting with 05 are the tag's own data format 5 sent as a heartbeat. The tag keeps
 * one entry per 5 minutes for about 10 days and always sends everything from the start time on.
 */
object TagLog {
    const val MIN_FIRMWARE = "3.28.12"
    /** Readings further apart than this leave a gap. The charts break their lines at the same 10 min. */
    const val GAP_MS = 10 * 60_000L
    /** A gap at least this long starts a fetch on its own; shorter ones are filled when a fetch runs anyway. */
    const val TRIGGER_MS = 30 * 60_000L
    /** Memory entries closer than this to a stored reading are left out (the edges of a gap). */
    const val CLEARANCE_MS = 3 * 60_000L
    /** How far back a tag's memory reaches. */
    const val MEMORY_MS = 10 * 24 * 3600_000L
    /** The fetch starts this much before the gap. */
    const val START_MARGIN_MS = 5 * 60_000L

    data class Gap(val from: Long, val to: Long) {
        val length: Long get() = to - from
    }

    /** One entry of the tag's memory; [ts] in ms. Humidity or pressure is null when the tag has none. */
    data class Entry(val ts: Long, val tempC: Double, val humidity: Double?, val pressureHpa: Double?)

    enum class Status { MORE, END, ERROR }

    /** The read request: everything from [startS] on, with the tablet's clock [nowS] (both Unix seconds). */
    fun request(nowS: Long, startS: Long): ByteArray {
        val b = ByteArray(11)
        b[0] = 0x3A
        b[1] = 0x3A
        b[2] = 0x11
        putU32(b, 3, nowS)
        putU32(b, 7, startS)
        return b
    }

    private fun putU32(b: ByteArray, at: Int, v: Long) {
        for (i in 0..3) b[at + i] = (v ushr (24 - 8 * i)).toByte()
    }

    private fun u32(b: ByteArray, at: Int): Long {
        var v = 0L
        for (i in 0..3) v = (v shl 8) or (b[at + i].toLong() and 0xFF)
        return v
    }

    /** Collects the notifications of one read, possibly continued with new requests after an error. */
    class Collector {
        private val temp = HashMap<Long, Double>()
        private val hum = HashMap<Long, Double>()
        private val pres = HashMap<Long, Double>()
        /** Value notifications received. */
        var values = 0
            private set
        /** Newest time received (s), 0 before any; a continued request starts from here. */
        var lastS = 0L
            private set

        fun accept(data: ByteArray): Status {
            if (data.isEmpty() || data[0] == 0x05.toByte()) return Status.MORE
            var at = 0
            while (at + 11 <= data.size) {
                val s = one(data, at)
                if (s != Status.MORE) return s
                at += 11
            }
            return Status.MORE
        }

        private fun one(d: ByteArray, at: Int): Status {
            val type = d[at + 2].toInt() and 0xFF
            if (type == 0xF0) return Status.ERROR
            if (type != 0x10) return Status.MORE
            if ((3..10).all { d[at + it] == 0xFF.toByte() }) return Status.END
            val t = u32(d, at + 3)
            val raw = u32(d, at + 7)
            when (d[at + 1].toInt() and 0xFF) {
                0x30 -> temp[t] = raw.toInt() / 100.0
                0x31 -> if (raw != 0xFFFFFFFFL) hum[t] = raw / 100.0
                0x32 -> if (raw != 0xFFFFFFFFL) pres[t] = raw / 100.0
                else -> return Status.MORE
            }
            values++
            if (t > lastS) lastS = t
            return Status.MORE
        }

        /**
         * Entries with a temperature, oldest first. [completeOnly]: leave out the newest time, whose
         * humidity and pressure may not have arrived (a read that broke off). Entries whose values are
         * all zero are left out as in Ruuvi's own app, and impossible values as when listening.
         */
        fun entries(completeOnly: Boolean = false): List<Entry> = temp.keys.sorted().mapNotNull { t ->
            if (completeOnly && t == lastS) return@mapNotNull null
            val tc = temp.getValue(t)
            val h = hum[t]
            val p = pres[t]
            when {
                tc == 0.0 && h == 0.0 && p == 0.0 -> null
                Plausible.checkValues(tc, h, p) != null -> null
                else -> Entry(t * 1000, tc, h, p)
            }
        }
    }

    /** Gaps between consecutive readings; [times] sorted, ms. */
    fun gaps(times: LongArray, minMs: Long = GAP_MS): List<Gap> {
        val out = ArrayList<Gap>()
        for (i in 1 until times.size) {
            if (times[i] - times[i - 1] > minMs) out.add(Gap(times[i - 1], times[i]))
        }
        return out
    }

    /**
     * Where a fetch should start (ms), or null when none is needed: gaps that end after [handledUntil]
     * (the time of the last successful fetch) and inside the tag's memory, if one of them is at least
     * [TRIGGER_MS] long. [force] (the Dev button): every gap in the memory window, however short.
     */
    fun fetchStart(gaps: List<Gap>, now: Long, handledUntil: Long, force: Boolean): Long? {
        val windowStart = now - MEMORY_MS
        val open = gaps.filter { it.to > windowStart && (force || it.to > handledUntil) }
        if (open.isEmpty()) return null
        if (!force && open.none { it.length >= TRIGGER_MS }) return null
        return maxOf(open.minOf { it.from } - START_MARGIN_MS, windowStart)
    }

    /**
     * The entries to store, their times floored to the minute: only inside gaps between stored
     * readings ([times] sorted, ms) and at least [CLEARANCE_MS] from both ends, at most one a minute.
     * Stored readings are never replaced, and a fetch run twice stores nothing the second time.
     */
    fun toStore(entries: List<Entry>, times: LongArray): List<Entry> {
        val out = ArrayList<Entry>()
        var lastMinute = Long.MIN_VALUE
        for (e in entries.sortedBy { it.ts }) {
            val ts = Math.floorDiv(e.ts, 60_000L) * 60_000L
            if (ts == lastMinute) continue
            val next = upperBound(times, ts)
            if (next == 0 || next == times.size) continue
            val before = times[next - 1]
            val after = times[next]
            if (after - before <= GAP_MS) continue
            if (ts - before < CLEARANCE_MS || after - ts < CLEARANCE_MS) continue
            out.add(e.copy(ts = ts))
            lastMinute = ts
        }
        return out
    }

    /** Index of the first value greater than [v] in sorted [a]. */
    private fun upperBound(a: LongArray, v: Long): Int {
        var lo = 0
        var hi = a.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (a[mid] <= v) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /**
     * Whether firmware [fw] (as the tag reports it, e.g. "Ruuvi FW v3.31.1+default") reads its log;
     * null when no version number is found.
     */
    fun supportsLog(fw: String): Boolean? {
        val m = Regex("(\\d+)\\.(\\d+)\\.(\\d+)").find(fw) ?: return null
        val have = m.groupValues.drop(1).map { it.toInt() }
        val need = MIN_FIRMWARE.split('.').map { it.toInt() }
        for (i in 0..2) if (have[i] != need[i]) return have[i] > need[i]
        return true
    }
}
