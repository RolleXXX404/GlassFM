package app.glassfm.feature.browser

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import app.glassfm.core.model.SearchQuery
import org.junit.Assert.assertEquals
import org.junit.Test

class PaneSummaryInvariantTest {
    private val files = List(2) { FileItem("/a/$it", "$it", false, 1, 0) }
    private val pane = PaneUi(1, Location.Search("/a", SearchQuery("*")), files, loading = false)

    @Test
    fun `a filtered search limit refers to the source not just the matches`() {
        val filtered = pane.copy(total = 2000, filter = "файл", truncated = true)
        assertEquals("2 из первых 2000", filtered.summary())
        assertEquals("0 из первых 2000", filtered.copy(items = emptyList()).summary(brief = true))
        assertEquals("Первые 2", pane.copy(total = 2, truncated = true).summary())
        assertEquals("2 объекта", pane.copy(total = 2).summary())
    }

    @Test
    fun `filter counts distinguish hidden items from nonmatching names`() {
        val filtered = pane.copy(total = 40, hidden = 5, filter = "файл")
        assertEquals("2 из 35", filtered.summary(brief = true))
        assertEquals("2 из 35  ·  скрыто 5", filtered.summary())
        assertEquals("2 объекта  ·  скрыто 5", filtered.copy(total = 7, filter = " ").summary())
    }
}
