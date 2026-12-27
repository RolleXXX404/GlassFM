package app.glassfm.core.fs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Снимок операции для интерфейса и уведомления. */
data class OpSnapshot(
    val id: Long,
    val kind: OpKind,
    val title: String,
    val progress: OpProgress,
    val summary: OpSummary?,
    val startedMs: Long,
)

enum class QueueCommand { PAUSE, RESUME, CANCEL }

/** Плашка и уведомление показывают первый вопрос, затем выполняемую операцию. */
fun List<OpSnapshot>.foregroundOperation(): OpSnapshot? {
    var active: OpSnapshot? = null
    var first: OpSnapshot? = null
    for (op in this) {
        val p = op.progress
        if (p.isFinished) continue
        if (p.phase == OpPhase.WAITING) return op
        if (first == null) first = op
        if (active == null && !p.paused && (p.phase == OpPhase.RUNNING || p.phase == OpPhase.PREPARING)) active = op
    }
    return active ?: first
}

class Operation internal constructor(
    val id: Long,
    val kind: OpKind,
    val title: String,
    internal val sequential: Boolean,
) {
    private val _progress = MutableStateFlow(OpProgress(phase = if (kind.heavy) OpPhase.QUEUED else OpPhase.PREPARING))
    val progress: StateFlow<OpProgress> = _progress.asStateFlow()

    /** Итог; null — операция отменена. */
    private val completion = CompletableDeferred<OpSummary?>()
    val result: Deferred<OpSummary?> get() = completion
    val startedMs = System.currentTimeMillis()

    @Volatile internal var summary: OpSummary? = null
    internal lateinit var job: Job
    internal val turn = CompletableDeferred<Unit>()
    /** true только после публикации окончательного плана, включая ожидающие задачи.
     * Существование файла ещё ничего не говорит о готовности предварительной записи. */
    internal val journalReady = CompletableDeferred<Boolean>()
    private class Pending(val id: Long, val prompt: Prompt) {
        val answer = CompletableDeferred<Answer>()
    }

    private val pending = AtomicReference<Pending?>()

    /** На паузе ли (по просьбе человека; движок встанет в ближайшей точке остановки). */
    val isPaused: Boolean get() = _progress.value.paused

    internal val control = object : OpControl {
        override fun update(transform: (OpProgress) -> OpProgress) =
            _progress.update { if (it.isFinished) it else transform(it) }

        override val paused: Boolean get() = isPaused

        override suspend fun checkpoint() {
            currentCoroutineContext().ensureActive()
            if (!paused) return
            val before = _progress.value.phase
            _progress.update { it.copy(phase = OpPhase.PAUSED, bytesPerSecond = 0) }
            try {
                _progress.first { !it.paused }
            } finally {
                _progress.update { it.copy(phase = if (before == OpPhase.PAUSED) OpPhase.RUNNING else before) }
            }
        }

        override suspend fun ask(prompt: Prompt): Answer {
            currentCoroutineContext().ensureActive()
            val request = Pending(promptIds.getAndIncrement(), prompt)
            check(pending.compareAndSet(null, request)) { "Операция уже ожидает ответ" }
            val before = _progress.value.phase
            try {
                _progress.update { it.copy(phase = OpPhase.WAITING, prompt = prompt, promptId = request.id) }
                return request.answer.await()
            } finally {
                _progress.update { it.copy(phase = before, prompt = null, promptId = 0) }
                pending.set(null)
            }
        }
    }

    internal fun answer(promptId: Long, answer: Answer): Boolean {
        val request = pending.get() ?: return false
        if (request.id != promptId || !job.isActive || !request.prompt.accepts(answer.choice)) return false
        if (answer.applyToAll && !request.prompt.canApplyToAll) return false
        if (answer.choice == Choice.OK && answer.password.isNullOrEmpty()) return false
        if (answer.choice != Choice.OK && answer.password != null) return false
        return request.answer.complete(answer)
    }

    internal fun setPaused(paused: Boolean) {
        // Экран и уведомление видят паузу сразу, ещё до точки остановки.
        _progress.update { if (it.isFinished) it else it.copy(paused = paused) }
    }

    internal fun finish(phase: OpPhase, summary: OpSummary?) {
        journalReady.complete(false)
        this.summary = summary
        _progress.update { it.copy(phase = phase, prompt = null, promptId = 0, paused = false, bytesPerSecond = 0) }
        completion.complete(summary)
    }

    fun snapshot() = OpSnapshot(id, kind, title, progress.value, summary, startedMs)

    private companion object {
        val promptIds = AtomicLong(1)
    }
}

/**
 * Все идущие операции приложения. Живёт в области приложения, а не экрана: копирование
 * продолжается при повороте и уходе в фон (процесс держит служба переднего плана).
 */
class OperationQueue(
    private val scope: CoroutineScope,
    private val finishedVisibleMs: Long = 4_000L,
    private val journal: OperationJournal? = null,
    /** «По очереди»: тяжёлые операции ([OpKind.heavy]) идут друг за другом, а не одновременно. */
    private val sequential: () -> Boolean = { false },
) {
    // Кольцевая очередь заявок. Слот освобождается при старте или отмене, а итог остаётся
    // у самой операции по её id. Быстрая заявка не может затереть чужое завершение.
    private val waiting = ArrayDeque<Operation>(MAX_WAITING)
    private val running = HashSet<Operation>()
    private val ids = AtomicLong(1)
    private val session = UUID.randomUUID().toString()
    private val _operations = MutableStateFlow<List<Operation>>(emptyList())
    val operations: StateFlow<List<Operation>> = _operations.asStateFlow()
    val interrupted: StateFlow<List<RecoveryNotice>> = journal?.pending ?: MutableStateFlow(emptyList())

    init {
        if (journal != null) scope.launch(Dispatchers.IO) { journal.load() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val snapshots: Flow<List<OpSnapshot>> = _operations.flatMapLatest { ops ->
        if (ops.isEmpty()) flowOf(emptyList())
        else combine(ops.map { it.progress }) { ops.map { it.snapshot() } }
    }

    fun start(kind: OpKind, title: String, block: suspend (OpControl) -> OpSummary): Operation =
        start(kind, title, OperationPlan.review(), block)

    fun start(kind: OpKind, title: String, plan: OperationPlan, block: suspend (OpControl) -> OpSummary): Operation {
        val op = Operation(ids.getAndIncrement(), kind, title, kind == OpKind.RECOVERY || kind.heavy && sequential())
        var phase = OpPhase.CANCELLED
        var summary: OpSummary? = null
        op.job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            var ticket: OperationJournal.Ticket? = null
            try {
                // Запись ожидающей операции не занимает слот движка. При восстановлении
                // прежняя запись остаётся до конца, вторую на неё не создаём.
                if (kind != OpKind.RECOVERY) ticket = journal?.submit(op, plan)
                op.journalReady.complete(ticket != null)
                if (kind.heavy) op.turn.await()
                op.control.update { it.copy(phase = OpPhase.PREPARING) }
                op.control.checkpoint()
                ticket?.started()
                currentCoroutineContext().ensureActive()
                summary = block(op.control)
                phase = OpPhase.DONE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                summary = OpSummary(errors = listOf(e.humanMessage()))
                phase = OpPhase.FAILED
            } finally {
                ticket?.finish()
                ticket?.close()
            }
        }
        _operations.update { it + op }
        if (kind.heavy && !enqueue(op)) {
            op.job.cancel()
            op.finish(OpPhase.FAILED, OpSummary(errors = listOf("Очередь заполнена — дождитесь завершения операции и повторите")))
            prune(op)
            return op
        }
        // Выполняется ровно один раз, даже при отмене до входа в тело корутины.
        op.job.invokeOnCompletion {
            if (kind.heavy) synchronized(waiting) {
                if (!running.remove(op)) waiting.remove(op)
            }
            op.finish(phase, summary)
            if (kind.heavy) dispatch()
            prune(op)
        }
        if (kind.heavy) dispatch()
        op.job.start()
        return op
    }

    fun recover(id: String, ops: FileOperations): Operation? {
        val record = journal?.reserve(id) ?: return null
        val op = start(OpKind.RECOVERY, record.action!!.label) { journal.recoverReserved(record, it, ops) }
        op.job.invokeOnCompletion { journal.release(id) }
        return op
    }

    suspend fun forget(id: String) {
        journal?.forget(id)
    }

    suspend fun recoveryFiles(id: String): List<RecoveryFile> = journal?.inspect(id).orEmpty()

    private fun enqueue(op: Operation): Boolean = synchronized(waiting) {
        if (waiting.size == MAX_WAITING) return false
        waiting.addLast(op)
        true
    }

    /** Режим запоминаем при подаче. Как DRAIN, последовательная заявка ждёт всех предыдущих
     * и не пускает следующие вперёд, даже если настройка за это время сменилась. */
    private fun dispatch() {
        while (true) {
            val next = synchronized(waiting) {
                if (waiting.isEmpty() || running.size >= MAX_PARALLEL) return
                if (running.isNotEmpty() && (waiting.first().sequential || running.any { it.sequential })) return
                waiting.removeFirst().also { running.add(it) }
            }
            next.turn.complete(Unit)
        }
    }

    /**
     * Завершённое без ошибок через несколько секунд уходит из списка (итог уже показан
     * снекбаром); с ошибками — остаётся, пока его не уберут, но не больше [KEEP_FAILED] штук.
     * Без этого список рос бы весь сеанс, а каждый снимок для экрана перебирал его целиком.
     */
    private fun prune(op: Operation) {
        val clean = op.progress.value.phase != OpPhase.FAILED && op.summary?.errors.isNullOrEmpty()
        if (clean) {
            scope.launch {
                delay(finishedVisibleMs)
                dismiss(op.id)
            }
        } else {
            _operations.update { list ->
                val failed = list.filter { it.progress.value.isFinished && !it.summary?.errors.isNullOrEmpty() }
                if (failed.size <= KEEP_FAILED) list else list - failed.take(failed.size - KEEP_FAILED).toSet()
            }
        }
    }

    fun cancel(id: Long) {
        find(id)?.job?.cancel()
    }

    fun pause(id: Long) {
        find(id)?.setPaused(true)
    }

    fun resume(id: Long) {
        find(id)?.setPaused(false)
    }

    /** В команду попадают только показанные номера. После перезапуска номера могут повториться. */
    fun commandTarget(snapshot: List<OpSnapshot>): String = buildString {
        append(session)
        for (op in snapshot) if (!op.progress.isFinished) append('/').append(op.id)
    }

    fun control(target: String?, command: QueueCommand) {
        val parts = target?.split('/') ?: return
        if (parts.size < 2 || parts.first() != session) return
        val requested = parts.drop(1).mapTo(HashSet()) { it.toLongOrNull() ?: return }
        val selected = _operations.value.filter { it.id in requested && !it.progress.value.isFinished }
        when (command) {
            QueueCommand.PAUSE -> selected.forEach { it.setPaused(true) }
            QueueCommand.RESUME -> selected.forEach { it.setPaused(false) }
            QueueCommand.CANCEL -> {
                // Сначала убираем ожидающие заявки. Иначе завершение первой может запустить следующую.
                synchronized(waiting) { waiting.removeAll(selected.toSet()) }
                selected.forEach { it.job.cancel() }
            }
        }
    }

    val anyPaused: Boolean get() = _operations.value.any { it.isPaused && !it.progress.value.isFinished }

    /** Повторное нажатие, устаревший диалог и ответ на другой вопрос не меняют операцию. */
    fun answer(id: Long, promptId: Long, answer: Answer): Boolean = find(id)?.answer(promptId, answer) == true

    fun dismiss(id: Long) {
        _operations.update { list -> list.filterNot { it.id == id && it.progress.value.isFinished } }
    }

    fun dismissFinished() {
        _operations.update { list -> list.filterNot { it.progress.value.isFinished } }
    }

    val hasActive: Boolean get() = _operations.value.any { !it.progress.value.isFinished }

    private fun find(id: Long) = _operations.value.firstOrNull { it.id == id }

    private companion object {
        const val MAX_PARALLEL = 3
        const val MAX_WAITING = 64
        const val KEEP_FAILED = 20
    }
}
