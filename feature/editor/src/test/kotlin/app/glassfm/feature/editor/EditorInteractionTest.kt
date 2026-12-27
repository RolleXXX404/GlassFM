package app.glassfm.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorInteractionTest {
    @Test fun backwardFromFirstMatchWrapsToLastWithoutRepeatingFirst() {
        val matches = EditorMatches.find("Хлеб и хлеб", "хлеб")
        assertEquals(2, matches.count)
        assertEquals(7, matches.next(0, 4, backward = true))
        assertEquals(0, matches.next(7, 11, backward = false))
        assertEquals(2, matches.number(7))
        assertEquals(0, matches.number(6))
    }

    @Test fun countsAndNavigationAgreeForOverlappingText() {
        val matches = EditorMatches.find("aaaaa", "aa")
        assertEquals(2, matches.count)
        assertEquals(2, matches.next(0, 2, backward = false))
        assertEquals(2, matches.next(0, 0, backward = true))
        assertEquals(0, matches.next(2, 4, backward = true))
    }

    @Test fun handlesEmptyQueriesAndThousandsOfHits() {
        assertNull(EditorMatches.find("file", "").next(0, 0, backward = true))
        assertNull(EditorMatches.find("file", "other").next(0, 0, backward = false))
        val matches = EditorMatches.find("ёж ".repeat(15000), "ЁЖ")
        assertEquals(15000, matches.count)
        assertEquals(44997, matches.next(0, 0, backward = true))
        assertEquals(0, matches.next(44997, 44999, backward = false))
    }

    @Test fun highlightsOnlyStartsWithinTheViewport() {
        val matches = EditorMatches.find("аб ".repeat(15000), "АБ")
        val starts = mutableListOf<Int>()
        matches.forEachIn(44617, 44628) { starts += it }
        assertEquals(listOf(44619, 44622, 44625), starts)
        starts.clear()
        matches.forEachIn(-2, 1) { starts += it }
        matches.forEachIn(45000, 45050) { starts += it }
        assertEquals(listOf(0), starts)
    }

    @Test fun editsMadeWhileSavingStillNeedSaving() {
        val state = EditorState("note.txt", loading = false, modified = true, saving = true)
        val saved = EditorDocument.build("дописан")
        val updated = state.afterSave(EditorDocument.build("дописано"), saved)
        assertTrue(updated.modified)
        assertFalse(updated.saving)
        assertFalse(state.afterSave(EditorDocument.build("дописан"), saved).modified)
    }
}
