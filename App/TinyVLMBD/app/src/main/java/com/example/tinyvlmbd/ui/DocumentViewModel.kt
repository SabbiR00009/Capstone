package com.example.tinyvlmbd.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tinyvlmbd.TinyVlmApp
import com.example.tinyvlmbd.core.Badge
import com.example.tinyvlmbd.core.Evidence
import com.example.tinyvlmbd.core.EvidenceFinder
import com.example.tinyvlmbd.core.NumberEvidence
import com.example.tinyvlmbd.core.Prompts
import com.example.tinyvlmbd.core.Router
import com.example.tinyvlmbd.core.TextNorm
import com.example.tinyvlmbd.data.PageReader
import com.example.tinyvlmbd.data.db.Document
import com.example.tinyvlmbd.data.db.Kind
import com.example.tinyvlmbd.data.db.Message
import com.example.tinyvlmbd.data.db.MsgStatus
import com.example.tinyvlmbd.data.db.Page
import com.example.tinyvlmbd.data.db.PageStatus
import com.example.tinyvlmbd.data.db.Role
import com.example.tinyvlmbd.engine.EngineSession
import com.example.tinyvlmbd.engine.EngineState
import com.example.tinyvlmbd.engine.InferenceEngine
import com.example.tinyvlmbd.pdf.ImagePrep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Streaming(val messageId: Long, val text: String, val status: String)

class DocumentViewModel(private val app: TinyVlmApp, val docId: Long) : ViewModel() {

    private val repo = app.repo
    private val engines = app.engines
    private val reader = app.reader

    val document: StateFlow<Document?> = repo.document(docId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val pages: StateFlow<List<Page>> = repo.pages(docId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val messages: StateFlow<List<Message>> = repo.messages(docId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val engineState: StateFlow<EngineState> = engines.state
    val readingPageId: StateFlow<Long?> = reader.current

    private val _currentPage = MutableStateFlow(0)
    val currentPage: StateFlow<Int> = _currentPage.asStateFlow()

    private val _streaming = MutableStateFlow<Streaming?>(null)
    val streaming: StateFlow<Streaming?> = _streaming.asStateFlow()

    private val _searchAll = MutableStateFlow(false)
    val searchAll: StateFlow<Boolean> = _searchAll.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    val busy: StateFlow<Boolean> get() = _busy
    private val _busy = MutableStateFlow(false)

    private var job: Job? = null

    // One live session per document while the screen is open (spec B7).
    private var session: EngineSession? = null
    private var sessionPage: Int = -1

    init {
        viewModelScope.launch { repo.touch(docId) }
        reader.prefer(docId, 0)
        // When a page finishes reading, fill in evidence for answers that were given before.
        viewModelScope.launch {
            combine(pages, messages) { p, m -> p to m }.collect { (p, m) -> backfillEvidence(p, m) }
        }
    }

    fun setPage(i: Int) {
        _currentPage.value = i
        reader.prefer(docId, i)
    }

    fun toggleSearchAll() { _searchAll.update { !it } }
    fun consumeToast() { _toast.value = null }

    // ------------------------------------------------------------------ actions

    fun ask(rawQuestion: String) {
        val question = TextNorm.nfc(rawQuestion).trim()
        if (question.isEmpty() || _busy.value) return
        val pageNow = _currentPage.value
        val all = _searchAll.value && pages.value.size > 1
        launchTurn(Kind.QA, userText = question, pageIndex = pageNow) { e, msgId ->
            val history = qaHistory()
            val order = if (all) Router.candidates(question, pages.value.map { it.text }) else listOf(pageNow)

            var best: Pair<String, Evidence>? = null
            var bestConf: Float? = null
            val tried = ArrayList<Int>()
            for (p in order) {
                tried.add(p)
                val label = if (all) "Searching page ${p + 1}…" else MsgStatus.STREAMING
                stream(msgId, "", label)
                val (s, prompt) = sessionFor(e, p, question, history)
                val answer = runPrompt(s, msgId, prompt, Prompts.Limits.QA, label)
                val ev = EvidenceFinder.find(answer, pageText(p), p)
                val conf = s.lastConfidence()
                if (best == null || ev.similarity > best.second.similarity || ev.verified) { best = answer to ev; bestConf = conf }
                if (ev.verified) break
            }
            val (answer, ev) = best!!
            if (all && ev.pageIndex != _currentPage.value) _currentPage.value = ev.pageIndex
            val note = when {
                !all -> null
                ev.verified -> "Searched pages ${tried.joinToString { (it + 1).toString() }}"
                else -> "Not found in the text of pages ${tried.joinToString { (it + 1).toString() }}"
            }
            // Page not transcribed yet → no evidence now; filled in later by backfillEvidence().
            Result(answer, ev.takeIf { pageText(it.pageIndex) != null }, bestConf, null, note, page = ev.pageIndex)
        }
    }

    /** "Read this page": show the stored transcription, or transcribe now ([force] = read again). */
    fun readPage(force: Boolean = false) {
        if (_busy.value) return
        val p = pages.value.getOrNull(_currentPage.value) ?: return
        val reread = force
        launchTurn(Kind.TRANSCRIBE, userText = "Read page ${p.pageIndex + 1}", pageIndex = p.pageIndex, needsEngine = false) { _, msgId ->
            if (reread) app.repo.db.pages().reset(p.id)
            val stored = app.repo.page(docId, p.pageIndex)
            val cached: String? = if (!reread && stored?.status == PageStatus.READ) stored.text else null
            val text: String = cached ?: run {
                val sb = StringBuilder()
                reader.readNow(stored ?: p) { piece -> sb.append(piece); stream(msgId, sb.toString(), MsgStatus.STREAMING) }
            }
            Result(text, null, null, null, null)
        }
    }

    fun explainPrescription(bangla: Boolean) {
        if (_busy.value) return
        val p = _currentPage.value
        val kind = if (bangla) Kind.RX_BN else Kind.RX_EN
        val label = if (bangla) "প্রেসক্রিপশন ব্যাখ্যা (বাংলা)" else "Explain prescription (English)"
        launchTurn(kind, userText = label, pageIndex = p) { e, msgId ->
            // Fresh session so the first turn is exactly the training prompt; follow-ups continue it.
            closeSession()
            val s = e.newSession(loadPage(p)).also { session = it; sessionPage = p }
            val prompt = if (bangla) Prompts.EXPLAIN_RX_BN else Prompts.EXPLAIN_RX_EN
            val max = if (bangla) Prompts.Limits.RX_BN else Prompts.Limits.RX_EN
            val text = runPrompt(s, msgId, prompt, max)
            val nums = pageText(p)?.let { EvidenceFinder.numbersInExplanation(text, it) }
            Result(text, null, s.lastConfidence(), nums, null)
        }
    }

    fun stop() { job?.cancel() }

    /** Run a failed or stopped turn again: removes it and asks the same thing on the same page. */
    fun retry(answer: Message) {
        if (_busy.value) return
        val list = messages.value
        val idx = list.indexOfFirst { it.id == answer.id }
        if (idx < 0) return
        val user = list.subList(0, idx).lastOrNull { it.role == Role.USER }
        viewModelScope.launch {
            repo.deleteMessages(listOfNotNull(answer.id, user?.id))
            (user?.pageIndex ?: answer.pageIndex)?.let { if (it in pages.value.indices) setPage(it) }
            when (answer.kind) {
                Kind.QA -> user?.text?.let { ask(it) }
                Kind.RX_EN -> explainPrescription(bangla = false)
                Kind.RX_BN -> explainPrescription(bangla = true)
                Kind.TRANSCRIBE -> readPage()
            }
        }
    }

    fun retryFailedPages() { viewModelScope.launch { reader.retryFailed(docId) } }

    fun clearConversation() {
        stop(); closeSession()
        viewModelScope.launch { repo.clearConversation(docId) }
    }

    fun rename(title: String) { viewModelScope.launch { repo.rename(docId, title) } }

    suspend fun exportText(): String = repo.exportText(docId)

    // ------------------------------------------------------------------ turn machinery

    private data class Result(
        val text: String,
        val evidence: Evidence?,
        val confidence: Float?,
        val numbers: List<NumberEvidence>?,
        val note: String?,
        /** Page the answer came from, when different from the page of the request. */
        val page: Int? = null,
    )

    private fun launchTurn(
        kind: String,
        userText: String,
        pageIndex: Int,
        needsEngine: Boolean = true,
        body: suspend (InferenceEngine, Long) -> Result,
    ) {
        _busy.value = true
        job = viewModelScope.launch {
            val now = System.currentTimeMillis()
            repo.addMessage(Message(docId = docId, role = Role.USER, kind = kind, text = userText, pageIndex = pageIndex, createdAt = now))
            val placeholder = Message(docId = docId, role = Role.MODEL, kind = kind, text = "", pageIndex = pageIndex, status = MsgStatus.STREAMING, createdAt = now + 1)
            val msgId = repo.addMessage(placeholder)
            stream(msgId, "", if (engines.state.value is EngineState.Ready) MsgStatus.STREAMING else "Loading model…")
            try {
                val r = if (needsEngine) {
                    engines.generate(priority = true) { e -> body(e, msgId) }
                } else {
                    body(NoEngine, msgId)
                }
                val ev = r.evidence
                repo.updateMessage(
                    placeholder.copy(
                        id = msgId,
                        text = r.text,
                        pageIndex = r.page ?: ev?.pageIndex ?: pageIndex,
                        evidence = ev?.matchedText?.ifEmpty { null },
                        evidenceLine = ev?.lineIndex?.takeIf { it >= 0 },
                        evidenceSpan = ev?.lineSpan ?: 1,
                        similarity = ev?.similarity,
                        verified = ev?.verified ?: false,
                        confidence = r.confidence,
                        numberEvidence = r.numbers?.let { encodeNumbers(it) },
                        note = r.note,
                        status = MsgStatus.DONE,
                    )
                )
            } catch (c: CancellationException) {
                withContext(NonCancellable) {
                    closeSession() // generation state is unknown after a cancel
                    val partial = _streaming.value?.takeIf { it.messageId == msgId }?.text.orEmpty()
                    repo.updateMessage(placeholder.copy(id = msgId, text = partial.ifBlank { "(stopped)" }, status = MsgStatus.CANCELLED))
                }
            } catch (t: Throwable) {
                closeSession()
                val msg = when (t) {
                    is OutOfMemoryError -> "Out of memory. Close other apps and try again."
                    else -> t.message ?: t.javaClass.simpleName
                }
                repo.updateMessage(placeholder.copy(id = msgId, text = "Error: $msg", status = MsgStatus.ERROR))
                _toast.value = msg
            } finally {
                _streaming.value = null
                _busy.value = false
            }
        }
    }

    private fun stream(id: Long, text: String, status: String) { _streaming.value = Streaming(id, text, status) }

    /** Run one prompt, streaming into the placeholder; returns the cleaned final text. */
    private suspend fun runPrompt(s: EngineSession, msgId: Long, prompt: String, maxTokens: Int, status: String = MsgStatus.STREAMING): String {
        val sb = StringBuilder()
        var pieces = 0
        val t0 = SystemClock.elapsedRealtime()
        s.ask(prompt, maxTokens).collect { piece ->
            sb.append(piece); pieces++
            stream(msgId, TextNorm.nfc(sb.toString()), status)
        }
        engines.recordAnswer((SystemClock.elapsedRealtime() - t0) / 1000.0, pieces)
        return PageReader.clean(sb.toString())
    }

    /**
     * Same page as the live session → reuse it (multi-turn) and send the question verbatim.
     * Other page → new session for that page with the last turns prepended (spec B7).
     */
    private suspend fun sessionFor(e: InferenceEngine, page: Int, question: String, history: List<Pair<String, String>>): Pair<EngineSession, String> {
        val live = session
        if (live != null && sessionPage == page) return live to Prompts.question(question)
        closeSession()
        val s = e.newSession(loadPage(page))
        session = s; sessionPage = page
        return s to Prompts.followUpOnNewPage(history, question)
    }

    private suspend fun loadPage(index: Int) = withContext(Dispatchers.IO) {
        val p = pages.value.getOrNull(index) ?: repo.page(docId, index) ?: error("Page ${index + 1} not found")
        ImagePrep.decodeFile(p.imagePath) ?: error("Page image missing")
    }

    private fun pageText(index: Int): String? = pages.value.getOrNull(index)?.text

    /** Last QA (question, answer) pairs, oldest first — excluding the question being asked now. */
    private fun qaHistory(): List<Pair<String, String>> {
        val ms = messages.value.filter { it.status == MsgStatus.DONE && (it.kind == Kind.QA || it.kind == Kind.RX_EN || it.kind == Kind.RX_BN) }
        val out = ArrayList<Pair<String, String>>()
        var pendingQ: String? = null
        for (m in ms) {
            if (m.role == Role.USER) pendingQ = m.text
            else if (pendingQ != null) { out.add(pendingQ to m.text); pendingQ = null }
        }
        return out.takeLast(Prompts.HISTORY_TURNS)
    }

    private fun closeSession() {
        session?.close(); session = null; sessionPage = -1
    }

    private var backfilling = false

    private suspend fun backfillEvidence(pages: List<Page>, msgs: List<Message>) {
        if (backfilling) return
        backfilling = true
        try {
            for (m in msgs) {
                if (m.role != Role.MODEL || m.status != MsgStatus.DONE) continue
                val text = pages.getOrNull(m.pageIndex ?: continue)?.text ?: continue
                when (m.kind) {
                    Kind.QA -> if (m.similarity == null) {
                        val ev = EvidenceFinder.find(m.text, text, m.pageIndex)
                        repo.updateMessage(m.copy(evidence = ev.matchedText.ifEmpty { null }, evidenceLine = ev.lineIndex.takeIf { it >= 0 },
                            evidenceSpan = ev.lineSpan, similarity = ev.similarity, verified = ev.verified))
                    }
                    Kind.RX_EN, Kind.RX_BN -> if (m.numberEvidence == null) {
                        repo.updateMessage(m.copy(numberEvidence = encodeNumbers(EvidenceFinder.numbersInExplanation(m.text, text))))
                    }
                }
            }
        } finally { backfilling = false }
    }

    override fun onCleared() {
        job?.cancel()
        closeSession()
    }

    companion object {
        fun encodeNumbers(list: List<NumberEvidence>): String =
            list.joinToString("\n") { "${it.number}\t${it.lineIndex}\t${it.line.replace('\t', ' ').replace('\n', ' ')}" }

        fun decodeNumbers(s: String?): List<NumberEvidence> =
            s.orEmpty().lines().filter { it.isNotBlank() }.mapNotNull { l ->
                val parts = l.split('\t', limit = 3)
                if (parts.size < 2) null else NumberEvidence(parts[0], parts[1].toIntOrNull() ?: -1, parts.getOrElse(2) { "" })
            }

        fun evidenceOf(m: Message) = Evidence(
            pageIndex = m.pageIndex ?: 0,
            lineIndex = m.evidenceLine ?: -1,
            matchedText = m.evidence.orEmpty(),
            similarity = m.similarity ?: 0f,
            verified = m.verified,
            lineSpan = m.evidenceSpan,
        )

        fun badgeOf(m: Message): Badge? = when (m.kind) {
            Kind.QA -> if (m.similarity == null) Badge.VERIFY else EvidenceFinder.badge(evidenceOf(m), m.confidence)
            Kind.RX_EN, Kind.RX_BN -> Badge.VERIFY_WITH_DOCTOR
            else -> null
        }
    }
}

/** Placeholder for turns that do not need the engine directly (they go through PageReader). */
private object NoEngine : InferenceEngine {
    override suspend fun load(modelPath: String) = Result.success(Unit)
    override fun isLoaded() = false
    override suspend fun newSession(image: android.graphics.Bitmap): EngineSession = error("no engine")
    override fun close() {}
    override fun describe() = "none"
}
