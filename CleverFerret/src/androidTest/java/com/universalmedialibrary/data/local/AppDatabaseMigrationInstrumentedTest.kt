package com.universalmedialibrary.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.universalmedialibrary.data.local.migrations.MigrationRegistry
import com.universalmedialibrary.data.midi.MidiDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented Room migration tests executing real SQLite upgrades across all
 * exported schemas without MockK database stubs.
 */
@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationInstrumentedTest {

    @get:Rule
    val appDatabaseHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @get:Rule
    val midiDatabaseHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MidiDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migrate44To59PreservesLibraryAndMediaItems() {
        val dbName = "instrumented-migration-44-59"
        appDatabaseHelper.createDatabase(dbName, 44).apply {
            execSQL(
                "INSERT INTO libraries (libraryId, name, type, path, source, dateModified, isActive) " +
                    "VALUES (1, 'Books', 'BOOK', '/books', 'LOCAL', 1000, 1)"
            )
            execSQL(
                "INSERT INTO media_items (itemId, libraryId, filePath, fileName, fileExtension, " +
                    "fileSize, fileHash, dateAdded, lastScanned, lastModified, mediaType, " +
                    "mimeType, isAvailable, hasMetadata, hasThumbnail, thumbnailPath, " +
                    "isFavorite, playCount, lastPlayed) " +
                    "VALUES (10, 1, '/books/dune.epub', 'dune.epub', 'epub', 1024, 'hash', " +
                    "1000, 1000, 1000, 'BOOK', 'application/epub+zip', 1, 1, 0, NULL, 0, 0, 0)"
            )
            close()
        }

        val migratedDb = appDatabaseHelper.runMigrationsAndValidate(
            dbName,
            AppDatabase.CURRENT_VERSION,
            true,
            *MigrationRegistry.ALL_MIGRATIONS
        )

        migratedDb.query("SELECT fileName FROM media_items WHERE itemId = 10").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("dune.epub", cursor.getString(0))
        }
        migratedDb.close()
    }

    @Test
    fun migrateAcrossAllExportedSchemaVersions() {
        val exportedStartVersions = listOf(44, 45, 46, 47, 48)
        for (fromVersion in exportedStartVersions) {
            val dbName = "instrumented-$fromVersion-to-${AppDatabase.CURRENT_VERSION}"
            appDatabaseHelper.createDatabase(dbName, fromVersion).close()
            appDatabaseHelper.runMigrationsAndValidate(
                dbName,
                AppDatabase.CURRENT_VERSION,
                true,
                *MigrationRegistry.ALL_MIGRATIONS
            ).close()
        }
    }

    @Test
    fun createMidiDatabaseSchemaVersion1() {
        val db = midiDatabaseHelper.createDatabase("instrumented-midi-v1", 1)
        db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='midi_files'").use { cursor ->
            assertTrue(cursor.moveToFirst())
        }
        db.close()
    }
}
