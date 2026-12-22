package app.glassfm.core.fs

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

class ReadCacheInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()

    @Test
    fun `short and excessive streams cannot publish a copy or report completion`() {
        val root = tmp.newFolder()
        val src = tmp.newFile().apply { writeText("data") }
        val cache = ReadCache(root)
        for (text in listOf("", "dat", "extra")) {
            val stream = object : Vfs by local {
                override fun openRead(path: String) = ByteArrayInputStream(text.toByteArray())
            }
            val progress = mutableListOf<Float>()
            assertThrows(IOException::class.java) {
                cache.get(stream, src.path, progress = { progress.add(it) })
            }
            assertTrue(progress.all { it < 1f })
            assertTrue(root.walk().none { it.isFile })
        }
    }

    @Test
    fun `an unknown length or timestamp is not an empty or reusable version`() {
        val src = tmp.newFile()
        val cache = ReadCache(tmp.newFolder())
        for (known in listOf(false, true)) {
            var opened = 0
            val remote = object : Vfs by local {
                override fun stat(path: String) = local.stat(path)?.copy(sizeKnown = known, modifiedMs = if (known) 0 else 10)
                override fun openRead(path: String) = ByteArrayInputStream(
                    if (known || opened++ == 0) byteArrayOf() else "новый".toByteArray(),
                )
            }
            val first = cache.get(remote, src.path)
            val second = cache.get(remote, src.path)
            assertNotEquals(first, second)
            assertEquals("", first.readText())
            assertEquals(if (known) "" else "новый", second.readText())
        }
    }

    @Test
    fun `a changed source and cancellation between blocks leave no cache files`() {
        for (cancel in listOf(false, true)) {
            val root = tmp.newFolder()
            val src = tmp.newFile().apply { writeBytes(ByteArray(200_000)) }
            var changed = false
            val job = runCatching {
                ReadCache(root).get(
                    local, src.path, progress = { progress ->
                        if (!changed && progress > 0) {
                            changed = true
                            if (!cancel) src.setLastModified(src.lastModified() - 10_000)
                        }
                    }, checkpoint = { if (cancel && changed) throw CancellationException() },
                )
            }
            if (cancel) assertTrue(job.exceptionOrNull() is CancellationException)
            else assertTrue(job.exceptionOrNull() is IOException)
            assertTrue(root.walk().none { it.isFile })
        }
    }

    @Test
    fun `repeated reads of a known version reuse only a complete regular file`() {
        val src = File(tmp.newFolder(), "д".repeat(118) + ".txt").apply { writeBytes(ByteArray(900_000) { 55 }) }
        val root = tmp.newFolder()
        val cache = ReadCache(root)
        var reads = 0
        val remote = object : Vfs by local {
            override fun openRead(path: String) = local.openRead(path).also { reads++ }
        }
        val progress = mutableListOf<Float>()
        val first = cache.get(remote, src.path, progress = { progress += it })
        assertEquals(src.name, first.name)
        assertTrue(first.readBytes().contentEquals(src.readBytes()))
        assertEquals(1f, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
        assertEquals(first, cache.get(remote, src.path))
        assertEquals(1, reads)
        first.writeText("обрыв")
        assertTrue(cache.get(remote, src.path).readBytes().contentEquals(src.readBytes()))
        assertEquals(2, reads)
        val outside = tmp.newFile().apply { writeBytes(ByteArray(900_000)) }
        assertTrue(first.delete())
        Files.createSymbolicLink(first.toPath(), outside.toPath())
        assertThrows(IOException::class.java) { cache.get(remote, src.path) }
        assertTrue(outside.readBytes().all { it == 0.toByte() })
    }

    @Test
    fun `a different local file with identical length and timestamp has its own cache entry`() {
        val src = tmp.newFile().apply { writeText("one") }
        val cache = ReadCache(tmp.newFolder())
        val first = cache.get(local, src.path)
        val replacement = tmp.newFile().apply { writeText("two"); setLastModified(src.lastModified()) }
        Files.move(replacement.toPath(), src.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        val second = cache.get(local, src.path)
        assertNotEquals(first, second)
        assertEquals("one", first.readText())
        assertEquals("two", second.readText())
    }

    @Test
    fun `inconsistent names and stalled streams cannot publish data`() {
        val src = tmp.newFile()
        val root = tmp.newFolder()
        val cache = ReadCache(root)
        for (name in listOf("../другой", "другой", ".", "..", src.name)) {
            val v = object : Vfs by local {
                override fun stat(path: String) = local.stat(path)?.copy(name = name)
                override fun openRead(path: String) = object : java.io.InputStream() {
                    override fun read(): Int = error("не посимвольно")
                    override fun read(b: ByteArray, off: Int, len: Int): Int = 0
                }
            }
            assertThrows(IOException::class.java) { cache.get(v, src.path) }
            assertTrue(root.walk().none { it.isFile })
        }
    }

    @Test
    fun `a staging file replaced with a link cannot be handed to the viewer`() {
        val root = tmp.newFolder()
        val src = tmp.newFile().apply { writeText("one") }
        val other = tmp.newFile().apply { writeText("two") }
        assertThrows(IOException::class.java) {
            ReadCache(root).materialize(local.readVersion(src.path), src.name, 3, {}) { out ->
                out.write(src.readBytes())
                val stage = root.walk().single { it.isFile }
                assertTrue(stage.delete())
                Files.createSymbolicLink(stage.toPath(), other.toPath())
            }
        }
        assertEquals("two", other.readText())
        assertTrue(root.walk().none { it.isFile })
    }

    @Test
    fun `a linked subdirectory or cache root cannot redirect writes or cleanup`() {
        val outside = tmp.newFolder()
        val src = tmp.newFile().apply { writeText("файл") }
        val precious = File(outside, "важное").apply { writeText("сохранить"); setLastModified(1) }
        val root = tmp.newFolder()
        val cache = ReadCache(root)
        val copy = cache.get(local, src.path)
        assertTrue(copy.delete())
        val dir = copy.parentFile
        assertTrue(dir.delete())
        Files.createSymbolicLink(dir.toPath(), outside.toPath())
        assertThrows(IOException::class.java) { cache.get(local, src.path) }
        val alias = File(tmp.newFolder(), "open")
        Files.createSymbolicLink(alias.toPath(), outside.toPath())
        assertThrows(IOException::class.java) { ReadCache(alias).get(local, src.path) }
        CacheJanitor.sweep(listOf(root, alias))
        assertEquals("сохранить", precious.readText())
        assertEquals(listOf(precious.name), outside.list()!!.toList())
        assertFalse(File(outside, src.name).exists())
    }
}
