package app.geckobrowser.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
    version = 2,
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
        /** v1 -> v2: only new columns with defaults; no data is changed or removed. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "ALTER TABLE tabs ADD COLUMN favourite INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE tabs ADD COLUMN priority INTEGER NOT NULL DEFAULT 2",
                    "ALTER TABLE snapshots ADD COLUMN tags TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE snapshots ADD COLUMN favourite INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE snapshots ADD COLUMN language TEXT",
                    "ALTER TABLE userscripts ADD COLUMN requiresJson TEXT NOT NULL DEFAULT '[]'",
                    "ALTER TABLE userscripts ADD COLUMN resourcesJson TEXT NOT NULL DEFAULT '{}'",
                    "ALTER TABLE userscripts ADD COLUMN blockedDomains TEXT NOT NULL DEFAULT ''",
                    "ALTER TABLE vault_meta ADD COLUMN recoverySalt TEXT",
                    "ALTER TABLE vault_meta ADD COLUMN recoveryWrappedKey TEXT",
                    "ALTER TABLE vault_meta ADD COLUMN failedAttempts INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE vault_meta ADD COLUMN lockedUntil INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE downloads ADD COLUMN rangeSupport INTEGER NOT NULL DEFAULT -1",
                    "ALTER TABLE downloads ADD COLUMN sha256 TEXT",
                    "ALTER TABLE downloads ADD COLUMN retries INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE downloads ADD COLUMN waitingFor TEXT",
                ).forEach { db.execSQL(it) }
            }
        }

        fun create(context: Context): BrowserDb =
            Room.databaseBuilder(context, BrowserDb::class.java, "browser.db")
                // Future schema changes add Migration objects here; destructive fallback is never enabled.
                .addMigrations(MIGRATION_1_2)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
