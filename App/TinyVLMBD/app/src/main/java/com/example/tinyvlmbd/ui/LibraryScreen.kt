package com.example.tinyvlmbd.ui

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.tinyvlmbd.R
import com.example.tinyvlmbd.app
import com.example.tinyvlmbd.data.db.DocumentWithProgress
import com.example.tinyvlmbd.data.db.SourceType
import com.example.tinyvlmbd.engine.EngineState
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(vm: LibraryViewModel, openDocument: (Long) -> Unit, openModelSetup: () -> Unit) {
    val docs by vm.documents.collectAsStateWithLifecycle()
    val engine by vm.engineState.collectAsStateWithLifecycle()
    val importing by vm.importing.collectAsStateWithLifecycle()
    val large by vm.largePdf.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val opened by vm.opened.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val snack = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf<DocumentWithProgress?>(null) }
    var renaming by remember { mutableStateOf<DocumentWithProgress?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var showNew by remember { mutableStateOf(false) }

    // ---- sources
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::addPdf) }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { u -> vm.addImage(u) } }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) vm.addImage(u, "Photo " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date()))
    }
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val r = GmsDocumentScanningResult.fromActivityResultIntent(res.data)
            val images = r?.getPages()?.map { it.getImageUri() }.orEmpty()
            vm.addScan(images, r?.getPdf()?.getUri())
        }
    }
    val startScan: () -> Unit = {
        val activity = ctx.findActivity()
        if (activity == null) {
            vm.reportError("Scanner not available")
        } else {
            val options = GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setPageLimit(20)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG, GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()
            GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
                .addOnSuccessListener { sender -> scanLauncher.launch(IntentSenderRequest.Builder(sender).build()) }
                .addOnFailureListener { e -> vm.reportError(ctx.getString(R.string.scanner_failed) + " (" + (e.message ?: "") + ")") }
        }
    }
    val startCamera: () -> Unit = {
        val f = ctx.app.repo.files.cameraFile()
        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        cameraUri = u
        takePhoto.launch(u)
    }
    val startGallery: () -> Unit = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val startPdf: () -> Unit = { pickPdf.launch(arrayOf("application/pdf")) }

    LaunchedEffect(opened) { opened?.let { vm.consumeOpened(); openDocument(it) } }
    LaunchedEffect(error) { error?.let { snack.showSnackbar(it); vm.consumeError() } }

    val shown = if (query.isBlank()) docs else docs.filter { it.title.contains(query.trim(), ignoreCase = true) }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        floatingActionButton = {
            if (docs.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { showNew = true },
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text(stringResource(R.string.new_document)) },
                )
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ---- header
            item(key = "header") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppMark(44)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = openModelSetup) { Icon(Icons.Filled.Settings, stringResource(R.string.model_setup)) }
                }
            }
            item(key = "status") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    EnginePill(engine, onClick = openModelSetup)
                }
            }
            if (engine is EngineState.Error || (engine as? EngineState.Ready)?.isFake == true) {
                item(key = "banner") { EngineBanner(engine, openModelSetup) }
            }
            importing?.let { msg ->
                item(key = "importing") {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text(msg, style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                        }
                    }
                }
            }

            if (docs.isEmpty()) {
                // ---- empty state: the four ways in, right on the screen
                item(key = "empty") {
                    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.library_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(20.dp))
                        NewDocumentOptions(onScan = startScan, onCamera = startCamera, onGallery = startGallery, onPdf = startPdf)
                    }
                }
            } else {
                item(key = "search") {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.search_docs)) }, singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, null) } },
                        shape = RoundedCornerShape(28.dp),
                    )
                }
                item(key = "recent") {
                    SectionLabel(stringResource(R.string.recent_documents, shown.size), Modifier.padding(top = 4.dp))
                }
                if (shown.isEmpty()) {
                    item(key = "nomatch") {
                        Text(stringResource(R.string.no_match), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(shown, key = { it.id }) { d ->
                    DocumentCard(
                        d,
                        onOpen = { openDocument(d.id) },
                        onRename = { renaming = d },
                        onDelete = { confirmDelete = d },
                    )
                }
            }
        }
    }

    if (showNew) {
        NewDocumentSheet(onDismiss = { showNew = false }, onScan = startScan, onCamera = startCamera, onGallery = startGallery, onPdf = startPdf)
    }

    confirmDelete?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(d.title) },
            text = { Text(stringResource(R.string.delete_doc_q)) },
            confirmButton = { TextButton(onClick = { vm.delete(d.id); confirmDelete = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    renaming?.let { d ->
        var t by remember(d.id) { mutableStateOf(d.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.rename)) },
            text = { OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.rename(d.id, t); renaming = null }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    large?.let { l ->
        AlertDialog(
            onDismissRequest = vm::dismissLargePdf,
            title = { Text(stringResource(R.string.large_pdf_title)) },
            text = { Text(stringResource(R.string.large_pdf_body, l.pages)) },
            confirmButton = { TextButton(onClick = { vm.confirmLargePdf(onlyFirst = true) }) { Text(stringResource(R.string.large_pdf_first)) } },
            dismissButton = { TextButton(onClick = { vm.confirmLargePdf(onlyFirst = false) }) { Text(stringResource(R.string.large_pdf_all)) } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentCard(d: DocumentWithProgress, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).combinedClickable(onClick = onOpen, onLongClick = { menu = true }),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumbnail(d.thumbPath, Modifier.size(width = 56.dp, height = 72.dp).clip(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val kind = if (d.sourceType == SourceType.PDF) "PDF" else stringResource(R.string.kind_photo)
                Text(
                    kind + " · " + stringResource(R.string.n_pages, d.pageCount) + " · " + relativeTime(d.lastOpenedAt),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                if (d.readPages < d.pageCount) {
                    LinearProgressIndicator(
                        progress = { if (d.pageCount == 0) 0f else d.readPages.toFloat() / d.pageCount },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    )
                    Text(stringResource(R.string.pages_read, d.readPages, d.pageCount), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                } else {
                    Text(stringResource(R.string.all_pages_read), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

/** Shows model state everywhere it matters (spec B9.6 error states). */
@Composable
fun EngineBanner(state: EngineState, openModelSetup: () -> Unit) {
    val colors = com.example.tinyvlmbd.ui.theme.LocalBadgeColors.current
    val (text, warn) = when (state) {
        is EngineState.Ready -> if (state.isFake) stringResource(R.string.banner_demo) to true else return
        EngineState.Loading -> stringResource(R.string.banner_loading) to false
        EngineState.NotLoaded -> stringResource(R.string.banner_not_loaded) to true
        is EngineState.Error -> state.message to true
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (warn) colors.warnBg else MaterialTheme.colorScheme.surfaceVariant),
        onClick = openModelSetup,
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(text, color = if (warn) colors.warnFg else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            if (state == EngineState.Loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
        }
    }
}
