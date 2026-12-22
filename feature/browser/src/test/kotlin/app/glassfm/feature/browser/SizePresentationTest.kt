package app.glassfm.feature.browser

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SizePresentationTest {
    private val known = FileItem("/a", "a", false, 17, 0)
    private val unknown = FileItem("/b", "b", false, 0, 0, sizeKnown = false)
    private val folder = FileItem("/dir", "dir", true, 0, 0)

    @Test
    fun `unknown length is distinct from a genuinely empty file`() {
        val empty = unknown.copy(sizeKnown = true)
        val location = Location.Folder("/")
        assertFalse("0 Б" in subtitleOf(unknown, location))
        assertTrue("0 Б" in subtitleOf(empty, location))
        assertNull(Properties.base(listOf(unknown)).sizeBytes)
        assertEquals(0L, Properties.base(listOf(empty)).sizeBytes)
        assertNull(Properties.base(listOf(unknown, known)).sizeBytes)
    }

    @Test
    fun `selection and trash use the same safe totals in any order`() {
        for (files in listOf(
            listOf(unknown, known),
            listOf(known.copy(sizeBytes = Long.MAX_VALUE), unknown.copy(sizeKnown = true, sizeBytes = 1)),
            listOf(known.copy(sizeBytes = -1), known.copy(path = "/b")),
        )) for (order in listOf(files, files.reversed())) {
            val pane = PaneUi(1, Location.Trash, order, total = order.size, selected = setOf("/a", "/b"), loading = false)
            assertNull(Properties.base(order).sizeBytes)
            assertNull(pane.selectionTotals.bytes)
            assertSame(pane.selectionTotals, pane.selectionTotals)
            assertEquals("Размер неизвестен", pane.selectionTotals.sizeLabel)
            assertTrue(pane.summary()!!.contains("Размер неизвестен"))
        }
    }

    @Test
    fun `folder count is separate from known file bytes and a new selection has its own total`() {
        val pane = PaneUi(1, Location.Folder("/"), listOf(folder, known, unknown), selected = setOf("/a", "/dir"), loading = false)
        val totals = pane.selectionTotals
        assertEquals(1, totals.folders)
        assertEquals(1, totals.files)
        assertEquals(17L, totals.bytes)
        assertEquals("17 Б", totals.sizeLabel)
        assertNull(pane.copy(selected = setOf("/dir")).selectionTotals.sizeLabel)
        assertNull(pane.copy(selected = setOf("/b")).selectionTotals.bytes)
        assertEquals("17 Б", pane.selectionTotals.sizeLabel)
    }
}
