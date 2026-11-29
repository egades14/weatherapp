package fi.lounassaa.app

import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService

/** Interactive screensaver: the main view, touch works, "Poistu" ends it. */
class TestDream : DreamService() {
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true
        isFullscreen = true
        isScreenBright = true
        Theme.load(this)
        setContentView(ScaledRoot(this, false) { ui ->
            DayScreen(this, ui) { target ->
                startActivity(android.content.Intent(this, target.activity()).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            }.also { screen = it }.root
        }.also { root = it })
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        Shown.dream = true
        Db.get(this).logEvent("dream_start")
        handler.post(tick)
        Night.onDreamStarted(this)
    }

    override fun onDreamingStopped() {
        handler.removeCallbacksAndMessages(null)
        Shown.dream = false
        Db.get(this).logEvent("dream_stop")
        super.onDreamingStopped()
    }
}
