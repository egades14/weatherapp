package fi.lounassaa.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import java.lang.ref.WeakReference

/**
 * Full-screen main view. Opened from the test screen (preview) or by the morning wake, in which
 * case it appears on top of the lock screen so the lock screen does not flash first.
 */
class DayActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var screen: DayScreen? = null
    private var root: ScaledRoot? = null
    private val tick = object : Runnable {
        override fun run() {
            root?.refreshTheme()
            screen?.update()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra("wake", false)) showOverLock()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Theme.load(this)
        setContentView(ScaledRoot(this, false) { ui ->
            DayScreen(this, ui) { target -> startActivity(Intent(this, target.activity())) }.also { screen = it }.root
        }.also { root = it })
        hideSystemBars(window)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("wake", false)) showOverLock()
    }

    override fun onResume() {
        super.onResume()
        Shown.day = WeakReference(this)
        hideSystemBars(window)
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacksAndMessages(null)
        Shown.day = null
        super.onPause()
    }
}

fun Screen.activity(): Class<out Activity> = when (this) {
    Screen.SETTINGS -> SettingsActivity::class.java
    Screen.DEV -> MainActivity::class.java
    Screen.DIARY -> DiaryActivity::class.java
}
