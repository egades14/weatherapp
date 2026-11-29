package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NamedaysTest {
    @Test
    fun dottedWithCommas() {
        val m = Namedays.parse("Päivä;Nimet\n1.1.;Uudenvuodenpäivä\n2.1.;Aapeli\n3.1.;Elmo, Elmeri, Elmer\n")
        assertEquals(listOf("Elmo", "Elmeri", "Elmer"), m["0103"])
        assertEquals(listOf("Aapeli"), m["0102"])
    }

    @Test
    fun onePerRowIsoAndColumns() {
        val m = Namedays.parse("2026-11-30;Antti\n2026-11-30;Andreas\n30;11;Atte\n")
        assertEquals(listOf("Antti", "Andreas", "Atte"), m["1130"])
    }

    @Test
    fun monthNamesAndSpaces() {
        val m = Namedays.parse("25. marraskuuta Katariina Kaija Kati\n\"24.12.\" \"Aatami, Eeva\"")
        assertEquals(listOf("Katariina", "Kaija", "Kati"), m["1125"])
        assertEquals(listOf("Aatami", "Eeva"), m["1224"])
    }

    @Test
    fun windows1252Fallback() {
        val bytes = "1.6.;Väinö".toByteArray(charset("windows-1252"))
        assertEquals(listOf("Väinö"), Namedays.parse(Namedays.decode(bytes))["0601"])
    }
}
