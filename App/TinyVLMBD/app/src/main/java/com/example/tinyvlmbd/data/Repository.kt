package com.example.tinyvlmbd.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.example.tinyvlmbd.data.db.AppDatabase
import com.example.tinyvlmbd.data.db.Document
import com.example.tinyvlmbd.data.db.Message
import com.example.tinyvlmbd.data.db.Page
import com.example.tinyvlmbd.data.db.SourceType
import com.example.tinyvlmbd.data.files.FileStore
import com.example.tinyvlmbd.pdf.ImagePrep
import com.example.tinyvlmbd.pdf.PdfPageRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class Repository(
    private val context: Context,
    val db: AppDatabase,
    val files: FileStore,
) {
    fun documents() = db.documents().observeAll()
    fun document(id: Long) = db.documents().observe(id)
    fun pages(docId: Long) = db.pages().observe(docId)
    fun messages(docId: Long) = db.messages().observe(docId)

    suspend fun touch(docId: Long) = db.documents().touch(docId, System.currentTimeMillis())

    fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    fun sizeOf(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    suspend fun pdfPageCount(uri: Uri): Int = withContext(Dispatchers.IO) {
        PdfPageRenderer.open(context, uri).use { it.pageCount }
    }

    /**
     * Render every page to a PNG (long side 1,536 px) and create Document + Page rows.
     * @param maxPages import only the first N pages (large-PDF option).
     */
    suspend fun importPdf(uri: Uri, maxPages: Int = Int.MAX_VALUE, onProgress: (Int, Int) -> Unit = { _, _ -> }): Long =
        withContext(Dispatchers.IO) {
            val title = displayName(uri)?.removeSuffix(".pdf")?.removeSuffix(".PDF") ?: "PDF"
            PdfPageRenderer.open(context, uri).use { r ->
                val n = minOf(r.pageCount, maxPages)
                require(n > 0) { "The PDF has no pages" }
                val now = System.currentTimeMillis()
                val docId = db.documents().insert(Document(title = title, sourceType = SourceType.PDF, pageCount = n, createdAt = now, lastOpenedAt = now))
                try {
                    for (i in 0 until n) {
                        val bmp = r.render(i)
                        val f = files.pageFile(docId, i)
                        files.savePng(bmp, f)
                        db.pages().insert(Page(docId = docId, pageIndex = i, imagePath = f.absolutePath, width = bmp.width, height = bmp.height))
                        bmp.recycle()
                        onProgress(i + 1, n)
                    }
                } catch (t: Throwable) {
                    deleteDocument(docId); throw t
                }
                docId
            }
        }

    /** One photo = one single-page document. */
    suspend fun importImage(uri: Uri, title: String? = null): Long = withContext(Dispatchers.IO) {
        val bmp = ImagePrep.loadPhoto(context, uri)
        val now = System.currentTimeMillis()
        val name = title ?: displayName(uri)?.substringBeforeLast('.') ?: "Photo"
        db.withTransaction {
            val docId = db.documents().insert(Document(title = name, sourceType = SourceType.IMAGE, pageCount = 1, createdAt = now, lastOpenedAt = now))
            val f = files.pageFile(docId, 0)
            files.savePng(bmp, f)
            db.pages().insert(Page(docId = docId, pageIndex = 0, imagePath = f.absolutePath, width = bmp.width, height = bmp.height))
            bmp.recycle()
            docId
        }
    }

    suspend fun rename(docId: Long, title: String) {
        val d = db.documents().get(docId) ?: return
        db.documents().update(d.copy(title = title.trim().ifEmpty { d.title }))
    }

    suspend fun deleteDocument(docId: Long) {
        db.documents().delete(docId) // pages + messages cascade
        files.deleteDoc(docId)
    }

    suspend fun clearConversation(docId: Long) = db.messages().clear(docId)

    suspend fun clearAll() {
        db.documents().deleteAll()
        files.deleteAllDocs()
    }

    suspend fun addMessage(m: Message): Long = db.messages().insert(m)
    suspend fun updateMessage(m: Message) = db.messages().update(m)
    suspend fun deleteMessages(ids: List<Long>) = db.messages().deleteIds(ids)
    suspend fun message(id: Long) = db.messages().get(id)
    suspend fun messageList(docId: Long) = db.messages().list(docId)
    suspend fun page(docId: Long, index: Int) = db.pages().get(docId, index)
    suspend fun pageList(docId: Long) = db.pages().list(docId)

    /** Conversation as plain text for sharing (spec B9.6). */
    suspend fun exportText(docId: Long): String {
        val d = db.documents().get(docId)
        val sb = StringBuilder("TinyVLM BD — ${d?.title ?: "Document"}\n\n")
        for (m in db.messages().list(docId)) {
            val who = if (m.role == com.example.tinyvlmbd.data.db.Role.USER) "Q" else "A"
            sb.append("$who: ${m.text}\n")
            if (m.role != com.example.tinyvlmbd.data.db.Role.USER && m.pageIndex != null) {
                sb.append(if (m.verified) "   [✓ Found on page ${m.pageIndex + 1}]" else "   [⚠ Please verify]")
                m.evidence?.takeIf { it.isNotBlank() }?.let { sb.append(" — ").append(it.replace('\n', ' ')) }
                sb.append('\n')
            }
            sb.append('\n')
        }
        return sb.toString()
    }
}
