package fi.lounassaa.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Fills gaps in the outdoor and indoor sensors' measurements from the tags' own memory, for example
 * after the tablet's battery ran out. The rules and the protocol are in TagLog; this file has the
 * Bluetooth connection. Checked from the service every 10 minutes, one tag at a time, and only the
 * two chosen sensors are ever connected to.
 */
@SuppressLint("MissingPermission")
object TagSync {
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile var busy = false
        private set
    @Volatile private var lastCheck = 0L
    private const val CHECK_MS = 10 * 60_000L
    /** Connect only to a tag heard this recently: it is in range, and the stack knows its address. */
    private const val HEARD_MS = 2 * 60_000L
    /** Waits after the 1st, 2nd, 3rd and later failed fetches. */
    private val RETRY_MS = longArrayOf(15 * 60_000L, 3600_000L, 3 * 3600_000L, 6 * 3600_000L)
    private const val UNSUPPORTED_MS = 7 * 24 * 3600_000L
    /** A read is given up when no log values arrive for this long, or when it takes longer than [READ_MAX_MS]. */
    private const val SILENCE_MS = 20_000L
    private const val READ_MAX_MS = 8 * 60_000L

    private val NUS: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    private val RX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    private val TX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
    private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val DEVICE_INFO: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
    private val FIRMWARE: UUID = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb")

    /** Per tag, in the preferences. Gaps that end before [handledUntil] have been fetched already. */
    data class State(
        val handledUntil: Long = 0L,
        val fails: Int = 0,
        val nextTry: Long = 0L,
        val unsupportedAt: Long = 0L,
        val lastAt: Long = 0L,
        val lastText: String = "",
    ) {
        fun json(): String = JSONObject()
            .put("handledUntil", handledUntil).put("fails", fails).put("nextTry", nextTry)
            .put("unsupportedAt", unsupportedAt).put("lastAt", lastAt).put("lastText", lastText)
            .toString()

        companion object {
            fun parse(s: String?): State = try {
                val o = JSONObject(s ?: "")
                State(
                    o.optLong("handledUntil"), o.optInt("fails"), o.optLong("nextTry"),
                    o.optLong("unsupportedAt"), o.optLong("lastAt"), o.optString("lastText")
                )
            } catch (e: Exception) {
                State()
            }
        }
    }

    /** From the service once a minute. */
    fun maybeRun(c: Context) {
        val now = System.currentTimeMillis()
        if (busy || now - lastCheck < CHECK_MS) return
        lastCheck = now
        start(c.applicationContext, force = false) { }
    }

    /** The Dev button: every gap now, without waiting for retries; [report] gets one line per sensor (any thread). */
    fun runNow(c: Context, report: (String) -> Unit) {
        if (busy) {
            report("Haku on jo käynnissä")
            return
        }
        start(c.applicationContext, force = true, report)
    }

    /** One line per chosen sensor for the Dev page. */
    fun status(c: Context): String = sensors(c).joinToString("\n") { (mac, name) ->
        val st = State.parse(Prefs.tagSync(c, mac))
        "Muistihaku, $name: " + (if (st.lastAt == 0L) "ei hakuja" else st.lastText) +
            (if (busy) " (haku käynnissä)" else "")
    }

    private fun sensors(c: Context): List<Pair<String, String>> = listOfNotNull(
        Prefs.outdoor(c)?.let { it to "ulkoanturi" },
        Prefs.indoor(c)?.let { it to "sisäanturi" },
    ).distinctBy { it.first }

    private fun start(c: Context, force: Boolean, report: (String) -> Unit) {
        busy = true
        exec.execute {
            val lock = c.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lounassaa:anturihistoria")
            try {
                lock?.acquire(20 * 60_000L)
                val list = sensors(c)
                if (list.isEmpty()) report("Antureita ei ole valittu")
                for ((mac, name) in list) {
                    val line = try {
                        syncOne(c, mac, force)
                    } catch (e: Exception) {
                        val msg = e.javaClass.simpleName + ": " + e.message
                        Db.get(c).logError("historia", "$mac $msg")
                        "VIRHE: $msg"
                    }
                    report("${name.replaceFirstChar { it.uppercase() }}: $line")
                }
            } finally {
                try {
                    if (lock?.isHeld == true) lock.release()
                } catch (_: Exception) {
                }
                busy = false
            }
        }
    }

    private val clockFmt = SimpleDateFormat("d.M. HH:mm", Locale("fi", "FI"))
    private fun clock(ms: Long): String = synchronized(clockFmt) { clockFmt.format(Date(ms)) }

    private fun syncOne(c: Context, mac: String, force: Boolean): String {
        val db = Db.get(c)
        val now = System.currentTimeMillis()
        val st = State.parse(Prefs.tagSync(c, mac))
        if (!force && st.unsupportedAt > 0 && now - st.unsupportedAt < UNSUPPORTED_MS) return st.lastText
        if (!force && now < st.nextTry) return "seuraava yritys ${clock(st.nextTry)}"

        val gaps = TagLog.gaps(db.readingTimes(mac, now - TagLog.MEMORY_MS - 3600_000L, now))
        val startMs = TagLog.fetchStart(gaps, now, st.handledUntil, force) ?: return "ei aukkoja"
        val seen = Live.latest[mac]
        if (seen == null || now - seen.ts > HEARD_MS) return "anturi ei kuulu juuri nyt, yritetään myöhemmin"
        val device = Live.devices[mac] ?: remoteDevice(c, mac) ?: return "Bluetooth ei ole käytössä"

        val open = gaps.filter { it.to > startMs }
        db.logEvent(
            "historia_haku",
            "$mac alkaen ${clock(startMs)}: ${open.size} aukkoa, pisin ${(open.maxOfOrNull { it.length } ?: 0L) / 60_000} min"
        )
        return when (val r = fetch(c, device, startMs / 1000)) {
            is Fetch.Done -> {
                val entries = r.col.entries()
                val added = store(c, db, mac, startMs, entries)
                val text = "${clock(now)} ok: muistissa ${entries.size} merkintää, lisätty $added riviä"
                Prefs.setTagSync(c, mac, State(handledUntil = now, lastAt = now, lastText = text).json())
                db.logEvent("historia", "$mac $text" + (r.firmware?.let { ", firmware $it" } ?: ""))
                text
            }
            is Fetch.Unsupported -> {
                val text = "${clock(now)}: anturin firmware ${r.firmware} ei tue muistin lukua (vaatii ${TagLog.MIN_FIRMWARE})"
                Prefs.setTagSync(c, mac, st.copy(unsupportedAt = now, lastAt = now, lastText = text).json())
                db.logError("historia", "$mac $text")
                text
            }
            is Fetch.Failed -> {
                // Whatever arrived before the break is kept; the next fetch starts from the gap again
                val added = r.col?.let { store(c, db, mac, startMs, it.entries(completeOnly = true)) } ?: 0
                val fails = st.fails + 1
                val next = now + RETRY_MS[minOf(fails, RETRY_MS.size) - 1]
                val text = "${clock(now)} VIRHE: ${r.reason}" +
                    (if (added > 0) ", lisätty $added riviä" else "") + ", uusi yritys ${clock(next)}"
                Prefs.setTagSync(c, mac, st.copy(fails = fails, nextTry = next, lastAt = now, lastText = text).json())
                db.logError("historia", "$mac $text")
                text
            }
        }
    }

    /** Stores the entries that fall in gaps; days already backed up get a patch file (Backup). */
    private fun store(c: Context, db: Db, mac: String, startMs: Long, entries: List<TagLog.Entry>): Int {
        if (entries.isEmpty()) return 0
        val times = db.readingTimes(mac, startMs - 3600_000L, System.currentTimeMillis() + 60_000L)
        val rows = TagLog.toStore(entries, times)
        val added = db.insertMemoryRows(mac, rows)
        if (added > 0) SpikeFilter.rewind(c, rows.first().ts)
        if (added > 0) {
            val zone = ZoneId.systemDefault()
            val sent = Prefs.backupSentThrough(c)
            // A backup running right now may have read a day before these rows: patch it too, to be sure
            val sending = Backup.busy
            val days = rows.map { Instant.ofEpochMilli(it.ts).atZone(zone).toLocalDate().toEpochDay() }
                .filter { it <= sent || sending }.toSet()
            if (days.isNotEmpty()) Prefs.addBackupPatchDays(c, days)
        }
        return added
    }

    private fun remoteDevice(c: Context, mac: String): BluetoothDevice? {
        val adapter = c.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!adapter.isEnabled) return null
        return try {
            if (Build.VERSION.SDK_INT >= 33) adapter.getRemoteLeDevice(mac, BluetoothDevice.ADDRESS_TYPE_RANDOM)
            else adapter.getRemoteDevice(mac)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private sealed class Fetch {
        class Done(val col: TagLog.Collector, val firmware: String?) : Fetch()
        class Unsupported(val firmware: String) : Fetch()
        /** [connect]: failed before a connection was made, worth one immediate new try. */
        class Failed(val reason: String, val col: TagLog.Collector? = null, val connect: Boolean = false) : Fetch()
    }

    /** One fetch: connect (a second time after 2 s if the first connection fails), read, disconnect. */
    private fun fetch(c: Context, device: BluetoothDevice, startS: Long): Fetch {
        var result: Fetch = Fetch.Failed("yhteyttä ei voitu aloittaa", connect = true)
        for (attempt in 1..2) {
            if (attempt > 1) SystemClock.sleep(2000)
            val link = Link()
            val gatt = device.connectGatt(c, false, link, BluetoothDevice.TRANSPORT_LE) ?: continue
            try {
                result = session(gatt, link, startS)
            } finally {
                try {
                    gatt.disconnect()
                } catch (_: Exception) {
                }
                try {
                    gatt.close()
                } catch (_: Exception) {
                }
            }
            if (result !is Fetch.Failed || !result.connect) return result
        }
        return result
    }

    private fun session(gatt: BluetoothGatt, link: Link, startS: Long): Fetch {
        val conn = link.await(30_000L) { it is Ev.State } as Ev.State?
            ?: return Fetch.Failed("anturi ei vastannut yhteyspyyntöön", connect = true)
        if (conn.state != BluetoothProfile.STATE_CONNECTED) {
            return Fetch.Failed("yhteys ei onnistunut (tila ${conn.status})", connect = true)
        }
        gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        if (!gatt.discoverServices()) return Fetch.Failed("palveluiden haku ei käynnistynyt")
        when (val d = link.await(20_000L) { it is Ev.Services || it is Ev.State }) {
            null -> return Fetch.Failed("palveluita ei löytynyt ajoissa")
            is Ev.State -> return Fetch.Failed("yhteys katkesi")
            is Ev.Services -> if (d.status != BluetoothGatt.GATT_SUCCESS) return Fetch.Failed("palveluiden haku epäonnistui (${d.status})")
            else -> {}
        }
        val nus = gatt.getService(NUS) ?: return Fetch.Failed("anturissa ei ole UART-palvelua")
        val rx = nus.getCharacteristic(RX) ?: return Fetch.Failed("anturin UART-palvelu on vajaa")
        val tx = nus.getCharacteristic(TX) ?: return Fetch.Failed("anturin UART-palvelu on vajaa")

        // Firmware version from the device information, when the tag has it
        var firmware: String? = null
        val fwChar = gatt.getService(DEVICE_INFO)?.getCharacteristic(FIRMWARE)
        if (fwChar != null && gatt.readCharacteristic(fwChar)) {
            when (val r = link.await(10_000L) { it is Ev.Read || it is Ev.State }) {
                is Ev.State -> return Fetch.Failed("yhteys katkesi")
                is Ev.Read -> if (r.status == BluetoothGatt.GATT_SUCCESS) firmware = String(r.value, Charsets.UTF_8).trim()
                else -> {}
            }
        }
        firmware?.let { if (TagLog.supportsLog(it) == false) return Fetch.Unsupported(it) }

        if (!gatt.setCharacteristicNotification(tx, true)) return Fetch.Failed("ilmoitusten tilaus epäonnistui")
        val cccd = tx.getDescriptor(CCCD) ?: return Fetch.Failed("ilmoitusten tilaus epäonnistui")
        if (!writeDescriptor(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
            return Fetch.Failed("ilmoitusten tilaus epäonnistui")
        }
        val dw = link.await(10_000L) { it is Ev.DescWritten || it is Ev.State }
        if (dw !is Ev.DescWritten || dw.status != BluetoothGatt.GATT_SUCCESS) return Fetch.Failed("ilmoitusten tilaus epäonnistui")

        val col = TagLog.Collector()
        var from = startS
        var restarts = 0
        if (!write(gatt, rx, TagLog.request(System.currentTimeMillis() / 1000, from))) {
            return Fetch.Failed("lukupyynnön lähetys epäonnistui", col)
        }
        val deadline = SystemClock.elapsedRealtime() + READ_MAX_MS
        var progressAt = SystemClock.elapsedRealtime()
        var values = 0
        while (true) {
            val t = SystemClock.elapsedRealtime()
            if (t >= deadline) return Fetch.Failed("haku kesti liian kauan", col)
            if (t - progressAt >= SILENCE_MS) {
                return Fetch.Failed(if (col.values == 0) "anturi ei vastannut lukupyyntöön" else "anturi lakkasi lähettämästä", col)
            }
            val ev = link.events.poll(minOf(deadline - t, SILENCE_MS - (t - progressAt)), TimeUnit.MILLISECONDS) ?: continue
            when (ev) {
                is Ev.Data -> when (col.accept(ev.value)) {
                    TagLog.Status.END -> return Fetch.Done(col, firmware)
                    TagLog.Status.ERROR -> {
                        // The tag gives up after 5 minutes: continue from the newest time received
                        if (++restarts > 3) return Fetch.Failed("anturi keskeytti haun", col)
                        from = maxOf(from, col.lastS)
                        if (!write(gatt, rx, TagLog.request(System.currentTimeMillis() / 1000, from))) {
                            return Fetch.Failed("lukupyynnön lähetys epäonnistui", col)
                        }
                        progressAt = SystemClock.elapsedRealtime()
                    }
                    TagLog.Status.MORE -> if (col.values != values) {
                        values = col.values
                        progressAt = SystemClock.elapsedRealtime()
                    }
                }
                is Ev.State -> if (ev.state == BluetoothProfile.STATE_DISCONNECTED) {
                    return Fetch.Failed("yhteys katkesi kesken haun", col)
                }
                is Ev.Written -> if (ev.status != BluetoothGatt.GATT_SUCCESS) {
                    return Fetch.Failed("anturi hylkäsi lukupyynnön (${ev.status})", col)
                }
                else -> {}
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun write(g: BluetoothGatt, ch: BluetoothGattCharacteristic, v: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ch, v, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
        } else {
            ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            ch.value = v
            g.writeCharacteristic(ch)
        }

    @Suppress("DEPRECATION")
    private fun writeDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor, v: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(d, v) == BluetoothStatusCodes.SUCCESS
        } else {
            d.value = v
            g.writeDescriptor(d)
        }

    private sealed class Ev {
        class State(val status: Int, val state: Int) : Ev()
        class Services(val status: Int) : Ev()
        class Read(val value: ByteArray, val status: Int) : Ev()
        class DescWritten(val status: Int) : Ev()
        class Written(val status: Int) : Ev()
        class Data(val value: ByteArray) : Ev()
    }

    /** Turns the Bluetooth callbacks (binder threads) into a queue that the fetch reads in order. */
    private class Link : BluetoothGattCallback() {
        val events = LinkedBlockingQueue<Ev>()

        /** The next event that [match] accepts within [ms]; other events in between are dropped. */
        fun await(ms: Long, match: (Ev) -> Boolean): Ev? {
            val end = SystemClock.elapsedRealtime() + ms
            var left = ms
            while (left > 0) {
                val e = events.poll(left, TimeUnit.MILLISECONDS) ?: return null
                if (match(e)) return e
                left = end - SystemClock.elapsedRealtime()
            }
            return null
        }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            events.put(Ev.State(status, newState))
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            events.put(Ev.Services(status))
        }

        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            events.put(Ev.Read(value.copyOf(), status))
        }

        /** Android 12 and older; newer versions call the variant above. */
        @Deprecated("Android 12 and older")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) events.put(Ev.Read(characteristic.value?.copyOf() ?: ByteArray(0), status))
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            events.put(Ev.DescWritten(status))
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            events.put(Ev.Written(status))
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            events.put(Ev.Data(value.copyOf()))
        }

        /** Android 12 and older; newer versions call the variant above. */
        @Deprecated("Android 12 and older")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) events.put(Ev.Data(characteristic.value?.copyOf() ?: ByteArray(0)))
        }
    }
}
