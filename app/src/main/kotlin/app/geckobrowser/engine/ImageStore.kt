package app.geckobrowser.engine

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import app.geckobrowser.core.CompressionProfile
import app.geckobrowser.core.ImagePlan
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.ImageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Compression + deduplication pipeline for every image the browser keeps.
 * capture -> resize -> crop -> WebP encode (metadata-free by construction) -> SHA-256 -> dedupe -> file + DB row.
 * Runs on a background dispatcher; never on the UI thread.
 */
class ImageStore(private val context: Context, private val db: BrowserDb) {
    private val dir = File(context.filesDir, "images").apply { mkdirs() }
    private val lock = Mutex()

    data class Stored(val hash: String, val bytes: Long, val reused: Boolean)

    suspend fun storeThumbnail(src: Bitmap, profile: CompressionProfile, lowStorage: Boolean, kind: String = "thumb"): Stored? =
        withContext(Dispatchers.Default) {
            val t = ImagePlan.target(src.width, src.height, profile, lowStorage)
            if (t.width <= 0) return@withContext null
            val scaled = if (t.width != src.width) Bitmap.createScaledBitmap(src, t.width, t.height, true) else src
            val cropped = if (t.cropHeight < scaled.height) Bitmap.createBitmap(scaled, 0, 0, scaled.width, t.cropHeight) else scaled
            val quality = ImagePlan.quality(profile, lowStorage)
            val bytes = encode(cropped, quality, lossless = profile == CompressionProfile.ORIGINAL)
            val w = cropped.width
            if (cropped !== scaled && cropped !== src) cropped.recycle()
            if (scaled !== src) scaled.recycle()
            put(bytes, w, t.cropHeight, kind)
        }

    /** Encode losslessly (PNG-equivalent WebP) when fidelity matters, lossy WebP otherwise. */
    private fun encode(b: Bitmap, quality: Int, lossless: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        val format = when {
            Build.VERSION.SDK_INT >= 30 && lossless -> Bitmap.CompressFormat.WEBP_LOSSLESS
            Build.VERSION.SDK_INT >= 30 -> Bitmap.CompressFormat.WEBP_LOSSY
            lossless -> Bitmap.CompressFormat.PNG
            else -> @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        }
        b.compress(format, if (lossless) 100 else quality, out)
        return out.toByteArray()
    }

    suspend fun putFile(bytes: ByteArray, kind: String, ext: String): Stored = put(bytes, 0, 0, kind, ext)

    private suspend fun put(bytes: ByteArray, w: Int, h: Int, kind: String, ext: String = "webp"): Stored = withContext(Dispatchers.IO) {
        val hash = ImagePlan.sha256(bytes)
        val now = System.currentTimeMillis()
        lock.withLock {
            val existing = db.images().get(hash)
            if (existing != null && File(existing.path).exists()) {
                db.images().addRef(hash, 1, now)
                return@withContext Stored(hash, existing.bytes, reused = true)
            }
            val f = File(dir, "$hash.$ext")
            val tmp = File(dir, "$hash.tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(f)
            db.images().insert(ImageEntity(hash, f.absolutePath, bytes.size.toLong(), w, h, ext, kind, 0, now))
            db.images().addRef(hash, 1, now)
            Stored(hash, bytes.size.toLong(), reused = false)
        }
    }

    fun file(hash: String?): File? = hash?.let { h -> dir.listFiles { f -> f.name.startsWith(h) && !f.name.endsWith(".tmp") }?.firstOrNull() }

    suspend fun release(hash: String?) {
        if (hash == null) return
        lock.withLock { db.images().addRef(hash, -1, System.currentTimeMillis()) }
    }

    /**
     * Garbage collection: recount references from the tables that use images (so a crash mid-operation
     * can never leave counts wrong forever), then delete files nobody references.
     */
    suspend fun collectGarbage(): Long = withContext(Dispatchers.IO) {
        lock.withLock {
            val refs = HashMap<String, Int>()
            db.tabs().thumbnailRefs().forEach { refs[it] = (refs[it] ?: 0) + 1 }
            db.misc().closedThumbnailRefs().forEach { refs[it] = (refs[it] ?: 0) + 1 }
            var freed = 0L
            for (img in db.images().all()) {
                val c = refs[img.hash] ?: 0
                if (c != img.refCount) db.images().setRef(img.hash, c)
                if (c <= 0 && img.kind != "keep") {
                    File(img.path).delete()
                    db.images().delete(img.hash)
                    freed += img.bytes
                }
            }
            dir.listFiles()?.filter { it.name.endsWith(".tmp") }?.forEach { it.delete() }
            freed
        }
    }

    fun totalBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L
}
