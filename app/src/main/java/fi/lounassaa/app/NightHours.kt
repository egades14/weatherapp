package fi.lounassaa.app

import java.time.Instant
import java.time.ZoneId

/**
 * The night of the day view's night tiles and the web page's: 22–07 (build 143; before it 18–09).
 * A lowest at either edge (often 07 in winter, when it still gets colder before sunrise) means the
 * temperature was still falling or rising there.
 */
object NightHours {
    const val START = 22
    const val END = 7
    /** The note in the tiles. */
    const val TEXT = "yö 22–07"

    private fun at(day: java.time.LocalDate, hour: Int, zone: ZoneId) =
        day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    /**
     * The measured night: before 07 the night going on (22 yesterday → now, "Tämä yö alin"), from 07 on
     * the night that ended (22 yesterday → 07 today, "Viime yö alin").
     */
    fun measured(now: Long, zone: ZoneId = ZoneId.systemDefault()): Triple<Long, Long, String> {
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val day = t.toLocalDate()
        val from = at(day.minusDays(1), START, zone)
        return if (t.hour < END) Triple(from, now, "Tämä yö alin")
        else Triple(from, at(day, END, zone), "Viime yö alin")
    }

    /**
     * The forecast night: before 07 the rest of the night (now → 07), from 22 on the rest of the night
     * (now → 07 tomorrow), otherwise the coming night (22 → 07 tomorrow).
     */
    fun coming(now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val day = t.toLocalDate()
        return when {
            t.hour < END -> now to at(day, END, zone)
            t.hour >= START -> now to at(day.plusDays(1), END, zone)
            else -> at(day, START, zone) to at(day.plusDays(1), END, zone)
        }
    }
}
