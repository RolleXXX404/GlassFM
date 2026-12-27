package app.glassfm.core.fs

import app.glassfm.core.model.Paths
import app.glassfm.core.model.objectsLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.UUID

enum class RecoveryAction(val label: String) {
    RESTORE_BACKUP("Вернуть прежнюю версию"),
    ROLLBACK_RENAMES("Вернуть имена"),
    COPY_MISSING("Докопировать"),
}

/** Для локальной операции [source] содержит путь, для проверки сервера только имя. */
data class RecoveryFile(val source: String, val temporaryName: String? = null, val newName: String? = null)

/** Только сведения для показа. Полномочий на изменение путей из интерфейса нет. */
data class RecoveryNotice(
    val id: String,
    val createdMs: Long,
    val title: String,
    val detail: String,
    val action: RecoveryAction? = null,
    val folder: String? = null,
    val busy: Boolean = false,
    val hasFileList: Boolean = false,
    internal val order: Long = 0,
    internal val checksum: Long? = null,
    private val commonRoot: String? = folder,
) {
    /** В режиме одной папки не показываем даже имена из остальных хранилищ. */
    fun visibleIn(home: String?): Boolean = home == null ||
        commonRoot != null && Paths.isSameOrInside(commonRoot, home) && (folder == null || Paths.isSameOrInside(folder, home))
}

internal fun commonRoot(paths: Sequence<String>): String? {
    var root: String? = null
    for (path in paths) {
        if (!validJournalPath(path)) return null
        var current = root ?: path
        while (!Paths.isSameOrInside(path, current)) current = Paths.parent(current) ?: return null
        root = current
    }
    return root
}

private fun JournalEntry.notice(): RecoveryNotice = when (val item = change) {
    is JournalChange.Work -> item.notice(id, createdMs)
    is JournalChange.Backup -> {
        val folder = Paths.parent(item.original).takeIf { item.original.startsWith('/') }
        val safe = item.before != null && folder != null
        RecoveryNotice(
            id, createdMs, "Замена · ${Paths.name(item.original)}",
            "Резервная версия · ${item.hidden}\n" + if (safe) "Если имя занято, прежняя версия появится рядом."
            else "Проверьте оба имени вручную. Для возврата нет данных о версии файла.",
            RecoveryAction.RESTORE_BACKUP.takeIf { safe }, folder,
        )
    }
    is JournalChange.Renames -> {
        val first = item.steps.first()
        val safe = item.steps.all { it.before != null && it.original.startsWith('/') }
        RecoveryNotice(
            id, createdMs, "Переименование · ${objectsLabel(item.steps.size.toLong())}",
            "${Paths.name(first.original)} → ${first.target}\n" +
                if (safe) "Если переименование прервалось, вернём прежние имена. Завершённую операцию сохраним."
                else "Проверьте скрытые имена вручную, в том числе ${first.hidden}",
            RecoveryAction.ROLLBACK_RENAMES.takeIf { safe },
            Paths.parent(first.original).takeIf { first.original.startsWith('/') },
            hasFileList = true,
            commonRoot = commonRoot(item.steps.asSequence().map { it.original }),
        )
    }
}.copy(checksum = checksum)

/**
 * Один экземпляр на процесс. В закрытом каталоге остаются только незавершённые
 * транзакции. Чтение при старте не трогает пользовательские папки и не открывает сеть.
 * Методы записи вызываются движком на потоке ввода-вывода.
 */
class OperationJournal(directory: File, private val resolver: VfsResolver) {
    private val store = JournalStore(directory)
    private var loaded = false
    private val mutex = Mutex()
    private val submission = Mutex()
    private val selection = Mutex()
    private val notices = MutableStateFlow<List<RecoveryNotice>>(emptyList())
    val pending = notices.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        try {
            loadOnce()
        } catch (_: IOException) {
            notices.update { it.ifEmpty { listOf(RecoveryNotice("", 0, "Журнал недоступен", "Проверьте свободное место и перезапустите приложение.")) } }
        }
    }

    @Synchronized
    private fun loadOnce() {
        if (loaded) return
        val entries = store.ids(cleanTemps = true).map(::readNotice)
        loaded = true
        notices.value = entries.sortedWith(compareBy<RecoveryNotice> { it.order > 0 }.thenBy { it.createdMs }.thenBy { it.order })
    }

    private fun readNotice(id: String): RecoveryNotice = try {
        store.read(id).notice()
    } catch (_: Exception) {
        RecoveryNotice(id, 0, "Не удалось прочитать запись", "Проверьте файлы вручную. Удаление записи сохранит файлы.")
    }

    /** Сначала загружаем остатки прежнего процесса. Собственные активные записи
     * нельзя принять за прерванные даже при гонке с запуском приложения. */
    internal fun begin(change: JournalChange, createdMs: Long = System.currentTimeMillis()): Ticket {
        loadOnce()
        val entry = JournalEntry(UUID.randomUUID().toString(), createdMs, change)
        return Ticket(entry, store.save(entry))
    }

    internal suspend fun submit(op: Operation, plan: OperationPlan): Ticket {
        val hint = plan.hint(resolver, op)
        if (!plan.canResume(hint)) return submission.withLock { begin(hint, op.startedMs) }
        // Если чтение выборки займёт время, оставляем подсказку ещё до первого stat.
        // Другие заявки могут зарегистрироваться, не дожидаясь завершения чтения.
        val early = if (hint.waiting || hint.count > 64 || selection.isLocked) {
            submission.withLock { begin(hint.copy(waiting = true), op.startedMs) }
        } else null
        try {
            val work = selection.withLock { plan.capture(resolver, hint) }
            if (early == null) return submission.withLock { begin(work, op.startedMs) }
            if (work.sources.isNotEmpty() || op.turn.isCompleted) early.update(work.copy(waiting = !op.turn.isCompleted))
            return early
        } catch (e: Throwable) {
            early?.finish()
            early?.close()
            throw e
        }
    }

    /** В очереди до 64 ожидающих задач. Списки версий могут занимать мегабайты,
     * поэтому после записи сохраняем только ссылку на неё и контрольную сумму. */
    internal inner class Ticket(entry: JournalEntry, private var checksum: Long) : Closeable {
        private val id = entry.id
        private val createdMs = entry.createdMs
        private var waiting = (entry.change as? JournalChange.Work)?.waiting == true
        private var done = false

        fun started() {
            if (!waiting) return
            val work = try {
                store.read(id, checksum).change as? JournalChange.Work
            } catch (e: Exception) {
                throw IOException("Не удалось проверить запись очереди — повторите операцию", e)
            }
            if (work == null || !work.waiting) throw IOException("Запись очереди изменилась — повторите операцию")
            update(work.copy(waiting = false))
        }

        fun update(work: JournalChange.Work) {
            checksum = store.save(JournalEntry(id, createdMs, work))
            waiting = work.waiting
        }

        /** Только после заведомого завершения или успешного отката. */
        fun finish() {
            done = runCatching { store.remove(id) }.isSuccess
        }

        /** При втором сбое предлагаем восстановление уже в текущем сеансе. */
        override fun close() {
            if (done) return
            val notice = readNotice(id)
            notices.update { it + notice }
        }
    }

    internal fun beforeBackup(v: Vfs, target: String, hidden: String, replacement: String): Ticket {
        val original = journalPath(v, target)
        val before = journalStamp(original)
        val ready = if (before == null) null else journalStamp(journalPath(v, replacement))
        val ticket = begin(JournalChange.Backup(original, Paths.name(hidden), before, ready))
        try {
            // Синхронизация записи с диском могла занять время.
            if (before != null && (journalStamp(original) != before || !vacant(hidden))) changed()
        } catch (e: Throwable) {
            ticket.finish()
            ticket.close()
            throw e
        }
        return ticket
    }

    internal fun renameStep(v: Vfs, from: String, hidden: String, to: String, selection: JournalSelection? = null): RenameStep {
        val original = journalPath(v, from)
        val stamp = if (selection != null) selection.capture(original) else journalStamp(original)
        return RenameStep(original, Paths.name(hidden), Paths.name(to), stamp)
    }

    /** Резервируем даже во время ожидания места в очереди. Повторное нажатие
     * и отложенное подтверждение удаления не могут забрать ту же запись. */
    internal fun reserve(id: String, forget: Boolean = false): RecoveryNotice? {
        while (true) {
            val entries = notices.value
            val notice = entries.firstOrNull { it.id == id && !it.busy && (forget || it.action != null) } ?: return null
            if (notices.compareAndSet(entries, entries.map { if (it.id == id) it.copy(busy = true) else it })) return notice
        }
    }

    internal fun release(id: String) {
        notices.update { list -> list.map { if (it.id == id) it.copy(busy = false) else it } }
    }

    /** Убирается только конкретная подсказка. Ни резерв, ни результат не удаляются. */
    suspend fun forget(id: String) = withContext(Dispatchers.IO) {
        reserve(id, forget = true) ?: return@withContext
        try {
            removeNotice(id)
        } finally {
            release(id)
        }
    }

    private fun removeNotice(id: String) {
        if (id.isNotEmpty()) store.remove(id)
        notices.update { list -> list.filterNot { it.id == id } }
    }

    private fun savePending(entry: JournalEntry) {
        val updated = entry.copy(checksum = store.save(entry)).notice().copy(busy = true)
        notices.update { list -> list.map { if (it.id == entry.id) updated else it } }
    }

    private fun checkedEntry(notice: RecoveryNotice): JournalEntry {
        val entry = try {
            // В карточке виден только первый путь. Сверяем запись целиком.
            store.read(notice.id, notice.checksum)
        } catch (e: Exception) {
            throw IOException("Не удалось прочитать запись — проверьте файлы вручную", e)
        }
        if (entry.notice() != notice) throw IOException("Запись изменилась — проверьте список операций")
        return entry
    }

    /** Чтение состава не требует подключённой карты, соединения с сервером или прав Shizuku. */
    internal suspend fun inspect(id: String): List<RecoveryFile> = withContext(Dispatchers.IO) {
        val notice = notices.value.firstOrNull { it.id == id && it.hasFileList && !it.busy }
            ?: throw IOException("Состав операции больше недоступен")
        val files = when (val change = checkedEntry(notice).change) {
            is JournalChange.Work -> change.sources.map { RecoveryFile(it.path) }
            is JournalChange.Renames -> change.steps.map { RecoveryFile(it.original, it.hidden, it.target) }
            is JournalChange.Backup -> emptyList()
        }
        if (notice !in notices.value) throw IOException("Запись изменилась — проверьте список операций")
        files
    }

    internal suspend fun recover(id: String, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val notice = reserve(id) ?: throw IOException("Запись больше недоступна — проверьте список операций")
        try {
            recoverReserved(notice, ctl)
        } finally {
            release(id)
        }
    }

    internal suspend fun recoverReserved(notice: RecoveryNotice, ctl: OpControl, ops: FileOperations? = null): OpSummary =
        mutex.withLock {
            val id = notice.id
            val entry = checkedEntry(notice)
            ctl.checkpoint()
            val result = when (val change = entry.change) {
                is JournalChange.Backup -> resolver.restoreBackup(change) { name ->
                    savePending(entry.copy(change = change.copy(restoredAs = name)))
                }
                is JournalChange.Renames -> resolver.rollbackRenames(change, ctl)
                is JournalChange.Work -> {
                    if (ops == null) throw IOException("Запустите восстановление из очереди операций")
                    val running = change.copy(waiting = false)
                    if (change.waiting) savePending(entry.copy(change = running))
                    ops.copyMissing(running, ctl)
                }
            }
            if (result.errors.isEmpty()) removeNotice(id)
            result
        }
}
