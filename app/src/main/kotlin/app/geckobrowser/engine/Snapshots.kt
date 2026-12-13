package app.geckobrowser.engine

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import app.geckobrowser.core.ImagePlan
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.PageTextEntity
import app.geckobrowser.data.SnapshotAssetEntity
import app.geckobrowser.data.SnapshotEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.PageExtractionController
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Saved copies of pages ("the archive"). Four kinds, from smallest to most faithful:
 *  - "reader": structured article (headings, paragraphs, links, lists, quotes, code, images) as JSON,
 *    with its images stored once each (SHA-256 de-duplicated across every saved copy);
 *  - "image": full-page picture (WebP; very tall pages are split into parts);
 *  - "pdf": the engine's print-to-PDF;
 *  - "html": a single self-contained HTML file (styles, images and fonts inlined, scripts removed),
 *    shown by the built-in viewer with scripts disabled.
 * Everything saved is also put into the full-text index so the archive can be searched by content.
 */
class Snapshots(private val context: Context, private val db: BrowserDb) {
    val dir = File(context.filesDir, "snapshots").apply { mkdirs() }
    private val assetDir = File(dir, "assets").apply { mkdirs() }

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
    suspend fun savePdf(session: GeckoSession, url: String, title: String, protected: Boolean = false, language: String? = null): SnapshotEntity? {
        val stream = try { session.saveAsPdf().await() } catch (_: Exception) { null } ?: return null
        return withContext(Dispatchers.IO) {
            val bytes = stream.use { it.readBytes() }
            store(bytes, "pdf", "pdf", url, title, protected, language)
        }
    }

    /** Full-page picture, compressed to WebP. Pages taller than one WebP image can hold are split into parts. */
    suspend fun saveImage(bitmap: Bitmap, url: String, title: String, quality: Int, protected: Boolean = false, language: String? = null): SnapshotEntity? =
        withContext(Dispatchers.Default) {
            val maxW = 1080
            val scaled = if (bitmap.width > maxW) Bitmap.createScaledBitmap(bitmap, maxW, (bitmap.height.toLong() * maxW / bitmap.width).toInt().coerceAtLeast(1), true) else bitmap
            val partH = 8000
            val parts = ArrayList<ByteArray>()
            var y = 0
            while (y < scaled.height) {
                val h = minOf(partH, scaled.height - y)
                val part = if (y == 0 && h == scaled.height) scaled else Bitmap.createBitmap(scaled, 0, y, scaled.width, h)
                parts += webp(part, quality)
                if (part !== scaled) part.recycle()
                y += h
            }
            if (scaled !== bitmap) scaled.recycle()
            withContext(Dispatchers.IO) {
                val s = store(parts.first(), "image", "webp", url, title, protected, language)
                // Extra parts are stored as assets of the snapshot, in order.
                if (parts.size > 1 && db.snapshots().assets(s.id).size <= 1) parts.drop(1).forEach { b -> storeAsset(s.id, b, "webp") }
                s
            }
        }

    private fun webp(b: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        b.compress(fmt, quality, out)
        return out.toByteArray()
    }

    /** All picture files of an "image" snapshot, top to bottom. */
    suspend fun imageParts(s: SnapshotEntity): List<File> = withContext(Dispatchers.IO) {
        val assets = db.snapshots().assets(s.id).sortedBy { it.id }.map { File(it.path) }
        (listOfNotNull(s.path?.let { File(it) }) + assets).distinct().filter { it.exists() }
    }

    /**
     * Structured reader copy. [article] is what the Shield content script returned:
     * {title, url, byline, site, lang, published, blocks:[{t:"h"|"p"|"li"|"quote"|"pre"|"img", ...}]}.
     * Images are downloaded and stored once; blocks get an "asset" field with the local file name.
     */
    suspend fun saveReader(article: JSONObject, protected: Boolean = false, downloadImages: Boolean = true): SnapshotEntity? = withContext(Dispatchers.IO) {
        val blocks = article.optJSONArray("blocks") ?: return@withContext null
        if (blocks.length() == 0) return@withContext null
        val url = article.optString("url"); val title = article.optString("title").ifBlank { url }
        val pendingAssets = ArrayList<Pair<String, File>>()
        var images = 0
        if (downloadImages) for (i in 0 until blocks.length()) {
            val b = blocks.getJSONObject(i)
            if (b.optString("t") != "img" || images >= 80) continue
            val src = b.optString("src")
            val bytes = runCatching { fetch(src, 6L * 1024 * 1024) }.getOrNull() ?: continue
            val hash = ImagePlan.sha256(bytes)
            val ext = when { src.contains(".png", true) -> "png"; src.contains(".gif", true) -> "gif"; src.contains(".webp", true) -> "webp"; src.contains(".svg", true) -> "svg"; else -> "jpg" }
            val f = File(assetDir, "$hash.$ext")
            if (!f.exists()) f.writeBytes(bytes)
            b.put("asset", f.name)
            pendingAssets += hash to f
            images++
        }
        val text = readerText(article)
        val lang = article.optString("lang").ifBlank { null } ?: detectLanguage(text)
        val s = store(article.toString().toByteArray(), "reader", "json", url, title, protected, lang)
        if (db.snapshots().assets(s.id).size <= 1) pendingAssets.distinctBy { it.first }.forEach { (h, f) ->
            db.snapshots().addAsset(SnapshotAssetEntity(snapshotId = s.id, hash = h, path = f.absolutePath, bytes = f.length()))
        }
        indexText(url, title, text)
        s
    }

    /** Plain text of a reader copy (for search, language detection and read-aloud). */
    fun readerText(article: JSONObject): String {
        val blocks = article.optJSONArray("blocks") ?: return ""
        val sb = StringBuilder(article.optString("title")).append("\n\n")
        for (i in 0 until blocks.length()) {
            val b = blocks.getJSONObject(i)
            if (b.optString("t") != "img") sb.append(b.optString("text")).append("\n\n")
            else if (b.optString("caption").isNotBlank()) sb.append(b.optString("caption")).append("\n\n")
        }
        return sb.toString()
    }

    suspend fun readerDoc(s: SnapshotEntity): JSONObject? = withContext(Dispatchers.IO) {
        s.path?.let { runCatching { JSONObject(File(it).readText()) }.getOrNull() }
    }

    fun assetFile(name: String): File = File(assetDir, name)

    /** Single-file HTML copy made by the Shield "capture" message. */
    suspend fun saveHtml(html: String, url: String, title: String, lang: String?, text: String?, protected: Boolean = false): SnapshotEntity = withContext(Dispatchers.IO) {
        val language = lang?.ifBlank { null } ?: text?.let { detectLanguage(it) }
        val s = store(html.toByteArray(), "html", "html", url, title, protected, language)
        indexText(url, title, text)
        s
    }

    suspend fun html(id: String): Pair<SnapshotEntity, String>? = withContext(Dispatchers.IO) {
        val s = db.snapshots().get(id) ?: return@withContext null
        if (s.kind != "html" || s.path == null) return@withContext null
        val f = File(s.path)
        if (!f.exists()) null else s to f.readText()
    }

    /** Best-effort language: the page's own lang attribute first, then Android's on-device classifier (API 29+). */
    fun detectLanguage(text: String): String? {
        if (text.length < 40 || Build.VERSION.SDK_INT < 29) return null
        return runCatching {
            val tc = context.getSystemService(TextClassificationManager::class.java).textClassifier
            val r = tc.detectLanguage(TextLanguage.Request.Builder(text.take(2000)).build())
            if (r.localeHypothesisCount > 0 && r.getConfidenceScore(r.getLocale(0)) > 0.5f) r.getLocale(0).toLanguageTag() else null
        }.getOrNull()
    }

    private suspend fun store(bytes: ByteArray, kind: String, ext: String, url: String, title: String, protected: Boolean, language: String? = null): SnapshotEntity {
        val hash = ImagePlan.sha256(bytes)
        db.snapshots().byHash(hash)?.let { existing -> if (existing.path != null && File(existing.path).exists()) return existing }
        val id = UUID.randomUUID().toString()
        val f = File(dir, "$hash.$ext")
        f.writeBytes(bytes)
        val s = SnapshotEntity(id, url, title, kind, f.absolutePath, bytes.size.toLong(), hash, System.currentTimeMillis(), protected, language = language)
        db.snapshots().upsert(s)
        db.snapshots().addAsset(SnapshotAssetEntity(snapshotId = id, hash = hash, path = f.absolutePath, bytes = bytes.size.toLong()))
        return s
    }

    private suspend fun storeAsset(snapshotId: String, bytes: ByteArray, ext: String) {
        val hash = ImagePlan.sha256(bytes)
        val f = File(assetDir, "$hash.$ext")
        if (!f.exists()) f.writeBytes(bytes)
        db.snapshots().addAsset(SnapshotAssetEntity(snapshotId = snapshotId, hash = hash, path = f.absolutePath, bytes = bytes.size.toLong()))
    }

    private fun fetch(url: String, max: Long): ByteArray? {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) GeckoBrowser")
        try {
            if (c.responseCode !in 200..299) return null
            if (c.contentLengthLong > max) return null
            val out = ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > max) return null
                }
            }
            return out.toByteArray()
        } finally { c.disconnect() }
    }

    suspend fun setTags(id: String, tags: List<String>) =
        db.snapshots().setTags(id, tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().joinToString(","))

    suspend fun setFavourite(id: String, fav: Boolean) = db.snapshots().setFavourite(id, fav)

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        val s = db.snapshots().get(id) ?: return@withContext
        val assets = db.snapshots().assets(id)
        db.snapshots().deleteAssets(id)
        db.snapshots().delete(id)
        // Files are shared between saved copies with the same content: delete only unreferenced ones.
        assets.forEach { a -> if (db.snapshots().assetRefs(a.hash) == 0) File(a.path).delete() }
        val shared = db.snapshots().all().count { it.contentHash == s.contentHash }
        if (shared == 0) s.path?.let { if (db.snapshots().assetRefs(s.contentHash ?: "") == 0) File(it).delete() }
    }

    fun bytes(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    // ------------------------------------------------------------------ archive export / import

    /**
     * Writes a portable archive ZIP: archive.json (format "geckobrowser-archive" v1, see
     * docs/EXPORT_SCHEMA.md) plus every file the selected copies use, named by SHA-256.
     */
    suspend fun exportZip(out: OutputStream, ids: Collection<String>? = null): Int = withContext(Dispatchers.IO) {
        val list = db.snapshots().all().filter { ids == null || it.id in ids }
        val written = HashSet<String>()
        ZipOutputStream(out).use { zip ->
            val items = JSONArray()
            list.forEach { s ->
                val files = JSONArray()
                db.snapshots().assets(s.id).sortedBy { it.id }.forEach { a ->
                    val f = File(a.path)
                    if (!f.exists()) return@forEach
                    val name = "files/" + f.name
                    files.put(JSONObject().put("name", name).put("sha256", a.hash).put("main", a.path == s.path))
                    if (written.add(name)) { zip.putNextEntry(ZipEntry(name)); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry() }
                }
                items.put(JSONObject().put("id", s.id).put("url", s.url).put("title", s.title).put("kind", s.kind)
                    .put("createdAt", s.createdAt).put("tags", JSONArray(s.tags.split(',').filter { it.isNotBlank() }))
                    .put("favourite", s.favourite).put("language", s.language ?: JSONObject.NULL).put("protected", s.protected)
                    .put("text", db.snapshots().text(s.url) ?: JSONObject.NULL).put("files", files))
            }
            zip.putNextEntry(ZipEntry("archive.json"))
            zip.write(JSONObject().put("format", "geckobrowser-archive").put("version", 1).put("exportedAt", System.currentTimeMillis()).put("items", items).toString(1).toByteArray())
            zip.closeEntry()
        }
        list.size
    }

    /** Imports an archive ZIP made by [exportZip]. Files are checked against their SHA-256; copies already present are skipped. */
    suspend fun importZip(input: InputStream): Int = withContext(Dispatchers.IO) {
        val tmp = File(context.cacheDir, "archive-import").apply { deleteRecursively(); mkdirs() }
        var manifest: JSONObject? = null
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name
                if (name.contains("..") || e.isDirectory) continue
                if (name == "archive.json") manifest = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                else if (name.startsWith("files/")) File(tmp, name.removePrefix("files/")).outputStream().use { zip.copyTo(it) }
            }
        }
        val m = manifest ?: error("Not a Gecko Browser archive (archive.json missing).")
        require(m.optString("format") == "geckobrowser-archive") { "Not a Gecko Browser archive." }
        val items = m.getJSONArray("items")
        var n = 0
        for (i in 0 until items.length()) {
            val it = items.getJSONObject(i)
            val files = it.optJSONArray("files") ?: JSONArray()
            var mainPath: String? = null; var mainHash: String? = null
            val assets = ArrayList<SnapshotAssetEntity>()
            val id = UUID.randomUUID().toString()
            var ok = true
            for (j in 0 until files.length()) {
                val fo = files.getJSONObject(j)
                val src = File(tmp, fo.getString("name").removePrefix("files/"))
                if (!src.exists() || ImagePlan.sha256(src.readBytes()) != fo.optString("sha256")) { ok = false; break }
                val main = fo.optBoolean("main")
                val dest = File(if (main) dir else assetDir, src.name)
                if (!dest.exists()) src.copyTo(dest)
                if (main) { mainPath = dest.absolutePath; mainHash = fo.optString("sha256") }
                assets += SnapshotAssetEntity(snapshotId = id, hash = fo.optString("sha256"), path = dest.absolutePath, bytes = dest.length())
            }
            if (!ok || mainPath == null) continue
            if (db.snapshots().byHash(mainHash!!) != null) continue
            val tags = it.optJSONArray("tags")?.let { a -> (0 until a.length()).joinToString(",") { k -> a.optString(k) } } ?: ""
            db.snapshots().upsert(SnapshotEntity(id, it.optString("url"), it.optString("title"), it.optString("kind"), mainPath, File(mainPath).length(), mainHash,
                it.optLong("createdAt", System.currentTimeMillis()), it.optBoolean("protected"), tags, it.optBoolean("favourite"), it.optString("language").takeIf { l -> l.isNotBlank() && l != "null" }))
            assets.forEach { a -> db.snapshots().addAsset(a) }
            if (!it.isNull("text")) indexText(it.optString("url"), it.optString("title"), it.optString("text"))
            n++
        }
        tmp.deleteRecursively()
        n
    }
}
