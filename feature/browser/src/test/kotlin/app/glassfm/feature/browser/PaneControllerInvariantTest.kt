package app.glassfm.feature.browser

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import app.glassfm.core.model.SortKey
import app.glassfm.core.model.SortSpec
import app.glassfm.core.model.ViewPrefs
import app.glassfm.core.model.arrange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

class PaneControllerInvariantTest {
    private val a = Location.Folder("/a")
    private val b = Location.Folder("/b")
    private fun item(path: String) = FileItem(path, path.substringAfterLast('/'), false, 1, 0)
    private fun env(block: suspend (Location) -> Listing) = object : PaneEnv {
        override suspend fun list(location: Location) = block(location)
        override fun parentOf(location: Location) = null
        override fun changes(location: Location) = null
        override fun space(location: Location) = 10L to 20L
        override fun errorKind(location: Location, error: Throwable) = ErrorKind.GENERIC
    }

    private suspend fun PaneController.ready() = withTimeout(5_000) { state.first { !it.loading } }

    @Test
    fun `typing and clearing a filter reuses only the order of this listing`() = runBlocking {
        var source = listOf("B.jpg", "a.txt", "ФОТО10.txt", "Фото2.txt", ".a.txt", "İ.txt")
            .mapIndexed { i, name -> item("/a/$name").copy(sizeBytes = i.toLong()) }
        var prefs = ViewPrefs()
        val pane = PaneController(1, a, this, env { Listing(source) }) { prefs }
        suspend fun filtered(query: String?): PaneUi {
            val expected = arrange(source, prefs.sort, prefs.showHidden, query.orEmpty())
            pane.setFilter(query)
            return withTimeout(5_000) { pane.state.first { it.filter == query && it.items == expected } }
        }
        try {
            val first = pane.ready().items
            for (query in listOf("Т", "  фоТО ", "фото1", "i\u0307", "nothing", "jpg")) {
                assertEquals(1, filtered(query).hidden)
            }
            assertSame(first, filtered(null).items)
            filtered("фото")
            prefs = prefs.copy(sort = SortSpec(SortKey.SIZE), showHidden = true)
            pane.rearrange()
            val changed = filtered("фото")
            assertEquals(0, changed.hidden)
            assertEquals("ФОТО10.txt", changed.items!!.first().name)
            filtered(null)
            source = listOf(item("/a/новый.txt"), item("/a/B.jpg"))
            pane.refresh()
            assertEquals(source.reversed(), pane.ready().items)
            filtered("новый")
            assertEquals(source.reversed(), filtered(null).items)
        } finally {
            pane.dispose()
        }
    }

    @Test
    fun `a cleared filter cannot restore pruned rows from the same directory`() = runBlocking {
        val rows = listOf("a", "ab", "c").map { item("/a/$it") }
        val pane = PaneController(1, a, this, env { Listing(rows) }) { ViewPrefs() }
        try {
            pane.ready()
            pane.setFilter("a")
            withTimeout(5_000) { pane.state.first { it.items?.size == 2 } }
            pane.pruneMissing { it != "/a/c" }
            withTimeout(5_000) { pane.state.first { it.total == 2 } }
            pane.setFilter(null)
            pane.setFilter("b")
            withTimeout(5_000) { pane.state.first { it.items?.size == 1 } }
            pane.setFilter(null)
            val final = withTimeout(5_000) { pane.state.first { it.items!!.size > 1 } }
            assertEquals(rows.take(2), final.items)
        } finally {
            pane.dispose()
        }
    }

    @Test
    fun `a hidden pane coalesces changes and applies the current view on return`() = runBlocking {
        var loads = 0
        var prefs = ViewPrefs()
        val pane = PaneController(1, a, this, env {
            loads++
            Listing(listOf(item("/a/.$loads"), item("/a/test")))
        }) { prefs }
        try {
            pane.ready()
            pane.selectAll()
            pane.setVisible(false)
            repeat(80) { pane.invalidate() }
            prefs = prefs.copy(showHidden = true)
            pane.rearrange()
            yield()
            assertEquals(1, loads)
            pane.setVisible(true)
            val after = pane.ready()
            assertEquals(2, loads)
            assertEquals(listOf(".2", "test"), after.items!!.map { it.name })
            assertEquals(setOf("/a/test"), after.selected)
            pane.setVisible(false)
            prefs = prefs.copy(showHidden = false)
            pane.rearrange()
            pane.setVisible(true)
            withTimeout(5_000) { pane.state.first { it.hidden == 1 } }
            assertEquals(2, loads)
        } finally {
            pane.dispose()
        }
    }

    @Test
    fun `a pending directory never inherits rows counts or selection from the previous directory`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val environment = env { location ->
            if (location == a) Listing(listOf(item("/a/old"), item("/a/.hidden")), true)
            else {
                gate.await()
                Listing(listOf(item("/b/new")))
            }
        }
        val pane = PaneController(1, a, this, environment) { ViewPrefs() }
        try {
            pane.ready()
            pane.selectAll()
            pane.open(b)
            pane.setFilter("old")
            pane.rearrange()
            val pending = pane.state.value
            assertNull(pending.items)
            assertEquals(0, pending.total)
            assertEquals(0, pending.hidden)
            assertNull(pending.space)
            assertFalse(pending.truncated)
            assertTrue(pending.selected.isEmpty())
            gate.complete(Unit)
            assertEquals(emptyList<FileItem>(), pane.ready().items)
            pane.setFilter(null)
            val actual = withTimeout(5_000) { pane.state.first { it.items?.size == 1 } }
            assertEquals("/b/new", actual.items!!.single().path)
        } finally {
            gate.complete(Unit)
            pane.dispose()
        }
    }

    @Test
    fun `filter interrupting first publication keeps completion space and truncation`() = runBlocking {
        val environment = env { Listing(listOf(item("/a/one"), item("/a/two")), truncated = true) }
        var interrupt = true
        lateinit var pane: PaneController
        pane = PaneController(1, a, this, environment) {
            if (interrupt) {
                interrupt = false
                launch { pane.setFilter("two") }
            }
            ViewPrefs()
        }
        val state = withTimeout(5_000) { pane.state.first { it.filter == "two" && it.items != null } }
        assertFalse(state.loading)
        assertTrue(state.truncated)
        assertEquals(10L to 20L, state.space)
        assertEquals(listOf("/a/two"), state.items!!.map { it.path })
        pane.dispose()
    }

    @Test
    fun `a late failure in a cancelled listing cannot cover the new directory`() = runBlocking {
        val entered = CompletableDeferred<Continuation<Listing>>()
        val pane = PaneController(1, a, this, env { location ->
            if (location == a) suspendCoroutine { entered.complete(it) } else Listing(listOf(item("/b/file")))
        }) { ViewPrefs() }
        val old = entered.await()
        pane.open(b)
        val ready = pane.ready()
        old.resumeWithException(IOException("предыдущая папка недоступна"))
        yield()
        assertEquals(ready, pane.state.value)
        pane.dispose()
    }

    @Test
    fun `failed refresh clears the obsolete selection and status`() = runBlocking {
        var fail = false
        val pane = PaneController(1, a, this, env {
            if (fail) throw IOException("ошибка")
            Listing(listOf(item("/a/one")), true)
        }) { ViewPrefs() }
        pane.ready()
        pane.selectAll()
        fail = true
        pane.refresh()
        val state = pane.ready()
        assertEquals("ошибка", state.error?.message)
        assertTrue(state.selected.isEmpty())
        assertFalse(state.selectionMode)
        assertFalse(state.truncated)
        assertNull(state.space)
        pane.dispose()
    }

    @Test
    fun `show in folder does not select an unrelated future file with the same path`() = runBlocking {
        var exists = false
        val pane = PaneController(1, a, this, env { location ->
            Listing(if (exists && location == b) listOf(item("/b/late")) else emptyList())
        }) { ViewPrefs() }
        pane.ready()
        pane.openAndSelect(b, "/b/late")
        pane.ready()
        pane.back()
        pane.ready()
        exists = true
        pane.forward()
        assertTrue(pane.ready().selected.isEmpty())
        pane.dispose()
    }

    @Test
    fun `recent files and trash keep the order of the source after filtering`() = runBlocking {
        val rows = listOf("z.txt", "a.txt", "я.jpg", "c.txt", ".hidden.txt").map { item("/a/$it") }
        for (location in listOf(Location.Recent, Location.Trash)) {
            val pane = PaneController(1, location, this, env { Listing(rows) }) { ViewPrefs() }
            assertEquals(rows.dropLast(1), pane.ready().items)
            pane.selectAll()
            pane.setFilter(".txt")
            val filtered = withTimeout(5_000) { pane.state.first { it.items?.size == 3 } }
            assertEquals(listOf("z.txt", "a.txt", "c.txt"), filtered.selectedItems.map { it.name })
            assertEquals(1, filtered.hidden)
            pane.dispose()
        }
    }

    @Test
    fun `missing free space does not hide a successful listing`() = runBlocking {
        val rows = listOf(item("/a/ok"))
        val provider = object : PaneEnv by env({ Listing(rows) }) {
            override fun space(location: Location): Pair<Long, Long> = throw IOException("недоступно")
        }
        val pane = PaneController(1, a, this, provider) { ViewPrefs() }
        val state = pane.ready()
        assertNull(state.error)
        assertNull(state.space)
        assertEquals(rows, state.items)
        pane.dispose()
    }

    @Test
    fun `selection follows visible order and is calculated once per state`() {
        val rows = listOf(item("/a/c"), item("/a/b"), item("/a/a"))
        val state = PaneUi(1, a, items = rows, selected = setOf("/a/a", "/a/c"))
        assertEquals(listOf(rows.first(), rows.last()), state.selectedItems)
        assertSame(state.selectedItems, state.selectedItems)
        assertEquals(listOf(rows[1]), state.copy(selected = setOf("/a/b")).selectedItems)
    }
}
