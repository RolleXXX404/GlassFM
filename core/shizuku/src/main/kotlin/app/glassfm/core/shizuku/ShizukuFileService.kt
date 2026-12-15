package app.glassfm.core.shizuku

import android.content.Context
import android.os.ParcelFileDescriptor
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.humanMessage
import app.glassfm.core.model.FileItem
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Работает в отдельном процессе с правами shell (uid 2000), запускается Shizuku.
 * Файловые операции — тем же LocalVfs, что и в приложении: здесь у него просто больше прав.
 */
class ShizukuFileService() : IFileService.Stub() {

    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : this()

    private val vfs = LocalVfs(trashRootFor = { null })

    override fun destroy() {
        exitProcess(0)
    }

    override fun list(path: String): ParcelFileDescriptor {
        val (read, write) = ParcelFileDescriptor.createPipe()
        thread(name = "glassfm-list") {
            ParcelFileDescriptor.AutoCloseOutputStream(write).bufferedWriter().use { w ->
                try {
                    var first = true
                    for (item in vfs.list(path)) {
                        if (!first) w.write(0)
                        w.write(encode(item))
                        first = false
                    }
                } catch (e: IOException) {
                    w.write("!" + e.humanMessage())
                }
            }
        }
        return read
    }

    override fun stat(path: String): String? = vfs.stat(path)?.let(::encode)

    override fun mkdir(path: String) = attempt { vfs.mkdir(path) }
    override fun createFile(path: String) = attempt { vfs.createFile(path) }
    override fun rename(from: String, to: String) = attempt { vfs.rename(from, to) }
    override fun delete(path: String) = attempt { vfs.delete(path) }
    override fun setModified(path: String, ms: Long) = attempt { vfs.setModified(path, ms) }

    override fun open(path: String, mode: Int): ParcelFileDescriptor = try {
        ParcelFileDescriptor.open(File(path), mode)
    } catch (e: Exception) {
        // Через Binder доходят только unchecked-исключения: заворачиваем с понятным текстом.
        throw IllegalStateException(e.humanMessage())
    }

    private inline fun attempt(block: () -> Unit): String? = try {
        block()
        null
    } catch (e: Exception) {
        e.humanMessage()
    }

    companion object {
        fun encode(item: FileItem): String {
            val flags = buildString {
                append(if (item.isDirectory) 'd' else '-')
                if (item.isSymlink) append('l')
            }
            return "$flags/${item.sizeBytes}/${item.modifiedMs}/${item.childCount}/${item.name}"
        }
    }
}
