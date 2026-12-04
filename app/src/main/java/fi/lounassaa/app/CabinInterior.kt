package fi.lounassaa.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** What falls from the sky. */
enum class Fall { SNOW, SLEET, RAIN }

/**
 * What the cabin's windows show: [sun] the sun's elevation (°) at the place, [cloud] 0 clear…1 overcast,
 * [fog], [fall] with [intensity] 0…1 (light…heavy), [moon] phase 0 new…0.5 full…1, [temp] outdoors (°C,
 * NaN: no thermometer reading), [aurora] observed northern lights 0 none, 1 possible (dim), 2 likely.
 */
data class CabinSky(
    val sun: Double = -30.0,
    val cloud: Double = 0.0,
    val fog: Boolean = false,
    val fall: Fall? = null,
    val intensity: Double = 0.0,
    val moon: Double = 0.5,
    val temp: Double = -12.0,
    val aurora: Int = 0,
) {
    companion object {
        /** Fixed skies for trying the cabin out (Dev page). */
        val PRESETS = listOf(
            "Selkeä yö, täysikuu" to CabinSky(),
            "Selkeä yö, kuunsirppi" to CabinSky(moon = 0.2),
            "Puolipilvinen yö" to CabinSky(cloud = 0.55, moon = 0.6),
            "Pilvinen yö" to CabinSky(cloud = 1.0),
            "Hämärä (sininen hetki)" to CabinSky(sun = -5.0, cloud = 0.1, moon = 0.45, temp = -18.0),
            "Selkeä päivä" to CabinSky(sun = 8.0, temp = -6.0),
            "Pilvinen päivä" to CabinSky(sun = 6.0, cloud = 1.0, temp = -3.0),
            "Lumisade, yö" to CabinSky(cloud = 1.0, fall = Fall.SNOW, intensity = 0.5, temp = -8.0),
            "Sakea lumisade, päivä" to CabinSky(sun = 5.0, cloud = 1.0, fall = Fall.SNOW, intensity = 1.0, temp = -4.0),
            "Räntä, hämärä" to CabinSky(sun = -4.0, cloud = 1.0, fall = Fall.SLEET, intensity = 0.6, temp = 0.5),
            "Vesisade, päivä" to CabinSky(sun = 4.0, cloud = 1.0, fall = Fall.RAIN, intensity = 0.6, temp = 3.0),
            "Sumu, päivä" to CabinSky(sun = 3.0, cloud = 1.0, fog = true, temp = -1.0),
            "Kova pakkanen, yö" to CabinSky(moon = 0.55, temp = -32.0),
            "Revontulet, selkeä yö" to CabinSky(moon = 0.08, temp = -20.0, aurora = 2),
            "Heikot revontulet, puolipilvinen" to CabinSky(cloud = 0.45, moon = 0.3, temp = -14.0, aurora = 1),
        )

        /** Moon phase at [ms]: 0 new, 0.5 full (mean synodic month from the new moon of 6.1.2000). */
        fun moonPhase(ms: Long): Double {
            val p = ((ms - 947_182_440_000L) / 86_400_000.0 / 29.530588853) % 1.0
            return if (p < 0) p + 1 else p
        }
    }
}

/**
 * The inside of the little Lapland cabin on a winter night, as pixel art. The room is ray cast once
 * into per-pixel buffers (surface colour, fire and candle light with soft shadows); each frame only
 * lights, dithers and animates them (fire, flicker, twinkling stars, the slowly turning himmeli).
 * Plain Kotlin without Android types, so it can be tried out on a desktop JVM.
 *
 * Room: x east 0…3 m, z north 0…5.5 m, y up 0…2.3 m. The viewer has just come in through the door in
 * the west wall and looks north-east: the big window in the north wall, the table with its chair, the
 * stone fireplace against the east wall, a small window in the west wall at the left edge.
 */
class CabinInterior(val w: Int, val h: Int, private val dog: Boolean = false, private val sky: CabinSky = CabinSky()) {

    /** The frame in ARGB, filled by [render]. */
    val pixels = IntArray(w * h)

    private val n = w * h
    private val mat = ByteArray(n)
    private val base = IntArray(n)
    private val fireA = FloatArray(n)
    private val fireB = FloatArray(n)
    private val candle = FloatArray(n)
    private val amb = FloatArray(n)
    private val winLight = FloatArray(n)
    private val lamp = FloatArray(n)
    /** Sky pixels under cloud or frost: no stars, no falling snow drawn there. */
    private val veiled = BooleanArray(n)
    private val frosted = BooleanArray(n)
    /** Sky pixels: open sky (not fell, trees or snow), its cloud cover; azimuth and elevation in [u], [v]. */
    private val openSky = BooleanArray(n)
    private val cloudD = FloatArray(n)
    private var outsideSky = false
    private var skyX0 = w
    private var skyX1 = -1
    private var skyY0 = h
    private var skyY1 = -1
    private val u = FloatArray(n)
    private val v = FloatArray(n)
    private val depth = FloatArray(n)
    private val dither = FloatArray(n)
    private val starIdx = ArrayList<Int>()
    private val starPow = ArrayList<Float>()
    private val starPhase = ArrayList<Float>()

    // The dog (when it is in): on the rug, facing the fire
    private val dogX = 1.6
    private val dogZ = 2.42
    private val dogAngle = -46.0 * PI / 180
    private val dogSize = 1.3
    private val dogCos = cos(dogAngle)
    private val dogSin = sin(dogAngle)

    // The weather outside: daylight 0 night … 1 day, cloudiness, haze from fog or precipitation
    private val dl = smooth(-14.0, 3.0, sky.sun)
    private val cf = sky.cloud.coerceIn(0.0, 1.0)
    private val haze = if (sky.fog) 0.85 else if (sky.fall != null) 0.15 + 0.5 * sky.intensity.coerceIn(0.0, 1.0) else 0.0
    private val moonUp = dl < 0.6 && cf < 0.95 && !sky.fog
    private val moonLight = (1 - abs(sky.moon - 0.5) * 2) * (1 - cf) * (1 - dl)
    private val lampOn = 1 - smooth(0.45, 0.75, dl)

    // Camera
    private val cam = V(0.82, 1.45, 0.8)
    private val yaw = 27.0 * PI / 180
    private val pitch = -13.0 * PI / 180
    private val tanH = tan(45.0 * PI / 180)
    private val fwd = V(sin(yaw) * cos(pitch), sin(pitch), cos(yaw) * cos(pitch))
    private val right = V(cos(yaw), 0.0, -sin(yaw))
    private val up = fwd.cross(right)
    private val focal = (w / 2.0) / tanH

    private data class V(val x: Double, val y: Double, val z: Double) {
        operator fun plus(o: V) = V(x + o.x, y + o.y, z + o.z)
        operator fun minus(o: V) = V(x - o.x, y - o.y, z - o.z)
        operator fun times(s: Double) = V(x * s, y * s, z * s)
        fun dot(o: V) = x * o.x + y * o.y + z * o.z
        fun cross(o: V) = V(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
        fun len() = sqrt(dot(this))
        fun norm() = this * (1.0 / len())
    }

    /** Axis-aligned box; with [r] > 0 its edges are rounded (found by sphere tracing inside the box). */
    private class Box(
        val x0: Double, val y0: Double, val z0: Double, val x1: Double, val y1: Double, val z1: Double,
        val m: Int, val shadow: Boolean = true, val r: Double = 0.0,
        /** Shaped objects: only the points where this holds are solid. */
        val keep: ((Double, Double, Double) -> Boolean)? = null,
        /** Free-form object: its signed distance (sphere traced inside the box). */
        val field: ((Double, Double, Double) -> Double)? = null,
    ) {
        private val cx = (x0 + x1) / 2
        private val cy = (y0 + y1) / 2
        private val cz = (z0 + z1) / 2
        private val hx = (x1 - x0) / 2 - r
        private val hy = (y1 - y0) / 2 - r
        private val hz = (z1 - z0) / 2 - r
        fun sdf(x: Double, y: Double, z: Double): Double {
            field?.let { return it(x, y, z) }
            val qx = abs(x - cx) - hx
            val qy = abs(y - cy) - hy
            val qz = abs(z - cz) - hz
            val ox = max(qx, 0.0)
            val oy = max(qy, 0.0)
            val oz = max(qz, 0.0)
            return sqrt(ox * ox + oy * oy + oz * oz) + min(max(qx, max(qy, qz)), 0.0) - r
        }
    }

    private companion object {
        const val RW = 3.0
        const val RD = 5.5
        const val RH = 2.3
        // Materials
        const val WALL = 1; const val FLOOR = 2; const val CEIL = 3; const val BEAM = 4; const val STONE = 5
        const val FIRE = 6; const val SKY = 7; const val FRAME = 8; const val TABLE = 9; const val CHAIR = 10
        const val FUR = 11; const val CANDLE = 12; const val WOODPILE = 13; const val SLATE = 14
        const val MANTEL = 15; const val REVEAL = 16; const val SPRIG = 17; const val POT = 18; const val BENCH = 19
        const val HIDE = 20; const val CUSHION = 21; const val CUSHION2 = 22; const val BLANKET = 23; const val CURTAIN = 24
        const val BASKET = 25; const val DOG = 26
        // Windows: north (x range, y range) and west (z range, y range); glass set back in the log wall
        const val NX0 = 0.75; const val NX1 = 2.65; const val WY0 = 0.72; const val WY1 = 2.08
        const val WZ0 = 3.55; const val WZ1 = 5.05
        const val DEPTH_IN_WALL = 0.16
        // Fire opening in the fireplace's west face
        const val FX = 2.35; const val FZ0 = 1.32; const val FZ1 = 1.95; const val FY0 = 0.22; const val FY1 = 0.74
        val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

        fun hash(a: Int, b: Int = 0, c: Int = 0): Double {
            var x = a * 374761393 + b * 668265263 + c * 1274126177
            x = (x xor (x ushr 13)) * 1274126177
            x = x xor (x ushr 16)
            return (x and 0xffffff) / 16777216.0
        }

        fun rgb(s: String) = s.removePrefix("#").toLong(16).toInt() or (0xff shl 24)
        fun r(c: Int) = (c shr 16) and 255
        fun g(c: Int) = (c shr 8) and 255
        fun b(c: Int) = c and 255
        fun mix(a: Int, b: Int, t: Double): Int {
            val k = t.coerceIn(0.0, 1.0)
            return pack(r(a) + (r(b) - r(a)) * k, g(a) + (g(b) - g(a)) * k, b(a) + (b(b) - b(a)) * k)
        }
        fun scale(c: Int, s: Double) = pack(r(c) * s, g(c) * s, b(c) * s)
        fun pack(r: Double, g: Double, b: Double) =
            (0xff shl 24) or (r.toInt().coerceIn(0, 255) shl 16) or (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255)
        fun smooth(e0: Double, e1: Double, x: Double): Double {
            val t = ((x - e0) / (e1 - e0)).coerceIn(0.0, 1.0)
            return t * t * (3 - 2 * t)
        }
    }

    private val boxes = ArrayList<Box>().apply {
        // Ceiling beams across the room
        add(Box(0.0, 2.12, 1.9, RW, RH, 2.06, BEAM))
        add(Box(0.0, 2.12, 3.95, RW, RH, 4.11, BEAM))
        // Fieldstone fireplace against the east wall with rounded corners (edges outside the room hidden in
        // the wall and floor), a log as its mantel with a coffee pot and a sprig on it, the chimney above
        add(Box(FX, -0.2, 0.3, RW + 0.25, 1.1, 2.2, STONE, r = 0.15))
        add(Box(FX - 0.09, 1.09, 0.22, RW + 0.2, 1.23, 2.28, MANTEL, r = 0.06))
        add(Box(2.6, 1.2, 0.8, RW + 0.25, RH + 0.3, 1.75, STONE, r = 0.12))
        add(Box(1.97, -0.1, 1.16, FX + 0.1, 0.055, 2.1, SLATE, r = 0.04))
        add(Box(2.42, 1.23, 1.98, 2.56, 1.37, 2.12, POT, r = 0.05))
        add(Box(2.3, 1.23, 0.55, 2.55, 1.27, 0.9, SPRIG, shadow = false))
        // Curtains tied at the sides of both windows
        add(curtain(true, RD, -0.05, NX0 - 0.32, NX0, 1.0))
        add(curtain(true, RD, -0.05, NX1 + 0.32, NX1, -1.0))
        add(curtain(false, 0.0, 0.05, WZ0 - 0.32, WZ0, 1.0))
        add(curtain(false, 0.0, 0.05, WZ1 + 0.32, WZ1, -1.0))
        // Curtain rods
        add(Box(NX0 - 0.36, 2.15, RD - 0.08, NX1 + 0.36, 2.19, RD - 0.04, MANTEL))
        add(Box(0.04, 2.15, WZ0 - 0.36, 0.08, 2.19, WZ1 + 0.36, MANTEL))
        // Wooden bed-bench under the west window: a reindeer hide on it, cushions, a folded blanket
        add(Box(0.0, 0.0, 3.38, 0.6, 0.38, 5.32, BENCH))
        add(Box(-0.05, 0.35, 3.5, 0.58, 0.46, 5.2, HIDE, r = 0.045))
        add(Box(0.5, 0.14, 3.85, 0.62, 0.44, 4.85, HIDE, r = 0.04))
        add(Box(0.03, 0.42, 4.92, 0.38, 0.72, 5.27, CUSHION, r = 0.08))
        add(Box(0.04, 0.42, 4.55, 0.32, 0.67, 4.9, CUSHION2, r = 0.08))
        add(Box(0.08, 0.44, 3.55, 0.52, 0.56, 3.9, BLANKET, r = 0.035))
        // Shelf with two baskets on the east wall
        add(Box(RW - 0.24, 1.52, 2.95, RW, 1.56, 3.75, MANTEL))
        add(Box(RW - 0.21, 1.56, 3.02, RW - 0.02, 1.76, 3.3, BASKET, r = 0.03))
        add(Box(RW - 0.2, 1.56, 3.38, RW - 0.03, 1.72, 3.68, BASKET, r = 0.03))
        // Firewood stacked by the fireplace
        add(Box(2.6, 0.0, 2.28, RW, 0.52, 2.86, WOODPILE))
        // Table and its legs
        add(Box(1.6, 0.70, 3.65, 2.75, 0.76, 5.0, TABLE))
        for ((lx, lz) in listOf(1.66 to 3.71, 2.63 to 3.71, 1.66 to 4.88, 2.63 to 4.88)) {
            add(Box(lx, 0.0, lz, lx + 0.06, 0.70, lz + 0.06, TABLE))
        }
        // Chair with its back towards the viewer, a reindeer hide over the back
        add(Box(1.9, 0.42, 3.06, 2.36, 0.46, 3.46, CHAIR))
        for ((lx, lz) in listOf(1.9 to 3.06, 2.31 to 3.06, 1.9 to 3.41, 2.31 to 3.41)) {
            add(Box(lx, 0.0, lz, lx + 0.05, 0.42, lz + 0.05, CHAIR))
        }
        add(Box(1.9, 0.46, 3.06, 1.95, 0.98, 3.1, CHAIR))
        add(Box(2.31, 0.46, 3.06, 2.36, 0.98, 3.1, CHAIR))
        add(Box(1.9, 0.9, 3.06, 2.36, 0.98, 3.1, CHAIR))
        add(Box(1.97, 0.52, 3.03, 2.29, 0.95, 3.13, FUR))
        // Candles on the table and a few spruce sprigs round them
        add(Box(2.0, 0.76, 4.26, 2.06, 0.96, 4.32, CANDLE, shadow = false))
        add(Box(2.13, 0.76, 4.18, 2.19, 0.9, 4.24, CANDLE, shadow = false))
        add(Box(1.9, 0.76, 4.12, 2.3, 0.79, 4.42, SPRIG, shadow = false))
        if (dog) add(Box(dogX - 0.65, 0.0, dogZ - 0.65, dogX + 0.65, 0.66, dogZ + 0.65, DOG, field = ::dogField))
        // Window sills
        add(Box(NX0 - 0.05, WY0 - 0.05, RD - 0.12, NX1 + 0.05, WY0, RD, MANTEL))
        add(Box(0.0, WY0 - 0.05, WZ0 - 0.05, 0.12, WY0, WZ1 + 0.05, MANTEL))
    }

    // Fire light: two points just in front of the opening that flicker separately; the candle flames
    private val lightA = V(2.24, 0.42, 1.58)
    private val lightB = V(2.26, 0.5, 1.72)
    private val candleL = V(2.09, 1.0, 4.25)
    private val fillL = V(1.9, 0.7, 1.65)
    private val lampL = V(0.3, 1.5, RD - 0.16)
    private val winL = listOf(V(0.2, 1.3, (WZ0 + WZ1) / 2), V((NX0 + NX1) / 2, 1.3, RD - 0.2))
    private val candleTips = listOf(V(2.03, 0.96, 4.29), V(2.16, 0.9, 4.21))

    // Palette
    private val nightC = rgb("#0c0a16")
    private val logC = rgb("#8a5a32")
    private val logDark = rgb("#3a2414")
    private val floorC = rgb("#9a6a3c")
    private val ceilC = rgb("#7a5030")
    private val rugC = listOf(rgb("#b3242e"), rgb("#e8dcc4"), rgb("#b3242e"), rgb("#7a1820"), rgb("#e8dcc4"), rgb("#4d5f78"))

    /** A window: in a z wall ([alongX]) or an x wall at [wall]; the glass is set back outwards ([out] ±1). */
    private class Win(
        val alongX: Boolean, val wall: Double, val out: Double, val a0: Double, val a1: Double, val y0: Double, val y1: Double,
        val cols: Int, val transom: Double, val depth: Double = DEPTH_IN_WALL,
    )

    private val windows = listOf(
        Win(true, RD, 1.0, NX0, NX1, WY0, WY1, 3, WY1 - 0.32),
        Win(false, 0.0, -1.0, WZ0, WZ1, WY0, WY1, 2, WY1 - 0.32),
        // Small square window high up in the east wall, squeezed in next to the chimney
        Win(false, RW, 1.0, 2.3, 2.72, 1.6, 2.02, 2, 1.81, depth = 0.07),
    )

    // ---- Ray casting ----

    private class Hit(var t: Double = 1e9, var nx: Double = 0.0, var ny: Double = 0.0, var nz: Double = 0.0, var box: Box? = null)

    private fun ray(i: Double, j: Double): V {
        val sx = (i - w / 2.0) / focal
        val sy = -(j - h / 2.0) / focal
        return (fwd + right * sx + up * sy).norm()
    }

    private fun boxHit(o: V, d: V, b: Box, hit: Hit, tMax: Double): Boolean {
        var t0 = 1e-4
        var t1 = tMax
        var axis = -1
        var sign = 0.0
        for (a in 0..2) {
            val oa = when (a) { 0 -> o.x; 1 -> o.y; else -> o.z }
            val da = when (a) { 0 -> d.x; 1 -> d.y; else -> d.z }
            val lo = when (a) { 0 -> b.x0; 1 -> b.y0; else -> b.z0 }
            val hi = when (a) { 0 -> b.x1; 1 -> b.y1; else -> b.z1 }
            if (abs(da) < 1e-12) {
                if (oa < lo || oa > hi) return false
                continue
            }
            var ta = (lo - oa) / da
            var tb = (hi - oa) / da
            var s = -1.0
            if (ta > tb) { val x = ta; ta = tb; tb = x; s = 1.0 }
            if (ta > t0) { t0 = ta; axis = a; sign = s }
            if (tb < t1) t1 = tb
            if (t0 > t1) return false
        }
        if (axis < 0) return false
        val keep = b.keep
        if (keep != null) {
            // Thin shaped object: the entry face if solid there, else the exit face
            for (tt in doubleArrayOf(t0, t1)) {
                if (tt < 1e-4 || tt > tMax) continue
                val x = o.x + d.x * tt
                val y = o.y + d.y * tt
                val z = o.z + d.z * tt
                if (keep(x, y, z)) {
                    hit.t = tt
                    hit.nx = if (axis == 0) sign else 0.0
                    hit.ny = if (axis == 1) sign else 0.0
                    hit.nz = if (axis == 2) sign else 0.0
                    if (tt == t1) { hit.nx = -d.x.sign0(); hit.ny = 0.0; hit.nz = -d.z.sign0() }
                    hit.box = b
                    return true
                }
            }
            return false
        }
        if (b.r > 0 || b.field != null) {
            // Rounded: march from where the ray enters the box
            var t = t0
            for (step in 0 until 64) {
                val x = o.x + d.x * t
                val y = o.y + d.y * t
                val z = o.z + d.z * t
                val dist = b.sdf(x, y, z)
                if (dist < 4e-4) {
                    val e = 1e-3
                    val gx = b.sdf(x + e, y, z) - b.sdf(x - e, y, z)
                    val gy = b.sdf(x, y + e, z) - b.sdf(x, y - e, z)
                    val gz = b.sdf(x, y, z + e) - b.sdf(x, y, z - e)
                    val gl = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(1e-9)
                    hit.t = t; hit.nx = gx / gl; hit.ny = gy / gl; hit.nz = gz / gl; hit.box = b
                    return true
                }
                t += dist
                if (t > t1) return false
            }
            return false
        }
        hit.t = t0
        hit.nx = if (axis == 0) sign else 0.0
        hit.ny = if (axis == 1) sign else 0.0
        hit.nz = if (axis == 2) sign else 0.0
        hit.box = b
        return true
    }

    private fun Double.sign0() = if (abs(this) < 0.3) 0.0 else kotlin.math.sign(this)

    /**
     * Curtain at a window's side, tied at half height: [outer] its fixed edge along the wall, [edge] the
     * window's edge, [dir] +1 if the window lies towards larger values. Flat against the wall.
     */
    private fun curtain(alongX: Boolean, wallPos: Double, inward: Double, outer: Double, edge: Double, dir: Double): Box {
        val top = edge + 0.1 * dir
        val tieAt = outer + 0.08 * dir
        val bottom = edge - 0.06 * dir
        val inner = { y: Double ->
            val tie = 1.2
            if (y > tie) tieAt + (top - tieAt) * ((y - tie) / 0.96).coerceIn(0.0, 1.0).let { Math.pow(it, 1.3) }
            else tieAt + (bottom - tieAt) * ((tie - y) / 0.7).coerceIn(0.0, 1.0).let { Math.pow(it, 0.8) }
        }
        val lo = min(outer, edge + 0.16 * dir)
        val hi = max(outer, edge + 0.16 * dir)
        val keep = { x: Double, y: Double, z: Double ->
            val a = if (alongX) x else z
            val inn = inner(y)
            if (dir > 0) a >= outer && a <= inn else a <= outer && a >= inn
        }
        val d0 = min(wallPos, wallPos + inward)
        val d1 = max(wallPos, wallPos + inward)
        return if (alongX) Box(lo, 0.5, d0, hi, 2.16, d1, CURTAIN, keep = keep)
        else Box(d0, 0.5, lo, d1, 2.16, hi, CURTAIN, keep = keep)
    }

    private fun trace(o: V, d: V): Hit {
        val hit = Hit()
        // The room's inside faces
        val tx = if (d.x > 0) (RW - o.x) / d.x else -o.x / d.x
        val ty = if (d.y > 0) (RH - o.y) / d.y else -o.y / d.y
        val tz = if (d.z > 0) (RD - o.z) / d.z else -o.z / d.z
        if (tx <= ty && tx <= tz) { hit.t = tx; hit.nx = if (d.x > 0) -1.0 else 1.0 }
        else if (ty <= tz) { hit.t = ty; hit.ny = if (d.y > 0) -1.0 else 1.0 }
        else { hit.t = tz; hit.nz = if (d.z > 0) -1.0 else 1.0 }
        val tmp = Hit()
        for (b in boxes) if (boxHit(o, d, b, tmp, hit.t)) {
            hit.t = tmp.t; hit.nx = tmp.nx; hit.ny = tmp.ny; hit.nz = tmp.nz; hit.box = b
        }
        return hit
    }

    private fun blocked(p: V, l: V): Boolean {
        val d = l - p
        val dist = d.len()
        val dn = d * (1.0 / dist)
        val tmp = Hit()
        for (b in boxes) if (b.shadow && boxHit(p, dn, b, tmp, dist)) return true
        return false
    }

    /** Light from point [l] at [p] with normal [nv]: soft shadow from a few points round it. */
    private fun light(p: V, nv: V, l: V, power: Double, fall: Double, soft: Double): Double {
        val d = l - p
        val d2 = d.dot(d)
        val ndl = nv.dot(d) / sqrt(d2)
        if (ndl < -0.15) return 0.0
        val wrap = (ndl + 0.15) / 1.15
        val q = p + nv * 0.003
        var vis = 0.0
        val offs = if (soft == 0.0) listOf(V(0.0, 0.0, 0.0))
        else listOf(V(0.0, soft, soft), V(0.0, -soft * 0.5, -soft), V(-soft * 0.5, soft * 0.4, -soft * 0.3))
        for (o in offs) if (!blocked(q, l + o)) vis += 1.0 / offs.size
        return power * wrap * vis / (1 + fall * d2)
    }

    private fun shadePixel(i: Int, j: Int) {
        val k = j * w + i
        val d = ray(i + 0.5, j + 0.5)
        var hit = trace(cam, d)
        var p = cam + d * hit.t
        var m: Int
        var nv = V(hit.nx, hit.ny, hit.nz)
        val b = hit.box
        var col: Int
        if (b == null) {
            // A window? The glass sits back in the log wall; the opening's sides show the wall's depth
            val win = windows.firstOrNull { wn ->
                val onWall = if (wn.alongX) hit.nz != 0.0 && abs(p.z - wn.wall) < 1e-6 else hit.nx != 0.0 && abs(p.x - wn.wall) < 1e-6
                onWall && (if (wn.alongX) p.x else p.z) in wn.a0..wn.a1 && p.y in wn.y0..wn.y1
            }
            if (win != null) {
                val glass = win.wall + win.out * win.depth
                val tg = if (win.alongX) (glass - cam.z) / d.z else (glass - cam.x) / d.x
                val g = cam + d * tg
                val a = if (win.alongX) g.x else g.z
                val a0 = win.a0
                val a1 = win.a1
                if (a < a0 || a > a1 || g.y < win.y0 || g.y > win.y1) {
                    // Reveal: where the ray leaves the opening
                    m = REVEAL
                    val camA = if (win.alongX) cam.x else cam.z
                    val dA = if (win.alongX) d.x else d.z
                    val ta = if (a < a0) (a0 - camA) / dA else if (a > a1) (a1 - camA) / dA else 1e9
                    val tyy = if (g.y < win.y0) (win.y0 - cam.y) / d.y else if (g.y > win.y1) (win.y1 - cam.y) / d.y else 1e9
                    val t = min(ta, tyy)
                    p = cam + d * t
                    val side = if (a < a0) 1.0 else -1.0
                    nv = if (tyy < ta) V(0.0, if (g.y < win.y0) 1.0 else -1.0, 0.0)
                    else if (win.alongX) V(side, 0.0, 0.0) else V(0.0, 0.0, side)
                    hit.t = t
                    col = mix(rgb("#a87448"), logDark, 0.15)
                } else {
                    p = g
                    hit.t = tg
                    val span = a1 - a0
                    val fw = min(0.06, span * 0.12)
                    var frame = a - a0 < fw || a1 - a < fw || g.y - win.y0 < fw || win.y1 - g.y < fw
                    for (c in 1 until win.cols) if (abs(a - (a0 + span * c / win.cols)) < 0.022) frame = true
                    if (abs(g.y - win.transom) < 0.02) frame = true
                    if (frame) {
                        m = FRAME
                        col = rgb("#c99a62")
                    } else {
                        m = SKY
                        col = outside(d)
                        val cl = cloudAt(d)
                        veiled[k] = cl > 0.5
                        openSky[k] = outsideSky
                        cloudD[k] = cl.toFloat()
                        azEl(d).let { u[k] = it[0].toFloat(); v[k] = it[1].toFloat() }
                        // Frost creeping in from the panes' edges in hard frost
                        val reach = if (sky.temp.isNaN()) 0.0 else 0.01 + 0.14 * smooth(-10.0, -30.0, sky.temp)
                        if (reach > 0.012) {
                            var e = min(min(a - a0, a1 - a), min(g.y - win.y0, win.y1 - g.y)) - fw
                            for (c in 1 until win.cols) e = min(e, abs(a - (a0 + span * c / win.cols)) - 0.022)
                            e = min(e, abs(g.y - win.transom) - 0.02)
                            val nz = noise(a * 30, g.y * 30, 5) * 0.6 + noise(a * 90, g.y * 90, 6) * 0.4
                            if (e < reach * (0.35 + nz)) {
                                val frost = tri(rgb("#8a9ac0"), rgb("#c8c4dc"), rgb("#f2f6fa"))
                                col = mix(col, frost, 0.5 + 0.35 * (1 - e / reach).coerceIn(0.0, 1.0))
                                veiled[k] = true
                                frosted[k] = true
                            }
                        }
                        val x = k % w
                        val y = k / w
                        skyX0 = min(skyX0, x); skyX1 = max(skyX1, x); skyY0 = min(skyY0, y); skyY1 = max(skyY1, y)
                    }
                }
            } else {
                m = if (hit.ny > 0) FLOOR else if (hit.ny < 0) CEIL else WALL
                col = when (m) {
                    FLOOR -> floorColor(p)
                    CEIL -> boardColor(p.x, p.z, ceilC, 0.13)
                    else -> logColor(if (hit.nx != 0.0) p.z else p.x, p.y, if (hit.nx != 0.0) (if (hit.nx > 0) 1 else 2) else (if (hit.nz > 0) 3 else 4))
                }
            }
        } else {
            m = b.m
            col = when (m) {
                STONE -> if (nv.x < -0.95 && p.x < FX + 0.01 && inFire(p.z, p.y)) { m = FIRE; 0 } else stoneColor(p, nv)
                BEAM -> mix(rgb("#6e4526"), logDark, 0.1 + 0.15 * hash((p.x * 9).toInt(), 7))
                MANTEL -> mix(rgb("#9a6436"), rgb("#6e4424"), (if (nv.y > 0.5) 0.0 else 0.5) + 0.3 * hash((p.z * 25).toInt(), (p.x * 25).toInt()))
                POT -> if (p.y > 1.34) rgb("#3a3430") else mix(rgb("#26221f"), rgb("#4a423a"), hash((p.y * 60).toInt(), 3))
                BENCH -> boardColor(p.y + (if (nv.x != 0.0) 0.0 else p.x), p.z, rgb("#94612f"), 0.13)
                HIDE -> hideColor(p)
                CUSHION -> patternColor(p, rgb("#a8222c"), rgb("#ead9bc"), 0.05)
                CUSHION2 -> patternColor(p, rgb("#5c6470"), rgb("#d8d2c6"), 0.045)
                BLANKET -> {
                    val a = ((p.z * 14).toInt() + (p.x * 14).toInt()) % 2 == 0
                    val stripe = ((p.z * 28).toInt() % 4 == 0) || ((p.x * 28).toInt() % 4 == 0)
                    if (stripe) rgb("#e2d2b0") else if (a) rgb("#8a2028") else rgb("#6a1a22")
                }
                CURTAIN -> curtainColor(p, nv)
                DOG -> dogColor(p)
                BASKET -> {
                    val wv = ((p.y * 60).toInt() + (if (abs(nv.x) > 0.5) p.z else p.x).times(30).toInt()) % 2 == 0
                    if (wv) rgb("#b08a52") else rgb("#8a6a3a")
                }
                SLATE -> mix(rgb("#3a3836"), rgb("#4a4642"), hash((p.x * 8).toInt(), (p.z * 8).toInt()))
                WOODPILE -> woodpileColor(p, nv)
                TABLE -> if (nv.y > 0) boardColor(p.z, p.x, rgb("#a8743e"), 0.19) else rgb("#7c5028")
                CHAIR -> rgb("#8a5a2c")
                FUR -> furColor(p)
                CANDLE -> rgb("#efe6d0")
                SPRIG -> if (hash((p.x * 60).toInt(), (p.z * 60).toInt()) < 0.25) rgb("#b3242e") else
                    mix(rgb("#1f4a2a"), rgb("#2f6a3a"), hash((p.x * 40).toInt(), (p.z * 40).toInt()))
                else -> rgb("#ff00ff")
            }
        }
        mat[k] = m.toByte()
        base[k] = col
        depth[k] = hit.t.toFloat()
        if (m == FIRE) {
            u[k] = ((p.z - FZ0) / (FZ1 - FZ0)).toFloat()
            v[k] = ((p.y - FY0) / (FY1 - FY0)).toFloat()
        }
        if (m == SKY || m == FIRE) return
        // Light
        fireA[k] = light(p, nv, lightA, 1.25, 0.55, 0.06).toFloat()
        fireB[k] = light(p, nv, lightB, 1.1, 0.55, 0.06).toFloat()
        candle[k] = light(p, nv, candleL, 0.9, 6.0, 0.0).toFloat()
        // Warm glow filling the room from the fire (light off the hearth, walls and ceiling), no shadows
        val fd = fillL - p
        val fd2 = fd.dot(fd)
        val fwrap = ((nv.dot(fd) / sqrt(fd2) + 0.6) / 1.6).coerceAtLeast(0.0)
        fireB[k] += (0.55 * fwrap / (1 + 0.22 * fd2)).toFloat()
        // The oil lamp: steady; out in daylight
        lamp[k] = light(p, nv, lampL, 0.75, 4.0, 0.0).toFloat()
        // Glow round the fire opening on the stones
        if (m == STONE && hit.nx < 0) {
            val dz = max(0.0, max(FZ0 - p.z, p.z - FZ1))
            val dy = max(0.0, max(FY0 - p.y, p.y - FY1))
            fireA[k] += (0.7 * exp(-(dz * dz + dy * dy) / 0.02)).toFloat()
        }
        // Dim corners and edges a little; slightly darker towards the screen edges
        var ao = 1.0
        if (b == null || m == REVEAL) {
            val e = min(
                min(min(p.x, RW - p.x), min(p.z, RD - p.z)).let { if (hit.nx != 0.0) min(p.z, RD - p.z) else if (hit.nz != 0.0) min(p.x, RW - p.x) else it },
                min(p.y, RH - p.y).let { if (hit.ny != 0.0) 9.0 else it },
            )
            ao = 0.55 + 0.45 * smooth(0.0, 0.45, e)
        }
        val cx = (i - w / 2.0) / (w / 2.0)
        val cy = (j - h / 2.0) / (h / 2.0)
        val vig = 1 - 0.28 * (cx * cx * 0.8 + cy * cy)
        // Cool snow light through the windows
        var win = 0.0
        for (wl in winL) {
            val wd = wl - p
            val wd2 = wd.dot(wd)
            win += 0.3 * ((nv.dot(wd) / sqrt(wd2) + 0.3) / 1.3).coerceAtLeast(0.0) / (1 + 1.6 * wd2)
        }
        amb[k] = ((0.14 + if (m == DOG) 0.22 else 0.0) * ao * vig).toFloat()
        winLight[k] = (win * ao * vig).toFloat()
        fireA[k] *= (ao * vig).toFloat()
        fireB[k] *= (ao * vig).toFloat()
        candle[k] *= vig.toFloat()
        lamp[k] *= vig.toFloat()
    }

    private fun inFire(z: Double, y: Double): Boolean {
        if (z < FZ0 || z > FZ1 || y < FY0) return false
        val q = (z - FZ0) / (FZ1 - FZ0)
        return y < FY1 - 0.1 + 0.1 * sin(PI * q)
    }

    private fun logColor(a: Double, y: Double, wall: Int): Int {
        val lh = 0.19
        val k = floor(y / lh).toInt()
        val f = y / lh - k
        if (f < 0.08) return mix(logDark, rgb("#5a3a20"), hash(k, wall, (a * 7).toInt()) * 0.4)
        val round = 0.72 + 0.34 * sin(PI * (f - 0.08) / 0.92)
        var c = mix(logC, rgb("#a06c3c"), hash(k, wall) * 0.8)
        // Grain streaks and knots
        val g = hash(k, wall, (a * 14).toInt())
        if (g > 0.9) c = mix(c, logDark, 0.35)
        if (hash(k, wall, (a * 3).toInt() + 99) > 0.93 && abs(f - 0.5) < 0.18 && ((a * 3) % 1.0) in 0.4..0.6) c = mix(c, logDark, 0.55)
        return scale(c, round)
    }

    private fun boardColor(a: Double, along: Double, c0: Int, width: Double): Int {
        val k = floor(a / width).toInt()
        val f = a / width - k
        if (f < 0.07) return mix(c0, logDark, 0.6)
        var c = mix(c0, scale(c0, 0.8), hash(k, 3))
        if (hash(k, (along * 10).toInt()) > 0.9) c = mix(c, logDark, 0.2)
        return c
    }

    private fun floorColor(p: V): Int {
        // Rag rug between the door and the table
        if (p.x in 0.85..1.75 && p.z in 1.35..3.3) {
            if (p.z < 1.4 || p.z > 3.25) return if (((p.x * 40).toInt() % 2) == 0) rgb("#d8ccb4") else rgb("#9a8e78")
            val band = floor((p.z - 1.4) / 0.085).toInt()
            val c = rugC[(band + (band / 7) * 2) % rugC.size]
            return if (hash((p.x * 30).toInt(), band) > 0.85) scale(c, 0.85) else c
        }
        return boardColor(p.x, p.z, floorC, 0.17).let { c ->
            // Board ends at staggered places
            val k = floor(p.x / 0.17).toInt()
            val off = hash(k, 11) * 1.8
            if (((p.z + off) % 1.8) < 0.02) mix(c, logDark, 0.6) else c
        }
    }

    private val stoneC = listOf(
        rgb("#a08a70"), rgb("#8c7a68"), rgb("#b09a7c"), rgb("#7a6e66"), rgb("#9c8466"), rgb("#857868"), rgb("#a69886"),
    )

    /** Rounded field stones of different sizes and warm greys in light mortar; soot above the fire. */
    private fun stoneColor(p: V, nv: V): Int {
        val ax = abs(nv.x)
        val ay = abs(nv.y)
        val az = abs(nv.z)
        val a = if (ax >= ay && ax >= az) p.z else p.x
        val y = if (ay > ax && ay > az) p.z else p.y
        val sa = a / 0.17
        val sy = y / 0.13
        val ci = floor(sa).toInt()
        val cj = floor(sy).toInt()
        var f1 = 9.0
        var f2 = 9.0
        var id = 0
        for (di in -1..1) for (dj in -1..1) {
            val i = ci + di
            val j = cj + dj
            val px = i + 0.15 + 0.7 * hash(i, j, 31)
            val py = j + 0.15 + 0.7 * hash(i, j, 32)
            val dd = sqrt((sa - px) * (sa - px) * 0.9 + (sy - py) * (sy - py))
            if (dd < f1) { f2 = f1; f1 = dd; id = i * 7919 + j } else if (dd < f2) f2 = dd
        }
        val edge = f2 - f1
        if (edge < 0.1) return rgb("#857a6c")
        var c = stoneC[(hash(id, 5) * stoneC.size).toInt()]
        c = scale(c, 0.8 + 0.28 * smooth(0.1, 0.55, edge))
        // Soot above the opening
        if (ax > 0.9 && p.z in FZ0 - 0.05..FZ1 + 0.05 && p.y in FY1 - 0.1..FY1 + 0.3) c = mix(c, rgb("#2a2420"), 0.55 * (1 - (p.y - FY1 + 0.1) / 0.4))
        return c
    }

    private fun hideColor(p: V): Int {
        val t = hash((p.x * 70).toInt(), (p.z * 70).toInt(), (p.y * 70).toInt())
        // Reindeer hide: pale belly along the middle, brown back towards the edges
        val mid = 1 - min(1.0, abs(p.x - 0.27) / 0.3)
        val c0 = mix(rgb("#6e5846"), rgb("#cdbda4"), smooth(0.25, 0.75, mid))
        return mix(c0, rgb("#e6d8c0"), t * 0.25)
    }

    private fun patternColor(p: V, c0: Int, c1: Int, cell: Double): Int {
        val i = floor((p.x + p.y) / cell).toInt()
        val j = floor((p.z + p.y) / cell).toInt()
        return if ((i + j) % 3 == 0 && hash(i, j) > 0.3) c1 else c0
    }

    private fun curtainColor(p: V, nv: V): Int {
        val a = if (abs(nv.x) > abs(nv.z)) p.z else p.x
        // Folds, and the curtain gathered by a tie at half height
        val fold = 0.74 + 0.26 * sin(a * 55 + p.y * 3)
        var c = rgb("#efe4cc")
        val fi = floor(a / 0.05).toInt()
        val fj = floor(p.y / 0.06).toInt()
        if (hash(fi, fj, 41) > 0.82) c = if (hash(fi, fj, 42) > 0.5) rgb("#b0464a") else rgb("#6a8a5a")
        if (abs(p.y - 1.2) < 0.03) c = rgb("#8a2a2e")
        return scale(c, fold)
    }

    private fun woodpileColor(p: V, nv: V): Int {
        if (nv.x < 0) {
            // Log ends in rows
            val r = 0.06
            val cy = floor(p.y / (2 * r)).toInt()
            val cz = floor((p.z + (cy % 2) * r) / (2 * r)).toInt()
            val dy = p.y - (cy + 0.5) * 2 * r
            val dz = p.z + (cy % 2) * r - (cz + 0.5) * 2 * r
            val dd = sqrt(dy * dy + dz * dz)
            return when {
                dd > r * 0.95 -> rgb("#24160c")
                dd > r * 0.78 -> rgb("#5a3a1e")
                ((dd / r * 3).toInt() % 2) == 0 -> rgb("#c89a60")
                else -> rgb("#b0844e")
            }
        }
        return mix(rgb("#4a3a2a"), rgb("#6e5a44"), hash((p.z * 16).toInt(), (p.x * 16).toInt()))
    }

    private fun furColor(p: V): Int {
        val t = hash((p.x * 50).toInt(), (p.y * 50).toInt())
        val darkBack = p.y > 0.86 || abs(p.x - 2.13) < 0.05
        val c0 = if (darkBack) rgb("#3a2c20") else rgb("#5e4c3a")
        return mix(c0, if (darkBack) rgb("#2a1e16") else rgb("#86745e"), t)
    }

    // ---- The dog, lying on the rug with its head up towards the fire ----

    /** An ellipsoid of the dog in its own coordinates: x forwards, z to the side, round [dogX], [dogZ]. */
    private inner class Part(val x: Double, val y: Double, val z: Double, val rx: Double, val ry: Double, val rz: Double, val id: Int) {
        fun dist(px: Double, py: Double, pz: Double): Double {
            val wx = px - dogX
            val wz = pz - dogZ
            val lx = (wx * dogCos + wz * dogSin) / dogSize
            val lz = (-wx * dogSin + wz * dogCos) / dogSize
            val ax = (lx - x) / rx
            val ay = (py / dogSize - y) / ry
            val az = (lz - z) / rz
            val k0 = sqrt(ax * ax + ay * ay + az * az)
            val bx = ax / rx
            val by = ay / ry
            val bz = az / rz
            val k1 = sqrt(bx * bx + by * by + bz * bz).coerceAtLeast(1e-9)
            return k0 * (k0 - 1) / k1 * dogSize
        }
    }

    private val dogParts = listOf(
        Part(-0.130, 0.115, 0.0, 0.21, 0.105, 0.105, 0), // body
        Part(0.050, 0.14, 0.0, 0.1, 0.12, 0.1, 1), // chest
        Part(0.140, 0.22, 0.0, 0.06, 0.085, 0.065, 2), // neck
        Part(0.200, 0.3, 0.0, 0.075, 0.07, 0.068, 3), // head
        Part(0.285, 0.282, 0.0, 0.05, 0.034, 0.036, 4), // muzzle
        Part(0.200, 0.338, -0.062, 0.034, 0.042, 0.016, 5), // ears
        Part(0.200, 0.338, 0.062, 0.034, 0.042, 0.016, 5),
        Part(0.105, 0.06, -0.05, 0.08, 0.055, 0.033, 6), // forelegs from the chest down to the floor
        Part(0.105, 0.06, 0.05, 0.08, 0.055, 0.033, 6),
        Part(0.215, 0.026, -0.05, 0.09, 0.026, 0.03, 6), // front paws
        Part(0.205, 0.026, 0.05, 0.09, 0.026, 0.03, 6),
        Part(-0.200, 0.07, -0.095, 0.11, 0.065, 0.04, 7), // hind leg, near side
        Part(-0.03, 0.03, -0.128, 0.105, 0.03, 0.034, 7), // its foot forward along the floor
        Part(-0.095, 0.02, 0.108, 0.065, 0.02, 0.025, 7), // the far hind foot peeking out
        Part(-0.360, 0.04, -0.07, 0.08, 0.026, 0.026, 8), // tail curled round
        Part(0.195, 0.372, 0.0, 0.068, 0.032, 0.066, 9), // hat
        Part(0.145, 0.425, 0.0, 0.036, 0.042, 0.032, 10),
        Part(0.105, 0.462, 0.0, 0.022, 0.022, 0.022, 11), // bobble
    )

    private fun dogField(x: Double, y: Double, z: Double): Double {
        var d = 1e9
        for (pt in dogParts) {
            val e = pt.dist(x, y, z)
            // Smooth union, so the parts grow into one body
            val k = 0.022
            val h = (0.5 + 0.5 * (e - d) / k).coerceIn(0.0, 1.0)
            d = e + (d - e) * h - k * h * (1 - h)
        }
        return d
    }

    private fun dogColor(p: V): Int {
        val lx = ((p.x - dogX) * dogCos + (p.z - dogZ) * dogSin) / dogSize
        val lz = (-(p.x - dogX) * dogSin + (p.z - dogZ) * dogCos) / dogSize
        val py = p.y / dogSize
        var best = 1e9
        var id = 0
        for (pt in dogParts) {
            val e = pt.dist(p.x, p.y, p.z)
            if (e < best) { best = e; id = pt.id }
        }
        val white = rgb("#ece4d6")
        val tan = rgb("#b46c34")
        val dark = rgb("#16100c")
        fun near(x: Double, y: Double, z: Double, r: Double) = (lx - x) * (lx - x) + (py - y) * (py - y) + (lz - z) * (lz - z) < r * r
        return when (id) {
            0 -> if (lx in -0.28..-0.08 && py > 0.15) tan else white
            3 -> when {
                near(0.258, 0.318, -0.04, 0.014) || near(0.258, 0.318, 0.04, 0.014) -> dark
                abs(lz) < 0.016 && lx > 0.2 -> white
                else -> tan
            }
            4 -> if (lx > 0.322 && py > 0.272) dark else white
            5 -> rgb("#7a4420")
            8 -> if (lx < -0.4) tan else white
            9 -> if (py < 0.358) rgb("#f4efe4") else rgb("#c8202e")
            10 -> rgb("#c8202e")
            11 -> rgb("#f4efe4")
            else -> white
        }
    }

    // ---- Outside: fell, spruces, snow and the starry sky, by direction ----

    private class Spruce(val az: Double, val el0: Double, val height: Double, val width: Double)

    // The cabin stands up on a slope: the forest is down in the valley, the fell rises beyond it
    private val spruces = listOf(
        Spruce(1.5, -12.0, 15.5, 4.0), Spruce(16.5, -10.0, 10.5, 3.0), Spruce(20.5, -8.0, 6.0, 2.0),
        Spruce(-11.0, -11.0, 14.0, 4.0), Spruce(-17.0, -9.0, 9.0, 3.0), Spruce(41.0, -9.0, 15.0, 4.5),
    )
    private val valley = -4.6

    private fun fell(az: Double) = valley + 0.7 + 4.6 * exp(-((az - 9) / 15).let { it * it }) + 2.4 * exp(-((az + 13) / 10).let { it * it }) +
        0.25 * sin(az * 0.7) + 0.12 * sin(az * 1.9 + 1)

    private fun treeline(az: Double): Double {
        val c = floor(az / 0.6).toInt()
        val f = az / 0.6 - c
        val hgt = 0.4 + 0.9 * hash(c, 21)
        return valley + hgt * (1 - abs(f - 0.5) * 1.5)
    }

    /** A colour by daylight: night, twilight (blue hour), day. */
    private fun tri(night: Int, twilight: Int, day: Int): Int =
        if (dl < 0.5) mix(night, twilight, dl / 0.5) else mix(twilight, day, (dl - 0.5) / 0.5)

    private val overcastC = tri(rgb("#262c3a"), rgb("#646a80"), rgb("#d2d6dc"))
    private val hazeC = if (sky.fog) tri(rgb("#3a4250"), rgb("#8a8ea0"), rgb("#e4e6ea")) else overcastC
    private val MOON_AZ = 15.0
    private val MOON_EL = 4.6
    private val MOON_R = 1.25

    private fun azEl(d: V) = doubleArrayOf(atan2(d.x, d.z) * 180 / PI, atan2(d.y, sqrt(d.x * d.x + d.z * d.z)) * 180 / PI)

    /** Cloud cover 0…1 in direction [d]: patches when partly cloudy, all of it when overcast. */
    private fun cloudAt(d: V): Double {
        if (sky.fog || cf >= 0.95) return 1.0
        if (cf <= 0.02) return 0.0
        val (az, el) = azEl(d).let { it[0] to it[1] }
        val nz = noise(az / 7, el / 2.2, 41) * 0.65 + noise(az / 2.5, el / 1.1, 42) * 0.35
        return smooth(1 - cf - 0.08, 1 - cf + 0.08, nz)
    }

    private fun clearSky(el: Double): Int {
        val hz = tri(rgb("#1c2848"), rgb("#c08aa8"), rgb("#bcd4ee"))
        val mid = tri(rgb("#101838"), rgb("#5a62a4"), rgb("#86b0e0"))
        val zen = tri(rgb("#05081a"), rgb("#22306a"), rgb("#4a80c8"))
        val t = (el / 12).coerceIn(0.0, 1.0)
        return if (t < 0.4) mix(hz, mid, t / 0.4) else mix(mid, zen, (t - 0.4) / 0.6)
    }

    /** The colour seen outside in direction [d] (stars and falling snow come per frame). */
    private fun outside(d: V): Int {
        outsideSky = false
        val (az, el) = azEl(d).let { it[0] to it[1] }
        val moonBoost = 1 + 0.3 * moonLight
        for (s in spruces) {
            val re = el - s.el0
            if (re < 0 || re > s.height) continue
            val fr = re / s.height
            val tiers = 6.0
            val tf = (fr * tiers) % 1.0
            val half = s.width / 2 * (1 - fr) * (0.55 + 0.45 * (1 - tf))
            val dx = az - s.az
            if (abs(dx) < half) {
                val snow = tf > 0.62 && abs(dx) < half * 0.9 && hash((az * 3).toInt(), (el * 3).toInt()) > 0.35
                val c = if (snow) scale(tri(rgb("#7d8fb3"), rgb("#b0b0c8"), rgb("#e8eef6")), moonBoost) else tri(rgb("#0a1410"), rgb("#142018"), rgb("#1e3a26"))
                return mix(c, hazeC, haze * 0.4)
            }
        }
        if (el < valley - 0.6) {
            var c = mix(tri(rgb("#34416a"), rgb("#8a90b0"), rgb("#d8e0ec")), tri(rgb("#56668e"), rgb("#b0b4cc"), rgb("#f4f6fa")), (valley - el) / 8)
            if (hash((az * 2).toInt(), (el * 4).toInt()) > 0.92) c = scale(c, if (dl > 0.7) 0.94 else 1.08)
            return mix(scale(c, moonBoost), hazeC, haze * 0.25)
        }
        val tl = treeline(az)
        if (el < tl) return mix(tri(rgb("#0c121e"), rgb("#1a2030"), rgb("#2a3a30")), hazeC, haze * 0.8)
        val fh = fell(az)
        if (el < fh) {
            // Snow-covered fell: paler towards the top, the slopes facing left lighter (flat under cloud),
            // scattered dark scrub low down
            val t = ((el - valley) / (fh - valley)).coerceIn(0.0, 1.0)
            val slope = fell(az + 0.5) - fell(az - 0.5)
            var c = mix(tri(rgb("#2c3858"), rgb("#6a7090"), rgb("#9aa8c0")), tri(rgb("#7a8cb4"), rgb("#d8bccc"), rgb("#f4f6fa")),
                t * 0.8 + 0.2 * smooth(0.0, 1.0, (fh - valley) / 5))
            c = scale(c, (1.0 + slope * 0.35 * (1 - 0.7 * cf)).coerceIn(0.75, 1.2) * moonBoost)
            if (t < 0.45 && hash((az * 2.5).toInt(), (el * 2.5).toInt(), 61) > 0.8) c = mix(c, tri(rgb("#141a2a"), rgb("#2a3040"), rgb("#4a5a50")), 0.6)
            return mix(c, hazeC, haze)
        }
        // Sky, the moon in it, clouds over both
        outsideSky = true
        var c = clearSky(el - fh)
        if (moonUp) {
            val mx = (az - MOON_AZ) * cos(el * PI / 180)
            val my = el - MOON_EL
            val dist = sqrt(mx * mx + my * my)
            val glow = (1 - dist / 4.5).coerceAtLeast(0.0)
            c = mix(c, tri(rgb("#8a9ac8"), rgb("#d8d0e0"), rgb("#ffffff")), 0.4 * glow * glow * (1 - dl))
            if (dist < MOON_R) {
                val xr = mx / MOON_R
                val yr = -my / MOON_R
                val k = cos(2 * PI * sky.moon)
                val edge = sqrt(max(0.0, 1 - yr * yr))
                val lit = if (sky.moon < 0.5) xr > k * edge else xr < -k * edge
                c = if (lit) {
                    if (hash((xr * 3 + 5).toInt(), (yr * 3 + 5).toInt(), 71) > 0.75) rgb("#d8d0b4") else rgb("#f6f0d8")
                } else mix(c, rgb("#3a4460"), 0.25)
            }
        }
        val cl = cloudAt(d)
        if (cl > 0) {
            val shade = 0.92 + 0.16 * noise(az / 1.5, el / 0.8, 43)
            c = mix(c, scale(overcastC, shade), min(1.0, cl * 1.1))
        }
        return mix(c, hazeC, haze * 0.6)
    }

    private fun placeStars() {
        val cell = 1.5
        val best = HashMap<Long, Pair<Int, Double>>()
        for (k in 0 until n) {
            if (mat[k] != SKY.toByte() || veiled[k] || dl > 0.6 || sky.fog) continue
            val d = ray(k % w + 0.5, k / w + 0.5)
            val az = atan2(d.x, d.z) * 180 / PI
            val el = atan2(d.y, sqrt(d.x * d.x + d.z * d.z)) * 180 / PI
            if (el < fell(az) + 0.4) continue
            if (moonUp && abs(az - MOON_AZ) < 2.5 && abs(el - MOON_EL) < 2.5) continue
            val ca = floor(az / cell).toInt()
            val ce = floor(el / cell).toInt()
            if (hash(ca, ce, 77) > 0.5) continue
            val sa = (ca + 0.15 + 0.7 * hash(ca, ce, 1)) * cell
            val se = (ce + 0.15 + 0.7 * hash(ca, ce, 2)) * cell
            val dist = (az - sa) * (az - sa) + (el - se) * (el - se)
            val key = ca.toLong() * 100000 + ce
            val cur = best[key]
            if (cur == null || dist < cur.second) best[key] = k to dist
        }
        val px = 0.6 * 2 * atan2(tanH, 1.0) * 180 / PI / w
        for ((key, pr) in best) {
            if (pr.second > px * px) continue
            val ca = (key / 100000).toInt()
            val ce = (key % 100000).toInt()
            // Fewer and fainter in twilight
            val pw = 0.45 + 0.55 * hash(ca, ce, 3) * hash(ca, ce, 4)
            if (dl > 0.25 && pw < 0.75) continue
            starIdx.add(pr.first)
            starPow.add((pw * (1 - smooth(0.2, 0.6, dl) * 0.6)).toFloat())
            starPhase.add((hash(ca, ce, 5) * 2 * PI).toFloat())
        }
    }

    // ---- Per frame ----

    private val firePal = intArrayOf(
        rgb("#1a0a08"), rgb("#4a120a"), rgb("#8e1c0c"), rgb("#d2420e"), rgb("#f47a16"), rgb("#ffb43c"), rgb("#ffe07a"), rgb("#fff6c8"),
    )

    private fun noise(x: Double, y: Double, s: Int): Double {
        val xi = floor(x).toInt()
        val yi = floor(y).toInt()
        val fx = x - xi
        val fy = y - yi
        val sx = fx * fx * (3 - 2 * fx)
        val sy = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi, s)
        val b = hash(xi + 1, yi, s)
        val c = hash(xi, yi + 1, s)
        val dd = hash(xi + 1, yi + 1, s)
        return a + (b - a) * sx + (c - a) * sy + (a - b - c + dd) * sx * sy
    }

    private val auroraOn = sky.aurora > 0 && !sky.fog && dl < 0.45
    private val auroraPower = (if (sky.aurora >= 2) 1.5 else 0.7) * (1 - smooth(0.15, 0.45, dl))
    private val auroraGreen = rgb("#6dffa8")
    private val auroraViolet = rgb("#c070ff")

    /**
     * Northern lights over sky pixel [k] at [t]: curtains with a sharp bright lower edge that drifts and
     * folds slowly, rays along them, fading upwards (violet high up when strong); behind clouds and the fell.
     */
    private fun aurora(k: Int, t: Double): Int {
        val az = u[k].toDouble()
        val el = v[k].toDouble()
        val low = 0.8 + 0.9 * sin(az * 0.11 + t * 0.18) + 0.5 * sin(az * 0.37 - t * 0.41)
        val tall = if (sky.aurora >= 2) 7.0 else 4.0
        val a = if (el < low) exp(-((low - el) / 0.5).let { it * it }) else exp(-(el - low) / tall)
        val rays = 0.65 + 0.35 * sin(az * 2.1 + t * 0.9 + 2 * sin(az * 0.5 + t * 0.3))
        var s = a * rays * auroraPower * (1 - cloudD[k])
        s = floor(s * 6 + dither[k]) / 6
        if (s <= 0) return base[k]
        val col = if (sky.aurora >= 2) mix(auroraGreen, auroraViolet, ((el - low - 2.0) / 2.5).coerceIn(0.0, 1.0)) else auroraGreen
        return mix(base[k], col, min(0.92, s))
    }

    /** Fire's brightness at time [t] seconds: two lights wavering apart. */
    private fun flicker(t: Double, s: Int) =
        0.82 + 0.1 * sin(t * 7.3 + s) + 0.07 * sin(t * 13.1 + 2 * s) + 0.1 * (noise(t * 6, 0.0, s) - 0.5)

    /** Lights and animates the frame at [t] seconds into [pixels]. */
    fun render(t: Double) {
        val fa = flicker(t, 1)
        val fb = flicker(t, 2)
        val fc = 0.9 + 0.1 * sin(t * 9.7) + 0.06 * (noise(t * 8, 3.0, 4) - 0.5)
        val cool = doubleArrayOf(0.72 + 0.26 * dl, 0.7 + 0.28 * dl, 0.92 + 0.08 * dl)
        val warm = doubleArrayOf(1.3, 0.86, 0.52)
        // Daylight through the windows (or moonlight off the snow); the oil lamp is out by day
        val winScale = 1.0 + 0.8 * moonLight + dl * 7.0 * (1 - 0.35 * cf) * (1 - 0.5 * haze)
        val dayAmb = 0.1 * dl
        val levels = 7.0
        val sparkleFrame = floor(t * 8).toInt()
        for (k in 0 until n) {
            val m = mat[k].toInt()
            if (m == SKY) { pixels[k] = if (auroraOn && openSky[k] && !frosted[k]) aurora(k, t) else base[k]; continue }
            if (m == FIRE) { pixels[k] = fireColor(u[k].toDouble(), v[k].toDouble(), t); continue }
            val fire = fa * fireA[k] + fb * fireB[k] + fc * candle[k] + lampOn * lamp[k]
            val cold = amb[k] * (1 + dayAmb / 0.14) + winScale * winLight[k]
            var l = cold + fire
            if (m == CANDLE) l += 0.5
            // Banded, dithered light like pixel art
            l = floor(l * levels + dither[k]) / levels
            val wt = (fire / (cold + fire + 1e-4)).coerceIn(0.0, 1.0)
            val c = base[k]
            val kr = l * (cool[0] + (warm[0] - cool[0]) * wt)
            val kg = l * (cool[1] + (warm[1] - cool[1]) * wt)
            val kb = l * (cool[2] + (warm[2] - cool[2]) * wt)
            pixels[k] = pack(r(nightC) + r(c) * kr, g(nightC) + g(c) * kg, b(nightC) + b(c) * kb)
        }
        // A dark outline round the dog, as in the pixel art outside
        // (drawn just outside it, so thin parts such as the feet keep their colour)
        if (dog) for (k in 0 until n) {
            if (mat[k] == DOG.toByte()) continue
            val x = k % w
            val edge = (x > 0 && mat[k - 1] == DOG.toByte()) || (x < w - 1 && mat[k + 1] == DOG.toByte()) ||
                (k >= w && mat[k - w] == DOG.toByte()) || (k + w < n && mat[k + w] == DOG.toByte())
            if (edge) pixels[k] = mix(pixels[k], rgb("#1a1410"), 0.75)
        }
        // Stars twinkle; now and then a bright one sparkles with a small cross
        for (s in starIdx.indices) {
            val k = starIdx[s]
            val pw = starPow[s]
            val tw = 0.55 + 0.45 * sin(t * (1.3 + pw * 2.1) + starPhase[s])
            val c = mix(base[k], rgb("#fff8e0"), pw * tw)
            pixels[k] = c
            if (pw > 0.7 && hash(s, sparkleFrame / 6) > 0.8 && tw > 0.6) {
                for (o in intArrayOf(-1, 1, -w, w)) {
                    val q = k + o
                    if (q in 0 until n && mat[q] == SKY.toByte()) pixels[q] = mix(base[q], rgb("#c8d4ff"), 0.45)
                }
            }
        }
        drawFall(t)
        drawThermometer()
        drawCandleFlames(t)
        drawLamp(t)
        drawHimmeli(t)
    }

    private fun fireColor(x: Double, y: Double, t: Double): Int {
        // Logs at the bottom with glowing cracks
        if (y < 0.22) {
            val log1 = abs(y - 0.1 - (x - 0.5) * 0.12) < 0.07 && x in 0.12..0.9
            val log2 = abs(y - 0.16 + (x - 0.5) * 0.18) < 0.06 && x in 0.2..0.95
            if (log1 || log2) {
                val ember = noise(x * 14, y * 10 + t * 0.6, 7)
                return if (ember > 0.72) firePal[5] else if (ember > 0.55) firePal[3] else rgb("#2a1610")
            }
        }
        val env = (1 - abs(x - 0.5) * 2.1).coerceAtLeast(0.0) * (1.05 - y)
        val nz = noise(x * 5.5, y * 3.2 - t * 2.6, 11) * 0.65 + noise(x * 11, y * 6 - t * 4.1, 12) * 0.35
        val heat = env * (0.55 + nz) * 1.25 - y * 0.25
        val idx = (heat * 7).toInt().coerceIn(0, 7)
        return if (idx == 0) mix(firePal[0], firePal[1], (0.3 - y * 0.3).coerceIn(0.0, 1.0)) else firePal[idx]
    }

    private fun project(p: V): DoubleArray? {
        val q = p - cam
        val z = q.dot(fwd)
        if (z < 0.05) return null
        return doubleArrayOf(w / 2.0 + q.dot(right) / z * focal, h / 2.0 - q.dot(up) / z * focal, z)
    }

    private fun put(x: Int, y: Int, c: Int, z: Double = 0.0) {
        if (x < 0 || y < 0 || x >= w || y >= h) return
        val k = y * w + x
        if (z > 0 && depth[k] < z) return
        pixels[k] = c
    }

    private fun drawCandleFlames(t: Double) {
        for ((i, tip) in candleTips.withIndex()) {
            val s = project(tip) ?: continue
            val x = floor(s[0]).toInt()
            val y = floor(s[1]).toInt()
            val sway = if (noise(t * 3, i * 5.0, 9) > 0.7) 1 else 0
            put(x, y - 1, rgb("#ffd27a"))
            put(x + sway, y - 2, rgb("#fff3c0"))
            if (noise(t * 5, i * 3.0, 10) > 0.4) put(x, y - 3, rgb("#ffb347"))
        }
    }

    /** Snow, sleet or rain falling past the windows (only on the clear glass), slanting with the wind. */
    private fun drawFall(t: Double) {
        val f = sky.fall ?: return
        if (skyX1 < skyX0) return
        val bw = skyX1 - skyX0 + 1
        val bh = skyY1 - skyY0 + 1
        val inten = sky.intensity.coerceIn(0.05, 1.0)
        val count = (bw * bh * (0.015 + 0.07 * inten)).toInt()
        val flakeC = tri(rgb("#c8d0e8"), rgb("#e0dcec"), rgb("#ffffff"))
        val dropC = tri(rgb("#7a88a4"), rgb("#a0a8c0"), rgb("#c4ccd8"))
        for (q in 0 until count) {
            val near = hash(q, 1) > 0.6
            val rain = f == Fall.RAIN || (f == Fall.SLEET && hash(q, 4) > 0.5)
            val vy = if (rain) (if (near) 75.0 else 50.0) else (if (near) 10.0 else 6.0) * (0.8 + 0.4 * hash(q, 5))
            val vx = vy * (if (rain) 0.15 else 0.25 + 0.3 * inten)
            val sway = if (rain) 0.0 else sin(t * 1.6 + q) * 0.9
            val x = skyX0 + ((hash(q, 2) * bw + vx * t + sway) % bw + bw) % bw
            val y = skyY0 + ((hash(q, 3) * bh + vy * t) % bh + bh) % bh
            val len = if (rain) (if (near) 3 else 2) else 1
            for (s in 0 until len) {
                val px = floor(x - s * 0.2).toInt()
                val py = floor(y).toInt() - s
                if (px < 0 || py < 0 || px >= w || py >= h) continue
                val k = py * w + px
                if (mat[k] != SKY.toByte() || frosted[k]) continue
                pixels[k] = mix(pixels[k], if (rain) dropC else flakeC, if (rain) 0.45 else if (near) 0.95 else 0.7)
                if (!rain && near && px + 1 < w && mat[k + 1] == SKY.toByte()) pixels[k + 1] = mix(pixels[k + 1], flakeC, 0.6)
            }
        }
    }

    /** Window thermometer outside the big window's right pane: the red column shows the outdoor temperature. */
    private fun drawThermometer() {
        val temp = sky.temp
        if (temp.isNaN()) return
        val s = project(V(2.44, 1.22, RD + DEPTH_IN_WALL + 0.03)) ?: return
        val x0 = floor(s[0]).toInt() - 1
        val y0 = floor(s[1]).toInt() - 10
        val plate = mix(tri(rgb("#6e6c78"), rgb("#a8a4b4"), rgb("#ecece6")), rgb("#a08060"), 0.15 * (1 - dl))
        val tube = tri(rgb("#8a8a94"), rgb("#c0bec8"), rgb("#f8f8f4"))
        val red = tri(rgb("#8a1a20"), rgb("#b02028"), rgb("#d8242e"))
        // -40…+30 °C over the tube's 9 pixels
        val top = (8 - ((temp + 40) / 70 * 8)).toInt().coerceIn(0, 8)
        for (r in 0 until 11) for (q in 0 until 3) {
            val c = when {
                r >= 9 -> if (q == 1 || r == 9) red else plate
                q == 1 -> if (r >= top) red else tube
                // Marks at +20, 0 (darker) and -20
                else -> if (q == 0 && r == 3) scale(plate, 0.5) else if (q == 0 && (r == 1 || r == 6)) scale(plate, 0.75) else plate
            }
            val x = x0 + q
            val y = y0 + r
            if (x < 0 || y < 0 || x >= w || y >= h) continue
            val k = y * w + x
            if (mat[k] == SKY.toByte() && !frosted[k]) pixels[k] = c
        }
    }

    private val lampSprite = arrayOf(
        "..g..",
        ".gYg.",
        "gYWYg",
        "gYOYg",
        ".gYg.",
        "..b..",
        ".bbb.",
        "bbbbb",
    )

    /** Oil lamp on the wall: brass base, glass globe with the flame. */
    private fun drawLamp(t: Double) {
        val s = project(V(lampL.x, 1.4, RD - 0.06)) ?: return
        val x0 = floor(s[0]).toInt() - 2
        val y0 = floor(s[1]).toInt() - 7
        val glow = 0.9 + 0.1 * sin(t * 3.1)
        val lit = lampOn > 0.5
        for ((r, row) in lampSprite.withIndex()) for ((q, ch) in row.withIndex()) {
            val c = when (ch) {
                'g' -> rgb("#d8b060")
                'Y' -> if (lit) scale(rgb("#ffe7a0"), glow) else rgb("#b8b4a8")
                'W' -> if (lit) rgb("#fffbe8") else rgb("#9a968c")
                'O' -> if (lit) rgb("#ffb347") else rgb("#8a8478")
                'b' -> rgb("#a07830")
                else -> continue
            }
            put(x0 + q, y0 + r, c)
        }
    }

    private fun line(a: DoubleArray, b: DoubleArray, c: Int) {
        val steps = max(abs(b[0] - a[0]), abs(b[1] - a[1])).toInt() + 1
        for (s in 0..steps) {
            val f = s.toDouble() / steps
            put(floor(a[0] + (b[0] - a[0]) * f).toInt(), floor(a[1] + (b[1] - a[1]) * f).toInt(), c, a[2] + (b[2] - a[2]) * f)
        }
    }

    /** Straw himmeli hanging from the beam above the table, turning slowly. */
    private fun drawHimmeli(t: Double) {
        val cx = 2.18
        val cz = 4.3
        val top = 1.98
        val bottom = 1.48
        val mid = (top + bottom) / 2
        val rad = 0.2
        val ang = t * 0.25
        val straw = rgb("#c89a48")
        val strawLit = rgb("#f0c870")
        val ring = (0 until 4).map { q ->
            val a = ang + q * PI / 2
            V(cx + rad * cos(a), mid, cz + rad * sin(a))
        }
        val tp = V(cx, top, cz)
        val bt = V(cx, bottom, cz)
        val pt = project(tp) ?: return
        val pb = project(bt) ?: return
        val pr = ring.map { project(it) ?: return }
        line(project(V(cx, 2.12, cz)) ?: return, pt, rgb("#5a4030"))
        for (q in 0 until 4) {
            // Edges facing the viewer catch more light
            val facing = (ring[q] - V(cx, mid, cz)).dot(cam - V(cx, mid, cz)) > 0
            val c = if (facing) strawLit else straw
            line(pt, pr[q], c)
            line(pb, pr[q], c)
            line(pr[q], pr[(q + 1) % 4], c)
        }
    }


    // Last, once every property above is set
    init {
        for (i in 0 until n) dither[i] = (BAYER[(i / w % 4) * 4 + (i % w % 4)] + 0.5f) / 16f
        for (j in 0 until h) for (i in 0 until w) shadePixel(i, j)
        placeStars()
    }
}
