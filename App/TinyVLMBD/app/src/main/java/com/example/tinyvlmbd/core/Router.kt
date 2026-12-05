package com.example.tinyvlmbd.core

import kotlin.math.ln

/**
 * Decides which page(s) a question goes to (spec B7). No Android dependencies.
 * Score = sum over question tokens found in the page transcription, weighted by rarity across pages
 * (idf); a prefix match (Bangla inflection: "বিল" ~ "বিলের") counts half.
 */
object Router {

    const val MAX_PAGES_TRIED = 3

    private val STOP = setOf(
        // English
        "a", "an", "the", "is", "are", "was", "were", "be", "of", "in", "on", "at", "to", "for", "and",
        "or", "what", "which", "who", "whom", "whose", "when", "where", "how", "much", "many", "does",
        "do", "did", "this", "that", "these", "those", "it", "its", "there", "with", "by", "from", "as",
        "please", "tell", "me", "my", "i", "you", "your", "give", "show", "name",
        // Bangla
        "কি", "কী", "কত", "কোন", "কোনটি", "কে", "কার", "কবে", "কোথায়", "কেমন", "কয়", "কয়টি", "এই",
        "ওই", "সেই", "এর", "এবং", "ও", "আর", "বা", "হয়", "হয়েছে", "ছিল", "আছে", "করুন", "বলুন", "দিন",
        "টি", "টা", "আমার", "আমি", "তে", "এ",
    ).map { TextNorm.forMatch(it) }.toSet()

    fun questionTokens(question: String): List<String> =
        TextNorm.tokens(question).filter { it !in STOP }.distinct()

    /**
     * @param pageTexts transcription per page (null = not read yet).
     * @return page indices, best first. Unread pages and zero scores keep their natural order at the end.
     */
    fun rank(question: String, pageTexts: List<String?>): List<Int> {
        val scores = score(question, pageTexts)
        return pageTexts.indices.sortedWith(compareByDescending<Int> { scores[it] }.thenBy { it })
    }

    fun score(question: String, pageTexts: List<String?>): DoubleArray {
        val q = questionTokens(question)
        val pages = pageTexts.map { t -> t?.let { TextNorm.tokens(it).toSet() } ?: emptySet() }
        val n = pages.size
        val out = DoubleArray(n)
        if (q.isEmpty() || n == 0) return out
        for (tok in q) {
            val hits = DoubleArray(n) { i -> matchWeight(tok, pages[i]) }
            val df = hits.count { it > 0 }
            if (df == 0) continue
            val idf = ln(1.0 + n.toDouble() / df)
            for (i in 0 until n) out[i] += hits[i] * idf
        }
        return out
    }

    private fun matchWeight(tok: String, page: Set<String>): Double {
        if (tok in page) return 1.0
        if (tok.length < 3) return 0.0
        for (p in page) {
            if (p.length >= 3 && (p.startsWith(tok) || tok.startsWith(p))) return 0.5
        }
        return 0.0
    }

    /** The pages to try for "Search all pages": top [MAX_PAGES_TRIED] by score. */
    fun candidates(question: String, pageTexts: List<String?>): List<Int> =
        rank(question, pageTexts).take(MAX_PAGES_TRIED)
}
