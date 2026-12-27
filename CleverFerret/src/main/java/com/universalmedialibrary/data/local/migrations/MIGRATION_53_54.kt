package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.universalmedialibrary.data.local.MediaFtsTriggerInstaller

/**
 * Migration from version 53 to 54.
 *
 * Idempotently reconciles any missing historical v44-v48 schema elements (`media_fts`,
 * `media_cache_items`, `pdf_ocr_cache`, `comic_reading_sessions.readingDirection`,
 * `media_items` download columns, and `opds_catalogs.password` removal), installs all
 * canonical `media_fts` triggers, and backfills `media_fts` without duplicate rows.
 */
@Suppress("TooGenericExceptionCaught")
val MIGRATION_53_54: Migration = object : Migration(53, 54) {
    override fun migrate(database: SupportSQLiteDatabase) {
        ensureMediaFtsTable(database)
        ensureHistoricalTables(database)
        ensureHistoricalColumns(database)
        MediaFtsTriggerInstaller.installTriggers(database)
        MediaFtsTriggerInstaller.backfillIndex(database)
    }

    private fun ensureMediaFtsTable(database: SupportSQLiteDatabase) {
        // Recreate media_fts with canonical Room FTS4 DDL (drops legacy tokenize=unicode61 options)
        // before installing triggers and backfilling immediately below.
        database.execSQL("DROP TABLE IF EXISTS `media_fts`")
        database.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS `media_fts` USING FTS4(
                `title` TEXT NOT NULL,
                `creator` TEXT NOT NULL,
                `series` TEXT NOT NULL,
                `tags` TEXT NOT NULL,
                `summary` TEXT NOT NULL,
                `media_type` TEXT NOT NULL,
                `item_id` INTEGER NOT NULL,
                `item_source` TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun ensureHistoricalTables(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `media_cache_items` (
                `itemId` INTEGER NOT NULL,
                `remoteUri` TEXT NOT NULL,
                `downloadUrl` TEXT NOT NULL,
                `localPath` TEXT NOT NULL,
                `fileSize` INTEGER NOT NULL,
                `downloadedBytes` INTEGER NOT NULL,
                `downloadState` TEXT NOT NULL,
                `priority` TEXT NOT NULL,
                `isPinned` INTEGER NOT NULL,
                `lastAccessed` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `errorMessage` TEXT,
                PRIMARY KEY(`itemId`)
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_media_cache_items_remoteUri` ON `media_cache_items` (`remoteUri`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_media_cache_items_downloadState` ON `media_cache_items` (`downloadState`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_media_cache_items_isPinned` ON `media_cache_items` (`isPinned`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_media_cache_items_lastAccessed` ON `media_cache_items` (`lastAccessed`)"
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `pdf_ocr_cache` (
                `fileHash` TEXT NOT NULL,
                `pageIndex` INTEGER NOT NULL,
                `text` TEXT NOT NULL,
                `timestamp` INTEGER NOT NULL,
                `fileSize` INTEGER NOT NULL,
                `lastModified` INTEGER NOT NULL,
                PRIMARY KEY(`fileHash`, `pageIndex`)
            )
            """.trimIndent()
        )
    }

    private fun ensureHistoricalColumns(database: SupportSQLiteDatabase) {
        val comicColumns = getTableColumns(database, "comic_reading_sessions")
        if (comicColumns.isNotEmpty() && "readingDirection" !in comicColumns) {
            database.execSQL(
                "ALTER TABLE `comic_reading_sessions` ADD COLUMN `readingDirection` TEXT NOT NULL DEFAULT 'LEFT_TO_RIGHT'"
            )
        }

        val mediaItemColumns = getTableColumns(database, "media_items")
        if (mediaItemColumns.isNotEmpty()) {
            if ("localCachePath" !in mediaItemColumns) {
                database.execSQL("ALTER TABLE `media_items` ADD COLUMN `localCachePath` TEXT DEFAULT NULL")
            }
            if ("downloadStatus" !in mediaItemColumns) {
                database.execSQL(
                    "ALTER TABLE `media_items` ADD COLUMN `downloadStatus` TEXT NOT NULL DEFAULT 'NOT_DOWNLOADED'"
                )
            }
            if ("downloadProgress" !in mediaItemColumns) {
                database.execSQL(
                    "ALTER TABLE `media_items` ADD COLUMN `downloadProgress` REAL NOT NULL DEFAULT 0.0"
                )
            }
        }

        val opdsColumns = getTableColumns(database, "opds_catalogs")
        if ("password" in opdsColumns) {
            MIGRATION_47_48.migrate(database)
        }
    }

    private fun getTableColumns(database: SupportSQLiteDatabase, tableName: String): Set<String> {
        val columns = mutableSetOf<String>()
        try {
            database.query("PRAGMA table_info(`$tableName`)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (nameIdx >= 0 && cursor.moveToNext()) {
                    columns.add(cursor.getString(nameIdx))
                }
            }
        } catch (_: Exception) {
            // Relaxed mocks or absent tables return empty set
        }
        return columns
    }
}
