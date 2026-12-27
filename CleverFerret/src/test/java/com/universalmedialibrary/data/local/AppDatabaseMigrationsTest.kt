package com.universalmedialibrary.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.migrations.MigrationRegistry
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.junit.Test

class AppDatabaseMigrationsTest {

    @Test
    fun `no-op migrations do not execute SQL`() {
        val database = mockk<SupportSQLiteDatabase>(relaxed = true)

        AppDatabaseMigrations.MIGRATION_20_21.migrate(database)
        AppDatabaseMigrations.MIGRATION_21_22.migrate(database)

        verify(exactly = 0) { database.execSQL(any()) }
    }

    @Test
    fun `migration 22_23 creates expected tables and indexes`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_22_23.migrate(database)

        assertThat(executedSql).hasSize(4)
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS comic_panels") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE UNIQUE INDEX IF NOT EXISTS index_comic_panels") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS comic_translations") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS comic_reading_sessions") }).isTrue()
    }

    @Test(expected = IllegalStateException::class)
    fun `migration 22_23 surfaces SQL failure`() {
        val database = mockk<SupportSQLiteDatabase>()
        every { database.execSQL(any()) } throws IllegalStateException("simulated SQL failure")

        AppDatabaseMigrations.MIGRATION_22_23.migrate(database)
    }

    @Test
    fun `migration 44_45 creates staged_metadata_candidates table and alters metadata_common`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_44_45.migrate(database)

        assertThat(executedSql.any { it.contains("staged_metadata_candidates") }).isTrue()
        assertThat(executedSql.any { it.contains("index_staged_metadata_candidates_itemId") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `metadata_common` ADD COLUMN `isVerified`") }).isTrue()
    }

    @Test
    fun `migration 45_46 creates expected indexes on metadata tables`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_45_46.migrate(database)

        assertThat(executedSql).hasSize(5)
        assertThat(executedSql.any { it.contains("CREATE INDEX IF NOT EXISTS index_metadata_common_itemId ON metadata_common") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE INDEX IF NOT EXISTS index_metadata_book_itemId ON metadata_book") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE INDEX IF NOT EXISTS index_metadata_movie_itemId ON metadata_movie") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE INDEX IF NOT EXISTS index_metadata_music_track_itemId ON metadata_music_track") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE INDEX IF NOT EXISTS index_extended_metadata_itemId ON extended_metadata") }).isTrue()
    }

    @Test
    fun `migration 46_47 creates media_fts table and triggers`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_46_47.migrate(database)

        assertThat(executedSql.any { it.contains("CREATE VIRTUAL TABLE IF NOT EXISTS `media_fts`") }).isTrue()
        assertThat(executedSql.any { it.contains("media_items_ai") }).isTrue()
    }

    @Test
    fun `migration 47_48 drops password column from opds_catalogs`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_47_48.migrate(database)

        assertThat(executedSql.any { it.contains("ALTER TABLE opds_catalogs DROP COLUMN password") }).isTrue()
    }

    @Test
    fun `migration 48_49 creates index on media_items lastModified and remote sync table`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_48_49.migrate(database)

        val expectedQuery = "CREATE INDEX IF NOT EXISTS index_media_items_lastModified ON media_items(lastModified)"
        assertThat(executedSql.any { it.contains(expectedQuery) }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `external_media_entities`") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `remote_sync_mutations`") }).isTrue()
    }

    @Test
    fun `migration 48_49 creates composite indexes for collaborative sessions`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_48_49.migrate(database)

        assertThat(executedSql).hasSize(30)
        assertThat(executedSql.any { it.contains("index_collaborative_sessions_status_createdAt") }).isTrue()
        assertThat(executedSql.any { it.contains("index_collaborative_sessions_hostDeviceId_createdAt") }).isTrue()
        assertThat(executedSql.any { it.contains("index_session_clients_sessionId_isConnected") }).isTrue()
        assertThat(executedSql.any { it.contains("index_session_clients_sessionId_lastActiveAt") }).isTrue()
        assertThat(executedSql.any { it.contains("index_session_queue_items_sessionId_status_position") }).isTrue()
        assertThat(executedSql.any { it.contains("index_session_queue_items_sessionId_position") }).isTrue()
        assertThat(executedSql.any { it.contains("index_session_queue_items_sessionId_status_votes_addedAt") }).isTrue()
        assertThat(executedSql.any { it.contains("index_session_queue_items_sessionId_addedBy") }).isTrue()
        assertThat(executedSql.any { it.contains("index_session_votes_sessionId_queueItemId_voteType") }).isTrue()
        assertThat(executedSql.any { it.contains("index_session_votes_clientId_queueItemId") }).isTrue()
    }

    @Test
    fun `migration 48_49 creates crdt operation journal and remote sync mutations tables`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_48_49.migrate(database)

        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `remote_sync_mutations`") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `crdt_operation_journal`") }).isTrue()
        assertThat(executedSql.any { it.contains("index_crdt_operation_journal_entityId_fieldPath") }).isTrue()
    }

    @Test
    fun `migration 49_50 creates progress_sync_journal table and adds reading_progress columns`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_49_50.migrate(database)

        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `progress_sync_journal`") }).isTrue()
        assertThat(executedSql.any { it.contains("index_progress_sync_journal_itemId") }).isTrue()
        assertThat(executedSql.any { it.contains("index_progress_sync_journal_itemId_sequenceNumber") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `reading_progress` ADD COLUMN `sequenceNumber`") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `reading_progress` ADD COLUMN `vectorClock`") }).isTrue()
    }

    @Test
    fun `migration 50_51 creates media_progress table, indexes, and legacy backfills`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_50_51.migrate(database)

        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `media_progress`") }).isTrue()
        assertThat(executedSql.any { it.contains("index_media_progress_lastUpdated") }).isTrue()
        assertThat(executedSql.any { it.contains("index_media_progress_isCompleted") }).isTrue()
        assertThat(executedSql.any { it.contains("index_media_progress_isCompleted_lastUpdated") }).isTrue()
        assertThat(executedSql.any { it.contains("index_media_progress_mediaType") }).isTrue()
        assertThat(executedSql.any { it.contains("FROM `reading_progress`") }).isTrue()
        assertThat(executedSql.any { it.contains("FROM `audiobooks`") }).isTrue()
        assertThat(executedSql.any { it.contains("FROM `podcast_episodes`") }).isTrue()
        assertThat(executedSql.any { it.contains("FROM `downloaded_stories`") }).isTrue()
    }

    @Test
    fun `migration 51_52 restricts metadata_common FTS triggers to verified records`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_51_52.migrate(database)

        assertThat(executedSql).hasSize(4)
        assertThat(executedSql.any { it.contains("DROP TRIGGER IF EXISTS metadata_common_ai") }).isTrue()
        assertThat(executedSql.any { it.contains("DROP TRIGGER IF EXISTS metadata_common_au") }).isTrue()
        assertThat(
            executedSql.any {
                it.contains("CREATE TRIGGER IF NOT EXISTS metadata_common_ai") &&
                    it.contains("WHEN NEW.isVerified = 1")
            }
        ).isTrue()
        assertThat(
            executedSql.any {
                it.contains("CREATE TRIGGER IF NOT EXISTS metadata_common_au") &&
                    it.contains("WHEN NEW.isVerified = 1")
            }
        ).isTrue()
    }

    @Test
    fun `migration 52_53 creates persistent scan checkpoint tables and indices`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_52_53.migrate(database)

        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `scan_sessions`") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `scan_work_items`") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `scan_cursor_checkpoints`") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `scan_mutation_journals`") }).isTrue()
        assertThat(executedSql.any { it.contains("index_scan_work_items_sessionId_status") }).isTrue()
        assertThat(executedSql.any { it.contains("index_scan_cursor_checkpoints_sessionId_cursorType") }).isTrue()
        assertThat(executedSql.any { it.contains("index_scan_mutation_journals_idempotencyKey") }).isTrue()
    }

    @Test
    fun `migration 53_54 installs all canonical FTS triggers and runs verified backfill`() {
        val database = mockk<SupportSQLiteDatabase>(relaxed = true)
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_53_54.migrate(database)

        MediaFtsTriggerInstaller.EXPECTED_TRIGGER_NAMES.forEach { triggerName ->
            assertThat(
                executedSql.any { it.contains("CREATE TRIGGER IF NOT EXISTS $triggerName") }
            ).isTrue()
        }
        assertThat(
            executedSql.any {
                it.contains("CREATE TRIGGER IF NOT EXISTS metadata_common_ai") &&
                    it.contains("WHEN NEW.isVerified = 1")
            }
        ).isTrue()
        assertThat(
            executedSql.any {
                it.contains("INSERT INTO media_fts") && it.contains("mc.isVerified = 1")
            }
        ).isTrue()
    }

    @Test
    fun `migration 54_55 adds mediaType and mediaPayloadJson columns to staged_metadata_candidates`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_54_55.migrate(database)

        assertThat(executedSql).hasSize(2)
        assertThat(
            executedSql.any {
                it.contains("ALTER TABLE `staged_metadata_candidates` ADD COLUMN `mediaType` TEXT DEFAULT NULL")
            }
        ).isTrue()
        assertThat(
            executedSql.any {
                it.contains("ALTER TABLE `staged_metadata_candidates` ADD COLUMN `mediaPayloadJson` TEXT DEFAULT NULL")
            }
        ).isTrue()
    }

    @Test
    fun `migration 55_56 adds scheme and basePath columns to all media server tables`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_55_56.migrate(database)

        assertThat(executedSql).hasSize(8)
        assertThat(executedSql.any { it.contains("ALTER TABLE `emby_servers` ADD COLUMN `scheme`") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `emby_servers` ADD COLUMN `basePath`") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `jellyfin_servers` ADD COLUMN `scheme`") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `jellyfin_servers` ADD COLUMN `basePath`") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `plex_servers` ADD COLUMN `scheme`") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `plex_servers` ADD COLUMN `basePath`") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `yaacc_servers` ADD COLUMN `scheme`") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `yaacc_servers` ADD COLUMN `basePath`") }).isTrue()
    }

    @Test
    fun `migration 56_57 creates user_metadata_overrides table and unique index on itemId and field`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_56_57.migrate(database)

        assertThat(executedSql).hasSize(2)
        assertThat(
            executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `user_metadata_overrides`") }
        ).isTrue()
        assertThat(
            executedSql.any {
                it.contains("CREATE UNIQUE INDEX IF NOT EXISTS `index_user_metadata_overrides_itemId_field`")
            }
        ).isTrue()
    }

    @Test
    fun `migration 57_58 adds locator column to media_progress and backfills reading_progress`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_57_58.migrate(database)

        assertThat(executedSql).hasSize(4)
        assertThat(
            executedSql.any { it.contains("ALTER TABLE `media_progress` ADD COLUMN `locator` TEXT") }
        ).isTrue()
        assertThat(executedSql.any { it.contains("DELETE FROM `media_progress`") }).isTrue()
        assertThat(executedSql.any { it.contains("INSERT OR IGNORE INTO `media_progress`") }).isTrue()
        assertThat(executedSql.any { it.contains("UPDATE `media_progress`") }).isTrue()
    }

    @Test
    fun `migration 58_59 adds causal sync columns to media_progress and backfills reading_progress`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_58_59.migrate(database)

        assertThat(executedSql).hasSize(4)
        assertThat(
            executedSql.any {
                it.contains("ALTER TABLE `media_progress` ADD COLUMN `sequenceNumber` INTEGER NOT NULL DEFAULT 0")
            }
        ).isTrue()
        assertThat(
            executedSql.any {
                it.contains("ALTER TABLE `media_progress` ADD COLUMN `vectorClock` TEXT NOT NULL DEFAULT '{}'")
            }
        ).isTrue()
        assertThat(executedSql.any { it.contains("UPDATE `media_progress`") }).isTrue()
        assertThat(executedSql.any { it.contains("INSERT OR IGNORE INTO `media_progress`") }).isTrue()
    }

    @Test
    fun `migration registry provides contiguous unbroken path from version 20 to current AppDatabase version`() {
        val dbVersion = AppDatabase.CURRENT_VERSION
        assertThat(dbVersion).isEqualTo(59)

        val migrations = MigrationRegistry.ALL_MIGRATIONS.toList()
        assertThat(migrations).isNotEmpty()
        assertThat(AppDatabaseMigrations.ALL_MIGRATIONS.toList()).isEqualTo(migrations)

        val expectedStartVersion = 20
        val expectedEndVersion = dbVersion
        val byStartVersion = migrations.associateBy { it.startVersion }
        assertThat(byStartVersion).hasSize(migrations.size)

        var current = expectedStartVersion
        while (current < expectedEndVersion) {
            val migration = byStartVersion[current]
            assertThat(migration).isNotNull()
            assertThat(migration!!.endVersion).isEqualTo(current + 1)
            current = migration.endVersion
        }
        assertThat(current).isEqualTo(expectedEndVersion)
    }

    @Test
    fun `migration 39_40 creates extended_metadata table and indices`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_39_40.migrate(database)

        assertThat(executedSql).hasSize(3)
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `extended_metadata`") }).isTrue()
        assertThat(executedSql.any { it.contains("index_extended_metadata_key") }).isTrue()
        assertThat(executedSql.any { it.contains("index_extended_metadata_value") }).isTrue()
    }

    @Test
    fun `migration 40_41 creates dictionary_entries table and indices`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_40_41.migrate(database)

        assertThat(executedSql).hasSize(3)
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `dictionary_entries`") }).isTrue()
        assertThat(executedSql.any { it.contains("index_dictionary_entries_word_bookId") }).isTrue()
        assertThat(executedSql.any { it.contains("index_dictionary_entries_bookId") }).isTrue()
    }

    @Test
    fun `migration 41_42 rebuilds radio_stations with nullable streamUrl and frequencyKhz`() {
        val database = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { database.execSQL(capture(executedSql)) } just runs

        AppDatabaseMigrations.MIGRATION_41_42.migrate(database)

        assertThat(executedSql).hasSize(7)
        assertThat(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `radio_stations_new`") }).isTrue()
        assertThat(executedSql.any { it.contains("`frequencyKhz` INTEGER") }).isTrue()
        assertThat(executedSql.any { it.contains("INSERT INTO `radio_stations_new`") }).isTrue()
        assertThat(executedSql.any { it.contains("DROP TABLE `radio_stations`") }).isTrue()
        assertThat(executedSql.any { it.contains("ALTER TABLE `radio_stations_new` RENAME TO `radio_stations`") }).isTrue()
        assertThat(executedSql.any { it.contains("index_radio_stations_name") }).isTrue()
        assertThat(executedSql.any { it.contains("index_radio_stations_genre") }).isTrue()
        assertThat(executedSql.any { it.contains("index_radio_stations_isFavorite") }).isTrue()
    }
}
