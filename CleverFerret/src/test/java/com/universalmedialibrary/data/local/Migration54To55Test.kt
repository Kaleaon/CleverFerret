package com.universalmedialibrary.data.local

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class Migration54To55Test {

    @Test
    fun `migrating v54 staged_metadata_candidates to v55 preserves existing rows with null payload columns`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_54_55_test.db"
        context.deleteDatabase(dbName)

        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(54) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `staged_metadata_candidates` (
                                `candidateId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `itemId` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `sortTitle` TEXT,
                                `originalTitle` TEXT,
                                `year` INTEGER,
                                `releaseDate` INTEGER,
                                `rating` REAL,
                                `communityRating` REAL,
                                `summary` TEXT,
                                `plot` TEXT,
                                `tagline` TEXT,
                                `coverImagePath` TEXT,
                                `backdropImagePath` TEXT,
                                `language` TEXT,
                                `country` TEXT,
                                `tags` TEXT,
                                `source` TEXT NOT NULL,
                                `externalId` TEXT,
                                `confidenceScore` REAL NOT NULL,
                                `status` TEXT NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                `expiresAt` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }
            )
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper.writableDatabase
        try {
            db.execSQL(
                """
                INSERT INTO `staged_metadata_candidates` (
                    `itemId`, `title`, `source`, `confidenceScore`, `status`, `createdAt`, `expiresAt`
                ) VALUES (42, 'Legacy Staged Book', 'EPUB_PARSER', 0.82, 'PENDING', 1000, 2000)
                """.trimIndent()
            )

            AppDatabaseMigrations.MIGRATION_54_55.migrate(db)

            db.query(
                "SELECT itemId, title, mediaType, mediaPayloadJson FROM staged_metadata_candidates WHERE itemId = 42"
            ).use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getLong(0)).isEqualTo(42L)
                assertThat(cursor.getString(1)).isEqualTo("Legacy Staged Book")
                assertThat(cursor.isNull(2)).isTrue()
                assertThat(cursor.isNull(3)).isTrue()
            }

            db.execSQL(
                """
                INSERT INTO `staged_metadata_candidates` (
                    `itemId`, `title`, `source`, `confidenceScore`, `status`, `createdAt`, `expiresAt`,
                    `mediaType`, `mediaPayloadJson`
                ) VALUES (43, 'Typed Movie', 'TMDB', 0.95, 'PENDING', 1001, 2001, 'MOVIE', '{"schemaVersion":1,"mediaType":"MOVIE"}')
                """.trimIndent()
            )

            db.query(
                "SELECT mediaType, mediaPayloadJson FROM staged_metadata_candidates WHERE itemId = 43"
            ).use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getString(0)).isEqualTo("MOVIE")
                assertThat(cursor.getString(1)).contains("\"mediaType\":\"MOVIE\"")
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }
}
