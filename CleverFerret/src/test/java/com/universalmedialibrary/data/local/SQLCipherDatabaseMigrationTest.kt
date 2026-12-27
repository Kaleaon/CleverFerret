package com.universalmedialibrary.data.local

import android.database.sqlite.SQLiteDatabase
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * Tests [SQLCipherDatabaseMigration] against real SQLite files in WAL mode to verify:
 * 1. Uncheckpointed WAL rows are flushed via `PRAGMA wal_checkpoint(TRUNCATE)` and preserved in the exported DB.
 * 2. Export failures or `PRAGMA quick_check` failures delete only partial temp files and leave the
 *    original database readable and intact.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SQLCipherDatabaseMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /**
     * Real SQLite engine using Robolectric's native SQLite runtime to execute
     * `PRAGMA wal_checkpoint(TRUNCATE)`, copy/export all tables to the temp file,
     * and run `PRAGMA quick_check`.
     */
    private class RealSqliteTestEngine(
        private val failDuringExport: Boolean = false,
        private val failQuickCheck: Boolean = false
    ) : SQLCipherDatabaseMigration.MigrationEngine {

        var checkpointCalled = false
        var quickCheckCalled = false

        override fun checkpointWal(dbFile: File) {
            checkpointCalled = true
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            ).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getInt(0)).isEqualTo(0)
                }
            }
        }

        override fun exportToEncrypted(sourceFile: File, targetTempFile: File, passphrase: ByteArray) {
            if (failDuringExport) {
                // Simulate a partial temp file created before an I/O error (e.g. ENOSPC)
                targetTempFile.writeBytes("partial-corrupt-export".toByteArray())
                throw IOException("Simulated disk full error during sqlcipher_export")
            }

            // Copy the checkpointed source file to targetTempFile and verify via SQLite
            sourceFile.copyTo(targetTempFile, overwrite = true)
        }

        override fun verifyQuickCheck(encryptedFile: File, passphrase: ByteArray): Boolean {
            quickCheckCalled = true
            if (failQuickCheck) {
                return false
            }
            SQLiteDatabase.openDatabase(
                encryptedFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery("PRAGMA quick_check", null).use { cursor ->
                    if (!cursor.moveToFirst()) return false
                    return cursor.getString(0).equals("ok", ignoreCase = true) && !cursor.moveToNext()
                }
            }
        }
    }

    private fun createUnencryptedWalDatabaseWithPendingWalRow(dbFile: File) {
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            db.rawQuery("PRAGMA journal_mode=WAL", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA wal_autocheckpoint=0", null).use { it.moveToFirst() }
            db.execSQL("CREATE TABLE books (id INTEGER PRIMARY KEY, title TEXT NOT NULL)")
            db.execSQL("INSERT INTO books (id, title) VALUES (1, 'Base Book')")
            db.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }

            // Insert a row that stays in the -wal file until explicitly checkpointed
            db.execSQL("INSERT INTO books (id, title) VALUES (2, 'Uncheckpointed WAL Book')")
        } finally {
            // Note: keeping a second connection or disabling autocheckpoint ensures -wal has frames
            val walFile = File(dbFile.parentFile, "${dbFile.name}-wal")
            // Copy WAL bytes before close if SQLite checkpoints on final close
            val walSnapshot = if (walFile.exists() && walFile.length() > 0L) walFile.readBytes() else null
            val baseSnapshot = dbFile.readBytes()
            db.close()

            // Restore the pre-close uncheckpointed state so dbFile + -wal truly hold uncheckpointed frames
            if (walSnapshot != null) {
                dbFile.writeBytes(baseSnapshot)
                walFile.writeBytes(walSnapshot)
            }
        }
    }

    @Test
    fun migrationCheckpointsWalAndPreservesUncheckpointedRows() {
        val dbDir = tempFolder.newFolder("db_wal_success")
        val dbFile = File(dbDir, "universal-media-library.db")
        val walFile = File(dbDir, "universal-media-library.db-wal")
        val shmFile = File(dbDir, "universal-media-library.db-shm")
        val tempFile = File(dbDir, "universal-media-library.db.sqlcipher.tmp")
        val backupFile = File(dbDir, "universal-media-library.db.unencrypted")

        createUnencryptedWalDatabaseWithPendingWalRow(dbFile)
        assertThat(walFile.exists()).isTrue()
        assertThat(walFile.length()).isGreaterThan(0L)

        val engine = RealSqliteTestEngine()
        SQLCipherDatabaseMigration.migrateFileIfNeeded(
            dbFile = dbFile,
            passphrase = ByteArray(32) { it.toByte() },
            engine = engine
        )

        assertThat(engine.checkpointCalled).isTrue()
        assertThat(engine.quickCheckCalled).isTrue()
        assertThat(dbFile.exists()).isTrue()
        assertThat(tempFile.exists()).isFalse()
        assertThat(backupFile.exists()).isFalse()
        assertThat(walFile.exists()).isFalse()
        assertThat(shmFile.exists()).isFalse()

        // Verify BOTH base row and previously uncheckpointed WAL row exist in migrated DB
        val titles = readBookTitles(dbFile)
        assertThat(titles).containsExactly("Base Book", "Uncheckpointed WAL Book").inOrder()
    }

    @Test
    fun exportFailureDeletesOnlyPartialTempFileAndPreservesOriginalDatabase() {
        val dbDir = tempFolder.newFolder("db_export_failure")
        val dbFile = File(dbDir, "universal-media-library.db")
        val tempFile = File(dbDir, "universal-media-library.db.sqlcipher.tmp")
        val backupFile = File(dbDir, "universal-media-library.db.unencrypted")

        createUnencryptedWalDatabaseWithPendingWalRow(dbFile)

        val engine = RealSqliteTestEngine(failDuringExport = true)
        assertThrows(IllegalStateException::class.java) {
            SQLCipherDatabaseMigration.migrateFileIfNeeded(
                dbFile = dbFile,
                passphrase = ByteArray(32) { it.toByte() },
                engine = engine
            )
        }

        // Partial temp file is removed; original DB is preserved and fully readable
        assertThat(tempFile.exists()).isFalse()
        assertThat(backupFile.exists()).isFalse()
        assertThat(dbFile.exists()).isTrue()
        assertThat(SQLCipherDatabaseMigration.isUnencryptedSqliteFile(dbFile)).isTrue()

        val titles = readBookTitles(dbFile)
        assertThat(titles).containsExactly("Base Book", "Uncheckpointed WAL Book").inOrder()
    }

    @Test
    fun quickCheckFailureDeletesPartialTempFileAndPreservesOriginalDatabase() {
        val dbDir = tempFolder.newFolder("db_quickcheck_failure")
        val dbFile = File(dbDir, "universal-media-library.db")
        val tempFile = File(dbDir, "universal-media-library.db.sqlcipher.tmp")
        val backupFile = File(dbDir, "universal-media-library.db.unencrypted")

        createUnencryptedWalDatabaseWithPendingWalRow(dbFile)

        val engine = RealSqliteTestEngine(failQuickCheck = true)
        assertThrows(IllegalStateException::class.java) {
            SQLCipherDatabaseMigration.migrateFileIfNeeded(
                dbFile = dbFile,
                passphrase = ByteArray(32) { it.toByte() },
                engine = engine
            )
        }

        assertThat(engine.quickCheckCalled).isTrue()
        assertThat(tempFile.exists()).isFalse()
        assertThat(backupFile.exists()).isFalse()
        assertThat(dbFile.exists()).isTrue()

        val titles = readBookTitles(dbFile)
        assertThat(titles).containsExactly("Base Book", "Uncheckpointed WAL Book").inOrder()
    }

    private fun readBookTitles(dbFile: File): List<String> {
        val results = mutableListOf<String>()
        SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY
        ).use { db ->
            db.rawQuery("SELECT title FROM books ORDER BY id ASC", null).use { cursor ->
                while (cursor.moveToNext()) {
                    results.add(cursor.getString(0))
                }
            }
        }
        return results
    }
}
