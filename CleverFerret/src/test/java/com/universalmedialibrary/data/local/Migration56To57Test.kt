package com.universalmedialibrary.data.local

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class Migration56To57Test {

    @Test
    fun `migrating v56 to v57 creates user_metadata_overrides and preserves existing staged candidates`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_56_57_test.db"
        context.deleteDatabase(dbName)

        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(
                object : SupportSQLiteOpenHelper.Callback(56) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `staged_metadata_candidates` (
                                `candidateId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `itemId` INTEGER NOT NULL,
                                `title` TEXT,
                                `sortTitle` TEXT,
                                `originalTitle` TEXT,
                                `year` INTEGER,
                                `releaseDate` INTEGER,
                                `rating` REAL,
                                `summary` TEXT,
                                `plot` TEXT,
                                `tagline` TEXT,
                                `coverImagePath` TEXT,
                                `backdropImagePath` TEXT,
                                `language` TEXT,
                                `country` TEXT,
                                `tags` TEXT,
                                `mediaType` TEXT,
                                `mediaPayloadJson` TEXT,
                                `confidenceScore` REAL NOT NULL,
                                `source` TEXT NOT NULL,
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
                    `itemId`, `title`, `mediaType`, `mediaPayloadJson`,
                    `confidenceScore`, `source`, `status`, `createdAt`, `expiresAt`
                ) VALUES (
                    77, 'Dune', 'BOOK', '{"schemaVersion":1,"mediaType":"BOOK"}',
                    0.91, 'Google Books', 'PENDING', 1000, 2000
                )
                """.trimIndent()
            )

            AppDatabaseMigrations.MIGRATION_56_57.migrate(db)

            // Existing staged candidate data is preserved intact
            db.query(
                "SELECT itemId, title, mediaPayloadJson FROM staged_metadata_candidates WHERE itemId = 77"
            ).use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getLong(0)).isEqualTo(77L)
                assertThat(cursor.getString(1)).isEqualTo("Dune")
                assertThat(cursor.getString(2)).contains("\"schemaVersion\":1")
            }

            // New user_metadata_overrides table accepts rows
            db.execSQL(
                """
                INSERT INTO `user_metadata_overrides` (
                    `itemId`, `field`, `valueJson`, `policy`, `updatedAtEpochMs`, `confidenceThreshold`
                ) VALUES ('77', 'TITLE', '"Dune"', 'LOCKED', 1700000000000, 0.85)
                """.trimIndent()
            )

            db.query(
                "SELECT itemId, field, valueJson, policy FROM user_metadata_overrides WHERE itemId = '77'"
            ).use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getString(0)).isEqualTo("77")
                assertThat(cursor.getString(1)).isEqualTo("TITLE")
                assertThat(cursor.getString(2)).isEqualTo("\"Dune\"")
                assertThat(cursor.getString(3)).isEqualTo("LOCKED")
            }

            // Unique index on (itemId, field) enforces uniqueness
            assertThrows(SQLiteConstraintException::class.java) {
                db.execSQL(
                    """
                    INSERT INTO `user_metadata_overrides` (
                        `itemId`, `field`, `valueJson`, `policy`, `updatedAtEpochMs`, `confidenceThreshold`
                    ) VALUES ('77', 'TITLE', '"Duplicate"', 'LOCKED', 1700000000001, 0.85)
                    """.trimIndent()
                )
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }
}
