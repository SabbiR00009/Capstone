package com.example.tinyvlmbd.data

import android.os.SystemClock
import android.util.Log
import com.example.tinyvlmbd.Settings
import com.example.tinyvlmbd.core.Prompts
import com.example.tinyvlmbd.core.TextNorm
import com.example.tinyvlmbd.data.db.AppDatabase
import com.example.tinyvlmbd.data.db.Page
import com.example.tinyvlmbd.data.db.PageStatus
import com.example.tinyvlmbd.engine.EngineManager
import com.example.tinyvlmbd.engine.InferenceEngine
import com.example.tinyvlmbd.pdf.ImagePrep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Transcribes pages once (spec B6.1) and stores the text in Room.
 * Background queue: one page at a time, lower priority than chat (see EngineManager.generate).
 */
class PageReader(
    private val db: AppDatabase,
    private val engines: EngineManager,
    private val settings: Settings,
    private val scope: CoroutineScope,
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var worker: Job? = null

    /** Page id currently being read in the background (null = idle). */
    private val _current = MutableStateFlow<Long?>(null)
    val current: StateFlow<Long?> = _current.asStateFlow()

    fun start() {
        if (worker != null) return
        worker = scope.launch(Dispatchers.Default) {
            wake.trySend(Unit)
            for (unit in wake) {
                while (true) {
                    val unread = db.pages().unread()
                    val (pd, pi) = preferred
                    val next = unread.firstOrNull { it.docId == pd && it.pageIndex == pi }
                        ?: unread.firstOrNull { it.docId == pd }
                        ?: unread.firstOrNull() ?: break
                    // Never start a background read while the user is waiting for an answer.
                    engines.chatWaitingFlow.first { it == 0 }
                    _current.value = next.id
                    try {
                        coroutineScope {
                            val read = launch { engines.generate(priority = false) { e -> readLocked(e, next) } }
                            // The user asked something → stop this background read at once (the page goes
                            // back to PENDING and is read again later) so the answer does not wait for it.
                            val guard = launch {
                                engines.chatWaitingFlow.first { it > 0 }
                                if (read.isActive) {
                                    Log.i("TinyVLM", "Background read of page ${next.id} paused for a user request")
                                    read.cancel()
                                }
                            }
                            read.join()
                            guard.cancel()
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        Log.w("TinyVLM", "Background read failed for page ${next.id}: ${t.message}")
                        // Engine not available (e.g. load failed) → leave the page PENDING and stop
                        // until poked again (after a successful load).
                        if (engines.state.value is com.example.tinyvlmbd.engine.EngineState.Error) {
                            db.pages().setStatus(next.id, PageStatus.PENDING); break
                        }
                        db.pages().setStatus(next.id, PageStatus.FAILED)
                    } finally {
                        _current.value = null
                    }
                }
            }
        }
    }

    @Volatile private var preferred: Pair<Long, Int> = -1L to -1

    /** Read this document (and this page first) before others — the document on screen. */
    fun prefer(docId: Long, pageIndex: Int) { preferred = docId to pageIndex; poke() }

    /** Call after new pages are added or the engine was (re)loaded. */
    fun poke() { wake.trySend(Unit) }

    /** Retry FAILED pages of one document. */
    suspend fun retryFailed(docId: Long) {
        db.pages().list(docId).filter { it.status == PageStatus.FAILED }.forEach { db.pages().setStatus(it.id, PageStatus.PENDING) }
        poke()
    }

    /**
     * Read one page now (user pressed "Read page"), with chat priority. Returns the stored text.
     * [onPiece] receives streamed text for live display.
     */
    suspend fun readNow(page: Page, onPiece: (String) -> Unit = {}): String =
        engines.generate(priority = true) { e -> readLocked(e, page, onPiece) }

    /** Caller holds the engine lock. */
    private suspend fun readLocked(engine: InferenceEngine, page: Page, onPiece: (String) -> Unit = {}): String {
        // Another request may have read it while we waited.
        db.pages().byId(page.id)?.let { if (it.status == PageStatus.READ && it.text != null) return it.text }
        db.pages().setStatus(page.id, PageStatus.READING)
        val t0 = SystemClock.elapsedRealtime()
        try {
            val bmp = withContext(Dispatchers.IO) { ImagePrep.decodeFile(page.imagePath) } ?: error("Page image missing")
            val parts = if (settings.splitStrips && ImagePrep.isTall(bmp.width, bmp.height)) {
                val (a, b) = ImagePrep.splitInTwo(bmp); listOf(a, b)
            } else listOf(bmp)

            val prompt = Prompts.TRANSCRIBE
            val texts = ArrayList<String>()
            for ((i, part) in parts.withIndex()) {
                if (i > 0) onPiece("\n")
                val session = engine.newSession(part)
                try {
                    val sb = StringBuilder()
                    session.ask(prompt, Prompts.Limits.TRANSCRIBE).collect { sb.append(it); onPiece(it) }
                    texts.add(clean(sb.toString()))
                } finally {
                    session.close()
                }
            }
            val text = TextNorm.forDisplay(texts.joinToString("\n"))
            val ms = SystemClock.elapsedRealtime() - t0
            db.pages().setText(page.id, text, ms)
            engines.recordPageRead(ms / 1000.0)
            return text
        } catch (c: CancellationException) {
            withContext(NonCancellable) { db.pages().setStatus(page.id, PageStatus.PENDING) }
            throw c
        } catch (t: Throwable) {
            db.pages().setStatus(page.id, PageStatus.FAILED)
            throw t
        }
    }

    companion object {

        /** Remove a stray end-of-turn marker if the runtime leaves one in; NFC + whitespace rules. */
        fun clean(s: String): String = TextNorm.forDisplay(s.substringBefore("<end_of_turn>"))
    }
}
