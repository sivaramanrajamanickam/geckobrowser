package app.geckobrowser.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.geckobrowser.core.MarketItem
import app.geckobrowser.core.UserScriptMeta
import app.geckobrowser.core.UserScripts
import app.geckobrowser.data.UserScriptEntity
import app.geckobrowser.engine.Addons
import app.geckobrowser.engine.BrowserRequest
import app.geckobrowser.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.mozilla.geckoview.WebExtension
import java.io.File

const val GUIDE_URL = "https://github.com/sivaramanrajamanickam/geckobrowser/blob/main/docs/BUILDING_ADDONS.md"
private val metaJson = Json { ignoreUnknownKeys = true }

@Composable
fun AddonsScreen(c: AppController) {
    val g = LocalContext.current.graph
    val exts by g.addons.extensions.collectAsState()
    val scripts by g.db.addons().observeScripts().collectAsState(initial = emptyList())
    val status by g.addons.marketStatus.collectAsState()
    var installUrl by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<WebExtension?>(null) }
    val ctx = LocalContext.current
    val pickXpi = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        g.scope.launch {
            val f = withContext(Dispatchers.IO) {
                runCatching { File(ctx.filesDir, "xpi").apply { mkdirs() }.let { d -> File(d, "local-${System.currentTimeMillis()}.xpi").also { out -> ctx.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } } } } }.getOrNull()
            }
            if (f == null) g.toast("Couldn't read the file") else g.addons.checkThenInstall("file://" + f.absolutePath)
        }
    }
    LaunchedEffect(Unit) { g.addons.refresh() }
    Page("Add-ons", { c.nav.back() }) {
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HeroTile("My market", "Install from your own catalog", Icons.Rounded.Storefront, Color(0xFF6C5CE7), Modifier.weight(1f)) { c.nav.go(Screen.Market) }
                    HeroTile("Userscripts", "${scripts.size} installed", Icons.Rounded.Code, Color(0xFF00B894), Modifier.weight(1f)) { c.nav.go(Screen.UserScripts) }
                }
            }
            item {
                Card {
                    Row2("Get Firefox add-ons", "Browse addons.mozilla.org (Android-compatible)", Icons.Rounded.Extension, onClick = { g.tabs.newTab("https://addons.mozilla.org/android/"); c.nav.home() })
                    Divider()
                    Row2("Install from a link", ".xpi file address", Icons.Rounded.Link, onClick = { installUrl = true })
                    Divider()
                    Row2("Install from a file", "A signed .xpi on this phone", Icons.Rounded.FileOpen, onClick = { pickXpi.launch(arrayOf("application/x-xpinstall", "application/zip", "*/*")) })
                    Divider()
                    Row2("Builder's guide", "How to make add-ons for this browser (for people and AI agents)", Icons.AutoMirrored.Rounded.MenuBook, onClick = { g.tabs.newTab(GUIDE_URL); c.nav.home() })
                }
            }
            if (status.isNotBlank()) item { Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
            item {
                var emergency by remember { mutableStateOf(g.addons.emergencyDisabled()) }
                Card {
                    if (emergency.isEmpty()) Row2("Turn off all add-ons", "Emergency switch if a page or the browser misbehaves", Icons.Rounded.PowerSettingsNew, iconTint = StateColors.danger,
                        onClick = { g.addons.disableAll { n -> emergency = g.addons.emergencyDisabled(); g.toast(if (n == 0) "No add-ons were on" else "Turned off $n add-on(s)") } })
                    else Row2("Turn add-ons back on", "${emergency.size} add-on(s) were turned off by the emergency switch", Icons.Rounded.PowerSettingsNew,
                        onClick = { g.addons.restoreAfterEmergency(); emergency = emptySet(); g.toast("Add-ons turned back on") })
                }
            }
            item { SectionTitle("Extensions") }
            if (exts.isEmpty()) item { Text("No extensions yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp)) }
            items(exts, key = { it.id }) { e -> ExtensionCard(e, onRemove = { removing = e }, onOptions = { e.metaData.optionsPageUrl?.let { u -> g.tabs.newTab(u); c.nav.home() } }) }
        }
    }
    if (installUrl) {
        var url by remember { mutableStateOf("https://") }
        AlertDialog({ installUrl = false }, title = { Text("Install extension") }, text = {
            Column { Text("Paste the address of a signed .xpi file.", style = MaterialTheme.typography.bodySmall); OutlinedTextField(url, { url = it }, singleLine = true, modifier = Modifier.padding(top = 8.dp)) }
        }, confirmButton = { TextButton(enabled = url.startsWith("https://") && url.length > 10, onClick = { installUrl = false; g.addons.checkThenInstall(url.trim()) }) { Text("Install") } },
            dismissButton = { TextButton(onClick = { installUrl = false }) { Text("Cancel") } })
    }
    removing?.let { e -> ConfirmDialog("Remove ${e.metaData.name}?", "The extension and its saved data are removed.", "Remove", onDismiss = { removing = null }) { g.addons.uninstall(e) } }
}

@Composable
private fun HeroTile(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(22.dp)).background(color.copy(alpha = 0.16f)).clickable(onClick = onClick).padding(16.dp)) {
        Icon(icon, null, tint = color, modifier = Modifier.size(28.dp)); Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleMedium); Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ExtensionCard(e: WebExtension, onRemove: () -> Unit, onOptions: () -> Unit) {
    val g = LocalContext.current.graph
    val m = e.metaData
    Card(padding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SiteLetter(m.name ?: e.id, 40.dp); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.name ?: e.id, style = MaterialTheme.typography.titleSmall)
                Text("${m.version}" + (m.creatorName?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(m.enabled, { g.addons.setEnabled(e, it) })
        }
        m.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp)) }
        val compat = g.addons.compatibility(e)
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (compat == "Should work") Icons.Rounded.Verified else Icons.Rounded.Warning, null, tint = if (compat == "Should work") StateColors.live else StateColors.suspended, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp)); Text(compat, style = MaterialTheme.typography.labelSmall)
        }
        if (m.requiredPermissions.isNotEmpty() || m.requiredOrigins.isNotEmpty())
            Text("Can: " + (m.requiredPermissions.toList() + m.requiredOrigins.toList()).joinToString(", "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Text("Private tabs", style = MaterialTheme.typography.labelMedium); Spacer(Modifier.width(6.dp))
            Switch(m.allowedInPrivateBrowsing, { g.addons.setPrivateAllowed(e, it) })
            Spacer(Modifier.width(8.dp))
            if (m.optionsPageUrl != null) TextButton(onClick = onOptions) { Text("Options") }
            TextButton(onClick = { g.addons.update(e) }) { Text("Update") }
            TextButton(onClick = onRemove) { Text("Remove", color = StateColors.danger) }
        }
    }
}

// ---------------------------------------------------------------------------------------- Market

@Composable
fun MarketScreen(c: AppController) {
    val g = LocalContext.current.graph
    val sources by g.db.addons().observeSources().collectAsState(initial = emptyList())
    val catalogs by g.addons.catalogs.collectAsState()
    val scripts by g.db.addons().observeScripts().collectAsState(initial = emptyList())
    val exts by g.db.addons().observeExtensions().collectAsState(initial = emptyList())
    var adding by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Pair<String, MarketItem>?>(null) }
    var q by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(sources.size) { if (sources.isNotEmpty()) { loading = true; g.addons.refreshMarket(); loading = false } }
    Page("My market", { c.nav.back() }, subtitle = if (loading) "Refreshing…" else "${catalogs.values.sumOf { it.items.size }} add-ons from ${sources.size} sources", actions = {
        IconButton(onClick = { scope.launch { loading = true; g.addons.refreshMarket(); loading = false } }) { Icon(Icons.Rounded.Refresh, "Refresh") }
        IconButton(onClick = { adding = true }) { Icon(Icons.Rounded.Add, "Add source") }
    }) {
        if (sources.isEmpty()) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Storefront, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
                Text("Your personal add-on market", style = MaterialTheme.typography.headlineSmall)
                Text("Keep your own userscripts and extensions in a GitHub repository with a market/catalog.json file. Add the repository here and install or update everything with one tap.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("Add a source") }
                OutlinedButton(onClick = { g.tabs.newTab(GUIDE_URL); c.nav.home() }, modifier = Modifier.fillMaxWidth()) { Text("How to build one") }
            }
            return@Page
        }
        SearchField(q, "Search add-ons") { q = it }
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            sources.forEach { s ->
                val cat = catalogs[s.url]
                item(key = "s" + s.url) {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = MaterialTheme.typography.titleSmall)
                            Text(s.lastError?.let { "Error: $it" } ?: (cat?.updated?.takeIf { it.isNotBlank() }?.let { "Updated $it" } ?: s.url), style = MaterialTheme.typography.labelSmall,
                                color = if (s.lastError != null) StateColors.danger else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { g.scope.launch { g.db.addons().deleteSource(s.url); g.addons.refreshMarket() } }) { Icon(Icons.Rounded.Delete, "Remove source") }
                    }
                }
                val list = cat?.items.orEmpty().filter { q.isBlank() || it.name.contains(q, true) || it.summary.contains(q, true) || it.tags.any { t -> t.contains(q, true) } }
                items(list, key = { s.url + it.id }) { item ->
                    val installedVer = if (item.type == "userscript") scripts.firstOrNull { it.marketId == item.id }?.version else exts.firstOrNull { it.marketId == item.id }?.version
                    val hasUpdate = installedVer != null && UserScripts.compareVersions(item.version, installedVer) > 0
                    Card(Modifier.clickable { detail = s.url to item }, padding = PaddingValues(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background((if (item.type == "extension") Color(0xFF6C5CE7) else Color(0xFF00B894)).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                                Icon(if (item.type == "extension") Icons.Rounded.Extension else Icons.Rounded.Code, null, tint = if (item.type == "extension") Color(0xFF6C5CE7) else Color(0xFF00B894))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.name, style = MaterialTheme.typography.titleSmall)
                                Text(item.summary.ifBlank { item.type }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("v${item.version}" + (if (item.author.isNotBlank()) " · ${item.author}" else "") + (if (item.sha256 != null) " · checksum" else ""), style = MaterialTheme.typography.labelSmall)
                            }
                            when {
                                hasUpdate -> FilledTonalButton(onClick = { install(c, s.url, item) }) { Text("Update") }
                                installedVer != null -> Pill("Installed", StateColors.live)
                                else -> FilledTonalButton(onClick = { install(c, s.url, item) }) { Text("Install") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (adding) {
        var input by remember { mutableStateOf("") }; var err by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
        AlertDialog({ adding = false }, title = { Text("Add a market source") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("A GitHub repository (github.com/you/my-addons) or the direct address of a catalog.json file.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(input, { input = it; err = "" }, singleLine = true, placeholder = { Text("github.com/you/my-addons") })
                if (err.isNotEmpty()) Text(err, color = StateColors.danger, style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(enabled = input.isNotBlank() && !busy, onClick = {
            busy = true
            g.scope.launch {
                runCatching { g.addons.addSource(input.trim()) }.onSuccess { name -> adding = false; g.toast("Added $name"); g.addons.refreshMarket() }.onFailure { err = it.message ?: "Couldn't read the catalog" }
                busy = false
            }
        }) { Text(if (busy) "Checking…" else "Add") } }, dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } })
    }
    detail?.let { (src, item) ->
        AlertDialog({ detail = null }, title = { Text(item.name) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${if (item.type == "extension") "Extension" else "Userscript"} · v${item.version}" + (if (item.author.isNotBlank()) " · by ${item.author}" else ""), style = MaterialTheme.typography.labelLarge)
                Text(item.description.ifBlank { item.summary })
                if (item.matches.isNotEmpty()) Text("Runs on: " + item.matches.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                if (item.permissions.isNotEmpty()) Text("Needs: " + item.permissions.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                if (item.changelog.isNotBlank()) { Text("What's new", style = MaterialTheme.typography.titleSmall); Text(item.changelog, style = MaterialTheme.typography.bodySmall) }
                Text(if (item.sha256 != null) "The file is checked against its SHA-256 checksum before installing." else "No checksum in the catalog: the file is installed as downloaded.", style = MaterialTheme.typography.labelSmall)
            }
        }, confirmButton = { TextButton(onClick = { detail = null; install(c, src, item) }) { Text("Install") } },
            dismissButton = { Row {
                item.homepage?.let { h -> TextButton(onClick = { detail = null; c.g.tabs.newTab(h); c.nav.home() }) { Text("Homepage") } }
                TextButton(onClick = { detail = null }) { Text("Close") }
            } })
    }
}

private fun install(c: AppController, src: String, item: MarketItem, confirmed: Boolean = false) {
    c.g.scope.launch {
        runCatching { c.g.addons.installFromMarket(src, item, confirmed) }.onFailure { e ->
            if (e is Addons.NeedsConfirmation) c.g.tabs.emit(BrowserRequest.ScriptRemoteFiles(e.name, e.urls) { install(c, src, item, true) })
            else c.g.toast(e.message ?: "Install failed")
        }
    }
}

/**
 * Installs a userscript. If it wants to download extra code (@require) or files (@resource), the
 * person sees the list first and nothing is fetched until they agree.
 */
fun installScriptUi(c: AppController, source: String, from: String?, confirmed: Boolean = false, onDone: (UserScriptEntity) -> Unit = { c.g.toast("Installed ${it.name}") }, onError: (String) -> Unit = { c.g.toast(it) }) {
    c.g.scope.launch {
        runCatching { c.g.addons.installScript(source, from, confirmedRemote = confirmed) }
            .onSuccess(onDone)
            .onFailure { e ->
                if (e is Addons.NeedsConfirmation) c.g.tabs.emit(BrowserRequest.ScriptRemoteFiles(e.name, e.urls) { installScriptUi(c, source, from, true, onDone, onError) })
                else onError(e.message ?: "Not a userscript")
            }
    }
}

private fun importScriptsUi(c: AppController, text: String, confirmed: Boolean = false) {
    c.g.scope.launch {
        runCatching { c.g.addons.importScripts(text, confirmed) }
            .onSuccess { n -> c.g.toast("Imported $n script(s)") }
            .onFailure { e ->
                if (e is Addons.NeedsConfirmation) c.g.tabs.emit(BrowserRequest.ScriptRemoteFiles(e.name, e.urls) { importScriptsUi(c, text, true) })
                else c.g.toast(e.message ?: "Couldn't import")
            }
    }
}

// ---------------------------------------------------------------------------------------- Userscripts

@Composable
fun UserScriptsScreen(c: AppController) {
    val g = LocalContext.current.graph
    val list by g.db.addons().observeScripts().collectAsState(initial = emptyList())
    val prefs by g.settings.prefs.collectAsState()
    var fromUrl by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<UserScriptEntity?>(null) }
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) g.scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull() }
            if (text == null) g.toast("Couldn't read the file") else importScriptsUi(c, text)
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) g.scope.launch {
            val json = g.addons.exportScripts()
            withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } } }
            g.toast("Exported ${list.size} script(s)")
        }
    }
    Page("Userscripts", { c.nav.back() }, subtitle = if (prefs.userScriptsEnabled) "${list.count { it.enabled }} active" else "Turned off in Developer settings", actions = {
        IconButton(onClick = { export.launch("userscripts.json") }) { Icon(Icons.Rounded.IosShare, "Export all") }
        IconButton(onClick = { g.scope.launch { val n = g.addons.updateScripts(); g.toast(if (n == 0) "All scripts are up to date" else "Updated $n scripts") } }) { Icon(Icons.Rounded.Refresh, "Check for updates") }
    }) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (list.isEmpty()) item { EmptyState(Icons.Rounded.Code, "No userscripts", "Userscripts are small JavaScript files that change websites. Write one, install from a link, or get them from your market.") }
            items(list, key = { it.id }) { s ->
                val meta = remember(s.metaJson) { runCatching { metaJson.decodeFromString(UserScriptMeta.serializer(), s.metaJson) }.getOrNull() }
                Card(padding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { c.nav.go(Screen.ScriptEditor(s.id)) }) {
                            Text(s.name, style = MaterialTheme.typography.titleSmall)
                            Text("v${s.version}" + (meta?.author?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") + (if (s.marketId != null) " · from market" else ""), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            meta?.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                            Text("Runs on: " + (meta?.matches.orEmpty() + meta?.includes.orEmpty()).take(3).joinToString(", ").ifEmpty { "nowhere (no @match)" }, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Switch(s.enabled, { on -> g.scope.launch { g.db.addons().upsertScript(s.copy(enabled = on)) } })
                    }
                    Row {
                        TextButton(onClick = { c.nav.go(Screen.ScriptEditor(s.id)) }) { Text("Edit") }
                        if (s.history != "[]") TextButton(onClick = { g.scope.launch { if (g.addons.rollbackScript(s.id)) g.toast("Rolled back") } }) { Icon(Icons.Rounded.Undo, null, Modifier.size(16.dp)); Text(" Previous version") }
                        TextButton(onClick = { deleting = s }) { Text("Delete", color = StateColors.danger) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { c.nav.go(Screen.ScriptEditor(null)) }, modifier = Modifier.weight(1f)) { Text("New") }
            OutlinedButton(onClick = { fromUrl = true }, modifier = Modifier.weight(1f)) { Text("From link") }
            OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) { Text("From file") }
        }
    }
    if (fromUrl) {
        var url by remember { mutableStateOf("https://") }; var busy by remember { mutableStateOf(false) }; var err by remember { mutableStateOf("") }
        AlertDialog({ fromUrl = false }, title = { Text("Install from link") }, text = {
            Column { OutlinedTextField(url, { url = it }, singleLine = true, label = { Text("…/script.user.js") }); if (err.isNotEmpty()) Text(err, color = StateColors.danger) }
        }, confirmButton = { TextButton(enabled = !busy && url.startsWith("https://"), onClick = {
            busy = true
            g.scope.launch {
                runCatching { withContext(Dispatchers.IO) { java.net.URL(url.trim()).openStream().use { it.readBytes().decodeToString() } } }
                    .onSuccess { src -> fromUrl = false; installScriptUi(c, src, url.trim()) }
                    .onFailure { err = it.message ?: "Couldn't download" }
                busy = false
            }
        }) { Text("Install") } }, dismissButton = { TextButton(onClick = { fromUrl = false }) { Text("Cancel") } })
    }
    deleting?.let { s -> ConfirmDialog("Delete ${s.name}?", "The script and its stored values are removed.", "Delete", onDismiss = { deleting = null }) { g.scope.launch { g.db.addons().deleteScript(s.id) } } }
}

private val TEMPLATE = """// ==UserScript==
// @name         My script
// @namespace    https://github.com/you
// @version      1.0.0
// @description  What it does
// @match        https://example.com/*
// @run-at       document-idle
// @grant        GM_addStyle
// ==/UserScript==

(function () {
  'use strict';
  GM_addStyle('body { outline: 3px solid #6C5CE7; }');
})();
"""

@Composable
fun ScriptEditorScreen(c: AppController, id: String?) {
    val g = LocalContext.current.graph
    var text by remember { mutableStateOf<String?>(if (id == null) TEMPLATE else null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(id) { if (id != null) text = g.db.addons().script(id)?.source ?: TEMPLATE }
    LaunchedEffect(text) {
        error = runCatching { UserScripts.parse(text ?: "") }.fold({ "" }, { it.message ?: "Invalid header" })
    }
    Page(if (id == null) "New userscript" else "Edit userscript", { c.nav.back() }, subtitle = error.ifEmpty { "Header OK" }, actions = {
        TextButton(enabled = error.isEmpty() && text != null, onClick = {
            installScriptUi(c, text!!, null, onDone = { g.toast("Saved ${it.name}"); c.nav.back() }, onError = { error = it })
        }) { Text("Save") }
    }) {
        val t = text
        if (t != null) Box(Modifier.fillMaxSize().padding(10.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF15171C)).padding(12.dp)) {
            BasicTextField(t, { text = it }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, color = Color(0xFFE6E6E6), fontSize = 13.sp),
                cursorBrush = SolidColor(Color(0xFF81ECEC)), modifier = Modifier.fillMaxSize())
        }
    }
}
