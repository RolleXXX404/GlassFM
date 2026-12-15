package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Проверки «ничего не теряется»: сбои посреди замены, переименования, корзины, нехватка места. */
class EngineSafetyTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var root: String
    private lateinit var local: LocalVfs

    @Before
    fun setUp() {
        root = tmp.root.path
        local = LocalVfs(trashRootFor = { p -> if (Paths.isSameOrInside(p, root)) root else null })
    }

    private fun file(rel: String, text: String = rel) = File(root, rel).apply { parentFile.mkdirs(); writeText(text) }
    private fun p(rel: String) = File(root, rel).path
    private fun ops(v: Vfs) = FileOperations(VfsResolver { v }, TrashStore(VfsResolver { v }, { listOf(root) }))
    private fun leftovers() = File(root).walkTopDown().filter { isLeftover(it.name) }.toList()

    @Test
    fun `replace keeps the old file when the final swap fails`() = runTest {
        file("src/a.txt", "new"); file("dest/a.txt", "old")
        // Последнее переименование (готовый файл → на место) отказывает.
        val failing = object : Vfs by local {
            override fun rename(from: String, to: String) {
                if (".glassfm-part-" in from) throw IOException("сбой")
                local.rename(from, to)
            }
        }
        val s = ops(failing).copy(listOf(p("src/a.txt")), p("dest"), SilentControl(Answer(Choice.REPLACE)))
        assertEquals(1, s.errors.size)
        assertEquals("old", File(root, "dest/a.txt").readText())
        assertTrue("временных файлов не остаётся: ${leftovers()}", leftovers().isEmpty())
    }

    @Test
    fun `move with replace restores the old file when rename fails`() = runTest {
        file("src/a.txt", "new"); file("dest/a.txt", "old")
        var refused = false
        val failing = object : Vfs by local {
            override fun rename(from: String, to: String) {
                if (from.endsWith("src/a.txt") && !refused) {
                    refused = true
                    throw IOException("сбой")
                }
                local.rename(from, to)
            }
        }
        // Переименование отказало — движок вернул старый на место и заменил копированием.
        ops(failing).move(listOf(p("src/a.txt")), p("dest"), SilentControl(Answer(Choice.REPLACE)))
        assertEquals("new", File(root, "dest/a.txt").readText())
        assertFalse(File(root, "src/a.txt").exists())
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun `folder replacing a file brings the file back on failure`() = runTest {
        file("src/box/inner.txt", "x"); file("dest/box", "i am a file")
        val failing = object : Vfs by local {
            override fun mkdir(path: String) = throw IOException("нет доступа")
        }
        val s = ops(failing).copy(listOf(p("src/box")), p("dest"), SilentControl(Answer(Choice.REPLACE)))
        assertEquals(1, s.errors.size)
        assertEquals("i am a file", File(root, "dest/box").readText())
        assertTrue(leftovers().isEmpty())

        ops(local).copy(listOf(p("src/box")), p("dest"), SilentControl(Answer(Choice.REPLACE)))
        assertEquals("x", File(root, "dest/box/inner.txt").readText())
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun `names with slashes from a listing never escape the destination`() = runTest {
        File(root, "src/box").mkdirs()
        // Чужой сервер прислал имя «../../evil.txt».
        val hostile = object : Vfs by local {
            override fun list(path: String): List<FileItem> =
                if (path.endsWith("src/box")) listOf(FileItem(Paths.join(path, "../../evil.txt"), "../../evil.txt", false, 1, 0)) else local.list(path)
        }
        File(root, "dest").mkdirs()
        val s = ops(hostile).copy(listOf(p("src/box")), p("dest"), SilentControl())
        assertEquals(1, s.errors.size)
        assertFalse(File(root, "evil.txt").exists())
        assertFalse(File(tmp.root.parentFile, "evil.txt").exists())
    }

    @Test
    fun `read-only trash ends with a question instead of spinning forever`() = runBlocking {
        file("a.txt")
        val readOnly = object : Vfs by local {
            override fun createFile(path: String) = throw IOException("Read-only file system")
        }
        val ctl = SilentControl(Answer(Choice.SKIP))
        withTimeout(5_000) { ops(readOnly).moveToTrash(listOf(p("a.txt")), ctl) }
        assertTrue(ctl.prompts.single() is Prompt.NoTrash)
        assertTrue(File(root, "a.txt").exists())
    }

    @Test
    fun `not enough space stops before writing`() = runTest {
        file("big.bin", "x".repeat(4096))
        File(root, "dest").mkdirs()
        val small = object : Vfs by local {
            override fun freeSpace(path: String): Long = 100
        }
        try {
            ops(small).copy(listOf(p("big.bin")), p("dest"), SilentControl())
            throw AssertionError("ожидалась нехватка места")
        } catch (e: NoSpaceException) {
            assertTrue(e.message!!.startsWith("Недостаточно места"))
        }
        assertFalse(File(root, "dest/big.bin").exists())
    }

    @Test
    fun `batch rename rolls everything back when a step fails`() = runTest {
        file("a.txt", "A"); file("b.txt", "B")
        var calls = 0
        val flaky = object : Vfs by local {
            override fun rename(from: String, to: String) {
                // Первые два переименования (во временные имена) проходят, третье — сбой.
                if (++calls == 3) throw IOException("сбой")
                local.rename(from, to)
            }
        }
        try {
            ops(flaky).renameMany(listOf(p("a.txt") to "c.txt", p("b.txt") to "d.txt"), SilentControl())
            throw AssertionError("ожидалась ошибка")
        } catch (_: IOException) {
        }
        assertEquals("A", File(root, "a.txt").readText())
        assertEquals("B", File(root, "b.txt").readText())
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun `move onto itself with a trailing slash is a no-op`() = runTest {
        file("box/a.txt")
        val s = ops(local).move(listOf(p("box/a.txt")), p("box") + "/", SilentControl())
        assertEquals(1, s.skipped)
        assertEquals(listOf("a.txt"), File(root, "box").list()!!.toList())
    }

    @Test
    fun `restore refuses an origin outside the trash volume`() {
        val trash = TrashStore(VfsResolver { local }, { listOf(root) })
        val trashed = Paths.join(trash.trashDir(root), "files/x.txt")
        assertTrue(trash.isRestorable(trashed, p("Docs/x.txt")))
        assertFalse(trash.isRestorable(trashed, "/storage/emulated/0/Android/data/evil/x"))
        assertFalse(trash.isRestorable(trashed, p("Docs/../../x.txt")))
        assertFalse(trash.isRestorable(trashed, Paths.join(trash.trashDir(root), "files/y")))
    }

    @Test
    fun `finished operations leave the queue, failed ones stay`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val queue = OperationQueue(scope, finishedVisibleMs = 50)
        val ok = queue.start(OpKind.COPY, "ok") { OpSummary() }
        val bad = queue.start(OpKind.COPY, "bad") { OpSummary(errors = listOf("ошибка")) }
        ok.result.await()
        bad.result.await()
        withTimeout(5_000) {
            while (queue.operations.value.any { it.id == ok.id }) delay(20)
        }
        assertEquals(listOf(bad.id), queue.operations.value.map { it.id })
        scope.cancel()
    }
}
