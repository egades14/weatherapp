package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PlacesTest {
    @Test
    fun parsesNominatim() {
        val json = """[{"lat":"67.4166","lon":"26.5947","name":"Sodankylä",
            "display_name":"Sodankylä, Sodankylän kunta, Itä-Lapin seutukunta, Lapin maakunta, Manner-Suomi, Suomi"}]"""
        val p = Places.parseNominatim(json).single()
        assertEquals("Sodankylä", p.name)
        assertEquals("Lapin maakunta, Manner-Suomi, Suomi", p.detail)
        assertEquals(67.4166, p.lat, 1e-9)
    }
}
