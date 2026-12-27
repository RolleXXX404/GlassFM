package app.glassfm

import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OperationJournal
import app.glassfm.core.fs.StorageRouting
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.model.Paths
import app.glassfm.core.network.NetworkFileSystems
import app.glassfm.core.shizuku.PrivilegedVfs
import app.glassfm.core.shizuku.ShizukuInteractor
import java.io.File

/**
 * Какая файловая система обслуживает путь. Сетевые адреса — подключениям к серверам;
 * Android/data, Android/obb и всё вне общего
 * хранилища (корень устройства) — через Shizuku, если он работает; иначе — обычный java.io
 * (корень тогда виден частично, Android/data — нет, и экран предложит включить Shizuku).
 */
class RoutingResolver(
    private val local: LocalVfs,
    private val privileged: PrivilegedVfs,
    private val shizuku: ShizukuInteractor,
    private val network: NetworkFileSystems,
    dataRoot: String,
    appFolder: String,
    home: String,
    journalDirectory: File,
) : VfsResolver {
    private val routing = StorageRouting(dataRoot, appFolder, home)
    override val journal = OperationJournal(journalDirectory, this)

    override fun vfsFor(path: String): Vfs = when {
        Paths.isRemote(path) -> network.vfsFor(path)
        needsPrivileges(path) && shizuku.isReady -> privileged
        else -> local
    }

    fun needsPrivileges(path: String): Boolean = routing.needsPrivileges(path)
}
