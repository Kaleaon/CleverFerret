package com.universalmedialibrary.data.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migration from version 50 to 51
 * Tightens FTS triggers on `metadata_common` so only verified (`isVerified = 1`)
 * metadata records are indexed into `media_fts`.
 */
val MIGRATION_50_51: Migration = object : Migration(50, 51) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("DROP TRIGGER IF EXISTS metadata_common_ai")
        database.execSQL("DROP TRIGGER IF EXISTS metadata_common_au")

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS metadata_common_ai AFTER INSERT ON metadata_common
            WHEN NEW.isVerified = 1
            BEGIN
                UPDATE media_fts
                SET title = COALESCE(NEW.title, title),
                    summary = COALESCE(NEW.summary, NEW.plot, summary)
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS metadata_common_au AFTER UPDATE ON metadata_common
            WHEN NEW.isVerified = 1
            BEGIN
                UPDATE media_fts
                SET title = COALESCE(NEW.title, title),
                    summary = COALESCE(NEW.summary, NEW.plot, summary)
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )
    }
}
