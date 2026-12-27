package app.glassfm.core.fs

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class QueueRecoveryInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val local = LocalVfs()
    private val resolver = VfsResolver { path ->
        check(path.startsWith('/')) { "Обращение к серверу" }
        local
    }
    private val ops = FileOperations(resolver, TrashStore(resolver, { emptyList() }), verify = { true })
    private val log by lazy { tmp.newFolder() }
    private val store by lazy { JournalStore(log) }

    @After fun finish() = scope.cancel()

    private fun queue() = OperationQueue(scope, journal = OperationJournal(log, resolver), sequential = { true })

    private suspend fun save(plan: OperationPlan, kind: OpKind = OpKind.COPY, waiting: Boolean = false): String {
        val op = Operation(1, kind, "секрет", true)
        val journal = OperationJournal(log, resolver)
        val ticket = journal.submit(op, plan)
        if (!waiting) ticket.started()
        assertTrue(journal.pending.value.isEmpty())
        return store.ids().single()
    }

    private suspend fun restart(id: String): OperationQueue {
        val queue = queue()
        withTimeout(5_000) { queue.interrupted.first { notices -> notices.any { it.id == id } } }
        assertTrue(queue.operations.value.isEmpty())
        return queue
    }

    @Test
    fun queuedAndRunningAreDistinctAndNeitherPromptsNorCredentialsAreSaved() = runBlocking {
        withTimeout(20_000) {
            val queue = queue()
            val ready = CompletableDeferred<Unit>()
            val running = queue.start(OpKind.COMPRESS, "secret-title") { ctl ->
                val answer = ctl.ask(Prompt.Password("secret-archive", false))
                check(answer.password == "secret-password")
                ready.complete(Unit)
                awaitCancellation()
            }
            val prompt = running.progress.first { it.phase == OpPhase.WAITING }
            assertTrue(queue.answer(running.id, prompt.promptId, Answer(Choice.OK, password = "secret-password")))
            ready.await()
            val remote = "sftp://secret-user:secret-password@host/secret-document"
            val waiting = queue.start(OpKind.MOVE, remote, OperationPlan.transfer(listOf(remote), remote)) {
                error("Заявка должна ждать")
            }
            val next = queue.start(OpKind.DELETE, "secret-delete") { error("Заявка должна ждать") }
            for (op in listOf(running, waiting, next)) assertTrue(op.journalReady.await())
            assertTrue(queue.interrupted.value.isEmpty())
            val data = store.ids().map { store.read(it).change as JournalChange.Work }.sortedBy { it.order }
            assertEquals(listOf(OpKind.COMPRESS, OpKind.MOVE, OpKind.DELETE), data.map { it.kind })
            assertEquals(listOf(false, true, true), data.map { it.waiting })
            assertTrue(data.all { it.sources.isEmpty() })
            log.listFiles()!!.forEach { assertFalse(it.readBytes().decodeToString().contains("secret-")) }
            queue.control(queue.commandTarget(queue.operations.value.map { it.snapshot() }), QueueCommand.CANCEL)
            for (op in listOf(waiting, next, running)) assertNull(op.result.await())
            assertTrue(store.ids().isEmpty())
            assertTrue(queue.interrupted.value.isEmpty())
        }
    }

    @Test
    fun transitionBeforeRunningAndAllTerminalStatesRemoveTheirOwnRecord() = runBlocking {
        withTimeout(20_000) {
            val queue = queue()
            val first = queue.start(OpKind.COPY, "задержка") { awaitCancellation() }
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val second = queue.start(OpKind.COPY, "заявка") {
                val data = store.read(store.ids().single()).change as JournalChange.Work
                check(!data.waiting && data.order == 2L)
                started.complete(Unit)
                finish.await()
                OpSummary()
            }
            assertTrue(first.journalReady.await())
            assertTrue(second.journalReady.await())
            queue.cancel(first.id)
            assertNull(first.result.await())
            started.await()
            finish.complete(Unit)
            assertEquals(OpSummary(), second.result.await())
            val failed = queue.start(OpKind.RENAME, "сбой") { error("отказ") }
            assertTrue(failed.result.await()!!.errors.isNotEmpty())
            assertTrue(store.ids().isEmpty())
        }
    }

    @Test
    fun queuedWorkRechecksItsOwnReceiptBeforeEnteringTheEngine() = runBlocking {
        withTimeout(20_000) {
            val source = tmp.newFile().apply { writeText("источник") }
            val dest = tmp.newFolder()
            val starts = AtomicInteger()
            for (case in listOf("нет", "обрыв", "другая запись", "без изменений")) {
                val queue = queue()
                val entered = CompletableDeferred<Unit>()
                val hold = queue.start(OpKind.MOVE, "ожидание") {
                    entered.complete(Unit)
                    awaitCancellation()
                }
                entered.await()
                val task = queue.start(OpKind.COPY, "копия", OperationPlan.transfer(listOf(source.path), dest.path)) {
                    starts.incrementAndGet()
                    OpSummary()
                }
                assertTrue(task.journalReady.await())
                val entry = store.ids().map { store.read(it) }.single {
                    (it.change as? JournalChange.Work)?.sources?.isNotEmpty() == true
                }
                val file = File(log, "${entry.id}.op")
                when (case) {
                    "нет" -> assertTrue(file.delete())
                    "обрыв" -> file.writeBytes(file.readBytes().copyOf(10))
                    "другая запись" -> store.save(entry.copy(change = (entry.change as JournalChange.Work).copy(destination = tmp.newFolder().path)))
                }
                queue.cancel(hold.id)
                assertNull(hold.result.await())
                val result = task.result.await()!!
                assertEquals(case, case == "без изменений", result.errors.isEmpty())
                assertEquals(case, if (case == "без изменений") 1 else 0, starts.get())
                assertTrue(store.ids().isEmpty())
                assertEquals("источник", source.readText())
                assertTrue(dest.list()!!.isEmpty())
            }
        }
    }

    @Test
    fun hiddenPartsOfAPlanCannotChangeAfterTheUserHasSeenItsCard() = runBlocking {
        withTimeout(15_000) {
            val files = List(3) { i -> File(tmp.root, "$i.txt").apply { writeText("текст $i") } }
            val dest = tmp.newFolder()
            val id = save(OperationPlan.transfer(files.take(2).map { it.path }, dest.path))
            val queue = restart(id)
            val original = store.read(id)
            val work = original.change as JournalChange.Work
            assertEquals(files.take(2).map { RecoveryFile(it.path) }, queue.recoveryFiles(id))
            // Первая строка, количество и каталог те же, но второй источник заменён.
            val different = JournalSource(files.last().path, journalStamp(files.last().path)!!)
            store.save(original.copy(change = work.copy(sources = work.sources.take(1) + different)))
            assertTrue(runCatching { queue.recoveryFiles(id) }.isFailure)
            val result = queue.recover(id, ops)!!.result.await()!!
            assertTrue(result.errors.isNotEmpty())
            assertTrue(dest.list()!!.isEmpty())
            queue.interrupted.first { it.singleOrNull()?.busy == false }
            store.save(original)
            val retried = queue.recover(id, ops)!!.result.await()!!
            assertEquals(2L, retried.recovered)
            assertEquals(listOf("0.txt", "1.txt"), dest.list()!!.sorted())
        }
    }

    @Test
    fun onlyMissingObjectsAreCopiedAndNoSourceIsDeleted() = runBlocking {
        withTimeout(20_000) {
            for (kind in listOf(OpKind.COPY, OpKind.MOVE)) for (waiting in listOf(true, false)) {
                val source = tmp.newFolder()
                val dest = tmp.newFolder()
                val a = File(source, "а").apply { writeText("источник") }
                val b = File(source, "б").apply { writeBytes(ByteArray(512 * 1024 + 19) { it.toByte() }) }
                val folder = File(source, "папка").apply { mkdir() }
                File(folder, "старый").writeText("было")
                File(folder, "новый").writeText("добавить")
                File(folder, ".файл.glassfm-part-135").writeText("часть")
                File(folder, "пустая").mkdir()
                Files.createSymbolicLink(File(folder, "ссылка").toPath(), a.toPath())
                val id = save(OperationPlan.transfer(listOf(a.path, b.path, folder.path), dest.path), kind, waiting)
                val existing = File(dest, "а").apply { writeText("правка") }
                val old = File(dest, "папка").apply { mkdir() }
                File(old, "старый").writeText("оставить")
                File(dest, ".glassfm-part-123").writeText("чужой")
                if (!waiting && kind == OpKind.MOVE) assertTrue(a.delete())
                val queue = restart(id)
                val notice = queue.interrupted.value.single()
                assertEquals(RecoveryAction.COPY_MISSING, notice.action)
                assertEquals(waiting, notice.title.startsWith("В очереди"))
                assertFalse(File(dest, "б").exists())
                val operation = queue.recover(id, ops)!!
                assertEquals(OpKind.RECOVERY, operation.kind)
                val summary = operation.result.await()!!
                assertTrue(summary.errors.toString(), summary.errors.isEmpty())
                assertEquals(3L, summary.recovered)
                assertEquals(4L, summary.skipped)
                assertEquals("правка", existing.readText())
                assertArrayEquals(b.readBytes(), File(dest, "б").readBytes())
                assertEquals("оставить", File(old, "старый").readText())
                assertEquals("добавить", File(old, "новый").readText())
                assertEquals("добавить", File(folder, "новый").readText())
                assertEquals("чужой", File(dest, ".glassfm-part-123").readText())
                assertFalse(File(old, ".файл.glassfm-part-135").exists())
                assertFalse(File(old, "ссылка").exists())
                assertTrue(File(old, "пустая").isDirectory)
                if (kind == OpKind.COPY || waiting) assertEquals("источник", a.readText())
                assertTrue(queue.interrupted.value.isEmpty())
                assertTrue(store.ids().isEmpty())
                assertNull(queue.recover(id, ops))
            }
        }
    }

    @Test
    fun deleteImportsArchivesAndAmbiguousTransfersRequireReviewAndForgetNeverDeletesFiles() = runBlocking {
        val dest = tmp.newFolder()
        val src = File(dest, "выбранное").apply { writeText("файл") }
        val link = File(tmp.newFolder(), "ссылка")
        Files.createSymbolicLink(link.toPath(), src.toPath())
        val plans = listOf(
            OpKind.DELETE to OperationPlan.review(listOf(src.path)),
            OpKind.TRASH to OperationPlan.review(listOf(src.path)),
            OpKind.IMPORT to OperationPlan.review(listOf("content://secret/1"), dest.path),
            OpKind.COMPRESS to OperationPlan.transfer(listOf(src.path), tmp.newFolder().path),
            OpKind.COPY to OperationPlan.transfer(listOf(src.path), dest.path),
            OpKind.COPY to OperationPlan.transfer(listOf(src.path, src.path), tmp.newFolder().path),
            OpKind.MOVE to OperationPlan.transfer(listOf(link.path), dest.path),
            OpKind.MOVE to OperationPlan.transfer(listOf(src.path), "sftp://secret@host/dest"),
            OpKind.COPY to OperationPlan.transfer(List(OperationPlan.MAX_SOURCES + 1) { src.path }, tmp.newFolder().path),
        )
        for ((kind, plan) in plans) {
            val id = save(plan, kind)
            val queue = restart(id)
            assertNull(queue.interrupted.value.single().action)
            assertNull(queue.recover(id, ops))
            assertFalse(log.listFiles()!!.single().readBytes().decodeToString().contains("secret"))
            queue.forget(id)
            assertTrue(queue.interrupted.value.isEmpty())
            assertTrue(store.ids().isEmpty())
            assertEquals("файл", src.readText())
        }
    }

    @Test
    fun replacementOfTargetFolderKeepsRecordForRetryAndChangedSourceIsNotRead() = runBlocking {
        withTimeout(20_000) {
            val src = tmp.newFile().apply { writeText("до") }
            val dest = tmp.newFolder()
            val id = save(OperationPlan.transfer(listOf(src.path), dest.path))
            val queue = restart(id)
            val actual = File(tmp.root, "снятый")
            assertTrue(dest.renameTo(actual))
            assertTrue(dest.mkdir())
            val failed = queue.recover(id, ops)!!.result.await()!!
            assertTrue(failed.errors.isNotEmpty())
            assertTrue(dest.list()!!.isEmpty())
            assertTrue(dest.delete())
            assertTrue(actual.renameTo(dest))
            src.writeText("кто-то изменил")
            queue.interrupted.first { it.singleOrNull()?.busy == false }
            val retried = queue.recover(id, ops)!!.result.await()!!
            assertTrue(retried.errors.isNotEmpty())
            assertTrue(dest.list()!!.isEmpty())
            assertEquals(id, store.ids().single())
            assertEquals("кто-то изменил", src.readText())
        }
    }

    @Test
    fun replacedFolderLinkDoesNotRedirectRecovery() = runBlocking {
        val src = tmp.newFolder()
        val dest = tmp.newFolder()
        val other = tmp.newFolder()
        File(src, "файл").writeText("байты")
        val id = save(OperationPlan.transfer(listOf(src.path), dest.path))
        Files.createSymbolicLink(File(dest, src.name).toPath(), other.toPath())
        val result = restart(id).recover(id, ops)!!.result.await()!!
        assertEquals(1L, result.skipped)
        assertTrue(other.list()!!.isEmpty())
        assertTrue(Files.isSymbolicLink(File(dest, src.name).toPath()))
    }

    @Test
    fun queuedRecoveryReservesOnlyItsOwnRecordUntilCancelledOrDone() = runBlocking {
        withTimeout(20_000) {
            val src = tmp.newFile().apply { writeText("данные") }
            val dest = tmp.newFolder()
            val id = save(OperationPlan.transfer(listOf(src.path), dest.path))
            val queue = restart(id)
            val entered = CompletableDeferred<Unit>()
            val other = queue.start(OpKind.COPY, "занято") {
                entered.complete(Unit)
                awaitCancellation()
            }
            entered.await()
            val operation = queue.recover(id, ops)!!
            assertTrue(queue.interrupted.value.single().busy)
            assertEquals(OpPhase.QUEUED, operation.progress.value.phase)
            assertNull(queue.recover(id, ops))
            queue.forget(id)
            assertEquals(2, store.ids().size)
            queue.cancel(operation.id)
            assertNull(operation.result.await())
            queue.interrupted.first { it.singleOrNull()?.busy == false }
            assertTrue(dest.list()!!.isEmpty())
            queue.cancel(other.id)
            assertNull(other.result.await())
            assertEquals(id, store.ids().single())
            assertNotNull(queue.recover(id, ops)!!.result.await())
            assertEquals("данные", File(dest, src.name).readText())
            assertTrue(store.ids().isEmpty())
        }
    }

    @Test
    fun limitedWorkspaceMustContainEverySourceAndTheDestination() = runBlocking {
        val home = tmp.newFolder()
        val dest = File(home, "приёмник").apply { mkdir() }
        val inside = File(home, "файл").apply { writeText("внутри") }
        val outside = File(tmp.newFolder(), "другой").apply { writeText("снаружи") }
        for (paths in listOf(listOf(inside.path), listOf(inside.path, outside.path))) {
            val id = save(OperationPlan.transfer(paths, dest.path))
            val queue = restart(id)
            val record = queue.interrupted.value.single()
            assertTrue(record.visibleIn(null))
            assertEquals(paths.size == 1, record.visibleIn(home.path))
            assertFalse(record.visibleIn(dest.path))
            queue.forget(id)
        }
        assertFalse(separateRecoveryPaths(listOf("/d/A/sub", "/source/a"), "/d"))
        assertFalse(separateRecoveryPaths(listOf("/d"), "/D/sub"))
        assertTrue(separateRecoveryPaths(listOf("/d/sub/file"), "/d"))
    }

    @Test
    fun failedRetryOfAWaitingTaskNowAppearsInterrupted() = runBlocking {
        val src = tmp.newFile().apply { writeText("раньше") }
        val dest = tmp.newFolder()
        val id = save(OperationPlan.transfer(listOf(src.path), dest.path), waiting = true)
        val queue = restart(id)
        assertTrue(queue.interrupted.value.single().title.startsWith("В очереди"))
        src.writeText("кто-то изменил")
        val result = queue.recover(id, ops)!!.result.await()!!
        assertTrue(result.errors.isNotEmpty())
        assertTrue(queue.interrupted.value.single().title.startsWith("Прервано"))
        assertTrue(restart(id).interrupted.value.single().title.startsWith("Прервано"))
        assertTrue(dest.list()!!.isEmpty())
    }

    @Test
    fun rejectedCancelledAndUnjournalledRequestsNeverExecuteOrLeaveWork() = runBlocking {
        withTimeout(30_000) {
            val queue = queue()
            val starts = AtomicInteger()
            val entered = CompletableDeferred<Unit>()
            val accepted = List(65) {
                queue.start(OpKind.MOVE, "номер $it") {
                    starts.incrementAndGet()
                    entered.complete(Unit)
                    awaitCancellation()
                }
            }
            val refused = queue.start(OpKind.COPY, "лишняя") { error("переполнение") }
            assertEquals(OpPhase.FAILED, refused.progress.value.phase)
            assertFalse(refused.journalReady.await())
            accepted.forEach { assertTrue(it.journalReady.await()) }
            entered.await()
            assertEquals(65, store.ids().size)
            queue.control(queue.commandTarget(queue.operations.value.map { it.snapshot() }), QueueCommand.CANCEL)
            accepted.forEach { assertNull(it.result.await()) }
            assertEquals(1, starts.get())
            assertTrue(store.ids().isEmpty())

            val broken = OperationQueue(scope, journal = OperationJournal(tmp.newFile(), resolver))
            val fail = broken.start(OpKind.DELETE, "ошибка") {
                starts.incrementAndGet()
                OpSummary()
            }
            assertTrue(fail.result.await()!!.errors.isNotEmpty())
            assertFalse(fail.journalReady.await())
            assertEquals(1, starts.get())
        }
    }
}
