package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migration from version 41 to 42:
 * Rebuilds `radio_stations` so `streamUrl` is nullable and adds `frequencyKhz`.
 */
internal val MIGRATION_41_42: Migration = object : Migration(41, 42) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `radio_stations_new` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `description` TEXT,
                `streamUrl` TEXT,
                `frequencyKhz` INTEGER,
                `websiteUrl` TEXT,
                `logoUrl` TEXT,
                `genre` TEXT,
                `country` TEXT,
                `language` TEXT,
                `bitrate` INTEGER,
                `codec` TEXT,
                `isFavorite` INTEGER NOT NULL,
                `customOrder` INTEGER NOT NULL,
                `tags` TEXT,
                `addedAt` INTEGER NOT NULL,
                `lastPlayedAt` INTEGER,
                `playCount` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            INSERT INTO `radio_stations_new` (
                `id`, `name`, `description`, `streamUrl`, `frequencyKhz`,
                `websiteUrl`, `logoUrl`, `genre`, `country`, `language`,
                `bitrate`, `codec`, `isFavorite`, `customOrder`, `tags`,
                `addedAt`, `lastPlayedAt`, `playCount`
            )
            SELECT
                `id`, `name`, `description`, `streamUrl`, NULL,
                `websiteUrl`, `logoUrl`, `genre`, `country`, `language`,
                `bitrate`, `codec`, `isFavorite`, `customOrder`, `tags`,
                `addedAt`, `lastPlayedAt`, `playCount`
            FROM `radio_stations`
            """.trimIndent()
        )
        database.execSQL("DROP TABLE `radio_stations`")
        database.execSQL("ALTER TABLE `radio_stations_new` RENAME TO `radio_stations`")
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_radio_stations_name` ON `radio_stations` (`name`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_radio_stations_genre` ON `radio_stations` (`genre`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_radio_stations_isFavorite` ON `radio_stations` (`isFavorite`)"
        )
    }
}
