package com.example.tinyvlmbd.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tinyvlmbd.TinyVlmApp
import com.example.tinyvlmbd.engine.EngineState
import com.example.tinyvlmbd.engine.EngineStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

class ModelSetupViewModel(private val app: TinyVlmApp) : ViewModel() {

    val engineState: StateFlow<EngineState> = app.engines.state
    val stats: StateFlow<EngineStats> = app.engines.stats
    val settingsVersion = app.settings.version
    val settings get() = app.settings
    val downloader get() = app.downloader

    data class Copy(val name: String, val done: Long, val total: Long?)
    private val _copy = MutableStateFlow<Copy?>(null)
    val copy: StateFlow<Copy?> = _copy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    fun consumeMessage() { _message.value = null }

    private var copyJob: Job? = null

    fun freeBytes() = app.repo.files.freeBytes()
    fun docsBytes() = app.repo.files.usedByDocs()
    fun ram() = app.engines.memory()
    fun modelFile(): File? = app.settings.modelPath?.let(::File)?.takeIf { it.exists() }
    fun mmprojFile(): File? = app.settings.mmprojPath?.let(::File)?.takeIf { it.exists() }

    /** What a picked file is used for. */
    enum class Target { MODEL, MMPROJ }

    /**
     * Copy the picked model into app-private storage (spec B4: never in the APK), computing SHA-256
     * on the way. If [expectedSha] is given, a mismatch deletes the copy (NB09 checksums.json has
     * the right values).
     *
     * MODEL: the text model — `tinyvlm-…-Q4_K_M.gguf` (llama.cpp) or a `.litertlm` file.
     * MMPROJ: the vision projector `mmproj-….gguf` (needed with a .gguf model).
     */
    fun import(uri: Uri, expectedSha: String?, target: Target = Target.MODEL) {
        if (copyJob?.isActive == true) return
        copyJob = viewModelScope.launch {
            val name = (app.repo.displayName(uri) ?: if (target == Target.MMPROJ) "mmproj.gguf" else "model.gguf").replace('/', '_')
            val size = app.repo.sizeOf(uri)
            val isGguf = name.endsWith(".gguf", ignoreCase = true)
            val looksLikeMmproj = name.startsWith("mmproj", ignoreCase = true)
            when {
                target == Target.MMPROJ && !(isGguf && looksLikeMmproj) ->
                    _message.value = "Warning: \"$name\" does not look like an mmproj-*.gguf file."
                target == Target.MODEL && looksLikeMmproj -> {
                    _message.value = "\"$name\" is the vision projector — use “Import mmproj” for it."
                    return@launch
                }
                target == Target.MODEL && !isGguf && !name.endsWith(".litertlm", ignoreCase = true) ->
                    _message.value = "Warning: \"$name\" is neither .gguf nor .litertlm."
            }
            val old = if (target == Target.MMPROJ) mmprojFile() else modelFile()
            val free = app.repo.files.freeBytes() + (old?.length() ?: 0)
            if (size != null && size + 200L * 1024 * 1024 > free) {
                _message.value = "Not enough storage: need ${gb(size)}, free ${gb(free)}."
                return@launch
            }
            val dest = File(app.repo.files.modelsDir, name)
            val tmp = File(app.repo.files.modelsDir, "$name.part")
            _copy.value = Copy(name, 0, size)
            try {
                val sha = withContext(Dispatchers.IO) {
                    val md = MessageDigest.getInstance("SHA-256")
                    app.contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { "Cannot open the file" }
                        tmp.outputStream().buffered(1 shl 20).use { out ->
                            val buf = ByteArray(1 shl 20)
                            var done = 0L
                            var lastUi = 0L
                            while (true) {
                                ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n); md.update(buf, 0, n); done += n
                                if (done - lastUi > 32L * 1024 * 1024) { lastUi = done; _copy.value = Copy(name, done, size) }
                            }
                        }
                    }
                    md.digest().joinToString("") { "%02x".format(it) }
                }
                val want = expectedSha?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                if (want != null && want != sha) {
                    tmp.delete()
                    _message.value = "SHA-256 mismatch — file deleted.\nexpected $want\ngot      $sha"
                    return@launch
                }
                // Replace the previous model file (keep only one to save space). loadFromSettings()
                // closes the old engine before loading the new file.
                old?.takeIf { it.absolutePath != dest.absolutePath }?.delete()
                dest.delete(); tmp.renameTo(dest)
                if (target == Target.MMPROJ) {
                    app.settings.mmprojPath = dest.absolutePath
                    app.settings.mmprojSha256 = sha
                } else {
                    app.settings.modelPath = dest.absolutePath
                    app.settings.modelSha256 = sha
                }
                val needsMmproj = app.settings.modelPath?.endsWith(".gguf", true) == true && mmprojFile() == null
                _message.value = "${if (target == Target.MMPROJ) "mmproj" else "Model"} imported (${gb(dest.length())}). SHA-256 $sha" +
                    if (needsMmproj) "\nNow import the mmproj-….gguf file too." else ""
                if (modelFile() != null && !needsMmproj) {
                    app.settings.useFakeEngine = false
                    app.engines.loadFromSettings()
                }
            } catch (t: Throwable) {
                tmp.delete()
                if (t !is kotlinx.coroutines.CancellationException) _message.value = "Import failed: ${t.message}"
            } finally {
                _copy.value = null
            }
        }
    }

    fun cancelImport() { copyJob?.cancel() }

    fun load() = app.engines.loadFromSettings()
    fun unload() = app.engines.unload()

    fun setFake(on: Boolean) { app.settings.useFakeEngine = on; app.engines.loadFromSettings() }
    fun setSplit(on: Boolean) { app.settings.splitStrips = on }
    fun setMode(mode: String) {
        if (app.settings.engineMode == mode) return
        app.settings.engineMode = mode
        if (mode == com.example.tinyvlmbd.Settings.MODE_OFFLINE) app.settings.useFakeEngine = false
        app.engines.loadFromSettings()
    }
    fun saveServer(url: String, key: String) {
        app.settings.serverUrl = url.trim().trimEnd('/')
        app.settings.serverKey = key.trim()
        app.engines.loadFromSettings()
    }

    fun rereadAll() = viewModelScope.launch {
        app.repo.db.pages().resetAll(); app.reader.poke()
        _message.value = "All pages will be read again in the background."
    }

    fun clearAllData() = viewModelScope.launch {
        app.repo.clearAll()
        _message.value = "All documents and conversations deleted. The model file was kept."
    }

    fun deleteModel() {
        modelFile()?.delete()
        mmprojFile()?.delete()
        app.settings.modelPath = null
        app.settings.modelSha256 = null
        app.settings.mmprojPath = null
        app.settings.mmprojSha256 = null
        app.settings.useFakeEngine = true
        app.engines.loadFromSettings()
    }

    companion object {
        fun gb(b: Long) = if (b >= 1L shl 30) "%.2f GB".format(b / (1024.0 * 1024 * 1024)) else "%.0f MB".format(b / (1024.0 * 1024))
    }
}
