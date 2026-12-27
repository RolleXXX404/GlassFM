package app.glassfm.core.archive

import net.lingala.zip4j.exception.ZipException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.UnicodePathExtraField
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Данные одной записи: копируются в [out] кусками, [progress] получает размер каждого.
 * Не InputStream, потому что RAR отдаёт данные сам (callback UnRAR), а не по запросу.
 * Исключение из [progress] (отмена) прерывает копирование.
 */
fun interface EntryData {
    fun copyTo(out: OutputStream, progress: (Int) -> Unit)
}

/**
 * Открытый архив: список записей и последовательный проход с данными.
 * Проход идёт в физическом порядке — для «сплошных» 7z, RAR и tar.gz это единственный быстрый путь.
 */
interface ArchiveSession : Closeable {
    val entries: List<ArchiveEntry>

    /** Для каждой записи, где [wanted] = true, вызывается [use] с её данными (у папок — пустыми). */
    fun forEach(wanted: (ArchiveEntry) -> Boolean, use: (ArchiveEntry, EntryData) -> Unit)
}

object ArchiveReader {
    fun open(file: File, format: ArchiveFormat, password: String?, rar: RarBackend? = null): ArchiveSession = when (format) {
        ArchiveFormat.ZIP -> openZip(file, password)
        ArchiveFormat.SEVEN_Z -> SevenZSession(file, password)
        ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ -> TarSession(file, format)
        ArchiveFormat.RAR -> RarSession(file, password, rar ?: throw IOException("RAR недоступен: не загрузилось ядро приложения"))
        ArchiveFormat.GZ, ArchiveFormat.BZ2, ArchiveFormat.XZ -> SingleSession(file, format)
    }

    /** При ошибке в заголовке поток ещё не передан вызывающему коду и его use не сработает. */
    internal fun decompress(input: InputStream, format: ArchiveFormat): InputStream = try {
        when (format) {
            ArchiveFormat.TAR_GZ, ArchiveFormat.GZ -> GzipCompressorInputStream.builder()
                .setInputStream(input).setDecompressConcatenated(true).get()
            ArchiveFormat.TAR_BZ2, ArchiveFormat.BZ2 -> BZip2CompressorInputStream(input, true)
            ArchiveFormat.TAR_XZ, ArchiveFormat.XZ -> XZCompressorInputStream.builder()
                .setInputStream(input).setDecompressConcatenated(true).get()
            else -> input
        }
    } catch (failure: Throwable) {
        try {
            input.close()
        } catch (closing: Throwable) {
            if (closing !== failure) failure.addSuppressed(closing)
        }
        throw failure
    }

    private fun openZip(file: File, password: String?): ArchiveSession {
        val zip = ZipFile.builder().setFile(file).setCharset(Charsets.UTF_8).setUseUnicodeExtraFields(true).get()
        val raw = try {
            zip.entries.toList()
        } catch (e: Throwable) {
            zip.close()
            throw e
        }
        val encrypted = raw.any { it.generalPurposeBit.usesEncryption() }
        if (!encrypted) return try {
            ZipSession(zip, raw)
        } catch (e: Throwable) {
            zip.close()
            throw e
        }
        zip.close()
        if (password == null) throw PasswordRequiredException(wrong = false)
        // Шифрованный ZIP читает zip4j; имена — наши, по тем же записям центрального каталога.
        return Zip4jSession(file, password, raw.map { decodeName(it) }, raw)
    }

    /** Имя записи ZIP: UTF-8 по флагу или по валидности байтов, иначе CP866. */
    internal fun decodeName(e: ZipArchiveEntry): String {
        val raw = e.rawName ?: return e.name
        return when {
            e.generalPurposeBit.usesUTF8ForNames() -> e.name
            e.getExtraField(UnicodePathExtraField.UPATH_ID) != null -> e.name
            EntryNames.isValidUtf8(raw) -> String(raw, Charsets.UTF_8)
            else -> EntryNames.cp866(raw)
        }
    }
}

/** Достраивает отсутствующие записи папок: многие архиваторы их не пишут. */
internal fun withParents(entries: List<ArchiveEntry>): List<ArchiveEntry> {
    val known = entries.mapTo(HashSet()) { it.path }
    val extra = LinkedHashMap<String, ArchiveEntry>()
    for (e in entries) {
        var p = e.path.substringBeforeLast('/', "")
        while (p.isNotEmpty() && p !in known && p !in extra) {
            extra[p] = ArchiveEntry(p, isDirectory = true, size = 0, modifiedMs = e.modifiedMs)
            p = p.substringBeforeLast('/', "")
        }
    }
    return if (extra.isEmpty()) entries else entries + extra.values
}

/** Пустые данные — у папок. */
internal val NoData = EntryData { _, _ -> }

/** Один последовательный проход владеет буфером. Пропущенные записи не выделяют память под данные. */
private class EntryStream {
    private val buffer by lazy(LazyThreadSafetyMode.NONE) { ByteArray(64 * 1024) }

    fun data(input: InputStream) = EntryData { out, progress ->
        val block = buffer
        while (true) {
            val n = input.read(block)
            if (n < 0) break
            if (n == 0) throw IOException("Чтение архива остановилось — проверьте файл")
            out.write(block, 0, n)
            progress(n)
        }
    }
}

/**
 * У потоковых архивов обращение к entries после чтения данных может заново
 * распаковать весь TAR или открыть RAR. Собираем недостающие родительские
 * папки в том же проходе. Явная запись может встретиться позже дочерней.
 */
private class MissingParents {
    private val known = HashSet<String>()
    private val pending = LinkedHashMap<String, Long>()

    fun record(entry: ArchiveEntry) {
        known += entry.path
        pending.remove(entry.path)
        val parent = entry.path.substringBeforeLast('/', "")
        if (parent.isNotEmpty() && parent !in known) pending.putIfAbsent(parent, entry.modifiedMs)
    }

    fun emit(wanted: (ArchiveEntry) -> Boolean, use: (ArchiveEntry, EntryData) -> Unit) {
        for ((parent, modified) in pending) {
            var path = parent
            while (path.isNotEmpty() && known.add(path)) {
                val entry = ArchiveEntry(path, isDirectory = true, size = 0, modifiedMs = modified)
                if (wanted(entry)) use(entry, NoData)
                path = path.substringBeforeLast('/', "")
            }
        }
    }
}

/** В ZIP физический каталог уже в памяти. withParents добавляет недостающие папки в конец. */
private fun ArchiveSession.zipParents(count: Int, wanted: (ArchiveEntry) -> Boolean, use: (ArchiveEntry, EntryData) -> Unit) {
    for (i in count until entries.size) {
        val entry = entries[i]
        if (wanted(entry)) use(entry, NoData)
    }
}

private class ZipSession(private val zip: ZipFile, raw: List<ZipArchiveEntry>) : ArchiveSession {
    private val mapped: List<Pair<ZipArchiveEntry, ArchiveEntry>> = raw.mapNotNull { e ->
        val path = EntryNames.normalize(ArchiveReader.decodeName(e)) ?: return@mapNotNull null
        e to ArchiveEntry(
            path, e.isDirectory, e.size.coerceAtLeast(0), e.time.coerceAtLeast(0),
            sizeKnown = e.size >= 0, crc32 = e.crc.takeIf { it >= 0 },
        )
    }
    override val entries: List<ArchiveEntry> = withParents(mapped.map { it.second })

    override fun forEach(wanted: (ArchiveEntry) -> Boolean, use: (ArchiveEntry, EntryData) -> Unit) {
        val stream = EntryStream()
        for ((raw, entry) in mapped) {
            if (!wanted(entry)) continue
            if (entry.isDirectory) {
                use(entry, NoData)
                continue
            }
            if (!zip.canReadEntryData(raw)) throw IOException("Метод сжатия «${entry.name}» не поддерживается")
            zip.getInputStream(raw).use { use(entry, stream.data(it)) }
        }
        zipParents(mapped.size, wanted, use)
    }

    override fun close() = zip.close()
}

private class Zip4jSession(
    file: File,
    password: String,
    names: List<String>,
    raw: List<ZipArchiveEntry>,
) : ArchiveSession {
    private val zip = net.lingala.zip4j.ZipFile(file, password.toCharArray())
    private val headers = zip.fileHeaders

    // Наши имена (CP866 и пр.) берутся по номеру записи в каталоге — только если обе библиотеки
    // увидели одинаковый каталог; иначе — имена zip4j, чтобы не перепутать файлы местами.
    private val aligned = headers.size == raw.size
    private val mapped = headers.indices.mapNotNull { i ->
        val h = headers[i]
        val name = if (aligned) names[i] else h.fileName
        val path = EntryNames.normalize(name) ?: return@mapNotNull null
        h to ArchiveEntry(
            path, h.isDirectory, h.uncompressedSize.coerceAtLeast(0),
            if (aligned) raw[i].time.coerceAtLeast(0) else 0L, h.isEncrypted, sizeKnown = h.uncompressedSize >= 0,
        )
    }
    override val entries: List<ArchiveEntry> = withParents(mapped.map { it.second })

    override fun forEach(wanted: (ArchiveEntry) -> Boolean, use: (ArchiveEntry, EntryData) -> Unit) {
        val stream = EntryStream()
        for ((header, entry) in mapped) {
            if (!wanted(entry)) continue
            if (entry.isDirectory) {
                use(entry, NoData)
                continue
            }
            try {
                zip.getInputStream(header).use { use(entry, stream.data(it)) }
            } catch (e: ZipException) {
                if (e.type == ZipException.Type.WRONG_PASSWORD) throw PasswordRequiredException(wrong = true)
                throw IOException(e.message ?: "Ошибка чтения ZIP", e)
            }
        }
        zipParents(mapped.size, wanted, use)
    }

    override fun close() = zip.close()
}

private class SevenZSession(private val file: File, private val password: String?) : ArchiveSession {
    private fun openFile(): SevenZFile = try {
        SevenZFile.builder().setFile(file).apply { if (password != null) setPassword(password.toCharArray()) }.get()
    } catch (e: org.apache.commons.compress.PasswordRequiredException) {
        throw PasswordRequiredException(wrong = false)
    } catch (e: IOException) {
        if (password != null) throw PasswordRequiredException(wrong = true)
        throw e
    }

    private val sevenZ = openFile()

    private fun convert(e: org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry, path: String) =
        ArchiveEntry(
            path, e.isDirectory, e.size.coerceAtLeast(0),
            if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0L, sizeKnown = e.size >= 0,
        )

    // Потоковая распаковка обходит записи сама. Отдельная копия оглавления нужна только для списка.
    override val entries: List<ArchiveEntry> by lazy {
        withParents(sevenZ.entries.mapNotNull { e ->
            if (e.isAntiItem) return@mapNotNull null
            val path = EntryNames.normalize(e.name ?: return@mapNotNull null) ?: return@mapNotNull null
            convert(e, path)
        })
    }

    override fun forEach(wanted: (ArchiveEntry) -> Boolean, use: (ArchiveEntry, EntryData) -> Unit) {
        val stream = EntryStream()
        val parents = MissingParents()
        while (true) {
            val e = sevenZ.nextEntry ?: break
            if (e.isAntiItem) continue
            val path = EntryNames.normalize(e.name ?: continue) ?: continue
            val entry = convert(e, path)
            parents.record(entry)
            if (!wanted(entry)) continue
            if (entry.isDirectory || !e.hasStream()) {
                use(entry, NoData)
                continue
            }
            try {
                use(entry, stream.data(ReadGuard(sevenZ.getInputStream(e))))
            } catch (x: org.apache.commons.compress.PasswordRequiredException) {
                throw PasswordRequiredException(wrong = false)
            } catch (x: ArchiveReadException) {
                // Ошибка именно чтения архива (не записи на диск): при пароле это почти всегда неверный пароль.
                if (password != null) throw PasswordRequiredException(wrong = true)
                throw x.cause as? IOException ?: x
            }
        }
        parents.emit(wanted, use)
    }

    override fun close() = sevenZ.close()
}

private class TarSession(private val file: File, private val format: ArchiveFormat) : ArchiveSession {
    private fun stream() = TarArchiveInputStream(ArchiveReader.decompress(BufferedInputStream(FileInputStream(file), 1 shl 16), format), "UTF-8")

    private fun convert(e: TarArchiveEntry): ArchiveEntry? {
        if (e.isSymbolicLink || e.isLink) return null
        val path = EntryNames.normalize(e.name) ?: return null
        return ArchiveEntry(path, e.isDirectory, e.size.coerceAtLeast(0), e.modTime?.time ?: 0L, sizeKnown = e.size >= 0)
    }

    override val entries: List<ArchiveEntry> by lazy {
        val out = ArrayList<ArchiveEntry>()
        stream().use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                convert(e)?.let(out::add)
            }
        }
        withParents(out)
    }

    override fun forEach(wanted: (ArchiveEntry) -> Boolean, use: (ArchiveEntry, EntryData) -> Unit) {
        val blocks = EntryStream()
        val parents = MissingParents()
        stream().use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                val entry = convert(e) ?: continue
                parents.record(entry)
                if (wanted(entry)) use(entry, if (entry.isDirectory) NoData else blocks.data(tar))
            }
        }
        parents.emit(wanted, use)
    }

    override fun close() = Unit
}

/** .gz/.bz2/.xz без tar: одна запись с именем без расширения. */
private class SingleSession(private val file: File, private val format: ArchiveFormat) : ArchiveSession {
    private val name = file.name.let { n -> format.suffixes.firstOrNull { n.lowercase().endsWith(it) }?.let { n.dropLast(it.length) } ?: n }
        .ifEmpty { "data" }
    override val entries = listOf(ArchiveEntry(name, isDirectory = false, size = 0, modifiedMs = file.lastModified(), sizeKnown = false))

    override fun forEach(wanted: (ArchiveEntry) -> Boolean, use: (ArchiveEntry, EntryData) -> Unit) {
        val entry = entries.single()
        if (!wanted(entry)) return
        ArchiveReader.decompress(BufferedInputStream(FileInputStream(file), 1 shl 16), format).use { use(entry, EntryStream().data(it)) }
    }

    override fun close() = Unit
}

/**
 * RAR через нативный UnRAR. После каждого заголовка запись нужно либо распаковать, либо
 * пропустить: если получатель не взял данные (конфликт → «пропустить»), пропускаем сами.
 */
private class RarSession(private val file: File, private val password: String?, private val backend: RarBackend) : ArchiveSession {
    private fun convert(h: RarHeader): ArchiveEntry? {
        if (h.redirect) return null
        val path = EntryNames.normalize(h.name) ?: return null
        return ArchiveEntry(path, h.isDirectory, h.size.coerceAtLeast(0), h.modifiedMs.coerceAtLeast(0), h.encrypted, sizeKnown = h.size >= 0)
    }

    override val entries: List<ArchiveEntry> by lazy {
        val out = ArrayList<ArchiveEntry>()
        backend.open(file, password).use { r ->
            while (true) {
                val h = r.next() ?: break
                convert(h)?.let(out::add)
                r.skip()
            }
        }
        withParents(out)
    }

    override fun forEach(wanted: (ArchiveEntry) -> Boolean, use: (ArchiveEntry, EntryData) -> Unit) {
        val parents = MissingParents()
        backend.open(file, password).use { r ->
            while (true) {
                val h = r.next() ?: break
                val entry = convert(h)
                if (entry != null) parents.record(entry)
                if (entry == null || !wanted(entry)) {
                    r.skip()
                    continue
                }
                if (entry.isDirectory) {
                    use(entry, NoData)
                    r.skip()
                    continue
                }
                var taken = false
                use(entry, EntryData { out, progress ->
                    taken = true
                    r.stream { buffer, length ->
                        out.write(buffer, 0, length)
                        progress(length)
                    }
                })
                if (!taken) r.skip()
            }
        }
        parents.emit(wanted, use)
    }

    override fun close() = Unit
}

/** Ошибка чтения данных архива — в отличие от ошибки записи распакованного файла. */
private class ArchiveReadException(cause: IOException) : IOException(cause.message, cause)

private class ReadGuard(private val inner: InputStream) : InputStream() {
    override fun read(): Int = try { inner.read() } catch (e: IOException) { throw ArchiveReadException(e) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = try { inner.read(b, off, len) } catch (e: IOException) { throw ArchiveReadException(e) }
    override fun close() = inner.close()
}
