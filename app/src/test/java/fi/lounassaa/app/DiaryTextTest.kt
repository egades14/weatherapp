package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class DiaryTextTest {
    private val d1 = LocalDate.of(2026, 12, 25)
    private val d2 = LocalDate.of(2026, 12, 26)

    @Test
    fun titles() {
        assertEquals("pe 25.12.2026", DiaryText.title(d1))
        assertEquals("la 26.12.2026", DiaryText.title(d2))
    }

    @Test
    fun fileHasDaysInOrderAndSkipsEmpty() {
        val f = DiaryText.file(listOf(d2 to "Pakkasta.\nLunta tuli.", d1 to "  Joulupäivä.  ", LocalDate.of(2026, 12, 27) to "   "))
        assertEquals(
            "Lounassää – päiväkirja\n\n== pe 25.12.2026 ==\nJoulupäivä.\n\n== la 26.12.2026 ==\nPakkasta.\nLunta tuli.\n\n",
            f
        )
    }

    @Test
    fun previewAndDictation() {
        assertEquals("Ensimmäinen rivi", DiaryText.preview("  Ensimmäinen rivi\ntoinen"))
        assertEquals("abcd…", DiaryText.preview("abcdefgh", 5))
        assertEquals("Kävin hiihtämässä", DiaryText.appendSpoken("", "kävin hiihtämässä"))
        assertEquals("Aamulla satoi. Iltapäivällä kirkastui", DiaryText.appendSpoken("Aamulla satoi.", "iltapäivällä kirkastui"))
        assertEquals("Aamulla satoi. Sitten", DiaryText.appendSpoken("Aamulla satoi  ", "sitten"))
        assertEquals("Teksti", DiaryText.appendSpoken("Teksti", "  "))
    }
}
