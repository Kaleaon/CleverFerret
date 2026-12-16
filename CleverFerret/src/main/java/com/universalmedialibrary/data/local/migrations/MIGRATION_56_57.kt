package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val MIGRATION_56_57_START = 56
private const val MIGRATION_56_57_END = 57

/**
 * Migration from version 56 to 57.
 * Adds causal conflict resolution fields (`sequenceNumber`, `vectorClock`) to `media_progress`
 * and backfills existing `reading_progress` rows into `media_progress` with percentages
 * normalized from `0..100` to `0.0..1.0`.
 */
val MIGRATION_56_57: Migration = object : Migration(MIGRATION_56_57_START, MIGRATION_56_57_END) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE `media_progress` ADD COLUMN `sequenceNumber` INTEGER NOT NULL DEFAULT 0"
        )
        database.execSQL(
            "ALTER TABLE `media_progress` ADD COLUMN `vectorClock` TEXT NOT NULL DEFAULT '{}'"
        )
        database.execSQL(
            """
            INSERT OR IGNORE INTO `media_progress` (
                `mediaItemId`,
                `mediaType`,
                `positionMs`,
                `durationMs`,
                `currentPage`,
                `totalPages`,
                `currentChapter`,
                `percentage`,
                `isCompleted`,
                `lastUpdated`,
                `sequenceNumber`,
                `vectorClock`
            )
            SELECT
                CAST(rp.`itemId` AS TEXT) AS `mediaItemId`,
                COALESCE(NULLIF(mi.`mediaType`, ''), 'BOOK') AS `mediaType`,
                rp.`currentPosition` AS `positionMs`,
                0 AS `durationMs`,
                rp.`currentPage` AS `currentPage`,
                0 AS `totalPages`,
                rp.`currentChapter` AS `currentChapter`,
                CASE
                    WHEN rp.`isCompleted` = 1 THEN 1.0
                    WHEN rp.`percentage` > 1.0 THEN MIN(1.0, rp.`percentage` / 100.0)
                    WHEN rp.`percentage` < 0.0 THEN 0.0
                    ELSE rp.`percentage`
                END AS `percentage`,
                rp.`isCompleted` AS `isCompleted`,
                MAX(rp.`lastUpdate`, rp.`lastModified`) AS `lastUpdated`,
                rp.`sequenceNumber` AS `sequenceNumber`,
                COALESCE(NULLIF(rp.`vectorClock`, ''), '{}') AS `vectorClock`
            FROM `reading_progress` rp
            LEFT JOIN `media_items` mi ON mi.`itemId` = rp.`itemId`
            ORDER BY MAX(rp.`lastUpdate`, rp.`lastModified`) DESC
            """.trimIndent()
        )
    }
}
