package com.example.tinyvlmbd.engine

import android.graphics.Bitmap
import kotlinx.coroutines.flow.Flow

/** Spec B3 contract. LlamaCppEngine is the only class that knows about llama.cpp. */
interface InferenceEngine {
    /** Once; keep loaded while the app is alive. */
    suspend fun load(modelPath: String): Result<Unit>
    fun isLoaded(): Boolean
    /** One conversation bound to ONE image (Gemma 3n accepts one image per session). */
    suspend fun newSession(image: Bitmap): EngineSession
    fun close()
    /** Short human-readable description, e.g. "LiteRT-LM · GPU". */
    fun describe(): String
}

interface EngineSession {
    /**
     * Streams text pieces (deltas, roughly one token each). Previous turns stay in the session
     * (follow-ups). Cancelling the collector cancels generation.
     */
    fun ask(prompt: String, maxNewTokens: Int): Flow<String>
    /** Mean token probability of the last answer, or null if the runtime cannot provide it. */
    fun lastConfidence(): Float?
    fun close()
    /** Load earlier (question, answer) turns without generating, e.g. after switching engines mid-chat. */
    fun prime(turns: List<Pair<String, String>>) {}
}
