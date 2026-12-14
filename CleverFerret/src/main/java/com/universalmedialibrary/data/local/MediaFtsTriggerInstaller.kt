package com.universalmedialibrary.data.local

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Shared installer and verifier for `media_fts` triggers and index backfills.
 *
 * Used by:
 * - [RoomDatabase.Callback.onCreate] on fresh database installs
 * - [RoomDatabase.Callback.onOpen] to verify trigger presence and backfill asynchronously if missing
 * - [com.universalmedialibrary.data.local.migrations.MIGRATION_52_53] during schema upgrades
 */
object MediaFtsTriggerInstaller {

    private const val EXTERNAL_ROWID_OFFSET = 1_000_000_000L

    val EXPECTED_TRIGGER_NAMES: Set<String> = setOf(
        "media_items_ai",
        "media_items_ad",
        "metadata_common_ai",
        "metadata_common_au",
        "metadata_book_ai",
        "metadata_book_au",
        "metadata_music_track_ai",
        "metadata_music_track_au",
        "metadata_movie_ai",
        "metadata_movie_au",
        "item_person_role_ai",
        "item_person_role_ad",
        "item_tags_ai",
        "item_tags_ad",
        "external_media_entities_ai",
        "external_media_entities_au",
        "external_media_entities_ad"
    )

    /**
     * Installs all canonical `media_fts` maintenance triggers idempotently.
     * Drops legacy Plex triggers and replaces `metadata_common` triggers to enforce `isVerified = 1`.
     */
    fun installTriggers(database: SupportSQLiteDatabase) {
        dropObsoleteAndReplacedTriggers(database)
        createLocalMediaTriggers(database)
        createVerifiedMetadataTriggers(database)
        createMediaSpecificMetadataTriggers(database)
        createRelationTriggers(database)
        createExternalMediaTriggers(database)
    }

    /**
     * Rebuilds `media_fts` from local `media_items` (joining only verified `metadata_common` rows)
     * and synced `external_media_entities` without duplicate rows.
     */
    fun backfillIndex(database: SupportSQLiteDatabase) {
        runInSingleTransaction(database) {
            database.execSQL("DELETE FROM media_fts")
            backfillLocalItems(database)
            backfillExternalItems(database)
        }
    }

    /**
     * Checks `sqlite_master` to confirm every expected `media_fts` trigger exists.
     */
    fun hasAllTriggers(database: SupportSQLiteDatabase): Boolean {
        val placeholders = EXPECTED_TRIGGER_NAMES.joinToString(",") { "'$it'" }
        val query = "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name IN ($placeholders)"
        database.query(query).use { cursor ->
            if (!cursor.moveToFirst()) return false
            return cursor.getInt(0) == EXPECTED_TRIGGER_NAMES.size
        }
    }

    /**
     * Installs missing triggers and backfills `media_fts` inside a single SQLite transaction
     * if any expected trigger is absent.
     */
    fun ensureTriggersAndBackfillIfMissing(database: SupportSQLiteDatabase): Boolean {
        if (hasAllTriggers(database)) {
            return false
        }
        runInSingleTransaction(database) {
            installTriggers(database)
            backfillIndex(database)
        }
        return true
    }

    /**
     * Creates a [RoomDatabase.Callback] that installs `media_fts` triggers on database creation
     * and verifies trigger presence on database open using a background dispatcher.
     */
    fun createRoomCallback(
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): RoomDatabase.Callback {
        val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
        return object : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                runInSingleTransaction(db) {
                    installTriggers(db)
                }
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                scope.launch {
                    runCatching {
                        if (db.isOpen) {
                            ensureTriggersAndBackfillIfMissing(db)
                        }
                    }
                }
            }
        }
    }

    private fun runInSingleTransaction(
        database: SupportSQLiteDatabase,
        block: () -> Unit
    ) {
        if (database.inTransaction()) {
            block()
            return
        }
        database.beginTransaction()
        try {
            block()
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    private fun dropObsoleteAndReplacedTriggers(database: SupportSQLiteDatabase) {
        database.execSQL("DROP TRIGGER IF EXISTS plex_media_items_ai")
        database.execSQL("DROP TRIGGER IF EXISTS plex_media_items_ad")
        database.execSQL("DROP TRIGGER IF EXISTS metadata_common_ai")
        database.execSQL("DROP TRIGGER IF EXISTS metadata_common_au")
        database.execSQL("DROP TRIGGER IF EXISTS external_media_entities_ai")
        database.execSQL("DROP TRIGGER IF EXISTS external_media_entities_au")
        database.execSQL("DROP TRIGGER IF EXISTS external_media_entities_ad")
    }

    private fun createLocalMediaTriggers(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS media_items_ai AFTER INSERT ON media_items
            BEGIN
                INSERT INTO media_fts(rowid, title, creator, series, tags, summary, media_type, item_id, item_source)
                VALUES (
                    NEW.itemId,
                    NEW.fileName,
                    NULL,
                    NULL,
                    NULL,
                    NULL,
                    NEW.mediaType,
                    NEW.itemId,
                    'LOCAL'
                );
            END;
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS media_items_ad AFTER DELETE ON media_items
            BEGIN
                DELETE FROM media_fts WHERE rowid = OLD.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )
    }

    private fun createVerifiedMetadataTriggers(database: SupportSQLiteDatabase) {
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

    private fun createMediaSpecificMetadataTriggers(database: SupportSQLiteDatabase) {
        createBookMetadataTriggers(database)
        createMusicMetadataTriggers(database)
        createMovieMetadataTriggers(database)
    }

    private fun createBookMetadataTriggers(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS metadata_book_ai AFTER INSERT ON metadata_book
            BEGIN
                UPDATE media_fts
                SET creator = COALESCE(NEW.additionalAuthors, creator),
                    series = COALESCE(NEW.series, series),
                    summary = COALESCE(NEW.notes, summary)
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS metadata_book_au AFTER UPDATE ON metadata_book
            BEGIN
                UPDATE media_fts
                SET creator = COALESCE(NEW.additionalAuthors, creator),
                    series = COALESCE(NEW.series, series),
                    summary = COALESCE(NEW.notes, summary)
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )
    }

    private fun createMusicMetadataTriggers(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS metadata_music_track_ai AFTER INSERT ON metadata_music_track
            BEGIN
                UPDATE media_fts
                SET creator = COALESCE(NEW.artist, creator),
                    series = COALESCE(NEW.album, series)
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS metadata_music_track_au AFTER UPDATE ON metadata_music_track
            BEGIN
                UPDATE media_fts
                SET creator = COALESCE(NEW.artist, creator),
                    series = COALESCE(NEW.album, series)
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )
    }

    private fun createMovieMetadataTriggers(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS metadata_movie_ai AFTER INSERT ON metadata_movie
            BEGIN
                UPDATE media_fts
                SET series = COALESCE(NEW.franchise, NEW.collection, series)
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS metadata_movie_au AFTER UPDATE ON metadata_movie
            BEGIN
                UPDATE media_fts
                SET series = COALESCE(NEW.franchise, NEW.collection, series)
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )
    }

    private fun createRelationTriggers(database: SupportSQLiteDatabase) {
        createPersonRoleTriggers(database)
        createItemTagTriggers(database)
    }

    private fun createPersonRoleTriggers(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS item_person_role_ai AFTER INSERT ON item_person_role
            BEGIN
                UPDATE media_fts
                SET creator = (
                    SELECT group_concat(p.name, ', ')
                    FROM item_person_role ipr
                    JOIN people p ON ipr.personId = p.personId
                    WHERE ipr.itemId = NEW.itemId
                )
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS item_person_role_ad AFTER DELETE ON item_person_role
            BEGIN
                UPDATE media_fts
                SET creator = (
                    SELECT group_concat(p.name, ', ')
                    FROM item_person_role ipr
                    JOIN people p ON ipr.personId = p.personId
                    WHERE ipr.itemId = OLD.itemId
                )
                WHERE rowid = OLD.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )
    }

    private fun createItemTagTriggers(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS item_tags_ai AFTER INSERT ON item_tags
            BEGIN
                UPDATE media_fts
                SET tags = (
                    SELECT group_concat(ut.name, ' ')
                    FROM item_tags it
                    JOIN unified_tags ut ON it.tagId = ut.tagId
                    WHERE it.itemId = NEW.itemId
                )
                WHERE rowid = NEW.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS item_tags_ad AFTER DELETE ON item_tags
            BEGIN
                UPDATE media_fts
                SET tags = (
                    SELECT group_concat(ut.name, ' ')
                    FROM item_tags it
                    JOIN unified_tags ut ON it.tagId = ut.tagId
                    WHERE it.itemId = OLD.itemId
                )
                WHERE rowid = OLD.itemId AND item_source = 'LOCAL';
            END;
            """.trimIndent()
        )
    }

    private fun createExternalMediaTriggers(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS external_media_entities_ai AFTER INSERT ON external_media_entities
            BEGIN
                INSERT INTO media_fts(rowid, title, creator, series, tags, summary, media_type, item_id, item_source)
                VALUES (
                    $EXTERNAL_ROWID_OFFSET + NEW.id,
                    NEW.title,
                    NEW.creator,
                    NEW.series,
                    NEW.tags,
                    NEW.summary,
                    NEW.mediaType,
                    NEW.id,
                    UPPER(NEW.providerId)
                );
            END;
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS external_media_entities_au AFTER UPDATE ON external_media_entities
            BEGIN
                UPDATE media_fts
                SET title = NEW.title,
                    creator = NEW.creator,
                    series = NEW.series,
                    tags = NEW.tags,
                    summary = NEW.summary,
                    media_type = NEW.mediaType
                WHERE item_id = NEW.id AND item_source = UPPER(NEW.providerId);
            END;
            """.trimIndent()
        )

        database.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS external_media_entities_ad AFTER DELETE ON external_media_entities
            BEGIN
                DELETE FROM media_fts WHERE item_id = OLD.id AND item_source = UPPER(OLD.providerId);
            END;
            """.trimIndent()
        )
    }

    private fun backfillLocalItems(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            INSERT INTO media_fts(rowid, title, creator, series, tags, summary, media_type, item_id, item_source)
            SELECT
                mi.itemId AS rowid,
                COALESCE(mc.title, mi.fileName) AS title,
                COALESCE(
                    (SELECT group_concat(p.name, ', ') FROM item_person_role ipr JOIN people p ON ipr.personId = p.personId WHERE ipr.itemId = mi.itemId),
                    mt.artist,
                    mb.additionalAuthors
                ) AS creator,
                COALESCE(mb.series, mt.album, mm.franchise, mm.collection) AS series,
                (SELECT group_concat(ut.name, ' ') FROM item_tags it JOIN unified_tags ut ON it.tagId = ut.tagId WHERE it.itemId = mi.itemId) AS tags,
                COALESCE(mc.summary, mc.plot, mb.notes) AS summary,
                mi.mediaType AS media_type,
                mi.itemId AS item_id,
                'LOCAL' AS item_source
            FROM media_items mi
            LEFT JOIN metadata_common mc ON mi.itemId = mc.itemId AND mc.isVerified = 1
            LEFT JOIN metadata_book mb ON mi.itemId = mb.itemId
            LEFT JOIN metadata_music_track mt ON mi.itemId = mt.itemId
            LEFT JOIN metadata_movie mm ON mi.itemId = mm.itemId;
            """.trimIndent()
        )
    }

    private fun backfillExternalItems(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            INSERT INTO media_fts(rowid, title, creator, series, tags, summary, media_type, item_id, item_source)
            SELECT
                $EXTERNAL_ROWID_OFFSET + eme.id AS rowid,
                eme.title AS title,
                eme.creator AS creator,
                eme.series AS series,
                eme.tags AS tags,
                eme.summary AS summary,
                eme.mediaType AS media_type,
                eme.id AS item_id,
                UPPER(eme.providerId) AS item_source
            FROM external_media_entities eme;
            """.trimIndent()
        )
    }
}
