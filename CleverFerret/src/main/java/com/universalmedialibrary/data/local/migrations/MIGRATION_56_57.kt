package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val MIGRATION_56_57_START = 56
private const val MIGRATION_56_57_END = 57

/**
 * Strictly additive migration from version 56 to 57.
 * Creates the `user_metadata_overrides` table and its unique index on `(itemId, field)`.
 */
val MIGRATION_56_57: Migration = object : Migration(MIGRATION_56_57_START, MIGRATION_56_57_END) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `user_metadata_overrides` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `itemId` TEXT NOT NULL,
                `field` TEXT NOT NULL,
                `valueJson` TEXT NOT NULL,
                `policy` TEXT NOT NULL,
                `updatedAtEpochMs` INTEGER NOT NULL,
                `confidenceThreshold` REAL NOT NULL
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            CREATE UNIQUE INDEX IF NOT EXISTS `index_user_metadata_overrides_itemId_field`
            ON `user_metadata_overrides` (`itemId`, `field`)
            """.trimIndent()
        )
    }
}
