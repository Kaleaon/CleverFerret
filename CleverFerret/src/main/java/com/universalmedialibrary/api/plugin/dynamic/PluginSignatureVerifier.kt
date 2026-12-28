package com.universalmedialibrary.api.plugin.dynamic

import android.util.Log
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.jar.JarEntry
import java.util.jar.JarFile

/**
 * Trust store containing trusted plugin signing certificates and public keys.
 * Fails closed when empty so untrusted packages are always rejected.
 */
interface PluginTrustStore {
    fun isTrustedCertificate(certificate: X509Certificate): Boolean
    fun getTrustedPublicKeys(): Map<String, PublicKey>
    fun computeFingerprint(encodedKeyOrCert: ByteArray): String
}

/**
 * Thread-safe in-memory [PluginTrustStore] backed by SHA-256 certificate fingerprints and public keys.
 */
class InMemoryPluginTrustStore(
    initialCertFingerprints: Set<String> = emptySet(),
    initialPublicKeys: Map<String, PublicKey> = emptyMap()
) : PluginTrustStore {

    private val trustedFingerprints = ConcurrentHashMap.newKeySet<String>().apply {
        initialCertFingerprints.forEach { add(normalizeFingerprint(it)) }
    }

    private val trustedPublicKeys = ConcurrentHashMap<String, PublicKey>().apply {
        initialPublicKeys.forEach { (id, key) -> put(id, key) }
    }

    fun addTrustedCertificate(certificate: X509Certificate) {
        trustedFingerprints.add(computeFingerprint(certificate.encoded))
    }

    fun addTrustedCertificateFingerprint(sha256Hex: String) {
        trustedFingerprints.add(normalizeFingerprint(sha256Hex))
    }

    fun addTrustedPublicKey(keyId: String, publicKey: PublicKey) {
        trustedPublicKeys[keyId] = publicKey
    }

    fun removeTrustedPublicKey(keyId: String) {
        trustedPublicKeys.remove(keyId)
    }

    fun clear() {
        trustedFingerprints.clear()
        trustedPublicKeys.clear()
    }

    override fun isTrustedCertificate(certificate: X509Certificate): Boolean {
        val fingerprint = computeFingerprint(certificate.encoded)
        return fingerprint in trustedFingerprints
    }

    override fun getTrustedPublicKeys(): Map<String, PublicKey> = trustedPublicKeys.toMap()

    override fun computeFingerprint(encodedKeyOrCert: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(encodedKeyOrCert)
        return digest.joinToString(separator = "") { byte -> "%02X".format(byte) }
    }

    private fun normalizeFingerprint(fingerprint: String): String =
        fingerprint.replace(":", "").trim().uppercase()
}

/**
 * Outcome of cryptographic signature verification for a dynamic plugin package.
 */
sealed class PluginSignatureResult {
    data class Valid(
        val signerFingerprint: String,
        val algorithm: String
    ) : PluginSignatureResult()

    data class Invalid(val reason: String) : PluginSignatureResult()
}

/**
 * Cryptographic verifier for dynamic DEX and APK/JAR plugin packages.
 *
 * Supports:
 * 1. Detached cryptographic signatures (`SHA256withECDSA`, `SHA256withRSA`, `Ed25519`) in a `.sig` file
 *    for standalone `.dex` files or archives.
 * 2. Embedded JAR/APK cryptographic signatures verified via [JarFile] digest checking and X.509 certificate trust.
 */
class PluginSignatureVerifier(
    private val supportedAlgorithms: List<String> = DEFAULT_SIGNATURE_ALGORITHMS
) {
    companion object {
        private const val TAG = "PluginSignatureVerifier"
        private const val STREAM_BUFFER_SIZE = 8192
        private const val META_INF_PREFIX = "META-INF/"
        private val ARCHIVE_EXTENSIONS = setOf("apk", "jar", "zip")

        val DEFAULT_SIGNATURE_ALGORITHMS = listOf(
            "SHA256withECDSA",
            "SHA256withRSA",
            "Ed25519"
        )
    }

    /**
     * Verifies the cryptographic signature of [packageFile] against [trustStore].
     */
    fun verify(
        packageFile: File,
        signatureFile: File? = null,
        trustStore: PluginTrustStore
    ): PluginSignatureResult {
        if (!packageFile.exists() || !packageFile.isFile) {
            return PluginSignatureResult.Invalid("Plugin package does not exist: ${packageFile.absolutePath}")
        }

        val resolvedSigFile = signatureFile ?: resolveDetachedSignatureFile(packageFile)
        val result = when {
            resolvedSigFile != null -> verifyDetachedSignature(packageFile, resolvedSigFile, trustStore)
            packageFile.extension.lowercase() in ARCHIVE_EXTENSIONS -> verifyJarArchiveSignature(packageFile, trustStore)
            else -> PluginSignatureResult.Invalid(
                "Missing detached cryptographic signature (.sig) for plugin '${packageFile.name}'"
            )
        }
        return result
    }

    private fun resolveDetachedSignatureFile(packageFile: File): File? {
        val candidate = File(packageFile.parentFile, "${packageFile.name}.sig")
        return candidate.takeIf { it.exists() && it.isFile }
    }

    private fun verifyDetachedSignature(
        packageFile: File,
        signatureFile: File,
        trustStore: PluginTrustStore
    ): PluginSignatureResult {
        if (!signatureFile.exists() || !signatureFile.isFile) {
            return PluginSignatureResult.Invalid("Signature file not found: ${signatureFile.absolutePath}")
        }
        val trustedKeys = trustStore.getTrustedPublicKeys()
        if (trustedKeys.isEmpty()) {
            return PluginSignatureResult.Invalid("No trusted signing keys configured in PluginTrustStore")
        }

        return try {
            val signatureBytes = signatureFile.readBytes()
            val payloadBytes = packageFile.readBytes()
            findMatchingKeySignature(payloadBytes, signatureBytes, trustedKeys, trustStore)
                ?: PluginSignatureResult.Invalid(
                    "Detached cryptographic signature verification failed for '${packageFile.name}'"
                )
        } catch (e: IOException) {
            Log.w(TAG, "IO error verifying detached signature for ${packageFile.name}", e)
            PluginSignatureResult.Invalid("Signature verification error: ${e.message}")
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Crypto error verifying detached signature for ${packageFile.name}", e)
            PluginSignatureResult.Invalid("Signature verification error: ${e.message}")
        }
    }

    private fun findMatchingKeySignature(
        payloadBytes: ByteArray,
        signatureBytes: ByteArray,
        trustedKeys: Map<String, PublicKey>,
        trustStore: PluginTrustStore
    ): PluginSignatureResult.Valid? {
        for ((_, publicKey) in trustedKeys) {
            val matchedAlgorithm = verifyWithKey(payloadBytes, signatureBytes, publicKey)
            if (matchedAlgorithm != null) {
                val fingerprint = trustStore.computeFingerprint(publicKey.encoded)
                return PluginSignatureResult.Valid(
                    signerFingerprint = fingerprint,
                    algorithm = matchedAlgorithm
                )
            }
        }
        return null
    }

    private fun verifyWithKey(
        payloadBytes: ByteArray,
        signatureBytes: ByteArray,
        publicKey: PublicKey
    ): String? {
        for (algorithm in supportedAlgorithms) {
            val verified = try {
                val verifier = Signature.getInstance(algorithm)
                verifier.initVerify(publicKey)
                verifier.update(payloadBytes)
                verifier.verify(signatureBytes)
            } catch (e: GeneralSecurityException) {
                Log.d(TAG, "Algorithm $algorithm not applicable for key ${publicKey.algorithm}: ${e.message}", e)
                false
            }
            if (verified) {
                return algorithm
            }
        }
        return null
    }

    private fun verifyJarArchiveSignature(
        archiveFile: File,
        trustStore: PluginTrustStore
    ): PluginSignatureResult {
        return try {
            JarFile(archiveFile, true).use { jarFile ->
                verifyJarEntries(jarFile, trustStore)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Archive signature tampered or invalid for ${archiveFile.name}", e)
            PluginSignatureResult.Invalid("Archive signature verification failed (tampered or corrupt): ${e.message}")
        } catch (e: IOException) {
            Log.w(TAG, "Failed to inspect archive signature for ${archiveFile.name}", e)
            PluginSignatureResult.Invalid("Malformed plugin archive: ${e.message}")
        }
    }

    private fun verifyJarEntries(jarFile: JarFile, trustStore: PluginTrustStore): PluginSignatureResult {
        var verifiedPayloadEntries = 0
        var trustedCert: X509Certificate? = null
        val entries = jarFile.entries()

        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory || entry.name.startsWith(META_INF_PREFIX)) {
                continue
            }
            drainEntryForVerification(jarFile, entry)
            val entryCerts = entry.certificates?.filterIsInstance<X509Certificate>().orEmpty()
            if (entryCerts.isEmpty()) {
                return PluginSignatureResult.Invalid("Unsigned archive entry detected: '${entry.name}'")
            }
            val matchedCert = entryCerts.firstOrNull { trustStore.isTrustedCertificate(it) }
                ?: return PluginSignatureResult.Invalid("Untrusted signing certificate for entry '${entry.name}'")
            trustedCert = matchedCert
            verifiedPayloadEntries++
        }

        return if (verifiedPayloadEntries == 0 || trustedCert == null) {
            PluginSignatureResult.Invalid("Archive contains no signed payload entries")
        } else {
            PluginSignatureResult.Valid(
                signerFingerprint = trustStore.computeFingerprint(trustedCert.encoded),
                algorithm = trustedCert.sigAlgName
            )
        }
    }

    private fun drainEntryForVerification(jarFile: JarFile, entry: JarEntry) {
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        jarFile.getInputStream(entry).use { input ->
            while (input.read(buffer) != -1) {
                // Reading stream triggers JarFile cryptographic digest validation.
            }
        }
    }
}
