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

class MenusTest {
    private val json = """
        {"schema":1,"updated":"2026-11-30T08:05:00+02:00","menus":{
          "kalakauppa":{"source":"https://example.invalid/","days":{
            "2026-11-27":"vanha","2026-11-30":"Kalakeitto","2026-12-01":"Lihapullat ja perunamuusi","2026-12-02":""}},
          "jolie":{"days":{"bad-date":"x"}}
        }}
    """.trimIndent()

    @Test
    fun dropsPastAndEmptyDays() {
        val m = Lunch.parseMenus(json, LocalDate.of(2026, 11, 30))
        assertEquals(setOf("kalakauppa"), m.keys)
        assertEquals(mapOf(LocalDate.of(2026, 11, 30) to "Kalakeitto", LocalDate.of(2026, 12, 1) to "Lihapullat ja perunamuusi"),
            m["kalakauppa"])
    }

    @Test
    fun repoMenusFileParses() {
        Lunch.parseMenus(File("../config/menus.json").readText(), LocalDate.of(2026, 11, 30))
    }
}

class CabinInteriorTest {
    @Test
    fun rendersFireSkyAndRoom() {
        val ci = CabinInterior(96, 60)
        ci.render(0.5)
        val colors = ci.pixels.toSet()
        assertTrue("many colours", colors.size > 40)
        // Bright fire somewhere (strong red, little blue)
        assertTrue("fire", ci.pixels.any { (it shr 16 and 255) > 220 && (it and 255) < 120 })
        // Dark night sky blue in the window
        assertTrue("sky", ci.pixels.any { (it and 255) > (it shr 16 and 255) + 20 })
        val first = ci.pixels.copyOf()
        ci.render(1.7)
        assertTrue("animates", !first.contentEquals(ci.pixels))
    }
}
