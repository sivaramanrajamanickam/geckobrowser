package app.geckobrowser.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

/* All persistent records. Binary data (thumbnails, PDFs) live in files; rows hold references. */

@Entity(tableName = "workspaces")
data class WorkspaceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val color: Long,
    /** true = own cookie jar and site storage (Gecko context id) */
    val isolated: Boolean,
    val position: Int,
    val createdAt: Long,
)

@Entity(
    tableName = "tab_groups",
    foreignKeys = [ForeignKey(entity = WorkspaceEntity::class, parentColumns = ["id"], childColumns = ["workspaceId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("workspaceId")],
)
data class TabGroupEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val name: String,
    val color: Long,
    val pinned: Boolean = false,
    val protected: Boolean = false,
    val auto: Boolean = false,
    val createdAt: Long,
)

@Entity(
    tableName = "tabs",
    indices = [Index("workspaceId"), Index("groupId"), Index("state"), Index("lastAccessedAt"), Index("dupKey")],
)
data class TabEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val domain: String,
    val dupKey: String,
    val faviconUrl: String? = null,
    val thumbnailHash: String? = null,
    val snapshotId: String? = null,
    /** LIVE / SUSPENDED / ARCHIVED (core.TabState) */
    val state: String,
    val workspaceId: String,
    val groupId: String? = null,
    val createdAt: Long,
    val lastAccessedAt: Long,
    val lastArchivedAt: Long = 0,
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val isPinned: Boolean = false,
    val isProtected: Boolean = false,
    val desktopMode: Boolean = false,
    val zoom: Float = 1f,
    val tags: String = "",
    val position: Long = 0,
    val deepStored: Boolean = false,
    val crashed: Boolean = false,
    val parentId: String? = null,
    /** v2: archive favourite */
    val favourite: Boolean = false,
    /** v2: TabPriority ordinal (0 critical, 1 high, 2 normal, 3 low) */
    val priority: Int = 2,
)

/** Engine session history (back/forward list) for a tab, kept separately because it can be large. */
@Entity(tableName = "sessions")
data class SessionStateEntity(@PrimaryKey val tabId: String, val state: String, val savedAt: Long)

/** One stored, deduplicated image file (thumbnails, favicons, full-page captures). */
@Entity(tableName = "images")
data class ImageEntity(
    @PrimaryKey val hash: String,
    val path: String,
    val bytes: Long,
    val width: Int,
    val height: Int,
    val format: String,
    val kind: String,
    val refCount: Int,
    val lastUsedAt: Long,
)

@Entity(tableName = "snapshots", indices = [Index("url")])
data class SnapshotEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    /** "pdf" offline copy, "image" full-page picture, "text" reader text only */
    val kind: String,
    val path: String?,
    val bytes: Long,
    val contentHash: String?,
    val createdAt: Long,
    val protected: Boolean = false,
    /** v2 */
    val tags: String = "",
    val favourite: Boolean = false,
    val language: String? = null,
)

/** Files belonging to a snapshot (for future multi-file formats); one row per file. */
@Entity(tableName = "snapshot_assets", indices = [Index("snapshotId")])
data class SnapshotAssetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val snapshotId: String,
    val hash: String,
    val path: String,
    val bytes: Long,
)

/** Full-text index of page text so the archive can be searched by content. */
@Fts4
@Entity(tableName = "page_text")
data class PageTextEntity(
    val url: String,
    val title: String,
    val body: String,
    val savedAt: Long,
)

@Entity(tableName = "history", indices = [Index("url"), Index("visitedAt"), Index("domain")])
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val domain: String,
    val visitedAt: Long,
    val visitCount: Int = 1,
)

@Entity(tableName = "bookmark_folders")
data class BookmarkFolderEntity(@PrimaryKey val id: String, val name: String, val parentId: String?, val position: Int)

@Entity(tableName = "bookmarks", indices = [Index("folderId"), Index("dupKey")])
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val dupKey: String,
    val folderId: String?,
    val tags: String = "",
    val createdAt: Long,
    val snapshotId: String? = null,
    val quickAccess: Boolean = false,
    val readingList: Boolean = false,
    val read: Boolean = false,
)

@Entity(tableName = "downloads", indices = [Index("startedAt")])
data class DownloadEntity(
    @PrimaryKey val id: String,
    val url: String,
    val fileName: String,
    val mimeType: String?,
    val destUri: String?,
    val totalBytes: Long,
    val doneBytes: Long,
    /** QUEUED, RUNNING, PAUSED, DONE, FAILED, CANCELLED */
    val status: String,
    val error: String? = null,
    val startedAt: Long,
    val finishedAt: Long = 0,
    val dangerous: Boolean = false,
    val referrer: String? = null,
    val sourceTabId: String? = null,
    /** v2: -1 unknown, 0 server can't resume, 1 server supports HTTP Range */
    val rangeSupport: Int = -1,
    val sha256: String? = null,
    val retries: Int = 0,
    /** v2: why a queued download is waiting ("wifi", "network") */
    val waitingFor: String? = null,
)

@Entity(tableName = "domains")
data class DomainEntity(@PrimaryKey val domain: String, val firstSeen: Long, val visits: Int, val blockedRequests: Long = 0)

@Entity(tableName = "site_prefs")
data class SitePrefEntity(
    @PrimaryKey val domain: String,
    val zoom: Float? = null,
    val textZoom: Float? = null,
    val desktopMode: Boolean? = null,
    val javascript: Boolean? = null,
    val filtering: Boolean? = null,
    val popups: Boolean? = null,
    val readerFont: Float? = null,
    val navigator: Boolean? = null,
    val cookies: String? = null,
)

@Entity(tableName = "extensions")
data class ExtensionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val version: String,
    val source: String,
    val marketId: String? = null,
    val installedAt: Long,
    val compat: String = "",
)

@Entity(tableName = "extension_permissions", indices = [Index("extensionId")])
data class ExtensionPermissionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val extensionId: String,
    val permission: String,
    val granted: Boolean,
)

@Entity(tableName = "userscripts")
data class UserScriptEntity(
    @PrimaryKey val id: String,
    val name: String,
    val version: String,
    val metaJson: String,
    val source: String,
    val enabled: Boolean,
    val installedFrom: String?,
    val marketId: String? = null,
    val updatedAt: Long,
    /** JSON list of previous {version, source} for rollback */
    val history: String = "[]",
    /** v2: cached @require files [{url, path, sha256}] */
    val requiresJson: String = "[]",
    /** v2: cached @resource files {name: {url, path, mime, sha256}} */
    val resourcesJson: String = "{}",
    /** v2: comma-separated domains where the person turned this script off */
    val blockedDomains: String = "",
)

@Entity(tableName = "vault_meta")
data class VaultMetaEntity(
    @PrimaryKey val id: Int = 1,
    val salt: String,
    val kdfJson: String,
    /** data key sealed with the master password key */
    val wrappedKey: String,
    /** data key sealed with the biometric Keystore key; null when biometrics are off */
    val bioWrappedKey: String? = null,
    val createdAt: Long,
    /** v2: data key sealed with the offline recovery key; null when no recovery key exists */
    val recoverySalt: String? = null,
    val recoveryWrappedKey: String? = null,
    /** v2: brute-force protection */
    val failedAttempts: Int = 0,
    val lockedUntil: Long = 0,
)

@Entity(tableName = "vault_entries")
data class VaultEntryEntity(@PrimaryKey val id: String, val blob: String, val updatedAt: Long)

@Entity(tableName = "filter_lists")
data class FilterListEntity(
    @PrimaryKey val id: String,
    val name: String,
    val url: String,
    val category: String,
    val enabled: Boolean,
    val builtIn: Boolean,
    val lastUpdated: Long = 0,
    val ruleCount: Int = 0,
    val lastError: String? = null,
)

@Entity(tableName = "custom_filters")
data class CustomFilterEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val rule: String, val createdAt: Long)

@Entity(tableName = "resource_logs", indices = [Index("at")])
data class ResourceLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val totalPssKb: Long,
    val liveTabs: Int,
    val suspendedTabs: Int,
    val archivedTabs: Int,
)

@Entity(tableName = "import_jobs")
data class ImportJobEntity(@PrimaryKey val id: String, val format: String, val total: Int, val imported: Int, val failed: Int, val at: Long)

@Entity(tableName = "export_jobs")
data class ExportJobEntity(@PrimaryKey val id: String, val kind: String, val items: Int, val encrypted: Boolean, val at: Long)

@Entity(tableName = "storage_stats")
data class StorageStatEntity(@PrimaryKey val category: String, val bytes: Long, val at: Long)

@Entity(tableName = "recently_closed", indices = [Index("closedAt")])
data class RecentlyClosedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val workspaceId: String,
    val thumbnailHash: String?,
    val closedAt: Long,
    val sessionState: String?,
)

@Entity(tableName = "search_engines")
data class SearchEngineEntity(
    @PrimaryKey val id: String,
    val name: String,
    val searchUrl: String,
    val suggestUrl: String?,
    val builtIn: Boolean,
    val position: Int,
)

@Entity(tableName = "market_sources")
data class MarketSourceEntity(@PrimaryKey val url: String, val name: String, val addedAt: Long, val lastFetched: Long = 0, val lastError: String? = null)
