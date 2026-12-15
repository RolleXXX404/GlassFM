package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NamesTest {
    private fun f(name: String) = FileItem("/d/$name", name, false, 0, 0)

    @Test
    fun `names unsafe for sd cards are rejected`() {
        assertNull(Names.validate("Отчёт за май.pdf"))
        assertNotNull(Names.validate("a:b"))
        assertNotNull(Names.validate("  "))
        assertNotNull(Names.validate("name."))
        assertNotNull(Names.validate(".."))
    }

    @Test
    fun `numbering keeps compound extensions`() {
        assertEquals("backup (1).tar.gz", Names.numbered("backup.tar.gz", 1, false))
        assertEquals("Music (2)", Names.numbered("Music", 2, true))
        assertEquals("a (2).txt", Names.unique("a.txt", false) { it in setOf("a.txt", "a (1).txt") })
        assertEquals("a (копия 2).txt", Names.duplicate("a.txt", false) { it == "a (копия).txt" })
    }

    @Test
    fun `template numbering pads to the number of hashes`() {
        val items = listOf(f("x.jpg"), f("y.png"))
        assertEquals(listOf("Отпуск 001.jpg", "Отпуск 002.png"), BatchRename.template(items, "Отпуск ###"))
        assertEquals(listOf("Отпуск (5).jpg", "Отпуск (6).png"), BatchRename.template(items, "Отпуск", start = 5))
    }

    @Test
    fun `replace leaves extensions alone by default`() {
        val items = listOf(f("IMG_1.jpg"), f("img_2.JPG"))
        assertEquals(listOf("Фото_1.jpg", "Фото_2.JPG"), BatchRename.replace(items, "img", "Фото", ignoreCase = true))
    }

    @Test
    fun `problems flag duplicates and clashes with untouched files`() {
        val p = BatchRename.problems(listOf("a.txt", "A.TXT", "c.txt"), listOf("x.txt", "y.txt", "z.txt"), setOf("x.txt", "y.txt", "z.txt", "c.txt"))
        assertEquals("Имя повторяется", p[0])
        assertEquals("Имя повторяется", p[1])
        assertEquals("Такой объект уже есть", p[2])
    }
}
