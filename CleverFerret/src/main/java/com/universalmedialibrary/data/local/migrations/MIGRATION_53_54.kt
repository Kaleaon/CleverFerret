package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.universalmedialibrary.data.local.MediaFtsTriggerInstaller

/**
 * Migration from version 53 to 54.
 *
 * Installs any missing `media_fts` triggers (including verified `metadata_common` triggers)
 * and backfills `media_fts` for existing local and synced external items without duplicate rows.
 */
val MIGRATION_53_54: Migration = object : Migration(53, 54) {
    override fun migrate(database: SupportSQLiteDatabase) {
        MediaFtsTriggerInstaller.installTriggers(database)
        MediaFtsTriggerInstaller.backfillIndex(database)
    }
}
