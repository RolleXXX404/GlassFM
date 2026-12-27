package app.glassfm.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorSessionInvariantTest {
    @Test
    fun pageNavigationCannotOverwriteEditsAndCanUndoBackAcrossPages() {
        val n = EditorDocument.PART_LENGTH
        val initial = "x".repeat(n * 2) + "хвост"
        val editor = EditorSession(EditorDocument.build(initial))
        val first = editor.visible.replaceFirst("x", "🌇")
        editor.input(first, 2, 2)
        assertTrue(editor.modified)
        assertTrue(editor.goTo(2))
        editor.input("новый конец", 5, 5)
        val changed = first + "x".repeat(n) + "новый конец"
        assertEquals(changed, editor.document.fullText())
        assertFalse(editor.goTo(3))
        assertTrue(editor.goTo(1))
        assertTrue(editor.undo())
        assertEquals("хвост", editor.visible)
        assertTrue(editor.undo())
        assertFalse(editor.modified)
        assertEquals(initial, editor.document.fullText())
        assertFalse(editor.undo())
        assertTrue(editor.redo())
        assertTrue(editor.redo())
        assertEquals(changed, editor.document.fullText())
        assertFalse(editor.redo())
    }

    @Test
    fun savingOneRevisionNeverMarksAConcurrentEditSaved() {
        val editor = EditorSession(EditorDocument.build("x".repeat(9000)))
        val saved = editor.document
        editor.goTo(1)
        editor.input("хвост", 0, 0)
        editor.markSaved(saved)
        assertTrue(editor.modified)
        editor.undo()
        assertFalse(editor.modified)
        editor.input("изменено", 0, 0)
        assertFalse(editor.canRedo)
        editor.markSaved(editor.document)
        assertFalse(editor.modified)
        editor.undo()
        assertTrue(editor.modified)
    }

    @Test
    fun findAcrossTwoPartsDoesNotModifyOrOffsetTheDocument() {
        val n = EditorDocument.PART_LENGTH
        val original = "f".repeat(n - 1) + "needle" + "t".repeat(n * 2)
        val editor = EditorSession(EditorDocument.build(original))
        editor.select(n - 1, n + 5)
        assertEquals("needle", editor.visible.substring(editor.start, editor.end))
        assertEquals(1, editor.page.last)
        assertFalse(editor.modified || editor.canUndo)
        editor.input(editor.visible.replace("needle", "новое"), n + 4, n + 4)
        assertEquals(original.replace("needle", "новое"), editor.document.fullText())
        assertTrue(editor.undo())
        assertEquals("needle", editor.visible.substring(editor.start, editor.end))
        assertFalse(editor.modified)
    }

    @Test
    fun insertingLargeTextAndDeletingAWholePageKeepsCursorAndUndoInBounds() {
        val editor = EditorSession(EditorDocument.build(""))
        val large = "div\n".repeat(40000)
        editor.input(large, large.length, large.length)
        assertEquals(large, editor.document.fullText())
        assertEquals(large.length, editor.page.offset + editor.end)
        assertTrue(editor.visible.length <= EditorDocument.PART_LENGTH)
        val tail = editor.visible
        editor.input("", 0, 0)
        assertEquals(large.dropLast(tail.length), editor.document.fullText())
        assertTrue(editor.end in 0..editor.visible.length)
        assertTrue(editor.undo())
        assertEquals(large, editor.document.fullText())
        assertTrue(editor.undo())
        assertEquals("", editor.visible)
        assertFalse(editor.modified)
    }
}
