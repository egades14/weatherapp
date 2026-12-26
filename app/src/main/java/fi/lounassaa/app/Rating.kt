package fi.lounassaa.app

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The user's own view of the weather: ikävä, ookoo or hyvä, given with the buttons that replaced the
 * lunch list (build 129). The day has three periods; a rating belongs to the period in which it was
 * given, and the night period belongs to the date on which it began. Every tap is stored, and the
 * latest one in a period is that period's rating. No Android code here (unit tested); the storage
 * is in Db and the buttons in DayScreen.
 */
object Rating {
    const val BAD = -1
    const val OK = 0
    const val GOOD = 1

    /** Periods as the user gave them: 6.00–12.00, 12.01–21.00 and 21.01–5.59. */
    enum class Period(val code: Int, val label: String, val hours: String) {
        MORNING(0, "Aamupäivä", "6–12"),
        DAY(1, "Iltapäivä ja ilta", "12–21"),
        NIGHT(2, "Yö", "21–6");

        companion object {
            fun of(code: Int): Period? = values().firstOrNull { it.code == code }
        }
    }

    /** The period at [t] and the date it belongs to. */
    fun periodAt(t: LocalDateTime): Pair<Period, LocalDate> {
        val m = t.hour * 60 + t.minute
        return when {
            m < 6 * 60 -> Period.NIGHT to t.toLocalDate().minusDays(1)
            m <= 12 * 60 -> Period.MORNING to t.toLocalDate()
            m <= 21 * 60 -> Period.DAY to t.toLocalDate()
            else -> Period.NIGHT to t.toLocalDate()
        }
    }

    /** When [p] of [day] begins and ends: 6–12, 12–21 and 21–6 the next morning. */
    fun bounds(day: LocalDate, p: Period): Pair<LocalDateTime, LocalDateTime> = when (p) {
        Period.MORNING -> day.atTime(6, 0) to day.atTime(12, 0)
        Period.DAY -> day.atTime(12, 0) to day.atTime(21, 0)
        Period.NIGHT -> day.atTime(21, 0) to day.plusDays(1).atTime(6, 0)
    }

    fun word(value: Int): String = when (value) {
        BAD -> "ikävä"
        GOOD -> "hyvä"
        else -> "ookoo"
    }
}
