package fi.lounassaa.app

import android.Manifest
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.content.pm.PackageManager
import android.os.PowerManager
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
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
    private lateinit var namedayView: TextView
    private var tagSignature = ""
    private lateinit var restaurantBox: LinearLayout
    private var restaurantSignature = ""

    private val admin by lazy { ComponentName(this, AdminReceiver::class.java) }
    private val dpm by lazy { getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager }

    private lateinit var permCheck: CheckBox
    private lateinit var trackCheck: CheckBox
    private lateinit var dreamCheck: CheckBox
    private lateinit var nightCheck: CheckBox
    private lateinit var nightTimes: TextView
    private lateinit var nightStartLink: TextView
    private lateinit var nightEndLink: TextView

    /** Permission walk-through in progress: each step is asked once per walk. */
    private var permFlow = false
    private val permAsked = HashSet<String>()

    override fun build(col: LinearLayout) {
        tagSignature = ""
        restaurantSignature = ""
        col.addView(header("Asetukset"))

        // Setup: one checkbox-style line each
        val setup = section(col, "Käyttöönotto")
        setupView = text(16f)
        setup.addView(setupView)
        permCheck = checkRow(setup, "Myönnä luvat (Bluetooth, ilmoitukset, akku, näytön sammutus, lukitusnäyttö)") { startPermissions() }
        trackCheck = checkRow(setup, "Käynnistä Bluetooth-seuranta") { toggleTracking() }
        dreamCheck = checkRow(setup, "Aseta näytönsäästäjä") { openDreamSettings() }

        // Place
        val place = section(col, "Paikka")
        placeView = text(16f)
        place.addView(placeView)
        val query = EditText(this).apply {
            hint = "Hae paikkaa, esim. Levi tai Kittilä"
            ui.text(this, 17f)
            isSingleLine = true
        }
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        searchRow.addView(query, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchRow.addView(button("Hae", Look.PRIMARY) { searchPlace(query.text.toString()) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.px(12f) })
        place.addView(searchRow)
        placeResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        place.addView(placeResults)

        // Sensors
        val sensors = section(col, "Anturit")
        tagsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sensors.addView(tagsBox)
        sensors.addView(subhead("Puuttuvat mittaukset"))
        memoryView = note("")
        sensors.addView(memoryView)
        sensors.addView(actions(button("Paikkaa aukot nyt") {
            toast("Haetaan anturien muistista…")
            TagSync.runNow(this) { line -> runOnUiThread { toast(line) } }
        }))

        // Restaurants (lunch list switched off from build 129, Lunch.ENABLED)
        restaurantBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (Lunch.ENABLED) {
            val lunch = section(col, "Lounasravintolat")
            lunch.addView(note("Valitse lounaslistalla näytettävät ravintolat. Järjestystä voi muuttaa päänäkymässä painamalla ravintolaa pitkään ja vetämällä."))
            lunch.addView(restaurantBox)
        }

        // Night mode
        val night = section(col, "Yötila")
        night.addView(note("Näyttö sammuu yön alkaessa, jos näytönsäästäjä tai päänäkymä on päällä, ja herää aamulla päänäkymään."))
        nightCheck = checkRow(night, "Yötila on käytössä") {
            val on = !Prefs.nightEnabled(this)
            Prefs.setNightEnabled(this, on)
            Db.get(this).logEvent("yötila", if (on) "päällä" else "pois")
            Night.scheduleAll(this)
            refresh()
        }
        nightTimes = text(17f).apply { setPadding(0, ui.px(8f), 0, ui.px(4f)) }
        night.addView(nightTimes)
        nightStartLink = linkRow(night, "Vaihda yön alkamisaika") { askTime(true) }
        nightEndLink = linkRow(night, "Vaihda yön loppumisaika") { askTime(false) }

        // Calendar
        val calendar = section(col, "Kalenteri")
        namedayView = text(16f)
        calendar.addView(namedayView)
        calendar.addView(actions(
            button("Tuo nimipäiväkalenteri tiedostosta") { pickNamedays() },
            button("Kalenteriasetukset") { calendarSettings() },
        ))

        // Backup to Google Drive
        val backup = section(col, "Varmuuskopio")
        backupView = text(16f)
        backup.addView(backupView)
        backup.addView(actions(
            button("Varmuuskopioi nyt", Look.PRIMARY) { Backup.run(this) { msg -> runOnUiThread { toast(msg) } } },
            button("Varmuuskopion asetukset") { backupSettings() },
        ))

        // The tablet's weather on the web page (WebShare)
        val web = section(col, "Nettisivu")
        webView = text(16f)
        web.addView(webView)
        webLink = text(16f).apply {
            setTextColor(android.graphics.Color.parseColor("#8ab4f8"))
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            setPadding(0, ui.px(6f), 0, ui.px(6f))
            setOnClickListener { openWebPage() }
        }
        web.addView(webLink)
        webToggle = button("Lopeta jako") {
            val on = !Prefs.webShare(this)
            WebShare.setEnabled(this, on)
            toast(if (on) "Jako nettisivulle on päällä" else "Jako lopetettu: sivu ei enää näytä sääaseman tietoja")
            refresh()
        }
        web.addView(actions(
            webToggle,
            button("Poista tiedot nettisivulta", Look.DANGER) { confirmWebDelete() },
        ))

        // Feedback to the developer through the backup's web app (Feedback)
        val feedback = section(col, "Palaute")
        feedback.addView(note("Kirjoita toive, kysymys tai vikailmoitus. Se menee kehittäjälle aikatiedon kanssa varmuuskopion verkkosovelluksen kautta."))
        feedback.addView(actions(button("Kirjoita palautetta", Look.PRIMARY) { writeFeedback() }))

        // Updates
        val updates = section(col, "Päivitykset")
        updateView = text(16f)
        updates.addView(updateView)
        allowInstallButton = button("Salli päivitysten asennus") {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                toast("Asetusta ei voitu avata")
            }
        }
        updates.addView(actions(
            button("Tarkista päivitys nyt", Look.PRIMARY) {
                Updater.check(this) { msg ->
                    runOnUiThread {
                        toast(msg)
                        if (Updater.available > Updater.installedBuild(this)) Updater.update(this)
                    }
                }
            },
            allowInstallButton,
        ))

        val sources = section(col, "Lähteet")
        sources.addView(note(
            "Sääennuste ja tutkaennuste: MET Norway\n" +
                "Säävaroitukset, sadehavainnot ja revontulihavainnot (magnetometrit): Ilmatieteen laitos, avoin data, CC BY 4.0\n" +
                "Revontuliennuste (Kp-ennuste): NOAA Space Weather Prediction Center"))
        col.addView(android.view.View(this), LinearLayout.LayoutParams(1, ui.px(24f)))
    }

    /** Explanatory text in a card: smaller and grey. */
    private fun writeFeedback() {
        val box = android.widget.EditText(this).apply {
            minLines = 5
            maxLines = 12
            gravity = Gravity.TOP or Gravity.START
            hint = "Palaute"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(android.text.InputFilter.LengthFilter(Feedback.MAX_CHARS))
        }
        val wrap = android.widget.FrameLayout(this).apply {
            setPadding(ui.px(20f), ui.px(8f), ui.px(20f), 0)
            addView(box)
        }
        AlertDialog.Builder(this)
            .setTitle("Palaute")
            .setView(wrap)
            .setPositiveButton("Lähetä") { _, _ ->
                Feedback.send(this, box.text.toString()) { msg -> runOnUiThread { toast(msg) } }
            }
            .setNegativeButton("Peruuta", null)
            .show()
    }

    private fun note(t: String) = text(15f, t).apply {
        setTextColor(MUTED)
        setPadding(0, 0, 0, ui.px(6f))
    }

    private lateinit var backupView: TextView

    private lateinit var webView: TextView

    private lateinit var webLink: TextView

    private lateinit var webToggle: Button
    private lateinit var updateView: TextView
    private lateinit var memoryView: TextView
    private lateinit var allowInstallButton: Button

    /** Web app address, shared secret and the device's folder name; stored on this tablet only. */
    private fun backupSettings() {
        val pad = ui.px(20f)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, ui.px(8f), pad, 0)
        }
        fun field(label: String, value: String, secret: Boolean = false): EditText {
            box.addView(text(14f, label).apply { setPadding(0, ui.px(8f), 0, 0) })
            return EditText(this).apply {
                setText(value)
                ui.text(this, 16f)
                isSingleLine = true
                if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                box.addView(this)
            }
        }
        val url = field("Verkkosovelluksen osoite (https://script.google.com/…/exec)", Prefs.backupUrl(this))
        val key = field("Salainen avain", Prefs.backupKey(this), secret = true)
        val dev = field("Laitteen kansio", Prefs.backupDevice(this))
        AlertDialog.Builder(this)
            .setTitle("Varmuuskopion asetukset")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("Tallenna") { _, _ ->
                Prefs.setBackup(this, url.text.toString().trim(), key.text.toString().trim(),
                    dev.text.toString().trim().ifEmpty { "sääasema" })
                Db.get(this).logEvent("varmuuskopio_asetettu", Prefs.backupDevice(this))
                refresh()
            }
            .setNegativeButton("Peruuta", null)
            .show()
    }

    // ---------- row helpers ----------

    /** A full-width line with a checkbox; a tap anywhere on it runs [onClick]. The box shows the state. */
    private fun checkRow(col: LinearLayout, label: String, onClick: () -> Unit): CheckBox {
        val box = checkBox()
        val labelView = text(17f, label).apply { setPadding(ui.px(8f), ui.px(6f), 0, ui.px(6f)) }
        box.tag = labelView
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.px(52f)
            isClickable = true
            background = ripple()
            setOnClickListener { onClick() }
            addView(box)
            addView(labelView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        col.addView(line)
        return box
    }

    /** Checkbox that the row controls; green when ticked, so the tick is easy to see. */
    private fun checkBox() = CheckBox(this).apply {
        isClickable = false
        isFocusable = false
        buttonTintList = android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(android.graphics.Color.parseColor("#4cc76a"), android.graphics.Color.parseColor("#93a0ab"))
        )
    }

    /** A tappable line that leads somewhere, marked with ›. */
    private fun linkRow(col: LinearLayout, label: String, onClick: () -> Unit): TextView {
        val t = text(17f, "$label  ›").apply {
            setTextColor(android.graphics.Color.parseColor("#4aa3ff"))
            minHeight = ui.px(48f)
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            background = ripple()
            setOnClickListener { onClick() }
        }
        col.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return t
    }

    private fun ripple(): android.graphics.drawable.Drawable? {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        return if (tv.resourceId != 0) getDrawable(tv.resourceId) else null
    }

    // ---------- setup ----------

    private fun runtimePermsMissing(): Array<String> {
        val perms = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            perms += Manifest.permission.BLUETOOTH_SCAN
            perms += Manifest.permission.BLUETOOTH_CONNECT
        } else {
            perms += Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        return perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()
    }

    private fun batteryExempt(): Boolean =
        (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    private fun allPermissions(): Boolean =
        runtimePermsMissing().isEmpty() && batteryExempt() && dpm.isAdminActive(admin) && Night.canShowOverLock(this)

    /** Walks through the missing permissions one after another, each asked once. */
    private fun startPermissions() {
        permFlow = true
        permAsked.clear()
        nextPermission()
    }

    private fun nextPermission() {
        if (!permFlow) return
        val missing = runtimePermsMissing()
        when {
            missing.isNotEmpty() && permAsked.add("runtime") -> requestPermissions(missing, 1)
            !batteryExempt() && permAsked.add("battery") -> batteryExemption()
            !dpm.isAdminActive(admin) && permAsked.add("admin") -> enableAdmin()
            !Night.canShowOverLock(this) && permAsked.add("overlay") -> overlayPermission()
            else -> {
                permFlow = false
                toast(if (allPermissions()) "Kaikki luvat kunnossa" else "Osa luvista puuttuu vielä")
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        handler.postDelayed({ nextPermission() }, 300)
    }

    override fun onResume() {
        super.onResume()
        if (permFlow) handler.postDelayed({ nextPermission() }, 500)
    }

    private fun batteryExemption() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun toggleTracking() {
        if (ScanService.running) {
            Prefs.setAutostart(this, false)
            ScanService.stop(this)
            Db.get(this).logEvent("seuranta", "pysäytetty asetuksista")
            return
        }
        if (!ScanService.hasPermissions(this)) {
            toast("Myönnä ensin luvat")
            return
        }
        Prefs.setAutostart(this, true)
        ScanService.start(this)
    }

    private fun enableAdmin() {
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

    /** Whether this app's screensaver is the selected one; false when the setting cannot be read. */
    private fun dreamSelected(): Boolean = try {
        val v = Settings.Secure.getString(contentResolver, "screensaver_components") ?: ""
        v.contains(packageName)
    } catch (e: Exception) {
        false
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
                    }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ui.px(8f) })
                }
                if (res.fromOsm) placeResults.addView(text(13f, "Hakutulokset: © OpenStreetMapin tekijät"))
            }
        }
    }

    // ---------- night ----------

    /** Night start or end, typed as numbers (e.g. 23.00, 2300 or 6.30). */
    private fun askTime(start: Boolean) {
        val cur = if (start) Prefs.nightStart(this) else Prefs.nightEnd(this)
        val input = EditText(this).apply {
            setText(Night.hhmm(cur))
            ui.text(this, 22f)
            inputType = android.text.InputType.TYPE_CLASS_DATETIME or android.text.InputType.TYPE_DATETIME_VARIATION_TIME
            isSingleLine = true
            selectAll()
        }
        val box = LinearLayout(this).apply {
            setPadding(ui.px(24f), ui.px(8f), ui.px(24f), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (start) "Yö alkaa kello" else "Yö päättyy kello")
            .setView(box)
            .setPositiveButton("OK", null)
            .setNegativeButton("Peruuta", null)
            .create()
        dialog.setOnShowListener {
            input.requestFocus()
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val m = parseTime(input.text.toString())
                if (m == null) {
                    input.error = "Anna aika muodossa 23.00"
                    return@setOnClickListener
                }
                if (start) Prefs.setNightStart(this, m) else Prefs.setNightEnd(this, m)
                Db.get(this).logEvent("yöjakso_muutettu", "${Night.hhmm(Prefs.nightStart(this))}–${Night.hhmm(Prefs.nightEnd(this))}")
                Night.scheduleAll(this)
                refresh()
                dialog.dismiss()
            }
        }
        dialog.show()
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
            append("Bluetooth-seuranta: ${if (ScanService.running) "käynnissä" else "PYSÄYTETTY"}\n")
            append("Näytön sammutus yöksi: ${ok(dpm.isAdminActive(admin))}\n")
            append("Näyttö lukitusnäytön päällä: ${ok(Night.canShowOverLock(this@SettingsActivity))}")
        }
        permCheck.isChecked = allPermissions()
        trackCheck.isChecked = ScanService.running
        dreamCheck.isChecked = dreamSelected()
        placeView.text = if (Prefs.hasPlace(this)) "Ennusteen ja aurinkoaikojen paikka: ${Prefs.placeName(this)} (" +
            String.format(Locale("fi", "FI"), "%.4f° N, %.4f° E", Prefs.lat(this), Prefs.lon(this)) + ")"
        else "Ennusteen ja aurinkoaikojen paikkaa ei ole valittu. Hae paikka alta."

        val nightOn = Prefs.nightEnabled(this)
        nightCheck.isChecked = nightOn
        (nightCheck.tag as? TextView)?.text = if (nightOn) "Yötila on käytössä" else "Yötila ei ole käytössä"
        val times = "${Night.hhmm(Prefs.nightStart(this))} – ${Night.hhmm(Prefs.nightEnd(this))}"
        nightTimes.text = android.text.SpannableString("Yö on kello $times").apply {
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), length - times.length, length, 0)
        }
        nightTimes.alpha = if (nightOn) 1f else 0.5f
        nightStartLink.alpha = if (nightOn) 1f else 0.5f
        nightEndLink.alpha = if (nightOn) 1f else 0.5f

        val db = Db.get(this)
        val (days, names) = db.namedayCounts()
        namedayView.text = if (days == 0L) "Nimipäiväkalenteria ei ole tuotu."
        else "Kalenterissa $days päivää, $names nimeä. Tänään: " +
            db.namedays(Namedays.todayKey()).joinToString(", ").ifEmpty { "ei nimiä" }

        updateView.text = buildString {
            append("Asennettu: build ${Updater.installedBuild(this@SettingsActivity)}")
            if (Updater.available > 0) append(" · build ${Updater.available} saatavilla")
            append("\n" + Updater.silentStatus(this@SettingsActivity).replaceFirstChar { it.uppercase() })
            Prefs.updateResult(this@SettingsActivity).let { if (it.isNotEmpty()) append("\nViimeisin: $it") }
        }
        allowInstallButton.visibility = if (android.os.Build.VERSION.SDK_INT >= 31 && !Updater.canInstallSilently(this)) View.VISIBLE else View.GONE
        memoryView.text = TagSync.status(this).ifEmpty { "Antureita ei ole valittu." }

        refreshWeb()
        backupView.text = if (!Backup.configured(this)) "Varmuuskopiointia ei ole asetettu."
        else buildString {
            append("Kansio: ${Prefs.backupDevice(this@SettingsActivity)}")
            val at = Prefs.backupResultAt(this@SettingsActivity)
            if (at > 0) append(" · viimeisin ${java.text.SimpleDateFormat("d.M. H.mm", Locale("fi", "FI")).format(java.util.Date(at))}: ${Prefs.backupResult(this@SettingsActivity)}")
            else append(" · ei vielä varmuuskopioitu")
            if (Backup.busy) append(" · käynnissä…")
        }

        refreshTags()
        refreshRestaurants()
    }

    /** One line per restaurant: a tap on the box or the name shows or hides it on the lunch list. */
    /** The web page section: state, the page's link, and the button's text. */
    private fun refreshWeb() {
        val on = Prefs.webShare(this)
        val url = Prefs.webViewUrl(this)
        webView.text = when {
            !Backup.configured(this) -> "Jako käyttää varmuuskopion verkkosovellusta. Anna ensin varmuuskopion asetukset."
            else -> buildString {
                append(if (on) "Ulkolämpötila näkyy nettisivulla: nykyinen lukema, historia ja ennuste. Sisälämpötilaa, paikkaa ja päiväkirjaa ei jaeta."
                else "Jako on pois päältä: sivu ei näytä sääaseman tietoja.")
                val at = Prefs.webShareResultAt(this@SettingsActivity)
                if (at > 0) append("\nViimeisin " + java.text.SimpleDateFormat("d.M. H.mm", Locale("fi", "FI")).format(java.util.Date(at)) +
                    ": " + Prefs.webShareResult(this@SettingsActivity))
                if (on && url.isEmpty()) append("\nLinkki näkyy tässä ensimmäisen lähetyksen jälkeen.")
            }
        }
        webLink.text = if (url.isEmpty()) "" else "Avaa nettisivu: $url"
        webLink.visibility = if (url.isEmpty()) View.GONE else View.VISIBLE
        webToggle.text = if (on) "Lopeta jako" else "Jaa nettisivulle"
        webToggle.isEnabled = Backup.configured(this)
    }

    private fun openWebPage() {
        val url = Prefs.webViewUrl(this)
        if (url.isEmpty()) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (e: Exception) {
            toast("Selainta ei voitu avata")
        }
    }

    private fun confirmWebDelete() {
        if (!Backup.configured(this)) return
        AlertDialog.Builder(this)
            .setTitle("Poistetaanko tiedot nettisivulta?")
            .setMessage("Ulkolukemat, historia ja ennuste poistetaan nettisivulta ja niiden Drive-kansiosta, ja jako lopetetaan. Sääaseman omat tiedot ja varmuuskopiot säilyvät.")
            .setPositiveButton("Poista") { _, _ ->
                toast("Poistetaan…")
                WebShare.delete(this) { _, msg -> runOnUiThread { toast(msg); refresh() } }
            }
            .setNegativeButton("Peruuta", null)
            .show()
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
        for (o in order) {
            val r = byId.getValue(o.id)
            val flags = listOfNotNull(
                if (o.isNew) "UUSI" else null,
                if (r.unverified) "tiedot tarkistamatta" else null,
                r.note.ifBlank { null },
                if (Lunch.hoursOn(r, today) == null) "ei lounasta tänään" else null,
            ).joinToString(" · ")
            val box = checkBox().apply { isChecked = !o.hidden }
            val label = text(17f, "${r.name} (${r.village})").apply {
                if (flags.isNotEmpty()) {
                    val sp = android.text.SpannableStringBuilder(text).append("\n")
                    val st = sp.length
                    sp.append(flags)
                    sp.setSpan(android.text.style.RelativeSizeSpan(0.85f), st, sp.length, 0)
                    sp.setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.parseColor("#93a0ab")), st, sp.length, 0)
                    text = sp
                }
                setPadding(ui.px(8f), ui.px(8f), 0, ui.px(8f))
            }
            restaurantBox.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = ui.px(52f)
                isClickable = true
                background = ripple()
                setOnClickListener {
                    db.setRestaurantHidden(o.id, !o.hidden)
                    Lunch.version++
                    refreshRestaurants()
                }
                addView(box)
                addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
    }

    /** Highlighted names in their own window, with adding below the list. */
    private fun calendarSettings() {
        val pad = ui.px(20f)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, ui.px(8f), pad, 0)
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            list.removeAllViews()
            val hl = Namedays.highlights(this)
            for (h in hl) {
                list.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(18f, "${h.emoji} ${h.name} ${h.emoji}"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(button("Poista", Look.DANGER) {
                        Namedays.setHighlights(this@SettingsActivity, Namedays.highlights(this@SettingsActivity).filter { it != h })
                        fill()
                    })
                })
            }
        }
        content.addView(list)
        val nameIn = EditText(this).apply { hint = "Nimi"; ui.text(this, 17f); isSingleLine = true }
        val emojiIn = EditText(this).apply { setText("🌸"); ui.text(this, 17f); isSingleLine = true }
        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.px(12f), 0, 0)
        }
        addRow.addView(nameIn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
        addRow.addView(emojiIn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addRow.addView(button("Lisää") {
            val n = nameIn.text.toString().trim()
            if (n.isEmpty()) return@button
            val e = emojiIn.text.toString().trim().ifEmpty { "🌸" }
            Namedays.setHighlights(this, Namedays.highlights(this).filter { !it.name.equals(n, true) } + Namedays.Highlight(n, e))
            nameIn.setText("")
            fill()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(addRow)
        fill()
        AlertDialog.Builder(this)
            .setTitle("Kalenteriasetukset")
            .setView(android.widget.ScrollView(this).apply { addView(content) })
            .setPositiveButton("Valmis", null)
            .show()
    }

    private fun refreshTags() {
        val db = Db.get(this)
        val now = System.currentTimeMillis()
        val stored = db.latestPerTag().associateBy { it.mac }
        val own = db.sensors()
        val ownMacs = own.map { it.mac }.toSet()
        val found = (Live.latest.keys + stored.keys).filter { it !in ownMacs && it !in Live.hidden }.toSortedSet().toList()
        val signature = own.joinToString(",") { it.mac + "=" + it.name } + "|" + found.joinToString(",") + "|" +
            Prefs.outdoor(this) + "|" + Prefs.indoor(this) + "|" + Live.hidden.size
        if (signature != tagSignature) {
            tagSignature = signature
            tagsBox.removeAllViews()
            tagsBox.addView(subhead("Omat anturit"))
            if (own.isEmpty()) tagsBox.addView(note("Ei omia antureita: lisää anturi löydetyistä."))
            for (s in own) {
                tagsBox.addView(tagItem(s.mac,
                    button("Ulko", if (s.mac == Prefs.outdoor(this)) Look.SELECTED else Look.SECONDARY) { setRole(s.mac, outdoor = true) },
                    button("Sisä", if (s.mac == Prefs.indoor(this)) Look.SELECTED else Look.SECONDARY) { setRole(s.mac, outdoor = false) },
                    button("Nimeä") { renameTag(s) },
                    button("Unohda", Look.DANGER) { forgetTag(s.mac, s.name) }))
            }
            tagsBox.addView(subhead("Löydetyt anturit"))
            if (found.isEmpty()) tagsBox.addView(note("Muita antureita ei kuulu."))
            for (mac in found) {
                tagsBox.addView(tagItem(mac, button("Lisää", Look.PRIMARY) { addTag(mac) }, button("Unohda", Look.DANGER) { forgetTag(mac, mac) }))
            }
            if (Live.hidden.isNotEmpty()) {
                tagsBox.addView(actions(button("Palauta unohdetut anturit (${Live.hidden.size})") {
                    db.unhideAll()
                    Live.hidden.clear()
                    tagSignature = ""
                }))
            }
        }
        val names = own.associate { it.mac to it.name }
        for (i in 0 until tagsBox.childCount) {
            val line = tagsBox.getChildAt(i) as? LinearLayout ?: continue
            val label = line.getChildAt(0) as? TextView ?: continue
            val mac = label.tag as? String ?: continue
            val role = when (mac) {
                Prefs.outdoor(this) -> "ULKO · "
                Prefs.indoor(this) -> "SISÄ · "
                else -> ""
            }
            val name = names[mac]
            val live = Live.latest[mac]
            val detail = (if (name != null) "$mac  " else "") + if (live != null) {
                "${Fmt.temp(live.r.tempC)}  ${Fmt.hum(live.r.humidity)}  ${Fmt.volt(live.r.voltage)}  " +
                    "${live.rssi} dBm  ${Fmt.age(now - live.ts)}"
            } else {
                val s = stored[mac]
                "ei kuulu nyt" + if (s != null) ", viimeksi ${Fmt.age(now - s.ts)}" else ""
            }
            label.text = android.text.SpannableStringBuilder(role + (name ?: mac)).apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0)
                append("\n")
                val st = length
                append(detail)
                setSpan(android.text.style.ForegroundColorSpan(MUTED), st, length, 0)
            }
        }
    }

    /** One sensor: its name and readings on top, its buttons below, on a slightly lighter panel. */
    private fun tagItem(mac: String, vararg buttons: Button) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = ui.px(14f)
        setPadding(p, ui.px(12f), p, ui.px(14f))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = ui.pxF(10f)
            setColor(ITEM)
        }
        addView(text(17f).apply { tag = mac })
        addView(actions(*buttons))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = ui.px(10f)
        }
    }

    private fun subhead(t: String) = text(15f, t.uppercase()).apply {
        setTextColor(MUTED)
        letterSpacing = 0.06f
        setPadding(0, ui.px(14f), 0, ui.px(2f))
    }

    /** Outdoor or indoor sensor from now on; the rows keep the role they had when measured. */
    private fun setRole(mac: String, outdoor: Boolean) {
        val prevOut = Prefs.outdoor(this)
        val prevIn = Prefs.indoor(this)
        if (outdoor) {
            Prefs.setOutdoor(this, mac)
            if (prevIn == mac) Prefs.setIndoor(this, prevOut)
        } else {
            Prefs.setIndoor(this, mac)
            if (prevOut == mac) Prefs.setOutdoor(this, prevIn)
        }
        Db.get(this).logEvent("anturin_rooli", "ulko ${Prefs.outdoor(this) ?: "-"}, sisä ${Prefs.indoor(this) ?: "-"}")
        tagSignature = ""
    }

    private fun nameField(initial: String) = EditText(this).apply {
        setText(initial)
        setSingleLine()
        selectAll()
    }

    private fun addTag(mac: String) {
        val field = nameField(Db.defaultName(mac))
        AlertDialog.Builder(this)
            .setTitle("Lisää anturi $mac")
            .setMessage("Anna anturille nimi, esimerkiksi sen paikka.")
            .setView(field)
            .setPositiveButton("Lisää") { _, _ ->
                val name = field.text.toString().trim().ifEmpty { Db.defaultName(mac) }
                Db.get(this).addSensor(mac, name)
                Db.get(this).logEvent("anturi_lisätty", "$mac $name")
                tagSignature = ""
            }
            .setNegativeButton("Peruuta", null)
            .show()
    }

    private fun renameTag(s: Db.Sensor) {
        val field = nameField(s.name)
        fun save(whole: Boolean) {
            val name = field.text.toString().trim()
            if (name.isEmpty() || name == s.name) return
            Db.get(this).renameSensor(s.mac, name, whole)
            Db.get(this).logEvent("anturi_nimetty", "${s.mac} ${s.name} → $name" + if (whole) " (koko historia)" else " (tästä eteenpäin)")
            tagSignature = ""
        }
        AlertDialog.Builder(this)
            .setTitle("Nimeä ${s.name}")
            .setMessage(
                "Korjaa nimi: uusi nimi koskee kaikkia anturin lukemia.\n" +
                    "Anturi siirtyi: uusi nimi koskee lukemia tästä eteenpäin, ja aiemmat lukemat säilyttävät vanhan nimen."
            )
            .setView(field)
            .setPositiveButton("Korjaa nimi") { _, _ -> save(true) }
            .setNeutralButton("Anturi siirtyi") { _, _ -> save(false) }
            .setNegativeButton("Peruuta", null)
            .show()
    }

    /** Off the sensor list and everywhere else; the readings it has given stay in the history. */
    private fun forgetTag(mac: String, name: String) {
        if (mac == Prefs.outdoor(this) || mac == Prefs.indoor(this)) {
            toast("Valitse ensin toinen ulko- tai sisäanturi")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Unohdetaanko $name?")
            .setMessage(
                "Anturi poistuu anturilistalta ja muualta sovelluksesta, eikä sen uusia lukemia tallenneta. " +
                    "Jo kerätyt lukemat säilyvät historiassa."
            )
            .setPositiveButton("Unohda") { _, _ ->
                val db = Db.get(this)
                db.forgetSensor(mac)
                Prefs.clearTagSync(this, mac)
                Live.hidden.add(mac)
                Live.latest.remove(mac)
                Live.devices.remove(mac)
                db.logEvent("anturi_unohdettu", mac)
                tagSignature = ""
            }
            .setNegativeButton("Peruuta", null)
            .show()
    }
}

/** "23.00", "23:00", "2300", "6.30", "630" or "6" → minutes after midnight; null if not a valid time. */
fun parseTime(t: String): Int? {
    val s = t.trim().replace(':', '.').replace(',', '.')
    val (h, m) = when {
        s.contains('.') -> s.substringBefore('.') to s.substringAfter('.')
        s.length <= 2 -> s to "0"
        s.length in 3..4 -> s.dropLast(2) to s.takeLast(2)
        else -> return null
    }
    val hh = h.toIntOrNull() ?: return null
    val mm = m.ifEmpty { "0" }.toIntOrNull() ?: return null
    if (hh !in 0..23 || mm !in 0..59) return null
    return hh * 60 + mm
}
