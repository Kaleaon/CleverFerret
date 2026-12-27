package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migration from version 39 to 40:
 * Adds the `extended_metadata` EAV table and its key/value indices.
 */
internal val MIGRATION_39_40: Migration = object : Migration(39, 40) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `extended_metadata` (
                `itemId` INTEGER NOT NULL,
                `key` TEXT NOT NULL,
                `value` TEXT NOT NULL,
                `dataType` TEXT NOT NULL,
                PRIMARY KEY(`itemId`, `key`),
                FOREIGN KEY(`itemId`) REFERENCES `media_items`(`itemId`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_extended_metadata_key` ON `extended_metadata` (`key`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_extended_metadata_value` ON `extended_metadata` (`value`)"
        )
    }
}
