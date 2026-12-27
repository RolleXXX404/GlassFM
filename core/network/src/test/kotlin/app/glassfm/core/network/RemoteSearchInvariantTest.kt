package app.glassfm.core.network

import app.glassfm.core.model.DateFilter
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SizeFilter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RemoteSearchInvariantTest {
    private val now = 1_798_000_000_000L
    private val root = "sftp://home/docs"
    private fun file(dir: String, name: String, modified: Long = now, size: Long = 1) =
        FileItem(Paths.join(dir, name), name, false, size, modified, sizeKnown = size >= 0)

    @Test
    fun `a date and size query traverses old folders without accepting unknown metadata`() = runBlocking {
        val query = SearchQuery("май\nотчёт", FileCategory.DOCUMENTS, SizeFilter.SMALL, DateFilter.WEEK)
        val cutoff = query.modifiedAfterMs(now)!!
        val folder = file(root, "документы", 0).copy(isDirectory = true)
        val sub = folder.path
        val match = file(sub, "Отчёт за май.txt", cutoff)
        val rows = listOf(
            match, file(sub, "отчёт май.txt", cutoff - 1), file(sub, "май отчёт.doc", 0),
            file(sub, "отчёт май.csv", now, -1).copy(sizeBytes = 0), file(sub, "отчёт май.png"),
            file(sub, "отчёт май 2.docx", now, 1024L * 1024), file(sub, ".май отчёт.md"),
        )
        val found = searchRemoteFiles(root, query, 10, now) { dir -> if (dir == root) listOf(folder) else rows }
        assertEquals(listOf(match), found)
        val all = searchRemoteFiles(root, SearchQuery("май"), 10, now) { if (it == root) listOf(folder) else rows }
        assertEquals(rows.filterNot { it.isHidden }, all)
    }

    @Test
    fun `the missing root is an error while an unreadable child does not hide siblings`() = runBlocking {
        val failure = IOException("Нет доступа к папке")
        val query = SearchQuery("*.txt")
        val result = runCatching { searchRemoteFiles(root, query, 10) { throw failure } }
        assertSame(failure, result.exceptionOrNull())
        val ok = file(root, "видно.txt")
        val denied = file(root, "недоступно").copy(isDirectory = true)
        assertEquals(listOf(ok), searchRemoteFiles(root, query, 10) {
            if (it == root) listOf(denied, ok) else throw failure
        })
    }

    @Test
    fun `a non runnable or content request never starts reading and limit stops at the last hit`() = runBlocking {
        for ((query, limit) in listOf(SearchQuery(" ") to 2, SearchQuery("*") to 0)) {
            assertTrue(searchRemoteFiles(root, query, limit) { error("лишнее чтение") }.isEmpty())
        }
        val error = runCatching {
            searchRemoteFiles(root, SearchQuery("текст", contents = true), 1) { error("лишнее чтение") }
        }.exceptionOrNull()
        assertTrue(error is IOException && "локальных" in error.message.orEmpty())
        val first = file(root, "a.txt")
        val hits = searchRemoteFiles(root, SearchQuery("*.txt"), 1) {
            assertEquals(root, it)
            listOf(file(root, "вложенная").copy(isDirectory = true), first, file(root, "b.txt"))
        }
        assertEquals(listOf(first), hits)
    }

    @Test
    fun `a link or foreign row cannot add a folder to the search`() = runBlocking {
        val folder = file(root, "ссылка").copy(isDirectory = true, isSymlink = true)
        val other = file("sftp://другой", "чужой").copy(isDirectory = true)
        val rows = searchRemoteFiles(root, SearchQuery("*"), 10) {
            assertEquals(root, it)
            listOf(folder, other, file(root, ".hidden").copy(isDirectory = true))
        }
        assertEquals(listOf(folder), rows)
    }

    @Test
    fun `cancellation while reading the last directory never returns its rows`() = runBlocking {
        var published = false
        val worker = launch {
            val job = currentCoroutineContext().job
            searchRemoteFiles(root, SearchQuery("*"), 1) {
                job.cancel()
                listOf(file(root, "устарело"))
            }
            published = true
        }
        worker.join()
        assertTrue(worker.isCancelled && !published)
    }
}
