package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.universalmedialibrary.data.local.MediaFtsTriggerInstaller

/**
 * Migration from version 52 to 53.
 *
 * Installs any missing `media_fts` triggers (including verified `metadata_common` triggers)
 * and backfills `media_fts` for existing local and synced external items without duplicate rows.
 */
val MIGRATION_52_53: Migration = object : Migration(52, 53) {
    override fun migrate(database: SupportSQLiteDatabase) {
        MediaFtsTriggerInstaller.installTriggers(database)
        MediaFtsTriggerInstaller.backfillIndex(database)
    }
}
