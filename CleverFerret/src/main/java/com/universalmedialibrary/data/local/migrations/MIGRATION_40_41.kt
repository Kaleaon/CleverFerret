package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migration from version 40 to 41:
 * Adds the `dictionary_entries` table for custom spell-checking and glossaries.
 */
internal val MIGRATION_40_41: Migration = object : Migration(40, 41) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `dictionary_entries` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `word` TEXT NOT NULL,
                `replacement` TEXT,
                `definition` TEXT,
                `bookId` INTEGER,
                `language` TEXT NOT NULL,
                `dateAdded` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        database.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_dictionary_entries_word_bookId` " +
                "ON `dictionary_entries` (`word`, `bookId`)"
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_dictionary_entries_bookId` " +
                "ON `dictionary_entries` (`bookId`)"
        )
    }
}
