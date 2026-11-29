package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PlacesTest {
    @Test
    fun parsesNominatim() {
        val json = """[{"lat":"67.6011","lon":"24.1523","name":"Äkäslompolo",
            "display_name":"Äkäslompolo, Kolari, Tunturi-Lapin seutukunta, Lapin maakunta, Manner-Suomi, Suomi"}]"""
        val p = Places.parseNominatim(json).single()
        assertEquals("Äkäslompolo", p.name)
        assertEquals("Lapin maakunta, Manner-Suomi, Suomi", p.detail)
        assertEquals(67.6011, p.lat, 1e-9)
    }
}
