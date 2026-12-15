package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SortingTest {
    private fun f(name: String, size: Long = 0, modified: Long = 0) = FileItem("/d/$name", name, false, size, modified)
    private fun d(name: String, count: Int = 0) = FileItem("/d/$name", name, true, 0, 0, childCount = count)

    @Test
    fun `numbers inside names compare by value`() {
        val sorted = listOf("img10.jpg", "img2.jpg", "IMG1.jpg", "img02.jpg").sortedWith(NaturalOrder)
        assertEquals(listOf("IMG1.jpg", "img2.jpg", "img02.jpg", "img10.jpg"), sorted)
        assertTrue(NaturalOrder.compare("Яблоко", "арбуз") > 0)
    }

    @Test
    fun `folders stay on top even when sorting descending`() {
        val items = listOf(f("a", size = 5), d("z", 1), f("b", size = 50), d("y", 9))
        val out = arrange(items, SortSpec(SortKey.SIZE, descending = true), showHidden = true)
        assertEquals(listOf("y", "z", "b", "a"), out.map { it.name })
    }

    @Test
    fun `hidden files and filter are applied before sorting`() {
        val items = listOf(f(".nomedia"), f("Отчёт.pdf"), f("отпуск.jpg"), f("music.mp3"))
        assertEquals(listOf("отпуск.jpg", "Отчёт.pdf"), arrange(items, SortSpec(), showHidden = false, filter = "ОТ").map { it.name })
        assertEquals(4, arrange(items, SortSpec(), showHidden = true).size)
    }

    @Test
    fun `type sorting groups by extension`() {
        val out = arrange(listOf(f("b.txt"), f("a.zip"), f("c.apk"), f("a.txt")), SortSpec(SortKey.TYPE), true)
        assertEquals(listOf("c.apk", "a.txt", "b.txt", "a.zip"), out.map { it.name })
    }

    @Test
    fun `extension of dotfiles is empty`() {
        assertEquals("", extensionOf(".bashrc"))
        assertEquals("gz", extensionOf("a.tar.gz"))
        assertEquals("", extensionOf("README"))
        assertEquals("", extensionOf("weird."))
    }
}
