package com.universalmedialibrary.services.integration.calibre

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Outcome of an atomic write transaction against an external local Calibre SQLite database.
 */
sealed class CalibreWriteResult {
    data class Success(
        val databasePath: String,
        val affectedBookId: Long
    ) : CalibreWriteResult()

    data class Failure(
        val reason: String,
        val cause: Throwable? = null,
        val rolledBackViaSavepoint: Boolean = false,
        val backupFilePath: String? = null
    ) : CalibreWriteResult()
}

/**
 * Transactional two-way SQLite mutation bridge for local Calibre `metadata.db` files.
 *
 * Guardrails enforced on every write:
 * - Verifies target database file existence and read/write permissions before opening.
 * - Uses rollback journal mode (`PRAGMA journal_mode=DELETE`) and disables WAL so no persistent
 *   `-wal` or `-shm` sidecar files remain to block concurrent Calibre desktop reads.
 * - Acquires exclusive SQLite write locks only for the duration of active write transactions.
 * - Creates a pre-write backup snapshot outside the Calibre library directory and wraps writes
 *   in a SQLite `SAVEPOINT` so any failure cleanly rolls back and preserves recovery state.
 * - Operates strictly on standard Calibre tables (`books`, `authors`, `books_authors_link`,
 *   `tags`, `books_tags_link`, `identifiers`) without altering table schemas.
 */
@Singleton
class CalibreSqliteBridge @Inject constructor() {

    private val pathLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * Resolves a file path, `file://` URI, or Calibre library directory to its `metadata.db` [File].
     */
    fun resolveDatabaseFile(pathOrDir: String): File? {
        if (pathOrDir.isBlank() || pathOrDir.startsWith("http://") || pathOrDir.startsWith("https://")) {
            return null
        }
        val normalized = if (pathOrDir.startsWith(FILE_URI_PREFIX)) {
            pathOrDir.removePrefix(FILE_URI_PREFIX)
        } else {
            pathOrDir
        }
        val target = File(normalized)
        return when {
            target.isDirectory -> File(target, CALIBRE_METADATA_DB).takeIf { it.exists() }
            target.exists() -> target
            else -> null
        }
    }

    /**
     * Verifies that [dbFile] exists, is a regular file, and is both readable and writable,
     * along with a writable parent directory for SQLite's transient rollback journal.
     */
    fun verifyWriteAccess(dbFile: File): Boolean {
        val parentWritable = dbFile.parentFile?.canWrite() ?: false
        return dbFile.exists() &&
            dbFile.isFile &&
            dbFile.canRead() &&
            dbFile.canWrite() &&
            parentWritable
    }

    /**
     * Atomically writes reading progress (clamped to `0.0..1.0`) to the Calibre `identifiers`
     * table under `type = 'cleverferret_progress'` for [calibreBookId].
     */
    suspend fun writeReadingProgress(
        dbPath: String,
        calibreBookId: Long,
        progress: Float
    ): CalibreWriteResult = executeWriteTransaction(dbPath, calibreBookId) { db ->
        ensureBookExists(db, calibreBookId)
        val clamped = progress.coerceIn(MIN_PROGRESS, MAX_PROGRESS)
        val formatted = String.format(Locale.US, PROGRESS_FORMAT, clamped)

        val updatedRows = db.update(
            TABLE_IDENTIFIERS,
            ContentValues().apply { put(COL_VAL, formatted) },
            "$COL_BOOK = ? AND $COL_TYPE = ?",
            arrayOf(calibreBookId.toString(), IDENTIFIER_TYPE_PROGRESS)
        )
        if (updatedRows == 0) {
            val inserted = db.insert(
                TABLE_IDENTIFIERS,
                null,
                ContentValues().apply {
                    put(COL_BOOK, calibreBookId)
                    put(COL_TYPE, IDENTIFIER_TYPE_PROGRESS)
                    put(COL_VAL, formatted)
                }
            )
            check(inserted != INSERT_FAILURE_ROW_ID) {
                "Failed to insert reading progress identifier for book $calibreBookId"
            }
        }
        touchBookLastModifiedIfSupported(db, calibreBookId)
    }

    /**
     * Reads previously persisted CleverFerret reading progress from the Calibre `identifiers` table.
     */
    suspend fun readReadingProgress(
        dbPath: String,
        calibreBookId: Long
    ): Float? = withContext(Dispatchers.IO) {
        val dbFile = resolveDatabaseFile(dbPath) ?: return@withContext null
        if (!dbFile.exists() || !dbFile.canRead()) return@withContext null
        try {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.query(
                    TABLE_IDENTIFIERS,
                    arrayOf(COL_VAL),
                    "$COL_BOOK = ? AND $COL_TYPE = ?",
                    arrayOf(calibreBookId.toString(), IDENTIFIER_TYPE_PROGRESS),
                    null,
                    null,
                    null
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getString(0)?.toFloatOrNull()?.coerceIn(MIN_PROGRESS, MAX_PROGRESS)
                    } else {
                        null
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Atomically updates book title, authors, and user tags in standard Calibre tables.
     */
    suspend fun updateBookMetadata(
        dbPath: String,
        calibreBookId: Long,
        title: String? = null,
        authors: List<String>? = null,
        tags: List<String>? = null
    ): CalibreWriteResult = executeWriteTransaction(dbPath, calibreBookId) { db ->
        ensureBookExists(db, calibreBookId)

        if (!title.isNullOrBlank()) {
            updateBookTitle(db, calibreBookId, title.trim())
        }
        if (authors != null) {
            replaceBookAuthors(db, calibreBookId, authors)
        }
        if (tags != null) {
            replaceBookTags(db, calibreBookId, tags)
        }
        touchBookLastModifiedIfSupported(db, calibreBookId)
    }

    /**
     * Executes an arbitrary write block inside an exclusive SQLite transaction with a savepoint
     * and pre-write backup snapshot.
     */
    suspend fun executeWriteTransaction(
        dbPath: String,
        affectedBookId: Long,
        block: (SQLiteDatabase) -> Unit
    ): CalibreWriteResult = withContext(Dispatchers.IO) {
        val dbFile = resolveDatabaseFile(dbPath)
            ?: return@withContext CalibreWriteResult.Failure(
                reason = "Calibre metadata.db not found at path: $dbPath"
            )

        if (!verifyWriteAccess(dbFile)) {
            return@withContext CalibreWriteResult.Failure(
                reason = "Write permission denied for Calibre database: ${dbFile.absolutePath}"
            )
        }

        val lock = pathLocks.computeIfAbsent(dbFile.absolutePath) { Mutex() }
        lock.withLock {
            runLockedWriteTransaction(dbFile, affectedBookId, block)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun runLockedWriteTransaction(
        dbFile: File,
        affectedBookId: Long,
        block: (SQLiteDatabase) -> Unit
    ): CalibreWriteResult {
        val backupFile = createPreWriteBackup(dbFile)
        var rolledBackViaSavepoint = false
        var db: SQLiteDatabase? = null

        return try {
            val openedDb = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            )
            db = openedDb
            configureNonSidecarJournalMode(openedDb)

            openedDb.beginTransaction()
            try {
                openedDb.execSQL("SAVEPOINT $SAVEPOINT_NAME")
                block(openedDb)
                openedDb.execSQL("RELEASE SAVEPOINT $SAVEPOINT_NAME")
                openedDb.setTransactionSuccessful()
            } catch (writeError: Exception) {
                rolledBackViaSavepoint = rollbackToSavepoint(openedDb)
                throw writeError
            } finally {
                if (openedDb.inTransaction()) {
                    openedDb.endTransaction()
                }
            }
            openedDb.close()
            db = null
            backupFile?.delete()
            CalibreWriteResult.Success(dbFile.absolutePath, affectedBookId)
        } catch (e: Exception) {
            runCatching { db?.close() }
            if (!rolledBackViaSavepoint && backupFile != null && backupFile.exists()) {
                runCatching { backupFile.copyTo(dbFile, overwrite = true) }
            }
            CalibreWriteResult.Failure(
                reason = e.message ?: "Calibre SQLite write transaction failed",
                cause = e,
                rolledBackViaSavepoint = rolledBackViaSavepoint,
                backupFilePath = backupFile?.takeIf { it.exists() }?.absolutePath
            )
        }
    }

    private fun configureNonSidecarJournalMode(db: SQLiteDatabase) {
        runCatching { db.disableWriteAheadLogging() }
        db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
        db.rawQuery("PRAGMA busy_timeout=$BUSY_TIMEOUT_MS", null).use { it.moveToFirst() }
    }

    private fun rollbackToSavepoint(db: SQLiteDatabase): Boolean {
        return try {
            db.execSQL("ROLLBACK TO SAVEPOINT $SAVEPOINT_NAME")
            db.execSQL("RELEASE SAVEPOINT $SAVEPOINT_NAME")
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun createPreWriteBackup(dbFile: File): File? {
        return try {
            val backupDir = File(System.getProperty("java.io.tmpdir"), BACKUP_DIR_NAME)
            if (!backupDir.exists()) {
                backupDir.mkdirs()
            }
            val backupFile = File.createTempFile("calibre_backup_", ".db", backupDir)
            dbFile.copyTo(backupFile, overwrite = true)
            backupFile
        } catch (_: Exception) {
            null
        }
    }

    private fun ensureBookExists(db: SQLiteDatabase, calibreBookId: Long) {
        val exists = db.query(
            TABLE_BOOKS,
            arrayOf(COL_ID),
            "$COL_ID = ?",
            arrayOf(calibreBookId.toString()),
            null,
            null,
            null
        ).use { cursor -> cursor.moveToFirst() }
        require(exists) { "Calibre book with id=$calibreBookId not found in $TABLE_BOOKS" }
    }

    private fun updateBookTitle(db: SQLiteDatabase, calibreBookId: Long, title: String) {
        val columns = getTableColumns(db, TABLE_BOOKS)
        val values = ContentValues().apply {
            put(COL_TITLE, title)
            if (COL_SORT in columns) {
                put(COL_SORT, computeSortTitle(title))
            }
        }
        val updated = db.update(TABLE_BOOKS, values, "$COL_ID = ?", arrayOf(calibreBookId.toString()))
        check(updated > 0) { "Failed to update title for Calibre book $calibreBookId" }
    }

    private fun replaceBookAuthors(db: SQLiteDatabase, calibreBookId: Long, authors: List<String>) {
        val cleanedAuthors = authors
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }

        val authorColumns = getTableColumns(db, TABLE_AUTHORS)
        db.delete(TABLE_BOOKS_AUTHORS_LINK, "$COL_BOOK = ?", arrayOf(calibreBookId.toString()))

        for (authorName in cleanedAuthors) {
            val authorId = findOrInsertAuthor(db, authorName, authorColumns)
            val linkId = db.insert(
                TABLE_BOOKS_AUTHORS_LINK,
                null,
                ContentValues().apply {
                    put(COL_BOOK, calibreBookId)
                    put(COL_AUTHOR, authorId)
                }
            )
            check(linkId != INSERT_FAILURE_ROW_ID) {
                "Failed to link author '$authorName' to book $calibreBookId"
            }
        }

        val bookColumns = getTableColumns(db, TABLE_BOOKS)
        if (COL_AUTHOR_SORT in bookColumns && cleanedAuthors.isNotEmpty()) {
            db.update(
                TABLE_BOOKS,
                ContentValues().apply { put(COL_AUTHOR_SORT, cleanedAuthors.joinToString(" & ")) },
                "$COL_ID = ?",
                arrayOf(calibreBookId.toString())
            )
        }
    }

    private fun findOrInsertAuthor(
        db: SQLiteDatabase,
        authorName: String,
        authorColumns: Set<String>
    ): Long {
        db.query(
            TABLE_AUTHORS,
            arrayOf(COL_ID),
            "LOWER($COL_NAME) = LOWER(?)",
            arrayOf(authorName),
            null,
            null,
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }

        val values = ContentValues().apply {
            put(COL_NAME, authorName)
            if (COL_SORT in authorColumns) {
                put(COL_SORT, authorName)
            }
        }
        val insertedId = db.insert(TABLE_AUTHORS, null, values)
        check(insertedId != INSERT_FAILURE_ROW_ID) { "Failed to insert author '$authorName'" }
        return insertedId
    }

    private fun replaceBookTags(db: SQLiteDatabase, calibreBookId: Long, tags: List<String>) {
        val cleanedTags = tags
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }

        db.delete(TABLE_BOOKS_TAGS_LINK, "$COL_BOOK = ?", arrayOf(calibreBookId.toString()))

        for (tagName in cleanedTags) {
            val tagId = findOrInsertTag(db, tagName)
            val linkId = db.insert(
                TABLE_BOOKS_TAGS_LINK,
                null,
                ContentValues().apply {
                    put(COL_BOOK, calibreBookId)
                    put(COL_TAG, tagId)
                }
            )
            check(linkId != INSERT_FAILURE_ROW_ID) {
                "Failed to link tag '$tagName' to book $calibreBookId"
            }
        }
    }

    private fun findOrInsertTag(db: SQLiteDatabase, tagName: String): Long {
        db.query(
            TABLE_TAGS,
            arrayOf(COL_ID),
            "LOWER($COL_NAME) = LOWER(?)",
            arrayOf(tagName),
            null,
            null,
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }

        val insertedId = db.insert(
            TABLE_TAGS,
            null,
            ContentValues().apply { put(COL_NAME, tagName) }
        )
        check(insertedId != INSERT_FAILURE_ROW_ID) { "Failed to insert tag '$tagName'" }
        return insertedId
    }

    private fun touchBookLastModifiedIfSupported(db: SQLiteDatabase, calibreBookId: Long) {
        val columns = getTableColumns(db, TABLE_BOOKS)
        if (COL_LAST_MODIFIED in columns) {
            val formatter = SimpleDateFormat(CALIBRE_TIMESTAMP_FORMAT, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            db.update(
                TABLE_BOOKS,
                ContentValues().apply { put(COL_LAST_MODIFIED, formatter.format(Date())) },
                "$COL_ID = ?",
                arrayOf(calibreBookId.toString())
            )
        }
    }

    private fun getTableColumns(db: SQLiteDatabase, tableName: String): Set<String> {
        val columns = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndex(COL_NAME)
            while (cursor.moveToNext()) {
                if (nameIdx >= 0) {
                    columns.add(cursor.getString(nameIdx).lowercase(Locale.ROOT))
                }
            }
        }
        return columns
    }

    private fun computeSortTitle(title: String): String {
        val articles = listOf("The ", "A ", "An ")
        for (article in articles) {
            if (title.startsWith(article, ignoreCase = true) && title.length > article.length) {
                val rest = title.substring(article.length).trim()
                val prefix = title.substring(0, article.length).trim()
                return "$rest, $prefix"
            }
        }
        return title
    }

    companion object {
        const val IDENTIFIER_TYPE_PROGRESS = "cleverferret_progress"
        private const val CALIBRE_METADATA_DB = "metadata.db"
        private const val FILE_URI_PREFIX = "file://"
        private const val BACKUP_DIR_NAME = "calibre_sqlite_backups"
        private const val SAVEPOINT_NAME = "calibre_write_sp"
        private const val BUSY_TIMEOUT_MS = 5000
        private const val MIN_PROGRESS = 0.0f
        private const val MAX_PROGRESS = 1.0f
        private const val PROGRESS_FORMAT = "%.4f"
        private const val INSERT_FAILURE_ROW_ID = -1L
        private const val CALIBRE_TIMESTAMP_FORMAT = "yyyy-MM-dd HH:mm:ss+00:00"
        private const val EXTRA_DB_PATH_PREFIX = "calibreDbPath="
        private const val MAX_PARENT_SEARCH_DEPTH = 4

        private const val TABLE_BOOKS = "books"
        private const val TABLE_AUTHORS = "authors"
        private const val TABLE_BOOKS_AUTHORS_LINK = "books_authors_link"
        private const val TABLE_TAGS = "tags"
        private const val TABLE_BOOKS_TAGS_LINK = "books_tags_link"
        private const val TABLE_IDENTIFIERS = "identifiers"

        private const val COL_ID = "id"
        private const val COL_TITLE = "title"
        private const val COL_SORT = "sort"
        private const val COL_AUTHOR_SORT = "author_sort"
        private const val COL_LAST_MODIFIED = "last_modified"
        private const val COL_NAME = "name"
        private const val COL_BOOK = "book"
        private const val COL_AUTHOR = "author"
        private const val COL_TAG = "tag"
        private const val COL_TYPE = "type"
        private const val COL_VAL = "val"

        /**
         * Encodes a local Calibre `metadata.db` path into `ExternalMediaEntity.extraMetadata`.
         */
        fun encodeDbPathExtraMetadata(dbPath: String): String = "$EXTRA_DB_PATH_PREFIX$dbPath"

        /**
         * Extracts the local Calibre `metadata.db` path from `ExternalMediaEntity.extraMetadata`.
         */
        fun extractDbPathFromExtraMetadata(extraMetadata: String?): String? {
            if (extraMetadata.isNullOrBlank()) return null
            return extraMetadata
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith(EXTRA_DB_PATH_PREFIX) }
                ?.removePrefix(EXTRA_DB_PATH_PREFIX)
                ?.takeIf { it.isNotBlank() }
        }

        /**
         * Walks up from a book file path to locate an enclosing Calibre `metadata.db` file.
         */
        fun findNearestMetadataDb(bookFilePath: String?): String? {
            if (bookFilePath.isNullOrBlank()) return null
            var dir: File? = File(bookFilePath).parentFile
            var depth = 0
            while (dir != null && depth < MAX_PARENT_SEARCH_DEPTH) {
                val candidate = File(dir, CALIBRE_METADATA_DB)
                if (candidate.exists() && candidate.isFile) {
                    return candidate.absolutePath
                }
                dir = dir.parentFile
                depth++
            }
            return null
        }
    }
}
