package app.glassfm.debug

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.FileVisitResult
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import kotlin.random.Random

/** Деревья для проверок и их снимки. */
object Trees {
    /**
     * Дерево из того, на чём спотыкаются файловые менеджеры: кириллица и эмодзи, пробелы
     * и спецсимволы, скрытые файлы и папки, пустые, регистр расширений, длинные имена,
     * ссылки на файл и на папку, битая ссылка, разное время изменения.
     */
    fun varied(root: File, seed: Long = 7): File {
        val rnd = Random(seed)
        var stamp = 1_600_000_000_000L
        fun file(rel: String, size: Int) = File(root, rel).apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(size) { rnd.nextInt().toByte() })
            stamp += 86_400_000L + rnd.nextLong(0, 86_400_000L)
            setLastModified(stamp)
        }
        file("Документы/Отчёт за май.pdf", 12_345)
        file("Документы/notes.TXT", 100)
        file("Документы/.черновик.txt", 10)
        file("Фото/IMG_0001.JPG", 70_000)
        file("Фото/IMG_0002.jpg", 64_000)
        file("Фото/Отпуск 2024/море и солнце.heic", 33_000)
        file("Музыка/track #1 & co's.mp3", 50_000)
        file("Видео/clip.MP4", 120_000)
        file("Загрузки/app-release.apk", 40_000)
        file("Загрузки/архив.zip", 5_000)
        file("Загрузки/без расширения", 7)
        file("Загрузки/пустой.txt", 0)
        file("Загрузки/.nomedia", 0)
        file(".скрытая папка/внутри.txt", 5)
        file("глубоко/a/b/c/d/e/f.txt", 3)
        file("emoji 😀/файл 🎉.txt", 4)
        file("long/" + "д".repeat(120) + ".txt", 1)
        File(root, "Пустая папка").mkdirs()
        runCatching {
            Files.createSymbolicLink(File(root, "ссылка на фото").toPath(), File(root, "Фото").toPath())
            Files.createSymbolicLink(File(root, "Документы/ссылка.pdf").toPath(), File(root, "Документы/Отчёт за май.pdf").toPath())
            Files.createSymbolicLink(File(root, "битая ссылка").toPath(), File(root, "нет такого").toPath())
        }
        return root
    }

    /** Атрибуты уже есть у обходчика. Ссылку учитываем, но никогда не заходим в её цель. */
    private fun walk(root: Path, visit: (Path, BasicFileAttributes) -> Unit) {
        if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                visit(dir, attrs)
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (!attrs.isRegularFile && !attrs.isSymbolicLink) throw IOException("Необычный тип файла: $file")
                visit(file, attrs)
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** Все папки дерева, без захода по ссылкам. */
    fun dirs(root: File): List<File> = buildList {
        walk(root.toPath()) { path, attrs -> if (attrs.isDirectory) add(path.toFile()) }
    }

    data class Node(val dir: Boolean, val hash: String?, val linkTarget: String?) {
        val link: Boolean get() = linkTarget != null
    }

    /** Снимок: относительный путь → тип и полный SHA-256 каждого обычного файла. */
    fun snapshot(root: File): Map<String, Node> {
        val out = sortedMapOf<String, Node>()
        val base = root.toPath()
        val contents = Contents()
        walk(base) { path, attrs ->
            if (path != base) {
                val hash = if (attrs.isRegularFile) contents.hash(path) else null
                val target = if (attrs.isSymbolicLink) Files.readSymbolicLink(path).toString() else null
                out[base.relativize(path).toString()] = Node(attrs.isDirectory, hash, target)
            }
        }
        return out
    }

    /** Учитываем содержимое заменяемого файла или папки с теми же правилами, что в снимке. */
    fun forEachHash(root: File, action: (String) -> Unit) {
        val contents = Contents()
        walk(root.toPath()) { path, attrs -> if (attrs.isRegularFile) action(contents.hash(path)) }
    }

    /** Один буфер на обход. После digest() можно сразу обрабатывать следующий файл. */
    private class Contents {
        private val buffer = ByteArray(64 * 1024)
        private val digest = MessageDigest.getInstance("SHA-256")

        fun hash(path: Path): String {
            Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().toHexString()
        }
    }
}
