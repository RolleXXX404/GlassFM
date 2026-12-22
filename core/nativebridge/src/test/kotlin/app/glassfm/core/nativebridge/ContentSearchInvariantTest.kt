package app.glassfm.core.nativebridge

import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.SearchQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

class ContentSearchInvariantTest {
    @get:Rule val tmp = TemporaryFolder()
    private val analyzer = HybridStorageAnalyzer()
    private val root get() = tmp.root.path

    @Before fun load() = assertTrue("Ядро не загрузилось", NativeBridge.isLoaded)

    private suspend fun compare(query: SearchQuery, expected: Set<String>) {
        val native = analyzer.search(root, query, 100)
        val kotlin = analyzer.kotlinSearch(root, query, 100, System.currentTimeMillis())
        assertEquals("Rust, $query", expected, native.mapTo(mutableSetOf()) { it.name })
        assertEquals("Kotlin, $query", expected, kotlin.mapTo(mutableSetOf()) { it.name })
        assertEquals(native.toSet(), kotlin.toSet())
    }

    @Test
    fun `a content query filters names and data identically on the JVM and in Rust`() = runBlocking {
        val phrase = "Берёза №2"
        tmp.newFile("текст.txt").writeText("Наша БЕРЁЗА №2 на улице")
        tmp.newFile("старый").writeText(phrase, charset("windows-1251"))
        tmp.newFile("фото.jpg").writeText(phrase)
        tmp.newFile(".скрыт.txt").writeText(phrase)
        tmp.newFile("данные.txt").writeText("$phrase\u0000")
        tmp.newFile("берёза №2.jpg").writeText("другое")
        val dir = tmp.newFolder("папка")
        File(dir, "план.md").writeText(phrase)
        Files.createSymbolicLink(File(dir, "ссылка.txt").toPath(), File(root, "текст.txt").toPath())
        val query = SearchQuery(phrase, contents = true)
        val names = setOf("текст.txt", "старый", "план.md", "берёза №2.jpg")
        compare(query, names)
        compare(query.copy(contents = false), setOf("берёза №2.jpg"))
        compare(query.copy(includeHidden = true), names + ".скрыт.txt")
        compare(query.copy(category = FileCategory.DOCUMENTS), setOf("текст.txt", "план.md"))
        assertEquals(1, analyzer.kotlinSearch(root, query, 1, 0).size)
    }

    @Test
    fun `a late decoding error invalidates an earlier match and a large file is skipped`() = runBlocking {
        val word = "Щука"
        val bytes = word.toByteArray() + ByteArray(150_000) { 97 }
        tmp.newFile("верный.txt").writeBytes(bytes)
        tmp.newFile("смешанный.txt").writeBytes(bytes + 0xff.toByte())
        tmp.newFile("оборванный.txt").writeBytes(bytes + 0xd0.toByte())
        tmp.newFile("большой.txt").outputStream().use {
            it.write(bytes)
            it.channel.position(16L * 1024 * 1024)
            it.write(1)
        }
        compare(SearchQuery("щУкА", contents = true), setOf("верный.txt"))
    }

    @Test
    fun `a substituted link or file is not a match and cancellation is propagated`() = runBlocking {
        val source = tmp.newFile().apply { writeText("текст") }
        val path = source.toPath()
        val expected = Files.readAttributes(path, BasicFileAttributes::class.java)
        val matcher = ContentMatcher("текст")
        assertTrue(matcher.matches(path, expected, coroutineContext))
        val cancelled = Job().apply { cancel() }
        assertThrows(CancellationException::class.java) { matcher.matches(path, expected, cancelled) }
        val before = Files.move(path, File(root, "другой").toPath())
        Files.createSymbolicLink(path, before)
        assertFalse(matcher.matches(path, expected, coroutineContext))
        Files.delete(path)
        Files.copy(before, path, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
        assertFalse(matcher.matches(path, expected, coroutineContext))
    }

    @Test
    fun `a delayed switch to windows encoding and the next file start with clean decoder state`() = runBlocking {
        val first = "тест №5"
        val old = tmp.newFile("книга.txt").apply {
            writeBytes(ByteArray(140_000) { 97 } + first.toByteArray(charset("windows-1251")))
        }
        val fresh = tmp.newFile("запись.txt").apply { writeText("данные $first") }
        val matcher = ContentMatcher(first)
        for (f in listOf(old, fresh, old, fresh)) {
            val attrs = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java)
            assertTrue(matcher.matches(f.toPath(), attrs, coroutineContext))
        }
        compare(SearchQuery(first, contents = true), setOf(old.name, fresh.name))
    }

    @Test
    fun `unicode decoding and a phrase can cross different block boundaries`() = runBlocking {
        val expected = mutableSetOf<String>()
        for (split in 1..4) for (block in listOf(64, 128)) {
            val name = "часть-$block-$split.txt"
            expected += name
            tmp.newFile(name).writeText("x".repeat(block * 1024 - split) + "🌄ПрИвЕт ΟΣ")
        }
        compare(SearchQuery("x🌄привет ος", contents = true), expected)
        tmp.newFile("буквы.txt").writeText("а".repeat(150_000) + "б")
        compare(SearchQuery("а".repeat(180) + "б", contents = true), setOf("буквы.txt"))
    }
}
