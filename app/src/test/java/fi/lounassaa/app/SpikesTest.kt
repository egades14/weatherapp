package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpikesTest {
    private val min = 60_000L

    private fun flagged(v: List<Double>, step: Long = min): List<Int> {
        val ts = LongArray(v.size) { it * step }
        val f = Spikes.flags(ts, v.toDoubleArray())
        return f.indices.filter { f[it] }
    }

    @Test
    fun shortJumpIsASpike() {
        // Outdoors -8 °C; carried indoors for 5 minutes (+18 °C), then back
        val v = List(120) { i -> if (i in 60..64) 18.0 else -8.0 + 0.01 * (i % 3) }
        assertEquals((60..64).toList(), flagged(v))
    }

    @Test
    fun lastingChangeIsKept() {
        // Moved indoors for good at minute 60
        val v = List(180) { i -> if (i >= 60) 21.0 else -8.0 }
        assertTrue(flagged(v).isEmpty())
        // An hour away and back: longer than half the window, so a real change
        val w = List(240) { i -> if (i in 60..119) 21.0 else -8.0 }
        assertTrue(flagged(w).isEmpty())
    }

    @Test
    fun smoothChangesAndNoiseAreKept() {
        // Morning warming 6 °C an hour, with 0.2 °C noise
        val v = List(240) { i -> -10.0 + i * 0.1 + if (i % 2 == 0) 0.1 else -0.1 }
        assertTrue(flagged(v).isEmpty())
        // Small wobble below the 1.5 °C floor
        val w = List(120) { i -> if (i == 50) 22.2 else 21.0 }
        assertTrue(flagged(w).isEmpty())
        assertEquals(listOf(50), flagged(List(120) { i -> if (i == 50) 23.0 else 21.0 }))
    }

    @Test
    fun edgesAndSparseDataAreNotJudged() {
        // A jump in the newest minutes waits until readings after it exist
        val v = List(62) { i -> if (i >= 60) 18.0 else -8.0 }
        assertTrue(flagged(v).isEmpty())
        // Memory rows every 5 minutes: a single odd one between steady neighbours is caught
        val m = List(40) { i -> if (i == 20) 15.0 else -5.0 }
        assertEquals(listOf(20), flagged(m, 5 * min))
        // A range of the series
        val ts = LongArray(120) { it * min }
        val x = DoubleArray(120) { i -> if (i == 70) 10.0 else 0.0 }
        val part = Spikes.flags(ts, x, 60, 80)
        assertEquals(20, part.size)
        assertTrue(part[10])
        assertFalse(part[9])
    }
}
