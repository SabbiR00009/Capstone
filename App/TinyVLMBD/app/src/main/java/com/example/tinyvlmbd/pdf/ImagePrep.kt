package com.example.tinyvlmbd.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Photo / page preparation (spec B8). */
object ImagePrep {

    /** Long side of stored pages: enough for the 768-px model input with zoom headroom. */
    const val LONG_SIDE = 1536

    /** A page is "tall" (candidate for strip splitting) when height > TALL_RATIO × width. */
    const val TALL_RATIO = 1.25f

    /** Decode a photo from SAF/camera: subsample while decoding, apply EXIF rotation, downscale. */
    fun loadPhoto(context: Context, uri: Uri, longSide: Int = LONG_SIDE): Bitmap {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Not an image" }

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= longSide) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) }
            ?: error("Cannot decode image")

        val orientation = runCatching {
            cr.openInputStream(uri).use { ExifInterface(it!!).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        return scaleLongSide(applyExif(decoded, orientation), longSide)
    }

    fun applyExif(src: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return src
        }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        return out
    }

    /** Downscale only (never upscale) so that max(w, h) == longSide. */
    fun scaleLongSide(src: Bitmap, longSide: Int = LONG_SIDE): Bitmap {
        val l = max(src.width, src.height)
        if (l <= longSide) return src
        val s = longSide.toFloat() / l
        val out = Bitmap.createScaledBitmap(src, (src.width * s).roundToInt(), (src.height * s).roundToInt(), true)
        if (out !== src) src.recycle()
        return out
    }

    /** Decode a stored page PNG, optionally subsampled for display. */
    fun decodeFile(path: String, maxSide: Int = LONG_SIDE): Bitmap? {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, b)
        if (b.outWidth <= 0) return null
        var sample = 1
        while (max(b.outWidth, b.outHeight) / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun isTall(width: Int, height: Int) = height > TALL_RATIO * width

    /**
     * Split a tall page into 2 horizontal strips at the emptiest row between 40 % and 60 % of the
     * height (spec B8). "Emptiest" = lowest sum of darkness in that row (smoothed over ±4 rows).
     */
    fun splitInTwo(src: Bitmap): Pair<Bitmap, Bitmap> {
        val cut = emptiestRow(src)
        val top = Bitmap.createBitmap(src, 0, 0, src.width, cut)
        val bottom = Bitmap.createBitmap(src, 0, cut, src.width, src.height - cut)
        return top to bottom
    }

    internal fun emptiestRow(src: Bitmap): Int {
        val h = src.height
        val from = (h * 0.40f).toInt()
        val to = (h * 0.60f).toInt().coerceAtMost(h - 1)
        val step = max(1, src.width / 384) // sample columns for speed
        val row = IntArray(src.width)
        val dark = LongArray(to - from + 1)
        for (y in from..to) {
            src.getPixels(row, 0, src.width, 0, y, src.width, 1)
            var sum = 0L
            var x = 0
            while (x < src.width) {
                val p = row[x]
                val lum = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                sum += 255 - lum
                x += step
            }
            dark[y - from] = sum
        }
        var bestY = (from + to) / 2
        var best = Long.MAX_VALUE
        for (i in dark.indices) {
            var s = 0L
            for (k in -4..4) s += dark[(i + k).coerceIn(0, dark.size - 1)]
            if (s < best) { best = s; bestY = from + i }
        }
        return bestY
    }

    /** Encode for the model (PNG: lossless; LiteRT-LM decodes common formats). */
    fun toPngBytes(bmp: Bitmap): ByteArray =
        java.io.ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }

    fun writeTemp(bmp: Bitmap, file: File): File {
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }
}
