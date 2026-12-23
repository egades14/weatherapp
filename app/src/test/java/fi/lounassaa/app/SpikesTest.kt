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

    private fun excursion(v: List<Double>, step: Long = min): List<Int> {
        val ts = LongArray(v.size) { it * step }
        val f = Spikes.excursions(ts, v.toDoubleArray())
        return f.indices.filter { f[it] }
    }

    @Test
    fun carTripIsAnExcursion() {
        // Outdoors -5 °C, 6 hours in a car at +20 °C, then outdoors at the new place -9 °C
        val v = List(12 * 60) { i -> when { i < 120 -> -5.0; i < 480 -> 20.0; else -> -9.0 } }
        assertEquals((120 until 480).toList(), excursion(v))
        // The combined marks include it
        val ts = LongArray(v.size) { it * min }
        val all = Spikes.all(ts, v.toDoubleArray())
        assertTrue((120 until 480).all { all[it] })
        assertFalse(all[100] || all[500])
    }

    @Test
    fun longOrPermanentMovesAndWeatherAreKept() {
        // 9 hours away is longer than 8: kept
        val v = List(14 * 60) { i -> if (i in 60 until 600) 20.0 else -5.0 }
        assertTrue(excursion(v).isEmpty())
        // Moved for good
        assertTrue(excursion(List(600) { i -> if (i < 200) -5.0 else 21.0 }).isEmpty())
        // Not back near the old level: an abrupt rise and a smaller fall to a new level
        assertTrue(excursion(List(600) { i -> when { i < 100 -> -15.0; i < 300 -> 5.0; else -> 0.0 } }).isEmpty())
        // A front: 8 °C over 3 hours and back over 3 hours, not abrupt
        assertTrue(excursion(List(600) { i -> when { i < 100 -> 0.0; i < 280 -> (i - 100) * 8.0 / 180; i < 460 -> 8.0 - (i - 280) * 8.0 / 180; else -> 0.0 } }).isEmpty())
    }

    @Test
    fun coldExcursionAndMemoryRows() {
        // Indoor sensor taken outside for 2 hours: down and back up
        val v = List(8 * 60) { i -> if (i in 120 until 240) -10.0 else 21.0 }
        assertEquals((120 until 240).toList(), excursion(v))
        // Rows every 5 minutes from the sensor's memory
        val m = List(100) { i -> if (i in 30 until 60) 18.0 else -6.0 }
        assertEquals((30 until 60).toList(), excursion(m, 5 * min))
    }
}
