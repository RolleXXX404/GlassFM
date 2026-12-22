package app.glassfm.core.fs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.IOException

class ImportInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()
    private fun ops(v: Vfs = local, verified: Boolean = false): FileOperations {
        val resolver = VfsResolver { v }
        return FileOperations(resolver, TrashStore(resolver, { emptyList() }), verify = { verified })
    }

    private fun item(name: String, text: String, size: Long? = text.toByteArray().size.toLong()) =
        IncomingFile(name, size) { ByteArrayInputStream(text.toByteArray()) }

    @Test
    fun `a profile prefix cannot make our own provider external`() {
        val pkg = "app.glassfm"
        for (own in listOf(pkg, "$pkg.fileprovider", "user@$pkg.fileprovider", "10@$pkg.fileprovider", "0@APP.GLASSFM.fileprovider", null, "")) {
            assertNull(IncomingFile.externalProvider("content", own, pkg))
        }
        assertNull(IncomingFile.externalProvider("file", "provider", pkg))
        assertEquals("org.test.share", IncomingFile.externalProvider("content", "10@org.test.share", pkg))
        assertEquals("org.test.share", IncomingFile.externalProvider("content", "org.test.share", pkg))
    }

    @Test
    fun `declared length and free space are checked before accepting a new file`() = runTest {
        val dest = tmp.newFolder()
        val v = object : Vfs by local { override fun freeSpace(path: String) = 2L }
        var opened = false
        val huge = IncomingFile("a", Long.MAX_VALUE) { opened = true; ByteArrayInputStream(byteArrayOf()) }
        for (items in listOf(listOf(huge), listOf(item("b", "b"), huge), listOf(item("unknown", "b", null), huge))) {
            val result = runCatching { ops(v).importFiles(items, dest.path, SilentControl()) }
            assertTrue(result.exceptionOrNull() is IOException)
        }
        assertFalse(opened)
        assertTrue(dest.list()!!.isEmpty())
    }

    @Test
    fun `short long and stalled inputs leave no part and do not hide a later success`() = runTest {
        val dest = tmp.newFolder()
        val incoming = listOf(
            item("short", "a", 2), item("long", "ab", 1),
            IncomingFile("zero", null) { object : ByteArrayInputStream("a".toByteArray()) {
                private var once = true
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (once) { once = false; return 0 }
                    return super.read(b, off, len)
                }
            } },
            item("ok", "данные", null),
        )
        val ctl = SilentControl()
        val result = ops().importFiles(incoming, dest.path, ctl)
        assertEquals(3, result.errors.size)
        assertEquals(listOf("ok"), dest.list()!!.toList())
        assertEquals("данные", File(dest, "ok").readText())
        assertEquals(listOf(File(dest, "ok").path), result.created)
        assertEquals(0L, ctl.last.totalBytes)
    }

    @Test
    fun `unsafe display names stay inside the destination and duplicate names keep all contents`() = runTest {
        val dest = tmp.newFolder()
        val outside = File(dest.parentFile, "a.txt").apply { writeText("вне") }
        File(dest, "a.txt").writeText("старый")
        val names = listOf("../a.txt", "..", "a.txt", "a.txt", "a/../b", "сюда\u0000.txt")
        val incoming = names.mapIndexed { i, name -> item(name, i.toString()) }
        val result = ops(verified = true).importFiles(incoming, dest.path, SilentControl())
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertEquals("вне", outside.readText())
        assertEquals("старый", File(dest, "a.txt").readText())
        assertEquals(names.indices.map { it.toString() }, result.created.map { File(it).readText() })
        assertTrue(result.created.all { File(it).parentFile == dest })
    }

    @Test
    fun `an already positioned descriptor starts at the provider offset`() = runTest {
        val src = tmp.newFile().apply { writeText("prefix-data") }
        val dest = tmp.newFolder()
        val file = IncomingFile("получено", 4) { src.inputStream().apply { skip(7) } }
        val result = ops().importFiles(listOf(file), dest.path, SilentControl())
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertEquals("data", File(result.created.single()).readText())
    }

    @Test
    fun `another file appearing during import cannot be overwritten`() = runTest {
        val dest = tmp.newFolder()
        val target = File(dest, "a")
        val incoming = IncomingFile("a", 3) {
            target.writeText("занято")
            ByteArrayInputStream("new".toByteArray())
        }
        val result = ops().importFiles(listOf(incoming), dest.path, SilentControl())
        assertTrue(result.errors.isNotEmpty())
        assertTrue(result.created.isEmpty())
        assertEquals("занято", target.readText())
        assertEquals(listOf("a"), dest.list()!!.toList())
    }

    @Test
    fun `a cancelled read and a corrupt destination never become visible as the imported file`() = runTest {
        val dest = tmp.newFolder()
        val cancelled = IncomingFile("a", null) { object : InputStream() {
            override fun read(): Int = throw CancellationException("стоп")
        } }
        val result = runCatching { ops().importFiles(listOf(cancelled), dest.path, SilentControl()) }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertTrue(dest.list()!!.isEmpty())
        val bytes = object : Vfs by local {
            override fun openWrite(path: String, size: Long) = object : FilterOutputStream(local.openWrite(path, size)) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(ByteArray(len))
            }
        }
        val failed = ops(bytes, verified = true).importFiles(listOf(item("a", "исходник")), dest.path, SilentControl())
        assertEquals(1, failed.errors.size)
        assertTrue(dest.list()!!.isEmpty())
    }
}
