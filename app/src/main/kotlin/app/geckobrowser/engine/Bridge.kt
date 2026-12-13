package app.geckobrowser.engine

import android.graphics.Bitmap
import android.graphics.Color
import app.geckobrowser.core.BrowserBridge
import app.geckobrowser.core.ImportItem
import app.geckobrowser.core.ImportKind
import app.geckobrowser.core.ImportResult
import app.geckobrowser.core.SessionPackage
import app.geckobrowser.core.TabState
import app.geckobrowser.core.UrlTools
import app.geckobrowser.core.VaultCrypto
import app.geckobrowser.data.BookmarkEntity
import app.geckobrowser.data.BookmarkFolderEntity
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.ExportJobEntity
import app.geckobrowser.data.HistoryEntity
import app.geckobrowser.data.ImportJobEntity
import app.geckobrowser.data.SettingsStore
import app.geckobrowser.data.TabEntity
import app.geckobrowser.data.TabGroupEntity
import app.geckobrowser.ui.Accents
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** UNIVERSAL BROWSER BRIDGE: import wizard back-end and exporters. */
class Bridge(private val db: BrowserDb, private val settings: SettingsStore) {
    lateinit var tabs: TabManager

    data class Preview(val result: ImportResult, val duplicates: Set<Int>)
    data class Report(val imported: Int, val skipped: Int, val failed: Int, val errors: List<String>)

    suspend fun preview(text: String, password: CharArray? = null): Preview = withContext(Dispatchers.Default) {
        var t = text
        if (password != null) t = String(VaultCrypto.open(password, VaultCrypto.fromJson(text)))
        val r = BrowserBridge.parse(t)
        val existing = db.bookmarks().all().map { it.url } + db.tabs().allUrls()
        Preview(r, BrowserBridge.duplicates(r.items, existing))
    }

    /** Import the chosen items. Tabs come in as archived (no page loads); bookmarks keep folders. */
    /**
     * @param newGroup when not blank, tabs that carry no group of their own go into a new group with this name.
     */
    suspend fun import(preview: Preview, chosen: Set<Int>, tabsAsBookmarks: Boolean = false, newGroup: String? = null): Report = withContext(Dispatchers.IO) {
        var ok = 0; var failed = 0
        val errors = mutableListOf<String>()
        val folders = db.bookmarks().allFolders().toMutableList()
        val ws = settings.current.workspaceId
        val groupIds = HashMap<String, String>()
        preview.result.session?.groups?.forEach { g ->
            val id = UUID.randomUUID().toString()
            db.workspaces().upsertGroup(TabGroupEntity(id, ws, g.name, g.color, createdAt = System.currentTimeMillis()))
            groupIds[g.name] = id
        }
        // Group names from pasted lists ("# Reading") and the optional catch-all group.
        val fallback = newGroup?.trim()?.takeIf { it.isNotEmpty() }
        val wanted = (preview.result.items.filterIndexed { i, it -> i in chosen && it.kind == ImportKind.TAB }.mapNotNull { it.group } + listOfNotNull(fallback)).distinct()
        if (!tabsAsBookmarks) wanted.filter { it !in groupIds }.forEachIndexed { n, name ->
            val id = UUID.randomUUID().toString()
            db.workspaces().upsertGroup(TabGroupEntity(id, ws, name, Accents[(groupIds.size + n) % Accents.size], createdAt = System.currentTimeMillis()))
            groupIds[name] = id
        }
        val now = System.currentTimeMillis()
        var pos = db.tabs().maxPosition()
        preview.result.items.forEachIndexed { i, item ->
            if (i !in chosen) return@forEachIndexed
            try {
                if (!item.url.startsWith("http")) error("Not a web address")
                when {
                    item.kind == ImportKind.BOOKMARK || tabsAsBookmarks && item.kind == ImportKind.TAB -> {
                        val folderId = folderFor(item.folder, folders)
                        db.bookmarks().upsert(BookmarkEntity(UUID.randomUUID().toString(), item.url, item.title.ifBlank { item.url }, UrlTools.duplicateKey(item.url),
                            folderId, item.tags.joinToString(","), if (item.addedAt > 0) item.addedAt else now))
                    }
                    item.kind == ImportKind.TAB -> {
                        val e = TabEntity(UUID.randomUUID().toString(), item.url, item.title.ifBlank { item.url }, UrlTools.host(item.url), UrlTools.duplicateKey(item.url),
                            state = TabState.ARCHIVED.name, workspaceId = ws, groupId = (item.group ?: fallback)?.let { groupIds[it] },
                            createdAt = if (item.addedAt > 0) item.addedAt else now, lastAccessedAt = now, lastArchivedAt = now,
                            isPinned = item.pinned, tags = item.tags.joinToString(","), position = ++pos)
                        db.tabs().upsert(e)
                        withContext(Dispatchers.Main) { tabs.adopt(e) }
                    }
                    item.kind == ImportKind.HISTORY -> db.history().insert(HistoryEntity(url = item.url, title = item.title, domain = UrlTools.host(item.url), visitedAt = if (item.addedAt > 0) item.addedAt else now))
                }
                ok++
            } catch (e: Exception) { failed++; if (errors.size < 20) errors += "${item.url.take(60)}: ${e.message}" }
        }
        db.misc().importJob(ImportJobEntity(UUID.randomUUID().toString(), preview.result.format.name, chosen.size, ok, failed, now))
        Report(ok, preview.result.items.size - chosen.size, failed, errors)
    }

    private suspend fun folderFor(path: List<String>, folders: MutableList<BookmarkFolderEntity>): String? {
        var parent: String? = null
        for (name in path) {
            val f = folders.firstOrNull { it.name == name && it.parentId == parent }
                ?: BookmarkFolderEntity(UUID.randomUUID().toString(), name, parent, folders.size).also { db.bookmarks().upsertFolder(it); folders += it }
            parent = f.id
        }
        return parent
    }

    suspend fun bookmarkItems(): List<ImportItem> {
        val folders = db.bookmarks().allFolders().associateBy { it.id }
        fun path(id: String?): List<String> { val out = ArrayList<String>(); var c = id; var guard = 0; while (c != null && guard++ < 20) { val f = folders[c] ?: break; out.add(0, f.name); c = f.parentId }; return out }
        return db.bookmarks().all().map { ImportItem(it.url, it.title, path(it.folderId), it.tags.split(',').filter { t -> t.isNotBlank() }, it.createdAt) }
    }

    suspend fun exportBookmarksHtml(): String = BrowserBridge.exportNetscape(bookmarkItems()).also { log("bookmarks-html", -1, false) }
    suspend fun exportBookmarksCsv(): String = BrowserBridge.exportCsv(bookmarkItems()).also { log("bookmarks-csv", -1, false) }

    suspend fun exportUrls(includeArchived: Boolean): String {
        val list = tabs.workspaceTabs(settings.current.workspaceId).filter { includeArchived || it.entity.state != TabState.ARCHIVED.name }
            .map { it.entity.url }.filter { it.startsWith("http") }
        return list.joinToString("\n").also { log("urls", list.size, false) }
    }

    /** Portable session: URLs, titles, groups, states, timestamps. Never cookies, tokens or passwords. */
    suspend fun sessionPackage(includeHistory: Boolean, includeBookmarks: Boolean, includeArchived: Boolean): SessionPackage {
        val ws = db.workspaces().all()
        val groups = db.workspaces().groups()
        val t = db.tabs().all().filter { includeArchived || it.state != TabState.ARCHIVED.name }.filter { it.url.startsWith("http") }
        return SessionPackage(
            exportedAt = System.currentTimeMillis(),
            workspaces = ws.map { SessionPackage.WorkspaceOut(it.id, it.name, it.color, it.isolated) },
            groups = groups.map { SessionPackage.GroupOut(it.id, it.name, it.color, it.workspaceId) },
            tabs = t.map { SessionPackage.TabOut(it.url, it.title, it.state, it.groupId, it.workspaceId, it.isPinned, it.createdAt, it.lastAccessedAt, it.scrollY, it.desktopMode, it.tags.split(',').filter { s -> s.isNotBlank() }) },
            bookmarks = if (includeBookmarks) bookmarkItems() else emptyList(),
            history = if (includeHistory) db.history().recent(5000).map { ImportItem(it.url, it.title, addedAt = it.visitedAt, kind = ImportKind.HISTORY) } else emptyList(),
        )
    }

    suspend fun exportSession(includeHistory: Boolean, includeBookmarks: Boolean, includeArchived: Boolean, password: CharArray?): String = withContext(Dispatchers.Default) {
        val pkg = sessionPackage(includeHistory, includeBookmarks, includeArchived)
        val text = BrowserBridge.encodeSession(pkg)
        log("session", pkg.tabs.size, password != null)
        if (password == null) text else VaultCrypto.toJson(VaultCrypto.seal(password, text.toByteArray(), "session"))
    }

    private suspend fun log(kind: String, n: Int, enc: Boolean) = db.misc().exportJob(ExportJobEntity(UUID.randomUUID().toString(), kind, n, enc, System.currentTimeMillis()))

    fun qr(text: String, size: Int = 720): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) for (y in 0 until size) bmp.setPixel(x, y, if (m[x, y]) Color.BLACK else Color.WHITE)
        return bmp
    }
}
