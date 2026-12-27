package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Checksum

/**
 * Файловый движок: копирование, перенос, удаление, корзина, восстановление, переименование.
 * Работает поверх [VfsResolver] — одинаково для обычных файлов, Shizuku и сети.
 *
 * Правила (как в Dolphin и Проводнике):
 *  • копия в ту же папку — рядом под именем «имя (1)», без вопроса; перенос туда же — ничего;
 *  • конфликт имён — вопрос: заменить / пропустить / оставить оба (у папок «заменить» = объединить);
 *  • перенос в пределах тома — переименованием, мгновенно; между томами — копирование и удаление;
 *  • подмена только готовой версией. Если атомарная замена недоступна, старый объект
 *    отводится в сторону и удаляется последним;
 *  • места не хватит — операция не начинается;
 *  • с [verify] каждая копия перечитывается и сверяется с оригиналом по CRC32C (до удаления
 *    источника при переносе) — защита от сбойной карты памяти, кабеля или сети.
 */
class FileOperations(
    private val resolver: VfsResolver,
    private val trash: TrashStore,
    private val verify: () -> Boolean = { false },
) {
    private fun vfs(path: String) = resolver.vfsFor(path)

    suspend fun copy(sources: List<String>, destDir: String, ctl: OpControl): OpSummary = transfer(sources, destDir, move = false, ctl)

    suspend fun move(sources: List<String>, destDir: String, ctl: OpControl): OpSummary = transfer(sources, destDir, move = true, ctl)

    /** Потоки от сторонних приложений проверяются так же, как обычные копии. */
    suspend fun importFiles(files: List<IncomingFile>, destDir: String, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val bytes = files.fold(0L) { total, file -> addByteCount(total, file.size ?: 0) }
        run.start(files.size.toLong(), bytes, sizeKnown = files.all { it.size != null })
        checkSpace(destDir, bytes)
        val dest = vfs(destDir)
        for (file in files) {
            currentCoroutineContext().ensureActive()
            run.checkpoint()
            run.current(file.name)
            try {
                if (!Names.isSafeEntryName(file.name)) throw IOException("Недопустимое имя файла")
                val target = uniqueSibling(dest, Paths.join(destDir, file.name), false)
                val src = FileItem(target, file.name, false, file.size ?: 0, 0, sizeKnown = file.size != null)
                val stage = partName(target)
                if (dest.stat(stage) != null) throw IOException("Временное имя занято — повторите сохранение")
                var published = false
                try {
                    writeStream(src, dest, stage, run, seekable = false, open = file.open)
                    run.checkpoint()
                    currentCoroutineContext().ensureActive()
                    dest.rename(stage, target)
                    published = true
                    run.created += target
                } finally {
                    if (!published) runCatching { dest.delete(stage) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                run.error("${file.name}: ${e.humanMessage()}")
            }
            run.item()
        }
        run.summary()
    }

    /** Копии рядом с оригиналами: «имя (копия)». */
    suspend fun duplicate(sources: List<String>, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val items = statAll(sources, run)
        measureAll(items, run) { false }
        items.firstOrNull()?.let { first -> Paths.parent(first.path)?.let { checkSpace(it, run.plannedBytes) } }
        for (item in items) {
            val parent = Paths.parent(item.path) ?: continue
            val v = vfs(parent)
            val name = Names.duplicate(item.name, item.isDirectory) { v.stat(Paths.join(parent, it)) != null }
            guarded(run, item) { place(item, Paths.join(parent, name), move = false, run, record = true) }
        }
        run.summary()
    }

    private suspend fun transfer(sources: List<String>, destDir: String, move: Boolean, ctl: OpControl): OpSummary =
        withContext(Dispatchers.IO) {
            val run = OpRun(ctl)
            val items = statAll(sources, run)
            val dest = vfs(destDir)
            // Перенос внутри тома мгновенный: такие объекты не обходим ради подсчёта байтов.
            measureAll(items, run) { item -> move && vfs(item.path) === dest && dest.canRename(item.path, destDir) }
            checkSpace(destDir, run.plannedBytes)
            val separate = protectSelection(items, dest, destDir, move)
            for (item in items) {
                currentCoroutineContext().ensureActive()
                guarded(run, item) {
                    when {
                        item.isDirectory && pointsInside(dest, destDir, item.path) ->
                            run.error("Нельзя поместить «${item.name}» внутрь самой себя")
                        move && sameDir(Paths.parent(item.path), destDir) -> {
                            run.skipped++
                            run.advance(1, 0)
                        }
                        else -> place(item, separate[item.path] ?: Paths.join(destDir, item.name), move, run, record = true)
                    }
                }
            }
            run.summary()
        }

    private fun sameDir(a: String?, b: String): Boolean = a != null && a.trimEnd('/') == b.trimEnd('/')

    /**
     * В результатах поиска могут быть выбраны и a/y, и b/y. При вставке в a нельзя
     * заменить a/y или объединить с ним папку, даже если его самого уже скопировали.
     * Отдельные имена выбираем до записей, в стабильном порядке. Сами операции идут
     * в порядке выбора пользователя.
     */
    private suspend fun protectSelection(items: List<FileItem>, dest: Vfs, dir: String, move: Boolean): Map<String, String> {
        if (items.size < 2) return emptyMap()
        val prefix = dir.trimEnd('/') + "/"
        val sourceRoots = items.asSequence().filter { it.path.startsWith(prefix) }
            .map { it.path.removePrefix(prefix).substringBefore('/').lowercase() }.toHashSet()
        if (sourceRoots.isEmpty()) return emptyMap()
        fun alreadyHere(item: FileItem) = sameDir(Paths.parent(item.path), dir)
        val reserved = items.mapTo(HashSet()) { it.name.lowercase() }
        val targets = HashMap<String, String>()
        val conflicts = items.filter { it.name.lowercase() in sourceRoots && !(move && alreadyHere(it)) }
        for (item in conflicts.sortedWith(compareBy<FileItem> { !alreadyHere(it) }.thenBy { it.path })) {
            currentCoroutineContext().ensureActive()
            // На томе с учётом регистра «Y» может быть свободно при занятом «y».
            if (!alreadyHere(item) && dest.stat(Paths.join(dir, item.name)) == null) continue
            val name = Names.unique(item.name, item.isDirectory) { candidate ->
                candidate.lowercase() in reserved || dest.stat(Paths.join(dir, candidate)) != null
            }
            reserved += name.lowercase()
            targets[item.path] = Paths.join(dir, name)
        }
        return targets
    }

    /** Локальный путь назначения может вести в источник через ссылку или его другое имя. */
    private fun pointsInside(dest: Vfs, directory: String, source: String): Boolean {
        if (Paths.isSameOrInside(directory, source)) return true
        val to = dest.localFile(directory) ?: return false
        val from = vfs(source).localFile(source) ?: return false
        return Paths.isSameOrInside(to.canonicalPath, from.canonicalPath)
    }

    /** Объём известен заранее — проверяем место до первой записи, а не на середине. */
    private fun checkSpace(destDir: String, need: Long) {
        if (need <= 0) return
        val free = vfs(destDir).freeSpace(destDir) ?: return
        if (need > free) throw NoSpaceException(need, free)
    }

    /** Ошибка одного объекта не останавливает остальные — она попадает в итог. */
    private suspend fun guarded(run: OpRun, item: FileItem, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            run.error("${item.name}: ${e.humanMessage()}")
        }
    }

    private fun statAll(paths: List<String>, run: OpRun): List<FileItem> = paths.mapNotNull { p ->
        val item = vfs(p).stat(p)
        if (item == null) run.error("Не найдено: ${Paths.name(p)}")
        item
    }

    private class Estimate {
        var count = 0L
        var bytes = 0L
        var sizeKnown = true
    }

    private suspend fun measureAll(items: List<FileItem>, run: OpRun, shallow: (FileItem) -> Boolean) {
        val total = Estimate()
        for (item in items) {
            if (shallow(item)) {
                total.count++
                total.sizeKnown = false
            } else {
                measure(item, run, total)
            }
        }
        run.start(total.count, total.bytes, total.sizeKnown)
    }

    /** Один счётчик на весь обход. При неизвестной длине прогресс идёт по объектам. */
    private suspend fun measure(item: FileItem, run: OpRun, total: Estimate) {
        currentCoroutineContext().ensureActive()
        total.count++
        if (!item.isDirectory || item.isSymlink) {
            if (item.sizeKnown) total.bytes = addByteCount(total.bytes, item.sizeBytes) else total.sizeKnown = false
            return
        }
        run.preparing(total.count, item.name)
        val children = try {
            vfs(item.path).list(item.path)
        } catch (_: IOException) {
            total.sizeKnown = false
            return
        }
        for (child in children) {
            if (!child.isDirectChildOf(item.path)) {
                total.sizeKnown = false
                continue
            }
            measure(child, run, total)
        }
    }

    /**
     * Кладёт [src] по пути [targetPath]. [record] — записывать ли перенос для отмены на этом уровне:
     * новый объект записывается целиком, при объединении папок — каждый вложенный по отдельности.
     */
    private suspend fun place(src: FileItem, targetPath: String, move: Boolean, run: OpRun, record: Boolean) {
        currentCoroutineContext().ensureActive()
        run.checkpoint()
        run.current(src.name)
        val dstVfs = vfs(targetPath)
        var target = targetPath

        val existing = dstVfs.stat(target)
        if (existing != null) {
            if (existing.path == src.path) {
                if (move) {
                    // Тот же объект: переносить некуда.
                    run.skipped++
                    run.advance(1, 0)
                    return
                }
                // Копия в ту же папку: рядом, под свободным именем.
                target = uniqueSibling(dstVfs, target, src.isDirectory)
            } else {
                val version = FileVersion(existing, dstVfs)
                when (run.resolve(Prompt.Conflict(src, existing))) {
                    Choice.SKIP -> {
                        run.skipped++
                        run.advance(1, if (src.isDirectory) 0 else src.sizeBytes)
                        return
                    }
                    Choice.KEEP_BOTH -> target = uniqueSibling(dstVfs, target, src.isDirectory)
                    Choice.REPLACE -> {
                        version.requireUnchanged()
                        return when {
                            src.isDirectory && existing.isDirectory -> placeInto(src, target, merge = true, move, run, record)
                            src.isDirectory || existing.isDirectory -> replaceAcrossTypes(src, version, target, move, run, record)
                            else -> placeFile(src, target, move, run, record, replacing = version)
                        }
                    }
                    else -> throw IOException("Замена не подтверждена")
                }
            }
        }
        if (src.isDirectory) placeInto(src, target, merge = false, move, run, record) else placeFile(src, target, move, run, record, replacing = null)
    }

    /** Папка в папку: новая создаётся, существующая — объединяется. */
    private suspend fun placeInto(src: FileItem, target: String, merge: Boolean, move: Boolean, run: OpRun, record: Boolean) {
        if (src.isSymlink) {
            run.error("${src.name}: ссылки на папки не копируются")
            run.skipped++
            return
        }
        val srcVfs = vfs(src.path)
        val dstVfs = vfs(target)
        if (move && !merge && srcVfs === dstVfs && srcVfs.canRename(src.path, target) && tryRename(srcVfs, src.path, target)) {
            if (record) run.transfers += Transfer(src.path, target)
            run.item()
            return
        }
        val source = if (move) FileVersion(src, srcVfs) else null
        if (!merge) dstVfs.mkdir(target)
        if (record && !merge) run.transfers += Transfer(src.path, target)
        for (child in srcVfs.list(src.path)) {
            if (!child.isDirectChildOf(src.path)) {
                // Имя из чужого источника вида «../x» увело бы копию за пределы папки.
                run.error("«${child.name}» — недопустимое имя, пропущено")
                run.skipped++
                continue
            }
            place(child, Paths.join(target, child.name), move, run, record = record && merge)
        }
        // Пропущенные объекты остаются на месте даже на сервере с рекурсивным DELETE.
        source?.deleteIfUnchanged(keepNonEmpty = true)
        run.item()
    }

    /** Файл на место [target]; [replacing] — заменяемый файл, он удаляется последним. */
    private suspend fun placeFile(src: FileItem, target: String, move: Boolean, run: OpRun, record: Boolean, replacing: FileVersion?) {
        val srcVfs = vfs(src.path)
        val dstVfs = vfs(target)
        if (move && srcVfs === dstVfs && srcVfs.canRename(src.path, target)) {
            val moved = if (replacing == null) {
                tryRename(srcVfs, src.path, target)
            } else {
                publishReplacement(src.path, replacing, run, allowFallback = true)
            }
            if (moved) {
                if (record) run.transfers += Transfer(src.path, target)
                run.advance(1, src.sizeBytes)
                return
            }
        }
        val source = FileVersion(src, srcVfs)
        copyFile(source, dstVfs, target, replacing, run)
        if (move) {
            // Пока сервер подтверждал публикацию, по исходному пути мог появиться новый файл.
            source.deleteIfUnchanged()
        }
        if (record) run.transfers += Transfer(src.path, target)
        run.item()
    }

    /**
     * При смене типа готовим всё дерево рядом с целью. Отдельные файлы источника
     * нельзя переносить по ходу: откат недостроенного дерева удалил бы их единственные копии.
     */
    private suspend fun replaceAcrossTypes(src: FileItem, existing: FileVersion, target: String, move: Boolean, run: OpRun, record: Boolean) {
        if (src.isDirectory && src.isSymlink) throw IOException("Ссылки на папки не копируются")
        if (Paths.isInside(src.path, target)) throw IOException("Нельзя заменить папку её содержимым")
        val source = FileVersion(src, vfs(src.path))
        val dest = existing.vfs
        if (move && source.vfs === dest && dest.canRename(src.path, target) &&
            publishReplacement(src.path, existing, run, allowFallback = true)
        ) {
            if (record) run.transfers += Transfer(src.path, target)
            run.advance(1, src.sizeBytes)
            return
        }

        val staged = partName(target)
        val toDelete = if (move) ArrayList<FileVersion>() else null
        if (src.isDirectory) dest.mkdir(staged)
        try {
            stageTree(source, dest, staged, run, toDelete)
            run.checkpoint()
            existing.requireUnchanged()
            currentCoroutineContext().ensureActive()
            publishReplacement(staged, existing, run)
        } catch (e: Throwable) {
            // Убираем только собственное временное имя. Настоящее мог занять другой процесс.
            withContext(NonCancellable) {
                runCatching { dest.stat(staged)?.let { removeTree(dest, it, null) } }
                    .onFailure { e.addSuppressed(it) }
            }
            throw e
        }
        // Новое дерево уже опубликовано. Сбой или отмена дальше не откатывают его.
        for (entry in toDelete.orEmpty()) {
            currentCoroutineContext().ensureActive()
            run.checkpoint()
            entry.deleteIfUnchanged()
        }
        if (record) run.transfers += Transfer(src.path, target)
    }

    /** Корневая папка уже создана под скрытым именем. Порядок удаления — от листьев к корню. */
    private suspend fun stageTree(source: FileVersion, dest: Vfs, path: String, run: OpRun, toDelete: MutableList<FileVersion>?) {
        currentCoroutineContext().ensureActive()
        run.checkpoint()
        val item = source.item
        run.current(item.name)
        if (item.isDirectory) {
            if (item.isSymlink) throw IOException("Ссылки на папки не копируются")
            for (child in source.vfs.list(item.path)) {
                if (!child.isDirectChildOf(item.path)) {
                    throw IOException("«${child.name}» — недопустимое имя, замена отменена")
                }
                val childPath = Paths.join(path, child.name)
                if (dest.stat(childPath) != null) throw IOException("Имя «${child.name}» повторяется на целевом носителе")
                if (child.isDirectory) dest.mkdir(childPath)
                stageTree(FileVersion(child, source.vfs), dest, childPath, run, toDelete)
            }
            source.requireUnchanged()
        } else {
            writeChecked(source, dest, path, run)
        }
        toDelete?.add(source)
        run.item()
    }

    /** false — прямой перенос не поддержан, старое имя восстановлено, можно копировать. */
    private suspend fun publishReplacement(from: String, existing: FileVersion, run: OpRun, allowFallback: Boolean = false): Boolean {
        val v = existing.vfs
        val target = existing.item.path
        if (v is LocalVfs && v.replaceAtomically(from, target)) return true
        return v.publishWithBackup(from, target, resolver.journal, allowFallback) { backup ->
            val aside = existing.item.copy(path = backup, name = Paths.name(backup))
            try {
                removeTree(v, aside, null)
                true
            } catch (e: IOException) {
                run.error("Прежняя версия осталась в «$backup»: ${e.humanMessage()}")
                false
            }
        }
    }

    private fun tryRename(v: Vfs, from: String, to: String): Boolean = try {
        v.rename(from, to)
        true
    } catch (_: IOException) {
        false
    }

    private fun uniqueSibling(v: Vfs, path: String, isDirectory: Boolean): String {
        val parent = Paths.parent(path) ?: return path
        val name = Names.unique(Paths.name(path), isDirectory) { v.stat(Paths.join(parent, it)) != null }
        return Paths.join(parent, name)
    }

    private suspend fun copyFile(source: FileVersion, dstVfs: Vfs, target: String, replacing: FileVersion?, run: OpRun) {
        // Пишем под скрытым временным именем и называем по-настоящему только целиком: оборванная
        // копия (сбой, отмена, убитый процесс) не выдаёт себя за целую — иначе человек удалил бы
        // оригинал, видя «скопированный» файл. Заменяемый не трогаем, пока новый не готов.
        val writeTo = partName(target)
        var done = false
        try {
            writeChecked(source, dstVfs, writeTo, run)
            replacing?.requireUnchanged()
            currentCoroutineContext().ensureActive()
            if (replacing != null) dstVfs.swapIn(writeTo, target, resolver.journal) else dstVfs.rename(writeTo, target)
            done = true
        } finally {
            if (!done) runCatching { dstVfs.delete(writeTo) }
        }
    }

    /** Запись только во временный файл или внутрь ещё не опубликованной папки. */
    private suspend fun writeChecked(source: FileVersion, dstVfs: Vfs, writeTo: String, run: OpRun) {
        val src = source.item
        writeStream(src, dstVfs, writeTo, run, seekable = true) { source.vfs.openRead(src.path) }
        if (src.modifiedMs > 0) dstVfs.setModified(writeTo, src.modifiedMs)
        run.checkpoint()
        source.requireUnchanged()
    }

    internal suspend fun copyMissing(work: JournalChange.Work, ctl: OpControl): OpSummary =
        RecoveryCopy(resolver, ::copyRecoveredFile).execute(work, ctl)

    /** На перезапуске не перезаписываем даже занятый временный путь. Убирать
     * разрешено лишь файл, созданный именно этим вызовом в исходном каталоге. */
    private suspend fun copyRecoveredFile(src: FileItem, v: LocalVfs, target: String, run: OpRun, checkLocations: () -> Unit) {
        checkSpace(target, src.sizeBytes)
        val stage = partName(target)
        var owned: JournalStamp? = null
        var done = false
        fun ours(): Boolean {
            val created = owned ?: return false
            val current = journalStamp(stage) ?: return false
            return created.key == current.key && created.parentKey == current.parentKey
        }
        try {
            writeStream(src, v, stage, run, seekable = false, create = {
                checkLocations()
                val output = v.openNew(stage)
                try {
                    owned = journalStamp(stage) ?: changed()
                    output
                } catch (e: Throwable) {
                    output.close()
                    throw e
                }
            }) { v.openRegular(src.path) }
            run.checkpoint()
            currentCoroutineContext().ensureActive()
            checkLocations()
            if (!ours() || !vacant(target)) changed()
            if (src.modifiedMs > 0) v.setModified(stage, src.modifiedMs)
            v.rename(stage, target)
            done = true
        } finally {
            if (!done) runCatching { if (ours()) v.delete(stage) }
        }
    }

    private suspend fun writeStream(
        src: FileItem, dstVfs: Vfs, writeTo: String, run: OpRun, seekable: Boolean,
        create: (() -> OutputStream)? = null, open: () -> InputStream,
    ) {
        val expected = if (src.sizeKnown) src.sizeBytes else -1L
        val crc = if (verify()) run.beginChecksum() else null
        val written = open().use { input ->
            // Размер заранее — сети он нужен (WebDAV шлёт Content-Length, прогресс честный).
            (create?.invoke() ?: dstVfs.openWrite(writeTo, expected)).use { output -> pump(input, output, run, crc, src, seekable) }
        }
        // CRC префикса совпадёт с CRC такой же обрезанной копии. Длину проверяем отдельно.
        if (expected >= 0 && written != expected) mismatch(src, written)
        val saved = dstVfs.stat(writeTo)
        if (saved != null && (saved.isDirectory || saved.isSymlink || (saved.sizeKnown && saved.sizeBytes != written))) {
            mismatch(src, saved.sizeBytes)
        }
        if (crc != null || saved?.sizeKnown != true) {
            checkCopy(src, dstVfs, writeTo, written, crc?.value, run)
        }
    }

    /**
     * Байты из [input] в [output]; файл в файл — через FileChannel (ядро копирует само).
     * С [crc] — через буфер: сумма считается на лету, без второго чтения источника.
     */
    private suspend fun pump(input: InputStream, output: OutputStream, run: OpRun, crc: Checksum?, src: FileItem, seekable: Boolean): Long {
        var pos = 0L
        if (seekable && crc == null && input is FileInputStream && output is FileOutputStream) {
            val ic = input.channel
            val oc = output.channel
            val size = ic.size()
            if (src.sizeKnown && size != src.sizeBytes) mismatch(src, size)
            while (pos < size) {
                currentCoroutineContext().ensureActive()
                run.checkpoint()
                val n = ic.transferTo(pos, minOf(CHUNK, size - pos), oc)
                if (n <= 0) break
                pos += n
                run.bytes(n)
            }
            if (size > 0 && pos >= size) return pos
            ic.position(pos)
        }
        val buffer = run.copyBuffer
        while (true) {
            currentCoroutineContext().ensureActive()
            run.checkpoint()
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) throw IOException("Чтение остановилось — проверьте носитель и повторите")
            if (src.sizeKnown && n > src.sizeBytes - pos) mismatch(src, pos + n)
            crc?.update(buffer, 0, n)
            output.write(buffer, 0, n)
            pos += n
            run.bytes(n.toLong())
        }
        return pos
    }

    /** Перечитываем при включённой проверке или когда сервер не сообщил размер копии. */
    private suspend fun checkCopy(src: FileItem, v: Vfs, written: String, size: Long, expectedCrc: Long?, run: OpRun) {
        run.current("Проверка: ${src.name}")
        val back = expectedCrc?.let { run.beginChecksum() }
        var length = 0L
        v.openRead(written).use { input ->
            val buffer = run.copyBuffer
            while (true) {
                currentCoroutineContext().ensureActive()
                run.checkpoint()
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0 || n > size - length) mismatch(src, length + n)
                back?.update(buffer, 0, n)
                length += n
            }
        }
        if (length != size || back?.value != expectedCrc) mismatch(src, length)
    }

    private fun mismatch(src: FileItem, length: Long): Nothing {
        throw IOException("«${src.name}»: копия не совпала с оригиналом (${formatBytes(length)} записано) — повторите копирование")
    }

    /** Состав и версии выбираются до вопроса и ожидания в очереди. */
    suspend fun planDelete(paths: List<String>, shown: Map<String, FileItem> = emptyMap()): DeletionPlan =
        withContext(Dispatchers.IO) { prepareDeletion(resolver, paths, shown) }

    suspend fun planEmptyTrash(): DeletionPlan = withContext(Dispatchers.IO) {
        val entries = trash.list().associateBy { it.path }
        prepareDeletion(resolver, entries.keys, entries)
    }

    suspend fun delete(paths: List<String>, ctl: OpControl): OpSummary = delete(planDelete(paths), ctl)

    suspend fun delete(plan: DeletionPlan, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        plan.claim()
        val run = OpRun(ctl)
        run.errors += plan.errors
        val selected = ArrayList<FileVersion>(plan.count)
        for (version in plan.versions) {
            val item = version.item
            guarded(run, item) {
                if (item.isDirectory && !item.isSymlink) {
                    if (version.vfs !== vfs(item.path)) throw IOException("Хранилище изменилось — обновите список")
                    version.requireUnchanged()
                }
                selected += version
            }
        }
        measureAll(selected.map { it.item }, run) { false }
        for (version in selected) {
            val item = version.item
            guarded(run, item) {
                removeTree(version.vfs, item, run, version)
                run.permanentlyDeleted++
                trash.forget(item.path, item.trash)
            }
        }
        run.summary()
    }

    private suspend fun removeTree(v: Vfs, item: FileItem, run: OpRun?, selected: FileVersion? = null) {
        currentCoroutineContext().ensureActive()
        run?.checkpoint()
        run?.current(item.name)
        if (selected != null && (v !== vfs(item.path) || !trash.sameEntry(item))) {
            throw IOException("С момента выбора объект изменился — обновите список")
        }
        if (item.isDirectory && !item.isSymlink) {
            val directory = selected ?: FileVersion(item, v)
            directory.requireUnchanged()
            val children = v.list(item.path)
            directory.requireUnchanged()
            for (child in children) {
                // Нельзя удалять и родителя с некорректным листингом: DELETE сервера бывает рекурсивным.
                if (!child.isDirectChildOf(item.path)) throw IOException("Некорректный путь «${child.name}» — удаление остановлено")
                removeTree(v, child, run)
            }
            directory.deleteIfUnchanged()
        } else {
            selected?.requireUnchanged()
            v.delete(item.path)
        }
        run?.advance(1, item.sizeBytes)
    }

    /** Только явный запрос для выбранной локальной папки. Никаких фоновых индексов. */
    suspend fun findDuplicates(root: String, onProgress: (DuplicateProgress) -> Unit = {}): DuplicateReport =
        withContext(Dispatchers.IO) {
            if (Paths.isRemote(root)) throw IOException("Выберите локальную папку")
            val local = vfs(root) as? LocalVfs ?: throw IOException("Выберите папку в общей памяти или на карте")
            DuplicateFinder(local).find(root, onProgress)
        }

    /** Пути допустимы только из списка копий того же отчёта. Безвозвратного удаления здесь нет. */
    suspend fun trashCopies(report: DuplicateReport, paths: Collection<String>, ctl: OpControl): OpSummary =
        withContext(Dispatchers.IO) {
            val run = OpRun(ctl)
            val selection = paths.distinct().map { path ->
                report.checks[path] ?: throw IOException("Файл вне списка копий — обновите результаты")
            }
            val bytes = selection.fold(0L) { total, pair -> addByteCount(total, pair.copy.item.sizeBytes) }
            run.start(selection.size.toLong(), bytes)
            val verifier = DuplicateVerifier()
            val ctx = currentCoroutineContext()
            for (pair in selection) {
                ctx.ensureActive()
                run.checkpoint()
                val item = pair.copy.item
                run.current(item.name)
                try {
                    if (vfs(item.path) !== pair.copy.vfs || vfs(pair.keep.item.path) !== pair.keep.vfs) {
                        throw IOException("Хранилище изменилось — повторите поиск")
                    }
                    verifier.compare(pair, run)
                    run.trashed += trash.moveToTrash(item) {
                        ctx.ensureActive()
                        pair.validate()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    run.error("${item.name}: ${e.humanMessage()}")
                }
                run.item()
            }
            run.summary()
        }

    /** В корзину; где корзины нет — спрашиваем, удалить ли безвозвратно. */
    suspend fun moveToTrash(paths: List<String>, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val items = statAll(paths, run)
        run.start(items.size.toLong(), 0)
        for (item in items) {
            currentCoroutineContext().ensureActive()
            run.current(item.name)
            try {
                run.trashed += trash.moveToTrash(item)
                run.item()
            } catch (e: TrashUnavailableException) {
                guarded(run, item) {
                    val version = FileVersion(item, vfs(item.path))
                    if (run.resolve(Prompt.NoTrash(item, e.humanMessage())) == Choice.DELETE) {
                        removeTree(version.vfs, item, null, version)
                        run.permanentlyDeleted++
                    } else {
                        run.skipped++
                    }
                    run.item()
                }
            } catch (e: IOException) {
                run.error("${item.name}: ${e.humanMessage()}")
            }
        }
        run.summary()
    }

    /** Возврат из корзины на прежнее место; недостающие папки создаются заново. */
    suspend fun restore(trashedPaths: List<String>, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        run.start(trashedPaths.size.toLong(), 0)
        for (path in trashedPaths) {
            currentCoroutineContext().ensureActive()
            run.checkpoint()
            val info = trash.infoFor(path)
            val item = vfs(path).stat(path)
            if (info == null || item == null) {
                run.error("«${Paths.name(path)}»: нет файла или записи о его прежнем месте — проверьте корзину")
                continue
            }
            val original = info.originalPath
            if (!trash.isRestorable(path, original)) {
                // Запись .trashinfo лежит в общем хранилище: другое приложение могло её подменить.
                run.error("${Paths.name(original)}: не удалось проверить прежнее место — восстановите вручную")
                continue
            }
            guarded(run, item) {
                mkdirs(Paths.parent(original) ?: "/")
                // В итог попадает, куда легло на самом деле (могли «оставить оба») — это нужно отмене.
                place(item.copy(name = Paths.name(original)), original, move = true, run, record = true)
                if (vfs(path).stat(path) == null) trash.forget(path, info)
            }
        }
        run.summary()
    }

    /** Окончательно стереть объекты корзины. */
    suspend fun purge(trashedPaths: List<String>, ctl: OpControl): OpSummary = delete(trashedPaths, ctl)

    suspend fun emptyTrash(ctl: OpControl): OpSummary = delete(planEmptyTrash(), ctl)

    /** Старая запись не даёт разрешения удалить новый объект с тем же именем. */
    suspend fun purgeExpired(ctl: OpControl, retentionDays: () -> Int): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val ctx = currentCoroutineContext()
        val versions = trash.expired(retentionDays()).mapNotNull { item ->
            ctx.ensureActive()
            try {
                FileVersion(item, vfs(item.path))
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
        run.start(versions.size.toLong(), 0)
        for (version in versions) {
            val item = version.item
            guarded(run, item) {
                ctx.ensureActive()
                run.checkpoint()
                run.current(item.name)
                if (version.key == null || version.vfs !== vfs(item.path) || !trash.stillExpired(item, retentionDays())) {
                    run.skipped++
                    return@guarded
                }
                removeTree(version.vfs, item, null, version)
                run.permanentlyDeleted++
                trash.forget(item.path, item.trash)
                run.item()
            }
        }
        run.summary()
    }

    /** Обратные переносы (отмена перемещения и переименования): каждый объект — точно по своему пути. */
    suspend fun relocate(pairs: List<Transfer>, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val items = pairs.mapNotNull { pair ->
            val item = vfs(pair.from).stat(pair.from)
            if (item == null) run.error("Не найдено: ${Paths.name(pair.from)}")
            item?.let { it to pair.to }
        }
        val targets = items.associate { (item, to) -> item.path to to }
        measureAll(items.map { it.first }, run) { item ->
            val to = targets.getValue(item.path)
            vfs(item.path) === vfs(to) && vfs(to).canRename(item.path, to)
        }
        for ((item, to) in items) {
            guarded(run, item) {
                mkdirs(Paths.parent(to) ?: "/")
                place(item.copy(name = Paths.name(to)), to, move = true, run, record = true)
            }
        }
        run.summary()
    }

    private fun mkdirs(path: String) {
        val v = vfs(path)
        if (v.stat(path) != null) return
        Paths.parent(path)?.let { mkdirs(it) }
        runCatching { v.mkdir(path) }
    }

    suspend fun rename(path: String, newName: String): Transfer = withContext(Dispatchers.IO) {
        Names.validate(newName)?.let { throw IOException(it) }
        val parent = Paths.parent(path) ?: throw IOException("Корень нельзя переименовать")
        val target = Paths.join(parent, newName)
        if (target == path) return@withContext Transfer(path, path)
        val v = vfs(path)
        if (newName.equals(Paths.name(path), ignoreCase = true)) {
            // Хранилище Android не различает регистр: «a.txt» → «A.txt» только через временное имя.
            val temp = Paths.join(parent, ".glassfm-rename-${System.nanoTime()}")
            val journal = resolver.journal
            journal?.begin(JournalChange.Renames(listOf(journal.renameStep(v, path, temp, target)))).use { ticket ->
                v.rename(path, temp)
                try {
                    v.rename(temp, target)
                    ticket?.finish()
                } catch (e: Throwable) {
                    runCatching { v.rename(temp, path) }
                        .onSuccess { ticket?.finish() }.onFailure { e.addSuppressed(it) }
                    throw e
                }
            }
        } else {
            if (v.stat(target) != null) throw IOException("«$newName» уже существует")
            v.rename(path, target)
        }
        Transfer(path, target)
    }

    /**
     * Два прохода допускают обмен именами. Как у LINK + UNDO в AID Rings, откатываем
     * именно выполненные шаги в обратном порядке: сначала освобождаем исходные имена
     * всех участников цикла. Другим процессам промежуточные имена могут быть видны.
     */
    suspend fun renameMany(pairs: List<Pair<String, String>>, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        data class Step(val vfs: Vfs, val from: String, val to: String)

        val run = OpRun(ctl)
        val sources = HashSet<String>()
        val targets = HashSet<String>()
        val stage = ArrayList<Step>()
        val publish = ArrayList<Step>()
        for ((path, name) in pairs) {
            val parent = Paths.parent(path) ?: throw IOException("Корень нельзя переименовать")
            val target = Paths.join(parent, name)
            if (!sources.add(path)) throw IOException("«${Paths.name(path)}» выбрано дважды")
            if (!targets.add(target)) throw IOException("Имя «$name» повторяется")
            if (Paths.name(path) == name) continue
            Names.validate(name)?.let { throw IOException("«$name»: $it") }
            val temp = Paths.join(parent, ".glassfm-rename-${System.nanoTime()}-${stage.size}")
            val v = vfs(path)
            stage += Step(v, path, temp)
            publish += Step(v, temp, target)
        }
        // Занятое чужое имя обнаруживаем до первого изменения, когда откат ещё не нужен.
        // На FUSE новое имя может совпадать со старым без учёта регистра. Окончательная
        // проверка остаётся в Vfs.rename, в том числе если имя заняли во время операции.
        val moving = stage.mapTo(HashSet()) { it.from.lowercase() }
        for (step in publish) {
            currentCoroutineContext().ensureActive()
            if (step.to.lowercase() !in moving && step.vfs.stat(step.to) != null) {
                throw IOException("«${Paths.name(step.to)}» уже существует — выберите другое имя")
            }
        }
        val steps = stage + publish
        run.start(steps.size.toLong(), 0)
        val journal = resolver.journal
        val ticket = if (journal == null || stage.isEmpty()) null else {
            val selection = JournalSelection()
            val plan = stage.mapIndexed { i, step ->
                currentCoroutineContext().ensureActive()
                journal.renameStep(step.vfs, step.from, step.to, publish[i].to, selection)
            }
            selection.verify()
            journal.begin(JournalChange.Renames(plan))
        }
        var completed = 0
        var uncertain = false
        try {
            for (step in steps) {
                currentCoroutineContext().ensureActive()
                run.checkpoint()
                try {
                    step.vfs.rename(step.from, step.to)
                } catch (e: Throwable) {
                    // При обрыве связи сервер мог успеть применить последний шаг.
                    uncertain = step.vfs !is LocalVfs
                    throw e
                }
                completed++
                run.item()
            }
            currentCoroutineContext().ensureActive()
            ticket?.finish()
        } catch (e: Throwable) {
            // Vfs.rename не заменяет занятый путь. При повторном сбое сохраняем
            // исходную ошибку и пытаемся вернуть остальные объекты, не удаляя файлы.
            var restored = true
            for (i in completed - 1 downTo 0) {
                val step = steps[i]
                try {
                    step.vfs.rename(step.to, step.from)
                } catch (rollback: Exception) {
                    restored = false
                    e.addSuppressed(rollback)
                }
            }
            if (restored && !uncertain) ticket?.finish()
            throw e
        } finally {
            ticket?.close()
        }
        for (i in stage.indices) run.transfers += Transfer(stage[i].from, publish[i].to)
        run.summary()
    }

    suspend fun createFolder(parent: String, name: String): String = create(parent, name) { v, p -> v.mkdir(p) }

    suspend fun createFile(parent: String, name: String): String = create(parent, name) { v, p -> v.createFile(p) }

    private suspend fun create(parent: String, name: String, make: (Vfs, String) -> Unit): String = withContext(Dispatchers.IO) {
        Names.validate(name)?.let { throw IOException(it) }
        val path = Paths.join(parent, name)
        val v = vfs(path)
        if (v.stat(path) != null) throw IOException("«$name» уже существует")
        make(v, path)
        path
    }

    private companion object {
        const val CHUNK = 8L * 1024 * 1024
    }
}
