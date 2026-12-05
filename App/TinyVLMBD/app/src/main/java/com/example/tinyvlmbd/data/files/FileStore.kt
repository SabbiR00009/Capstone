package com.example.tinyvlmbd.data.files

import android.content.Context
import android.graphics.Bitmap
import android.os.StatFs
import java.io.File
import java.io.FileOutputStream

/** App-private storage: page PNGs per document and imported model files. */
class FileStore(private val context: Context) {

    val modelsDir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    fun docDir(docId: Long): File = File(context.filesDir, "docs/$docId").apply { mkdirs() }

    fun pageFile(docId: Long, pageIndex: Int): File = File(docDir(docId), "page_%03d.png".format(pageIndex))

    /** Temporary image used for one model call (strips, re-encoded pages). */
    fun tempImage(name: String): File = File(context.cacheDir, "engine").apply { mkdirs() }.let { File(it, name) }

    fun cameraFile(): File = File(context.cacheDir, "camera").apply { mkdirs() }.let { File(it, "capture_${System.currentTimeMillis()}.jpg") }

    fun exportFile(name: String): File = File(context.cacheDir, "export").apply { mkdirs() }.let { File(it, name) }

    fun savePng(bitmap: Bitmap, file: File) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun deleteDoc(docId: Long) { File(context.filesDir, "docs/$docId").deleteRecursively() }

    fun deleteAllDocs() { File(context.filesDir, "docs").deleteRecursively() }

    fun freeBytes(): Long = StatFs(context.filesDir.absolutePath).availableBytes

    fun usedByDocs(): Long = File(context.filesDir, "docs").walkBottomUp().filter { it.isFile }.sumOf { it.length() }
}
