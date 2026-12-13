package app.geckobrowser.ui

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.geckobrowser.data.SitePrefEntity
import app.geckobrowser.engine.BrowserTab
import app.geckobrowser.engine.HOME_URL
import app.geckobrowser.graph
import kotlinx.coroutines.launch
import org.mozilla.geckoview.PanZoomController
import org.mozilla.geckoview.ScreenLength
import kotlin.math.roundToInt

/** Scrim + rounded sheet that slides from the bottom. Used for the menu and site info. */
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)) {
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 640.dp)
                .clickable(remember { MutableInteractionSource() }, null) { },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 6.dp,
        ) {
            Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.outlineVariant))
                }
                content()
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun GridItem(icon: ImageVector, label: String, modifier: Modifier, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Grid(items: List<Triple<ImageVector, String, () -> Unit>>) {
    Column(Modifier.padding(horizontal = 10.dp)) {
        items.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { (icon, label, action) -> GridItem(icon, label, Modifier.weight(1f), onClick = action) }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun MainMenu(chrome: ChromeState, nav: Navigator, tab: BrowserTab?, onDismiss: () -> Unit) {
    val c = LocalController.current
    val g = LocalContext.current.graph
    val record = tab?.record?.collectAsState()?.value
    val isHome = record?.url == HOME_URL || record == null
    val bookmarked by (if (record != null) g.db.bookmarks().observeByKey(record.dupKey) else kotlinx.coroutines.flow.flowOf(null)).collectAsState(initial = null)
    val boosted = tab?.boosted?.collectAsState()?.value ?: false
    val prefs by g.settings.prefs.collectAsState()
    val scriptCmds = g.shield.menusByTab.collectAsState().value[tab?.id]?.size ?: 0
    fun act(f: () -> Unit): () -> Unit = { onDismiss(); f() }
    Sheet(onDismiss) {
        if (!isHome && record != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                SiteLetter(record.domain, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(record.title.ifBlank { record.domain }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(record.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { tab.let { c.toggleBookmark(it) } }) {
                    Icon(if (bookmarked != null) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, "Bookmark", tint = if (bookmarked != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = act { c.share(record.url, record.title) }) { Icon(Icons.Rounded.Share, "Share") }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { c.zoom(tab, record.zoom - 0.1f) }) { Icon(Icons.Rounded.ZoomOut, "Zoom out") }
                Text("${(record.zoom * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, modifier = Modifier.clickable { c.zoom(tab, 1f) })
                IconButton(onClick = { c.zoom(tab, record.zoom + 0.1f) }) { Icon(Icons.Rounded.ZoomIn, "Zoom in") }
                Spacer(Modifier.weight(1f))
                Pill(if (record.desktopMode) "Desktop site" else "Mobile site", MaterialTheme.colorScheme.primary, Modifier.clickable { g.tabs.setDesktopMode(tab, !record.desktopMode) })
            }
            Divider()
        }
        Grid(buildList {
            add(Triple(Icons.Rounded.Add, "New tab", act { g.tabs.newTab(HOME_URL); chrome.editing = true }))
            add(Triple(Icons.Rounded.VisibilityOff, "Private tab", act { g.tabs.newTab(HOME_URL, private = true) }))
            add(Triple(Icons.Rounded.Inventory2, "Archive", act { nav.go(Screen.Archive) }))
            add(Triple(Icons.Rounded.Bookmarks, "Bookmarks", act { nav.go(Screen.Bookmarks) }))
            add(Triple(Icons.Rounded.History, "History", act { nav.go(Screen.History) }))
            add(Triple(Icons.Rounded.Download, "Downloads", act { nav.go(Screen.Downloads) }))
            add(Triple(Icons.Rounded.Restore, "Recently closed", act { nav.go(Screen.RecentlyClosed) }))
            add(Triple(Icons.Rounded.Inventory2, "Saved copies", act { nav.go(Screen.SavedCopies) }))
            add(Triple(Icons.Rounded.Password, "Passwords", act { nav.go(Screen.Vault) }))
            if (!isHome && tab != null) {
                add(Triple(Icons.Rounded.FindInPage, "Find in page", act { chrome.findOpen = true }))
                add(Triple(Icons.AutoMirrored.Rounded.MenuBook, "Reader", act { nav.go(Screen.Reader) }))
                add(Triple(Icons.Rounded.Save, "Save offline", act { chrome.saveSheetOpen = true }))
                add(Triple(Icons.Rounded.Speed, "Tab priority", act { chrome.prioritySheetOpen = true }))
                add(Triple(Icons.Rounded.Code, if (scriptCmds > 0) "Scripts ($scriptCmds)" else "Userscripts", act { chrome.scriptsSheetOpen = true }))
                add(Triple(Icons.Rounded.Bolt, if (boosted) "Unboost" else "Boost tab", act { g.tabs.setBoost(tab, !boosted); g.toast(if (!boosted) "This tab gets priority and won't be suspended" else "Boost off") }))
                add(Triple(Icons.Rounded.Bedtime, "Sleep tab", act { g.tabs.confirmIfUnsaved(tab, "put this tab to sleep") { g.scope.launch { g.tabs.suspendTab(tab); g.toast("Tab is sleeping. Tap it to wake.") } } }))
                add(Triple(Icons.Rounded.Inventory2, "Archive tab", act { g.tabs.confirmIfUnsaved(tab, "archive this tab") { g.scope.launch { g.tabs.archiveTab(tab) } } }))
                add(Triple(Icons.Rounded.PushPin, if (record?.isPinned == true) "Unpin" else "Pin tab", act { g.tabs.togglePin(tab) }))
                add(Triple(Icons.Rounded.Shield, "Protect tab", act { g.tabs.toggleProtect(tab); g.toast(if (tab.entity.isProtected) "Protected: never suspended or archived" else "Protection off") }))
                add(Triple(Icons.Rounded.Code, "Dev tools", act { nav.go(Screen.DevTools) }))
                add(Triple(Icons.AutoMirrored.Rounded.OpenInNew, "Open in app", act {
                    runCatching { g.context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(tab.entity.url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }))
            }
            add(Triple(Icons.Rounded.Extension, "Add-ons", act { nav.go(Screen.Addons) }))
            add(Triple(Icons.Rounded.Speed, "Task manager", act { nav.go(Screen.Resources) }))
            add(Triple(Icons.Rounded.SwapHoriz, "Import / export", act { nav.go(Screen.Import) }))
            add(Triple(Icons.Rounded.Computer, if (prefs.navigatorEnabled) "Hide navigator" else "Show navigator", act { c.perform("navigator_toggle") }))
            add(Triple(Icons.Rounded.DeleteForever, "Nuclear clear", act { nav.go(Screen.NuclearClear) }))
            add(Triple(Icons.Rounded.Settings, "Settings", act { nav.go(Screen.Settings) }))
        })
        // Toolbar buttons from installed extensions (browser actions)
        val actions by g.addons.actions.collectAsState()
        val exts by g.addons.extensions.collectAsState()
        val withActions = exts.filter { actions.containsKey(it.id) }
        if (withActions.isNotEmpty()) {
            SectionTitle("Extensions")
            Grid(withActions.map { e -> Triple(Icons.Rounded.Extension, e.metaData.name ?: e.id, act { g.addons.clickAction(e) }) })
        }
    }
}

@Composable
fun SiteInfoSheet(tab: BrowserTab, nav: Navigator, onDismiss: () -> Unit) {
    val g = LocalContext.current.graph
    val record by tab.record.collectAsState()
    val secure by tab.secure.collectAsState()
    val issuer by tab.certificateHost.collectAsState()
    val blocked = g.shield.blockedByTab.collectAsState().value[tab.id] ?: 0
    var pref by remember { mutableStateOf<SitePrefEntity?>(null) }
    val domain = record.domain
    LaunchedEffect(domain) { pref = g.db.sites().get(domain) }
    fun save(f: (SitePrefEntity) -> SitePrefEntity) = g.scope.launch {
        val n = f(pref ?: SitePrefEntity(domain)); g.db.sites().upsert(n); pref = n; g.invalidateSite(domain); g.refreshSiteFlags()
    }
    Sheet(onDismiss) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background((if (secure) StateColors.live else StateColors.danger).copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(if (secure) Icons.Rounded.Lock else Icons.Rounded.Warning, null, tint = if (secure) StateColors.live else StateColors.danger)
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(domain, style = MaterialTheme.typography.titleMedium)
                Text(if (secure) "Connection is secure" + (if (issuer.isNotBlank()) " · $issuer" else "") else "Connection is not secure. Don't enter passwords or card details.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Card {
            SwitchRow("Shield on this site", pref?.filtering != false, "$blocked ads and trackers blocked on this page", Icons.Rounded.Shield) { on ->
                save { it.copy(filtering = if (on) null else false) }; tab.session?.reload()
            }
            Divider()
            SwitchRow("JavaScript", pref?.javascript != false, null, Icons.Rounded.Code) { on -> save { it.copy(javascript = if (on) null else false) }; g.tabs.setJavascript(tab, on) }
            Divider()
            SwitchRow("Desktop site", record.desktopMode, "Remembered for this site", Icons.Rounded.Computer) { on -> save { it.copy(desktopMode = on) }; g.tabs.setDesktopMode(tab, on) }
            Divider()
            SwitchRow("Pop-ups", pref?.popups == true, null, Icons.AutoMirrored.Rounded.OpenInNew) { on -> save { it.copy(popups = if (on) true else null) } }
        }
        Card {
            Row2("Site permissions", "Camera, location, notifications…", Icons.Rounded.Tune, onClick = { onDismiss(); nav.go(Screen.SitePermissions) })
            Divider()
            Row2("Clear data for this site", "Cookies, storage and history of $domain", Icons.Rounded.Delete, iconTint = StateColors.danger, onClick = {
                onDismiss(); g.scope.launch { g.data.clearSite(UrlTools2.base(record.url)); g.toast("Cleared $domain"); tab.session?.reload() }
            })
        }
    }
}

internal object UrlTools2 { fun base(url: String) = app.geckobrowser.core.UrlTools.baseDomain(url) }

@Composable
fun ImmersiveExit(onExit: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.TopEnd) {
        Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.45f), modifier = Modifier.size(40.dp).clickable(onClick = onExit)) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.FullscreenExit, "Exit full screen", tint = Color.White) }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Desktop Touch Navigator + virtual mouse
// ------------------------------------------------------------------------------------------------

/**
 * Floating control panel for desktop-mode pages. Drag it anywhere; it remembers its place.
 * "Pointer" turns the page into a touchpad: drag to move the cursor, tap to click, long-press to right-click,
 * two-finger drag to scroll. Events are real mouse MotionEvents sent to Gecko.
 */
@Composable
fun DesktopControls(chrome: ChromeState, tab: BrowserTab?) {
    val g = LocalContext.current.graph
    val c = LocalController.current
    val prefs by g.settings.prefs.collectAsState()
    val density = LocalDensity.current
    var expanded by remember { mutableStateOf(true) }
    var mouse by remember { mutableStateOf(false) }
    var dragLock by remember { mutableStateOf(false) }
    var hidden by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        val touch = prefs.touchFriendlyNavigator
        val scale = prefs.navigatorSize * (if (touch) 1.25f else 1f)
        val panelW = with(density) { (56.dp * scale).toPx() }
        var x by remember { mutableFloatStateOf(if (prefs.navigatorX < 0) w - panelW - with(density) { 8.dp.toPx() } else prefs.navigatorX * w) }
        var y by remember { mutableFloatStateOf(prefs.navigatorY * h) }

        if (mouse && !touch && tab?.session != null) VirtualMouse(chrome, prefs.mouseSpeed, dragLock)

        if (hidden) {
            // A small handle at the screen edge brings the navigator back.
            Box(Modifier.align(Alignment.CenterEnd).size(14.dp, 72.dp).clip(RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)).clickable { hidden = false })
            return@BoxWithConstraints
        }

        Surface(
            Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }.alpha(prefs.navigatorOpacity).shadow(10.dp, RoundedCornerShape(20.dp))
                .pointerInput(Unit) {
                    detectDragGestures(onDragEnd = {
                        g.scope.launch { g.settings.update { it.copy(navigatorX = (x / w).coerceIn(0f, 1f), navigatorY = (y / h).coerceIn(0f, 0.95f)) } }
                    }) { change, d -> change.consume(); x = (x + d.x).coerceIn(0f, w - panelW); y = (y + d.y).coerceIn(0f, h - 80f) }
                },
            shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        ) {
            Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                NavBtn(Icons.Rounded.OpenWith, if (expanded) "Collapse" else "Expand", scale) { expanded = !expanded }
                if (expanded) {
                    val s = tab?.session
                    NavBtn(Icons.Rounded.KeyboardArrowUp, "Scroll up", scale) { s?.panZoomController?.scrollBy(ScreenLength.zero(), ScreenLength.fromVisualViewportHeight(-0.8), PanZoomController.SCROLL_BEHAVIOR_SMOOTH) }
                    NavBtn(Icons.Rounded.KeyboardArrowDown, "Scroll down", scale) { s?.panZoomController?.scrollBy(ScreenLength.zero(), ScreenLength.fromVisualViewportHeight(0.8), PanZoomController.SCROLL_BEHAVIOR_SMOOTH) }
                    NavBtn(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Scroll left", scale) { s?.panZoomController?.scrollBy(ScreenLength.fromVisualViewportWidth(-0.6), ScreenLength.zero(), PanZoomController.SCROLL_BEHAVIOR_SMOOTH) }
                    NavBtn(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Scroll right", scale) { s?.panZoomController?.scrollBy(ScreenLength.fromVisualViewportWidth(0.6), ScreenLength.zero(), PanZoomController.SCROLL_BEHAVIOR_SMOOTH) }
                    NavBtn(Icons.Rounded.ZoomIn, "Zoom in", scale) { tab?.let { c.zoom(it, it.entity.zoom + 0.1f) } }
                    NavBtn(Icons.Rounded.ZoomOut, "Zoom out", scale) { tab?.let { c.zoom(it, it.entity.zoom - 0.1f) } }
                    if (!touch) NavBtn(Icons.Rounded.Mouse, if (mouse) "Pointer off" else "Pointer", scale, active = mouse) { mouse = !mouse }
                    if (!touch && mouse) NavBtn(Icons.Rounded.PanTool, if (dragLock) "Drag/select off" else "Drag/select", scale, active = dragLock) { dragLock = !dragLock }
                    NavBtn(Icons.Rounded.Keyboard, "Keyboard", scale) {
                        chrome.geckoView?.let { v -> v.requestFocus(); v.context.getSystemService(InputMethodManager::class.java)?.showSoftInput(v, 0) }
                    }
                    NavBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back", scale) { s?.goBack() }
                    NavBtn(Icons.AutoMirrored.Rounded.ArrowForward, "Forward", scale) { s?.goForward() }
                    NavBtn(Icons.Rounded.Refresh, "Reload", scale) { s?.reload() }
                    NavBtn(Icons.Rounded.VisibilityOff, "Hide navigator", scale) { hidden = true; mouse = false }
                }
            }
        }
    }
}

@Composable
private fun NavBtn(icon: ImageVector, label: String, scale: Float, active: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.size(48.dp * scale).clip(RoundedCornerShape(14.dp)).background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp * scale))
    }
}

@Composable
private fun VirtualMouse(chrome: ChromeState, speed: Float, dragLock: Boolean) {
    val view = chrome.geckoView ?: return
    var pos by remember { mutableStateOf(Offset(view.width / 2f, view.height / 3f)) }
    val pzc = { view.session?.panZoomController }
    fun send(action: Int, buttons: Int, p: Offset, scrollY: Float = 0f, scrollX: Float = 0f) {
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { x = p.x; y = p.y; pressure = if (buttons != 0) 1f else 0f; size = 1f; if (scrollY != 0f) setAxisValue(MotionEvent.AXIS_VSCROLL, scrollY); if (scrollX != 0f) setAxisValue(MotionEvent.AXIS_HSCROLL, scrollX) })
        val ev = MotionEvent.obtain(now, now, action, 1, props, coords, 0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        when (action) {
            MotionEvent.ACTION_HOVER_MOVE -> pzc()?.onMouseEvent(ev)
            MotionEvent.ACTION_SCROLL -> pzc()?.onMotionEvent(ev)
            else -> pzc()?.onTouchEvent(ev)
        }
        ev.recycle()
    }
    fun click(button: Int) {
        send(MotionEvent.ACTION_DOWN, button, pos); send(MotionEvent.ACTION_UP, 0, pos)
    }
    Box(Modifier.fillMaxSize()
        .pointerInput(Unit) {
            detectTapGestures(onTap = { click(MotionEvent.BUTTON_PRIMARY) }, onLongPress = { click(MotionEvent.BUTTON_SECONDARY) }, onDoubleTap = { click(MotionEvent.BUTTON_PRIMARY); click(MotionEvent.BUTTON_PRIMARY) })
        }
        .pointerInput(dragLock) {
            awaitPointerEventScope {
                var travel = 0f
                var holding = false
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.changes.any { it.pressed && !it.previousPressed }) travel = 0f
                    if (holding && e.changes.none { it.pressed }) { send(MotionEvent.ACTION_UP, 0, pos); holding = false }
                    val pressed = e.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        val dy = pressed.map { it.position.y - it.previousPosition.y }.average().toFloat()
                        val dx = pressed.map { it.position.x - it.previousPosition.x }.average().toFloat()
                        if (dy != 0f || dx != 0f) send(MotionEvent.ACTION_SCROLL, 0, pos, scrollY = dy / 40f, scrollX = -dx / 40f)
                        pressed.forEach { it.consume() }
                    } else if (pressed.size == 1) {
                        val ch = pressed[0]
                        val d = ch.position - ch.previousPosition
                        travel += d.getDistance()
                        if (travel > 12f) ch.consume() // a drag is not a click
                        if (d != Offset.Zero) {
                            // Drag/select mode: the button stays pressed while the finger moves (selects text, drags items).
                            if (dragLock && travel > 12f && !holding) { send(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_PRIMARY, pos); holding = true }
                            pos = Offset((pos.x + d.x * speed).coerceIn(0f, view.width.toFloat()), (pos.y + d.y * speed).coerceIn(0f, view.height.toFloat()))
                            send(if (holding) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_HOVER_MOVE, if (holding) MotionEvent.BUTTON_PRIMARY else 0, pos)
                        }
                    }
                }
            }
        }
    ) {
        val density = LocalDensity.current
        Box(Modifier.offset { IntOffset(pos.x.roundToInt(), pos.y.roundToInt()) }) {
            Box(Modifier.size(with(density) { 18.dp }).clip(CircleShape).background(Color.White.copy(alpha = 0.9f)).padding(3.dp)) {
                Box(Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            }
        }
        Text(if (dragLock) "Drag/select · move a finger to select text or drag; lift to let go" else "Pointer mode · drag to move, tap to click, double-tap to double-click, hold to right-click, two fingers to scroll",
            style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.TopCenter).padding(8.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 6.dp))
    }
}
