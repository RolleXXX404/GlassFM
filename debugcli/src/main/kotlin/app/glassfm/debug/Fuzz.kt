package app.glassfm.debug

import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.FileOperations
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpProgress
import app.glassfm.core.fs.OpSummary
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.Transfer
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.isLeftover
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlin.random.Random

/**
 * Случайные операции настоящего движка (FileOperations + TrashStore + LocalVfs) в песочнице,
 * со сбоями ввода-вывода в случайных местах: отказ rename/delete/mkdir, обрыв чтения
 * и «нет места» посреди записи — по одному сбою на операцию, как бывает в жизни.
 *
 * После каждой операции проверяется:
 *   FS-001 ни один файл не потерян (кроме удалённых и заменённых по ответу человека);
 *   FS-002 не осталось .glassfm-part/-old/-rename;
 *   FS-003 успешная операция сделала ровно обещанное;
 *   FS-004 «Отменить» перемещения и переименования возвращает дерево байт в байт;
 *   FS-005/006 нет неожиданных исключений и зависаний; FS-008 недопустимые имена отвергаются;
 *   FS-007 запись корзины читается и указывает на правильное прежнее место;
 *   FS-009 незавершённое пакетное переименование возвращает все исходные имена.
 */
object Fuzz {
    fun run(report: Report, project: Project, args: Args) {
        val seed = args.long("seed", Math.floorMod(System.nanoTime() / 1000, 1_000_000L))
        val rounds = args.int("rounds", 100).coerceIn(1, 100_000)
        val rate = if (args.has("no-faults")) 0.0 else args.double("faults", 0.15).coerceIn(0.0, 1.0)
        val verify = args.has("verify")
        report.check("fuzz", "Движок операций: случайные действия со сбоями ввода-вывода") { c ->
            c.details["seed"] = seed
            c.details["rounds"] = rounds
            c.details["fault_rate"] = rate
            c.details["verify"] = verify
            c.details["repeat"] = buildString {
                append("glassfm-debug fuzz --seed $seed --rounds $rounds ")
                append(if (rate == 0.0) "--no-faults" else "--faults $rate")
                if (verify) append(" --verify")
            }
            val sandbox = Files.createTempDirectory("glassfm-fuzz").toFile()
            val world = FuzzWorld(File(sandbox, "vol"), seed, rate, verify = verify)
            try {
                world.populate()
                for (round in 1..rounds) {
                    world.step(round, c)
                    if (c.errors >= 3) {
                        c.details["stopped_at_round"] = round
                        break
                    }
                }
                world.finish(c)
            } finally {
                val log = File(project.outDir, "fuzz-$seed.log")
                runCatching {
                    log.parentFile.mkdirs()
                    log.writeText(world.log.joinToString("\n") + "\n")
                    report.artifacts += runCatching { project.root.toPath().relativize(log.toPath()).toString() }.getOrDefault(log.path)
                }
                c.details["operations"] = world.stats
                c.details["faults_injected"] = world.faultsInjected
                if (args.has("keep")) c.details["sandbox"] = sandbox.path else sandbox.deleteRecursively()
            }
        }
    }
}

internal class FuzzWorld(
    private val vol: File,
    seed: Long,
    rate: Double,
    /** Подмена файловой системы — для проверки самой утилиты (подложенная «потеря данных»). */
    wrap: (Vfs) -> Vfs = { it },
    /** Проверять копии (настройка «Проверять копии»): сбой посреди проверки тоже ничего не теряет. */
    verify: Boolean = false,
) {
    private val rnd = Random(seed)
    val io = FaultyVfs(wrap(LocalVfs(trashRootFor = { p -> if (Paths.isSameOrInside(p, vol.path)) vol.path else null })), Random(seed * 7919 + 1), rate)
    private val resolver = VfsResolver { io }
    // У .trashinfo точность до секунды. Скорость диска не должна менять
    // порядок восстановления, поэтому каждому раунду соответствует одна секунда.
    private var now = 1_600_000_000_000L
    private val trash = TrashStore(resolver, roots = { listOf(vol.path) }, clock = { now })
    private val ops = FileOperations(resolver, trash, verify = { verify })
    val log = ArrayList<String>()
    val stats = sortedMapOf<String, Int>()
    var faultsInjected = 0
    private var serial = 0

    /** Что пытались сделать — для журнала, даже если операция бросила исключение. */
    private var attempt = ""

    private fun label(text: String): String {
        attempt = text
        return text
    }

    /** Мало имён — много совпадений: конфликты, замены, «оставить оба». */
    private val names = listOf("файл.txt", "Отчёт.pdf", "photo.jpg", "data.bin", "a b.txt", "x", "y", "Новая папка", "дубль", "Z.TXT")
    private val invalid = listOf("", ".", "..", "a/b", "x\u0000y")

    enum class Kind { COPY, MOVE, RENAME, RENAME_MANY, TRASH, RESTORE, DELETE, EMPTY_TRASH, DUPLICATE, CREATE_DIR, CREATE_FILE, WRITE }

    private class Applied(
        val kind: Kind,
        val label: String,
        val summary: OpSummary? = null,
        val transfer: Transfer? = null,
        val created: String? = null,
        /** Удаляемое по просьбе (DELETE, очистка корзины): его исчезновение — не потеря. */
        val erased: List<String> = emptyList(),
        val sources: List<String> = emptyList(),
        /** Имя недопустимо: операция обязана отказать. */
        val mustFail: Boolean = false,
    )

    fun populate() {
        listOf("a", "b", "c", "a/x", "b/y/z").forEach { File(vol, it).mkdirs() }
        val dirs = Trees.dirs(vol).map { it.path }.sorted()
        repeat(16) { writeRandomFile(dirs) }
        log += "мир: ${Trees.snapshot(vol).size} объектов"
    }

    private fun writeRandomFile(dirs: List<String>): String? {
        val f = File(dirs.random(rnd), names.random(rnd))
        if (f.exists()) return null
        serial++
        f.writeBytes("#$serial ".toByteArray() + ByteArray(rnd.nextInt(0, 6000)) { rnd.nextInt().toByte() })
        return f.path
    }

    /** Выбор целей из уже проверенного и упорядоченного снимка. Не зависим от порядка readdir. */
    private class Targets(root: File, before: Map<String, Trees.Node>) {
        val directories = arrayListOf(root.path)
        val items = ArrayList<String>(before.size)

        init {
            for ((relative, node) in before) {
                if (relative == TrashStore.DIR || relative.startsWith("${TrashStore.DIR}/")) continue
                val path = File(root, relative).path
                items += path
                if (node.dir) directories += path
            }
        }
    }

    /** 1..[max] объектов; обычно без вложенных друг в друга (как в одной панели), иногда — с ними (как в поиске). */
    private fun Targets.pick(max: Int): List<String> {
        val all = items
        if (all.isEmpty()) return emptyList()
        val chosen = all.shuffled(rnd).take(rnd.nextInt(1, max + 1))
        if (rnd.nextInt(5) == 0) return chosen
        return chosen.filter { p -> chosen.none { o -> o != p && Paths.isInside(p, o) } }
    }

    private fun rel(p: String): String = if (p == vol.path) "" else File(p).relativeTo(vol).path

    private fun choose(files: Int): Kind {
        val crowded = files > 220
        val weights = mapOf(
            Kind.COPY to if (crowded) 1 else 14, Kind.MOVE to 14, Kind.RENAME to 12, Kind.RENAME_MANY to 6,
            Kind.TRASH to 10, Kind.RESTORE to 8, Kind.DELETE to if (crowded) 20 else 5, Kind.EMPTY_TRASH to if (crowded) 6 else 1,
            Kind.DUPLICATE to if (crowded) 1 else 6, Kind.CREATE_DIR to 4, Kind.CREATE_FILE to 4, Kind.WRITE to if (files < 10) 30 else 6,
        )
        var r = rnd.nextInt(weights.values.sum())
        for ((k, w) in weights) {
            if (r < w) return k
            r -= w
        }
        return Kind.WRITE
    }

    private fun newName(path: String): String {
        val current = Paths.name(path)
        val r = rnd.nextInt(100)
        return when {
            r < 8 -> invalid.random(rnd)
            r < 26 -> current.map { if (it.isUpperCase()) it.lowercaseChar() else it.uppercaseChar() }.joinToString("")
            r < 34 -> current
            else -> names.random(rnd)
        }
    }

    private suspend fun Targets.execute(kind: Kind, ctl: RandomControl): Applied? = when (kind) {
        Kind.COPY, Kind.MOVE -> {
            val src = pick(3)
            if (src.isEmpty()) null else {
                val dest = directories.random(rnd)
                val label = label("${kind.name.lowercase()} ${src.map(::rel)} → /${rel(dest)}")
                val s = if (kind == Kind.COPY) ops.copy(src, dest, ctl) else ops.move(src, dest, ctl)
                Applied(kind, label, summary = s, sources = src)
            }
        }
        Kind.RENAME -> pick(1).singleOrNull()?.let { p ->
            val name = newName(p)
            val label = label("rename ${rel(p)} → «${name.replace("\u0000", "\\0")}»")
            Applied(kind, label, transfer = ops.rename(p, name), sources = listOf(p), mustFail = name in invalid)
        }
        Kind.RENAME_MANY -> {
            val siblings = items.groupBy(Paths::parent).values.filter { it.size >= 2 }.randomOrNull(rnd)
            if (siblings == null) null else {
                val items = siblings.shuffled(rnd).take(rnd.nextInt(2, 4))
                // Половина — перестановка своих же имён (обмен a↔b), половина — имена из общего набора.
                val targets = if (rnd.nextBoolean()) items.map(Paths::name).let { it.drop(1) + it.first() } else items.map { names.random(rnd) }
                val pairs = items.zip(targets)
                val label = label("renameMany ${pairs.map { (p, n) -> rel(p) + "→" + n }}")
                Applied(kind, label, summary = ops.renameMany(pairs, ctl), sources = items)
            }
        }
        Kind.TRASH -> pick(2).takeIf { it.isNotEmpty() }?.let { src ->
            val label = label("trash ${src.map(::rel)}")
            Applied(kind, label, summary = ops.moveToTrash(src, ctl), sources = src)
        }
        Kind.RESTORE -> trash.list().map { it.path }.shuffled(rnd).take(rnd.nextInt(1, 3)).takeIf { it.isNotEmpty() }?.let { src ->
            val label = label("restore ${src.map(::rel)}")
            Applied(kind, label, summary = ops.restore(src, ctl), sources = src)
        }
        Kind.DELETE -> pick(2).takeIf { it.isNotEmpty() }?.let { src ->
            val label = label("delete ${src.map(::rel)}")
            Applied(kind, label, summary = ops.delete(src, ctl), erased = src, sources = src)
        }
        Kind.EMPTY_TRASH -> {
            val all = trash.list().map { it.path }
            val label = label("emptyTrash (${all.size})")
            Applied(kind, label, summary = ops.emptyTrash(ctl), erased = all, sources = all)
        }
        Kind.DUPLICATE -> pick(2).takeIf { it.isNotEmpty() }?.let { src ->
            val label = label("duplicate ${src.map(::rel)}")
            Applied(kind, label, summary = ops.duplicate(src, ctl), sources = src)
        }
        Kind.CREATE_DIR, Kind.CREATE_FILE -> {
            val parent = directories.random(rnd)
            val name = if (rnd.nextInt(10) == 0) invalid.random(rnd) else names.random(rnd)
            val label = label("${kind.name.lowercase()} /${rel(parent)} «${name.replace("\u0000", "\\0")}»")
            val made = if (kind == Kind.CREATE_DIR) ops.createFolder(parent, name) else ops.createFile(parent, name)
            Applied(kind, label, created = made, mustFail = name in invalid)
        }
        Kind.WRITE -> {
            attempt = "write"
            writeRandomFile(directories)?.let { Applied(kind, "write ${rel(it)}") }
        }
    }

    private fun trashState(): Pair<Set<String>, Set<String>> {
        val root = File(vol, TrashStore.DIR)
        val files = File(root, "files").list()?.toSet().orEmpty()
        val infos = File(root, "info").list()?.filter { it.endsWith(".trashinfo") }?.map { it.removeSuffix(".trashinfo") }?.toSet().orEmpty()
        return files to infos
    }

    fun step(round: Int, c: Check) {
        now = 1_600_000_000_000L + round * 1000L
        val before = Trees.snapshot(vol)
        val (trashFilesBefore, trashInfosBefore) = trashState()
        val kind = choose(before.count { !it.value.dir })
        val ctl = RandomControl(rnd)
        attempt = kind.name.lowercase()
        io.arm(renameAllowed = rnd.nextInt(10) >= 3)
        var applied: Applied? = null
        var thrown: Throwable? = null
        var cancelled = false
        try {
            val targets = Targets(vol, before)
            applied = runBlocking { withTimeout(30_000) { targets.execute(kind, ctl) } }
        } catch (e: TimeoutCancellationException) {
            thrown = e
        } catch (e: CancellationException) {
            cancelled = true
        } catch (e: IOException) {
            thrown = e
        } catch (e: Exception) {
            thrown = e
        }
        val injected = io.disarm()
        faultsInjected += injected.size
        stats.merge(kind.name.lowercase(), 1, Int::plus)
        val after = Trees.snapshot(vol)
        val label = applied?.label ?: attempt
        log += buildString {
            append("[$round] $label")
            if (injected.isNotEmpty()) append("  сбой: ").append(injected.joinToString())
            if (ctl.answers.isNotEmpty()) append("  ответы: ").append(ctl.describe())
            if (cancelled) append("  ОТМЕНЕНО")
            thrown?.let { append("  исключение: ").append(it.javaClass.simpleName).append(": ").append(it.message) }
            applied?.summary?.errors?.takeIf { it.isNotEmpty() }?.let { append("  ошибки: ").append(it) }
        }
        val where = mapOf("round" to round, "operation" to label, "faults" to injected, "answers" to ctl.describe(), "log_tail" to log.takeLast(8))

        when (thrown) {
            null, is IOException -> Unit
            is TimeoutCancellationException -> c.error("FS-006", "Раунд $round: операция не закончилась за 30 с", context = where)
            else -> c.error("FS-005", "Раунд $round: ${thrown.javaClass.name}: ${thrown.message}", context = where + ("stack" to thrown.stackTrace.take(10).map { it.toString() }))
        }
        if (applied?.mustFail == true && thrown == null && !cancelled) c.error("FS-008", "Раунд $round: принято недопустимое имя — $label", context = where)

        if (kind == Kind.RENAME_MANY && (thrown != null || cancelled || !applied?.summary?.errors.isNullOrEmpty()) &&
            !same(before, after)
        ) {
            c.error(
                "FS-009", "Раунд $round: после отказа пакетного переименования изменилось дерево",
                context = where + ("diff" to diff(before, after).take(8)),
            )
        }
        leftovers(round, before, after, injected, c, where)
        conservation(round, before, after, applied, ctl, c, where)

        for (entry in applied?.summary?.trashed.orEmpty()) {
            val info = trash.infoFor(entry.trashedPath)
            if (info == null || info.originalPath != entry.original || info.deletedMs <= 0L) {
                c.error("FS-007", "Раунд $round: неверная запись корзины для «${rel(entry.original)}»", context = where)
            }
        }
        val (trashFiles, trashInfos) = trashState()
        val unrestorable = (trashFiles - trashInfos) - (trashFilesBefore - trashInfosBefore)
        if (unrestorable.isNotEmpty()) c.error("FS-007", "Раунд $round: в корзине без записи о происхождении: $unrestorable", context = where)
        val orphans = (trashInfos - trashFiles) - (trashInfosBefore - trashFilesBefore)
        if (orphans.isNotEmpty()) {
            if (injected.any { it.startsWith("delete ") }) log += "    записи корзины без объекта после сбоя уборки (ожидаемо): $orphans"
            else c.warn("FS-007", "Раунд $round: записи корзины без объекта: $orphans", context = where)
        }

        val clean = thrown == null && !cancelled && applied != null && injected.isEmpty() &&
            applied.summary?.errors.isNullOrEmpty() && !ctl.skippedOrCancelled && !applied.mustFail
        if (clean) {
            postconditions(round, before, after, applied, ctl, c, where)
            undo(round, before, applied, ctl, c, where)
        }
    }

    private fun leftovers(round: Int, before: Map<String, Trees.Node>, after: Map<String, Trees.Node>, injected: List<String>, c: Check, where: Map<String, Any?>) {
        val found = after.keys.filter { isLeftover(it.substringAfterLast('/')) && it !in before }
        if (found.isEmpty()) return
        // Сбой пришёлся на удаление — а удаление после основной работы и есть уборка
        // (временного, отложенной старой версии): оставить её — честно, это не ошибка движка.
        val cleanupFault = injected.any { it.startsWith("delete ") }
        if (cleanupFault) {
            log += "    остатки после сбоя уборки (ожидаемо): $found"
        } else {
            c.error("FS-002", "Раунд $round: остались ${found.take(5)}", context = where)
        }
        // Мир чистим, чтобы следующие раунды проверяли своё.
        found.forEach { File(vol, it).deleteRecursively() }
    }

    private fun isTrashInfo(rel: String) = rel.startsWith("${TrashStore.DIR}/info/") || rel == "${TrashStore.DIR}/.nomedia"

    private fun conservation(
        round: Int,
        before: Map<String, Trees.Node>,
        after: Map<String, Trees.Node>,
        applied: Applied?,
        ctl: RandomControl,
        c: Check,
        where: Map<String, Any?>,
    ) {
        val allowed = ((applied?.erased ?: emptyList()) + ctl.deletedForever).map(::rel)
        fun mayVanish(p: String) = allowed.any { a -> p == a || p.startsWith("$a/") }
        fun contents(s: Map<String, Trees.Node>, skip: (String) -> Boolean) =
            s.asSequence().filter { (k, v) -> !v.dir && !v.link && !skip(k) }.groupingBy { it.value.hash!! }.eachCount()
        val had = contents(before) { isTrashInfo(it) || mayVanish(it) }.toMutableMap()
        // Заменённое по ответу «заменить» — по содержимому, снятому в момент вопроса: заменяемое
        // могло появиться в этой же операции (два источника с одним именем).
        ctl.replacedContents.forEach { h -> had.computeIfPresent(h) { _, n -> (n - 1).takeIf { it > 0 } } }
        val has = contents(after) { isTrashInfo(it) }
        val lost = had.filter { (h, n) -> (has[h] ?: 0) < n }.keys
        if (lost.isEmpty()) return
        val paths = before.filter { (_, v) -> v.hash in lost }.keys.take(5)
        c.error("FS-001", "Раунд $round: пропало содержимое $paths", context = where + ("allowed_to_vanish" to allowed) + ("replaced" to ctl.replacedTargets))
    }

    private fun sub(s: Map<String, Trees.Node>, rel: String): Map<String, Trees.Node> =
        s.filterKeys { it == rel || it.startsWith("$rel/") }.mapKeys { it.key.removePrefix(rel) }

    private fun same(a: Map<String, Trees.Node>, b: Map<String, Trees.Node>) = a == b

    /** Чем [got] отличается от [want]: нет, лишнее, другое содержимое (для контекста находки). */
    private fun diff(want: Map<String, Trees.Node>, got: Map<String, Trees.Node>): List<String> =
        (want.keys - got.keys).map { "нет «$it»" } + (got.keys - want.keys).map { "лишнее «$it»" } +
            (want.keys intersect got.keys).filter { got[it] != want[it] }.map { "другое «$it»" }

    private fun postconditions(round: Int, before: Map<String, Trees.Node>, after: Map<String, Trees.Node>, a: Applied, ctl: RandomControl, c: Check, where: Map<String, Any?>) {
        var detail: List<String> = emptyList()
        fun fail(what: String) = c.error("FS-003", "Раунд $round: $what", context = where + ("diff" to detail.take(8)))
        fun contains(big: Map<String, Trees.Node>, small: Map<String, Trees.Node>): Boolean {
            if (small.all { (k, v) -> big[k] == v }) return true
            detail = diff(small, big).filter { !it.startsWith("лишнее") }
            return false
        }
        fun same(x: Map<String, Trees.Node>, y: Map<String, Trees.Node>): Boolean {
            if (x == y) return true
            detail = diff(y, x)
            return false
        }
        // Вложенные друг в друга источники (так бывает в результатах поиска) меняют друг друга по ходу
        // операции: «до» уже не равно «после» по каждому в отдельности. Там проверяются только
        // сохранность (FS-001) и мусор (FS-002).
        val overlapping = a.sources.any { p -> a.sources.any { o -> o != p && Paths.isInside(p, o) } }
        if (overlapping && a.kind != Kind.DELETE && a.kind != Kind.EMPTY_TRASH) return
        // Перенесённое могло быть заменено следующим источником с тем же именем — по ответу «заменить»:
        // такой перенос сверять с исходным бессмысленно.
        val replaced = ctl.replacedTargets
        val transfers = a.summary?.transfers.orEmpty().filter { t -> replaced.none { p -> Paths.isSameOrInside(p, t.to) } }
        when (a.kind) {
            Kind.COPY -> for (t in transfers) {
                if (!contains(sub(after, rel(t.to)), sub(before, rel(t.from)))) fail("копия ${rel(t.to)} не совпадает с ${rel(t.from)}")
                val touched = transfers.any { o -> Paths.isSameOrInside(o.to, t.from) }
                if (!touched && !same(sub(after, rel(t.from)), sub(before, rel(t.from)))) fail("копирование изменило источник ${rel(t.from)}")
            }
            Kind.MOVE -> for (t in transfers) {
                if (!contains(sub(after, rel(t.to)), sub(before, rel(t.from)))) fail("перенесённое ${rel(t.to)} не совпадает с ${rel(t.from)}")
                if (t.from != t.to && rel(t.from) in after && transfers.none { o -> Paths.isSameOrInside(t.from, o.to) }) fail("после переноса остался источник ${rel(t.from)}")
            }
            Kind.RENAME -> a.transfer?.takeIf { it.from != it.to }?.let { t ->
                if (!same(sub(after, rel(t.to)), sub(before, rel(t.from)))) fail("переименованное ${rel(t.to)} не совпадает с ${rel(t.from)}")
                if (rel(t.from) in after && !t.from.equals(t.to, ignoreCase = true)) fail("после переименования осталось старое имя ${rel(t.from)}")
            }
            Kind.RENAME_MANY -> for (t in transfers) {
                if (!same(sub(after, rel(t.to)), sub(before, rel(t.from)))) fail("пакетное переименование: ${rel(t.to)} ≠ ${rel(t.from)}")
            }
            Kind.TRASH -> for (e in a.summary?.trashed.orEmpty()) {
                if (rel(e.original) in after) fail("после удаления в корзину осталось ${rel(e.original)}")
                if (!same(sub(after, rel(e.trashedPath)), sub(before, rel(e.original)))) fail("в корзине ${rel(e.trashedPath)} не то, что удаляли")
            }
            Kind.RESTORE -> for (t in transfers) {
                if (!contains(sub(after, rel(t.to)), sub(before, rel(t.from)))) fail("восстановленное ${rel(t.to)} не совпадает с ${rel(t.from)}")
                if (rel(t.from) in after) fail("восстановленное осталось в корзине: ${rel(t.from)}")
            }
            Kind.DELETE, Kind.EMPTY_TRASH -> for (p in a.erased) if (rel(p) in after) fail("не удалено ${rel(p)}")
            Kind.DUPLICATE -> for (t in transfers) {
                if (!same(sub(after, rel(t.to)), sub(before, rel(t.from)))) fail("дубликат ${rel(t.to)} не совпадает с ${rel(t.from)}")
            }
            Kind.CREATE_DIR, Kind.CREATE_FILE -> a.created?.let { p ->
                val n = after[rel(p)]
                when {
                    n == null -> fail("не создано ${rel(p)}")
                    n.dir != (a.kind == Kind.CREATE_DIR) -> fail("создано не того типа: ${rel(p)}")
                }
            }
            Kind.WRITE -> Unit
        }
    }

    /** Отмена — как в приложении: обратный relocate каждого переноса. Без сбоев: проверяется сама обратимость. */
    private fun undo(round: Int, before: Map<String, Trees.Node>, a: Applied, ctl: RandomControl, c: Check, where: Map<String, Any?>) {
        if (ctl.hadReplace) return
        val transfers = when (a.kind) {
            Kind.MOVE, Kind.RENAME_MANY -> a.summary?.transfers.orEmpty()
            Kind.RENAME -> listOfNotNull(a.transfer?.takeIf { it.from != it.to })
            else -> return
        }
        if (transfers.isEmpty()) return
        val back = try {
            runBlocking {
                withTimeout(30_000) {
                    val silent = SilentControl(Answer(Choice.SKIP))
                    if (a.kind == Kind.RENAME_MANY) {
                        // Как в приложении (UndoAction.RenameBack): обратно — тоже пакетом.
                        ops.renameMany(transfers.map { it.to to Paths.name(it.from) }, silent)
                    } else {
                        ops.relocate(transfers.reversed().map { Transfer(it.to, it.from) }, silent)
                    }
                }
            }
        } catch (e: Exception) {
            c.error("FS-004", "Раунд $round: отмена упала: ${e.message}", context = where)
            return
        }
        val now = Trees.snapshot(vol).filterKeys { !isTrashInfo(it) }
        val was = before.filterKeys { !isTrashInfo(it) }
        if (!back.errors.isEmpty() || !same(now, was)) {
            c.error("FS-004", "Раунд $round: после отмены дерево другое: ${diff(was, now).take(6)} ${back.errors}", context = where)
        } else {
            log += "    отмена: дерево как до операции"
        }
    }

    fun finish(c: Check) {
        c.details["final_objects"] = Trees.snapshot(vol).size
        c.details["trash_objects"] = trashState().first.size
    }
}

/** Ответы «человека»: случайные, но воспроизводимые; замена «для всех» не даётся — иначе не видно, что заменено. */
internal class RandomControl(private val rnd: Random) : OpControl {
    val answers = ArrayList<Pair<Prompt, Answer>>()

    override fun update(transform: (OpProgress) -> OpProgress) = Unit

    override suspend fun ask(prompt: Prompt): Answer {
        val a = when (prompt) {
            is Prompt.Conflict -> {
                val r = rnd.nextInt(100)
                when {
                    r < 3 -> Answer(Choice.CANCEL)
                    r < 30 -> Answer(Choice.SKIP, applyToAll = rnd.nextInt(3) == 0)
                    r < 62 -> Answer(Choice.KEEP_BOTH, applyToAll = rnd.nextInt(3) == 0)
                    else -> Answer(Choice.REPLACE)
                }
            }
            is Prompt.NoTrash -> if (rnd.nextBoolean()) Answer(Choice.DELETE) else Answer(Choice.SKIP)
            is Prompt.Password -> Answer(Choice.CANCEL)
        }
        answers += prompt to a
        if (prompt is Prompt.Conflict && a.choice == Choice.REPLACE && !(prompt.source.isDirectory && prompt.target.isDirectory)) {
            Trees.forEachHash(File(prompt.target.path)) { replacedContents += it }
        }
        return a
    }

    /** Содержимое заменённого (снято до замены): одна его копия может исчезнуть законно. */
    val replacedContents = ArrayList<String>()

    /** Заменённое по ответу «заменить» (кроме слияния папок): его исчезновение — не потеря. */
    val replacedTargets: List<String>
        get() = answers.mapNotNull { (p, a) ->
            (p as? Prompt.Conflict)?.takeIf { a.choice == Choice.REPLACE && !(it.source.isDirectory && it.target.isDirectory) }?.target?.path
        }

    val deletedForever: List<String> get() = answers.mapNotNull { (p, a) -> (p as? Prompt.NoTrash)?.takeIf { a.choice == Choice.DELETE }?.item?.path }
    val hadReplace: Boolean get() = answers.any { it.second.choice == Choice.REPLACE }
    val skippedOrCancelled: Boolean get() = answers.any { it.second.choice == Choice.SKIP || it.second.choice == Choice.CANCEL }

    fun describe(): String = answers.joinToString { (p, a) ->
        val what = when (p) {
            is Prompt.Conflict -> "конфликт ${p.source.name}"
            is Prompt.NoTrash -> "без корзины ${p.item.name}"
            is Prompt.Password -> "пароль"
        }
        "$what: ${a.choice}" + if (a.applyToAll) " (для всех)" else ""
    }
}

/**
 * Файловая система со сбоями: не больше одного за операцию (budget), в случайном месте —
 * mkdir/createFile/rename/delete, открытие, обрыв чтения или «нет места» посреди записи.
 * [renameAllowed] = false заставляет движок переносить копированием (как между томами).
 */
internal class FaultyVfs(private val inner: Vfs, private val rnd: Random, private val rate: Double) : Vfs by inner {
    @Volatile private var armed = false
    @Volatile private var budget = 0
    @Volatile var renameAllowed = true
    private val injected = ArrayList<String>()

    fun arm(renameAllowed: Boolean) {
        armed = rate > 0
        budget = 1
        injected.clear()
        this.renameAllowed = renameAllowed
    }

    fun disarm(): List<String> {
        armed = false
        renameAllowed = true
        return synchronized(injected) { injected.toList() }
    }

    private fun fault(what: String): Boolean {
        if (!armed || budget <= 0 || rnd.nextDouble() >= rate) return false
        budget--
        synchronized(injected) { injected += what }
        return true
    }

    private fun n(p: String) = Paths.name(p)
    private fun boom(what: String): Nothing = throw IOException("Сбой ввода-вывода (fuzz): $what")

    override fun list(path: String): List<FileItem> = inner.list(path).sortedBy { it.name }

    override fun mkdir(path: String) {
        if (fault("mkdir ${n(path)}")) boom("mkdir")
        inner.mkdir(path)
    }

    override fun createFile(path: String) {
        if (fault("createFile ${n(path)}")) boom("createFile")
        inner.createFile(path)
    }

    override fun rename(from: String, to: String) {
        if (fault("rename ${n(from)} → ${n(to)}")) boom("rename")
        inner.rename(from, to)
    }

    override fun delete(path: String) {
        if (fault("delete ${n(path)}")) boom("delete")
        inner.delete(path)
    }

    override fun openRead(path: String): InputStream {
        if (fault("openRead ${n(path)}")) boom("openRead")
        val s = inner.openRead(path)
        return if (fault("read ${n(path)}")) FailingInput(s, rnd.nextInt(0, 8192)) else s
    }

    override fun openWrite(path: String, size: Long): OutputStream {
        if (fault("openWrite ${n(path)}")) boom("openWrite")
        val s = inner.openWrite(path, size)
        return if (fault("write ${n(path)}")) FailingOutput(s, rnd.nextInt(0, 8192)) else s
    }

    override fun canRename(from: String, to: String): Boolean = renameAllowed && inner.canRename(from, to)

    private class FailingInput(inner: InputStream, private var left: Int) : FilterInputStream(inner) {
        override fun read(): Int {
            if (left-- <= 0) throw IOException("Сбой чтения (fuzz)")
            return super.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) throw IOException("Сбой чтения (fuzz)")
            val n = super.read(b, off, minOf(len, left))
            if (n > 0) left -= n
            return n
        }
    }

    private class FailingOutput(inner: OutputStream, private var left: Int) : FilterOutputStream(inner) {
        override fun write(b: Int) {
            if (left-- <= 0) throw IOException("Нет места на диске (fuzz)")
            out.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len > left) {
                out.write(b, off, left)
                left = 0
                throw IOException("Нет места на диске (fuzz)")
            }
            out.write(b, off, len)
            left -= len
        }
    }
}
