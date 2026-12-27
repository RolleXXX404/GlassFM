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
}

/** Только сведения для показа. Полномочий на изменение путей из интерфейса нет. */
data class RecoveryNotice(
    val id: String,
    val createdMs: Long,
    val title: String,
    val detail: String,
    val action: RecoveryAction? = null,
    val folder: String? = null,
    val busy: Boolean = false,
)

private fun JournalEntry.notice(): RecoveryNotice = when (val item = change) {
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
        )
    }
}

/**
 * Один экземпляр на процесс. В закрытом каталоге остаются только незавершённые
 * транзакции. Чтение при старте не трогает пользовательские папки и не открывает сеть.
 * Методы записи вызываются движком на потоке ввода-вывода.
 */
class OperationJournal(directory: File, private val resolver: VfsResolver) {
    private val store = JournalStore(directory)
    private var loaded = false
    private val mutex = Mutex()
    private val notices = MutableStateFlow<List<RecoveryNotice>>(emptyList())
    val pending = notices.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) { loadOnce() }

    @Synchronized
    private fun loadOnce() {
        if (loaded) return
        val entries = store.ids().map { id ->
            try {
                store.read(id).notice()
            } catch (_: Exception) {
                RecoveryNotice(id, 0, "Не удалось прочитать запись", "Проверьте файлы вручную. Удаление записи сохранит файлы.")
            }
        }
        loaded = true
        notices.value = entries.sortedBy { it.createdMs }
    }

    /** Сначала загружаем остатки прежнего процесса. Собственные активные записи
     * нельзя принять за прерванные даже при гонке с запуском приложения. */
    internal fun begin(change: JournalChange): Ticket {
        loadOnce()
        val entry = JournalEntry(UUID.randomUUID().toString(), System.currentTimeMillis(), change)
        store.save(entry)
        return Ticket(entry)
    }

    internal inner class Ticket(private val entry: JournalEntry) : Closeable {
        private var done = false

        /** Только после заведомого завершения или успешного отката. */
        fun finish() {
            done = runCatching { store.remove(entry.id) }.isSuccess
        }

        /** При втором сбое предлагаем восстановление уже в текущем сеансе. */
        override fun close() {
            if (!done) notices.update { it + entry.notice() }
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

    internal fun renameStep(v: Vfs, from: String, hidden: String, to: String): RenameStep {
        val original = journalPath(v, from)
        return RenameStep(original, Paths.name(hidden), Paths.name(to), journalStamp(original))
    }

    /** Убирается только конкретная подсказка. Ни резерв, ни результат не удаляются. */
    suspend fun forget(id: String) = withContext(Dispatchers.IO) {
        if (notices.value.none { it.id == id && !it.busy }) return@withContext
        mutex.withLock {
            if (notices.value.any { it.id == id && !it.busy }) removeNotice(id)
        }
    }

    private fun removeNotice(id: String) {
        store.remove(id)
        notices.update { list -> list.filterNot { it.id == id } }
    }

    suspend fun recover(id: String, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        mutex.withLock {
            val notice = notices.value.firstOrNull { it.id == id && it.action != null }
                ?: throw IOException("Запись больше недоступна — проверьте список операций")
            notices.update { list -> list.map { if (it.id == id) it.copy(busy = true) else it } }
            try {
                val entry = try {
                    store.read(id)
                } catch (e: Exception) {
                    throw IOException("Не удалось прочитать запись — проверьте файлы вручную", e)
                }
                if (entry.notice() != notice) throw IOException("Запись изменилась — проверьте список операций")
                ctl.checkpoint()
                val result = when (val change = entry.change) {
                    is JournalChange.Backup -> resolver.restoreBackup(change) { name ->
                        store.save(entry.copy(change = change.copy(restoredAs = name)))
                    }
                    is JournalChange.Renames -> resolver.rollbackRenames(change, ctl)
                }
                if (result.errors.isEmpty()) removeNotice(id)
                result
            } finally {
                notices.update { list -> list.map { if (it.id == id) it.copy(busy = false) else it } }
            }
        }
    }
}
