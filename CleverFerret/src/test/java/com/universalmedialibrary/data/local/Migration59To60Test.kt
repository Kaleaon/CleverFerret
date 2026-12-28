package com.universalmedialibrary.data.local

import android.app.Application
import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class Migration59To60Test {

    @Test
    fun `migrating v59 to v60 creates tables, backfills mappings from plex and virtual URIs, and seeds active cursors`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_59_60_test.db"
        context.deleteDatabase(dbName)

        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(59) {
                    override fun onCreate(db: SupportSQLiteDatabase) = createV59Schema(db)
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }
            )
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper.writableDatabase
        try {
            seedV59Rows(db)

            AppDatabaseMigrations.MIGRATION_59_60.migrate(db)

            // Verify Plex mapping backfilled from plex_media_items
            db.query(
                "SELECT localMediaItemId, serverType, serverId, remoteItemId " +
                    "FROM remote_item_mappings WHERE serverType = 'PLEX'"
            ).use { cursor ->
                assertThat(cursor.count).isEqualTo(1)
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getLong(0)).isEqualTo(100L)
                assertThat(cursor.getString(1)).isEqualTo("PLEX")
                assertThat(cursor.getLong(2)).isEqualTo(1L)
                assertThat(cursor.getString(3)).isEqualTo("rating-key-42")
            }

            // Verify Jellyfin mapping backfilled from jellyfin://<serverId>/<remoteId>
            db.query(
                "SELECT localMediaItemId, serverType, serverId, remoteItemId " +
                    "FROM remote_item_mappings WHERE serverType = 'JELLYFIN'"
            ).use { cursor ->
                assertThat(cursor.count).isEqualTo(1)
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getLong(0)).isEqualTo(200L)
                assertThat(cursor.getString(1)).isEqualTo("JELLYFIN")
                assertThat(cursor.getLong(2)).isEqualTo(5L)
                assertThat(cursor.getString(3)).isEqualTo("jf-abc-123")
            }

            // Verify Emby mapping backfilled from emby://<serverId>/<remoteId> and filesystem path skipped cleanly
            db.query(
                "SELECT localMediaItemId, serverType, serverId, remoteItemId " +
                    "FROM remote_item_mappings WHERE serverType = 'EMBY'"
            ).use { cursor ->
                assertThat(cursor.count).isEqualTo(1)
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getLong(0)).isEqualTo(300L)
                assertThat(cursor.getString(1)).isEqualTo("EMBY")
                assertThat(cursor.getLong(2)).isEqualTo(7L)
                assertThat(cursor.getString(3)).isEqualTo("emby-xyz-999")
            }

            // Verify initial cursors seeded for active servers only, stopping before first unprocessed journal ID (3)
            val cursors = mutableMapOf<Pair<String, Long>, Long>()
            db.query("SELECT serverType, serverId, lastProcessedJournalId FROM remote_sync_cursors").use { cursor ->
                while (cursor.moveToNext()) {
                    cursors[cursor.getString(0) to cursor.getLong(1)] = cursor.getLong(2)
                }
            }
            assertThat(cursors).containsExactlyEntriesIn(
                mapOf(
                    ("PLEX" to 1L) to 2L,
                    ("JELLYFIN" to 5L) to 2L,
                    ("EMBY" to 7L) to 2L
                )
            )
            assertThat(cursors).doesNotContainKey("JELLYFIN" to 6L)
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    private fun createV59Schema(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `media_items` (
                `itemId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `filePath` TEXT NOT NULL,
                `lastScanned` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `plex_media_items` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `serverId` INTEGER NOT NULL,
                `plexRatingKey` TEXT NOT NULL,
                `localMediaItemId` INTEGER,
                `lastSynced` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `plex_servers` (
                `serverId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `isActive` INTEGER NOT NULL,
                `lastSynced` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `jellyfin_servers` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `isActive` INTEGER NOT NULL,
                `lastSynced` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `emby_servers` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `isActive` INTEGER NOT NULL,
                `lastSynced` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `progress_sync_journal` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `itemId` TEXT NOT NULL,
                `position` INTEGER NOT NULL,
                `actionType` TEXT NOT NULL,
                `sequenceNumber` INTEGER NOT NULL,
                `vectorClock` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `isProcessed` INTEGER NOT NULL,
                `processedAt` INTEGER
            )
            """.trimIndent()
        )
    }

    private fun seedV59Rows(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT INTO `plex_servers` (`serverId`, `isActive`, `lastSynced`) VALUES (1, 1, 1000)")
        db.execSQL("INSERT INTO `jellyfin_servers` (`id`, `isActive`, `lastSynced`) VALUES (5, 1, 2000)")
        db.execSQL("INSERT INTO `jellyfin_servers` (`id`, `isActive`, `lastSynced`) VALUES (6, 0, 2000)")
        db.execSQL("INSERT INTO `emby_servers` (`id`, `isActive`, `lastSynced`) VALUES (7, 1, 3000)")

        db.execSQL("INSERT INTO `media_items` (`itemId`, `filePath`, `lastScanned`) VALUES (100, 'plex://machine-1/rating-key-42', 1100)")
        db.execSQL("INSERT INTO `media_items` (`itemId`, `filePath`, `lastScanned`) VALUES (200, 'jellyfin://5/jf-abc-123', 1200)")
        db.execSQL("INSERT INTO `media_items` (`itemId`, `filePath`, `lastScanned`) VALUES (300, 'emby://7/emby-xyz-999', 1300)")
        db.execSQL("INSERT INTO `media_items` (`itemId`, `filePath`, `lastScanned`) VALUES (301, '/mnt/nas/Movies/Dune.mkv', 1350)")

        db.execSQL(
            """
            INSERT INTO `plex_media_items` (`id`, `serverId`, `plexRatingKey`, `localMediaItemId`, `lastSynced`)
            VALUES (10, 1, 'rating-key-42', 100, 1150)
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `plex_media_items` (`id`, `serverId`, `plexRatingKey`, `localMediaItemId`, `lastSynced`)
            VALUES (11, 1, 'unlinked-key', NULL, 1160)
            """.trimIndent()
        )

        // Entries 1 & 2 processed, entry 3 pending, entry 4 processed out-of-order -> cursor should seed at 2
        val journalInsert = "INSERT INTO `progress_sync_journal` " +
            "(`id`, `itemId`, `position`, `actionType`, `sequenceNumber`, " +
            "`vectorClock`, `createdAt`, `isProcessed`, `processedAt`) VALUES "
        db.execSQL("$journalInsert (1, '100', 1000, 'PROGRESS', 1, '{}', 1000, 1, 1005)")
        db.execSQL("$journalInsert (2, '200', 2000, 'PROGRESS', 1, '{}', 1010, 1, 1015)")
        db.execSQL("$journalInsert (3, '200', 3000, 'STOP', 2, '{}', 1020, 0, NULL)")
        db.execSQL("$journalInsert (4, '100', 4000, 'STOP', 2, '{}', 1030, 1, 1035)")
    }
}
