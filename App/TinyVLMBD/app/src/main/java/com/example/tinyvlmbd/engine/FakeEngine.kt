package com.example.tinyvlmbd.engine

import android.graphics.Bitmap
import com.example.tinyvlmbd.core.Prompts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Deterministic fake for UI development (Milestones 1–3). The fake "page" always contains the same
 * lines, so answers are verifiable by EvidenceFinder and the badges/SourceSheet can be tested.
 */
class FakeEngine(private val tokenDelayMs: Long = 25) : InferenceEngine {

    private var loaded = false

    override suspend fun load(modelPath: String): Result<Unit> { delay(300); loaded = true; return Result.success(Unit) }
    override fun isLoaded() = loaded
    override fun describe() = "FakeEngine (demo answers)"
    override fun close() { loaded = false }

    override suspend fun newSession(image: Bitmap): EngineSession = FakeSession(image.width, image.height)

    private inner class FakeSession(private val w: Int, private val h: Int) : EngineSession {
        private var turns = 0

        override fun ask(prompt: String, maxNewTokens: Int): Flow<String> = flow {
            turns++
            val reply = reply(prompt)
            // emit word by word to exercise streaming
            val parts = Regex("\\S+\\s*|\\s+").findAll(reply).map { it.value }.toList()
            for (p in parts.take(maxNewTokens.coerceAtLeast(1))) { delay(tokenDelayMs); emit(p) }
        }

        private fun reply(prompt: String): String {
            val q = prompt.substringAfterLast('\n').lowercase()
            return when {
                prompt == Prompts.TRANSCRIBE -> FAKE_PAGE.replace("{size}", "${w}x$h")
                prompt == Prompts.EXPLAIN_RX_EN ->
                    "Tab. Napa 500 mg: take 1 tablet in the morning and 1 at night after meals for 7 days. " +
                        "Cap. Omep 20 mg: 1 capsule before breakfast for 14 days."
                prompt == Prompts.EXPLAIN_RX_BN ->
                    "ট্যাব. নাপা ৫০০ মি.গ্রা.: সকালে ১টি ও রাতে ১টি, খাবারের পরে, ৭ দিন। ক্যাপ. ওমেপ ২০ মি.গ্রা.: নাস্তার আগে ১টি, ১৪ দিন।"
                "total" in q || "মোট" in q -> if (q.any { it in 'অ'..'ৎ' }) "৳ ৭৩০" else "730"
                "date" in q || "তারিখ" in q -> "12/05/2024"
                "shop" in q || "store" in q || "দোকান" in q -> "রহমান স্টোর"
                "rice" in q || "চাল" in q -> "৳ ৪৫০"
                else -> "Fake answer #$turns (no model loaded)"
            }
        }

        override fun lastConfidence(): Float? = null
        override fun close() {}
    }

    companion object {
        const val FAKE_PAGE = "রহমান স্টোর\nতারিখ: ১২/০৫/২০২৪\nচাল ৫ কেজি ৳ ৪৫০.০০\nডাল ২ কেজি ৳ ২৮০\nমোট: ৳ ৭৩০.০০\n" +
            "Tab. Napa 500mg 1+0+1 x 7 days\nCap. Omep 20mg 1+0+0 x 14 days\n(fake page {size})"
    }
}
