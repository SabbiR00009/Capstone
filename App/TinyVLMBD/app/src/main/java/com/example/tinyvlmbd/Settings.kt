package com.example.tinyvlmbd

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Small key-value settings (SharedPreferences). */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _version = MutableStateFlow(0)
    /** Bumps on every change so Compose screens can recompose. */
    val version: StateFlow<Int> = _version.asStateFlow()
    private fun changed() { _version.value++ }

    var modelPath: String?
        get() = p.getString("modelPath", null)
        set(v) { p.edit { putString("modelPath", v) }; changed() }

    var modelSha256: String?
        get() = p.getString("modelSha", null)
        set(v) { p.edit { putString("modelSha", v) }; changed() }

    /** llama.cpp vision projector (mmproj-*.gguf) — required when modelPath is a .gguf file. */
    var mmprojPath: String?
        get() = p.getString("mmprojPath", null)
        set(v) { p.edit { putString("mmprojPath", v) }; changed() }

    var mmprojSha256: String?
        get() = p.getString("mmprojSha", null)
        set(v) { p.edit { putString("mmprojSha", v) }; changed() }

    /** Demo answers without a model. Default ON until a model file is imported. */
    var useFakeEngine: Boolean
        get() = p.getBoolean("fake", true)
        set(v) { p.edit { putBoolean("fake", v) }; changed() }

    /**
     * Where answers come from: "auto" (default: Kaggle GPU server when reachable, otherwise the
     * on-device model), "online" (server only) or "offline" (on-device only).
     */
    var engineMode: String
        get() = p.getString("engineMode", null) ?: MODE_AUTO
        set(v) { p.edit { putString("engineMode", v) }; changed() }

    /** True when the server may be used (auto or online). */
    val onlineMode: Boolean get() = engineMode != MODE_OFFLINE

    var serverUrl: String
        get() = p.getString("serverUrl", null) ?: com.example.tinyvlmbd.engine.ServerConfig.URL
        set(v) { p.edit { putString("serverUrl", v) }; changed() }

    var serverKey: String
        get() = p.getString("serverKey", null) ?: com.example.tinyvlmbd.engine.ServerConfig.API_KEY
        set(v) { p.edit { putString("serverKey", v) }; changed() }

    /** User chose "Skip — demo mode" on the first-launch setup screen. */
    var setupSkipped: Boolean
        get() = p.getBoolean("setupSkipped", false)
        set(v) { p.edit { putBoolean("setupSkipped", v) }; changed() }

    /** Split tall pages into 2 strips. Default OFF: NB07 found splitting worse than the full page. */
    var splitStrips: Boolean
        get() = p.getBoolean("split", false)
        set(v) { p.edit { putBoolean("split", v) }; changed() }

    companion object {
        const val MODE_AUTO = "auto"
        const val MODE_ONLINE = "online"
        const val MODE_OFFLINE = "offline"
    }
}
