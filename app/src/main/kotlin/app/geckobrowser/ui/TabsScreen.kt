package app.geckobrowser.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geckobrowser.core.TabState
import app.geckobrowser.core.UrlTools
import app.geckobrowser.data.BookmarkEntity
import app.geckobrowser.data.TabGroupEntity
import app.geckobrowser.engine.BrowserTab
import app.geckobrowser.engine.HOME_URL
import app.geckobrowser.graph
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TabsScreen(c: AppController) {
    val g = LocalContext.current.graph
    val prefs by g.settings.prefs.collectAsState()
    val all by g.tabs.tabs.collectAsState()
    val selectedId by g.tabs.selectedId.collectAsState()
    val workspaces by g.db.workspaces().observe().collectAsState(initial = emptyList())
    val groups by g.db.workspaces().observeGroups().collectAsState(initial = emptyList())
    var privateMode by remember { mutableStateOf(g.tabs.selected?.private == true) }
    var query by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    val selection = remember { mutableStateListOf<String>() }
    var menu by remember { mutableStateOf(false) }
    var confirmMerge by remember { mutableStateOf(false) }
    var groupDialog by remember { mutableStateOf(false) }
    var workspaceDialog by remember { mutableStateOf(false) }

    val tabs = all.filter { t ->
        (if (privateMode) t.private else !t.private && t.entity.workspaceId == prefs.workspaceId && t.entity.state != TabState.ARCHIVED.name) &&
            (query.isBlank() || t.entity.title.contains(query, true) || t.entity.url.contains(query, true))
    }
    val dups = if (privateMode) emptyList() else g.tabs.duplicates(prefs.workspaceId).map { set -> set.filter { it.entity.state != TabState.ARCHIVED.name } }.filter { it.size > 1 }
    val live = tabs.count { it.entity.state == TabState.LIVE.name }
    val sleeping = tabs.count { it.entity.state == TabState.SUSPENDED.name }
    val wsGroups = groups.filter { it.workspaceId == prefs.workspaceId }

    fun open(t: BrowserTab) { g.tabs.select(t.id); c.nav.home() }

    Page(
        title = if (selection.isNotEmpty()) "${selection.size} selected" else if (privateMode) "Private tabs" else "Tabs",
        subtitle = if (selection.isEmpty()) "$live live · $sleeping sleeping · ${tabs.size} total" else null,
        onBack = { if (selection.isNotEmpty()) selection.clear() else c.nav.back() },
        actions = {
            if (selection.isEmpty()) {
                IconButton(onClick = { showSearch = !showSearch; query = "" }) { Icon(Icons.Rounded.Search, "Search tabs") }
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Select tabs") }, { menu = false; selection.addAll(tabs.map { it.id }.take(1)) })
                    DropdownMenuItem({ Text("Sleep inactive tabs now") }, { menu = false; g.scope.launch { g.tabs.runPolicy(memoryPressure = true); g.toast("Done. Inactive tabs are sleeping.") } })
                    DropdownMenuItem({ Text("Archive all except current") }, { menu = false; g.scope.launch { tabs.filter { it.id != selectedId && !it.entity.isPinned && !it.entity.isProtected }.forEach { g.tabs.archiveTab(it, "bulk") } } })
                    if (!privateMode) DropdownMenuItem({ Text(if (prefs.autoGroupByDomain) "Stop grouping by site" else "Group by site automatically") },
                        { menu = false; g.scope.launch { g.settings.update { it.copy(autoGroupByDomain = !it.autoGroupByDomain) } } })
                    DropdownMenuItem({ Text("Recently closed") }, { menu = false; c.nav.go(Screen.RecentlyClosed) })
                    DropdownMenuItem({ Text("Manage workspaces") }, { menu = false; c.nav.go(Screen.Workspaces) })
                    DropdownMenuItem({ Text("Tab archive") }, { menu = false; c.nav.go(Screen.Archive) })
                    if (privateMode) DropdownMenuItem({ Text("Close all private tabs") }, { menu = false; g.tabs.closeAllPrivate() })
                }
            } else {
                IconButton(onClick = { selection.clear(); selection.addAll(tabs.map { it.id }) }) { Icon(Icons.Rounded.Check, "Select all") }
            }
        },
    ) {
        // Normal / private switch + workspaces
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Segmented(listOf("Tabs", "Private"), if (privateMode) 1 else 0) { privateMode = it == 1; selection.clear() }
        }
        if (!privateMode) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            workspaces.forEach { w ->
                val sel = w.id == prefs.workspaceId
                val n = all.count { !it.private && it.entity.workspaceId == w.id && it.entity.state != TabState.ARCHIVED.name }
                Row(Modifier.clip(RoundedCornerShape(50)).background(if (sel) Color(w.color).copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { g.scope.launch { g.settings.update { it.copy(workspaceId = w.id) } } }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(Color(w.color)); Spacer(Modifier.width(6.dp)); Text("${w.name} · $n", style = MaterialTheme.typography.labelLarge)
                    if (w.isolated) { Spacer(Modifier.width(4.dp)); Icon(Icons.Rounded.Shield, "Isolated", modifier = Modifier.size(14.dp)) }
                }
            }
        }
        if (showSearch) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp)) {
                Icon(Icons.Rounded.Search, null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                BasicTextField(query, { query = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.weight(1f),
                    decorationBox = { inner -> if (query.isEmpty()) Text("Search open tabs", color = MaterialTheme.colorScheme.onSurfaceVariant); inner() })
            }
        }
        if (dups.isNotEmpty() && selection.isEmpty()) {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(10.dp))
                    Text("${dups.sumOf { it.size - 1 }} duplicate tabs", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { confirmMerge = true }) { Text("Merge") }
                }
            }
        }
        Box(Modifier.weight(1f)) {
            if (tabs.isEmpty()) EmptyState(if (privateMode) Icons.Rounded.VisibilityOff else Icons.Rounded.Inventory2,
                if (privateMode) "No private tabs" else "No open tabs here",
                if (privateMode) "Private tabs leave no history or archive." else "Archived tabs are in the archive, searchable any time.", Modifier.fillMaxSize())
            else LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 100.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val byGroup = tabs.groupBy { it.entity.groupId }
                val ungrouped = byGroup[null].orEmpty()
                wsGroups.filter { byGroup.containsKey(it.id) }.forEach { grp ->
                    item(span = { GridItemSpan(maxLineSpan) }, key = "g" + grp.id) { GroupHeader(grp, byGroup[grp.id]!!.size) }
                    items(byGroup[grp.id]!!, key = { it.id }) { t -> TabCard(t, t.id == selectedId, t.id in selection, selection.isNotEmpty(), { if (selection.isNotEmpty()) toggle(selection, t.id) else open(t) }, { toggle(selection, t.id) }) }
                }
                byGroup.keys.filter { k -> k != null && wsGroups.none { it.id == k } }.forEach { k ->
                    items(byGroup[k]!!, key = { it.id }) { t -> TabCard(t, t.id == selectedId, t.id in selection, selection.isNotEmpty(), { if (selection.isNotEmpty()) toggle(selection, t.id) else open(t) }, { toggle(selection, t.id) }) }
                }
                if (ungrouped.isNotEmpty() && wsGroups.any { byGroup.containsKey(it.id) }) item(span = { GridItemSpan(maxLineSpan) }, key = "ungrouped") { SectionTitle("Other tabs") }
                items(ungrouped, key = { it.id }) { t -> TabCard(t, t.id == selectedId, t.id in selection, selection.isNotEmpty(), { if (selection.isNotEmpty()) toggle(selection, t.id) else open(t) }, { toggle(selection, t.id) }) }
            }
            if (selection.isEmpty()) ExtendedFloatingActionButton(
                onClick = { g.tabs.newTab(HOME_URL, private = privateMode); c.nav.home(); c.chrome.editing = true },
                icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("New tab") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            ) else SelectionBar(
                Modifier.align(Alignment.BottomCenter),
                onClose = { g.tabs.closeMany(selection.toList()); selection.clear() },
                onArchive = { val ids = selection.toList(); selection.clear(); g.scope.launch { ids.forEach { id -> g.tabs.tab(id)?.let { g.tabs.archiveTab(it, "bulk") } } } },
                onSleep = { val ids = selection.toList(); selection.clear(); g.scope.launch { ids.forEach { id -> g.tabs.tab(id)?.let { g.tabs.suspendTab(it) } } } },
                onBookmark = {
                    val ids = selection.toList(); selection.clear()
                    g.scope.launch {
                        ids.mapNotNull { g.tabs.tab(it) }.filter { it.entity.url != HOME_URL }.forEach { t ->
                            val key = UrlTools.duplicateKey(t.entity.url)
                            if (g.db.bookmarks().byKey(key) == null) g.db.bookmarks().upsert(BookmarkEntity(UUID.randomUUID().toString(), t.entity.url, t.entity.title, key, null, createdAt = System.currentTimeMillis()))
                        }
                        g.toast("Bookmarked ${ids.size} tabs")
                    }
                },
                onGroup = { groupDialog = true },
                onMove = if (privateMode) null else ({ workspaceDialog = true }),
            )
        }
    }

    if (confirmMerge) AlertDialog(
        onDismissRequest = { confirmMerge = false },
        title = { Text("Merge duplicate tabs?") },
        text = { Text("For each page that is open more than once, the most recently used tab is kept and the others are closed. Closed tabs can be reopened from Recently closed.") },
        confirmButton = { TextButton(onClick = { confirmMerge = false; g.tabs.mergeDuplicates(dups) }) { Text("Merge") } },
        dismissButton = { TextButton(onClick = { confirmMerge = false }) { Text("Cancel") } },
    )
    if (groupDialog) GroupDialog(wsGroups, onDismiss = { groupDialog = false }) { groupId, newName ->
        groupDialog = false
        g.scope.launch {
            val id = groupId ?: newName?.let { n -> TabGroupEntity(UUID.randomUUID().toString(), prefs.workspaceId, n, Accents.random(), createdAt = System.currentTimeMillis()).also { g.db.workspaces().upsertGroup(it) }.id }
            selection.toList().forEach { tid -> g.tabs.tab(tid)?.let { g.tabs.moveToGroup(it, id) } }
            selection.clear()
        }
    }
    if (workspaceDialog) AlertDialog(
        onDismissRequest = { workspaceDialog = false },
        title = { Text("Move to workspace") },
        text = { Column { workspaces.filter { it.id != prefs.workspaceId }.forEach { w ->
            Row2(w.name, if (w.isolated) "Isolated cookies and storage" else null, Icons.Rounded.Workspaces, iconTint = Color(w.color), onClick = {
                workspaceDialog = false; selection.toList().forEach { id -> g.tabs.tab(id)?.let { g.tabs.moveToWorkspace(it, w.id) } }; selection.clear()
            })
        } } },
        confirmButton = { TextButton(onClick = { workspaceDialog = false }) { Text("Cancel") } },
    )
}

private fun toggle(list: MutableList<String>, id: String) { if (id in list) list.remove(id) else list.add(id) }

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp)) {
        options.forEachIndexed { i, o ->
            Box(Modifier.clip(RoundedCornerShape(50)).background(if (i == selected) MaterialTheme.colorScheme.primary else Color.Transparent).clickable { onSelect(i) }.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text(o, style = MaterialTheme.typography.labelLarge, color = if (i == selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun GroupHeader(grp: TabGroupEntity, n: Int) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Folder, null, tint = Color(grp.color), modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
        Text(grp.name, style = MaterialTheme.typography.titleSmall); Spacer(Modifier.width(6.dp))
        Text("$n", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (grp.protected) { Spacer(Modifier.width(6.dp)); Icon(Icons.Rounded.Shield, "Protected", modifier = Modifier.size(14.dp)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TabCard(t: BrowserTab, current: Boolean, checked: Boolean, selecting: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val g = LocalContext.current.graph
    val e by t.record.collectAsState()
    val media by t.playingMedia.collectAsState()
    val boosted by t.boosted.collectAsState()
    val (stateColor, stateLabel) = when (e.state) {
        TabState.LIVE.name -> StateColors.live to "Live"
        TabState.SUSPENDED.name -> StateColors.suspended to "Sleeping"
        else -> StateColors.archived to "Archived"
    }
    val accent = MaterialTheme.colorScheme.primary
    Column(
        Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .then(if (current || checked) Modifier.border(2.dp, accent, RoundedCornerShape(20.dp)) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, top = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            SiteLetter(e.domain, 20.dp)
            Spacer(Modifier.width(6.dp))
            Text(if (e.url == HOME_URL) "New tab" else e.title.ifBlank { e.domain }, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (selecting) Box(Modifier.padding(8.dp).size(22.dp).clip(CircleShape).background(if (checked) accent else MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                if (checked) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
            } else IconButton(onClick = { g.tabs.close(t.id) }, modifier = Modifier.size(34.dp)) { Icon(Icons.Rounded.Close, "Close tab", modifier = Modifier.size(18.dp)) }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(0.82f).padding(6.dp).clip(RoundedCornerShape(14.dp))) {
            if (e.url == HOME_URL) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Thumbnail(e.thumbnailHash, Modifier.fillMaxSize(), e.domain)
            Row(Modifier.align(Alignment.BottomStart).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(stateColor, 7.dp); Spacer(Modifier.width(5.dp)); Text(stateLabel, color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
                if (e.isPinned) Badge(Icons.Rounded.PushPin)
                if (e.isProtected) Badge(Icons.Rounded.Shield)
                if (boosted) Badge(Icons.Rounded.Bolt)
                if (media) Badge(Icons.Rounded.MusicNote)
                if (e.state == TabState.SUSPENDED.name) Badge(Icons.Rounded.Bedtime)
            }
        }
    }
}

@Composable
private fun Badge(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.size(22.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(13.dp))
    }
}

@Composable
private fun SelectionBar(modifier: Modifier, onClose: () -> Unit, onArchive: () -> Unit, onSleep: () -> Unit, onBookmark: () -> Unit, onGroup: () -> Unit, onMove: (() -> Unit)?) {
    Surface(modifier.padding(16.dp), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, tonalElevation = 8.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(6.dp)) {
            BarBtn(Icons.Rounded.Close, "Close", onClose)
            BarBtn(Icons.Rounded.Inventory2, "Archive", onArchive)
            BarBtn(Icons.Rounded.Bedtime, "Sleep", onSleep)
            BarBtn(Icons.Rounded.Bookmark, "Bookmark", onBookmark)
            BarBtn(Icons.Rounded.Folder, "Group", onGroup)
            if (onMove != null) BarBtn(Icons.Rounded.Workspaces, "Move", onMove)
        }
    }
}

@Composable
private fun BarBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label); Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun GroupDialog(groups: List<TabGroupEntity>, onDismiss: () -> Unit, onPick: (String?, String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to group") },
        text = {
            Column {
                groups.forEach { grp -> Row2(grp.name, null, Icons.Rounded.Folder, iconTint = Color(grp.color), onClick = { onPick(grp.id, null) }) }
                Row2("Remove from group", null, Icons.Rounded.Close, onClick = { onPick(null, null) })
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(name, { name = it }, label = { Text("New group name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { if (name.isNotBlank()) onPick(null, name.trim()) }, enabled = name.isNotBlank()) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
