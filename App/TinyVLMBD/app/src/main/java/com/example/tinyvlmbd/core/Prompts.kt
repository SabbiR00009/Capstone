package com.example.tinyvlmbd.core

/**
 * Prompt strings and chat format — single source of truth. Must match how the model was trained
 * (TinyVLM-BD final: NB03 dataset v3 prompts, NB04 limits, NB05/NB06 training, NB07 evaluation).
 * No Android dependencies.
 *
 * Do NOT edit these strings without re-running Notebook 09 part B ("PROMPT FORMAT CHECK"),
 * which verifies that [RAW_PREFIX]/[RAW_SUFFIX]/[RAW_NEXT_TURN] give the same token IDs as the
 * HF processor used in training.
 */
object Prompts {

    // ---- task prompts (exact NB03 training text; also NB08 app_config.json "prompts") ----

    /** Read page / line (transcribe). */
    const val TRANSCRIBE = "Transcribe all visible text exactly as written."

    /** Explain a handwritten prescription in English. */
    const val EXPLAIN_RX_EN =
        "Read this handwritten prescription and explain the medicine instructions in English."

    /** Explain a handwritten prescription in Bangla. */
    const val EXPLAIN_RX_BN =
        "এই হাতে লেখা প্রেসক্রিপশনটি পড়ে ওষুধ সেবনের নির্দেশনা বাংলায় ব্যাখ্যা করুন।"

    /** Max new tokens (NB04 gen_limits as packaged by NB08 app_config.json). */
    object Limits {
        /** QA limits are 32–38 per task in NB04; one cap ≥ all of them. */
        const val QA = 48
        /** "transcription_full_page" (lines: 123 bn / 160 en). */
        const val TRANSCRIBE = 512
        const val RX_EN = 422
        const val RX_BN = 533
    }

    // ---- raw Gemma chat format for llama.cpp (BOS is added by the native code) ----

    /** llama.cpp/mtmd media marker; replaced by <start_of_image> + 256 image embeddings + <end_of_image>. */
    const val MEDIA_MARKER = "<__media__>"
    const val RAW_PREFIX = "<start_of_turn>user\n\n\n$MEDIA_MARKER\n\n"
    const val RAW_SUFFIX = "<end_of_turn>\n<start_of_turn>model\n"
    /** Closes the model's previous answer and opens the next user turn (follow-up questions). */
    const val RAW_NEXT_TURN = "<end_of_turn>\n<start_of_turn>user\n"

    /** First turn of a conversation: image + prompt. */
    fun rawFirstTurn(prompt: String): String = RAW_PREFIX + prompt.trim() + RAW_SUFFIX

    /** Follow-up turn appended after the model's previous answer (same image, same session). */
    fun rawNextTurn(prompt: String): String = RAW_NEXT_TURN + prompt.trim() + RAW_SUFFIX

    // ---- conversation helpers ----

    /** Max characters of the "Previous conversation" summary (spec B7). */
    const val HISTORY_MAX_CHARS = 300

    /** Number of earlier turns carried to a new page session (spec B7). */
    const val HISTORY_TURNS = 2

    /** A question about the page is sent verbatim — no extra instructions (NB08 app_config). */
    fun question(userQuestion: String): String = userQuestion.trim()

    /**
     * Follow-up asked on a DIFFERENT page than the previous turns: a new session is opened for that
     * page and a short text summary of the last turns is prepended (spec B7):
     * `Previous conversation: Q: …  A: …\n` + question.
     *
     * @param history earlier (question, answer) pairs, oldest first.
     */
    fun followUpOnNewPage(history: List<Pair<String, String>>, userQuestion: String): String {
        val q = question(userQuestion)
        val turns = history.takeLast(HISTORY_TURNS)
            .map { (hq, ha) -> TextNorm.collapseWhitespace(hq) to TextNorm.collapseWhitespace(ha) }
            .filter { it.first.isNotEmpty() }
            .toMutableList()
        if (turns.isEmpty()) return q

        fun render(t: List<Pair<String, String>>) =
            t.joinToString("  ") { (hq, ha) -> "Q: $hq  A: $ha" }

        // Drop the oldest turn first, then shorten the remaining one, until it fits.
        while (turns.size > 1 && render(turns).length > HISTORY_MAX_CHARS) turns.removeAt(0)
        var body = render(turns)
        if (body.length > HISTORY_MAX_CHARS) body = TextNorm.safeTake(body, HISTORY_MAX_CHARS - 1).trimEnd() + "…"
        return "Previous conversation: $body\n$q"
    }
}
