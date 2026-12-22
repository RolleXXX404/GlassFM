package app.glassfm.feature.browser

import app.glassfm.core.model.ViewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

class ScrollMemoryTest {
    @Test fun changingPresentationStartsAtTheSameFileWithIndependentLists() {
        val memory = ScrollMemory()
        val list = memory.forView("/home", ViewMode.LIST) as PaneScroll.Rows
        list.state.requestScrollToItem(27)
        val compact = memory.forView("/home", ViewMode.COMPACT) as PaneScroll.Rows
        assertNotSame(list.state, compact.state)
        assertEquals(27, compact.index)
        val grid = memory.forView("/home", ViewMode.GRID) as PaneScroll.Tiles
        assertEquals(27, grid.index)
        grid.state.requestScrollToItem(60)
        assertEquals(60, memory.forView("/home", ViewMode.LIST).index)
        assertEquals(27, list.index)
    }

    @Test fun leavingTheBrowserReleasesLayoutButKeepsTheRowAndItsOffset() {
        val memory = ScrollMemory()
        val list = memory.forView("/home", ViewMode.LIST) as PaneScroll.Rows
        list.state.requestScrollToItem(12, 34)
        memory.release(list)
        val restored = memory.forView("/home", ViewMode.LIST)
        assertNotSame(list, restored)
        assertEquals(12, restored.index)
        assertEquals(34, restored.offset)
        val tiles = memory.forView("/home", ViewMode.GRID) as PaneScroll.Tiles
        assertEquals(0, tiles.offset)
        memory.release(restored)
        tiles.state.requestScrollToItem(42, 15)
        val split = memory.forView("/home", ViewMode.GRID) as PaneScroll.Tiles
        assertNotSame(tiles, split)
        assertEquals(15, split.offset)
        memory.release(tiles)
        split.state.requestScrollToItem(68, 12)
        memory.release(split)
        assertEquals(68, memory.forView("/home", ViewMode.GRID).index)
    }

    @Test fun historyRestoresKnownLocationsAndEvictsTheLeastRecentlyUsed() {
        val memory = ScrollMemory()
        (memory.forView("/old", ViewMode.LIST) as PaneScroll.Rows).state.requestScrollToItem(50)
        (memory.forView("/recent", ViewMode.GRID) as PaneScroll.Tiles).state.requestScrollToItem(99)
        repeat(62) { memory.forView("/folder$it", ViewMode.LIST) }
        assertEquals(99, memory.forView("/recent", ViewMode.GRID).index)
        memory.forView("/new", ViewMode.LIST)
        assertEquals(0, memory.forView("/old", ViewMode.LIST).index)
        assertEquals(99, memory.forView("/recent", ViewMode.GRID).index)
    }
}
