package com.universalmedialibrary.api.plugin.dynamic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginSignatureVerifierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val verifier = PluginSignatureVerifier()

    private fun generateEcKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(256)
        return generator.generateKeyPair()
    }

    private fun signBytes(payload: ByteArray, keyPair: KeyPair, algorithm: String = "SHA256withECDSA"): ByteArray {
        val signer = Signature.getInstance(algorithm)
        signer.initSign(keyPair.private)
        signer.update(payload)
        return signer.sign()
    }

    @Test
    fun `verify succeeds for validly signed DEX file with trusted key`() {
        val keyPair = generateEcKeyPair()
        val trustStore = InMemoryPluginTrustStore()
        trustStore.addTrustedPublicKey("trusted-dev", keyPair.public)

        val dexFile = tempFolder.newFile("trusted-plugin.dex")
        val dexBytes = "dex\n035\u0000valid-bytecode-payload".toByteArray(Charsets.UTF_8)
        dexFile.writeBytes(dexBytes)

        val sigFile = File(dexFile.parentFile, "${dexFile.name}.sig")
        sigFile.writeBytes(signBytes(dexBytes, keyPair))

        val result = verifier.verify(dexFile, trustStore = trustStore)
        assertTrue("Expected valid signature result, got $result", result is PluginSignatureResult.Valid)
        val valid = result as PluginSignatureResult.Valid
        assertEquals("SHA256withECDSA", valid.algorithm)
        assertEquals(trustStore.computeFingerprint(keyPair.public.encoded), valid.signerFingerprint)
    }

    @Test
    fun `verify rejects tampered DEX file`() {
        val keyPair = generateEcKeyPair()
        val trustStore = InMemoryPluginTrustStore()
        trustStore.addTrustedPublicKey("trusted-dev", keyPair.public)

        val dexFile = tempFolder.newFile("tampered-plugin.dex")
        val originalBytes = "dex\n035\u0000original-payload".toByteArray(Charsets.UTF_8)
        dexFile.writeBytes(originalBytes)

        val sigFile = File(dexFile.parentFile, "${dexFile.name}.sig")
        sigFile.writeBytes(signBytes(originalBytes, keyPair))

        // Tamper with a single byte after signing
        val tamperedBytes = originalBytes.copyOf()
        tamperedBytes[tamperedBytes.lastIndex] = (tamperedBytes.last().toInt() xor 0xFF).toByte()
        dexFile.writeBytes(tamperedBytes)

        val result = verifier.verify(dexFile, trustStore = trustStore)
        assertTrue("Tampered DEX must be rejected", result is PluginSignatureResult.Invalid)
    }

    @Test
    fun `verify rejects unsigned DEX file`() {
        val keyPair = generateEcKeyPair()
        val trustStore = InMemoryPluginTrustStore()
        trustStore.addTrustedPublicKey("trusted-dev", keyPair.public)

        val dexFile = tempFolder.newFile("unsigned-plugin.dex")
        dexFile.writeBytes("unsigned-dex-bytes".toByteArray(Charsets.UTF_8))

        val result = verifier.verify(dexFile, trustStore = trustStore)
        assertTrue("Unsigned DEX must be rejected", result is PluginSignatureResult.Invalid)
        assertTrue((result as PluginSignatureResult.Invalid).reason.contains("Missing detached"))
    }

    @Test
    fun `verify rejects DEX signed with untrusted keypair`() {
        val trustedKey = generateEcKeyPair()
        val attackerKey = generateEcKeyPair()

        val trustStore = InMemoryPluginTrustStore()
        trustStore.addTrustedPublicKey("trusted-dev", trustedKey.public)

        val dexFile = tempFolder.newFile("untrusted-plugin.dex")
        val payload = "dex\n035\u0000attacker-payload".toByteArray(Charsets.UTF_8)
        dexFile.writeBytes(payload)

        val sigFile = File(dexFile.parentFile, "${dexFile.name}.sig")
        sigFile.writeBytes(signBytes(payload, attackerKey))

        val result = verifier.verify(dexFile, trustStore = trustStore)
        assertTrue("Untrusted key signature must be rejected", result is PluginSignatureResult.Invalid)
    }

    @Test
    fun `verify rejects unsigned APK archive`() {
        val trustStore = InMemoryPluginTrustStore()
        val apkFile = tempFolder.newFile("unsigned.apk")
        ZipOutputStream(apkFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write("fake-dex".toByteArray())
            zos.closeEntry()
        }

        val result = verifier.verify(apkFile, trustStore = trustStore)
        assertTrue("Unsigned APK must be rejected", result is PluginSignatureResult.Invalid)
        assertTrue((result as PluginSignatureResult.Invalid).reason.contains("Unsigned archive entry"))
    }

    @Test
    fun `verify succeeds for APK archive with valid detached signature and rejects tampering`() {
        val keyPair = generateEcKeyPair()
        val trustStore = InMemoryPluginTrustStore()
        trustStore.addTrustedPublicKey("trusted-dev", keyPair.public)

        val apkFile = tempFolder.newFile("signed-plugin.apk")
        ZipOutputStream(apkFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write("dex-bytes".toByteArray())
            zos.closeEntry()
        }

        val sigFile = File(apkFile.parentFile, "${apkFile.name}.sig")
        sigFile.writeBytes(signBytes(apkFile.readBytes(), keyPair))

        val validResult = verifier.verify(apkFile, trustStore = trustStore)
        assertTrue(validResult is PluginSignatureResult.Valid)

        // Overwrite APK with modified content
        ZipOutputStream(apkFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write("tampered-dex-bytes".toByteArray())
            zos.closeEntry()
        }

        val tamperedResult = verifier.verify(apkFile, trustStore = trustStore)
        assertTrue(tamperedResult is PluginSignatureResult.Invalid)
    }
}
