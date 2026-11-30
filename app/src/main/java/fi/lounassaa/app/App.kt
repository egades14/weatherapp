package fi.lounassaa.app

import android.app.Activity
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle

class App : Application() {
    /** Activities of this app currently started (visible). */
    @Volatile private var started = 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++ }
            override fun onActivityStopped(a: Activity) { started = maxOf(0, started - 1) }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val trace = android.util.Log.getStackTraceString(e).take(1500)
                Db.get(this).logError("kaatuminen", "${thread.name}: $trace")
                if (started > 0) scheduleRestart()
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /**
     * The app crashed while one of its views was on screen: open the main view again in a few seconds.
     * At most three restarts in ten minutes, so a crash that repeats at start does not loop for ever.
     * The Bluetooth service restarts on its own (sticky), and the main view restarts it too.
     */
    private fun scheduleRestart() {
        val sp = getSharedPreferences("lounassaa", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val recent = (sp.getString("crashTimes", "") ?: "").split(",")
            .mapNotNull { it.toLongOrNull() }.filter { now - it < 10 * 60_000L }
        if (recent.size >= 3) {
            Db.get(this).logError("kaatuminen_toistuu", "ei uudelleenkäynnistystä (${recent.size + 1} kertaa 10 min sisällä)")
            return
        }
        sp.edit().putString("crashTimes", (recent + now).joinToString(",")).commit()
        val pi = PendingIntent.getActivity(
            this, 30, Intent(this, DayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        getSystemService(AlarmManager::class.java).set(AlarmManager.RTC_WAKEUP, now + 3000L, pi)
        Db.get(this).logEvent("kaatuminen_uudelleenkäynnistys", "päänäkymä 3 s kuluttua")
    }
}
