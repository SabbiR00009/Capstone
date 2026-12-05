package com.example.tinyvlmbd.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.example.tinyvlmbd.Settings
import androidx.compose.foundation.clickable
import androidx.compose.material3.RadioButton
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.tinyvlmbd.engine.EngineState
import com.example.tinyvlmbd.ui.ModelSetupViewModel.Companion.gb

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSetupScreen(vm: ModelSetupViewModel, back: () -> Unit) {
    val state by vm.engineState.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val copy by vm.copy.collectAsStateWithLifecycle()
    val msg by vm.message.collectAsStateWithLifecycle()
    @Suppress("UNUSED_VARIABLE") val v by vm.settingsVersion.collectAsStateWithLifecycle() // recompose on settings change
    val s = vm.settings
    val snack = remember { SnackbarHostState() }
    var expectedSha by rememberSaveable { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var serverUrl by rememberSaveable { mutableStateOf(s.serverUrl) }
    var serverKey by rememberSaveable { mutableStateOf(s.serverKey) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.import(it, expectedSha, ModelSetupViewModel.Target.MODEL) }
    }
    val pickMmproj = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.import(it, expectedSha, ModelSetupViewModel.Target.MMPROJ) }
    }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.consumeMessage() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Model & server") },
                navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ---- device
            val (total, avail, low) = vm.ram()
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Device", style = MaterialTheme.typography.titleMedium)
                    Text("RAM: total ${total} MB · available ${avail} MB" + if (low) " · LOW MEMORY" else "")
                    Text("Free storage: ${gb(vm.freeBytes())} · documents use ${gb(vm.docsBytes())}")
                }
            }

            // ---- online server (Kaggle GPU, notebook 11)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Where answers come from", style = MaterialTheme.typography.titleMedium)
                    val modes = listOf(
                        Triple(Settings.MODE_AUTO, "Automatic (recommended)", "Kaggle GPU server when it is reachable, otherwise the on-device model"),
                        Triple(Settings.MODE_ONLINE, "Online only", "Always use the Kaggle GPU server"),
                        Triple(Settings.MODE_OFFLINE, "On-device only", "Never use the internet; needs the downloaded model"),
                    )
                    for ((key, title, sub) in modes) {
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.setMode(key) }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = s.engineMode == key, onClick = { vm.setMode(key) })
                            Column(Modifier.weight(1f)) {
                                Text(title, style = MaterialTheme.typography.bodyLarge)
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (s.onlineMode) {
                        OutlinedTextField(
                            value = serverUrl, onValueChange = { serverUrl = it }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Server URL") }, singleLine = true,
                        )
                        OutlinedTextField(
                            value = serverKey, onValueChange = { serverKey = it }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("API key") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                        )
                        Button(onClick = { vm.saveServer(serverUrl, serverKey) }, enabled = state != EngineState.Loading) {
                            Text("Save & connect")
                        }
                        Text(
                            "Online answers come from your Kaggle notebook (11) on its GPU; start the notebook first.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // ---- one-time download of the on-device model (auto and offline modes)
            if (s.engineMode != Settings.MODE_ONLINE && (vm.modelFile() == null || vm.mmprojFile() == null)) {
                DownloadPanel(vm.downloader, totalRamMb = total)
            }

            // ---- model file (offline mode)
            if (s.engineMode != Settings.MODE_ONLINE) Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Import model files manually", style = MaterialTheme.typography.titleMedium)
                    val f = vm.modelFile()
                    if (f != null) {
                        Text(f.name)
                        Text("Size ${gb(f.length())}")
                        s.modelSha256?.let { SelectionContainer { Text("SHA-256 $it", style = MaterialTheme.typography.bodySmall) } }
                    } else {
                        Text("No model yet. Use “Download model” above, or copy the two files (tinyvlm-…-Q4_K_M.gguf and " +
                            "mmproj-….gguf) to the phone and import both here.", style = MaterialTheme.typography.bodySmall)
                    }
                    val mm = vm.mmprojFile()
                    if (mm != null) {
                        Text("mmproj: ${mm.name} · ${gb(mm.length())}")
                        s.mmprojSha256?.let { SelectionContainer { Text("SHA-256 $it", style = MaterialTheme.typography.bodySmall) } }
                    } else if (f?.name?.endsWith(".gguf", true) == true) {
                        Text("mmproj missing — import mmproj-….gguf", color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedTextField(
                        value = expectedSha, onValueChange = { expectedSha = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Expected SHA-256 (optional)") }, singleLine = true,
                    )
                    copy?.let { c ->
                        Text("Copying ${c.name}: ${gb(c.done)}" + (c.total?.let { " / ${gb(it)}" } ?: ""))
                        if (c.total != null && c.total > 0) LinearProgressIndicator(progress = { c.done.toFloat() / c.total }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = vm::cancelImport) { Text("Cancel copy") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { pick.launch(arrayOf("*/*")) }, enabled = copy == null) { Text(if (f == null) "Import model" else "Replace model") }
                        OutlinedButton(onClick = { pickMmproj.launch(arrayOf("*/*")) }, enabled = copy == null) { Text("Import mmproj") }
                        if (f != null) OutlinedButton(onClick = vm::deleteModel, enabled = copy == null) { Text("Delete model") }
                    }
                }
            }

            // ---- engine
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Engine", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when (val st = state) {
                            EngineState.NotLoaded -> "Not loaded"
                            EngineState.Loading -> "Loading…"
                            is EngineState.Ready -> "Ready — ${st.description}"
                            is EngineState.Error -> st.message
                        }
                    )
                    if (state == EngineState.Loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (s.engineMode == Settings.MODE_OFFLINE) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Demo engine (fake answers)", Modifier.weight(1f))
                        Switch(checked = s.useFakeEngine, onCheckedChange = vm::setFake)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::load, enabled = state != EngineState.Loading) { Text(if (s.onlineMode) "Reconnect" else "Load") }
                        OutlinedButton(onClick = vm::unload) { Text("Unload") }
                    }
                }
            }

            // ---- reading
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Page reading", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Split tall pages into 2 strips", Modifier.weight(1f))
                        Switch(checked = s.splitStrips, onCheckedChange = vm::setSplit)
                    }
                    OutlinedButton(onClick = { vm.rereadAll() }) { Text("Re-read all pages with the current model") }
                }
            }

            // ---- diagnostics (spec B4 logging / B10 checklist)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Measurements", style = MaterialTheme.typography.titleMedium)
                    fun d(x: Double?, unit: String) = x?.let { "%.1f %s".format(it, unit) } ?: "–"
                    Text("RAM at start: ${stats.availRamMbAtStart} MB free of ${stats.totalRamMb} MB")
                    Text("RAM after load: ${stats.availRamMbAfterLoad?.let { "$it MB free" } ?: "–"}")
                    Text("Model load: ${d(stats.loadSeconds, "s")}")
                    Text("First answer: ${d(stats.firstAnswerTokensPerSec, "tokens/s")}")
                    Text("Last answer: ${d(stats.lastAnswerSeconds, "s")} · ${d(stats.lastAnswerTokensPerSec, "tokens/s")}")
                    Text("Last page read: ${d(stats.lastPageReadSeconds, "s")}")
                    Text("(tokens/s counts streamed pieces ≈ tokens)", style = MaterialTheme.typography.bodySmall)
                }
            }

            HorizontalDivider()
            OutlinedButton(onClick = { confirmClear = true }) { Text("Clear all documents and conversations") }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Delete everything?") },
            text = { Text("All documents, page images, transcriptions and conversations will be deleted. This cannot be undone. The model file is kept.") },
            confirmButton = { TextButton(onClick = { vm.clearAllData(); confirmClear = false }) { Text("Delete all") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}
