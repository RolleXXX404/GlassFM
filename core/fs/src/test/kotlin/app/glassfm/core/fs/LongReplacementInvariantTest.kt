package app.glassfm.core.fs

import app.glassfm.core.model.Paths
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class LongReplacementInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()

    @Test
    fun auxiliaryNamesAreShortUniqueAndBelongToTheTargetParent() {
        val seen = ConcurrentHashMap.newKeySet<String>()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val tasks = List(12) {
                pool.submit {
                    for (n in listOf("n".repeat(255), "я".repeat(127) + "x", "📂".repeat(63) + "txt")) {
                        val target = "sftp://host/d/$n"
                        for (path in listOf(partName(target), backupName(target))) {
                            val name = Paths.name(path)
                            assertEquals("sftp://host/d", Paths.parent(path))
                            assertTrue(name.toByteArray().size < 255)
                            assertTrue(name.startsWith(".glassfm-"))
                            assertTrue(isLeftover(name))
                            assertTrue(seen.add(path))
                        }
                    }
                }
            }
            tasks.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
        assertTrue(Paths.name(backupName("/a/фото")).startsWith(".фото.glassfm-old-"))
        assertTrue(runCatching { backupName("/") }.exceptionOrNull() is IOException)
    }

    @Test
    fun fallbackPreservesLongFileAndDirectoryNamesOnPublishAndRollback() = runTest {
        for (dir in listOf(false, true)) for (move in listOf(false, true)) for (fail in listOf(false, true)) {
            for (name in listOf("n".repeat(254), "я".repeat(127), "📂".repeat(63) + "ab")) {
                val source = File(tmp.newFolder(), name).apply { writeText("новый") }
                val dest = File(tmp.newFolder(), name)
                val old = if (dir) File(dest.apply { mkdir() }, "старый") else dest
                old.writeText("сохранить")
                var aside = false
                val fallback = object : Vfs by local {
                    override fun canRename(from: String, to: String) = false
                    override fun rename(from: String, to: String) {
                        if (from == dest.path) {
                            assertTrue(Paths.name(to).startsWith(".glassfm-old-"))
                            assertTrue(Paths.name(to).toByteArray().size < 255)
                            aside = true
                        }
                        if (fail && to == dest.path && ".glassfm-part-" in from) throw IOException("Прервано")
                        local.rename(from, to)
                    }
                }
                val resolver = VfsResolver { fallback }
                val ops = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
                val ctl = SilentControl(Answer(Choice.REPLACE))
                val result = if (move) ops.move(listOf(source.path), dest.parent, ctl)
                    else ops.copy(listOf(source.path), dest.parent, ctl)
                assertTrue(aside)
                assertEquals(fail, result.errors.isNotEmpty())
                if (fail) {
                    assertEquals(dir, dest.isDirectory)
                    assertEquals("сохранить", old.readText())
                } else {
                    assertEquals("новый", dest.readText())
                }
                if (!move || fail) assertEquals("новый", source.readText()) else assertFalse(source.exists())
                assertEquals(listOf(name), dest.parentFile.list()!!.toList())
            }
        }
    }
}
