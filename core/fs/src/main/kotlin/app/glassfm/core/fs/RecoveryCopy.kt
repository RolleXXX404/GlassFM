package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

/**
 * Перезапуск всегда создаёт только недостающее. Существующий файл может быть
 * готовой копией или результатом чужой правки, даже если его размер совпал.
 * Папки читаем заново. Исходники сохраняем в том числе после прерванного MOVE.
 */
internal class RecoveryCopy(
    private val resolver: VfsResolver,
    private val copy: suspend (FileItem, LocalVfs, String, OpRun, () -> Unit) -> Unit,
) {
    private data class Entry(
        val path: String, val saved: JournalStamp?, val parent: String, val parentKey: String, val sourceParentKey: String,
    )
    private val stack = ArrayDeque<Entry>()

    suspend fun execute(work: JournalChange.Work, ctl: OpControl): OpSummary {
        val dest = work.destination ?: changed()
        val key = work.destinationKey ?: changed()
        if (work.sources.isEmpty() || work.kind != OpKind.COPY && work.kind != OpKind.MOVE) changed()
        resolver.localForRecovery(dest)
        if (directoryKey(dest) != key) changed()
        if (!separateRecoveryPaths(work.sources.map { it.path }, dest)) changed()
        for (src in work.sources.asReversed()) {
            stack.addLast(Entry(src.path, src.stamp, dest, key, src.stamp.parentKey))
        }
        val run = OpRun(ctl)
        run.start(0, 0, sizeKnown = false)
        val ctx = currentCoroutineContext()
        var added = 0L
        while (stack.isNotEmpty()) {
            ctx.ensureActive()
            run.checkpoint()
            val entry = stack.removeLast()
            val name = Paths.name(entry.path)
            run.current(name)
            try {
                if (place(entry, run, work.kind == OpKind.MOVE)) added++
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                run.error("$name: ${e.humanMessage()}")
            }
            run.item()
        }
        return run.summary().copy(recovered = added)
    }

    private suspend fun place(entry: Entry, run: OpRun, move: Boolean): Boolean {
        val (path, saved, parent, parentKey) = entry
        val name = Paths.name(path)
        val target = Paths.join(parent, name)
        val v = resolver.localForRecovery(path)
        if (resolver.localForRecovery(target) !== v || directoryKey(parent) != parentKey) changed()
        if (isLeftover(name) || move && vacant(path) && v.stat(target) != null) {
            run.skipped++
            return false
        }
        val before = journalStamp(path) ?: changed()
        if (before.parentKey != entry.sourceParentKey) changed()
        if (saved != null && saved != before) {
            // При межтомном переносе папка уже могла отдать часть детей.
            if (!move || !saved.directory || !before.directory || saved.key != before.key || saved.parentKey != before.parentKey) changed()
        }
        val exists = !vacant(target)
        if (exists && (!before.directory || directoryKey(target) == null)) {
            run.skipped++
            return false
        }
        fun checkLocations() {
            if (resolver.localForRecovery(path) !== v || resolver.localForRecovery(target) !== v ||
                directoryKey(parent) != parentKey || journalStamp(path) != before
            ) changed()
        }
        if (!before.directory) {
            val item = v.stat(path) ?: changed()
            if (item.isSymlink || item.isDirectory) changed()
            checkLocations()
            copy(item, v, target, run, ::checkLocations)
            return true
        }
        checkLocations()
        if (!exists) v.mkdir(target)
        val childKey = directoryKey(target) ?: changed()
        if (childKey == before.key) changed()
        val children = v.list(path)
        checkLocations()
        for (child in children.asReversed()) {
            if (!child.isDirectChildOf(path) || child.isSymlink) {
                run.skipped++
                continue
            }
            stack.addLast(Entry(child.path, null, target, childKey, before.key))
        }
        return !exists
    }
}
