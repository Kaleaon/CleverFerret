package com.universalmedialibrary.api.plugin.dynamic

import com.universalmedialibrary.api.plugin.ManifestValidationResult
import com.universalmedialibrary.api.plugin.PluginCapability
import com.universalmedialibrary.api.plugin.PluginCategory
import com.universalmedialibrary.api.plugin.PluginManifest
import com.universalmedialibrary.api.plugin.PluginManifestValidator
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipFile

/**
 * Manifest metadata parsed from a dynamic DEX or APK plugin package before classloading.
 */
@Serializable
data class DynamicPluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val minHostVersion: String,
    val maxHostVersion: String? = null,
    val entryPointClass: String,
    val category: PluginCategory = PluginCategory.METADATA_PROVIDER,
    val requiredCapabilities: Set<PluginCapability> = emptySet(),
    val author: String = "",
    val description: String = ""
) {
    /**
     * Converts this dynamic manifest to the core [PluginManifest] used by [PluginRegistry].
     */
    fun toPluginManifest(): PluginManifest = PluginManifest(
        id = id,
        name = name,
        version = version,
        minHostVersion = minHostVersion,
        maxHostVersion = maxHostVersion,
        requiredCapabilities = requiredCapabilities,
        author = author,
        description = description
    )
}

/**
 * Thrown when a dynamic plugin fails cryptographic signature or trust checks.
 */
class PluginSecurityException(message: String, cause: Throwable? = null) : SecurityException(message, cause)

/**
 * Thrown when a dynamic plugin manifest is missing, malformed, or fails validation.
 */
class PluginManifestException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/**
 * Thrown when dynamic classloading or instantiation of a plugin fails.
 */
class DynamicPluginLoadException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Thrown when a dynamically loaded plugin raises an unhandled exception at runtime.
 */
class DynamicPluginExecutionException(
    val pluginId: String,
    val operation: String,
    cause: Throwable
) : RuntimeException("Dynamic plugin '$pluginId' failed during '$operation': ${cause.message}", cause)

/**
 * Parses [DynamicPluginManifest] JSON from APK/JAR/ZIP archives or sidecar manifest files for DEX plugins.
 */
object DynamicPluginManifestParser {

    const val DEFAULT_MANIFEST_FILENAME = "plugin-manifest.json"
    private const val MAX_MANIFEST_BYTES = 1_048_576L

    private val ARCHIVE_MANIFEST_CANDIDATES = listOf(
        DEFAULT_MANIFEST_FILENAME,
        "assets/$DEFAULT_MANIFEST_FILENAME",
        "META-INF/$DEFAULT_MANIFEST_FILENAME"
    )

    private val ARCHIVE_EXTENSIONS = setOf("apk", "jar", "zip")

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    /**
     * Parses a [DynamicPluginManifest] from an explicit [manifestFile], an archive entry,
     * or a sidecar JSON file adjacent to a standalone `.dex` file.
     */
    fun parse(packageFile: File, manifestFile: File? = null): Result<DynamicPluginManifest> = runCatching {
        val rawJson = when {
            manifestFile != null -> readManifestFile(manifestFile)
            packageFile.extension.lowercase() in ARCHIVE_EXTENSIONS -> readManifestFromArchive(packageFile)
            else -> readSidecarManifest(packageFile)
        }
        parseJson(rawJson)
    }

    /**
     * Parses a [DynamicPluginManifest] directly from a JSON string.
     */
    fun parseJson(rawJson: String): DynamicPluginManifest {
        if (rawJson.isBlank()) {
            throw PluginManifestException("Plugin manifest JSON is empty")
        }
        return decodeManifestJson(rawJson)
    }

    private fun decodeManifestJson(rawJson: String): DynamicPluginManifest {
        return try {
            jsonParser.decodeFromString(DynamicPluginManifest.serializer(), rawJson)
        } catch (e: SerializationException) {
            throw PluginManifestException("Malformed plugin manifest JSON: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw PluginManifestException("Malformed plugin manifest JSON: ${e.message}", e)
        }
    }

    private fun readManifestFile(file: File): String {
        if (!file.exists() || !file.isFile) {
            throw PluginManifestException("Plugin manifest file not found: ${file.absolutePath}")
        }
        checkManifestSize(file.length(), "Plugin manifest")
        return file.readText(Charsets.UTF_8)
    }

    private fun readSidecarManifest(dexFile: File): String {
        val parent = dexFile.parentFile
            ?: throw PluginManifestException("Cannot resolve parent directory for DEX file: ${dexFile.name}")
        val specificSidecar = File(parent, "${dexFile.nameWithoutExtension}.manifest.json")
        val defaultSidecar = File(parent, DEFAULT_MANIFEST_FILENAME)
        val resolved = when {
            specificSidecar.exists() && specificSidecar.isFile -> specificSidecar
            defaultSidecar.exists() && defaultSidecar.isFile -> defaultSidecar
            else -> throw PluginManifestException(
                "No sidecar manifest found for DEX plugin '${dexFile.name}' " +
                    "(expected '${specificSidecar.name}' or '$DEFAULT_MANIFEST_FILENAME')"
            )
        }
        return readManifestFile(resolved)
    }

    private fun readManifestFromArchive(archiveFile: File): String {
        return ZipFile(archiveFile).use { zip ->
            val entry = ARCHIVE_MANIFEST_CANDIDATES.firstNotNullOfOrNull { candidate ->
                zip.getEntry(candidate)
            } ?: throw PluginManifestException(
                "Archive '${archiveFile.name}' does not contain a plugin manifest " +
                    "(checked: ${ARCHIVE_MANIFEST_CANDIDATES.joinToString()})"
            )

            checkManifestSize(entry.size, "Archive plugin manifest")
            zip.getInputStream(entry).use { stream ->
                val bytes = stream.readBytes()
                checkManifestSize(bytes.size.toLong(), "Archive plugin manifest")
                bytes.toString(Charsets.UTF_8)
            }
        }
    }

    private fun checkManifestSize(sizeBytes: Long, label: String) {
        if (sizeBytes > MAX_MANIFEST_BYTES) {
            throw PluginManifestException("$label exceeds maximum size of $MAX_MANIFEST_BYTES bytes")
        }
    }
}

/**
 * Validates a [DynamicPluginManifest] before classloader construction or class initialization.
 */
object DynamicPluginManifestValidator {

    private val ENTRYPOINT_CLASS_REGEX =
        Regex("^[a-zA-Z_][a-zA-Z0-9_]*(\\.[a-zA-Z_][a-zA-Z0-9_$]*)+$")

    private val RESTRICTED_PACKAGE_PREFIXES = listOf(
        "java.",
        "javax.",
        "sun.",
        "dalvik.",
        "android.",
        "androidx.",
        "kotlin.",
        "kotlinx."
    )

    /**
     * Validates identity, semantic version compatibility, and entrypoint class name.
     */
    fun validate(manifest: DynamicPluginManifest?, currentHostVersion: String): ManifestValidationResult {
        val error = findValidationError(manifest, currentHostVersion)
        return if (error == null) {
            ManifestValidationResult.Valid
        } else {
            ManifestValidationResult.Invalid(error)
        }
    }

    private fun findValidationError(manifest: DynamicPluginManifest?, currentHostVersion: String): String? {
        if (manifest == null) {
            return "Dynamic plugin manifest is missing"
        }
        val baseResult = PluginManifestValidator.validate(manifest.toPluginManifest(), currentHostVersion)
        return when (baseResult) {
            is ManifestValidationResult.Invalid -> baseResult.reason
            is ManifestValidationResult.Valid -> validateEntryPointClass(manifest.entryPointClass)
        }
    }

    private fun validateEntryPointClass(entryPointClass: String): String? {
        val trimmed = entryPointClass.trim()
        return when {
            trimmed.isEmpty() -> "Plugin entryPointClass cannot be blank"
            trimmed != entryPointClass -> "Plugin entryPointClass must not contain leading or trailing whitespace"
            !ENTRYPOINT_CLASS_REGEX.matches(trimmed) ->
                "Plugin entryPointClass '$entryPointClass' is not a valid fully-qualified class name"
            RESTRICTED_PACKAGE_PREFIXES.any { trimmed.startsWith(it) } ->
                "Plugin entryPointClass '$entryPointClass' cannot reside in a restricted system package"
            else -> null
        }
    }
}
