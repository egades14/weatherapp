package fi.lounassaa.app

import android.content.Context

/**
 * A problem with the device or its data, shown before weather warnings in the main view. [battery]: the
 * tablet's own battery is low, shown with a soft red triangle (build 136).
 */
data class Notice(val text: String, val detail: String, val battery: Boolean = false)

/**
 * Device health: sensors that have gone quiet or run low on battery, the Bluetooth tracking being off,
 * and data that has stopped updating. Shown in the warning row of the main view, before weather warnings.
 */
object Health {
    /** A sensor that has not been heard for this long is reported. */
    const val SENSOR_STALE_MS = 15 * 60_000L
    const val FORECAST_STALE_MS = 6 * 3600_000L
    const val WARNINGS_STALE_MS = 3 * 3600_000L
    const val LUNCH_STALE_MS = 3 * 24 * 3600_000L
    /** The tablet's battery at or below this (%) while not charging is reported. */
    const val DEVICE_BATTERY_LOW = 20

    /** Data that has never been fetched is reported only after the app has run this long. */
    private const val GRACE_MS = 30 * 60_000L

    val processStart = System.currentTimeMillis()

    /**
     * RuuviTag battery (CR2477) low, as in Ruuvi's own app: the voltage limit depends on the temperature,
     * since a cold battery shows a lower voltage.
     */
    /** The tablet's battery is low: at most 20 % and not charging (on the charger it fills up by itself). */
    fun deviceBatteryLow(percent: Int, charging: Boolean): Boolean =
        percent in 0..DEVICE_BATTERY_LOW && !charging

    /** The tablet's battery (%) and whether it is charging; null if Android does not say. */
    private fun deviceBattery(c: Context): Pair<Int, Boolean>? = try {
        val bm = c.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (pct in 0..100) pct to bm.isCharging else null
    } catch (e: Exception) {
        null
    }

    fun lowBattery(voltage: Double, tempC: Double): Boolean = when {
        tempC <= -20.0 -> voltage < 2.0
        tempC < 0.0 -> voltage < 2.3
        else -> voltage < 2.5
    }

    /** Last time each sensor was heard: in memory when the service has seen it, otherwise from the database. */
    private fun lastSeen(c: Context): Map<String, Pair<Long, RuuviReading?>> {
        val out = HashMap<String, Pair<Long, RuuviReading?>>()
        try {
            for (s in Db.get(c).latestPerTag()) out[s.mac] = s.ts to null
        } catch (_: Exception) {
        }
        for ((mac, seen) in Live.latest) {
            val prev = out[mac]
            if (prev == null || seen.ts >= prev.first) out[mac] = seen.ts to seen.r
        }
        return out
    }

    fun notices(c: Context, now: Long = System.currentTimeMillis()): List<Notice> {
        val out = ArrayList<Notice>()
        // The tablet's own battery first: when it runs out, everything else stops too
        deviceBattery(c)?.let { (pct, charging) ->
            if (deviceBatteryLow(pct, charging)) {
                out += Notice("Akku $pct %", "Sääaseman akku on vähissä. Kytke sääasema laturiin, niin mittaukset jatkuvat.", battery = true)
            }
        }
        val running = ScanService.running
        if (!running) {
            out += Notice(
                "Bluetooth-seuranta ei ole päällä",
                "Lämpötiloja ei mitata. Käynnistä seuranta Asetuksista (Käyttöönotto)."
            )
        }
        val seen = lastSeen(c)
        for ((mac, name) in listOf(Prefs.outdoor(c) to "Ulkoanturi", Prefs.indoor(c) to "Sisäanturi")) {
            if (mac == null) {
                out += Notice("${name}a ei ole valittu", "Valitse anturi Asetuksista (Anturit).")
                continue
            }
            val s = seen[mac]
            val age = if (s == null) Long.MAX_VALUE else now - s.first
            if (running && age > SENSOR_STALE_MS && now - processStart > SENSOR_STALE_MS) {
                out += Notice(
                    "$name ei vastaa",
                    (if (s == null) "Anturista ei ole lukemia." else "Viimeisin lukema ${Fmt.age(age)}.") +
                        " Tarkista, että anturi on kantaman päässä ja että sen paristo toimii."
                )
            }
            val r = s?.second
            if (r != null && lowBattery(r.voltage, r.tempC)) {
                out += Notice(
                    "${name}n paristo on vähissä",
                    "Jännite ${Fmt.volt(r.voltage)}. Vaihda anturiin uusi CR2477-paristo."
                )
            }
        }
        val up = now - processStart > GRACE_MS
        val fc = try { Db.get(c).latestForecastFetch(Prefs.lat(c), Prefs.lon(c)) } catch (_: Exception) { 0L }
        if (!Prefs.hasPlace(c)) {
            out += Notice("Paikkaa ei ole valittu", "Valitse ennusteen paikka Asetuksista.")
        } else if (fc > 0L && now - fc > FORECAST_STALE_MS) {
            out += Notice("Ennuste ei päivity", "Ennuste on haettu ${Fmt.age(now - fc)}. Tarkista verkkoyhteys.")
        } else if (fc == 0L && up) {
            out += Notice("Ennustetta ei ole saatu", "Tarkista verkkoyhteys.")
        }
        val wl = Warnings.lastOk
        if ((wl > 0L && now - wl > WARNINGS_STALE_MS) || (wl == 0L && up)) {
            out += Notice(
                "Säävaroitukset eivät päivity",
                (if (wl > 0L) "Varoitukset on haettu ${Fmt.age(now - wl)}." else "Varoituksia ei ole saatu.") +
                    " Tarkista verkkoyhteys."
            )
        }
        val ll = Lunch.lastConfigOk(c)
        if (Lunch.ENABLED && ll > 0L && now - ll > LUNCH_STALE_MS) {
            out += Notice("Lounastiedot eivät päivity", "Ravintolatiedot on haettu ${Fmt.age(now - ll)}.")
        }
        return out
    }
}
