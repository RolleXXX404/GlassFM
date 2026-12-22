package app.glassfm.core.fs

import app.glassfm.core.model.FileItem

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
    /** Доля выполненного 0..1; null — пока неизвестно. */
    val fraction: Float?
        get() = when {
            totalBytes > 0 -> (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            totalItems > 0 -> (doneItems.toFloat() / totalItems).coerceIn(0f, 1f)
            else -> null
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
