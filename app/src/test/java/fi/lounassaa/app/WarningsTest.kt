package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

class WarningsTest {
    // Small square around Sodankylä and one far south
    private val feed = """<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns="http://www.w3.org/2005/Atom">
 <entry><content type="text/xml">
  <alert xmlns="urn:oasis:names:tc:emergency:cap:1.2">
   <msgType>Alert</msgType>
   <info><language>fi-FI</language><event>Pakkasvaroitus</event><severity>Moderate</severity>
    <onset>2026-12-01T00:00:00+02:00</onset><expires>2026-12-02T00:00:00+02:00</expires>
    <headline>Keltainen pakkasvaroitus: Sodankylä</headline>
    <parameter><valueName>color</valueName><value>yellow</value></parameter>
    <area><areaDesc>Sodankylä</areaDesc><polygon>67.0,26.0 68.0,26.0 68.0,27.5 67.0,27.5 67.0,26.0</polygon></area>
   </info>
   <info><language>en-GB</language><event>Cold warning</event><severity>Moderate</severity>
    <onset>2026-12-01T00:00:00+02:00</onset><expires>2026-12-02T00:00:00+02:00</expires>
    <area><areaDesc>Sodankylä</areaDesc><polygon>67.0,26.0 68.0,26.0 68.0,27.5 67.0,27.5 67.0,26.0</polygon></area>
   </info>
  </alert></content></entry>
 <entry><content type="text/xml">
  <alert xmlns="urn:oasis:names:tc:emergency:cap:1.2">
   <msgType>Alert</msgType>
   <info><language>fi-FI</language><event>Maastopalovaroitus</event><severity>Severe</severity>
    <onset>2026-12-01T00:00:00+02:00</onset><expires>2026-12-02T00:00:00+02:00</expires>
    <parameter><valueName>color</valueName><value>orange</value></parameter>
    <area><areaDesc>Uusimaa</areaDesc><polygon>60.0,24.0 60.5,24.0 60.5,25.0 60.0,25.0 60.0,24.0</polygon></area>
   </info>
  </alert></content></entry>
</feed>"""

    private val now = OffsetDateTime.parse("2026-12-01T12:00:00+02:00").toInstant().toEpochMilli()

    @Test
    fun parsesFinnishBlocksOnly() {
        val all = Warnings.parseFeed(feed.toByteArray())
        assertEquals(listOf("Pakkasvaroitus", "Maastopalovaroitus"), all.map { it.event })
        assertEquals(WarnLevel.ORANGE, all[1].level)
    }

    @Test
    fun filtersByPlace() {
        val all = Warnings.parseFeed(feed.toByteArray())
        assertEquals(listOf("Pakkasvaroitus"), Warnings.forPlace(all, 67.367, 26.629, now).map { it.event })
        assertEquals(listOf("Maastopalovaroitus"), Warnings.forPlace(all, 60.17, 24.94, now).map { it.event })
        assertTrue(Warnings.forPlace(all, 62.0, 25.0, now).isEmpty())
    }

    @Test
    fun pointInPolygon() {
        val sq = Warnings.parsePolygon("0,0 0,10 10,10 10,0 0,0")
        assertTrue(Warnings.contains(sq, 5.0, 5.0))
        assertFalse(Warnings.contains(sq, 11.0, 5.0))
    }
}
