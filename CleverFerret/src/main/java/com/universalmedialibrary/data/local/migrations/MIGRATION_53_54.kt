package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val MIGRATION_53_54_START = 53
private const val MIGRATION_53_54_END = 54

/**
 * Migration from version 53 to 54.
 * Adds nullable `mediaType` and `mediaPayloadJson` columns to `staged_metadata_candidates`
 * for typed, kind-aware metadata staging while preserving existing v53 rows.
 */
val MIGRATION_53_54: Migration = object : Migration(MIGRATION_53_54_START, MIGRATION_53_54_END) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE `staged_metadata_candidates` ADD COLUMN `mediaType` TEXT DEFAULT NULL"
        )
        database.execSQL(
            "ALTER TABLE `staged_metadata_candidates` ADD COLUMN `mediaPayloadJson` TEXT DEFAULT NULL"
        )
    }
}
