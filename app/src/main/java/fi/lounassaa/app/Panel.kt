package fi.lounassaa.app

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Common base for the Settings and Dev pages: scaled layout, helpers, refresh once a second. */
abstract class PanelActivity : Activity() {
    protected val handler = Handler(Looper.getMainLooper())
    protected lateinit var ui: Ui
    private var built = false

    private val tick = object : Runnable {
        override fun run() {
            if (built) refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(ScaledRoot(this, true) { u ->
            ui = u
            val p = u.px(24f)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(p, p, p, p)
            }
            build(col)
            built = true
            refresh()
            ScrollView(this).apply { addView(col) }
        })
    }

    protected abstract fun build(col: LinearLayout)
    protected open fun refresh() {}

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacksAndMessages(null)
        super.onPause()
    }

    protected fun title(t: String) = TextView(this).apply {
        text = t
        ui.text(this, 22f)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, ui.px(24f), 0, ui.px(8f))
    }

    protected fun text(size: Float = 16f, t: String = "") = TextView(this).apply {
        text = t
        ui.text(this, size)
    }

    protected fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        ui.text(this, 16f)
        minHeight = ui.px(52f)
        setOnClickListener { onClick() }
    }

    protected fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for (v in views) addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    protected fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
