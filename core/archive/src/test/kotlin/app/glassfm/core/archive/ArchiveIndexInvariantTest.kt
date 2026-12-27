package app.glassfm.core.archive

import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.VfsResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveIndexInvariantTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun archive(vararg names: String) = File(tmp.newFolder(), "выбор.zip").apply {
        ZipOutputStream(outputStream()).use { zip ->
            for (name in names) {
                zip.putNextEntry(ZipEntry(name))
                if (!name.endsWith('/')) zip.write(name.toByteArray())
                zip.closeEntry()
            }
        }
    }

    private fun engine(rar: RarBackend? = null): ArchiveOperations {
        val local = LocalVfs()
        return ArchiveOperations(VfsResolver { local }, tmp.newFolder(), rar)
    }

    @Test
    fun `normalized file aliases and file ancestors stop before publishing any entry`() = runTest {
        for (pair in listOf(
            listOf("a", "./a"), listOf("путь/файл", "путь//файл"),
            listOf("a", "a/"), listOf("a", "a/b/c"),
        )) for (order in listOf(pair, pair.reversed())) {
            val zip = archive("первый", *order.toTypedArray())
            val ops = engine()
            val out = tmp.newFolder()
            assertTrue(order.toString(), runCatching { ops.list(zip.path, "") }.exceptionOrNull() is IOException)
            assertTrue(runCatching { ops.extractForOpen(zip.path, "первый") }.exceptionOrNull() is IOException)
            assertTrue(runCatching { ops.extractHere(zip.path, out.path, SilentControl()) }.exceptionOrNull() is IOException)
            assertTrue(out.list()!!.isEmpty())
        }
    }

    @Test
    fun `duplicate directory declarations yield one row and one progress item`() = runTest {
        val ops = engine()
        val zip = archive("папка/", "./папка/", "папка/текст")
        assertEquals(listOf("папка"), ops.list(zip.path, "").map { it.name })
        val out = tmp.newFolder()
        val ctl = SilentControl()
        ops.extract(zip.path, out.path, null, "", ctl)
        assertEquals(2L, ctl.last.totalItems)
        assertEquals(2L, ctl.last.doneItems)
        assertEquals("папка/текст", File(out, "папка/текст").readText())
    }

    @Test
    fun `selection is independent of order duplicates and overlapping subtrees`() = runTest {
        val ops = engine()
        val zip = archive("том/ветка/a", "том/ветка/путь/б", "том/ветка2/лишнее", "том/с")
        val selections = listOf("том/ветка", "том/ветка/путь/б", "том/с", "том/ветка")
        for (order in listOf(selections, selections.reversed())) {
            val out = tmp.newFolder()
            val ctl = SilentControl()
            ops.extract(zip.path, out.path, order, "том", ctl)
            val files = out.walk().filter { it.isFile }.map { it.relativeTo(out).path }.toSet()
            assertEquals(setOf("ветка/a", "ветка/путь/б", "с"), files)
            assertEquals(5L, ctl.last.doneItems)
            assertTrue(ctl.prompts.isEmpty())
        }
    }

    @Test
    fun `a missing or out of scope selection is detected before extracting the rest`() = runTest {
        val ops = engine()
        val zip = archive("том/файл", "другое")
        for (wrong in listOf("нет", "том/нет", "другое", "том/../другое")) {
            val out = tmp.newFolder()
            val result = runCatching { ops.extract(zip.path, out.path, listOf("том/файл", wrong), "том", SilentControl()) }
            assertTrue(wrong, result.exceptionOrNull() is IOException)
            assertTrue(out.list()!!.isEmpty())
        }
    }

    @Test
    fun `streamed parent directories match the catalog including late explicit parents`() {
        val rar = tmp.newFile("папки.rar")
        val rows = listOf("а/б/в/1", "а/г/2", "а/б/в", "а/г/3", "д/е/ж/4", "д/е/з/5", "щ")
        val random = kotlin.random.Random(1371)
        repeat(24) {
            val paths = rows.shuffled(random)
            var opens = 0
            val backend = object : RarBackend {
                override fun open(file: File, password: String?): RarReader {
                    opens++
                    return object : RarReader {
                        var index = 0
                        override fun next(): RarHeader? {
                            val path = paths.getOrNull(index++) ?: return null
                            return RarHeader(path, path == "а/б/в", false, false, 0, index.toLong())
                        }
                        override fun skip() = Unit
                        override fun close() = Unit
                        override fun stream(sink: (ByteArray, Int) -> Unit) = Unit
                    }
                }
            }
            val expected = ArchiveReader.open(rar, ArchiveFormat.RAR, null, backend).use { it.entries }
            val actual = mutableListOf<ArchiveEntry>()
            ArchiveReader.open(rar, ArchiveFormat.RAR, null, backend).use { session ->
                session.forEach({ true }) { entry, _ -> actual += entry }
            }
            assertEquals(expected, actual)
            assertEquals(2, opens)
        }
    }

    @Test
    fun `sharing reads data once for all entries preserves order and never returns a partial list`() = runTest {
        val rar = tmp.newFile("пакет.rar")
        var opens = 0
        val reads = mutableListOf<Int>()
        val backend = object : RarBackend {
            override fun open(file: File, password: String?) = object : RarReader {
                var index = 0
                val pass = ++opens
                override fun next(): RarHeader? {
                    if (++index > 100) return null
                    if (pass == 3 && index == 100) return null
                    return RarHeader("file$index", false, false, false, 1, 0)
                }
                override fun skip() = Unit
                override fun close() = Unit
                override fun stream(sink: (ByteArray, Int) -> Unit) {
                    reads.add(index)
                    sink(byteArrayOf(index.toByte()), 1)
                }
            }
        }
        val ops = engine(backend)
        val order = (1..99 step 2).shuffled(kotlin.random.Random(128))
        val selection = order.map { "file$it" }
        val files = ops.extractForShare(rar.path, selection + selection.first())
        assertEquals(order, files.map { it.readBytes().single().toInt() })
        assertEquals(2, opens) // оглавление и один проход с данными
        assertEquals(order.sorted(), reads)
        val missing = runCatching { ops.extractForShare(rar.path, listOf("file2", "file100")) }
        assertTrue(missing.exceptionOrNull() is IOException)
    }

    @Test
    fun `sharing validates the entire selection before creating any cached file`() = runTest {
        val zip = archive("фото/a.jpg", "фото/b.jpg", "лишнее.txt")
        val cache = tmp.newFolder()
        val vfs = LocalVfs()
        val ops = ArchiveOperations(VfsResolver { vfs }, cache)
        for (invalid in listOf("фото", "отсутствует", "../другое", "фото/../лишнее.txt")) {
            val error = runCatching { ops.extractForShare(zip.path, listOf("фото/a.jpg", invalid)) }
            assertTrue(invalid, error.exceptionOrNull() is IOException)
            assertTrue(cache.list()!!.isEmpty())
        }
        val entries = listOf("фото/b.jpg", "фото/a.jpg")
        assertEquals(entries, ops.extractForShare(zip.path, entries).map { it.readText() })
        assertEquals(entries.reversed(), ops.extractForShare(zip.path, entries.reversed()).map { it.readText() })
    }

    @Test
    fun `password retry does not prompt for or extract completed files again`() = runTest {
        val rar = tmp.newFile("два.rar")
        var firstReads = 0
        val backend = object : RarBackend {
            override fun open(file: File, password: String?) = object : RarReader {
                var index = 0
                override fun next(): RarHeader? {
                    if (++index > 2) return null
                    return RarHeader("файл$index", false, index == 2, false, 1, 0)
                }
                override fun skip() = Unit
                override fun close() = Unit
                override fun stream(sink: (ByteArray, Int) -> Unit) {
                    if (index == 1) firstReads++
                    if (index == 2 && password == null) throw PasswordRequiredException(false)
                    sink(byteArrayOf(index.toByte()), 1)
                }
            }
        }
        val ctl = SilentControl(Answer(Choice.OK, password = "пример"))
        val out = tmp.newFolder()
        val result = engine(backend).extract(rar.path, out.path, null, "", ctl)
        assertTrue(ctl.prompts.single() is Prompt.Password)
        assertEquals(2, result.created.size)
        assertEquals(2L, ctl.last.doneItems)
        assertEquals(1, firstReads)
        for (i in 1..2) assertEquals(i.toByte(), File(out, "файл$i").readBytes().single())
    }

    @Test
    fun `indexed selections match the path prefix rule for repeated random input orders`() {
        val files = List(127) { ArchiveEntry("том/${it % 17}/${it % 23}/файл$it", false, it.toLong(), 0) }
        val random = kotlin.random.Random(7304)
        repeat(40) {
            val entries = withParents(files.shuffled(random))
            val index = ArchiveIndex(entries) {}
            val picked = List(12) { entries.random(random).path }.filter { it != "том" }
            val expected = entries.filter { e -> picked.any { p -> e.path == p || e.path.startsWith("$p/") } }
            assertEquals(expected.map { it.path }.toSet(), index.select(picked, "том") {}.keys)
        }
    }

    @Test
    fun `a changed or missing entry on the data pass cannot pass as a successful extraction`() = runTest {
        for (drop in listOf(true, false)) {
            val rar = tmp.newFile("файл-$drop.rar")
            var opens = 0
            val backend = object : RarBackend {
                override fun open(file: File, password: String?): RarReader = object : RarReader {
                    val first = opens++ == 0
                    var next = true
                    override fun next(): RarHeader? {
                        if (!next || (!first && drop)) return null
                        next = false
                        return RarHeader("файл", false, false, false, if (first) 1 else 2, 0)
                    }
                    override fun skip() = Unit
                    override fun close() = Unit
                    override fun stream(sink: (ByteArray, Int) -> Unit) = sink(byteArrayOf(1, 2), 2)
                }
            }
            val out = tmp.newFolder()
            val result = runCatching { engine(backend).extract(rar.path, out.path, null, "", SilentControl()) }
            assertTrue(result.exceptionOrNull() is IOException)
            assertTrue(out.list()!!.isEmpty())
        }
    }
}
