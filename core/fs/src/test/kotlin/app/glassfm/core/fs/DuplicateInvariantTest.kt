package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

class DuplicateInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root get() = tmp.root.path
    private val local = LocalVfs(trashRootFor = { if (Paths.isSameOrInside(it, root)) root else null })
    private val resolver = VfsResolver { local }
    private val trash = TrashStore(resolver, { listOf(root) })
    private val ops = FileOperations(resolver, trash)

    private fun file(path: String, data: String = "одно содержимое", time: Long = 1_715_000_000_000L): File =
        File(root, path).apply { parentFile.mkdirs(); writeText(data); check(setLastModified(time)) }

    @Test
    fun `the oldest copy stays and selection is independent of traversal order and aliases`() = runBlocking {
        val keep = file("z/первый", time = 1_610_000_000_000L)
        val a = file("a/копия")
        val b = file("b/копия")
        file("c/копия", "другое")
        file(".hidden"); file(".cache/файл"); file("Android/data/файл"); file("Android/OBB/файл")
        file("empty", ""); file("empty2", "")
        Files.createSymbolicLink(File(root, "линк").toPath(), a.toPath())
        Files.createSymbolicLink(File(root, "цикл").toPath(), tmp.root.toPath())
        Files.createLink(File(root, "другое имя").toPath(), b.toPath())
        val result = ops.findDuplicates(root)
        assertFalse(result.truncated)
        assertEquals(keep.path, result.groups.single().keep.path)
        assertEquals(listOf(a.path, b.path), result.groups.single().copies.map { it.path })
        assertEquals(2 * keep.length(), result.duplicateBytes)
        val reversed = object : Vfs by local {
            override suspend fun listForDisplay(path: String, countChildren: Boolean) = local.list(path).reversed()
        }
        assertEquals(result.groups, DuplicateFinder(reversed).find(root) {}.groups)
        assertTrue(runCatching { ops.findDuplicates(File(root, "цикл").path) }.exceptionOrNull() is IOException)
    }

    @Test
    fun `unique sizes require no file reads and different prefixes skip the rest`() = runBlocking {
        file("один", "a".repeat(90_000))
        file("два", "b".repeat(90_000))
        file("одинаковое начало 1", "x".repeat(130_000) + "a")
        file("одинаковое начало 2", "x".repeat(130_000) + "b")
        file("уникальный", "u".repeat(150_000))
        val opened = mutableListOf<String>()
        val counting = object : Vfs by local {
            override fun openRead(path: String): InputStream {
                opened += Paths.name(path)
                return local.openRead(path)
            }
        }
        val report = DuplicateFinder(counting).find(root) {}
        assertTrue(report.groups.isEmpty())
        assertFalse("уникальный" in opened)
        assertEquals(6, opened.size)
        assertEquals(4L * 8192 + 2 * 130_001, report.progress.readBytes)
        assertEquals(5, report.progress.files)
    }

    @Test
    fun `nothing moves unless every requested path is a duplicate from this report`() = runBlocking {
        val keep = file("a")
        val b = file("b")
        val other = file("c", "другое")
        val report = ops.findDuplicates(root)
        for (invalid in listOf(keep.path, other.path, "/другой")) {
            val result = runCatching { ops.trashCopies(report, listOf(b.path, invalid), SilentControl()) }
            assertTrue(result.exceptionOrNull() is IOException)
            assertTrue(keep.exists() && b.exists() && other.exists())
        }
        val ctl = SilentControl()
        val moved = ops.trashCopies(report, listOf(b.path, b.path), ctl)
        assertEquals(1, moved.trashed.size)
        assertTrue(ctl.prompts.isEmpty())
        assertTrue(keep.exists() && !b.exists())
        val restored = ops.restore(moved.trashed.map { it.trashedPath }, SilentControl())
        assertTrue(restored.errors.isEmpty())
        assertArrayEquals(keep.readBytes(), b.readBytes())
    }

    @Test
    fun `a rewrite of the keeper either copy or both invalidates the plan despite unchanged metadata`() = runBlocking {
        for (change in 1..3) {
            val keep = file("test$change/a", "ABCD")
            val copy = file("test$change/b", "ABCD")
            val report = ops.findDuplicates(keep.parent!!)
            for ((bit, f) in listOf(1 to keep, 2 to copy)) if (change and bit != 0) {
                val time = f.lastModified()
                f.writeText("EFGH")
                assertTrue(f.setLastModified(time))
            }
            val result = ops.trashCopies(report, listOf(copy.path), SilentControl())
            assertTrue(result.errors.isNotEmpty())
            assertTrue(result.trashed.isEmpty() && keep.exists() && copy.exists())
        }
        assertTrue(trash.list().isEmpty())
    }

    @Test
    fun `replacement and missing keeper leave the requested copy alone`() = runBlocking {
        val keep = file("a")
        val copy = file("b")
        val report = ops.findDuplicates(root)
        val fresh = file("другая")
        Files.move(copy.toPath(), File(root, "бывшая").toPath())
        Files.move(fresh.toPath(), copy.toPath())
        assertTrue(ops.trashCopies(report, setOf(copy.path), SilentControl()).errors.isNotEmpty())
        val second = ops.findDuplicates(root)
        assertTrue(keep.delete())
        assertTrue(ops.trashCopies(second, setOf(copy.path), SilentControl()).errors.isNotEmpty())
        assertTrue(copy.exists())
    }

    @Test
    fun `unavailable trash never falls back to permanent deletion and keeps no allow all answer`() = runBlocking {
        val keep = file("a")
        val copy = file("b")
        val report = ops.findDuplicates(root)
        file(TrashStore.DIR, "мешает созданию корзины")
        val ctl = SilentControl(Answer(Choice.DELETE))
        val result = ops.trashCopies(report, listOf(copy.path), ctl)
        assertTrue(result.errors.isNotEmpty())
        assertTrue(result.trashed.isEmpty() && ctl.prompts.isEmpty())
        assertTrue(keep.exists() && copy.exists())
    }

    @Test
    fun `a changed keeper during trash reservation rejects the move and leaves no reservation`() = runBlocking {
        val keep = file("a")
        val copy = file("b")
        val report = ops.findDuplicates(root)
        val delayed = object : Vfs by local {
            override fun createFile(path: String) {
                local.createFile(path)
                if (path.endsWith(".trashinfo")) keep.appendText("добавление")
            }
        }
        val checked = TrashStore(VfsResolver { delayed }, { listOf(root) })
        val result = FileOperations(resolver, checked).trashCopies(report, listOf(copy.path), SilentControl())
        assertTrue(result.errors.isNotEmpty())
        assertTrue(result.trashed.isEmpty() && copy.exists())
        assertTrue(File(root, "${TrashStore.DIR}/info").list()!!.isEmpty())
    }

    @Test
    fun `a failing stream cannot become an empty match and cancellation is not a read error`() = runBlocking {
        val a = file("a")
        file("b")
        file("c")
        var abort = false
        val failing = object : Vfs by local {
            override fun openRead(path: String): InputStream {
                if (path == a.path) {
                    if (abort) throw CancellationException("отменено")
                    return byteArrayOf(42).inputStream()
                }
                return local.openRead(path)
            }
        }
        val report = DuplicateFinder(failing).find(root) {}
        assertEquals(1, report.skipped)
        assertEquals("b", report.groups.single().keep.name)
        assertEquals("c", report.groups.single().copies.single().name)
        abort = true
        assertTrue(runCatching { DuplicateFinder(failing).find(root) {} }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun `limits and cancellation are explicit and a partial scan cannot move any files`() = runBlocking {
        repeat(5) { file("файл$it") }
        val limited = DuplicateFinder(local, maxCopies = 2).find(root) {}
        assertTrue(limited.truncated)
        assertEquals(2, limited.groups.single().copies.size)
        assertTrue(DuplicateFinder(local, budget = 1).find(root) {}.truncated)
        val entered = AtomicBoolean()
        val job = launch {
            val current = currentCoroutineContext().job
            DuplicateFinder(local).find(root) {
                entered.set(true)
                current.cancel()
            }
        }
        job.join()
        assertTrue(entered.get() && job.isCancelled)
        assertEquals(5, tmp.root.list()!!.size)
        assertTrue(trash.list().isEmpty())
    }
}
