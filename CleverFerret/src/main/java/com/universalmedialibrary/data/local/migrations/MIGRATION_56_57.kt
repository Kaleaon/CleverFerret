package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val MIGRATION_56_57_START = 56
private const val MIGRATION_56_57_END = 57

private const val ADD_LOCATOR_COLUMN_SQL =
    "ALTER TABLE `media_progress` ADD COLUMN `locator` TEXT"

private val DELETE_STALE_MEDIA_PROGRESS_SQL = """
    DELETE FROM `media_progress`
    WHERE EXISTS (
        SELECT 1
        FROM `reading_progress` rp
        LEFT JOIN `media_items` mi ON mi.itemId = rp.itemId
        WHERE CAST(rp.itemId AS TEXT) = `media_progress`.mediaItemId
          AND COALESCE(mi.mediaType, 'BOOK') = `media_progress`.mediaType
          AND MAX(COALESCE(rp.lastUpdate, 0), COALESCE(rp.lastModified, 0)) > `media_progress`.lastUpdated
    )
""".trimIndent()

private val BACKFILL_READING_PROGRESS_WITH_LOCATOR_SQL = """
    INSERT OR IGNORE INTO `media_progress` (
        `mediaItemId`, `mediaType`, `positionMs`, `durationMs`,
        `currentPage`, `totalPages`, `currentChapter`, `percentage`,
        `isCompleted`, `lastUpdated`, `locator`
    )
    SELECT
        CAST(rp.itemId AS TEXT),
        COALESCE(mi.mediaType, 'BOOK'),
        COALESCE(rp.currentPosition, 0),
        0,
        COALESCE(rp.currentPage, 0),
        0,
        COALESCE(rp.currentChapter, 0),
        CASE
            WHEN COALESCE(rp.isCompleted, 0) = 1 THEN 1.0
            WHEN rp.percentage IS NULL OR rp.percentage < 0.0 THEN 0.0
            WHEN rp.percentage > 1.0 AND rp.percentage <= 100.0 THEN rp.percentage / 100.0
            WHEN rp.percentage > 100.0 THEN 1.0
            ELSE rp.percentage
        END,
        COALESCE(rp.isCompleted, 0),
        MAX(COALESCE(rp.lastUpdate, 0), COALESCE(rp.lastModified, 0)),
        rp.locator
    FROM `reading_progress` rp
    LEFT JOIN `media_items` mi ON mi.itemId = rp.itemId
    ORDER BY MAX(COALESCE(rp.lastUpdate, 0), COALESCE(rp.lastModified, 0)) DESC
""".trimIndent()

private val BACKFILL_MISSING_LOCATOR_FOR_EQUAL_TIMESTAMP_SQL = """
    UPDATE `media_progress`
    SET `locator` = (
        SELECT rp.locator
        FROM `reading_progress` rp
        LEFT JOIN `media_items` mi ON mi.itemId = rp.itemId
        WHERE CAST(rp.itemId AS TEXT) = `media_progress`.mediaItemId
          AND COALESCE(mi.mediaType, 'BOOK') = `media_progress`.mediaType
          AND rp.locator IS NOT NULL
          AND MAX(COALESCE(rp.lastUpdate, 0), COALESCE(rp.lastModified, 0)) >= `media_progress`.lastUpdated
        ORDER BY MAX(COALESCE(rp.lastUpdate, 0), COALESCE(rp.lastModified, 0)) DESC
        LIMIT 1
    )
    WHERE `locator` IS NULL
      AND EXISTS (
          SELECT 1
          FROM `reading_progress` rp
          LEFT JOIN `media_items` mi ON mi.itemId = rp.itemId
          WHERE CAST(rp.itemId AS TEXT) = `media_progress`.mediaItemId
            AND COALESCE(mi.mediaType, 'BOOK') = `media_progress`.mediaType
            AND rp.locator IS NOT NULL
            AND MAX(COALESCE(rp.lastUpdate, 0), COALESCE(rp.lastModified, 0)) >= `media_progress`.lastUpdated
      )
""".trimIndent()

/**
 * Migration from version 56 to 57.
 * 1. Adds nullable `locator` column to `media_progress` so reader position locators survive consolidation.
 * 2. Backfills `reading_progress` rows into `media_progress`, keeping the newest timestamp per item
 *    and never overwriting a newer `media_progress` row.
 */
val MIGRATION_56_57: Migration = object : Migration(MIGRATION_56_57_START, MIGRATION_56_57_END) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(ADD_LOCATOR_COLUMN_SQL)
        database.execSQL(DELETE_STALE_MEDIA_PROGRESS_SQL)
        database.execSQL(BACKFILL_READING_PROGRESS_WITH_LOCATOR_SQL)
        database.execSQL(BACKFILL_MISSING_LOCATOR_FOR_EQUAL_TIMESTAMP_SQL)
    }
}
