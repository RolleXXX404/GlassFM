package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Верхний уровень выбора фиксируется до подтверждения. Очередь не запрашивает его повторно. */
class DeletionPlan internal constructor(
    internal val versions: List<FileVersion>,
    internal val errors: List<String>,
) {
    val count: Int get() = versions.size
    val examples: List<String> = versions.take(4).map { it.item.name }
    val unavailable: Int get() = errors.size
    val firstError: String? get() = errors.firstOrNull()

    private val used = AtomicBoolean()

    internal fun claim() {
        if (!used.compareAndSet(false, true)) throw IOException("Запрос на удаление уже выполнен — обновите список")
    }
}

internal suspend fun prepareDeletion(
    resolver: VfsResolver,
    paths: Collection<String>,
    shown: Map<String, FileItem>,
): DeletionPlan {
    val versions = ArrayList<FileVersion>(paths.size)
    val errors = ArrayList<String>()
    val ctx = currentCoroutineContext()
    val unique: Collection<String> = if (paths is Set<*>) paths else paths.distinct()
    for (path in unique) {
        ctx.ensureActive()
        val previous = shown[path]
        val name = previous?.name ?: Paths.name(path)
        try {
            val v = resolver.vfsFor(path)
            val item = v.stat(path) ?: throw IOException("Объект не найден")
            if (item.path != path || previous != null && !previous.correspondsTo(item)) {
                throw IOException("Объект изменился — обновите список")
            }
            val entry = if (previous?.trash == null && item.name == name) item else item.copy(name = name, trash = previous?.trash)
            versions += FileVersion(entry, v)
        } catch (e: IOException) {
            errors += "$name: ${e.humanMessage()}"
        } catch (_: SecurityException) {
            errors += "$name: нет доступа"
        }
    }
    return DeletionPlan(versions, errors)
}

/** В результатах поиска и медиатеке дата может быть округлена до секунд. */
private fun FileItem.correspondsTo(current: FileItem): Boolean {
    if (path != current.path || isDirectory != current.isDirectory || isSymlink != current.isSymlink) return false
    if (!isDirectory && sizeKnown && current.sizeKnown && sizeBytes != current.sizeBytes) return false
    if (modifiedMs <= 0 || current.modifiedMs <= 0 || modifiedMs == current.modifiedMs) return true
    return modifiedMs % 1000 == 0L && modifiedMs / 1000 == current.modifiedMs / 1000
}
