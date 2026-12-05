package com.example.tinyvlmbd.engine

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Automatic mode: uses the Kaggle GPU server whenever it can be reached and the on-device model
 * otherwise. The switch happens per answer, so a chat can continue across the switch: the new
 * engine is primed with the earlier turns of the conversation.
 *
 * - Server reachable → online (fast).
 * - Server down or no internet → on-device model (if it has been downloaded), loaded on first use.
 * - While on-device, the server is re-checked at most every [RECHECK_MS] before a new answer and
 *   the app switches back as soon as it is up again.
 */
class HybridEngine(
    private val remote: RemoteEngine,
    private val modelPath: String?,
    private val mmprojPath: String?,
    private val onModeChanged: () -> Unit,
) : InferenceEngine {

    enum class Use { ONLINE, ON_DEVICE }

    @Volatile var current: Use = Use.ONLINE
        private set
    @Volatile private var lastRemoteCheck = 0L
    private var local: LlamaCppEngine? = null
    private val localMutex = Mutex()

    private val hasLocal: Boolean
        get() = modelPath != null && mmprojPath != null &&
            java.io.File(modelPath).exists() && java.io.File(mmprojPath).exists()

    override suspend fun load(modelPath: String): Result<Unit> {
        val r = remote.load("")
        lastRemoteCheck = SystemClock.elapsedRealtime()
        if (r.isSuccess) { setUse(Use.ONLINE); return r }
        if (!hasLocal) return r   // nothing to fall back to: show the server error
        return try {
            ensureLocal(); setUse(Use.ON_DEVICE); Result.success(Unit)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(IllegalStateException("Server offline and the on-device model could not load: ${t.message}", t))
        }
    }

    override fun isLoaded() = true

    override fun describe(): String = when (current) {
        Use.ONLINE -> remote.describe()
        Use.ON_DEVICE -> "On-device · llama.cpp CPU (offline)"
    }

    override suspend fun newSession(image: Bitmap): EngineSession = withContext(Dispatchers.Default) {
        // Keep our own 768×768 copy: the caller may recycle its bitmap, and a switch may need it later.
        val copy = if (image.width == SIDE && image.height == SIDE) image.copy(Bitmap.Config.ARGB_8888, false)
        else Bitmap.createScaledBitmap(image, SIDE, SIDE, true)
        HybridSession(copy)
    }

    override fun close() {
        remote.close()
        local?.close(); local = null
    }

    private fun setUse(u: Use) {
        if (current != u) { current = u; Log.i(TAG, "engine switched to $u"); onModeChanged() }
    }

    private suspend fun ensureLocal(): LlamaCppEngine = localMutex.withLock {
        local?.takeIf { it.isLoaded() }?.let { return@withLock it }
        val mp = modelPath ?: error("No on-device model")
        val e = LlamaCppEngine(mmprojPath = mmprojPath ?: error("No mmproj"))
        e.load(mp).getOrThrow()
        local = e
        e
    }

    /** Before a new answer: decide where it runs. */
    private suspend fun pick(): Use {
        if (current == Use.ON_DEVICE && SystemClock.elapsedRealtime() - lastRemoteCheck > RECHECK_MS) {
            lastRemoteCheck = SystemClock.elapsedRealtime()
            val up = withContext(Dispatchers.IO) { remote.ping() }
            if (up) setUse(Use.ONLINE)
        }
        return if (current == Use.ON_DEVICE && !hasLocal) Use.ONLINE else current
    }

    private inner class HybridSession(private val image: Bitmap) : EngineSession {
        private val done = ArrayList<Pair<String, String>>()   // finished (question, answer) turns
        private var inner: EngineSession? = null
        private var innerUse: Use? = null
        @Volatile private var confidence: Float? = null

        private suspend fun sessionFor(use: Use): EngineSession {
            if (innerUse == use) inner?.let { return it }
            inner?.close()
            val s = when (use) {
                Use.ONLINE -> remote.newSession(image)
                Use.ON_DEVICE -> ensureLocal().newSession(image)
            }
            s.prime(done)
            inner = s; innerUse = use
            return s
        }

        override fun ask(prompt: String, maxNewTokens: Int): Flow<String> = channelFlow {
            val answer = StringBuilder()
            var use = pick()
            if (use == Use.ONLINE) {
                try {
                    val s = sessionFor(Use.ONLINE)
                    s.ask(prompt, maxNewTokens).collect { answer.append(it); send(it) }
                    confidence = s.lastConfidence()
                    done += prompt to answer.toString()
                    return@channelFlow
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Exception) {
                    Log.w(TAG, "online answer failed: ${e.message}")
                    lastRemoteCheck = SystemClock.elapsedRealtime()
                    // Text already shown, or nothing to fall back to → report the error.
                    if (answer.isNotEmpty() || !hasLocal) throw e
                    setUse(Use.ON_DEVICE)
                    use = Use.ON_DEVICE
                }
            }
            val s = try {
                sessionFor(use)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                throw IllegalStateException("Server offline and the on-device model could not load: ${t.message}", t)
            }
            setUse(Use.ON_DEVICE)
            s.ask(prompt, maxNewTokens).collect { answer.append(it); send(it) }
            confidence = s.lastConfidence()
            done += prompt to answer.toString()
        }.buffer(256)

        override fun lastConfidence(): Float? = confidence

        override fun prime(turns: List<Pair<String, String>>) {
            done.clear(); done.addAll(turns)
            inner?.close(); inner = null; innerUse = null
        }

        override fun close() {
            inner?.close(); inner = null
            image.recycle()
        }
    }

    companion object {
        private const val TAG = "TinyVLM"
        private const val SIDE = 768
        private const val RECHECK_MS = 45_000L
    }
}
