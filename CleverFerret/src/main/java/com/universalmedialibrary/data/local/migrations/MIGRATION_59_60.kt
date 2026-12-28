package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val MIGRATION_59_60_START = 59
private const val MIGRATION_59_60_END = 60

private val CREATE_REMOTE_SYNC_CURSORS_SQL = """
    CREATE TABLE IF NOT EXISTS `remote_sync_cursors` (
        `serverType` TEXT NOT NULL,
        `serverId` INTEGER NOT NULL,
        `lastProcessedJournalId` INTEGER NOT NULL,
        `updatedAt` INTEGER NOT NULL,
        PRIMARY KEY(`serverType`, `serverId`)
    )
""".trimIndent()

private val CREATE_REMOTE_ITEM_MAPPINGS_SQL = """
    CREATE TABLE IF NOT EXISTS `remote_item_mappings` (
        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
        `localMediaItemId` INTEGER NOT NULL,
        `serverType` TEXT NOT NULL,
        `serverId` INTEGER NOT NULL,
        `remoteItemId` TEXT NOT NULL,
        `updatedAt` INTEGER NOT NULL
    )
""".trimIndent()

private const val CREATE_MAPPING_LOCAL_SERVER_INDEX_SQL =
    "CREATE UNIQUE INDEX IF NOT EXISTS " +
        "`index_remote_item_mappings_localMediaItemId_serverType_serverId` " +
        "ON `remote_item_mappings` (`localMediaItemId`, `serverType`, `serverId`)"

private const val CREATE_MAPPING_SERVER_REMOTE_INDEX_SQL =
    "CREATE UNIQUE INDEX IF NOT EXISTS " +
        "`index_remote_item_mappings_serverType_serverId_remoteItemId` " +
        "ON `remote_item_mappings` (`serverType`, `serverId`, `remoteItemId`)"

private const val CREATE_MAPPING_SERVER_INDEX_SQL =
    "CREATE INDEX IF NOT EXISTS " +
        "`index_remote_item_mappings_serverType_serverId` " +
        "ON `remote_item_mappings` (`serverType`, `serverId`)"

private val BACKFILL_PLEX_MAPPINGS_SQL = """
    INSERT OR IGNORE INTO `remote_item_mappings` (
        `localMediaItemId`,
        `serverType`,
        `serverId`,
        `remoteItemId`,
        `updatedAt`
    )
    SELECT
        `localMediaItemId`,
        'PLEX',
        `serverId`,
        `plexRatingKey`,
        `lastSynced`
    FROM `plex_media_items`
    WHERE `localMediaItemId` IS NOT NULL
      AND `plexRatingKey` != ''
""".trimIndent()

private val BACKFILL_JELLYFIN_MAPPINGS_SQL = """
    INSERT OR IGNORE INTO `remote_item_mappings` (
        `localMediaItemId`,
        `serverType`,
        `serverId`,
        `remoteItemId`,
        `updatedAt`
    )
    SELECT
        `itemId`,
        'JELLYFIN',
        CAST(substr(`filePath`, 12, instr(substr(`filePath`, 12), '/') - 1) AS INTEGER),
        substr(`filePath`, 12 + instr(substr(`filePath`, 12), '/')),
        `lastScanned`
    FROM `media_items`
    WHERE `filePath` LIKE 'jellyfin://%/%'
      AND instr(substr(`filePath`, 12), '/') > 1
      AND CAST(CAST(substr(`filePath`, 12, instr(substr(`filePath`, 12), '/') - 1) AS INTEGER) AS TEXT)
          = substr(`filePath`, 12, instr(substr(`filePath`, 12), '/') - 1)
      AND CAST(substr(`filePath`, 12, instr(substr(`filePath`, 12), '/') - 1) AS INTEGER) > 0
      AND substr(`filePath`, 12 + instr(substr(`filePath`, 12), '/')) != ''
""".trimIndent()

private val BACKFILL_EMBY_MAPPINGS_SQL = """
    INSERT OR IGNORE INTO `remote_item_mappings` (
        `localMediaItemId`,
        `serverType`,
        `serverId`,
        `remoteItemId`,
        `updatedAt`
    )
    SELECT
        `itemId`,
        'EMBY',
        CAST(substr(`filePath`, 8, instr(substr(`filePath`, 8), '/') - 1) AS INTEGER),
        substr(`filePath`, 8 + instr(substr(`filePath`, 8), '/')),
        `lastScanned`
    FROM `media_items`
    WHERE `filePath` LIKE 'emby://%/%'
      AND instr(substr(`filePath`, 8), '/') > 1
      AND CAST(CAST(substr(`filePath`, 8, instr(substr(`filePath`, 8), '/') - 1) AS INTEGER) AS TEXT)
          = substr(`filePath`, 8, instr(substr(`filePath`, 8), '/') - 1)
      AND CAST(substr(`filePath`, 8, instr(substr(`filePath`, 8), '/') - 1) AS INTEGER) > 0
      AND substr(`filePath`, 8 + instr(substr(`filePath`, 8), '/')) != ''
""".trimIndent()

private val SEED_ACTIVE_SERVER_CURSORS_SQL = """
    INSERT OR IGNORE INTO `remote_sync_cursors` (
        `serverType`,
        `serverId`,
        `lastProcessedJournalId`,
        `updatedAt`
    )
    SELECT
        active_servers.`serverType`,
        active_servers.`serverId`,
        COALESCE(
            (
                SELECT MAX(j.`id`)
                FROM `progress_sync_journal` j
                WHERE j.`isProcessed` = 1
                  AND j.`id` < COALESCE(
                      (SELECT MIN(p.`id`) FROM `progress_sync_journal` p WHERE p.`isProcessed` = 0),
                      9223372036854775807
                  )
            ),
            0
        ),
        active_servers.`updatedAt`
    FROM (
        SELECT 'PLEX' AS `serverType`, `serverId` AS `serverId`, `lastSynced` AS `updatedAt`
        FROM `plex_servers`
        WHERE `isActive` = 1
        UNION ALL
        SELECT 'JELLYFIN' AS `serverType`, `id` AS `serverId`, `lastSynced` AS `updatedAt`
        FROM `jellyfin_servers`
        WHERE `isActive` = 1
        UNION ALL
        SELECT 'EMBY' AS `serverType`, `id` AS `serverId`, `lastSynced` AS `updatedAt`
        FROM `emby_servers`
        WHERE `isActive` = 1
    ) active_servers
""".trimIndent()

/**
 * Migration from version 59 to 60.
 * Creates `remote_sync_cursors` for per-server journal consumption tracking and
 * `remote_item_mappings` for dedicated local-to-remote item identity mapping,
 * backfilling existing mappings from `plex_media_items` and virtual `jellyfin://` / `emby://` URIs.
 */
val MIGRATION_59_60: Migration = object : Migration(MIGRATION_59_60_START, MIGRATION_59_60_END) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(CREATE_REMOTE_SYNC_CURSORS_SQL)
        database.execSQL(CREATE_REMOTE_ITEM_MAPPINGS_SQL)
        database.execSQL(CREATE_MAPPING_LOCAL_SERVER_INDEX_SQL)
        database.execSQL(CREATE_MAPPING_SERVER_REMOTE_INDEX_SQL)
        database.execSQL(CREATE_MAPPING_SERVER_INDEX_SQL)
        database.execSQL(BACKFILL_PLEX_MAPPINGS_SQL)
        database.execSQL(BACKFILL_JELLYFIN_MAPPINGS_SQL)
        database.execSQL(BACKFILL_EMBY_MAPPINGS_SQL)
        database.execSQL(SEED_ACTIVE_SERVER_CURSORS_SQL)
    }
}
