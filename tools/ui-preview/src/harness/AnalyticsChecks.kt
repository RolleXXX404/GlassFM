package harness

import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.StorageAnalyzer
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SizedEntry
import app.glassfm.core.model.StorageAnalysis
import app.glassfm.feature.analytics.AnalyticsState
import app.glassfm.feature.analytics.AnalyticsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/** Имитируем задержку накопителя, который не останавливает начатое чтение при отмене. */
internal fun checkAnalyticsState() = runBlocking {
    withContext(Dispatchers.Main) {
        val requests = mutableListOf<Continuation<StorageAnalysis>>()
        val source = object : StorageAnalyzer {
            override suspend fun analyze(root: String, topFiles: Int) =
                suspendCoroutine<StorageAnalysis> { requests += it }

            override suspend fun search(root: String, query: SearchQuery, limit: Int): List<FileItem> = emptyList()
        }
        fun report(path: String, count: Long) = StorageAnalysis(path, count, 0, emptyMap(), engine = "test")
        val vm = AnalyticsViewModel(source, { emptyList() }, "/vol")
        try {
            yield()
            vm.open("/vol/books")
            yield()
            requests[1].resume(report("/vol/books", 2))
            yield()
            requests[0].resume(report("/vol", 1))
            yield()
            check(vm.state.value.analysis == report("/vol/books", 2)) { "Поздний ответ с другого пути" }
            vm.open("/vol/books")
            yield()
            check(requests.size == 2 && vm.state.value.trail == listOf("/vol"))
            vm.refresh()
            yield()
            vm.refresh()
            yield()
            requests[3].resume(report("/vol/books", 3))
            yield()
            requests[2].resumeWithException(IOException("Старое чтение"))
            yield()
            check(vm.state.value.error == null && vm.state.value.analysis == report("/vol/books", 3))
            check(vm.back())
            yield()
            vm.selectVolume("/card")
            yield()
            requests[4].resume(report("/vol", 99))
            yield()
            check(vm.state.value.loading && vm.state.value.analysis == null && !vm.back())
            requests[5].resume(report("/card", 7))
            yield()
            check(vm.state.value.analysis == report("/card", 7) && !vm.state.value.isVolumeRoot)
            println("OK • смена папки и тома, запоздалый результат и ошибка отменённого анализа")
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}

internal fun manyFolders(): AnalyticsState {
    val folders = (1..125).map { n ->
        SizedEntry("$HOME/Папка $n", "Папка $n", true, (126L - n) * 1024 * 1024, 126L - n, 0)
    }
    val report = StorageAnalysis(
        HOME, folders.sumOf { it.files }, folders.size.toLong(),
        mapOf(FileCategory.IMAGES to folders.sumOf { it.bytes }), folders, engine = "Rust",
    )
    return AnalyticsState(HOME, analysis = report, loading = false)
}
