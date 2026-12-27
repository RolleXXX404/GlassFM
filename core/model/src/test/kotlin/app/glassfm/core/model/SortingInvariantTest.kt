package app.glassfm.core.model

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SortingInvariantTest {
    private val names = listOf(
        "2", "10", "a", "٠", "٢", "０２", "۰۱", "१२", "𝟚", "𝟘𝟚", "𝟙𝟘",
        "x0", "x000", "x٠1", "x02", "x2", "X2", "a.z", ".a", "🌅", "A", "я", "!", "z.txt",
    )

    @Test
    fun `natural comparison is a total order across decimal scripts`() {
        for (a in names) for (b in names) {
            val ab = NaturalOrder.compare(a, b)
            assertEquals(a == b, ab == 0)
            assertEquals(Integer.signum(ab), -Integer.signum(NaturalOrder.compare(b, a)))
            if (ab > 0) continue
            for (c in names) if (NaturalOrder.compare(b, c) <= 0) {
                assertTrue("$a <= $b <= $c", NaturalOrder.compare(a, c) <= 0)
            }
        }
        for (two in listOf("2", "٢", "２", "𝟚")) {
            for (ten in listOf("10", "١٠", "１０", "𝟙𝟘")) {
                assertTrue("$two < $ten", NaturalOrder.compare(two, ten) < 0)
            }
        }
        assertTrue(NaturalOrder.compare("z" + "9".repeat(150), "z1" + "0".repeat(150)) < 0)
    }

    @Test
    fun `sorting is independent of enumeration and does not change inputs`() {
        val files = (names + names).mapIndexed { i, name ->
            FileItem("/${i / names.size}/$name", name, i % 4 == 0, i % 3L, i % 2L)
        }
        for (key in SortKey.entries) for (desc in listOf(false, true)) for (folders in listOf(false, true)) {
            val spec = SortSpec(key, desc, folders)
            val expected = arrange(files, spec, showHidden = true)
            repeat(8) { seed ->
                val shuffled = files.shuffled(Random(seed))
                val original = shuffled.toList()
                assertEquals("$spec, seed=$seed", expected, arrange(shuffled, spec, showHidden = true))
                assertEquals(original, shuffled)
                if (folders) assertTrue(expected.dropWhile { it.isDirectory }.none { it.isDirectory })
            }
        }
    }

    @Test
    fun `filtering without sorting preserves the original order and each matching row`() {
        val ordered = listOf("я.txt", ".скрытый.txt", "a.txt", "б.jpg", "Б.TXT").map {
            FileItem("/$it", it, false, 1, 0)
        }
        assertEquals(ordered, arrange(ordered, null, true))
        assertEquals(listOf("я.txt", "a.txt", "Б.TXT"), arrange(ordered, null, false, " TXT ").map { it.name })
    }

    @Test
    fun `filter agrees with full lowercase even with mixed scripts and expanding letters`() {
        val samples = listOf("ОТЧЁТ", "Ёж", "I", "ı", "İ.txt", "ΣΟΣ", "K", "ſ", "я🌅", "𐐀", "abc", "КККККККК", "ПрИвЕт", "я́")
        val rng = Random(271201)
        val files = (samples + List(500) { samples.random(rng) + samples.random(rng) + samples.random(rng) })
            .mapIndexed { i, name -> FileItem("/$i/$name", name, false, 1, 0) }
        for (text in samples + listOf("  Ё  ", "ф", "Кк", "КККЯ", "i", "s", "k", "Σ", "ς", "i\u0307", "Я🌅", " ", "𐐨")) {
            val expected = files.filter { it.name.lowercase().contains(text.trim().lowercase()) }
            assertEquals(text, expected, arrange(files, null, true, text))
        }
    }

    @Test
    fun `type sort agrees with extensions and copying a row recomputes its type`() {
        val samples = listOf("a.JPG", "b.jpg", "c.İ", "d.i", ".backup", "d.a", "e.K", "f.PDF", "g.", "h.тЕкСт")
            .map { FileItem("/$it", it, false, 1, 0) }
        val spec = SortSpec(SortKey.TYPE)
        val sorted = arrange(samples, spec, true)
        val expected = samples.sortedWith(compareBy<FileItem> { extensionOf(it.name) }.thenBy(NaturalOrder) { it.name })
        assertEquals(expected, sorted)
        for (file in sorted) {
            assertEquals(extensionOf(file.name), file.extension)
            assertEquals("apk", file.copy(name = "другое.APK").extension)
            assertEquals("", file.copy(isDirectory = true).extension)
        }
    }
}
