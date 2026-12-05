package com.example.tinyvlmbd.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object SourceType { const val PDF = "PDF"; const val IMAGE = "IMAGE" }

object PageStatus {
    const val PENDING = "PENDING"
    const val READING = "READING"
    const val READ = "READ"
    const val FAILED = "FAILED"
}

object Role { const val USER = "USER"; const val MODEL = "MODEL" }

/** What a message was produced by. */
object Kind {
    const val QA = "QA"
    const val TRANSCRIBE = "TRANSCRIBE"
    const val RX_EN = "RX_EN"
    const val RX_BN = "RX_BN"
    const val INFO = "INFO"
}

object MsgStatus {
    const val STREAMING = "STREAMING"
    const val DONE = "DONE"
    const val CANCELLED = "CANCELLED"
    const val ERROR = "ERROR"
}

@Entity(tableName = "documents")
data class Document(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val sourceType: String,
    val pageCount: Int,
    val createdAt: Long,
    val lastOpenedAt: Long,
)

@Entity(
    tableName = "pages",
    foreignKeys = [ForeignKey(entity = Document::class, parentColumns = ["id"], childColumns = ["docId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["docId", "pageIndex"], unique = true)],
)
data class Page(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val docId: Long,
    /** 0-based. UI shows pageIndex + 1. */
    val pageIndex: Int,
    val imagePath: String,
    val width: Int,
    val height: Int,
    /** Transcription (NFC, display form) or null if not read yet. */
    val text: String? = null,
    val status: String = PageStatus.PENDING,
    val readMillis: Long? = null,
)

@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(entity = Document::class, parentColumns = ["id"], childColumns = ["docId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("docId")],
)
data class Message(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val docId: Long,
    val role: String,
    val kind: String,
    val text: String,
    /** Page the answer came from (0-based), null for user messages without a page. */
    val pageIndex: Int? = null,
    /** Matched transcription line(s). */
    val evidence: String? = null,
    val evidenceLine: Int? = null,
    val evidenceSpan: Int = 1,
    val similarity: Float? = null,
    val verified: Boolean = false,
    val confidence: Float? = null,
    /** Prescription number evidence, one per line: "number\tlineIndex\tline". */
    val numberEvidence: String? = null,
    /** Extra info line, e.g. which pages "Search all pages" tried. */
    val note: String? = null,
    val status: String = MsgStatus.DONE,
    val createdAt: Long,
)
