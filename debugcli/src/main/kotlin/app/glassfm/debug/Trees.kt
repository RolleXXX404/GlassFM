package app.glassfm.debug

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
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

    /** Все папки дерева, без захода по ссылкам. */
    fun dirs(root: File): List<File> =
        root.walkTopDown().onEnter { it == root || !Files.isSymbolicLink(it.toPath()) }.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }.toList()

    class Node(val dir: Boolean, val hash: String?, val link: Boolean)

    /** Снимок: относительный путь → тип и хеш содержимого. По ссылкам не ходит. */
    fun snapshot(root: File): Map<String, Node> {
        val out = sortedMapOf<String, Node>()
        if (!root.exists()) return out
        root.walkTopDown().onEnter { it == root || !Files.isSymbolicLink(it.toPath()) }.forEach { f ->
            if (f == root) return@forEach
            val p = f.toPath()
            val link = Files.isSymbolicLink(p)
            val dir = !link && Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
            out[f.relativeTo(root).path] = Node(dir, if (!dir && !link) hash(f) else null, link)
        }
        return out
    }

    fun hash(f: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().take(8).joinToString("") { "%02x".format(it) }
    }
}
