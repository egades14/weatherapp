package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate

class LunchTest {
    private val config = File("../config/restaurants.json").readText()

    @Test
    fun bundledConfigMatchesRepoConfig() {
        assertEquals(config, File("src/main/assets/restaurants.json").readText())
    }

    @Test
    fun parsesConfig() {
        val list = Lunch.parseConfig(config)
        assertTrue(list.size >= 5)
        assertEquals(list.size, list.map { it.id }.toSet().size)
        val kaltio = list.first { it.id == "yllaskaltio" }
        assertEquals("12–16", Lunch.hoursOn(kaltio, LocalDate.of(2026, 12, 1)))
        assertEquals("12–15", Lunch.hoursOn(kaltio, LocalDate.of(2026, 12, 31)))
        assertEquals("12–15", Lunch.hoursOn(kaltio, LocalDate.of(2027, 2, 1)))
        assertNull(Lunch.hoursOn(kaltio, LocalDate.of(2026, 11, 28)))
    }

    @Test
    fun weekdays() {
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
            Lunch.parseDays("ma-pe"))
        assertEquals(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY), Lunch.parseDays("la–ma"))
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), Lunch.parseDays("ma, ke"))
        val kala = Lunch.parseConfig(config).first { it.id == "kalakauppa" }
        assertNull(Lunch.hoursOn(kala, LocalDate.of(2026, 12, 5))) // Saturday
    }

    @Test
    fun extractsDishFromPage() {
        val html = "<p><strong>Lounaslista</strong><br>Ti 2.12.2025 Kana &amp; Riisi<br>" +
            "Ke 3.12.2025 Makkarapihvit &amp; perunamuusi<br>Pe 5.12.2025 Pasta Bolognese<br>Saa santsata!</p>"
        val text = Lunch.htmlToText(html)
        assertEquals("Makkarapihvit & perunamuusi", Lunch.extractDay(text, LocalDate.of(2025, 12, 3)))
        assertEquals("Kana & Riisi", Lunch.extractDay(text, LocalDate.of(2025, 12, 2)))
        assertNull(Lunch.extractDay(text, LocalDate.of(2025, 12, 4)))
        assertNull(Lunch.extractDay(text, LocalDate.of(2026, 12, 3)))
    }
}
