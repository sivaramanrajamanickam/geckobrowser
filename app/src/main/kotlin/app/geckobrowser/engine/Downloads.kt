package app.geckobrowser.engine

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Built-in download manager. Downloads go through the engine (so cookies and logins of the page apply),
 * run inside a foreground service while active, wait for the right network (Wi-Fi only, or Wi-Fi and
 * mobile data), resume with HTTP Range when the server supports it, retry automatically, and are checked
 * (size and SHA-256) when finished.
 */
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
    private val userPaused = ConcurrentHashMap.newKeySet<String>()
    var onExtensionFile: ((String) -> Unit)? = null
    /** Live progress for the notification: id -> (name, done, total). */
    val active = MutableStateFlow<Map<String, Triple<String, Long, Long>>>(emptyMap())
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    init {
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { scope.launch { delay(1500); resumeWaiting() } }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { scope.launch { delay(1500); resumeWaiting(); pauseIfWrongNetwork() } }
            })
        }
    }

    fun isDownloading(tabId: String) = tabOf.values.contains(tabId)

    // ------------------------------------------------------------------ network rules

    private fun online(): Boolean = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    private fun onUnmetered(): Boolean = cm.getNetworkCapabilities(cm.activeNetwork)?.let {
        it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) || it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    } == true

    /** Null when a download may run now, otherwise what it waits for ("network" or "wifi"). */
    private fun blockedBy(): String? = when {
        !online() -> "network"
        settings.current.downloadNetwork == "wifi" && !onUnmetered() -> "wifi"
        else -> null
    }

    private suspend fun resumeWaiting() {
        if (blockedBy() != null) return
        db.downloads().all().filter { it.status == "QUEUED" && it.waitingFor != null }.forEach { e ->
            db.downloads().upsert(e.copy(waitingFor = null))
            resume(e.id)
        }
    }

    /** Switched from Wi-Fi to mobile data with "Wi-Fi only" on: pause and wait. */
    private suspend fun pauseIfWrongNetwork() {
        if (blockedBy() != "wifi") return
        jobs.keys.toList().forEach { id ->
            jobs[id]?.cancel()
            db.downloads().get(id)?.let { db.downloads().upsert(it.copy(status = "QUEUED", waitingFor = "wifi")) }
        }
    }

    // ------------------------------------------------------------------ starting

    fun fromResponse(response: WebResponse, tabId: String?, private: Boolean) {
        val url = response.uri
        val type = header(response, "content-type")?.substringBefore(';')?.trim()
        if (type == "application/x-xpinstall" || url.substringBefore('?').endsWith(".xpi")) {
            response.body?.close()
            onExtensionFile?.invoke(url)
            return
        }
        val name = sanitize(URLUtil.guessFileName(url, header(response, "content-disposition"), type))
        val length = header(response, "content-length")?.toLongOrNull() ?: -1L
        val ranges = if (header(response, "accept-ranges")?.contains("bytes", true) == true) 1 else -1
        val go = { begin(url, name, type, length, response.body, tabId, private, response.headers["Referer"], ranges) }
        scope.launch {
            val existing = db.downloads().doneForUrl(url)
            if (existing != null) {
                emit(BrowserRequest.Toast("You already downloaded ${existing.fileName}", "Download again") { danger(name, go) })
            } else danger(name, go)
        }
    }

    private fun header(r: WebResponse, name: String) = r.headers.entries.firstOrNull { it.key.equals(name, true) }?.value

    private fun danger(name: String, go: () -> Unit) {
        if (settings.current.warnDangerousDownloads && UrlTools.isDangerousDownload(name)) emit(BrowserRequest.DangerousDownload(name, go))
        else go()
    }

    private fun sanitize(n: String) = n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").take(120).ifBlank { "download" }

    /** Start a download. [body] is the response stream the engine already opened (no second request), if any. */
    fun begin(url: String, name: String, mime: String?, length: Long, body: InputStream?, tabId: String?, private: Boolean, referrer: String?, rangeSupport: Int = -1) {
        val id = UUID.randomUUID().toString()
        val m = mime ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        val start: (Uri?) -> Unit = { chosen ->
            scope.launch {
                if (lowSpace(length)) emit(BrowserRequest.Toast("Storage is almost full. This download may fail."))
                val dest = chosen ?: createDestination(name, m)
                if (dest == null) { emit(BrowserRequest.Toast("Couldn't create the file for $name")); body?.close(); return@launch }
                val wait = blockedBy()
                val e = DownloadEntity(id, url, name, m, dest.toString(), length, 0, if (wait == null) "RUNNING" else "QUEUED", startedAt = System.currentTimeMillis(),
                    dangerous = UrlTools.isDangerousDownload(name), referrer = referrer, sourceTabId = tabId, rangeSupport = rangeSupport, waitingFor = wait)
                db.downloads().upsert(e)
                if (wait != null) {
                    body?.close()
                    emit(BrowserRequest.Toast(if (wait == "wifi") "$name will download when you're on Wi-Fi" else "$name will download when you're back online"))
                } else run(e, body, append = false)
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

    private fun openRead(dest: Uri): InputStream? =
        if (dest.scheme == "file") File(dest.path!!).inputStream() else context.contentResolver.openInputStream(dest)

    // ------------------------------------------------------------------ running

    private fun run(e0: DownloadEntity, body: InputStream?, append: Boolean) {
        e0.sourceTabId?.let { tabOf[e0.id] = it }
        userPaused.remove(e0.id)
        DownloadService.start(context)
        jobs[e0.id] = scope.launch(Dispatchers.IO) {
            var e = e0
            var done = if (append) e.doneBytes else 0L
            var total = e.totalBytes
            var restartedNote: String? = null
            try {
                val input = body ?: run {
                    // Resume / retry: ask for the remaining bytes only.
                    val b = WebRequest.Builder(e.url)
                    if (done > 0) b.addHeader("Range", "bytes=$done-")
                    e.referrer?.let { b.addHeader("Referer", it) }
                    val resp = GeckoWebExecutor(runtime).fetch(b.build()).await()
                    when {
                        resp.statusCode == 206 -> e = e.copy(rangeSupport = 1)
                        resp.statusCode == 200 && done > 0 -> {
                            // The server ignored Range: it can't resume, so the file starts again.
                            e = e.copy(rangeSupport = 0); done = 0
                            restartedNote = "${e.fileName}: this server can't continue partial downloads, so it started again from the beginning."
                        }
                        resp.statusCode == 416 && total > 0 && done >= total -> { resp.body?.close(); return@run null }
                        resp.statusCode !in 200..299 -> error("Server answered ${resp.statusCode}")
                    }
                    if (e.rangeSupport == -1 && header(resp, "accept-ranges")?.contains("bytes", true) == true) e = e.copy(rangeSupport = 1)
                    header(resp, "content-length")?.toLongOrNull()?.let { total = done + it }
                    resp.body ?: error("Empty response")
                }
                restartedNote?.let { emit(BrowserRequest.Toast(it)) }
                if (input != null) {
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
                                if (now - last > 500) {
                                    last = now
                                    db.downloads().progress(e.id, done, total, "RUNNING")
                                    active.value = active.value + (e.id to Triple(e.fileName, done, total))
                                }
                            }
                        }
                    }
                }
                if (!isActive) return@launch
                // Verify: the size must match what the server announced; record a SHA-256 of the file.
                if (total > 0 && done != total) throw IOException("The file is incomplete (${done} of ${total} bytes). Try again.")
                val hash = runCatching { sha256(Uri.parse(e.destUri)) }.getOrNull()
                finishPending(e)
                db.downloads().upsert(e.copy(doneBytes = done, totalBytes = if (total > 0) total else done, status = "DONE", finishedAt = System.currentTimeMillis(),
                    error = null, sha256 = hash, waitingFor = null))
                emit(BrowserRequest.Toast("Downloaded ${e.fileName}", "Open") { openFile(e.destUri) })
            } catch (ex: Exception) {
                if (isActive) handleFailure(e, done, total, ex)
                else if (e.id in userPaused) db.downloads().upsert(e.copy(doneBytes = done, totalBytes = total, status = "PAUSED"))
                else db.downloads().upsert(e.copy(doneBytes = done, totalBytes = total)) // paused for the network; status set by the caller
            } finally {
                jobs.remove(e.id); tabOf.remove(e.id)
                active.value = active.value - e.id
                if (jobs.isEmpty()) DownloadService.stop(context)
            }
        }
    }

    private suspend fun handleFailure(e: DownloadEntity, done: Long, total: Long, ex: Exception) {
        val wait = blockedBy()
        if (wait != null) {
            db.downloads().upsert(e.copy(doneBytes = done, totalBytes = total, status = "QUEUED", waitingFor = wait, error = null))
            emit(BrowserRequest.Toast(if (wait == "wifi") "${e.fileName} paused until you're on Wi-Fi" else "${e.fileName} paused: no connection. It continues when you're back online."))
            return
        }
        val retries = e.retries + 1
        if (settings.current.autoRetryDownloads && ex is IOException && retries <= 5) {
            db.downloads().upsert(e.copy(doneBytes = done, totalBytes = total, status = "QUEUED", retries = retries, error = "Retrying (${retries}/5)…"))
            scope.launch { delay(5_000L shl (retries - 1)); resume(e.id) }
            return
        }
        db.downloads().upsert(e.copy(doneBytes = done, totalBytes = total, status = "FAILED", error = ex.message, retries = retries))
        emit(BrowserRequest.Toast("Download failed: ${e.fileName}", "Retry") { retry(e.id) })
    }

    private fun sha256(uri: Uri): String? {
        val md = MessageDigest.getInstance("SHA-256")
        openRead(uri)?.use { inp ->
            val buf = ByteArray(128 * 1024)
            while (true) { val n = inp.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        } ?: return null
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun finishPending(e: DownloadEntity) {
        if (Build.VERSION.SDK_INT >= 29 && e.destUri?.startsWith("content://") == true) {
            runCatching { context.contentResolver.update(Uri.parse(e.destUri), ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) }
        }
    }

    /** Explains what pausing will do for this download. */
    fun pauseNote(e: DownloadEntity): String? = when (e.rangeSupport) {
        0 -> "This server can't continue partial downloads. Pausing means starting again from the beginning."
        -1 -> "The server didn't say whether it can continue a paused download."
        else -> null
    }

    fun pause(id: String) { userPaused.add(id); jobs[id]?.cancel() }

    fun pauseAll() { jobs.keys.toList().forEach { pause(it) } }

    fun resume(id: String) = scope.launch {
        val e = db.downloads().get(id) ?: return@launch
        if (jobs.containsKey(id) || e.status == "DONE" || e.status == "CANCELLED") return@launch
        val wait = blockedBy()
        if (wait != null) {
            db.downloads().upsert(e.copy(status = "QUEUED", waitingFor = wait))
            emit(BrowserRequest.Toast(if (wait == "wifi") "Waiting for Wi-Fi (you can allow mobile data in Settings › Downloads)" else "Waiting for a connection"))
            return@launch
        }
        db.downloads().upsert(e.copy(status = "RUNNING", waitingFor = null))
        run(e.copy(status = "RUNNING", waitingFor = null), null, append = e.doneBytes > 0 && e.rangeSupport != 0)
    }

    fun retry(id: String) = scope.launch {
        db.downloads().get(id)?.let { db.downloads().upsert(it.copy(retries = 0, error = null)) }
        resume(id)
    }

    /** Ignore the Wi-Fi-only rule for this one download. */
    fun startNowOnMobileData(id: String) = scope.launch {
        val e = db.downloads().get(id) ?: return@launch
        if (!online()) { emit(BrowserRequest.Toast("No connection right now")); return@launch }
        db.downloads().upsert(e.copy(status = "RUNNING", waitingFor = null))
        run(e.copy(status = "RUNNING", waitingFor = null), null, append = e.doneBytes > 0 && e.rangeSupport != 0)
    }

    fun cancel(id: String) = scope.launch {
        userPaused.add(id)
        jobs[id]?.cancel()
        val e = db.downloads().get(id) ?: return@launch
        if (e.status != "DONE") runCatching { e.destUri?.let { u -> if (u.startsWith("file:")) File(Uri.parse(u).path!!).delete() else context.contentResolver.delete(Uri.parse(u), null, null) } }
        db.downloads().upsert(e.copy(status = "CANCELLED", waitingFor = null))
    }

    /** Re-check a finished file against the SHA-256 recorded when it completed. */
    suspend fun verify(id: String): String = withContext(Dispatchers.IO) {
        val e = db.downloads().get(id) ?: return@withContext "Not found"
        val now = runCatching { sha256(Uri.parse(e.destUri)) }.getOrNull() ?: return@withContext "The file is missing or can't be read."
        when {
            e.sha256 == null -> "SHA-256: $now"
            e.sha256 == now -> "File is intact (SHA-256 matches)."
            else -> "The file changed since it was downloaded (SHA-256 differs)."
        }
    }

    fun openFile(uri: String?) {
        if (uri == null) return
        val u = Uri.parse(uri).let { if (it.scheme == "file") androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", File(it.path!!)) else it }
        val mime = context.contentResolver.getType(u) ?: "*/*"
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(u, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(i) }.onFailure { emit(BrowserRequest.Toast("No app can open this file")) }
    }
}
