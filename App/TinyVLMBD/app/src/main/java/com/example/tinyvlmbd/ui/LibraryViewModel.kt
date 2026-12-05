package com.example.tinyvlmbd.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tinyvlmbd.TinyVlmApp
import com.example.tinyvlmbd.data.db.DocumentWithProgress
import com.example.tinyvlmbd.engine.EngineState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(private val app: TinyVlmApp) : ViewModel() {

    val documents: StateFlow<List<DocumentWithProgress>> =
        app.repo.documents().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val engineState: StateFlow<EngineState> = app.engines.state

    /** Import progress text, null when idle. */
    private val _importing = MutableStateFlow<String?>(null)
    val importing: StateFlow<String?> = _importing.asStateFlow()

    /** PDF waiting for the user's choice because it is very large (> [LARGE_PDF] pages). */
    data class LargePdf(val uri: Uri, val pages: Int)
    private val _largePdf = MutableStateFlow<LargePdf?>(null)
    val largePdf: StateFlow<LargePdf?> = _largePdf.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    fun consumeError() { _error.value = null }

    /** Emits the id of a freshly imported document so the UI can open it. */
    private val _opened = MutableStateFlow<Long?>(null)
    val opened: StateFlow<Long?> = _opened.asStateFlow()
    fun consumeOpened() { _opened.value = null }

    fun addPdf(uri: Uri) = viewModelScope.launch {
        try {
            val n = app.repo.pdfPageCount(uri)
            if (n > LARGE_PDF) _largePdf.value = LargePdf(uri, n) else importPdf(uri, Int.MAX_VALUE)
        } catch (t: Throwable) {
            _error.value = t.message ?: "Cannot open the PDF"
        }
    }

    fun confirmLargePdf(onlyFirst: Boolean) {
        val l = _largePdf.value ?: return
        _largePdf.value = null
        viewModelScope.launch { importPdf(l.uri, if (onlyFirst) LARGE_PDF else Int.MAX_VALUE) }
    }

    fun dismissLargePdf() { _largePdf.value = null }

    /** Pages from the document scanner: one page → photo document, several → the scanner's PDF. */
    fun addScan(images: List<Uri>, pdf: Uri?) = viewModelScope.launch {
        val title = "Scan " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date())
        when {
            images.size > 1 && pdf != null -> importPdf(pdf, Int.MAX_VALUE, title)
            images.isNotEmpty() -> addImage(images.first(), title).join()
            pdf != null -> importPdf(pdf, Int.MAX_VALUE, title)
        }
    }

    private suspend fun importPdf(uri: Uri, max: Int, title: String? = null) {
        _importing.value = "Opening PDF…"
        try {
            val id = app.repo.importPdf(uri, max) { done, total -> _importing.value = "Rendering page $done / $total" }
            if (title != null) app.repo.rename(id, title)
            app.reader.poke()
            _opened.value = id
        } catch (t: Throwable) {
            _error.value = t.message ?: "Import failed"
        } finally {
            _importing.value = null
        }
    }

    fun addImage(uri: Uri, title: String? = null) = viewModelScope.launch {
        _importing.value = "Preparing photo…"
        try {
            val id = app.repo.importImage(uri, title)
            app.reader.poke()
            _opened.value = id
        } catch (t: Throwable) {
            _error.value = t.message ?: "Cannot read the image"
        } finally {
            _importing.value = null
        }
    }

    fun delete(id: Long) = viewModelScope.launch { app.repo.deleteDocument(id) }
    fun rename(id: Long, title: String) = viewModelScope.launch { app.repo.rename(id, title) }
    fun reportError(msg: String) { _error.value = msg }

    companion object { const val LARGE_PDF = 30 }
}
