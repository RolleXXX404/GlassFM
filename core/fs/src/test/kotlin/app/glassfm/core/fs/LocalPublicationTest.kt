package app.glassfm.core.fs

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class LocalPublicationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val v = LocalVfs()

    @Test
    fun `readers see the old or the complete new file and an open reader keeps its version`() {
        val old = ByteArray(4096) { 1 }
        val new = ByteArray(8197) { 2 }
        val target = tmp.newFile().apply { writeBytes(old) }
        val active = AtomicBoolean(true)
        val ready = CountDownLatch(1)
        val sawNew = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val reader = pool.submit<Int> {
                var reads = 0
                do {
                    val bytes = v.openRead(target.path).use { it.readBytes() }
                    if (bytes.contentEquals(new)) sawNew.countDown() else assertArrayEquals(old, bytes)
                    reads++
                    ready.countDown()
                } while (active.get())
                reads
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            v.openRead(target.path).use { opened ->
                repeat(41) { i ->
                    val temp = File(partName(target.path)).apply { writeBytes(if (i % 2 == 0) new else old) }
                    v.swapIn(temp.path, target.path)
                    assertFalse(temp.exists())
                }
                assertArrayEquals(old, opened.readBytes())
            }
            assertTrue(sawNew.await(5, TimeUnit.SECONDS))
            active.set(false)
            assertTrue(reader.get(5, TimeUnit.SECONDS) > 1)
            assertArrayEquals(new, target.readBytes())
            assertEquals(listOf(target.name), tmp.root.list()!!.toList())
        } finally {
            active.set(false)
            pool.shutdownNow()
        }
    }

    @Test
    fun `temporary names fit a component even for 255 byte targets`() {
        for (name in listOf("n".repeat(255), "я".repeat(127) + "a", "📂".repeat(63) + "txt")) {
            assertEquals(255, name.toByteArray().size)
            val temporary = File(partName(File(tmp.root, name).path))
            assertTrue(temporary.name.toByteArray().size < 255)
            assertTrue(isLeftover(temporary.name))
            assertEquals(tmp.root, temporary.parentFile)
        }
    }

    @Test
    fun `replace works when appending a backup suffix would exceed the name limit`() = runTest {
        val resolver = VfsResolver { v }
        val engine = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
        // На хосте proot открывает имена до 254 байт включительно.
        for (name in listOf("n".repeat(254), "я".repeat(127), "📂".repeat(63) + "ab")) {
            assertEquals(254, name.toByteArray().size)
            val src = File(tmp.newFolder(), name).apply { writeText("новый") }
            val dst = File(tmp.newFolder(), name).apply { writeText("старый") }
            val result = engine.copy(listOf(src.path), dst.parent, SilentControl(Answer(Choice.REPLACE)))
            assertTrue(result.errors.toString(), result.errors.isEmpty())
            assertEquals("новый", dst.readText())
            assertEquals(listOf(name), dst.parentFile.list()!!.toList())
        }
    }

    @Test
    fun `two names of one inode still complete the move`() = runTest {
        val source = tmp.newFile().apply { writeText("исходник") }
        val dir = tmp.newFolder()
        val target = File(dir, source.name)
        Files.createLink(target.toPath(), source.toPath())
        val resolver = VfsResolver { v }
        val engine = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
        val result = engine.move(listOf(source.path), dir.path, SilentControl(Answer(Choice.REPLACE)))
        assertTrue(result.errors.toString(), result.errors.isEmpty())
        assertFalse(source.exists())
        assertEquals("исходник", target.readText())
        assertEquals(listOf(target.name), dir.list()!!.toList())
    }

    @Test
    fun `fallback puts the old name back when the last step is cancelled`() {
        val target = tmp.newFile().apply { writeText("до") }
        val prepared = tmp.newFile().apply { writeText("после") }
        val cancellable = object : Vfs by v {
            override fun rename(from: String, to: String) {
                if (from == prepared.path) throw CancellationException("стоп")
                v.rename(from, to)
            }
        }
        val failure = runCatching { cancellable.swapIn(prepared.path, target.path) }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals("до", target.readText())
        assertEquals("после", prepared.readText())
        assertTrue(tmp.root.list()!!.none(::isLeftover))
    }

    @Test
    fun `a failed install preserves the target and a separate hard link`() {
        val target = tmp.newFile().apply { writeText("старый") }
        val other = File(tmp.root, "ссылка")
        Files.createLink(other.toPath(), target.toPath())
        val missing = partName(target.path)
        assertTrue(runCatching { v.swapIn(missing, target.path) }.exceptionOrNull() is IOException)
        assertEquals("старый", target.readText())
        val prepared = tmp.newFile().apply { writeText("новый") }
        v.swapIn(prepared.path, target.path)
        assertEquals("старый", other.readText())
        assertEquals("новый", target.readText())
    }
}
