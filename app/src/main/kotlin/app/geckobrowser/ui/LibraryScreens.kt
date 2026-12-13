package app.geckobrowser.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geckobrowser.core.StoragePlanner
import app.geckobrowser.core.TabState
import app.geckobrowser.data.BookmarkEntity
import app.geckobrowser.data.BookmarkFolderEntity
import app.geckobrowser.data.HistoryEntity
import app.geckobrowser.data.TabEntity
import app.geckobrowser.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.UUID

@Composable
fun SearchField(value: String, hint: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp))
        BasicTextField(value, onChange, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.weight(1f),
            decorationBox = { inner -> if (value.isEmpty()) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge); inner() })
        if (value.isNotEmpty()) Icon(Icons.Rounded.Close, "Clear", modifier = Modifier.size(18.dp).clickable { onChange("") })
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, danger: Boolean = true, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm, color = if (danger) StateColors.danger else MaterialTheme.colorScheme.primary) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

// ---------------------------------------------------------------------------------------- Archive

@Composable
fun ArchiveScreen(c: AppController) {
    val g = LocalContext.current.graph
    var q by remember { mutableStateOf("") }
    var fullText by remember { mutableStateOf(true) }
    val byTitle by g.db.tabs().searchArchived("%$q%").collectAsState(initial = emptyList())
    var textHits by remember { mutableStateOf<List<Pair<TabEntity, String?>>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf<TabEntity?>(null) }
    LaunchedEffect(q, fullText) {
        textHits = emptyList()
        if (!fullText || q.trim().length < 3) return@LaunchedEffect
        delay(250)
        val match = q.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" ") { it.replace("\"", "") + "*" }
        textHits = runCatching {
            val urls = g.db.snapshots().searchText(match)
            val tabs = g.db.tabs().byUrls(urls).filter { it.state == TabState.ARCHIVED.name }
            tabs.map { it to g.db.snapshots().snippet(it.url, match) }
        }.getOrDefault(emptyList())
    }
    val results = (byTitle.map { it to null as String? } + textHits.filter { h -> byTitle.none { it.id == h.first.id } })
    Page("Tab archive", { c.nav.back() }, subtitle = "${byTitle.size} saved pages · search titles, links and page text") {
        SearchField(q, "Search your archive") { q = it }
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(fullText, { fullText = !fullText }, label = { Text("Search page text") })
        }
        if (results.isEmpty()) EmptyState(Icons.Rounded.Inventory2, if (q.isBlank()) "Nothing archived yet" else "No matches",
            if (q.isBlank()) "Tabs you don't use for a while are archived here automatically, with a picture and the page text, so they cost almost nothing." else "Try other words.", Modifier.fillMaxSize())
        else LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(results, key = { it.first.id }) { (t, snippet) ->
                Row(Modifier.fillMaxWidth().clickable { g.tabs.openArchived(t.id); c.nav.home() }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumbnail(t.thumbnailHash, Modifier.size(72.dp, 56.dp).clip(RoundedCornerShape(12.dp)), t.domain)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.title.ifBlank { t.domain }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(snippet ?: "${t.domain} · archived ${timeAgo(t.lastArchivedAt.takeIf { it > 0 } ?: t.lastAccessedAt)}" + (if (t.deepStored) " · deep storage" else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (t.snapshotId != null) IconButton(onClick = { c.nav.go(Screen.OfflineCopy(t.snapshotId)) }) { Icon(Icons.Rounded.Description, "Offline copy") }
                    IconButton(onClick = { confirmDelete = t }) { Icon(Icons.Rounded.Delete, "Delete") }
                }
            }
        }
    }
    confirmDelete?.let { t -> ConfirmDialog("Delete from archive?", "\"${t.title.ifBlank { t.url }}\" and its saved picture will be removed. You can reopen it from Recently closed.", "Delete",
        onDismiss = { confirmDelete = null }) { g.tabs.close(t.id) } }
}

// ---------------------------------------------------------------------------------------- Bookmarks

@Composable
fun BookmarksScreen(c: AppController) {
    val g = LocalContext.current.graph
    var folder by remember { mutableStateOf<BookmarkFolderEntity?>(null) }
    var q by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(0) }
    val folders by g.db.bookmarks().folders().collectAsState(initial = emptyList())
    val list by (when {
        q.isNotBlank() -> g.db.bookmarks().search("%$q%")
        tab == 1 -> g.db.bookmarks().readingList()
        tab == 2 -> g.db.bookmarks().quickAccess()
        else -> g.db.bookmarks().inFolder(folder?.id)
    }).collectAsState(initial = emptyList())
    var edit by remember { mutableStateOf<BookmarkEntity?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    Page(folder?.name ?: "Bookmarks", { if (folder != null) folder = null else c.nav.back() }, actions = {
        IconButton(onClick = { newFolder = true }) { Icon(Icons.Rounded.CreateNewFolder, "New folder") }
    }) {
        SearchField(q, "Search bookmarks and tags") { q = it }
        if (q.isBlank() && folder == null) Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) { Segmented(listOf("All", "Reading list", "Quick access"), tab) { tab = it } }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            if (q.isBlank() && tab == 0) items(folders.filter { it.parentId == folder?.id }, key = { "f" + it.id }) { f ->
                Row2(f.name, null, Icons.Rounded.Folder, onClick = { folder = f })
            }
            items(list, key = { it.id }) { b ->
                Row(Modifier.fillMaxWidth().clickable { g.tabs.newTab(b.url); c.nav.home(); if (b.readingList && !b.read) g.scope.launch { g.db.bookmarks().upsert(b.copy(read = true)) } }
                    .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    SiteLetter(app.geckobrowser.core.UrlTools.host(b.url), 36.dp); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(b.title.ifBlank { b.url }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        Text(b.url + if (b.tags.isNotBlank()) " · #" + b.tags.replace(",", " #") else "", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { g.scope.launch { g.db.bookmarks().upsert(b.copy(quickAccess = !b.quickAccess)) } }) {
                        Icon(if (b.quickAccess) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Quick access", tint = if (b.quickAccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { edit = b }) { Icon(Icons.Rounded.Edit, "Edit") }
                }
            }
            if (list.isEmpty() && folders.none { it.parentId == folder?.id }) item { EmptyState(Icons.Rounded.Bookmark, "No bookmarks here", "Tap the bookmark icon in the menu to save a page. You can also import bookmarks from another browser.") }
        }
    }
    edit?.let { b -> BookmarkEditor(b, folders, { edit = null }) }
    if (newFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog({ newFolder = false }, title = { Text("New folder") }, text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(onClick = { newFolder = false; g.scope.launch { g.db.bookmarks().upsertFolder(BookmarkFolderEntity(UUID.randomUUID().toString(), name.trim(), folder?.id, folders.size)) } }, enabled = name.isNotBlank()) { Text("Create") } },
            dismissButton = { TextButton(onClick = { newFolder = false }) { Text("Cancel") } })
    }
}

@Composable
private fun BookmarkEditor(b: BookmarkEntity, folders: List<BookmarkFolderEntity>, onDone: () -> Unit) {
    val g = LocalContext.current.graph
    var title by remember { mutableStateOf(b.title) }
    var url by remember { mutableStateOf(b.url) }
    var tags by remember { mutableStateOf(b.tags) }
    var folderId by remember { mutableStateOf(b.folderId) }
    var reading by remember { mutableStateOf(b.readingList) }
    AlertDialog(onDone, title = { Text("Edit bookmark") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true)
            OutlinedTextField(url, { url = it }, label = { Text("Address") }, singleLine = true)
            OutlinedTextField(tags, { tags = it }, label = { Text("Tags (comma separated)") }, singleLine = true)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(folderId == null, { folderId = null }, label = { Text("No folder") })
                folders.forEach { f -> FilterChip(folderId == f.id, { folderId = f.id }, label = { Text(f.name) }) }
            }
            FilterChip(reading, { reading = !reading }, label = { Text("In reading list") })
        }
    }, confirmButton = { TextButton(onClick = {
        onDone(); g.scope.launch { g.db.bookmarks().upsert(b.copy(title = title, url = url.trim(), dupKey = app.geckobrowser.core.UrlTools.duplicateKey(url.trim()), tags = tags.split(',').map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.joinToString(","), folderId = folderId, readingList = reading)) }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = { onDone(); g.scope.launch { g.db.bookmarks().delete(b.id) } }) { Text("Delete", color = StateColors.danger) } })
}

// ---------------------------------------------------------------------------------------- History

@Composable
fun HistoryScreen(c: AppController) {
    val g = LocalContext.current.graph
    var q by remember { mutableStateOf("") }
    var range by remember { mutableStateOf(3) }
    val now = remember { System.currentTimeMillis() }
    val from = when (range) {
        0 -> Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
        1 -> now - 86_400_000L * 7
        2 -> now - 86_400_000L * 30
        else -> 0L
    }
    val list by g.db.history().search(q, "%$q%", from, Long.MAX_VALUE).collectAsState(initial = emptyList())
    var menuFor by remember { mutableStateOf<HistoryEntity?>(null) }
    var confirm by remember { mutableStateOf(false) }
    Page("History", { c.nav.back() }, actions = { IconButton(onClick = { confirm = true }) { Icon(Icons.Rounded.Delete, "Clear history") } }) {
        SearchField(q, "Search history") { q = it }
        Row(Modifier.padding(horizontal = 14.dp)) { Segmented(listOf("Today", "Week", "Month", "All"), range) { range = it } }
        if (list.isEmpty()) EmptyState(Icons.Rounded.History, "No history", if (g.settings.current.saveHistory) "Pages you visit appear here." else "Saving history is turned off in Privacy settings.", Modifier.fillMaxSize())
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            var lastDay = ""
            list.forEach { h ->
                val day = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(h.visitedAt))
                if (day != lastDay) { lastDay = day; item(key = "d$day") { SectionTitle(day) } }
                item(key = h.id) {
                    Box {
                        Row(Modifier.fillMaxWidth().clickable { g.tabs.selected?.let { t -> g.tabs.load(t, h.url) } ?: g.tabs.newTab(h.url); c.nav.home() }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            SiteLetter(h.domain, 32.dp); Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(h.title.ifBlank { h.url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(h.visitedAt))} · ${h.domain}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { menuFor = h }) { Icon(Icons.Rounded.MoreVert, "More") }
                        }
                        DropdownMenu(menuFor == h, { menuFor = null }) {
                            DropdownMenuItem({ Text("Open in new tab") }, { menuFor = null; g.tabs.newTab(h.url); c.nav.home() })
                            DropdownMenuItem({ Text("Copy link") }, { menuFor = null; c.copy("Link", h.url) })
                            DropdownMenuItem({ Text("Delete") }, { menuFor = null; g.scope.launch { g.db.history().delete(listOf(h.id)) } })
                            DropdownMenuItem({ Text("Forget ${h.domain}") }, { menuFor = null; g.scope.launch { g.db.history().deleteDomain(h.domain) } })
                        }
                    }
                }
            }
        }
    }
    if (confirm) {
        AlertDialog({ confirm = false }, title = { Text("Clear history") }, text = {
            Column {
                listOf("Last hour" to 3_600_000L, "Today" to (now - from.coerceAtLeast(0)), "Last 7 days" to 86_400_000L * 7, "Everything" to Long.MAX_VALUE).forEach { (label, span) ->
                    Row2(label, null, onClick = { confirm = false; g.scope.launch { if (span == Long.MAX_VALUE) g.db.history().deleteAll() else g.db.history().deleteSince(System.currentTimeMillis() - span); g.toast("History cleared") } })
                }
            }
        }, confirmButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    }
}

// ---------------------------------------------------------------------------------------- Downloads

@Composable
fun DownloadsScreen(c: AppController) {
    val g = LocalContext.current.graph
    val list by g.db.downloads().observe().collectAsState(initial = emptyList())
    Page("Downloads", { c.nav.back() }, actions = { TextButton(onClick = { g.scope.launch { g.db.downloads().clearFinished() } }) { Text("Clear list") } }) {
        if (list.isEmpty()) EmptyState(Icons.Rounded.Download, "No downloads", "Files you download are saved to Downloads/GeckoBrowser.", Modifier.fillMaxSize())
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(list, key = { it.id }) { d ->
                Card(padding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (d.dangerous) Icons.Rounded.Warning else Icons.Rounded.Description, null, tint = if (d.dangerous) StateColors.danger else MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).clickable(enabled = d.status == "DONE") { g.downloads.openFile(d.destUri) }) {
                            Text(d.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                            val size = if (d.totalBytes > 0) "${StoragePlanner.human(d.doneBytes)} of ${StoragePlanner.human(d.totalBytes)}" else StoragePlanner.human(d.doneBytes)
                            Text(when (d.status) { "DONE" -> "Done · ${StoragePlanner.human(d.doneBytes)}"; "FAILED" -> "Failed" + (d.error?.let { ": $it" } ?: ""); "PAUSED" -> "Paused · $size"; "CANCELLED" -> "Cancelled"; else -> size },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        when (d.status) {
                            "RUNNING", "QUEUED" -> { IconButton(onClick = { g.downloads.pause(d.id) }) { Icon(Icons.Rounded.Pause, "Pause") }; IconButton(onClick = { g.downloads.cancel(d.id) }) { Icon(Icons.Rounded.Close, "Cancel") } }
                            "PAUSED" -> { IconButton(onClick = { g.downloads.resume(d.id) }) { Icon(Icons.Rounded.PlayArrow, "Resume") }; IconButton(onClick = { g.downloads.cancel(d.id) }) { Icon(Icons.Rounded.Close, "Cancel") } }
                            "FAILED" -> IconButton(onClick = { g.downloads.retry(d.id) }) { Icon(Icons.Rounded.Refresh, "Retry") }
                            else -> IconButton(onClick = { g.scope.launch { g.db.downloads().delete(d.id) } }) { Icon(Icons.Rounded.Close, "Remove from list") }
                        }
                    }
                    if (d.status == "RUNNING" || d.status == "PAUSED") {
                        Spacer(Modifier.height(8.dp))
                        if (d.totalBytes > 0) LinearProgressIndicator(progress = { d.doneBytes.toFloat() / d.totalBytes }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------- Recently closed

@Composable
fun RecentlyClosedScreen(c: AppController) {
    val g = LocalContext.current.graph
    val list by g.db.misc().observeClosed().collectAsState(initial = emptyList())
    Page("Recently closed", { c.nav.back() }, actions = { TextButton(onClick = { g.scope.launch { g.db.misc().clearClosed(); g.images.collectGarbage() } }) { Text("Clear") } }) {
        if (list.isEmpty()) EmptyState(Icons.Rounded.Restore, "Nothing closed recently", "Closed tabs stay here so you can bring them back.", Modifier.fillMaxSize())
        LazyColumn {
            items(list, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().clickable { g.scope.launch { g.tabs.reopenClosed(r.id) }; c.nav.home() }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumbnail(r.thumbnailHash, Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(10.dp)), app.geckobrowser.core.UrlTools.host(r.url))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.title.ifBlank { r.url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Closed ${timeAgo(r.closedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Rounded.Restore, "Reopen")
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------- Offline copy (PDF snapshot viewer)

@Composable
fun OfflineCopyScreen(c: AppController, id: String) {
    val g = LocalContext.current.graph
    var title by remember { mutableStateOf("Offline copy") }
    var url by remember { mutableStateOf("") }
    var pages by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id) {
        val s = g.db.snapshots().get(id)
        if (s == null || s.path == null) { error = "This offline copy no longer exists."; return@LaunchedEffect }
        title = s.title; url = s.url
        val f = File(s.path)
        pages = withContext(Dispatchers.IO) {
            runCatching {
                if (s.kind == "pdf") ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { r ->
                        (0 until minOf(r.pageCount, 60)).map { i ->
                            r.openPage(i).use { p ->
                                val w = 1080; val h = (w.toFloat() * p.height / p.width).toInt()
                                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(android.graphics.Color.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                            }
                        }
                    }
                } else listOfNotNull(android.graphics.BitmapFactory.decodeFile(f.path))
            }.getOrElse { error = "Couldn't open: ${it.message}"; emptyList() }
        }
    }
    Page(title, { c.nav.back() }, subtitle = "Saved copy · works offline", actions = {
        if (url.isNotEmpty()) TextButton(onClick = { g.tabs.newTab(url); c.nav.home() }) { Text("Open live") }
    }) {
        if (error != null) EmptyState(Icons.Rounded.Warning, "Not available", error!!, Modifier.fillMaxSize())
        LazyColumn(Modifier.fillMaxSize().background(Color(0xFF2B2D31)), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages) { b -> Image(b.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
        }
    }
}
