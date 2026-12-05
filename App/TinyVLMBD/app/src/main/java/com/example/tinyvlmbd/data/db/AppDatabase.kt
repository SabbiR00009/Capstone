package com.example.tinyvlmbd.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Library row: document + reading progress. */
data class DocumentWithProgress(
    val id: Long,
    val title: String,
    val sourceType: String,
    val pageCount: Int,
    val createdAt: Long,
    val lastOpenedAt: Long,
    val readPages: Int,
    /** First page image, for the library thumbnail. */
    val thumbPath: String?,
)

@Dao
interface DocumentDao {
    @Query(
        """SELECT d.id, d.title, d.sourceType, d.pageCount, d.createdAt, d.lastOpenedAt,
           (SELECT COUNT(*) FROM pages p WHERE p.docId = d.id AND p.status = 'READ') AS readPages,
           (SELECT t.imagePath FROM pages t WHERE t.docId = d.id ORDER BY t.pageIndex LIMIT 1) AS thumbPath
           FROM documents d ORDER BY d.lastOpenedAt DESC"""
    )
    fun observeAll(): Flow<List<DocumentWithProgress>>

    @Query("SELECT * FROM documents WHERE id = :id")
    fun observe(id: Long): Flow<Document?>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun get(id: Long): Document?

    @Insert suspend fun insert(d: Document): Long
    @Update suspend fun update(d: Document)

    @Query("UPDATE documents SET lastOpenedAt = :t WHERE id = :id")
    suspend fun touch(id: Long, t: Long)

    @Query("UPDATE documents SET pageCount = :n WHERE id = :id")
    suspend fun setPageCount(id: Long, n: Int)

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM documents")
    suspend fun deleteAll()
}

@Dao
interface PageDao {
    @Query("SELECT * FROM pages WHERE docId = :docId ORDER BY pageIndex")
    fun observe(docId: Long): Flow<List<Page>>

    @Query("SELECT * FROM pages WHERE docId = :docId ORDER BY pageIndex")
    suspend fun list(docId: Long): List<Page>

    @Query("SELECT * FROM pages WHERE docId = :docId AND pageIndex = :index")
    suspend fun get(docId: Long, index: Int): Page?

    @Query("SELECT * FROM pages WHERE id = :id")
    suspend fun byId(id: Long): Page?

    /** Pages still to be transcribed (oldest document first). READING = interrupted by app exit. */
    @Query("SELECT * FROM pages WHERE status IN ('PENDING','READING') ORDER BY docId, pageIndex")
    suspend fun unread(): List<Page>

    @Insert suspend fun insert(p: Page): Long

    /** Re-read everything (e.g. after switching from the demo engine to a real model). */
    @Query("UPDATE pages SET status = 'PENDING', text = NULL, readMillis = NULL")
    suspend fun resetAll()

    @Query("UPDATE pages SET status = 'PENDING', text = NULL, readMillis = NULL WHERE id = :id")
    suspend fun reset(id: Long)

    @Query("UPDATE pages SET status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: String)

    @Query("UPDATE pages SET text = :text, status = 'READ', readMillis = :ms WHERE id = :id")
    suspend fun setText(id: Long, text: String, ms: Long)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE docId = :docId ORDER BY createdAt, id")
    fun observe(docId: Long): Flow<List<Message>>

    @Query("SELECT * FROM messages WHERE docId = :docId ORDER BY createdAt, id")
    suspend fun list(docId: Long): List<Message>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: Long): Message?

    @Insert suspend fun insert(m: Message): Long
    @Update suspend fun update(m: Message)

    /** Messages left STREAMING when the app was killed. */
    @Query("UPDATE messages SET status = 'CANCELLED' WHERE status = 'STREAMING'")
    suspend fun markInterrupted()

    @Query("DELETE FROM messages WHERE docId = :docId")
    suspend fun clear(docId: Long)

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteIds(ids: List<Long>)
}

@Database(entities = [Document::class, Page::class, Message::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun documents(): DocumentDao
    abstract fun pages(): PageDao
    abstract fun messages(): MessageDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "tinyvlm.db")
                .fallbackToDestructiveMigration(dropAllTables = true) // v1: no migrations yet
                .build()
    }
}
