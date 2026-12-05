package com.example.tinyvlmbd.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.tinyvlmbd.R
import com.example.tinyvlmbd.TinyVlmApp
import com.example.tinyvlmbd.model.DownloadState
import com.example.tinyvlmbd.model.ModelDownloader
import com.example.tinyvlmbd.model.ModelDownloader.Companion.gb
import com.example.tinyvlmbd.model.ModelSource
import com.example.tinyvlmbd.model.Net

/** First launch: explain the app and download the model with one tap. */
@Composable
fun SetupScreen(app: TinyVlmApp, onFinished: () -> Unit, openManualImport: () -> Unit) {
    val dl by app.downloader.state.collectAsStateWithLifecycle()
    val settingsVersion by app.settings.version.collectAsStateWithLifecycle()
    // Done downloading, or the files were imported by hand from the Model screen.
    LaunchedEffect(dl, settingsVersion) { if (dl is DownloadState.Done || app.downloader.hasModel()) onFinished() }

    Scaffold { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            AppMark(96)
            Text("TinyVLM BD", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "Bangla–English document assistant\nবাংলা–ইংরেজি ডকুমেন্ট সহকারী",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Feature("Read photos and PDFs of bills, receipts and handwritten pages")
                Feature("Ask questions in বাংলা or English, with follow-ups")
                Feature("Explain handwritten prescriptions")
                Feature("Works online right away. Download the model once and it also works without internet", lock = true)
            }

            DownloadPanel(app.downloader, totalRamMb = app.engines.memory().first)

            // The app works online meanwhile, so the user can always continue; the download keeps going.
            val downloading = dl is DownloadState.Running || dl is DownloadState.Verifying
            Button(onClick = { app.settings.setupSkipped = true; onFinished() }, modifier = Modifier.fillMaxWidth()) {
                Text(if (downloading) "Continue — download keeps running" else "Continue (online only for now)")
            }
            TextButton(onClick = openManualImport) { Text("I already have the model files") }
        }
    }
}

@Composable
private fun Feature(text: String, lock: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(
            imageVector = if (lock) Icons.Filled.Lock else Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** One-time download card (setup screen and Model screen). */
@Composable
fun DownloadPanel(downloader: ModelDownloader, totalRamMb: Long, modifier: Modifier = Modifier) {
    val st by downloader.state.collectAsStateWithLifecycle()
    var askMetered by remember { mutableStateOf(false) }
    val net = remember(st) { downloader.network() }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("AI model · one-time download", style = MaterialTheme.typography.titleMedium)
            Text(
                "${gb(ModelSource.TOTAL_BYTES)} · download once, then the app works fully offline.",
                style = MaterialTheme.typography.bodyMedium,
            )
            when (val s = st) {
                DownloadState.Idle, is DownloadState.Failed -> {
                    if (s is DownloadState.Failed) {
                        Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text("Free storage: ${gb(downloader.freeBytes())}", style = MaterialTheme.typography.bodySmall)
                    if (totalRamMb in 1..5_500) {
                        Text(
                            "This phone has ${"%.1f".format(totalRamMb / 1024.0)} GB RAM. The model works best with 8 GB; it may be slow here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    when (net) {
                        Net.NONE -> Text("No internet connection. Connect to Wi-Fi, then tap Download.", style = MaterialTheme.typography.bodySmall)
                        Net.METERED -> Text("You are on mobile data. Wi-Fi is recommended.", style = MaterialTheme.typography.bodySmall)
                        Net.UNMETERED -> {}
                    }
                    Button(
                        onClick = { if (net == Net.METERED) askMetered = true else downloader.start() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (s is DownloadState.Failed) "Try again" else "Download model (${gb(ModelSource.TOTAL_BYTES)})")
                    }
                }
                is DownloadState.Running -> {
                    val frac = if (s.total > 0) (s.done.toDouble() / s.total).toFloat().coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${(frac * 100).toInt()}% · ${gb(s.done)} / ${gb(s.total)}" + speedText(s),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    s.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(
                        "You can close the app — the download continues in the background (see the notification).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = downloader::cancel) { Text("Cancel download") }
                }
                is DownloadState.Verifying -> {
                    val frac = if (s.total > 0) (s.done.toDouble() / s.total).toFloat().coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                    Text("Checking the files… ${(frac * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                }
                DownloadState.Done -> {
                    Text("✓ Model ready", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }

    if (askMetered) {
        AlertDialog(
            onDismissRequest = { askMetered = false },
            title = { Text("Use mobile data?") },
            text = { Text("The model is ${gb(ModelSource.TOTAL_BYTES)}. Downloading on mobile data may cost money. Wi-Fi is recommended.") },
            confirmButton = { TextButton(onClick = { askMetered = false; downloader.start() }) { Text("Download anyway") } },
            dismissButton = { TextButton(onClick = { askMetered = false }) { Text("Wait for Wi-Fi") } },
        )
    }
}

private fun speedText(s: DownloadState.Running): String {
    if (s.bytesPerSec < 1024) return ""
    val mbps = s.bytesPerSec / (1024.0 * 1024.0)
    val secsLeft = ((s.total - s.done) / s.bytesPerSec).toLong()
    val eta = when {
        secsLeft >= 3600 -> "%d h %d min left".format(secsLeft / 3600, (secsLeft % 3600) / 60)
        secsLeft >= 60 -> "${secsLeft / 60} min left"
        else -> "<1 min left"
    }
    return " · %.1f MB/s · %s".format(mbps, eta)
}
