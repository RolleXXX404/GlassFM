package app.glassfm.core.fs

import app.glassfm.core.model.Paths
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.nio.file.Files

class TrashMetadataInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_800_000_000_000L
    private val old = now - 60L * 86_400_000

    private fun local(root: File) = LocalVfs(trashRootFor = { root.path })
    private fun store(root: File, v: Vfs = local(root)) = TrashStore(VfsResolver { v }, { listOf(root.path) }, { now })
    private fun meta(root: File, name: String) = File(root, "${TrashStore.DIR}/info/$name.trashinfo")
    private fun item(root: File, name: String) = File(root, "${TrashStore.DIR}/files/$name")

    @Test
    fun `malformed or ambiguous metadata is never interpreted as an old deletion`() {
        val valid = TrashStore.infoText("/том/книги/a+b %😺", old)
        assertEquals("/том/книги/a+b %😺", TrashStore.parseInfo(valid)!!.originalPath)
        for (text in listOf(
            valid.replace("%2B", "%zz"), valid.replace("%2B", "%"), valid.replace("%2B", "%FF"),
            valid.replace("%2B", "%00"), valid + "Path=/другое\n", valid + "DeletionDate=2000-01-01T00:00:00\n",
            valid.replace("[Trash Info]", "[Другое]"), valid.substringBefore("DeletionDate="),
            valid.substringBefore("DeletionDate=") + "DeletionDate=2020-02-31T12:30:00\n",
            valid.trimEnd() + "мусор\n",
        )) assertNull(text, TrashStore.parseInfo(text))
    }

    @Test
    fun `auto purge relies only on a valid deletion time and origin`() {
        val root = tmp.newFolder()
        val v = local(root)
        val store = store(root, v)
        val names = listOf("нет", "обрыв", "дата", "не тот том", "новый", "старый")
        for (name in names) {
            val f = File(root, name).apply { writeText(name); check(setLastModified(old)) }
            store.moveToTrash(v.stat(f.path)!!)
        }
        check(meta(root, "нет").delete())
        meta(root, "обрыв").writeText("[Trash Info]\nPath=/x%\n")
        meta(root, "дата").writeText(TrashStore.infoText(File(root, "дата").path, old).substringBefore("DeletionDate="))
        meta(root, "не тот том").writeText(TrashStore.infoText("/другой_том/файл", old))
        meta(root, "старый").writeText(TrashStore.infoText(File(root, "старый").path, old))
        repeat(2) {
            assertEquals(names.size, store.list().size)
            assertEquals(listOf(item(root, "старый").path), store.expired(30).map { it.path })
            assertTrue(store.expired(0).isEmpty())
            for (name in names) assertEquals(name, item(root, name).readText())
        }
    }

    @Test
    fun `metadata read is bounded even when stat understates its size`() {
        val root = tmp.newFolder()
        val base = local(root)
        val src = File(root, "a").apply { writeText("a") }
        val entry = store(root, base).moveToTrash(base.stat(src.path)!!)
        var bytes = 0
        val large = object : Vfs by base {
            override fun openRead(path: String): InputStream = object : InputStream() {
                override fun read(): Int {
                    if (bytes == 1024 * 1024) return -1
                    bytes++
                    return 'x'.code
                }
            }
        }
        assertNull(store(root, large).infoFor(entry.trashedPath))
        assertTrue("прочитано $bytes байт", bytes in 1..16 * 1024 + 1)
    }

    @Test
    fun `restore never follows a link installed in an original parent`() = runTest {
        val root = tmp.newFolder()
        val outside = tmp.newFolder()
        val dir = File(root, "книги").apply { mkdir() }
        val src = File(dir, "a").apply { writeText("оригинал") }
        val v = local(root)
        val store = store(root, v)
        val entry = store.moveToTrash(v.stat(src.path)!!)
        check(dir.delete())
        Files.createSymbolicLink(dir.toPath(), outside.toPath())
        val result = FileOperations(VfsResolver { v }, store).restore(listOf(entry.trashedPath), SilentControl())
        assertTrue(result.errors.isNotEmpty())
        assertTrue(outside.list()!!.isEmpty())
        assertEquals("оригинал", File(entry.trashedPath).readText())
        assertNotNull(store.infoFor(entry.trashedPath))
    }

    @Test
    fun `linked trash directories are neither traversed nor written`() = runTest {
        for (segment in listOf("", "files", "info")) {
            val root = tmp.newFolder()
            val outside = tmp.newFolder()
            val link = File(File(root, TrashStore.DIR), segment)
            link.parentFile.mkdirs()
            Files.createSymbolicLink(link.toPath(), outside.toPath())
            val sentinel = if (segment == "") File(outside, "files/ценный") else File(outside, "ценный")
            sentinel.parentFile.mkdirs()
            sentinel.writeText("сохранить")
            val src = File(root, "a").apply { writeText("a") }
            val v = local(root)
            val store = store(root, v)
            val ops = FileOperations(VfsResolver { v }, store)
            val result = ops.moveToTrash(listOf(src.path), SilentControl())
            assertTrue(segment, result.trashed.isEmpty())
            ops.emptyTrash(SilentControl())
            assertEquals("сохранить", sentinel.readText())
            assertEquals("a", src.readText())
        }
    }

    @Test
    fun `a metadata link cannot supply an origin or a date for auto purge`() {
        val root = tmp.newFolder()
        val v = local(root)
        val store = store(root, v)
        val src = File(root, "a").apply { writeText("оригинал") }
        val entry = store.moveToTrash(v.stat(src.path)!!)
        val alias = meta(root, "a")
        check(alias.delete())
        val outside = tmp.newFile().apply { writeText(TrashStore.infoText(src.path, old)) }
        Files.createSymbolicLink(alias.toPath(), outside.toPath())
        assertNull(store.infoFor(entry.trashedPath))
        assertTrue(store.expired(30).isEmpty())
        assertFalse(store.isRestorable(entry.trashedPath, Paths.join(root.path, ".trash-GLASSFM/files/a")))
    }
}
