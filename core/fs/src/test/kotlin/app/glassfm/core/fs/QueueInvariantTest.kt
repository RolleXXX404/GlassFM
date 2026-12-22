package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class QueueInvariantTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun tearDown() = scope.cancel()

    @Test
    fun `a notification can control only the operations in its snapshot`() = runBlocking {
        withTimeout(10_000) {
            val queue = OperationQueue(scope, sequential = { true })
            val entered = CompletableDeferred<Unit>()
            val first = queue.start(OpKind.COPY, "копия") {
                entered.complete(Unit)
                awaitCancellation()
            }
            entered.await()
            val started = AtomicInteger()
            val queued = List(8) {
                queue.start(OpKind.MOVE, "в очереди") {
                    started.incrementAndGet()
                    OpSummary()
                }
            }
            val shown = queue.commandTarget(queue.operations.value.map { it.snapshot() })
            val ready = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val later = queue.start(OpKind.COPY, "новая копия") {
                ready.complete(Unit)
                finish.await()
                OpSummary()
            }
            val foreign = OperationQueue(scope)
            val other = foreign.start(OpKind.COPY, "после перезапуска") { awaitCancellation() }
            assertEquals(first.id, other.id)
            foreign.control(shown, QueueCommand.PAUSE)
            assertFalse(other.isPaused)
            foreign.control(shown, QueueCommand.CANCEL)
            assertFalse(other.result.isCompleted)
            foreign.cancel(other.id)
            queue.control(null, QueueCommand.PAUSE)
            queue.control("$shown/неверный", QueueCommand.PAUSE)
            assertFalse(first.isPaused)
            queue.control(shown, QueueCommand.PAUSE)
            assertTrue(first.isPaused && queued.all { it.isPaused })
            assertFalse(later.isPaused)
            queue.control(shown, QueueCommand.RESUME)
            assertFalse(first.isPaused || queued.any { it.isPaused })
            queue.control(shown, QueueCommand.CANCEL)
            assertNull(first.result.await())
            queued.forEach { assertNull(it.result.await()) }
            ready.await()
            assertEquals(0, started.get())
            queue.control(shown, QueueCommand.CANCEL)
            assertFalse(later.result.isCompleted)
            finish.complete(Unit)
            assertEquals(OpSummary(), later.result.await())
        }
    }

    @Test
    fun `a question takes priority over a running or queued operation in any order`() {
        fun op(phase: OpPhase) = OpSnapshot(
            phase.ordinal.toLong(), OpKind.COPY, phase.name, OpProgress(phase), null, 0,
        )
        val waiting = op(OpPhase.WAITING)
        val running = op(OpPhase.RUNNING)
        val paused = op(OpPhase.PAUSED)
        val queued = op(OpPhase.QUEUED)
        val done = op(OpPhase.DONE)
        val all = listOf(done, paused, running, queued, waiting)
        for (i in all.indices) {
            val order = all.drop(i) + all.take(i)
            assertEquals(waiting, order.foregroundOperation())
            assertEquals(running, (order - waiting).foregroundOperation())
        }
        assertNull(listOf(done).foregroundOperation())
    }

    @Test
    fun `cancellation before dispatch still delivers a terminal result`() = runBlocking {
        val queue = OperationQueue(scope)
        scope.cancel()
        for (kind in listOf(OpKind.RENAME, OpKind.MOVE)) {
            val op = queue.start(kind, "отменена") { error("не должна стартовать") }
            assertTrue(op.result.isCompleted)
            assertNull(op.result.await())
            assertEquals(OpPhase.CANCELLED, op.progress.value.phase)
        }
        assertFalse(queue.hasActive)
    }

    @Test
    fun `serial queue preserves order through cancellation saturation and reuse`() = runBlocking {
        withTimeout(15_000) {
            val queue = OperationQueue(scope, sequential = { true })
            val order = ConcurrentLinkedQueue<Int>()
            val expected = mutableListOf<Int>()
            val ids = HashSet<Long>()
            repeat(3) { pass ->
                val release = CompletableDeferred<Unit>()
                val entered = CompletableDeferred<Unit>()
                val first = queue.start(OpKind.MOVE, "занято") {
                    entered.complete(Unit)
                    release.await()
                    OpSummary()
                }
                entered.await()
                fun enqueue(i: Int) = queue.start(OpKind.COPY, i.toString()) {
                    order.add(i)
                    OpSummary(skipped = i.toLong())
                }.also { assertTrue(ids.add(it.id)) }

                val waiting = List(64) { enqueue(pass * 100 + it) }
                val refused = enqueue(-1)
                assertEquals(OpPhase.FAILED, refused.progress.value.phase)
                assertTrue(refused.result.await()!!.errors.isNotEmpty())
                assertTrue(waiting.all { it.progress.value.phase == OpPhase.QUEUED })
                val cancelled = waiting[pass + 1]
                queue.cancel(cancelled.id)
                assertNull(cancelled.result.await())
                val accepted = waiting - cancelled + enqueue(pass * 100 + 64)
                queue.cancel(cancelled.id) // Старая метка не относится к новой заявке.
                val light = queue.start(OpKind.CREATE, "папка") { OpSummary() }
                assertEquals(OpSummary(), light.result.await())
                release.complete(Unit)
                first.result.await()
                for (op in accepted) {
                    val i = op.title.toInt()
                    expected += i
                    assertEquals(i.toLong(), op.result.await()!!.skipped)
                    assertEquals(OpPhase.DONE, op.progress.value.phase)
                }
                assertEquals(expected, order.toList())
            }
            assertFalse(queue.hasActive)
        }
    }

    @Test
    fun `parallel work is bounded and switching to sequential drains older requests`() = runBlocking {
        withTimeout(10_000) {
            var serial = false
            val queue = OperationQueue(scope, sequential = { serial })
            val entered = List(3) { CompletableDeferred<Unit>() }
            val release = List(3) { CompletableDeferred<Unit>() }
            val active = AtomicInteger()
            val parallel = List(3) { i ->
                queue.start(OpKind.COPY, "копия $i") {
                    active.incrementAndGet()
                    entered[i].complete(Unit)
                    release[i].await()
                    active.decrementAndGet()
                    OpSummary()
                }
            }
            entered.forEach { it.await() }
            val next = queue.start(OpKind.EXTRACT, "следующая") { OpSummary() }
            assertEquals(OpPhase.QUEUED, next.progress.value.phase)
            serial = true
            val gate = CompletableDeferred<Unit>()
            val alone = CompletableDeferred<Int>()
            val exclusive = queue.start(OpKind.MOVE, "по очереди") {
                alone.complete(active.get())
                gate.await()
                OpSummary()
            }
            serial = false
            val after = queue.start(OpKind.COPY, "последняя") { OpSummary() }
            release[1].complete(Unit)
            next.result.await()
            assertEquals(OpPhase.QUEUED, exclusive.progress.value.phase)
            release.forEach { it.complete(Unit) }
            parallel.forEach { it.result.await() }
            assertEquals(0, alone.await())
            assertEquals(OpPhase.QUEUED, after.progress.value.phase)
            gate.complete(Unit)
            assertEquals(OpSummary(), after.result.await())
        }
    }

    @Test
    fun `concurrent submissions and cancellations return only their own result`() = runBlocking {
        withTimeout(15_000) {
            val queue = OperationQueue(scope)
            val active = AtomicInteger()
            val peak = AtomicInteger()
            val started = ConcurrentLinkedQueue<Int>()
            val operations = List(48) { index ->
                async(Dispatchers.Default) {
                    val op = queue.start(OpKind.COPY, index.toString()) {
                        started.add(index)
                        peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                        try {
                            yield()
                            if (index % 5 == 0) throw IOException("сбой $index")
                            OpSummary(skipped = index.toLong())
                        } finally {
                            active.decrementAndGet()
                        }
                    }
                    if (index % 3 == 0) queue.cancel(op.id)
                    op
                }
            }.awaitAll()
            assertEquals(operations.size, operations.map { it.id }.distinct().size)
            for ((index, op) in operations.withIndex()) {
                val result = op.result.await()
                val progress = op.progress.value
                when {
                    result == null -> {
                        assertEquals(0, index % 3)
                        assertEquals(OpPhase.CANCELLED, progress.phase)
                    }
                    index % 5 == 0 -> {
                        assertEquals(listOf("сбой $index"), result.errors)
                        assertEquals(OpPhase.FAILED, progress.phase)
                    }
                    else -> {
                        assertEquals(index.toLong(), result.skipped)
                        assertEquals(OpPhase.DONE, progress.phase)
                    }
                }
                op.control.update { it.copy(phase = OpPhase.RUNNING) }
                assertEquals(progress, op.progress.value)
            }
            assertEquals(started.size, started.toSet().size)
            assertTrue(peak.get() in 1..3)
            assertEquals(0, active.get())
            assertFalse(queue.hasActive)
        }
    }

    @Test
    fun `shutdown finishes both running and queued requests`() = runBlocking {
        withTimeout(10_000) {
            val queue = OperationQueue(scope)
            val entered = CompletableDeferred<Unit>()
            val operations = List(32) {
                queue.start(OpKind.EXTRACT, "распаковка") {
                    entered.complete(Unit)
                    awaitCancellation()
                }
            }
            entered.await()
            scope.cancel()
            for (op in operations) {
                assertNull(op.result.await())
                assertEquals(OpPhase.CANCELLED, op.progress.value.phase)
            }
            assertFalse(queue.hasActive)
        }
    }

    @Test
    fun `only one answer can resolve a prompt and an old answer cannot confirm the next one`() = runBlocking {
        withTimeout(10_000) {
            val queue = OperationQueue(scope)
            val file = FileItem("/a", "a", false, 1, 0)
            val prompt = Prompt.Conflict(file, file.copy(path = "/b/a"))
            val answers = mutableListOf<Choice>()
            val op = queue.start(OpKind.COPY, "копия") {
                repeat(2) { _ -> answers += it.ask(prompt).choice }
                OpSummary()
            }
            val first = op.progress.first { it.prompt == prompt }.promptId
            assertTrue(first > 0)
            assertFalse(queue.answer(op.id, first, Answer(Choice.DELETE)))
            assertFalse(queue.answer(op.id, first, Answer(Choice.OK, password = "лишний")))
            val accepted = List(12) {
                async(Dispatchers.Default) { queue.answer(op.id, first, Answer(Choice.REPLACE)) }
            }.awaitAll()
            assertEquals(1, accepted.count { it })
            val second = op.progress.first { it.prompt == prompt && it.promptId != first }.promptId
            assertFalse(queue.answer(op.id, first, Answer(Choice.REPLACE)))
            assertFalse(queue.answer(op.id, first, Answer(Choice.CANCEL)))
            assertTrue(queue.answer(op.id, second, Answer(Choice.SKIP)))
            assertEquals(OpSummary(), op.result.await())
            assertEquals(listOf(Choice.REPLACE, Choice.SKIP), answers)
            assertEquals(0L, op.progress.value.promptId)
            assertFalse(queue.answer(op.id, second, Answer(Choice.REPLACE)))
        }
    }

    @Test
    fun `concurrent password questions reject mixed ids and accidental disclosure`() = runBlocking {
        withTimeout(10_000) {
            val queue = OperationQueue(scope)
            val prompt = Prompt.Password("файл.zip", false)
            val expected = Answer(Choice.OK, password = "пример")
            assertFalse(expected.toString().contains("пример"))
            val ops = List(2) { queue.start(OpKind.EXTRACT, "архив") {
                check(it.ask(prompt) == expected)
                OpSummary()
            } }
            val ids = ops.map { op -> op.progress.first { it.prompt == prompt }.promptId }
            for ((i, op) in ops.withIndex()) {
                assertFalse(queue.answer(op.id, ids[1 - i], expected))
                assertFalse(queue.answer(op.id, ids[i], Answer(Choice.OK)))
                assertFalse(queue.answer(op.id, ids[i], expected.copy(applyToAll = true)))
                assertFalse(queue.answer(op.id, ids[i], Answer(Choice.REPLACE)))
                assertTrue(queue.answer(op.id, ids[i], expected))
                assertEquals(OpSummary(), op.result.await())
            }
        }
    }

    @Test
    fun `cancellation releases paused and waiting operations exactly once`() = runBlocking {
        withTimeout(10_000) {
            val queue = OperationQueue(scope, sequential = { true })
            val waiting = queue.start(OpKind.EXTRACT, "пароль") { control ->
                control.ask(Prompt.Password("a.zip", false))
                OpSummary()
            }
            val request = waiting.progress.first { it.phase == OpPhase.WAITING }.promptId
            val paused = queue.start(OpKind.MOVE, "пауза") { error("не должна стартовать") }
            queue.pause(paused.id)
            val last = queue.start(OpKind.COPY, "после отмены") { OpSummary() }
            queue.cancel(waiting.id)
            assertNull(waiting.result.await())
            paused.progress.first { it.phase == OpPhase.PAUSED }
            queue.cancel(paused.id)
            assertNull(paused.result.await())
            assertEquals(OpSummary(), last.result.await())
            for (op in listOf(paused, waiting)) {
                assertFalse(queue.answer(op.id, request, Answer(Choice.OK, password = "устарел")))
                queue.pause(op.id)
                assertNull(op.progress.value.prompt)
                assertFalse(op.isPaused)
                assertFalse(op.progress.value.paused)
                assertEquals(OpPhase.CANCELLED, op.progress.value.phase)
            }
        }
    }
}
