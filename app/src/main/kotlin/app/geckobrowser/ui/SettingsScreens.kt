package app.geckobrowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geckobrowser.BuildConfig
import app.geckobrowser.core.CompressionProfile
import app.geckobrowser.core.FilterCategory
import app.geckobrowser.core.PerformanceProfile
import app.geckobrowser.core.StoragePlanner
import app.geckobrowser.data.Prefs
import app.geckobrowser.data.SearchEngineEntity
import app.geckobrowser.data.WorkspaceEntity
import app.geckobrowser.engine.ClearItem
import app.geckobrowser.engine.StorageReport
import app.geckobrowser.engine.await
import app.geckobrowser.graph
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.StorageController
import java.util.UUID

/** Small helper so every settings row writes through the same store. */
@Composable
private fun rememberPrefs(): Pair<Prefs, ((Prefs) -> Prefs) -> Unit> {
    val g = LocalContext.current.graph
    val p by g.settings.prefs.collectAsState()
    return p to { f -> g.scope.launch { g.settings.update(f) } }
}

@Composable
fun SettingsScreen(c: AppController) {
    Page("Settings", { c.nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Card {
                Row2("General", "Home page, start-up, search", Icons.Rounded.Tune, onClick = { c.nav.go(Screen.SettingsPage("general")) })
                Divider()
                Row2("Appearance", "Theme, accent colour, layout, text size", Icons.Rounded.Palette, onClick = { c.nav.go(Screen.SettingsPage("appearance")) })
                Divider()
                Row2("Search engines", "Choose or add your own", Icons.Rounded.Search, onClick = { c.nav.go(Screen.SettingsPage("search")) })
            }
            Card {
                Row2("Tabs & memory", "Sleep, archive, limits, performance profile", Icons.Rounded.Tab, onClick = { c.nav.go(Screen.SettingsPage("tabs")) })
                Divider()
                Row2("Storage", "See what uses space and set limits", Icons.Rounded.Storage, onClick = { c.nav.go(Screen.Storage) })
                Divider()
                Row2("Workspaces", "Personal, work, school… with isolated cookies", Icons.Rounded.Workspaces, onClick = { c.nav.go(Screen.Workspaces) })
            }
            Card {
                Row2("Privacy & Shield", "Ads, trackers, HTTPS-only, cookies", Icons.Rounded.Shield, iconTint = StateColors.live, onClick = { c.nav.go(Screen.SettingsPage("privacy")) })
                Divider()
                Row2("Filter lists", "EasyList, EasyPrivacy, custom rules, blocked log", Icons.Rounded.Block, iconTint = StateColors.live, onClick = { c.nav.go(Screen.Filters) })
                Divider()
                Row2("Site permissions", "Camera, location, notifications per site", Icons.Rounded.Lock, onClick = { c.nav.go(Screen.SitePermissions) })
                Divider()
                Row2("Passwords", "Encrypted vault and autofill", Icons.Rounded.Password, onClick = { c.nav.go(Screen.SettingsPage("security")) })
            }
            Card {
                Row2("Desktop mode", "Navigator, pointer, zoom, keyboard shortcuts", Icons.Rounded.Computer, onClick = { c.nav.go(Screen.SettingsPage("desktop")) })
                Divider()
                Row2("Reader", "Font, spacing, colours", Icons.AutoMirrored.Rounded.MenuBook, onClick = { c.nav.go(Screen.SettingsPage("reader")) })
                Divider()
                Row2("Downloads", "Location and safety", Icons.Rounded.Download, onClick = { c.nav.go(Screen.SettingsPage("downloads")) })
            }
            Card {
                Row2("Add-ons", "Extensions, userscripts and your market", Icons.Rounded.Extension, onClick = { c.nav.go(Screen.Addons) })
                Divider()
                Row2("Developer", "Dev tools, remote debugging, console", Icons.Rounded.Code, onClick = { c.nav.go(Screen.SettingsPage("developer")) })
                Divider()
                Row2("Import & export", "Move bookmarks, tabs and sessions", Icons.Rounded.SwapHoriz, onClick = { c.nav.go(Screen.Import) })
                Divider()
                Row2("Task manager", "Memory, CPU and network use", Icons.Rounded.Speed, onClick = { c.nav.go(Screen.Resources) })
            }
            Card {
                Row2("Nuclear clear", "Wipe browsing data or reset everything", Icons.Rounded.DeleteForever, iconTint = StateColors.danger, onClick = { c.nav.go(Screen.NuclearClear) })
                Divider()
                Row2("About", "Version, engine, licences, limitations", Icons.Rounded.Info, onClick = { c.nav.go(Screen.About) })
            }
        }
    }
}

@Composable
fun SettingsPageScreen(c: AppController, page: String) {
    val (p, set) = rememberPrefs()
    val g = LocalContext.current.graph
    val title = mapOf("general" to "General", "appearance" to "Appearance", "search" to "Search engines", "tabs" to "Tabs & memory", "privacy" to "Privacy & Shield",
        "security" to "Passwords", "desktop" to "Desktop mode", "reader" to "Reader", "downloads" to "Downloads", "developer" to "Developer", "shortcuts" to "Keyboard shortcuts")[page] ?: page
    Page(title, { c.nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            when (page) {
                "general" -> {
                    SectionTitle("Start-up")
                    Card { ChoiceRows(listOf("restore" to "Continue where I left off", "home" to "Open a new tab page", "last" to "Show my last tab only"), p.startup) { v -> set { it.copy(startup = v) } } }
                    SectionTitle("Home page")
                    Card {
                        ChoiceRows(listOf("home" to "Gecko Browser home", "custom" to "A web page"), if (p.homepage == "home") "home" else "custom") { v -> set { it.copy(homepage = if (v == "home") "home" else "https://duckduckgo.com") } }
                        if (p.homepage != "home") { var v by remember { mutableStateOf(p.homepage) }
                            OutlinedTextField(v, { v = it; set { pr -> pr.copy(homepage = it.trim()) } }, label = { Text("Home page address") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(16.dp)) }
                    }
                    SectionTitle("Address bar")
                    Card {
                        SwitchRow("Search suggestions", p.searchSuggestions, "Sent to your search engine as you type (never in private tabs)") { v -> set { it.copy(searchSuggestions = v) } }
                        Divider()
                        Row2("Search engine", null, Icons.Rounded.Search, onClick = { c.nav.go(Screen.SettingsPage("search")) })
                    }
                }
                "appearance" -> {
                    SectionTitle("Theme")
                    Card { ChoiceRows(listOf("system" to "Follow system", "light" to "Light", "dark" to "Dark"), p.theme) { v -> set { it.copy(theme = v) } } }
                    SectionTitle("Accent colour")
                    Card(padding = PaddingValues(16.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Accents.forEach { a -> Box(Modifier.size(34.dp).clip(CircleShape).background(Color(a)).then(if (p.accent == a) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier).clickable { set { it.copy(accent = a) } }) }
                        }
                    }
                    SectionTitle("Layout")
                    Card {
                        SwitchRow("Toolbar at the bottom", p.toolbarBottom, "Easier to reach with one hand") { v -> set { it.copy(toolbarBottom = v) } }
                        Divider()
                        SwitchRow("Compact toolbar", p.layout == "compact", "Hides the second row of buttons") { v -> set { it.copy(layout = if (v) "compact" else "standard") } }
                        Divider()
                        SwitchRow("Reduce motion", p.reduceMotion, "Turns off animations") { v -> set { it.copy(reduceMotion = v) } }
                        Divider()
                        SwitchRow("High contrast", p.highContrast, null) { v -> set { it.copy(highContrast = v) } }
                        Divider()
                        SliderRow("Web page text size", p.fontScale, 0.8f..2f, 11, { "${(it * 100).toInt()}%" }) { v -> set { it.copy(fontScale = v) } }
                    }
                }
                "search" -> SearchEnginesPage(p, set)
                "tabs" -> {
                    SectionTitle("Performance profile")
                    Card {
                        ChoiceRows(listOf(
                            PerformanceProfile.POWER_SAVER.name to "Power saver · 2 live tabs, sleep after 15 min",
                            PerformanceProfile.BALANCED.name to "Balanced · 3 live tabs, sleep after 1 h",
                            PerformanceProfile.PERFORMANCE.name to "Performance · more live tabs, slower to sleep",
                        ), p.profile) { v -> set { it.withProfile(PerformanceProfile.valueOf(v)) } }
                    }
                    SectionTitle("Automatic sleep and archive")
                    Card {
                        SwitchRow("Put inactive tabs to sleep", p.autoSuspend, "Frees memory; the page reloads when you return") { v -> set { it.copy(autoSuspend = v) } }
                        SliderRow("Sleep after", p.suspendAfterMin.toFloat(), 5f..240f, 0, { "${it.toInt()} min" }) { v -> set { it.copy(suspendAfterMin = v.toInt()) } }
                        Divider()
                        SwitchRow("Archive old tabs", p.autoArchive, "Keeps a picture and the page text, uses almost no memory") { v -> set { it.copy(autoArchive = v) } }
                        SliderRow("Archive after", p.archiveAfterMin / 60f, 1f..168f, 0, { "${it.toInt()} h" }) { v -> set { it.copy(archiveAfterMin = (v * 60).toInt()) } }
                        Divider()
                        SliderRow("Live tabs at most", p.maxLiveTabs.toFloat(), 1f..10f, 8, { "${it.toInt()}" }) { v -> set { it.copy(maxLiveTabs = v.toInt()) } }
                        SliderRow("Move to deep storage after", p.deepStorageDays.toFloat(), 1f..60f, 0, { "${it.toInt()} days" }) { v -> set { it.copy(deepStorageDays = v.toInt()) } }
                    }
                    SectionTitle("When a tab sleeps or is archived, keep")
                    Card { ChoiceRows(listOf("visual" to "A picture (small)", "reader" to "A reader copy with text and pictures (small, searchable)", "offline" to "An offline PDF copy (bigger)", "both" to "Picture and PDF", "none" to "Nothing but the link and text"), p.snapshotMode) { v -> set { it.copy(snapshotMode = v) } } }
                    SectionTitle("Battery and safety")
                    Card {
                        SwitchRow("Save battery", p.batteryAware, "When the battery is at 20% or Battery Saver is on, tabs sleep twice as soon and one fewer tab stays live") { v -> set { it.copy(batteryAware = v) } }
                        Divider()
                        SwitchRow("Ask before losing typed text", p.warnUnsavedForms, "When you sleep, archive or close a tab with a half-filled form") { v -> set { it.copy(warnUnsavedForms = v) } }
                    }
                    SectionTitle("Other")
                    Card {
                        SwitchRow("Group tabs by site", p.autoGroupByDomain, null) { v -> set { it.copy(autoGroupByDomain = v) } }
                        Divider()
                        SwitchRow("Warn about duplicate tabs", p.closeDuplicatePrompt, null) { v -> set { it.copy(closeDuplicatePrompt = v) } }
                    }
                    Text("Tabs that are pinned, protected, boosted, playing audio, downloading or holding unsent form text are never put to sleep automatically. Private tabs are never archived.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
                }
                "privacy" -> {
                    SectionTitle("Shield")
                    Card {
                        SwitchRow("Block ads", p.adBlock, "EasyList") { v -> set { it.copy(adBlock = v) } }; Divider()
                        SwitchRow("Block trackers", p.trackerBlock, "EasyPrivacy, Peter Lowe's list") { v -> set { it.copy(trackerBlock = v) } }; Divider()
                        SwitchRow("Block malicious sites", p.blockMalware, "URLhaus + Safe Browsing") { v -> set { it.copy(blockMalware = v) } }; Divider()
                        SwitchRow("Block social trackers", p.blockSocial, "Like and share buttons that follow you") { v -> set { it.copy(blockSocial = v) } }; Divider()
                        SwitchRow("Hide cookie banners and annoyances", p.blockAnnoyances, "May break some sites") { v -> set { it.copy(blockAnnoyances = v) } }
                    }
                    SectionTitle("Engine protection")
                    Card { ChoiceRows(listOf("strict" to "Strict tracking protection", "standard" to "Standard", "off" to "Off"), p.geckoTrackingProtection) { v -> set { it.copy(geckoTrackingProtection = v) } } }
                    SectionTitle("Cookies")
                    Card { ChoiceRows(listOf("isolate" to "Isolate cookies per site (recommended)", "nothirdparty" to "Block third-party cookies", "all" to "Allow all", "none" to "Block all (breaks sign-in)"), p.cookiePolicy) { v -> set { it.copy(cookiePolicy = v) } } }
                    SectionTitle("Connection and data")
                    Card {
                        SwitchRow("HTTPS-only mode", p.httpsOnly, "Upgrades every site to a secure connection") { v -> set { it.copy(httpsOnly = v) } }; Divider()
                        SwitchRow("Tell sites not to sell my data", p.globalPrivacyControl, "Global Privacy Control") { v -> set { it.copy(globalPrivacyControl = v) } }; Divider()
                        SwitchRow("Remove tracking from links", p.stripTrackingParams, "utm_, fbclid, gclid and similar") { v -> set { it.copy(stripTrackingParams = v) } }; Divider()
                        SwitchRow("Safe Browsing", p.safeBrowsing, "Warns about phishing and malware") { v -> set { it.copy(safeBrowsing = v) } }; Divider()
                        SwitchRow("JavaScript", p.javascript, "Turning it off breaks most sites") { v -> set { it.copy(javascript = v) } }
                    }
                    SectionTitle("Fingerprinting")
                    Card {
                        SwitchRow("Resist fingerprinting everywhere", p.fingerprintProtection, "Hides details sites use to recognise your phone (screen, fonts, canvas). May change how some sites look.") { v -> set { it.copy(fingerprintProtection = v) } }; Divider()
                        SwitchRow("Resist fingerprinting in private tabs", p.fingerprintProtectionPrivate || p.fingerprintProtection, null, enabled = !p.fingerprintProtection) { v -> set { it.copy(fingerprintProtectionPrivate = v) } }
                    }
                    SectionTitle("Secure DNS (DNS over HTTPS)")
                    Card {
                        ChoiceRows(listOf("off" to "Off (use your network's DNS)", "first" to "On, fall back to normal DNS if it fails", "only" to "Always (sites fail to load if secure DNS is unreachable)"), p.dohMode) { v -> set { it.copy(dohMode = v) } }
                        if (p.dohMode != "off") {
                            Divider()
                            ChoiceRows(listOf(
                                "https://mozilla.cloudflare-dns.com/dns-query" to "Cloudflare",
                                "https://dns.quad9.net/dns-query" to "Quad9 (blocks known malware)",
                                "https://dns.nextdns.io" to "NextDNS",
                                "https://dns.adguard-dns.com/dns-query" to "AdGuard (blocks ads)",
                            ), p.dohUri) { v -> set { it.copy(dohUri = v) } }
                        }
                    }
                    Text("Private tabs and these settings stop sites and other people on this phone from tracking you. They don't hide your browsing from your internet provider, your employer or school network, or the websites you sign in to. Secure DNS hides which sites you look up from the network, not the sites' addresses themselves.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
                    SectionTitle("History")
                    Card {
                        SwitchRow("Save history", p.saveHistory, null) { v -> set { it.copy(saveHistory = v) } }
                        SliderRow("Keep history for", p.historyRetentionDays.toFloat(), 1f..365f, 0, { "${it.toInt()} days" }) { v -> set { it.copy(historyRetentionDays = v.toInt()) } }
                        Divider()
                        SwitchRow("Clear cookies and cache when I leave", p.clearOnExit, null) { v -> set { it.copy(clearOnExit = v) } }
                    }
                }
                "security" -> {
                    Card {
                        Row2("Open password vault", null, Icons.Rounded.Password, onClick = { c.nav.go(Screen.Vault) })
                        Divider()
                        SwitchRow("Offer to save passwords", p.offerToSavePasswords, null) { v -> set { it.copy(offerToSavePasswords = v) } }; Divider()
                        SwitchRow("Unlock with fingerprint", p.vaultBiometrics, "Uses Android's secure hardware") { v -> set { it.copy(vaultBiometrics = v) }; if (!v) g.scope.launch { g.vault.disableBiometrics() } }
                        SliderRow("Lock automatically after", p.vaultAutoLockMin.toFloat(), 1f..60f, 0, { "${it.toInt()} min" }) { v -> set { it.copy(vaultAutoLockMin = v.toInt()) } }
                        SliderRow("Clear copied passwords after", p.vaultClipboardClearSec.toFloat(), 10f..120f, 0, { "${it.toInt()} s" }) { v -> set { it.copy(vaultClipboardClearSec = v.toInt()) } }
                        Divider()
                        Row2("Autofill in other apps", "Use your saved passwords in apps and other browsers", Icons.Rounded.Password, onClick = { c.nav.go(Screen.Autofill) })
                    }
                }
                "desktop" -> {
                    Card {
                        SwitchRow("Desktop site by default", p.desktopDefault, null) { v -> set { it.copy(desktopDefault = v) } }; Divider()
                        SwitchRow("Show the Touch Navigator", p.navigatorEnabled, "Floating controls on desktop sites") { v -> set { it.copy(navigatorEnabled = v) } }
                        SliderRow("Navigator size", p.navigatorSize, 0.8f..1.5f, 6, { "${(it * 100).toInt()}%" }) { v -> set { it.copy(navigatorSize = v) } }
                        SliderRow("Pointer speed", p.mouseSpeed, 0.5f..3f, 0, { "%.1f×".format(it) }) { v -> set { it.copy(mouseSpeed = v) } }
                        SliderRow("Navigator opacity", p.navigatorOpacity, 0.3f..1f, 0, { "${(it * 100).toInt()}%" }) { v -> set { it.copy(navigatorOpacity = v) } }
                        Divider()
                        SwitchRow("Touch-friendly navigator", p.touchFriendlyNavigator, "Bigger buttons and no pointer: for people who prefer tapping") { v -> set { it.copy(touchFriendlyNavigator = v) } }
                        Divider()
                        Row2("Reset navigator position", null, onClick = { set { it.copy(navigatorX = -1f, navigatorY = 0.35f) } })
                    }
                    SectionTitle("Desktop user agent (optional)")
                    Card(padding = PaddingValues(16.dp)) {
                        var ua by remember { mutableStateOf(p.desktopUserAgent) }
                        OutlinedTextField(ua, { ua = it; set { pr -> pr.copy(desktopUserAgent = it) } }, label = { Text("Leave empty to use Gecko's desktop default") }, modifier = Modifier.fillMaxWidth())
                    }
                    Card { Row2("Keyboard shortcuts", "${p.shortcuts.size} shortcuts", Icons.Rounded.Keyboard, onClick = { c.nav.go(Screen.SettingsPage("shortcuts")) }) }
                }
                "shortcuts" -> ShortcutsPage(p, set)
                "reader" -> {
                    Card {
                        SliderRow("Text size", p.readerFontSize, 14f..30f, 0, { "${it.toInt()} pt" }) { v -> set { it.copy(readerFontSize = v) } }
                        SliderRow("Line spacing", p.readerLineHeight, 1.2f..2.2f, 0, { "%.1f".format(it) }) { v -> set { it.copy(readerLineHeight = v) } }
                        SwitchRow("Serif font", p.readerSerif, null) { v -> set { it.copy(readerSerif = v) } }
                    }
                    SectionTitle("Colours")
                    Card { ChoiceRows(listOf("paper" to "Paper", "sepia" to "Sepia", "night" to "Night"), p.readerTheme) { v -> set { it.copy(readerTheme = v) } } }
                }
                "downloads" -> {
                    SectionTitle("Download over")
                    Card { ChoiceRows(listOf("any" to "Wi-Fi and mobile data", "wifi" to "Wi-Fi only (others wait until you're on Wi-Fi)"), p.downloadNetwork) { v -> set { it.copy(downloadNetwork = v) } } }
                    Card {
                        SwitchRow("Retry failed downloads", p.autoRetryDownloads, "Up to 5 times, waiting a bit longer each time") { v -> set { it.copy(autoRetryDownloads = v) } }; Divider()
                        SwitchRow("Ask where to save each file", p.askDownloadLocation, "Otherwise saved to Downloads/GeckoBrowser") { v -> set { it.copy(askDownloadLocation = v) } }; Divider()
                        SwitchRow("Warn before risky files", p.warnDangerousDownloads, ".apk, .exe, scripts and similar") { v -> set { it.copy(warnDangerousDownloads = v) } }
                    }
                    Text("Downloads continue in the background with a notification. A paused download continues where it stopped when the website allows it; if it doesn't, the browser tells you and starts again from the beginning.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
                }
                "developer" -> {
                    Card {
                        SwitchRow("Developer mode", p.developerMode, "Shows extra tools in menus") { v -> set { it.copy(developerMode = v) } }; Divider()
                        SwitchRow("Remote debugging", p.remoteDebugging, "Connect from desktop Firefox about:debugging over USB") { v -> set { it.copy(remoteDebugging = v) } }; Divider()
                        SwitchRow("Capture console messages", p.consoleCapture, "Only for tabs open in dev tools") { v -> set { it.copy(consoleCapture = v) } }; Divider()
                        SwitchRow("Run userscripts", p.userScriptsEnabled, null) { v -> set { it.copy(userScriptsEnabled = v) } }; Divider()
                        SwitchRow("Run userscripts in private tabs", p.userScriptsInPrivate, "Off by default") { v -> set { it.copy(userScriptsInPrivate = v) } }
                    }
                    Text("Remote debugging: turn it on, connect the phone by USB with Android USB debugging enabled, then open about:debugging in Firefox on your computer.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
                }
            }
        }
    }
}

@Composable
private fun SearchEnginesPage(p: Prefs, set: ((Prefs) -> Prefs) -> Unit) {
    val g = LocalContext.current.graph
    val engines by g.db.misc().observeEngines().collectAsState(initial = emptyList())
    var adding by remember { mutableStateOf(false) }
    Card {
        engines.forEachIndexed { i, e ->
            if (i > 0) Divider()
            Row2(e.name, e.searchUrl.substringBefore("?").removePrefix("https://"), null, onClick = { set { it.copy(searchEngineId = e.id) } }, trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (e.id == p.searchEngineId) Icon(Icons.Rounded.Check, "Selected", tint = MaterialTheme.colorScheme.primary)
                    if (!e.builtIn) IconButton(onClick = { g.scope.launch { g.db.misc().deleteEngine(e.id) } }) { Icon(Icons.Rounded.Delete, "Remove") }
                }
            })
        }
    }
    Card { Row2("Add search engine", "Use %s where the search words go", Icons.Rounded.Add, onClick = { adding = true }) }
    if (adding) {
        var name by remember { mutableStateOf("") }; var url by remember { mutableStateOf("https://") }
        AlertDialog({ adding = false }, title = { Text("Add search engine") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("Search address with %s") }, singleLine = true)
            }
        }, confirmButton = { TextButton(enabled = name.isNotBlank() && url.startsWith("https://") && url.contains("%s"), onClick = {
            adding = false; g.scope.launch { g.db.misc().upsertEngine(SearchEngineEntity(UUID.randomUUID().toString(), name.trim(), url.trim(), null, false, engines.size)) }
        }) { Text("Add") } }, dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } })
    }
}

@Composable
private fun ShortcutsPage(p: Prefs, set: ((Prefs) -> Prefs) -> Unit) {
    var edit by remember { mutableStateOf<String?>(null) }
    val byAction = Prefs.SHORTCUT_ACTIONS.associateWith { a -> p.shortcuts.filterValues { it == a }.keys.sorted() }
    Card {
        Prefs.SHORTCUT_ACTIONS.forEachIndexed { i, a ->
            if (i > 0) Divider()
            Row2(a.replace('_', ' ').replaceFirstChar { it.uppercase() }, byAction[a].orEmpty().joinToString("  ·  ").ifEmpty { "Not set" }, null, onClick = { edit = a })
        }
    }
    Card { Row2("Restore defaults", null, Icons.Rounded.Refresh, onClick = { set { it.copy(shortcuts = Prefs.DEFAULT_SHORTCUTS) } }) }
    edit?.let { action ->
        var combo by remember { mutableStateOf("") }
        AlertDialog({ edit = null }, title = { Text("Shortcut for ${action.replace('_', ' ')}") }, text = {
            Column {
                Text("Type it like ctrl+shift+k, alt+left or f5.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(combo, { combo = it.lowercase().replace(" ", "") }, singleLine = true, placeholder = { Text("ctrl+k") })
            }
        }, confirmButton = { TextButton(enabled = combo.isNotBlank(), onClick = { set { it.copy(shortcuts = it.shortcuts + (combo to action)) }; edit = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { set { it.copy(shortcuts = it.shortcuts.filterValues { v -> v != action }) }; edit = null }) { Text("Remove all") } })
    }
}

// ---------------------------------------------------------------------------------------- Storage dashboard

@Composable
fun StorageScreen(c: AppController) {
    val g = LocalContext.current.graph
    val (p, set) = rememberPrefs()
    var report by remember { mutableStateOf<StorageReport?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { report = g.data.report() }
    val free = remember { g.context.filesDir.usableSpace }
    Page("Storage", { c.nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            val r = report
            Card(padding = PaddingValues(18.dp)) {
                Text(if (r == null) "Measuring…" else StoragePlanner.human(r.total), style = MaterialTheme.typography.headlineMedium)
                Text("used by Gecko Browser · ${StoragePlanner.human(free)} free on phone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (r != null && r.total > 0) {
                    Spacer(Modifier.height(14.dp))
                    val colors = listOf(Color(0xFF6C5CE7), Color(0xFF00B894), Color(0xFF0984E3), Color(0xFFFDCB6E), Color(0xFFE17055), Color(0xFFE84393), Color(0xFF81ECEC), Color(0xFFB2BEC3))
                    Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
                        r.categories.forEachIndexed { i, (_, b) -> if (b > 0) Box(Modifier.weight(b.toFloat().coerceAtLeast(1f)).fillMaxSize().background(colors[i % colors.size])) }
                    }
                    Spacer(Modifier.height(10.dp))
                    r.categories.forEachIndexed { i, (name, b) ->
                        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Dot(colors[i % colors.size], 10.dp); Spacer(Modifier.width(10.dp))
                            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(StoragePlanner.human(b), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            SectionTitle("Limits (oldest items are removed first)")
            Card {
                SliderRow("Thumbnails", p.thumbQuotaMb.toFloat(), 20f..1000f, 0, { "${it.toInt()} MB" }) { v -> set { it.copy(thumbQuotaMb = v.toInt()) } }
                SliderRow("Offline snapshots", p.snapshotQuotaMb.toFloat(), 50f..4000f, 0, { "${it.toInt()} MB" }) { v -> set { it.copy(snapshotQuotaMb = v.toInt()) } }
                SliderRow("Archive", p.archiveQuotaMb.toFloat(), 100f..4000f, 0, { "${it.toInt()} MB" }) { v -> set { it.copy(archiveQuotaMb = v.toInt()) } }
                SwitchRow("Clean up automatically", p.autoCleanup, "Runs every few hours in the background") { v -> set { it.copy(autoCleanup = v) } }
            }
            SectionTitle("Thumbnail quality")
            Card { ChoiceRows(CompressionProfile.entries.map { it.name to it.label }, p.compression) { v -> set { it.copy(compression = v) } } }
            SectionTitle("Clean now")
            Card {
                Row2("Enforce limits and remove unused pictures", null, Icons.Rounded.Storage, onClick = {
                    busy = true; scope.launch { val freed = g.data.enforceQuotas() + g.images.collectGarbage(); report = g.data.report(); busy = false; g.toast("Freed ${StoragePlanner.human(freed)}") }
                })
                Divider()
                Row2("Clear browser cache", null, Icons.Rounded.Delete, onClick = { busy = true; scope.launch { g.data.standardClear(setOf(ClearItem.CACHE, ClearItem.TEMP)); report = g.data.report(); busy = false; g.toast("Cache cleared") } })
                Divider()
                Row2("More clearing options", null, Icons.Rounded.DeleteForever, iconTint = StateColors.danger, onClick = { c.nav.go(Screen.NuclearClear) })
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------- NUCLEAR CLEAR

@Composable
fun NuclearClearScreen(c: AppController) {
    val g = LocalContext.current.graph
    val chosen = remember { mutableStateListOf(ClearItem.HISTORY, ClearItem.COOKIES, ClearItem.CACHE, ClearItem.SITE_STORAGE, ClearItem.TEMP) }
    var range by remember { mutableStateOf(4) }
    var confirmStandard by remember { mutableStateOf(false) }
    var resetStep by remember { mutableStateOf(0) }
    var includeVault by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val ranges = listOf("Last hour" to 3_600_000L, "Last 24 hours" to 86_400_000L, "Last 7 days" to 604_800_000L, "Last 4 weeks" to 2_419_200_000L, "All time" to 0L)
    Page("Nuclear clear", { c.nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            SectionTitle("Standard clear")
            Card(padding = PaddingValues(vertical = 8.dp)) {
                Row(Modifier.padding(horizontal = 12.dp)) { Segmented(listOf("1 h", "24 h", "7 d", "4 w", "All"), range) { range = it } }
                ClearItem.entries.forEach { item ->
                    Row(Modifier.fillMaxWidth().clickable { if (item in chosen) chosen.remove(item) else chosen.add(item) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(item in chosen, { if (it) chosen.add(item) else chosen.remove(item) }); Text(item.label)
                    }
                }
                Button(onClick = { confirmStandard = true }, enabled = chosen.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("Clear selected data") }
            }
            Text("Cookies, cache and site storage are cleared for all time; the time range applies to history.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
            SectionTitle("Complete reset")
            Card(padding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Warning, null, tint = StateColors.danger); Spacer(Modifier.width(10.dp))
                    Text("NUCLEAR CLEAR", style = MaterialTheme.typography.titleMedium, color = StateColors.danger, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(8.dp))
                Text("Closes every tab and erases the archive, snapshots, history, cookies, caches, website storage, service workers, site permissions, the download list and extension data. Files you downloaded stay on your phone. Settings, add-ons and bookmarks are kept.",
                    style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.clickable { includeVault = !includeVault }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includeVault, { includeVault = it }); Text("Also delete the password vault")
                }
                Button(onClick = { resetStep = 1; typed = "" }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = StateColors.danger), modifier = Modifier.fillMaxWidth()) { Text("Reset everything…") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
        }
    }
    if (confirmStandard) ConfirmDialog("Clear ${chosen.size} kinds of data?", chosen.joinToString("\n") { "• " + it.label }, "Clear", onDismiss = { confirmStandard = false }) {
        busy = true
        g.scope.launch {
            val span = ranges[range].second
            g.data.standardClear(chosen.toSet(), if (span == 0L) 0 else System.currentTimeMillis() - span)
            busy = false; g.toast("Cleared")
        }
    }
    if (resetStep == 1) AlertDialog({ resetStep = 0 }, title = { Text("This can't be undone") }, text = {
        Column {
            Text("Type RESET to confirm." + if (includeVault) " Your saved passwords will be deleted too." else "")
            OutlinedTextField(typed, { typed = it }, singleLine = true, modifier = Modifier.padding(top = 8.dp))
        }
    }, confirmButton = { TextButton(enabled = typed.trim() == "RESET", onClick = {
        resetStep = 0; busy = true
        g.scope.launch { g.data.completeReset(includeVault); busy = false; c.nav.home(); g.toast("Everything was cleared") }
    }) { Text("Erase", color = StateColors.danger) } }, dismissButton = { TextButton(onClick = { resetStep = 0 }) { Text("Cancel") } })
}

// ---------------------------------------------------------------------------------------- Site permissions

@Composable
fun SitePermissionsScreen(c: AppController) {
    val g = LocalContext.current.graph
    var perms by remember { mutableStateOf<List<GeckoSession.PermissionDelegate.ContentPermission>>(emptyList()) }
    val sitePrefs by g.db.sites().observe().collectAsState(initial = emptyList())
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) { perms = runCatching { g.runtime.storageController.allPermissions.await() }.getOrDefault(emptyList()) }
    val names = mapOf(0 to "Location", 1 to "Notifications", 2 to "Persistent storage", 3 to "VR", 4 to "Autoplay (muted)", 5 to "Autoplay (sound)", 6 to "DRM media", 7 to "Tracking exception", 8 to "Cross-site storage", 9 to "Local device", 10 to "Local network")
    Page("Site permissions", { c.nav.back() }) {
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            val bySite = perms.filter { it.value != GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT }.groupBy { app.geckobrowser.core.UrlTools.host(it.uri) }
            if (bySite.isEmpty() && sitePrefs.isEmpty()) item { EmptyState(Icons.Rounded.Lock, "No site permissions", "When you allow or block something for a site, it shows here.") }
            bySite.forEach { (host, list) ->
                item(key = "p$host") {
                    SectionTitle(host)
                    Card {
                        list.forEachIndexed { i, perm ->
                            if (i > 0) Divider()
                            val allowed = perm.value == GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                            SwitchRow(names[perm.permission] ?: "Permission ${perm.permission}", allowed, if (allowed) "Allowed" else "Blocked") { on ->
                                g.runtime.storageController.setPermission(perm, if (on) GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW else GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY); reload++
                            }
                        }
                        Divider()
                        Row2("Reset all for $host", null, Icons.Rounded.Refresh, onClick = { list.forEach { g.runtime.storageController.setPermission(it, GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT) }; reload++ })
                    }
                }
            }
            if (sitePrefs.isNotEmpty()) {
                item { SectionTitle("Site settings") }
                items(sitePrefs, key = { "s" + it.domain }) { s ->
                    val bits = buildList {
                        if (s.filtering == false) add("Shield off"); if (s.javascript == false) add("JavaScript off"); if (s.desktopMode == true) add("Desktop site")
                        if (s.popups == true) add("Pop-ups allowed"); s.zoom?.let { add("Zoom ${(it * 100).toInt()}%") }
                    }
                    Row2(s.domain, bits.joinToString(" · ").ifEmpty { "Defaults" }, null, trailing = {
                        IconButton(onClick = { g.scope.launch { g.db.sites().delete(s.domain); g.invalidateSite(s.domain); g.refreshSiteFlags() } }) { Icon(Icons.Rounded.Delete, "Reset") }
                    })
                }
            }
        }
    }
}


// ---------------------------------------------------------------------------------------- Filters

@Composable
fun FiltersScreen(c: AppController) {
    val g = LocalContext.current.graph
    val (p, _) = rememberPrefs()
    val lists by g.db.filters().observe().collectAsState(initial = emptyList())
    val custom by g.db.filters().observeCustom().collectAsState(initial = emptyList())
    val status by g.filters.status.collectAsState()
    val rules by g.shield.rulesLoaded.collectAsState()
    var addRule by remember { mutableStateOf(false) }
    var addList by remember { mutableStateOf(false) }
    var testUrl by remember { mutableStateOf("") }
    var testResult by remember { mutableStateOf("") }
    var top by remember { mutableStateOf<List<app.geckobrowser.data.DomainEntity>>(emptyList()) }
    LaunchedEffect(Unit) { top = g.db.sites().topBlocked() }
    Page("Filter lists", { c.nav.back() }, subtitle = "%,d rules active".format(rules), actions = {
        IconButton(onClick = { g.scope.launch { g.filters.update(g.settings.current, force = true) } }) { Icon(Icons.Rounded.Refresh, "Update now") }
    }) {
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            if (status.isNotBlank()) item { Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp)) }
            item { SectionTitle("Lists") }
            items(lists, key = { it.id }) { f ->
                Card {
                    SwitchRow(f.name, f.enabled, buildString {
                        append(runCatching { FilterCategory.valueOf(f.category).label }.getOrDefault(f.category))
                        if (f.ruleCount > 0) append(" · %,d rules".format(f.ruleCount))
                        if (f.lastUpdated > 0) append(" · updated ${timeAgo(f.lastUpdated)}")
                        f.lastError?.let { append(" · error: $it") }
                    }) { on -> g.scope.launch { g.db.filters().upsert(f.copy(enabled = on)); g.filters.rebuild(g.settings.current, downloadMissing = true) } }
                    if (!f.builtIn) Row2("Remove list", null, Icons.Rounded.Delete, iconTint = StateColors.danger, onClick = { g.scope.launch { g.db.filters().delete(f.id); g.filters.rebuild(g.settings.current, false) } })
                }
            }
            item { Card { Row2("Add a filter list by address", "Adblock Plus or hosts format", Icons.Rounded.Add, onClick = { addList = true }) } }
            item { SectionTitle("My rules") }
            items(custom, key = { "c" + it.id }) { r ->
                Row2(r.rule, null, null, trailing = { IconButton(onClick = { g.scope.launch { g.db.filters().deleteCustom(r.id); g.filters.rebuild(g.settings.current, false) } }) { Icon(Icons.Rounded.Delete, "Delete") } })
            }
            item { Card { Row2("Add a rule", "e.g. ||ads.example.com^ or example.com##.banner", Icons.Rounded.Add, onClick = { addRule = true }) } }
            item {
                SectionTitle("Test an address")
                Card(padding = PaddingValues(16.dp)) {
                    OutlinedTextField(testUrl, { testUrl = it }, singleLine = true, label = { Text("https://…") }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { testResult = g.filters.test(testUrl.trim(), "https://example.org/") }) { Text("Test") }
                    if (testResult.isNotBlank()) Text(testResult, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (top.isNotEmpty()) {
                item { SectionTitle("Sites where most was blocked") }
                items(top, key = { "t" + it.domain }) { d -> Row2(d.domain, "%,d requests blocked".format(d.blockedRequests), null) }
            }
            item {
                SectionTitle("Recently blocked")
                val log = synchronized(g.blockedLog) { g.blockedLog.takeLast(60).reversed() }
                Card(padding = PaddingValues(12.dp)) {
                    if (log.isEmpty()) Text("Nothing yet.", style = MaterialTheme.typography.bodySmall)
                    log.forEach { (_, e) -> Text("${FilterCategory.entries.getOrNull(e.category)?.label ?: "Blocked"} · ${e.url}", maxLines = 1, overflow = TextOverflow.Ellipsis, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
    if (addRule) {
        var rule by remember { mutableStateOf("") }
        AlertDialog({ addRule = false }, title = { Text("Add a rule") }, text = { OutlinedTextField(rule, { rule = it }, singleLine = true, label = { Text("Rule") }) },
            confirmButton = { TextButton(enabled = rule.isNotBlank(), onClick = { addRule = false; g.scope.launch { g.filters.addCustom(rule.trim(), g.settings.current) } }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { addRule = false }) { Text("Cancel") } })
    }
    if (addList) {
        var name by remember { mutableStateOf("") }; var url by remember { mutableStateOf("https://") }; var cat by remember { mutableStateOf(FilterCategory.ADS) }
        AlertDialog({ addList = false }, title = { Text("Add a filter list") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                OutlinedTextField(url, { url = it }, singleLine = true, label = { Text("Address") })
                ChoiceRows(FilterCategory.entries.map { it to it.label }, cat) { cat = it }
            }
        }, confirmButton = { TextButton(enabled = name.isNotBlank() && url.startsWith("https://"), onClick = { addList = false; g.scope.launch { g.filters.addList(name.trim(), url.trim(), cat, g.settings.current) } }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { addList = false }) { Text("Cancel") } })
    }
}

// ---------------------------------------------------------------------------------------- Workspaces

@Composable
fun WorkspacesScreen(c: AppController) {
    val g = LocalContext.current.graph
    val (p, set) = rememberPrefs()
    val list by g.db.workspaces().observe().collectAsState(initial = emptyList())
    val tabs by g.tabs.tabs.collectAsState()
    var edit by remember { mutableStateOf<WorkspaceEntity?>(null) }
    var deleting by remember { mutableStateOf<WorkspaceEntity?>(null) }
    Page("Workspaces", { c.nav.back() }, actions = {
        IconButton(onClick = { edit = WorkspaceEntity(UUID.randomUUID().toString(), "", Accents[list.size % Accents.size], false, list.size, System.currentTimeMillis()) }) { Icon(Icons.Rounded.Add, "New workspace") }
    }) {
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(list, key = { it.id }) { w ->
                val n = tabs.count { !it.private && it.entity.workspaceId == w.id }
                Card {
                    Row2(w.name, "$n tabs" + if (w.isolated) " · isolated cookies and storage" else "", Icons.Rounded.Workspaces, iconTint = Color(w.color), onClick = { set { it.copy(workspaceId = w.id) }; c.nav.home() }, trailing = {
                        Row {
                            if (w.id == p.workspaceId) Icon(Icons.Rounded.Check, "Current", tint = MaterialTheme.colorScheme.primary)
                            TextButton(onClick = { edit = w }) { Text("Edit") }
                        }
                    })
                }
            }
            item {
                Text("Isolated workspaces keep their own cookies and website storage, so you can be signed in to two accounts on the same site at once. Changing isolation applies to tabs opened afterwards.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            }
        }
    }
    edit?.let { w ->
        var name by remember(w.id) { mutableStateOf(w.name) }; var isolated by remember(w.id) { mutableStateOf(w.isolated) }; var color by remember(w.id) { mutableStateOf(w.color) }
        AlertDialog({ edit = null }, title = { Text(if (w.name.isEmpty()) "New workspace" else "Edit workspace") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Accents.forEach { a -> Box(Modifier.size(28.dp).clip(CircleShape).background(Color(a)).then(if (color == a) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier).clickable { color = a }) } }
                Row(Modifier.clickable { isolated = !isolated }, verticalAlignment = Alignment.CenterVertically) { Checkbox(isolated, { isolated = it }); Text("Isolate cookies and storage") }
            }
        }, confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { edit = null; g.scope.launch { g.db.workspaces().upsert(w.copy(name = name.trim(), isolated = isolated, color = color)) } }) { Text("Save") } },
            dismissButton = { if (w.name.isNotEmpty() && w.id != "personal") TextButton(onClick = { edit = null; deleting = w }) { Text("Delete", color = StateColors.danger) } })
    }
    deleting?.let { w ->
        ConfirmDialog("Delete ${w.name}?", "Its tabs move to Personal. Isolated cookies and storage of this workspace are deleted.", "Delete", onDismiss = { deleting = null }) {
            g.scope.launch {
                tabs.filter { it.entity.workspaceId == w.id }.forEach { g.tabs.moveToWorkspace(it, "personal") }
                g.runtime.storageController.clearDataForSessionContext(w.id)
                g.db.workspaces().delete(w)
                if (p.workspaceId == w.id) g.settings.update { it.copy(workspaceId = "personal") }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------- About

@Composable
fun AboutScreen(c: AppController) {
    val g = LocalContext.current.graph
    Page("About", { c.nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Card(padding = PaddingValues(20.dp)) {
                Text("Gecko Browser", style = MaterialTheme.typography.headlineSmall)
                Text("Version ${BuildConfig.VERSION_NAME} · engine GeckoView ${app.geckobrowser.BuildConfig.GECKO_VERSION}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Text("Browse everything. Keep only what matters. Restore whenever needed.", style = MaterialTheme.typography.bodyMedium)
            }
            SectionTitle("Good to know")
            Card(padding = PaddingValues(16.dp)) {
                listOf(
                    "Built on Mozilla's Gecko engine (the engine of Firefox), not Chromium. A few sites tuned only for Chrome may behave differently.",
                    "Extensions must be Firefox add-ons (.xpi) signed by Mozilla. Unsigned add-ons can't be installed in a release browser; see the add-on guide for free self-signing.",
                    "Offline copies are saved as PDF plus the page text. Interactive pages (apps, maps, video) won't work offline.",
                    "Userscripts can be blocked by very strict Content-Security-Policy headers on some sites.",
                    "Memory per tab is an estimate: Gecko shares content processes between tabs.",
                    "Android may stop very long downloads if the app is closed for a long time.",
                    "The password vault fills logins inside this browser only; it is not a system-wide autofill service.",
                ).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp)) }
            }
            SectionTitle("Open-source licences")
            Card(padding = PaddingValues(16.dp)) {
                listOf(
                    "GeckoView — Mozilla Public License 2.0", "AndroidX, Jetpack Compose, Room, WorkManager — Apache 2.0", "Kotlin, kotlinx.coroutines, kotlinx.serialization — Apache 2.0",
                    "Bouncy Castle (Argon2) — MIT-style Bouncy Castle licence", "ZXing — Apache 2.0", "EasyList / EasyPrivacy / Fanboy lists — GPLv3 / CC BY-SA 3.0 (downloaded at run time)",
                    "Peter Lowe's ad server list — free for personal use", "URLhaus — CC0",
                ).forEach { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 3.dp)) }
            }
            Card { Row2("Add-on builder's guide", "How to make extensions and userscripts for this browser", Icons.Rounded.Extension, onClick = {
                g.tabs.newTab("https://github.com/sivaramanrajamanickam/geckobrowser/blob/main/docs/BUILDING_ADDONS.md"); c.nav.home()
            }) }
        }
    }
}
