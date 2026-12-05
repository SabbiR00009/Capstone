package com.example.tinyvlmbd.engine

import android.graphics.Bitmap
import android.util.Log
import com.example.tinyvlmbd.core.Prompts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** JNI entry points (app/src/main/cpp/tinyvlm_jni.cpp). */
object LlamaNative {
    fun interface PieceCallback { fun onPiece(utf8: ByteArray): Boolean }

    const val STOP_EOG = 1
    const val STOP_LIMIT = 2
    const val STOP_CANCEL = 3
    const val STOP_CTX_FULL = 4

    @Volatile private var loaded: Throwable? = null
    @Volatile private var ok = false

    /** Loads libtinyvlm_jni.so once; returns an error if the native build is missing. */
    @Synchronized fun ensureLoaded(): Result<Unit> {
        if (ok) return Result.success(Unit)
        loaded?.let { return Result.failure(it) }
        return try {
            System.loadLibrary("tinyvlm_jni"); ok = true; Result.success(Unit)
        } catch (t: UnsatisfiedLinkError) {
            loaded = t
            Result.failure(IllegalStateException("Native llama.cpp library missing. Was llama.cpp cloned into app/src/main/cpp/llama.cpp?", t))
        }
    }

    @JvmStatic external fun nativeLoad(modelPath: String, mmprojPath: String, nThreads: Int, nCtx: Int): Long
    @JvmStatic external fun nativeFree(handle: Long)
    @JvmStatic external fun nativeGenerate(
        handle: Long, reset: Boolean, rgb: ByteArray?, width: Int, height: Int,
        text: String, maxTokens: Int, callback: PieceCallback,
    ): Int
    /** [stopReason, promptTokens, promptMillis, genMillis, meanTokenProb×1e6 (-1 = none)] */
    @JvmStatic external fun nativeLastStats(handle: Long): IntArray
}

/**
 * Fine-tuned Gemma 3n (GGUF + mmproj from Notebook 09) through llama.cpp/mtmd on the CPU.
 *
 * The native KV cache holds ONE conversation. A session that is still the active one continues
 * from the cache (follow-ups are cheap); any other session is re-fed from scratch (image + its
 * earlier turns), so background page reading never corrupts an open chat.
 */
class LlamaCppEngine(
    private val mmprojPath: String,
    private val nThreads: Int = defaultThreads(),
    private val nCtx: Int = 4096,
) : InferenceEngine {

    @Volatile private var handle = 0L
    private val nativeMutex = Mutex()
    private var active: LlamaSession? = null   // whose conversation is in the KV cache

    override suspend fun load(modelPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        LlamaNative.ensureLoaded().onFailure { return@withContext Result.failure(it) }
        close()
        val h = try {
            LlamaNative.nativeLoad(modelPath, mmprojPath, nThreads, nCtx)
        } catch (oom: OutOfMemoryError) {
            return@withContext Result.failure(IllegalStateException("Out of memory while loading the model", oom))
        }
        if (h == 0L) return@withContext Result.failure(
            IllegalStateException("llama.cpp could not load the model/mmproj (wrong or damaged file? see logcat TinyVLM-native)"))
        handle = h
        Log.i(TAG, "llama.cpp loaded, threads=$nThreads ctx=$nCtx")
        Result.success(Unit)
    }

    override fun isLoaded() = handle != 0L

    override fun describe() = "llama.cpp · CPU ×$nThreads"

    override suspend fun newSession(image: Bitmap): EngineSession = withContext(Dispatchers.Default) {
        check(handle != 0L) { "Model not loaded" }
        LlamaSession(toRgb768(image))
    }

    override fun close() {
        val h = handle
        handle = 0L
        active = null
        if (h != 0L) LlamaNative.nativeFree(h)
    }

    private inner class LlamaSession(private val rgb: ByteArray) : EngineSession {
        /** Raw text fed so far (first turn has the media marker), including the model's answers. */
        private val history = StringBuilder()
        private var turns = 0
        @Volatile private var confidence: Float? = null

        override fun ask(prompt: String, maxNewTokens: Int): Flow<String> = channelFlow {
            val turnText = if (turns == 0) Prompts.rawFirstTurn(prompt) else Prompts.rawNextTurn(prompt)
            val answer = StringBuilder()
            val job = coroutineContext[Job]
            val stats = nativeMutex.withLock {
                val h = handle
                check(h != 0L) { "Model not loaded" }
                val continueCache = active === this@LlamaSession && turns > 0
                active = null // the cache is partial if anything below fails or is cancelled
                withContext(Dispatchers.Default) {
                    val n = LlamaNative.nativeGenerate(
                        h,
                        !continueCache,
                        if (continueCache) null else rgb, SIDE, SIDE,
                        if (continueCache) turnText else history.toString() + turnText,
                        maxNewTokens,
                    ) { bytes ->
                        val piece = String(bytes, Charsets.UTF_8)
                        answer.append(piece)
                        trySendBlocking(piece)
                        job?.isActive != false
                    }
                    if (n < 0) throw IllegalStateException(errorText(n))
                }
                val s = LlamaNative.nativeLastStats(h)
                confidence = if (s.size > 4 && s[4] >= 0) s[4] / 1_000_000f else null
                if (s[0] != LlamaNative.STOP_CANCEL) {
                    history.append(turnText).append(answer)
                    turns++
                    active = this@LlamaSession
                }
                s
            }
            Log.i(TAG, "turn=$turns stop=${stats[0]} promptTokens=${stats[1]} prompt=${stats[2]}ms gen=${stats[3]}ms")
        }.buffer(256)

        override fun prime(turns: List<Pair<String, String>>) {
            history.setLength(0)
            turns.forEachIndexed { i, (q, a) ->
                history.append(if (i == 0) Prompts.rawFirstTurn(q) else Prompts.rawNextTurn(q)).append(a)
            }
            this.turns = turns.size
        }

        /** Mean probability of the generated tokens (same definition as NB07/NB08). */
        override fun lastConfidence(): Float? = confidence

        override fun close() {
            if (active === this) active = null
        }
    }

    companion object {
        private const val TAG = "TinyVLM"
        /** HF Gemma 3n processor stretches every image to 768×768; llama.cpp would letterbox. */
        const val SIDE = 768

        fun defaultThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        fun toRgb768(src: Bitmap): ByteArray {
            val scaled = if (src.width == SIDE && src.height == SIDE) src
            else Bitmap.createScaledBitmap(src, SIDE, SIDE, true)
            val px = IntArray(SIDE * SIDE)
            scaled.getPixels(px, 0, SIDE, 0, 0, SIDE, SIDE)
            if (scaled !== src) scaled.recycle()
            val out = ByteArray(SIDE * SIDE * 3)
            var o = 0
            for (p in px) {
                out[o++] = ((p shr 16) and 0xFF).toByte()
                out[o++] = ((p shr 8) and 0xFF).toByte()
                out[o++] = (p and 0xFF).toByte()
            }
            return out
        }

        fun errorText(code: Int) = when (code) {
            -6 -> "Conversation too long for the context window — ask in a new chat"
            -5 -> "Could not prepare the image/prompt (mtmd_tokenize failed)"
            -7 -> "Model evaluation failed"
            else -> "Native generation error $code"
        }
    }
}
