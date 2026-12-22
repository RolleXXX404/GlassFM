package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException

class TrashCommitInvariantTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store(root: File, v: Vfs) = TrashStore(VfsResolver { v }, { listOf(root.path) })
    private fun engine(root: File, v: Vfs) = FileOperations(VfsResolver { v }, store(root, v))

    @Test
    fun `a lost reply after commit keeps one restorable entry and never retries rename`() = runTest {
        val root = tmp.newFolder()
        val local = LocalVfs(trashRootFor = { root.path })
        val src = File(root, "документ").apply { writeText("важно") }
        var renames = 0
        val lost = object : Vfs by local {
            override fun rename(from: String, to: String) {
                renames++
                local.rename(from, to)
                throw IOException("ответ потерян")
            }
        }
        val ctl = SilentControl(Answer(Choice.DELETE))
        val result = engine(root, lost).moveToTrash(listOf(src.path), ctl)
        assertTrue(ctl.prompts.isEmpty())
        assertEquals(1, renames)
        assertEquals(1, result.trashed.size)
        val entry = store(root, local).list().single()
        assertEquals(src.path, entry.trash!!.originalPath)
        assertEquals(result.trashed.single().trashedPath, entry.path)
        engine(root, local).restore(listOf(entry.path), SilentControl())
        assertEquals("важно", src.readText())
    }

    @Test
    fun `unknown outcome never authorizes deleting a new occupant of the original path`() = runTest {
        val root = tmp.newFolder()
        val local = LocalVfs(trashRootFor = { root.path })
        val src = File(root, "важное").apply { writeText("старое") }
        var offline = false
        val uncertain = object : Vfs by local {
            override fun rename(from: String, to: String) {
                local.rename(from, to)
                src.writeText("новый документ")
                offline = true
                throw IOException("неизвестный результат")
            }
            override fun stat(path: String): FileItem? {
                if (offline) throw IOException("носитель недоступен")
                return local.stat(path)
            }
        }
        val ctl = SilentControl(Answer(Choice.DELETE))
        val result = engine(root, uncertain).moveToTrash(listOf(src.path), ctl)
        assertTrue(result.errors.isNotEmpty())
        assertTrue(ctl.prompts.isEmpty())
        assertEquals("новый документ", src.readText())
        val entry = store(root, local).list().single()
        assertEquals(src.path, entry.trash!!.originalPath)
        assertEquals("старое", File(entry.path).readText())
    }

    @Test
    fun `a silent truncated metadata write prevents publication`() = runTest {
        val root = tmp.newFolder()
        val local = LocalVfs(trashRootFor = { root.path })
        val src = File(root, "a").apply { writeText("содержимое") }
        val short = object : Vfs by local {
            override fun openWrite(path: String, size: Long) = object : FilterOutputStream(local.openWrite(path, size)) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len / 2)
            }
        }
        val result = engine(root, short).moveToTrash(listOf(src.path), SilentControl())
        assertTrue(result.trashed.isEmpty())
        assertEquals("содержимое", src.readText())
        assertTrue(store(root, local).list().isEmpty())
        assertTrue(File(root, "${TrashStore.DIR}/info").list()!!.isEmpty())
    }

    @Test
    fun `a changed source during metadata preparation stays in place`() = runTest {
        val root = tmp.newFolder()
        val local = LocalVfs(trashRootFor = { root.path })
        val src = File(root, "важное").apply { writeText("до") }
        val changing = object : Vfs by local {
            override fun openWrite(path: String, size: Long) = object : FilterOutputStream(local.openWrite(path, size)) {
                override fun close() {
                    super.close()
                    src.writeText("изменено другим приложением")
                }
            }
        }
        val ctl = SilentControl(Answer(Choice.DELETE))
        val result = engine(root, changing).moveToTrash(listOf(src.path), ctl)
        assertTrue(result.errors.isNotEmpty())
        assertTrue(ctl.prompts.isEmpty())
        assertEquals("изменено другим приложением", src.readText())
        assertTrue(File(root, "${TrashStore.DIR}/info").list()!!.isEmpty())
    }

    @Test
    fun `long and repeated names stay reversible through fresh store instances`() = runTest {
        val root = tmp.newFolder()
        val v = LocalVfs(trashRootFor = { root.path })
        val name = "я".repeat(125) + ".txt"
        val files = List(2) { i ->
            val dir = File(root, "dir$i").apply { mkdir() }
            File(dir, name).apply { writeText("файл $i") }
        }
        val result = engine(root, v).moveToTrash(files.map { it.path }, SilentControl())
        assertEquals(2, result.trashed.size)
        assertTrue(files.none { it.exists() })
        val listed = store(root, v).list()
        assertEquals(files.map { it.path }.toSet(), listed.map { it.trash!!.originalPath }.toSet())
        for (entry in listed) {
            assertEquals(name, entry.name)
            assertNotNull(store(root, v).infoFor(entry.path))
        }
        val restored = engine(root, v).restore(listed.map { it.path }.reversed(), SilentControl())
        assertTrue(restored.errors.toString(), restored.errors.isEmpty())
        files.forEachIndexed { index, f -> assertEquals("файл $index", f.readText()) }
        assertTrue(store(root, v).list().isEmpty())
    }
}
