package app.glassfm.core.fs

import kotlinx.coroutines.CancellationException
import java.io.IOException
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
class OpRun(private val ctl: OpControl) {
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

    private var totalBytes = 0L
    private var totalItems = 0L

    /** Сколько байтов предстоит записать (после подсчёта). */
    val plannedBytes: Long get() = totalBytes
    var doneBytes = 0L
        private set
    var doneItems = 0L
        private set
    private var current: String? = null

    private var lastEmit = 0L
    private var windowStart = System.nanoTime()
    private var windowBytes = 0L
    private var speed = 0L

    fun preparing(counted: Long, where: String?) {
        val now = System.nanoTime()
        if (now - lastEmit < EMIT_NS) return
        lastEmit = now
        ctl.update { it.copy(phase = OpPhase.PREPARING, totalItems = counted, current = where) }
    }

    fun start(items: Long, bytes: Long) {
        totalItems = items
        totalBytes = bytes
        windowStart = System.nanoTime()
        ctl.update { it.copy(phase = OpPhase.RUNNING, totalItems = items, totalBytes = bytes, doneItems = 0, doneBytes = 0) }
    }

    fun current(name: String) {
        current = name
        emit()
    }

    fun bytes(n: Long) {
        doneBytes += n
        emit()
    }

    fun item() {
        doneItems++
        emit()
    }

    /** Пропуск или мгновенный перенос целого поддерева: сразу засчитываем его объём. */
    fun advance(items: Long, bytes: Long) {
        doneItems += items
        doneBytes += bytes
        emit()
    }

    fun error(message: String) {
        errors += message
    }

    fun emit(force: Boolean = false) {
        val now = System.nanoTime()
        if (!force && now - lastEmit < EMIT_NS) return
        lastEmit = now
        val window = now - windowStart
        if (window >= SPEED_WINDOW_NS) {
            val instant = (doneBytes - windowBytes) * 1_000_000_000L / window
            speed = if (speed == 0L) instant else (speed * 2 + instant) / 3
            windowStart = now
            windowBytes = doneBytes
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
        windowStart = System.nanoTime()
        windowBytes = doneBytes
        speed = 0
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
        emit(force = true)
        val answer = ctl.ask(prompt)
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
        emit(force = true)
        val answer = ctl.ask(Prompt.Password(archiveName, retry))
        return if (answer.choice == Choice.OK) answer.password else null
    }

    fun summary(): OpSummary {
        ctl.update { it.copy(doneItems = maxOf(it.doneItems, it.totalItems), doneBytes = maxOf(it.doneBytes, it.totalBytes), current = null) }
        return OpSummary(transfers.toList(), trashed.toList(), created.toList(), skipped, errors.toList())
    }

    private companion object {
        const val EMIT_NS = 100_000_000L
        const val SPEED_WINDOW_NS = 700_000_000L
    }
}
