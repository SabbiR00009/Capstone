package com.example.tinyvlmbd.model

import android.app.DownloadManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import com.example.tinyvlmbd.Settings
import com.example.tinyvlmbd.engine.EngineManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Running(val done: Long, val total: Long, val bytesPerSec: Double, val note: String?) : DownloadState
    data class Verifying(val done: Long, val total: Long) : DownloadState
    data object Done : DownloadState
    data class Failed(val message: String) : DownloadState
}

enum class Net { NONE, UNMETERED, METERED }

/**
 * One-time model download with the system DownloadManager: runs in the background with its own
 * notification, survives the app being closed, and resumes by itself after a network drop.
 * After both files arrive they are checked with SHA-256, moved to their final folder and loaded.
 * From then on the app never uses the network.
 */
class ModelDownloader(
    private val context: Context,
    private val settings: Settings,
    private val engines: EngineManager,
    private val scope: CoroutineScope,
) {
    private val dm: DownloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val prefs = context.getSharedPreferences("model_download", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    @Volatile private var job: Job? = null

    // DownloadManager writes into dlDir; verified files are renamed into readyDir (same volume).
    private fun dlDir(): File? = context.getExternalFilesDir(DL_SUBDIR)?.apply { mkdirs() }
    private fun readyDir(): File? = context.getExternalFilesDir(READY_SUBDIR)?.apply { mkdirs() }
    private fun dlFile(f: RemoteFile): File? = dlDir()?.let { File(it, f.name) }
    private fun readyFile(f: RemoteFile): File? = readyDir()?.let { File(it, f.name) }

    private fun idOf(f: RemoteFile): Long = prefs.getLong("id_" + f.name, -1L)
    private fun setId(f: RemoteFile, id: Long) { prefs.edit().putLong("id_" + f.name, id).apply() }
    private fun clearId(f: RemoteFile) { prefs.edit().remove("id_" + f.name).apply() }
    private fun setVerified(f: RemoteFile, ok: Boolean) { prefs.edit().putBoolean("ok_" + f.name, ok).apply() }
    private fun isVerified(f: RemoteFile): Boolean =
        prefs.getBoolean("ok_" + f.name, false) && readyFile(f)?.length() == f.bytes

    /** True when a usable model + mmproj are configured (downloaded or imported by hand). */
    fun hasModel(): Boolean {
        val m = settings.modelPath
        val mm = settings.mmprojPath
        return m != null && mm != null && File(m).exists() && File(mm).exists()
    }

    fun freeBytes(): Long = try {
        StatFs((dlDir() ?: context.filesDir).absolutePath).availableBytes
    } catch (e: Exception) {
        0L
    }

    fun network(): Net {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return Net.NONE
        val n = cm.activeNetwork ?: return Net.NONE
        val caps = cm.getNetworkCapabilities(n) ?: return Net.NONE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return Net.NONE
        return if (cm.isActiveNetworkMetered) Net.METERED else Net.UNMETERED
    }

    /** App start: finish an install that was interrupted, or keep watching a running download. */
    fun resume() {
        if (hasModel()) return
        if (ModelSource.ALL.all { isVerified(it) }) {
            scope.launch(Dispatchers.IO) { install() }
        } else if (ModelSource.ALL.any { idOf(it) != -1L }) {
            _state.value = DownloadState.Running(0L, ModelSource.TOTAL_BYTES, 0.0, "Resuming…")
            watch()
        }
    }

    fun start() {
        if (job?.isActive == true) return
        if (!ModelSource.configured) { fail("Download link is not set yet (ModelSource.HF_REPO)."); return }
        val dir = dlDir()
        if (dir == null || readyDir() == null) { fail("Phone storage is not available right now."); return }

        val need = ModelSource.ALL.filterNot { isVerified(it) }
        val needBytes = need.sumOf { it.bytes }
        val reclaim = need.sumOf { f -> File(dir, f.name).let { if (it.exists()) it.length() else 0L } }
        val free = freeBytes() + reclaim
        if (free < needBytes + MARGIN) {
            fail("Not enough storage: need ${gb(needBytes + MARGIN)} free, the phone has ${gb(free)}. Free some space and try again.")
            return
        }
        try {
            for (f in need) {
                val old = idOf(f)
                if (old != -1L) runCatching { dm.remove(old) }
                File(dir, f.name).delete()
                readyFile(f)?.delete()
                setVerified(f, false)
                val req = DownloadManager.Request(Uri.parse(ModelSource.url(f)))
                    .setTitle("TinyVLM BD · AI model")
                    .setDescription(f.name)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(context, DL_SUBDIR, f.name)
                    .setAllowedOverMetered(true)
                    .setAllowedOverRoaming(false)
                setId(f, dm.enqueue(req))
            }
        } catch (t: Throwable) {
            Log.e(TAG, "enqueue failed", t)
            cancelDownloads()
            fail("Could not start the download: ${t.message ?: t.javaClass.simpleName}")
            return
        }
        _state.value = DownloadState.Running(0L, ModelSource.TOTAL_BYTES, 0.0, "Starting…")
        watch()
    }

    fun cancel() {
        job?.cancel()
        job = null
        scope.launch(Dispatchers.IO) {
            cancelDownloads()
            _state.value = DownloadState.Idle
        }
    }

    private fun watch() {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            var lastBytes = -1L
            var lastT = 0L
            var speed = 0.0
            while (isActive) {
                try {
                    var done = 0L
                    var allDone = true
                    var note: String? = null
                    for (f in ModelSource.ALL) {
                        if (isVerified(f)) { done += f.bytes; continue }
                        val id = idOf(f)
                        val row = if (id == -1L) null else query(id)
                        if (row == null) {
                            // Removed from the system download list (e.g. cancelled from the notification).
                            cancelDownloads()
                            fail("The download was cancelled. Tap “Try again”.")
                            return@launch
                        }
                        when (row.status) {
                            DownloadManager.STATUS_SUCCESSFUL -> done += f.bytes
                            DownloadManager.STATUS_FAILED -> {
                                Log.e(TAG, "download failed ${f.name} reason=${row.reason}")
                                cancelDownloads()
                                fail(errorText(row.reason))
                                return@launch
                            }
                            DownloadManager.STATUS_PAUSED -> {
                                allDone = false
                                done += row.soFar.coerceAtLeast(0L)
                                note = pausedText(row.reason)
                            }
                            else -> {
                                allDone = false
                                done += row.soFar.coerceAtLeast(0L)
                                if (row.status == DownloadManager.STATUS_PENDING && note == null) note = "Waiting to start…"
                            }
                        }
                    }
                    if (allDone) {
                        verifyAndInstall()
                        return@launch
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (lastBytes >= 0L && now > lastT) {
                        val inst = (done - lastBytes) * 1000.0 / (now - lastT)
                        speed = if (speed <= 0.0) inst else speed * 0.8 + inst * 0.2
                    }
                    lastBytes = done
                    lastT = now
                    _state.value = DownloadState.Running(done, ModelSource.TOTAL_BYTES, speed.coerceAtLeast(0.0), note)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "poll error", e)
                }
                delay(1000L)
            }
        }
    }

    private suspend fun verifyAndInstall() {
        val total = ModelSource.TOTAL_BYTES
        var base = 0L
        for (f in ModelSource.ALL) {
            if (!isVerified(f)) {
                val src = dlFile(f)
                val dst = readyFile(f)
                if (src == null || dst == null) { fail("Phone storage is not available right now."); return }
                val file = if (!src.exists() && dst.exists()) dst else src
                if (file.length() != f.bytes) {
                    Log.e(TAG, "size mismatch ${f.name}: ${file.length()} != ${f.bytes}")
                    dropFile(f)
                    fail("The downloaded file is incomplete. Tap “Try again”.")
                    return
                }
                val start = base
                val sha = sha256(file) { n -> _state.value = DownloadState.Verifying(start + n, total) }
                if (sha != f.sha256) {
                    Log.e(TAG, "sha mismatch ${f.name}: $sha")
                    dropFile(f)
                    fail("The downloaded file was damaged (checksum mismatch). Tap “Try again”.")
                    return
                }
                if (file.absolutePath != dst.absolutePath) {
                    dst.delete()
                    if (!file.renameTo(dst)) { fail("Could not save the model file."); return }
                }
                setVerified(f, true)
                // Forget the system download entry. The file was moved, so this does not delete it.
                val id = idOf(f)
                if (id != -1L) { runCatching { dm.remove(id) }; clearId(f) }
            }
            base += f.bytes
            _state.value = DownloadState.Verifying(base, total)
        }
        install()
    }

    private fun install() {
        val m = readyFile(ModelSource.MODEL)
        val mm = readyFile(ModelSource.MMPROJ)
        if (m == null || mm == null || !m.exists() || !mm.exists()) { fail("Model files are missing. Tap “Try again”."); return }
        // A copy imported by hand earlier is no longer needed.
        listOfNotNull(settings.modelPath, settings.mmprojPath).map(::File)
            .filter { it.exists() && it.absolutePath != m.absolutePath && it.absolutePath != mm.absolutePath }
            .forEach { it.delete() }
        settings.modelPath = m.absolutePath
        settings.modelSha256 = ModelSource.MODEL.sha256
        settings.mmprojPath = mm.absolutePath
        settings.mmprojSha256 = ModelSource.MMPROJ.sha256
        settings.useFakeEngine = false
        engines.loadFromSettings()
        _state.value = DownloadState.Done
        Log.i(TAG, "model installed at ${m.parent}")
    }

    /** Remove one bad file so the next start() downloads it again. */
    private fun dropFile(f: RemoteFile) {
        val id = idOf(f)
        if (id != -1L) { runCatching { dm.remove(id) }; clearId(f) }
        dlFile(f)?.delete()
        readyFile(f)?.delete()
        setVerified(f, false)
    }

    /** Stop and remove every unfinished download (verified files are kept). */
    private fun cancelDownloads() {
        for (f in ModelSource.ALL) {
            if (isVerified(f)) continue
            val id = idOf(f)
            if (id != -1L) { runCatching { dm.remove(id) }; clearId(f) }
            dlFile(f)?.delete()
        }
    }

    private fun fail(msg: String) { _state.value = DownloadState.Failed(msg) }

    private class Row(val status: Int, val soFar: Long, val reason: Int)

    private fun query(id: Long): Row? {
        val c = dm.query(DownloadManager.Query().setFilterById(id)) ?: return null
        c.use {
            if (!it.moveToFirst()) return null
            return Row(
                status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                soFar = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
            )
        }
    }

    private suspend fun sha256(file: File, progress: (Long) -> Unit): String = withContext(Dispatchers.IO) {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 20)
        var done = 0L
        var last = 0L
        file.inputStream().use { input ->
            while (true) {
                ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                done += n
                if (done - last >= (64L shl 20)) { last = done; progress(done) }
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun pausedText(reason: Int): String = when (reason) {
        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Waiting for internet connection…"
        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Waiting for Wi-Fi…"
        DownloadManager.PAUSED_WAITING_TO_RETRY -> "Connection lost — retrying…"
        else -> "Paused…"
    }

    private fun errorText(reason: Int): String = when (reason) {
        401, 403 -> "The model link is private (HTTP $reason). The Hugging Face repo must be public."
        404 -> "Model file not found on Hugging Face (HTTP 404). Check ModelSource.HF_REPO."
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage space."
        DownloadManager.ERROR_CANNOT_RESUME -> "The download could not resume. Tap “Try again”."
        DownloadManager.ERROR_HTTP_DATA_ERROR -> "Network error. Tap “Try again”."
        DownloadManager.ERROR_DEVICE_NOT_FOUND -> "Storage not found."
        DownloadManager.ERROR_FILE_ERROR -> "Storage error while saving the file."
        DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "Too many redirects from the server."
        DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "Unexpected server response. Try again later."
        else -> if (reason in 400..599) "Server error (HTTP $reason). Try again later." else "Download failed (code $reason). Tap “Try again”."
    }

    companion object {
        private const val TAG = "TinyVLM"
        private const val DL_SUBDIR = "download"
        private const val READY_SUBDIR = "model"
        private const val MARGIN = 300L * 1024 * 1024
        fun gb(b: Long): String =
            if (b >= (1L shl 30)) "%.2f GB".format(b / (1024.0 * 1024 * 1024)) else "%.0f MB".format(b / (1024.0 * 1024))
    }
}
