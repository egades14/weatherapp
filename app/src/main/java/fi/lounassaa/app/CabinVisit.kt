package fi.lounassaa.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

/**
 * Visit to the cabin (a 1.5 s press on it): the door opens, the cabin grows and moves until the
 * doorway fills the screen, all goes black and the inside of the cabin fades in. A tap anywhere (or
 * five minutes) goes back out the same way. Idle, the view is empty and lets touches through.
 */
class CabinVisitOverlay(ctx: Context) : View(ctx) {
    private enum class Phase { IDLE, OPEN, ZOOM_IN, BLACK, FADE_IN, INSIDE, FADE_OUT, ZOOM_OUT, CLOSE }

    private var phase = Phase.IDLE
    private var start = 0L
    private var scene: CabinScene? = null
    private var dogInside = false
    @Volatile private var ready: CabinInterior? = null
    @Volatile private var failed = false
    private var interior: CabinInterior? = null
    private var bmp: Bitmap? = null
    private var pixelScale = 1
    private var insideStart = 0L
    private var lastFrame = 0L
    private val bmpPaint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    private val dark = Paint()

    private companion object {
        const val OPEN_MS = 500L
        const val ZOOM_MS = 1700L
        const val BLACK_MS = 300L
        const val FADE_IN_MS = 1000L
        const val FADE_OUT_MS = 700L
        const val ZOOM_OUT_MS = 1400L
        const val CLOSE_MS = 400L
        const val STAY_MS = 5 * 60_000L
        const val FRAME_MS = 100L
        /** The inside is drawn about this many art pixels high. */
        const val ART_H = 120f
    }

    val busy get() = phase != Phase.IDLE

    /** True when a visit starts (the cabin is then drawn here only), false when it is over. */
    var onVisit: ((Boolean) -> Unit)? = null

    private val leave = Runnable { if (phase == Phase.INSIDE || phase == Phase.FADE_IN) begin(Phase.FADE_OUT) }

    /** [s] the cabin in this view's coordinates; [dog] whether the dog is in the cabin just now; [sky] the weather outside. */
    fun enter(s: CabinScene, dog: Boolean, sky: CabinSky) {
        if (busy || width == 0) return
        scene = s
        dogInside = dog
        ready = null
        failed = false
        interior = null
        pixelScale = maxOf(1, Math.round(height / ART_H))
        val iw = (width + pixelScale - 1) / pixelScale
        val ih = (height + pixelScale - 1) / pixelScale
        // The room is ray cast once; that takes a moment, so it is done while the cabin grows
        Thread {
            try { ready = CabinInterior(iw, ih, dog, sky) } catch (e: Throwable) { failed = true }
        }.start()
        onVisit?.invoke(true)
        begin(Phase.OPEN)
    }

    private fun begin(p: Phase) {
        phase = p
        start = SystemClock.uptimeMillis()
        if (p == Phase.INSIDE) {
            removeCallbacks(leave)
            postDelayed(leave, STAY_MS)
        }
        if (p == Phase.IDLE) {
            onVisit?.invoke(false)
            removeCallbacks(leave)
            interior = null
            ready = null
            bmp?.recycle()
            bmp = null
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(leave)
        super.onDetachedFromWindow()
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (phase == Phase.IDLE) return false
        if (e.actionMasked == MotionEvent.ACTION_UP && (phase == Phase.INSIDE || phase == Phase.FADE_IN)) {
            removeCallbacks(leave)
            begin(Phase.FADE_OUT)
        }
        return true
    }

    private fun ease(a: Float) = a * a * (3 - 2 * a)

    /** The cabin with its door [open], grown by [k] with the door's centre moved [move] 0…1 to the screen centre. */
    private fun drawCabin(c: Canvas, s: CabinScene, k: Float, move: Float, open: Float) {
        val dx = s.door.centerX()
        val dy = s.door.centerY()
        c.save()
        c.translate(dx + (width / 2f - dx) * move, dy + (height / 2f - dy) * move)
        c.scale(k, k)
        c.translate(-dx, -dy)
        drawCabinScene(c, s, 255, 0, 0f, -1, sink = 1f, arm = 0f, door = open, snowAlpha = 0, sprite = PixelArt.CABIN_BARE)
        c.restore()
    }

    /** The snow round the cabin, where it was: the cabin rises from behind it. [a] 0…1 its opacity. */
    private fun snowInFront(c: Canvas, s: CabinScene, a: Float) {
        val al = (255 * a).toInt().coerceIn(0, 255)
        if (al == 0) return
        drawCabinScene(c, s, al, 0, 0f, -1, sink = 1f, arm = 0f, snowAlpha = al, sprite = PixelArt.CABIN_SNOW)
    }

    /** How much the cabin grows at the end: the doorway then covers the whole screen. */
    private fun maxZoom(s: CabinScene) = maxOf(width / s.door.width(), height / s.door.height()) * 1.3f

    private fun zoomed(c: Canvas, s: CabinScene, a: Float) {
        val e = ease(a)
        dark.color = Color.BLACK
        dark.alpha = (235 * e).toInt()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dark)
        val k = Math.pow(maxZoom(s).toDouble(), (a * a).toDouble()).toFloat()
        drawCabin(c, s, k, e, 1f)
        snowInFront(c, s, 1f - e)
        // The doorway's last bit to black
        if (a > 0.85f) {
            dark.alpha = (255 * ((a - 0.85f) / 0.15f)).toInt().coerceIn(0, 255)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dark)
        }
    }

    private fun drawInside(c: Canvas, alpha: Int) {
        c.drawColor(Color.BLACK)
        val ci = interior ?: return
        val now = SystemClock.uptimeMillis()
        var b = bmp
        if (b == null) {
            b = Bitmap.createBitmap(ci.w, ci.h, Bitmap.Config.ARGB_8888)
            bmp = b
            lastFrame = 0L
        }
        if (now - lastFrame >= FRAME_MS) {
            lastFrame = now
            ci.render((now - insideStart) / 1000.0)
            b.setPixels(ci.pixels, 0, ci.w, 0, 0, ci.w, ci.h)
        }
        bmpPaint.alpha = alpha
        c.drawBitmap(b, null, android.graphics.RectF(0f, 0f, (ci.w * pixelScale).toFloat(), (ci.h * pixelScale).toFloat()), bmpPaint)
    }

    override fun onDraw(c: Canvas) {
        val s = scene ?: return
        if (phase == Phase.IDLE) return
        val t = SystemClock.uptimeMillis() - start
        fun a(ms: Long) = (t / ms.toFloat()).coerceIn(0f, 1f)
        when (phase) {
            Phase.IDLE -> return
            Phase.OPEN -> {
                drawCabin(c, s, 1f, 0f, ease(a(OPEN_MS)))
                snowInFront(c, s, 1f)
                if (t >= OPEN_MS) begin(Phase.ZOOM_IN)
            }
            Phase.ZOOM_IN -> {
                zoomed(c, s, a(ZOOM_MS))
                if (t >= ZOOM_MS) begin(Phase.BLACK)
            }
            Phase.BLACK -> {
                c.drawColor(Color.BLACK)
                if (failed) begin(Phase.ZOOM_OUT)
                else if (t >= BLACK_MS && ready != null) {
                    interior = ready
                    insideStart = SystemClock.uptimeMillis()
                    begin(Phase.FADE_IN)
                }
            }
            Phase.FADE_IN -> {
                drawInside(c, (255 * a(FADE_IN_MS)).toInt())
                if (t >= FADE_IN_MS) begin(Phase.INSIDE)
            }
            Phase.INSIDE -> {
                drawInside(c, 255)
                postInvalidateDelayed(FRAME_MS)
                return
            }
            Phase.FADE_OUT -> {
                drawInside(c, (255 * (1 - a(FADE_OUT_MS))).toInt())
                if (t >= FADE_OUT_MS) {
                    interior = null
                    bmp?.recycle()
                    bmp = null
                    begin(Phase.ZOOM_OUT)
                }
            }
            Phase.ZOOM_OUT -> {
                zoomed(c, s, 1 - a(ZOOM_OUT_MS))
                if (t >= ZOOM_OUT_MS) begin(Phase.CLOSE)
            }
            Phase.CLOSE -> {
                drawCabin(c, s, 1f, 0f, 1 - ease(a(CLOSE_MS)))
                snowInFront(c, s, 1f)
                if (t >= CLOSE_MS) { begin(Phase.IDLE); return }
            }
        }
        postInvalidateOnAnimation()
    }
}
