package app.glassfm.core.fs

import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

internal fun validJournalPath(path: String): Boolean =
    path == "/" || path.startsWith('/') && !Paths.isRemote(path) &&
        path.substring(1).split('/').all(Names::isSafeEntryName)

/** При обходе с неподтверждённым маршрутом сохраняем только подсказку для ручной проверки.
 * Не вызываем stat удалённого сервера и не сохраняем его адрес. */
internal fun journalPath(vfs: Vfs, path: String): String =
    if (validJournalPath(path) && vfs.localFile(path)?.path == path) path else Paths.name(path)

internal data class JournalStamp(
    val parentKey: String,
    val key: String,
    val directory: Boolean,
    val size: Long,
    val modifiedMs: Long,
)

private fun attributes(file: File): BasicFileAttributes =
    Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)

internal fun directoryKey(path: String): String? {
    if (!validJournalPath(path)) return null
    val file = File(path)
    if (file.canonicalPath != path) return null
    val attrs = attributes(file)
    return if (attrs.isDirectory) attrs.fileKey()?.toString() else null
}

/** Ключ каталога проверяем отдельно. После смены карты или подмены родителя ссылкой
 * совпадения имени, даты и размера файла недостаточно. */
internal fun journalStamp(path: String): JournalStamp? {
    if (!validJournalPath(path)) return null
    val file = File(path)
    val parent = directoryKey(file.parent ?: return null) ?: return null
    return stampIn(file, parent)
}

private fun stampIn(file: File, parent: String): JournalStamp? {
    val attrs = attributes(file)
    if (!attrs.isRegularFile && !attrs.isDirectory) return null
    val key = attrs.fileKey()?.toString() ?: return null
    return JournalStamp(parent, key, attrs.isDirectory, attrs.size(), attrs.lastModifiedTime().toMillis())
}

/** Только для одного начального снимка. У нескольких соседей родитель общий,
 * а атрибуты каждого объекта читаются отдельно. Перед публикацией проверяем
 * повторно все использованные несколько раз каталоги. Для восстановления
 * всегда заново вызываем [journalStamp], без кэша. */
internal class JournalSelection(private val lookup: (String) -> String? = ::directoryKey) {
    private val parents = HashMap<String, String>()
    private val shared = HashSet<String>()

    fun capture(path: String): JournalStamp? {
        if (!validJournalPath(path)) return null
        val file = File(path)
        val dir = file.parent ?: return null
        val known = parents[dir]
        if (known != null) shared.add(dir)
        val parent = known ?: lookup(dir)?.also { parents[dir] = it } ?: return null
        return stampIn(file, parent)
    }

    fun verify() {
        for (dir in shared) if (lookup(dir) != parents[dir]) changed()
    }
}

internal fun VfsResolver.localForRecovery(path: String): LocalVfs {
    if (!validJournalPath(path)) changed()
    return vfsFor(path) as? LocalVfs ?: throw IOException("Для восстановления нужен прямой доступ к локальной папке")
}

internal fun changed(): Nothing =
    throw IOException("Файлы или папка изменились — проверьте содержимое вручную")

/** null при неопределённом результате stat недостаточно, в том числе для битой ссылки. */
internal fun vacant(path: String) = Files.notExists(File(path).toPath(), LinkOption.NOFOLLOW_LINKS)

internal fun VfsResolver.restoreBackup(change: JournalChange.Backup, remember: (String) -> Unit): OpSummary {
    val target = change.original
    val parent = Paths.parent(target) ?: changed()
    val backup = Paths.join(parent, change.hidden)
    val before = change.before ?: changed()
    val v = localForRecovery(target)
    if (localForRecovery(backup) !== v || directoryKey(parent) != before.parentKey) changed()
    if (vacant(backup)) {
        // До первого rename, после отката, очистки или предыдущего восстановления.
        val restored = change.restoredAs?.let { Paths.join(parent, it) }
        if (restored != null && !vacant(restored) && journalStamp(restored) == before) return OpSummary()
        val now = journalStamp(target) ?: changed()
        if (now == before || now == change.replacement?.copy(parentKey = before.parentKey)) return OpSummary()
        changed()
    }
    if (journalStamp(backup) != before) changed()
    // После публикации нового объекта возвращаем старый под свободным именем.
    val name = Names.unique(Paths.name(target), before.directory) {
        val candidate = Paths.join(parent, it)
        if (vacant(candidate)) false
        else if (Files.exists(File(candidate).toPath(), LinkOption.NOFOLLOW_LINKS)) true
        else throw IOException("Не удалось проверить свободное имя — проверьте доступ к папке")
    }
    val result = Paths.join(parent, name)
    if (name != change.restoredAs) remember(name)
    if (localForRecovery(result) !== v || journalStamp(backup) != before || !vacant(result)) changed()
    v.rename(backup, result)
    return OpSummary(transfers = listOf(Transfer(backup, result)))
}

/** Цикл A→B→A нельзя обратить по одному имени. Сначала находим всех участников по ключам,
 * затем освобождаем исходные имена и лишь после этого возвращаем их в обратном порядке. */
internal suspend fun VfsResolver.rollbackRenames(change: JournalChange.Renames, ctl: OpControl): OpSummary {
    data class Member(val step: RenameStep, val temp: String, val to: String, val at: String)
    val expected = change.steps.associateBy { it.before?.key ?: changed() }
    if (expected.size != change.steps.size) changed()
    val positions = HashMap<String, String>()
    val members = ArrayList<Member>(change.steps.size)
    val ctx = currentCoroutineContext()
    val groups = change.steps.groupBy { Paths.parent(it.original) ?: changed() }
    for ((parent, steps) in groups) {
        ctx.ensureActive()
        val parentKey = directoryKey(parent) ?: changed()
        val candidates = HashSet<String>()
        for (step in steps) {
            if (step.before?.parentKey != parentKey) changed()
            candidates += Paths.name(step.original)
            candidates += step.hidden
            candidates += step.target
        }
        // Точное написание важно для «a» → «A» на накопителе без различия регистра.
        val v = localForRecovery(parent)
        val names = File(parent).listLocalNames() ?: throw IOException("Проверьте доступ к папке")
        for (name in names) {
            if (name !in candidates) continue
            ctx.ensureActive()
            val path = Paths.join(parent, name)
            if (localForRecovery(path) !== v) changed()
            val stamp = journalStamp(path) ?: changed()
            val step = expected[stamp.key] ?: changed()
            if (stamp != step.before || positions.put(stamp.key, path) != null) changed()
        }
        for (step in steps) {
            val at = positions[step.before!!.key] ?: changed()
            val temp = Paths.join(parent, step.hidden)
            val to = Paths.join(parent, step.target)
            if (at != step.original && at != temp && at != to) changed()
            members += Member(step, temp, to, at)
        }
    }
    if (members.all { it.at == it.to } || members.all { it.at == it.step.original }) return OpSummary()
    val moves = members.asReversed().filter { it.at != it.step.original }
    val run = OpRun(ctl)
    run.start((moves.size + moves.count { it.at != it.temp }).toLong(), 0)
    suspend fun rename(member: Member, from: String, to: String) {
        ctx.ensureActive()
        run.checkpoint()
        run.current(Paths.name(member.step.original))
        val v = localForRecovery(from)
        if (localForRecovery(to) !== v || journalStamp(from) != member.step.before || !vacant(to)) changed()
        v.rename(from, to)
        run.item()
    }
    for (member in moves) if (member.at != member.temp) rename(member, member.at, member.temp)
    for (member in moves) {
        rename(member, member.temp, member.step.original)
        run.transfers += Transfer(member.at, member.step.original)
    }
    return run.summary()
}
