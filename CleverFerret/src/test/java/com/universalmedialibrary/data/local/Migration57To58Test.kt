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
class Migration57To58Test {

    @Test
    fun `migrating v57 to v58 adds locator, backfills newer reading_progress, and preserves newer media_progress`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_57_58_test.db"
        context.deleteDatabase(dbName)

        val helper = createV57DatabaseHelper(context, dbName)
        val db = helper.writableDatabase
        try {
            seedV57Fixtures(db)
            AppDatabaseMigrations.MIGRATION_57_58.migrate(db)
            assertMigratedV58State(db)
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    private fun createV57DatabaseHelper(context: Context, dbName: String): SupportSQLiteOpenHelper {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(57) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `media_items` (
                                `itemId` INTEGER PRIMARY KEY NOT NULL,
                                `mediaType` TEXT NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `media_progress` (
                                `mediaItemId` TEXT PRIMARY KEY NOT NULL,
                                `mediaType` TEXT NOT NULL,
                                `positionMs` INTEGER NOT NULL DEFAULT 0,
                                `durationMs` INTEGER NOT NULL DEFAULT 0,
                                `currentPage` INTEGER NOT NULL DEFAULT 0,
                                `totalPages` INTEGER NOT NULL DEFAULT 0,
                                `currentChapter` INTEGER NOT NULL DEFAULT 0,
                                `percentage` REAL NOT NULL DEFAULT 0.0,
                                `isCompleted` INTEGER NOT NULL DEFAULT 0,
                                `lastUpdated` INTEGER NOT NULL DEFAULT 0
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `reading_progress` (
                                `progressId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `itemId` INTEGER NOT NULL,
                                `currentPage` INTEGER NOT NULL DEFAULT 1,
                                `currentChapter` INTEGER NOT NULL DEFAULT 1,
                                `currentPosition` INTEGER NOT NULL DEFAULT 0,
                                `percentage` REAL NOT NULL DEFAULT 0.0,
                                `locator` TEXT,
                                `lastUpdate` INTEGER NOT NULL DEFAULT 0,
                                `lastModified` INTEGER NOT NULL DEFAULT 0,
                                `isCompleted` INTEGER NOT NULL DEFAULT 0,
                                `readingTimeSeconds` INTEGER NOT NULL DEFAULT 0
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }
            )
            .build()
        return FrameworkSQLiteOpenHelperFactory().create(config)
    }

    private fun seedV57Fixtures(db: SupportSQLiteDatabase) {
        listOf(1 to "BOOK", 2 to "COMIC", 3 to "BOOK", 4 to "BOOK").forEach { (id, type) ->
            db.execSQL("INSERT INTO `media_items` (`itemId`, `mediaType`) VALUES ($id, '$type')")
        }

        // Item 1: only in reading_progress (0..100 scale percentage -> normalized to 0..1)
        insertReadingProgress(db, 1, 45, 3, 1200, 45.0, """{"href":"ch3.xhtml"}""", 2000, 1500)

        // Item 2: media_progress is newer (5000 > 1000) -> must NOT be overwritten
        insertReadingProgress(db, 2, 10, 1, 100, 0.10, """{"href":"p10.jpg"}""", 1000, 1000)
        insertMediaProgress(db, "2", "COMIC", 500, 50, 5, 0.50, 5000)

        // Item 3: reading_progress is newer (6000 > 3000) -> media_progress updated
        insertReadingProgress(db, 3, 60, 6, 600, 0.60, """{"href":"ch6.xhtml"}""", 6000, 5500)
        insertMediaProgress(db, "3", "BOOK", 300, 30, 3, 0.30, 3000)

        // Item 4: equal timestamp (4000 == 4000) -> locator backfilled without losing media_progress
        insertReadingProgress(db, 4, 40, 4, 400, 0.40, """{"href":"ch4.xhtml"}""", 4000, 4000)
        insertMediaProgress(db, "4", "BOOK", 400, 40, 4, 0.40, 4000)
    }

    @Suppress("LongParameterList")
    private fun insertReadingProgress(
        db: SupportSQLiteDatabase,
        itemId: Int,
        page: Int,
        chapter: Int,
        position: Int,
        percentage: Double,
        locator: String,
        lastUpdate: Long,
        lastModified: Long
    ) {
        db.execSQL(
            """
            INSERT INTO `reading_progress` (
                `itemId`, `currentPage`, `currentChapter`, `currentPosition`, `percentage`,
                `locator`, `lastUpdate`, `lastModified`, `isCompleted`
            ) VALUES ($itemId, $page, $chapter, $position, $percentage, '$locator', $lastUpdate, $lastModified, 0)
            """.trimIndent()
        )
    }

    @Suppress("LongParameterList")
    private fun insertMediaProgress(
        db: SupportSQLiteDatabase,
        mediaItemId: String,
        mediaType: String,
        positionMs: Long,
        page: Int,
        chapter: Int,
        percentage: Double,
        lastUpdated: Long
    ) {
        db.execSQL(
            """
            INSERT INTO `media_progress` (
                `mediaItemId`, `mediaType`, `positionMs`, `currentPage`, `currentChapter`,
                `percentage`, `isCompleted`, `lastUpdated`
            ) VALUES ('$mediaItemId', '$mediaType', $positionMs, $page, $chapter, $percentage, 0, $lastUpdated)
            """.trimIndent()
        )
    }

    private fun assertMigratedV58State(db: SupportSQLiteDatabase) {
        // Verify Item 1 backfilled with normalized percentage and locator
        db.query(
            "SELECT mediaType, currentPage, percentage, lastUpdated, locator " +
                "FROM media_progress WHERE mediaItemId = '1'"
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("BOOK")
            assertThat(cursor.getInt(1)).isEqualTo(45)
            assertThat(cursor.getFloat(2)).isWithin(0.001f).of(0.45f)
            assertThat(cursor.getLong(3)).isEqualTo(2000L)
            assertThat(cursor.getString(4)).isEqualTo("""{"href":"ch3.xhtml"}""")
        }

        // Verify Item 2 kept newer media_progress
        db.query(
            "SELECT mediaType, currentPage, percentage, lastUpdated, locator " +
                "FROM media_progress WHERE mediaItemId = '2'"
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("COMIC")
            assertThat(cursor.getInt(1)).isEqualTo(50)
            assertThat(cursor.getFloat(2)).isWithin(0.001f).of(0.50f)
            assertThat(cursor.getLong(3)).isEqualTo(5000L)
            assertThat(cursor.isNull(4)).isTrue()
        }

        // Verify Item 3 updated from newer reading_progress
        db.query(
            "SELECT currentPage, percentage, lastUpdated, locator " +
                "FROM media_progress WHERE mediaItemId = '3'"
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(60)
            assertThat(cursor.getFloat(1)).isWithin(0.001f).of(0.60f)
            assertThat(cursor.getLong(2)).isEqualTo(6000L)
            assertThat(cursor.getString(3)).isEqualTo("""{"href":"ch6.xhtml"}""")
        }

        // Verify Item 4 backfilled missing locator on equal timestamp
        db.query(
            "SELECT currentPage, lastUpdated, locator " +
                "FROM media_progress WHERE mediaItemId = '4'"
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(40)
            assertThat(cursor.getLong(1)).isEqualTo(4000L)
            assertThat(cursor.getString(2)).isEqualTo("""{"href":"ch4.xhtml"}""")
        }

        // Verify all legacy reading_progress rows remain preserved
        db.query("SELECT COUNT(*) FROM reading_progress").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(4)
        }
    }
}
