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
class Migration58To59Test {

    @Test
    fun `migrating v58 to v59 adds sync columns and backfills reading_progress normalized to 0_1`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_58_59_test.db"
        context.deleteDatabase(dbName)

        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(58) {
                    override fun onCreate(db: SupportSQLiteDatabase) = createV58Schema(db)
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }
            )
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper.writableDatabase
        try {
            seedV58Rows(db)

            AppDatabaseMigrations.MIGRATION_58_59.migrate(db)

            db.query(
                "SELECT percentage, sequenceNumber, vectorClock FROM media_progress " +
                    "WHERE mediaItemId = '99' AND mediaType = 'AUDIOBOOK'"
            ).use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getFloat(0)).isWithin(0.001f).of(0.5f)
                assertThat(cursor.getLong(1)).isEqualTo(0L)
                assertThat(cursor.getString(2)).isEqualTo("{}")
            }

            db.query(
                "SELECT mediaType, currentPage, currentChapter, positionMs, percentage, " +
                    "isCompleted, lastUpdated, locator, sequenceNumber, vectorClock " +
                    "FROM media_progress WHERE mediaItemId = '10'"
            ).use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getString(0)).isEqualTo("BOOK")
                assertThat(cursor.getInt(1)).isEqualTo(45)
                assertThat(cursor.getInt(2)).isEqualTo(3)
                assertThat(cursor.getLong(3)).isEqualTo(1200L)
                assertThat(cursor.getFloat(4)).isWithin(0.001f).of(0.45f)
                assertThat(cursor.getInt(5)).isEqualTo(0)
                assertThat(cursor.getLong(6)).isEqualTo(9100L)
                assertThat(cursor.getString(7)).isEqualTo("epubcfi(/6/4)")
                assertThat(cursor.getLong(8)).isEqualTo(4L)
                assertThat(cursor.getString(9)).isEqualTo("""{"dev1":4}""")
            }

            db.query(
                "SELECT mediaType, percentage, isCompleted FROM media_progress WHERE mediaItemId = '20'"
            ).use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getString(0)).isEqualTo("COMIC")
                assertThat(cursor.getFloat(1)).isWithin(0.001f).of(1.0f)
                assertThat(cursor.getInt(2)).isEqualTo(1)
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    private fun createV58Schema(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `media_items` (
                `itemId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `mediaType` TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `media_progress` (
                `mediaItemId` TEXT NOT NULL,
                `mediaType` TEXT NOT NULL,
                `positionMs` INTEGER NOT NULL,
                `durationMs` INTEGER NOT NULL,
                `currentPage` INTEGER NOT NULL,
                `totalPages` INTEGER NOT NULL,
                `currentChapter` INTEGER NOT NULL,
                `percentage` REAL NOT NULL,
                `isCompleted` INTEGER NOT NULL,
                `lastUpdated` INTEGER NOT NULL,
                `locator` TEXT,
                PRIMARY KEY(`mediaItemId`, `mediaType`)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `reading_progress` (
                `progressId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `itemId` INTEGER NOT NULL,
                `currentPage` INTEGER NOT NULL,
                `currentChapter` INTEGER NOT NULL,
                `currentPosition` INTEGER NOT NULL,
                `percentage` REAL NOT NULL,
                `lastUpdate` INTEGER NOT NULL,
                `lastModified` INTEGER NOT NULL,
                `isCompleted` INTEGER NOT NULL,
                `startedDate` INTEGER NOT NULL,
                `completedDate` INTEGER,
                `totalReadingTimeSeconds` INTEGER NOT NULL,
                `readingSessionCount` INTEGER NOT NULL,
                `averageReadingSpeed` REAL NOT NULL,
                `lastDeviceId` TEXT,
                `locator` TEXT,
                `syncStatus` TEXT NOT NULL,
                `sequenceNumber` INTEGER NOT NULL,
                `vectorClock` TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun seedV58Rows(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT INTO `media_items` (`itemId`, `mediaType`) VALUES (10, 'BOOK')")
        db.execSQL("INSERT INTO `media_items` (`itemId`, `mediaType`) VALUES (20, 'COMIC')")
        db.execSQL(
            """
            INSERT INTO `media_progress` (
                `mediaItemId`, `mediaType`, `positionMs`, `durationMs`, `currentPage`, `totalPages`,
                `currentChapter`, `percentage`, `isCompleted`, `lastUpdated`, `locator`
            ) VALUES ('99', 'AUDIOBOOK', 60000, 120000, 0, 0, 1, 0.5, 0, 5000, NULL)
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `reading_progress` (
                `itemId`, `currentPage`, `currentChapter`, `currentPosition`, `percentage`,
                `lastUpdate`, `lastModified`, `isCompleted`, `startedDate`, `completedDate`,
                `totalReadingTimeSeconds`, `readingSessionCount`, `averageReadingSpeed`,
                `lastDeviceId`, `locator`, `syncStatus`, `sequenceNumber`, `vectorClock`
            ) VALUES (
                10, 45, 3, 1200, 45.0,
                9000, 9100, 0, 1000, NULL,
                600, 2, 1.5,
                'dev1', 'epubcfi(/6/4)', 'LOCAL', 4, '{"dev1":4}'
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `reading_progress` (
                `itemId`, `currentPage`, `currentChapter`, `currentPosition`, `percentage`,
                `lastUpdate`, `lastModified`, `isCompleted`, `startedDate`, `completedDate`,
                `totalReadingTimeSeconds`, `readingSessionCount`, `averageReadingSpeed`,
                `lastDeviceId`, `locator`, `syncStatus`, `sequenceNumber`, `vectorClock`
            ) VALUES (
                20, 100, 1, 0, 100.0,
                8000, 8000, 1, 1000, 8000,
                300, 1, 2.0,
                'dev1', NULL, 'LOCAL', 2, '{"dev1":2}'
            )
            """.trimIndent()
        )
    }
}
