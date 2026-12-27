package app.glassfm.core.fs

import app.glassfm.core.model.Paths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream

class FileOperationsTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var root: String
    private lateinit var vfs: LocalVfs
    private lateinit var trash: TrashStore
    private lateinit var ops: FileOperations

    @Before
    fun setUp() {
        root = tmp.root.path
        vfs = LocalVfs(trashRootFor = { p -> if (Paths.isSameOrInside(p, root)) root else null })
        val resolver = VfsResolver { vfs }
        trash = TrashStore(resolver, roots = { listOf(root) })
        ops = FileOperations(resolver, trash)
    }

    private fun file(rel: String, text: String = rel): File = File(root, rel).apply { parentFile.mkdirs(); writeText(text) }
    private fun dir(rel: String): File = File(root, rel).apply { mkdirs() }
    private fun p(rel: String) = File(root, rel).path

    @Test
    fun duplicateAndCopyIntoTheSameFolderPreserveLongUnicodeNamesAndContents() = runTest {
        val name = "я".repeat(123) + ".TaR.Gz"
        val source = file(name, "данные")
        val results = listOf(
            ops.duplicate(listOf(source.path), SilentControl()),
            ops.copy(listOf(source.path), root, SilentControl()),
        )
        for (s in results) {
            assertTrue(s.errors.toString(), s.errors.isEmpty())
            val copy = File(s.transfers.single().to)
            assertEquals("данные", copy.readText())
            assertTrue(copy.name.toByteArray().size <= 254)
            assertTrue(copy.name.endsWith(".TaR.Gz"))
        }
        assertEquals(3, tmp.root.list()!!.toSet().size)
        assertEquals("данные", source.readText())
    }

    @Test
    fun `copy traverses without requesting display counters even after a counted listing`() = runTest {
        file("src/a/b/c.txt")
        dir("dest")
        val requests = mutableListOf<Boolean>()
        val local = LocalVfs(lister = DirectoryLister { _, count ->
            requests += count
            null // Обычное чтение с диска.
        })
        assertEquals(1, local.listForDisplay(p("src"), true).single().childCount)
        val resolver = VfsResolver { local }
        val engine = FileOperations(resolver, TrashStore(resolver, { listOf(root) }))
        val result = engine.copy(listOf(p("src")), p("dest"), SilentControl())
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertTrue(requests.size > 1)
        assertEquals(listOf(true), requests.filter { it })
        assertEquals("src/a/b/c.txt", File(root, "dest/src/a/b/c.txt").readText())
    }

    @Test
    fun `copy into the same folder lands next to the original`() = runTest {
        file("a.txt")
        val s = ops.copy(listOf(p("a.txt")), root, SilentControl())
        assertEquals(listOf(Transfer(p("a.txt"), p("a (1).txt"))), s.transfers)
        assertEquals("a.txt", File(root, "a (1).txt").readText())
    }

    @Test
    fun `copy keeps modification time`() = runTest {
        val src = file("a.txt").apply { setLastModified(1_600_000_000_000) }
        dir("dest")
        ops.copy(listOf(src.path), p("dest"), SilentControl())
        assertEquals(1_600_000_000_000, File(root, "dest/a.txt").lastModified())
    }

    @Test
    fun `conflict answers are applied and remembered for all`() = runTest {
        file("src/a.txt", "new a"); file("src/b.txt", "new b"); file("src/c.txt", "new c")
        file("dest/a.txt", "old a"); file("dest/b.txt", "old b")
        val ctl = SilentControl(Answer(Choice.REPLACE, applyToAll = true))
        val s = ops.copy(listOf(p("src/a.txt"), p("src/b.txt"), p("src/c.txt")), p("dest"), ctl)
        assertEquals("одного вопроса хватает на все конфликты", 1, ctl.prompts.size)
        assertEquals("new a", File(root, "dest/a.txt").readText())
        assertEquals("new b", File(root, "dest/b.txt").readText())
        assertEquals(3, s.transfers.size)
        assertFalse("временных файлов не остаётся", File(root, "dest").list()!!.any { "glassfm" in it })
    }

    @Test
    fun `skip and keep both`() = runTest {
        file("src/a.txt", "new"); file("dest/a.txt", "old")
        val skipped = ops.copy(listOf(p("src/a.txt")), p("dest"), SilentControl(Answer(Choice.SKIP)))
        assertEquals(1, skipped.skipped)
        assertEquals("old", File(root, "dest/a.txt").readText())

        ops.copy(listOf(p("src/a.txt")), p("dest"), SilentControl(Answer(Choice.KEEP_BOTH)))
        assertEquals("new", File(root, "dest/a (1).txt").readText())
    }

    @Test
    fun `replacing a folder merges it and undo records only new objects`() = runTest {
        file("src/box/new.txt"); file("src/box/same.txt", "new")
        file("dest/box/old.txt"); file("dest/box/same.txt", "old")
        val s = ops.move(listOf(p("src/box")), p("dest"), SilentControl(Answer(Choice.REPLACE)))
        assertTrue(File(root, "dest/box/old.txt").exists())
        assertEquals("new", File(root, "dest/box/same.txt").readText())
        assertFalse("опустевший источник удалён", File(root, "src/box").exists())
        assertEquals(setOf(p("dest/box/new.txt"), p("dest/box/same.txt")), s.transfers.map { it.to }.toSet())
    }

    @Test
    fun `move within a volume is a rename and can be undone`() = runTest {
        file("a/deep/x.txt", "x"); dir("b")
        val s = ops.move(listOf(p("a/deep")), p("b"), SilentControl())
        assertEquals(listOf(Transfer(p("a/deep"), p("b/deep"))), s.transfers)
        assertEquals("x", File(root, "b/deep/x.txt").readText())

        ops.relocate(s.transfers.map { Transfer(it.to, it.from) }, SilentControl())
        assertEquals("x", File(root, "a/deep/x.txt").readText())
        assertFalse(File(root, "b/deep").exists())
    }

    @Test
    fun `move into the own folder does nothing and nesting is refused`() = runTest {
        file("box/a.txt")
        val same = ops.move(listOf(p("box/a.txt")), p("box"), SilentControl())
        assertEquals(1, same.skipped)
        assertTrue(File(root, "box/a.txt").exists())

        dir("box/inner")
        val nested = ops.copy(listOf(p("box")), p("box/inner"), SilentControl())
        assertEquals(1, nested.errors.size)
        assertFalse(File(root, "box/inner/box").exists())
    }

    @Test
    fun `cancelled copy leaves no partial file`() = runTest {
        val big = File(root, "big.bin")
        big.outputStream().use { out -> val chunk = ByteArray(1 shl 20); repeat(4) { out.write(chunk) } }
        dir("dest")
        lateinit var job: Job
        // Поток записи отменяет операцию после первого же блока — посреди файла.
        val cancelling = object : Vfs by vfs {
            override fun openWrite(path: String, size: Long): OutputStream {
                val real = vfs.openWrite(path, size)
                return object : FilterOutputStream(real) {
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        real.write(b, off, len)
                        job.cancel()
                    }
                }
            }
        }
        val slowOps = FileOperations(VfsResolver { cancelling }, trash)
        val deferred = async { slowOps.copy(listOf(big.path), p("dest"), SilentControl()) }
        job = deferred
        try {
            deferred.await()
        } catch (_: CancellationException) {
        }
        assertTrue(deferred.isCancelled)
        assertFalse(File(root, "dest/big.bin").exists())
    }

    @Test
    fun `trash keeps the origin and restores into recreated folders`() = runTest {
        file("Docs/report.pdf", "pdf")
        val s = ops.moveToTrash(listOf(p("Docs/report.pdf")), SilentControl())
        assertEquals(1, s.trashed.size)
        assertFalse(File(root, "Docs/report.pdf").exists())
        File(root, "Docs").delete()

        val listed = trash.list()
        assertEquals(listOf("report.pdf"), listed.map { it.name })
        assertEquals(p("Docs/report.pdf"), listed.single().trash!!.originalPath)
        assertTrue("галерея не видит корзину", File(root, "${TrashStore.DIR}/.nomedia").exists())

        ops.restore(listOf(listed.single().path), SilentControl())
        assertEquals("pdf", File(root, "Docs/report.pdf").readText())
        assertTrue(trash.list().isEmpty())
        assertTrue("запись .trashinfo убрана", File(root, "${TrashStore.DIR}/info").list()!!.isEmpty())
    }

    @Test
    fun `same names in trash do not collide`() = runTest {
        file("a/x.txt", "1"); file("b/x.txt", "2")
        ops.moveToTrash(listOf(p("a/x.txt"), p("b/x.txt")), SilentControl())
        val origins = trash.list().map { it.trash!!.originalPath }.toSet()
        assertEquals(setOf(p("a/x.txt"), p("b/x.txt")), origins)
    }

    @Test
    fun `without a trash the person decides`() = runTest {
        val outside = TemporaryFolder().apply { create() }
        val f = File(outside.root, "x.txt").apply { writeText("x") }
        val ctl = SilentControl(Answer(Choice.DELETE))
        ops.moveToTrash(listOf(f.path), ctl)
        assertTrue(ctl.prompts.single() is Prompt.NoTrash)
        assertFalse(f.exists())
        outside.delete()
    }

    @Test
    fun `trash info survives odd characters`() {
        val info = TrashStore.parseInfo(TrashStore.infoText("/storage/emulated/0/Мои файлы/a+b c%.txt", 1_700_000_000_000))!!
        assertEquals("/storage/emulated/0/Мои файлы/a+b c%.txt", info.originalPath)
        assertTrue(info.deletedMs > 0)
    }

    @Test
    fun `batch rename handles swapped names`() = runTest {
        file("a.txt", "A"); file("b.txt", "B")
        val s = ops.renameMany(listOf(p("a.txt") to "b.txt", p("b.txt") to "a.txt"), SilentControl())
        assertEquals("B", File(root, "a.txt").readText())
        assertEquals("A", File(root, "b.txt").readText())
        assertEquals(2, s.transfers.size)
    }

    @Test
    fun `case-only rename goes through a temporary name`() = runTest {
        file("photo.JPG")
        val t = ops.rename(p("photo.JPG"), "photo.jpg")
        assertEquals(p("photo.jpg"), t.to)
        assertEquals(listOf("photo.jpg"), File(root).list()!!.filter { !it.startsWith(".") })
    }

    @Test
    fun `create refuses existing names and bad characters`() = runTest {
        ops.createFolder(root, "Новая папка")
        assertTrue(File(root, "Новая папка").isDirectory)
        assertTrue(runCatching { ops.createFolder(root, "Новая папка") }.isFailure)
        assertTrue(runCatching { ops.createFile(root, "a:b.txt") }.isFailure)
        ops.createFile(root, "notes.txt")
        assertEquals(0, File(root, "notes.txt").length())
    }

    @Test
    fun `duplicate makes a named copy of folders`() = runTest {
        file("box/a.txt", "a")
        val s = ops.duplicate(listOf(p("box")), SilentControl())
        assertEquals(p("box (копия)"), s.transfers.single().to)
        assertEquals("a", File(root, "box (копия)/a.txt").readText())
    }

    @Test
    fun `permanent delete removes trees and reports progress`() = runTest {
        file("t/a/b/c.txt"); file("t/d.txt")
        val ctl = SilentControl()
        ops.delete(listOf(p("t")), ctl)
        assertFalse(File(root, "t").exists())
        assertEquals(5, ctl.last.totalItems)
        assertEquals(OpPhase.RUNNING, ctl.last.phase)
    }

    @Test
    fun `local stat sees directories and missing files`() {
        dir("d"); file("f.txt", "12345")
        assertTrue(vfs.stat(p("d"))!!.isDirectory)
        assertEquals(5, vfs.stat(p("f.txt"))!!.sizeBytes)
        assertNull(vfs.stat(p("nope")))
        assertEquals(setOf("d", "f.txt"), vfs.list(root).map { it.name }.toSet())
    }

    @Test
    fun `volume roots`() {
        assertEquals("/storage/emulated/0", Volumes.rootOf("/storage/emulated/0/DCIM/a.jpg"))
        assertEquals("/storage/1A2B-3C4D", Volumes.rootOf("/storage/1A2B-3C4D/Music"))
        assertNull(Volumes.rootOf("/data/local/tmp"))
        assertNull(Volumes.rootOf("/storage/self/primary"))
    }
}
