package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val MIGRATION_53_54_START = 53
private const val MIGRATION_53_54_END = 54

/**
 * Migration from version 53 to 54.
 * Adds URL scheme and basePath columns to media server tables so HTTPS and reverse-proxy
 * base paths are preserved instead of hardcoding http:// or https://.
 */
val MIGRATION_53_54: Migration = object : Migration(MIGRATION_53_54_START, MIGRATION_53_54_END) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE `emby_servers` ADD COLUMN `scheme` TEXT NOT NULL DEFAULT 'http'")
        database.execSQL("ALTER TABLE `emby_servers` ADD COLUMN `basePath` TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE `jellyfin_servers` ADD COLUMN `scheme` TEXT NOT NULL DEFAULT 'http'")
        database.execSQL("ALTER TABLE `jellyfin_servers` ADD COLUMN `basePath` TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE `plex_servers` ADD COLUMN `scheme` TEXT NOT NULL DEFAULT 'https'")
        database.execSQL("ALTER TABLE `plex_servers` ADD COLUMN `basePath` TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE `yaacc_servers` ADD COLUMN `scheme` TEXT NOT NULL DEFAULT 'http'")
        database.execSQL("ALTER TABLE `yaacc_servers` ADD COLUMN `basePath` TEXT NOT NULL DEFAULT ''")
    }
}
