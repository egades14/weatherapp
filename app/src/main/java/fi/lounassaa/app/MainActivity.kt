package fi.lounassaa.app

import android.app.AlarmManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView

/** Developer page ("Dev"): status, tests, errors and the event log. To be hidden later. */
class MainActivity : PanelActivity() {
    private val dreamCheck = Handler(Looper.getMainLooper())
    private lateinit var statusView: TextView
    private lateinit var errorView: TextView
    private lateinit var logView: TextView

    private val admin by lazy { ComponentName(this, AdminReceiver::class.java) }
    private val dpm by lazy { getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        Night.scheduleAll(this)
    }

    override fun build(col: LinearLayout) {
        col.addView(header("Dev"))
        statusView = text(16f)
        col.addView(statusView)

        col.addView(title("Testit"))
        col.addView(row(
            button("Testaa yöjakso (alkaa 1 min, kestää 5 min)") {
                Night.startTest(this)
                toast("Päänäkymä aukeaa. Näytön pitäisi sammua minuutin kuluttua.")
                startActivity(Intent(this, DayActivity::class.java))
            },
            button("Sammuta näyttö nyt") { lockNow() },
            button("Sammuta, herätä 2 min päästä") { lockAndWake() },
        ))
        col.addView(row(
            button("Käynnistä näytönsäästäjä nyt") { startDreamNow() },
            button("Hae ennuste nyt") {
                Weather.maybeFetchForecast(this, force = true)
                Weather.maybeFetchNowcast(this)
            },
            button("Tarkista päivitys nyt") { checkUpdate() },
            button("Salli päivitysten asennus") {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    toast("Asetusta ei voitu avata")
                }
            },
            button("Päivitykset: vakaat / testiversiot") {
                val on = !Prefs.testUpdates(this)
                Prefs.setTestUpdates(this, on)
                Db.get(this).logEvent("päivityskanava", if (on) "testiversiot" else "vakaat")
                toast(if (on) "Myös testiversiot" else "Vain vakaat versiot")
                checkUpdate()
            },
            button("Simuloi varoituksia (10 min)") {
                if (Prefs.hasPlace(this)) {
                    Warnings.simulate(Prefs.lat(this), Prefs.lon(this))
                    Db.get(this).logEvent("varoitussimulaatio")
                } else {
                    Db.get(this).logEvent("varoitussimulaatio", "paikka valitsematta")
                }
                startActivity(Intent(this, DayActivity::class.java))
            },
            button("Pysäytä seuranta") {
                Prefs.setAutostart(this, false)
                ScanService.stop(this)
            },
            button("Poista mittaukset") { confirmClear() },
        ))
        col.addView(row(
            button("Teemat") { chooseTheme() },
            button("Kimallenauhat päälle/pois") { toggleTinsel() },
            button("Lumikinokset päälle/pois") { toggleSnow() },
        ))
        col.addView(row(
            button("Historia: vyö / viivat") {
                val on = !Prefs.historyLines(this)
                Prefs.setHistoryLines(this, on)
                toast(if (on) "Historia: vuorokauden alin ja ylin viivoina" else "Historia: vuorokauden alin–ylin vyönä")
            },
            button("Testipainike (3 s) päälle/pois") {
                val on = !Prefs.testButton(this)
                Prefs.setTestButton(this, on)
                Theme.setTinsel(this, Theme.tinsel(this)) // rebuild the main view
                toast(if (on) "Testipainike näkyvissä" else "Testipainike piilotettu")
            },
            button("Mökin sää") { chooseCabinWeather() },
            button("Paikkaa aukot nyt") {
                toast("Haetaan anturien muistista…")
                TagSync.runNow(this) { line -> runOnUiThread { toast(line) } }
            },
        ))

        col.addView(title("Virheet"))
        errorView = text(14f).apply {
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(200, 40, 40))
        }
        col.addView(errorView)
        col.addView(row(button("Jaa loki") { shareLog() }))

        col.addView(title("Tapahtumaloki (uusin ensin)"))
        logView = text(14f).apply { typeface = Typeface.MONOSPACE }
        col.addView(logView)
    }

    /** Theme list. Later a seasonal button in the main view will offer the theme of the season. */
    /** The cabin's windows: the real weather, or a fixed sky for trying them out. */
    private fun chooseCabinWeather() {
        val labels = (listOf("Oikea sää") + CabinSky.PRESETS.map { it.first }).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Mökin sää")
            .setSingleChoiceItems(labels, Prefs.cabinWeather(this)) { d, i ->
                Prefs.setCabinWeather(this, i)
                toast("Mökin sää: ${labels[i]}")
                d.dismiss()
            }
            .setNegativeButton("Sulje", null)
            .show()
    }

    private fun chooseTheme() {
        val themes = ThemeId.values()
        val labels = themes.map { t ->
            when (t) {
                ThemeId.DEFAULT -> "Oletus"
                ThemeId.CHRISTMAS -> "Joulu (kausi 1.12.–6.1.)"
            }
        }.toTypedArray()
        Theme.load(this)
        AlertDialog.Builder(this)
            .setTitle("Teemat")
            .setSingleChoiceItems(labels, themes.indexOf(Theme.id)) { d, i ->
                val t = themes[i]
                val end = Theme.choose(this, t)
                Db.get(this).logEvent("teema ${t.name}")
                toast(if (end == null) "${t.label}-teema" else "${t.label}-teema päällä ${end.dayOfMonth}.${end.monthValue}.${end.year} asti")
                d.dismiss()
            }
            .setNegativeButton("Sulje", null)
            .show()
    }

    /** Tinsel garlands between the cards; shown only in the Christmas theme. */
    private fun toggleTinsel() {
        Theme.load(this)
        if (!Theme.christmas) {
            toast("Kimallenauhat näkyvät vain jouluteemassa")
            return
        }
        val on = !Theme.tinsel(this)
        Theme.setTinsel(this, on)
        toast(if (on) "Kimallenauhat päällä" else "Kimallenauhat pois")
    }

    /** Snow caps on the cards and the Settings/Dev buttons; shown only in the Christmas theme. */
    private fun toggleSnow() {
        Theme.load(this)
        if (!Theme.christmas) {
            toast("Lumikinokset näkyvät vain jouluteemassa")
            return
        }
        val on = !Theme.snow(this)
        Theme.setSnow(this, on)
        toast(if (on) "Lumikinokset päällä" else "Lumikinokset pois")
    }

    private fun checkUpdate() {
        Updater.check(this) { msg ->
            runOnUiThread {
                toast(msg)
                if (Updater.available > Updater.installedBuild(this)) Updater.update(this)
            }
        }
    }

    private fun lockNow() {
        if (!dpm.isAdminActive(admin)) {
            toast("Ota ensin näytön sammutus käyttöön asetuksista")
            return
        }
        Db.get(this).logEvent("test_lock_now")
        dpm.lockNow()
    }

    private fun lockAndWake() {
        if (!dpm.isAdminActive(admin)) {
            toast("Ota ensin näytön sammutus käyttöön asetuksista")
            return
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val wake = PendingIntent.getBroadcast(this, 1, Intent(this, WakeReceiver::class.java), flags)
        val show = PendingIntent.getActivity(this, 2, Intent(this, DayActivity::class.java), flags)
        val am = getSystemService(ALARM_SERVICE) as AlarmManager
        am.setAlarmClock(AlarmManager.AlarmClockInfo(System.currentTimeMillis() + 120_000, show), wake)
        Db.get(this).logEvent("test_lock_wake_scheduled")
        dpm.lockNow()
    }

    private fun openDreamSettings() {
        try {
            startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        }
    }

    /**
     * Asks System UI to start the screensaver. Android has no public API for this, and some devices
     * accept the request but do nothing, so the result is checked after a few seconds.
     */
    private fun startDreamNow() {
        val db = Db.get(this)
        try {
            startActivity(Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator"))
            db.logEvent("näytönsäästäjä_pyydetty")
        } catch (e: Exception) {
            db.logError("näytönsäästäjän_käynnistys", e.javaClass.simpleName)
        }
        // Own handler: launching System UI pauses this activity, and onPause clears [handler].
        dreamCheck.postDelayed({
            if (!Shown.dream && !isFinishing) {
                db.logError("näytönsäästäjän_käynnistys", "ei käynnistynyt 4 s kuluessa")
                AlertDialog.Builder(this)
                    .setTitle("Näytönsäästäjä ei käynnistynyt")
                    .setMessage(
                        "Tämä laite ei salli sovelluksen käynnistää näytönsäästäjää. Se käynnistyy itsestään, " +
                            "kun tabletti on laturissa ja näytön aikakatkaisu umpeutuu. Testaa se asetuksista: " +
                            "Näyttö → Näytönsäästäjä → Esikatsele."
                    )
                    .setPositiveButton("Avaa asetukset") { _, _ -> openDreamSettings() }
                    .setNegativeButton("Sulje", null)
                    .show()
            }
        }, 4000)
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("Poistetaanko mittaukset?")
            .setMessage("Kaikki tallennetut anturimittaukset poistetaan. Anturien roolit ja ennusteet säilyvät. Tätä ei voi perua.")
            .setNegativeButton("Peruuta", null)
            .setPositiveButton("Poista") { _, _ ->
                val n = Db.get(this).clearReadings()
                Db.get(this).logEvent("mittaukset_poistettu", "$n riviä")
                toast("Poistettu $n mittausta")
            }
            .show()
    }

    private fun shareLog() {
        val text = Db.get(this).recentEvents(300).joinToString("\n")
        startActivity(
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Jaa loki")
        )
    }

    override fun refresh() {
        val db = Db.get(this)
        val now = System.currentTimeMillis()
        statusView.text = buildString {
            append("Versio: ${packageManager.getPackageInfo(packageName, 0).versionName} (build ${Updater.installedBuild(this@MainActivity)})" +
                " · " + (if (Prefs.testUpdates(this@MainActivity)) "testiversiot" else "vakaat") +
                (if (Updater.available > 0) " · build ${Updater.available} saatavilla" else "") + "\n")
            append("Päivitys: ${Updater.silentStatus(this@MainActivity)}" +
                Prefs.updateResult(this@MainActivity).let { if (it.isEmpty()) "" else " · $it" } + "\n")
            append("Näyttö: ${ui.describe()}\n")
            append(Weather.status(this@MainActivity) + "\n")
            append("Yöjakso: ${Night.hhmm(Prefs.nightStart(this@MainActivity))}–${Night.hhmm(Prefs.nightEnd(this@MainActivity))}" +
                " (nyt ${if (Night.isNight(this@MainActivity)) "yö" else "päivä"})\n")
            append("Lukitusnäytön päällä näyttäminen: ${if (Night.canShowOverLock(this@MainActivity)) "sallittu" else "ei sallittu"}\n")
            append("Luvat: ${if (ScanService.hasPermissions(this@MainActivity)) "OK" else "puuttuu"}\n")
            append("Seuranta: ${if (ScanService.running) "käynnissä" else "pysäytetty"}\n")
            append("Näytön sammutus: ${if (dpm.isAdminActive(admin)) "käytössä" else "ei käytössä"}\n")
            append("Tallennettuja mittauksia: ${db.count()}\n")
            append(TagSync.status(this@MainActivity) + "\n")
            append("Roolien korjaus: " + (db.lastEvent("roolit") ?: "ei tehty") + "\n")
            append("Suodatus: " + (db.lastEvent("suodatus") ?: "ei merkintöjä vielä") + "\n")
            append("Virheitä 24 h: ${db.errorCountSince(now - 24 * 3600 * 1000L)}")
        }
        val errors = db.recentErrors(15)
        errorView.text = if (errors.isEmpty()) "Ei virheitä" else errors.joinToString("\n")
        logView.text = db.recentEvents(40).joinToString("\n")
    }
}
