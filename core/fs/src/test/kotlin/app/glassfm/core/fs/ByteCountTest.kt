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
