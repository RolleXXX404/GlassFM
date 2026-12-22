package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32C

/**
 * Файловый движок: копирование, перенос, удаление, корзина, восстановление, переименование.
 * Работает поверх [VfsResolver] — одинаково для обычных файлов, Shizuku и сети.
 *
 * Правила (как в Dolphin и Проводнике):
 *  • копия в ту же папку — рядом под именем «имя (1)», без вопроса; перенос туда же — ничего;
 *  • конфликт имён — вопрос: заменить / пропустить / оставить оба (у папок «заменить» = объединить);
 *  • перенос в пределах тома — переименованием, мгновенно; между томами — копирование и удаление;
 *  • заменяемый объект не исчезает раньше, чем на его место встал новый: новый пишется под
 *    скрытым временным именем, старый отводится в сторону и удаляется последним;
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
            for (item in items) {
                currentCoroutineContext().ensureActive()
                when {
                    item.isDirectory && Paths.isSameOrInside(destDir, item.path) ->
                        run.error("Нельзя поместить «${item.name}» внутрь самой себя")
                    move && sameDir(Paths.parent(item.path), destDir) -> {
                        run.skipped++
                        run.advance(1, 0)
                    }
                    else -> guarded(run, item) { place(item, Paths.join(destDir, item.name), move, run, record = true) }
                }
            }
            run.summary()
        }

    private fun sameDir(a: String?, b: String): Boolean = a != null && a.trimEnd('/') == b.trimEnd('/')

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

    private suspend fun measureAll(items: List<FileItem>, run: OpRun, shallow: (FileItem) -> Boolean) {
        var count = 0L
        var bytes = 0L
        for (item in items) {
            if (shallow(item)) {
                count++
            } else {
                val (c, b) = measure(item, run, count)
                count += c
                bytes += b
            }
        }
        run.start(count, bytes)
    }

    /** (объектов, байтов) в поддереве; ссылки на папки не раскрываются. */
    private suspend fun measure(item: FileItem, run: OpRun, before: Long): Pair<Long, Long> {
        if (!item.isDirectory || item.isSymlink) return 1L to item.sizeBytes
        currentCoroutineContext().ensureActive()
        var count = 1L
        var bytes = 0L
        run.preparing(before, item.name)
        val children = try {
            vfs(item.path).list(item.path)
        } catch (_: IOException) {
            emptyList()
        }
        for (child in children) {
            if (!Names.isSafeEntryName(child.name)) continue
            val (c, b) = measure(child, run, before + count)
            count += c
            bytes += b
        }
        return count to bytes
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
                    else -> {
                        version.requireUnchanged()
                        return when {
                            src.isDirectory && existing.isDirectory -> placeInto(src, target, merge = true, move, run, record)
                            src.isDirectory || existing.isDirectory -> replaceAcrossTypes(src, existing, target, move, run, record)
                            else -> placeFile(src, target, move, run, record, replacing = version)
                        }
                    }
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
        if (!merge) dstVfs.mkdir(target)
        if (record && !merge) run.transfers += Transfer(src.path, target)
        for (child in srcVfs.list(src.path)) {
            if (!Names.isSafeEntryName(child.name)) {
                // Имя из чужого источника вида «../x» увело бы копию за пределы папки.
                run.error("«${child.name}» — недопустимое имя, пропущено")
                run.skipped++
                continue
            }
            place(child, Paths.join(target, child.name), move, run, record = record && merge)
        }
        if (move) {
            // Папка-источник опустела (если что-то пропущено — останется, и это правильно).
            runCatching { srcVfs.delete(src.path) }
        }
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
                // Старый отводится в сторону; не вышло переименовать — возвращается на место.
                val aside = moveAside(dstVfs, replacing.item)
                if (tryRename(srcVfs, src.path, target)) {
                    runCatching { dstVfs.delete(aside.path) }
                    true
                } else {
                    dstVfs.rename(aside.path, target)
                    false
                }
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
            source.requireUnchanged()
            srcVfs.delete(src.path)
        }
        if (record) run.transfers += Transfer(src.path, target)
        run.item()
    }

    /**
     * Папка вместо файла или файл вместо папки: прежний объект отводится в сторону и удаляется
     * только после успеха; при сбое недоделанное убирается, а прежний возвращается.
     */
    private suspend fun replaceAcrossTypes(src: FileItem, existing: FileItem, target: String, move: Boolean, run: OpRun, record: Boolean) {
        val dstVfs = vfs(target)
        val aside = moveAside(dstVfs, existing)
        try {
            if (src.isDirectory) placeInto(src, target, merge = false, move, run, record) else placeFile(src, target, move, run, record, replacing = null)
        } catch (e: Throwable) {
            runCatching { dstVfs.stat(target)?.let { removeTree(dstVfs, it, null) } }
            runCatching { dstVfs.rename(aside.path, target) }
            throw e
        }
        runCatching { removeTree(dstVfs, aside, null) }
    }

    private fun moveAside(v: Vfs, item: FileItem): FileItem {
        val parent = Paths.parent(item.path) ?: throw IOException("Корень нельзя заменить")
        val name = ".${item.name}.glassfm-old-${System.nanoTime()}"
        val path = Paths.join(parent, name)
        v.rename(item.path, path)
        return item.copy(path = path, name = name)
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
        val src = source.item
        val expected = if (src.sizeKnown) src.sizeBytes else -1L
        val crc = if (verify()) CRC32C() else null
        var done = false
        try {
            val written = source.vfs.openRead(src.path).use { input ->
                // Размер заранее — сети он нужен (WebDAV шлёт Content-Length, прогресс честный).
                dstVfs.openWrite(writeTo, expected).use { output -> pump(input, output, run, crc, src) }
            }
            // CRC префикса совпадёт с CRC такой же обрезанной копии. Длину проверяем отдельно.
            if (expected >= 0 && written != expected) mismatch(src, written)
            val saved = if (crc == null) dstVfs.stat(writeTo) else null
            if (saved != null && saved.sizeKnown) {
                if (saved.isDirectory || saved.sizeBytes != written) mismatch(src, saved.sizeBytes)
            } else {
                checkCopy(src, dstVfs, writeTo, written, crc?.value, run)
            }
            if (src.modifiedMs > 0) dstVfs.setModified(writeTo, src.modifiedMs)
            run.checkpoint()
            source.requireUnchanged()
            replacing?.requireUnchanged()
            currentCoroutineContext().ensureActive()
            if (replacing != null) dstVfs.swapIn(writeTo, target) else dstVfs.rename(writeTo, target)
            done = true
        } finally {
            if (!done) runCatching { dstVfs.delete(writeTo) }
        }
    }

    /**
     * Байты из [input] в [output]; файл в файл — через FileChannel (ядро копирует само).
     * С [crc] — через буфер: сумма считается на лету, без второго чтения источника.
     */
    private suspend fun pump(input: InputStream, output: OutputStream, run: OpRun, crc: CRC32C?, src: FileItem): Long {
        var pos = 0L
        if (crc == null && input is FileInputStream && output is FileOutputStream) {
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
        val buffer = ByteArray(BUFFER)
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
        val back = expectedCrc?.let { CRC32C() }
        var length = 0L
        v.openRead(written).use { input ->
            val buffer = ByteArray(BUFFER)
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

    /** Безвозвратное удаление. */
    suspend fun delete(paths: List<String>, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val items = statAll(paths, run)
        measureAll(items, run) { false }
        for (item in items) {
            guarded(run, item) {
                removeTree(vfs(item.path), item, run)
                trash.forget(item.path)
            }
        }
        run.summary()
    }

    private suspend fun removeTree(v: Vfs, item: FileItem, run: OpRun?) {
        currentCoroutineContext().ensureActive()
        run?.checkpoint()
        run?.current(item.name)
        if (item.isDirectory && !item.isSymlink) {
            for (child in v.list(item.path)) {
                // Имя «..» из чужого листинга не должно увести удаление выше по дереву.
                if (Names.isSafeEntryName(child.name)) removeTree(v, child, run)
            }
        }
        v.delete(item.path)
        run?.advance(1, item.sizeBytes)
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
                when (run.resolve(Prompt.NoTrash(item, e.humanMessage()))) {
                    Choice.DELETE -> guarded(run, item) { removeTree(vfs(item.path), item, null); run.item() }
                    else -> { run.skipped++; run.item() }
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
                run.error("Не найдено в корзине: ${Paths.name(path)}")
                continue
            }
            val original = info.originalPath
            if (!trash.isRestorable(path, original)) {
                // Запись .trashinfo лежит в общем хранилище: другое приложение могло её подменить.
                run.error("${Paths.name(original)}: прежнее место вне тома корзины — восстановите вручную")
                continue
            }
            guarded(run, item) {
                mkdirs(Paths.parent(original) ?: "/")
                // В итог попадает, куда легло на самом деле (могли «оставить оба») — это нужно отмене.
                place(item.copy(name = Paths.name(original)), original, move = true, run, record = true)
                if (vfs(path).stat(path) == null) trash.forget(path)
            }
        }
        run.summary()
    }

    /** Окончательно стереть объекты корзины. */
    suspend fun purge(trashedPaths: List<String>, ctl: OpControl): OpSummary = delete(trashedPaths, ctl)

    suspend fun emptyTrash(ctl: OpControl): OpSummary = purge(trash.list().map { it.path }, ctl)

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
            v.rename(path, temp)
            try {
                v.rename(temp, target)
            } catch (e: IOException) {
                runCatching { v.rename(temp, path) }
                throw e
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
        var completed = 0
        try {
            for (step in steps) {
                currentCoroutineContext().ensureActive()
                run.checkpoint()
                step.vfs.rename(step.from, step.to)
                completed++
                run.item()
            }
            currentCoroutineContext().ensureActive()
        } catch (e: Throwable) {
            // Vfs.rename не заменяет занятый путь. При повторном сбое сохраняем
            // исходную ошибку и пытаемся вернуть остальные объекты, не удаляя файлы.
            for (i in completed - 1 downTo 0) {
                val step = steps[i]
                try {
                    step.vfs.rename(step.to, step.from)
                } catch (rollback: Exception) {
                    e.addSuppressed(rollback)
                }
            }
            throw e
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
        const val BUFFER = 256 * 1024
    }
}
