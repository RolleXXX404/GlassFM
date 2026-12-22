package app.glassfm

import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.shizuku.PrivilegedVfs
import app.glassfm.core.model.Paths
import app.glassfm.core.network.NetworkFileSystems
import app.glassfm.core.shizuku.ShizukuInteractor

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
    private val cacheRoot: String,
    private val appFolder: String,
) : VfsResolver {
    override fun vfsFor(path: String): Vfs = when {
        Paths.isRemote(path) -> network.vfsFor(path)
        needsPrivileges(path) && shizuku.isReady -> privileged
        else -> local
    }

    fun needsPrivileges(path: String): Boolean =
        !Paths.isRemote(path) && !Paths.isSameOrInside(path, appFolder) &&
            (RESTRICTED.containsMatchIn(path) || !(path.startsWith("/storage/") || path.startsWith("/sdcard") || path.startsWith(cacheRoot)))

    private companion object {
        /** Целые сегменты пути: «Android/data-backup» в «Документах» — обычная папка. Регистр не важен — FUSE его не различает. */
        val RESTRICTED = Regex("/Android/(data|obb)(/|$)", RegexOption.IGNORE_CASE)
    }
}
