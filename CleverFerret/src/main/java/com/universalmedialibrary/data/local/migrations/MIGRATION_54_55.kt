package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val MIGRATION_54_55_START = 54
private const val MIGRATION_54_55_END = 55

/**
 * Migration from version 54 to 55.
 * Adds nullable `mediaType` and `mediaPayloadJson` columns to `staged_metadata_candidates`
 * for typed, kind-aware metadata staging while preserving existing v54 rows.
 */
val MIGRATION_54_55: Migration = object : Migration(MIGRATION_54_55_START, MIGRATION_54_55_END) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE `staged_metadata_candidates` ADD COLUMN `mediaType` TEXT DEFAULT NULL"
        )
        database.execSQL(
            "ALTER TABLE `staged_metadata_candidates` ADD COLUMN `mediaPayloadJson` TEXT DEFAULT NULL"
        )
    }
}
