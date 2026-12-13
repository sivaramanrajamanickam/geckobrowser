package app.geckobrowser.engine

import android.content.Context
import android.util.Log
import app.geckobrowser.core.CompressionProfile
import app.geckobrowser.core.TabAction
import app.geckobrowser.core.TabFacts
import app.geckobrowser.core.TabPriority
import app.geckobrowser.core.TabPolicy
import app.geckobrowser.core.TabState
import app.geckobrowser.core.UrlTools
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.HistoryEntity
import app.geckobrowser.data.RecentlyClosedEntity
import app.geckobrowser.data.SessionStateEntity
import app.geckobrowser.data.SettingsStore
import app.geckobrowser.data.TabEntity
import app.geckobrowser.data.TabGroupEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.ScreenLength
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.util.UUID

const val HOME_URL = "about:home"

/**
 * Owns every tab and its engine session. Implements the three-state lifecycle:
 * LIVE (session open) -> SUSPENDED (session closed, history saved) -> ARCHIVED (record + thumbnail + optional snapshot).
 */
class TabManager(
    private val context: Context,
    private val runtime: GeckoRuntime,
    private val db: BrowserDb,
    private val settings: SettingsStore,
    private val images: ImageStore,
    private val snapshots: Snapshots,
    private val scope: CoroutineScope,
) {
    lateinit var shield: Shield
    lateinit var filters: Filters
    lateinit var downloads: Downloads
    /** Workspaces with their own cookie jar; kept current by AppGraph. */
    @Volatile var isolatedWorkspaces: Set<String> = emptySet()

    private val tabsById = LinkedHashMap<String, BrowserTab>()
    private val bySession = HashMap<GeckoSession, BrowserTab>()
    private val _tabs = MutableStateFlow<List<BrowserTab>>(emptyList())
    /** All tabs of every workspace plus private tabs, in display order. */
    val tabs: StateFlow<List<BrowserTab>> = _tabs
    val selectedId = MutableStateFlow<String?>(null)
    val requests = MutableSharedFlow<BrowserRequest>(extraBufferCapacity = 32)
    /** Number of tabs that were open before the app restarted (offered in the "restore" banner). */
    val restorable = MutableStateFlow(0)
    private var view: GeckoView? = null
    private var tickJob: Job? = null
    private val saveJobs = HashMap<String, Job>()
    private val statePrefs = context.getSharedPreferences("state", Context.MODE_PRIVATE)

    val selected: BrowserTab? get() = selectedId.value?.let { tabsById[it] }
    fun tab(id: String?): BrowserTab? = id?.let { tabsById[it] }
    fun tabFor(session: GeckoSession): BrowserTab? = bySession[session]

    // ------------------------------------------------------------------ start-up / crash recovery

    suspend fun restore() {
        val saved = db.tabs().all()
        var wasLive = 0
        saved.forEach { e ->
            // After any restart no engine session exists: every tab that was LIVE is now SUSPENDED.
            val fixed = if (e.state == TabState.LIVE.name) { wasLive++; e.copy(state = TabState.SUSPENDED.name) } else e
            if (fixed !== e) db.tabs().upsert(fixed)
            tabsById[fixed.id] = BrowserTab(fixed, private = false)
        }
        publish()
        restorable.value = wasLive
        val last = statePrefs.getString("selected", null)
        val prefs = settings.current
        val ws = prefs.workspaceId
        val target = when {
            prefs.startup == "home" -> null
            last != null && tabsById[last]?.entity?.workspaceId == ws -> last
            else -> workspaceTabs(ws).maxByOrNull { it.entity.lastAccessedAt }?.id
        }
        if (target != null && prefs.startup != "home") select(target) else newTab(HOME_URL)
    }

    fun restoreAll() {
        val ws = settings.current.workspaceId
        workspaceTabs(ws).filter { it.entity.state == TabState.SUSPENDED.name }
            .sortedByDescending { it.entity.lastAccessedAt }
            .take(settings.current.maxLiveTabs)
            .forEach { if (it.session == null) activate(it, foreground = false) }
        restorable.value = 0
    }

    /** Add a tab record that was created elsewhere (import) without loading it. */
    fun adopt(e: TabEntity) {
        if (tabsById.containsKey(e.id)) return
        tabsById[e.id] = BrowserTab(e, private = false)
        publish()
    }

    fun workspaceTabs(ws: String): List<BrowserTab> = _tabs.value.filter { !it.private && it.entity.workspaceId == ws }
    fun privateTabs(): List<BrowserTab> = _tabs.value.filter { it.private }

    private fun publish() {
        _tabs.value = tabsById.values.sortedWith(compareByDescending<BrowserTab> { it.entity.isPinned }.thenBy { it.entity.position })
    }

    // ------------------------------------------------------------------ creating / selecting / closing

    fun newTab(
        url: String, private: Boolean = false, background: Boolean = false, parentId: String? = null,
        session: GeckoSession? = null, groupId: String? = null, workspaceId: String? = null,
    ): BrowserTab {
        val now = System.currentTimeMillis()
        val prefs = settings.current
        val ws = workspaceId ?: if (private) "private" else prefs.workspaceId
        val e = TabEntity(
            id = UUID.randomUUID().toString(), url = url, title = if (url == HOME_URL) "New tab" else url,
            domain = UrlTools.host(url), dupKey = UrlTools.duplicateKey(url), state = TabState.LIVE.name,
            workspaceId = ws, groupId = groupId ?: tab(parentId)?.entity?.groupId, createdAt = now, lastAccessedAt = now,
            position = (tabsById.values.maxOfOrNull { it.entity.position } ?: 0) + 1,
            desktopMode = prefs.desktopDefault, parentId = parentId,
        )
        val t = BrowserTab(e, private)
        tabsById[e.id] = t
        publish()
        if (session != null) bind(t, session)
        if (!private) persist(t)
        if (!background) select(e.id)
        else if (session == null && url != HOME_URL) activate(t, foreground = false)
        if (prefs.autoGroupByDomain && !private && url != HOME_URL && groupId == null) scope.launch { autoGroup(t) }
        return t
    }

    fun select(id: String) {
        val t = tabsById[id] ?: return
        val prev = selected
        if (prev != null && prev !== t) {
            captureThumbnail(prev)
            prev.session?.setActive(false)
            prev.session?.setFocused(false)
        }
        selectedId.value = id
        if (!t.private) statePrefs.edit().putString("selected", id).apply()
        update(t) { it.copy(lastAccessedAt = System.currentTimeMillis()) }
        if (t.entity.url == HOME_URL && t.session == null) return
        if (t.session == null) activate(t, foreground = true)
        else {
            t.session?.setActive(true)
            t.session?.setFocused(true)
        }
        view?.let { attachSelected(it) }
        shield.resetBlockedCount(id)
        enforceLimits()
    }

    /** Close a tab. Non-private tabs go to "recently closed" so they can be reopened. */
    fun close(id: String, remember: Boolean = true) {
        val t = tabsById.remove(id) ?: return
        val wasSelected = selectedId.value == id
        val state = t.sessionState?.toString()
        t.session?.let { s -> shield.detach(s); bySession.remove(s); s.close() }
        t.session = null
        publish()
        scope.launch {
            if (!t.private) {
                if (remember && t.entity.url != HOME_URL) {
                    db.misc().addClosed(RecentlyClosedEntity(url = t.entity.url, title = t.entity.title, workspaceId = t.entity.workspaceId,
                        thumbnailHash = t.entity.thumbnailHash, closedAt = System.currentTimeMillis(), sessionState = state))
                    db.misc().trimClosed()
                }
                db.tabs().delete(id)
                db.sessions().delete(id)
                if (!remember) images.release(t.entity.thumbnailHash)
            }
        }
        if (wasSelected) {
            val ws = if (t.private) null else t.entity.workspaceId
            val next = _tabs.value.filter { if (ws == null) it.private else !it.private && it.entity.workspaceId == ws }
                .let { list -> tab(t.entity.parentId)?.takeIf { it in list } ?: list.maxByOrNull { it.entity.lastAccessedAt } }
            if (next != null) select(next.id) else newTab(HOME_URL, private = t.private)
        }
    }

    fun closeMany(ids: Collection<String>) = ids.toList().forEach { close(it) }

    fun closeAllPrivate() {
        privateTabs().map { it.id }.forEach { close(it, remember = false) }
    }

    suspend fun reopenClosed(id: Long? = null) {
        val r = (if (id == null) db.misc().lastClosed() else db.misc().closedById(id)) ?: return
        db.misc().deleteClosed(r.id)
        val t = newTab(r.url, background = true, workspaceId = r.workspaceId)
        update(t) { it.copy(title = r.title, thumbnailHash = r.thumbnailHash, state = TabState.SUSPENDED.name) }
        r.sessionState?.let { s -> GeckoSession.SessionState.fromString(s)?.let { t.sessionState = it } }
        t.session?.let { s -> t.sessionState?.let { s.restoreState(it) } }
        select(t.id)
    }

    // ------------------------------------------------------------------ the view

    fun attachView(v: GeckoView) {
        view = v
        attachSelected(v)
    }

    fun detachView(v: GeckoView) { if (view === v) view = null }

    /** The on-screen view, if it is currently showing [t] (needed for pictures of the page). */
    fun viewFor(t: BrowserTab): GeckoView? = view?.takeIf { it.session != null && it.session === t.session }

    private fun attachSelected(v: GeckoView) {
        val s = selected?.session ?: return
        if (v.session !== s) {
            if (v.session != null) v.releaseSession()
            v.setSession(s)
        }
    }

    // ------------------------------------------------------------------ lifecycle transitions

    private fun sessionSettings(t: BrowserTab): GeckoSessionSettings {
        val isolated = t.entity.workspaceId in isolatedWorkspaces
        return GeckoSessionSettings.Builder()
            .usePrivateMode(t.private)
            .useTrackingProtection(true)
            .suspendMediaWhenInactive(false)
            .contextId(if (isolated && !t.private) "ws-${t.entity.workspaceId}" else null)
            .userAgentMode(if (t.entity.desktopMode) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
            .viewportMode(if (t.entity.desktopMode) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .apply { val ua = settings.current.desktopUserAgent; if (t.entity.desktopMode && ua.isNotBlank()) userAgentOverride(ua) }
            .build()
    }

    /** Bring a tab back to LIVE: new engine session, restore history (suspended) or reload URL (archived). */
    fun activate(t: BrowserTab, foreground: Boolean) {
        if (t.session != null) return
        val wasState = t.entity.state
        val s = GeckoSession(sessionSettings(t))
        bind(t, s)
        s.open(runtime)
        t.activatedAt = System.currentTimeMillis()
        t.restoring.value = wasState != TabState.LIVE.name && t.entity.thumbnailHash != null
        t.crashed.value = false
        t.firstPaint.value = false
        scope.launch {
            val state = t.sessionState ?: if (!t.private) db.sessions().get(t.id)?.let { GeckoSession.SessionState.fromString(it) } else null
            if (state != null) {
                t.sessionState = state
                s.restoreState(state)
            } else if (t.entity.url != HOME_URL) {
                t.pendingScrollY = t.entity.scrollY
                s.loadUri(t.entity.url)
            }
            update(t) { it.copy(state = TabState.LIVE.name, crashed = false) }
        }
        if (foreground) { s.setActive(true); s.setFocused(true); view?.let { attachSelected(it) } }
        else s.setActive(false)
        s.setPriorityHint(if (foreground || t.boosted.value) GeckoSession.PRIORITY_HIGH else GeckoSession.PRIORITY_DEFAULT)
    }

    /** LIVE -> SUSPENDED. Metadata and history are saved before the session is closed. */
    suspend fun suspendTab(t: BrowserTab, reason: String = "manual") {
        val s = t.session ?: return
        if (t === selected && reason != "manual") return
        if (!t.private) {
            val mode = settings.current.snapshotMode
            val text = snapshots.extractText(s)
            snapshots.indexText(t.entity.url, t.entity.title, text)
            if (mode == "offline" || mode == "both") {
                snapshots.savePdf(s, t.entity.url, t.entity.title)?.let { snap -> update(t) { it.copy(snapshotId = snap.id) } }
            }
            if (mode == "reader") {
                shield.ask(s, "article", timeoutMs = 10_000)?.optJSONObject("data")?.let { a ->
                    snapshots.saveReader(a, protected = false)?.let { snap -> update(t) { it.copy(snapshotId = snap.id) } }
                }
            }
            t.sessionState?.let { db.sessions().put(SessionStateEntity(t.id, it.toString(), System.currentTimeMillis())) }
        }
        update(t) { it.copy(state = TabState.SUSPENDED.name) }
        persistNow(t)
        shield.detach(s)
        bySession.remove(s)
        if (view?.session === s) view?.releaseSession()
        s.close()
        t.session = null
        t.loading.value = false
        Log.i("Tabs", "Suspended ${t.entity.domain} ($reason)")
    }

    /** SUSPENDED/LIVE -> ARCHIVED. */
    suspend fun archiveTab(t: BrowserTab, reason: String = "manual") {
        if (t.private) return
        if (t.session != null) suspendTab(t, if (reason == "manual") "manual" else reason)
        if (t.session != null) return
        update(t) { it.copy(state = TabState.ARCHIVED.name, lastArchivedAt = System.currentTimeMillis()) }
        persistNow(t)
        if (t === selected) {
            val next = workspaceTabs(t.entity.workspaceId).filter { it !== t && it.entity.state != TabState.ARCHIVED.name }.maxByOrNull { it.entity.lastAccessedAt }
            if (next != null) select(next.id) else newTab(HOME_URL)
        }
    }

    /** Archived tabs older than N days drop their session history; the record and thumbnail stay. */
    suspend fun deepStore(t: BrowserTab) {
        db.sessions().delete(t.id)
        t.sessionState = null
        update(t) { it.copy(deepStored = true) }
        persistNow(t)
    }

    /** Open an archived tab again (thumbnail shows until the live page has painted). */
    fun openArchived(id: String) {
        val t = tab(id) ?: return
        if (t.entity.workspaceId != settings.current.workspaceId && !t.private) {
            scope.launch { settings.update { it.copy(workspaceId = t.entity.workspaceId) } }
        }
        select(id)
    }

    // ------------------------------------------------------------------ automatic lifecycle

    fun startLifecycle() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                delay(60_000)
                runPolicy(memoryPressure = false)
            }
        }
    }

    fun stopLifecycle() { tickJob?.cancel(); tickJob = null }

    fun onTrimMemory(level: Int) {
        // TRIM_MEMORY_RUNNING_LOW (10) and above: free renderers now.
        if (level >= 10) scope.launch { runPolicy(memoryPressure = true) }
    }

    private fun enforceLimits() { scope.launch { runPolicy(memoryPressure = false, limitsOnly = true) } }

    suspend fun runPolicy(memoryPressure: Boolean, limitsOnly: Boolean = false) {
        val prefs = settings.current
        val protectedGroups = db.workspaces().groups().filter { it.protected || it.pinned }.map { it.id }.toSet()
        val all = _tabs.value
        val facts = all.map { t ->
            val formData = t.session?.let { s -> runCatching { s.containsFormData().await() }.getOrDefault(false) } ?: false
            TabFacts(
                id = t.id, state = TabState.valueOf(t.entity.state), lastAccessedAt = t.entity.lastAccessedAt,
                isSelected = t.id == selectedId.value, isPinned = t.entity.isPinned, isProtected = t.entity.isProtected,
                isBoosted = t.boosted.value, isPrivate = t.private, groupId = t.entity.groupId,
                playingMedia = t.playingMedia.value, activeDownload = downloads.isDownloading(t.id),
                hasUnsavedForm = formData, isLoading = t.loading.value, deepStored = t.entity.deepStored,
                priority = TabPriority.entries.getOrElse(t.entity.priority) { TabPriority.NORMAL },
            )
        }
        val batteryLow = prefs.batteryAware && batteryLow()
        val actions = TabPolicy.decide(facts, prefs.lifecycle(protectedGroups), System.currentTimeMillis(), memoryPressure, batteryLow)
        for (a in actions) {
            val t = tab(a.tabId) ?: continue
            when (a) {
                is TabAction.Suspend -> suspendTab(t, a.reason)
                is TabAction.Archive -> if (!limitsOnly) archiveTab(t, a.reason)
                is TabAction.DeepStore -> if (!limitsOnly) deepStore(t)
            }
        }
    }

    // ------------------------------------------------------------------ navigation

    fun load(t: BrowserTab, input: String) {
        val prefs = settings.current
        val url = when (val p = UrlTools.parseInput(input)) {
            is UrlTools.Input.Url -> if (prefs.stripTrackingParams) UrlTools.stripTracking(p.url) else p.url
            is UrlTools.Input.Search -> searchUrlFor(p.query)
            is UrlTools.Input.Blocked -> { requests.tryEmit(BrowserRequest.Toast(p.reason)); return }
        }
        update(t) { it.copy(url = url, domain = UrlTools.host(url), dupKey = UrlTools.duplicateKey(url)) }
        val s = t.session
        if (s == null) activate(t, foreground = t === selected) else s.loadUri(url)
        duplicateCheck(t, url)
    }

    var searchTemplate: String = "https://duckduckgo.com/?q=%s"
    fun searchUrlFor(q: String) = UrlTools.searchUrl(searchTemplate, q)

    private fun duplicateCheck(t: BrowserTab, url: String) {
        if (!settings.current.closeDuplicatePrompt || t.private) return
        val key = UrlTools.duplicateKey(url)
        val other = _tabs.value.firstOrNull { it !== t && !it.private && it.entity.dupKey == key && it.entity.workspaceId == t.entity.workspaceId } ?: return
        requests.tryEmit(BrowserRequest.Toast("This page is already open in another tab", "Switch") { select(other.id); close(t.id, remember = false) })
    }

    fun duplicates(ws: String): List<List<BrowserTab>> =
        workspaceTabs(ws).filter { it.entity.url != HOME_URL }.groupBy { it.entity.dupKey }.values.filter { it.size > 1 }

    /** Merge: keep the most recently used tab of each duplicate set, close the rest (user-confirmed in UI). */
    fun mergeDuplicates(groups: List<List<BrowserTab>>) {
        groups.forEach { g -> g.sortedByDescending { it.entity.lastAccessedAt }.drop(1).forEach { close(it.id, remember = true) } }
    }

    fun setDesktopMode(t: BrowserTab, on: Boolean) {
        update(t) { it.copy(desktopMode = on) }
        val s = t.session ?: return
        s.settings.userAgentMode = if (on) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        s.settings.viewportMode = if (on) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        val ua = settings.current.desktopUserAgent
        s.settings.userAgentOverride = if (on && ua.isNotBlank()) ua else null
        s.reload()
    }

    fun setJavascript(t: BrowserTab, on: Boolean) {
        val s = t.session ?: return
        s.settings.allowJavascript = on
        s.reload()
    }

    fun setBoost(t: BrowserTab, on: Boolean) {
        t.boosted.value = on
        t.session?.setPriorityHint(if (on) GeckoSession.PRIORITY_HIGH else GeckoSession.PRIORITY_DEFAULT)
    }

    fun togglePin(t: BrowserTab) { update(t) { it.copy(isPinned = !it.isPinned) }; publish() }
    fun toggleProtect(t: BrowserTab) = update(t) { it.copy(isProtected = !it.isProtected) }
    fun moveToGroup(t: BrowserTab, groupId: String?) = update(t) { it.copy(groupId = groupId) }
    fun setTags(t: BrowserTab, tags: String) = update(t) { it.copy(tags = tags) }
    fun moveToWorkspace(t: BrowserTab, ws: String) { update(t) { it.copy(workspaceId = ws, groupId = null) }; publish() }

    private suspend fun autoGroup(t: BrowserTab) {
        val domain = UrlTools.baseDomain(t.entity.url)
        if (domain.isEmpty()) return
        val existing = db.workspaces().groups().firstOrNull { it.auto && it.name == domain && it.workspaceId == t.entity.workspaceId }
        val g = existing ?: TabGroupEntity(UUID.randomUUID().toString(), t.entity.workspaceId, domain, 0xFF7C8CF8, auto = true, createdAt = System.currentTimeMillis())
            .also { db.workspaces().upsertGroup(it) }
        update(t) { it.copy(groupId = g.id) }
    }

    // ------------------------------------------------------------------ persistence

    fun update(t: BrowserTab, f: (TabEntity) -> TabEntity) {
        t.record.value = f(t.record.value)
        publish()
        persist(t)
    }

    private fun persist(t: BrowserTab) {
        if (t.private) return
        saveJobs[t.id]?.cancel()
        saveJobs[t.id] = scope.launch { delay(800); db.tabs().upsert(t.entity) }
    }

    private suspend fun persistNow(t: BrowserTab) {
        if (t.private) return
        saveJobs.remove(t.id)?.cancel()
        db.tabs().upsert(t.entity)
    }

    /** Save every tab right now (app going to background). */
    suspend fun flushAll() {
        _tabs.value.filter { !it.private }.forEach { t ->
            t.session?.flushSessionState()
            persistNow(t)
            t.sessionState?.let { db.sessions().put(SessionStateEntity(t.id, it.toString(), System.currentTimeMillis())) }
        }
    }

    // ------------------------------------------------------------------ thumbnails

    fun captureThumbnail(t: BrowserTab) {
        val v = view ?: return
        if (t.private || v.session == null || v.session !== t.session || t.entity.url == HOME_URL) return
        if (System.currentTimeMillis() - t.lastThumbAt < 3000) return
        t.lastThumbAt = System.currentTimeMillis()
        val prefs = settings.current
        v.capturePixels().accept({ bmp ->
            if (bmp == null) return@accept
            scope.launch {
                val stored = images.storeThumbnail(bmp, prefs.compressionProfile(), lowStorage = lowStorage())
                bmp.recycle()
                if (stored != null && stored.hash != t.entity.thumbnailHash) {
                    val old = t.entity.thumbnailHash
                    update(t) { it.copy(thumbnailHash = stored.hash) }
                    images.release(old)
                } else if (stored != null) images.release(stored.hash) // same picture: drop the extra reference
            }
        }, { e -> Log.d("Tabs", "Thumbnail capture failed", e) })
    }

    /** Battery at or below 20% and not charging, or Battery Saver on. */
    fun batteryLow(): Boolean {
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        if (pm?.isPowerSaveMode == true) return true
        val bm = context.getSystemService(android.os.BatteryManager::class.java) ?: return false
        val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return level in 0..20 && !bm.isCharging
    }

    /** Asks first when the page has text the person typed that would be lost. */
    fun confirmIfUnsaved(t: BrowserTab, action: String, proceed: () -> Unit) {
        val s = t.session
        if (s == null || !settings.current.warnUnsavedForms) { proceed(); return }
        scope.launch {
            val typed = runCatching { s.containsFormData().await() }.getOrDefault(false)
            if (typed) emit(BrowserRequest.UnsavedForm(t.id, action, proceed)) else proceed()
        }
    }

    fun setPriority(t: BrowserTab, p: TabPriority) = update(t) { it.copy(priority = p.ordinal) }

    private fun lowStorage(): Boolean = context.filesDir.usableSpace < 500L * 1024 * 1024

    // ------------------------------------------------------------------ engine delegates

    private fun bind(t: BrowserTab, s: GeckoSession) {
        t.session = s
        bySession[s] = t
        shield.attach(s)
        s.navigationDelegate = navigation
        s.progressDelegate = progress
        s.contentDelegate = content
        s.historyDelegate = history
        s.scrollDelegate = scroll
        s.permissionDelegate = Permissions(this)
        s.promptDelegate = Prompts(this)
        s.mediaSessionDelegate = media
        s.contentBlockingDelegate = blocking
    }

    private val navigation = object : GeckoSession.NavigationDelegate {
        override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
            val t = tabFor(session) ?: return
            if (url == null || url == "about:blank" && t.entity.url != "about:blank") return
            update(t) { it.copy(url = url, domain = UrlTools.host(url), dupKey = UrlTools.duplicateKey(url)) }
        }

        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tabFor(session)?.canGoBack?.value = canGoBack }
        override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) { tabFor(session)?.canGoForward?.value = canGoForward }

        override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
            val uri = request.uri
            val t = tabFor(session) ?: return null
            val scheme = uri.substringBefore(':').lowercase()
            if (scheme in setOf("intent", "tel", "mailto", "sms", "geo", "market", "whatsapp", "tg", "upi", "zoomus", "fb", "twitter")) {
                requests.tryEmit(BrowserRequest.ExternalApp(t.id, uri))
                return GeckoResult.deny()
            }
            if (scheme == "file" || scheme == "content" || scheme == "javascript" && request.isDirectNavigation) return GeckoResult.deny()
            if ((scheme == "http" || scheme == "https") && filters.isMalicious(uri) && settings.current.blockMalware) {
                val r = GeckoResult<AllowOrDeny>()
                requests.tryEmit(BrowserRequest.Malware(t.id, uri, r))
                return r
            }
            return null
        }

        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
            val parent = tabFor(session) ?: return null
            val child = GeckoSession(sessionSettings(parent))
            newTab(uri, private = parent.private, background = false, parentId = parent.id, session = child)
            return GeckoResult.fromValue(child)
        }

        override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? =
            GeckoResult.fromValue(ErrorPages.dataUri(uri ?: "", error))
    }

    private val progress = object : GeckoSession.ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) {
            val t = tabFor(session) ?: return
            t.loading.value = true
            t.progress.value = 5
            shield.resetBlockedCount(t.id)
        }

        override fun onPageStop(session: GeckoSession, success: Boolean) {
            val t = tabFor(session) ?: return
            t.loading.value = false
            t.progress.value = 100
            if (t.pendingScrollY > 0) {
                val y = t.pendingScrollY
                t.pendingScrollY = 0
                session.panZoomController.scrollTo(ScreenLength.zero(), ScreenLength.fromPixels(y.toDouble()))
            }
            if (t === selected) scope.launch { delay(700); captureThumbnail(t); t.restoring.value = false }
            else t.restoring.value = false
            scope.launch {
                runCatching { session.sessionPageExtractor.pageMetadata.await() }.getOrNull()?.let { t.readerable.value = it.isReaderable }
            }
        }

        override fun onProgressChange(session: GeckoSession, progress: Int) { tabFor(session)?.progress?.value = progress }

        override fun onSecurityChange(session: GeckoSession, info: GeckoSession.ProgressDelegate.SecurityInformation) {
            val t = tabFor(session) ?: return
            t.secure.value = info.isSecure
            t.certificateHost.value = info.host
        }

        override fun onSessionStateChange(session: GeckoSession, state: GeckoSession.SessionState) {
            val t = tabFor(session) ?: return
            t.sessionState = state
            if (t.private) return
            saveJobs["s-" + t.id]?.cancel()
            saveJobs["s-" + t.id] = scope.launch {
                delay(1500)
                db.sessions().put(SessionStateEntity(t.id, state.toString(), System.currentTimeMillis()))
            }
        }
    }

    private val content = object : GeckoSession.ContentDelegate {
        override fun onTitleChange(session: GeckoSession, title: String?) {
            val t = tabFor(session) ?: return
            if (!title.isNullOrBlank()) update(t) { it.copy(title = title) }
        }

        override fun onFirstContentfulPaint(session: GeckoSession) {
            val t = tabFor(session) ?: return
            t.firstPaint.value = true
            if (!t.loading.value) t.restoring.value = false
        }

        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) { tabFor(session)?.fullscreen?.value = fullScreen }

        override fun onCloseRequest(session: GeckoSession) { tabFor(session)?.let { close(it.id) } }

        override fun onCrash(session: GeckoSession) = crashed(session, "crashed")
        override fun onKill(session: GeckoSession) = crashed(session, "was stopped by Android to free memory")

        override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: GeckoSession.ContentDelegate.ContextElement) {
            val t = tabFor(session) ?: return
            if (element.linkUri == null && element.srcUri == null) return
            requests.tryEmit(BrowserRequest.ContextMenu(t.id, element))
        }

        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            val t = tabFor(session)
            downloads.fromResponse(response, t?.id, t?.private == true)
        }
    }

    /** Renderer crash or Android killed the content process: keep the tab, offer reload. */
    private fun crashed(session: GeckoSession, what: String) {
        val t = tabFor(session) ?: return
        bySession.remove(session)
        shield.detach(session)
        if (view?.session === session) view?.releaseSession()
        runCatching { session.close() }
        t.session = null
        t.crashed.value = true
        t.loading.value = false
        update(t) { it.copy(state = TabState.SUSPENDED.name, crashed = true) }
        requests.tryEmit(BrowserRequest.Toast("“${t.entity.title.take(30)}” $what", "Reload") { activate(t, foreground = t === selected) })
    }

    private val history = object : GeckoSession.HistoryDelegate {
        override fun onVisited(session: GeckoSession, url: String, lastVisitedURL: String?, flags: Int): GeckoResult<Boolean>? {
            val t = tabFor(session) ?: return GeckoResult.fromValue(false)
            val p = settings.current
            if (t.private || !p.saveHistory) return GeckoResult.fromValue(false)
            if (flags and GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE != 0) return GeckoResult.fromValue(false)
            if (!url.startsWith("http")) return GeckoResult.fromValue(false)
            scope.launch {
                val title = t.entity.title.takeIf { t.entity.url == url } ?: url
                val last = db.history().last(url)
                val now = System.currentTimeMillis()
                if (last != null && now - last.visitedAt < 30 * 60_000) db.history().upsert(last.copy(visitedAt = now, visitCount = last.visitCount + 1, title = title))
                else db.history().insert(HistoryEntity(url = url, title = title, domain = UrlTools.host(url), visitedAt = now))
            }
            return GeckoResult.fromValue(true)
        }

        override fun getVisited(session: GeckoSession, urls: Array<String>): GeckoResult<BooleanArray>? {
            val r = GeckoResult<BooleanArray>()
            scope.launch {
                val visited = urls.toList().chunked(500).flatMap { db.history().visited(it) }.toHashSet()
                r.complete(BooleanArray(urls.size) { urls[it] in visited })
            }
            return r
        }
    }

    private val scroll = object : GeckoSession.ScrollDelegate {
        override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
            val t = tabFor(session) ?: return
            t.record.value = t.record.value.copy(scrollX = scrollX, scrollY = scrollY)
            persist(t)
        }
    }

    private val media = object : MediaSession.Delegate {
        override fun onPlay(session: GeckoSession, mediaSession: MediaSession) { tabFor(session)?.playingMedia?.value = true }
        override fun onPause(session: GeckoSession, mediaSession: MediaSession) { tabFor(session)?.playingMedia?.value = false }
        override fun onStop(session: GeckoSession, mediaSession: MediaSession) { tabFor(session)?.playingMedia?.value = false }
        override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) { tabFor(session)?.playingMedia?.value = false }
    }

    private val blocking = object : ContentBlocking.Delegate {
        override fun onContentBlocked(session: GeckoSession, event: ContentBlocking.BlockEvent) {
            val t = tabFor(session) ?: return
            val m = shield.blockedByTab.value
            shield.blockedByTab.value = m + (t.id to ((m[t.id] ?: 0) + 1))
        }
    }

    fun emit(r: BrowserRequest) { requests.tryEmit(r) }
}
