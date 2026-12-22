package app.glassfm.core.archive

import app.glassfm.core.fs.addByteCount
import java.io.IOException
import java.io.OutputStream
import java.util.zip.CRC32

/** Общая проверка и для распаковки, и для просмотра. Работает также с обратными вызовами RAR. */
internal fun EntryData.copyChecked(entry: ArchiveEntry, out: OutputStream, progress: (Int) -> Unit): Long {
    val crc = entry.crc32?.let { CRC32() }
    var written = 0L
    fun mismatch(): Nothing = throw IOException("«${entry.name}»: размер не совпал с записью в архиве — проверьте архив")
    val checked = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (off < 0 || len < 0 || off > b.size - len) mismatch()
            val next = addByteCount(written, len.toLong())
            if (entry.sizeKnown && next > entry.size) mismatch()
            out.write(b, off, len)
            crc?.update(b, off, len)
            written = next
        }
    }
    copyTo(checked, progress)
    if (entry.sizeKnown && written != entry.size) mismatch()
    if (crc != null && crc.value != entry.crc32) {
        throw IOException("«${entry.name}»: контрольная сумма не совпала — проверьте архив")
    }
    return written
}
