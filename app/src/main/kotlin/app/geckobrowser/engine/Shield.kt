package app.geckobrowser.engine

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.util.UUID
import java.util.WeakHashMap

data class ConsoleLine(val level: String, val text: String, val at: Long)
data class NetEntry(val url: String, val type: String, val method: String, val status: String, val at: Long)
data class BlockedEntry(val host: String, val category: Int, val url: String)
/** A userscript menu command (GM_registerMenuCommand), shown in the browser menu for that tab. */
data class ScriptMenuItem(val id: String, val caption: String, val scriptId: String, val script: String)

/** What the Shield needs from the rest of the browser. */
interface ShieldHost {
    fun tabIdFor(session: GeckoSession): String?
    fun pageConfig(tabId: String, url: String, reply: (JSONObject) -> Unit)
    fun onGmAction(tabId: String, action: String, args: List<String>)
    fun onBlocked(tabId: String, entries: List<BlockedEntry>)
    /** A saved full-page copy for the archive viewer: {html, title, url, savedAt} or {error}. */
    fun archivedHtml(id: String, reply: (JSONObject) -> Unit)
    fun onScriptError(scriptId: String, error: String)
}

/**
 * Kotlin side of the built-in "Shield" web extension (assets/shield). Installs it, keeps the
 * background port (filter rules, request statistics) and one port per page (userscripts, zoom,
 * developer tools).
 */
class Shield(private val runtime: GeckoRuntime, private val host: ShieldHost) {
    private var ext: WebExtension? = null
    private var bgPort: WebExtension.Port? = null
    private val queuedForBg = ArrayList<JSONObject>()
    private val attached = WeakHashMap<GeckoSession, Boolean>()
    private val pagePorts = WeakHashMap<GeckoSession, WebExtension.Port>()
    private val extTabToTab = HashMap<Int, String>()
    private val pendingReplies = HashMap<String, CompletableDeferred<JSONObject>>()

    val ready = MutableStateFlow(false)
    val rulesLoaded = MutableStateFlow(0)
    private val consoleByTab = HashMap<String, MutableStateFlow<List<ConsoleLine>>>()
    private val netByTab = HashMap<String, MutableStateFlow<List<NetEntry>>>()
    val blockedByTab = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** Userscript menu commands per tab. */
    val menusByTab = MutableStateFlow<Map<String, List<ScriptMenuItem>>>(emptyMap())

    /** moz-extension:// address of the offline viewer for a saved full-page copy. */
    fun viewerUrl(snapshotId: String): String? = ext?.metaData?.baseUrl?.let { it.trimEnd('/') + "/viewer.html?id=" + java.net.URLEncoder.encode(snapshotId, "UTF-8") }
    fun isViewerUrl(url: String): Boolean = ext?.metaData?.baseUrl?.let { url.startsWith(it.trimEnd('/') + "/viewer.html") } == true

    fun install(onReady: () -> Unit) {
        runtime.webExtensionController.ensureBuiltIn("resource://android/assets/shield/", "shield@geckobrowser.app").accept({ e ->
            if (e == null) return@accept
            ext = e
            e.setMessageDelegate(backgroundDelegate, "browser")
            ready.value = true
            attached.keys.toList().forEach { attachNow(it) }
            onReady()
        }, { err -> Log.e("Shield", "Built-in extension failed to install", err) })
    }

    /** Call for every session right after it is opened. */
    fun attach(session: GeckoSession) {
        attached[session] = true
        attachNow(session)
    }

    private fun attachNow(session: GeckoSession) {
        val e = ext ?: return
        session.webExtensionController.setMessageDelegate(e, pageDelegate(session), "browser")
    }

    fun detach(session: GeckoSession) {
        attached.remove(session)
        pagePorts.remove(session)
    }

    fun console(tabId: String): StateFlow<List<ConsoleLine>> = consoleByTab.getOrPut(tabId) { MutableStateFlow(emptyList()) }
    fun network(tabId: String): StateFlow<List<NetEntry>> = netByTab.getOrPut(tabId) { MutableStateFlow(emptyList()) }
    fun clearConsole(tabId: String) { consoleByTab[tabId]?.value = emptyList() }

    // ---------- background ----------
    private val backgroundDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            bgPort = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) { (message as? JSONObject)?.let { onBackgroundMessage(it) } }
                override fun onDisconnect(port: WebExtension.Port) { if (bgPort === port) bgPort = null }
            })
            queuedForBg.forEach { port.postMessage(it) }
            queuedForBg.clear()
        }
    }

    private fun toBackground(msg: JSONObject) {
        val p = bgPort
        if (p == null) {
            val type = msg.optString("type")
            when (type) {
                "menuInvoke", "archiveHtml" -> return // only meaningful while connected
                "netlog" -> queuedForBg += msg
                else -> {
                    // Only the latest message of each type matters (rules, config, userscripts).
                    queuedForBg.removeAll { it.optString("type") == type }
                    queuedForBg += msg
                }
            }
        } else p.postMessage(msg)
    }

    fun sendRules(compiledJson: String) = toBackground(JSONObject().put("type", "rules").put("json", compiledJson))

    fun sendConfig(enabled: Boolean, disabledSites: Collection<String>) =
        toBackground(JSONObject().put("type", "config").put("enabled", enabled).put("disabledSites", JSONArray(disabledSites)))

    /** Hands every enabled userscript to the extension, which registers them with the engine. */
    fun sendUserScripts(scripts: JSONArray, enabled: Boolean) =
        toBackground(JSONObject().put("type", "userscripts").put("scripts", scripts).put("enabled", enabled))

    fun invokeMenu(tabId: String, cmdId: String) {
        val ext = extTabToTab.entries.firstOrNull { it.value == tabId }?.key ?: return
        toBackground(JSONObject().put("type", "menuInvoke").put("tabId", ext).put("cmdId", cmdId))
    }

    fun setNetworkLog(tabId: String, on: Boolean) {
        val ext = extTabToTab.entries.firstOrNull { it.value == tabId }?.key ?: return
        toBackground(JSONObject().put("type", "netlog").put("tabId", ext).put("on", on))
    }

    private fun onBackgroundMessage(m: JSONObject) {
        when (m.optString("type")) {
            "rulesLoaded" -> rulesLoaded.value = m.optInt("count")
            "blocked" -> {
                val items = m.optJSONArray("items") ?: return
                val counts = blockedByTab.value.toMutableMap()
                val perTab = HashMap<String, MutableList<BlockedEntry>>()
                for (i in 0 until items.length()) {
                    val o = items.getJSONObject(i)
                    val tab = extTabToTab[o.optInt("tabId")] ?: continue
                    counts[tab] = (counts[tab] ?: 0) + 1
                    perTab.getOrPut(tab) { ArrayList() } += BlockedEntry(o.optString("host"), o.optInt("cat"), o.optString("url"))
                }
                blockedByTab.value = counts
                perTab.forEach { (tab, list) -> host.onBlocked(tab, list) }
            }
            "gm" -> {
                val tab = extTabToTab[m.optInt("tabId", -1)] ?: return
                val a = m.optJSONArray("args") ?: JSONArray()
                host.onGmAction(tab, m.optString("action"), (0 until a.length()).map { a.optString(it) })
            }
            "console" -> {
                val tab = extTabToTab[m.optInt("tabId", -1)] ?: return
                appendConsole(tab, ConsoleLine(m.optString("level"), m.optString("text"), System.currentTimeMillis()))
            }
            "menu" -> {
                val tab = extTabToTab[m.optInt("tabId", -1)] ?: return
                val a = m.optJSONArray("items") ?: JSONArray()
                val items = (0 until a.length()).map { a.getJSONObject(it) }.map { ScriptMenuItem(it.optString("id"), it.optString("caption"), it.optString("scriptId"), it.optString("script")) }
                menusByTab.value = if (items.isEmpty()) menusByTab.value - tab else menusByTab.value + (tab to items)
            }
            "archiveGet" -> {
                val reqId = m.optString("reqId")
                host.archivedHtml(m.optString("id")) { r -> toBackground(r.put("type", "archiveHtml").put("reqId", reqId)) }
            }
            "scriptError" -> host.onScriptError(m.optString("scriptId"), m.optString("error"))
            "net" -> {
                val items = m.optJSONArray("items") ?: return
                for (i in 0 until items.length()) {
                    val o = items.getJSONObject(i)
                    val tab = extTabToTab[o.optInt("tabId")] ?: continue
                    val flow = netByTab.getOrPut(tab) { MutableStateFlow(emptyList()) }
                    flow.value = (flow.value + NetEntry(o.optString("url"), o.optString("type"), o.optString("method"), o.optString("status"), o.optLong("t"))).takeLast(500)
                }
            }
        }
    }

    fun resetBlockedCount(tabId: String) {
        blockedByTab.value = blockedByTab.value - tabId
        menusByTab.value = menusByTab.value - tabId
    }

    // ---------- pages ----------
    private fun pageDelegate(session: GeckoSession) = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            pagePorts[session] = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) { (message as? JSONObject)?.let { onPageMessage(session, port, it) } }
                override fun onDisconnect(port: WebExtension.Port) { if (pagePorts[session] === port) pagePorts.remove(session) }
            })
        }
    }

    private fun onPageMessage(session: GeckoSession, port: WebExtension.Port, m: JSONObject) {
        val tabId = host.tabIdFor(session) ?: return
        when (m.optString("type")) {
            "hello" -> {
                val ext = m.optInt("tabId", -1)
                if (ext >= 0) { extTabToTab.entries.removeAll { it.value == tabId }; extTabToTab[ext] = tabId }
            }
            "page" -> host.pageConfig(tabId, m.optString("url")) { cfg -> runCatching { port.postMessage(cfg) } }
            "console" -> appendConsole(tabId, ConsoleLine(m.optString("level"), m.optString("text"), m.optLong("t")))
            "injectBlocked" -> appendConsole(tabId, ConsoleLine("warn", "A userscript could not run: this site's security policy blocks injected scripts. (${m.optString("reason")})", System.currentTimeMillis()))
            "gm" -> {
                val a = m.optJSONArray("args") ?: JSONArray()
                host.onGmAction(tabId, m.optString("action"), (0 until a.length()).map { a.optString(it) })
            }
            "evalResult", "dom", "storage", "perf", "env", "pick", "article", "capture", "pageSize" -> pendingReplies.remove(m.optString("id"))?.complete(m)
        }
    }

    private fun appendConsole(tabId: String, line: ConsoleLine) {
        val f = consoleByTab.getOrPut(tabId) { MutableStateFlow(emptyList()) }
        f.value = (f.value + line).takeLast(400)
    }

    fun postToPage(session: GeckoSession, msg: JSONObject): Boolean {
        val p = pagePorts[session] ?: return false
        p.postMessage(msg)
        return true
    }

    /** Ask the page something (eval, dom, storage, perf) and wait for its answer. */
    suspend fun ask(session: GeckoSession, type: String, extra: JSONObject = JSONObject(), timeoutMs: Long = 8000): JSONObject? {
        val id = UUID.randomUUID().toString()
        val d = CompletableDeferred<JSONObject>()
        pendingReplies[id] = d
        extra.put("type", type).put("id", id)
        if (!postToPage(session, extra)) { pendingReplies.remove(id); return null }
        return withTimeoutOrNull(timeoutMs) { d.await() }.also { pendingReplies.remove(id) }
    }
}
