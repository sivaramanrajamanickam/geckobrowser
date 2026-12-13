package app.geckobrowser.engine

import android.content.Context
import app.geckobrowser.core.StoragePlanner
import app.geckobrowser.core.StoredItem
import app.geckobrowser.core.TabState
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.SettingsStore
import app.geckobrowser.data.StorageStatEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.StorageController
import java.io.File

data class StorageReport(val categories: List<Pair<String, Long>>) { val total get() = categories.sumOf { it.second } }

enum class ClearItem(val label: String) {
    HISTORY("Browsing history"), COOKIES("Cookies and site sign-ins"), CACHE("Cached images and files"),
    SITE_STORAGE("Website storage"), SNAPSHOTS("Offline snapshots"), DOWNLOAD_RECORDS("Download list (files are kept)"),
    SEARCH("Search suggestions history"), AUTOFILL("Saved form data"), TEMP("Temporary files"), PERMISSIONS("Site permissions"),
}

/** Storage dashboard, quotas, automatic cleanup and NUCLEAR CLEAR. */
class DataManager(
    private val context: Context,
    private val db: BrowserDb,
    private val runtime: GeckoRuntime,
    private val settings: SettingsStore,
    private val images: ImageStore,
    private val snapshots: Snapshots,
    private val vault: Vault,
) {
    lateinit var tabs: TabManager
    lateinit var filters: Filters

    suspend fun report(): StorageReport = withContext(Dispatchers.IO) {
        val dbFile = context.getDatabasePath("browser.db")
        val dbBytes = listOf(dbFile, File(dbFile.path + "-wal"), File(dbFile.path + "-shm")).sumOf { it.length() }
        val profileDir = context.filesDir.parentFile?.let { File(it, "files/mozilla") }
        val cache = dirSize(context.cacheDir)
        val engine = dirSize(profileDir)
        val ext = dirSize(File(profileDir, "").listFiles()?.firstOrNull { it.isDirectory }?.let { File(it, "browser-extension-data") })
        val r = StorageReport(listOf(
            "Thumbnails" to images.totalBytes(),
            "Offline snapshots" to snapshots.bytes(),
            "Browser cache" to cache,
            "History & database" to dbBytes,
            "Website data (engine profile)" to (engine - ext).coerceAtLeast(0),
            "Extension storage" to ext,
            "Filter lists" to filters.bytes(),
            "Downloads" to db.downloads().totalBytes(),
        ))
        val now = System.currentTimeMillis()
        r.categories.forEach { db.misc().stat(StorageStatEntity(it.first, it.second, now)) }
        r
    }

    private fun dirSize(f: File?): Long = if (f == null || !f.exists()) 0 else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Quotas: delete least-recently-used unprotected snapshots/thumbnails until each category fits. */
    suspend fun enforceQuotas(): Long = withContext(Dispatchers.IO) {
        val p = settings.current
        var freed = images.collectGarbage()
        val protectedSnaps = db.tabs().all().filter { it.isPinned || it.isProtected }.mapNotNull { it.snapshotId }.toSet() +
            db.bookmarks().all().mapNotNull { it.snapshotId }
        val snaps = db.snapshots().all().map { StoredItem(it.id, "snapshot", it.bytes, it.createdAt, it.protected || it.id in protectedSnaps) }
        StoragePlanner.evict(snaps, p.snapshotQuotaMb.toLong() shl 20).forEach { id ->
            freed += db.snapshots().get(id)?.bytes ?: 0
            snapshots.delete(id)
        }
        val tabRows = db.tabs().all()
        val pinnedThumbs = tabRows.filter { it.isPinned || it.isProtected }.mapNotNull { it.thumbnailHash }.toSet()
        val thumbs = db.images().all().map { StoredItem(it.hash, "thumb", it.bytes, it.lastUsedAt, it.hash in pinnedThumbs) }
        val evictThumbs = StoragePlanner.evict(thumbs, p.thumbQuotaMb.toLong() shl 20).toSet()
        if (evictThumbs.isNotEmpty()) {
            tabRows.filter { it.thumbnailHash in evictThumbs }.forEach { t -> tabs.tab(t.id)?.let { bt -> tabs.update(bt) { it.copy(thumbnailHash = null) } } ?: db.tabs().upsert(t.copy(thumbnailHash = null)) }
            freed += images.collectGarbage()
        }
        val cache = dirSize(context.cacheDir)
        if (cache > p.cacheQuotaMb.toLong() shl 20) {
            runtime.storageController.clearData(StorageController.ClearFlags.ALL_CACHES).await()
            freed += cache
        }
        freed
    }

    suspend fun expireHistory() {
        val days = settings.current.historyRetentionDays
        if (days > 0) db.history().expire(System.currentTimeMillis() - days * 86_400_000L)
    }

    /** NUCLEAR CLEAR – standard: delete the chosen kinds of data, keep settings and tabs. */
    suspend fun standardClear(items: Set<ClearItem>, sinceMs: Long = 0) {
        var flags = 0L
        if (ClearItem.COOKIES in items) flags = flags or StorageController.ClearFlags.COOKIES or StorageController.ClearFlags.AUTH_SESSIONS
        if (ClearItem.CACHE in items) flags = flags or StorageController.ClearFlags.ALL_CACHES
        if (ClearItem.SITE_STORAGE in items) flags = flags or StorageController.ClearFlags.DOM_STORAGES
        if (ClearItem.PERMISSIONS in items) flags = flags or StorageController.ClearFlags.PERMISSIONS
        if (flags != 0L) runCatching { runtime.storageController.clearData(flags).await() }
        withContext(Dispatchers.IO) {
            if (ClearItem.HISTORY in items) { if (sinceMs > 0) db.history().deleteSince(sinceMs) else db.history().deleteAll(); db.misc().clearClosed(); db.sites().deleteDomains() }
            if (ClearItem.SNAPSHOTS in items) { db.snapshots().all().forEach { snapshots.delete(it.id) }; db.snapshots().deleteAllText() }
            if (ClearItem.DOWNLOAD_RECORDS in items) db.downloads().clearFinished()
            if (ClearItem.SEARCH in items) context.getSharedPreferences("search", Context.MODE_PRIVATE).edit().clear().apply()
            if (ClearItem.AUTOFILL in items) runCatching { runtime.storageController.clearData(StorageController.ClearFlags.SITE_SETTINGS).await() }
            if (ClearItem.TEMP in items) { context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }; File(context.filesDir, "tmp").deleteRecursively() }
        }
    }

    /**
     * NUCLEAR CLEAR – complete reset. Clears the engine's own storage (cookies, caches, IndexedDB,
     * service workers, permissions), every tab and archive, snapshots, history, downloads list,
     * extension data, browser preferences and (only if chosen) the password vault.
     * Files the person downloaded are never deleted.
     */
    suspend fun completeReset(includeVault: Boolean) {
        tabs.closeAllPrivate()
        tabs.tabs.value.map { it.id }.forEach { tabs.close(it, remember = false) }
        runCatching { runtime.storageController.clearData(StorageController.ClearFlags.ALL).await() }
        withContext(Dispatchers.IO) {
            db.tabs().deleteAll(); db.sessions().deleteAll(); db.history().deleteAll(); db.misc().clearClosed()
            db.snapshots().all().forEach { snapshots.delete(it.id) }; db.snapshots().deleteAllText()
            db.downloads().deleteAll(); db.sites().deleteAll(); db.sites().deleteDomains()
            images.collectGarbage()
            File(context.filesDir, "images").deleteRecursively()
            context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            context.getSharedPreferences("state", Context.MODE_PRIVATE).edit().clear().apply()
            context.getSharedPreferences("search", Context.MODE_PRIVATE).edit().clear().apply()
        }
        settings.update { it.copy(workspaceId = "personal") }
        if (includeVault) vault.wipe()
        tabs.newTab(HOME_URL)
    }

    suspend fun clearSite(domain: String) {
        runCatching { runtime.storageController.clearDataFromBaseDomain(domain, StorageController.ClearFlags.ALL).await() }
        db.history().deleteDomain(domain)
        db.sites().delete(domain)
    }

    fun archivedCount(): Int = tabs.tabs.value.count { it.entity.state == TabState.ARCHIVED.name }
}
