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
import java.io.IOException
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
    fun `a newly trashed file at a reused path survives an older automatic cleanup`() = runTest {
        val root = tmp.newFolder()
        val v = local(root)
        val resolver = VfsResolver { v }
        var clock = old
        val store = TrashStore(resolver, { listOf(root.path) }, { clock })
        val ops = FileOperations(resolver, store)
        val before = File(root, "first/a.txt").apply { parentFile.mkdirs(); writeText("old") }
        val after = File(root, "second/a.txt").apply { parentFile.mkdirs(); writeText("new") }
        val slot = store.moveToTrash(v.stat(before.path)!!).trashedPath
        clock = now
        var moved = false
        val control = object : OpControl by SilentControl() {
            override fun update(transform: (OpProgress) -> OpProgress) {
                if (moved || transform(OpProgress()).phase != OpPhase.RUNNING) return
                moved = true
                v.rename(slot, before.path)
                store.forget(slot)
                assertEquals(slot, store.moveToTrash(v.stat(after.path)!!).trashedPath)
            }
        }
        val result = ops.purgeExpired(control) { 30 }
        assertTrue(moved)
        assertEquals(1L, result.skipped)
        assertEquals("old", before.readText())
        assertEquals("new", File(slot).readText())
        assertEquals(after.path, store.infoFor(slot)?.originalPath)
        assertTrue(ops.restore(listOf(slot), SilentControl()).errors.isEmpty())
        assertEquals("new", after.readText())
    }

    @Test
    fun `automatic cleanup skips files without an object key`() = runTest {
        val root = tmp.newFolder()
        val original = local(root)
        val v = object : Vfs by original {
            override fun fileKey(path: String): Any? = null
        }
        val store = store(root, v)
        val saved = File(root, "a").apply { writeText("сохранить") }
        val path = store.moveToTrash(v.stat(saved.path)!!).trashedPath
        meta(root, "a").writeText(TrashStore.infoText(saved.path, old))
        val ops = FileOperations(VfsResolver { v }, store)
        val result = ops.purgeExpired(SilentControl()) { 30 }
        assertEquals(1L, result.skipped)
        assertEquals("сохранить", File(path).readText())
        assertNotNull(store.infoFor(path))
    }

    @Test
    fun `automatic cleanup rechecks the entry the object and the current retention policy`() = runTest {
        for (change in listOf("нет", "дата", "путь", "нет записи", "файл", "настройка", "срок", "замена каталога")) {
            val root = tmp.newFolder()
            val v = local(root)
            val store = store(root, v)
            val ops = FileOperations(VfsResolver { v }, store)
            val src = File(root, "документ").apply { writeText("текст"); check(setLastModified(old)) }
            val entry = store.moveToTrash(v.stat(src.path)!!)
            val target = File(entry.trashedPath)
            val info = meta(root, "документ")
            info.writeText(TrashStore.infoText(src.path, old))
            var days = 30
            var injected = false
            val ctl = object : OpControl by SilentControl() {
                override fun update(transform: (OpProgress) -> OpProgress) {
                    if (injected || transform(OpProgress()).phase != OpPhase.RUNNING) return
                    injected = true
                    when (change) {
                        "дата" -> info.writeText(TrashStore.infoText(src.path, now))
                        "путь" -> info.writeText(TrashStore.infoText(File(root, "новое").path, old))
                        "нет записи" -> check(info.delete())
                        "настройка" -> days = 0
                        "срок" -> days = 90
                        "файл" -> {
                            check(target.renameTo(File(root, "старое")))
                            target.writeText("книга")
                            check(target.setLastModified(old))
                        }
                        "замена каталога" -> {
                            check(target.renameTo(File(root, "старое")))
                            check(target.mkdir())
                            File(target, "новый").writeText("новый")
                        }
                    }
                }
            }
            ops.purgeExpired(ctl) { days }
            assertTrue(change, injected)
            assertEquals(change, change != "нет", target.exists())
            if (change == "файл") assertEquals("книга", target.readText())
            if (change == "замена каталога") assertEquals("новый", File(target, "новый").readText())
            assertEquals(change, change !in setOf("нет", "нет записи"), info.exists())
        }
    }

    @Test
    fun `a listing omission cannot erase recovery metadata for an existing object`() {
        val root = tmp.newFolder()
        val v = local(root)
        val store = store(root, v)
        val source = File(root, "кадр").apply { writeText("день") }
        val path = store.moveToTrash(v.stat(source.path)!!).trashedPath
        val info = meta(root, "кадр")
        check(info.setLastModified(System.currentTimeMillis() - 3_600_000))
        val incomplete = object : Vfs by v {
            override fun list(path: String) = if (path.endsWith("/files")) emptyList() else v.list(path)
        }
        assertTrue(store(root, incomplete).list().isEmpty())
        assertEquals(source.path, store.infoFor(path)?.originalPath)
        store.forget(path)
        assertTrue(info.exists())
        assertEquals("день", File(path).readText())
        check(File(path).delete())
        store.list()
        assertFalse(info.exists())
    }

    @Test
    fun `restore retries a single failed metadata read only for the same unoccupied entry`() = runTest {
        // fuzz --seed 281031 --faults 0.25 --verify, раунд 59.
        for (case in listOf("сбой", "недоступно", "смена записи", "новый объект", "нет ключа")) {
            val root = tmp.newFolder()
            val base = local(root)
            val src = File(root, "b").apply { writeText("текст") }
            val slot = store(root, base).moveToTrash(base.stat(src.path)!!).trashedPath
            val info = meta(root, "b")
            var reads = 0
            val fault = object : Vfs by base {
                override fun fileKey(path: String) = if (case == "нет ключа") null else base.fileKey(path)
                override fun openRead(path: String): InputStream {
                    if (path == info.path && src.exists()) {
                        reads++
                        if (reads == 1) {
                            when (case) {
                                "смена записи" -> {
                                    check(info.renameTo(File(root, "первая запись")))
                                    File(root, "первая запись").copyTo(info)
                                }
                                "новый объект" -> File(slot).writeText("новый")
                            }
                            throw IOException("не удалось прочитать")
                        }
                        if (case == "недоступно") throw IOException("нет доступа")
                    }
                    return base.openRead(path)
                }
            }
            val ops = FileOperations(VfsResolver { fault }, store(root, fault))
            val result = ops.restore(listOf(slot), SilentControl())
            assertTrue(result.errors.toString(), result.errors.isEmpty())
            assertEquals(case, "текст", src.readText())
            assertEquals(case, case != "сбой", info.exists())
            assertTrue(case, reads in 1..2)
            if (case == "новый объект") assertEquals("новый", File(slot).readText())
        }
    }

    @Test
    fun `an object arriving during a successful metadata read retains its origin`() {
        val root = tmp.newFolder()
        val base = local(root)
        val src = File(root, "x").apply { writeText("прежде") }
        val trash = store(root, base)
        val slot = trash.moveToTrash(base.stat(src.path)!!).trashedPath
        val info = trash.infoFor(slot)!!
        base.rename(slot, src.path)
        val racing = object : Vfs by base {
            override fun openRead(path: String): InputStream {
                File(slot).writeText("после")
                return base.openRead(path)
            }
        }
        store(root, racing).forget(slot, info)
        assertEquals("после", File(slot).readText())
        assertEquals(info, trash.infoFor(slot))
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
