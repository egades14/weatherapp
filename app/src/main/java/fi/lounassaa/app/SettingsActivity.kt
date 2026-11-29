package fi.lounassaa.app

import android.Manifest
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/** User settings: setup and permissions, place, sensors, night period, name days. */
class SettingsActivity : PanelActivity() {
    private companion object {
        const val PICK_NAMEDAYS = 7
    }

    private lateinit var setupView: TextView
    private lateinit var placeView: TextView
    private lateinit var placeResults: LinearLayout
    private lateinit var tagsBox: LinearLayout
    private lateinit var nightStartBtn: Button
    private lateinit var nightEndBtn: Button
    private lateinit var namedayView: TextView
    private lateinit var highlightBox: LinearLayout
    private var tagSignature = ""
    private var highlightSignature = ""
    private lateinit var restaurantBox: LinearLayout
    private var restaurantSignature = ""

    private val admin by lazy { ComponentName(this, AdminReceiver::class.java) }
    private val dpm by lazy { getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager }

    override fun build(col: LinearLayout) {
        tagSignature = ""
        highlightSignature = ""
        restaurantSignature = ""
        col.addView(title("Asetukset"))

        // Setup
        col.addView(title("Käyttöönotto"))
        setupView = text(16f)
        col.addView(setupView)
        col.addView(row(
            button("Bluetooth-luvat") { requestPerms() },
            button("Akun poikkeus") { batteryExemption() },
            button("Käynnistä seuranta") { startTracking() },
        ))
        col.addView(row(
            button("Näytön sammutus yöksi") { enableAdmin() },
            button("Näyttö lukitusnäytön päällä") { overlayPermission() },
            button("Näytönsäästäjä") { openDreamSettings() },
        ))
        col.addView(row(
            button("Salli automaattiset päivitykset") {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            },
        ))

        // Place
        col.addView(title("Paikka"))
        placeView = text(16f)
        col.addView(placeView)
        val query = EditText(this).apply {
            hint = "Hae paikkaa, esim. Levi tai Kittilä"
            ui.text(this, 17f)
            isSingleLine = true
        }
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        searchRow.addView(query, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
        searchRow.addView(button("Hae") { searchPlace(query.text.toString()) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(searchRow)
        placeResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(placeResults)

        // Sensors
        col.addView(title("Anturit"))
        tagsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tagsBox)

        // Restaurants
        col.addView(title("Lounasravintolat"))
        col.addView(text(15f, "Valitse näytettävät ravintolat ja niiden järjestys. Järjestystä voi muuttaa myös päivänäkymässä painamalla ravintolaa pitkään ja vetämällä."))
        restaurantBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(restaurantBox)

        // Night
        col.addView(title("Yöjakso"))
        col.addView(text(15f, "Näyttö sammuu yön alkaessa, jos näytönsäästäjä tai päivänäkymä on päällä, ja herää aamulla päivänäkymään."))
        nightStartBtn = button("") { pickTime(true) }
        nightEndBtn = button("") { pickTime(false) }
        col.addView(row(nightStartBtn, nightEndBtn))

        // Name days
        col.addView(title("Nimipäivät"))
        namedayView = text(16f)
        col.addView(namedayView)
        col.addView(row(button("Tuo nimipäiväkalenteri tiedostosta") { pickNamedays() }))
        col.addView(text(15f, "Korostettavat nimet näytetään lihavoituna ja emojien välissä. Ne tallentuvat vain tähän tablettiin."))
        highlightBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(highlightBox)
        val nameIn = EditText(this).apply { hint = "Nimi"; ui.text(this, 17f); isSingleLine = true }
        val emojiIn = EditText(this).apply { setText("🌸"); ui.text(this, 17f); isSingleLine = true }
        val addRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addRow.addView(nameIn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
        addRow.addView(emojiIn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addRow.addView(button("Lisää") {
            val n = nameIn.text.toString().trim()
            if (n.isEmpty()) return@button
            val e = emojiIn.text.toString().trim().ifEmpty { "🌸" }
            val list = Namedays.highlights(this).filter { !it.name.equals(n, true) } + Namedays.Highlight(n, e)
            Namedays.setHighlights(this, list)
            nameIn.setText("")
            highlightSignature = ""
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(addRow)

        col.addView(title(" "))
        col.addView(row(button("Takaisin päivänäkymään") { finish() }))
    }

    // ---------- setup ----------

    private fun requestPerms() {
        val perms = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            perms += Manifest.permission.BLUETOOTH_SCAN
            perms += Manifest.permission.BLUETOOTH_CONNECT
        } else {
            perms += Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(perms.toTypedArray(), 1)
    }

    private fun batteryExemption() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun startTracking() {
        if (!ScanService.hasPermissions(this)) {
            toast("Myönnä ensin Bluetooth-luvat")
            return
        }
        Prefs.setAutostart(this, true)
        ScanService.start(this)
    }

    private fun enableAdmin() {
        if (dpm.isAdminActive(admin)) {
            toast("Jo käytössä")
            return
        }
        startActivity(
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Tarvitaan näytön sammuttamiseen yöksi.")
        )
    }

    private fun overlayPermission() {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    private fun openDreamSettings() {
        try {
            startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        }
    }

    // ---------- place ----------

    private fun searchPlace(q: String) {
        if (q.isBlank()) return
        placeResults.removeAllViews()
        placeResults.addView(text(15f, "Haetaan…"))
        Places.search(this, q) { res ->
            runOnUiThread {
                placeResults.removeAllViews()
                if (res.error != null || res.places.isEmpty()) {
                    placeResults.addView(text(15f, res.error ?: "Ei osumia"))
                    return@runOnUiThread
                }
                for (p in res.places) {
                    placeResults.addView(button("${p.name} · ${p.detail} · ${Places.coordText(p)}") {
                        Prefs.setPlace(this, p)
                        Db.get(this).logEvent("paikka_vaihdettu", "${p.name} ${Places.coordText(p)}")
                        Weather.placeChanged(this)
                        placeResults.removeAllViews()
                        toast("Paikaksi asetettu ${p.name}")
                    })
                }
                if (res.fromOsm) placeResults.addView(text(13f, "Hakutulokset: © OpenStreetMapin tekijät"))
            }
        }
    }

    // ---------- night ----------

    private fun pickTime(start: Boolean) {
        val cur = if (start) Prefs.nightStart(this) else Prefs.nightEnd(this)
        TimePickerDialog(this, { _, h, m ->
            if (start) Prefs.setNightStart(this, h * 60 + m) else Prefs.setNightEnd(this, h * 60 + m)
            Db.get(this).logEvent("yöjakso_muutettu", "${Night.hhmm(Prefs.nightStart(this))}–${Night.hhmm(Prefs.nightEnd(this))}")
            Night.scheduleAll(this)
        }, cur / 60, cur % 60, true).show()
    }

    // ---------- name days ----------

    @Suppress("DEPRECATION")
    private fun pickNamedays() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
            PICK_NAMEDAYS
        )
    }

    @Deprecated("Activity result API is not used in this dependency-free app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_NAMEDAYS || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val db = Db.get(this)
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            if (Namedays.isZip(bytes)) {
                info("Tiedosto näyttää Excel-tiedostolta", "Tallenna se Excelissä CSV-muodossa (puolipistein erotettu) ja tuo uudelleen.")
                return
            }
            val text = Namedays.decode(bytes)
            val map = Namedays.parse(text)
            if (map.isEmpty()) {
                val sample = text.lines().filter { it.isNotBlank() }.take(3).joinToString("\n")
                db.logError("nimipäivien_tuonti", "ei tunnistettuja rivejä")
                info("Nimipäiviä ei tunnistettu", "Tiedoston alku:\n\n$sample\n\nLähetä tämä kehittäjälle, niin muoto lisätään.")
                return
            }
            db.replaceNamedays(map)
            val names = map.values.sumOf { it.size }
            db.logEvent("nimipäivät_tuotu", "${map.size} päivää, $names nimeä")
            val today = Namedays.todayKey()
            info(
                "Nimipäiväkalenteri tuotu",
                "${map.size} päivää, $names nimeä.\n\nTänään: ${map[today]?.joinToString(", ") ?: "ei nimiä"}" +
                    if (map.size < 300) "\n\nHuom: vähemmän kuin 300 päivää. Tarkista, että tiedosto on kokonainen." else ""
            )
        } catch (e: Exception) {
            db.logError("nimipäivien_tuonti", e.javaClass.simpleName + ": " + e.message)
            info("Tuonti epäonnistui", e.message ?: e.javaClass.simpleName)
        }
    }

    private fun info(t: String, msg: String) {
        AlertDialog.Builder(this).setTitle(t).setMessage(msg).setPositiveButton("OK", null).show()
    }

    // ---------- refresh ----------

    override fun refresh() {
        val ok = { b: Boolean -> if (b) "kunnossa" else "PUUTTUU" }
        setupView.text = buildString {
            append("Bluetooth-luvat: ${ok(ScanService.hasPermissions(this@SettingsActivity))}\n")
            append("Seuranta: ${if (ScanService.running) "käynnissä" else "PYSÄYTETTY"}\n")
            append("Näytön sammutus yöksi: ${ok(dpm.isAdminActive(admin))}\n")
            append("Näyttö lukitusnäytön päällä: ${ok(Night.canShowOverLock(this@SettingsActivity))}\n")
            append("Automaattiset päivitykset: ${ok(Updater.canInstall(this@SettingsActivity))}")
        }
        placeView.text = "Ennusteen ja aurinkoaikojen paikka: ${Prefs.placeName(this)} (" +
            String.format(Locale("fi", "FI"), "%.4f° N, %.4f° E", Prefs.lat(this), Prefs.lon(this)) + ")"
        nightStartBtn.text = "Yö alkaa ${Night.hhmm(Prefs.nightStart(this))}"
        nightEndBtn.text = "Herätys ${Night.hhmm(Prefs.nightEnd(this))}"

        val db = Db.get(this)
        val (days, names) = db.namedayCounts()
        namedayView.text = if (days == 0L) "Nimipäiväkalenteria ei ole tuotu."
        else "Kalenterissa $days päivää, $names nimeä. Tänään: " +
            db.namedays(Namedays.todayKey()).joinToString(", ").ifEmpty { "ei nimiä" }

        refreshHighlights()
        refreshTags()
        refreshRestaurants()
    }

    private fun refreshRestaurants() {
        val db = Db.get(this)
        val byId = Lunch.restaurants(this).associateBy { it.id }
        val order = db.restaurantOrder().filter { it.id in byId }
        val sig = order.joinToString("|") { "${it.id}${it.hidden}${it.isNew}" }
        if (sig == restaurantSignature) return
        restaurantSignature = sig
        restaurantBox.removeAllViews()
        val today = java.time.LocalDate.now()
        order.forEachIndexed { i, o ->
            val r = byId.getValue(o.id)
            val flags = listOfNotNull(
                if (o.isNew) "UUSI" else null,
                if (r.unverified) "tiedot tarkistamatta" else null,
                r.note.ifBlank { null },
                if (Lunch.hoursOn(r, today) == null) "ei lounasta tänään" else null,
            ).joinToString(" · ")
            val label = text(16f, "${if (o.hidden) "☐" else "☑"}  ${r.name} (${r.village})" + if (flags.isNotEmpty()) "\n     $flags" else "")
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 4f))
            line.addView(button(if (o.hidden) "Näytä" else "Piilota") {
                db.setRestaurantHidden(o.id, !o.hidden)
                Lunch.version++
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
            line.addView(button("↑") { move(order.map { it.id }, i, -1) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.6f))
            line.addView(button("↓") { move(order.map { it.id }, i, 1) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.6f))
            restaurantBox.addView(line)
        }
    }

    private fun move(ids: List<String>, i: Int, d: Int) {
        val j = i + d
        if (j !in ids.indices) return
        val m = ids.toMutableList()
        m[i] = ids[j]
        m[j] = ids[i]
        Db.get(this).setRestaurantOrder(m)
        Lunch.version++
    }

    private fun refreshHighlights() {
        val list = Namedays.highlights(this)
        val sig = list.joinToString("|") { it.name + it.emoji }
        if (sig == highlightSignature) return
        highlightSignature = sig
        highlightBox.removeAllViews()
        if (list.isEmpty()) highlightBox.addView(text(15f, "Ei korostettavia nimiä."))
        for (h in list) {
            highlightBox.addView(row(
                text(17f, "${h.emoji} ${h.name} ${h.emoji}"),
                button("Poista") {
                    Namedays.setHighlights(this, Namedays.highlights(this).filter { it != h })
                    highlightSignature = ""
                },
            ))
        }
    }

    private fun refreshTags() {
        val db = Db.get(this)
        val now = System.currentTimeMillis()
        val stored = db.latestPerTag().associateBy { it.mac }
        val macs = (Live.latest.keys + stored.keys).toSortedSet().toList()
        val signature = macs.joinToString(",") + "|" + Prefs.outdoor(this) + "|" + Prefs.indoor(this)
        if (signature != tagSignature) {
            tagSignature = signature
            tagsBox.removeAllViews()
            if (macs.isEmpty()) tagsBox.addView(text(16f, "Ei vielä antureita. Käynnistä seuranta."))
            for (mac in macs) {
                val label = text(17f).apply { tag = mac }
                val line = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
                    addView(button("Ulko") { Prefs.setOutdoor(this@SettingsActivity, mac); tagSignature = "" },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(button("Sisä") { Prefs.setIndoor(this@SettingsActivity, mac); tagSignature = "" },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
                tagsBox.addView(line)
            }
        }
        for (i in 0 until tagsBox.childCount) {
            val line = tagsBox.getChildAt(i) as? LinearLayout ?: continue
            val label = line.getChildAt(0) as? TextView ?: continue
            val mac = label.tag as? String ?: continue
            val role = when (mac) {
                Prefs.outdoor(this) -> "[ULKO] "
                Prefs.indoor(this) -> "[SISÄ] "
                else -> ""
            }
            val live = Live.latest[mac]
            label.text = if (live != null) {
                "$role$mac  ${Fmt.temp(live.r.tempC)}  ${Fmt.hum(live.r.humidity)}  ${Fmt.volt(live.r.voltage)}  " +
                    "${live.rssi} dBm  ${Fmt.age(now - live.ts)}"
            } else {
                val s = stored[mac]
                "$role$mac  (ei kuulu nyt)" + if (s != null) "  viimeksi ${Fmt.age(now - s.ts)}" else ""
            }
        }
    }
}
