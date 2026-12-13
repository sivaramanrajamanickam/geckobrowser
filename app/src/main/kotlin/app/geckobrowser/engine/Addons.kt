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

    suspend fun installScript(source: String, from: String?, marketId: String? = null): UserScriptEntity = withContext(Dispatchers.Default) {
        val meta = UserScripts.parse(source)
        val existing = db.addons().allScripts().firstOrNull { (marketId != null && it.marketId == marketId) || (it.name == meta.name && runCatching { json.decodeFromString(UserScriptMeta.serializer(), it.metaJson).namespace }.getOrNull() == meta.namespace) }
        val history = existing?.let {
            val list = runCatching { json.decodeFromString(ListSerializer(MapSerializer(String.serializer(), String.serializer())), it.history) }.getOrDefault(emptyList())
            json.encodeToString(ListSerializer(MapSerializer(String.serializer(), String.serializer())), (list + mapOf("version" to it.version, "source" to it.source)).takeLast(5))
        } ?: "[]"
        val e = UserScriptEntity(
            id = existing?.id ?: UUID.randomUUID().toString(), name = meta.name, version = meta.version,
            metaJson = json.encodeToString(UserScriptMeta.serializer(), meta), source = source, enabled = existing?.enabled ?: true,
            installedFrom = from ?: meta.downloadUrl, marketId = marketId ?: existing?.marketId, updatedAt = System.currentTimeMillis(), history = history,
        )
        db.addons().upsertScript(e)
        e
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
                if (UserScripts.compareVersions(m.version, s.version) > 0) { installScript(src, url, s.marketId); n++ }
            }
        }
        n
    }

    /** Scripts that run on [url], as the JSON the Shield content script expects. */
    suspend fun scriptsFor(url: String): JSONArray {
        val out = JSONArray()
        db.addons().enabledScripts().forEach { s ->
            val meta = runCatching { json.decodeFromString(UserScriptMeta.serializer(), s.metaJson) }.getOrNull() ?: return@forEach
            if (!UserScripts.appliesTo(meta, url)) return@forEach
            out.put(JSONObject().put("id", s.id).put("code", s.source).put("runAt", meta.runAt)
                .put("meta", JSONObject().put("name", meta.name).put("version", meta.version).put("namespace", meta.namespace).put("description", meta.description)))
        }
        return out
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

    suspend fun installFromMarket(catalogUrl: String, item: MarketItem) {
        val url = Market.resolve(catalogUrl, item.url)
        when (item.type) {
            "userscript" -> {
                val src = withContext(Dispatchers.IO) { fetchText(url) }
                item.sha256?.let { expected ->
                    val got = ImagePlan.sha256(src.toByteArray())
                    require(got == expected) { "Checksum mismatch: the file changed since the catalog was written." }
                }
                installScript(src, url, item.id)
                emit(BrowserRequest.Toast("Installed ${item.name}"))
            }
            "extension" -> withContext(Dispatchers.Main) { install(url, item.id) }
        }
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
