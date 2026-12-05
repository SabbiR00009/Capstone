package com.example.tinyvlmbd.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Offline PDF rasteriser built into Android (android.graphics.pdf.PdfRenderer).
 * Pages are rendered so the long side is ~[ImagePrep.LONG_SIDE] px (spec B8).
 */
class PdfPageRenderer private constructor(
    private val file: File,
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
) : Closeable {

    val pageCount: Int get() = renderer.pageCount

    /** Not thread-safe: PdfRenderer allows one open page at a time. Call from one coroutine. */
    fun render(index: Int, longSide: Int = ImagePrep.LONG_SIDE): Bitmap =
        renderer.openPage(index).use { page ->
            val scale = longSide.toFloat() / max(page.width, page.height)
            val w = (page.width * scale).roundToInt().coerceAtLeast(1)
            val h = (page.height * scale).roundToInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE) // PDFs are transparent by default
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        }

    override fun close() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
        file.delete()
    }

    companion object {
        /**
         * Copies the SAF document to cache first: PdfRenderer needs a seekable descriptor, which some
         * content providers (Drive, Downloads on some OEMs) do not give.
         */
        fun open(context: Context, uri: Uri): PdfPageRenderer {
            val tmp = File(context.cacheDir, "import_${System.nanoTime()}.pdf")
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Cannot open PDF" }
                tmp.outputStream().use { input.copyTo(it) }
            }
            val pfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
            return try {
                PdfPageRenderer(tmp, pfd, PdfRenderer(pfd))
            } catch (e: Exception) {
                pfd.close(); tmp.delete()
                throw IllegalArgumentException("Not a readable PDF (encrypted or damaged)", e)
            }
        }
    }
}
