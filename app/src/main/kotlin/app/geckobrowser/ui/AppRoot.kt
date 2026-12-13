package app.geckobrowser.ui

import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.core.content.ContextCompat
import app.geckobrowser.MainActivity
import app.geckobrowser.core.UrlTools
import app.geckobrowser.data.BookmarkEntity
import app.geckobrowser.engine.BrowserRequest
import app.geckobrowser.engine.BrowserTab
import app.geckobrowser.engine.HOME_URL
import app.geckobrowser.graph
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import javax.crypto.Cipher

/** App-wide actions shared by menus, keyboard shortcuts and the desktop navigator. */
class AppController(val activity: MainActivity) {
    val nav = Navigator()
    val chrome = ChromeState()
    val g get() = activity.graph
    val pending = mutableStateListOf<BrowserRequest>()
    /** A login the person asked to save while the vault was locked. */
    var pendingLogin: org.mozilla.geckoview.Autocomplete.LoginEntry? = null

    fun perform(action: String): Boolean {
        val t = g.tabs.selected
        when (action) {
            "focus_address" -> { nav.home(); chrome.editing = true }
            "new_tab" -> { nav.home(); g.tabs.newTab(HOME_URL); chrome.editing = true }
            "private_tab" -> { nav.home(); g.tabs.newTab(HOME_URL, private = true) }
            "close_tab" -> t?.let { tt -> g.tabs.confirmIfUnsaved(tt, "close this tab") { g.tabs.close(tt.id) } }
            "reload" -> t?.session?.reload()
            "stop" -> { if (chrome.editing) chrome.editing = false else t?.session?.stop() }
            "back" -> if (!nav.back()) t?.session?.goBack()
            "forward" -> t?.session?.goForward()
            "next_tab", "previous_tab" -> cycleTabs(if (action == "next_tab") 1 else -1)
            "bookmark" -> t?.let { toggleBookmark(it) }
            "find" -> { nav.home(); chrome.findOpen = true }
            "zoom_in" -> t?.let { zoom(it, (it.entity.zoom + 0.1f).coerceAtMost(3f)) }
            "zoom_out" -> t?.let { zoom(it, (it.entity.zoom - 0.1f).coerceAtLeast(0.3f)) }
            "zoom_reset" -> t?.let { zoom(it, 1f) }
            "reopen_closed" -> g.scope.launch { g.tabs.reopenClosed() }
            "history" -> nav.go(Screen.History)
            "downloads" -> nav.go(Screen.Downloads)
            "fullscreen" -> { if (t?.fullscreen?.value == true) t.session?.exitFullScreen() else { chrome.immersive = !chrome.immersive } }
            "reader" -> if (t != null) nav.go(Screen.Reader)
            "desktop_toggle" -> t?.let { g.tabs.setDesktopMode(it, !it.entity.desktopMode) }
            "navigator_toggle" -> g.scope.launch { g.settings.update { it.copy(navigatorEnabled = !it.navigatorEnabled) } }
            else -> return false
        }
        return true
    }

    private fun cycleTabs(dir: Int) {
        val cur = g.tabs.selected ?: return
        val list = if (cur.private) g.tabs.privateTabs() else g.tabs.workspaceTabs(cur.entity.workspaceId).filter { it.entity.state != "ARCHIVED" }
        if (list.size < 2) return
        val i = list.indexOf(cur)
        g.tabs.select(list[(i + dir + list.size) % list.size].id)
    }

    /** Page zoom: CSS zoom applied by the Shield content script, remembered per site. */
    fun zoom(t: BrowserTab, z: Float) {
        val v = (Math.round(z * 10) / 10f)
        g.tabs.update(t) { it.copy(zoom = v) }
        t.session?.let { g.shield.postToPage(it, JSONObject().put("type", "zoom").put("value", v.toDouble())) }
        val d = t.entity.domain
        if (d.isNotEmpty() && !t.private) g.scope.launch {
            val cur = g.db.sites().get(d) ?: app.geckobrowser.data.SitePrefEntity(d)
            g.db.sites().upsert(cur.copy(zoom = if (v == 1f) null else v)); g.invalidateSite(d)
        }
        g.toast("Zoom ${(v * 100).toInt()}%")
    }

    fun toggleBookmark(t: BrowserTab) = g.scope.launch {
        val key = UrlTools.duplicateKey(t.entity.url)
        val existing = g.db.bookmarks().byKey(key)
        if (existing != null) { g.db.bookmarks().delete(existing.id); g.toast("Bookmark removed") }
        else {
            g.db.bookmarks().upsert(BookmarkEntity(UUID.randomUUID().toString(), t.entity.url, t.entity.title, key, null, createdAt = System.currentTimeMillis()))
            g.toast("Bookmarked")
        }
    }

    fun share(url: String, title: String) {
        val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT, url).putExtra(android.content.Intent.EXTRA_SUBJECT, title)
        activity.startActivity(android.content.Intent.createChooser(i, "Share"))
    }

    fun copy(label: String, text: String) {
        val cm = activity.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    }

    /** Biometric check with a Keystore cipher (vault). */
    fun biometric(title: String, cipher: Cipher, onOk: (Cipher) -> Unit) {
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { result.cryptoObject?.cipher?.let(onOk) }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) g.toast(errString.toString()) }
        })
        val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).setNegativeButtonText("Use master password")
            .setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG).build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }
}

val LocalController = androidx.compose.runtime.staticCompositionLocalOf<AppController> { error("No controller") }

@Composable
fun AppRoot(c: AppController) = androidx.compose.runtime.CompositionLocalProvider(LocalController provides c) { AppRootInner(c) }

@Composable
private fun AppRootInner(c: AppController) {
    val ctx = LocalContext.current
    val g = ctx.graph
    val prefs by g.settings.prefs.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        g.tabs.requests.collect { r ->
            when (r) {
                is BrowserRequest.Toast -> launch {
                    val res = snackbar.showSnackbar(r.text, r.action, withDismissAction = r.action == null, duration = if (r.action != null) SnackbarDuration.Long else SnackbarDuration.Short)
                    if (res == SnackbarResult.ActionPerformed) r.onAction?.invoke()
                }
                is BrowserRequest.ExternalApp -> c.pending.add(r)
                else -> c.pending.add(r)
            }
        }
    }
    LaunchedEffect(Unit) { g.addons.openTab = { url -> c.nav.home(); g.tabs.newTab(url) } }

    BackHandler(enabled = c.nav.stack.isNotEmpty()) { c.nav.back() }

    BrowserTheme(prefs) {
        Box(Modifier.fillMaxSize()) {
            BrowserScreen(c.nav, c.chrome)
            val top = c.nav.top
            AnimatedContent(
                targetState = top,
                transitionSpec = {
                    if (prefs.reduceMotion) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    else (slideInHorizontally(tween(260)) { it / 6 } + fadeIn(tween(200))) togetherWith fadeOut(tween(150))
                },
                label = "screens",
            ) { s -> if (s != null) ScreenHost(s, c) }
            RequestHost(c)
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp))
        }
    }
}

@Composable
private fun ScreenHost(s: Screen, c: AppController) {
    val back: () -> Unit = { c.nav.back() }
    when (s) {
        Screen.Tabs -> TabsScreen(c)
        Screen.Archive -> ArchiveScreen(c)
        Screen.Bookmarks -> BookmarksScreen(c)
        Screen.History -> HistoryScreen(c)
        Screen.Downloads -> DownloadsScreen(c)
        Screen.RecentlyClosed -> RecentlyClosedScreen(c)
        is Screen.OfflineCopy -> SavedCopyScreen(c, s.snapshotId)
        Screen.SavedCopies -> SavedCopiesScreen(c)
        Screen.Autofill -> AutofillScreen(c)
        Screen.Settings -> SettingsScreen(c)
        is Screen.SettingsPage -> SettingsPageScreen(c, s.page)
        Screen.Storage -> StorageScreen(c)
        Screen.NuclearClear -> NuclearClearScreen(c)
        Screen.SitePermissions -> SitePermissionsScreen(c)
        Screen.Filters -> FiltersScreen(c)
        Screen.Workspaces -> WorkspacesScreen(c)
        Screen.About -> AboutScreen(c)
        Screen.Vault -> VaultScreen(c)
        Screen.Addons -> AddonsScreen(c)
        Screen.Market -> MarketScreen(c)
        Screen.UserScripts -> UserScriptsScreen(c)
        is Screen.ScriptEditor -> ScriptEditorScreen(c, s.id)
        Screen.DevTools -> DevToolsScreen(c)
        Screen.Resources -> ResourcesScreen(c)
        Screen.Reader -> ReaderScreen(c)
        Screen.Import -> ImportScreen(c)
        Screen.Export -> ExportScreen(c)
    }
}
