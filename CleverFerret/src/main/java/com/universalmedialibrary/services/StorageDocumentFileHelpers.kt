package com.universalmedialibrary.services

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.universalmedialibrary.services.StorageAccessService.CopyResult
import com.universalmedialibrary.utils.ErrorLogger
import com.universalmedialibrary.utils.FileNameSanitizer

private val fileNameSanitizer = FileNameSanitizer()

internal fun getOrCreateChildDir(context: Context, parent: DocumentFile, name: String): DocumentFile {
    parent.listFiles().firstOrNull { it.isDirectory && it.name == name }?.let { return it }
    return parent.createDirectory(name) ?: parent
}

internal fun getOrCreateNestedDirs(context: Context, root: DocumentFile, pathSegments: List<String>): DocumentFile {
    var current = root
    for (segment in pathSegments) {
        val cleaned = fileNameSanitizer.sanitizePath(segment).ifBlank { "Unknown" }
        current = getOrCreateChildDir(context, current, cleaned)
    }
    return current
}

internal fun moveDocumentFile(context: Context, src: DocumentFile, dstDir: DocumentFile): Boolean {
    return try {
        // Try DocumentsContract move if possible
        val srcDoc = src.uri
        val dstParent = dstDir.uri
        try {
            val parentUri: Uri? = src.parentFile?.uri
            val moved = if (parentUri != null) {
                DocumentsContract.moveDocument(context.contentResolver, srcDoc, parentUri, dstParent)
            } else {
                null
            }
            moved != null
        } catch (_: Throwable) {
            // Fallback to copy + delete
            val mime = src.type ?: "application/octet-stream"
            val base = src.name ?: "file"
            val target = createUniqueFile(dstDir, mime, base)
            val copied = copyStream(context, src.uri, target.uri)
            if (copied) src.delete() else false
        }
    } catch (e: Exception) {
        android.util.Log.w("StorageAccessService", "Error moving document file", e)
        false
    }
}

internal fun copyDocumentFile(context: Context, src: DocumentFile, dstDir: DocumentFile, desiredName: String): DocumentFile? {
    return try {
        val mime = src.type ?: "application/octet-stream"
        val target = createUniqueFile(dstDir, mime, desiredName)
        val copied = copyStream(context, src.uri, target.uri)
        if (copied) target else null
    } catch (e: Exception) {
        android.util.Log.w("StorageAccessService", "Error copying document file", e)
        null
    }
}

internal fun copyDocumentFileWithStrategy(
    context: Context,
    src: DocumentFile,
    dstDir: DocumentFile,
    desiredName: String,
    strategy: ImportConflictStrategy
): StorageAccessService.CopyResult {
    return try {
        val mime = src.type ?: "application/octet-stream"
        val existing = dstDir.findFile(desiredName)

        when (strategy) {
            ImportConflictStrategy.SKIP -> {
                if (existing != null) {
                    StorageAccessService.CopyResult.Skipped("Destination exists")
                } else {
                    copyToNewTarget(context, src, dstDir, mime, desiredName)
                }
            }
            ImportConflictStrategy.REPLACE -> {
                replaceWithStaging(context, src, dstDir, desiredName, existing)
            }
            ImportConflictStrategy.RENAME,
            ImportConflictStrategy.QUARANTINE -> {
                val target = createUniqueFile(dstDir, mime, desiredName)
                verifyAndFinalizeCopy(context, src, target)
            }
        }
    } catch (e: Exception) {
        android.util.Log.w("StorageAccessService", "Error copying document file (strategy=$strategy)", e)
        StorageAccessService.CopyResult.Failed(e.message ?: "Copy failed")
    }
}

private fun copyToNewTarget(
    context: Context,
    src: DocumentFile,
    dstDir: DocumentFile,
    mime: String,
    desiredName: String
): StorageAccessService.CopyResult {
    val target = dstDir.createFile(mime, desiredName)
        ?: return StorageAccessService.CopyResult.Failed("Create failed")
    return verifyAndFinalizeCopy(context, src, target)
}

private fun verifyAndFinalizeCopy(
    context: Context,
    src: DocumentFile,
    target: DocumentFile
): StorageAccessService.CopyResult {
    val copied = copyStream(context, src.uri, target.uri)
    val verified = copied && FileSafetyGuardrail.verifyCopiedDocument(src, target)
    return if (verified) {
        StorageAccessService.CopyResult.Copied(target)
    } else {
        runCatching { target.delete() }
        val reason = if (!copied) "Copy failed" else "Copy size validation failed"
        StorageAccessService.CopyResult.Failed(reason)
    }
}

private fun replaceWithStaging(
    context: Context,
    src: DocumentFile,
    dstDir: DocumentFile,
    desiredName: String,
    existing: DocumentFile?
): StorageAccessService.CopyResult {
    val mime = src.type ?: "application/octet-stream"
    if (existing == null) {
        return copyToNewTarget(context, src, dstDir, mime, desiredName)
    }

    val staged = createUniqueFile(dstDir, mime, "$desiredName.tmp")
    val stagedResult = if (staged == dstDir || !staged.isFile) {
        StorageAccessService.CopyResult.Failed("Create staged file failed")
    } else {
        verifyAndFinalizeCopy(context, src, staged)
    }

    return if (stagedResult is StorageAccessService.CopyResult.Copied) {
        finalizeStagedReplace(context, src, dstDir, desiredName, existing, staged)
    } else {
        stagedResult
    }
}

@Suppress("LongParameterList")
private fun finalizeStagedReplace(
    context: Context,
    src: DocumentFile,
    dstDir: DocumentFile,
    desiredName: String,
    existing: DocumentFile,
    staged: DocumentFile
): StorageAccessService.CopyResult {
    if (!runCatching { existing.delete() }.getOrDefault(false)) {
        runCatching { staged.delete() }
        return StorageAccessService.CopyResult.Failed("Failed to remove existing file")
    }

    val renamed = runCatching { staged.renameTo(desiredName) }.getOrDefault(false)
    if (renamed) {
        return StorageAccessService.CopyResult.Copied(dstDir.findFile(desiredName) ?: staged)
    }

    val mime = src.type ?: "application/octet-stream"
    val fallbackTarget = dstDir.createFile(mime, desiredName)
    val fallbackReady = fallbackTarget != null &&
        copyStream(context, staged.uri, fallbackTarget.uri) &&
        FileSafetyGuardrail.verifyCopiedDocument(src, fallbackTarget)
    return if (fallbackReady) {
        runCatching { staged.delete() }
        StorageAccessService.CopyResult.Copied(fallbackTarget!!)
    } else {
        runCatching { fallbackTarget?.delete() }
        StorageAccessService.CopyResult.Copied(staged)
    }
}

internal fun createUniqueFile(dstDir: DocumentFile, mime: String, baseName: String): DocumentFile {
    var name = baseName
    var idx = 1
    while (dstDir.findFile(name) != null) {
        val ext = name.substringAfterLast('.', "")
        val stem = if (ext.isNotEmpty()) name.removeSuffix(".$ext") else name
        name = if (ext.isNotEmpty()) "$stem ($idx).$ext" else "$stem ($idx)"
        idx++
    }
    return dstDir.createFile(mime, name) ?: dstDir
}

internal fun copyStream(context: Context, src: Uri, dst: Uri): Boolean {
    return try {
        context.contentResolver.openInputStream(src).use { input ->
            context.contentResolver.openOutputStream(dst, "w").use { output ->
                if (input == null || output == null) return false
                val buf = ByteArray(8192)
                var n: Int
                while (true) {
                    n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                }
                output.flush()
            }
        }
        true
    } catch (e: Exception) { false }
}

