package app.glassfm.core.fs

import app.glassfm.core.model.Names
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

class JournalInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalVfs()
    private val log by lazy { tmp.newFolder() }
    private fun journal() = OperationJournal(log) { local }
    private val ctl = SilentControl()
    private val longName = "я".repeat(127)

    private class Fixture(parent: File, name: String, directory: Boolean) {
        val target = File(parent, name)
        val hidden = File(backupName(target.path))
        val stage = File(partName(target.path)).apply { writeText("новый") }
        val old = if (directory) File(target.apply { mkdir() }, "содержимое") else target

        init { old.writeText("прежний") }
    }

    private fun saved(directory: Boolean = false, name: String = longName) =
        Fixture(tmp.newFolder(), name, directory).also {
            journal().beforeBackup(local, it.target.path, it.hidden.path, it.stage.path)
        }

    private suspend fun restarted() = journal().also { it.load() }

    @Test
    fun eachPublicationBoundaryIsRecoverableWithoutDeletingEitherVersion() = runTest {
        for (dir in listOf(false, true)) for (stop in 0..3) {
            val f = saved(dir)
            if (stop >= 1) local.rename(f.target.path, f.hidden.path)
            if (stop >= 2) local.rename(f.stage.path, f.target.path)
            if (stop == 3) assertTrue(f.hidden.deleteRecursively())
            val j = restarted()
            val notice = j.pending.value.single()
            assertTrue(notice.detail.contains(f.hidden.name))
            assertEquals(RecoveryAction.RESTORE_BACKUP, notice.action)
            assertEquals(stop != 1, f.target.exists())
            assertEquals(stop in 1..2, f.hidden.exists())
            val result = j.recover(notice.id, ctl)
            if (stop < 2) {
                assertEquals("прежний", f.old.readText())
                assertEquals("новый", f.stage.readText())
            } else {
                assertEquals("новый", f.target.readText())
                if (stop == 2) {
                    val old = File(f.target.parentFile, Names.numbered(longName, 1, dir))
                    assertEquals(old.path, result.transfers.single().to)
                    assertEquals("прежний", (if (dir) File(old, "содержимое") else old).readText())
                }
            }
            assertFalse(f.hidden.exists())
            assertTrue(j.pending.value.isEmpty())
            assertTrue(restarted().pending.value.isEmpty())
            assertTrue(runCatching { j.recover(notice.id, ctl) }.isFailure)
        }
    }

    @Test
    fun lastStepOfRecoveryIsIdempotentEvenWhenTheNameWasOccupied() = runTest {
        val f = saved()
        local.rename(f.target.path, f.hidden.path)
        f.target.writeText("чужой")
        val store = JournalStore(log)
        val id = store.ids().single()
        val entry = store.read(id)
        val sibling = File(f.target.parentFile, "старый")
        store.save(entry.copy(change = (entry.change as JournalChange.Backup).copy(restoredAs = sibling.name)))
        local.rename(f.hidden.path, sibling.path)
        val result = restarted().recover(id, ctl)
        assertTrue(result.transfers.isEmpty())
        assertEquals("чужой", f.target.readText())
        assertEquals("прежний", sibling.readText())
        assertEquals("новый", f.stage.readText())
        assertTrue(store.ids().isEmpty())
    }

    @Test
    fun aFailedReturnCanRetryAfterTheJournalRemembersTheFreeName() = runTest {
        val f = saved(name = "документ")
        local.rename(f.target.path, f.hidden.path)
        val journal = OperationJournal(log, object : VfsResolver {
            var attempts = 0
            override fun vfsFor(path: String): Vfs {
                if (path == f.target.path && ++attempts == 2) throw IOException("временно отключено")
                return local
            }
        })
        journal.load()
        val id = journal.pending.value.single().id
        assertTrue(runCatching { journal.recover(id, ctl) }.isFailure)
        assertFalse(f.target.exists())
        assertEquals(f.target.name, (JournalStore(log).read(id).change as JournalChange.Backup).restoredAs)
        f.target.writeText("свежий")
        val result = journal.recover(id, ctl)
        assertEquals("прежний", File(result.transfers.single().to).readText())
        assertEquals("свежий", f.target.readText())
        assertTrue(journal.pending.value.isEmpty())
    }

    @Test
    fun missingMediaReplacedBackupAndLinksNeverBecomeRecoverySources() = runTest {
        for (kind in 0..4) {
            val f = saved(name = "документ")
            local.rename(f.target.path, f.hidden.path)
            val another = tmp.newFile().apply { writeText("прежний") }
            val moved = File(tmp.root, "снят-$kind")
            val parent = f.target.parentFile
            when (kind) {
                0 -> f.hidden.writeText("изменено")
                1 -> {
                    assertTrue(another.setLastModified(f.hidden.lastModified()))
                    Files.move(f.hidden.toPath(), moved.toPath())
                    Files.move(another.toPath(), f.hidden.toPath())
                }
                2 -> {
                    Files.move(f.hidden.toPath(), moved.toPath())
                    Files.createSymbolicLink(f.hidden.toPath(), moved.toPath())
                }
                3, 4 -> {
                    Files.move(parent.toPath(), moved.toPath())
                    if (kind == 4) Files.createSymbolicLink(parent.toPath(), moved.toPath())
                }
            }
            val j = restarted()
            val id = j.pending.value.single().id
            assertTrue(runCatching { j.recover(id, ctl) }.isFailure)
            assertFalse(f.target.exists())
            assertEquals(id, restarted().pending.value.single().id)
            j.forget(id)
            assertTrue(restarted().pending.value.isEmpty())
            assertTrue(f.hidden.exists() || File(moved, f.hidden.name).exists())
        }
    }

    @Test
    fun aDanglingLinkAlsoKeepsItsName() = runTest {
        val f = saved(name = "файл")
        local.rename(f.target.path, f.hidden.path)
        Files.createSymbolicLink(f.target.toPath(), File(tmp.root, "нет").toPath())
        val j = restarted()
        val restored = j.recover(j.pending.value.single().id, ctl)
        assertTrue(Files.isSymbolicLink(f.target.toPath()))
        assertEquals("прежний", File(restored.transfers.single().to).readText())
    }

    @Test
    fun badOrTruncatedRecordsDoNotHideAValidRecordOrTouchFiles() = runTest {
        val f = saved(name = "первый")
        local.rename(f.target.path, f.hidden.path)
        val healthy = log.listFiles()!!.single()
        val bytes = healthy.readBytes()
        fun fake() = File(log, "${UUID.randomUUID()}.op")
        fake().writeBytes(bytes.copyOf(15))
        fake().writeBytes(bytes) // другой id, верная сумма
        fake().writeBytes(bytes.clone().also { it[55] = 0 })
        val temp = File(log, "${healthy.name}.tmp").apply { writeBytes(bytes.copyOf(7)) }
        val unrelated = File(log, "personal.tmp").apply { writeText("моё") }
        val j = restarted()
        assertFalse(temp.exists())
        assertEquals(4, j.pending.value.size)
        val invalid = j.pending.value.filter { it.action == null }
        assertEquals(3, invalid.size)
        for (item in invalid) {
            assertTrue(runCatching { j.recover(item.id, ctl) }.isFailure)
            j.forget(item.id)
        }
        assertEquals("моё", unrelated.readText())
        assertFalse(f.target.exists())
        j.recover(j.pending.value.single().id, ctl)
        assertEquals("прежний", f.target.readText())
        assertEquals(listOf(unrelated.name), log.list()!!.toList())
    }

    @Test
    fun noAccessToTheJournalStopsTheOperationBeforeDisplacingAFile() {
        val file = tmp.newFile()
        val broken = OperationJournal(file) { local }
        val v = object : Vfs by local {}
        val f = Fixture(tmp.newFolder(), "цель", false)
        val failed = runCatching { v.swapIn(f.stage.path, f.target.path, broken) }.exceptionOrNull()
        assertTrue(failed is IOException)
        assertEquals("прежний", f.old.readText())
        assertEquals("новый", f.stage.readText())
    }

    @Test
    fun successfulInstallRollbackAndCancellationClearTheirRecordOnlyAfterTheLastRename() {
        for (fail in 0..2) {
            val f = Fixture(tmp.newFolder(), "цель", false)
            val j = journal()
            var calls = 0
            val v = object : Vfs by local {
                override fun rename(from: String, to: String) {
                    assertTrue(j.pending.value.isEmpty())
                    assertEquals(1, JournalStore(log).ids().size)
                    calls++
                    if (from == f.stage.path) {
                        if (fail == 1) throw IOException("Ошибка записи")
                        if (fail == 2) throw CancellationException("Отмена")
                    }
                    local.rename(from, to)
                }
            }
            val result = runCatching { v.swapIn(f.stage.path, f.target.path, j) }
            assertEquals(fail == 0, result.isSuccess)
            assertEquals(if (fail == 0) 2 else 3, calls)
            assertEquals(if (fail == 0) "новый" else "прежний", f.target.readText())
            assertTrue(j.pending.value.isEmpty())
            assertTrue(log.list()!!.isEmpty())
        }
    }

    @Test
    fun failedRollbackOrCleanupIsVisibleWithoutARestart() = runTest {
        for (rollback in listOf(false, true)) {
            val f = Fixture(tmp.newFolder(), "документ", false)
            val j = journal()
            val v = object : Vfs by local {
                override fun rename(from: String, to: String) {
                    if (rollback && to == f.target.path) throw IOException("недоступно")
                    local.rename(from, to)
                }
                override fun delete(path: String) = throw IOException("занято")
            }
            val failure = runCatching { v.swapIn(f.stage.path, f.target.path, j) }.exceptionOrNull()
            if (rollback) assertEquals(1, failure!!.suppressed.size) else assertNull(failure)
            val restored = j.recover(j.pending.value.single().id, ctl)
            assertEquals("прежний", File(restored.transfers.single().to).readText())
            assertEquals("новый", (if (rollback) f.stage else f.target).readText())
            assertTrue(log.list()!!.isEmpty())
        }
    }

    @Test
    fun serverCredentialsAndFullPathsAreNeverWrittenOrResolvedOnRestart() = runTest {
        val server = "sftp://user:secret@example.net/важное"
        val target = "$server/документ"
        val j = OperationJournal(log) { error("Запрещено обращаться к сети") }
        j.beforeBackup(local, target, backupName(target), partName(target))
        val bytes = log.listFiles()!!.single().readBytes().decodeToString()
        listOf("user", "secret", "example.net", "важное", "sftp").forEach { assertFalse(it in bytes) }
        val next = OperationJournal(log) { error("Запрещено обращаться к сети") }
        next.load()
        val notice = next.pending.value.single()
        assertNull(notice.folder)
        assertNull(notice.action)
        assertTrue(runCatching { next.recover(notice.id, ctl) }.isFailure)
        next.forget(notice.id)
    }

    private fun cycle(stop: Int): File {
        val dir = tmp.newFolder()
        val originals = listOf("а", "б", "в")
        val j = journal()
        val steps = originals.mapIndexed { i, name ->
            val old = File(dir, name).apply { writeText(name.uppercase()) }
            j.renameStep(local, old.path, File(dir, ".glassfm-rename-123-$i").path, File(dir, originals[(i + 1) % 3]).path)
        }
        j.begin(JournalChange.Renames(steps))
        repeat(stop) { i ->
            val step = steps[i % 3]
            val temp = File(dir, step.hidden)
            if (i < 3) local.rename(step.original, temp.path) else local.rename(temp.path, File(dir, step.target).path)
        }
        return dir
    }

    private fun snapshot(dir: File) = dir.listFiles()!!.associate { it.name to it.readText() }

    @Test
    fun allHiddenNamesRemainAvailableOfflineWithoutSavingAServerAddress() = runTest {
        val source = "sftp://login:password@example.org/private"
        val old = journal()
        val steps = List(12) {
            old.renameStep(local, "$source/до-$it", "$source/.glassfm-rename-123-$it", "$source/после-$it")
        }
        old.begin(JournalChange.Renames(steps))
        val bytes = log.listFiles()!!.single().readBytes().decodeToString()
        listOf("login", "password", "example.org", "private", "sftp").forEach { assertFalse(it in bytes) }
        val next = OperationJournal(log) { error("Для просмотра журнал не должен обращаться к серверу") }
        next.load()
        val notice = next.pending.value.single()
        assertNull(notice.action)
        assertTrue(notice.hasFileList)
        assertFalse(notice.visibleIn(tmp.root.path))
        assertEquals(List(12) { RecoveryFile("до-$it", ".glassfm-rename-123-$it", "после-$it") }, next.inspect(notice.id))
        assertTrue(bytes == log.listFiles()!!.single().readBytes().decodeToString())
        next.forget(notice.id)
        assertTrue(runCatching { next.inspect(notice.id) }.isFailure)
    }

    @Test
    fun aPartialRenameCycleIsReversedAndACompletedOneIsKept() = runTest {
        for (stop in 0..6) {
            val dir = cycle(stop)
            val snapshot = snapshot(dir)
            val j = restarted()
            assertEquals(snapshot, snapshot(dir))
            val files = j.inspect(j.pending.value.single().id)
            assertEquals(listOf("а", "б", "в"), files.map { File(it.source).name })
            assertEquals(listOf("б", "в", "а"), files.map { it.newName })
            assertEquals(snapshot, snapshot(dir))
            j.recover(j.pending.value.single().id, ctl)
            val expected = if (stop == 6) mapOf("а" to "В", "б" to "А", "в" to "Б") else mapOf("а" to "А", "б" to "Б", "в" to "В")
            assertEquals("шаг $stop", expected, snapshot(dir))
            assertTrue(restarted().pending.value.isEmpty())
        }
    }

    @Test
    fun aSecondInterruptionDuringTheReverseCycleCanBeRetried() = runTest {
        for (stop in 1..5) {
            val dir = cycle(5)
            val j = restarted()
            var checks = 0
            val cancel = object : OpControl by SilentControl() {
                override val paused = true
                override suspend fun checkpoint() {
                    if (checks++ == stop) throw CancellationException("пауза")
                }
            }
            val result = runCatching { j.recover(j.pending.value.single().id, cancel) }
            assertTrue(result.exceptionOrNull() is CancellationException)
            assertFalse(j.pending.value.single().busy)
            val next = restarted()
            next.recover(next.pending.value.single().id, ctl)
            assertEquals(mapOf("а" to "А", "б" to "Б", "в" to "В"), snapshot(dir))
        }
    }

    @Test
    fun foreignOccupantRefusesTheWholeRollbackBeforeTheFirstChange() = runTest {
        val dir = cycle(4)
        val other = File(dir, "а").apply { writeText("чужой") }
        val before = snapshot(dir)
        val j = restarted()
        val id = j.pending.value.single().id
        assertTrue(runCatching { j.recover(id, ctl) }.isFailure)
        assertEquals(before, snapshot(dir))
        assertTrue(other.delete())
        j.recover(id, ctl)
        assertEquals(mapOf("а" to "А", "б" to "Б", "в" to "В"), snapshot(dir))
    }

    @Test
    fun aLostRenameReplyCannotEraseTheOnlyMapping() = runTest {
        val file = File(tmp.newFolder(), "первое").apply { writeText("байты") }
        val v = object : Vfs by local {
            override fun rename(from: String, to: String) {
                local.rename(from, to)
                throw IOException("потерян ответ")
            }
        }
        val resolver = object : VfsResolver {
            override fun vfsFor(path: String) = v
            override val journal = journal()
        }
        val engine = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
        assertTrue(runCatching { engine.renameMany(listOf(file.path to "второе"), ctl) }.isFailure)
        assertFalse(file.exists())
        val j = restarted()
        j.recover(j.pending.value.single().id, ctl)
        assertEquals("байты", file.readText())
    }

    @Test
    fun unrelatedHiddenNamesAndModifiedRecordsRemainUntouched() = runTest {
        val f = saved(name = "документ")
        val extra = File(backupName(f.target.path)).apply { writeText("чужой") }
        local.rename(f.target.path, f.hidden.path)
        val j = restarted()
        val entry = log.listFiles()!!.single()
        val bytes = entry.readBytes()
        entry.writeBytes(bytes.copyOf(12))
        assertTrue(runCatching { j.recover(j.pending.value.single().id, ctl) }.exceptionOrNull() is IOException)
        assertFalse(f.target.exists())
        assertEquals("чужой", extra.readText())
        entry.writeBytes(bytes)
        j.recover(j.pending.value.single().id, ctl)
        assertEquals("прежний", f.target.readText())
        assertEquals("чужой", extra.readText())
    }

    @Test
    fun engineRetainsTheMappingOnlyWhenItCannotRollBack() = runTest {
        for (batch in listOf(false, true)) for (fail in listOf(false, true)) {
            val original = File(tmp.newFolder(), "а").apply { writeText("A") }
            var calls = 0
            val v = object : Vfs by local {
                override fun rename(from: String, to: String) {
                    if (++calls >= 2 && fail) throw IOException("сбой")
                    local.rename(from, to)
                }
            }
            val resolver = object : VfsResolver {
                override fun vfsFor(path: String) = v
                override val journal = journal()
            }
            val engine = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
            val attempt = runCatching {
                if (batch) engine.renameMany(listOf(original.path to "б"), ctl) else engine.rename(original.path, "А")
            }
            assertEquals(fail, attempt.isFailure)
            val next = restarted()
            if (fail) {
                next.recover(next.pending.value.single().id, ctl)
                assertEquals("A", original.readText())
            }
            assertTrue(next.pending.value.isEmpty())
            assertTrue(log.list()!!.isEmpty())
        }
    }
}
