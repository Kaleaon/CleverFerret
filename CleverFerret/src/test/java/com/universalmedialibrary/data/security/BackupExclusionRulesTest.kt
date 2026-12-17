package com.universalmedialibrary.data.security

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class BackupExclusionRulesTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("CleverFerret/$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from working dir ${File(".").absolutePath}")
    }

    @Test
    fun `backup_rules excludes all credential vaults, sqlcipher key vault, and network storage settings`() {
        val xmlFile = resolveProjectFile("src/main/res/xml/backup_rules.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val excludes = doc.getElementsByTagName("exclude")

        val entries = (0 until excludes.length).map { i ->
            val node = excludes.item(i).attributes
            node.getNamedItem("domain")?.nodeValue to node.getNamedItem("path")?.nodeValue
        }.toSet()

        assertTrue(entries.contains("sharedpref" to "central_encrypted_credential_vault.xml"))
        assertTrue(entries.contains("sharedpref" to "secure_server_credentials.xml"))
        assertTrue(entries.contains("sharedpref" to "sqlcipher_key_vault.xml"))
        assertTrue(entries.contains("file" to "datastore/network_storage_settings.preferences_pb"))
    }

    @Test
    fun `data_extraction_rules excludes sensitive stores from both cloud-backup and device-transfer`() {
        val xmlFile = resolveProjectFile("src/main/res/xml/data_extraction_rules.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)

        for (sectionName in listOf("cloud-backup", "device-transfer")) {
            val section = doc.getElementsByTagName(sectionName).item(0)
            val childNodes = section.childNodes
            val entries = mutableSetOf<Pair<String?, String?>>()
            for (i in 0 until childNodes.length) {
                val child = childNodes.item(i)
                if (child.nodeName == "exclude") {
                    entries.add(
                        child.attributes.getNamedItem("domain")?.nodeValue to
                            child.attributes.getNamedItem("path")?.nodeValue
                    )
                }
            }
            assertTrue("$sectionName missing credential vault", entries.contains("sharedpref" to "central_encrypted_credential_vault.xml"))
            assertTrue("$sectionName missing legacy server creds", entries.contains("sharedpref" to "secure_server_credentials.xml"))
            assertTrue("$sectionName missing sqlcipher key vault", entries.contains("sharedpref" to "sqlcipher_key_vault.xml"))
            assertTrue(
                "$sectionName missing network storage datastore",
                entries.contains("file" to "datastore/network_storage_settings.preferences_pb")
            )
        }
    }

    @Test
    fun `AndroidManifest references backup_rules and data_extraction_rules`() {
        val manifest = resolveProjectFile("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("""android:fullBackupContent="@xml/backup_rules""""))
        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
    }
}
