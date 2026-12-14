package com.universalmedialibrary.services

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.universalmedialibrary.data.repository.CacheLocation
import com.universalmedialibrary.services.cache.CacheManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * File Safety Guardrail Service
 *
 * Centralized service to validate file paths against designated application cache boundaries
 * before allowing deletion during background operations (e.g. thumbnail regeneration or cleanup),
 * and to provide verified-commit helpers for user media mutations and atomic file replacement.
 * Resolves canonical file paths to prevent directory traversal bypasses.
 */
@Singleton
class FileSafetyGuardrail @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cacheManager: CacheManager
) {

    /**
     * Retrieve all canonical cache root directories managed by the app.
     */
    fun getCacheRoots(): List<File> {
        val roots = mutableSetOf<File>()
        
        runCatching { context.cacheDir?.canonicalFile?.let { roots.add(it) } }
        runCatching { context.externalCacheDir?.canonicalFile?.let { roots.add(it) } }
        runCatching { cacheManager.getCacheDirectoryForLocation(CacheLocation.INTERNAL).canonicalFile.let { roots.add(it) } }
        runCatching { cacheManager.getCacheDirectoryForLocation(CacheLocation.EXTERNAL).canonicalFile.let { roots.add(it) } }
        
        return roots.toList()
    }

    /**
     * Check if a path string points to a file inside designated cache directories.
     */
    fun isCachePath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        if (path.startsWith("http://") || path.startsWith("https://") || path.startsWith("content://")) {
            return false
        }
        return isCachePath(File(path))
    }

    /**
     * Check if a File points to a location inside designated cache directories.
     */
    fun isCachePath(file: File?): Boolean {
        if (file == null) return false
        val canonicalFile = runCatching { file.canonicalFile }.getOrNull() ?: return false
        val canonicalPath = canonicalFile.path
        
        val roots = getCacheRoots()
        for (root in roots) {
            val rootPath = root.path
            if (canonicalPath == rootPath || canonicalPath.startsWith(rootPath + File.separator)) {
                return true
            }
        }
        return false
    }

    /**
     * Safely delete a file if and only if it resides within designated app cache boundaries.
     * Returns true if deleted or file did not exist in cache, false if deletion was prevented.
     */
    fun safeDeleteCacheFile(path: String?): Boolean {
        if (path.isNullOrBlank()) return true
        if (!isCachePath(path)) {
            return false
        }
        return runCatching {
            val file = File(path)
            if (file.exists()) {
                file.delete()
            } else {
                true
            }
        }.getOrDefault(false)
    }

    /**
     * Safely delete a file if and only if it resides within designated app cache boundaries.
     */
    fun safeDeleteCacheFile(file: File?): Boolean {
        if (file == null) return true
        if (!isCachePath(file)) {
            return false
        }
        return runCatching {
            if (file.exists()) {
                file.delete()
            } else {
                true
            }
        }.getOrDefault(false)
    }

    /**
     * Verifies that a copied DocumentFile exists, is a file, and matches the source size when known.
     */
    fun verifyCopiedDocument(src: DocumentFile, dst: DocumentFile): Boolean =
        Companion.verifyCopiedDocument(src, dst)

    /**
     * Deletes a source DocumentFile only after copy validation, duplicate checks, and DB commit succeed.
     */
    fun commitVerifiedSourceDeletion(
        src: DocumentFile,
        dst: DocumentFile,
        shouldDeleteSource: Boolean,
        dbCommitted: Boolean,
        duplicateSkippedOrQuarantined: Boolean = false
    ): Boolean = Companion.commitVerifiedSourceDeletion(
        src = src,
        dst = dst,
        shouldDeleteSource = shouldDeleteSource,
        dbCommitted = dbCommitted,
        duplicateSkippedOrQuarantined = duplicateSkippedOrQuarantined
    )

    /**
     * Atomically replaces [targetFile] with [stagedFile] after validation, keeping a backup
     * until replacement is verified and rolling back if any step fails.
     */
    fun atomicReplaceFile(
        stagedFile: File,
        targetFile: File,
        validateStaged: (File) -> Boolean = Companion::defaultFileValidator
    ): Result<Unit> = Companion.atomicReplaceFile(
        stagedFile = stagedFile,
        targetFile = targetFile,
        validateStaged = validateStaged
    )

    companion object {
        private fun defaultFileValidator(file: File): Boolean =
            file.exists() && file.isFile && file.length() > 0L

        /**
         * Verifies that [dst] exists as a file and matches [src] byte length when [src] reports a positive size.
         */
        fun verifyCopiedDocument(src: DocumentFile, dst: DocumentFile): Boolean {
            if (!dst.exists() || !dst.isFile) return false
            val srcLength = runCatching { src.length() }.getOrDefault(-1L)
            val dstLength = runCatching { dst.length() }.getOrDefault(-1L)
            return if (srcLength > 0L) {
                dstLength == srcLength
            } else {
                dstLength >= 0L
            }
        }

        /**
         * Commits source deletion for move-mode imports only after copy validation,
         * duplicate resolution, and database persistence have all succeeded.
         */
        fun commitVerifiedSourceDeletion(
            src: DocumentFile,
            dst: DocumentFile,
            shouldDeleteSource: Boolean,
            dbCommitted: Boolean,
            duplicateSkippedOrQuarantined: Boolean = false
        ): Boolean {
            val canDelete = shouldDeleteSource &&
                dbCommitted &&
                !duplicateSkippedOrQuarantined &&
                verifyCopiedDocument(src, dst)
            return if (canDelete) {
                runCatching { src.delete() }.getOrDefault(false)
            } else {
                false
            }
        }

        /**
         * Stages and atomically replaces [targetFile] with [stagedFile].
         *
         * 1. Validates [stagedFile] via [validateStaged].
         * 2. Backs up existing [targetFile] in the same directory.
         * 3. Moves [stagedFile] into [targetFile] via [renameOp], falling back to a checked copy.
         * 4. Verifies [targetFile] with [validateStaged] before deleting the backup.
         * 5. Restores the backup and removes [stagedFile] if any step fails.
         */
        fun atomicReplaceFile(
            stagedFile: File,
            targetFile: File,
            validateStaged: (File) -> Boolean = ::defaultFileValidator,
            renameOp: (File, File) -> Boolean = { from, to -> from.renameTo(to) }
        ): Result<Unit> {
            val parentDir = targetFile.parentFile
            val precheckError = when {
                !validateStaged(stagedFile) -> "Staged file failed validation: ${stagedFile.name}"
                parentDir == null -> "Target file has no parent directory: ${targetFile.path}"
                else -> null
            }
            if (precheckError != null) {
                return cleanupAndFail(stagedFile, precheckError)
            }

            val backupFile = createBackupFile(targetFile, parentDir!!, renameOp)
                ?: return cleanupAndFail(stagedFile, "Failed to create backup before replacing ${targetFile.name}")

            return executeReplacement(stagedFile, targetFile, backupFile, validateStaged, renameOp)
        }

        private fun executeReplacement(
            stagedFile: File,
            targetFile: File,
            backupFile: File,
            validateStaged: (File) -> Boolean,
            renameOp: (File, File) -> Boolean
        ): Result<Unit> {
            return try {
                val replaced = moveOrCheckedCopy(stagedFile, targetFile, validateStaged, renameOp)
                if (!replaced) {
                    restoreBackup(backupFile, targetFile, renameOp)
                    cleanupAndFail(stagedFile, "Failed to replace ${targetFile.name}")
                } else {
                    if (stagedFile.exists()) runCatching { stagedFile.delete() }
                    if (backupFile.exists()) runCatching { backupFile.delete() }
                    Result.success(Unit)
                }
            } catch (e: IOException) {
                restoreBackup(backupFile, targetFile, renameOp)
                runCatching { stagedFile.delete() }
                Result.failure(IOException("Atomic file replacement failed: ${e.message}", e))
            } catch (e: SecurityException) {
                restoreBackup(backupFile, targetFile, renameOp)
                runCatching { stagedFile.delete() }
                Result.failure(IOException("Atomic file replacement failed: ${e.message}", e))
            }
        }

        private fun createBackupFile(
            targetFile: File,
            parentDir: File,
            renameOp: (File, File) -> Boolean
        ): File? {
            val backupFile = File(parentDir, ".${targetFile.name}.bak.${System.nanoTime()}")
            if (!targetFile.exists()) return backupFile
            val movedToBackup = runCatching { renameOp(targetFile, backupFile) }.getOrDefault(false)
            val backedUp = (movedToBackup && backupFile.exists()) || runCatching {
                targetFile.copyTo(backupFile, overwrite = true)
                backupFile.exists() && backupFile.length() == targetFile.length()
            }.getOrDefault(false)
            return if (backedUp) {
                backupFile
            } else {
                runCatching { backupFile.delete() }
                null
            }
        }

        private fun moveOrCheckedCopy(
            stagedFile: File,
            targetFile: File,
            validateStaged: (File) -> Boolean,
            renameOp: (File, File) -> Boolean
        ): Boolean {
            val renamed = if (!targetFile.exists()) {
                runCatching { renameOp(stagedFile, targetFile) }.getOrDefault(false)
            } else {
                false
            }
            if (renamed && validateStaged(targetFile)) return true

            val expectedSize = stagedFile.length()
            val copied = runCatching {
                stagedFile.copyTo(targetFile, overwrite = true)
                targetFile.exists() && targetFile.length() == expectedSize
            }.getOrDefault(false)
            return copied && validateStaged(targetFile)
        }

        private fun restoreBackup(
            backupFile: File,
            targetFile: File,
            renameOp: (File, File) -> Boolean
        ) {
            if (!backupFile.exists()) return
            runCatching {
                if (targetFile.exists()) targetFile.delete()
                val restored = renameOp(backupFile, targetFile)
                if (!restored) {
                    backupFile.copyTo(targetFile, overwrite = true)
                    if (targetFile.exists() && targetFile.length() == backupFile.length()) {
                        backupFile.delete()
                    }
                }
            }
        }

        private fun cleanupAndFail(stagedFile: File, message: String): Result<Unit> {
            runCatching { stagedFile.delete() }
            return Result.failure(IOException(message))
        }
    }
}
