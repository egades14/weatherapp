package fi.lounassaa.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Two golden bells hanging from a red bow on spruce sprigs, as pixel art drawn pixel by pixel so the
 * bells can swing without losing their crispness. Plain Kotlin without Android types.
 * Bell angles: 0 hangs straight down, positive swings the mouth to the left.
 */
class BellsArt {
    companion object {
        const val W = 64
        const val H = 40
        /** Where the bells hang from (art pixels). */
        val PIVOT_L = doubleArrayOf(25.0, 6.0)
        val PIVOT_R = doubleArrayOf(39.0, 6.0)
        const val LENGTH = 20.0
        const val REST = 0.22

        private fun rgb(s: String) = s.removePrefix("#").toLong(16).toInt() or (0xff shl 24)
        private fun hash(a: Int, b: Int, c: Int = 0): Double {
            var x = a * 374761393 + b * 668265263 + c * 1274126177
            x = (x xor (x ushr 13)) * 1274126177
            x = x xor (x ushr 16)
            return (x and 0xffffff) / 16777216.0
        }

        private val GOLD = intArrayOf(rgb("#4a3208"), rgb("#7e5814"), rgb("#b2801e"), rgb("#d9a832"), rgb("#f0cd5c"), rgb("#fff0a6"))
        private val OUTLINE = rgb("#24160a")
        private val MOUTH = rgb("#2a1c06")

        private val BOW = arrayOf(
            ".KKK.......KKK.",
            "KRRRKK...KKRRRK",
            "KRWRRRK.KRRRWRK",
            "KRRrrRRKRRrrRRK",
            ".KRRrrRRRrrRRK.",
            "..KKKRRWRRKKK..",
            "....KRrKrRK....",
            "...KRrK.KrRK...",
            "..KRRK...KRRK..",
            "..KrK.....KrK..",
            "..KK.......KK..",
        )
        /** A great tit facing right: black head, white cheek, olive back, blue-grey wing, yellow front. */
        val BIRD = arrayOf(
            "....KKKK...",
            "...KBBBBK..",
            "..KBBBBEBK.",
            "..KBWWWBBKk",
            ".KGBWWWWBK.",
            "KbGGBBYYYK.",
            "KbbGGYBYYK.",
            ".KbbGYBYK..",
            "..KKKYBK...",
            "....K.K....",
        )
        /** Wing pixels over the body when flying: raised, then lowered. */
        val WING_UP = listOf(3 to -2, 4 to -2, 2 to -1, 3 to -1, 4 to -1, 5 to -1, 3 to 0, 4 to 0, 5 to 0, 4 to 1, 5 to 1)
        val WING_DOWN = listOf(4 to 6, 5 to 6, 3 to 7, 4 to 7, 5 to 7, 2 to 8, 3 to 8, 4 to 8, 2 to 9, 3 to 9)
        val BIRD_COLORS = mapOf(
            'K' to rgb("#141210"), 'B' to rgb("#1c1c1e"), 'W' to rgb("#f4f2ea"), 'E' to rgb("#e8e8e8"), 'k' to rgb("#4a4642"),
            'G' to rgb("#7a9440"), 'b' to rgb("#6a86a8"), 'Y' to rgb("#f2d23c"),
        )
        val BIRD_W = BIRD[0].length
        val BIRD_H = BIRD.size

        private val BOW_COLORS = mapOf('K' to rgb("#1a1410"), 'R' to rgb("#d2283c"), 'r' to rgb("#8e1525"), 'W' to rgb("#ff8a8a"))
    }

    /** One spruce needle: a short line from (x0, y0) to (x1, y1). */
    class Needle(val x0: Double, val y0: Double, val x1: Double, val y1: Double, val color: Int) {
        var hidden = false
        val midX get() = (x0 + x1) / 2
        val midY get() = (y0 + y1) / 2
        val angle get() = kotlin.math.atan2(y1 - y0, x1 - x0)
    }

    /**
     * The bird's pose: top-left at ([x], [y]) art pixels, [flip] faces left; [behind] the sprigs, drawn only
     * above [clipY]; [wing] 0 folded, 1 up, 2 down; [hop] the body raised a pixel (a little bob).
     */
    class Bird(val x: Int, val y: Int, val flip: Boolean, val behind: Boolean, val clipY: Int = H, val wing: Int = 0)

    /** Calls [put] for each pixel of the bird in [pose]. */
    fun birdPixels(pose: Bird, put: (Int, Int, Int) -> Unit) {
        for ((r, row) in BIRD.withIndex()) for ((q, ch) in row.withIndex()) {
            if (pose.wing != 0 && r == BIRD_H - 1) continue
            val c = BIRD_COLORS[ch] ?: continue
            val x = pose.x + if (pose.flip) BIRD_W - 1 - q else q
            put(x, pose.y + r, c)
        }
        val wing = when (pose.wing) { 1 -> WING_UP; 2 -> WING_DOWN; else -> emptyList() }
        for ((q, r) in wing) {
            val x = pose.x + if (pose.flip) BIRD_W - 1 - q else q
            put(x, pose.y + r, if ((q + r) % 3 == 0) BIRD_COLORS.getValue('K') else BIRD_COLORS.getValue('b'))
        }
    }

    private fun drawBird(pose: Bird) = birdPixels(pose) { x, y, c ->
        if (x in 0 until W && y in 0 until H && y < pose.clipY) pixels[y * W + x] = c
    }

    val pixels = IntArray(W * H)
    val needles = ArrayList<Needle>()
    private val stems = ArrayList<DoubleArray>()
    private val sprigBuf = IntArray(W * H)
    private var sprigDirty = true

    init {
        // Two sprigs to each side, curving down from behind the bow
        sprig(listOf(31.0 to 5.0, 20.0 to 7.0, 10.0 to 12.0, 2.0 to 19.0), 1)
        sprig(listOf(30.0 to 7.0, 22.0 to 13.0, 15.0 to 20.0), 2)
        sprig(listOf(33.0 to 5.0, 44.0 to 7.0, 54.0 to 11.0, 62.0 to 17.0), 3)
        sprig(listOf(34.0 to 7.0, 42.0 to 13.0, 49.0 to 20.0), 4)
    }

    private fun sprig(pts: List<Pair<Double, Double>>, seed: Int) {
        var total = 0.0
        for (i in 1 until pts.size) total += dist(pts[i - 1], pts[i])
        var along = 0.0
        var k = 0
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            val len = dist(a, b)
            val dx = (b.first - a.first) / len
            val dy = (b.second - a.second) / len
            var s = 0.0
            while (s < len) {
                val x = a.first + dx * s
                val y = a.second + dy * s
                stems.add(doubleArrayOf(x, y))
                val prog = (along + s) / total
                if (k % 2 == 0 && prog > 0.04) {
                    val nl = 4.6 * (1 - 0.55 * prog * prog) * (0.85 + 0.3 * hash(k, seed))
                    for (side in intArrayOf(-1, 1)) {
                        val ang = 0.95 * side
                        val nx = dx * cos(ang) - dy * sin(ang)
                        val ny = dx * sin(ang) + dy * cos(ang)
                        val c = when {
                            hash(k, seed, side + 5) > 0.72 -> rgb("#5a9a52")
                            side < 0 -> rgb("#2e6b3a")
                            else -> rgb("#1f5230")
                        }
                        needles.add(Needle(x, y, x + nx * nl, y + ny * nl, c))
                    }
                }
                k++
                s += 0.75
            }
            along += len
        }
        // Needle tips beyond the end of the stem
        val last = pts.last()
        val prev = pts[pts.size - 2]
        val l = dist(prev, last)
        needles.add(Needle(last.first, last.second, last.first + (last.first - prev.first) / l * 2.5, last.second + (last.second - prev.second) / l * 2.5, rgb("#5a9a52")))
    }

    private fun dist(a: Pair<Double, Double>, b: Pair<Double, Double>) =
        sqrt((a.first - b.first) * (a.first - b.first) + (a.second - b.second) * (a.second - b.second))

    /** Takes [count] needles off the sprigs (for the view to drop); returns them. */
    fun drop(count: Int, seed: Int): List<Needle> {
        val left = needles.filter { !it.hidden }
        if (left.size < needles.size * 0.7) return emptyList()
        val out = ArrayList<Needle>()
        for (i in 0 until count) {
            val nd = left[(hash(seed, i, 9) * left.size).toInt().coerceIn(0, left.size - 1)]
            if (nd.hidden) continue
            nd.hidden = true
            out.add(nd)
        }
        sprigDirty = true
        return out
    }

    /** All needles back on the sprigs. */
    fun regrow() {
        for (nd in needles) nd.hidden = false
        sprigDirty = true
    }

    private fun line(buf: IntArray, x0: Double, y0: Double, x1: Double, y1: Double, c: Int) {
        val steps = (max(abs(x1 - x0), abs(y1 - y0)) * 1.5).toInt() + 1
        for (s in 0..steps) {
            val f = s.toDouble() / steps
            val x = floor(x0 + (x1 - x0) * f).toInt()
            val y = floor(y0 + (y1 - y0) * f).toInt()
            if (x in 0 until W && y in 0 until H) buf[y * W + x] = c
        }
    }

    private fun buildSprigs() {
        sprigBuf.fill(0)
        // Shadow under the needles for depth, then the stems and the needles
        for (nd in needles) if (!nd.hidden) line(sprigBuf, nd.x0, nd.y0 + 1, nd.x1, nd.y1 + 1, rgb("#0e2416"))
        for (p in stems) {
            val x = floor(p[0]).toInt()
            val y = floor(p[1]).toInt()
            if (x in 0 until W && y in 0 until H) sprigBuf[y * W + x] = rgb("#5a3a1e")
        }
        for (nd in needles) if (!nd.hidden) line(sprigBuf, nd.x0, nd.y0, nd.x1, nd.y1, nd.color)
        sprigDirty = false
    }

    /** Half width of the bell at [v] art pixels down from its hanging loop. */
    private fun halfWidth(v: Double): Double = when {
        v < 2.5 -> 0.0
        v < 17.5 -> { val s = (v - 2.5) / 15.0; 2.4 + 1.4 * s + 4.4 * s * s * s * s }
        v < 19.6 -> 8.2 + 0.4 * sin(PI * (v - 17.5) / 2.1)
        else -> 0.0
    }

    /** Colour of a bell at local (u across, v down), 0 if outside. */
    private fun bellColor(u: Double, v: Double, clap: Double): Int {
        // Hanging loop
        if (v < 2.5) {
            val d = sqrt(u * u + (v - 1.4) * (v - 1.4))
            return if (d in 0.7..1.8) GOLD[3] else 0
        }
        // Clapper just below the mouth
        if (v >= 19.6) {
            val d = sqrt((u - clap) * (u - clap) + (v - 20.9) * (v - 20.9))
            return if (d < 1.6) (if (u - clap < -0.4 && v < 20.9) GOLD[3] else GOLD[1]) else 0
        }
        val hw = halfWidth(v)
        if (abs(u) > hw) return 0
        val n = u / hw
        if (v >= 18.9 && abs(u) < hw - 1.3) return MOUTH
        // Light from the upper left: a bright streak, the right side in shadow
        if (n in -0.62..-0.36 && v in 5.0..17.5) return GOLD[5]
        var shade = 0.66 - 0.42 * n - 0.1 * (v / 19)
        if (abs(n) > 0.86) shade -= 0.22
        if (v in 14.6..15.4) shade -= 0.2
        if (v >= 17.5) shade += 0.12
        return GOLD[(shade * 5).toInt().coerceIn(0, 4)]
    }

    /** Draws the bells at angles [aL], [aR] (radians) with clappers off by [clapL], [clapR]; sprigs shifted [shake]. */
    fun render(aL: Double, aR: Double, clapL: Double, clapR: Double, shake: Int = 0, bird: Bird? = null) {
        if (sprigDirty) buildSprigs()
        pixels.fill(0)
        if (bird != null && bird.behind) drawBird(bird)
        for (y in 0 until H) for (x in 0 until W) {
            val sx = x - shake
            if (sx in 0 until W && sprigBuf[y * W + sx] != 0) pixels[y * W + x] = sprigBuf[y * W + sx]
        }
        // Bells: the left one first, the right one in front of it; each with a dark outline
        val bell = IntArray(W * H)
        for ((piv, a, cl) in listOf(Triple(PIVOT_L, aL, clapL), Triple(PIVOT_R, aR, clapR))) {
            bell.fill(0)
            val ca = cos(a)
            val sa = sin(a)
            for (y in 0 until H) for (x in 0 until W) {
                val dx = x + 0.5 - piv[0]
                val dy = y + 0.5 - piv[1]
                val u = dx * ca + dy * sa
                val v = -dx * sa + dy * ca
                if (v < -1 || v > 23) continue
                bell[y * W + x] = bellColor(u, v, cl)
            }
            for (k in 0 until W * H) {
                if (bell[k] != 0) { pixels[k] = bell[k]; continue }
                val x = k % W
                val edge = (x > 0 && bell[k - 1] != 0) || (x < W - 1 && bell[k + 1] != 0) ||
                    (k >= W && bell[k - W] != 0) || (k + W < W * H && bell[k + W] != 0)
                if (edge) pixels[k] = OUTLINE
            }
        }
        // The bow on top, holly berries beside it
        val bx = 32 - BOW[0].length / 2
        for ((r, row) in BOW.withIndex()) for ((q, ch) in row.withIndex()) {
            val c = BOW_COLORS[ch] ?: continue
            val x = bx + q
            val y = 1 + r
            if (x in 0 until W && y in 0 until H) pixels[y * W + x] = c
        }
        for ((cx, cy) in listOf(23 to 9, 25 to 11, 21 to 11, 41 to 9, 43 to 11)) berry(cx, cy)
        if (bird != null && !bird.behind) drawBird(bird)
    }

    private fun berry(cx: Int, cy: Int) {
        val dark = rgb("#1a1410")
        val red = rgb("#c8202e")
        val lite = rgb("#ff7a7a")
        val shape = arrayOf(".KK.", "KRWK", "KRRK", ".KK.")
        for ((r, row) in shape.withIndex()) for ((q, ch) in row.withIndex()) {
            val c = when (ch) { 'K' -> dark; 'R' -> red; 'W' -> lite; else -> continue }
            val x = cx - 1 + q
            val y = cy - 1 + r
            if (x in 0 until W && y in 0 until H) pixels[y * W + x] = c
        }
    }

    /** Where a bell's mouth is at angle [a] (art pixels). */
    fun mouth(left: Boolean, a: Double): DoubleArray {
        val p = if (left) PIVOT_L else PIVOT_R
        return doubleArrayOf(p[0] - LENGTH * sin(a), p[1] + LENGTH * cos(a))
    }
}

/** A swing of the bells [t] seconds after a tap: angles and clapper offsets, both bells mirrored. */
fun bellSwing(t: Double): DoubleArray {
    if (t < 0 || t > 3.6) return doubleArrayOf(BellsArt.REST, -BellsArt.REST, 0.0, 0.0)
    val amp = 0.42 * kotlin.math.exp(-t / 0.95)
    val s = sin(2 * PI * t / 0.62)
    // Outwards freely, inwards only a little: they knock together in the middle
    val k = if (s > 0) s else 0.45 * s
    val clap = -2.2 * amp / 0.42 * cos(2 * PI * t / 0.62)
    return doubleArrayOf(BellsArt.REST + amp * k, -BellsArt.REST - amp * k, clap, -clap)
}
