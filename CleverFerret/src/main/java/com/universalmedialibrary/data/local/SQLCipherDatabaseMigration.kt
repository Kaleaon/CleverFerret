package com.universalmedialibrary.data.local

import android.content.Context
import android.util.Log
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Handles automated migration of existing legacy unencrypted SQLite database files to
 * SQLCipher encrypted format on boot.
 *
 * Guarantees WAL preservation, integrity verification (`PRAGMA quick_check`), atomic
 * swap into `dbFile`, and fail-closed rollback that preserves original database and
 * WAL/SHM files on any failure.
 */
@Suppress("TooGenericExceptionCaught", "MagicNumber", "NestedBlockDepth")
object SQLCipherDatabaseMigration {

    private const val TAG = "SQLCipherMigration"
    private const val SQLITE_HEADER = "SQLite format 3\u0000"
    private const val HEADER_BYTE_COUNT = 16
    private const val BUFFER_SIZE = 4096
    private const val TEMP_SUFFIX = ".sqlcipher.tmp"
    private const val UNENCRYPTED_SUFFIX = ".unencrypted"
    private const val WAL_SUFFIX = "-wal"
    private const val SHM_SUFFIX = "-shm"

    /**
     * Abstraction over SQLite/SQLCipher database operations so production uses native
     * SQLCipher while JVM unit tests can exercise the exact checkpoint, export,
     * quick_check, swap, and rollback state machine against real SQLite.
     */
    internal interface MigrationEngine {
        fun checkpointWal(dbFile: File)
        fun exportToEncrypted(sourceFile: File, targetTempFile: File, passphrase: ByteArray)
        fun verifyQuickCheck(encryptedFile: File, passphrase: ByteArray): Boolean
    }

    internal object SqlCipherMigrationEngine : MigrationEngine {
        override fun checkpointWal(dbFile: File) {
            var db: SQLiteDatabase? = null
            try {
                db = SQLiteDatabase.openDatabase(
                    dbFile.absolutePath,
                    ByteArray(0),
                    null,
                    SQLiteDatabase.OPEN_READWRITE,
                    null
                )
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val busy = cursor.getInt(0)
                        if (busy != 0) {
                            throw IOException("WAL checkpoint was blocked (busy=$busy)")
                        }
                    }
                }
            } finally {
                closeQuietly(db)
            }
        }

        override fun exportToEncrypted(sourceFile: File, targetTempFile: File, passphrase: ByteArray) {
            var unencryptedDb: SQLiteDatabase? = null
            try {
                unencryptedDb = SQLiteDatabase.openDatabase(
                    sourceFile.absolutePath,
                    ByteArray(0),
                    null,
                    SQLiteDatabase.OPEN_READWRITE,
                    null
                )
                unencryptedDb.execSQL(
                    "ATTACH DATABASE ? AS encrypted KEY ?",
                    arrayOf<Any>(targetTempFile.absolutePath, passphrase)
                )
                unencryptedDb.rawQuery("SELECT sqlcipher_export('encrypted')", null).use { cursor ->
                    cursor.moveToFirst()
                }
                unencryptedDb.execSQL("DETACH DATABASE encrypted")
            } finally {
                closeQuietly(unencryptedDb)
            }
        }

        override fun verifyQuickCheck(encryptedFile: File, passphrase: ByteArray): Boolean {
            var encryptedDb: SQLiteDatabase? = null
            return try {
                encryptedDb = SQLiteDatabase.openDatabase(
                    encryptedFile.absolutePath,
                    passphrase,
                    null,
                    SQLiteDatabase.OPEN_READONLY,
                    null
                )
                encryptedDb.rawQuery("PRAGMA quick_check", null).use { cursor ->
                    if (!cursor.moveToFirst()) {
                        return false
                    }
                    val result = cursor.getString(0)
                    result.equals("ok", ignoreCase = true) && !cursor.moveToNext()
                }
            } finally {
                closeQuietly(encryptedDb)
            }
        }

        private fun closeQuietly(db: SQLiteDatabase?) {
            try {
                db?.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing SQLCipher database during cleanup", e)
            }
        }
    }

    /**
     * Inspects the database file and migrates it to SQLCipher encrypted format if unencrypted.
     */
    fun migrateIfNeeded(context: Context, dbName: String, passphrase: ByteArray) {
        val dbFile = context.getDatabasePath(dbName)
        migrateFileIfNeeded(dbFile, passphrase, SqlCipherMigrationEngine)
    }

    internal fun migrateFileIfNeeded(
        dbFile: File,
        passphrase: ByteArray,
        engine: MigrationEngine = SqlCipherMigrationEngine
    ) {
        if (!dbFile.exists() || dbFile.length() == 0L) {
            return
        }

        if (isUnencryptedSqliteFile(dbFile)) {
            Log.i(TAG, "Legacy unencrypted SQLite database detected at ${dbFile.absolutePath}. Migrating to SQLCipher...")
            executeMigration(dbFile, passphrase, engine)
        }
    }

    internal fun isUnencryptedSqliteFile(dbFile: File): Boolean {
        return try {
            RandomAccessFile(dbFile, "r").use { raf ->
                if (raf.length() < HEADER_BYTE_COUNT) {
                    return false
                }
                val header = ByteArray(HEADER_BYTE_COUNT)
                raf.readFully(header)
                String(header, Charsets.US_ASCII) == SQLITE_HEADER
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not check database header", e)
            false
        }
    }

    internal fun executeMigration(
        dbFile: File,
        passphrase: ByteArray,
        engine: MigrationEngine = SqlCipherMigrationEngine
    ) {
        val parentDir = dbFile.parentFile
        val encryptedTempFile = File(parentDir, "${dbFile.name}$TEMP_SUFFIX")
        val encryptedTempWalFile = File(parentDir, "${encryptedTempFile.name}$WAL_SUFFIX")
        val encryptedTempShmFile = File(parentDir, "${encryptedTempFile.name}$SHM_SUFFIX")
        val unencryptedFile = File(parentDir, "${dbFile.name}$UNENCRYPTED_SUFFIX")
        val walFile = File(parentDir, "${dbFile.name}$WAL_SUFFIX")
        val shmFile = File(parentDir, "${dbFile.name}$SHM_SUFFIX")

        // Clean any stale partial temp files from a prior interrupted attempt
        deleteTempFiles(encryptedTempFile, encryptedTempWalFile, encryptedTempShmFile)

        var migrationSucceeded = false
        try {
            // 1. Flush any uncheckpointed WAL frames into dbFile in place before export
            engine.checkpointWal(dbFile)

            // 2. Export unencrypted database into a temporary sibling file
            engine.exportToEncrypted(dbFile, encryptedTempFile, passphrase)

            // 3. Verify exported database exists and passes PRAGMA quick_check
            verifyExportedDatabase(encryptedTempFile, passphrase, engine)
            deleteTempFiles(encryptedTempWalFile, encryptedTempShmFile)

            // 4. Atomically swap verified encrypted file into dbFile
            swapVerifiedDatabase(dbFile, encryptedTempFile, unencryptedFile)

            migrationSucceeded = true
            Log.i(TAG, "Successfully exported and verified SQLCipher database at ${dbFile.name}")
        } catch (e: Exception) {
            Log.e(TAG, "Error during SQLCipher database migration; preserving original database", e)
            deleteTempFiles(encryptedTempFile, encryptedTempWalFile, encryptedTempShmFile)
            if (!dbFile.exists() && unencryptedFile.exists()) {
                unencryptedFile.renameTo(dbFile)
            }
            throw IllegalStateException("Database encryption migration failed", e)
        } finally {
            if (migrationSucceeded) {
                // Only wipe and delete unencrypted source and WAL/SHM after verified swap
                wipeAndDelete(unencryptedFile)
                if (walFile.exists()) wipeAndDelete(walFile)
                if (shmFile.exists()) wipeAndDelete(shmFile)
            } else {
                deleteTempFiles(encryptedTempFile, encryptedTempWalFile, encryptedTempShmFile)
            }
        }
    }

    private fun verifyExportedDatabase(
        encryptedTempFile: File,
        passphrase: ByteArray,
        engine: MigrationEngine
    ) {
        if (!encryptedTempFile.exists() || encryptedTempFile.length() == 0L) {
            throw IOException("Encrypted temporary database file was not created")
        }
        if (!engine.verifyQuickCheck(encryptedTempFile, passphrase)) {
            throw IOException("SQLCipher quick_check failed on exported database")
        }
    }

    private fun swapVerifiedDatabase(
        dbFile: File,
        encryptedTempFile: File,
        unencryptedFile: File
    ) {
        val backupReady = !unencryptedFile.exists() || unencryptedFile.delete()
        if (!backupReady || !dbFile.renameTo(unencryptedFile)) {
            throw IOException("Failed to move original database aside for atomic swap")
        }
        if (!encryptedTempFile.renameTo(dbFile)) {
            if (!unencryptedFile.renameTo(dbFile)) {
                Log.e(TAG, "CRITICAL: Failed to restore original database after swap failure")
            }
            throw IOException("Failed to swap verified encrypted database into ${dbFile.name}")
        }
    }

    private fun deleteTempFiles(vararg files: File) {
        files.forEach { file ->
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun wipeAndDelete(file: File) {
        try {
            if (file.exists()) {
                RandomAccessFile(file, "rw").use { raf ->
                    val length = raf.length()
                    raf.seek(0)
                    val zeroBuffer = ByteArray(BUFFER_SIZE)
                    var bytesWritten = 0L
                    while (bytesWritten < length) {
                        val toWrite = minOf(zeroBuffer.size.toLong(), length - bytesWritten).toInt()
                        raf.write(zeroBuffer, 0, toWrite)
                        bytesWritten += toWrite
                    }
                }
                file.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error securely wiping file: ${file.name}", e)
            file.delete()
        }
    }
}
