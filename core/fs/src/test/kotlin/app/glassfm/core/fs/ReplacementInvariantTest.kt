package app.glassfm.core.fs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Перенос между томами, где на месте папки файл или наоборот. */
class ReplacementInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()
    private val replace = Answer(Choice.REPLACE)

    private fun prepare(directory: Boolean): Pair<File, File> {
        val src = File(tmp.newFolder(), "объект")
        val dst = File(tmp.newFolder(), src.name)
        val tree = if (directory) src else dst
        val file = if (directory) dst else src
        File(tree, "внутри").mkdirs()
        File(tree, "a").writeText("А")
        File(tree, "внутри/b").writeText("Б")
        File(tree, "внутри/c").writeText("В")
        file.writeText("файл")
        return src to dst
    }

    private fun snapshot(parent: File) = parent.walkTopDown().drop(1).associate {
        it.relativeTo(parent).path to if (it.isDirectory) null else it.readText()
    }

    private fun engine(v: Vfs): FileOperations {
        val cross = object : Vfs by v {
            override fun canRename(from: String, to: String) = false
        }
        val resolver = VfsResolver { cross }
        return FileOperations(resolver, TrashStore(resolver, { emptyList() }))
    }

    @Test
    fun `every failed read or cancellation leaves both originals intact`() = runTest {
        for (cancel in listOf(false, true)) for (at in 3 downTo 1) {
            val (src, dst) = prepare(directory = true)
            val original = snapshot(src.parentFile)
            val old = snapshot(dst.parentFile)
            var reads = 0
            val failing = object : Vfs by local {
                override fun openRead(path: String): InputStream {
                    if (++reads == at) {
                        if (cancel) throw CancellationException("стоп")
                        throw IOException("сбой")
                    }
                    return local.openRead(path)
                }
            }
            val result = runCatching { engine(failing).move(listOf(src.path), dst.parent, SilentControl(replace)) }
            assertEquals("чтение $at", original, snapshot(src.parentFile))
            assertEquals(old, snapshot(dst.parentFile))
            if (cancel) {
                assertTrue(result.exceptionOrNull() is CancellationException)
            } else {
                assertTrue(result.getOrThrow().errors.isNotEmpty())
                assertTrue(result.getOrThrow().transfers.isEmpty())
            }
        }
    }

    @Test
    fun `old version remains visible throughout the copy and source survives until publication`() = runTest {
        for (directory in listOf(true, false)) {
            val (src, dst) = prepare(directory)
            val original = snapshot(src.parentFile)
            val old = snapshot(dst)
            val watching = object : Vfs by local {
                override fun openRead(path: String): InputStream {
                    assertEquals(original, snapshot(src.parentFile))
                    assertEquals(!directory, dst.isDirectory)
                    if (directory) assertEquals("файл", dst.readText()) else assertEquals(old, snapshot(dst))
                    return local.openRead(path)
                }

                override fun delete(path: String) {
                    if (path == src.path || path.startsWith(src.path + "/")) {
                        assertEquals(original, snapshot(dst.parentFile).filterKeys { it.startsWith(dst.name) })
                    }
                    local.delete(path)
                }
            }
            val result = engine(watching).move(listOf(src.path), dst.parent, SilentControl(replace))
            assertTrue(result.errors.toString(), result.errors.isEmpty())
            assertEquals(listOf(Transfer(src.path, dst.path)), result.transfers)
            assertEquals(original, snapshot(dst.parentFile))
            assertFalse(src.exists())
        }
    }

    @Test
    fun `a failure at each rename before publication restores the old names and contents`() = runTest {
        for (directory in listOf(true, false)) {
            var steps = 0
            val counting = object : Vfs by local {
                override fun rename(from: String, to: String) {
                    steps++
                    local.rename(from, to)
                }
            }
            val (source, target) = prepare(directory)
            val ok = engine(counting).move(listOf(source.path), target.parent, SilentControl(replace))
            assertTrue(ok.errors.toString(), ok.errors.isEmpty())
            assertTrue(steps >= 2)
            for (at in 1..steps) {
                val (src, dst) = prepare(directory)
                val original = snapshot(src.parentFile)
                val old = snapshot(dst.parentFile)
                var call = 0
                val failing = object : Vfs by local {
                    override fun rename(from: String, to: String) {
                        if (++call == at) throw IOException("сбой")
                        local.rename(from, to)
                    }
                }
                val result = engine(failing).move(listOf(src.path), dst.parent, SilentControl(replace))
                assertTrue("шаг $at", result.errors.isNotEmpty())
                assertTrue(result.transfers.isEmpty())
                assertEquals("источник, шаг $at", original, snapshot(src.parentFile))
                assertEquals("назначение, шаг $at", old, snapshot(dst.parentFile))
            }
        }
    }

    @Test
    fun `cancelling the actual job still cleans its staging directory`() = runTest {
        val (src, dst) = prepare(directory = true)
        val original = snapshot(src.parentFile)
        val old = snapshot(dst.parentFile)
        lateinit var job: Job
        var reads = 0
        val cancelling = object : Vfs by local {
            override fun openRead(path: String): InputStream {
                if (++reads == 2) job.cancel()
                return local.openRead(path)
            }
        }
        val operation = async { engine(cancelling).move(listOf(src.path), dst.parent, SilentControl(replace)) }
        job = operation
        operation.join()
        assertTrue(operation.isCancelled)
        assertEquals(original, snapshot(src.parentFile))
        assertEquals(old, snapshot(dst.parentFile))
    }

    @Test
    fun `new source child survives a recursive server delete`() = runTest {
        val (src, dst) = prepare(directory = true)
        val original = snapshot(src.parentFile)
        val arrival = File(src, "новый")
        val changing = object : Vfs by local {
            override fun rename(from: String, to: String) {
                local.rename(from, to)
                if (to == dst.path) arrival.writeText("после копирования")
            }

            override fun delete(path: String) {
                if (path == src.path) src.deleteRecursively() else local.delete(path)
            }
        }
        val result = engine(changing).move(listOf(src.path), dst.parent, SilentControl(replace))
        assertTrue(result.errors.isNotEmpty())
        assertEquals("после копирования", arrival.readText())
        assertEquals(original, snapshot(dst.parentFile))
    }

    @Test
    fun `a skipped file survives merging on a recursive server`() = runTest {
        val src = File(tmp.newFolder(), "box").apply { mkdir() }
        val dst = File(tmp.newFolder(), "box").apply { mkdir() }
        val skipped = File(src, "общий").apply { writeText("оригинал") }
        File(dst, skipped.name).writeText("прежний")
        File(src, "ещё").writeText("копия")
        val server = object : Vfs by local {
            override fun delete(path: String) {
                if (path == src.path) src.deleteRecursively() else local.delete(path)
            }
        }
        val control = object : OpControl by SilentControl() {
            override suspend fun ask(prompt: Prompt) =
                if ((prompt as Prompt.Conflict).source.isDirectory) replace else Answer(Choice.SKIP)
        }
        val result = engine(server).move(listOf(src.path), dst.parent, control)
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertEquals(1L, result.skipped)
        assertEquals("оригинал", skipped.readText())
        assertEquals("прежний", File(dst, skipped.name).readText())
        assertEquals("копия", File(dst, "ещё").readText())
    }

    @Test
    fun `same volume moves still rename the object without reading it`() = runTest {
        val renameOnly = object : Vfs by local {
            override fun openRead(path: String): InputStream = error("поток открывать не нужно")
        }
        val resolver = VfsResolver { renameOnly }
        val ops = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
        for (directory in listOf(true, false)) {
            val (src, dst) = prepare(directory)
            val original = snapshot(src.parentFile)
            val result = ops.move(listOf(src.path), dst.parent, SilentControl(replace))
            assertTrue(result.errors.toString(), result.errors.isEmpty())
            assertEquals(original, snapshot(dst.parentFile))
            assertFalse(src.exists())
        }
    }

    @Test
    fun `a deletion failure after publication cannot undo copied data`() = runTest {
        val (src, dst) = prepare(directory = true)
        val original = snapshot(src.parentFile)
        val refuse = File(src, "внутри/b")
        val failing = object : Vfs by local {
            override fun delete(path: String) {
                if (path == refuse.path) throw IOException("нет доступа")
                local.delete(path)
            }
        }
        val result = engine(failing).move(listOf(src.path), dst.parent, SilentControl(replace))
        assertTrue(result.errors.isNotEmpty())
        assertEquals("Б", refuse.readText())
        assertEquals(original, snapshot(dst.parentFile))
    }
}
