package com.example.tinyvlmbd.core

/** Where an answer was found in a page transcription (spec B6). */
data class Evidence(
    val pageIndex: Int,
    /** Index into [TextNorm.lines] of the page text; -1 if nothing usable was found. */
    val lineIndex: Int,
    /** The matched line(s) as displayed (original text, not the match key). */
    val matchedText: String,
    /** 1.0 = exact; otherwise normalised Levenshtein similarity of the best window. */
    val similarity: Float,
    val verified: Boolean,
    /** Number of lines the match spans (1 or 2). */
    val lineSpan: Int = 1,
) {
    companion object {
        fun none(pageIndex: Int) = Evidence(pageIndex, -1, "", 0f, false)
    }
}

/** A number mentioned in a prescription explanation and the transcription line it appears on. */
data class NumberEvidence(val number: String, val lineIndex: Int, val line: String) {
    val found: Boolean get() = lineIndex >= 0
}

/** Badge shown under an answer (spec B6.3). */
enum class Badge { FOUND, VERIFY, VERIFY_WITH_DOCTOR }

/** No Android dependencies. */
object EvidenceFinder {

    const val FUZZY_THRESHOLD = 0.8f
    /** NB08 confidence rule: "please verify" when the mean token probability is below 0.85. */
    const val CONFIDENCE_THRESHOLD = 0.85f

    /** Longer answers are only compared line-by-line (keeps search cost bounded). */
    private const val MAX_WINDOWED_ANSWER = 160

    /**
     * Locate [answer] in [pageText] (the transcription of page [pageIndex]).
     * Order: exact substring → numeric match (for number/amount answers) → fuzzy window ≥ 0.8.
     * When nothing is verified the closest line is still returned (verified = false).
     */
    fun find(answer: String, pageText: String?, pageIndex: Int): Evidence {
        if (pageText.isNullOrBlank()) return Evidence.none(pageIndex)
        val a = TextNorm.forMatch(answer).trimEnd('.', '।', ' ')
        if (a.isEmpty()) return Evidence.none(pageIndex)

        val lines = TextNorm.lines(pageText)
        if (lines.isEmpty()) return Evidence.none(pageIndex)
        val keys = lines.map { TextNorm.forMatch(it) }

        // Candidates: single lines, plus pairs of adjacent lines (answer wrapped over a line break).
        val candidates = ArrayList<Triple<Int, Int, String>>(keys.size * 2) // (start, span, key)
        keys.forEachIndexed { i, k -> candidates.add(Triple(i, 1, k)) }
        for (i in 0 until keys.size - 1) candidates.add(Triple(i, 2, keys[i] + " " + keys[i + 1]))

        fun shown(start: Int, span: Int) = lines.subList(start, start + span).joinToString("\n")

        // 1) exact substring (prefer single line)
        for ((start, span, key) in candidates) {
            if (key.contains(a)) return Evidence(pageIndex, start, shown(start, span), 1f, true, span)
        }

        // 2) numbers / amounts: compare canonical digit sequences
        if (isNumericAnswer(a)) {
            val want = TextNorm.numberKeys(a)
            if (want.isNotEmpty()) {
                for ((start, span, key) in candidates) {
                    val have = TextNorm.numberKeys(key).toSet()
                    if (want.all { it in have }) return Evidence(pageIndex, start, shown(start, span), 1f, true, span)
                }
            }
        }

        // 3) fuzzy: best window of similar length
        var best = Evidence.none(pageIndex)
        for ((start, span, key) in candidates) {
            val sim = if (a.length > MAX_WINDOWED_ANSWER) similarity(a, key) else bestWindow(a, key)
            if (sim > best.similarity + 1e-6f || (sim > 0f && sim >= best.similarity - 1e-6f && span < best.lineSpan)) {
                best = Evidence(pageIndex, start, shown(start, span), sim, sim >= FUZZY_THRESHOLD, span)
            }
        }
        return best
    }

    /** Badge rule (spec B6.3). */
    fun badge(evidence: Evidence?, confidence: Float?, isPrescription: Boolean = false): Badge = when {
        isPrescription -> Badge.VERIFY_WITH_DOCTOR
        evidence != null && evidence.verified && (confidence == null || confidence >= CONFIDENCE_THRESHOLD) -> Badge.FOUND
        else -> Badge.VERIFY
    }

    /**
     * For prescription explanations: every number (dose, strength, days…) in [explanation] with the
     * transcription line that contains it, or lineIndex = -1 if it is not on the page.
     */
    fun numbersInExplanation(explanation: String, pageText: String?): List<NumberEvidence> {
        val nums = TextNorm.numberKeys(explanation).distinct()
        if (nums.isEmpty()) return emptyList()
        val lines = if (pageText.isNullOrBlank()) emptyList() else TextNorm.lines(pageText)
        val lineNums = lines.map { TextNorm.numberKeys(it).toSet() }
        return nums.map { n ->
            val i = lineNums.indexOfFirst { n in it }
            NumberEvidence(n, i, if (i >= 0) lines[i] else "")
        }
    }

    /** True if the answer is mostly a number/amount ("৳ ১,২৫০.০০", "1250 tk", "12/05/2024"). */
    internal fun isNumericAnswer(a: String): Boolean {
        val chars = a.filter { !it.isWhitespace() }
        if (chars.isEmpty()) return false
        val digits = chars.count { it in '0'..'9' }
        if (digits == 0) return false
        val letters = chars.count { Character.isLetter(it) }
        return digits >= letters // allow short units like "tk", "mg", "টাকা" next to the number
            || (letters <= 4 && digits >= 1)
    }

    /** Best normalised Levenshtein similarity between [a] and any window of [text] of similar length. */
    internal fun bestWindow(a: String, text: String): Float {
        if (text.isEmpty()) return 0f
        if (text.length <= a.length) return similarity(a, text)
        val n = a.length
        val lens = linkedSetOf(n, (n * 0.9).toInt().coerceAtLeast(1), (n * 1.1).toInt() + 1)
            .filter { it <= text.length }
        var best = 0f
        for (len in lens) {
            for (s in 0..text.length - len) {
                val sim = similarity(a, text.substring(s, s + len))
                if (sim > best) {
                    best = sim
                    if (best >= 0.999f) return best
                }
            }
        }
        return best
    }

    /** 1 - levenshtein / max(len). */
    internal fun similarity(a: String, b: String): Float {
        if (a.isEmpty() && b.isEmpty()) return 1f
        val d = levenshtein(a, b)
        return 1f - d.toFloat() / maxOf(a.length, b.length)
    }

    internal fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }
}
