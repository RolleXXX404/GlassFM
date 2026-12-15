package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PathsTest {
    @Test
    fun `local parents walk up to the root`() {
        assertEquals("/storage/emulated/0", Paths.parent("/storage/emulated/0/Download"))
        assertEquals("/", Paths.parent("/storage"))
        assertNull(Paths.parent("/"))
        assertEquals("Download", Paths.name("/storage/emulated/0/Download/"))
    }

    @Test
    fun `remote paths keep the server as their root`() {
        val p = "sftp://me@nas:22/home/me/docs"
        assertEquals("sftp://me@nas:22/home/me", Paths.parent(p))
        assertEquals("sftp://me@nas:22/", Paths.parent("sftp://me@nas:22/home"))
        assertNull(Paths.parent("sftp://me@nas:22/"))
        assertEquals("nas:22", Paths.name("sftp://me@nas:22/"))
        assertTrue(Paths.isRoot("smb://nas"))
    }

    @Test
    fun `inside check does not confuse sibling prefixes`() {
        assertTrue(Paths.isInside("/a/b/c", "/a/b"))
        assertFalse(Paths.isInside("/a/bc", "/a/b"))
        assertFalse(Paths.isInside("/a/b", "/a/b"))
        assertEquals("/x/y/c", Paths.rebase("/a/b/c", "/a/b", "/x/y"))
    }

    @Test
    fun `breadcrumbs start from the longest known root`() {
        val roots = mapOf("/storage/emulated/0" to "Память", "/storage/emulated/0/Android/data" to "Данные")
        assertEquals(
            listOf(Crumb("Память", "/storage/emulated/0"), Crumb("Download", "/storage/emulated/0/Download")),
            breadcrumbs("/storage/emulated/0/Download", roots),
        )
        assertEquals("Данные", breadcrumbs("/storage/emulated/0/Android/data/x", roots).first().label)
        assertEquals(listOf("Корень", "system", "bin"), breadcrumbs("/system/bin", roots).map { it.label })
        assertEquals(listOf("Корень"), breadcrumbs("/", roots).map { it.label })
        assertEquals(listOf("nas", "share"), breadcrumbs("smb://nas/share", emptyMap()).map { it.label })
    }

    @Test
    fun `archive paths split at the first separator`() {
        assertEquals("/d/a.zip" to "x/y.txt", ArchivePaths.split(ArchivePaths.of("/d/a.zip", "x/y.txt")))
        assertNull(ArchivePaths.split("/d/a.zip"))
    }

    @Test
    fun `typed and incoming paths are normalized`() {
        val home = "/storage/emulated/0"
        assertEquals(home, Paths.normalize("~", home))
        assertEquals("$home/Download", Paths.normalize("/sdcard/Download/", home))
        assertEquals(home, Paths.normalize("/storage/self/primary", home))
        assertEquals("$home/DCIM", Paths.normalize("~/Download/../DCIM", home))
        assertEquals("$home/Music/x", Paths.normalize("x", home, base = "$home/Music"))
        assertEquals("/", Paths.normalize("/../..", home))
        assertEquals("/sdcardx", Paths.normalize("/sdcardx", home))
        assertEquals("sftp://me@nas:22/home", Paths.normalize("sftp://me@nas:22/home/me/..//", home))
        assertEquals("sftp://me@nas:22/", Paths.normalize("sftp://me@nas:22", home))
    }
}
