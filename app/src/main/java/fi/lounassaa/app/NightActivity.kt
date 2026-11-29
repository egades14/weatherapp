package fi.lounassaa.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import java.lang.ref.WeakReference

/**
 * Shown on top of the lock screen when the screen is turned on at night (double tap): the main view
 * with a countdown label. The 30 s timeout itself runs in [Night], so it survives this view being paused.
 */
class NightActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var screen: DayScreen? = null
    private var root: ScaledRoot? = null
    private var badge: TextView? = null

    private val tick = object : Runnable {
        override fun run() {
            root?.refreshTheme()
            screen?.update()
            val left = ((Night.nightOffAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
            badge?.text = if (Night.nightOffAt == 0L) "Yö" else "Yö · näyttö sammuu $left s kuluttua"
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLock()
        Theme.load(this)
        setContentView(ScaledRoot(this, false) { ui ->
            val frame = FrameLayout(this)
            frame.addView(DayScreen(this, ui) { target ->
                startActivity(android.content.Intent(this, target.activity()))
                finish()
            }.also { screen = it }.root)
            badge = TextView(this).apply {
                ui.text(this, 16f)
                setTextColor(Theme.p.fg)
                background = GradientDrawable().apply {
                    setColor((Theme.p.chip and 0xffffff) or (0xcc shl 24))
                    cornerRadius = ui.pxF(16f)
                }
                setPadding(ui.px(14f), ui.px(6f), ui.px(14f), ui.px(6f))
            }
            frame.addView(badge, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = ui.px(8f) })
            frame
        }.also { root = it })
        hideSystemBars(window)
    }

    override fun onResume() {
        super.onResume()
        Shown.nightView = WeakReference(this)
        Db.get(this).logEvent("yönäkymä")
        if (Night.nightOffAt == 0L && Night.isNight(this)) Night.armNightTimeout(this)
        hideSystemBars(window)
        handler.post(tick)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (Night.isNight(this)) Night.armNightTimeout(this)
    }

    override fun onPause() {
        handler.removeCallbacksAndMessages(null)
        Shown.nightView = null
        super.onPause()
    }
}
