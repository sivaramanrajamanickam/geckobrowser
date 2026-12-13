package app.geckobrowser.engine

import android.content.Context
import android.graphics.Bitmap
import app.geckobrowser.core.ImagePlan
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.PageTextEntity
import app.geckobrowser.data.SnapshotAssetEntity
import app.geckobrowser.data.SnapshotEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.PageExtractionController
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Offline copies of pages. GeckoView can print a page to PDF (saveAsPdf) and extract its readable
 * text (PageExtractionController). Those are the two snapshot types the engine genuinely supports.
 * Text is also put into a full-text index so the archive can be searched by what pages said.
 */
class Snapshots(private val context: Context, private val db: BrowserDb) {
    val dir = File(context.filesDir, "snapshots").apply { mkdirs() }

    /** Readable text of the page (boilerplate removed). Null when the engine can't extract it. */
    suspend fun extractText(session: GeckoSession): String? = try {
        session.sessionPageExtractor.getPageContent(PageExtractionController.ContentParams(true, true)).await()
    } catch (_: Exception) { null }

    suspend fun indexText(url: String, title: String, text: String?) = withContext(Dispatchers.IO) {
        if (text.isNullOrBlank()) return@withContext
        db.snapshots().deleteText(url)
        db.snapshots().insertText(PageTextEntity(url, title, text.take(200_000), System.currentTimeMillis()))
    }

    /** Save the page as an offline PDF. Duplicate content (same hash) reuses the existing file. */
    suspend fun savePdf(session: GeckoSession, url: String, title: String, protected: Boolean = false): SnapshotEntity? {
        val stream = try { session.saveAsPdf().await() } catch (_: Exception) { null } ?: return null
        return withContext(Dispatchers.IO) {
            val bytes = stream.use { it.readBytes() }
            store(bytes, "pdf", "pdf", url, title, protected)
        }
    }

    /** Full-page picture, compressed to WebP. */
    suspend fun saveImage(bitmap: Bitmap, url: String, title: String, quality: Int): SnapshotEntity? = withContext(Dispatchers.Default) {
        val out = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val fmt = if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        bitmap.compress(fmt, quality, out)
        withContext(Dispatchers.IO) { store(out.toByteArray(), "image", "webp", url, title, false) }
    }

    private suspend fun store(bytes: ByteArray, kind: String, ext: String, url: String, title: String, protected: Boolean): SnapshotEntity {
        val hash = ImagePlan.sha256(bytes)
        db.snapshots().byHash(hash)?.let { existing -> if (existing.path != null && File(existing.path).exists()) return existing }
        val id = UUID.randomUUID().toString()
        val f = File(dir, "$hash.$ext")
        f.writeBytes(bytes)
        val s = SnapshotEntity(id, url, title, kind, f.absolutePath, bytes.size.toLong(), hash, System.currentTimeMillis(), protected)
        db.snapshots().upsert(s)
        db.snapshots().addAsset(SnapshotAssetEntity(snapshotId = id, hash = hash, path = f.absolutePath, bytes = bytes.size.toLong()))
        return s
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        val s = db.snapshots().get(id) ?: return@withContext
        val shared = db.snapshots().all().count { it.contentHash == s.contentHash && it.id != id }
        if (shared == 0) s.path?.let { File(it).delete() }
        db.snapshots().deleteAssets(id)
        db.snapshots().delete(id)
    }

    fun bytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L
}
