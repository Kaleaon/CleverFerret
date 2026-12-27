package com.universalmedialibrary.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.migrations.MigrationRegistry
import com.universalmedialibrary.data.midi.MidiDatabase
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Executes real SQLite Room migrations across exported schemas and verifies
 * fail-closed release configuration without MockK database stubs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppDatabaseSchemaMigrationTest {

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
    fun migrateAllExportedAppDatabaseSchemas44To59() {
        val dbName = "migration-test-44-to-59"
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
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("dune.epub")
        }
        migratedDb.close()
    }

    @Test
    fun migrateEveryExportedSchemaVersionToCurrent() {
        val exportedStartVersions = listOf(44, 45, 46, 47, 48)
        for (fromVersion in exportedStartVersions) {
            val dbName = "migration-$fromVersion-to-${AppDatabase.CURRENT_VERSION}"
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
    fun midiDatabaseVersion1SchemaIsValid() {
        val db = midiDatabaseHelper.createDatabase("midi-schema-v1", 1)
        db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='midi_files'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
        }
        db.close()
    }

    @Test
    fun migrations39Through42PreserveDataOnRealSqlite() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("real-39-to-42.db")
        dbFile.parentFile?.mkdirs()
        dbFile.delete()

        val sqliteDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            seedVersion39Schema(sqliteDb)

            val supportDb = openSupportDatabase(context, dbFile.name, version = 39)
            try {
                MigrationRegistry.MIGRATION_39_40.migrate(supportDb)
                MigrationRegistry.MIGRATION_40_41.migrate(supportDb)
                MigrationRegistry.MIGRATION_41_42.migrate(supportDb)

                supportDb.execSQL(
                    "INSERT INTO extended_metadata (itemId, `key`, value, dataType) " +
                        "VALUES (1, 'isbn', '9780441172719', 'STRING')"
                )
                supportDb.execSQL(
                    "INSERT INTO dictionary_entries (word, language, dateAdded) " +
                        "VALUES ('Kwisatz', 'en', 1000)"
                )
                supportDb.execSQL(
                    "INSERT INTO radio_stations (name, streamUrl, frequencyKhz, isFavorite, customOrder, addedAt, playCount) " +
                        "VALUES ('FM Local', NULL, 90300, 0, 1, 12346, 0)"
                )
                supportDb.query("SELECT name, streamUrl, frequencyKhz FROM radio_stations ORDER BY id ASC").use { c ->
                    assertThat(c.count).isEqualTo(2)
                    assertThat(c.moveToFirst()).isTrue()
                    assertThat(c.getString(0)).isEqualTo("KEXP")
                    assertThat(c.getString(1)).isEqualTo("https://kexp.org/stream")
                    assertThat(c.isNull(2)).isTrue()
                    assertThat(c.moveToNext()).isTrue()
                    assertThat(c.getString(0)).isEqualTo("FM Local")
                    assertThat(c.isNull(1)).isTrue()
                    assertThat(c.getInt(2)).isEqualTo(90300)
                }
            } finally {
                supportDb.close()
            }
        } finally {
            sqliteDb.close()
            dbFile.delete()
        }
    }

    private fun seedVersion39Schema(sqliteDb: SQLiteDatabase) {
        sqliteDb.execSQL("CREATE TABLE media_items (itemId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
        sqliteDb.execSQL("INSERT INTO media_items (itemId) VALUES (1)")
        sqliteDb.execSQL(
            """
            CREATE TABLE radio_stations (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                name TEXT NOT NULL,
                description TEXT,
                streamUrl TEXT NOT NULL,
                websiteUrl TEXT,
                logoUrl TEXT,
                genre TEXT,
                country TEXT,
                language TEXT,
                bitrate INTEGER,
                codec TEXT,
                isFavorite INTEGER NOT NULL,
                customOrder INTEGER NOT NULL,
                tags TEXT,
                addedAt INTEGER NOT NULL,
                lastPlayedAt INTEGER,
                playCount INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqliteDb.execSQL(
            """
            INSERT INTO radio_stations (
                id, name, streamUrl, isFavorite, customOrder, addedAt, playCount
            ) VALUES (1, 'KEXP', 'https://kexp.org/stream', 1, 0, 12345, 7)
            """.trimIndent()
        )
    }

    private fun openSupportDatabase(
        context: Context,
        dbName: String,
        version: Int
    ): androidx.sqlite.db.SupportSQLiteDatabase {
        return FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(
                        db: androidx.sqlite.db.SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) = Unit
                })
                .build()
        ).writableDatabase
    }

    @Test
    fun appDatabaseReleaseConfigurationFailsClosedOnMissingMigration() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "app-release-fail-closed.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        dbFile.delete()

        // Create an older v19 database (outside v20..v59 migration chain) with user data
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { rawDb ->
            rawDb.version = 19
            rawDb.execSQL("CREATE TABLE preserved_user_data (id INTEGER PRIMARY KEY, label TEXT)")
            rawDb.execSQL("INSERT INTO preserved_user_data (id, label) VALUES (1, 'do-not-wipe')")
        }

        val builder = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .allowMainThreadQueries()
        val db = AppDatabase.configureBuilder(builder, isDebug = false).build()
        try {
            assertThrows(IllegalStateException::class.java) {
                db.openHelper.writableDatabase
            }
        } finally {
            db.close()
        }

        // Confirm on-disk data was NOT silently wiped
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { rawDb ->
            rawDb.rawQuery("SELECT label FROM preserved_user_data WHERE id = 1", null).use { c ->
                assertThat(c.moveToFirst()).isTrue()
                assertThat(c.getString(0)).isEqualTo("do-not-wipe")
            }
        }
        dbFile.delete()
    }

    @Test
    fun midiDatabaseReleaseConfigurationFailsClosedOnSchemaMismatch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "midi-release-fail-closed.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        dbFile.delete()

        // Create a mismatched v2 database for MidiDatabase (current version is 1)
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { rawDb ->
            rawDb.version = 2
            rawDb.execSQL("CREATE TABLE preserved_midi_data (id INTEGER PRIMARY KEY, title TEXT)")
            rawDb.execSQL("INSERT INTO preserved_midi_data (id, title) VALUES (1, 'sonata')")
        }

        val builder = Room.databaseBuilder(context, MidiDatabase::class.java, dbName)
            .allowMainThreadQueries()
        val db = MidiDatabase.configureBuilder(builder, isDebug = false).build()
        try {
            assertThrows(IllegalStateException::class.java) {
                db.openHelper.writableDatabase
            }
        } finally {
            db.close()
        }

        // Confirm on-disk data was NOT silently wiped
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { rawDb ->
            rawDb.rawQuery("SELECT title FROM preserved_midi_data WHERE id = 1", null).use { c ->
                assertThat(c.moveToFirst()).isTrue()
                assertThat(c.getString(0)).isEqualTo("sonata")
            }
        }
        dbFile.delete()
    }
}
