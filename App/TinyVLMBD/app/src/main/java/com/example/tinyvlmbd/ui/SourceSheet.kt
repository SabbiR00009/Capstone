package com.example.tinyvlmbd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.tinyvlmbd.R
import com.example.tinyvlmbd.core.TextNorm
import com.example.tinyvlmbd.data.db.Kind
import com.example.tinyvlmbd.data.db.Message
import com.example.tinyvlmbd.data.db.Page
import com.example.tinyvlmbd.ui.theme.LocalBadgeColors

/** "Where did this answer come from?" — page image + transcription with the evidence highlighted (spec B6.4). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceSheet(m: Message, page: Page?, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = LocalBadgeColors.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            val pageNo = (m.pageIndex ?: 0) + 1
            Text(stringResource(R.string.source) + " · " + stringResource(R.string.page_n, pageNo),
                style = MaterialTheme.typography.titleMedium)
            m.similarity?.let { Text(stringResource(R.string.similarity, "%.2f".format(it)), style = MaterialTheme.typography.bodySmall) }
            m.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

            if (page == null) { Text("Page missing"); return@Column }
            PageImage(page, Modifier.fillMaxWidth().height(280.dp).padding(vertical = 8.dp), maxSide = 1536)
            HorizontalDivider()
            Text(stringResource(R.string.transcription), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))

            val text = page.text
            if (text == null) {
                Text(stringResource(R.string.page_not_read), modifier = Modifier.padding(vertical = 16.dp))
                return@Column
            }
            val lines = TextNorm.lines(text)
            val hl: Set<Int> = buildSet {
                val first = m.evidenceLine
                if (first != null && first >= 0) for (k in 0 until m.evidenceSpan) add(first + k)
                if (m.kind == Kind.RX_EN || m.kind == Kind.RX_BN) {
                    DocumentViewModel.decodeNumbers(m.numberEvidence).filter { it.found }.forEach { add(it.lineIndex) }
                }
            }
            val listState = rememberLazyListState()
            LaunchedEffect(hl) { hl.minOrNull()?.let { listState.scrollToItem((it - 2).coerceAtLeast(0)) } }
            SelectionContainer {
                LazyColumn(Modifier.fillMaxWidth().height(320.dp), state = listState) {
                    itemsIndexed(lines) { i, line ->
                        val on = i in hl
                        Text(
                            line,
                            modifier = Modifier.fillMaxWidth().then(if (on) Modifier.background(colors.highlight) else Modifier).padding(4.dp, 2.dp),
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}
