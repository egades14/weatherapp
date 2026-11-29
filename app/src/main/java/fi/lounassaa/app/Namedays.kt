package fi.lounassaa.app

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.LocalDate

/**
 * Name day calendar. The licensed list is imported by the user as a text file (CSV, TXT, TSV);
 * it is never part of the repository or the APK. The parser accepts the common layouts:
 * "1.1.;Name, Name", "01-01;Name", "2026-01-01;Name", "1. tammikuuta Name Name", "1;1;Name",
 * and one name per row (rows with the same date are combined).
 */
object Namedays {
    private val months = listOf(
        "tammi", "helmi", "maalis", "huhti", "touko", "kesä", "heinä", "elo", "syys", "loka", "marras", "joulu"
    )
    private val nameRe = Regex("[\\p{L}][\\p{L}'’\\-]*")
    private val iso = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})[\\s,;\\t]+(.*)$")
    private val mmdd = Regex("^-{0,2}(\\d{1,2})-(\\d{1,2})[\\s,;\\t]+(.*)$")
    private val dotted = Regex("^(\\d{1,2})\\.(\\d{1,2})\\.?(?:\\d{2,4})?[\\s,;\\t]+(.*)$")
    private val monthName = Regex("^(\\d{1,2})\\.?\\s*([\\p{L}]+)[\\s,;\\t]+(.*)$")
    private val columns = Regex("^(\\d{1,2})[;,\\t](\\d{1,2})[;,\\t](.*)$")

    private fun key(m: Int, d: Int): String? =
        if (m in 1..12 && d in 1..31) String.format("%02d%02d", m, d) else null

    private fun dateOf(line: String): Pair<String, String>? {
        iso.find(line)?.let { m -> return key(m.groupValues[2].toInt(), m.groupValues[3].toInt())?.let { it to m.groupValues[4] } }
        columns.find(line)?.let { m -> return key(m.groupValues[2].toInt(), m.groupValues[1].toInt())?.let { it to m.groupValues[3] } }
        dotted.find(line)?.let { m -> return key(m.groupValues[2].toInt(), m.groupValues[1].toInt())?.let { it to m.groupValues[3] } }
        mmdd.find(line)?.let { m -> return key(m.groupValues[1].toInt(), m.groupValues[2].toInt())?.let { it to m.groupValues[3] } }
        monthName.find(line)?.let { m ->
            val word = m.groupValues[2].lowercase()
            val idx = months.indexOfFirst { word.startsWith(it) }
            if (idx >= 0) return key(idx + 1, m.groupValues[1].toInt())?.let { it to m.groupValues[3] }
        }
        return null
    }

    fun parse(text: String): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        for (raw in text.lines()) {
            val line = raw.trim().removePrefix("﻿").replace("\"", "")
            if (line.isEmpty()) continue
            val (md, rest) = dateOf(line) ?: continue
            val names = rest.split(Regex("[,;\\t|/]+|\\s+ja\\s+"))
                .flatMap { it.trim().split(Regex("\\s+")) }
                .map { it.trim() }
                .filter { nameRe.matches(it) }
            if (names.isEmpty()) continue
            val list = out.getOrPut(md) { mutableListOf() }
            for (n in names) if (n !in list) list.add(n)
        }
        return out
    }

    /** UTF-8, UTF-16 (BOM) or Windows-1252 (Excel's Finnish CSV). */
    fun decode(b: ByteArray): String {
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, Charsets.UTF_16LE)
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, Charsets.UTF_16BE)
        val dec = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        return try {
            dec.decode(ByteBuffer.wrap(b)).toString()
        } catch (e: CharacterCodingException) {
            String(b, Charset.forName("windows-1252"))
        }
    }

    fun isZip(b: ByteArray) = b.size >= 2 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()

    fun todayKey(d: LocalDate = LocalDate.now()) = String.format("%02d%02d", d.monthValue, d.dayOfMonth)

    // ---------- highlighted names (stored only on the tablet) ----------

    data class Highlight(val name: String, val emoji: String)

    fun highlights(c: Context): List<Highlight> =
        Prefs.highlightsRaw(c).lines().mapNotNull { l ->
            val p = l.split('\t')
            if (p.size == 2 && p[0].isNotBlank()) Highlight(p[0], p[1]) else null
        }

    fun setHighlights(c: Context, list: List<Highlight>) =
        Prefs.setHighlightsRaw(c, list.joinToString("\n") { "${it.name}\t${it.emoji}" })

    /** "Nimipäivä: Anna, 🌸 **Elina** 🌸" with highlighted names bold and bright; null when no names today. */
    fun todayText(c: Context, names: List<String>, bright: Int): CharSequence? {
        if (names.isEmpty()) return null
        val hl = highlights(c).associateBy { it.name.lowercase() }
        val sb = SpannableStringBuilder("Nimipäivä: ")
        names.forEachIndexed { i, n ->
            if (i > 0) sb.append(", ")
            val h = hl[n.lowercase()]
            if (h != null) {
                sb.append(h.emoji).append(" ")
                val s = sb.length
                sb.append(n)
                sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(bright), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append(" ").append(h.emoji)
            } else {
                sb.append(n)
            }
        }
        return sb
    }
}
