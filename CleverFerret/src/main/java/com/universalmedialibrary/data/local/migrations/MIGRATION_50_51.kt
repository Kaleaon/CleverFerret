package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private val CREATE_MEDIA_PROGRESS_TABLE_SQL = """
    CREATE TABLE IF NOT EXISTS `media_progress` (
        `mediaItemId` TEXT NOT NULL,
        `mediaType` TEXT NOT NULL,
        `positionMs` INTEGER NOT NULL,
        `durationMs` INTEGER NOT NULL,
        `currentPage` INTEGER NOT NULL,
        `totalPages` INTEGER NOT NULL,
        `currentChapter` INTEGER NOT NULL,
        `percentage` REAL NOT NULL,
        `isCompleted` INTEGER NOT NULL,
        `lastUpdated` INTEGER NOT NULL,
        PRIMARY KEY(`mediaItemId`, `mediaType`)
    )
""".trimIndent()

private val BACKFILL_READING_PROGRESS_SQL = """
    INSERT OR IGNORE INTO `media_progress` (
        `mediaItemId`, `mediaType`, `positionMs`, `durationMs`,
        `currentPage`, `totalPages`, `currentChapter`, `percentage`,
        `isCompleted`, `lastUpdated`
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
            WHEN rp.percentage IS NULL THEN 0.0
            WHEN rp.percentage < 0.0 THEN 0.0
            WHEN rp.percentage > 1.0 THEN 1.0
            ELSE rp.percentage
        END,
        COALESCE(rp.isCompleted, 0),
        COALESCE(rp.lastUpdate, 0)
    FROM `reading_progress` rp
    LEFT JOIN `media_items` mi ON mi.itemId = rp.itemId
    ORDER BY rp.lastUpdate DESC
""".trimIndent()

private val BACKFILL_AUDIOBOOKS_SQL = """
    INSERT OR IGNORE INTO `media_progress` (
        `mediaItemId`, `mediaType`, `positionMs`, `durationMs`,
        `currentPage`, `totalPages`, `currentChapter`, `percentage`,
        `isCompleted`, `lastUpdated`
    )
    SELECT
        a.id,
        'AUDIOBOOK',
        COALESCE(a.lastPlayedPosition, 0) * 1000,
        COALESCE(a.duration, 0) * 1000,
        0,
        0,
        0,
        CASE
            WHEN COALESCE(a.isFinished, 0) = 1 THEN 1.0
            WHEN COALESCE(a.duration, 0) > 0 AND COALESCE(a.lastPlayedPosition, 0) > 0 THEN
                MIN(1.0, MAX(0.0, CAST(a.lastPlayedPosition AS REAL) / CAST(a.duration AS REAL)))
            ELSE 0.0
        END,
        COALESCE(a.isFinished, 0),
        COALESCE(a.lastPlayed, a.dateAdded, 0)
    FROM `audiobooks` a
    WHERE COALESCE(a.lastPlayedPosition, 0) > 0 OR COALESCE(a.isFinished, 0) = 1
""".trimIndent()

private val BACKFILL_PODCAST_EPISODES_SQL = """
    INSERT OR IGNORE INTO `media_progress` (
        `mediaItemId`, `mediaType`, `positionMs`, `durationMs`,
        `currentPage`, `totalPages`, `currentChapter`, `percentage`,
        `isCompleted`, `lastUpdated`
    )
    SELECT
        CAST(pe.id AS TEXT),
        'PODCAST',
        COALESCE(pe.playPosition, 0),
        COALESCE(pe.duration, 0),
        0,
        0,
        0,
        CASE
            WHEN COALESCE(pe.played, 0) = 1 THEN 1.0
            WHEN COALESCE(pe.duration, 0) > 0 AND COALESCE(pe.playPosition, 0) > 0 THEN
                MIN(1.0, MAX(0.0, CAST(pe.playPosition AS REAL) / CAST(pe.duration AS REAL)))
            ELSE 0.0
        END,
        COALESCE(pe.played, 0),
        COALESCE(pe.lastPlayedAt, pe.modifiedAt, 0)
    FROM `podcast_episodes` pe
    WHERE COALESCE(pe.playPosition, 0) > 0 OR COALESCE(pe.played, 0) = 1
""".trimIndent()

private val BACKFILL_DOWNLOADED_STORIES_SQL = """
    INSERT OR IGNORE INTO `media_progress` (
        `mediaItemId`, `mediaType`, `positionMs`, `durationMs`,
        `currentPage`, `totalPages`, `currentChapter`, `percentage`,
        `isCompleted`, `lastUpdated`
    )
    SELECT
        ds.id,
        'FANFICTION',
        0,
        0,
        0,
        0,
        COALESCE(ds.lastKnownChapters, 0),
        CASE
            WHEN COALESCE(ds.isCompleted, 0) = 1 THEN 1.0
            WHEN COALESCE(ds.totalChapters, 0) > 0 AND COALESCE(ds.lastKnownChapters, 0) > 0 THEN
                MIN(1.0, MAX(0.0, CAST(ds.lastKnownChapters AS REAL) / CAST(ds.totalChapters AS REAL)))
            ELSE 0.0
        END,
        COALESCE(ds.isCompleted, 0),
        COALESCE(ds.lastUpdated, 0)
    FROM `downloaded_stories` ds
    WHERE COALESCE(ds.lastKnownChapters, 0) > 0 OR COALESCE(ds.isCompleted, 0) = 1
""".trimIndent()

/**
 * Migration 50 -> 51:
 * 1. Creates centralized `media_progress` table with indexes on `lastUpdated`, `isCompleted`,
 *    `(isCompleted, lastUpdated)`, and `mediaType`.
 * 2. Backfills `media_progress` from legacy progress tables (`reading_progress`, `audiobooks`,
 *    `podcast_episodes`, and `downloaded_stories`), safely handling null or zero durations/positions.
 */
val MIGRATION_50_51: Migration = object : Migration(50, 51) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(CREATE_MEDIA_PROGRESS_TABLE_SQL)
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_media_progress_lastUpdated` ON `media_progress` (`lastUpdated`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_media_progress_isCompleted` ON `media_progress` (`isCompleted`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_media_progress_isCompleted_lastUpdated` " +
                "ON `media_progress` (`isCompleted`, `lastUpdated`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_media_progress_mediaType` ON `media_progress` (`mediaType`)"
        )
        database.execSQL(BACKFILL_READING_PROGRESS_SQL)
        database.execSQL(BACKFILL_AUDIOBOOKS_SQL)
        database.execSQL(BACKFILL_PODCAST_EPISODES_SQL)
        database.execSQL(BACKFILL_DOWNLOADED_STORIES_SQL)
    }
}
