package app.geckobrowser.ui

import android.content.Intent
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.geckobrowser.core.TabState
import app.geckobrowser.core.UrlTools
import app.geckobrowser.data.HistoryEntity
import app.geckobrowser.engine.BrowserTab
import app.geckobrowser.engine.HOME_URL
import app.geckobrowser.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Shared state of the browser chrome. */
class ChromeState {
    var editing by mutableStateOf(false)
    var query by mutableStateOf(TextFieldValue(""))
    var menuOpen by mutableStateOf(false)
    var siteInfoOpen by mutableStateOf(false)
    var findOpen by mutableStateOf(false)
    var saveSheetOpen by mutableStateOf(false)
    var prioritySheetOpen by mutableStateOf(false)
    var scriptsSheetOpen by mutableStateOf(false)
    var immersive by mutableStateOf(false)
    var geckoView: GeckoView? = null
}

@Composable
fun BrowserScreen(nav: Navigator, chrome: ChromeState) {
    val ctx = LocalContext.current
    val g = ctx.graph
    val prefs by g.settings.prefs.collectAsState()
    val selectedId by g.tabs.selectedId.collectAsState()
    val allTabs by g.tabs.tabs.collectAsState()
    val tab = allTabs.firstOrNull { it.id == selectedId }
    val record = tab?.record?.collectAsState()?.value
    val loading = tab?.loading?.collectAsState()?.value ?: false
    val progress = tab?.progress?.collectAsState()?.value ?: 0
    val fullscreen = (tab?.fullscreen?.collectAsState()?.value ?: false) || chrome.immersive
    val restoring = tab?.restoring?.collectAsState()?.value ?: false
    val crashed = tab?.crashed?.collectAsState()?.value ?: false
    val restorable by g.tabs.restorable.collectAsState()
    val isHome = record?.url == HOME_URL
    val private = tab?.private == true
    val wsTabsCount = allTabs.count { if (private) it.private else !it.private && it.entity.workspaceId == prefs.workspaceId && it.entity.state != TabState.ARCHIVED.name }
    val scope = rememberCoroutineScope()

    BackHandler(enabled = nav.stack.isEmpty() && (chrome.editing || chrome.findOpen || tab?.canGoBack?.value == true || tab?.entity?.parentId != null || chrome.menuOpen)) {
        when {
            chrome.menuOpen -> chrome.menuOpen = false
            chrome.editing -> chrome.editing = false
            chrome.findOpen -> { chrome.findOpen = false; tab?.session?.finder?.clear() }
            tab?.canGoBack?.value == true -> tab.session?.goBack()
            tab?.entity?.parentId != null -> g.tabs.close(tab.id)
        }
    }

    BrowserTheme(prefs, forcePrivate = private) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().then(if (fullscreen) Modifier else Modifier.statusBarsPadding().navigationBarsPadding()).imePadding()) {
                if (!prefs.toolbarBottom && !fullscreen) Toolbar(chrome, tab, isHome, loading, progress, wsTabsCount, private, nav, top = true)
                if (chrome.findOpen && tab?.session != null) FindBar(tab.session!!) { chrome.findOpen = false }
                if (restorable > 0 && nav.stack.isEmpty()) RestoreBanner(restorable, onRestore = { g.tabs.restoreAll() }, onPick = { g.tabs.restorable.value = 0; nav.go(Screen.Tabs) })
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        factory = { c -> GeckoView(c).also { v -> chrome.geckoView = v; g.tabs.attachView(v) } },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { v -> g.tabs.detachView(v) },
                    )
                    LaunchedEffect(selectedId, tab?.session) { chrome.geckoView?.let { g.tabs.attachView(it) } }
                    if (isHome) HomePage(chrome, nav, private)
                    if (!isHome && (restoring || tab?.session == null) && record != null) RestoringOverlay(record.thumbnailHash, record.domain, crashed) {
                        tab?.let { t -> g.tabs.activate(t, foreground = true) }
                    }
                    if (chrome.editing) SuggestionPanel(chrome, private) { input -> go(chrome, tab, input, private) }
                    if (prefs.navigatorEnabled && record?.desktopMode == true && !chrome.editing) DesktopControls(chrome, tab)
                }
                if (prefs.toolbarBottom && !fullscreen) Toolbar(chrome, tab, isHome, loading, progress, wsTabsCount, private, nav, top = false)
            }
            if (chrome.immersive) ImmersiveExit { chrome.immersive = false }
            if (chrome.menuOpen) MainMenu(chrome, nav, tab) { chrome.menuOpen = false }
            if (chrome.siteInfoOpen && tab != null) SiteInfoSheet(tab, nav) { chrome.siteInfoOpen = false }
            if (chrome.saveSheetOpen && tab != null) SaveOfflineSheet(tab, nav) { chrome.saveSheetOpen = false }
            if (chrome.prioritySheetOpen && tab != null) TabPrioritySheet(tab) { chrome.prioritySheetOpen = false }
            if (chrome.scriptsSheetOpen && tab != null) ScriptCommandsSheet(tab, nav) { chrome.scriptsSheetOpen = false }
        }
    }
    LaunchedEffect(chrome.editing) {
        if (chrome.editing) {
            val url = record?.url?.takeIf { it != HOME_URL } ?: ""
            chrome.query = TextFieldValue(url, TextRange(0, url.length))
        }
    }
}

fun go(chrome: ChromeState, tab: BrowserTab?, input: String, private: Boolean) {
    val g = chrome.geckoView?.context?.graph ?: return
    chrome.editing = false
    val text = input.trim()
    if (text.isEmpty()) return
    if (!private && g.settings.current.searchSuggestions) {
        val sp = chrome.geckoView!!.context.getSharedPreferences("search", 0)
        val recent = (sp.getString("recent", "") ?: "").split('\n').filter { it.isNotBlank() && it != text }
        sp.edit().putString("recent", (listOf(text) + recent).take(30).joinToString("\n")).apply()
    }
    if (tab == null) g.tabs.newTab(HOME_URL, private).let { g.tabs.load(it, text) } else g.tabs.load(tab, text)
}

@Composable
private fun Toolbar(
    chrome: ChromeState, tab: BrowserTab?, isHome: Boolean, loading: Boolean, progress: Int, count: Int,
    private: Boolean, nav: Navigator, top: Boolean,
) {
    val g = LocalContext.current.graph
    val compact = LocalUiFlags.current.compact
    val canBack = tab?.canGoBack?.collectAsState()?.value ?: false
    val canFwd = tab?.canGoForward?.collectAsState()?.value ?: false
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp) {
        Column {
            if (!top && loading) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = if (compact) 4.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                AddressPill(chrome, tab, isHome, loading, private, Modifier.weight(1f))
                if (!chrome.editing) {
                    TabCounter(count, private) { nav.go(Screen.Tabs) }
                    IconButton(onClick = { chrome.menuOpen = true }) { Icon(Icons.Rounded.MoreVert, "Menu") }
                }
            }
            if (!chrome.editing && !compact) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = { tab?.session?.goBack() }, enabled = canBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                IconButton(onClick = { tab?.session?.goForward() }, enabled = canFwd) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Forward") }
                IconButton(onClick = { if (loading) tab?.session?.stop() else tab?.session?.reload() }, enabled = !isHome) {
                    Icon(if (loading) Icons.Rounded.Close else Icons.Rounded.Refresh, if (loading) "Stop" else "Reload")
                }
                IconButton(onClick = {
                    val home = g.settings.current.homepage
                    if (home == "home" || tab == null) g.tabs.newTab(HOME_URL, private) else g.tabs.load(tab, home)
                }) { Icon(Icons.Rounded.Home, "Home") }
                IconButton(onClick = { nav.go(Screen.Archive) }) { Icon(Icons.Rounded.Inventory2, "Archive") }
            }
            if (top && loading) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp))
        }
    }
}

@Composable
private fun AddressPill(chrome: ChromeState, tab: BrowserTab?, isHome: Boolean, loading: Boolean, private: Boolean, modifier: Modifier) {
    val g = LocalContext.current.graph
    val record = tab?.record?.collectAsState()?.value
    val secure = tab?.secure?.collectAsState()?.value ?: true
    val blocked = g.shield.blockedByTab.collectAsState().value[tab?.id] ?: 0
    val focus = remember { FocusRequester() }
    val ctx = LocalContext.current
    Row(
        modifier.height(46.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .then(if (private) Modifier.border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(16.dp)) else Modifier)
            .clickable(enabled = !chrome.editing) { chrome.editing = true }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (chrome.editing) {
            Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = chrome.query, onValueChange = { chrome.query = it }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { go(chrome, tab, chrome.query.text, private) }),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
            IconButton(onClick = { if (chrome.query.text.isEmpty()) chrome.editing = false else chrome.query = TextFieldValue("") }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, "Clear", modifier = Modifier.size(18.dp))
            }
        } else {
            Box(Modifier.size(30.dp).clip(CircleShape).clickable(enabled = !isHome) { chrome.siteInfoOpen = true }, contentAlignment = Alignment.Center) {
                when {
                    private && isHome -> Icon(Icons.Rounded.VisibilityOff, "Private", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    isHome -> Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    !secure -> Icon(Icons.Rounded.Warning, "Not secure", tint = StateColors.danger, modifier = Modifier.size(18.dp))
                    blocked > 0 -> Box { Icon(Icons.Rounded.Shield, "Protected", tint = StateColors.live, modifier = Modifier.size(20.dp)) }
                    else -> Icon(Icons.Rounded.Lock, "Secure", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (isHome || record == null) (if (private) "Private search or address" else "Search or type address") else record.domain.ifEmpty { record.url },
                    style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (isHome) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (blocked > 0 && !isHome) Pill("$blocked", StateColors.live)
            if (record?.desktopMode == true) { Spacer(Modifier.width(4.dp)); Pill("Desktop", MaterialTheme.colorScheme.primary) }
        }
    }
}

@Composable
private fun TabCounter(count: Int, private: Boolean, onClick: () -> Unit) {
    Box(Modifier.padding(start = 6.dp).size(40.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(24.dp).border(2.dp, if (private) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
            Text(if (count > 99) ":D" else count.toString(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RestoreBanner(n: Int, onRestore: () -> Unit, onPick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$n tabs were open last time. They're saved and sleeping.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onPick) { Text("Choose") }
            TextButton(onClick = onRestore) { Text("Restore") }
        }
    }
}

/** While an archived/suspended tab reloads we show its saved picture, clearly marked. */
@Composable
private fun RestoringOverlay(hash: String?, domain: String, crashed: Boolean, onReload: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Thumbnail(hash, Modifier.fillMaxSize(), fallbackLetter = domain)
        Surface(Modifier.align(Alignment.BottomCenter).padding(20.dp), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 6.dp) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(if (crashed) StateColors.danger else StateColors.archived)
                Spacer(Modifier.width(10.dp))
                Text(if (crashed) "This tab stopped. Saved picture shown." else "Saved picture · loading the live page…", style = MaterialTheme.typography.bodyMedium)
                if (crashed) { Spacer(Modifier.width(8.dp)); Button(onClick = onReload) { Text("Reload") } }
            }
        }
    }
}

@Composable
private fun FindBar(session: GeckoSession, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(text, { text = it; if (it.isNotEmpty()) session.finder.find(it, 0).accept { r -> result = if (r?.found == true) "${r.current}/${r.total}" else "0/0" } },
                singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f).padding(12.dp),
                decorationBox = { inner -> if (text.isEmpty()) Text("Find in page", color = MaterialTheme.colorScheme.onSurfaceVariant); inner() })
            Text(result, style = MaterialTheme.typography.labelMedium)
            IconButton(onClick = { session.finder.find(null, GeckoSession.FINDER_FIND_BACKWARDS).accept { r -> result = "${r?.current}/${r?.total}" } }) { Icon(Icons.Rounded.KeyboardArrowUp, "Previous") }
            IconButton(onClick = { session.finder.find(null, 0).accept { r -> result = "${r?.current}/${r?.total}" } }) { Icon(Icons.Rounded.KeyboardArrowDown, "Next") }
            IconButton(onClick = { session.finder.clear(); onClose() }) { Icon(Icons.Rounded.Close, "Close") }
        }
    }
}

/** Address-bar suggestions: open tabs, history, bookmarks, search suggestions. */
@Composable
private fun SuggestionPanel(chrome: ChromeState, private: Boolean, onGo: (String) -> Unit) {
    val ctx = LocalContext.current
    val g = ctx.graph
    val q = chrome.query.text.trim()
    var history by remember { mutableStateOf<List<HistoryEntity>>(emptyList()) }
    var remote by remember { mutableStateOf<List<String>>(emptyList()) }
    val tabs = g.tabs.tabs.collectAsState().value
    LaunchedEffect(q) {
        if (q.isEmpty()) { history = emptyList(); remote = emptyList(); return@LaunchedEffect }
        delay(120)
        history = g.db.history().suggest("%${q.removePrefix("https://").removePrefix("www.")}%", "%$q%")
        val p = g.settings.current
        if (p.searchSuggestions && !private && q.length >= 2 && UrlTools.parseInput(q) is UrlTools.Input.Search) {
            val engine = g.db.misc().engines().firstOrNull { it.id == p.searchEngineId }
            remote = engine?.suggestUrl?.let { fetchSuggestions(it, q) } ?: emptyList()
        } else remote = emptyList()
    }
    val recentSearches = remember { (ctx.getSharedPreferences("search", 0).getString("recent", "") ?: "").split('\n').filter { it.isNotBlank() } }
    val openTabs = if (q.length < 2) emptyList() else tabs.filter { !it.private && (it.entity.title.contains(q, true) || it.entity.url.contains(q, true)) }.take(3)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)) {
            if (q.isEmpty()) {
                if (recentSearches.isNotEmpty() && !private) { item { SectionTitle("Recent searches") }; items(recentSearches.take(6)) { s -> SuggestionRow(Icons.Rounded.History, s, null) { onGo(s) } } }
            } else {
                item { SuggestionRow(Icons.Rounded.Search, q, if (UrlTools.parseInput(q) is UrlTools.Input.Url) "Open address" else "Search") { onGo(q) } }
                items(openTabs) { t -> SuggestionRow(Icons.Rounded.Tab, t.entity.title, "Switch to tab · ${t.entity.domain}") { chrome.editing = false; g.tabs.select(t.id) } }
                items(history) { h -> SuggestionRow(Icons.Rounded.History, h.title.ifBlank { h.url }, h.url) { onGo(h.url) } }
                items(remote) { s -> SuggestionRow(Icons.Rounded.Search, s, null, fill = { chrome.query = TextFieldValue("$s ", TextRange(s.length + 1)) }) { onGo(s) } }
            }
        }
    }
}

@Composable
private fun SuggestionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String?, fill: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (fill != null) IconButton(onClick = fill, modifier = Modifier.size(32.dp)) { Icon(Icons.AutoMirrored.Rounded.CallMade, "Fill in", modifier = Modifier.size(18.dp)) }
    }
}

private suspend fun fetchSuggestions(template: String, q: String): List<String> = withContext(Dispatchers.IO) {
    runCatching {
        val c = URL(template.replace("%s", URLEncoder.encode(q, "UTF-8"))).openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 3000
        val body = c.inputStream.bufferedReader().use { it.readText() }
        c.disconnect()
        val arr = JSONArray(body).getJSONArray(1)
        (0 until minOf(arr.length(), 6)).map { arr.getString(it) }
    }.getOrDefault(emptyList())
}

@Composable
fun HomePage(chrome: ChromeState, nav: Navigator, private: Boolean) {
    val g = LocalContext.current.graph
    val prefs by g.settings.prefs.collectAsState()
    val quick by g.db.bookmarks().quickAccess().collectAsState(initial = emptyList())
    var top by remember { mutableStateOf<List<HistoryEntity>>(emptyList()) }
    var blockedTotal by remember { mutableStateOf(0L) }
    val tabs by g.tabs.tabs.collectAsState()
    val workspaces by g.db.workspaces().observe().collectAsState(initial = emptyList())
    LaunchedEffect(Unit) { top = g.db.history().topSites(8); blockedTotal = g.db.sites().totalBlocked() }
    val archived = tabs.filter { !it.private && it.entity.state == TabState.ARCHIVED.name }.sortedByDescending { it.entity.lastAccessedAt }
    val accent = MaterialTheme.colorScheme.primary
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.22f), Color.Transparent))).padding(top = 36.dp, bottom = 12.dp, start = 22.dp, end = 22.dp)) {
                    Column {
                        Text(if (private) "Private browsing" else "Browse everything.", style = MaterialTheme.typography.headlineLarge)
                        Text(if (private) "Nothing from these tabs is saved to history or the archive. Your internet provider and the sites you visit can still see your activity."
                            else "Keep only what matters. Restore whenever needed.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(18.dp))
                        Row(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).clickable { chrome.editing = true }.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Text("Search or type address", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
            if (!private) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        workspaces.forEach { w ->
                            val sel = w.id == prefs.workspaceId
                            Box(Modifier.clip(RoundedCornerShape(50)).background(if (sel) Color(w.color).copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { g.scope.launch { g.settings.update { it.copy(workspaceId = w.id) } } }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Dot(Color(w.color)); Spacer(Modifier.width(6.dp)); Text(w.name, style = MaterialTheme.typography.labelLarge) }
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatTile("Blocked", "%,d".format(blockedTotal), StateColors.live, Modifier.weight(1f)) { nav.go(Screen.Filters) }
                        StatTile("Archived", archived.size.toString(), StateColors.archived, Modifier.weight(1f)) { nav.go(Screen.Archive) }
                        StatTile("Sleeping", tabs.count { !it.private && it.entity.state == TabState.SUSPENDED.name }.toString(), StateColors.suspended, Modifier.weight(1f)) { nav.go(Screen.Tabs) }
                    }
                }
                val tiles = quick.map { it.title to it.url } + top.filter { h -> quick.none { it.url == h.url } }.map { it.domain to it.url }
                if (tiles.isNotEmpty()) {
                    item { SectionTitle("Quick access") }
                    item {
                        Column(Modifier.padding(horizontal = 14.dp)) {
                            tiles.take(8).chunked(4).forEach { row ->
                                Row(Modifier.fillMaxWidth()) {
                                    row.forEach { (name, url) ->
                                        Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { go(chrome, g.tabs.selected, url, false) }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            SiteLetter(UrlTools.host(url), 52.dp)
                                            Spacer(Modifier.height(6.dp))
                                            Text(name.removePrefix("www."), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
                if (archived.isNotEmpty()) {
                    item { SectionTitle("Pick up where you left off") }
                    item {
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            archived.take(10).forEach { t ->
                                val e = t.record.collectAsState().value
                                Column(Modifier.width(150.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable { g.tabs.openArchived(t.id) }) {
                                    Thumbnail(e.thumbnailHash, Modifier.fillMaxWidth().height(100.dp), e.domain)
                                    Text(e.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(10.dp))
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(30.dp)) }
            } else {
                item {
                    Card(Modifier.padding(top = 12.dp), padding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
                        Text("Private tabs", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text("• Not added to history, the tab archive or thumbnails\n• Cookies and site data are deleted when you close all private tabs\n• Downloads and bookmarks you make are kept\n• This is not anonymity: your network can still see where you go",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = { g.tabs.closeAllPrivate() }) { Text("Close all private tabs") }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = onClick).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Dot(color); Spacer(Modifier.width(6.dp)); Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.headlineSmall)
    }
}
