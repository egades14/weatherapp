package fi.lounassaa.app

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/**
 * Vertical list whose items can be reordered with a long press and a drag. Each item's tag is its id;
 * [onReordered] gets the new id order when the finger is lifted.
 */
class ReorderList(ctx: Context, private val onReordered: (List<String>) -> Unit) : LinearLayout(ctx) {
    private var dragged: View? = null
    val dragging: Boolean get() = dragged != null

    init {
        orientation = VERTICAL
    }

    fun addItem(v: View) {
        v.isLongClickable = true
        v.setOnLongClickListener {
            dragged = v
            v.alpha = 0.6f
            v.scaleX = 1.03f
            v.scaleY = 1.03f
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            parent?.requestDisallowInterceptTouchEvent(true)
            true
        }
        addView(v)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = dragged != null || super.onInterceptTouchEvent(ev)

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val d = dragged ?: return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val y = ev.y
                var target = childCount - 1
                for (i in 0 until childCount) {
                    val c = getChildAt(i)
                    if (y < (c.top + c.bottom) / 2f) {
                        target = i
                        break
                    }
                }
                val cur = indexOfChild(d)
                if (target != cur) {
                    removeView(d)
                    addView(d, target.coerceAtMost(childCount))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                d.alpha = 1f
                d.scaleX = 1f
                d.scaleY = 1f
                dragged = null
                parent?.requestDisallowInterceptTouchEvent(false)
                onReordered((0 until childCount).mapNotNull { getChildAt(it).tag as? String })
            }
        }
        return true
    }
}
