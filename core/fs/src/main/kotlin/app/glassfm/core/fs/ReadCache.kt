package app.glassfm.core.fs

import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** Снимок для чтения. Чужое имя из stat не должно стать путём кэша. */
fun Vfs.readVersion(path: String): FileVersion {
    val item = stat(path) ?: throw IOException("Файл не найден")
    if (item.path != path || item.name != Paths.name(path) || !Names.isSafeEntryName(item.name)) {
        throw IOException("Некорректное имя файла")
    }
    if (item.isDirectory) throw IOException("Выберите файл внутри папки")
    if (item.sizeKnown && item.sizeBytes < 0) throw IOException("Некорректный размер файла")
    return FileVersion(item, this)
}

/** Подготовка копий для просмотра и передачи через FileProvider. Изменения в них не пишутся в источник. */
class ReadCache(private val root: File) {
    fun get(vfs: Vfs, path: String, progress: (Float) -> Unit = {}, checkpoint: () -> Unit = {}): File =
        get(vfs.readVersion(path), progress, checkpoint)

    fun get(version: FileVersion, progress: (Float) -> Unit = {}, checkpoint: () -> Unit = {}): File {
        val item = version.item
        val size = item.sizeBytes.takeIf { item.sizeKnown }
        val copy = materialize(version, item.name, size, checkpoint) { out ->
            version.vfs.openRead(item.path).use { input ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                var shown = -1
                while (true) {
                    checkpoint()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) throw IOException("Чтение остановилось — повторите загрузку")
                    done = addByteCount(done, n.toLong())
                    if (size != null && done > size) throw IOException("Размер файла увеличился во время загрузки")
                    out.write(buffer, 0, n)
                    if (size != null && size > 0) {
                        // 100% — только после закрытия, проверки длины и публикации.
                        val percent = (done.toDouble() * 100 / size).toInt().coerceAtMost(99)
                        if (percent > shown) {
                            shown = percent
                            progress(percent / 100f)
                        }
                    }
                }
            }
        }
        progress(1f)
        return copy
    }

    /** [relative] — имя исходника или путь извлекаемой записи внутри версии архива. */
    fun materialize(
        version: FileVersion, relative: String, size: Long?, checkpoint: () -> Unit, write: (OutputStream) -> Unit,
    ): File {
        checkpoint()
        val key = (if (size != null) version.cacheKey() else null) ?: UUID.randomUUID().toString()
        val path = "$key/$relative"
        val target = resolve(path)
        if (size != null && target.isFile && target.length() == size) {
            target.setLastModified(System.currentTimeMillis())
            return target
        }
        val dir = target.parentFile ?: throw IOException("Не удалось определить папку кэша")
        if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Не удалось создать папку кэша")
        // Короткое независимое имя подходит и для исходных имён длиной 255 байт.
        val temp = File(dir, ".glassfm-${UUID.randomUUID()}.part")
        val output = Files.newOutputStream(temp.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        var published = false
        try {
            output.use(write)
            checkpoint()
            version.requireUnchanged()
            checkpoint()
            resolve(path)
            val stored = Files.readAttributes(temp.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (!stored.isRegularFile || (size != null && stored.size() != size)) {
                throw IOException("Файл получен не целиком — повторите загрузку")
            }
            if (!temp.renameTo(target)) throw IOException("Не удалось подготовить файл")
            published = true
            return target
        } finally {
            // Если папка за время загрузки стала ссылкой, не трогаем одноимённый файл в её цели.
            if (!published && runCatching { resolve(path.substringBeforeLast('/')) }.isSuccess) temp.delete()
        }
    }

    private fun resolve(relative: String): File {
        var path = root
        if (Files.isSymbolicLink(root.toPath())) throw IOException("Ссылка в корне кэша")
        for (name in relative.split('/')) {
            if (!Names.isSafeEntryName(name)) throw IOException("Недопустимый путь в кэше")
            path = File(path, name)
            if (Files.isSymbolicLink(path.toPath())) throw IOException("Ссылка в кэше — очистите кэш и повторите")
        }
        return path
    }
}
