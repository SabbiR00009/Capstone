package com.example.tinyvlmbd.core

import java.text.Normalizer

/**
 * Text normalisation rules (spec B5). No Android dependencies.
 *
 * - Display text: NFC + whitespace cleanup. Bangla joiners (ZWJ U+200D / ZWNJ U+200C) are KEPT.
 * - Match keys (for evidence search / routing only): NFC, Bangla digits → ASCII, Latin lowercased,
 *   joiners removed, whitespace collapsed.
 */
object TextNorm {

    private const val ZWNJ = '‌'
    private const val ZWJ = '‍'
    private const val BANGLA_ZERO = '০' // U+09E6

    // Horizontal whitespace incl. NBSP and other Unicode spaces (NOT ZWJ/ZWNJ, which are format chars).
    private val HSPACE = Regex("[\\t\\x0B\\f\\u00A0\\u1680\\u2000-\\u200A\\u202F\\u205F\\u3000 ]+")
    private val ANY_SPACE = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u202F\\u205F\\u3000]+")

    fun nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)

    /** NFC + collapse ALL whitespace (incl. newlines) to single spaces. */
    fun collapseWhitespace(s: String): String = nfc(s).replace(ANY_SPACE, " ").trim()

    /**
     * For model output / page text that is shown to the user: NFC, CRLF → LF, collapse spaces inside
     * each line, trim lines, keep at most one empty line in a row. Joiners are untouched.
     */
    fun forDisplay(s: String): String {
        val lines = nfc(s).replace("\r\n", "\n").replace('\r', '\n')
            .split('\n')
            .map { it.replace(HSPACE, " ").trim() }
        val out = ArrayList<String>(lines.size)
        for (l in lines) {
            if (l.isEmpty() && (out.isEmpty() || out.last().isEmpty())) continue
            out.add(l)
        }
        while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.size - 1)
        return out.joinToString("\n")
    }

    /** Lines of a page transcription as displayed (empty lines removed). */
    fun lines(pageText: String): List<String> = forDisplay(pageText).split('\n').filter { it.isNotBlank() }

    /** Map Bangla digits ০-৯ to ASCII 0-9 (everything else unchanged). */
    fun mapDigits(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            if (c in '০'..'৯') sb.append('0' + (c - BANGLA_ZERO)) else sb.append(c)
        }
        return sb.toString()
    }

    /** Matching key: NFC, digits mapped, Latin lowercased, joiners removed, whitespace collapsed. */
    fun forMatch(s: String): String {
        val mapped = mapDigits(nfc(s)).filter { it != ZWJ && it != ZWNJ }
        val lowered = StringBuilder(mapped.length)
        for (c in mapped) lowered.append(if (c in 'A'..'Z') c + 32 else c)
        return lowered.toString().replace(ANY_SPACE, " ").trim()
    }

    /** Only the ASCII digits of [s] after Bangla→ASCII mapping. */
    fun digitsOnly(s: String): String = mapDigits(s).filter { it in '0'..'9' }

    private val NUMBER = Regex("[0-9][0-9,]*(?:\\.[0-9]+)?")

    /**
     * Numeric tokens as canonical keys: commas removed, trailing decimal zeros dropped.
     * "১,২৫০.০০" → "1250", "12.50" → "12.5", "500mg" → "500".
     */
    fun numberKeys(s: String): List<String> =
        NUMBER.findAll(mapDigits(nfc(s))).map { canonicalNumber(it.value) }.filter { it.isNotEmpty() }.toList()

    private fun canonicalNumber(raw: String): String {
        var t = raw.replace(",", "")
        if ('.' in t) t = t.trimEnd('0').trimEnd('.')
        t = t.trimStart('0').ifEmpty { if (raw.any { it in '0'..'9' }) "0" else "" }
        if (t.startsWith(".")) t = "0$t"
        return t
    }

    /**
     * Take at most [max] chars without leaving a dangling Bangla vowel sign, virama or joiner at the
     * cut (so a cluster is never split in half).
     */
    fun safeTake(s: String, max: Int): String {
        if (s.length <= max) return s
        var end = max.coerceAtLeast(0)
        while (true) {
            // Next char is a vowel sign / mark / joiner → it belongs to the cluster before the cut.
            if (end in 1 until s.length && isClusterContinuation(s[end])) { end--; continue }
            // Cut right after a virama/joiner → the conjunct is incomplete: drop it and its consonant.
            if (end > 0 && (s[end - 1] == '্' || s[end - 1] == ZWJ || s[end - 1] == ZWNJ)) {
                end = (end - 2).coerceAtLeast(0); continue
            }
            break
        }
        return s.substring(0, end)
    }

    private fun isClusterContinuation(c: Char): Boolean {
        val t = Character.getType(c)
        return t == Character.NON_SPACING_MARK.toInt() ||
            t == Character.COMBINING_SPACING_MARK.toInt() ||
            t == Character.ENCLOSING_MARK.toInt() ||
            c == ZWJ || c == ZWNJ
    }

    private val TOKEN = Regex("[\\p{L}\\p{M}\\p{N}]+")

    /** Word tokens of a match key (Bangla vowel signs are kept inside tokens). */
    fun tokens(s: String): List<String> = TOKEN.findAll(forMatch(s)).map { it.value }.toList()
}
