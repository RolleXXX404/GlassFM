package app.glassfm.core.fs

import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.ReviewKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Изменения в папке (inotify на устройстве). Пустой поток — следить не умеем. */
fun interface DirectoryWatcher {
    fun changes(path: String): Flow<Unit>

    companion object {
        val None = DirectoryWatcher { emptyFlow() }
    }
}

/** Индекс медиатеки: недавние файлы и подборки по типу без обхода всего хранилища. */
interface MediaLibrary {
    suspend fun recent(limit: Int = 300): List<FileItem>
    suspend fun category(category: FileCategory, limit: Int = 3000): List<FileItem>
    suspend fun review(kind: ReviewKind, limit: Int = 3000): List<FileItem>
}

/** Сведения о содержимом файла для «Свойств»: размеры снимка, длительность, версия приложения… */
fun interface MediaDetails {
    suspend fun details(item: FileItem): List<Pair<String, String>>

    companion object {
        val None = MediaDetails { emptyList() }
    }
}
