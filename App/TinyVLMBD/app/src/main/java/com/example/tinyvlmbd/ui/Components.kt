package com.example.tinyvlmbd.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.text.format.DateUtils
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.tinyvlmbd.R
import com.example.tinyvlmbd.engine.EngineState
import com.example.tinyvlmbd.pdf.ImagePrep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

fun relativeTime(t: Long): String =
    DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

fun copyToClipboard(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("TinyVLM BD", text))
    Toast.makeText(ctx, ctx.getString(R.string.copied), Toast.LENGTH_SHORT).show()
}

fun shareText(ctx: Context, text: String, subject: String? = null) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    if (subject != null) i.putExtra(Intent.EXTRA_SUBJECT, subject)
    ctx.startActivity(Intent.createChooser(i, null))
}

/** Small decoded preview of a page image (decoded off the main thread). */
@Composable
fun Thumbnail(path: String?, modifier: Modifier = Modifier) {
    val bmp by produceState<Bitmap?>(null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) { ImagePrep.decodeFile(path, 240) }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(painterResource(R.drawable.ic_pdf), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Status pill: where the answers come from right now. */
@Composable
fun EnginePill(state: EngineState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val (label, dot) = when (state) {
        is EngineState.Ready -> when {
            state.isFake -> stringResource(R.string.pill_demo) to Color(0xFFF6A800)
            state.description.startsWith("Online") -> stringResource(R.string.pill_online) to Color(0xFF2E9E5B)
            else -> stringResource(R.string.pill_on_device) to Color(0xFF2E9E5B)
        }
        EngineState.Loading -> stringResource(R.string.pill_connecting) to Color(0xFFF6A800)
        EngineState.NotLoaded -> stringResource(R.string.pill_offline) to Color(0xFFBA1A1A)
        is EngineState.Error -> stringResource(R.string.pill_offline) to Color(0xFFBA1A1A)
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state == EngineState.Loading) {
                CircularProgressIndicator(Modifier.size(10.dp), strokeWidth = 2.dp)
            } else {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            }
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One big tappable option (new document sheet, empty library). */
@Composable
fun OptionRow(@DrawableRes icon: Int, title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun NewDocumentOptions(onScan: () -> Unit, onCamera: () -> Unit, onGallery: () -> Unit, onPdf: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OptionRow(R.drawable.ic_scan, stringResource(R.string.opt_scan), stringResource(R.string.opt_scan_sub), onScan)
        OptionRow(R.drawable.ic_camera, stringResource(R.string.opt_camera), stringResource(R.string.opt_camera_sub), onCamera)
        OptionRow(R.drawable.ic_gallery, stringResource(R.string.opt_gallery), stringResource(R.string.opt_gallery_sub), onGallery)
        OptionRow(R.drawable.ic_pdf, stringResource(R.string.opt_pdf), stringResource(R.string.opt_pdf_sub), onPdf)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewDocumentSheet(onDismiss: () -> Unit, onScan: () -> Unit, onCamera: () -> Unit, onGallery: () -> Unit, onPdf: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding()) {
            Text(stringResource(R.string.new_document), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.size(14.dp))
            NewDocumentOptions(
                onScan = { onDismiss(); onScan() },
                onCamera = { onDismiss(); onCamera() },
                onGallery = { onDismiss(); onGallery() },
                onPdf = { onDismiss(); onPdf() },
            )
        }
    }
}

@Composable
fun AppMark(size: Int = 44) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.3f).dp)), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_launcher_background), contentDescription = null, modifier = Modifier.fillMaxSize())
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold, modifier = modifier,
    )
}

@Composable
fun ClickableText(text: String, onClick: () -> Unit) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(6.dp))
}
