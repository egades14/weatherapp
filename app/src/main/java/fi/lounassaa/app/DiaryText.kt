package fi.lounassaa.app

import java.time.LocalDate

/**
 * The diary as one text file (paivakirja.txt): every day with an entry, oldest first, under its date.
 * The database holds the entries; the file is written again after every change, so it grows as the
 * diary grows. No Android code here (unit tested).
 */
object DiaryText {
    private val days = listOf("ma", "ti", "ke", "to", "pe", "la", "su")

    /** "pe 25.12.2026" */
    fun title(d: LocalDate): String = "${days[d.dayOfWeek.value - 1]} ${d.dayOfMonth}.${d.monthValue}.${d.year}"

    /** The whole file: each day as "== pe 25.12.2026 ==", its text and a blank line; empty days left out. */
    fun file(entries: List<Pair<LocalDate, String>>): String = buildString {
        append("Lounassää – päiväkirja\n\n")
        for ((day, text) in entries.sortedBy { it.first }) {
            val t = text.trim()
            if (t.isEmpty()) continue
            append("== ").append(title(day)).append(" ==\n").append(t).append("\n\n")
        }
    }

    /** First line of an entry for the list of days, at most [max] characters. */
    fun preview(text: String, max: Int = 60): String {
        val line = text.trim().lineSequence().firstOrNull()?.trim() ?: ""
        return if (line.length <= max) line else line.take(max - 1).trimEnd() + "…"
    }

    /** Dictated words added to the end of [text]: on a new sentence with a capital first letter. */
    fun appendSpoken(text: String, spoken: String): String {
        val s = spoken.trim().replaceFirstChar { it.uppercase() }
        if (s.isEmpty()) return text
        val base = text.trimEnd()
        if (base.isEmpty()) return s
        val sep = if (base.last() in ".!?") " " else ". "
        return base + sep + s
    }
}
