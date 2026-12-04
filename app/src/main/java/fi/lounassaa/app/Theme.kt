package fi.lounassaa.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
    /** Full-height hour lines (00, 06, 12, 18), a little lighter than [grid]. */
    val hourLine: Int,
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
        hourLine = Color.parseColor("#36414b"),
    )

    // Spruce green night: fg 12.9:1, muted 9.0:1, gold 8.3:1, silver 9.2:1 on the card colour
    private val CHRISTMAS = Palette(
        bg = Color.parseColor("#0c1d16"), card = Color.parseColor("#14301f"),
        fg = Color.parseColor("#f7f3e6"), muted = Color.parseColor("#c3d1c4"),
        chip = Color.parseColor("#1f4a31"), grid = Color.parseColor("#2b4a37"), nowLine = Color.parseColor("#7f9c88"),
        hourLine = Color.parseColor("#3b6349"),
    )

    val GOLD = Color.parseColor("#e8c15a")
    val SILVER = Color.parseColor("#c9d1d9")
    val RED = Color.parseColor("#d2283c")
    val SPRUCE = Color.parseColor("#2e6b3f")
    /** "Now" line in the charts: 3.6:1 on the card colour (non-text contrast ≥ 3:1). */
    val NOW_RED = Color.parseColor("#e8414f")
    /** Button red: cream text 6.7:1. */
    val BUTTON = Color.parseColor("#a51d2f")

    @Volatile var id: ThemeId = ThemeId.DEFAULT
        private set
    @Volatile var p: Palette = DEFAULT
        private set
    /** Bumped on change; the main view rebuilds itself when it sees a new value. */
    @Volatile var version = 0
        private set

    /** Snow caps on the cards and the Settings/Dev buttons (Christmas theme); off by default, switched from Dev. */
    fun snow(c: Context) = Prefs.snowCaps(c)

    fun setSnow(c: Context, on: Boolean) {
        Prefs.setSnowCaps(c, on)
        version++
    }

    /** Tinsel garlands between the cards (Christmas theme); off by default, switched from Dev. */
    fun tinsel(c: Context) = Prefs.tinsel(c)

    fun setTinsel(c: Context, on: Boolean) {
        Prefs.setTinsel(c, on)
        version++
    }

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
    private val bowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.RED }
    private val bowDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8e1525") }

    private fun bow(c: Canvas, x: Float, y: Float, s: Float) {
        c.drawPath(Path().apply { moveTo(x, y); lineTo(x - 1.6f * s, y - 0.9f * s); lineTo(x - 1.6f * s, y + 0.9f * s); close() }, bowPaint)
        c.drawPath(Path().apply { moveTo(x, y); lineTo(x + 1.6f * s, y - 0.9f * s); lineTo(x + 1.6f * s, y + 0.9f * s); close() }, bowPaint)
        c.drawPath(Path().apply { moveTo(x - 0.3f * s, y); lineTo(x - 0.9f * s, y + 2f * s); lineTo(x - 0.2f * s, y + 1.8f * s); close() }, bowDark)
        c.drawPath(Path().apply { moveTo(x + 0.3f * s, y); lineTo(x + 0.9f * s, y + 2f * s); lineTo(x + 0.2f * s, y + 1.8f * s); close() }, bowDark)
        c.drawCircle(x, y, 0.45f * s, bowDark)
    }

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
        val colors = intArrayOf(Theme.RED, Theme.GOLD, Theme.RED, Theme.SILVER)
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
            // Red bow where two swags meet
            bow(c, x0, h * 0.16f, h * 0.17f)
        }
        bow(c, w, h * 0.16f, h * 0.17f)
    }
}

/**
 * Pixel art in the style of 16-bit console games: original sprites, one character per pixel,
 * drawn with whole screen pixels per art pixel so the edges stay sharp.
 */
object PixelArt {
    private val PALETTE = mapOf(
        'K' to "#1a1410", 'R' to "#d2283c", 'r' to "#8e1525", 'W' to "#f7f3e6", 'w' to "#b9c2cc",
        'S' to "#f1c6a6", 's' to "#d39478", 'B' to "#a0682f", 'b' to "#6b4420", 'H' to "#c4834a",
        'G' to "#e8c15a", 'g' to "#b08a2e", 'E' to "#000000", 'N' to "#2a1c12", 'L' to "#222222",
        'D' to "#3f8a53", 'd' to "#2e6b3f", 'Y' to "#fff2a8", 'O' to "#ffb347", 'y' to "#ffe08a",
        'T' to "#c8843c", 't' to "#8f5a26", 'n' to "#3b2a12", 'L' to "#7fae7a",
    ).mapValues { Color.parseColor(it.value) }
    private val paint = Paint().apply { isAntiAlias = false }

    val SLEIGH = arrayOf(
        "...........KKKK...............",
        "..........KRRRRK..............",
        ".........KRRRRRRKKK...........",
        "........KRRRRRrrKWWK..........",
        ".......KWWWWWWWKKWWK..........",
        "......KWWWWWWWWWK.KK..........",
        "......KSSKSSSKSSK.......KKK...",
        "......KSSSSsSSSSK......KRRRK..",
        ".....KWWWSSSSSWWWK....KRRRRK..",
        ".....KWWWWWWWWWWWK.KKKKRRRK...",
        "....KRWWWWWWWWWWRKKBBBBKRRK...",
        "...KRRRWWWWWWWRRRKBbBBBKRRK...",
        "...KRRRRRLLLRRRRKKKbBBKRRRK...",
        "KK.KRRRRRLGLRRRRRKKKKKRRRK....",
        "KRKKGGGGGGGGGGGGGGGGGGGRRK....",
        "KRRRRRRRRGRRRRRRRRGRRRRRK.....",
        ".KRRRRRRGRGRRRRRRGRGRRRRK.....",
        "..KrrrrrrrrrrrrrrrrrrrrK......",
        "...KKKKKKKKKKKKKKKKKKKK.......",
        "....KwK......KwK...KwK........",
        ".KKwwwwwwwwwwwwwwwwwwwwwwwK...",
        "..KKKKKKKKKKKKKKKKKKKKKKKK....",
    )
    /** Second leg frame for walking and running (legs under the body). */
    val REINDEER_B = arrayOf(
        "...............K..K..K....",
        "..............KbK.KbKKbK..",
        "...............KbKKbKbK...",
        "................KbbbbK....",
        ".................KbbK.....",
        "...............KKBBBKK....",
        "..............KBKBBBBBK...",
        "...............KBEBBBBBKK.",
        "...............KBBBBBHHHNK",
        "................KBBBBHHHK.",
        "................KRRRRKKK..",
        "...............KRGRRK.....",
        "..KK..........KBBBBBK.....",
        ".KWWKKKKKKKKKKBBBBBBK.....",
        "..KWBBBBBBBBBBBBBBBBK.....",
        "...KBBBBBBBBBBBBBBBBK.....",
        "...KBBBBBBBBBBBBBBBK......",
        "...KBBBHHHHHHHHHHBBK......",
        "....KBBK.KBK..KBBKKBK.....",
        ".....KbKKbK....KbKKbK.....",
        ".....KbKKbK....KbKKbK.....",
        ".....KKKKKK....KKKKKK.....",
    )
    val REINDEER = arrayOf(
        "...............K..K..K....",
        "..............KbK.KbKKbK..",
        "...............KbKKbKbK...",
        "................KbbbbK....",
        ".................KbbK.....",
        "...............KKBBBKK....",
        "..............KBKBBBBBK...",
        "...............KBEBBBBBKK.",
        "...............KBBBBBHHHNK",
        "................KBBBBHHHK.",
        "................KRRRRKKK..",
        "...............KRGRRK.....",
        "..KK..........KBBBBBK.....",
        ".KWWKKKKKKKKKKBBBBBBK.....",
        "..KWBBBBBBBBBBBBBBBBK.....",
        "...KBBBBBBBBBBBBBBBBK.....",
        "...KBBBBBBBBBBBBBBBK......",
        "...KBBBHHHHHHHHHHBBK......",
        "....KBBK.KBK..KBBKKBK.....",
        "....KbK..KbK...KbK.KbK....",
        "...KbK...KbK....KbK.KbK...",
        "...KK....KKK....KK...KK...",
    )
    val TREE = arrayOf(
        "........Y........",
        ".......YYY.......",
        "........Y........",
        ".......KDK.......",
        "......KDRDK......",
        ".....KDGDDDK.....",
        "....KddddwddK....",
        ".....KDDDDDK.....",
        "....KDRDDwDDK....",
        "...KDDDDDDGDDK...",
        "..KddddwddddddK..",
        "...KDDDDDDDDDK...",
        "..KDDGDDDDDRDDK..",
        ".KDDDDDDRDDDDGDK.",
        "KdddwddddddYddddK",
        "......KbbbK......",
        "......KbbbK......",
        "......KKKKK......",
    )
    val GIFTS = arrayOf(
        "......KK.KK.......",
        "......KGKGK.......",
        ".....KKKGKKK......",
        ".....KWWGWWK......",
        "KKKKKKWWGWWKKKKKK.",
        "KRRGRKGGGGGKRRRGK.",
        "KRRGRKWWGWWKRRRGK.",
        "KGGGGKWWGWWKGGGGK.",
        "KRRGRKWWGWWKRRRGK.",
        "KKKKKKKKKKKKKKKKK.",
    )
    val HAT = arrayOf(
        "...........KK.",
        "..........KWWK",
        "......KKKKKWWK",
        ".....KRRRRRKK.",
        "....KRRRRRrK..",
        "...KRRRRRRrK..",
        "..KRRRRRRRRrK.",
        ".KRRRRRRRRRrK.",
        "KWWWWWWWWWWWWK",
        "KWwWWwWWWwWWWK",
        ".KKKKKKKKKKKK.",
    )

    val CABIN = arrayOf(
        "..................KK..........",
        "..................KwK.........",
        "...........KKKKKKKKK..........",
        "..........KWWWWWWWWWKKKK......",
        ".........KWWWWWWWWWWWWWWK.....",
        "........KWWWWWWWWWWWWWWWWK....",
        ".......KWWWWWWWWWWWWWWWWWWK...",
        "......KWWWWWWWWWWWWWWWWWWWWK..",
        ".....KKKKKKKKKKKKKKKKKKKKKKKK.",
        "......KRRRRRRRRRRRRRRRRRRRRK..",
        "......KRrRRRRRRRRRRRRRRRRrRK..",
        "......KRRRKKKKKRRRRKKKKKRRRK..",
        "......KRrRKyOyKRRRRKbbbKRrRK..",
        "......KRRRKOyOKRRRRKbbbKRRRK..",
        "......KRrRKyOyKRRRRKbGbKRrRK..",
        "......KRRRKKKKKRRRRKbbbKRRRK..",
        "......KRrRRRRRRRRRRKbbbKRrRK..",
        "....WWKKKKKKKKKKKKKKKKKKKKKKWW",
    )
    /** The cabin without the snow at its corners, and that snow alone (for the visit to the cabin). */
    val CABIN_BARE = CABIN.mapIndexed { i, r -> if (i == CABIN.size - 1) r.replace('W', '.') else r }.toTypedArray()
    val CABIN_SNOW = CABIN.mapIndexed { i, r -> if (i == CABIN.size - 1) r.map { if (it == 'W') 'W' else '.' }.joinToString("") else ".".repeat(r.length) }.toTypedArray()

    /** Snow rake (a wooden stick with a small head) for the snowman. */
    val RAKE = arrayOf(
        "K.K.K.K",
        "bKbKbKb",
        "bbbbbbb",
        "KKKBKKK",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KBK..",
        "..KKK..",
    )
    val SNOWMAN = arrayOf(
        "....KKKK....",
        "....KRRK....",
        "...KKKKKK...",
        "...KWWWWK...",
        "..KWEWWEWK..",
        "..KWWOOWWK..",
        "...KWWWWK...",
        "..KRRRRRRK..",
        ".KWWWRWWWWK.",
        "KWWWWWWEWWWK",
        "KWWWEWWWWWWK",
        "KWWWWWWEWWWK",
        ".KWWWWWWWWK.",
        "..KKKKKKKK..",
    )
    val ORNAMENTS = arrayOf(
        "...g........g........g........g.....",
        "...g........g........g........g.....",
        "...g........g........g........g.....",
        "...g........K........g........g.....",
        "...g.......KGK.......g........g.....",
        "...g.....KKGGGKK.....g.......KGK....",
        "...g.....KGGYGGK.....g......KwwwK...",
        "..KGK.....KGGGK......g.....KwWwwwK..",
        ".KRRRK....KGKGK......g.....KwwwwwK..",
        "KRWRRRK..KK...KK.....g.....KwwwwKK..",
        "KRRRRRK.............KGK.....KwwKK...",
        "KRRRRrK............KRRRK.....KKK....",
        ".KRRrK............KRWRRRK...........",
        "..KKK.............KRRRRRK...........",
        "..................KRRRRrK...........",
        "...................KRRrK............",
        "....................KKK.............",
    )

    /** Walking / running leg frame of the dog. */
    val DOG_B = arrayOf(
        ".................KKKKKRRRRRKK.....",
        "................KWWrRRRRRRRRRK....",
        "................KWWKKRRRRRRRRK....",
        ".................KKKWWWWWWWWWWK...",
        "....K...............KTTTTTTTTK....",
        "...KWK..............KttTTWTTTK....",
        "...KWK.............KKttTTWETTKKKK.",
        "....KWK...........KWWttTTWTTTWWNNK",
        "....KWK...........KWWttTTWWWWWWWNK",
        ".....KWK..........KWWWWWWWWWWWWWK.",
        ".....KWKKKKKKKKKKKKWWWWWWWWWWwwwK.",
        "......KWWWTTTTTWWWWWWWWWWKKKKKKK..",
        "......KWWWTTTTTWWWWWWWWWWK........",
        "......KWWWTTTTTWWWWWWWWKK.........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        ".......KWWwWWwwwwwWWwWWK..........",
        "......KWWKKWWKKKKKKWWKKWWK........",
        ".....KWWK..KWWK..KWWK..KWWK.......",
        ".....KWWK..KWWK..KWWK..KWWK.......",
        "....KWWWK..KWWWK.KWWWK.KWWWK......",
        "....KKKK...KKKK..KKKK..KKKK.......",
        "..................................",
    )
    /** The dog lying down (with a bone at its mouth, drawn separately). */
    val DOG_LYING = arrayOf(
        "..................................",
        "..................................",
        "..................................",
        ".................KKKKKRRRRRKK.....",
        "................KWWrRRRRRRRRRK....",
        "................KWWKKRRRRRRRRK....",
        ".................KKKWWWWWWWWWWK...",
        "....K...............KTTTTTTTTK....",
        "...KWK..............KttTTWTTTK....",
        "...KWK.............KKttTTWETTKKKK.",
        "....KWK...........KWWttTTWTTTWWNNK",
        "....KWK...........KWWttTTWWWWWWWNK",
        ".....KWK..........KWWWWWWWWWWWWWK.",
        ".....KWKKKKKKKKKKKKWWWWWWWWWWwwwK.",
        "......KWWWTTTTTWWWWWWWWWWKKKKKKK..",
        "......KWWWTTTTTWWWWWWWWWWK........",
        "......KWWWTTTTTWWWWWWWWKK.........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWKKKKKKK....",
        "......KWWWWWWWWWWWWWWWWWWWWWWWK...",
        ".......KWWwWWwwwwwWWwWWWwWWwWWK...",
        "........KKKKKKKKKKKKKKKKKKKKKK....",
    )
    /** The dog at the cabin's scale. */
    val DOG_SMALL = arrayOf(
        "........KK....",
        ".......KRRK...",
        "......KRRRRK..",
        ".....KWWWWWWK.",
        ".....KTTWTTKK.",
        ".K...KTEWWWWNK",
        "KWK..KTWWWWWK.",
        ".KWKKWWWWWKK..",
        ".KWWWWWWWWK...",
        ".KWTTWWWWWK...",
        ".KWWWWWWWWK...",
        ".KWKWKKWKWK...",
        ".KWKWKKWKWK...",
        "..K.K..K.K....",
    )
    /** A bone. */
    val BONE = arrayOf(
        "KK.....KK",
        "KWK...KWK",
        ".KWWWWWK.",
        "KWK...KWK",
        "KK.....KK",
    )
    /** The dog with its head lowered (picking up or burying the bone). */
    val DOG_HEADDOWN = arrayOf(
        "..................................",
        "..................................",
        "..................................",
        "..................................",
        "....K.............................",
        "...KWK............................",
        "...KWK............................",
        "....KWK..........KKKKKRRRRRKK.....",
        "....KWK.........KWWrRRRRRRRRRK....",
        ".....KWK........KWWKKRRRRRRRRK....",
        ".....KWKKKKKKKKKKKKKWWWWWWWWWWK...",
        "......KWWWTTTTTWWWWWKTTTTTTTTK....",
        "......KWWWTTTTTWWWWWKttTTWTTTK....",
        "......KWWWTTTTTWWWWKKttTTWETTKKKK.",
        "......KWWWWWWWWWWWKWWttTTWTTTWWNNK",
        "......KWWWWWWWWWWWKWWttTTWWWWWWWNK",
        "......KWWWWWWWWWWWKWWWWWWWWWWWWWK.",
        "......KWWWWWWWWKKKKWWWWWWWWWWwwwK.",
        "......KWWWWWWWWWWWWWWWWWWKKKKKKK..",
        ".......KWWwWWwwwwwWWwWWK..........",
        ".......KWWKWWKKKKKWWKWWK..........",
        ".......KWWKWWK...KWWKWWK..........",
        ".......KWWKWWK...KWWKWWK..........",
        ".......KWWWWWWK..KWWWWWWK.........",
        "........KKKKKK....KKKKKK..........",
        "..................................",
    )
    val DOG = arrayOf(
        ".................KKKKKRRRRRKK.....",
        "................KWWrRRRRRRRRRK....",
        "................KWWKKRRRRRRRRK....",
        ".................KKKWWWWWWWWWWK...",
        "....K...............KTTTTTTTTK....",
        "...KWK..............KttTTWTTTK....",
        "...KWK.............KKttTTWETTKKKK.",
        "....KWK...........KWWttTTWTTTWWNNK",
        "....KWK...........KWWttTTWWWWWWWNK",
        ".....KWK..........KWWWWWWWWWWWWWK.",
        ".....KWKKKKKKKKKKKKWWWWWWWWWWwwwK.",
        "......KWWWTTTTTWWWWWWWWWWKKKKKKK..",
        "......KWWWTTTTTWWWWWWWWWWK........",
        "......KWWWTTTTTWWWWWWWWKK.........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        "......KWWWWWWWWWWWWWWWWK..........",
        ".......KWWwWWwwwwwWWwWWK..........",
        ".......KWWKWWKKKKKWWKWWK..........",
        ".......KWWKWWK...KWWKWWK..........",
        ".......KWWKWWK...KWWKWWK..........",
        ".......KWWWWWWK..KWWWWWWK.........",
        "........KKKKKK....KKKKKK..........",
        "..................................",
    )

    val BELLS = arrayOf(
        "....................KdddKKDDDK.................",
        "...................KKdddKKDDDK.................",
        "..........K.KKK...KRRRrdRRRDDDKKK.K............",
        ".........KRKLLLK..KRdRrrRKRDDDKDDKRK...........",
        "........KRbLRLLKKKKGRgdrKRgDDDKDRDbRK..........",
        ".........KKbLLLKGYgGgdRKRGGDDDKDDbDDK..........",
        ".........KLLbLLKGYGGGRK.KRGgggKDbDDDDK.........",
        "........KLLLLbKGYGGGggK.KGGGggKbDDDDDK.........",
        "..K.K...KLLLLKKGYGGGggKKYGGGGgKKKDDDDDK........",
        ".KRKRKKKDLLLLKGYYGGGggKKGYGGGggKKDDDDDDK.......",
        "..KbKKDDDLLLDKGYGGGGgK.KGYGGGggK.KLLLLLKK......",
        "...KbDDDDDDDKGYYGGGggK.KGYGGGGggKKLLLLLLLKK....",
        "...KDbDDDDDKGGYGGGGggK..KYYGGGggKKLLLLLLLLLK...",
        "..KDDDDDDDKKGYYGGGGggK..KGYGGGGggKKLLLLLLLLLK..",
        ".KKDDDDDKKKGYYGGGGgggK..KGYGGGGgggKKKLLLLLLLK..",
        "KdddddddKKGGYGGGGGgggK..KGYGGGGGgggK.KKLLLLLK..",
        "KdddddddggggngggGGgggK..KGYGGGGGggggKKKKKKRK...",
        ".KddddddggnnnnnnnggggK..KGYYGGgggggggddddddRK..",
        ".KKKdddddgnnnnnnnngggK..KGYggnnnnnnggddddddK...",
        "KDKKKKKKKggnnWWGnnnggK..KGgnnnnnnnnngdddddK....",
        "KDDDDK...KKgnnGnnnnngK..KgnnnnWGnnngddddKKKKKK.",
        "KDDDDDK....KKggnnnnggK.KggnnnnWGnngKKKKKKDDDDDK",
        ".KDDDDDK.....KKgggggK..KgggnnnnggKK....KDDDDDK.",
        "..KDDDDRK......KKKKK....KKgggggKK.....KDDDDDK..",
        "...KKKDK..................KKKKK......KDDDDDK...",
        "......K...............................KKRKK....",
        "........................................K......",
    )

    /** The dog without its head, and the head alone (split at the neck). */
    private fun isHead(r: Int, q: Int) = (r <= 8 && q >= 15) || (r in 9..11 && q >= 25)
    val DOG_BODY: Array<String> by lazy {
        Array(DOG.size) { r -> DOG[r].mapIndexed { q, ch -> if (isHead(r, q)) '.' else ch }.joinToString("") }
    }
    val DOG_HEAD: Array<String> by lazy {
        Array(12) { r -> DOG[r].mapIndexed { q, ch -> if (isHead(r, q)) ch else '.' }.joinToString("") }
    }

    /**
     * The dog with its head turned down by [angle] degrees around the neck (and lowered by [drop] art
     * pixels): for picking up and putting down the bone.
     */
    fun drawDogHeadDown(c: Canvas, x: Float, y: Float, px: Int, angle: Float, drop: Float) {
        draw(c, DOG_BODY, x, y, px)
        val f = px.toFloat()
        c.save()
        c.translate(0f, drop * f)
        c.rotate(angle, x + 19 * f, y + 10 * f)
        draw(c, DOG_HEAD, x, y, px)
        c.restore()
    }

    fun width(sprite: Array<String>) = sprite[0].length
    fun height(sprite: Array<String>) = sprite.size

    /** Draws [sprite] with its top left corner at (x, y), [px] screen pixels per art pixel. */
    fun draw(c: Canvas, sprite: Array<String>, x: Float, y: Float, px: Int, alpha: Int = 255) {
        val x0 = kotlin.math.round(x)
        val y0 = kotlin.math.round(y)
        sprite.forEachIndexed { row, line ->
            line.forEachIndexed { col, ch ->
                val color = PALETTE[ch] ?: return@forEachIndexed
                paint.color = color
                if (alpha < 255) paint.alpha = alpha
                c.drawRect(x0 + col * px.toFloat(), y0 + row * px.toFloat(),
                    x0 + (col + 1) * px.toFloat(), y0 + (row + 1) * px.toFloat(), paint)
            }
        }
    }

    /**
     * Parson Russell terrier in a Santa hat, then a Christmas tree with presents, standing on [bottom]
     * and ending at [right]; fits in [maxW] × [maxH]. The dog is drawn at 3/4 of the tree's pixel
     * size, so it is about as tall as the tree and easy to make out.
     */
    fun drawTreeScene(
        c: Canvas, right: Float, bottom: Float, maxW: Float, maxH: Float, gifts: GiftPile? = null, drawDog: Boolean = true,
    ): TreeScene? {
        val treeW = width(TREE) + 1 + width(GIFTS)
        val unitsW = treeW + 3 + width(DOG) * 0.75f
        val unitsH = maxOf(height(TREE).toFloat(), height(DOG) * 0.75f)
        val px = minOf(maxW / unitsW, maxH / unitsH).toInt()
        if (px < 2) return null
        val dogPx = maxOf(1, kotlin.math.round(px * 0.75f).toInt())
        val x = right - treeW * px
        draw(c, TREE, x, bottom - height(TREE) * px, px)
        val gx = x + (width(TREE) + 1) * px
        if (gifts == null) draw(c, GIFTS, gx, bottom - height(GIFTS) * px, px)
        val dx = x - 3 * px - width(DOG) * dogPx
        val dy = bottom - height(DOG) * dogPx
        if (drawDog) draw(c, DOG, dx, dy, dogPx)
        val treeTop = bottom - height(TREE) * px
        val scene = TreeScene(
            android.graphics.RectF(dx, dy, dx + width(DOG) * dogPx, bottom),
            android.graphics.RectF(x, treeTop, x + width(TREE) * px, bottom),
            x + 8.5f * px, treeTop + 1.5f * px, px,
            android.graphics.RectF(gx, bottom - height(GIFTS) * px, gx + width(GIFTS) * px, bottom),
            dogPx,
        )
        gifts?.draw(c, scene)
        return scene
    }
}

/** Where the dog and the tree were drawn, and the star on top of the tree. */
class TreeScene(
    val dog: android.graphics.RectF, val tree: android.graphics.RectF, val starX: Float, val starY: Float, val px: Int,
    val gifts: android.graphics.RectF, val dogPx: Int = 1,
)

/**
 * The three presents under the tree. A tap burns a random remaining one to ashes; five minutes after the
 * last one burned, the star shines with a holy light and makes them all anew.
 */
class GiftPile {
    private val state = IntArray(3)            // 0 there, 1 burning, 2 ashes (or opened), 3 coming back
    /** Opened by the dog: nothing left (no ashes). */
    private val opened = BooleanArray(3)
    private val since = LongArray(3)
    private var restoreAt = 0L
    var lastBurn = 0L
        private set
    private val paint = Paint()

    private companion object {
        const val BURN = 1800L
        const val HALO = 1300L
        const val REMAKE = 1700L
        const val WAIT = 5 * 60_000L
        // Sprites and their places in the pile (art pixels from the pile's left, rows from its top)
        val SPRITES = arrayOf(
            arrayOf("KKKKKK", "KRRGRK", "KRRGRK", "KGGGGK", "KRRGRK", "KKKKKK"),
            arrayOf(".KK.KK.", ".KGKGK.", "KKKGKKK", "KWWGWWK", "KWWGWWK", "KGGGGGK", "KWWGWWK", "KWWGWWK", "KWWGWWK", "KKKKKKK"),
            arrayOf("KKKKKK", "KRRRGK", "KRRRGK", "KGGGGK", "KRRRGK", "KKKKKK"),
        )
        val COL = intArrayOf(0, 5, 11)
        val ROW = intArrayOf(4, 0, 4)
        val FIRE = intArrayOf(Color.parseColor("#fff2a8"), Color.parseColor("#ffb347"), Color.parseColor("#ff7043"), Color.parseColor("#d2283c"))
    }

    private fun now() = android.os.SystemClock.uptimeMillis()

    /** Burns one of the remaining presents; false if none is left or something is going on. */
    fun burn(): Boolean {
        val t = now()
        // Another one can be lit while one is still burning
        if (restoreAt != 0L) return false
        val left = (0 until 3).filter { state[it] == 0 }
        if (left.isEmpty()) return false
        val i = left.random()
        state[i] = 1
        since[i] = t
        lastBurn = t
        return true
    }

    /** Presents still in one piece. */
    fun intact(): List<Int> = if (restoreAt != 0L) emptyList() else (0 until 3).filter { state[it] == 0 }

    /** The dog opened present [i]: it is gone, and it comes back with the others. */
    fun open(i: Int) {
        state[i] = 2
        opened[i] = true
        lastBurn = now()
    }

    /** Where present [i] is drawn. */
    fun rect(i: Int, s: TreeScene): android.graphics.RectF {
        val f = s.px.toFloat()
        val x = s.gifts.left + COL[i] * f
        val y = s.gifts.top + ROW[i] * f
        return android.graphics.RectF(x, y, x + SPRITES[i][0].length * f, y + SPRITES[i].size * f)
    }

    /** Main colour of present [i], for wrapping paper. */
    fun paper(i: Int): Int = if (i == 1) Color.parseColor("#f7f3e6") else Color.parseColor("#d2283c")

    /** True while something moves (the view keeps redrawing), or while waiting to remake the presents. */
    fun active(): Boolean = state.any { it == 1 || it == 3 } || restoreAt != 0L

    fun waiting(): Boolean = state.any { it == 2 }

    /** Test button: the presents come back in three seconds. */
    fun fastForward() {
        if (lastBurn != 0L && restoreAt == 0L) lastBurn = now() - WAIT + 3000L
    }

    fun draw(c: Canvas, s: TreeScene) {
        val t = now()
        val px = s.px
        val f = px.toFloat()
        val ox = s.gifts.left
        val oy = s.gifts.top
        for (i in 0 until 3) if (state[i] == 1 && t - since[i] >= BURN) state[i] = 2
        if (restoreAt == 0L && lastBurn != 0L && state.none { it == 1 } && state.any { it == 2 } && t - lastBurn >= WAIT) {
            restoreAt = t
        }
        // Remake: halo around the star first, then light comes down and the presents appear
        var remake = -1f
        if (restoreAt != 0L) {
            val rt = t - restoreAt
            val halo = (rt / HALO.toFloat()).coerceAtMost(1f)
            val fade = if (rt > HALO + REMAKE) 1f - ((rt - HALO - REMAKE) / 500f).coerceIn(0f, 1f) else 1f
            for (k in 0 until 10) {
                val ang = Math.toRadians(k * 36.0 + rt / 12.0)
                val len = f * (4f + 6f * halo) * (if (k % 2 == 0) 1.3f else 0.8f)
                paint.color = if (k % 2 == 0) Color.parseColor("#fff2a8") else Color.WHITE
                paint.alpha = (200 * halo * fade).toInt()
                paint.strokeWidth = f * 0.6f
                c.drawLine(s.starX, s.starY, s.starX + kotlin.math.cos(ang).toFloat() * len, s.starY + kotlin.math.sin(ang).toFloat() * len, paint)
            }
            paint.color = Color.parseColor("#fff2a8")
            paint.alpha = (90 * halo * fade).toInt()
            c.drawCircle(s.starX, s.starY, f * (3f + 2f * kotlin.math.sin(rt / 120f)), paint)
            if (rt >= HALO) {
                remake = ((rt - HALO) / REMAKE.toFloat()).coerceAtMost(1f)
                for (i in 0 until 3) if (state[i] == 2) { state[i] = 3; since[i] = t }
            }
            if (rt > HALO + REMAKE + 500) {
                for (i in 0 until 3) if (state[i] == 3) { state[i] = 0; opened[i] = false }
                restoreAt = 0L
                lastBurn = 0L
            }
        }
        for (i in 0 until 3) {
            val sp = SPRITES[i]
            val x = ox + COL[i] * f
            val y = oy + ROW[i] * f
            val w = sp[0].length * f
            val h = sp.size * f
            val base = oy + 10 * f
            when (state[i]) {
                0 -> PixelArt.draw(c, sp, x, y, px)
                1 -> {
                    val a = ((t - since[i]) / BURN.toFloat()).coerceIn(0f, 1f)
                    // Burns down from the top: the present stays put, its upper rows are eaten away
                    val rows = sp.size
                    val gone = (a * rows).toInt().coerceAtMost(rows)
                    val edge = y + gone * f
                    c.save()
                    c.clipRect(x, edge, x + w, base)
                    PixelArt.draw(c, sp, x, y, px)
                    c.restore()
                    // Charred row right under the flames
                    if (gone < rows) {
                        paint.color = Color.parseColor("#2b1d12")
                        paint.alpha = 255
                        c.drawRect(x + f, edge, x + w - f, edge + f, paint)
                    }
                    // Flames standing on the burning edge: yellow at the base, orange, red at the tips
                    val cols = sp[0].length
                    val frame = (t / 90).toInt()
                    val flameA = if (a > 0.85f) ((1f - a) / 0.15f) else 1f
                    for (q in 1 until cols - 1) {
                        val hq = 2 + (q * 7 + frame * 3 + i) % 3
                        for (r in 0 until hq) {
                            paint.color = when {
                                r == 0 -> FIRE[0]
                                r < hq - 1 -> FIRE[1]
                                else -> FIRE[3]
                            }
                            paint.alpha = (255 * flameA).toInt()
                            val fy = edge - (r + 1) * f
                            c.drawRect(x + q * f, fy, x + (q + 1) * f, fy + f, paint)
                        }
                    }
                    if (a > 0.5f) ashes(c, x, base, cols, f, ((a - 0.5f) / 0.5f * 255).toInt())
                }
                2 -> if (!opened[i]) ashes(c, x, base, sp[0].length, f, 255)
                3 -> {
                    val a = remake.coerceIn(0f, 1f)
                    if (!opened[i]) ashes(c, x, base, sp[0].length, f, (255 * (1f - a)).toInt())
                    // Column of light from the star, then the present fades in with sparkles
                    paint.color = Color.parseColor("#fff2a8")
                    paint.alpha = (120 * kotlin.math.sin(Math.PI * a)).toInt()
                    paint.strokeWidth = f
                    c.drawLine(s.starX, s.starY, x + w / 2, y, paint)
                    PixelArt.draw(c, sp, x, y, px, (255 * a).toInt())
                    for (k in 0 until 6) {
                        val ph = ((t / 150f + k * 0.29f) % 1f)
                        paint.color = Color.WHITE
                        paint.alpha = ((1f - ph) * 255 * (1f - a * 0.7f)).toInt()
                        val sx2 = x + ((k * 5) % sp[0].length) * f
                        val sy2 = y + h - ph * (h + 2 * f)
                        c.drawRect(sx2, sy2, sx2 + f, sy2 + f, paint)
                    }
                }
            }
        }
    }

    private fun ashes(c: Canvas, x: Float, base: Float, cols: Int, f: Float, alpha: Int) {
        if (alpha <= 0) return
        for (q in 0 until cols) {
            val hgt = if (q == 0 || q == cols - 1) 1 else 2
            for (r in 0 until hgt) {
                paint.color = if ((q * 3 + r) % 4 == 0) Color.parseColor("#3a3d40") else if (r == 1) Color.parseColor("#8a9096") else Color.parseColor("#6e7378")
                paint.alpha = alpha.coerceIn(0, 255)
                c.drawRect(x + q * f, base - (r + 1) * f, x + (q + 1) * f, base - r * f, paint)
            }
        }
    }
}

/** Where the cabin and the snowman are drawn (screen coordinates). */
class CabinScene(val px: Int, val left: Float, val bottom: Float) {
    private val cw = PixelArt.width(PixelArt.CABIN)
    val snowmanLeft = left + (cw + 1) * px
    /** The visible cabin (without its empty left columns) and the snowman, for hit tests and overlap. */
    val cabin = android.graphics.RectF(left + 4 * px, bottom - PixelArt.height(PixelArt.CABIN) * px, left + cw * px, bottom)
    val snowman = android.graphics.RectF(
        snowmanLeft, bottom - PixelArt.height(PixelArt.SNOWMAN) * px,
        snowmanLeft + (PixelArt.width(PixelArt.SNOWMAN) + 5) * px, bottom,
    )
    /** The door's wooden part (inside its frame). */
    val door = android.graphics.RectF(left + 20 * px, bottom - 6 * px, left + 23 * px, bottom - 1 * px)

    /** Top of the chimney, where smoke comes out. */
    val chimneyX = left + 19.5f * px
    val chimneyY = bottom - PixelArt.height(PixelArt.CABIN) * px

    companion object {
        /** Cabin, snowman and room for the rake, standing on [bottom] from [left], within [maxW] × [maxH]. */
        fun fit(left: Float, bottom: Float, maxW: Float, maxH: Float): CabinScene? {
            val w = PixelArt.width(PixelArt.CABIN) + 1 + PixelArt.width(PixelArt.SNOWMAN) + 6
            val h = PixelArt.height(PixelArt.CABIN) + 1
            val px = minOf(maxW / w, maxH / h).toInt()
            return if (px < 1) null else CabinScene(px, left, bottom)
        }
    }
}

private val snowPaint = Paint().apply { color = Color.parseColor("#f7f3e6") }
private val snowShade = Paint().apply { color = Color.parseColor("#c9d6e0") }

/**
 * Cabin and snowman with snow drifts around them. [cabinAlpha] / [snowmanAlpha] make them see-through
 * where a temperature line crosses them; [rake] 0…1 raises the snowman's rake out of the snow;
 * [windowFrame] ≥ 0 makes the light in the window dance (frame number; negative: still).
 */
fun drawCabinScene(
    c: Canvas, s: CabinScene, cabinAlpha: Int, snowmanAlpha: Int, rake: Float, windowFrame: Int, sink: Float = 0f, arm: Float = 1f,
    door: Float = 0f, snowAlpha: Int = -1, sprite: Array<String> = PixelArt.CABIN,
) {
    val px = s.px
    val f = px.toFloat()
    PixelArt.draw(c, sprite, s.left, s.bottom - PixelArt.height(PixelArt.CABIN) * px, px, cabinAlpha)
    // Door opening: dark doorway, the door swinging in to a narrow strip on its hinge side
    if (door > 0f) {
        val d = s.door
        glowPaint.color = Color.parseColor("#120c08")
        glowPaint.alpha = 255
        c.drawRect(d, glowPaint)
        val leaf = kotlin.math.round((1f - door) * (d.width() / f)).coerceAtLeast(1f) * f
        glowPaint.color = Color.parseColor("#6b4420")
        c.drawRect(d.left, d.top, d.left + leaf, d.bottom, glowPaint)
    }
    // Rake: rises out of the snow at the snowman's right side; the part still in the snow is hidden
    if (rake > 0f) {
        val rh = PixelArt.height(PixelArt.RAKE) * px
        val rx = s.snowmanLeft + 10 * f
        // Raised, the handle reaches down into the snow at the ground line
        val raisedTop = s.bottom - rh + f
        val y = raisedTop + (1f - rake) * rh
        c.save()
        c.clipRect(rx - f, s.bottom - rh * 2, rx + 8 * f, s.bottom - f)
        PixelArt.draw(c, PixelArt.RAKE, rx, y, px, snowmanAlpha)
        c.restore()
    }
    // Snowman (sinks into the snow when [sink] > 0; the part below the ground is hidden)
    if (sink < 1f) {
        val sh = PixelArt.height(PixelArt.SNOWMAN) * px
        c.save()
        c.clipRect(s.snowmanLeft - f, s.bottom - sh - 4 * f, s.snowmanLeft + 13 * f, s.bottom - f)
        PixelArt.draw(c, PixelArt.SNOWMAN, s.snowmanLeft, s.bottom - sh + sink * sh, px, snowmanAlpha)
        c.restore()
    }
    // Stick arm reaching for the rake once it is up
    // Stick arm: grows out of the snowman's side towards the rake once both are up
    val grow = minOf(((rake - 0.85f) / 0.15f).coerceIn(0f, 1f), arm)
    if (grow > 0f && sink <= 0.001f) {
        val armPaint = Paint().apply { color = Color.parseColor("#6b4420"); alpha = snowmanAlpha }
        val ay = s.bottom - 7 * f
        val cells = listOf(9 to 1, 10 to 0, 11 to 0, 12 to 0)
        val n = kotlin.math.ceil(cells.size * grow).toInt()
        for ((q, r) in cells.take(n)) {
            c.drawRect(s.snowmanLeft + q * f, ay + r * f, s.snowmanLeft + (q + 1) * f, ay + (r + 1) * f, armPaint)
        }
    }
    // Smooth snow bank along the ground, rising gently against the cabin walls and the snowman; the
    // height changes by at most one art pixel per column and tapers to nothing at both ends
    val cols = ((s.snowman.right - s.left) / f).toInt() + 4
    // Mounds only against the cabin walls; by the snowman they would blend into it
    val walls = floatArrayOf(5f, 28f)
    var prev = 0
    snowPaint.alpha = if (snowAlpha >= 0) snowAlpha else maxOf(cabinAlpha, snowmanAlpha)
    snowShade.alpha = snowPaint.alpha
    for (i in -3 until cols) {
        val fi = i.toFloat()
        var hv = 1.5f + 0.6f * kotlin.math.sin(fi / 4.7f) + 0.35f * kotlin.math.sin(fi / 2.3f + 1.1f)
        if (fi > 30f) hv = minOf(hv, 1.4f)
        for (wcol in walls) hv += 1.6f * kotlin.math.exp(-(fi - wcol) * (fi - wcol) / 5f)
        val edge = minOf(i + 3, cols - 1 - i).toFloat()
        hv = minOf(hv, edge * 0.8f + 0.5f)
        var hgt = kotlin.math.round(hv).toInt().coerceAtLeast(0)
        hgt = hgt.coerceIn(prev - 1, prev + 1)
        prev = hgt
        if (hgt == 0) continue
        val x = s.left + i * f
        c.drawRect(x, s.bottom - hgt * f, x + f, s.bottom - f, snowPaint)
        c.drawRect(x, s.bottom - f, x + f, s.bottom, snowShade)
    }
    // Light dancing in the window: warm flicker with now and then a coloured flash
    if (windowFrame >= 0) {
        val wx = s.left + 11 * f
        val wy = s.bottom - 6 * f
        glowPaint.color = Color.parseColor("#ffd27a")
        glowPaint.alpha = 60 + (windowFrame * 37 % 5) * 15
        c.drawRect(wx - 2 * f, wy - 2 * f, wx + 5 * f, wy + 5 * f, glowPaint)
        for (r in 0 until 3) for (q in 0 until 3) {
            val hsh = (windowFrame * 73 + r * 19 + q * 31) * 2654435761L.toInt() ushr 16
            glowPaint.color = WINDOW_LIGHTS[hsh % WINDOW_LIGHTS.size]
            glowPaint.alpha = 255
            c.drawRect(wx + q * f, wy + r * f, wx + (q + 1) * f, wy + (r + 1) * f, glowPaint)
        }
    }
}

private val glowPaint = Paint()
private val WINDOW_LIGHTS = intArrayOf(
    Color.parseColor("#fff2a8"), Color.parseColor("#ffe08a"), Color.parseColor("#ffb347"),
    Color.parseColor("#ffffff"), Color.parseColor("#ffd27a"), Color.parseColor("#ffb347"),
    Color.parseColor("#ff7a7a"), Color.parseColor("#8fd0ff"), Color.parseColor("#9be37a"),
)

/** Ornaments hanging from [top], ending at [right]; fits in [maxW] × [maxH]. */
/**
 * The four hanging ornaments at the top of the outdoor chart's future half. A tap: 30 % a swing,
 * 30 % a new colour (kept), 30 % a drop on its string and back, each with a little sparkle; 10 % it pops
 * and only the light inside is left. A popped one only flickers when tapped; after two minutes it is
 * pulled up out of sight and comes back down mended.
 */
class OrnamentRow(private val ctx: Context) {
    private companion object {
        const val W = 36
        const val H = 17
        val X = intArrayOf(3, 12, 21, 30)
        val LEN = intArrayOf(7, 3, 10, 5)
        val STAR = arrayOf("...K...", "..KCK..", "KKCCCKK", "KCCHCCK", ".KCCCK.", ".KCKCK.", "KK...KK")
        val BAUBLE = arrayOf("..KGK..", ".KMMMK.", "KMHMMMK", "KMMMMMK", "KMMMMSK", ".KMMSK.", "..KKK..")
        // Colour choices (main, shade) per ornament; the star uses (body, centre)
        val COLORS = arrayOf(
            arrayOf("#d2283c" to "#8e1525", "#4aa3ff" to "#2f6bff", "#3f8a53" to "#2e6b3f", "#e8c15a" to "#b08a2e"),
            arrayOf("#e8c15a" to "#fff2a8", "#c9d1d9" to "#ffffff", "#ff7a7a" to "#ffd0d0"),
            arrayOf("#d2283c" to "#8e1525", "#a46bff" to "#6b3fc4", "#3f8a53" to "#2e6b3f", "#e8c15a" to "#b08a2e"),
            arrayOf("#c9d1d9" to "#8c96a0", "#4aa3ff" to "#2f6bff", "#e8c15a" to "#b08a2e", "#d2283c" to "#8e1525"),
        )
        const val ANIM = 2200L
        val BULB = arrayOf("gGg", ".G.", "YWY", "YWY", ".Y.")
        const val POP = 1300L
        const val FLICKER = 800L
        const val BROKEN = 120_000L
        const val UP = 1200L
        const val DOWN = 1500L
    }

    private enum class Act { NONE, SWING, COLOR, DROP, POP, FLICKER, UP, DOWN }
    private val act = Array(4) { Act.NONE }
    private val since = LongArray(4)
    private val brokenAt = LongArray(4)
    private val color = IntArray(4)
    private val hit = Array(4) { android.graphics.RectF() }
    private val paint = Paint()
    private val string = Paint().apply { color = Color.parseColor("#b08a2e") }

    init {
        val saved = Prefs.ornamentColors(ctx).split(",").mapNotNull { it.toIntOrNull() }
        for (i in 0 until 4) color[i] = (saved.getOrNull(i) ?: 0).coerceIn(0, COLORS[i].size - 1)
    }

    private fun now() = android.os.SystemClock.uptimeMillis()

    /** Handles a tap at (x, y); true if it hit an ornament. */
    fun tap(x: Float, y: Float): Boolean {
        val i = (0 until 4).firstOrNull { hit[it].contains(x, y) } ?: return false
        val t = now()
        when {
            brokenAt[i] != 0L -> if (act[i] == Act.NONE || act[i] == Act.FLICKER) { act[i] = Act.FLICKER; since[i] = t }
            act[i] == Act.POP || act[i] == Act.UP || act[i] == Act.DOWN -> {}
            else -> {
                // A tap during a swing, colour change or drop starts a new reaction right away
                val r = Math.random()
                act[i] = when {
                    r < 0.30 -> Act.SWING
                    r < 0.60 -> Act.COLOR
                    r < 0.90 -> Act.DROP
                    else -> Act.POP
                }
                since[i] = t
                if (act[i] == Act.COLOR) {
                    color[i] = (color[i] + 1) % COLORS[i].size
                    Prefs.setOrnamentColors(ctx, color.joinToString(","))
                }
                if (act[i] == Act.POP) brokenAt[i] = t
            }
        }
        return true
    }

    /** Test button: popped ornaments are mended in three seconds. */
    fun fastForward() {
        val t = now()
        for (i in 0 until 4) if (brokenAt[i] != 0L && act[i] == Act.NONE) brokenAt[i] = t - BROKEN + 3000L
    }

    /** Time until something needs drawing without a tap (a popped ornament to mend), or -1. */
    fun nextWake(): Long {
        val t = now()
        val waits = (0 until 4).filter { brokenAt[it] != 0L && act[it] == Act.NONE }.map { BROKEN - (t - brokenAt[it]) }
        return waits.minOrNull()?.coerceAtLeast(0L) ?: -1L
    }

    /** Draws the row; true while something moves. */
    fun draw(c: Canvas, right: Float, top: Float, maxW: Float, maxH: Float): Boolean {
        val px = minOf(maxW / W, maxH / H).toInt()
        if (px < 1) return false
        val f = px.toFloat()
        val left = right - W * f
        val t = now()
        var moving = false
        for (i in 0 until 4) {
            var a = act[i]
            var dt = t - since[i]
            // Finished animations, and the mending of a popped ornament after two minutes
            val dur = when (a) {
                Act.SWING, Act.COLOR, Act.DROP -> ANIM
                Act.POP -> POP
                Act.FLICKER -> FLICKER
                Act.UP -> UP
                Act.DOWN -> DOWN
                Act.NONE -> 0L
            }
            if (a != Act.NONE && dt >= dur) {
                a = when (a) {
                    Act.UP -> Act.DOWN
                    else -> Act.NONE
                }
                if (a == Act.DOWN) brokenAt[i] = 0L
                act[i] = a
                since[i] = t
                dt = 0L
            }
            if (a == Act.NONE && brokenAt[i] != 0L && t - brokenAt[i] >= BROKEN) {
                a = Act.UP
                act[i] = a
                since[i] = t
                dt = 0L
            }
            if (a != Act.NONE) moving = true
            val ax = left + X[i] * f + f / 2
            var len = LEN[i] * f
            var angle = 0f
            var visible = true
            val p = dt / when (a) { Act.UP -> UP.toFloat(); Act.DOWN -> DOWN.toFloat(); else -> ANIM.toFloat() }
            when (a) {
                Act.SWING -> angle = 22f * kotlin.math.sin(p * 2f * Math.PI.toFloat() * 2.5f) * (1f - p)
                Act.DROP -> len += 22f * f * kotlin.math.sin(Math.PI.toFloat() * p)
                Act.UP -> { len -= (len + 8 * f) * p; if (len <= 0f) visible = false }
                Act.DOWN -> len = LEN[i] * f * p - 8 * f * (1f - p)
                else -> {}
            }
            c.save()
            c.clipRect(left - 10 * f, top, right + 10 * f, top + 60 * f)
            if (angle != 0f) c.rotate(angle, ax, top)
            if (len > 0f) c.drawRect(ax - f / 2, top, ax + f / 2, top + len, string)
            val ox = ax - 3.5f * f
            val oy = top + len
            val broken = brokenAt[i] != 0L && a != Act.DOWN && !(a == Act.POP && dt < POP / 3)
            if (visible) {
                if (broken) {
                    // Only the little bulb that was inside is left: socket, glass, bright centre, faint glow
                    val fl = if (a == Act.FLICKER) (if ((dt / 60) % 3 == 0L) 0.25f else if ((dt / 60) % 3 == 1L) 1f else 0.6f) else 1f
                    val bx = ax - 1.5f * f
                    paint.color = Color.parseColor("#fff2a8")
                    paint.alpha = (55 * fl).toInt()
                    c.drawCircle(ax, oy + 3f * f, 3.2f * f, paint)
                    BULB.forEachIndexed { r, row ->
                        row.forEachIndexed { q, ch ->
                            paint.color = when (ch) {
                                'g' -> Color.parseColor("#6b4420")
                                'G' -> Color.parseColor("#b08a2e")
                                'Y' -> Color.parseColor("#ffd27a")
                                'W' -> Color.WHITE
                                else -> return@forEachIndexed
                            }
                            paint.alpha = if (ch == 'Y' || ch == 'W') (255 * (0.35f + 0.65f * fl)).toInt() else 255
                            c.drawRect(bx + q * f, oy + r * f, bx + (q + 1) * f, oy + (r + 1) * f, paint)
                        }
                    }
                } else {
                    drawItem(c, i, ox, oy, f)
                }
            }
            hit[i].set(ax - 5 * f, top, ax + 5 * f, top + (LEN[i] + 8) * f)
            c.restore()
            // Sparkle around it, or the shards of a pop
            if (a == Act.SWING || a == Act.COLOR || a == Act.DROP) sparkle(c, ax, oy + 3.5f * f, f, dt)
            if (a == Act.POP) shards(c, i, ax, oy + 3.5f * f, f, dt)
        }
        return moving
    }

    private fun drawItem(c: Canvas, i: Int, x: Float, y: Float, f: Float) {
        val (m, sh) = COLORS[i][color[i]]
        val main = Color.parseColor(m)
        val shade = Color.parseColor(sh)
        val shape = if (i == 1) STAR else BAUBLE
        shape.forEachIndexed { r, row ->
            row.forEachIndexed { q, ch ->
                val col = when (ch) {
                    'K' -> Color.parseColor("#1a1410")
                    'G' -> Color.parseColor("#e8c15a")
                    'H' -> Color.WHITE
                    'M', 'C' -> main
                    'S' -> shade
                    else -> return@forEachIndexed
                }
                paint.color = if (i == 1 && ch == 'H') shade else col
                paint.alpha = 255
                c.drawRect(x + q * f, y + r * f, x + (q + 1) * f, y + (r + 1) * f, paint)
            }
        }
    }

    private fun sparkle(c: Canvas, cx: Float, cy: Float, f: Float, dt: Long) {
        if (dt > 1400) return
        for (k in 0 until 6) {
            val ph = ((dt / 260f + k * 0.37f) % 1f)
            val ang = Math.toRadians(k * 60.0 + 20.0)
            val d = f * (5f + 3f * ph)
            val x = cx + kotlin.math.cos(ang).toFloat() * d
            val y = cy + kotlin.math.sin(ang).toFloat() * d
            paint.color = if (k % 2 == 0) Color.WHITE else Color.parseColor("#fff2a8")
            paint.alpha = (255 * (1f - ph)).toInt()
            c.drawRect(x - f / 2, y - f * 1.5f, x + f / 2, y + f * 1.5f, paint)
            c.drawRect(x - f * 1.5f, y - f / 2, x + f * 1.5f, y + f / 2, paint)
        }
    }

    /** Glass shards flying out in all directions and falling, with a brief white flash at the start. */
    private fun shards(c: Canvas, i: Int, cx: Float, cy: Float, f: Float, dt: Long) {
        val a = (dt / POP.toFloat()).coerceIn(0f, 1f)
        val main = Color.parseColor(COLORS[i][color[i]].first)
        if (a < 0.15f) {
            paint.color = Color.WHITE
            paint.alpha = (200 * (1f - a / 0.15f)).toInt()
            c.drawCircle(cx, cy, f * (3f + 20f * a), paint)
        }
        for (k in 0 until 18) {
            val ang = Math.toRadians(k * 20.0 + (k % 3) * 7.0)
            val speed = 14f + (k * 7 % 5) * 4f
            val d = f * speed * (1f - (1f - a) * (1f - a))
            val x = cx + kotlin.math.cos(ang).toFloat() * d
            val y = cy + kotlin.math.sin(ang).toFloat() * d + a * a * f * 22f
            paint.color = when (k % 4) { 0 -> Color.WHITE; 1 -> Color.parseColor("#e6f3ff"); else -> main }
            paint.alpha = (255 * (1f - a * a)).toInt()
            // Shards of different shapes: a dot, a sliver lying down, a sliver standing up
            when (k % 3) {
                0 -> c.drawRect(x - f / 2, y - f / 2, x + f / 2, y + f / 2, paint)
                1 -> c.drawRect(x - f, y - f / 2, x + f, y + f / 2, paint)
                else -> c.drawRect(x - f / 2, y - f, x + f / 2, y + f, paint)
            }
        }
    }
}

fun drawOrnaments(c: Canvas, right: Float, top: Float, maxW: Float, maxH: Float) {
    val px = minOf(maxW / PixelArt.width(PixelArt.ORNAMENTS), maxH / PixelArt.height(PixelArt.ORNAMENTS)).toInt()
    if (px < 1) return
    PixelArt.draw(c, PixelArt.ORNAMENTS, right - PixelArt.width(PixelArt.ORNAMENTS) * px, top, px)
}

/** Two golden bells leaning against each other (mouths tilted into view), with a red bow, leaves and berries; in the header when there is room. */
class BellsView(ctx: Context) : View(ctx) {
    private val art = BellsArt()
    private val bmp = Bitmap.createBitmap(BellsArt.W, BellsArt.H, Bitmap.Config.ARGB_8888)
    private val bmpPaint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    private val dot = Paint().apply { isAntiAlias = false }
    private var ringAt = -1L
    private var taps = 0

    /** A note flying out of a bell, or a needle falling off a sprig; in art pixels, seconds. */
    private class Bit(var x: Double, var y: Double, val vx: Double, var vy: Double, val born: Long, val note: Int, val needle: BellsArt.Needle?)
    private val bits = ArrayList<Bit>()
    private val regrow = Runnable { art.regrow(); invalidate() }

    // A great tit now and then peeks out from behind the right sprig; a tap makes it hop onto the sprig,
    // and after a while it flies off
    private enum class BirdState { HIDDEN, PEEK, HOP, PERCH, FLY }
    private var bird = BirdState.HIDDEN
    private var birdAt = 0L
    private var birdSeed = 0
    private var flyDx = 0.0
    private var flyDy = 0.0
    /** When the bird sings its next notes (uptime ms), while it is out. */
    private val songs = ArrayList<Long>()
    private val rnd = java.util.Random()
    private val appear = Runnable { birdTo(BirdState.PEEK) }
    private val leaveRun = Runnable {
        when (bird) {
            BirdState.PEEK -> { birdTo(BirdState.HIDDEN); scheduleBird() }
            BirdState.PERCH -> birdTo(BirdState.FLY)
            else -> {}
        }
    }

    private companion object {
        val NOTES = arrayOf(
            arrayOf("..GG.", "..G.G", "..G..", "..G..", ".GG..", "GGG..", "GG..."),
            arrayOf("..GGGGG", "..G...G", "..G...G", "..G...G", ".GG..GG", "GGG.GGG", "GG..GG."),
            // The bird's: small
            arrayOf("..GG", "..G.", "..G.", "GGG.", "GG.."),
        )
        const val NOTE_LIFE = 1900L
        const val NEEDLE_LIFE = 1400L
        const val RISE = 600L
        const val PEEK_MS = 10_000L
        const val HOP_MS = 450L
        const val PERCH_MS = 10_000L
        const val FLY_MS = 2200L
        // Art positions: peeking behind the right sprig (hidden below [PEEK_CLIP]), perched on it
        const val PEEK_X = 53
        const val PEEK_Y = 4
        const val PEEK_CLIP = 13
        const val PERCH_X = 45
        const val PERCH_Y = 1
    }

    private fun scheduleBird(ms: Long = 120_000L + rnd.nextInt(180_001)) {
        removeCallbacks(appear)
        postDelayed(appear, ms)
    }

    private fun birdTo(s: BirdState) {
        bird = s
        birdAt = android.os.SystemClock.uptimeMillis()
        birdSeed = rnd.nextInt(10_000)
        removeCallbacks(leaveRun)
        songs.clear()
        if (s == BirdState.PEEK || s == BirdState.PERCH) {
            // A few notes at random moments while it is out
            val n = 2 + rnd.nextInt(3)
            for (i in 0 until n) songs.add(birdAt + 1200L + rnd.nextInt(7500))
            songs.sort()
        }
        when (s) {
            BirdState.PEEK -> postDelayed(leaveRun, PEEK_MS)
            BirdState.HOP -> postDelayed({ if (bird == BirdState.HOP) birdTo(BirdState.PERCH) }, HOP_MS)
            BirdState.PERCH -> postDelayed(leaveRun, PERCH_MS)
            BirdState.FLY -> {
                // Off in a random direction, mostly upwards
                val a = Math.toRadians(-165.0 + rnd.nextDouble() * 150.0)
                flyDx = Math.cos(a)
                flyDy = Math.sin(a)
                postDelayed({ if (bird == BirdState.FLY) { birdTo(BirdState.HIDDEN); scheduleBird() } }, FLY_MS)
            }
            BirdState.HIDDEN -> {}
        }
        invalidate()
    }

    /** Test button: the bird comes in three seconds, fallen needles grow back. */
    fun fastForward() {
        if (bird == BirdState.HIDDEN) scheduleBird(3000L)
        removeCallbacks(regrow)
        postDelayed(regrow, 3000L)
    }

    private fun hash(a: Int, b: Int): Double {
        var x = a * 374761393 + b * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        return ((x xor (x ushr 16)) and 0xffff) / 65536.0
    }

    /** Facing left or right [ms] into a pose: turns its head now and then. */
    private fun looking(ms: Long, startLeft: Boolean): Boolean {
        var t = 0L
        var left = startLeft
        var i = 0
        while (true) {
            t += 900L + (hash(birdSeed, i) * 1600).toLong()
            if (t > ms) return left
            left = !left
            i++
        }
    }

    /** The bird's pose in the art now (null when hidden or flying). */
    private fun birdPose(now: Long): BellsArt.Bird? {
        val ms = now - birdAt
        return when (bird) {
            BirdState.PEEK -> {
                val up = minOf(ms, PEEK_MS - ms).coerceAtLeast(0L)
                val rise = (up / RISE.toFloat()).coerceIn(0f, 1f)
                val bob = if ((ms / 200) % 9 == 4L) 1 else 0
                BellsArt.Bird(PEEK_X, PEEK_Y + bob + kotlin.math.round((1 - rise) * 9).toInt(), looking(ms, true), true, PEEK_CLIP)
            }
            BirdState.HOP -> {
                val a = (ms / HOP_MS.toFloat()).coerceIn(0f, 1f)
                val x = PEEK_X + (PERCH_X - PEEK_X) * a
                val y = PEEK_Y + (PERCH_Y - PEEK_Y) * a - 6 * 4 * a * (1 - a)
                BellsArt.Bird(kotlin.math.round(x).toInt(), kotlin.math.round(y).toInt(), true, false, wing = if (a < 0.7f) 1 else 0)
            }
            BirdState.PERCH -> {
                val bob = if ((ms / 180) % 11 == 3L) -1 else 0
                BellsArt.Bird(PERCH_X, PERCH_Y + bob, looking(ms, true), false)
            }
            else -> null
        }
    }

    init {
        scheduleBird()
    }

    /** Art pixel under ([x], [y]) in this view's coordinates (may lie below the view: the art reaches past it). */
    private fun artAt(x: Float, y: Float): Pair<Float, Float> {
        val px = maxOf(1, width / BellsArt.W)
        return ((x - (width - BellsArt.W * px) / 2f) / px) to (y / px)
    }

    private fun onBird(x: Float, y: Float): Boolean {
        val pose = birdPose(android.os.SystemClock.uptimeMillis()) ?: return false
        val (ax, ay) = artAt(x, y)
        return ax in pose.x - 3f..pose.x + BellsArt.BIRD_W + 3f && ay in pose.y - 3f..minOf(pose.y + BellsArt.BIRD_H, pose.clipY) + 3f
    }

    /** Whether ([x], [y]) is on the bells, sprigs, bow or bird (not their see-through gaps). */
    fun hits(x: Float, y: Float): Boolean {
        if (!isShown) return false
        if (onBird(x, y)) return true
        val (ax, ay) = artAt(x, y)
        for (dy in -1..1) for (dx in -1..1) {
            val q = kotlin.math.floor(ax).toInt() + dx
            val r = kotlin.math.floor(ay).toInt() + dy
            if (q in 0 until BellsArt.W && r in 0 until BellsArt.H && art.pixels[r * BellsArt.W + q] != 0) return true
        }
        return false
    }

    /**
     * A tap at ([x], [y]): on the bird it hops onto the sprig (or, already there, flies off); elsewhere the
     * bells ring: they swing and knock together, notes fly out, a couple of needles drop.
     */
    fun tap(x: Float, y: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        if (onBird(x, y)) {
            if (bird == BirdState.PEEK) birdTo(BirdState.HOP) else if (bird == BirdState.PERCH) birdTo(BirdState.FLY)
            return
        }
        ringAt = now
        taps++
        val sw = bellSwing(0.0)
        for (i in 0 until 4) {
            val left = i % 2 == 0
            val m = art.mouth(left, if (left) sw[0] else sw[1])
            val side = if (left) -1.0 else 1.0
            bits.add(Bit(m[0], m[1] - 4, side * (4.0 + 3 * i), -(15.0 + 4 * (i % 3)), now + i * 320L, i % 2, null))
        }
        for (nd in art.drop(2, taps)) bits.add(Bit(nd.midX, nd.midY, (nd.midX - 32) * 0.12, -4.0, now + 120, -1, nd))
        removeCallbacks(regrow)
        postDelayed(regrow, 2 * 60_000L)
        invalidate()
    }


    override fun onDetachedFromWindow() {
        removeCallbacks(regrow)
        removeCallbacks(appear)
        removeCallbacks(leaveRun)
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (bird == BirdState.HIDDEN) scheduleBird()
    }

    override fun onDraw(c: Canvas) {
        // As wide as the view; the art may reach below it over the cards' edges
        val px = width / BellsArt.W
        if (px < 1) return
        val now = android.os.SystemClock.uptimeMillis()
        val t = if (ringAt < 0) -1.0 else (now - ringAt) / 1000.0
        val sw = bellSwing(t)
        // The sprigs shiver for a moment
        val shake = if (t in 0.0..0.5 && ((t * 24).toInt() % 2 == 1)) 1 else 0
        val pose = birdPose(now)
        art.render(sw[0], sw[1], sw[2], sw[3], shake, pose)
        // The bird sings: small notes from its beak
        if (pose != null && songs.isNotEmpty() && now >= songs[0]) {
            songs.removeAt(0)
            val left = pose.flip
            val bx = pose.x + if (left) -1.0 else BellsArt.BIRD_W.toDouble()
            bits.add(Bit(bx, pose.y - 2.0, if (left) -5.0 else 5.0, -11.0, now, 2, null))
        }
        bmp.setPixels(art.pixels, 0, BellsArt.W, 0, 0, BellsArt.W, BellsArt.H)
        val ox = ((width - BellsArt.W * px) / 2).toFloat()
        val oy = 0f
        val f = px.toFloat()
        c.drawBitmap(bmp, null, android.graphics.RectF(ox, oy, ox + BellsArt.W * f, oy + BellsArt.H * f), bmpPaint)
        // Notes and falling needles; they may fly out of the view (its parents do not clip)
        val it = bits.iterator()
        while (it.hasNext()) {
            val b = it.next()
            val age = (now - b.born) / 1000.0
            if (age < 0) continue
            val life = if (b.needle != null) NEEDLE_LIFE else NOTE_LIFE
            if (age * 1000 > life) { it.remove(); continue }
            val fade = (((life / 1000.0) - age) / 0.6).coerceIn(0.0, 1.0)
            if (b.needle != null) {
                val nd = b.needle
                val x = b.x + b.vx * age
                val y = b.y + b.vy * age + 30 * age * age
                val ang = nd.angle + age * 5 * (if (b.vx < 0) -1 else 1)
                dot.color = nd.color
                dot.alpha = (255 * fade).toInt()
                for (k in -1..1) {
                    val qx = kotlin.math.floor(x + k * kotlin.math.cos(ang) * 1.2).toFloat()
                    val qy = kotlin.math.floor(y + k * kotlin.math.sin(ang) * 1.2).toFloat()
                    c.drawRect(ox + qx * f, oy + qy * f, ox + (qx + 1) * f, oy + (qy + 1) * f, dot)
                }
            } else {
                val x = b.x + b.vx * age + 2.0 * kotlin.math.sin(age * 7)
                val y = b.y + b.vy * age
                val glyph = NOTES[b.note]
                val gx = kotlin.math.floor(x).toFloat()
                val gy = kotlin.math.floor(y).toFloat()
                val colors = if (b.note == 2) listOf(1 to Color.parseColor("#1c2430"), 0 to Color.parseColor("#e8f0ff"))
                else listOf(1 to Color.parseColor("#3a2606"), 0 to Color.parseColor("#ffe08a"))
                for ((layer, color) in colors) {
                    dot.color = color
                    dot.alpha = (255 * fade).toInt()
                    for ((r, row) in glyph.withIndex()) for ((q, ch) in row.withIndex()) {
                        if (ch == '.') continue
                        val qx = gx + q + layer
                        val qy = gy + r + layer
                        c.drawRect(ox + qx * f, oy + qy * f, ox + (qx + 1) * f, oy + (qy + 1) * f, dot)
                    }
                }
            }
        }
        // Flying off: out past the view's edges, wings beating
        if (bird == BirdState.FLY) {
            val ft = (now - birdAt) / 1000.0
            val d = 25 * ft + 70 * ft * ft
            val x = PERCH_X + flyDx * d
            val y = PERCH_Y + flyDy * d + 2 * kotlin.math.sin(ft * 14)
            val fade = ((FLY_MS / 1000.0 - ft) / 0.5).coerceIn(0.0, 1.0)
            val pose = BellsArt.Bird(kotlin.math.round(x).toInt(), kotlin.math.round(y).toInt(), flyDx < 0, false, wing = if ((now / 70) % 2 == 0L) 1 else 2)
            dot.alpha = 255
            art.birdPixels(pose) { qx, qy, col ->
                dot.color = col
                dot.alpha = (255 * fade).toInt()
                c.drawRect(ox + qx * f, oy + qy * f, ox + (qx + 1) * f, oy + (qy + 1) * f, dot)
            }
        }
        if (bits.isNotEmpty() || t in 0.0..3.6 || bird != BirdState.HIDDEN) postInvalidateOnAnimation()
    }
}

/** A Santa hat on the clock. */
class SantaHatView(ctx: Context) : View(ctx) {
    override fun onDraw(c: Canvas) {
        val px = minOf(width / PixelArt.width(PixelArt.HAT), height / PixelArt.height(PixelArt.HAT))
        if (px >= 1) PixelArt.draw(c, PixelArt.HAT, 0f, 0f, px)
    }
}

/**
 * Santa in his sleigh pulled by a reindeer, for the empty bottom of the lunch panel.
 * Easter eggs: a tap on the sleigh ([onSantaTap]); a tap on the reindeer sends it running off to the
 * right with the rein ([onDeerRun]), and five minutes later a new one walks up from the bottom edge to
 * the sleigh and on to its place, the rein following it. Draws outside its bounds: the parents must not clip.
 */
class SleighView(ctx: Context) : View(ctx) {
    private val rein = Paint().apply { color = Theme.SILVER }
    /** Gets the top of Santa's head and whether the reindeer is in its place. */
    var onSantaTap: ((Float, Float, Boolean) -> Unit)? = null
    var onDeerRun: ((Float, Float) -> Unit)? = null
    private var sleigh = android.graphics.RectF()
    private var deer = android.graphics.RectF()
    private var head = android.graphics.PointF()

    private enum class Deer { HERE, RUNNING, TOP, GONE, RISING, WALKING }

    /** Test button: a runaway reindeer comes back in three seconds. */
    fun fastForward() {
        if (state != Deer.GONE) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ set(Deer.RISING) }, 3000L)
    }

    /** The reindeer is in its place. */
    val deerHere get() = state == Deer.HERE

    /** The dog chases it: the reindeer runs off as if tapped. */
    fun flee() {
        if (state != Deer.HERE) return
        set(Deer.RUNNING)
        handler.postDelayed({ onDeerRun?.invoke(head.x, head.y) }, 450)
    }

    /** Where the reindeer stands (this view's coordinates) and its art pixel size. */
    val deerRect get() = android.graphics.RectF(deer)
    var deerPx = 1
        private set
    private var state = Deer.HERE
    private var since = 0L
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private companion object {
        const val RUN_MS = 1700L
        /** Along the top of the screen, right to left, over the buttons. */
        const val TOP_MS = 3200L
        const val CLIMB_MS = 1100L
        const val AWAY_MS = 5 * 60_000L
        // An unhurried trot back
        const val RISE_MS = 4800L
        const val WALK_MS = 5200L
        const val STEP_MS = 300L
    }

    private fun set(s: Deer) {
        state = s
        since = android.os.SystemClock.uptimeMillis()
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val gap = 6
        val sw = PixelArt.width(PixelArt.SLEIGH)
        val dw = PixelArt.width(PixelArt.REINDEER)
        val totalW = sw + gap + dw
        val totalH = maxOf(PixelArt.height(PixelArt.SLEIGH), PixelArt.height(PixelArt.REINDEER))
        val px = minOf(width / totalW, height / totalH)
        if (px < 1) return
        val f = px.toFloat()
        deerPx = px
        val x0 = ((width - totalW * px) / 2).toFloat()
        val y0 = ((height - totalH * px) / 2).toFloat()
        val home = x0 + (sw + gap) * px
        val bowX = x0 + 25 * f
        val bowY = y0 + 9.5f * f
        rein.strokeWidth = f
        val t = android.os.SystemClock.uptimeMillis() - since
        val loc = IntArray(2)
        getLocationInWindow(loc)
        val screenW = rootView.width.toFloat()
        val screenH = rootView.height.toFloat()
        var deerX = home
        var deerY = y0
        var frameB = false
        var reinFromSleigh = true
        var showDeer = true
        var mirror = false
        var tilt = 0f
        when (state) {
            Deer.HERE -> {}
            Deer.RUNNING -> {
                val a = (t / RUN_MS.toFloat()).coerceAtMost(1f)
                val dist = screenW - loc[0] - home + dw * f + 20 * f
                deerX = home + dist * a * a
                deerY = y0 - kotlin.math.abs(kotlin.math.sin(t / 70.0)).toFloat() * 2 * f
                frameB = (t / 90) % 2 == 1L
                tilt = if (frameB) -5f else 4f
                reinFromSleigh = false
                if (a >= 1f) set(Deer.TOP)
            }
            Deer.TOP -> {
                // Gallop from beyond the right edge to beyond the left along the top, bounding up and down
                // A moment out of sight while it climbs up the edge, then along the top
                if (t < CLIMB_MS) showDeer = false
                val a = ((t - CLIMB_MS) / TOP_MS.toFloat()).coerceIn(0f, 1f)
                val fromX = screenW - loc[0] + 10 * f
                val toX = -loc[0] - dw * f - 30 * f
                deerX = fromX + (toX - fromX) * a
                val topY = -loc[1] + 14 * f
                deerY = topY - kotlin.math.abs(kotlin.math.sin(t / 110.0)).toFloat() * 6 * f
                frameB = (t / 110) % 2 == 1L
                tilt = (kotlin.math.cos(t / 110.0) * 7).toFloat()
                mirror = true
                reinFromSleigh = false
                if (t >= CLIMB_MS + TOP_MS) {
                    set(Deer.GONE)
                    handler.postDelayed({ set(Deer.RISING) }, AWAY_MS)
                }
            }
            Deer.GONE -> showDeer = false
            Deer.RISING -> {
                val a = (t / RISE_MS.toFloat()).coerceAtMost(1f)
                val startY = screenH - loc[1] + 4 * f
                deerX = x0 + 6 * f
                deerY = startY + (y0 - startY) * a - trot(t, f)
                frameB = (t / STEP_MS) % 2 == 1L
                reinFromSleigh = false
                if (a >= 1f) set(Deer.WALKING)
            }
            Deer.WALKING -> {
                val a = (t / WALK_MS.toFloat()).coerceAtMost(1f)
                deerX = x0 + 6 * f + (home - x0 - 6 * f) * a
                deerY = y0 - if (a < 1f) trot(t, f) else 0f
                frameB = (t / STEP_MS) % 2 == 1L && a < 1f
                if (a >= 1f) {
                    SantaLines.reset()
                    set(Deer.HERE)
                }
            }
        }
        // Snow under and around the sleigh and the reindeer's place
        val ground = y0 + totalH * f
        val cols = ((home + dw * f - x0) / f).toInt() + 8
        for (i in -4 until cols) {
            val fi = i.toFloat()
            var hv = 1.4f + 0.5f * kotlin.math.sin(fi / 5.1f) + 0.3f * kotlin.math.sin(fi / 2.2f + 0.8f)
            hv = minOf(hv, (minOf(i + 4, cols - 1 - i)) * 0.7f + 0.3f)
            val hgt = kotlin.math.round(hv).toInt()
            if (hgt <= 0) continue
            val x = x0 + i * f
            c.drawRect(x, ground - hgt * f, x + f, ground, snowPaint)
            c.drawRect(x, ground, x + f, ground + f, snowShade)
        }
        PixelArt.draw(c, PixelArt.SLEIGH, x0, y0, px)
        if (showDeer) {
            val dh = PixelArt.height(PixelArt.REINDEER) * f
            val cx = deerX + dw * f / 2
            val cy = deerY + dh / 2
            if (reinFromSleigh && state != Deer.RISING) {
                c.drawLine(bowX, bowY, deerX + 16 * f, deerY + 10.5f * f, rein)
            }
            c.save()
            if (mirror) c.scale(-1f, 1f, cx, cy)
            if (tilt != 0f) c.rotate(tilt, cx, cy + dh / 3)
            // Rein trailing behind a running reindeer
            if (!reinFromSleigh && state != Deer.RISING) {
                c.drawLine(deerX + 16 * f, deerY + 10.5f * f, deerX - 4 * f, deerY + 14f * f, rein)
            }
            PixelArt.draw(c, if (frameB) PixelArt.REINDEER_B else PixelArt.REINDEER, deerX, deerY, px)
            c.restore()
        }
        sleigh.set(x0, y0, x0 + sw * px, y0 + PixelArt.height(PixelArt.SLEIGH) * px)
        deer.set(home, y0, home + dw * px, y0 + PixelArt.height(PixelArt.REINDEER) * px)
        head.set(x0 + 12 * f, y0)
        if (state != Deer.HERE && state != Deer.GONE) postInvalidateOnAnimation()
    }

    private val snowPaint = Paint().apply { color = Color.parseColor("#f7f3e6") }
    private val snowShade = Paint().apply { color = Color.parseColor("#c9d6e0") }

    /** Small bob of a trot, one art pixel, in step with the legs. */
    private fun trot(t: Long, f: Float) = if ((t / STEP_MS) % 2 == 1L) f else 0f

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (sleigh.isEmpty) return false
        val onSleigh = onSantaTap != null && sleigh.contains(e.x, e.y)
        val onDeer = state == Deer.HERE && deer.contains(e.x, e.y)
        return when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> onSleigh || onDeer
            android.view.MotionEvent.ACTION_UP -> {
                if (onDeer) {
                    set(Deer.RUNNING)
                    handler.postDelayed({ onDeerRun?.invoke(head.x, head.y) }, 450)
                } else if (onSleigh) {
                    onSantaTap?.invoke(head.x, head.y, state == Deer.HERE)
                }
                true
            }
            else -> true
        }
    }
}

/**
 * Speech bubble with [text]; its tail points down to its own bottom left area. Sized to the text.
 * [tailX] tells where along the bottom the tail tip is (pixels from the left).
 */
class SpeechBubbleView(
    ctx: Context, text: String, textPx: Float, private val unit: Float, maxTextWidth: Float = Float.MAX_VALUE,
) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#f7f3e6") }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1a1410")
        style = Paint.Style.STROKE
        strokeWidth = unit * 2.5f
        strokeJoin = Paint.Join.ROUND
    }
    private val ink = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8e1525")
        textSize = textPx
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val pad = unit * 16f
    val tail = unit * 14f
    /** As wide as the text needs (wrapped at [maxTextWidth]); the tail is a fixed distance from the right end. */
    private val layout: android.text.StaticLayout = run {
        val want = kotlin.math.ceil(ink.measureText(text)).toInt()
        android.text.StaticLayout.Builder
            .obtain(text, 0, text.length, ink, minOf(want, maxTextWidth.toInt()).coerceAtLeast(1))
            .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1.05f)
            .build()
    }
    private val textW = maxOf((0 until layout.lineCount).maxOf { layout.getLineWidth(it) }, unit * 60f)
    val bubbleW = textW + 2 * pad
    /** Tail near the right end: the bubble opens to the left of Santa, where there is room. */
    val tailX get() = bubbleW - pad - unit * 22f
    val bubbleH = layout.height + 2 * pad * 0.75f

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension((bubbleW + edge.strokeWidth * 2).toInt() + 1, (bubbleH + tail + edge.strokeWidth * 2).toInt() + 1)
    }

    override fun onDraw(c: Canvas) {
        val o = edge.strokeWidth
        val r = unit * 14f
        val path = Path().apply {
            addRoundRect(android.graphics.RectF(o, o, o + bubbleW, o + bubbleH), r, r, Path.Direction.CW)
            val tx = o + tailX
            moveTo(tx - unit * 6f, o + bubbleH - 1)
            lineTo(tx, o + bubbleH + tail)
            lineTo(tx + unit * 12f, o + bubbleH - 1)
            close()
        }
        path.fillType = Path.FillType.WINDING
        c.drawPath(path, fill)
        c.drawPath(path, edge)
        // Cover the stroke where the tail joins the bubble
        c.drawRect(o + tailX - unit * 4f, o + bubbleH - o * 1.5f, o + tailX + unit * 10f, o + bubbleH + o * 0.5f, fill)
        c.save()
        c.translate(o + pad + (textW - layout.width) / 2f, o + pad * 0.75f)
        layout.draw(c)
        c.restore()
    }
}

/**
 * What Santa says when the reindeer has run off: one at random, none again before all have been said.
 * The deck is shuffled anew when the reindeer is back.
 */
object SantaLines {
    val LINES = listOf(
        "Nyt meni joulumieli",
        "Taitaa lahjat myöhästyä",
        "Pitääkö alkaa työntää",
        "Tiesin, että näin vielä käy",
        "Olisi pitänyt panostaa ja laittaa kaksi poroa",
        "Ensi vuonna otan moottorikelkan",
        "Ei tämä reki itsestään liiku",
        "Joka joulu sama juttu",
        "Muori ei tule uskomaan tätä",
        "Tontut naureskelee tälle vielä",
        "Kuka jätti portin auki?",
        "Joku antoi sille taas sokeria",
        "Kartta on, poroa ei",
        "Lahjat eivät jaa itseään",
        "Selkä ei kestä vetää tätä",
        "Tämä ei ollut suunnitelmassa",
        "Kuinka pitkälle se juoksee?",
        "No niin. Odotellaan.",
        "Ja minä kun luulin sitä kiltiksi",
        "Petteri siirtyy tuhmien listalle",
        "Pitäisi kai soittaa tonttulaan",
        "Kello käy ja lahjat odottaa",
        "Hyvä, että edes reki jäi",
        "Ensi kerralla tuplasolmu",
        "Ei tätä pukkikoulussa opetettu",
        "Lapset odottaa ja minä istun",
        "Onneksi on termospullo",
        "Missähän se nyt laukkaa",
        "Pitkä joulu tästä tulee",
        "Taidan kävellä loppumatkan",
        "Ehkä se tulee takaisin itse",
        "Ohjakset vei mennessään",
        "Koko vuoden valmistelut hukkaan",
        "Ja vielä jouluaattona",
        "Tontut, tänne apuun!",
        "Kai tähän on vakuutus?",
        "Tämä jää kyllä tarinoihin",
        "Saisinko vähän apua?",
        "Ennen porot pysyivät aisoissa",
        "Joulupuuro jäähtyy tällä menolla",
        "Tänä vuonna lahjat tulee postissa",
        "Jos istun hiljaa, ehkä se palaa",
        "Yritetään pitää mieli korkealla",
        "Kuuluuko kulkusta? Ei kuulu.",
        "Rekikin näyttää pettyneeltä",
        "No, ainakin on rauhallista",
        "Lunta riittää, poroja ei",
        "Tämäkin vielä nähtiin",
        "Mihin minä tämän lahjasäkin vien?",
        "Hyvää joulua vaan kaikille",
        "Alan kyllä Pakkasukoksi",
        "Huomenna taitaa olla paistia",
        "Ei taida tästä olla joululaulua",
        "Aion syyttää aikavyöhykkeitä",
        "Joulun taika on hetken tauolla",
        "Ei näin kohdella vanhaa miestä",
        "Tähän ei auta edes piparkakku",
        "Tästä tulee tontuille opetusvideo",
        "Poro sai lomaa, minä en",
        "Kenen idea oli juosta?",
        "Kohta saan ottaa sukset",
        "Taitaa olla aika soittaa taksi",
        "Huomenna pidetään kehityskeskustelu",
        "Muistakaa: tämä ei ole minun vikani",
        "Kiltit lapset, odottakaa hetki",
        "Kyllä tästä vielä noustaan",
        "Kuka nyt vetää lahjasäkkiä?",
        "Ja minulla oli niin hyvä aikataulu",
        "Porokin tarvitsee joskus omaa aikaa",
        "Revontulet ainakin näkyvät",
    )
    private val deck = ArrayList<String>()

    fun next(): String {
        if (deck.isEmpty()) deck += LINES.shuffled()
        return deck.removeAt(deck.size - 1)
    }

    fun reset() = deck.clear()
}

/** A short puff of pixel snow around its centre; removes itself when done. */
class SnowPuffView(ctx: Context, private val unit: Float) : View(ctx) {
    private val paint = Paint()
    private val colors = intArrayOf(Color.parseColor("#f7f3e6"), Color.WHITE, Color.parseColor("#c9d6e0"))
    private var t = 0f
    private val n = 14

    fun play() {
        val a = android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(520)
        a.interpolator = android.view.animation.DecelerateInterpolator()
        a.addUpdateListener { t = it.animatedValue as Float; invalidate() }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                (parent as? android.view.ViewGroup)?.removeView(this@SnowPuffView)
            }
        })
        a.start()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height * 0.7f
        val u = maxOf(2f, kotlin.math.round(unit * 2f))
        for (i in 0 until n) {
            // Fan out sideways and up, a little down
            val ang = Math.toRadians(200.0 + i * (140.0 / (n - 1))).toFloat()
            val dist = (0.55f + (i * 37 % 10) / 22f) * width * 0.45f * t
            val x = cx + kotlin.math.cos(ang) * dist
            val y = cy + kotlin.math.sin(ang) * dist * 0.6f + t * t * unit * 10f
            paint.color = colors[i % colors.size]
            paint.alpha = ((1f - t) * 255).toInt()
            c.drawRect(x - u / 2, y - u / 2, x + u / 2, y + u / 2, paint)
        }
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

/** Tinsel garland (gold or silver) in the gap between two cards. */
class TinselView(ctx: Context, gold: Boolean) : View(ctx) {
    private val colors = (if (gold) listOf("#e8c15a", "#fff2a8", "#b08a2e", "#e8c15a", "#ffffff")
        else listOf("#c9d1d9", "#ffffff", "#8c96a0", "#c9d1d9", "#e6ecf2")).map { Color.parseColor(it) }
    private val paint = Paint()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val u = maxOf(2f, kotlin.math.round(h / 7f))
        val swags = maxOf(3, (w / (h * 9f)).toInt())
        var x = 0f
        var i = 0
        while (x < w) {
            val cy = h / 2 + kotlin.math.sin(x / w * Math.PI.toFloat() * 2 * swags) * h * 0.12f
            for (k in -2..2) {
                val hash = ((i * 73856093) xor ((k + 5) * 19349663)) and 0xffff
                if (kotlin.math.abs(k) == 2 && hash % 3 == 0) continue
                paint.color = colors[hash % colors.size]
                val yy = cy - u / 2 + k * u * 0.8f + ((hash shr 4) % 3 - 1) * u * 0.4f
                c.drawRect(x, yy, x + u, yy + u, paint)
            }
            x += u
            i++
        }
    }
}

/** Red and white candy-cane stripe along the bottom edge of the screen. */
class CandyCaneView(ctx: Context) : View(ctx) {
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.RED }
    private val cream = Paint().apply { color = Color.parseColor("#f7f3e6") }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        // drawRect, not drawColor: with the snow caps on, the parents do not clip, and drawColor would
        // fill the whole screen
        c.drawRect(0f, 0f, width.toFloat(), h, cream)
        val step = h * 2.2f
        var x = -h
        c.save()
        c.clipRect(0f, 0f, width.toFloat(), h)
        while (x < width + h) {
            c.drawPath(Path().apply {
                moveTo(x, h); lineTo(x + h, 0f); lineTo(x + h + step / 2, 0f); lineTo(x + step / 2, h); close()
            }, red)
            x += step
        }
        c.restore()
    }
}

/**
 * Pixel snow cap for a card or button (Christmas theme): an uneven drift on the top edge that covers
 * the red border, overhangs the corners and drips a little down the sides. It reaches at most
 * [maxInside] below the top edge, so the content stays clear. [insetTop] / [insetH] move the cap
 * onto the visible shape when the drawable's bounds are larger (button backgrounds are inset).
 * Draws outside its bounds, so the parents must not clip their children.
 */
class SnowCapDrawable(
    private val u: Float,
    private val maxInside: Float,
    private val radius: Float,
    private val insetTop: Float = 0f,
    private val insetH: Float = 0f,
) : android.graphics.drawable.Drawable() {
    private val snow = Paint().apply { color = Color.parseColor("#f7f3e6") }
    private val shade = Paint().apply { color = Color.parseColor("#c9d6e0") }
    private val sparkle = Paint().apply { color = Color.WHITE }

    /** On the card; sliding off and falling; gone; snowing back on. */
    private enum class St { ON, FALLING, GONE, FILLING }
    private var st = St.ON
    private var since = 0L
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val refill = Runnable { begin(St.FILLING) }

    private companion object {
        const val SETTLE_MS = 260L
        const val FALL_MS = 1000L
        const val REFILL_MS = 2 * 60_000L
        const val FILL_MS = 4500L
        const val FLAKES = 260
    }

    /** One column of snow pixels: [drip] columns hang down the card's sides and grow from the top. */
    private class Col(val x: Float, val top: Float, val bottom: Float, val sparkle: Boolean, val drip: Boolean)

    private fun snap(v: Float) = kotlin.math.round(v / u) * u

    private fun hash(a: Int, b: Int): Float {
        var x = a * 374761393 + b * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        return ((x xor (x ushr 16)) and 0xffff) / 65536f
    }

    /** The cap as columns of snow pixels, for the current bounds. */
    private fun columns(): List<Col> {
        val b = bounds
        val x0 = b.left + insetH
        val x1 = b.right - insetH
        val y0 = b.top + insetTop
        val r = radius
        val inside = maxInside / u
        val n = ((x1 - x0) / u).toInt()
        val out = ArrayList<Col>()
        // Drift on the top edge: smooth lumps, following the rounded corners and draping over them
        for (i in -1..n) {
            val x = x0 + i * u + u / 2
            val dx = minOf(x - x0, x1 - x)
            var edge = y0
            var below = 1f + (inside - 1f) * (0.5f + 0.5f * kotlin.math.sin(x / (14.5f * u) + 0.7f))
            if (dx < r) {
                val t = maxOf(0f, dx)
                edge = y0 + r - kotlin.math.sqrt(maxOf(0f, r * r - (r - t) * (r - t)))
                below += (r - dx) / u * 0.45f
            }
            val above = 2.6f + 1.2f * kotlin.math.sin(x / (18.5f * u)) + 0.6f * kotlin.math.sin(x / (6.5f * u) + 1.3f)
            out.add(Col(x0 + i * u, snap(edge - above * u), snap(edge + below * u), (i * 7) % 23 == 0, false))
        }
        // Drips down the sides, on the border line
        for ((x, len) in listOf(x0 - u to 10, x0 to 6, x0 + u to 2, x1 to 7, x1 - u to 3)) {
            out.add(Col(x, snap(y0 + r * 0.3f), snap(y0 + r + len * u), false, true))
        }
        return out
    }

    /** Draws [count] pixels of a column (all if negative): from its bottom up, or for drips from the top down. */
    private fun column(c: Canvas, col: Col, dx: Float = 0f, dy: Float = 0f, count: Int = -1, crumble: Float = 0f, seed: Int = 0) {
        val total = kotlin.math.round((col.bottom - col.top) / u).toInt()
        val k = if (count < 0) total else minOf(count, total)
        if (k <= 0) return
        val first = if (col.drip) 0 else total - k
        for (j in first until first + k) {
            val y = col.top + j * u
            val p = if (j == total - 1) shade else if (col.sparkle && j == 0 && k == total) sparkle else snow
            var ox = dx
            var oy = dy
            if (crumble > 0f) {
                // Breaking up: some bits drop out, the rest spread a little
                if (hash(seed * 131 + j, 7) < crumble * 0.45f) continue
                ox += (hash(seed + j * 17, 3) - 0.5f) * crumble * 6 * u
                oy += hash(seed * 7 + j, 5) * crumble * 10 * u
            }
            c.drawRect(col.x + ox, y + oy, col.x + ox + u, y + oy + u, p)
        }
    }

    /** How far column [i] of [n] sinks before the cap falls: the cap is in 3–5 parts, each 2–4 pixels. */
    private fun sink(i: Int, n: Int): Float {
        if (cols0 != n) {
            cols0 = n
            parts = 3 + (hash(n, 21) * 3).toInt()
        }
        val part = (i * parts / maxOf(1, n)).coerceIn(0, parts - 1)
        return (2 + (hash(part + n, 22) * 3).toInt().coerceAtMost(2)) * u
    }
    private var cols0 = -1
    private var parts = 4

    /** An intact cap can be knocked off. */
    val intact get() = st == St.ON

    /** Where a tap knocks the snow off: round the card's top edge (this drawable's coordinates). */
    fun hitRect(): android.graphics.RectF {
        val b = bounds
        return android.graphics.RectF(b.left + insetH - u, b.top + insetTop - 6 * u, b.right - insetH + u, b.top + insetTop + minOf(maxInside, 6 * u))
    }

    /** The whole cap slides off at once, like snow off a roof; it snows back on after two minutes. */
    fun knock() {
        if (st != St.ON) return
        begin(St.FALLING)
        handler.removeCallbacks(refill)
        handler.postDelayed(refill, REFILL_MS)
    }

    /** Test button: the new snow comes in three seconds. */
    fun fastForward() {
        if (st != St.GONE && st != St.FALLING) return
        handler.removeCallbacks(refill)
        handler.postDelayed(refill, 3000L)
    }

    private fun begin(s: St) {
        st = s
        since = android.os.SystemClock.uptimeMillis()
        invalidateSelf()
    }

    override fun draw(c: Canvas) {
        val t = android.os.SystemClock.uptimeMillis() - since
        val cols = columns()
        when (st) {
            St.ON -> for (col in cols) column(c, col)
            St.GONE -> return
            St.FALLING -> {
                if (t < SETTLE_MS) {
                    // It gives first: a few parts, each sinking its own 2–4 pixels
                    val k = t.toFloat() / SETTLE_MS
                    for ((i, col) in cols.withIndex()) column(c, col, dy = sink(i, cols.size) * k * k)
                } else {
                    // Then drops in chunks a few columns wide, each a moment apart, breaking up as it falls
                    var chunk = 0
                    var left = 0
                    for ((i, col) in cols.withIndex()) {
                        if (left == 0) { chunk++; left = 3 + (hash(chunk, 1) * 4).toInt() }
                        left--
                        val delay = hash(chunk, 2) * 0.09f + (if (col.drip) 0.05f else 0f)
                        val tt = ((t - SETTLE_MS) / 1000f - delay).coerceAtLeast(0f)
                        val alpha = (1f - (tt - 0.4f) / 0.35f).coerceIn(0f, 1f)
                        if (alpha <= 0f) continue
                        val drift = (hash(chunk, 4) - 0.5f) * 14 * u
                        val dy = sink(i, cols.size) + 0.5f * 500 * u * tt * tt
                        snow.alpha = (255 * alpha).toInt(); shade.alpha = snow.alpha; sparkle.alpha = snow.alpha
                        column(c, col, drift * tt, dy, crumble = ((tt - 0.12f) / 0.4f).coerceIn(0f, 1f), seed = i)
                    }
                    snow.alpha = 255; shade.alpha = 255; sparkle.alpha = 255
                }
                if (t > SETTLE_MS + FALL_MS) { st = St.GONE; return }
                invalidateSelf()
            }
            St.FILLING -> {
                val b = bounds
                val x0 = b.left + insetH
                val x1 = b.right - insetH
                val p = t.toFloat() / FILL_MS
                // The layer builds up evenly, a little unevenly column by column
                for ((i, col) in cols.withIndex()) {
                    val full = kotlin.math.round((col.bottom - col.top) / u).toInt()
                    val k = (full * ((p - 0.15f) / 0.7f * (0.85f + 0.3f * hash(i, 31)))).toInt().coerceIn(0, full)
                    column(c, col, count = k)
                }
                // Snowfall drifting down to the right over the card, thinning out towards its sides and top
                val fall = 70 * u
                val top = b.top + insetTop - fall
                for (q in 0 until FLAKES) {
                    val h1 = hash(q, 41)
                    val vy = 38 * u * (0.8f + 0.4f * hash(q, 42))
                    val vx = 0.4f * vy
                    val flight = fall / vy
                    val start = h1 * (FILL_MS / 1000f - 0.6f - flight).coerceAtLeast(0.5f)
                    val age = t / 1000f - start
                    if (age < 0 || age > flight) continue
                    // Where it lands: across the card with soft edges
                    val lx = x0 - 10 * u + hash(q, 43) * (x1 - x0 + 20 * u)
                    val inside = minOf(lx - (x0 - 10 * u), (x1 + 10 * u) - lx) / (22 * u)
                    if (hash(q, 44) > inside.coerceIn(0f, 1f)) continue
                    val x = lx - vx * (flight - age) + kotlin.math.sin(age * 5 + q) * u
                    val y = top + vy * age
                    val fade = minOf(1f, (y - top) / (18 * u))
                    snow.alpha = (255 * fade * (0.7f + 0.3f * hash(q, 45))).toInt()
                    val sx = snap(x)
                    val sy = snap(y)
                    c.drawRect(sx, sy, sx + u, sy + u, snow)
                    if (hash(q, 46) > 0.7f) c.drawRect(sx + u, sy, sx + 2 * u, sy + u, snow)
                }
                snow.alpha = 255
                if (t >= FILL_MS) { st = St.ON; invalidateSelf(); return }
                invalidateSelf()
            }
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * Chimney smoke over the whole main view (topmost, does not take touches). Each [puff] starts a plume
 * of chunky pixel clouds that rise, drift right, grow and fade. Levels: 3 large (spreads over the cards
 * above), 2 medium, 1 a small breath.
 */
class SmokeOverlayView(ctx: Context, private val unit: Float) : View(ctx) {
    private class Plume(val x: Float, val y: Float, val level: Int, val start: Long)
    private val plumes = ArrayList<Plume>()
    private val paint = Paint()
    /** Soot near the chimney, turning gradually lighter grey as the smoke rises and thins. */
    private val soot = Color.parseColor("#141414")
    private val pale = Color.parseColor("#dde1e4")

    private fun grey(t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val s = k * k * (3f - 2f * k)
        return Color.rgb(
            (Color.red(soot) + (Color.red(pale) - Color.red(soot)) * s).toInt(),
            (Color.green(soot) + (Color.green(pale) - Color.green(soot)) * s).toInt(),
            (Color.blue(soot) + (Color.blue(pale) - Color.blue(soot)) * s).toInt(),
        )
    }

    init {
        isClickable = false
        isFocusable = false
    }

    fun puff(x: Float, y: Float, level: Int) {
        plumes += Plume(x, y, level, android.os.SystemClock.uptimeMillis())
        postInvalidateOnAnimation()
    }

    // count, emission s, life s, rise dp, drift dp, start size dp, end size dp, alpha
    private fun params(level: Int) = when (level) {
        3 -> floatArrayOf(240f, 3.6f, 5.4f, 450f, 380f, 16f, 110f, 240f)
        2 -> floatArrayOf(110f, 2.4f, 4.2f, 280f, 220f, 12f, 70f, 230f)
        else -> floatArrayOf(1f, 0f, 0.9f, 40f, 12f, 6f, 22f, 220f)
    }

    override fun onDraw(c: Canvas) {
        val now = android.os.SystemClock.uptimeMillis()
        val u = maxOf(2f, kotlin.math.round(unit * 2f))
        fun snap(v: Float) = kotlin.math.round(v / u) * u
        plumes.removeAll { p -> val q = params(p.level); now - p.start > ((q[1] + q[2]) * 1000).toLong() }
        for (p in plumes) {
            val q = params(p.level)
            val t = (now - p.start) / 1000f
            if (p.level == 1) {
                // One small smoke ring that rises a little, widens and is gone
                val a = (t / q[2]).coerceIn(0f, 1f)
                val r = (q[5] + (q[6] - q[5]) * a) * unit
                val cx = p.x + q[4] * unit * a
                val cy = p.y - q[3] * unit * a
                paint.color = grey(0.4f)
                paint.alpha = ((1f - a) * q[7]).toInt()
                val steps = 20
                for (k in 0 until steps) {
                    val ang = (k * 2 * Math.PI / steps).toFloat()
                    val x = snap(cx + kotlin.math.cos(ang) * r)
                    val y = snap(cy + kotlin.math.sin(ang) * r * 0.55f)
                    c.drawRect(x - u / 2, y - u / 2, x + u / 2, y + u / 2, paint)
                }
                continue
            }
            val n = q[0].toInt()
            for (i in 0 until n) {
                val age = t - i * q[1] / n
                if (age <= 0f || age >= q[2]) continue
                val a = age / q[2]
                val hsh = ((i * 2654435761L) ushr 8).toInt() and 0xffff
                val spread = ((hsh % 100) / 100f - 0.5f)
                val rise = q[3] * unit * (1f - (1f - a) * (1f - a))
                val drift = q[4] * unit * a * (0.6f + (hsh shr 8) % 50 / 60f)
                val x = p.x + drift + spread * a * q[4] * unit * 0.6f + kotlin.math.sin(i * 1.3f + age * 2.2f) * unit * 8f * a
                val y = p.y - rise
                val r = snap((q[5] + (q[6] - q[5]) * a) * unit * (0.8f + (hsh % 7) / 15f) / 2f).coerceAtLeast(u)
                // Gradient with age: sooty black first, lighter grey higher up; each puff a little
                // lighter or darker than its neighbours, and some stay darker for depth
                val vary = ((hsh shr 4) % 21 - 10) / 60f
                val g = (a * 1.15f + vary) * (if (hsh % 5 == 0) 0.6f else 1f)
                paint.color = grey(g)
                paint.alpha = ((1f - a) * (1f - a * 0.25f) * q[7]).toInt()
                val cx = snap(x)
                val cy = snap(y)
                // Chunky rounded cloud: a wide and a tall rectangle
                c.drawRect(cx - r, cy - snap(r * 0.6f), cx + r, cy + snap(r * 0.6f), paint)
                c.drawRect(cx - snap(r * 0.6f), cy - r, cx + snap(r * 0.6f), cy - snap(r * 0.6f), paint)
                c.drawRect(cx - snap(r * 0.6f), cy + snap(r * 0.6f), cx + snap(r * 0.6f), cy + r, paint)
            }
        }
        if (plumes.isNotEmpty()) postInvalidateOnAnimation()
    }
}

/**
 * The Christmas star's energy beam over the whole main view (topmost, does not take touches).
 * [charge]: the star gathers energy (sparks pulled in, colours cycling), then fires a pixel beam that
 * widens on its way to the centre of the screen; on impact a burst and a white flash.
 * [fizzle]: no energy left, the star sputters and gives a few sparks.
 */
class BeamOverlayView(ctx: Context, private val unit: Float) : View(ctx) {
    private var sx = 0f
    private var sy = 0f
    private var start = 0L
    private var full = false
    private val paint = Paint()
    private val round = Paint().apply { isAntiAlias = false }
    private val starColors = intArrayOf(
        Color.parseColor("#fff2a8"), Color.WHITE, Color.parseColor("#7ff6ff"), Color.parseColor("#c9a8ff"), Color.WHITE,
    )
    /** Beam colours: electric blue, cyan and violet, shifting along the beam and in time. */
    private val BLUE = Color.parseColor("#2f6bff")
    private val CYAN = Color.parseColor("#5ff2ff")
    private val VIOLET = Color.parseColor("#a46bff")

    init {
        isClickable = false
        isFocusable = false
    }

    private companion object {
        const val CHARGE = 3000L
        const val TRAVEL = 900L
        const val HOLD = 450L
        const val FLASH = 1000L
        const val FIZZLE = 900L
    }

    fun charge(x: Float, y: Float) = begin(x, y, true)
    fun fizzle(x: Float, y: Float) = begin(x, y, false)

    private fun begin(x: Float, y: Float, f: Boolean) {
        sx = x
        sy = y
        full = f
        start = android.os.SystemClock.uptimeMillis()
        postInvalidateOnAnimation()
    }

    private fun sq(c: Canvas, x: Float, y: Float, half: Float, color: Int, alpha: Int, u: Float) {
        val cx = kotlin.math.round(x / u) * u
        val cy = kotlin.math.round(y / u) * u
        val h = maxOf(u / 2, kotlin.math.round(half / u) * u)
        paint.color = color
        paint.alpha = alpha.coerceIn(0, 255)
        c.drawRect(cx - h, cy - h, cx + h, cy + h, paint)
    }

    private fun circle(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Int, u: Float) {
        round.color = color
        round.alpha = alpha.coerceIn(0, 255)
        c.drawCircle(kotlin.math.round(x / u) * u, kotlin.math.round(y / u) * u, kotlin.math.round(r / u) * u, round)
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt(),
        )
    }

    /** Blue → cyan → violet → blue, smoothly, for a phase 0…1. */
    private fun beamColor(phase: Float): Int {
        val p = ((phase % 1f) + 1f) % 1f * 3f
        return when {
            p < 1f -> mix(BLUE, CYAN, p)
            p < 2f -> mix(CYAN, VIOLET, p - 1f)
            else -> mix(VIOLET, BLUE, p - 2f)
        }
    }

    /** A jagged lightning bolt from (x1, y1) to (x2, y2), pixel by pixel. */
    private fun bolt(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, seed: Int, u: Float, color: Int) {
        var px = x1
        var py = y1
        val n = 7
        for (k in 1..n) {
            val f = k / n.toFloat()
            val jitter = if (k == n) 0f else (((seed * 31 + k * 17) % 11) - 5) * u * 1.2f
            val nx = x1 + (x2 - x1) * f + jitter
            val ny = y1 + (y2 - y1) * f - jitter * 0.6f
            val steps = (kotlin.math.hypot(nx - px, ny - py) / u).toInt().coerceAtLeast(1)
            for (q in 0..steps) sq(c, px + (nx - px) * q / steps, py + (ny - py) * q / steps, u / 2, color, 255, u)
            px = nx
            py = ny
        }
    }

    override fun onDraw(c: Canvas) {
        if (start == 0L) return
        val t = android.os.SystemClock.uptimeMillis() - start
        val u = maxOf(2f, kotlin.math.round(unit * 2f))
        val w = width.toFloat()
        val h = height.toFloat()
        if (!full) {
            if (t > FIZZLE) { start = 0L; return }
            val a = t / FIZZLE.toFloat()
            // A weak flicker and a few sparks falling off
            if ((t / 70) % 2 == 0L) circle(c, sx, sy, u * 2.5f, Color.parseColor("#b08a2e"), ((1 - a) * 220).toInt(), u)
            for (i in 0 until 7) {
                val ang = (-150 + i * 20).toDouble()
                val d = a * unit * (18f + i * 3)
                val x = sx + kotlin.math.cos(Math.toRadians(ang)).toFloat() * d
                val y = sy + kotlin.math.sin(Math.toRadians(ang)).toFloat() * d + a * a * unit * 40f
                sq(c, x, y, u / 2, if (i % 2 == 0) Color.parseColor("#ffb347") else Color.parseColor("#888d92"), ((1 - a) * 255).toInt(), u)
            }
            postInvalidateOnAnimation()
            return
        }
        val end = CHARGE + TRAVEL + HOLD + FLASH
        if (t > end) { start = 0L; return }
        // Target a little left of the centre
        val tx = w * 0.42f
        val ty = h / 2
        // The view dims while the energy gathers, so the glow stands out
        val dim = when {
            t < CHARGE -> (t / CHARGE.toFloat()) * 110f
            t < CHARGE + TRAVEL + HOLD -> 110f
            else -> 0f
        }
        if (dim > 0f) {
            paint.color = Color.BLACK
            paint.alpha = dim.toInt()
            c.drawRect(0f, 0f, w, h, paint)
        }
        if (t < CHARGE) {
            val a = t / CHARGE.toFloat()
            // Two counter-rotating rings of sparks pulled in, faster and faster
            for (ring in 0 until 2) {
                val dir = if (ring == 0) 1 else -1
                for (i in 0 until 20) {
                    val ang = i * 18.0 + dir * a * a * 720.0
                    val d = unit * (90f + ring * 40f) * (1f - ((a * (2f + ring) + i / 20f) % 1f))
                    val x = sx + kotlin.math.cos(Math.toRadians(ang)).toFloat() * d
                    val y = sy + kotlin.math.sin(Math.toRadians(ang)).toFloat() * d
                    sq(c, x, y, u / 2 + u * a, starColors[(i + (t / 80).toInt()) % starColors.size], 235, u)
                }
            }
            // Energy orbs sucked in from far away
            for (i in 0 until 6) {
                val k = ((a * 2.5f + i / 6f) % 1f)
                val ang = Math.toRadians(i * 60.0 + 25.0)
                val d = unit * 220f * (1f - k)
                circle(c, sx + kotlin.math.cos(ang).toFloat() * d, sy + kotlin.math.sin(ang).toFloat() * d,
                    unit * (3f + 4f * k), beamColor(i / 6f + a), (255 * k).toInt(), u)
            }
            // Crackling lightning in the second half
            if (a > 0.45f && (t / 60) % 3 != 0L) {
                val seed = (t / 60).toInt()
                for (b in 0 until 3) {
                    val ang = Math.toRadians(((seed * 47 + b * 120) % 360).toDouble())
                    val d = unit * (40f + 30f * a)
                    bolt(c, sx + kotlin.math.cos(ang).toFloat() * d, sy + kotlin.math.sin(ang).toFloat() * d, sx, sy,
                        seed + b, u, if (b % 2 == 0) Color.WHITE else CYAN)
                }
            }
            // Pulsing aura and the swelling star
            val pulse = (kotlin.math.sin(a * a * 60f) + 1f) / 2f
            circle(c, sx, sy, unit * (10f + 26f * a * pulse), beamColor(a * 2f), (80 + 120 * a).toInt(), u)
            circle(c, sx, sy, unit * (6f + 12f * a), starColors[((t / (140 - 110 * a)).toInt()) % starColors.size], 255, u)
            postInvalidateOnAnimation()
            return
        }
        val bt = t - CHARGE
        // Beam: round, grows from the star towards the centre and widens; colour drifts blue–cyan–violet
        val p = (bt / TRAVEL.toFloat()).coerceIn(0f, 1f)
        val reach = 1f - (1f - p) * (1f - p)
        val dx = tx - sx
        val dy = ty - sy
        val len = kotlin.math.hypot(dx, dy)
        if (bt < TRAVEL + HOLD) {
            val steps = (len * reach / u).toInt()
            for (k in 0..steps step 2) {
                val f = k * u / len
                val x = sx + dx * f
                val y = sy + dy * f
                val r = unit * (6f + 60f * f) * (0.92f + 0.08f * kotlin.math.sin(bt / 40f + k * 0.3f))
                circle(c, x, y, r, beamColor(f * 1.5f - bt / 700f), 140, u)
            }
            for (k in 0..steps step 2) {
                val f = k * u / len
                val r = unit * (6f + 60f * f)
                circle(c, sx + dx * f, sy + dy * f, r * 0.68f, mix(beamColor(f * 1.5f - bt / 700f), Color.WHITE, 0.5f), 230, u)
            }
            for (k in 0..steps step 2) {
                val f = k * u / len
                val r = unit * (6f + 60f * f)
                circle(c, sx + dx * f, sy + dy * f, r * 0.36f, Color.WHITE, 255, u)
            }
            // Star at full power and speed lines along the beam
            circle(c, sx, sy, unit * 16f, Color.WHITE, 255, u)
            val nx = -dy / len
            val ny = dx / len
            for (i in 0 until 14) {
                val f = ((bt / 260f + i / 14f) % 1f) * reach
                val off = (if (i % 2 == 0) 1 else -1) * unit * (24f + 70f * f)
                sq(c, sx + dx * f + nx * off, sy + dy * f + ny * off, u, Color.WHITE, 210, u)
            }
            if (p >= 1f) {
                // Impact: rings and rays at the centre
                val b = ((bt - TRAVEL) / HOLD.toFloat()).coerceIn(0f, 1f)
                for (i in 0 until 16) {
                    val ang = Math.toRadians(i * 22.5)
                    val d = unit * (30f + 260f * b)
                    circle(c, tx + kotlin.math.cos(ang).toFloat() * d, ty + kotlin.math.sin(ang).toFloat() * d,
                        unit * (12f - 8f * b), if (i % 2 == 0) Color.WHITE else CYAN, 255, u)
                }
                circle(c, tx, ty, unit * (70f + 160f * b), Color.WHITE, 255, u)
            }
        }
        // White flash over everything, then back
        if (bt >= TRAVEL) {
            val ft = bt - TRAVEL
            val alpha = if (ft < HOLD) 255 else (255 * (1f - (ft - HOLD) / FLASH.toFloat())).toInt()
            paint.color = Color.WHITE
            paint.alpha = alpha.coerceIn(0, 255)
            c.drawRect(0f, 0f, w, h, paint)
        }
        postInvalidateOnAnimation()
    }
}

/**
 * The dog's trips outside its own place, drawn over the whole main view (does not take touches):
 * [chase] after the reindeer (off the right edge, then along the top from right to left behind it), or
 * [toCabin] (off the left edge, back at the cabin's level and scale, in through the door). Two minutes
 * later it walks back in from the left edge to its place and [onHome] is called.
 */
class DogRunOverlay(ctx: Context) : View(ctx) {
    var onHome: (() -> Unit)? = null
    var onDoor: ((Float) -> Unit)? = null
    private enum class Trip { NONE, CHASE, CABIN, AWAY, BACK }
    private var trip = Trip.NONE
    private var start = 0L
    private val home = android.graphics.RectF()
    private var px = 1
    private var topBottom = 0f
    private val door = android.graphics.RectF()
    private var smallPx = 1
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private companion object {
        const val AWAY_MS = 2 * 60_000L
        // Chase: run to the right edge; along the top in step with the reindeer, a little behind it
        /** The dog speeds up gently, so the reindeer gets away first. */
        const val RUN_RIGHT = 2600L
        const val TOP_START = 500L + 1700L + 1100L + 450L
        const val TOP_MS = 3200L
        // Cabin: out to the left, back at the cabin, in through the door
        const val RUN_LEFT = 1500L
        const val PAUSE = 400L
        const val TO_DOOR = 1800L
        const val OPEN = 150L
        const val ENTER = 700L
        const val CLOSE = 400L
        const val BACK_MS = 2600L
    }

    init {
        isClickable = false
        isFocusable = false
    }

    val busy get() = trip != Trip.NONE
    /** The dog went into the cabin and has not come back yet. */
    var inCabin = false
        private set

    /** Test button: an away dog starts back in three seconds. */
    fun fastForward() {
        if (trip != Trip.AWAY) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ begin(Trip.BACK) }, 3000L)
    }

    /** [home] the dog's place in this view's coordinates, [px] its art pixel size, [topY] lane bottom at the top. */
    fun chase(home: android.graphics.RectF, px: Int, topLaneBottom: Float) {
        this.home.set(home)
        this.px = px
        topBottom = topLaneBottom
        begin(Trip.CHASE)
    }

    /** [door] the cabin door and [cabinPx] the cabin's art pixel size, in this view's coordinates. */
    fun toCabin(home: android.graphics.RectF, px: Int, door: android.graphics.RectF, cabinPx: Int) {
        this.home.set(home)
        this.px = px
        this.door.set(door)
        smallPx = maxOf(1, cabinPx / 2)
        begin(Trip.CABIN)
    }

    private fun begin(t: Trip) {
        if (t == Trip.BACK) inCabin = false
        trip = t
        start = android.os.SystemClock.uptimeMillis()
        postInvalidateOnAnimation()
    }

    private fun away() {
        inCabin = trip == Trip.CABIN
        trip = Trip.AWAY
        onDoor?.invoke(0f)
        invalidate()
        handler.postDelayed({ begin(Trip.BACK) }, AWAY_MS)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    private fun dog(c: Canvas, x: Float, y: Float, p: Int, frameB: Boolean, mirror: Boolean, small: Boolean = false, tilt: Float = 0f) {
        val spr = if (small) PixelArt.DOG_SMALL else if (frameB) PixelArt.DOG_B else PixelArt.DOG
        val w = PixelArt.width(spr) * p
        val h = PixelArt.height(spr) * p
        c.save()
        if (mirror) c.scale(-1f, 1f, x + w / 2f, y + h / 2f)
        if (tilt != 0f) c.rotate(tilt, x + w / 2f, y + h * 0.8f)
        PixelArt.draw(c, spr, x, y, p)
        c.restore()
    }

    override fun onDraw(c: Canvas) {
        if (trip == Trip.NONE || trip == Trip.AWAY) return
        val t = android.os.SystemClock.uptimeMillis() - start
        val w = width.toFloat()
        val f = px.toFloat()
        val dw = PixelArt.width(PixelArt.DOG) * f
        val dh = PixelArt.height(PixelArt.DOG) * f
        val run = (t / 90) % 2 == 1L
        when (trip) {
            Trip.CHASE -> {
                if (t < RUN_RIGHT) {
                    val a = t / RUN_RIGHT.toFloat()
                    val x = home.left + (w + 20 * f - home.left) * Math.pow(a.toDouble(), 2.3).toFloat()
                    dog(c, x, home.bottom - dh - kotlin.math.abs(kotlin.math.sin(t / 70.0)).toFloat() * 3 * f, px, run, false, tilt = if (run) -4f else 3f)
                } else if (t >= TOP_START) {
                    val a = ((t - TOP_START) / TOP_MS.toFloat()).coerceAtMost(1f)
                    val x = w + 10 * f + (-dw - 30 * f - w - 10 * f) * a
                    val y = topBottom - dh - kotlin.math.abs(kotlin.math.sin(t / 100.0)).toFloat() * 5 * f
                    dog(c, x, y, px, (t / 100) % 2 == 1L, true, tilt = (kotlin.math.cos(t / 100.0) * 6).toFloat())
                    if (a >= 1f) { away(); return }
                }
            }
            Trip.CABIN -> {
                val sw = PixelArt.width(PixelArt.DOG_SMALL) * smallPx.toFloat()
                val sh = PixelArt.height(PixelArt.DOG_SMALL) * smallPx.toFloat()
                val doorX = door.centerX() - sw * 0.55f
                val t1 = RUN_LEFT
                val t2 = t1 + PAUSE
                val t3 = t2 + TO_DOOR
                val t4 = t3 + OPEN
                val t5 = t4 + ENTER
                val t6 = t5 + CLOSE
                when {
                    t < t1 -> {
                        // Out to the left at a steady run, speeding up only a little
                        val a = t / t1.toFloat()
                        val x = home.left + (-dw - 10 * f - home.left) * (0.35f * a + 0.65f * a * a)
                        val stepB = (t / 110) % 2 == 1L
                        dog(c, x, home.bottom - dh - if (stepB) f else 0f, px, stepB, true)
                    }
                    t < t2 -> {}
                    t < t3 -> {
                        // Back from the left edge on the cabin's ground, at the cabin's scale
                        val a = (t - t2) / TO_DOOR.toFloat()
                        val x = -sw + (doorX + sw) * (1f - (1f - a) * (1f - a))
                        val stepB = (t / 120) % 2 == 1L
                        dog(c, x, door.bottom - sh - if (stepB) smallPx.toFloat() else 0f, smallPx, stepB, false, small = true)
                        // The door opens already while the dog is on its way
                        onDoor?.invoke(((a - 0.55f) / 0.35f).coerceIn(0f, 1f))
                    }
                    t < t4 -> {
                        onDoor?.invoke(1f)
                        dog(c, doorX, door.bottom - sh, smallPx, false, false, small = true)
                    }
                    t < t5 -> {
                        onDoor?.invoke(1f)
                        // Into the dark doorway: only the part inside the door frame shows, fading
                        val a = (t - t4) / ENTER.toFloat()
                        c.save()
                        c.clipRect(door.left, door.top - sh, door.right, door.bottom)
                        val x = doorX + (door.centerX() - sw / 2 - doorX) * a
                        c.saveLayerAlpha(door.left - sw, door.top - sh, door.right + sw, door.bottom, (255 * (1f - a)).toInt())
                        dog(c, x, door.bottom - sh, smallPx, (t / 120) % 2 == 1L, false, small = true)
                        c.restore()
                        c.restore()
                    }
                    t < t6 -> onDoor?.invoke(1f - (t - t5) / CLOSE.toFloat())
                    else -> { away(); return }
                }
            }
            Trip.BACK -> {
                // Walks back in from the left edge to its place
                val a = (t / BACK_MS.toFloat()).coerceAtMost(1f)
                val x = -dw + (home.left + dw) * a
                val stepB = (t / 160) % 2 == 1L && a < 1f
                dog(c, x, home.bottom - dh - if (stepB) f else 0f, px, stepB, false)
                if (a >= 1f) {
                    trip = Trip.NONE
                    onHome?.invoke()
                    invalidate()
                    return
                }
            }
            else -> {}
        }
        postInvalidateOnAnimation()
    }
}
