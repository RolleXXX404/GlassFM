package app.glassfm.core.fs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicLong

/** Снимок операции для интерфейса и уведомления. */
data class OpSnapshot(
    val id: Long,
    val kind: OpKind,
    val title: String,
    val progress: OpProgress,
    val summary: OpSummary?,
    val startedMs: Long,
)

class Operation internal constructor(val id: Long, val kind: OpKind, val title: String) {
    private val _progress = MutableStateFlow(OpProgress())
    val progress: StateFlow<OpProgress> = _progress.asStateFlow()

    /** Итог; null — операция отменена. */
    val result = CompletableDeferred<OpSummary?>()
    val startedMs = System.currentTimeMillis()

    @Volatile internal var summary: OpSummary? = null
    internal var job: Job? = null
    @Volatile private var pending: CompletableDeferred<Answer>? = null
    private val pausedFlow = MutableStateFlow(false)

    /** На паузе ли (по просьбе человека; движок встанет в ближайшей точке остановки). */
    val isPaused: Boolean get() = pausedFlow.value

    internal val control = object : OpControl {
        override fun update(transform: (OpProgress) -> OpProgress) = _progress.update(transform)

        override val paused: Boolean get() = pausedFlow.value

        override suspend fun checkpoint() {
            if (!pausedFlow.value) return
            val before = _progress.value.phase
            _progress.update { it.copy(phase = OpPhase.PAUSED, bytesPerSecond = 0) }
            try {
                pausedFlow.first { !it }
            } finally {
                _progress.update { it.copy(phase = if (before == OpPhase.PAUSED) OpPhase.RUNNING else before) }
            }
        }

        override suspend fun ask(prompt: Prompt): Answer {
            val waiter = CompletableDeferred<Answer>()
            pending = waiter
            val before = _progress.value.phase
            _progress.update { it.copy(phase = OpPhase.WAITING, prompt = prompt) }
            try {
                return waiter.await()
            } finally {
                pending = null
                _progress.update { it.copy(phase = if (before == OpPhase.WAITING) OpPhase.RUNNING else before, prompt = null) }
            }
        }
    }

    internal fun answer(answer: Answer) {
        pending?.complete(answer)
    }

    internal fun setPaused(paused: Boolean) {
        if (_progress.value.isFinished) return
        pausedFlow.value = paused
        // Флаг — и в прогрессе: экран и уведомление видят паузу сразу, ещё до точки остановки.
        _progress.update { it.copy(paused = paused) }
    }

    internal fun finish(phase: OpPhase, summary: OpSummary?) {
        this.summary = summary
        _progress.update { it.copy(phase = phase, prompt = null) }
        result.complete(if (phase == OpPhase.CANCELLED) null else summary)
    }

    fun snapshot() = OpSnapshot(id, kind, title, progress.value, summary, startedMs)
}

/**
 * Все идущие операции приложения. Живёт в области приложения, а не экрана: копирование
 * продолжается при повороте и уходе в фон (процесс держит служба переднего плана).
 */
class OperationQueue(
    private val scope: CoroutineScope,
    private val finishedVisibleMs: Long = 4_000L,
    /** «По очереди»: тяжёлые операции ([OpKind.heavy]) идут друг за другом, а не одновременно. */
    private val sequential: () -> Boolean = { false },
) {
    /** Пропуск в очередь тяжёлых операций (один на всех, справедливый — по порядку запуска). */
    private val heavyGate = Semaphore(1)
    private val ids = AtomicLong(1)
    private val _operations = MutableStateFlow<List<Operation>>(emptyList())
    val operations: StateFlow<List<Operation>> = _operations.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val snapshots: Flow<List<OpSnapshot>> = _operations.flatMapLatest { ops ->
        if (ops.isEmpty()) flowOf(emptyList())
        else combine(ops.map { it.progress }) { ops.map { it.snapshot() } }
    }

    fun start(kind: OpKind, title: String, block: suspend (OpControl) -> OpSummary): Operation {
        val op = Operation(ids.getAndIncrement(), kind, title)
        _operations.update { it + op }
        op.job = scope.launch(Dispatchers.IO) {
            try {
                val summary = if (kind.heavy && sequential()) {
                    op.control.update { it.copy(phase = OpPhase.QUEUED) }
                    heavyGate.withPermit {
                        op.control.update { it.copy(phase = OpPhase.PREPARING) }
                        // Поставленная на паузу в очереди — стартует уже на паузе.
                        op.control.checkpoint()
                        block(op.control)
                    }
                } else {
                    block(op.control)
                }
                op.finish(OpPhase.DONE, summary)
            } catch (e: CancellationException) {
                op.finish(OpPhase.CANCELLED, null)
            } catch (e: Throwable) {
                op.finish(OpPhase.FAILED, OpSummary(errors = listOf(e.humanMessage())))
            }
            prune(op)
        }
        return op
    }

    /**
     * Завершённое без ошибок через несколько секунд уходит из списка (итог уже показан
     * снекбаром); с ошибками — остаётся, пока его не уберут, но не больше [KEEP_FAILED] штук.
     * Без этого список рос бы весь сеанс, а каждый снимок для экрана перебирал его целиком.
     */
    private suspend fun prune(op: Operation) {
        val clean = op.progress.value.phase != OpPhase.FAILED && op.summary?.errors.isNullOrEmpty()
        if (clean) {
            delay(finishedVisibleMs)
            _operations.update { list -> list.filterNot { it.id == op.id } }
        } else {
            _operations.update { list ->
                val failed = list.filter { it.progress.value.isFinished }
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

    /** Все идущие — на паузу (кнопка в уведомлении) и обратно. */
    fun pauseAll() = _operations.value.forEach { it.setPaused(true) }

    fun resumeAll() = _operations.value.forEach { it.setPaused(false) }

    val anyPaused: Boolean get() = _operations.value.any { it.isPaused && !it.progress.value.isFinished }

    fun answer(id: Long, answer: Answer) {
        find(id)?.answer(answer)
    }

    fun dismiss(id: Long) {
        _operations.update { list -> list.filterNot { it.id == id && it.progress.value.isFinished } }
    }

    fun dismissFinished() {
        _operations.update { list -> list.filterNot { it.progress.value.isFinished } }
    }

    val hasActive: Boolean get() = _operations.value.any { !it.progress.value.isFinished }

    private fun find(id: Long) = _operations.value.firstOrNull { it.id == id }

    private companion object {
        const val KEEP_FAILED = 20
    }
}
