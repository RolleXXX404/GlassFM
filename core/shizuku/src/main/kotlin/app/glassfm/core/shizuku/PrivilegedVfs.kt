package app.glassfm.core.shizuku

import android.os.ParcelFileDescriptor
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.Volumes
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Файлы через сервис Shizuku с правами shell: Android/data, Android/obb и корень устройства.
 * Данные файлов идут через дескрипторы напрямую, поэтому копирование такое же быстрое
 * и с тем же прогрессом, что и для обычных файлов.
 */
class PrivilegedVfs(private val shizuku: ShizukuInteractor) : Vfs {

    private fun service(): IFileService = shizuku.serviceBlocking()

    private fun check(error: String?) {
        if (error != null) throw IOException(error)
    }

    private fun <T> call(block: (IFileService) -> T): T = try {
        block(service())
    } catch (e: IOException) {
        throw e
    } catch (e: Exception) {
        throw IOException(e.message ?: "Shizuku: ошибка вызова", e)
    }

    override fun stat(path: String): FileItem? = call { it.stat(path) }?.let { decode(Paths.parent(path) ?: "/", it) }

    override fun list(path: String): List<FileItem> {
        val pipe = call { it.list(path) }
        val text = ParcelFileDescriptor.AutoCloseInputStream(pipe).bufferedReader().use { it.readText() }
        if (text.startsWith('!')) throw IOException(text.substring(1))
        if (text.isEmpty()) return emptyList()
        return text.split('\u0000').mapNotNull { decode(path, it) }
    }

    override fun mkdir(path: String) = check(call { it.mkdir(path) })
    override fun createFile(path: String) = check(call { it.createFile(path) })
    override fun rename(from: String, to: String) = check(call { it.rename(from, to) })
    override fun delete(path: String) = check(call { it.delete(path) })
    override fun setModified(path: String, ms: Long) {
        call { it.setModified(path, ms) }
    }

    override fun openRead(path: String): InputStream =
        ParcelFileDescriptor.AutoCloseInputStream(call { it.open(path, ParcelFileDescriptor.MODE_READ_ONLY) })

    override fun openWrite(path: String, size: Long): OutputStream = ParcelFileDescriptor.AutoCloseOutputStream(
        call { it.open(path, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE) }
    )

    override fun canRename(from: String, to: String): Boolean = Volumes.rootOf(from) == Volumes.rootOf(to)

    override fun trashRoot(path: String): String? = Volumes.rootOf(path)

    private fun decode(dir: String, record: String): FileItem? {
        val f = record.split('/', limit = 5)
        if (f.size < 5) return null
        return FileItem(
            path = Paths.join(dir, f[4]),
            name = f[4],
            isDirectory = f[0].startsWith('d'),
            sizeBytes = f[1].toLongOrNull() ?: 0,
            modifiedMs = f[2].toLongOrNull() ?: 0,
            isSymlink = 'l' in f[0],
            childCount = f[3].toIntOrNull() ?: -1,
        )
    }
}
