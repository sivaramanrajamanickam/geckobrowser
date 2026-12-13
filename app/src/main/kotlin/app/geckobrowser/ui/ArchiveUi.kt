package app.geckobrowser.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.geckobrowser.core.TabPriority
import app.geckobrowser.data.SnapshotEntity
import app.geckobrowser.engine.BrowserTab
import app.geckobrowser.engine.SaveKind
import app.geckobrowser.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

// ---------------------------------------------------------------------------------------- Save offline sheet

@Composable
fun SaveOfflineSheet(tab: BrowserTab, nav: Navigator, onDismiss: () -> Unit) {
    val g = LocalContext.current.graph
    Sheet(onDismiss) {
        Text("Save this page", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp))
        Text("Saved copies work without internet and are searchable by their text.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        Card {
            SaveKind.entries.forEachIndexed { i, k ->
                if (i > 0) Divider()
                val icon = when (k) { SaveKind.READER -> Icons.AutoMirrored.Rounded.Article; SaveKind.HTML -> Icons.Rounded.Language; SaveKind.IMAGE -> Icons.Rounded.Image; SaveKind.PDF -> Icons.Rounded.PictureAsPdf }
                Row2(k.label, k.detail, icon, onClick = {
                    onDismiss()
                    g.toast("Saving ${k.label.lowercase()}…")
                    g.scope.launch {
                        val r = g.archiver.save(tab, k)
                        val snap = r.snapshot
                        if (snap == null) g.toast(r.message)
                        else g.tabs.emit(app.geckobrowser.engine.BrowserRequest.Toast(r.message, "Open") { nav.go(Screen.OfflineCopy(snap.id)) })
                    }
                })
            }
        }
        Row2("All saved copies", null, Icons.Rounded.Inventory2, onClick = { onDismiss(); nav.go(Screen.SavedCopies) })
    }
}

// ---------------------------------------------------------------------------------------- Tab priority

@Composable
fun TabPrioritySheet(tab: BrowserTab, onDismiss: () -> Unit) {
    val g = LocalContext.current.graph
    val record by tab.record.collectAsState()
    Sheet(onDismiss) {
        Text("Tab priority", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp))
        Text("Decides how soon this tab is put to sleep to save memory and battery. Android doesn't let any browser give a tab a fixed share of memory or processor, so priority changes timing, not hardware.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        Card {
            ChoiceRows(TabPriority.entries.map { it to it.label }, TabPriority.entries.getOrElse(record.priority) { TabPriority.NORMAL }) { p ->
                g.tabs.setPriority(tab, p); onDismiss()
            }
        }
    }
}

// ---------------------------------------------------------------------------------------- Userscript commands for the current page

@Composable
fun ScriptCommandsSheet(tab: BrowserTab, nav: Navigator, onDismiss: () -> Unit) {
    val g = LocalContext.current.graph
    val menus by g.shield.menusByTab.collectAsState()
    val items = menus[tab.id].orEmpty()
    val record by tab.record.collectAsState()
    val scripts by g.db.addons().observeScripts().collectAsState(initial = emptyList())
    val domain = record.domain.removePrefix("www.")
    Sheet(onDismiss) {
        Text("Userscripts", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp))
        if (items.isNotEmpty()) {
            SectionTitle("Commands on this page")
            Card {
                items.forEachIndexed { i, m ->
                    if (i > 0) Divider()
                    Row2(m.caption, m.script, Icons.Rounded.PlayArrow, onClick = { g.shield.invokeMenu(tab.id, m.id); onDismiss() })
                }
            }
        }
        SectionTitle("On $domain")
        Card {
            val enabled = scripts.filter { it.enabled }
            if (enabled.isEmpty()) Row2("No userscripts are turned on", null, Icons.Rounded.Code)
            enabled.forEachIndexed { i, s ->
                if (i > 0) Divider()
                val blocked = s.blockedDomains.split(',').any { it.trim() == domain }
                SwitchRow(s.name, !blocked, if (blocked) "Turned off on this site" else "Allowed on this site (if it matches)", Icons.Rounded.Code) { on ->
                    g.scope.launch { g.addons.setScriptBlockedOn(s.id, domain, !on); g.toast("Reload the page to apply") }
                }
            }
        }
        Row2("Manage userscripts", null, Icons.Rounded.Settings, onClick = { onDismiss(); nav.go(Screen.UserScripts) })
    }
}

// ---------------------------------------------------------------------------------------- Saved copies list

private fun kindLabel(k: String) = when (k) { "reader" -> "Reader"; "html" -> "Full page"; "image" -> "Picture"; "pdf" -> "PDF"; else -> k }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SavedCopiesScreen(c: AppController) {
    val g = LocalContext.current.graph
    val all by g.db.snapshots().observe().collectAsState(initial = emptyList())
    var q by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<String?>(null) }
    var tag by remember { mutableStateOf<String?>(null) }
    var favOnly by remember { mutableStateOf(false) }
    var textHits by remember { mutableStateOf<Set<String>>(emptySet()) }
    var editTags by remember { mutableStateOf<SnapshotEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<SnapshotEntity?>(null) }
    LaunchedEffect(q) {
        textHits = emptySet()
        if (q.trim().length < 3) return@LaunchedEffect
        kotlinx.coroutines.delay(250)
        val match = q.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" ") { it.replace("\"", "") + "*" }
        textHits = runCatching { g.db.snapshots().searchText(match).toSet() }.getOrDefault(emptySet())
    }
    val tags = all.flatMap { it.tags.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    val shown = all.filter { s ->
        (kind == null || s.kind == kind) && (!favOnly || s.favourite) && (tag == null || s.tags.split(',').any { it.trim() == tag }) &&
            (q.isBlank() || s.title.contains(q, true) || s.url.contains(q, true) || s.tags.contains(q, true) || s.url in textHits)
    }
    val total = all.sumOf { it.bytes }
    val ctx = LocalContext.current
    val exportZip = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) g.scope.launch {
            val ids = shown.map { it.id }
            runCatching { withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri)!!.use { g.snapshots.exportZip(it, ids) } } }
                .onSuccess { n -> g.toast("Exported $n saved copies") }.onFailure { g.toast("Export failed: ${it.message}") }
        }
    }
    val importZip = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) g.scope.launch {
            runCatching { withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { g.snapshots.importZip(it) } } }
                .onSuccess { n -> g.toast("Imported $n saved copies") }.onFailure { g.toast(it.message ?: "Import failed") }
        }
    }
    var menu by remember { mutableStateOf(false) }
    Page("Saved copies", { c.nav.back() }, subtitle = "${all.size} saved · ${total / 1024 / 1024} MB · works offline", actions = {
        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text(if (shown.size == all.size) "Export all (ZIP)" else "Export ${shown.size} shown (ZIP)") }, { menu = false; exportZip.launch("saved-copies.zip") })
            DropdownMenuItem({ Text("Import ZIP") }, { menu = false; importZip.launch(arrayOf("application/zip", "*/*")) })
        }
    }) {
        SearchField(q, "Search titles, tags and page text") { q = it }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(favOnly, { favOnly = !favOnly }, label = { Text("Favourites") }, leadingIcon = { Icon(Icons.Rounded.Star, null, Modifier.size(16.dp)) })
            listOf("reader", "html", "image", "pdf").forEach { k -> FilterChip(kind == k, { kind = if (kind == k) null else k }, label = { Text(kindLabel(k)) }) }
            tags.forEach { t -> FilterChip(tag == t, { tag = if (tag == t) null else t }, label = { Text("#$t") }) }
        }
        if (shown.isEmpty()) EmptyState(Icons.Rounded.Inventory2, if (all.isEmpty()) "Nothing saved yet" else "No matches",
            if (all.isEmpty()) "Open the menu on any page and tap \"Save offline\". Choose a reader copy, the full page, a picture or a PDF." else "Try other words or filters.", Modifier.fillMaxSize())
        else LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(shown, key = { it.id }) { s ->
                Row(Modifier.fillMaxWidth().clickable { c.nav.go(Screen.OfflineCopy(s.id)) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        Icon(when (s.kind) { "reader" -> Icons.AutoMirrored.Rounded.Article; "html" -> Icons.Rounded.Language; "image" -> Icons.Rounded.Image; else -> Icons.Rounded.PictureAsPdf },
                            null, tint = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title.ifBlank { s.url }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val meta = listOfNotNull(kindLabel(s.kind), app.geckobrowser.core.UrlTools.host(s.url), s.language?.uppercase(), "${(s.bytes / 1024).coerceAtLeast(1)} KB", timeAgo(s.createdAt)).joinToString(" · ")
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (s.tags.isNotBlank()) Text(s.tags.split(',').joinToString(" ") { "#" + it.trim() }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = { g.scope.launch { g.snapshots.setFavourite(s.id, !s.favourite) } }) {
                        Icon(if (s.favourite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favourite", tint = if (s.favourite) Color(0xFFFDCB6E) else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { editTags = s }) { Icon(Icons.Rounded.Sell, "Tags") }
                    IconButton(onClick = { confirmDelete = s }) { Icon(Icons.Rounded.Delete, "Delete") }
                }
            }
        }
    }
    editTags?.let { s ->
        var text by remember(s.id) { mutableStateOf(s.tags.split(',').filter { it.isNotBlank() }.joinToString(", ")) }
        AlertDialog(onDismissRequest = { editTags = null }, title = { Text("Tags") },
            text = { OutlinedTextField(text, { text = it }, label = { Text("Separate with commas") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { g.scope.launch { g.snapshots.setTags(s.id, text.split(',')) }; editTags = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editTags = null }) { Text("Cancel") } })
    }
    confirmDelete?.let { s -> ConfirmDialog("Delete saved copy?", "\"${s.title}\" will be removed from this phone. Files it shares with other saved copies are kept.", "Delete",
        onDismiss = { confirmDelete = null }) { g.scope.launch { g.snapshots.delete(s.id) } } }
}

// ---------------------------------------------------------------------------------------- Viewing one saved copy

@Composable
fun SavedCopyScreen(c: AppController, id: String) {
    val g = LocalContext.current.graph
    var snap by remember { mutableStateOf<SnapshotEntity?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pages by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var reader by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(id) {
        val s = g.db.snapshots().get(id)
        if (s == null || s.path == null || !File(s.path).exists()) { error = "This saved copy no longer exists."; return@LaunchedEffect }
        snap = s
        when (s.kind) {
            "html" -> {
                val url = g.shield.viewerUrl(s.id)
                if (url == null) error = "The offline viewer isn't ready yet. Try again in a moment."
                else { g.tabs.newTab(url); c.nav.home() }
            }
            "reader" -> reader = g.snapshots.readerDoc(s) ?: run { error = "This reader copy is damaged."; null }
            "image" -> pages = withContext(Dispatchers.IO) { g.snapshots.imageParts(s).mapNotNull { BitmapFactory.decodeFile(it.path) } }
            "pdf" -> pages = withContext(Dispatchers.IO) {
                runCatching {
                    ParcelFileDescriptor.open(File(s.path), ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { r ->
                            (0 until minOf(r.pageCount, 60)).map { i ->
                                r.openPage(i).use { p ->
                                    val w = 1080; val h = (w.toFloat() * p.height / p.width).toInt()
                                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(android.graphics.Color.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                                }
                            }
                        }
                    }
                }.getOrElse { error = "Couldn't open: ${it.message}"; emptyList() }
            }
            else -> error = "Unknown kind of saved copy."
        }
    }
    val s = snap
    Page(s?.title ?: "Saved copy", { c.nav.back() }, subtitle = s?.let { "${kindLabel(it.kind)} · saved ${timeAgo(it.createdAt)} · works offline" }, actions = {
        if (s != null) TextButton(onClick = { g.tabs.newTab(s.url); c.nav.home() }) { Text("Open live") }
    }) {
        if (error != null) EmptyState(Icons.Rounded.Warning, "Not available", error!!, Modifier.fillMaxSize())
        else if (reader != null) ReaderCopy(reader!!) { url -> g.tabs.newTab(url); c.nav.home() }
        else LazyColumn(Modifier.fillMaxSize().background(Color(0xFF2B2D31)), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(if (s?.kind == "image") 0.dp else 8.dp)) {
            items(pages) { b -> Image(b.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
        }
    }
}

/** Native rendering of a structured reader copy. */
@Composable
private fun ReaderCopy(doc: JSONObject, open: (String) -> Unit) {
    val g = LocalContext.current.graph
    val prefs by g.settings.prefs.collectAsState()
    val (bg, fg) = when (prefs.readerTheme) { "sepia" -> Color(0xFFF4ECD8) to Color(0xFF433422); "night" -> Color(0xFF16161D) to Color(0xFFE4E4EA); else -> Color(0xFFFFFFFF) to Color(0xFF1E1E24) }
    val family = if (prefs.readerSerif) FontFamily.Serif else FontFamily.SansSerif
    val size = prefs.readerFontSize
    val blocks = doc.optJSONArray("blocks")
    val accent = MaterialTheme.colorScheme.primary
    LazyColumn(Modifier.fillMaxSize().background(bg), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(doc.optString("title"), color = fg, fontFamily = family, fontSize = (size * 1.5f).sp, fontWeight = FontWeight.Bold, lineHeight = (size * 1.9f).sp)
            val by = listOf(doc.optString("byline"), doc.optString("site")).filter { it.isNotBlank() }.joinToString(" · ")
            if (by.isNotBlank()) Text(by, color = fg.copy(alpha = 0.6f), fontSize = (size * 0.8f).sp, modifier = Modifier.padding(top = 6.dp))
        }
        items(blocks?.length() ?: 0) { i ->
            val b = blocks!!.getJSONObject(i)
            when (b.optString("t")) {
                "h" -> Text(b.optString("text"), color = fg, fontFamily = family, fontWeight = FontWeight.Bold,
                    fontSize = (size * (if (b.optInt("l") <= 2) 1.3f else 1.12f)).sp, modifier = Modifier.padding(top = 8.dp))
                "p", "li", "quote" -> {
                    val text = rich(b, accent)
                    val prefix = when { b.optString("t") == "li" && b.optInt("n") > 0 -> "${b.optInt("n")}. "; b.optString("t") == "li" -> "•  "; else -> "" }
                    val mod = if (b.optString("t") == "quote") Modifier.background(fg.copy(alpha = 0.06f), RoundedCornerShape(8.dp)).padding(12.dp) else Modifier
                    ClickableText(AnnotatedString(prefix) + text, mod,
                        style = MaterialTheme.typography.bodyLarge.copy(color = fg, fontFamily = family, fontSize = size.sp, lineHeight = (size * prefs.readerLineHeight).sp,
                            fontStyle = if (b.optString("t") == "quote") FontStyle.Italic else FontStyle.Normal)) { off ->
                        text.getStringAnnotations("url", off - prefix.length, off - prefix.length).firstOrNull()?.let { open(it.item) }
                    }
                }
                "pre" -> Text(b.optString("text"), color = fg, fontFamily = FontFamily.Monospace, fontSize = (size * 0.8f).sp,
                    modifier = Modifier.fillMaxWidth().background(fg.copy(alpha = 0.06f), RoundedCornerShape(8.dp)).horizontalScroll(rememberScrollState()).padding(12.dp))
                "img" -> {
                    val asset = b.optString("asset")
                    var bmp by remember(asset) { mutableStateOf<Bitmap?>(null) }
                    LaunchedEffect(asset) { if (asset.isNotBlank()) bmp = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(g.snapshots.assetFile(asset).path) }.getOrNull() } }
                    Column {
                        bmp?.let { Image(it.asImageBitmap(), b.optString("alt"), Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.FillWidth) }
                            ?: Text("[picture: ${b.optString("alt").ifBlank { "not saved" }}]", color = fg.copy(alpha = 0.5f), fontSize = (size * 0.8f).sp)
                        if (b.optString("caption").isNotBlank()) Text(b.optString("caption"), color = fg.copy(alpha = 0.6f), fontSize = (size * 0.75f).sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        item { Spacer(Modifier.height(40.dp)) }
    }
}

private fun rich(b: JSONObject, accent: Color): AnnotatedString {
    val text = b.optString("text")
    val links = b.optJSONArray("links")
    return buildAnnotatedString {
        append(text)
        if (links != null) for (i in 0 until links.length()) {
            val l = links.optJSONArray(i) ?: continue
            val s = l.optInt(0).coerceIn(0, text.length); val e = l.optInt(1).coerceIn(s, text.length); val u = l.optString(2)
            when (u) {
                "!b" -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), s, e)
                "!i" -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), s, e)
                else -> { addStyle(SpanStyle(color = accent, textDecoration = TextDecoration.Underline), s, e); addStringAnnotation("url", u, s, e) }
            }
        }
    }
}
