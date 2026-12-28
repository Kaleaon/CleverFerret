package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val MIGRATION_58_59_START = 58
private const val MIGRATION_58_59_END = 59

private const val ADD_SEQUENCE_NUMBER_SQL =
    "ALTER TABLE `media_progress` ADD COLUMN `sequenceNumber` INTEGER NOT NULL DEFAULT 0"

private const val ADD_VECTOR_CLOCK_SQL =
    "ALTER TABLE `media_progress` ADD COLUMN `vectorClock` TEXT NOT NULL DEFAULT '{}'"

private val BACKFILL_CAUSAL_METADATA_SQL = """
    UPDATE `media_progress`
    SET
        `sequenceNumber` = COALESCE(
            (
                SELECT rp.`sequenceNumber`
                FROM `reading_progress` rp
                LEFT JOIN `media_items` mi ON mi.`itemId` = rp.`itemId`
                WHERE CAST(rp.`itemId` AS TEXT) = `media_progress`.`mediaItemId`
                  AND COALESCE(NULLIF(mi.`mediaType`, ''), 'BOOK') = `media_progress`.`mediaType`
                ORDER BY MAX(COALESCE(rp.`lastUpdate`, 0), COALESCE(rp.`lastModified`, 0)) DESC
                LIMIT 1
            ),
            `sequenceNumber`
        ),
        `vectorClock` = COALESCE(
            (
                SELECT COALESCE(NULLIF(rp.`vectorClock`, ''), '{}')
                FROM `reading_progress` rp
                LEFT JOIN `media_items` mi ON mi.`itemId` = rp.`itemId`
                WHERE CAST(rp.`itemId` AS TEXT) = `media_progress`.`mediaItemId`
                  AND COALESCE(NULLIF(mi.`mediaType`, ''), 'BOOK') = `media_progress`.`mediaType`
                ORDER BY MAX(COALESCE(rp.`lastUpdate`, 0), COALESCE(rp.`lastModified`, 0)) DESC
                LIMIT 1
            ),
            `vectorClock`
        )
    WHERE EXISTS (
        SELECT 1
        FROM `reading_progress` rp
        LEFT JOIN `media_items` mi ON mi.`itemId` = rp.`itemId`
        WHERE CAST(rp.`itemId` AS TEXT) = `media_progress`.`mediaItemId`
          AND COALESCE(NULLIF(mi.`mediaType`, ''), 'BOOK') = `media_progress`.`mediaType`
    )
""".trimIndent()

private val BACKFILL_REMAINING_READING_PROGRESS_SQL = """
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
        `locator`,
        `sequenceNumber`,
        `vectorClock`
    )
    SELECT
        CAST(rp.`itemId` AS TEXT) AS `mediaItemId`,
        COALESCE(NULLIF(mi.`mediaType`, ''), 'BOOK') AS `mediaType`,
        COALESCE(rp.`currentPosition`, 0) AS `positionMs`,
        0 AS `durationMs`,
        COALESCE(rp.`currentPage`, 0) AS `currentPage`,
        0 AS `totalPages`,
        COALESCE(rp.`currentChapter`, 0) AS `currentChapter`,
        CASE
            WHEN COALESCE(rp.`isCompleted`, 0) = 1 THEN 1.0
            WHEN rp.`percentage` IS NULL OR rp.`percentage` < 0.0 THEN 0.0
            WHEN rp.`percentage` > 1.0 AND rp.`percentage` <= 100.0 THEN rp.`percentage` / 100.0
            WHEN rp.`percentage` > 100.0 THEN 1.0
            ELSE rp.`percentage`
        END AS `percentage`,
        COALESCE(rp.`isCompleted`, 0) AS `isCompleted`,
        MAX(COALESCE(rp.`lastUpdate`, 0), COALESCE(rp.`lastModified`, 0)) AS `lastUpdated`,
        rp.`locator` AS `locator`,
        COALESCE(rp.`sequenceNumber`, 0) AS `sequenceNumber`,
        COALESCE(NULLIF(rp.`vectorClock`, ''), '{}') AS `vectorClock`
    FROM `reading_progress` rp
    LEFT JOIN `media_items` mi ON mi.`itemId` = rp.`itemId`
    ORDER BY MAX(COALESCE(rp.`lastUpdate`, 0), COALESCE(rp.`lastModified`, 0)) DESC
""".trimIndent()

/**
 * Migration from version 58 to 59.
 * Adds causal conflict resolution fields (`sequenceNumber`, `vectorClock`) to `media_progress`,
 * propagates causal metadata from `reading_progress`, and backfills any remaining
 * `reading_progress` rows into `media_progress` with percentages normalized to `0.0..1.0`.
 */
val MIGRATION_58_59: Migration = object : Migration(MIGRATION_58_59_START, MIGRATION_58_59_END) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(ADD_SEQUENCE_NUMBER_SQL)
        database.execSQL(ADD_VECTOR_CLOCK_SQL)
        database.execSQL(BACKFILL_CAUSAL_METADATA_SQL)
        database.execSQL(BACKFILL_REMAINING_READING_PROGRESS_SQL)
    }
}
