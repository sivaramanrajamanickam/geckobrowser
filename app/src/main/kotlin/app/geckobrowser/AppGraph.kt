package app.geckobrowser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.geckobrowser.core.UrlTools
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.SearchEngineEntity
import app.geckobrowser.data.SettingsStore
import app.geckobrowser.data.WorkspaceEntity
import app.geckobrowser.engine.Addons
import app.geckobrowser.engine.Archiver
import app.geckobrowser.engine.BlockedEntry
import app.geckobrowser.engine.Bridge
import app.geckobrowser.engine.BrowserRequest
import app.geckobrowser.engine.DataManager
import app.geckobrowser.engine.Downloads
import app.geckobrowser.engine.Engine
import app.geckobrowser.engine.Filters
import app.geckobrowser.engine.ImageStore
import app.geckobrowser.engine.Resources
import app.geckobrowser.engine.Shield
import app.geckobrowser.engine.ShieldHost
import app.geckobrowser.engine.Snapshots
import app.geckobrowser.engine.TabManager
import app.geckobrowser.engine.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Wires every part of the browser together. One instance per app process. */
class AppGraph(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val db = BrowserDb.create(context)
    val settings = SettingsStore(context, scope)
    private val initialPrefs = runBlocking { settings.load() }
    val engine = Engine(context, initialPrefs)
    val runtime get() = engine.runtime
    val images = ImageStore(context, db)
    val snapshots = Snapshots(context, db)
    val tabs = TabManager(context, engine.runtime, db, settings, images, snapshots, scope)
    val vault = Vault(context, db, settings, scope)
    val downloads = Downloads(context, db, engine.runtime, settings, scope) { tabs.emit(it) }
    val addons = Addons(engine.runtime, db, scope) { tabs.emit(it) }
    val resources = Resources(context)
    val bridge = Bridge(db, settings)
    val data = DataManager(context, db, engine.runtime, settings, images, snapshots, vault)

    /** Cached per-site preferences used on every page load (filled lazily). */
    private val siteCache = ConcurrentHashMap<String, app.geckobrowser.data.SitePrefEntity>()
    @Volatile private var filteringOff: Set<String> = emptySet()
    /** Tabs that have the developer tools open (console capture on). */
    val devtoolsTabs = ConcurrentHashMap.newKeySet<String>()

    val shield = Shield(engine.runtime, object : ShieldHost {
        override fun tabIdFor(session: GeckoSession) = tabs.tabFor(session)?.id
        override fun pageConfig(tabId: String, url: String, reply: (JSONObject) -> Unit) {
            scope.launch { reply(buildPageConfig(tabId, url)) }
        }
        override fun onGmAction(tabId: String, action: String, args: List<String>) = gmAction(tabId, action, args)
        override fun archivedHtml(id: String, reply: (JSONObject) -> Unit) { scope.launch { reply(archiver.htmlForViewer(id)) } }
        override fun onScriptError(scriptId: String, error: String) {
            scope.launch { val n = db.addons().script(scriptId)?.name ?: "A userscript"; toast("$n couldn't be registered: $error") }
        }
        override fun onBlocked(tabId: String, entries: List<BlockedEntry>) {
            if (tabs.tab(tabId)?.private == true) return
            val byPage = entries.groupBy { tabs.tab(tabId)?.entity?.domain ?: "" }
            scope.launch(Dispatchers.IO) {
                byPage.forEach { (d, list) -> if (d.isNotEmpty()) { ensureDomain(d); db.sites().addBlocked(d, list.size.toLong()) } }
            }
            blockedLog.addAll(entries.map { tabId to it })
            while (blockedLog.size > 300) blockedLog.removeAt(0)
        }
    })
    val filters = Filters(context, db, shield)
    val archiver = Archiver(context, db, settings, snapshots)
    /** Recent blocked requests (for the "view blocked requests" screen). */
    val blockedLog: MutableList<Pair<String, BlockedEntry>> = java.util.Collections.synchronizedList(ArrayList())

    init {
        tabs.shield = shield
        tabs.filters = filters
        tabs.downloads = downloads
        addons.tabs = tabs
        addons.filesDir = context.filesDir
        addons.prefsStore = context.getSharedPreferences("addons", Context.MODE_PRIVATE)
        archiver.tabs = tabs
        archiver.shield = shield
        bridge.tabs = tabs
        data.tabs = tabs
        data.filters = filters
        engine.runtime.autocompleteStorageDelegate = vault.autocomplete
        downloads.onExtensionFile = { url -> addons.checkThenInstall(url) }
        addons.openTab = { url -> tabs.newTab(url) }
    }

    fun start() {
        scope.launch {
            ensureDefaults()
            vault.init()
            filters.ensureDefaults()
            shield.install {
                scope.launch {
                    filters.loadCached(settings.current)
                    refreshShieldConfig()
                }
                syncUserScripts()
            }
            addons.init()
            tabs.restore()
            tabs.startLifecycle()
            refreshSiteFlags()
        }
        // Keep the engine, search template and workspaces in sync with settings.
        scope.launch {
            settings.prefs.drop(1).collect { p ->
                engine.apply(p)
                refreshShieldConfig()
            }
        }
        scope.launch {
            settings.prefs.map { listOf(it.adBlock, it.trackerBlock, it.blockMalware, it.blockSocial, it.blockAnnoyances) }.distinctUntilChanged().drop(1).collect {
                filters.rebuild(settings.current, downloadMissing = true)
            }
        }
        scope.launch {
            settings.prefs.map { it.searchEngineId }.distinctUntilChanged().collect { id ->
                db.misc().engines().firstOrNull { it.id == id }?.let { tabs.searchTemplate = it.searchUrl }
            }
        }
        scope.launch { db.workspaces().observe().collect { list -> tabs.isolatedWorkspaces = list.filter { it.isolated }.map { it.id }.toSet() } }
        scheduleMaintenance()
    }

    private var scriptSync: kotlinx.coroutines.Job? = null

    /** Keeps the engine's registered userscripts in step with the database and settings. */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun syncUserScripts() {
        scriptSync?.cancel()
        scriptSync = scope.launch {
            combine(db.addons().observeScripts(), settings.prefs.map { it.userScriptsEnabled to it.userScriptsInPrivate }.distinctUntilChanged()) { list, p -> list to p }
                .debounce(300)
                .collect { (_, p) -> shield.sendUserScripts(addons.scriptBundles(p.second), p.first) }
        }
    }

    private suspend fun ensureDefaults() {
        if (db.workspaces().all().isEmpty()) {
            val now = System.currentTimeMillis()
            listOf(
                Triple("personal", "Personal", 0xFF6C5CE7), Triple("work", "Work", 0xFF0984E3), Triple("research", "Research", 0xFF00B894),
                Triple("school", "School", 0xFFFDCB6E), Triple("shopping", "Shopping", 0xFFE17055), Triple("temporary", "Temporary", 0xFF636E72),
            ).forEachIndexed { i, (id, name, color) ->
                db.workspaces().upsert(WorkspaceEntity(id, name, color, isolated = id == "work" || id == "temporary", position = i, createdAt = now))
            }
        }
        if (db.misc().engines().isEmpty()) {
            listOf(
                SearchEngineEntity("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com/ac/?type=list&q=%s", true, 0),
                SearchEngineEntity("google", "Google", "https://www.google.com/search?q=%s", "https://suggestqueries.google.com/complete/search?client=firefox&q=%s", true, 1),
                SearchEngineEntity("bing", "Bing", "https://www.bing.com/search?q=%s", "https://api.bing.com/osjson.aspx?query=%s", true, 2),
                SearchEngineEntity("brave", "Brave Search", "https://search.brave.com/search?q=%s", null, true, 3),
                SearchEngineEntity("startpage", "Startpage", "https://www.startpage.com/sp/search?query=%s", null, true, 4),
                SearchEngineEntity("ecosia", "Ecosia", "https://www.ecosia.org/search?q=%s", "https://ac.ecosia.org/autocomplete?type=list&q=%s", true, 5),
                SearchEngineEntity("wikipedia", "Wikipedia", "https://en.wikipedia.org/w/index.php?search=%s", "https://en.wikipedia.org/w/api.php?action=opensearch&search=%s", true, 6),
            ).forEach { db.misc().upsertEngine(it) }
        }
        db.misc().engines().firstOrNull { it.id == settings.current.searchEngineId }?.let { tabs.searchTemplate = it.searchUrl }
    }

    suspend fun refreshSiteFlags() {
        filteringOff = db.sites().filteringOff().toSet()
        siteCache.clear()
        refreshShieldConfig()
    }

    fun refreshShieldConfig() {
        val p = settings.current
        shield.sendConfig(p.adBlock || p.trackerBlock || p.blockMalware || p.blockSocial || p.blockAnnoyances, filteringOff)
    }

    private suspend fun ensureDomain(d: String) {
        if (db.sites().domain(d) == null) db.sites().upsertDomain(app.geckobrowser.data.DomainEntity(d, System.currentTimeMillis(), 1))
    }

    suspend fun sitePref(domain: String): app.geckobrowser.data.SitePrefEntity? =
        siteCache[domain] ?: db.sites().get(domain)?.also { siteCache[domain] = it }

    fun invalidateSite(domain: String) { siteCache.remove(domain) }

    private suspend fun buildPageConfig(tabId: String, url: String): JSONObject {
        val p = settings.current
        val out = JSONObject().put("type", "page").put("devtools", tabId in devtoolsTabs && p.consoleCapture)
        val site = sitePref(UrlTools.host(url))
        site?.zoom?.let { if (it != 1f) out.put("zoom", it.toDouble()) }
        return out
    }

    private fun gmAction(tabId: String, action: String, args: List<String>) {
        val private = tabs.tab(tabId)?.private == true
        when (action) {
            "download" -> args.firstOrNull()?.let { u ->
                if (u.startsWith("https://") || u.startsWith("http://")) {
                    val name = args.getOrNull(1)?.takeIf { it.isNotBlank() }?.substringAfterLast('/') ?: (u.substringBefore("?").substringAfterLast("/").ifBlank { "download" })
                    downloads.begin(u, name, null, -1, null, tabId, private, tabs.tab(tabId)?.entity?.url)
                    toast("A userscript started downloading $name")
                }
            }
            "openInTab" -> args.firstOrNull()?.let { u -> if (u.startsWith("http")) tabs.newTab(u, background = true) }
            "clipboard" -> args.firstOrNull()?.let { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Userscript", it)) }
            "notification" -> notify(args.getOrNull(0)?.ifBlank { "Userscript" } ?: "Userscript", args.getOrNull(1) ?: "")
        }
    }

    fun notify(title: String, text: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("scripts", "Userscript notifications", NotificationManager.IMPORTANCE_DEFAULT))
        val n = NotificationCompat.Builder(context, "scripts").setSmallIcon(R.drawable.ic_stat_browser).setContentTitle(title).setContentText(text).setAutoCancel(true).build()
        runCatching { nm.notify((title + text).hashCode(), n) }
    }

    private fun scheduleMaintenance() {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork("maintenance", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<MaintenanceWorker>(6, TimeUnit.HOURS).build())
    }

    fun toast(text: String) { tabs.emit(BrowserRequest.Toast(text)) }
}
