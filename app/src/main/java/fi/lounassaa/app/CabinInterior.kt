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
class CabinInterior(val w: Int, val h: Int, private val dog: Sprite? = null) {
    /** A pixel sprite (rows of palette characters, '.' transparent) with its colours. */
    class Sprite(val rows: Array<String>, val colors: Map<Char, Int>)

    /** The frame in ARGB, filled by [render]. */
    val pixels = IntArray(w * h)

    private val n = w * h
    private val mat = ByteArray(n)
    private val base = IntArray(n)
    private val fireA = FloatArray(n)
    private val fireB = FloatArray(n)
    private val candle = FloatArray(n)
    private val amb = FloatArray(n)
    private val u = FloatArray(n)
    private val v = FloatArray(n)
    private val depth = FloatArray(n)
    private val dither = FloatArray(n)
    private val starIdx = ArrayList<Int>()
    private val starPow = ArrayList<Float>()
    private val starPhase = ArrayList<Float>()

    // Camera
    private val cam = V(0.72, 1.45, 0.82)
    private val yaw = 36.0 * PI / 180
    private val pitch = -13.0 * PI / 180
    private val tanH = tan(42.0 * PI / 180)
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

    private class Box(
        val x0: Double, val y0: Double, val z0: Double, val x1: Double, val y1: Double, val z1: Double,
        val m: Int, val shadow: Boolean = true,
    )

    private companion object {
        const val RW = 3.0
        const val RD = 5.5
        const val RH = 2.3
        // Materials
        const val WALL = 1; const val FLOOR = 2; const val CEIL = 3; const val BEAM = 4; const val STONE = 5
        const val FIRE = 6; const val SKY = 7; const val FRAME = 8; const val TABLE = 9; const val CHAIR = 10
        const val FUR = 11; const val CANDLE = 12; const val WOODPILE = 13; const val SLATE = 14
        const val MANTEL = 15; const val REVEAL = 16; const val SPRIG = 17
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
        // Stone fireplace against the east wall, a wooden mantel shelf on it, the chimney up to the ceiling
        add(Box(FX, 0.0, 0.3, RW, 1.12, 2.2, STONE))
        add(Box(FX - 0.07, 1.12, 0.24, RW, 1.18, 2.26, MANTEL))
        add(Box(2.62, 1.18, 0.75, RW, RH, 1.75, STONE))
        add(Box(1.98, 0.0, 1.18, FX, 0.05, 2.08, SLATE))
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
        // Window sills
        add(Box(NX0 - 0.05, WY0 - 0.05, RD - 0.12, NX1 + 0.05, WY0, RD, MANTEL))
        add(Box(0.0, WY0 - 0.05, WZ0 - 0.05, 0.12, WY0, WZ1 + 0.05, MANTEL))
    }

    // Fire light: two points just in front of the opening that flicker separately; the candle flames
    private val lightA = V(2.24, 0.42, 1.58)
    private val lightB = V(2.26, 0.5, 1.72)
    private val candleL = V(2.09, 1.0, 4.25)
    private val fillL = V(1.9, 0.7, 1.65)
    private val candleTips = listOf(V(2.03, 0.96, 4.29), V(2.16, 0.9, 4.21))

    // Palette
    private val nightC = rgb("#0c0a16")
    private val logC = rgb("#8a5a32")
    private val logDark = rgb("#3a2414")
    private val floorC = rgb("#9a6a3c")
    private val ceilC = rgb("#7a5030")
    private val stoneC = listOf(rgb("#8c8478"), rgb("#7a746c"), rgb("#9a9080"), rgb("#6e6a66"))
    private val mortarC = rgb("#4a443e")
    private val rugC = listOf(rgb("#b3242e"), rgb("#e8dcc4"), rgb("#b3242e"), rgb("#7a1820"), rgb("#e8dcc4"), rgb("#4d5f78"))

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
        hit.t = t0
        hit.nx = if (axis == 0) sign else 0.0
        hit.ny = if (axis == 1) sign else 0.0
        hit.nz = if (axis == 2) sign else 0.0
        hit.box = b
        return true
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
        val offs = listOf(V(0.0, 0.0, 0.0), V(0.0, soft, soft), V(0.0, -soft * 0.5, -soft), V(-soft * 0.5, soft * 0.4, -soft * 0.3))
        for (o in offs) if (!blocked(q, l + o)) vis += 0.25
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
            val north = hit.nz < 0 && p.x in NX0..NX1 && p.y in WY0..WY1
            val west = hit.nx > 0 && p.z in WZ0..WZ1 && p.y in WY0..WY1
            if (north || west) {
                val tg = if (north) (RD + DEPTH_IN_WALL - cam.z) / d.z else (-DEPTH_IN_WALL - cam.x) / d.x
                val g = cam + d * tg
                val a = if (north) g.x else g.z
                val a0 = if (north) NX0 else WZ0
                val a1 = if (north) NX1 else WZ1
                if (a < a0 || a > a1 || g.y < WY0 || g.y > WY1) {
                    // Reveal: where the ray leaves the opening
                    m = REVEAL
                    val ta = if (north) {
                        if (g.x < a0) (a0 - cam.x) / d.x else if (g.x > a1) (a1 - cam.x) / d.x else 1e9
                    } else {
                        if (g.z < a0) (a0 - cam.z) / d.z else if (g.z > a1) (a1 - cam.z) / d.z else 1e9
                    }
                    val tyy = if (g.y < WY0) (WY0 - cam.y) / d.y else if (g.y > WY1) (WY1 - cam.y) / d.y else 1e9
                    val t = min(ta, tyy)
                    p = cam + d * t
                    nv = if (tyy < ta) V(0.0, if (g.y < WY0) 1.0 else -1.0, 0.0)
                    else if (north) V(if (g.x < a0) 1.0 else -1.0, 0.0, 0.0)
                    else V(0.0, 0.0, if (g.z < a0) 1.0 else -1.0)
                    hit.t = t
                    col = mix(rgb("#a87448"), logDark, 0.15)
                } else {
                    p = g
                    hit.t = tg
                    val span = a1 - a0
                    val cols = if (north) 3 else 2
                    val fw = 0.06
                    var frame = a - a0 < fw || a1 - a < fw || g.y - WY0 < fw || WY1 - g.y < fw
                    for (c in 1 until cols) if (abs(a - (a0 + span * c / cols)) < 0.025) frame = true
                    if (abs(g.y - (WY1 - 0.32)) < 0.022) frame = true
                    if (frame) {
                        m = FRAME
                        col = rgb("#c99a62")
                    } else {
                        m = SKY
                        col = outside(d)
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
                STONE -> if (hit.nx < 0 && p.x < FX + 1e-6 && inFire(p.z, p.y)) { m = FIRE; 0 } else stoneColor(p, nv)
                BEAM -> mix(rgb("#6e4526"), logDark, 0.1 + 0.15 * hash((p.x * 9).toInt(), 7))
                MANTEL -> mix(rgb("#9a6436"), rgb("#7c4e2a"), if (nv.y > 0) 0.0 else 0.5)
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
        candle[k] = light(p, nv, candleL, 0.9, 6.0, 0.02).toFloat()
        // Warm glow filling the room from the fire (light off the hearth, walls and ceiling), no shadows
        val fd = fillL - p
        val fd2 = fd.dot(fd)
        val fwrap = ((nv.dot(fd) / sqrt(fd2) + 0.6) / 1.6).coerceAtLeast(0.0)
        fireB[k] += (0.42 * fwrap / (1 + 0.22 * fd2)).toFloat()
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
        amb[k] = (0.12 * ao * vig).toFloat()
        fireA[k] *= (ao * vig).toFloat()
        fireB[k] *= (ao * vig).toFloat()
        candle[k] *= vig.toFloat()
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

    private fun stoneColor(p: V, nv: V): Int {
        val a = if (nv.x != 0.0) p.z else p.x
        val y = if (nv.y != 0.0) p.z else p.y
        val rh = 0.15
        val row = floor(y / rh).toInt()
        val fy = y / rh - row
        val sw = 0.2 + 0.06 * hash(row, 5)
        val sa = a / sw + hash(row, 9)
        val col = floor(sa).toInt()
        val fa = sa - col
        if (fy < 0.12 || fa < 0.08) return mortarC
        val c = stoneC[(hash(row, col) * stoneC.size).toInt()]
        // Rounded stones: lighter in the middle
        val bulge = 0.8 + 0.28 * sin(PI * (fy - 0.12) / 0.88) * sin(PI * (fa - 0.08) / 0.92)
        return scale(c, bulge)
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

    // ---- Outside: fell, spruces, snow and the starry sky, by direction ----

    private class Spruce(val az: Double, val el0: Double, val height: Double, val width: Double)

    // The cabin stands up on a slope: the forest is down in the valley, the fell rises beyond it
    private val spruces = listOf(
        Spruce(1.5, -12.0, 15.5, 4.0), Spruce(16.5, -10.0, 10.5, 3.0), Spruce(20.5, -8.0, 6.0, 2.0),
        Spruce(-11.0, -11.0, 14.0, 4.0), Spruce(-17.0, -9.0, 9.0, 3.0),
    )
    private val valley = -4.6

    private fun fell(az: Double) = valley + 0.8 + 5.2 * exp(-((az - 11) / 9).let { it * it }) + 3.0 * exp(-((az + 4) / 7).let { it * it }) +
        1.5 * exp(-((az - 26) / 8).let { it * it })

    private fun treeline(az: Double): Double {
        val c = floor(az / 0.6).toInt()
        val f = az / 0.6 - c
        val hgt = 0.4 + 0.9 * hash(c, 21)
        return valley + hgt * (1 - abs(f - 0.5) * 1.5)
    }

    /** Elevation and azimuth in degrees; returns the colour seen there (no stars). */
    private fun outside(d: V): Int {
        val az = atan2(d.x, d.z) * 180 / PI
        val el = atan2(d.y, sqrt(d.x * d.x + d.z * d.z)) * 180 / PI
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
                return if (snow) rgb("#7d8fb3") else rgb("#0a1410")
            }
        }
        if (el < valley - 0.6) return mix(rgb("#34416a"), rgb("#56668e"), (valley - el) / 8).let { c ->
            if (hash((az * 2).toInt(), (el * 4).toInt()) > 0.92) scale(c, 1.08) else c
        }
        val tl = treeline(az)
        if (el < tl) return rgb("#0c121e")
        val fh = fell(az)
        if (el < fh) {
            val t = el / fh
            return if (fh - el < 0.45) rgb("#46567e") else mix(rgb("#1a233c"), rgb("#2e3c62"), t)
        }
        val t = ((el - fh) / 35).coerceIn(0.0, 1.0)
        return mix(rgb("#1c2848"), rgb("#05081a"), t)
    }

    private fun placeStars() {
        val cell = 1.5
        val best = HashMap<Long, Pair<Int, Double>>()
        for (k in 0 until n) {
            if (mat[k] != SKY.toByte()) continue
            val d = ray(k % w + 0.5, k / w + 0.5)
            val az = atan2(d.x, d.z) * 180 / PI
            val el = atan2(d.y, sqrt(d.x * d.x + d.z * d.z)) * 180 / PI
            if (el < fell(az) + 0.4) continue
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
            starIdx.add(pr.first)
            starPow.add((0.45 + 0.55 * hash(ca, ce, 3) * hash(ca, ce, 4)).toFloat())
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

    /** Fire's brightness at time [t] seconds: two lights wavering apart. */
    private fun flicker(t: Double, s: Int) =
        0.82 + 0.1 * sin(t * 7.3 + s) + 0.07 * sin(t * 13.1 + 2 * s) + 0.1 * (noise(t * 6, 0.0, s) - 0.5)

    /** Lights and animates the frame at [t] seconds into [pixels]. */
    fun render(t: Double) {
        val fa = flicker(t, 1)
        val fb = flicker(t, 2)
        val fc = 0.9 + 0.1 * sin(t * 9.7) + 0.06 * (noise(t * 8, 3.0, 4) - 0.5)
        val cool = doubleArrayOf(0.62, 0.68, 1.0)
        val warm = doubleArrayOf(1.3, 0.86, 0.52)
        val levels = 7.0
        val sparkleFrame = floor(t * 8).toInt()
        for (k in 0 until n) {
            val m = mat[k].toInt()
            if (m == SKY) { pixels[k] = base[k]; continue }
            if (m == FIRE) { pixels[k] = fireColor(u[k].toDouble(), v[k].toDouble(), t); continue }
            val fire = fa * fireA[k] + fb * fireB[k] + fc * candle[k]
            var l = amb[k] + fire
            if (m == CANDLE) l += 0.5
            // Banded, dithered light like pixel art
            l = floor(l * levels + dither[k]) / levels
            val wt = (fire / (amb[k] + fire + 1e-4)).coerceIn(0.0, 1.0)
            val c = base[k]
            val kr = l * (cool[0] + (warm[0] - cool[0]) * wt)
            val kg = l * (cool[1] + (warm[1] - cool[1]) * wt)
            val kb = l * (cool[2] + (warm[2] - cool[2]) * wt)
            pixels[k] = pack(r(nightC) + r(c) * kr, g(nightC) + g(c) * kg, b(nightC) + b(c) * kb)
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
        drawCandleFlames(t)
        drawHimmeli(t)
        drawDog()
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

    private fun drawDog() {
        val s = dog ?: return
        val foot = project(V(1.78, 0.0, 2.3)) ?: return
        val sw = s.rows[0].length
        val sh = s.rows.size
        val x0 = floor(foot[0] - sw / 2.0).toInt()
        val y0 = floor(foot[1]).toInt() - sh
        for (row in 0 until sh) for (q in 0 until sw) {
            val ch = s.rows[row][q]
            if (ch == '.') continue
            val c = s.colors[ch] ?: continue
            val x = x0 + q
            val y = y0 + row
            if (x < 0 || y < 0 || x >= w || y >= h) continue
            // Lit by the fire from the right: warmer and brighter on that side
            val lit = 0.42 + 0.4 * q / sw
            pixels[y * w + x] = pack(r(c) * lit * 1.1, g(c) * lit * 0.88, b(c) * lit * 0.66)
        }
    }

    // Last, once every property above is set
    init {
        for (i in 0 until n) dither[i] = (BAYER[(i / w % 4) * 4 + (i % w % 4)] + 0.5f) / 16f
        for (j in 0 until h) for (i in 0 until w) shadePixel(i, j)
        placeStars()
    }
}
