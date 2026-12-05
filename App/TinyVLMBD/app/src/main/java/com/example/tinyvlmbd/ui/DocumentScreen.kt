package com.example.tinyvlmbd.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.tinyvlmbd.R
import com.example.tinyvlmbd.core.Badge
import com.example.tinyvlmbd.data.db.Kind
import com.example.tinyvlmbd.data.db.Message
import com.example.tinyvlmbd.data.db.MsgStatus
import com.example.tinyvlmbd.data.db.Page
import com.example.tinyvlmbd.data.db.PageStatus
import com.example.tinyvlmbd.data.db.Role
import com.example.tinyvlmbd.pdf.ImagePrep
import com.example.tinyvlmbd.ui.theme.LocalBadgeColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentScreen(vm: DocumentViewModel, back: () -> Unit, openModelSetup: () -> Unit) {
    val doc by vm.document.collectAsStateWithLifecycle()
    val pages by vm.pages.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val streaming by vm.streaming.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val engine by vm.engineState.collectAsStateWithLifecycle()
    val current by vm.currentPage.collectAsStateWithLifecycle()
    val searchAll by vm.searchAll.collectAsStateWithLifecycle()
    val toast by vm.toast.collectAsStateWithLifecycle()

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var input by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<Message?>(null) }
    var viewerOpen by rememberSaveable { mutableStateOf(true) }
    var fullscreen by remember { mutableStateOf<Page?>(null) }

    val pager = rememberPagerState(initialPage = 0) { pages.size.coerceAtLeast(1) }
    LaunchedEffect(pager.currentPage) { vm.setPage(pager.currentPage) }
    LaunchedEffect(current) { if (current != pager.currentPage && current < pages.size) pager.animateScrollToPage(current) }
    LaunchedEffect(toast) { toast?.let { snack.showSnackbar(it); vm.consumeToast() } }

    val list = rememberLazyListState()
    LaunchedEffect(messages.size, streaming?.text?.length) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.size - 1) }

    val send: (String) -> Unit = { q -> if (q.isNotBlank() && !busy) { vm.ask(q); input = "" } }
    val currentPage = pages.getOrNull(current)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(doc?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        if (currentPage != null) {
                            Text(
                                stringResource(R.string.page_n_of, currentPage.pageIndex + 1, pages.size) + " · " + pageStatusLabel(currentPage),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { viewerOpen = !viewerOpen }) {
                        Icon(if (viewerOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, stringResource(R.string.toggle_page))
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.share)) }, onClick = {
                                menu = false
                                scope.launch { shareText(ctx, vm.exportText(), doc?.title ?: "TinyVLM BD") }
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_rx_en)) }, onClick = { menu = false; vm.explainPrescription(bangla = false) }, enabled = !busy)
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_rx_bn)) }, onClick = { menu = false; vm.explainPrescription(bangla = true) }, enabled = !busy)
                            if (pages.size > 1) {
                                DropdownMenuItem(
                                    text = { Text((if (searchAll) "✓ " else "") + stringResource(R.string.search_all)) },
                                    onClick = { menu = false; vm.toggleSearchAll() },
                                )
                            }
                            DropdownMenuItem(text = { Text(stringResource(R.string.reread_page)) }, onClick = { menu = false; vm.readPage(force = true) }, enabled = !busy)
                            DropdownMenuItem(text = { Text(stringResource(R.string.retry_failed)) }, onClick = { menu = false; vm.retryFailedPages() })
                            DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { menu = false; renaming = true })
                            DropdownMenuItem(text = { Text(stringResource(R.string.clear_chat)) }, onClick = { menu = false; vm.clearConversation() })
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize().imePadding()) {
            Box(Modifier.padding(horizontal = 12.dp)) { EngineBanner(engine, openModelSetup) }

            // ---- page viewer (collapsible; tap → full screen with pinch-zoom)
            if (viewerOpen && pages.isNotEmpty()) {
                Box(
                    Modifier.fillMaxWidth().weight(0.42f).padding(horizontal = 12.dp, vertical = 6.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.large),
                ) {
                    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { i ->
                        pages.getOrNull(i)?.let { p ->
                            PageImage(p, Modifier.fillMaxSize().clickable { fullscreen = p })
                        }
                    }
                    Surface(
                        onClick = { fullscreen = currentPage },
                        shape = RoundedCornerShape(12.dp), tonalElevation = 3.dp,
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_zoom), stringResource(R.string.full_screen), Modifier.padding(8.dp).size(18.dp))
                    }
                    if (pages.size > 1) {
                        Surface(Modifier.align(Alignment.BottomCenter).padding(8.dp), shape = RoundedCornerShape(12.dp), tonalElevation = 3.dp) {
                            Text("${current + 1} / ${pages.size}", Modifier.padding(10.dp, 4.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // ---- chat
            LazyColumn(
                Modifier.fillMaxWidth().weight(0.58f), state = list,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(messages, key = { it.id }) { m ->
                    val live = streaming?.takeIf { it.messageId == m.id }
                    MessageBubble(
                        m, live,
                        onSource = { source = m },
                        onCopy = { copyToClipboard(ctx, m.text) },
                        onShare = { shareText(ctx, m.text) },
                        onRetry = { vm.retry(m) },
                        canRetry = !busy,
                    )
                }
            }

            // ---- composer: "Read page" + question box
            Surface(
                tonalElevation = 2.dp,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)) {
                    Surface(
                        onClick = { vm.readPage() }, enabled = !busy,
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.ic_pdf), null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.read_page), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f),
                            placeholder = { Text(stringResource(R.string.ask_hint)) }, maxLines = 4,
                            shape = RoundedCornerShape(26.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        if (busy) {
                            FilledTonalIconButton(onClick = vm::stop, modifier = Modifier.size(52.dp)) {
                                Icon(painterResource(R.drawable.ic_stop), stringResource(R.string.stop))
                            }
                        } else {
                            FilledIconButton(onClick = { send(input) }, enabled = input.isNotBlank(), modifier = Modifier.size(52.dp)) {
                                Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.send))
                            }
                        }
                    }
                }
            }
        }
    }

    source?.let { m ->
        SourceSheet(m, pages.getOrNull(m.pageIndex ?: -1), onDismiss = { source = null })
    }

    fullscreen?.let { p -> FullScreenPage(p, onDismiss = { fullscreen = null }) }

    if (renaming) {
        var t by remember { mutableStateOf(doc?.title ?: "") }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.rename)) },
            text = { OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.rename(t); renaming = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
fun pageStatusLabel(p: Page): String = when (p.status) {
    PageStatus.READ -> stringResource(R.string.status_read)
    PageStatus.READING -> stringResource(R.string.status_reading)
    PageStatus.FAILED -> stringResource(R.string.status_failed)
    else -> stringResource(R.string.status_pending)
}

@Composable
fun PageImage(page: Page, modifier: Modifier = Modifier, maxSide: Int = 1200) {
    val bmp by produceState<Bitmap?>(null, page.imagePath) {
        value = withContext(Dispatchers.IO) { ImagePrep.decodeFile(page.imagePath, maxSide) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val b = bmp
        if (b == null) CircularProgressIndicator() else
            Image(b.asImageBitmap(), contentDescription = "Page ${page.pageIndex + 1}", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}

/** Full-screen page: pinch to zoom, drag to pan, double-tap to zoom in/out. */
@Composable
private fun FullScreenPage(page: Page, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            PageImage(
                page,
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 6f)
                            offset = if (scale <= 1f) Offset.Zero else offset + pan
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                        })
                    }
                    .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
                maxSide = 2400,
            )
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                Icon(Icons.Filled.Close, stringResource(R.string.close), tint = Color.White)
            }
        }
    }
}

@Composable
private fun MessageBubble(
    m: Message, live: Streaming?,
    onSource: () -> Unit, onCopy: () -> Unit, onShare: () -> Unit, onRetry: () -> Unit, canRetry: Boolean,
) {
    val mine = m.role == Role.USER
    val colors = LocalBadgeColors.current
    val isRx = m.kind == Kind.RX_EN || m.kind == Kind.RX_BN
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        if (!mine) {
            Box(Modifier.padding(top = 2.dp, end = 8.dp)) { AppMark(28) }
        }
        Surface(
            shape = if (mine) RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp) else RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp),
            color = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (!mine && m.kind == Kind.TRANSCRIBE) {
                    Text("📄 ${stringResource(R.string.transcription)} · ${(m.pageIndex ?: 0) + 1}", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                }
                if (!mine && isRx) {
                    Text("💊 " + stringResource(if (m.kind == Kind.RX_BN) R.string.rx_card_bn else R.string.rx_card_en),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                }
                val text = live?.text ?: m.text
                if (text.isEmpty() && live != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("  " + if (live.status == MsgStatus.STREAMING) stringResource(R.string.thinking) else live.status,
                            style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge) }
                }
                if (live != null && live.status != MsgStatus.STREAMING && text.isNotEmpty()) {
                    Text(live.status, style = MaterialTheme.typography.labelSmall)
                }
                if (mine || live != null) return@Column

                m.note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

                if (m.status == MsgStatus.ERROR || m.status == MsgStatus.CANCELLED) {
                    TextButton(onClick = onRetry, enabled = canRetry) {
                        Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.retry))
                    }
                    return@Column
                }

                when (val badge = DocumentViewModel.badgeOf(m)) {
                    null -> if (m.kind == Kind.TRANSCRIBE && m.status == MsgStatus.DONE) {
                        TextButton(onClick = onSource) { Text(stringResource(R.string.source)) }
                    }
                    else -> {
                        val ok = badge == Badge.FOUND
                        val label = when (badge) {
                            Badge.FOUND -> stringResource(R.string.found_on_page, (m.pageIndex ?: 0) + 1)
                            Badge.VERIFY -> stringResource(R.string.please_verify) + if (m.similarity == null) " (" + stringResource(R.string.page_not_read) + ")" else ""
                            Badge.VERIFY_WITH_DOCTOR -> stringResource(R.string.verify_doctor)
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (ok) colors.okBg else colors.warnBg,
                            modifier = Modifier.padding(top = 8.dp).clickable(onClick = onSource),
                        ) {
                            Text(label, Modifier.padding(8.dp, 4.dp), color = if (ok) colors.okFg else colors.warnFg, style = MaterialTheme.typography.labelLarge)
                        }
                        if (!m.evidence.isNullOrBlank() && m.kind == Kind.QA) {
                            Text("“${m.evidence!!.replace('\n', ' ')}”", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp).clickable(onClick = onSource))
                        }
                        if (isRx) NumberList(m)
                    }
                }

                // ---- actions
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                        Icon(painterResource(R.drawable.ic_copy), stringResource(R.string.copy), Modifier.size(18.dp))
                    }
                    IconButton(onClick = onShare, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Share, stringResource(R.string.share_answer), Modifier.size(18.dp))
                    }
                    m.confidence?.let { c ->
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.confidence_pct, (c * 100).toInt()), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun NumberList(m: Message) {
    val nums = DocumentViewModel.decodeNumbers(m.numberEvidence)
    if (m.numberEvidence == null) {
        Text(stringResource(R.string.page_not_read), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp)); return
    }
    if (nums.isEmpty()) return
    Text(stringResource(R.string.numbers_found), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
    for (n in nums) {
        Text(
            (if (n.found) "✓ ${n.number} → line ${n.lineIndex + 1}: ${n.line}" else "✗ ${n.number} — " + stringResource(R.string.not_on_page)),
            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}
