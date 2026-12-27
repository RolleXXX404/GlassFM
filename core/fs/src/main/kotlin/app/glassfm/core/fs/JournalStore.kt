package app.glassfm.core.fs

import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream

/** Запись целиком заменяется до изменения пользовательских файлов. Отдельный файл
 * на транзакцию позволяет прочитать остальные записи даже при порче одной из них. */
internal data class JournalEntry(val id: String, val createdMs: Long, val change: JournalChange, val checksum: Long? = null)

internal sealed interface JournalChange {
    data class Backup(
        val original: String,
        val hidden: String,
        val before: JournalStamp?,
        val replacement: JournalStamp?,
        val restoredAs: String? = null,
    ) : JournalChange

    data class Renames(val steps: List<RenameStep>) : JournalChange

    data class Work(
        val kind: OpKind,
        val order: Long,
        val waiting: Boolean,
        val count: Int,
        val first: String?,
        val destination: String?,
        val destinationKey: String? = null,
        val sources: List<JournalSource> = emptyList(),
    ) : JournalChange
}

/** [original] содержит каталог только для локального пути. Остальные имена — одно звено. */
internal data class RenameStep(val original: String, val hidden: String, val target: String, val before: JournalStamp?)

internal class JournalStore(private val directory: File) {
    private val fileName = Regex("""([0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})\.op""")

    fun ids(cleanTemps: Boolean = false): List<String> {
        if (Files.notExists(directory.toPath(), LinkOption.NOFOLLOW_LINKS)) return emptyList()
        val files = directory.list() ?: throw IOException("Не удалось прочитать журнал операций")
        return files.mapNotNull { name ->
            if (cleanTemps && name.endsWith(".tmp") && fileName.matches(name.removeSuffix(".tmp"))) {
                // Незавершённая публикация в закрытом каталоге. Предыдущий .op остаётся.
                val orphan = File(directory, name).toPath()
                if (Files.isRegularFile(orphan, LinkOption.NOFOLLOW_LINKS)) runCatching { Files.deleteIfExists(orphan) }
            }
            fileName.matchEntire(name)?.groupValues?.get(1)
        }
    }

    private fun file(id: String): File {
        require(fileName.matches("$id.op"))
        return File(directory, "$id.op")
    }

    fun remove(id: String) {
        Files.deleteIfExists(file(id).toPath())
    }

    /** Возвращаем контрольную сумму опубликованной записи для сверки при старте из очереди. */
    fun save(entry: JournalEntry): Long {
        Files.createDirectories(directory.toPath())
        val target = file(entry.id)
        val temp = File(directory, "${target.name}.tmp")
        try {
            val saved = FileOutputStream(temp).use { stream ->
                val checksum = CRC32()
                val out = DataOutputStream(CheckedOutputStream(stream.buffered(), checksum))
                out.writeInt(MAGIC)
                out.writeUTF(entry.id)
                out.writeLong(entry.createdMs)
                with(out) {
                    when (val change = entry.change) {
                        is JournalChange.Backup -> {
                            writeByte(BACKUP)
                            writeUTF(change.original)
                            writeUTF(change.hidden)
                            stamp(change.before)
                            stamp(change.replacement)
                            writeUTF(change.restoredAs.orEmpty())
                        }
                        is JournalChange.Renames -> {
                            writeByte(RENAMES)
                            writeInt(change.steps.size)
                            for (step in change.steps) {
                                writeUTF(step.original)
                                writeUTF(step.hidden)
                                writeUTF(step.target)
                                stamp(step.before)
                                if (size() > MAX_BYTES) tooLarge()
                            }
                        }
                        is JournalChange.Work -> {
                            writeByte(WORK)
                            writeUTF(change.kind.name)
                            writeLong(change.order)
                            writeBoolean(change.waiting)
                            writeInt(change.count)
                            writeUTF(change.first.orEmpty())
                            writeUTF(change.destination.orEmpty())
                            writeUTF(change.destinationKey.orEmpty())
                            writeInt(change.sources.size)
                            for (source in change.sources) {
                                writeUTF(source.path)
                                stamp(source.stamp)
                                if (size() > MAX_BYTES) tooLarge()
                            }
                        }
                    }
                }
                val value = checksum.value
                out.writeLong(value)
                if (out.size() > MAX_BYTES) tooLarge()
                out.flush()
                stream.fd.sync()
                value
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return saved
        } finally {
            runCatching { Files.deleteIfExists(temp.toPath()) }
        }
    }

    fun read(id: String, expected: Long? = null): JournalEntry {
        val bytes = Files.newInputStream(file(id).toPath(), LinkOption.NOFOLLOW_LINKS).use { it.readAtMost(MAX_BYTES + 1) }
        require(bytes.size in 9..MAX_BYTES)
        val end = bytes.size - Long.SIZE_BYTES
        val checksum = CRC32().apply { update(bytes, 0, end) }
        require(expected == null || checksum.value == expected)
        require(checksum.value == DataInputStream(ByteArrayInputStream(bytes, end, Long.SIZE_BYTES)).readLong())
        val data = DataInputStream(ByteArrayInputStream(bytes, 0, end))
        require(data.readInt() == MAGIC && data.readUTF() == id)
        val time = data.readLong()
        val change = with(data) {
            when (readUnsignedByte()) {
                BACKUP -> {
                    val original = original()
                    val hidden = name()
                    val suffix = hidden.substringAfterLast(".glassfm-old-", "")
                    require(suffix.toLongOrNull() != null)
                    require(hidden == ".glassfm-old-$suffix" || hidden == ".${Paths.name(original)}.glassfm-old-$suffix")
                    JournalChange.Backup(original, hidden, stamp(), stamp(), readUTF().ifEmpty { null }?.also { require(Names.isSafeEntryName(it)) })
                }
                RENAMES -> {
                    val count = readInt()
                    require(count in 1..(available() / 20))
                    JournalChange.Renames(List(count) {
                        val original = original()
                        val hidden = name()
                        require(RENAME_NAME.matches(hidden))
                        RenameStep(original, hidden, name(), stamp())
                    })
                }
                WORK -> {
                    val kind = OpKind.valueOf(readUTF())
                    val order = readLong()
                    val waiting = readBoolean()
                    val count = readInt()
                    val first = localPath()
                    val folder = localPath()
                    val key = readUTF().ifEmpty { null }
                    val size = readInt()
                    require(order > 0 && count >= 0 && size in 0..OperationPlan.MAX_SOURCES)
                    if (size > 0) {
                        require((kind == OpKind.COPY || kind == OpKind.MOVE) && size == count && folder != null && key != null)
                    }
                    val sources = List(size) { JournalSource(requireNotNull(localPath()), requireNotNull(stamp())) }
                    require(sources.isEmpty() || first == sources.first().path)
                    JournalChange.Work(kind, order, waiting, count, first, folder, key, sources)
                }
                else -> throw IOException("Неизвестный тип записи")
            }
        }
        require(data.available() == 0)
        return JournalEntry(id, time, change, checksum.value)
    }

    private fun DataInputStream.name() = readUTF().also { require(Names.isSafeEntryName(it)) }

    private fun DataInputStream.localPath() = readUTF().ifEmpty { null }?.also { require(validJournalPath(it)) }

    private fun DataInputStream.original() = readUTF().also {
        require(Names.isSafeEntryName(it) || (validJournalPath(it) && it != "/"))
    }

    private fun DataOutputStream.stamp(value: JournalStamp?) {
        writeBoolean(value != null)
        if (value == null) return
        writeUTF(value.parentKey)
        writeUTF(value.key)
        writeBoolean(value.directory)
        writeLong(value.size)
        writeLong(value.modifiedMs)
    }

    private fun DataInputStream.stamp(): JournalStamp? =
        if (readBoolean()) JournalStamp(readUTF(), readUTF(), readBoolean(), readLong(), readLong()) else null

    private fun tooLarge(): Nothing = throw IOException("Слишком много объектов для журнала — разделите выборку")

    private companion object {
        const val MAGIC = 0x47464D01 // GFM, версия 1
        const val MAX_BYTES = 8 * 1024 * 1024
        const val BACKUP = 1
        const val RENAMES = 2
        const val WORK = 3
        val RENAME_NAME = Regex("""\.glassfm-rename--?\d+(?:-\d+)?""")
    }
}
