package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class DeletionInvariantTest {
    @get:Rule val tmp = TemporaryFolder()

    private val local = LocalVfs(trashRootFor = { tmp.root.path })

    private fun operations(v: Vfs = local): FileOperations {
        val resolver = VfsResolver { v }
        return FileOperations(resolver, TrashStore(resolver, { listOf(tmp.root.path) }))
    }

    private fun add(name: String): File = tmp.newFile(name).apply { writeText(name) }

    @Test
    fun onlyEntriesPresentBeforeTheQuestionCanBeEmptied() = runTest {
        val ops = operations()
        val first = ops.moveToTrash(listOf(add("first").path), SilentControl()).trashed.single()
        val plan = ops.planEmptyTrash()
        assertEquals(1, plan.count)
        assertEquals(listOf("first"), plan.examples)
        val later = ops.moveToTrash(listOf(add("later").path), SilentControl()).trashed.single()
        val result = ops.delete(plan, SilentControl())
        assertEquals(1, result.permanentlyDeleted)
        assertTrue(result.errors.isEmpty())
        assertFalse(File(first.trashedPath).exists())
        assertEquals("later", File(later.trashedPath).readText())
        val repeated = runCatching { ops.delete(plan, SilentControl()) }
        assertTrue(repeated.exceptionOrNull() is IOException)
        assertEquals(1, ops.restore(listOf(later.trashedPath), SilentControl()).transfers.size)
    }

    @Test
    fun changingTrashMetadataPreservesBothTheFileAndItsRestoreRecord() = runTest {
        val ops = operations()
        val entry = ops.moveToTrash(listOf(add("first").path), SilentControl()).trashed.single()
        val plan = ops.planEmptyTrash()
        val info = File(tmp.root, "${TrashStore.DIR}/info/first.trashinfo")
        val revised = TrashStore.infoText(File(tmp.root, "second").path, 12_345_000L)
        info.writeText(revised)
        val result = ops.delete(plan, SilentControl())
        assertEquals(0, result.permanentlyDeleted)
        assertEquals(1, result.errors.size)
        assertEquals("first", File(entry.trashedPath).readText())
        assertEquals(revised, info.readText())
    }

    @Test
    fun newFileAtAnOldPathIsKeptEvenWithSameLengthAndTimeWhileOtherSelectionsProceed() = runTest {
        val original = add("old")
        val other = add("another")
        val missing = File(tmp.root, "missing")
        val ops = operations()
        val plan = ops.planDelete(listOf(original.path, other.path, other.path, missing.path))
        assertEquals(2, plan.count)
        assertEquals(1, plan.unavailable)
        assertNotNull(plan.firstError)
        val replacement = add("new")
        check(replacement.setLastModified(original.lastModified()))
        Files.move(replacement.toPath(), original.toPath(), StandardCopyOption.REPLACE_EXISTING)
        val result = ops.delete(plan, SilentControl())
        assertEquals(1, result.permanentlyDeleted)
        assertEquals(2, result.errors.size)
        assertEquals("new", original.readText())
        assertFalse(other.exists())
    }

    @Test
    fun aStaleFileSelectionCannotSelectAFolderInItsPlace() = runTest {
        val path = add("doc")
        val row = local.stat(path.path)!!
        check(path.delete())
        check(path.mkdir())
        val nested = File(path, "keep").apply { writeText("keep") }
        val ops = operations()
        val plan = ops.planDelete(listOf(path.path), mapOf(path.path to row))
        assertEquals(0, plan.count)
        assertEquals(1, plan.unavailable)
        assertEquals(0, ops.delete(plan, SilentControl()).permanentlyDeleted)
        assertEquals("keep", nested.readText())
    }

    @Test
    fun aChangeAfterMeasurementCannotReplaceTheSelection() = runTest {
        val old = add("old")
        val replacement = add("new")
        check(replacement.setLastModified(old.lastModified()))
        val silent = SilentControl()
        val replace = object : OpControl by silent {
            override fun update(transform: (OpProgress) -> OpProgress) {
                silent.update(transform)
                if (silent.last.phase == OpPhase.RUNNING && replacement.exists()) {
                    Files.move(replacement.toPath(), old.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
        val result = operations().delete(listOf(old.path), replace)
        assertEquals(0, result.permanentlyDeleted)
        assertEquals(1, result.errors.size)
        assertEquals("new", old.readText())
    }

    @Test
    fun directoryReplacedByALinkIsNotTraversed() = runTest {
        val folder = tmp.newFolder("folder")
        val other = tmp.newFolder("other")
        val sentinel = File(other, "keep").apply { writeText("осталось") }
        val visited = ArrayList<String>()
        val observed = object : Vfs by local {
            override fun list(path: String): List<FileItem> {
                visited += path
                return local.list(path)
            }
        }
        val ops = operations(observed)
        val plan = ops.planDelete(listOf(folder.path))
        check(folder.renameTo(File(tmp.root, "old")))
        Files.createSymbolicLink(folder.toPath(), other.toPath())
        val result = ops.delete(plan, SilentControl())
        assertEquals(0, result.permanentlyDeleted)
        assertTrue(result.errors.isNotEmpty())
        assertTrue(visited.isEmpty())
        assertEquals("осталось", sentinel.readText())
    }

    @Test
    fun aNewChildCannotBeRemovedByARecursiveServerDelete() = runTest {
        val folder = tmp.newFolder("docs")
        val child = File(folder, "old").apply { writeText("old") }
        val addition = File(folder, "new")
        val server = object : Vfs by local {
            override fun delete(path: String) {
                if (path == folder.path) error("Нельзя удалять непустую папку на сервере")
                local.delete(path)
                if (path == child.path) addition.writeText("new")
            }
        }
        val result = operations(server).delete(listOf(folder.path), SilentControl())
        assertEquals(0, result.permanentlyDeleted)
        assertEquals(1, result.errors.size)
        assertEquals("new", addition.readText())
    }

    @Test
    fun aNoTrashQuestionRecordsTheChosenOutcomeAndNotThePlannedCount() = runTest {
        val v = LocalVfs(trashRootFor = { null })
        val ops = operations(v)
        val skipped = ops.moveToTrash(listOf(add("skip").path), SilentControl(Answer(Choice.SKIP)))
        val removed = ops.moveToTrash(listOf(add("remove").path), SilentControl(Answer(Choice.DELETE)))
        assertEquals(1L, skipped.skipped)
        assertEquals(0, skipped.permanentlyDeleted)
        assertEquals(0L, removed.skipped)
        assertEquals(1, removed.permanentlyDeleted)
    }
}
