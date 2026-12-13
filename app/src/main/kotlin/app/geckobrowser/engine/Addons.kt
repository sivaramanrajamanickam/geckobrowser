package app.geckobrowser.engine

import android.util.Log
import app.geckobrowser.core.ImagePlan
import app.geckobrowser.core.Market
import app.geckobrowser.core.MarketCatalog
import app.geckobrowser.core.MarketItem
import app.geckobrowser.core.UserScriptMeta
import app.geckobrowser.core.UserScripts
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.ExtensionEntity
import app.geckobrowser.data.ExtensionPermissionEntity
import app.geckobrowser.data.MarketSourceEntity
import app.geckobrowser.data.UserScriptEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Extensions (real WebExtensions via the engine), userscripts and the personal add-on market. */
class Addons(
    private val runtime: GeckoRuntime,
    private val db: BrowserDb,
    private val scope: CoroutineScope,
    private val emit: (BrowserRequest) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val extensions = MutableStateFlow<List<WebExtension>>(emptyList())
    val catalogs = MutableStateFlow<Map<String, MarketCatalog>>(emptyMap())
    val marketStatus = MutableStateFlow("")
    /** Toolbar buttons (browser actions) of installed extensions, by extension id. */
    val actions = MutableStateFlow<Map<String, WebExtension.Action>>(emptyMap())
    /** Called when an extension opens a popup or a tab; the UI shows it. */
    var openTab: ((String) -> Unit)? = null
    lateinit var tabs: TabManager

    fun init() {
        val c = runtime.webExtensionController
        c.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(extension: WebExtension, permissions: Array<String>, origins: Array<String>, dataCollection: Array<String>): GeckoResult<WebExtension.PermissionPromptResponse>? {
                val r = GeckoResult<WebExtension.PermissionPromptResponse>()
                emit(BrowserRequest.ExtensionInstall(extension, permissions, origins, r))
                return r
            }
            override fun onUpdatePrompt(extension: WebExtension, newPermissions: Array<String>, newOrigins: Array<String>, newDataCollection: Array<String>): GeckoResult<AllowOrDeny>? {
                val r = GeckoResult<WebExtension.PermissionPromptResponse>()
                emit(BrowserRequest.ExtensionInstall(extension, newPermissions, newOrigins, r))
                return r.map { if (it?.isPermissionsGranted == true) AllowOrDeny.ALLOW else AllowOrDeny.DENY }
            }
            override fun onOptionalPrompt(extension: WebExtension, permissions: Array<String>, origins: Array<String>, dataCollection: Array<String>): GeckoResult<AllowOrDeny>? {
                val r = GeckoResult<WebExtension.PermissionPromptResponse>()
                emit(BrowserRequest.ExtensionInstall(extension, permissions, origins, r))
                return r.map { if (it?.isPermissionsGranted == true) AllowOrDeny.ALLOW else AllowOrDeny.DENY }
            }
        }
        refresh()
    }

    fun refresh() {
        runtime.webExtensionController.list().accept({ list ->
            val user = list.orEmpty().filter { !it.isBuiltIn }
            user.forEach { wire(it) }
            extensions.value = user
        }, { Log.w("Addons", "list failed", it) })
    }

    /** Hook up browser-action popups and tabs.create() for an installed extension. */
    private fun wire(ext: WebExtension) {
        ext.setActionDelegate(object : WebExtension.ActionDelegate {
            override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
                actions.value = actions.value + (extension.id to action)
            }
            override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? {
                val s = GeckoSession()
                emit(BrowserRequest.ExtensionPopup(extension, s))
                return GeckoResult.fromValue(s)
            }
            override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action) = onOpenPopup(extension, action)
        })
        ext.tabDelegate = object : WebExtension.TabDelegate {
            override fun onNewTab(source: WebExtension, details: WebExtension.CreateTabDetails): GeckoResult<GeckoSession>? {
                val s = GeckoSession()
                tabs.newTab(details.url ?: HOME_URL, background = details.active == false, session = s)
                return GeckoResult.fromValue(s)
            }
            override fun onOpenOptionsPage(source: WebExtension) {
                source.metaData.optionsPageUrl?.let { url -> openTab?.invoke(url) }
            }
        }
    }

    /**
     * Downloads the package first and checks what it asks for, so the person sees what will and won't
     * work before anything is installed. Chrome .crx packages are explained, never "converted".
     */
    fun checkThenInstall(url: String, marketId: String? = null) {
        marketStatus.value = "Checking…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { inspect(url) } }
            r.onSuccess { (name, report) ->
                marketStatus.value = ""
                val canInstall = report.verdict != app.geckobrowser.core.ExtensionCompat.Level.UNSUPPORTED
                emit(BrowserRequest.ExtensionCheck(name, report, if (canInstall) ({ install(url, marketId) }) else null))
            }.onFailure { e ->
                marketStatus.value = e.message ?: "Couldn't read the extension"
                emit(BrowserRequest.Toast(e.message ?: "Couldn't read the extension"))
            }
        }
    }

    private fun inspect(url: String): Pair<String, app.geckobrowser.core.ExtensionCompat.Report> {
        val bytes = if (url.startsWith("file://")) java.io.File(url.removePrefix("file://")).readBytes() else fetchBytes(url, 60L * 1024 * 1024)
        if (app.geckobrowser.core.ExtensionCompat.isChromePackage(url, bytes.copyOf(minOf(4, bytes.size))))
            error("This is a Chrome extension (.crx). Chrome extensions can't run in this browser. Look for the Firefox version of the same add-on on addons.mozilla.org.")
        var manifest: JSONObject? = null
        var signed = false
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                when {
                    e.name == "manifest.json" -> manifest = JSONObject(String(zip.readBytes()).replace(Regex("^\\s*//.*$", RegexOption.MULTILINE), ""))
                    e.name.equals("META-INF/mozilla.rsa", true) || e.name.equals("META-INF/cose.sig", true) -> signed = true
                }
            }
        }
        val m = manifest ?: error("This file isn't a browser extension (no manifest.json).")
        val perms = ArrayList<String>()
        listOf("permissions", "optional_permissions").forEach { k -> m.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) perms += a.optString(i) } }
        val keys = m.keys().asSequence().toList()
        val name = m.optString("name").let { if (it.startsWith("__MSG_")) url.substringAfterLast('/').substringBefore('?') else it }
        return name to app.geckobrowser.core.ExtensionCompat.check(perms, m.optInt("manifest_version", 2), keys, signed)
    }

    /** Emergency switch: turns every add-on off at once (remembered, so they can all be turned back on). */
    fun disableAll(onDone: (Int) -> Unit) {
        val list = extensions.value.filter { it.metaData.enabled }
        prefsStore.edit().putStringSet("emergencyDisabled", list.map { it.id }.toSet()).apply()
        var left = list.size
        if (left == 0) { onDone(0); return }
        list.forEach { e ->
            runtime.webExtensionController.disable(e, WebExtensionController.EnableSource.USER).accept({ if (--left == 0) { refresh(); onDone(list.size) } }, { if (--left == 0) { refresh(); onDone(list.size) } })
        }
    }

    fun emergencyDisabled(): Set<String> = prefsStore.getStringSet("emergencyDisabled", emptySet()).orEmpty()

    fun restoreAfterEmergency() {
        val ids = emergencyDisabled()
        extensions.value.filter { it.id in ids }.forEach { setEnabled(it, true) }
        prefsStore.edit().remove("emergencyDisabled").apply()
    }

    lateinit var prefsStore: android.content.SharedPreferences

    /** Install a signed .xpi from a URL (addons.mozilla.org, your market, any HTTPS host). */
    fun install(url: String, marketId: String? = null) {
        marketStatus.value = "Installing…"
        runtime.webExtensionController.install(url, WebExtensionController.INSTALLATION_METHOD_MANAGER).accept({ ext ->
            if (ext == null) return@accept
            wire(ext)
            scope.launch {
                db.addons().upsertExtension(ExtensionEntity(ext.id, ext.metaData.name ?: ext.id, ext.metaData.version, url, marketId, System.currentTimeMillis(), compatibility(ext)))
                db.addons().deletePermissions(ext.id)
                ext.metaData.requiredPermissions.forEach { db.addons().addPermission(ExtensionPermissionEntity(extensionId = ext.id, permission = it, granted = true)) }
                ext.metaData.requiredOrigins.forEach { db.addons().addPermission(ExtensionPermissionEntity(extensionId = ext.id, permission = it, granted = true)) }
            }
            marketStatus.value = "Installed ${ext.metaData.name}"
            emit(BrowserRequest.Toast("Installed ${ext.metaData.name}"))
            refresh()
        }, { e ->
            val msg = (e as? WebExtension.InstallException)?.let { installError(it.code) } ?: (e?.message ?: "Install failed")
            marketStatus.value = msg
            emit(BrowserRequest.Toast(msg))
        })
    }

    private fun installError(code: Int) = when (code) {
        WebExtension.InstallException.ErrorCodes.ERROR_SIGNEDSTATE_REQUIRED -> "This extension isn't signed by Mozilla. See the add-on builder's guide for how to sign it for free."
        WebExtension.InstallException.ErrorCodes.ERROR_CORRUPT_FILE -> "The extension file is damaged."
        WebExtension.InstallException.ErrorCodes.ERROR_NETWORK_FAILURE -> "Couldn't download the extension."
        WebExtension.InstallException.ErrorCodes.ERROR_INCOMPATIBLE -> "This extension isn't compatible with this browser version."
        WebExtension.InstallException.ErrorCodes.ERROR_USER_CANCELED -> "Installation cancelled."
        WebExtension.InstallException.ErrorCodes.ERROR_BLOCKLISTED -> "This extension is blocked for safety."
        else -> "Install failed (code $code)"
    }

    /** Honest compatibility note shown next to each extension. */
    fun compatibility(ext: WebExtension): String {
        val p = ext.metaData.requiredPermissions.toSet()
        val notes = mutableListOf<String>()
        if ("nativeMessaging" in p) notes += "native messaging (desktop apps) is not available on Android"
        if ("devtools" in p || ext.metaData.optionsPageUrl == null && p.contains("devtools")) notes += "desktop DevTools panels are not available"
        if ("bookmarks" in p) notes += "bookmarks API: not available in the engine on Android"
        if ("history" in p) notes += "history API: limited on Android"
        if ("sidebarAction" in p) notes += "sidebars are not supported"
        if ("downloads" in p) notes += "downloads API: partial"
        return if (notes.isEmpty()) "Should work" else "Partly supported: " + notes.joinToString("; ")
    }

    fun setEnabled(ext: WebExtension, on: Boolean) {
        val c = runtime.webExtensionController
        (if (on) c.enable(ext, WebExtensionController.EnableSource.USER) else c.disable(ext, WebExtensionController.EnableSource.USER))
            .accept({ refresh() }, { emit(BrowserRequest.Toast("Couldn't change ${ext.metaData.name}")) })
    }

    fun setPrivateAllowed(ext: WebExtension, on: Boolean) {
        runtime.webExtensionController.setAllowedInPrivateBrowsing(ext, on).accept({ refresh() }, {})
    }

    fun uninstall(ext: WebExtension) {
        runtime.webExtensionController.uninstall(ext).accept({
            scope.launch { db.addons().deleteExtension(ext.id); db.addons().deletePermissions(ext.id) }
            refresh()
        }, { emit(BrowserRequest.Toast("Couldn't remove ${ext.metaData.name}")) })
    }

    fun update(ext: WebExtension) {
        runtime.webExtensionController.update(ext).accept({ updated ->
            emit(BrowserRequest.Toast(if (updated == null) "${ext.metaData.name} is up to date" else "Updated ${ext.metaData.name}"))
            refresh()
        }, { emit(BrowserRequest.Toast("Update failed for ${ext.metaData.name}")) })
    }

    fun clickAction(ext: WebExtension) {
        val action = actions.value[ext.id]
        if (action == null) emit(BrowserRequest.Toast("${ext.metaData.name} has no toolbar button")) else action.click()
    }

    // ---------------------------------------------------------------- userscripts

    /** Thrown when a script wants to download extra code (@require) or files (@resource): the person must agree first. */
    class NeedsConfirmation(val name: String, val urls: List<String>) : Exception("This script downloads extra files")

    /** Files a script would download at install time (@require libraries and @resource files). */
    fun remoteFiles(meta: UserScriptMeta): List<String> = meta.requires + meta.resources.values

    suspend fun installScript(source: String, from: String?, marketId: String? = null, confirmedRemote: Boolean = false): UserScriptEntity = withContext(Dispatchers.Default) {
        val meta = UserScripts.parse(source)
        val existing = db.addons().allScripts().firstOrNull { (marketId != null && it.marketId == marketId) || (it.name == meta.name && runCatching { json.decodeFromString(UserScriptMeta.serializer(), it.metaJson).namespace }.getOrNull() == meta.namespace) }
        val remote = remoteFiles(meta)
        if (remote.isNotEmpty() && !confirmedRemote) {
            // Updates that keep exactly the same extra files the person already accepted don't ask again.
            val before = existing?.let { e -> runCatching { json.decodeFromString(UserScriptMeta.serializer(), e.metaJson) }.getOrNull()?.let { remoteFiles(it) } }
            if (before == null || !before.containsAll(remote)) throw NeedsConfirmation(meta.name, remote)
        }
        val (requiresJson, resourcesJson) = withContext(Dispatchers.IO) { cacheRemote(meta) }
        val history = existing?.let {
            val list = runCatching { json.decodeFromString(ListSerializer(MapSerializer(String.serializer(), String.serializer())), it.history) }.getOrDefault(emptyList())
            json.encodeToString(ListSerializer(MapSerializer(String.serializer(), String.serializer())), (list + mapOf("version" to it.version, "source" to it.source)).takeLast(5))
        } ?: "[]"
        val e = UserScriptEntity(
            id = existing?.id ?: UUID.randomUUID().toString(), name = meta.name, version = meta.version,
            metaJson = json.encodeToString(UserScriptMeta.serializer(), meta), source = source, enabled = existing?.enabled ?: true,
            installedFrom = from ?: meta.downloadUrl, marketId = marketId ?: existing?.marketId, updatedAt = System.currentTimeMillis(), history = history,
            requiresJson = requiresJson, resourcesJson = resourcesJson, blockedDomains = existing?.blockedDomains ?: "",
        )
        db.addons().upsertScript(e)
        e
    }

    private val scriptFiles by lazy { java.io.File(filesDir, "userscripts").apply { mkdirs() } }
    var filesDir: java.io.File = java.io.File("/")

    /** Downloads @require and @resource files over HTTPS, checks optional #sha256= hashes and caches them by hash. */
    private fun cacheRemote(meta: UserScriptMeta): Pair<String, String> {
        fun get(url: String): Pair<java.io.File, String> {
            val (clean, expected) = UserScripts.integrity(url)
            require(clean.startsWith("https://")) { "Only https:// files can be downloaded by scripts: $clean" }
            val bytes = fetchBytes(clean, 5L * 1024 * 1024)
            val hash = ImagePlan.sha256(bytes)
            if (expected != null) require(hash == expected) { "The file $clean doesn't match its #sha256 hash, so it wasn't used." }
            val f = java.io.File(scriptFiles, hash)
            if (!f.exists()) f.writeBytes(bytes)
            return f to hash
        }
        val req = JSONArray()
        meta.requires.forEach { u -> val (f, h) = get(u); req.put(JSONObject().put("url", u).put("path", f.absolutePath).put("sha256", h)) }
        val res = JSONObject()
        meta.resources.forEach { (name, u) ->
            val (f, h) = get(u)
            res.put(name, JSONObject().put("url", u).put("path", f.absolutePath).put("sha256", h).put("mime", guessMime(u)))
        }
        return req.toString() to res.toString()
    }

    private fun guessMime(u: String): String {
        val path = u.substringBefore('#').substringBefore('?').lowercase()
        return when {
            path.endsWith(".css") -> "text/css"; path.endsWith(".js") -> "text/javascript"; path.endsWith(".json") -> "application/json"
            path.endsWith(".png") -> "image/png"; path.endsWith(".gif") -> "image/gif"; path.endsWith(".svg") -> "image/svg+xml"
            path.endsWith(".webp") -> "image/webp"; path.endsWith(".jpg") || path.endsWith(".jpeg") -> "image/jpeg"
            path.endsWith(".woff2") -> "font/woff2"; path.endsWith(".woff") -> "font/woff"; path.endsWith(".html") -> "text/html"
            path.endsWith(".txt") -> "text/plain"; else -> "application/octet-stream"
        }
    }

    /** Every enabled script as the bundle the Shield background registers with the engine. */
    suspend fun scriptBundles(inPrivate: Boolean): JSONArray = withContext(Dispatchers.IO) {
        val out = JSONArray()
        db.addons().enabledScripts().forEach { s ->
            val meta = runCatching { json.decodeFromString(UserScriptMeta.serializer(), s.metaJson) }.getOrNull() ?: return@forEach
            val requires = JSONArray()
            runCatching { JSONArray(s.requiresJson) }.getOrDefault(JSONArray()).let { a ->
                for (i in 0 until a.length()) { val f = java.io.File(a.getJSONObject(i).optString("path")); if (f.exists()) requires.put(f.readText()) }
            }
            val resources = JSONObject()
            runCatching { JSONObject(s.resourcesJson) }.getOrDefault(JSONObject()).let { o ->
                o.keys().forEach { name ->
                    val r = o.getJSONObject(name); val f = java.io.File(r.optString("path"))
                    if (!f.exists() || f.length() > 3L * 1024 * 1024) return@forEach
                    val mime = r.optString("mime"); val bytes = f.readBytes()
                    val entry = JSONObject().put("dataUrl", "data:$mime;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
                    if (mime.startsWith("text/") || mime.contains("json") || mime.contains("svg") || mime.contains("javascript")) entry.put("text", String(bytes))
                    resources.put(name, entry)
                }
            }
            val m = JSONObject().put("name", meta.name).put("version", meta.version).put("namespace", meta.namespace).put("description", meta.description)
                .put("author", meta.author).put("runAt", meta.runAt).put("noFrames", meta.noFrames).put("world", meta.world)
                .put("matches", JSONArray(meta.matches)).put("includes", JSONArray(meta.includes)).put("excludes", JSONArray(meta.excludes))
                .put("excludeMatches", JSONArray(meta.excludeMatches)).put("connect", JSONArray(meta.connect)).put("grants", JSONArray(meta.grants))
                .put("resources", JSONObject(meta.resources)).put("requires", JSONArray(meta.requires))
            out.put(JSONObject().put("id", s.id).put("code", s.source).put("meta", m).put("requires", requires).put("resources", resources)
                .put("blocked", JSONArray(s.blockedDomains.split(',').map { it.trim() }.filter { it.isNotEmpty() })).put("inPrivate", inPrivate))
        }
        out
    }

    /** Turn a script off (or back on) for one site only. */
    suspend fun setScriptBlockedOn(id: String, domain: String, blocked: Boolean) {
        val s = db.addons().script(id) ?: return
        val set = s.blockedDomains.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
        if (blocked) set += domain.removePrefix("www.") else set -= domain.removePrefix("www.")
        db.addons().upsertScript(s.copy(blockedDomains = set.sorted().joinToString(",")))
    }

    /** Export every userscript (code, on/off, per-site blocks) as JSON, format "geckobrowser-userscripts" v1. */
    suspend fun exportScripts(): String {
        val arr = JSONArray()
        db.addons().allScripts().forEach { s ->
            arr.put(JSONObject().put("name", s.name).put("version", s.version).put("enabled", s.enabled).put("installedFrom", s.installedFrom ?: JSONObject.NULL)
                .put("blockedDomains", JSONArray(s.blockedDomains.split(',').filter { it.isNotBlank() })).put("source", s.source))
        }
        return JSONObject().put("format", "geckobrowser-userscripts").put("version", 1).put("exportedAt", System.currentTimeMillis()).put("scripts", arr).toString(1)
    }

    /**
     * Import scripts exported by [exportScripts], or one plain .user.js file. Scripts that download
     * extra files are only imported when [confirmedRemote] is true (the UI asks first).
     */
    suspend fun importScripts(text: String, confirmedRemote: Boolean): Int {
        if (text.contains("==UserScript==") && !text.trimStart().startsWith("{")) { installScript(text, null, confirmedRemote = confirmedRemote); return 1 }
        val o = JSONObject(text)
        require(o.optString("format") == "geckobrowser-userscripts") { "Not a userscript export file." }
        val a = o.getJSONArray("scripts")
        var n = 0
        for (i in 0 until a.length()) {
            val it = a.getJSONObject(i)
            val e = installScript(it.getString("source"), it.optString("installedFrom").takeIf { u -> u.startsWith("https://") }, confirmedRemote = confirmedRemote)
            val blocked = it.optJSONArray("blockedDomains")?.let { b -> (0 until b.length()).joinToString(",") { k -> b.optString(k) } } ?: ""
            db.addons().upsertScript(e.copy(enabled = it.optBoolean("enabled", true), blockedDomains = blocked))
            n++
        }
        return n
    }

    suspend fun rollbackScript(id: String): Boolean {
        val s = db.addons().script(id) ?: return false
        val list = runCatching { json.decodeFromString(ListSerializer(MapSerializer(String.serializer(), String.serializer())), s.history) }.getOrDefault(emptyList())
        val prev = list.lastOrNull() ?: return false
        val meta = UserScripts.parse(prev["source"] ?: return false)
        db.addons().upsertScript(s.copy(source = prev["source"]!!, version = meta.version, metaJson = json.encodeToString(UserScriptMeta.serializer(), meta),
            history = json.encodeToString(ListSerializer(MapSerializer(String.serializer(), String.serializer())), list.dropLast(1)), updatedAt = System.currentTimeMillis()))
        return true
    }

    /** Check @updateURL / @downloadURL (or the market) for newer versions. */
    suspend fun updateScripts(): Int = withContext(Dispatchers.IO) {
        var n = 0
        db.addons().allScripts().forEach { s ->
            val meta = runCatching { json.decodeFromString(UserScriptMeta.serializer(), s.metaJson) }.getOrNull() ?: return@forEach
            val url = meta.downloadUrl ?: meta.updateUrl ?: s.installedFrom?.takeIf { it.startsWith("https://") } ?: return@forEach
            runCatching {
                val src = fetchText(url)
                val m = UserScripts.parse(src)
                if (UserScripts.compareVersions(m.version, s.version) > 0) {
                    try { installScript(src, url, s.marketId); n++ }
                    catch (_: NeedsConfirmation) { emit(BrowserRequest.Toast("${s.name} has an update that downloads new files. Update it from Userscripts to review them.")) }
                }
            }
        }
        n
    }

    // ---------------------------------------------------------------- market

    suspend fun addSource(input: String): String {
        val url = Market.catalogUrlFrom(input)
        val cat = fetchCatalog(url)
        db.addons().upsertSource(MarketSourceEntity(url, cat.name, System.currentTimeMillis(), System.currentTimeMillis()))
        return cat.name
    }

    suspend fun refreshMarket() {
        val result = HashMap<String, MarketCatalog>()
        db.addons().sources().forEach { s ->
            try {
                result[s.url] = fetchCatalog(s.url)
                db.addons().upsertSource(s.copy(name = result[s.url]!!.name, lastFetched = System.currentTimeMillis(), lastError = null))
            } catch (e: Exception) {
                db.addons().upsertSource(s.copy(lastError = e.message))
            }
        }
        catalogs.value = result
    }

    private suspend fun fetchCatalog(url: String): MarketCatalog = withContext(Dispatchers.IO) { Market.parse(fetchText(url)) }

    suspend fun installFromMarket(catalogUrl: String, item: MarketItem, confirmedRemote: Boolean = false) {
        val url = Market.resolve(catalogUrl, item.url)
        when (item.type) {
            "userscript" -> {
                val src = withContext(Dispatchers.IO) { fetchText(url) }
                item.sha256?.let { expected ->
                    val got = ImagePlan.sha256(src.toByteArray())
                    require(got == expected) { "Checksum mismatch: the file changed since the catalog was written." }
                }
                installScript(src, url, item.id, confirmedRemote = confirmedRemote)
                emit(BrowserRequest.Toast("Installed ${item.name}"))
            }
            "extension" -> withContext(Dispatchers.Main) { checkThenInstall(url, item.id) }
        }
    }

    private fun fetchBytes(url: String, max: Long): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode} for $url")
            if (c.contentLengthLong > max) error("$url is larger than ${max / 1024 / 1024} MB")
            val bytes = c.inputStream.use { it.readBytes() }
            if (bytes.size > max) error("$url is larger than ${max / 1024 / 1024} MB")
            return bytes
        } finally { c.disconnect() }
    }

    private fun fetchText(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode} for $url")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
