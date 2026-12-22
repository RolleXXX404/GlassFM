package app.glassfm.core.archive

import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream

class ArchiveBufferInvariantTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun files() = listOf(70_000, 1, 0, 65_536, 3).mapIndexed { i, length ->
        File(tmp.root, "$i.bin").apply { writeBytes(ByteArray(length) { (it + i).toByte() }) }
    }

    @Test
    fun `one buffer per compression run and none shared between runs`() = runTest {
        val local = LocalVfs()
        val seen = mutableSetOf<ByteArray>()
        val v = object : Vfs by local {
            override fun openRead(path: String) = object : FilterInputStream(local.openRead(path)) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    seen += b
                    return super.read(b, off, len)
                }
            }
        }
        val ops = ArchiveOperations(VfsResolver { v }, tmp.newFolder())
        val sources = files()
        val previous = mutableSetOf<ByteArray>()
        repeat(2) { pass ->
            val dest = File(tmp.root, "$pass.zip")
            ops.compress(sources.map { it.path }, dest.path, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, SilentControl())
            assertEquals(1, seen.size)
            assertTrue(previous.add(seen.single()))
            seen.clear()
        }
    }

    @Test
    fun `a reader reuses one private block without copying the tail of the previous entry`() = runTest {
        val local = LocalVfs()
        val ops = ArchiveOperations(VfsResolver { local }, tmp.newFolder())
        val sources = files()
        val previous = mutableSetOf<ByteArray>()
        for ((i, format) in listOf(ArchiveFormat.ZIP, ArchiveFormat.TAR, ArchiveFormat.SEVEN_Z, ArchiveFormat.ZIP).withIndex()) {
            val password = if (i == 3) "пример" else null
            val dest = File(tmp.root, "$i${format.extension}")
            ops.compress(sources.map { it.path }, dest.path, format, CompressionLevel.STORE, password, SilentControl())
            val seen = mutableSetOf<ByteArray>()
            val names = mutableListOf<String>()
            ArchiveReader.open(dest, format, password).use { session ->
                session.forEach({ !it.isDirectory }) { entry, data ->
                    val out = object : ByteArrayOutputStream() {
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            seen += b
                            super.write(b, off, len)
                        }
                    }
                    data.copyChecked(entry, out) {}
                    names += entry.name
                    assertArrayEquals(File(tmp.root, entry.name).readBytes(), out.toByteArray())
                }
            }
            assertEquals(sources.map { it.name }, names)
            assertEquals(format.name, 1, seen.size)
            assertTrue(previous.add(seen.single()))
        }
    }
}
