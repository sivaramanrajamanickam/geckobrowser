package app.geckobrowser.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import app.geckobrowser.core.UrlTools
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.DownloadEntity
import app.geckobrowser.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Built-in download manager: queue, progress, pause/resume (HTTP Range), retry, duplicate and danger checks. */
class Downloads(
    private val context: Context,
    private val db: BrowserDb,
    private val runtime: GeckoRuntime,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val emit: (BrowserRequest) -> Unit,
) {
    private val jobs = ConcurrentHashMap<String, Job>()
    private val tabOf = ConcurrentHashMap<String, String>()
    var onExtensionFile: ((String) -> Unit)? = null

    fun isDownloading(tabId: String) = tabOf.values.contains(tabId)

    fun fromResponse(response: WebResponse, tabId: String?, private: Boolean) {
        val url = response.uri
        val type = response.headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value?.substringBefore(';')?.trim()
        if (type == "application/x-xpinstall" || url.substringBefore('?').endsWith(".xpi")) {
            response.body?.close()
            onExtensionFile?.invoke(url)
            return
        }
        val disposition = response.headers.entries.firstOrNull { it.key.equals("content-disposition", true) }?.value
        val name = sanitize(URLUtil.guessFileName(url, disposition, type))
        val length = response.headers.entries.firstOrNull { it.key.equals("content-length", true) }?.value?.toLongOrNull() ?: -1L
        val go = { begin(url, name, type, length, response.body, tabId, private, response.headers["Referer"]) }
        scope.launch {
            val existing = db.downloads().doneForUrl(url)
            if (existing != null) {
                emit(BrowserRequest.Toast("You already downloaded ${existing.fileName}", "Download again") { danger(name, go) })
            } else danger(name, go)
        }
    }

    private fun danger(name: String, go: () -> Unit) {
        if (settings.current.warnDangerousDownloads && UrlTools.isDangerousDownload(name)) emit(BrowserRequest.DangerousDownload(name, go))
        else go()
    }

    private fun sanitize(n: String) = n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").take(120).ifBlank { "download" }

    /** Start a download from a response stream we already have (no second request). */
    fun begin(url: String, name: String, mime: String?, length: Long, body: InputStream?, tabId: String?, private: Boolean, referrer: String?) {
        val id = UUID.randomUUID().toString()
        val m = mime ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        val start: (Uri?) -> Unit = { chosen ->
            scope.launch {
                if (lowSpace(length)) emit(BrowserRequest.Toast("Storage is almost full. This download may fail."))
                val dest = chosen ?: createDestination(name, m)
                if (dest == null) { emit(BrowserRequest.Toast("Couldn't create the file for $name")); body?.close(); return@launch }
                val e = DownloadEntity(id, url, name, m, dest.toString(), length, 0, "RUNNING", startedAt = System.currentTimeMillis(),
                    dangerous = UrlTools.isDangerousDownload(name), referrer = referrer, sourceTabId = tabId)
                // Private-tab downloads are kept as files but not listed in history after the private session.
                db.downloads().upsert(e)
                run(e, body, append = false)
            }
        }
        if (settings.current.askDownloadLocation) emit(BrowserRequest.SaveAs(name, m, start)) else start(null)
    }

    private fun lowSpace(len: Long) = Environment.getExternalStorageDirectory().usableSpace < maxOf(200L shl 20, len * 2)

    private suspend fun createDestination(name: String, mime: String): Uri? = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/GeckoBrowser")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "").apply { mkdirs() }
                var f = File(dir, name)
                var n = 1
                while (f.exists()) { f = File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.', "bin")); n++ }
                f.createNewFile()
                Uri.fromFile(f)
            }
        } catch (e: Exception) { Log.e("Downloads", "create failed", e); null }
    }

    private fun open(dest: Uri, append: Boolean): OutputStream? =
        if (dest.scheme == "file") java.io.FileOutputStream(File(dest.path!!), append)
        else context.contentResolver.openOutputStream(dest, if (append) "wa" else "wt")

    private fun run(e: DownloadEntity, body: InputStream?, append: Boolean) {
        e.sourceTabId?.let { tabOf[e.id] = it }
        jobs[e.id] = scope.launch(Dispatchers.IO) {
            var done = if (append) e.doneBytes else 0L
            var total = e.totalBytes
            try {
                val input = body ?: run {
                    // Resume / retry: ask for the remaining bytes only.
                    val b = WebRequest.Builder(e.url)
                    if (done > 0) b.addHeader("Range", "bytes=$done-")
                    e.referrer?.let { b.addHeader("Referer", it) }
                    val resp = GeckoWebExecutor(runtime).fetch(b.build()).await()
                    if (resp.statusCode == 200 && done > 0) done = 0 // server ignored Range: start over
                    else if (resp.statusCode !in 200..299) error("Server answered ${resp.statusCode}")
                    resp.headers.entries.firstOrNull { it.key.equals("content-length", true) }?.value?.toLongOrNull()?.let { total = done + it }
                    resp.body ?: error("Empty response")
                }
                val out = open(Uri.parse(e.destUri), append = done > 0) ?: error("Can't write file")
                input.use { inp ->
                    out.use { o ->
                        val buf = ByteArray(64 * 1024)
                        var last = 0L
                        while (isActive) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - last > 500) { last = now; db.downloads().progress(e.id, done, total, "RUNNING") }
                        }
                    }
                }
                if (!isActive) return@launch
                finishPending(e)
                db.downloads().upsert(e.copy(doneBytes = done, totalBytes = if (total > 0) total else done, status = "DONE", finishedAt = System.currentTimeMillis(), error = null))
                emit(BrowserRequest.Toast("Downloaded ${e.fileName}", "Open") { openFile(e.destUri) })
            } catch (ex: Exception) {
                if (isActive) {
                    db.downloads().upsert(e.copy(doneBytes = done, totalBytes = total, status = "FAILED", error = ex.message))
                    emit(BrowserRequest.Toast("Download failed: ${e.fileName}", "Retry") { retry(e.id) })
                } else db.downloads().progress(e.id, done, total, "PAUSED")
            } finally {
                jobs.remove(e.id); tabOf.remove(e.id)
            }
        }
    }

    private fun finishPending(e: DownloadEntity) {
        if (Build.VERSION.SDK_INT >= 29 && e.destUri?.startsWith("content://") == true) {
            runCatching { context.contentResolver.update(Uri.parse(e.destUri), ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) }
        }
    }

    fun pause(id: String) { jobs[id]?.cancel() }

    fun resume(id: String) = scope.launch {
        val e = db.downloads().get(id) ?: return@launch
        if (jobs.containsKey(id)) return@launch
        db.downloads().progress(id, e.doneBytes, e.totalBytes, "RUNNING")
        run(e.copy(status = "RUNNING"), null, append = e.doneBytes > 0)
    }

    fun retry(id: String) = resume(id)

    fun cancel(id: String) = scope.launch {
        jobs[id]?.cancel()
        val e = db.downloads().get(id) ?: return@launch
        if (e.status != "DONE") runCatching { e.destUri?.let { u -> if (u.startsWith("file:")) File(Uri.parse(u).path!!).delete() else context.contentResolver.delete(Uri.parse(u), null, null) } }
        db.downloads().upsert(e.copy(status = "CANCELLED"))
    }

    fun openFile(uri: String?) {
        if (uri == null) return
        val u = Uri.parse(uri).let { if (it.scheme == "file") androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", File(it.path!!)) else it }
        val mime = context.contentResolver.getType(u) ?: "*/*"
        val i = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(u, mime)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(i) }.onFailure { emit(BrowserRequest.Toast("No app can open this file")) }
    }
}
