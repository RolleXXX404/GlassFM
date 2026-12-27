package app.glassfm.core.archive

import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.tukaani.xz.LZMA2Options
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Date
import net.lingala.zip4j.model.enums.CompressionLevel as ZipLevel

/** Запись архива: папки и файлы по относительным путям, данные — из потока. */
interface ArchiveSink : Closeable {
    fun directory(path: String, modifiedMs: Long)
    fun file(path: String, size: Long, modifiedMs: Long, data: InputStream, copy: (InputStream, OutputStream) -> Unit)
}

object ArchiveWriter {
    /**
     * [out] — поток для ZIP и TAR-семейства; 7z пишется только в файл с произвольным доступом ([file]).
     * Пресеты LZMA умеренные: максимальный (9) требует ~700 МБ памяти — на телефоне это падение.
     */
    fun open(format: ArchiveFormat, level: CompressionLevel, password: String?, out: OutputStream?, file: File?): ArchiveSink = when (format) {
        ArchiveFormat.ZIP -> ZipSink(requireNotNull(out), level, password)
        ArchiveFormat.SEVEN_Z -> SevenZSink(requireNotNull(file), level)
        ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ -> TarSink(requireNotNull(out), format, level)
        else -> throw IllegalArgumentException("Формат ${format.label} не записывается")
    }

    /** В очереди до трёх тяжёлых операций. Оставляем минимум четверть кучи для остальных данных. */
    internal fun xzOptions(level: CompressionLevel, heapBytes: Long = Runtime.getRuntime().maxMemory()): LZMA2Options {
        val requested = when (level) {
            CompressionLevel.STORE -> 0
            CompressionLevel.NORMAL -> 3
            CompressionLevel.MAX -> 5
        }
        val limitKiB = heapBytes / 4 / 1024
        for (preset in requested downTo 0) {
            val options = LZMA2Options(preset)
            if (options.encoderMemoryUsage <= limitKiB) return options
        }
        throw IOException("Недостаточно памяти для сжатия LZMA2 — выберите ZIP")
    }
}

private class ZipSink(out: OutputStream, private val level: CompressionLevel, private val password: String?) : ArchiveSink {
    private val zip = ZipOutputStream(BufferedOutputStream(out, 1 shl 16), password?.toCharArray())

    private fun params(path: String, modifiedMs: Long, size: Long) = ZipParameters().apply {
        fileNameInZip = path
        lastModifiedFileTime = modifiedMs.coerceAtLeast(315_532_800_000L) // ZIP не знает дат раньше 1980
        compressionMethod = if (level == CompressionLevel.STORE) CompressionMethod.STORE else CompressionMethod.DEFLATE
        compressionLevel = if (level == CompressionLevel.MAX) ZipLevel.MAXIMUM else ZipLevel.NORMAL
        entrySize = size
        if (password != null && !path.endsWith("/")) {
            isEncryptFiles = true
            encryptionMethod = EncryptionMethod.AES
            aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
        }
    }

    override fun directory(path: String, modifiedMs: Long) {
        zip.putNextEntry(params("$path/", modifiedMs, 0))
        zip.closeEntry()
    }

    override fun file(path: String, size: Long, modifiedMs: Long, data: InputStream, copy: (InputStream, OutputStream) -> Unit) {
        zip.putNextEntry(params(path, modifiedMs, size))
        copy(data, zip)
        zip.closeEntry()
    }

    override fun close() = zip.close()
}

private class SevenZSink(file: File, level: CompressionLevel) : ArchiveSink {
    private val options = if (level == CompressionLevel.STORE) null else ArchiveWriter.xzOptions(level)
    private val sevenZ = SevenZOutputFile(file).apply {
        if (options == null) {
            setContentCompression(SevenZMethod.COPY)
        } else {
            setContentMethods(listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, options)))
        }
    }

    override fun directory(path: String, modifiedMs: Long) {
        val e = SevenZArchiveEntry().apply {
            name = path
            isDirectory = true
            lastModifiedDate = Date(modifiedMs)
        }
        sevenZ.putArchiveEntry(e)
        sevenZ.closeArchiveEntry()
    }

    override fun file(path: String, size: Long, modifiedMs: Long, data: InputStream, copy: (InputStream, OutputStream) -> Unit) {
        val e = SevenZArchiveEntry().apply {
            name = path
            lastModifiedDate = Date(modifiedMs)
        }
        sevenZ.putArchiveEntry(e)
        copy(data, object : OutputStream() {
            override fun write(b: Int) = sevenZ.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = sevenZ.write(b, off, len)
        })
        sevenZ.closeArchiveEntry()
    }

    // close() завершает архив и освобождает канал даже при ошибке finish().
    override fun close() = sevenZ.close()
}

private class TarSink(out: OutputStream, format: ArchiveFormat, level: CompressionLevel) : ArchiveSink {
    private val compressed: OutputStream = BufferedOutputStream(out, 1 shl 16).let { b ->
        when (format) {
            ArchiveFormat.TAR_GZ -> GzipCompressorOutputStream(b)
            ArchiveFormat.TAR_BZ2 -> BZip2CompressorOutputStream(b)
            ArchiveFormat.TAR_XZ -> XZCompressorOutputStream.builder()
                .setOutputStream(b).setLzma2Options(ArchiveWriter.xzOptions(level)).get()
            else -> b
        }
    }
    private val tar = TarArchiveOutputStream(compressed, "UTF-8").apply {
        setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
        setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
    }

    override fun directory(path: String, modifiedMs: Long) {
        tar.putArchiveEntry(TarArchiveEntry("$path/").apply { modTime = Date(modifiedMs) })
        tar.closeArchiveEntry()
    }

    override fun file(path: String, size: Long, modifiedMs: Long, data: InputStream, copy: (InputStream, OutputStream) -> Unit) {
        tar.putArchiveEntry(TarArchiveEntry(path).apply {
            this.size = size
            modTime = Date(modifiedMs)
        })
        copy(data, tar)
        tar.closeArchiveEntry()
    }

    override fun close() = tar.close()
}
