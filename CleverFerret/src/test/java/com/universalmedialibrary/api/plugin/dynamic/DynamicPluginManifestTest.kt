package com.universalmedialibrary.api.plugin.dynamic

import com.universalmedialibrary.api.plugin.ManifestValidationResult
import com.universalmedialibrary.api.plugin.PluginCapability
import com.universalmedialibrary.api.plugin.PluginCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DynamicPluginManifestTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parse valid manifest from APK archive succeeds`() {
        val apkFile = tempFolder.newFile("sample-plugin.apk")
        val manifestJson = """
            {
              "id": "com.example.metadata",
              "name": "Example Metadata Provider",
              "version": "1.2.0",
              "minHostVersion": "1.0.0",
              "maxHostVersion": "2.0.0",
              "entryPointClass": "com.example.plugin.ExampleMetadataPlugin",
              "category": "METADATA_PROVIDER",
              "requiredCapabilities": ["SEARCH_BY_TITLE", "FETCH_COVER_ART"],
              "author": "Third Party Dev",
              "description": "Provides external metadata"
            }
        """.trimIndent()

        ZipOutputStream(apkFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("plugin-manifest.json"))
            zos.write(manifestJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        val result = DynamicPluginManifestParser.parse(apkFile)
        assertTrue(result.isSuccess)
        val manifest = result.getOrThrow()
        assertEquals("com.example.metadata", manifest.id)
        assertEquals("com.example.plugin.ExampleMetadataPlugin", manifest.entryPointClass)
        assertEquals(PluginCategory.METADATA_PROVIDER, manifest.category)
        assertEquals(
            setOf(PluginCapability.SEARCH_BY_TITLE, PluginCapability.FETCH_COVER_ART),
            manifest.requiredCapabilities
        )
    }

    @Test
    fun `parse valid sidecar manifest for standalone DEX file succeeds`() {
        val dexFile = tempFolder.newFile("books-provider.dex")
        dexFile.writeBytes(byteArrayOf(0x64, 0x65, 0x78, 0x0A))

        val sidecar = File(dexFile.parentFile, "books-provider.manifest.json")
        sidecar.writeText(
            """
            {
              "id": "com.example.dex.books",
              "name": "DEX Books Provider",
              "version": "1.0.0",
              "minHostVersion": "1.0.0",
              "entryPointClass": "com.example.dex.BooksPlugin"
            }
            """.trimIndent()
        )

        val result = DynamicPluginManifestParser.parse(dexFile)
        assertTrue(result.isSuccess)
        assertEquals("com.example.dex.books", result.getOrThrow().id)
        assertEquals("com.example.dex.BooksPlugin", result.getOrThrow().entryPointClass)
    }

    @Test
    fun `parse malformed manifest JSON fails cleanly`() {
        val dexFile = tempFolder.newFile("broken.dex")
        val sidecar = File(dexFile.parentFile, "broken.manifest.json")
        sidecar.writeText("{ invalid json")

        val result = DynamicPluginManifestParser.parse(dexFile)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is PluginManifestException)
    }

    @Test
    fun `validate rejects blank or malformed entrypoint class name`() {
        val baseManifest = DynamicPluginManifest(
            id = "com.example.valid",
            name = "Valid Plugin",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            entryPointClass = ""
        )

        val blankResult = DynamicPluginManifestValidator.validate(baseManifest, "1.0.0")
        assertTrue(blankResult is ManifestValidationResult.Invalid)
        assertTrue((blankResult as ManifestValidationResult.Invalid).reason.contains("entryPointClass"))

        val noPackageResult = DynamicPluginManifestValidator.validate(
            baseManifest.copy(entryPointClass = "SimpleClassWithoutPackage"),
            "1.0.0"
        )
        assertTrue(noPackageResult is ManifestValidationResult.Invalid)

        val restrictedPackageResult = DynamicPluginManifestValidator.validate(
            baseManifest.copy(entryPointClass = "java.lang.String"),
            "1.0.0"
        )
        assertTrue(restrictedPackageResult is ManifestValidationResult.Invalid)
        assertTrue((restrictedPackageResult as ManifestValidationResult.Invalid).reason.contains("restricted"))
    }

    @Test
    fun `validate rejects incompatible host version before class initialization`() {
        val manifest = DynamicPluginManifest(
            id = "com.example.future",
            name = "Future Plugin",
            version = "2.0.0",
            minHostVersion = "3.0.0",
            entryPointClass = "com.example.future.FuturePlugin"
        )

        val result = DynamicPluginManifestValidator.validate(manifest, "1.0.0")
        assertTrue(result is ManifestValidationResult.Invalid)
        assertTrue((result as ManifestValidationResult.Invalid).reason.contains("minimum required host version"))
    }

    @Test
    fun `validate accepts well-formed manifest with valid entrypoint and version`() {
        val manifest = DynamicPluginManifest(
            id = "com.example.good",
            name = "Good Plugin",
            version = "1.5.2",
            minHostVersion = "1.0.0",
            maxHostVersion = "2.0.0",
            entryPointClass = "com.example.good.GoodMetadataPlugin"
        )

        val result = DynamicPluginManifestValidator.validate(manifest, "1.2.0")
        assertEquals(ManifestValidationResult.Valid, result)
    }
}
