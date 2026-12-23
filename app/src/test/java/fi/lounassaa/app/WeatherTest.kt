package fi.lounassaa.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class WeatherTest {
    private val t0 = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli()

    private val forecastJson = """
        {"type":"Feature","properties":{"meta":{"updated_at":"2026-11-26T11:00:00Z"},"timeseries":[
          {"time":"2026-11-26T12:00:00Z","data":{"instant":{"details":{"air_temperature":-8.4}},
            "next_1_hours":{"summary":{"symbol_code":"cloudy"},"details":{"precipitation_amount":0.0}}}},
          {"time":"2026-11-26T13:00:00Z","data":{"instant":{"details":{"air_temperature":-9.1}},
            "next_1_hours":{"summary":{"symbol_code":"lightsnow"},"details":{"precipitation_amount":0.4}}}},
          {"time":"2026-11-29T12:00:00Z","data":{"instant":{"details":{"air_temperature":-15.0}},
            "next_6_hours":{"summary":{"symbol_code":"clearsky_day"},"details":{"precipitation_amount":0.0}}}}
        ]}}
    """.trimIndent()

    private val nowcastJson = """
        {"properties":{"meta":{"radar_coverage":"ok"},"timeseries":[
          {"time":"2026-11-26T12:00:00Z","data":{"instant":{"details":{"air_temperature":-8.0,"precipitation_rate":0.0}}}},
          {"time":"2026-11-26T12:05:00Z","data":{"instant":{"details":{"precipitation_rate":0.0}}}},
          {"time":"2026-11-26T12:10:00Z","data":{"instant":{"details":{"precipitation_rate":0.6}}}},
          {"time":"2026-11-26T12:15:00Z","data":{"instant":{"details":{"precipitation_rate":0.0}}}}
        ]}}
    """.trimIndent()

    @Test
    fun parsesHourlyForecastWithinHorizon() {
        val pts = Weather.parseForecast(forecastJson, t0)
        assertEquals(2, pts.size)
        assertEquals(-8.4, pts[0].temp, 1e-9)
        assertEquals(0.4, pts[1].precip, 1e-9)
        assertEquals("lightsnow", pts[1].symbol)
    }

    @Test
    fun parsesNowcast() {
        val nc = Weather.parseNowcast(nowcastJson, t0)
        assertTrue(nc.radarOk)
        assertEquals(4, nc.points.size)
        assertEquals(0.6, nc.points[2].rate, 1e-9)
    }

    @Test
    fun precipTextFromRadarThenForecast() {
        val fc = Weather.parseForecast(forecastJson, t0)
        val nc = Weather.parseNowcast(nowcastJson, t0)
        val text = Weather.precipText(nc, fc, t0)!!
        assertTrue(text, text.startsWith("Lumisadetta klo") && text.endsWith("alkaen"))

        val noRadar = nc.copy(radarOk = false)
        val fromFc = Weather.precipText(noRadar, fc, t0)!!
        assertTrue(fromFc, fromFc.startsWith("Lumisadetta noin klo"))

        val dry = fc.map { it.copy(precip = 0.0) }
        assertNull(Weather.precipText(null, dry, t0))
    }

    @Test
    fun kinds() {
        assertEquals("Räntäsadetta", Weather.kindOf("lightsleetshowers_night"))
        assertEquals("Lumisadetta", Weather.kindOf("heavysnow"))
        assertEquals("Sadetta", Weather.kindOf("rain"))
        assertFalse(Weather.kindOf("") == "Lumisadetta")
    }
}

class PrecipKindTest {
    @org.junit.Test
    fun fromSymbolThenTemperature() {
        org.junit.Assert.assertEquals(PrecipKind.SNOW, Weather.kindFor("lightsnowshowers_night", 3.0))
        org.junit.Assert.assertEquals(PrecipKind.SLEET, Weather.kindFor("sleet", -5.0))
        org.junit.Assert.assertEquals(PrecipKind.RAIN, Weather.kindFor("lightrain", -0.5))
        org.junit.Assert.assertEquals(PrecipKind.SNOW, Weather.kindFor("cloudy", -8.0))
        org.junit.Assert.assertEquals(PrecipKind.SLEET, Weather.kindFor("cloudy", 0.5))
        org.junit.Assert.assertEquals(PrecipKind.RAIN, Weather.kindFor("cloudy", 4.0))
    }
}

class CurrentForecastTest {
    private val h = 3600_000L
    private val fc = listOf(
        FcPoint(0L, -4.0, 0.0, "cloudy"),
        FcPoint(h, -6.0, 0.4, "lightsnow"),
        FcPoint(2 * h, -8.0, 0.0, "cloudy"),
    )

    @org.junit.Test
    fun interpolatesTemperature() {
        org.junit.Assert.assertEquals(-5.0, Weather.tempAt(fc, h / 2)!!, 1e-9)
        org.junit.Assert.assertEquals(-6.0, Weather.tempAt(fc, h)!!, 1e-9)
        org.junit.Assert.assertNull(Weather.tempAt(fc, 3 * h))
    }

    @org.junit.Test
    fun precipFromForecastHourOrRadar() {
        org.junit.Assert.assertEquals(0.4, Weather.precipNow(null, fc, h + 10 * 60_000L)!!, 1e-9)
        val nc = Nowcast(h, true, listOf(NowcastPoint(h, 1.2)))
        org.junit.Assert.assertEquals(1.2, Weather.precipNow(nc, fc, h + 60_000L)!!, 1e-9)
    }

    @org.junit.Test
    fun niceAxisMax() {
        org.junit.Assert.assertEquals(1.0, Weather.niceMax(0.3), 1e-9)
        org.junit.Assert.assertEquals(2.0, Weather.niceMax(1.4), 1e-9)
        org.junit.Assert.assertEquals(5.0, Weather.niceMax(2.1), 1e-9)
        org.junit.Assert.assertEquals(10.0, Weather.niceMax(7.0), 1e-9)
    }
}

class UpdaterTest {
    @org.junit.Test
    fun parsesLatestRelease() {
        val json = """{"tag_name":"build-45","assets":[{"name":"notes.txt","browser_download_url":"x"},
            {"name":"lounassaa.apk","browser_download_url":"https://github.com/egades14/weatherapp/releases/download/build-45/lounassaa.apk",
             "digest":"sha256:ABC123"}]}"""
        val r = Updater.parseRelease(json)!!
        org.junit.Assert.assertEquals(45L, r.build)
        org.junit.Assert.assertTrue(r.url.endsWith("/lounassaa.apk"))
        org.junit.Assert.assertEquals("ABC123", r.sha256)
        org.junit.Assert.assertNull(Updater.parseRelease("""{"tag_name":"v1","assets":[]}"""))
    }

    /** The test channel: the newest build, prerelease or not; drafts and firmware releases left out. */
    @org.junit.Test
    fun picksNewestBuildForTestChannel() {
        fun rel(tag: String, extra: String = "") = """{"tag_name":"$tag"$extra,"assets":[{"name":"lounassaa.apk",
            "browser_download_url":"https://github.com/egades14/weatherapp/releases/download/$tag/lounassaa.apk"}]}"""
        val json = "[" + listOf(
            rel("fw-4"), rel("build-122", ""","draft":true"""), rel("build-121", ""","prerelease":true"""),
            rel("build-120"), """{"tag_name":"build-119","assets":[]}""",
        ).joinToString(",") + "]"
        val r = Updater.parseNewest(json)!!
        org.junit.Assert.assertEquals(121L, r.build)
        org.junit.Assert.assertTrue(r.url.endsWith("/build-121/lounassaa.apk"))
        org.junit.Assert.assertNull(Updater.parseNewest("[]"))
    }
}

class AuroraTest {
    @org.junit.Test
    fun kpForecastBothFormats() {
        val objects = """[{"time_tag":"2026-12-03T21:00:00","kp":2.0,"observed":"estimated","noaa_scale":null},
            {"time_tag":"2026-12-01T00:00:00","kp":1.0,"observed":"observed","noaa_scale":null},
            {"time_tag":"2026-12-05T18:00:00","kp":3.67,"observed":"predicted","noaa_scale":null}]"""
        val a = Aurora.parseKp(objects)
        org.junit.Assert.assertEquals(2, a.size)
        org.junit.Assert.assertEquals(java.time.Instant.parse("2026-12-05T18:00:00Z").toEpochMilli(), a[1].first)
        val arrays = """[["time_tag","kp","observed","noaa_scale"],["2026-12-05 18:00:00","4.33","predicted",null]]"""
        org.junit.Assert.assertEquals(4.33, Aurora.parseKp(arrays)[0].second, 1e-9)
    }

    @org.junit.Test
    fun levels() {
        // Lapland: Kp 2 possible, 4 likely; south: 4 / 6
        org.junit.Assert.assertEquals(1, Aurora.levelFromKp(2.3, 67.4))
        org.junit.Assert.assertEquals(2, Aurora.levelFromKp(4.0, 67.4))
        org.junit.Assert.assertEquals(0, Aurora.levelFromKp(3.0, 60.2))
        org.junit.Assert.assertEquals(2, Aurora.levelFromKp(6.0, 60.2))
        org.junit.Assert.assertEquals(0, Aurora.levelFromActivity(68.0, 12.0))
        org.junit.Assert.assertEquals(1, Aurora.levelFromActivity(68.0, 40.0))
        org.junit.Assert.assertEquals(2, Aurora.levelFromActivity(68.0, 120.0))
        org.junit.Assert.assertEquals("KEV", Aurora.nearest(69.908, 27.028).code)
        org.junit.Assert.assertEquals("NUR", Aurora.nearest(60.17, 24.94).code)
    }

    /** FMI ends the interval at the start of the hour unless told otherwise, and refuses a later start. */
    @org.junit.Test
    fun magnetometerQueryEndsNow() {
        val url = Aurora.observationUrl(java.time.Instant.parse("2026-12-13T21:27:40Z").toEpochMilli())
        org.junit.Assert.assertTrue(url, url.contains("&starttime=2026-12-13T21:12:00Z&endtime=2026-12-13T21:27:00Z"))
        org.junit.Assert.assertTrue(url, url.startsWith("https://opendata.fmi.fi/wfs?"))
    }

    @org.junit.Test
    fun magnetometerParseAndActivity() {
        fun el(t: String, p: String, v: Double) = """<wfs:member><BsWfs:BsWfsElement gml:id="x"><BsWfs:Location><gml:Point><gml:pos>68.02000 23.53000 </gml:pos></gml:Point></BsWfs:Location><BsWfs:Time>$t</BsWfs:Time><BsWfs:ParameterName>$p</BsWfs:ParameterName><BsWfs:ParameterValue>$v</BsWfs:ParameterValue></BsWfs:BsWfsElement></wfs:member>"""
        val xml = (0 until 12).joinToString("") { i ->
            val t = "2026-12-04T16:%02d:00Z".format(i)
            el(t, "MAGNX_PT1M_AVG", -70.0 + i * 3) + el(t, "MAGNY_PT1M_AVG", 10.0 - i * 4)
        } + el("2026-12-04T16:12:00Z", "MAGNX_PT1M_AVG", Double.NaN)
        val v = Aurora.parseMagnetometer(xml)
        org.junit.Assert.assertEquals(24, v.size)
        // Last 10 minutes: X swings 27, Y 36 → 45 nT
        org.junit.Assert.assertEquals(45.0, Aurora.activity(v)!!, 0.01)
    }
}
