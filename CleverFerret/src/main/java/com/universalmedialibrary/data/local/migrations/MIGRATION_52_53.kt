package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migration from version 52 to 53
 * Adds nullable `mediaType` and `mediaPayloadJson` columns to `staged_metadata_candidates`
 * for typed, kind-aware metadata staging while preserving existing v52 rows.
 */
val MIGRATION_52_53: Migration = object : Migration(52, 53) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE `staged_metadata_candidates` ADD COLUMN `mediaType` TEXT DEFAULT NULL"
        )
        database.execSQL(
            "ALTER TABLE `staged_metadata_candidates` ADD COLUMN `mediaPayloadJson` TEXT DEFAULT NULL"
        )
    }
}
