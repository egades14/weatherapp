package fi.lounassaa.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

@SuppressLint("MissingPermission")
class ScanService : Service() {

    companion object {
        @Volatile var running = false
        /** Minimum importance: no status bar icon, collapsed at the bottom of the shade. */
        private const val CHANNEL = "scan_quiet"
        private const val TICK_MS = 10 * 60 * 1000L

        fun hasPermissions(c: Context): Boolean {
            val need = if (Build.VERSION.SDK_INT >= 31) {
                listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            return need.all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        }

        fun start(c: Context) {
            c.startForegroundService(Intent(c, ScanService::class.java))
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, ScanService::class.java))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var db: Db
    private var scanner: BluetoothLeScanner? = null
    private var resultsSinceTick = 0
    private var rejected = 0L

    /** Screen off: scan about 10 % of the time instead of 25 %. A tag sends roughly once a second, so a minute still gets readings. */
    private var lowPower = false
    private val lastStoredMinute = HashMap<String, Long>()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> {
                    db.logEvent("screen_on")
                    lowPower = false
                    restartScan()
                    try {
                        Night.onScreenOn(context)
                    } catch (e: Exception) {
                        db.logError("yönäkymä", e.javaClass.simpleName + ": " + e.message)
                    }
                }
                Intent.ACTION_SCREEN_OFF -> {
                    db.logEvent("screen_off")
                    lowPower = true
                    restartScan()
                }
                Intent.ACTION_USER_PRESENT -> Night.onUserPresent(context)
                Intent.ACTION_POWER_CONNECTED -> db.logEvent("power_connected")
                Intent.ACTION_POWER_DISCONNECTED -> db.logEvent("power_disconnected")
            }
        }
    }

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handle(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { handle(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            db.logError("scan_failed", errorCode.toString())
        }
    }

    private val weatherTick = object : Runnable {
        override fun run() {
            Weather.maybeFetchForecast(this@ScanService)
            Aurora.maybeFetch(this@ScanService)
            Warnings.maybeFetch(this@ScanService, !lowPower)
            Updater.maybeCheck(this@ScanService)
            Updater.maybeInstall(this@ScanService)
            Backup.maybeRun(this@ScanService)
            TagSync.maybeRun(this@ScanService)
            SpikeFilter.maybeRun(this@ScanService)
            Rain.maybeRun(this@ScanService)
            WebShare.maybeRun(this@ScanService)
            Feedback.maybeRun(this@ScanService)
            if (!lowPower) Weather.maybeFetchNowcast(this@ScanService)
            try {
                if (Lunch.ENABLED) Lunch.maybeRefresh(this@ScanService)
            } catch (e: Exception) {
                db.logError("lounas", e.javaClass.simpleName + ": " + e.message)
            }
            handler.postDelayed(this, 60_000L)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            db.logEvent("tick", "adverts=$resultsSinceTick tags=${Live.latest.size} tila=${if (lowPower) "säästö" else "normaali"}")
            resultsSinceTick = 0
            restartScan()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        db = Db.get(this)
        Live.hidden.addAll(db.hiddenMacs())
        val nm = getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel("scan")
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Anturien seuranta", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Android vaatii ilmoituksen, jotta anturien seuranta saa toimia taustalla."
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, DayActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Sääasema")
            .setContentText("Anturien seuranta käynnissä")
            .setShowWhen(false)
            .setContentIntent(open)
            .setOngoing(true)
            .build()

        if (!hasPermissions(this)) {
            db.logError("service_no_permission")
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(1, n)
        }

        if (!running) {
            running = true
            db.logEvent("service_start")
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            }
            registerReceiver(screenReceiver, f)
            startScan()
            handler.postDelayed(tick, TICK_MS)
            handler.post(weatherTick)
        }
        return START_STICKY
    }

    private fun startScan() {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            db.logError("bluetooth_off")
            return
        }
        scanner = adapter.bluetoothLeScanner
        val filter = ScanFilter.Builder()
            .setManufacturerData(RuuviParser.MANUFACTURER_ID, byteArrayOf(5), byteArrayOf(0xFF.toByte()))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(if (lowPower) ScanSettings.SCAN_MODE_LOW_POWER else ScanSettings.SCAN_MODE_BALANCED)
            .build()
        try {
            scanner?.startScan(listOf(filter), settings, callback)
        } catch (e: Exception) {
            db.logError("scan_start_error", e.javaClass.simpleName)
        }
    }

    private fun stopScan() {
        try {
            scanner?.stopScan(callback)
        } catch (e: Exception) {
            // Bluetooth may have been switched off
        }
    }

    private fun restartScan() {
        stopScan()
        startScan()
    }

    private val lastRejectLog = HashMap<String, Long>()

    private fun handle(result: ScanResult) {
        try {
            handleUnsafe(result)
        } catch (e: Exception) {
            db.logError("käsittely", e.javaClass.simpleName + ": " + e.message)
        }
    }

    private fun handleUnsafe(result: ScanResult) {
        val bytes = result.scanRecord?.getManufacturerSpecificData(RuuviParser.MANUFACTURER_ID) ?: return
        val r = RuuviParser.parseV5(bytes) ?: return
        val mac = result.device.address
        if (mac in Live.hidden) return
        val now = System.currentTimeMillis()
        val reason = Plausible.check(r)
        if (reason != null) {
            rejected++
            val last = lastRejectLog[mac] ?: 0L
            if (now - last > 10 * 60 * 1000L) {
                lastRejectLog[mac] = now
                db.logError("hylätty_arvo", "$mac $reason (hylättyjä yht. $rejected)")
            }
            return
        }
        Live.latest[mac] = Seen(now, r, result.rssi)
        Live.devices[mac] = result.device
        resultsSinceTick++
        val minute = now / 60000
        if (lastStoredMinute[mac] != minute) {
            lastStoredMinute[mac] = minute
            val role = when (mac) {
                Prefs.outdoor(this) -> Db.ROLE_OUT
                Prefs.indoor(this) -> Db.ROLE_IN
                else -> null
            }
            db.insertReading(minute * 60000, mac, r, result.rssi, role)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopScan()
        if (running) {
            try { unregisterReceiver(screenReceiver) } catch (e: Exception) { }
            db.logEvent("service_destroy")
        }
        running = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
