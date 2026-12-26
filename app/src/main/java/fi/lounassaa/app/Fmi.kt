package fi.lounassaa.app

/** The Finnish Meteorological Institute's open data (WFS, CC BY 4.0): parsing the "simple" format. */
object Fmi {
    /** One value: station position, time, parameter name and value. */
    data class Value(val lat: Double, val lon: Double, val ts: Long, val param: String, val value: Double)

    private val element = Regex("<BsWfs:BsWfsElement.*?</BsWfs:BsWfsElement>", RegexOption.DOT_MATCHES_ALL)
    private val pos = Regex("<gml:pos>\\s*([-0-9.]+)\\s+([-0-9.]+)\\s*</gml:pos>")
    private val time = Regex("<BsWfs:Time>([^<]+)</BsWfs:Time>")
    private val name = Regex("<BsWfs:ParameterName>([^<]+)</BsWfs:ParameterName>")
    private val value = Regex("<BsWfs:ParameterValue>([^<]+)</BsWfs:ParameterValue>")

    /** FMI WFS "simple" features. Values not measured (NaN) are left out. */
    fun parseSimple(xml: String): List<Value> = element.findAll(xml).mapNotNull { m ->
        val s = m.value
        val p = pos.find(s) ?: return@mapNotNull null
        val t = time.find(s)?.groupValues?.get(1) ?: return@mapNotNull null
        val n = name.find(s)?.groupValues?.get(1) ?: return@mapNotNull null
        val v = value.find(s)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
        if (v.isNaN()) return@mapNotNull null
        Value(p.groupValues[1].toDouble(), p.groupValues[2].toDouble(), java.time.Instant.parse(t).toEpochMilli(), n, v)
    }.toList()
}
