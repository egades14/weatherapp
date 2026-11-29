package fi.lounassaa.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/**
 * Vertical list whose items are reordered by long press and drag: the lifted item follows the finger
 * and the others slide out of its way. Each item's tag is its id; [onReordered] gets the new id order
 * when the finger is lifted.
 */
class ReorderList(ctx: Context, private val onReordered: (List<String>) -> Unit) : LinearLayout(ctx) {
    private var dragged: View? = null
    private var startIndex = 0
    private var target = 0
    private var grabOffset = 0f
    private var lastY = 0f
    private var savedBackground: android.graphics.drawable.Drawable? = null
    val dragging: Boolean get() = dragged != null

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    fun addItem(v: View) {
        v.isLongClickable = true
        v.setOnLongClickListener {
            startDrag(v)
            true
        }
        addView(v)
    }

    private fun startDrag(v: View) {
        dragged = v
        startIndex = indexOfChild(v)
        target = startIndex
        grabOffset = lastY - v.top
        savedBackground = v.background
        val d = resources.displayMetrics.density
        v.background = GradientDrawable().apply {
            setColor(Color.parseColor("#2a333c"))
            cornerRadius = 10 * d
        }
        v.elevation = 10 * d
        v.animate().scaleX(1.03f).scaleY(1.03f).setDuration(120).start()
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        lastY = ev.y
        return dragged != null || super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val d = dragged ?: return super.onTouchEvent(ev)
        lastY = ev.y
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                // The item's top follows the finger, kept inside the list
                val top = (ev.y - grabOffset).coerceIn(0f, (height - d.height).toFloat().coerceAtLeast(0f))
                d.translationY = top - d.top
                // An item above is passed when the dragged item's top edge crosses its middle, an item
                // below when the bottom edge does; this works whatever the items' heights are.
                val bottom = top + d.height
                var t = startIndex
                for (i in 0 until childCount) {
                    if (i == startIndex) continue
                    val c = getChildAt(i)
                    val mid = (c.top + c.bottom) / 2f
                    if (i < startIndex && top < mid) t--
                    if (i > startIndex && bottom > mid) t++
                }
                if (t != target) {
                    target = t
                    val h = d.height.toFloat()
                    for (i in 0 until childCount) {
                        if (i == startIndex) continue
                        val shift = when {
                            startIndex < target && i in (startIndex + 1)..target -> -h
                            startIndex > target && i in target until startIndex -> h
                            else -> 0f
                        }
                        val c = getChildAt(i)
                        if (c.translationY != shift) c.animate().translationY(shift).setDuration(140).start()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finishDrag(d)
        }
        return true
    }

    private fun finishDrag(d: View) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.animate().cancel()
            c.translationY = 0f
        }
        d.scaleX = 1f
        d.scaleY = 1f
        d.elevation = 0f
        d.background = savedBackground
        if (target != startIndex) {
            removeView(d)
            addView(d, target)
        }
        dragged = null
        parent?.requestDisallowInterceptTouchEvent(false)
        onReordered((0 until childCount).mapNotNull { getChildAt(it).tag as? String })
    }
}
