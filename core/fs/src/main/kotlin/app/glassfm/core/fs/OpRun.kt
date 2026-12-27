package app.glassfm.core.fs

import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.util.function.LongSupplier
import java.util.zip.Checksum

/** Размеры из листинга или заголовка архива нельзя складывать с переполнением. */
fun addByteCount(total: Long, bytes: Long): Long {
    if (total < 0 || bytes < 0 || bytes > Long.MAX_VALUE - total) {
        throw IOException("Некорректный общий размер — проверьте источник файлов")
    }
    return total + bytes
}

/**
 * Состояние одного выполнения операции: счётчики прогресса (с прореживанием обновлений),
 * скорость, ответы «для всех», итог для отмены. Живёт в одной корутине — без синхронизации.
 */
class OpRun internal constructor(private val ctl: OpControl, private val clock: LongSupplier) {
    constructor(ctl: OpControl) : this(ctl, LongSupplier(System::nanoTime))

    private var filePolicy: Choice? = null
    private var dirPolicy: Choice? = null
    private var noTrashFilePolicy: Choice? = null
    private var noTrashDirPolicy: Choice? = null

    // Один буфер принадлежит одной операции до её завершения. Копирование и проверка
    // идут по очереди, а при transferTo без проверки этот буфер вообще не выделяется.
    internal val copyBuffer by lazy(LazyThreadSafetyMode.NONE) { ByteArray(256 * 1024) }
    private val checksum by lazy(LazyThreadSafetyMode.NONE, ::copyChecksum)

    internal fun beginChecksum(): Checksum = checksum.apply { reset() }

    val transfers = ArrayList<Transfer>()
    val trashed = ArrayList<TrashedEntry>()
    val created = ArrayList<String>()
    val errors = ArrayList<String>()
    var skipped = 0L
    internal var permanentlyDeleted = 0

    /** Известная часть объёма нужна для проверки свободного места даже при неполной оценке. */
    var plannedBytes = 0L
        private set
    var doneBytes = 0L
        private set
    var doneItems = 0L
        private set
    private var current: String? = null

    private var transferred = 0L
    private var windowStart = clock.asLong
    private var lastEmit = windowStart - EMIT_NS
    private var windowBytes = 0L
    private var speed = 0L

    fun preparing(counted: Long, where: String?) {
        val now = clock.asLong
        if (now - lastEmit < EMIT_NS) return
        lastEmit = now
        ctl.update { it.copy(phase = OpPhase.PREPARING, totalItems = counted, current = where) }
    }

    @JvmOverloads
    fun start(items: Long, bytes: Long, sizeKnown: Boolean = true) {
        plannedBytes = addByteCount(0, bytes)
        doneItems = 0
        doneBytes = 0
        transferred = 0
        current = null
        restartSpeed()
        ctl.update {
            it.copy(
                phase = OpPhase.RUNNING, totalItems = items, totalBytes = if (sizeKnown) bytes else 0,
                doneItems = 0, doneBytes = 0, current = null, bytesPerSecond = 0,
            )
        }
    }

    fun current(name: String) {
        current = name
        emit()
    }

    fun bytes(n: Long) {
        doneBytes = addByteCount(doneBytes, n)
        transferred += n
        emit()
    }

    fun item() {
        doneItems = addByteCount(doneItems, 1)
        emit()
    }

    /** Пропуск или мгновенный перенос целого поддерева: сразу засчитываем его объём. */
    fun advance(items: Long, bytes: Long) {
        val newItems = addByteCount(doneItems, items)
        doneBytes = addByteCount(doneBytes, bytes)
        doneItems = newItems
        emit()
    }

    fun error(message: String) {
        errors += message
    }

    fun emit(force: Boolean = false) {
        val now = clock.asLong
        if (!force && now - lastEmit < EMIT_NS) return
        lastEmit = now
        val window = now - windowStart
        if (window >= SPEED_WINDOW_NS) {
            // В скорость входят только переданные байты. Умножение 10 ГБ на 10^9 уже не помещается в Long.
            val instant = (transferred - windowBytes).toDouble() * 1_000_000_000 / window
            speed = if (speed == 0L) instant.toLong() else ((speed * 2.0 + instant) / 3).toLong()
            windowStart = now
            windowBytes = transferred
        }
        val items = doneItems
        val bytes = doneBytes
        val name = current
        val bps = speed
        ctl.update { it.copy(doneItems = items, doneBytes = bytes, current = name, bytesPerSecond = bps) }
    }

    /**
     * Точка остановки: на паузе ждёт продолжения. После паузы окно скорости начинается заново,
     * иначе простой занизил бы скорость и раздул оставшееся время.
     */
    suspend fun checkpoint() {
        if (!ctl.paused) return
        emit(force = true)
        ctl.checkpoint()
        restartSpeed()
    }

    private fun restartSpeed() {
        windowStart = clock.asLong
        windowBytes = transferred
        speed = 0
    }

    private suspend fun ask(prompt: Prompt): Answer {
        emit(force = true)
        val answer = ctl.ask(prompt)
        restartSpeed()
        ctl.update { if (it.bytesPerSecond == 0L) it else it.copy(bytesPerSecond = 0) }
        return answer
    }

    /** То же для кода без корутин (потоки архиваторов): паузу ждём, блокируя поток, — отмена [job] её прервёт. */
    fun checkpointBlocking(job: kotlinx.coroutines.Job) {
        if (ctl.paused) kotlinx.coroutines.runBlocking(job) { checkpoint() }
    }

    /** Решение по вопросу: из запомненного «для всех» или у человека. Отмена бросает исключение. */
    suspend fun resolve(prompt: Prompt): Choice {
        // Смена типа может означать удаление целого дерева. Запрашиваем её отдельно каждый раз.
        val remembered = if (!prompt.canApplyToAll) null else when (prompt) {
            is Prompt.Conflict -> if (prompt.source.isDirectory) dirPolicy else filePolicy
            is Prompt.NoTrash -> if (prompt.item.isDirectory) noTrashDirPolicy else noTrashFilePolicy
            is Prompt.Password -> null
        }
        if (remembered != null) return remembered
        val answer = ask(prompt)
        if (answer.choice == Choice.CANCEL) throw CancellationException("Отменено")
        if (!prompt.accepts(answer.choice)) throw IOException("Недопустимый ответ на запрос операции")
        if (answer.applyToAll && prompt.canApplyToAll) {
            when (prompt) {
                is Prompt.Conflict -> if (prompt.source.isDirectory) dirPolicy = answer.choice else filePolicy = answer.choice
                is Prompt.NoTrash -> if (prompt.item.isDirectory) noTrashDirPolicy = answer.choice else noTrashFilePolicy = answer.choice
                is Prompt.Password -> Unit
            }
        }
        return answer.choice
    }

    /** Пароль к архиву; null — человек отказался. */
    suspend fun password(archiveName: String, retry: Boolean): String? {
        val answer = ask(Prompt.Password(archiveName, retry))
        return if (answer.choice == Choice.OK) answer.password else null
    }

    fun summary(): OpSummary {
        ctl.update { it.copy(doneItems = doneItems, doneBytes = doneBytes, current = null, bytesPerSecond = 0) }
        return OpSummary(transfers.toList(), trashed.toList(), created.toList(), skipped, errors.toList(), permanentlyDeleted)
    }

    private companion object {
        const val EMIT_NS = 100_000_000L
        const val SPEED_WINDOW_NS = 700_000_000L
    }
}
