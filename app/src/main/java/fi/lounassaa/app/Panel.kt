package fi.lounassaa.app

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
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

/** How a button looks: the main action, an ordinary one, one that removes something, or a chosen option. */
enum class Look { PRIMARY, SECONDARY, DANGER, SELECTED }

/** Common base for the Settings and Dev pages: scaled layout, helpers, refresh once a second. */
abstract class PanelActivity : Activity() {
    companion object {
        val ACCENT = Color.parseColor("#2b7de9")
        val CARD = Color.parseColor("#161a1f")
        val CARD_EDGE = Color.parseColor("#2a3038")
        val ITEM = Color.parseColor("#1f242b")
        val MUTED = Color.parseColor("#9aa4ae")
    }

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

    /** Page title with the "Takaisin" button in the top right corner; it always opens the main view. */
    protected fun header(t: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        isBaselineAligned = false
        addView(title(t), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(button("Takaisin") { toMain() })
    }

    /** Back to the main view, also when this page was opened from the screensaver or the night view. */
    protected fun toMain() {
        startActivity(android.content.Intent(this, DayActivity::class.java))
        finish()
    }

    protected fun text(size: Float = 16f, t: String = "") = TextView(this).apply {
        text = t
        ui.text(this, size)
    }

    /** A flat rounded button; text up to two lines, centred. */
    protected fun button(label: String, look: Look = Look.SECONDARY, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        ui.text(this, 16f)
        minHeight = ui.px(48f)
        minimumHeight = ui.px(48f)
        minWidth = 0
        minimumWidth = 0
        val ph = ui.px(18f)
        val pv = ui.px(8f)
        setPadding(ph, pv, ph, pv)
        maxLines = 2
        gravity = Gravity.CENTER
        stateListAnimator = null
        elevation = 0f
        style(this, look)
        setOnClickListener { onClick() }
    }

    protected fun style(b: Button, look: Look) {
        val (fill, stroke, fg) = when (look) {
            Look.PRIMARY -> Triple(ACCENT, ACCENT, Color.WHITE)
            Look.SELECTED -> Triple(ACCENT, Color.parseColor("#8cc0ff"), Color.WHITE)
            Look.SECONDARY -> Triple(Color.parseColor("#262b33"), Color.parseColor("#454d59"), Color.parseColor("#e6e9ee"))
            Look.DANGER -> Triple(Color.parseColor("#2a1d20"), Color.parseColor("#b9474e"), Color.parseColor("#ff8a8f"))
        }
        val r = ui.pxF(10f)
        val shape = GradientDrawable().apply {
            cornerRadius = r
            setColor(fill)
            setStroke(maxOf(1, ui.px(1.5f)), stroke)
        }
        val mask = GradientDrawable().apply {
            cornerRadius = r
            setColor(Color.WHITE)
        }
        b.background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#40ffffff")), shape, mask)
        b.setTextColor(fg)
    }

    /** One part of the page: a rounded card with its title; returns the card to fill. */
    protected fun section(col: LinearLayout, t: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = ui.px(20f)
            setPadding(p, ui.px(4f), p, ui.px(18f))
            background = GradientDrawable().apply {
                cornerRadius = ui.pxF(14f)
                setColor(CARD)
                setStroke(maxOf(1, ui.px(1f)), CARD_EDGE)
            }
        }
        card.addView(title(t).apply { setPadding(0, ui.px(14f), 0, ui.px(8f)) })
        col.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = ui.px(16f)
        })
        return card
    }

    /** Buttons at their own width from the left, with space between. */
    protected fun actions(vararg buttons: Button) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        for ((i, b) in buttons.withIndex()) {
            addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (i > 0) marginStart = ui.px(10f)
                topMargin = ui.px(10f)
            })
        }
    }

    /**
     * Equal-width buttons side by side. Not baseline-aligned (a button whose text wraps would otherwise
     * push the others down and get clipped); every button gets the height of the tallest one.
     */
    protected fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        val m = ui.px(3f)
        for (v in views) addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
            setMargins(m, m, m, m)
        })
    }

    protected fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
