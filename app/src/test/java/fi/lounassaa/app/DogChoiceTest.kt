package fi.lounassaa.app

import fi.lounassaa.app.DogChoice.Go
import org.junit.Assert.assertEquals
import org.junit.Test

class DogChoiceTest {
    @Test
    fun chancesEvenWithPresents() {
        assertEquals(Go.CABIN, DogChoice.pick(0.0, giftLeft = true, deerHere = true, cabin = true))
        assertEquals(Go.CABIN, DogChoice.pick(0.069, true, true, true))
        assertEquals(Go.DEER, DogChoice.pick(0.07, true, true, true))
        assertEquals(Go.DEER, DogChoice.pick(0.139, true, true, true))
        assertEquals(Go.GIFT, DogChoice.pick(0.14, true, true, true))
        assertEquals(Go.GIFT, DogChoice.pick(0.99, true, true, true))
    }

    @Test
    fun impossibleTripFallsBack() {
        // No reindeer: its 7 % goes the usual way
        assertEquals(Go.GIFT, DogChoice.pick(0.10, true, false, true))
        // No cabin in view
        assertEquals(Go.GIFT, DogChoice.pick(0.01, true, true, false))
        assertEquals(Go.DEER, DogChoice.pick(0.5, false, true, true))
        assertEquals(Go.CABIN, DogChoice.pick(0.5, false, false, true))
        assertEquals(Go.NONE, DogChoice.pick(0.5, false, false, false))
    }

    @Test
    fun shareOverManyTaps() {
        val n = 100_000
        var cabin = 0
        var deer = 0
        for (i in 0 until n) when (DogChoice.pick((i + 0.5) / n, true, true, true)) {
            Go.CABIN -> cabin++
            Go.DEER -> deer++
            else -> {}
        }
        assertEquals(0.07, cabin.toDouble() / n, 0.001)
        assertEquals(0.07, deer.toDouble() / n, 0.001)
    }
}
