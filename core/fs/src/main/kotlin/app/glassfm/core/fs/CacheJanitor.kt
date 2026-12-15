package app.glassfm.core.fs

import java.io.File

/**
 * Уборка временных копий: файлы, открытые из сети и архивов, копии архивов. Без неё кэш
 * растёт, пока Android сам не начнёт чистить его при нехватке места. Запускается при старте:
 * сначала уходит всё старше [maxAgeMs] и брошенные недописанные «.part», потом — если кэш
 * всё ещё больше [maxBytes] — самое давнее. Свежее [graceMs] не трогается: его может
 * прямо сейчас читать другое приложение.
 */
object CacheJanitor {
    data class Result(val deletedFiles: Int, val freedBytes: Long, val keptBytes: Long)

    private const val HOUR = 60L * 60 * 1000

    fun sweep(
        roots: List<File>,
        now: Long = System.currentTimeMillis(),
        maxAgeMs: Long = 72 * HOUR,
        maxBytes: Long = 512L shl 20,
        graceMs: Long = HOUR / 6,
    ): Result {
        var deleted = 0
        var freed = 0L
        val kept = ArrayList<Triple<File, Long, Long>>()
        for (root in roots) {
            // walkTopDown не заходит по символическим ссылкам в каталоги вне кэша.
            for (f in root.walkTopDown().onEnter { it == root || !isLink(it) }) {
                if (!f.isFile) continue
                val age = now - f.lastModified()
                val size = f.length()
                val stale = age > maxAgeMs || (f.name.endsWith(".part") && age > graceMs)
                if (stale && f.delete()) {
                    deleted++
                    freed += size
                } else {
                    kept += Triple(f, f.lastModified(), size)
                }
            }
        }
        var total = kept.sumOf { it.third }
        for ((f, modified, size) in kept.sortedBy { it.second }) {
            if (total <= maxBytes) break
            if (now - modified < graceMs) continue
            if (f.delete()) {
                deleted++
                freed += size
                total -= size
            }
        }
        // Пустые папки после удаления (delete() непустую не удалит).
        for (root in roots) root.walkBottomUp().onEnter { it == root || !isLink(it) }.filter { it != root && it.isDirectory }.forEach { it.delete() }
        return Result(deleted, freed, total)
    }

    private fun isLink(f: File): Boolean = java.nio.file.Files.isSymbolicLink(f.toPath())
}
