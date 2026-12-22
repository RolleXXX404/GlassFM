package app.glassfm.core.fs

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.OutputStream

class ByteCountTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `mixed sizes keep the known space check and use item progress in both input orders`() = runTest {
        val local = LocalVfs()
        val known = tmp.newFile("a").apply { writeText("12345") }
        val unknown = tmp.newFile("b").apply { writeText("1234567") }
        var free = 4L
        val v = object : Vfs by local {
            override fun stat(path: String) = local.stat(path)?.let {
                if (path == unknown.path) it.copy(sizeKnown = false, sizeBytes = 0) else it
            }
            override fun freeSpace(path: String) = free
        }
        val resolver = VfsResolver { v }
        val ops = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
        val paths = listOf(known.path, unknown.path)
        for (order in listOf(paths, paths.reversed())) {
            val out = tmp.newFolder()
            free = 4L
            assertTrue(runCatching { ops.copy(order, out.path, SilentControl()) }.exceptionOrNull() is NoSpaceException)
            assertTrue(out.list()!!.isEmpty())
            free = 100L
            val ctl = SilentControl()
            val summary = ops.copy(order, out.path, ctl)
            assertTrue(summary.errors.toString(), summary.errors.isEmpty())
            assertEquals(0L, ctl.last.totalBytes)
            assertEquals(12L, ctl.last.doneBytes)
            assertEquals("2 из 2", ctl.last.amountLabel())
        }
    }

    @Test
    fun `overflow from a listing cannot disable free space preflight`() = runTest {
        val v = LocalVfs()
        val a = tmp.newFile("a")
        val b = tmp.newFile("b")
        val out = tmp.newFolder()
        var writes = 0
        val sizes = object : Vfs by v {
            override fun stat(path: String) = when (path) {
                a.path -> v.stat(path)!!.copy(sizeBytes = Long.MAX_VALUE)
                b.path -> v.stat(path)!!.copy(sizeBytes = 1L)
                else -> v.stat(path)
            }
            override fun openWrite(path: String, size: Long): OutputStream {
                writes++
                return v.openWrite(path, size)
            }
        }
        val resolver = VfsResolver { sizes }
        val ops = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
        for (paths in listOf(listOf(a.path, b.path), listOf(b.path, a.path))) {
            val result = runCatching { ops.copy(paths, out.path, SilentControl()) }
            assertTrue(result.exceptionOrNull() is IOException)
            assertEquals(0, writes)
            assertTrue(out.list()!!.isEmpty())
        }
    }
}
