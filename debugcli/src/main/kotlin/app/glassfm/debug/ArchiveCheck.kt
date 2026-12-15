package app.glassfm.debug

import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.archive.ArchiveOperations
import app.glassfm.core.archive.CompressionLevel
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpProgress
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.isLeftover
import app.glassfm.core.nativebridge.NativeBridge
import app.glassfm.core.nativebridge.NativeRarBackend
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Архивы движком приложения: туда и обратно для всех форматов, пароль, zip slip, уборка. */
object ArchiveCheck {
    fun run(report: Report, @Suppress("UNUSED_PARAMETER") project: Project) {
        val work = Files.createTempDirectory("glassfm-archives").toFile()
        try {
            val vfs = LocalVfs()
            val ops = ArchiveOperations(VfsResolver { vfs }, File(work, "cache"), if (NativeBridge.isLoaded) NativeRarBackend() else null)
            val tree = sample(File(work, "Папка с данными"))
            report.check("archives.roundtrip", "Сжатие и распаковка: все форматы") { c -> roundtrip(c, ops, work, tree) }
            report.check("archives.password", "ZIP с паролем") { c -> password(c, ops, work, tree) }
            report.check("archives.slip", "Записи «../» не выходят за папку (zip slip)") { c -> slip(c, ops, work) }
            report.check("archives.conflicts", "Распаковка поверх: замена без остатков") { c -> conflicts(c, ops, work, tree) }
        } finally {
            work.deleteRecursively()
        }
    }

    /** Дерево без ссылок: пустой файл, пустая папка, кириллица, сжимаемое и случайное. */
    private fun sample(root: File): File {
        val rnd = Random(42)
        fun file(rel: String, bytes: ByteArray) = File(root, rel).apply { parentFile.mkdirs(); writeBytes(bytes) }
        file("readme.txt", "Привет, архив!\n".repeat(200).toByteArray())
        file("Фото/снимок 1.jpg", ByteArray(150_000) { rnd.nextInt().toByte() })
        file("Фото/Вложенная/пусто.txt", ByteArray(0))
        file("данные.bin", ByteArray(1_200_000) { (it % 251).toByte() })
        file("a b & c's.txt", "spaces".toByteArray())
        File(root, "Пустая папка").mkdirs()
        return root
    }

    private fun roundtrip(c: Check, ops: ArchiveOperations, work: File, tree: File) {
        val formats = ArchiveFormat.entries.filter { it.writable }
        val expected = Trees.snapshot(tree)
        for (format in formats) {
            val archive = File(work, "out/проверка${format.extension}").apply { parentFile.mkdirs(); delete() }
            val t0 = System.nanoTime()
            val packed = runBlocking { ops.compress(listOf(tree.path), archive.path, format, CompressionLevel.NORMAL, null, SilentControl()) }
            if (packed.errors.isNotEmpty() || !archive.isFile) {
                c.error("AR-001", "${format.label}: сжатие не удалось ${packed.errors}")
                continue
            }
            val listed = runCatching { ops.entries(archive.path) }.getOrElse {
                c.error("AR-002", "${format.label}: список записей не читается: ${it.message}")
                continue
            }
            val names = listed.map { it.path.removePrefix(tree.name + "/") }.filter { it != tree.name }.toSet()
            val want = expected.keys.map { it.replace(File.separatorChar, '/') }.toSet()
            if (names != want) c.error("AR-002", "${format.label}: записи не совпали", context = mapOf("extra" to (names - want).toList(), "missing" to (want - names).toList()))

            val out = File(work, "x-${format.name}").apply { mkdirs() }
            val unpacked = runBlocking { ops.extract(archive.path, out.path, null, "", SilentControl()) }
            val got = Trees.snapshot(File(out, tree.name))
            val ms = (System.nanoTime() - t0) / 1_000_000
            c.details[format.label] = "${archive.length() / 1024} КБ, $ms мс"
            if (unpacked.errors.isNotEmpty() || !same(got, expected)) {
                val diff = (got.keys - expected.keys).map { "+$it" } + (expected.keys - got.keys).map { "-$it" } +
                    (got.keys intersect expected.keys).filter { got[it]?.hash != expected[it]?.hash }.map { "≠$it" }
                c.error("AR-001", "${format.label}: распакованное не совпало с исходным", context = mapOf("diff" to diff.take(10), "errors" to unpacked.errors))
            }
            val left = out.walkTopDown().filter { isLeftover(it.name) }.toList()
            if (left.isNotEmpty()) c.error("AR-005", "${format.label}: остатки ${left.map { it.name }}")
        }
    }

    private fun same(a: Map<String, Trees.Node>, b: Map<String, Trees.Node>) =
        a.keys == b.keys && a.all { (k, v) -> b[k]?.let { it.dir == v.dir && it.hash == v.hash } == true }

    private class Passwords(vararg answers: String) : OpControl {
        private val queue = ArrayDeque(answers.toList())
        val retries = ArrayList<Boolean>()
        override fun update(transform: (OpProgress) -> OpProgress) = Unit
        override suspend fun ask(prompt: Prompt): Answer = when (prompt) {
            is Prompt.Password -> {
                retries += prompt.retry
                queue.removeFirstOrNull()?.let { Answer(Choice.OK, password = it) } ?: Answer(Choice.CANCEL)
            }
            else -> Answer(Choice.SKIP)
        }
    }

    private fun password(c: Check, ops: ArchiveOperations, work: File, tree: File) {
        val archive = File(work, "secret/тайна.zip").apply { parentFile.mkdirs() }
        runBlocking { ops.compress(listOf(tree.path), archive.path, ArchiveFormat.ZIP, CompressionLevel.NORMAL, "пароль-123", SilentControl()) }
        val out = File(work, "secret-out").apply { mkdirs() }
        val ctl = Passwords("неверный", "пароль-123")
        val s = runBlocking { ops.extract(archive.path, out.path, null, "", ctl) }
        if (ctl.retries != listOf(false, true)) c.error("AR-003", "Вопросы о пароле ${ctl.retries}, ожидалось [false, true] (неверный пароль должен переспрашиваться)")
        if (s.errors.isNotEmpty() || !same(Trees.snapshot(File(out, tree.name)), Trees.snapshot(tree))) c.error("AR-003", "С верным паролем распаковано не то: ${s.errors}")
        // Без пароля данные не должны выйти наружу.
        val raw = archive.readBytes().toString(Charsets.ISO_8859_1)
        if ("Привет, архив!".toByteArray().toString(Charsets.ISO_8859_1) in raw) c.error("AR-003", "Содержимое видно в архиве открытым текстом — шифрование не включилось")
    }

    private fun slip(c: Check, ops: ArchiveOperations, work: File) {
        val box = File(work, "slip").apply { mkdirs() }
        val archive = File(box, "злой.zip")
        ZipOutputStream(archive.outputStream()).use { z ->
            for (name in listOf("../вне.txt", "a/../../вне2.txt", "/абсолютный.txt", "норм/../норм.txt", "..\\вне3.txt")) {
                z.putNextEntry(ZipEntry(name))
                z.write("x".toByteArray())
                z.closeEntry()
            }
        }
        val dest = File(box, "dest").apply { mkdirs() }
        runCatching { runBlocking { ops.extract(archive.path, dest.path, null, "", SilentControl()) } }
        val inside = dest.canonicalPath + File.separator
        val escaped = work.walkTopDown()
            .filter { it.isFile && (it.name.startsWith("вне") || it.name == "абсолютный.txt") }
            .filter { !it.canonicalPath.startsWith(inside) }
            .toList()
        escaped.forEach { c.error("AR-004", "Запись архива легла вне папки распаковки: ${it.path}") }
        File("/абсолютный.txt").takeIf { it.exists() }?.let { c.error("AR-004", "Абсолютный путь из архива записан в корень: ${it.path}") }
        c.details["inside"] = dest.walkTopDown().filter { it.isFile }.map { it.relativeTo(dest).path }.toList()
    }

    private fun conflicts(c: Check, ops: ArchiveOperations, work: File, tree: File) {
        val archive = File(work, "conf/набор.zip").apply { parentFile.mkdirs() }
        runBlocking { ops.compress(listOf(tree.path), archive.path, ArchiveFormat.ZIP, CompressionLevel.STORE, null, SilentControl()) }
        val out = File(work, "conf-out").apply { mkdirs() }
        // Всё уже лежит, но другое: «заменить» должно дать содержимое архива, без мусора.
        tree.copyRecursively(File(out, tree.name))
        File(out, "${tree.name}/readme.txt").writeText("моя версия")
        val s = runBlocking { ops.extract(archive.path, out.path, null, "", SilentControl(Answer(Choice.REPLACE))) }
        if (s.errors.isNotEmpty() || !same(Trees.snapshot(File(out, tree.name)), Trees.snapshot(tree))) c.error("AR-001", "Замена при распаковке дала не то: ${s.errors}")
        val left = out.walkTopDown().filter { isLeftover(it.name) }.toList()
        if (left.isNotEmpty()) c.error("AR-005", "После замены остались ${left.map { it.name }}")
        // «Пропустить» не трогает своё.
        File(out, "${tree.name}/readme.txt").writeText("снова моя")
        runBlocking { ops.extract(archive.path, out.path, null, "", SilentControl(Answer(Choice.SKIP))) }
        if (File(out, "${tree.name}/readme.txt").readText() != "снова моя") c.error("AR-001", "«Пропустить» перезаписал файл")
    }
}
