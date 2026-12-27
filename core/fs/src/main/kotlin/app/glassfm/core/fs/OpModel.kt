package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.formatBytes
import app.glassfm.core.model.formatEta
import app.glassfm.core.model.formatSpeed
import app.glassfm.core.model.objectsLabel

/** [heavy] — гоняет данные по диску или сети: в режиме «по очереди» такие идут друг за другом. */
enum class OpKind(val verb: String, val heavy: Boolean) {
    COPY("Копирование", true),
    MOVE("Перемещение", true),
    DELETE("Удаление", true),
    TRASH("Удаление в корзину", false),
    RESTORE("Восстановление", false),
    EMPTY_TRASH("Очистка корзины", true),
    RENAME("Переименование", false),
    CREATE("Создание", false),
    COMPRESS("Сжатие", true),
    EXTRACT("Распаковка", true),
    CHECKSUM("Контрольные суммы", true),
    IMPORT("Сохранение", true),
    RECOVERY("Восстановление операции", true),
}

/** [QUEUED] — ждёт свободного места для запуска, [PAUSED] — остановлена человеком. */
enum class OpPhase { QUEUED, PREPARING, RUNNING, WAITING, PAUSED, DONE, FAILED, CANCELLED }

/** Вопрос человеку посреди операции. */
sealed interface Prompt {
    val canApplyToAll: Boolean get() = false

    /** В папке назначения уже есть объект с таким именем. */
    data class Conflict(val source: FileItem, val target: FileItem, val allowTypeChange: Boolean = true) : Prompt {
        val sameType: Boolean get() = source.isDirectory == target.isDirectory
        val canReplace: Boolean get() = !target.isSymlink && (sameType || allowTypeChange)
        override val canApplyToAll: Boolean get() = sameType && !source.isSymlink && !target.isSymlink
    }

    /** Корзины для объекта нет (сеть, корень устройства, другой том): удалить безвозвратно? */
    data class NoTrash(val item: FileItem, val reason: String) : Prompt {
        override val canApplyToAll: Boolean get() = !item.isSymlink
    }

    /** Архив зашифрован; [retry] — предыдущий пароль не подошёл. */
    data class Password(val archiveName: String, val retry: Boolean) : Prompt
}

enum class Choice { REPLACE, SKIP, KEEP_BOTH, DELETE, CANCEL, OK }

internal fun Prompt.accepts(choice: Choice): Boolean = choice == Choice.CANCEL || when (this) {
    is Prompt.Conflict -> choice == Choice.KEEP_BOTH || choice == Choice.SKIP || (choice == Choice.REPLACE && canReplace)
    is Prompt.NoTrash -> choice == Choice.DELETE || choice == Choice.SKIP
    is Prompt.Password -> choice == Choice.OK
}

data class Answer(val choice: Choice, val applyToAll: Boolean = false, val password: String? = null) {
    override fun toString() = "Answer(choice=$choice, applyToAll=$applyToAll)"
}

data class OpProgress(
    val phase: OpPhase = OpPhase.PREPARING,
    val totalBytes: Long = 0,
    val doneBytes: Long = 0,
    val totalItems: Long = 0,
    val doneItems: Long = 0,
    /** Что обрабатывается сейчас (имя). */
    val current: String? = null,
    val bytesPerSecond: Long = 0,
    val prompt: Prompt? = null,
    /** Поставлена на паузу человеком (фаза станет [OpPhase.PAUSED] в ближайшей точке остановки). */
    val paused: Boolean = false,
    /** У каждого показа вопроса свой номер, даже если его текст совпал с предыдущим. */
    val promptId: Long = 0,
) {
    private val byteEstimate: Boolean get() = totalBytes > 0 && doneBytes in 0..totalBytes
    private val itemEstimate: Boolean get() = totalItems > 0 && doneItems in 0..totalItems

    /** Доля выполненного 0..1; null — пока неизвестно. */
    val fraction: Float?
        get() = when {
            phase == OpPhase.PREPARING || phase == OpPhase.QUEUED -> null
            byteEstimate -> doneBytes.toFloat() / totalBytes
            itemEstimate -> doneItems.toFloat() / totalItems
            else -> null
        }

    /** Для карточки и системного уведомления используем одну оценку. */
    fun amountLabel(): String = when {
        byteEstimate -> "${formatBytes(doneBytes)} из ${formatBytes(totalBytes)}"
        itemEstimate -> "$doneItems из $totalItems"
        doneBytes > 0 -> formatBytes(doneBytes)
        doneItems > 0 -> objectsLabel(doneItems)
        else -> "Подготовка…"
    }

    fun transferLabel(): String = when {
        phase == OpPhase.PAUSED -> "На паузе · ${amountLabel()}"
        paused -> "Останавливается…"
        else -> buildString {
            append(amountLabel())
            if (bytesPerSecond > 0) {
                append(" · ${formatSpeed(bytesPerSecond)}")
                if (byteEstimate && doneBytes < totalBytes) {
                    val seconds = 1 + (totalBytes - doneBytes - 1) / bytesPerSecond
                    append(" · ${formatEta(seconds)}")
                }
            }
        }
    }

    val isFinished: Boolean get() = phase == OpPhase.DONE || phase == OpPhase.FAILED || phase == OpPhase.CANCELLED
}

/** Что куда легло: основа для отмены. */
data class Transfer(val from: String, val to: String)

data class TrashedEntry(val original: String, val trashedPath: String)

data class OpSummary(
    val transfers: List<Transfer> = emptyList(),
    val trashed: List<TrashedEntry> = emptyList(),
    val created: List<String> = emptyList(),
    val skipped: Long = 0,
    val errors: List<String> = emptyList(),
    /** Успешные удаления верхнего уровня, без вложенных объектов и перемещений в корзину. */
    val permanentlyDeleted: Int = 0,
    /** Сколько отсутствовавших файлов и папок добавлено при продолжении из журнала. */
    val recovered: Long = 0,
)

/** Связь операции с миром: прогресс, вопросы и пауза. Отмена — отменой корутины. */
interface OpControl {
    fun update(transform: (OpProgress) -> OpProgress)
    suspend fun ask(prompt: Prompt): Answer

    /** Операцию поставили на паузу: движок остановится в ближайшей точке [checkpoint]. */
    val paused: Boolean get() = false

    /** Точка остановки: на паузе — ждёт продолжения (отмена при этом работает). */
    suspend fun checkpoint() {}
}

/** Для операций без интерфейса (тесты, фоновая очистка корзины): на любой вопрос — [default]. */
class SilentControl(private val default: Answer = Answer(Choice.SKIP)) : OpControl {
    @Volatile var last: OpProgress = OpProgress()
        private set
    val prompts = ArrayList<Prompt>()
    override fun update(transform: (OpProgress) -> OpProgress) { last = transform(last) }
    override suspend fun ask(prompt: Prompt): Answer { prompts += prompt; return default }
}

class TrashUnavailableException(reason: String) : java.io.IOException(reason)
