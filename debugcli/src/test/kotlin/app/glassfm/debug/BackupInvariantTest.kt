package app.glassfm.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Проверяем и старое ограничение, и оба режима, которые Android задаёт отдельно. */
class BackupInvariantTest {
    private val source = File(checkNotNull(System.getProperty("glassfm.root")), "app/src/main")

    private fun xml(relative: String) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder().parse(File(source, relative)).documentElement

    @Test
    fun `automatic backup and device transfer exclude app private files`() {
        val android = "http://schemas.android.com/apk/res/android"
        val app = xml("AndroidManifest.xml").getElementsByTagName("application").item(0) as Element
        assertEquals("false", app.getAttributeNS(android, "allowBackup"))
        fun rules(attribute: String): Element {
            val resource = app.getAttributeNS(android, attribute)
            assertTrue(attribute, resource.matches(Regex("@xml/[a-z_]+")))
            return xml("res/${resource.removePrefix("@")}.xml")
        }
        val legacy = rules("fullBackupContent")
        assertEquals("full-backup-content", legacy.tagName)
        checkExclusions(legacy)
        val root = rules("dataExtractionRules")
        assertEquals("data-extraction-rules", root.tagName)
        for (mode in listOf("cloud-backup", "device-transfer")) {
            val sections = root.getElementsByTagName(mode)
            assertEquals(mode, 1, sections.length)
            checkExclusions(sections.item(0) as Element)
        }
    }

    private fun checkExclusions(section: Element) {
        val excluded = section.getElementsByTagName("exclude")
        val internalFiles = (0 until excluded.length).map { excluded.item(it) as Element }
            .filter { it.getAttribute("domain") == "file" }.map { it.getAttribute("path") }
        for (file in listOf("datastore/servers.preferences_pb", "datastore/settings.preferences_pb", "known_hosts", "known_hosts.tmp")) {
            assertTrue("${section.tagName} / $file", internalFiles.any { it == "." || it == file || file.startsWith("${it.trimEnd('/')}/") })
        }
    }
}
