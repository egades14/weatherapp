package fi.lounassaa.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import java.time.LocalDate
import java.time.MonthDay

/**
 * Surface colours of a theme. Data colours (measured, forecast, indoor, precipitation types, warning
 * levels) stay the same in every theme so the chart reads the same. Text colours meet WCAG AA
 * (4.5:1) on both background and card; decorative colours are never used for text.
 */
data class Palette(
    val bg: Int,
    val card: Int,
    val fg: Int,
    val muted: Int,
    val chip: Int,
    val grid: Int,
    val nowLine: Int,
)

enum class ThemeId(val label: String, val from: MonthDay?, val to: MonthDay?) {
    DEFAULT("Oletus", null, null),
    CHRISTMAS("Joulu", MonthDay.of(12, 1), MonthDay.of(1, 6)),
    ;

    /** Season in which the theme is offered (wraps over the new year). Always for the default. */
    fun inSeason(d: LocalDate): Boolean {
        val a = from ?: return true
        val b = to ?: return true
        val md = MonthDay.from(d)
        return if (a <= b) md in a..b else md >= a || md <= b
    }

    /** Last day of the season that is running on [d] or starts next; null for the default theme. */
    fun seasonEnd(d: LocalDate): LocalDate? {
        val b = to ?: return null
        val e = b.atYear(d.year)
        return if (e < d) b.atYear(d.year + 1) else e
    }
}

object Theme {
    private val DEFAULT = Palette(
        bg = Color.parseColor("#0f1418"), card = Color.parseColor("#1a2128"),
        fg = Color.parseColor("#f2f4f6"), muted = Color.parseColor("#93a0ab"),
        chip = Color.parseColor("#2a333c"), grid = Color.parseColor("#2a333c"), nowLine = Color.parseColor("#5c6873"),
    )

    // Spruce green night: fg 12.9:1, muted 9.0:1, gold 8.3:1, silver 9.2:1 on the card colour
    private val CHRISTMAS = Palette(
        bg = Color.parseColor("#0c1d16"), card = Color.parseColor("#14301f"),
        fg = Color.parseColor("#f7f3e6"), muted = Color.parseColor("#c3d1c4"),
        chip = Color.parseColor("#1f4a31"), grid = Color.parseColor("#2b4a37"), nowLine = Color.parseColor("#7f9c88"),
    )

    val GOLD = Color.parseColor("#e8c15a")
    val SILVER = Color.parseColor("#c9d1d9")
    val RED = Color.parseColor("#d2283c")
    val SPRUCE = Color.parseColor("#2e6b3f")

    @Volatile var id: ThemeId = ThemeId.DEFAULT
        private set
    @Volatile var p: Palette = DEFAULT
        private set
    /** Bumped on change; the main view rebuilds itself when it sees a new value. */
    @Volatile var version = 0
        private set

    val christmas: Boolean get() = id == ThemeId.CHRISTMAS

    /**
     * Applies the saved theme. A seasonal theme stays on until the end of its season (Christmas: 6.1.)
     * and then switches itself off; chosen before the season (from Dev), it is on from the choice.
     */
    fun load(c: Context, today: LocalDate = LocalDate.now()) {
        val saved = ThemeId.values().firstOrNull { it.name == Prefs.theme(c) } ?: ThemeId.DEFAULT
        val until = Prefs.themeUntil(c)
        val t = if (until >= 0 && today.toEpochDay() > until) ThemeId.DEFAULT else saved
        if (t != id || version == 0) set(t)
    }

    /** Saves and applies a theme; returns the last day it stays on, or null when it has no end. */
    fun choose(c: Context, t: ThemeId, today: LocalDate = LocalDate.now()): LocalDate? {
        val end = t.seasonEnd(today)
        Prefs.setTheme(c, t.name, end?.toEpochDay() ?: -1L)
        set(t)
        return end
    }

    private fun set(t: ThemeId) {
        id = t
        p = when (t) {
            ThemeId.DEFAULT -> DEFAULT
            ThemeId.CHRISTMAS -> CHRISTMAS
        }
        version++
    }
}

// ---------- Christmas decorations (original vector drawings) ----------

/** Spruce garland along the top edge of the screen with red, gold and silver baubles. */
class GarlandView(ctx: Context) : View(ctx) {
    private val branch = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Theme.SPRUCE
    }
    private val branchLight = Paint(branch).apply { color = Color.parseColor("#3f8a53") }
    private val string = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.GOLD }
    private val ball = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 255, 255) }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val n = maxOf(4, (w / (h * 4.5f)).toInt())
        val sw = w / n
        branch.strokeWidth = h * 0.30f
        branchLight.strokeWidth = h * 0.10f
        string.strokeWidth = h * 0.05f
        val colors = intArrayOf(Theme.RED, Theme.GOLD, Theme.SILVER)
        for (i in 0 until n) {
            val x0 = i * sw
            val path = Path().apply {
                moveTo(x0, h * 0.12f)
                quadTo(x0 + sw / 2, h * 0.62f, x0 + sw, h * 0.12f)
            }
            c.drawPath(path, branch)
            c.drawPath(path, branchLight)
            val bx = x0 + sw / 2
            val by = h * 0.37f
            val r = h * 0.2f
            c.drawLine(bx, by, bx, h - 2.2f * r, string)
            ball.color = colors[i % colors.size]
            c.drawCircle(bx, h - r - 1f, r, ball)
            c.drawCircle(bx - r * 0.35f, h - r * 1.35f - 1f, r * 0.28f, shine)
            c.drawCircle(x0, h * 0.14f, h * 0.09f, string)
        }
    }
}

/** A Santa hat, drawn tilted on the clock. */
class SantaHatView(ctx: Context) : View(ctx) {
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.RED }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#f7f3e6") }

    override fun onDraw(c: Canvas) {
        val s = minOf(width / 48f, height / 40f)
        c.save()
        c.scale(s, s)
        val cone = Path().apply {
            moveTo(6f, 30f)
            quadTo(14f, 6f, 30f, 6f)
            quadTo(42f, 7f, 44f, 20f)
            lineTo(40f, 21f)
            quadTo(36f, 14f, 30f, 14f)
            lineTo(38f, 30f)
            close()
        }
        c.drawPath(cone, red)
        c.drawRoundRect(RectF(2f, 27f, 42f, 36f), 4.5f, 4.5f, white)
        c.drawCircle(43f, 22f, 4.5f, white)
        c.restore()
    }
}

/** Santa in his sleigh pulled by a reindeer, for the empty bottom of the lunch panel. */
class SleighView(ctx: Context) : View(ctx) {
    private val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.GOLD }
    private val goldLine = Paint(gold).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val silver = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Theme.SILVER
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.RED }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#f7f3e6") }
    private val skin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#f1c6a6") }
    private val sack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8b5a2b") }
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3b2a1a") }

    override fun onDraw(c: Canvas) {
        // Drawing units: 300 × 100
        val s = minOf(width / 300f, height / 100f)
        c.save()
        c.translate((width - 300f * s) / 2f, (height - 100f * s) / 2f)
        c.scale(s, s)

        // Reins
        silver.strokeWidth = 1.5f
        c.drawLine(114f, 60f, 230f, 57f, silver)

        // Reindeer, galloping right
        goldLine.strokeWidth = 4.5f
        c.drawLine(228f, 68f, 238f, 90f, goldLine)
        c.drawLine(220f, 68f, 214f, 90f, goldLine)
        c.drawLine(184f, 68f, 172f, 88f, goldLine)
        c.drawLine(192f, 68f, 198f, 90f, goldLine)
        c.drawOval(RectF(170f, 48f, 236f, 72f), gold)
        c.drawOval(RectF(166f, 47f, 177f, 56f), gold)
        c.drawPath(Path().apply {
            moveTo(224f, 56f); lineTo(238f, 30f); lineTo(248f, 34f); lineTo(236f, 60f); close()
        }, gold)
        c.drawOval(RectF(236f, 24f, 258f, 38f), gold)
        c.drawOval(RectF(250f, 29f, 266f, 38f), gold)
        c.drawCircle(265f, 33f, 2.6f, dark)
        c.drawCircle(248f, 29f, 1.6f, dark)
        c.drawPath(Path().apply { moveTo(240f, 26f); lineTo(234f, 20f); lineTo(244f, 23f); close() }, gold)
        goldLine.strokeWidth = 2.5f
        c.drawLine(243f, 25f, 234f, 8f, goldLine)
        c.drawLine(238f, 16f, 229f, 12f, goldLine)
        c.drawLine(236f, 11f, 241f, 4f, goldLine)
        c.drawLine(249f, 25f, 256f, 8f, goldLine)
        c.drawLine(253f, 16f, 261f, 12f, goldLine)

        // Santa and the sack of presents behind the sleigh's side
        c.drawCircle(90f, 40f, 11f, sack)
        c.drawCircle(57f, 44f, 15f, red)
        c.drawCircle(60f, 21f, 8.5f, skin)
        c.drawCircle(57f, 20.5f, 1.3f, dark)
        c.drawCircle(63.5f, 20.5f, 1.3f, dark)
        c.drawCircle(60.5f, 30f, 7.5f, white)
        c.drawPath(Path().apply { moveTo(51f, 16f); lineTo(69f, 16f); lineTo(65f, 1f); close() }, red)
        c.drawRect(50f, 14f, 70f, 18f, white)
        c.drawCircle(65f, 2f, 3f, white)

        // Sleigh
        silver.strokeWidth = 3f
        c.drawPath(Path().apply { moveTo(14f, 82f); lineTo(106f, 82f); quadTo(120f, 82f, 120f, 70f) }, silver)
        c.drawLine(36f, 70f, 36f, 82f, silver)
        c.drawLine(88f, 70f, 88f, 82f, silver)
        c.drawPath(Path().apply {
            moveTo(22f, 46f); lineTo(100f, 46f); quadTo(118f, 46f, 116f, 30f)
            quadTo(126f, 44f, 108f, 70f); lineTo(30f, 70f); quadTo(20f, 70f, 22f, 46f); close()
        }, red)
        goldLine.strokeWidth = 2f
        c.drawLine(24f, 47f, 104f, 47f, goldLine)
        c.restore()
    }
}

/** Faint snowflakes behind the chart grid; fixed positions so the picture does not change. */
object Snow {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(34, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val spots = listOf(
        0.06f to 0.22f, 0.14f to 0.62f, 0.23f to 0.35f, 0.31f to 0.78f, 0.38f to 0.18f, 0.47f to 0.55f,
        0.55f to 0.30f, 0.63f to 0.72f, 0.70f to 0.15f, 0.78f to 0.48f, 0.86f to 0.82f, 0.93f to 0.28f,
    )

    fun draw(c: Canvas, left: Float, top: Float, right: Float, bottom: Float, unit: Float) {
        paint.strokeWidth = unit * 1.4f
        spots.forEachIndexed { i, (fx, fy) ->
            val cx = left + fx * (right - left)
            val cy = top + fy * (bottom - top)
            val r = unit * (6f + (i % 3) * 3f)
            for (a in 0 until 3) {
                val ang = Math.toRadians(90.0 + a * 60.0)
                val dx = (Math.cos(ang) * r).toFloat()
                val dy = (Math.sin(ang) * r).toFloat()
                c.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, paint)
            }
        }
    }
}
