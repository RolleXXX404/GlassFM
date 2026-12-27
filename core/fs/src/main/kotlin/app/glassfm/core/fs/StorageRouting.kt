package app.glassfm.core.fs

import app.glassfm.core.model.Paths

/** Выбор между обычным доступом к файлам и уже разрешённым доступом через Shizuku.
 * Проверяем только границы имён, сам путь операции не переписываем. */
class StorageRouting(
    private val dataRoot: String,
    private val appFolder: String,
    private val home: String,
) {
    fun needsPrivileges(path: String): Boolean {
        if (!path.startsWith('/') || Paths.isRemote(path)) return false
        val local = Paths.expandHomeAlias(path.trimEnd('/'), home)
        if (Paths.isSameOrInside(local, dataRoot) || Paths.isSameOrInside(local, appFolder)) return false
        val root = if (Paths.isSameOrInside(local, home)) home.length else Volumes.rootEnd(local)
        if (root < 0) return !local.startsWith("/storage/")
        // На FUSE регистр может отличаться. Важны полные сегменты сразу под корнем тома.
        return local.hasFolder(root, "/Android/data") || local.hasFolder(root, "/Android/obb")
    }

    private fun String.hasFolder(start: Int, folder: String): Boolean {
        val end = start + folder.length
        return (length == end || length > end && this[end] == '/') &&
            regionMatches(start, folder, 0, folder.length, ignoreCase = true)
    }
}
