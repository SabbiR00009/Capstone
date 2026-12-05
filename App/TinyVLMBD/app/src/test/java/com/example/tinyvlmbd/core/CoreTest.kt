package com.example.tinyvlmbd.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextNormTest {

    @Test fun nfcComposesBanglaSplitVowel() {
        // ো written as ে + া (decomposed) must become U+09CB after NFC
        val decomposed = "কো"
        assertEquals("কো", TextNorm.nfc(decomposed))
        assertEquals(TextNorm.forMatch("কো"), TextNorm.forMatch(decomposed))
    }

    @Test fun banglaDigitsMapToAscii() {
        assertEquals("1250", TextNorm.mapDigits("১২৫০"))
        assertEquals("tk 0123456789", TextNorm.forMatch("TK  ০১২৩৪৫৬৭৮৯"))
        assertEquals("1250", TextNorm.digitsOnly("৳ ১,২৫০"))
    }

    @Test fun numberKeysCanonical() {
        assertEquals(listOf("1250"), TextNorm.numberKeys("৳১,২৫০.০০"))
        assertEquals(listOf("12.5", "500"), TextNorm.numberKeys("12.50 and 500mg"))
        assertEquals(listOf("0.5"), TextNorm.numberKeys("0.50"))
    }

    @Test fun displayKeepsJoinersAndCollapsesSpaces() {
        val withZwnj = "র‌য়্যাব"
        val shown = TextNorm.forDisplay("  $withZwnj \t  test \r\n\r\n\r\n  line2  ")
        assertTrue(shown.contains('‌'))
        assertEquals("$withZwnj test\n\nline2", shown)
        assertFalse(TextNorm.forMatch(withZwnj).contains('‌'))
    }

    @Test fun safeTakeDoesNotSplitCluster() {
        val s = "ক্ষমা" // ক ্ ষ ম া
        assertEquals("", TextNorm.safeTake(s, 1)) // next char is virama
        assertEquals("", TextNorm.safeTake(s, 2)) // ends on virama → conjunct dropped
        assertEquals("ক্ষ", TextNorm.safeTake(s, 3))
        assertEquals("ক্ষ", TextNorm.safeTake(s, 4)) // next char is vowel sign া → ম dropped
        assertEquals(s, TextNorm.safeTake(s, 5))
    }

    @Test fun tokensKeepVowelSigns() {
        assertEquals(listOf("মোট", "বিল", "1250"), TextNorm.tokens("মোট বিল: ১২৫০"))
    }
}

class EvidenceFinderTest {

    private val bill = """
        রহমান স্টোর
        তারিখ: ১২/০৫/২০২৪
        চাল ৫ কেজি    ৳ ৪৫০.০০
        ডাল ২ কেজি    ৳ ২৮০
        মোট: ৳ ৭৩০.০০
    """.trimIndent()

    private val receipt = """
        STARBUCKS COFFEE
        1 Caffe Latte       45,000
        1 Choco Croissant   28,000
        TOTAL               73,000
        CASH               100,000
    """.trimIndent()

    @Test fun exactEnglish() {
        val e = EvidenceFinder.find("Caffe Latte", receipt, 0)
        assertTrue(e.verified); assertEquals(1, e.lineIndex); assertEquals(1f, e.similarity)
    }

    @Test fun caseAndSpacesIgnored() {
        val e = EvidenceFinder.find("starbucks   coffee", receipt, 2)
        assertTrue(e.verified); assertEquals(0, e.lineIndex); assertEquals(2, e.pageIndex)
    }

    @Test fun exactBangla() {
        val e = EvidenceFinder.find("রহমান স্টোর", bill, 0)
        assertTrue(e.verified); assertEquals(0, e.lineIndex)
    }

    @Test fun banglaDigitsAnswerAsciiOnPage() {
        val e = EvidenceFinder.find("73,000", receipt.replace("73,000", "৭৩,০০০"), 0)
        assertTrue(e.verified); assertEquals(3, e.lineIndex)
    }

    @Test fun asciiAnswerBanglaDigitsOnPage() {
        val e = EvidenceFinder.find("730", bill, 0)
        assertTrue(e.verified); assertEquals(4, e.lineIndex)
    }

    @Test fun amountWithCurrencyAndDecimals() {
        val e = EvidenceFinder.find("৳ ৭৩০", bill, 0)
        assertTrue(e.verified); assertEquals(4, e.lineIndex)
        val e2 = EvidenceFinder.find("73000", receipt, 0)
        assertTrue(e2.verified); assertEquals(3, e2.lineIndex)
    }

    @Test fun dateMatchesAcrossDigitScripts() {
        val e = EvidenceFinder.find("12/05/2024", bill, 0)
        assertTrue(e.verified); assertEquals(1, e.lineIndex)
    }

    @Test fun wrongNumberNotVerified() {
        val e = EvidenceFinder.find("৳ ৯৯৯", bill, 0)
        assertFalse(e.verified)
    }

    @Test fun fuzzyEnglishOcrError() {
        val e = EvidenceFinder.find("Choco Croisant", receipt, 0) // one letter missing
        assertTrue(e.verified); assertEquals(2, e.lineIndex); assertTrue(e.similarity in 0.8f..0.999f)
    }

    @Test fun fuzzyBangla() {
        val e = EvidenceFinder.find("রহমান ষ্টোর", bill, 0) // স্ → ষ্
        assertTrue(e.verified); assertEquals(0, e.lineIndex)
    }

    @Test fun answerWrappedOverTwoLines() {
        val e = EvidenceFinder.find("TOTAL 73,000 CASH", receipt, 0)
        assertTrue(e.verified); assertEquals(3, e.lineIndex); assertEquals(2, e.lineSpan)
    }

    @Test fun unrelatedAnswerNotVerified() {
        val e = EvidenceFinder.find("Green tea frappuccino", receipt, 0)
        assertFalse(e.verified)
    }

    @Test fun noTranscription() {
        val e = EvidenceFinder.find("anything", null, 3)
        assertFalse(e.verified); assertEquals(-1, e.lineIndex); assertEquals(3, e.pageIndex)
    }

    @Test fun badgeRules() {
        val ok = EvidenceFinder.find("Caffe Latte", receipt, 0)
        assertEquals(Badge.FOUND, EvidenceFinder.badge(ok, null))
        assertEquals(Badge.FOUND, EvidenceFinder.badge(ok, 0.9f))
        assertEquals(Badge.VERIFY, EvidenceFinder.badge(ok, 0.3f))
        assertEquals(Badge.VERIFY, EvidenceFinder.badge(ok, 0.84f))   // NB08 rule: verify below 0.85
        assertEquals(Badge.FOUND, EvidenceFinder.badge(ok, 0.85f))
        assertEquals(Badge.VERIFY, EvidenceFinder.badge(Evidence.none(0), null))
        assertEquals(Badge.VERIFY_WITH_DOCTOR, EvidenceFinder.badge(ok, 0.99f, isPrescription = true))
    }

    @Test fun prescriptionNumbers() {
        val rx = "Tab. Napa 500mg\n১+০+১ — ৭ দিন\nCap. Omep 20"
        val ev = EvidenceFinder.numbersInExplanation(
            "Take Napa 500 mg twice daily for 7 days, and Omep 40 before breakfast.", rx,
        )
        val byNum = ev.associateBy { it.number }
        assertEquals(0, byNum["500"]!!.lineIndex)
        assertEquals(1, byNum["7"]!!.lineIndex)
        assertFalse(byNum["40"]!!.found)
    }
}

class RouterTest {

    @Test fun picksPageWithMatchingWords() {
        val pages = listOf(
            "Invoice No 123\nCustomer: Karim",
            "Item list\nRice 5 kg 450\nTotal 730",
            null,
        )
        assertEquals(1, Router.rank("What is the total?", pages).first())
        assertEquals(0, Router.rank("Who is the customer?", pages).first())
        assertEquals(3, Router.candidates("total", pages).size)
    }

    @Test fun banglaInflectionPrefix() {
        val pages = listOf("তারিখ ১২/০৫", "মোট বিলের পরিমাণ ৭৩০")
        assertEquals(1, Router.rank("মোট বিল কত?", pages).first())
    }

    @Test fun digitsMatchAcrossScripts() {
        val pages = listOf("Page one text", "Invoice ৪৫৬৭")
        assertEquals(1, Router.rank("invoice 4567", pages).first())
    }

    @Test fun noOverlapKeepsOrder() {
        assertEquals(listOf(0, 1, 2), Router.rank("xyz", listOf("a", "b", "c")))
    }
}

class PromptsTest {

    @Test fun exactStrings() {
        // NB03 training prompts (NB08 app_config.json)
        assertEquals("Transcribe all visible text exactly as written.", Prompts.TRANSCRIBE)
        assertEquals(
            "Read this handwritten prescription and explain the medicine instructions in English.",
            Prompts.EXPLAIN_RX_EN,
        )
        assertEquals("এই হাতে লেখা প্রেসক্রিপশনটি পড়ে ওষুধ সেবনের নির্দেশনা বাংলায় ব্যাখ্যা করুন।", Prompts.EXPLAIN_RX_BN)
        assertEquals("What is the total?", Prompts.question("  What is the total?\n"))
        assertEquals(422, Prompts.Limits.RX_EN); assertEquals(533, Prompts.Limits.RX_BN)
    }

    @Test fun rawGemmaFormat() {
        // Must equal NB09 section C (checked there against the HF processor's token IDs)
        assertEquals(
            "<start_of_turn>user\n\n\n<__media__>\n\nমোট কত?<end_of_turn>\n<start_of_turn>model\n",
            Prompts.rawFirstTurn(" মোট কত? "),
        )
        assertEquals(
            "<end_of_turn>\n<start_of_turn>user\nআর তারিখ?<end_of_turn>\n<start_of_turn>model\n",
            Prompts.rawNextTurn("আর তারিখ?"),
        )
        assertEquals(1, Regex.fromLiteral(Prompts.MEDIA_MARKER).findAll(Prompts.rawFirstTurn("x")).count())
    }

    @Test fun followUpSummary() {
        val p = Prompts.followUpOnNewPage(
            listOf("q0" to "a0", "What is the total?" to "730", "Date?" to "12/05/2024"),
            "Who is the seller?",
        )
        assertEquals(
            "Previous conversation: Q: What is the total?  A: 730  Q: Date?  A: 12/05/2024\nWho is the seller?",
            p,
        )
    }

    @Test fun followUpSummaryCappedAt300() {
        val long = "ক".repeat(500)
        val p = Prompts.followUpOnNewPage(listOf("q1" to long, "q2" to long), "নতুন প্রশ্ন")
        val summary = p.removePrefix("Previous conversation: ").substringBefore('\n')
        assertTrue(summary.length <= Prompts.HISTORY_MAX_CHARS)
        assertTrue(summary.startsWith("Q: q2"))
        assertTrue(p.endsWith("\nনতুন প্রশ্ন"))
    }

    @Test fun noHistoryIsVerbatim() {
        assertEquals("Total?", Prompts.followUpOnNewPage(emptyList(), "Total?"))
    }
}
