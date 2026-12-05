package com.example.tinyvlmbd.engine

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.tinyvlmbd.core.Prompts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import kotlin.math.exp

/**
 * The same fine-tuned model, running on a Kaggle GPU (notebook 11: llama.cpp server, Q8_0) behind
 * an HTTPS tunnel. Same raw Gemma prompt format as the on-device engine, so every screen works the
 * same. Each request carries the page image + the whole conversation; the server's prompt cache makes
 * follow-up questions cheap. Nothing is stored on the server.
 */
class RemoteEngine(baseUrl: String, private val apiKey: String) : InferenceEngine {

    private val base = baseUrl.trim().trimEnd('/')
    @Volatile private var ready = false

    override suspend fun load(modelPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!base.startsWith("http")) {
            return@withContext Result.failure(IllegalStateException("Server URL is not set. Open Model → Online server."))
        }
        try {
            val health = open("$base/health", "GET", 15_000)
            try {
                val code = health.responseCode
                if (code != 200) {
                    return@withContext Result.failure(IllegalStateException(httpError(code, readError(health))))
                }
            } finally {
                health.disconnect()
            }
            // /props needs the API key → checks the key without generating anything.
            val props = open("$base/props", "GET", 15_000)
            try {
                val code = props.responseCode
                if (code != 200) {
                    return@withContext Result.failure(IllegalStateException(httpError(code, readError(props))))
                }
            } finally {
                props.disconnect()
            }
            ready = true
            Result.success(Unit)
        } catch (e: IOException) {
            Result.failure(IllegalStateException(networkError(e), e))
        }
    }

    override fun isLoaded() = ready

    /** Quick reachability check (no generation): true if the server answers /health within [timeoutMs]. */
    fun ping(timeoutMs: Int = 4_000): Boolean = try {
        val c = (URL("$base/health").openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs; readTimeout = timeoutMs
            setRequestProperty("ngrok-skip-browser-warning", "1")
            setRequestProperty("User-Agent", "TinyVLM-BD-Android")
        }
        try { c.responseCode == 200 } finally { c.disconnect() }
    } catch (e: Exception) {
        false
    }

    override fun describe(): String = "Online · Kaggle GPU (" + base.substringAfter("://").substringBefore('/') + ")"

    override suspend fun newSession(image: Bitmap): EngineSession = withContext(Dispatchers.Default) {
        RemoteSession(toJpegBase64(image))
    }

    override fun close() { ready = false }

    private inner class RemoteSession(private val imageB64: String) : EngineSession {
        private val history = StringBuilder()
        private var turns = 0
        @Volatile private var confidence: Float? = null

        override fun ask(prompt: String, maxNewTokens: Int): Flow<String> = channelFlow {
            val turnText = if (turns == 0) Prompts.rawFirstTurn(prompt) else Prompts.rawNextTurn(prompt)
            val body = JSONObject()
                .put("prompt", JSONObject().put("prompt_string", history.toString() + turnText)
                    .put("multimodal_data", JSONArray().put(imageB64)))
                .put("n_predict", maxNewTokens)
                .put("temperature", 0.0)
                .put("top_k", 1)
                .put("cache_prompt", true)
                .put("stop", JSONArray().put("<end_of_turn>"))
                .put("n_probs", 1)
                .put("stream", true)
                .toString().toByteArray(Charsets.UTF_8)

            val answer = StringBuilder()
            val probs = ArrayList<Double>()
            val conn = withContext(Dispatchers.IO) { open("$base/completion", "POST", 180_000) }
            // Leaving the screen / pressing Stop cancels the flow → close the socket → the server stops.
            val closer = coroutineContext[Job]?.invokeOnCompletion { runCatching { conn.disconnect() } }
            try {
                withContext(Dispatchers.IO) {
                    try {
                        conn.doOutput = true
                        conn.setRequestProperty("Content-Type", "application/json")
                        conn.setRequestProperty("Accept", "text/event-stream")
                        conn.setFixedLengthStreamingMode(body.size)
                        conn.outputStream.use { it.write(body) }
                        val code = conn.responseCode
                        if (code != 200) throw IllegalStateException(httpError(code, readError(conn)))
                        conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                            while (true) {
                                ensureActive()
                                val line = reader.readLine() ?: break
                                if (!line.startsWith("data: ")) continue
                                val o = JSONObject(line.substring(6))
                                o.optJSONObject("error")?.let { throw IllegalStateException(it.optString("message", "Server error")) }
                                val piece = o.optString("content", "")
                                if (piece.isNotEmpty()) {
                                    answer.append(piece)
                                    send(piece)
                                }
                                o.optJSONArray("completion_probabilities")?.let { arr ->
                                    for (i in 0 until arr.length()) {
                                        val e = arr.optJSONObject(i) ?: continue
                                        val lp = e.optDouble("logprob", Double.NaN)
                                        if (!lp.isNaN()) probs.add(exp(lp))
                                        else e.optDouble("prob", Double.NaN).takeIf { !it.isNaN() }?.let { probs.add(it) }
                                    }
                                }
                                if (o.optBoolean("stop", false)) break
                            }
                        }
                    } catch (e: IOException) {
                        ensureActive() // cancelled → not an error
                        throw IllegalStateException(networkError(e), e)
                    }
                }
                history.append(turnText).append(answer)
                turns++
                confidence = if (probs.isEmpty()) null else probs.average().toFloat()
            } finally {
                closer?.dispose()
                conn.disconnect()
            }
        }.buffer(256)

        override fun prime(turns: List<Pair<String, String>>) {
            history.setLength(0)
            turns.forEachIndexed { i, (q, a) ->
                history.append(if (i == 0) Prompts.rawFirstTurn(q) else Prompts.rawNextTurn(q)).append(a)
            }
            this.turns = turns.size
        }

        override fun lastConfidence(): Float? = confidence

        override fun close() {}
    }

    private fun open(url: String, method: String, readTimeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("ngrok-skip-browser-warning", "1") // free ngrok: skip the browser warning page
            setRequestProperty("User-Agent", "TinyVLM-BD-Android")
        }

    private fun readError(c: HttpURLConnection): String =
        runCatching { c.errorStream?.bufferedReader()?.use { it.readText() } ?: "" }.getOrDefault("")

    private fun httpError(code: Int, body: String): String {
        Log.w(TAG, "server HTTP $code: ${body.take(300)}")
        val offline = "offline" in body.lowercase() || "ERR_NGROK" in body
        return when {
            code == 401 || code == 403 -> "Wrong API key. Check Model → Online server."
            code == 503 && "loading" in body.lowercase() -> "The server is starting. Try again in a minute."
            offline || code == 404 || code in 502..504 -> "Server is offline. Start notebook 11 on Kaggle, then try again."
            else -> "Server error (HTTP $code). Try again."
        }
    }

    private fun networkError(e: IOException): String {
        Log.w(TAG, "network error", e)
        return when (e) {
            is UnknownHostException -> "No internet connection (or wrong server URL)."
            is ConnectException -> "Can't reach the server. Is notebook 11 running on Kaggle?"
            is SocketTimeoutException -> "The server did not answer in time. Try again."
            else -> "Connection problem: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    companion object {
        private const val TAG = "TinyVLM"
        private const val SIDE = 768   // same stretch-to-768 as the HF processor and the on-device engine

        fun toJpegBase64(src: Bitmap): String {
            val scaled = if (src.width == SIDE && src.height == SIDE) src else Bitmap.createScaledBitmap(src, SIDE, SIDE, true)
            val out = ByteArrayOutputStream(256 * 1024)
            scaled.compress(Bitmap.CompressFormat.JPEG, 95, out)
            if (scaled !== src) scaled.recycle()
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    }
}
