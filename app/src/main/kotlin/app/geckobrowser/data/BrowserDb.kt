package app.geckobrowser.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        WorkspaceEntity::class, TabGroupEntity::class, TabEntity::class, SessionStateEntity::class, ImageEntity::class,
        SnapshotEntity::class, SnapshotAssetEntity::class, PageTextEntity::class, HistoryEntity::class,
        BookmarkFolderEntity::class, BookmarkEntity::class, DownloadEntity::class, DomainEntity::class, SitePrefEntity::class,
        ExtensionEntity::class, ExtensionPermissionEntity::class, UserScriptEntity::class, VaultMetaEntity::class,
        VaultEntryEntity::class, FilterListEntity::class, CustomFilterEntity::class, ResourceLogEntity::class,
        ImportJobEntity::class, ExportJobEntity::class, StorageStatEntity::class, RecentlyClosedEntity::class,
        SearchEngineEntity::class, MarketSourceEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class BrowserDb : RoomDatabase() {
    abstract fun tabs(): TabDao
    abstract fun sessions(): SessionDao
    abstract fun workspaces(): WorkspaceDao
    abstract fun images(): ImageDao
    abstract fun snapshots(): SnapshotDao
    abstract fun history(): HistoryDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun downloads(): DownloadDao
    abstract fun sites(): SiteDao
    abstract fun addons(): AddonDao
    abstract fun vault(): VaultDao
    abstract fun filters(): FilterDao
    abstract fun misc(): MiscDao

    companion object {
        fun create(context: Context): BrowserDb =
            Room.databaseBuilder(context, BrowserDb::class.java, "browser.db")
                // Future schema changes add Migration objects here; destructive fallback is never enabled.
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
