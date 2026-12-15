package app.glassfm.core.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CacheJanitorTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_000_000_000_000L
    private val hour = 3_600_000L

    private fun file(rel: String, bytes: Int, ageMs: Long) = File(tmp.root, rel).apply {
        parentFile.mkdirs()
        writeBytes(ByteArray(bytes))
        setLastModified(now - ageMs)
    }

    @Test
    fun oldFilesAndAbandonedPartsGo() {
        val old = file("open/a1/old.pdf", 10, 100 * hour)
        val fresh = file("open/b2/fresh.pdf", 10, 1 * hour)
        val part = file("archives/c3/.x.rar.123.part", 10, 2 * hour)
        val writing = file("archives/c3/.y.rar.456.part", 10, 60_000)
        val r = CacheJanitor.sweep(listOf(tmp.root), now = now)
        assertFalse(old.exists())
        assertFalse(old.parentFile.exists())
        assertTrue(fresh.exists())
        assertFalse(part.exists())
        assertTrue("недописанное прямо сейчас не трогаем", writing.exists())
        assertEquals(2, r.deletedFiles)
    }

    @Test
    fun overLimitOldestFirstButNotTheFreshest() {
        val a = file("open/a", 400, 30 * hour)
        val b = file("open/b", 400, 20 * hour)
        val c = file("open/c", 400, 60_000)
        val r = CacheJanitor.sweep(listOf(tmp.root), now = now, maxBytes = 500)
        assertFalse(a.exists())
        assertFalse(b.exists())
        assertTrue("свежее может читать другое приложение", c.exists())
        assertEquals(400, r.keptBytes)
    }

    @Test
    fun linksOutOfCacheAreNotFollowed() {
        val outside = File(tmp.newFolder("outside"), "precious.txt").apply { writeText("x"); setLastModified(now - 500 * hour) }
        val cache = tmp.newFolder("cache")
        java.nio.file.Files.createSymbolicLink(File(cache, "link").toPath(), outside.parentFile.toPath())
        CacheJanitor.sweep(listOf(cache), now = now)
        assertTrue(outside.exists())
    }
}
