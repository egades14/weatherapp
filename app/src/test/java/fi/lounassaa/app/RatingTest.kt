package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class RatingTest {
    private val d = LocalDate.of(2026, 12, 28)
    private fun at(h: Int, m: Int) = Rating.periodAt(LocalDateTime.of(d, java.time.LocalTime.of(h, m)))

    @Test
    fun periodsAndTheirDates() {
        assertEquals(Rating.Period.MORNING to d, at(6, 0))
        assertEquals(Rating.Period.MORNING to d, at(12, 0))
        assertEquals(Rating.Period.DAY to d, at(12, 1))
        assertEquals(Rating.Period.DAY to d, at(21, 0))
        assertEquals(Rating.Period.NIGHT to d, at(21, 1))
        assertEquals(Rating.Period.NIGHT to d, at(23, 59))
        // After midnight the night still belongs to the evening's date
        assertEquals(Rating.Period.NIGHT to d.minusDays(1), at(0, 0))
        assertEquals(Rating.Period.NIGHT to d.minusDays(1), at(5, 59))
    }

    @Test
    fun bounds() {
        assertEquals(LocalDateTime.of(2026, 12, 28, 6, 0) to LocalDateTime.of(2026, 12, 28, 12, 0), Rating.bounds(d, Rating.Period.MORNING))
        assertEquals(LocalDateTime.of(2026, 12, 28, 12, 0) to LocalDateTime.of(2026, 12, 28, 21, 0), Rating.bounds(d, Rating.Period.DAY))
        assertEquals(LocalDateTime.of(2026, 12, 28, 21, 0) to LocalDateTime.of(2026, 12, 29, 6, 0), Rating.bounds(d, Rating.Period.NIGHT))
        // Every moment falls in the period whose bounds hold it
        for (h in 0..23) {
            val t = LocalDateTime.of(d, java.time.LocalTime.of(h, 30))
            val (p, day) = Rating.periodAt(t)
            val (a, b) = Rating.bounds(day, p)
            assertEquals(true, !t.isBefore(a) && t.isBefore(b))
        }
    }

    @Test
    fun codesAndWords() {
        for (p in Rating.Period.values()) assertEquals(p, Rating.Period.of(p.code))
        assertEquals("ikävä", Rating.word(Rating.BAD))
        assertEquals("ookoo", Rating.word(Rating.OK))
        assertEquals("hyvä", Rating.word(Rating.GOOD))
    }
}
