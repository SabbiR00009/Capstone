package com.example.tinyvlmbd.engine

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.tinyvlmbd.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

sealed interface EngineState {
    data object NotLoaded : EngineState
    data object Loading : EngineState
    data class Ready(val description: String, val isFake: Boolean) : EngineState
    data class Error(val message: String) : EngineState
}

data class EngineStats(
    val totalRamMb: Long = 0,
    val availRamMbAtStart: Long = 0,
    val availRamMbAfterLoad: Long? = null,
    val loadSeconds: Double? = null,
    val firstAnswerTokensPerSec: Double? = null,
    val lastAnswerSeconds: Double? = null,
    val lastAnswerTokensPerSec: Double? = null,
    val lastPageReadSeconds: Double? = null,
)

/**
 * Application-scoped owner of the single engine instance (spec B4/B12).
 * - Uses FakeEngine when no model is configured or "demo engine" is on.
 * - [generate] serialises all model calls; chat requests get priority over background page reading.
 */
class EngineManager(
    private val context: Context,
    private val settings: Settings,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<EngineState>(EngineState.NotLoaded)
    val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _stats = MutableStateFlow(EngineStats())
    val stats: StateFlow<EngineStats> = _stats.asStateFlow()

    @Volatile private var engine: InferenceEngine? = null
    private var loadJob: Job? = null

    private val lock = Mutex()
    private val chatWaiting = AtomicInteger(0)
    private val _chatWaitingFlow = MutableStateFlow(0)
    /** Number of user requests (questions, "Read page") waiting for or using the engine. */
    val chatWaitingFlow: StateFlow<Int> = _chatWaitingFlow.asStateFlow()

    init {
        val (total, avail, low) = memory()
        Log.i(TAG, "RAM total=${total}MB available=${avail}MB lowMemory=$low")
        _stats.update { it.copy(totalRamMb = total, availRamMbAtStart = avail) }
    }

    fun memory(): Triple<Long, Long, Boolean> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return Triple(mi.totalMem / MB, mi.availMem / MB, mi.lowMemory)
    }

    /** (Re)load according to settings. Safe to call repeatedly. */
    fun loadFromSettings() {
        loadJob?.cancel()
        _state.value = EngineState.Loading   // set now, so awaitEngine() never sees a stale Error/Ready
        loadJob = scope.launch {
            lock.withLock {
                engine?.close(); engine = null
                _state.value = EngineState.Loading
                val path = settings.modelPath
                val mode = settings.engineMode
                val online = mode != Settings.MODE_OFFLINE
                val useFake = !online && (settings.useFakeEngine || path == null || !File(path).exists())
                var hybrid: HybridEngine? = null
                val e: InferenceEngine = when {
                    mode == Settings.MODE_AUTO -> HybridEngine(
                        RemoteEngine(settings.serverUrl, settings.serverKey), path, settings.mmprojPath,
                        onModeChanged = { hybrid?.let { h -> if (engine === h) _state.value = EngineState.Ready(h.describe(), false) } },
                    ).also { hybrid = it }
                    online -> RemoteEngine(settings.serverUrl, settings.serverKey)
                    useFake -> FakeEngine()
                    path!!.endsWith(".gguf", ignoreCase = true) -> {
                        val mm = settings.mmprojPath
                        if (mm == null || !File(mm).exists()) {
                            _state.value = EngineState.Error("The .gguf model needs its mmproj file. Open Model → Import mmproj.")
                            return@withLock
                        }
                        LlamaCppEngine(mmprojPath = mm)
                    }
                    else -> {
                        _state.value = EngineState.Error("Unsupported model file. Import the .gguf model and its mmproj file.")
                        return@withLock
                    }
                }
                val t0 = SystemClock.elapsedRealtime()
                val r = try { e.load(path ?: "") } catch (oom: OutOfMemoryError) {
                    Result.failure(IllegalStateException("Out of memory while loading the model", oom))
                }
                val secs = (SystemClock.elapsedRealtime() - t0) / 1000.0
                r.onSuccess {
                    engine = e
                    val avail = memory().second
                    Log.i(TAG, "Model loaded (${e.describe()}) in %.1f s; RAM available after load=${avail}MB".format(secs))
                    _stats.update { it.copy(loadSeconds = if (useFake) null else secs, availRamMbAfterLoad = avail, firstAnswerTokensPerSec = null) }
                    _state.value = EngineState.Ready(e.describe(), useFake)
                }.onFailure { t ->
                    Log.e(TAG, "Model load failed", t)
                    _state.value = EngineState.Error(if (online) (t.message ?: "Server not reachable") else friendly(t))
                }
            }
        }
    }

    fun unload() {
        loadJob?.cancel()
        scope.launch { lock.withLock { engine?.close(); engine = null; _state.value = EngineState.NotLoaded } }
    }

    private fun friendly(t: Throwable): String {
        val m = (t.message ?: t.javaClass.simpleName)
        return when {
            t is OutOfMemoryError || t.cause is OutOfMemoryError || "memory" in m.lowercase() ->
                "Not enough memory to load the model. Close other apps or use a smaller model (E2B)."
            else -> "Could not load the model: $m"
        }
    }

    /** Suspends until the engine is Ready (or throws if it failed). */
    suspend fun awaitEngine(): InferenceEngine {
        val st = _state.value
        // Online: the server may have come up since the last try → reconnect instead of failing.
        if (st is EngineState.NotLoaded || (st is EngineState.Error && settings.onlineMode)) loadFromSettings()
        val s = _state.first { it is EngineState.Ready || it is EngineState.Error }
        if (s is EngineState.Error) error(s.message)
        return checkNotNull(engine) { "Engine not loaded" }
    }

    /**
     * Run [block] with exclusive use of the engine. [priority] = true for user-visible chat requests:
     * background page reading waits while any chat request is queued.
     */
    suspend fun <T> generate(priority: Boolean, block: suspend (InferenceEngine) -> T): T {
        val e = awaitEngine()
        if (priority) { chatWaiting.incrementAndGet(); _chatWaitingFlow.value = chatWaiting.get() }
        try {
            if (!priority) _chatWaitingFlow.first { it == 0 }
            return lock.withLock { block(e) }
        } finally {
            if (priority) { chatWaiting.decrementAndGet(); _chatWaitingFlow.value = chatWaiting.get() }
        }
    }

    fun recordAnswer(seconds: Double, pieces: Int) {
        val tps = if (seconds > 0) pieces / seconds else null
        _stats.update {
            it.copy(
                lastAnswerSeconds = seconds,
                lastAnswerTokensPerSec = tps,
                firstAnswerTokensPerSec = it.firstAnswerTokensPerSec ?: tps,
            )
        }
        if (_stats.value.firstAnswerTokensPerSec == tps) Log.i(TAG, "First answer: %.1f s, ~%.1f tokens/s".format(seconds, tps ?: 0.0))
    }

    fun recordPageRead(seconds: Double) {
        _stats.update { it.copy(lastPageReadSeconds = seconds) }
        Log.i(TAG, "Page transcribed in %.1f s".format(seconds))
    }

    companion object {
        private const val TAG = "TinyVLM"
        private const val MB = 1024L * 1024L
    }
}
