package app.glassfm.core.fs

import app.glassfm.core.model.Paths
import app.glassfm.core.model.objectsLabel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

/**
 * Описание задачи для перезапуска. В нём нет замыкания, заголовка диалога, ответов
 * или параметров подключения. Повтор разрешён только обычной вставке в другую папку.
 */
class OperationPlan private constructor(
    private val paths: List<String>,
    private val folder: String?,
    private val count: Int,
    private val transfer: Boolean,
) {
    companion object {
        fun review(paths: List<String> = emptyList(), folder: String? = null, count: Int = paths.size) =
            OperationPlan(paths.take(1), folder, count.coerceAtLeast(0), false)

        fun transfer(paths: List<String>, folder: String) =
            if (paths.size in 1..MAX_SOURCES) OperationPlan(paths.toList(), folder, paths.size, true)
            else review(paths, folder)

        internal const val MAX_SOURCES = 8192
    }

    internal fun hint(resolver: VfsResolver, op: Operation): JournalChange.Work {
        fun local(path: String?) = path?.takeIf { validJournalPath(it) && resolver.vfsFor(it) is LocalVfs }
        val destination = local(folder)
        val first = local(paths.firstOrNull())
        return JournalChange.Work(op.kind, op.id, op.kind.heavy && !op.turn.isCompleted, count, first, destination)
    }

    internal fun canResume(hint: JournalChange.Work): Boolean =
        transfer && hint.destination != null && hint.first != null && (hint.kind == OpKind.COPY || hint.kind == OpKind.MOVE)

    internal suspend fun capture(resolver: VfsResolver, hint: JournalChange.Work): JournalChange.Work {
        val destination = hint.destination ?: return hint
        if (!separateRecoveryPaths(paths, destination)) return hint
        return try {
            val destKey = directoryKey(destination) ?: return hint
            val sources = snapshot(resolver, destKey) ?: return hint
            hint.copy(destinationKey = destKey, sources = sources)
        } catch (_: IOException) {
            hint
        } catch (_: SecurityException) {
            hint
        }
    }

    private suspend fun snapshot(resolver: VfsResolver, destKey: String): List<JournalSource>? {
        val sources = ArrayList<JournalSource>(paths.size)
        val parents = JournalSelection()
        val ctx = currentCoroutineContext()
        var budget = 4 * 1024 * 1024
        for (path in paths) {
            ctx.ensureActive()
            if (!validJournalPath(path) || resolver.vfsFor(path) !is LocalVfs) return null
            val version = parents.capture(path) ?: return null
            if (version.parentKey == destKey || version.key == destKey) return null
            // writeUTF использует до трёх байтов на единицу UTF-16. Если подробный
            // план слишком велик, сама операция всё равно может выполниться.
            budget -= 3 * (path.length + version.key.length + version.parentKey.length) + 32
            if (budget < 0) return null
            sources += JournalSource(path, version)
        }
        parents.verify()
        return sources
    }
}

internal data class JournalSource(val path: String, val stamp: JournalStamp)

/** Учитываем и тома без различия регистра. Ни один создаваемый каталог не должен
 * содержать другой источник этой же вставки. При неоднозначности оставляем подсказку. */
internal fun separateRecoveryPaths(paths: List<String>, destination: String): Boolean {
    val names = paths.mapTo(HashSet()) { Paths.name(it).lowercase() }
    if (names.size != paths.size) return false
    val dest = destination.lowercase()
    val prefix = dest.trimEnd('/') + "/"
    return paths.none {
        val source = it.lowercase()
        Paths.isSameOrInside(dest, source) || source.startsWith(prefix) && source.removePrefix(prefix).substringBefore('/') in names
    }
}

internal fun JournalChange.Work.notice(id: String, createdMs: Long): RecoveryNotice {
    val resumable = sources.isNotEmpty()
    val heading = if (waiting) "В очереди" else "Прервано"
    val summary = buildString {
        if (count > 0) append(objectsLabel(count.toLong())).append('\n')
        if (first != null) append(first).append(if (count > 1) " …\n" else "\n")
        when {
            resumable -> {
                append("Докопируем недостающее из текущего содержимого. Занятые имена пропустим.")
                if (kind == OpKind.MOVE) append(" Исходники сохранятся.")
            }
            waiting -> append("Задача не началась. Запустите её заново, если она ещё нужна.")
            else -> append("Проверьте результат перед повтором. Часть изменений могла сохраниться.")
        }
    }
    return RecoveryNotice(
        id, createdMs, "$heading · ${kind.verb}", summary,
        RecoveryAction.COPY_MISSING.takeIf { resumable }, destination ?: first?.let { Paths.parent(it) },
        hasFileList = sources.size > 1, order = order,
        commonRoot = commonRoot(sequenceOf(first, destination).filterNotNull() + sources.asSequence().map { it.path }),
    )
}
