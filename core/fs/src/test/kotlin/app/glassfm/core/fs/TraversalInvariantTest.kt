package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

class TraversalInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()

    private fun engine(v: Vfs): FileOperations {
        val resolver = VfsResolver { v }
        return FileOperations(resolver, TrashStore(resolver, { emptyList() }))
    }

    @Test
    fun `a listing cannot use a valid name to read move or erase an unrelated path`() = runTest {
        for (kind in listOf(OpKind.COPY, OpKind.MOVE, OpKind.DELETE)) {
            val src = tmp.newFolder()
            val dest = tmp.newFolder()
            val outside = tmp.newFile().apply { writeText("отдельный объект") }
            val listing = object : Vfs by local {
                override fun canRename(from: String, to: String) = false
                override fun list(path: String): List<FileItem> = if (path == src.path) {
                    listOf(local.stat(outside.path)!!.copy(name = "дочерний"))
                } else local.list(path)
            }
            val ops = engine(listing)
            val result = when (kind) {
                OpKind.COPY -> ops.copy(listOf(src.path), dest.path, SilentControl())
                OpKind.MOVE -> ops.move(listOf(src.path), dest.path, SilentControl())
                else -> ops.delete(listOf(src.path), SilentControl())
            }
            assertTrue(kind.name, outside.exists())
            assertEquals("отдельный объект", outside.readText())
            assertTrue(kind.name, dest.walkTopDown().none { it.isFile })
            assertTrue(kind.name, result.errors.isNotEmpty())
        }
    }

    @Test
    fun `merge cannot enter a link supplied by the destination`() = runTest {
        for (move in listOf(false, true)) {
            val dir = tmp.newFolder()
            val src = File(dir, "папка").apply { mkdir() }
            val file = File(src, "файл").apply { writeText("источник") }
            val dest = tmp.newFolder()
            val outside = tmp.newFolder()
            Files.createSymbolicLink(File(dest, src.name).toPath(), outside.toPath())
            val ctl = SilentControl(Answer(Choice.REPLACE))
            val result = if (move) engine(local).move(listOf(src.path), dest.path, ctl)
            else engine(local).copy(listOf(src.path), dest.path, ctl)
            assertTrue(outside.list()!!.isEmpty())
            assertEquals("источник", file.readText())
            assertTrue(result.errors.isNotEmpty())
        }
    }

    @Test
    fun `a local alias cannot copy a folder into itself`() = runTest {
        val src = tmp.newFolder()
        val alias = File(tmp.newFolder(), "путь")
        Files.createSymbolicLink(alias.toPath(), src.toPath())
        var touched = false
        val guard = object : Vfs by local {
            override fun mkdir(path: String) {
                touched = true
                throw IOException("не должно быть записи")
            }
        }
        val result = engine(guard).copy(listOf(src.path), alias.path, SilentControl())
        assertFalse(touched)
        assertTrue(result.errors.isNotEmpty())
    }

    @Test
    fun `valid nested paths retain the selected root across providers`() {
        for (root in listOf("/", "/а", "/а/", "sftp://me@host:22/", "smb://nas/share")) {
            val name = "e\u0301 файл"
            val item = FileItem(Paths.join(root, name), name, false, 1, 0)
            assertTrue(item.isDirectChildOf(root))
            assertFalse(item.copy(name = "é файл").isDirectChildOf(root))
            assertFalse(item.copy(path = Paths.join(root, "другая/$name")).isDirectChildOf(root))
        }
    }
}
