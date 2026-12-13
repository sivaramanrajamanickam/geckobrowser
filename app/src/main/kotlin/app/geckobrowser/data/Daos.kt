package app.geckobrowser.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TabDao {
    @Query("SELECT * FROM tabs WHERE workspaceId = :ws ORDER BY isPinned DESC, position ASC")
    fun observeWorkspace(ws: String): Flow<List<TabEntity>>

    @Query("SELECT * FROM tabs ORDER BY position ASC")
    suspend fun all(): List<TabEntity>

    @Query("SELECT * FROM tabs WHERE id = :id")
    suspend fun get(id: String): TabEntity?

    @Query("SELECT * FROM tabs WHERE state = 'ARCHIVED' AND (title LIKE :q OR url LIKE :q) ORDER BY lastAccessedAt DESC LIMIT 500")
    fun searchArchived(q: String): Flow<List<TabEntity>>

    @Query("SELECT * FROM tabs WHERE state = 'ARCHIVED' ORDER BY lastAccessedAt DESC")
    fun observeArchived(): Flow<List<TabEntity>>

    @Query("SELECT * FROM tabs WHERE url IN (:urls)")
    suspend fun byUrls(urls: List<String>): List<TabEntity>

    @Query("SELECT COALESCE(MAX(position), 0) FROM tabs")
    suspend fun maxPosition(): Long

    @Upsert suspend fun upsert(t: TabEntity)
    @Upsert suspend fun upsertAll(t: List<TabEntity>)
    @Query("DELETE FROM tabs WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM tabs") suspend fun deleteAll()
    @Query("SELECT COUNT(*) FROM tabs WHERE state = :state") suspend fun count(state: String): Int
    @Query("SELECT thumbnailHash FROM tabs WHERE thumbnailHash IS NOT NULL") suspend fun thumbnailRefs(): List<String>
    @Query("SELECT url FROM tabs") suspend fun allUrls(): List<String>
}

@Dao
interface SessionDao {
    @Query("SELECT state FROM sessions WHERE tabId = :id") suspend fun get(id: String): String?
    @Upsert suspend fun put(s: SessionStateEntity)
    @Query("DELETE FROM sessions WHERE tabId = :id") suspend fun delete(id: String)
    @Query("DELETE FROM sessions") suspend fun deleteAll()
    @Query("SELECT COALESCE(SUM(LENGTH(state)), 0) FROM sessions") suspend fun totalBytes(): Long
}

@Dao
interface WorkspaceDao {
    @Query("SELECT * FROM workspaces ORDER BY position") fun observe(): Flow<List<WorkspaceEntity>>
    @Query("SELECT * FROM workspaces ORDER BY position") suspend fun all(): List<WorkspaceEntity>
    @Upsert suspend fun upsert(w: WorkspaceEntity)
    @Delete suspend fun delete(w: WorkspaceEntity)
    @Query("SELECT * FROM tab_groups ORDER BY createdAt") fun observeGroups(): Flow<List<TabGroupEntity>>
    @Query("SELECT * FROM tab_groups") suspend fun groups(): List<TabGroupEntity>
    @Upsert suspend fun upsertGroup(g: TabGroupEntity)
    @Query("DELETE FROM tab_groups WHERE id = :id") suspend fun deleteGroup(id: String)
}

@Dao
interface ImageDao {
    @Query("SELECT * FROM images WHERE hash = :h") suspend fun get(h: String): ImageEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(i: ImageEntity): Long
    @Query("UPDATE images SET refCount = refCount + :d, lastUsedAt = :now WHERE hash = :h") suspend fun addRef(h: String, d: Int, now: Long)
    @Query("SELECT * FROM images WHERE refCount <= 0") suspend fun unreferenced(): List<ImageEntity>
    @Query("SELECT * FROM images") suspend fun all(): List<ImageEntity>
    @Query("UPDATE images SET refCount = :c WHERE hash = :h") suspend fun setRef(h: String, c: Int)
    @Query("DELETE FROM images WHERE hash = :h") suspend fun delete(h: String)
    @Query("SELECT COALESCE(SUM(bytes),0) FROM images WHERE kind = :kind") suspend fun bytes(kind: String): Long
    @Query("SELECT COUNT(*) FROM images") suspend fun count(): Int
}

@Dao
interface SnapshotDao {
    @Upsert suspend fun upsert(s: SnapshotEntity)
    @Query("SELECT * FROM snapshots WHERE id = :id") suspend fun get(id: String): SnapshotEntity?
    @Query("SELECT * FROM snapshots ORDER BY createdAt DESC") fun observe(): Flow<List<SnapshotEntity>>
    @Query("SELECT * FROM snapshots") suspend fun all(): List<SnapshotEntity>
    @Query("SELECT * FROM snapshots WHERE contentHash = :h LIMIT 1") suspend fun byHash(h: String): SnapshotEntity?
    @Query("DELETE FROM snapshots WHERE id = :id") suspend fun delete(id: String)
    @Query("SELECT COALESCE(SUM(bytes),0) FROM snapshots") suspend fun totalBytes(): Long
    @Insert suspend fun addAsset(a: SnapshotAssetEntity)
    @Query("DELETE FROM snapshot_assets WHERE snapshotId = :id") suspend fun deleteAssets(id: String)
    @Query("SELECT * FROM snapshot_assets WHERE snapshotId = :id") suspend fun assets(id: String): List<SnapshotAssetEntity>
    @Query("SELECT COUNT(*) FROM snapshot_assets WHERE hash = :hash") suspend fun assetRefs(hash: String): Int
    @Query("SELECT * FROM snapshot_assets") suspend fun allAssets(): List<SnapshotAssetEntity>
    @Query("UPDATE snapshots SET tags = :tags WHERE id = :id") suspend fun setTags(id: String, tags: String)
    @Query("UPDATE snapshots SET favourite = :fav WHERE id = :id") suspend fun setFavourite(id: String, fav: Boolean)
    @Query("UPDATE snapshots SET title = :title WHERE id = :id") suspend fun rename(id: String, title: String)
    @Query("SELECT * FROM snapshots WHERE url = :url ORDER BY createdAt DESC") suspend fun forUrl(url: String): List<SnapshotEntity>

    @Insert suspend fun insertText(t: PageTextEntity)
    @Query("DELETE FROM page_text WHERE url = :url") suspend fun deleteText(url: String)
    @Query("SELECT url FROM page_text WHERE page_text MATCH :q LIMIT 300") suspend fun searchText(q: String): List<String>
    @Query("SELECT snippet(page_text, '[', ']', '…', -1, 12) FROM page_text WHERE url = :url AND page_text MATCH :q LIMIT 1") suspend fun snippet(url: String, q: String): String?
    @Query("SELECT body FROM page_text WHERE url = :url ORDER BY savedAt DESC LIMIT 1") suspend fun text(url: String): String?
    @Query("DELETE FROM page_text") suspend fun deleteAllText()
    @Query("SELECT COALESCE(SUM(LENGTH(body)),0) FROM page_text") suspend fun textBytes(): Long
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history WHERE (:q = '' OR title LIKE :like OR url LIKE :like) AND visitedAt >= :from AND visitedAt <= :to ORDER BY visitedAt DESC LIMIT 1000")
    fun search(q: String, like: String, from: Long, to: Long): Flow<List<HistoryEntity>>
    @Query("SELECT * FROM history WHERE url = :url ORDER BY visitedAt DESC LIMIT 1") suspend fun last(url: String): HistoryEntity?
    @Insert suspend fun insert(h: HistoryEntity)
    @Upsert suspend fun upsert(h: HistoryEntity)
    @Query("DELETE FROM history WHERE id IN (:ids)") suspend fun delete(ids: List<Long>)
    @Query("DELETE FROM history WHERE domain = :domain OR domain LIKE '%.' || :domain") suspend fun deleteDomain(domain: String)
    @Query("DELETE FROM history WHERE visitedAt >= :from") suspend fun deleteSince(from: Long)
    @Query("DELETE FROM history WHERE visitedAt < :before") suspend fun expire(before: Long)
    @Query("DELETE FROM history") suspend fun deleteAll()
    @Query("SELECT url, title, domain, MAX(visitedAt) AS visitedAt, SUM(visitCount) AS visitCount, MIN(id) AS id FROM history GROUP BY domain ORDER BY visitCount DESC LIMIT :n")
    suspend fun topSites(n: Int): List<HistoryEntity>
    @Query("SELECT * FROM history WHERE url LIKE :prefix OR title LIKE :like ORDER BY visitCount DESC, visitedAt DESC LIMIT 6")
    suspend fun suggest(prefix: String, like: String): List<HistoryEntity>
    @Query("SELECT COUNT(*) FROM history WHERE url IN (:urls)") suspend fun visitedCount(urls: List<String>): Int
    @Query("SELECT url FROM history WHERE url IN (:urls)") suspend fun visited(urls: List<String>): List<String>
    @Query("SELECT * FROM history ORDER BY visitedAt DESC LIMIT :n") suspend fun recent(n: Int): List<HistoryEntity>
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE folderId IS :folder ORDER BY createdAt DESC") fun inFolder(folder: String?): Flow<List<BookmarkEntity>>
    @Query("SELECT * FROM bookmarks WHERE title LIKE :q OR url LIKE :q OR tags LIKE :q ORDER BY createdAt DESC") fun search(q: String): Flow<List<BookmarkEntity>>
    @Query("SELECT * FROM bookmarks WHERE readingList = 1 ORDER BY createdAt DESC") fun readingList(): Flow<List<BookmarkEntity>>
    @Query("SELECT * FROM bookmarks WHERE quickAccess = 1 ORDER BY createdAt") fun quickAccess(): Flow<List<BookmarkEntity>>
    @Query("SELECT * FROM bookmarks") suspend fun all(): List<BookmarkEntity>
    @Query("SELECT * FROM bookmarks WHERE dupKey = :k LIMIT 1") suspend fun byKey(k: String): BookmarkEntity?
    @Query("SELECT * FROM bookmarks WHERE dupKey = :k LIMIT 1") fun observeByKey(k: String): Flow<BookmarkEntity?>
    @Upsert suspend fun upsert(b: BookmarkEntity)
    @Upsert suspend fun upsertAll(b: List<BookmarkEntity>)
    @Query("DELETE FROM bookmarks WHERE id = :id") suspend fun delete(id: String)
    @Query("SELECT * FROM bookmark_folders ORDER BY position, name") fun folders(): Flow<List<BookmarkFolderEntity>>
    @Query("SELECT * FROM bookmark_folders") suspend fun allFolders(): List<BookmarkFolderEntity>
    @Upsert suspend fun upsertFolder(f: BookmarkFolderEntity)
    @Query("DELETE FROM bookmark_folders WHERE id = :id") suspend fun deleteFolder(id: String)
    @Query("UPDATE bookmarks SET folderId = :to WHERE folderId = :from") suspend fun moveAll(from: String, to: String?)
    @Query("SELECT dupKey FROM bookmarks GROUP BY dupKey HAVING COUNT(*) > 1") suspend fun duplicateKeys(): List<String>
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY startedAt DESC") fun observe(): Flow<List<DownloadEntity>>
    @Query("SELECT * FROM downloads WHERE id = :id") suspend fun get(id: String): DownloadEntity?
    @Query("SELECT * FROM downloads") suspend fun all(): List<DownloadEntity>
    @Query("SELECT * FROM downloads WHERE url = :url AND status = 'DONE' LIMIT 1") suspend fun doneForUrl(url: String): DownloadEntity?
    @Upsert suspend fun upsert(d: DownloadEntity)
    @Query("UPDATE downloads SET doneBytes = :done, totalBytes = :total, status = :status WHERE id = :id") suspend fun progress(id: String, done: Long, total: Long, status: String)
    @Query("DELETE FROM downloads WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM downloads WHERE status IN ('DONE','FAILED','CANCELLED')") suspend fun clearFinished()
    @Query("DELETE FROM downloads") suspend fun deleteAll()
    @Query("SELECT COUNT(*) FROM downloads WHERE status = 'RUNNING' AND sourceTabId = :tabId") suspend fun runningFor(tabId: String): Int
    @Query("SELECT COALESCE(SUM(doneBytes),0) FROM downloads WHERE status = 'DONE'") suspend fun totalBytes(): Long
}

@Dao
interface SiteDao {
    @Query("SELECT * FROM site_prefs WHERE domain = :d") suspend fun get(d: String): SitePrefEntity?
    @Query("SELECT * FROM site_prefs ORDER BY domain") fun observe(): Flow<List<SitePrefEntity>>
    @Upsert suspend fun upsert(p: SitePrefEntity)
    @Query("DELETE FROM site_prefs WHERE domain = :d") suspend fun delete(d: String)
    @Query("DELETE FROM site_prefs") suspend fun deleteAll()
    @Query("SELECT domain FROM site_prefs WHERE filtering = 0") suspend fun filteringOff(): List<String>
    @Query("SELECT * FROM domains WHERE domain = :d") suspend fun domain(d: String): DomainEntity?
    @Upsert suspend fun upsertDomain(d: DomainEntity)
    @Query("UPDATE domains SET blockedRequests = blockedRequests + :n WHERE domain = :d") suspend fun addBlocked(d: String, n: Long)
    @Query("SELECT * FROM domains ORDER BY blockedRequests DESC LIMIT 20") suspend fun topBlocked(): List<DomainEntity>
    @Query("SELECT COALESCE(SUM(blockedRequests),0) FROM domains") suspend fun totalBlocked(): Long
    @Query("DELETE FROM domains") suspend fun deleteDomains()
}

@Dao
interface AddonDao {
    @Query("SELECT * FROM userscripts ORDER BY name") fun observeScripts(): Flow<List<UserScriptEntity>>
    @Query("SELECT * FROM userscripts WHERE enabled = 1") suspend fun enabledScripts(): List<UserScriptEntity>
    @Query("SELECT * FROM userscripts") suspend fun allScripts(): List<UserScriptEntity>
    @Query("SELECT * FROM userscripts WHERE id = :id") suspend fun script(id: String): UserScriptEntity?
    @Upsert suspend fun upsertScript(s: UserScriptEntity)
    @Query("DELETE FROM userscripts WHERE id = :id") suspend fun deleteScript(id: String)
    @Query("SELECT * FROM extensions") suspend fun extensions(): List<ExtensionEntity>
    @Query("SELECT * FROM extensions") fun observeExtensions(): Flow<List<ExtensionEntity>>
    @Upsert suspend fun upsertExtension(e: ExtensionEntity)
    @Query("DELETE FROM extensions WHERE id = :id") suspend fun deleteExtension(id: String)
    @Insert suspend fun addPermission(p: ExtensionPermissionEntity)
    @Query("DELETE FROM extension_permissions WHERE extensionId = :id") suspend fun deletePermissions(id: String)
    @Query("SELECT * FROM extension_permissions WHERE extensionId = :id") suspend fun permissions(id: String): List<ExtensionPermissionEntity>
    @Query("SELECT * FROM market_sources ORDER BY addedAt") fun observeSources(): Flow<List<MarketSourceEntity>>
    @Query("SELECT * FROM market_sources") suspend fun sources(): List<MarketSourceEntity>
    @Upsert suspend fun upsertSource(s: MarketSourceEntity)
    @Query("DELETE FROM market_sources WHERE url = :url") suspend fun deleteSource(url: String)
}

@Dao
interface VaultDao {
    @Query("SELECT * FROM vault_meta WHERE id = 1") suspend fun meta(): VaultMetaEntity?
    @Upsert suspend fun putMeta(m: VaultMetaEntity)
    @Query("SELECT * FROM vault_entries") suspend fun entries(): List<VaultEntryEntity>
    @Upsert suspend fun upsert(e: VaultEntryEntity)
    @Query("DELETE FROM vault_entries WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM vault_entries") suspend fun deleteAll()
    @Query("DELETE FROM vault_meta") suspend fun deleteMeta()
}

@Dao
interface FilterDao {
    @Query("SELECT * FROM filter_lists ORDER BY builtIn DESC, name") fun observe(): Flow<List<FilterListEntity>>
    @Query("SELECT * FROM filter_lists") suspend fun all(): List<FilterListEntity>
    @Upsert suspend fun upsert(f: FilterListEntity)
    @Query("DELETE FROM filter_lists WHERE id = :id") suspend fun delete(id: String)
    @Query("SELECT * FROM custom_filters ORDER BY createdAt DESC") fun observeCustom(): Flow<List<CustomFilterEntity>>
    @Query("SELECT * FROM custom_filters") suspend fun custom(): List<CustomFilterEntity>
    @Insert suspend fun addCustom(c: CustomFilterEntity)
    @Query("DELETE FROM custom_filters WHERE id = :id") suspend fun deleteCustom(id: Long)
}

@Dao
interface MiscDao {
    @Insert suspend fun log(r: ResourceLogEntity)
    @Query("SELECT * FROM resource_logs ORDER BY at DESC LIMIT 60") suspend fun recentLogs(): List<ResourceLogEntity>
    @Query("DELETE FROM resource_logs WHERE at < :before") suspend fun trimLogs(before: Long)
    @Insert suspend fun importJob(j: ImportJobEntity)
    @Insert suspend fun exportJob(j: ExportJobEntity)
    @Upsert suspend fun stat(s: StorageStatEntity)
    @Query("SELECT * FROM recently_closed ORDER BY closedAt DESC LIMIT 50") fun observeClosed(): Flow<List<RecentlyClosedEntity>>
    @Query("SELECT * FROM recently_closed ORDER BY closedAt DESC LIMIT 1") suspend fun lastClosed(): RecentlyClosedEntity?
    @Query("SELECT * FROM recently_closed WHERE id = :id") suspend fun closedById(id: Long): RecentlyClosedEntity?
    @Insert suspend fun addClosed(r: RecentlyClosedEntity)
    @Query("DELETE FROM recently_closed WHERE id = :id") suspend fun deleteClosed(id: Long)
    @Query("DELETE FROM recently_closed") suspend fun clearClosed()
    @Query("SELECT thumbnailHash FROM recently_closed WHERE thumbnailHash IS NOT NULL") suspend fun closedThumbnailRefs(): List<String>
    @Query("DELETE FROM recently_closed WHERE id NOT IN (SELECT id FROM recently_closed ORDER BY closedAt DESC LIMIT 50)") suspend fun trimClosed()
    @Query("SELECT * FROM search_engines ORDER BY position") fun observeEngines(): Flow<List<SearchEngineEntity>>
    @Query("SELECT * FROM search_engines ORDER BY position") suspend fun engines(): List<SearchEngineEntity>
    @Upsert suspend fun upsertEngine(e: SearchEngineEntity)
    @Query("DELETE FROM search_engines WHERE id = :id") suspend fun deleteEngine(id: String)
}
