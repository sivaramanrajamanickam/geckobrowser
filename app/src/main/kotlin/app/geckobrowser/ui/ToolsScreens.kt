package app.geckobrowser.ui

import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.geckobrowser.core.ImportFormat
import app.geckobrowser.core.ImportKind
import app.geckobrowser.core.PerformanceProfile
import app.geckobrowser.core.StoragePlanner
import app.geckobrowser.core.TabState
import app.geckobrowser.engine.Bridge
import app.geckobrowser.engine.ResourceSnapshot
import app.geckobrowser.graph
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

// ---------------------------------------------------------------------------------------- Dev tools

@Composable
fun DevToolsScreen(c: AppController) {
    val g = LocalContext.current.graph
    val tab = g.tabs.selected
    var pane by remember { mutableStateOf(0) }
    if (tab == null || tab.session == null) {
        Page("Dev tools", { c.nav.back() }) { EmptyState(Icons.Rounded.Close, "No live page", "Open a page first, then open dev tools from the menu.", Modifier.fillMaxSize()) }
        return
    }
    val s = tab.session!!
    DisposableEffect(tab.id) {
        g.devtoolsTabs.add(tab.id)
        g.shield.postToPage(s, JSONObject().put("type", "consoleHook"))
        g.shield.setNetworkLog(tab.id, true)
        onDispose { g.shield.setNetworkLog(tab.id, false) }
    }
    Page("Dev tools", { c.nav.back() }, subtitle = tab.entity.domain) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp)) {
            Segmented(listOf("Console", "Network", "Elements", "Storage", "Performance", "Source"), pane) { pane = it }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (pane) {
                0 -> ConsolePane(tab.id, s)
                1 -> NetworkPane(tab.id)
                2 -> AskPane(s, "dom") { r -> DomTree(r.optJSONObject("tree"), 0) }
                3 -> AskPane(s, "storage") { r -> KeyValues(r.optJSONObject("data")) }
                4 -> AskPane(s, "perf") { r -> KeyValues(r.optJSONObject("data")) }
                5 -> SourcePane(tab.entity.url)
            }
        }
    }
}

private val Mono = FontFamily.Monospace

@Composable
private fun ConsolePane(tabId: String, s: org.mozilla.geckoview.GeckoSession) {
    val g = LocalContext.current.graph
    val lines by g.shield.console(tabId).collectAsState()
    val results = remember { mutableStateListOf<Pair<String, String>>() }
    var code by remember { mutableStateOf("") }
    val state = rememberLazyListState()
    LaunchedEffect(lines.size, results.size) { val n = lines.size + results.size; if (n > 0) state.animateScrollToItem(n - 1) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF15171C)), state = state, contentPadding = PaddingValues(8.dp)) {
            items(lines) { l ->
                val color = when (l.level) { "error" -> Color(0xFFFF7675); "warn" -> Color(0xFFFDCB6E); "info" -> Color(0xFF74B9FF); else -> Color(0xFFE6E6E6) }
                SelectionContainer { Text(l.text, color = color, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp)) }
            }
            items(results) { (input, out) ->
                Column(Modifier.padding(vertical = 2.dp)) {
                    Text("› $input", color = Color(0xFF81ECEC), fontFamily = Mono, fontSize = 12.sp)
                    SelectionContainer { Text(out, color = Color(0xFFE6E6E6), fontFamily = Mono, fontSize = 12.sp) }
                }
            }
            if (lines.isEmpty() && results.isEmpty()) item { Text("Console messages from this page appear here. Type JavaScript below to run it in the page.", color = Color(0xFF9AA0A6), fontSize = 12.sp) }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(code, { code = it }, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSend = { }), modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp),
                decorationBox = { inner -> if (code.isEmpty()) Text("document.title", color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = Mono); inner() })
            IconButton(onClick = {
                val input = code; code = ""
                g.scope.launch {
                    val r = g.shield.ask(s, "eval", JSONObject().put("code", input))
                    results.add(input to (r?.let { (if (it.optBoolean("ok")) "" else "Error: ") + it.optString("text") } ?: "No answer (the page may block scripts)"))
                }
            }, enabled = code.isNotBlank()) { Icon(Icons.AutoMirrored.Rounded.Send, "Run") }
            IconButton(onClick = { g.shield.clearConsole(tabId); results.clear() }) { Icon(Icons.Rounded.Delete, "Clear") }
        }
    }
}

@Composable
private fun NetworkPane(tabId: String) {
    val g = LocalContext.current.graph
    val list by g.shield.network(tabId).collectAsState()
    var filter by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        SearchField(filter, "Filter requests") { filter = it }
        Text("${list.size} requests captured since dev tools opened. Reload the page to see everything.", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 16.dp))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
            items(list.filter { filter.isBlank() || it.url.contains(filter, true) || it.type.contains(filter, true) }.reversed()) { n ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(n.status.ifBlank { "…" }, fontFamily = Mono, fontSize = 11.sp, color = if (n.status.startsWith("4") || n.status.startsWith("5") || n.status == "blocked") StateColors.danger else StateColors.live, modifier = Modifier.width(56.dp))
                    Text(n.method, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.width(44.dp))
                    Text(n.type, fontFamily = Mono, fontSize = 11.sp, modifier = Modifier.width(80.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(n.url, fontFamily = Mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun AskPane(s: org.mozilla.geckoview.GeckoSession, type: String, content: @Composable (JSONObject) -> Unit) {
    val g = LocalContext.current.graph
    var result by remember(type) { mutableStateOf<JSONObject?>(null) }
    var loading by remember(type) { mutableStateOf(true) }
    var nonce by remember { mutableStateOf(0) }
    LaunchedEffect(type, nonce) { loading = true; result = g.shield.ask(s, type); loading = false }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { nonce++ }) { Text("Refresh") }
            if (loading) LinearProgressIndicator(Modifier.weight(1f))
        }
        val r = result
        if (!loading && r == null) Text("The page didn't answer. Some pages (like about: pages and PDFs) can't be inspected.", modifier = Modifier.padding(16.dp))
        if (r != null) Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp)) { Column { content(r) } }
    }
}

@Composable
private fun DomTree(node: JSONObject?, depth: Int) {
    if (node == null) return
    var open by remember { mutableStateOf(depth < 2) }
    val kids = node.optJSONArray("kids")
    val label = buildString {
        append("<").append(node.optString("tag"))
        if (node.has("id")) append(" id=\"").append(node.optString("id")).append('"')
        if (node.has("cls")) append(" class=\"").append(node.optString("cls")).append('"')
        append(">")
        if (node.has("text")) append(" ").append(node.optString("text"))
        if (node.has("more")) append(" …${node.optInt("more")} children")
    }
    Text((if (kids != null) (if (open) "▾ " else "▸ ") else "  ") + label, fontFamily = Mono, fontSize = 12.sp, maxLines = 1,
        modifier = Modifier.padding(start = (depth * 12).dp, top = 1.dp, bottom = 1.dp).clickable(enabled = kids != null) { open = !open },
        color = MaterialTheme.colorScheme.onSurface)
    if (open && kids != null) for (i in 0 until kids.length()) DomTree(kids.optJSONObject(i), depth + 1)
}

@Composable
private fun KeyValues(o: JSONObject?) {
    if (o == null) { Text("Nothing to show"); return }
    o.keys().forEach { k ->
        val v = o.opt(k)
        if (v is JSONObject) {
            Text(k, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
            if (v.length() == 0) Text("(empty)", fontFamily = Mono, fontSize = 12.sp)
            KeyValues(v)
        } else SelectionContainer { Text("$k: $v", fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp)) }
    }
}

@Composable
private fun SourcePane(url: String) {
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(url) {
        text = withContext(Dispatchers.IO) {
            runCatching { (java.net.URL(url).openConnection() as java.net.HttpURLConnection).run { connectTimeout = 8000; readTimeout = 15000; inputStream.bufferedReader().use { it.readText() }.take(400_000) } }
                .getOrElse { "Couldn't fetch the source: ${it.message}" }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Text("Fetched fresh without your cookies, so signed-in pages may differ.", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 16.dp))
        if (text == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        else Box(Modifier.fillMaxSize().background(Color(0xFF15171C)).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(10.dp)) {
            SelectionContainer { Text(text!!, fontFamily = Mono, fontSize = 11.sp, color = Color(0xFFE6E6E6)) }
        }
    }
}

// ---------------------------------------------------------------------------------------- Task manager

@Composable
fun ResourcesScreen(c: AppController) {
    val g = LocalContext.current.graph
    val prefs by g.settings.prefs.collectAsState()
    val tabs by g.tabs.tabs.collectAsState()
    var snap by remember { mutableStateOf<ResourceSnapshot?>(null) }
    val history = remember { mutableStateListOf<Long>() }
    LaunchedEffect(Unit) { while (true) { val s = g.resources.sample(); snap = s; history.add(s.totalRssKb); if (history.size > 60) history.removeAt(0); delay(2000) } }
    Page("Task manager", { c.nav.back() }, subtitle = "Updates every 2 seconds") {
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                val s = snap
                Card(padding = PaddingValues(18.dp)) {
                    Text(if (s == null) "Measuring…" else StoragePlanner.human(s.totalRssKb * 1024), style = MaterialTheme.typography.headlineMedium)
                    Text("memory used by the browser", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (s != null) {
                        Spacer(Modifier.height(10.dp))
                        Sparkline(history.toList())
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(progress = { 1f - s.deviceAvailKb.toFloat() / s.deviceTotalKb.coerceAtLeast(1) }, color = if (s.lowMemory) StateColors.danger else MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth())
                        Text("Phone: ${StoragePlanner.human(s.deviceAvailKb * 1024)} free of ${StoragePlanner.human(s.deviceTotalKb * 1024)}" + if (s.lowMemory) " · LOW" else "", style = MaterialTheme.typography.labelMedium)
                        Text("Network: ↓ %.1f KB/s  ↑ %.1f KB/s".format(s.rxKbPerSec, s.txKbPerSec), style = MaterialTheme.typography.labelMedium)
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { g.scope.launch { g.tabs.runPolicy(memoryPressure = true); g.toast("Inactive tabs are sleeping") } }, modifier = Modifier.fillMaxWidth()) { Text("Free memory now") }
                }
            }
            item {
                SectionTitle("Profile")
                Row(Modifier.padding(horizontal = 14.dp)) {
                    Segmented(listOf("Power saver", "Balanced", "Performance"), PerformanceProfile.entries.indexOfFirst { it.name == prefs.profile }.coerceAtLeast(0)) { i ->
                        g.scope.launch { g.settings.update { it.withProfile(PerformanceProfile.entries[i]) } }
                    }
                }
            }
            item { SectionTitle("Processes") }
            items(snap?.processes.orEmpty(), key = { it.pid }) { p ->
                Row2(p.kind, "${p.name.substringAfterLast(':')} · pid ${p.pid}", null, trailing = {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(StoragePlanner.human(p.rssKb * 1024) + " · measured", style = MaterialTheme.typography.labelLarge)
                        Text("CPU %.0f%%".format(p.cpuPercent), style = MaterialTheme.typography.labelSmall)
                    }
                })
            }
            item {
                SectionTitle("Tabs")
                if (prefs.batteryAware && g.tabs.batteryLow()) Text("Battery is low or Battery Saver is on: tabs sleep sooner.", style = MaterialTheme.typography.bodySmall,
                    color = StateColors.suspended, modifier = Modifier.padding(horizontal = 20.dp))
            }
            val liveCount = tabs.count { it.entity.state == TabState.LIVE.name }.coerceAtLeast(1)
            val contentKb = snap?.processes.orEmpty().filter { it.kind.contains("content", true) || it.kind.contains("page", true) || it.kind.contains("web", true) }.sumOf { it.rssKb }
            items(tabs.filter { it.entity.state != TabState.ARCHIVED.name }, key = { "t" + it.id }) { t ->
                val e by t.record.collectAsState()
                val boosted by t.boosted.collectAsState()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(when (e.state) { TabState.LIVE.name -> StateColors.live; TabState.SUSPENDED.name -> StateColors.suspended; else -> StateColors.archived }, 10.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.title.ifBlank { e.domain.ifBlank { "New tab" } }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val est = if (contentKb > 0) " · ≈${StoragePlanner.human(contentKb * 1024 / liveCount)} (estimated)" else " · uses memory"
                        val prio = app.geckobrowser.core.TabPriority.entries.getOrElse(e.priority) { app.geckobrowser.core.TabPriority.NORMAL }
                        Text(when (e.state) { TabState.LIVE.name -> "Live$est"; TabState.SUSPENDED.name -> "Sleeping · ~0 MB"; else -> "Archived" } +
                            (if (prio != app.geckobrowser.core.TabPriority.NORMAL) " · ${prio.name.lowercase().replaceFirstChar { it.uppercase() }} priority" else "") + (if (t.private) " · private" else ""),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (e.state == TabState.LIVE.name) IconButton(onClick = { g.scope.launch { g.tabs.suspendTab(t) } }) { Icon(Icons.Rounded.Bedtime, "Sleep") }
                    IconButton(onClick = { g.tabs.setBoost(t, !boosted) }) { Icon(Icons.Rounded.Bolt, "Boost", tint = if (boosted) StateColors.suspended else MaterialTheme.colorScheme.onSurfaceVariant) }
                    IconButton(onClick = { g.tabs.close(t.id) }) { Icon(Icons.Rounded.Close, "Close") }
                }
            }
            item {
                Text("Process memory is measured by Android. Per-tab numbers are estimates (content process memory divided between live tabs), because Gecko shares processes between tabs. Android doesn't let any browser reserve memory or CPU for one tab; priority decides which tabs sleep first.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            }
        }
    }
}

@Composable
private fun Sparkline(values: List<Long>) {
    val color = MaterialTheme.colorScheme.primary
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        if (values.size < 2) return@Canvas
        val max = values.max().toFloat().coerceAtLeast(1f); val min = values.min().toFloat()
        val range = (max - min).coerceAtLeast(max * 0.05f)
        val path = androidx.compose.ui.graphics.Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1); val y = size.height - (v - min) / range * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f))
    }
}

// ---------------------------------------------------------------------------------------- Reader + read aloud

@Composable
fun ReaderScreen(c: AppController) {
    val g = LocalContext.current.graph
    val ctx = LocalContext.current
    val prefs by g.settings.prefs.collectAsState()
    val tab = g.tabs.selected
    var text by remember { mutableStateOf<String?>(null) }
    var speaking by remember { mutableStateOf(false) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    LaunchedEffect(tab?.id) {
        val s = tab?.session
        text = if (s == null) "" else g.snapshots.extractText(s) ?: ""
        if (text.isNullOrBlank() && tab != null) text = g.db.snapshots().text(tab.entity.url) ?: ""
    }
    DisposableEffect(Unit) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(ctx) { status -> if (status == TextToSpeech.SUCCESS) { engine?.language = Locale.getDefault(); tts = engine } }
        onDispose { engine?.stop(); engine?.shutdown() }
    }
    val (bg, fg) = when (prefs.readerTheme) { "sepia" -> Color(0xFFF4ECD8) to Color(0xFF5B4636); "night" -> Color(0xFF121316) to Color(0xFFD6D6D6); else -> Color(0xFFFFFFFF) to Color(0xFF1E1F22) }
    val paragraphs = remember(text) { text.orEmpty().split(Regex("\\n\\s*\\n|\\n")).map { it.trim() }.filter { it.isNotEmpty() } }
    Page(tab?.entity?.title ?: "Reader", { tts?.stop(); c.nav.back() }, subtitle = "${paragraphs.sumOf { it.split(' ').size } / 220 + 1} min read", actions = {
        IconButton(enabled = tts != null && paragraphs.isNotEmpty(), onClick = {
            val t = tts ?: return@IconButton
            if (speaking) { t.stop(); speaking = false } else {
                paragraphs.forEachIndexed { i, p -> t.speak(p.take(TextToSpeech.getMaxSpeechInputLength() - 1), if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "p$i") }
                speaking = true
            }
        }) { Icon(if (speaking) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, if (speaking) "Stop reading aloud" else "Read aloud") }
        IconButton(onClick = { c.nav.go(Screen.SettingsPage("reader")) }) { Icon(Icons.Rounded.TextFields, "Text settings") }
    }) {
        when {
            text == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
            paragraphs.isEmpty() -> EmptyState(Icons.Rounded.TextFields, "No readable text", "This page doesn't have article text that can be shown in reader view.", Modifier.fillMaxSize())
            else -> SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().background(bg), contentPadding = PaddingValues(horizontal = 22.dp, vertical = 18.dp)) {
                    items(paragraphs) { p ->
                        Text(p, color = fg, fontSize = prefs.readerFontSize.sp, lineHeight = (prefs.readerFontSize * prefs.readerLineHeight).sp,
                            fontFamily = if (prefs.readerSerif) FontFamily.Serif else FontFamily.SansSerif, modifier = Modifier.padding(bottom = 14.dp))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------- Import

@Composable
fun ImportScreen(c: AppController) {
    val g = LocalContext.current.graph
    val ctx = LocalContext.current
    var raw by remember { mutableStateOf<String?>(null) }
    var needPassword by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Bridge.Preview?>(null) }
    val chosen = remember { mutableStateListOf<Int>() }
    var asBookmarks by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<Bridge.Report?>(null) }
    var busy by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    fun load(text: String) {
        raw = text; error = ""; report = null
        if (app.geckobrowser.core.BrowserBridge.detect(text) == ImportFormat.SEALED_SESSION) { needPassword = true; return }
        busy = true
        g.scope.launch {
            runCatching { g.bridge.preview(text) }.onSuccess { p -> preview = p; chosen.clear(); chosen.addAll(p.result.items.indices.filter { it !in p.duplicates }) }.onFailure { error = it.message ?: "Couldn't read" }
            busy = false
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()?.let { load(it) }
    }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let { load(it) } }
    Page("Import", { c.nav.back() }, actions = { TextButton(onClick = { c.nav.replace(Screen.Export) }) { Text("Export") } }) {
        val p = preview
        if (p == null) Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Card(padding = PaddingValues(18.dp)) {
                Icon(Icons.Rounded.SwapHoriz, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                Text("Bring your stuff over", style = MaterialTheme.typography.titleLarge)
                Text("Works with bookmark exports from Chrome, Edge, Firefox, Samsung Internet, Brave, Opera and Safari (HTML), Chrome's Bookmarks JSON, Firefox backups, CSV files, plain lists of links, and Gecko Browser sessions. Imported tabs arrive archived, so nothing loads until you open it.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Card {
                Row2("Choose a file", "HTML, JSON, CSV or TXT", Icons.Rounded.FileOpen, onClick = { pick.launch(arrayOf("*/*")) })
                Divider()
                Row2("Paste text or links", null, Icons.Rounded.TextFields, onClick = { paste = true })
                Divider()
                Row2("Scan a QR code", "From another phone's export screen", Icons.Rounded.QrCodeScanner, onClick = {
                    scan.launch(ScanOptions().setPrompt("Scan a Gecko Browser QR code").setBeepEnabled(false).setOrientationLocked(false).setDesiredBarcodeFormats(ScanOptions.QR_CODE))
                })
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
            if (error.isNotEmpty()) Text(error, color = StateColors.danger, modifier = Modifier.padding(20.dp))
            report?.let { r -> Card(padding = PaddingValues(16.dp)) {
                Text("Imported ${r.imported} · skipped ${r.skipped} · failed ${r.failed}", style = MaterialTheme.typography.titleSmall)
                r.errors.take(10).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            } }
        } else {
            Text("${p.result.format.label} · ${p.result.items.size} items · ${p.duplicates.size} already here", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp))
            Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(chosen.size == p.result.items.size, { if (chosen.size == p.result.items.size) chosen.clear() else { chosen.clear(); chosen.addAll(p.result.items.indices) } }, label = { Text("All") })
                if (p.result.items.any { it.kind == ImportKind.TAB }) FilterChip(asBookmarks, { asBookmarks = !asBookmarks }, label = { Text("Tabs as bookmarks") })
            }
            val hasTabs = p.result.items.any { it.kind == ImportKind.TAB }
            if (hasTabs && !asBookmarks) {
                val named = p.result.items.mapNotNull { it.group }.distinct()
                OutlinedTextField(groupName, { groupName = it.take(60) }, singleLine = true,
                    label = { Text(if (named.isEmpty()) "Put these tabs in a new group (optional)" else "Group for tabs without one (optional)") },
                    supportingText = { Text(if (named.isNotEmpty()) "Groups found: " + named.joinToString(", ") else "Tip: paste one Chrome group at a time, or add a line like \"# Reading\" above each group's links.") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            }
            LazyColumn(Modifier.weight(1f)) {
                items(p.result.items.indices.toList()) { i ->
                    val it = p.result.items[i]
                    Row(Modifier.fillMaxWidth().clickable { if (i in chosen) chosen.remove(i) else chosen.add(i) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(i in chosen, { on -> if (on) chosen.add(i) else chosen.remove(i) })
                        Column(Modifier.weight(1f)) {
                            Text(it.title.ifBlank { it.url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text((if (it.folder.isNotEmpty()) it.folder.joinToString(" / ") + " · " else "") + (it.group?.let { gName -> "$gName · " } ?: "") + it.kind.name.lowercase() + (if (i in p.duplicates) " · duplicate" else ""),
                                style = MaterialTheme.typography.labelSmall, color = if (i in p.duplicates) StateColors.suspended else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
            if (p.result.errors.isNotEmpty()) Text("${p.result.errors.size} lines couldn't be read", style = MaterialTheme.typography.labelSmall, color = StateColors.danger, modifier = Modifier.padding(horizontal = 20.dp))
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { preview = null }, modifier = Modifier.weight(1f)) { Text("Back") }
                Button(enabled = chosen.isNotEmpty() && !busy, onClick = {
                    busy = true
                    g.scope.launch { report = g.bridge.import(p, chosen.toSet(), asBookmarks, groupName); preview = null; groupName = ""; busy = false; g.toast("Imported ${report?.imported}") }
                }, modifier = Modifier.weight(1f)) { Text("Import ${chosen.size}") }
            }
        }
    }
    if (paste) {
        var t by remember { mutableStateOf("") }
        AlertDialog({ paste = false }, title = { Text("Paste") }, text = { OutlinedTextField(t, { t = it }, minLines = 5, maxLines = 10, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(enabled = t.isNotBlank(), onClick = { paste = false; load(t) }) { Text("Continue") } }, dismissButton = { TextButton(onClick = { paste = false }) { Text("Cancel") } })
    }
    if (needPassword) {
        var pw by remember { mutableStateOf("") }
        AlertDialog({ needPassword = false }, title = { Text("Encrypted session") }, text = { OutlinedTextField(pw, { pw = it }, singleLine = true, label = { Text("Password") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()) },
            confirmButton = { TextButton(onClick = {
                needPassword = false; busy = true
                g.scope.launch {
                    runCatching { g.bridge.preview(raw ?: "", pw.toCharArray()) }.onSuccess { p -> preview = p; chosen.clear(); chosen.addAll(p.result.items.indices.filter { it !in p.duplicates }) }.onFailure { error = "Wrong password or damaged file" }
                    busy = false
                }
            }) { Text("Open") } }, dismissButton = { TextButton(onClick = { needPassword = false }) { Text("Cancel") } })
    }
}

// ---------------------------------------------------------------------------------------- Export

@Composable
fun ExportScreen(c: AppController) {
    val g = LocalContext.current.graph
    val ctx = LocalContext.current
    var history by remember { mutableStateOf(false) }
    var bookmarks by remember { mutableStateOf(true) }
    var archived by remember { mutableStateOf(true) }
    var encrypt by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<String?>(null) }
    var qr by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val text = pending; pending = null
        if (uri != null && text != null) runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }.onSuccess { g.toast("Saved") }.onFailure { g.toast("Couldn't save") }
    }
    fun export(name: String, make: suspend () -> String) = g.scope.launch { pending = make(); save.launch(name) }
    fun share(make: suspend () -> String) = g.scope.launch {
        val text = make()
        val f = java.io.File(ctx.cacheDir, "share").apply { mkdirs() }.let { java.io.File(it, "geckobrowser-export.txt") }; f.writeText(text)
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share export"))
    }
    Page("Export", { c.nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            SectionTitle("Bookmarks")
            Card {
                Row2("Bookmarks HTML", "Opens in every browser's import", Icons.Rounded.Save, onClick = { export("bookmarks.html") { g.bridge.exportBookmarksHtml() } })
                Divider()
                Row2("Bookmarks CSV", "For spreadsheets", Icons.Rounded.Save, onClick = { export("bookmarks.csv") { g.bridge.exportBookmarksCsv() } })
            }
            SectionTitle("Open tabs")
            Card {
                SwitchRow("Include archived tabs", archived, null) { archived = it }
                Divider()
                Row2("Save list of links", "Plain text, one per line", Icons.Rounded.Save, onClick = { export("tabs.txt") { g.bridge.exportUrls(archived) } })
                Divider()
                Row2("Share list of links", null, Icons.Rounded.Share, onClick = { share { g.bridge.exportUrls(archived) } })
            }
            SectionTitle("Full session (move to another phone)")
            Card {
                SwitchRow("Include bookmarks", bookmarks, null) { bookmarks = it }; Divider()
                SwitchRow("Include history", history, null) { history = it }; Divider()
                SwitchRow("Encrypt with a password", encrypt, "AES-256-GCM") { encrypt = it }
                if (encrypt) OutlinedTextField(password, { password = it }, singleLine = true, label = { Text("Password (8+ characters)") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(16.dp))
                Divider()
                Row2("Save session file", "Tabs, groups, workspaces and states. Never cookies or passwords.", Icons.Rounded.Save, onClick = {
                    if (encrypt && password.length < 8) g.toast("Choose a password of at least 8 characters")
                    else export("geckobrowser-session.json") { g.bridge.exportSession(history, bookmarks, archived, if (encrypt) password.toCharArray() else null) }
                })
            }
            SectionTitle("QR code")
            Card {
                Row2("Show open tabs as a QR code", "Scan it with Import on another phone (small sessions only)", Icons.Rounded.QrCode, onClick = {
                    g.scope.launch {
                        val text = g.bridge.exportUrls(false)
                        if (text.length > 2500) g.toast("Too many tabs for one QR code. Use a session file instead.")
                        else qr = withContext(Dispatchers.Default) { g.bridge.qr(text.ifBlank { "https://duckduckgo.com" }) }
                    }
                })
            }
        }
    }
    qr?.let { bmp ->
        AlertDialog({ qr = null }, title = { Text("Scan with Import") }, text = { Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) },
            confirmButton = { TextButton(onClick = { qr = null }) { Text("Done") } })
    }
}
