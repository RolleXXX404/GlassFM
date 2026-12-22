package app.glassfm.core.fs

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

class CopyBufferInvariantTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `one buffer per operation across all files and verification passes`() = runTest {
        val blockSize = 256 * 1024
        val sizes = listOf(0, 3, blockSize - 1, blockSize, blockSize + 1, 25, 2 * blockSize + 5, 1)
        val roots = List(3) { tmp.newFolder() }
        val sources = roots.mapIndexed { index, root ->
            val src = File(root, "src").apply { mkdir() }
            File(root, "out").mkdir()
            sizes.mapIndexed { i, size ->
                File(src, "$i.bin").apply { writeBytes(Random(index * 31 + i).nextBytes(size)) }
            }
        }
        // ByteArray сравнивается по ссылке. Учитываем и чтение временного файла для CRC.
        val seen = roots.map { ConcurrentHashMap.newKeySet<ByteArray>() }
        val local = LocalVfs()
        val io = object : Vfs by local {
            override fun openRead(path: String): InputStream {
                val index = roots.indexOfFirst { path.startsWith(it.path + "/") }
                return object : FilterInputStream(local.openRead(path)) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        seen[index].add(b)
                        return super.read(b, off, minOf(len, 8191))
                    }
                }
            }
        }
        val resolver = VfsResolver { io }
        val engine = FileOperations(resolver, TrashStore(resolver, { emptyList() })) { true }
        roots.mapIndexed { index, root ->
            async {
                val destination = File(root, "out")
                val files = sources[index]
                val result = engine.copy(files.map { it.path }, destination.path, SilentControl())
                assertTrue(result.errors.toString(), result.errors.isEmpty())
                assertEquals(files.size, result.transfers.size)
                for (file in files) {
                    assertArrayEquals(file.readBytes(), File(destination, file.name).readBytes())
                }
            }
        }.awaitAll()
        for (buffers in seen) {
            assertEquals(1, buffers.size)
            assertEquals(blockSize, buffers.single().size)
        }
        for (i in seen.indices) for (j in 0 until i) assertNotSame(seen[i].single(), seen[j].single())
    }
}
