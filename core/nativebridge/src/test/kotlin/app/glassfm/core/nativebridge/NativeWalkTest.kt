package app.glassfm.core.nativebridge

import app.glassfm.core.fs.FileOperations
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SizeFilter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files

/** Проверяем реальный ответ JNI вместе с разбором и запасным обходом на Kotlin. */
class NativeWalkTest {
    @get:Rule val tmp = TemporaryFolder()
    private val analyzer = HybridStorageAnalyzer()
    private val root get() = tmp.root.path

    @Before
    fun load() {
        assertTrue("Не загрузилась libfmnative.so", NativeBridge.isLoaded)
    }

    @Test
    fun `raw names cannot be published using the path of a different unicode file`() = runBlocking {
        org.junit.Assume.assumeTrue(File.separatorChar == '/')
        val valid = tmp.newFile("doc-�.txt").apply { writeText("сохранить") }
        val raw = java.nio.file.Paths.get(URI.create(tmp.root.toPath().toUri().toASCIIString() + "doc-%FF.txt"))
        assertTrue("Подготовить два разных имени на диске", raw != valid.toPath())
        val query = SearchQuery("doc-")
        val walks: List<suspend () -> Any> = listOf(
            { LocalVfs().list(root) },
            { LocalVfs(NativeLister()).list(root) },
            { analyzer.kotlinScan(root, 10) },
            { analyzer.analyze(root, 10) },
            { analyzer.kotlinSearch(root, query, 10, System.currentTimeMillis()) },
            { analyzer.search(root, query, 10) },
        )
        try {
            Files.write(raw, "другой".toByteArray())
            for ((i, walk) in walks.withIndex()) {
                val error = runCatching { walk() }.exceptionOrNull()
                assertTrue("обход $i: $error", error is IOException && "UTF-8" in error.message.orEmpty())
            }
            for (fs in listOf(LocalVfs(), LocalVfs(NativeLister()))) {
                val resolver = VfsResolver { fs }
                val ops = FileOperations(resolver, TrashStore(resolver, { emptyList() }))
                val result = ops.delete(listOf(root), SilentControl())
                assertTrue(result.errors.isNotEmpty())
                assertEquals("другой", String(Files.readAllBytes(raw)))
                assertEquals("сохранить", valid.readText())
            }
        } finally {
            Files.deleteIfExists(raw)
        }
        for (walk in walks) walk()
        assertEquals(valid.path, LocalVfs().list(root).single().path)
        assertEquals(valid.path, analyzer.search(root, query, 10).single().path)
        assertEquals("сохранить", valid.readText())
    }

    @Test
    fun `directory counters are opt in for a panel and never leak a cancelled listing`() = runBlocking {
        val folder = tmp.newFolder("Снимки")
        for (i in 0 until 96) File(folder, "фото$i.jpg").writeText("$i")
        tmp.newFile("книга.txt").writeText("строка")
        val rust = LocalVfs(NativeLister())
        val jvm = LocalVfs()
        val basic = jvm.list(root).toSet()
        assertTrue(basic.all { it.childCount == -1 })
        assertEquals(basic, rust.list(root).toSet())
        for (counts in listOf(false, true)) {
            val expected = jvm.listForDisplay(root, counts)
            assertEquals(if (counts) 96 else -1, expected.single { it.isDirectory }.childCount)
            assertEquals(expected.toSet(), rust.listForDisplay(root, counts).toSet())
            NativeBridge.nativeCancel(-88L)
            assertEquals("", NativeBridge.nativeList(root, counts, -88L))
            val retry = NativeBridge.nativeList(root, counts, -88L)!!
            assertEquals(expected.toSet(), NativePayload.list(root, retry).toSet())
        }
        assertEquals(basic, rust.list(root).toSet())
    }

    @Test
    fun `a boundary size matches only one range in Rust and Kotlin`() = runBlocking {
        val mb = 1024L * 1024
        for ((i, bytes) in listOf(mb - 1, mb, mb * 100, mb * 1024, mb * 1024 + 1).withIndex()) {
            java.io.RandomAccessFile(tmp.newFile("отчёт $i май.txt"), "rw").use { it.setLength(bytes) }
        }
        val all = ArrayList<String>()
        for (size in SizeFilter.entries.filterNot { it == SizeFilter.ANY }) {
            val query = SearchQuery("май\r\nотчёт", size = size)
            val found = analyzer.search(root, query, 20)
            val fallback = analyzer.kotlinSearch(root, query, 20, System.currentTimeMillis())
            assertEquals(size.name, fallback.toSet(), found.toSet())
            all.addAll(found.map { it.name })
        }
        assertEquals(5, all.size)
        assertEquals(5, all.distinct().size)
    }

    @Test
    fun `native search preserves unicode flags and category rules`() = runBlocking {
        tmp.newFile("🌅.jpg").writeText("123")
        tmp.newFile("*звезда.JPG").writeText("12")
        tmp.newFile(".jpg").writeText("1234567")
        tmp.newFile("movie.mKv").writeText("1234")
        Files.createSymbolicLink(File(root, "loop").toPath(), tmp.root.toPath())
        for (q in listOf(
            SearchQuery("?.jpg"),
            SearchQuery("*.jpg"),
            SearchQuery("", category = FileCategory.IMAGES, includeHidden = true),
            SearchQuery("", category = FileCategory.VIDEO),
            SearchQuery("loop"),
        )) {
            val results = analyzer.search(root, q, 20)
            val expected = analyzer.kotlinSearch(root, q, 20, System.currentTimeMillis())
            assertTrue(q.toString(), results.isNotEmpty())
            assertEquals(q.toString(), expected.toSet(), results.toSet())
        }
        assertTrue(analyzer.search(root, SearchQuery("loop"), 1).single().isSymlink)
        val scan = analyzer.analyze(root, 2)
        assertEquals(4, scan.fileCount)
        assertEquals(5L, scan.bytesByCategory[FileCategory.IMAGES])
        assertEquals(7L, scan.bytesByCategory[FileCategory.OTHER])
        assertEquals(analyzer.kotlinScan(root, 2).bytesByCategory, scan.bytesByCategory)
        assertEquals(listOf(7L, 4L), scan.largestFiles.map { it.bytes })
    }

    @Test
    fun `file ranking is independent of traversal order and limit in both engines`() = runBlocking {
        val names = listOf("z", "a", "я", "😀", "\uE000")
        for ((i, order) in listOf(names, names.reversed(), names.drop(2) + names.take(2)).withIndex()) {
            val dir = tmp.newFolder("equal-$i")
            for (name in order) {
                val f = File(dir, name).apply { writeText("same") }
                check(f.setLastModified(if (name == "z") 2_000L else 1_000L))
            }
            val all = analyzer.analyze(dir.path, names.size + 1)
            assertEquals(names, all.largestFiles.map { it.name })
            assertEquals(names.sorted(), all.children.map { it.name })
            for (limit in -1..names.size + 1) {
                val native = analyzer.analyze(dir.path, limit)
                val kotlin = analyzer.kotlinScan(dir.path, limit)
                assertEquals("limit=$limit", all.largestFiles.take(limit.coerceAtLeast(0)), native.largestFiles)
                assertEquals(native, kotlin.copy(engine = native.engine))
                assertEquals(20L, native.scannedBytes)
            }
        }
    }

    @Test
    fun `missing folder differs from empty in both engines`() = runBlocking {
        val query = SearchQuery("*")
        assertTrue(analyzer.search(root, query, 10).isEmpty())
        assertEquals(0L, analyzer.analyze(root, 1).fileCount)
        val gone = File(tmp.root, "нет такой папки").path
        val errors = listOf(
            runCatching { NativeLister().list(gone, false) }.exceptionOrNull(),
            runCatching { analyzer.search(gone, query, 10) }.exceptionOrNull(),
            runCatching { analyzer.analyze(gone, 1) }.exceptionOrNull(),
            runCatching { analyzer.kotlinScan(gone, 1) }.exceptionOrNull(),
            runCatching { analyzer.kotlinSearch(gone, query, 10, 0) }.exceptionOrNull(),
        )
        errors.forEach {
            assertTrue(it is IOException)
            assertEquals("Папка не найдена", it?.message)
        }
    }

    @Test
    fun `early cancellation and zero limit do not leak into the next JNI call`() {
        tmp.newFile("file.txt")
        fun search(limit: Int, token: Long) = NativeBridge.nativeSearch(root, "*", 0, -1, -1, -1, 0, limit, token)
        val token = -12345L
        assertEquals("", search(0, token))
        assertEquals("", search(-1, token))
        NativeBridge.nativeCancel(token)
        assertEquals("", search(1, token))
        assertTrue(search(1, token)!!.endsWith("/file.txt"))
        NativeBridge.nativeCancel(token)
        NativeBridge.nativeForget(token)
        assertTrue(search(1, token)!!.endsWith("/file.txt"))
    }

    @Test
    fun `search spans blocks and respects file size limit`() = runBlocking {
        tmp.newFile("short.txt").writeText("a".repeat(128 * 1024 - 1) + "Ёжик 🌳")
        tmp.newFile("старый.txt").writeText("Ёжик №2", charset("windows-1251"))
        tmp.newFile("large.txt").outputStream().use {
            it.write("Ёжик".toByteArray())
            it.channel.position(16L * 1024 * 1024)
            it.write(1)
        }
        tmp.newFile("binary.txt").writeText("Ёжик\u0000")
        val hits = analyzer.search(root, SearchQuery("ёжик", contents = true), 10)
        assertEquals(setOf("short.txt", "старый.txt"), hits.map { it.name }.toSet())
    }
}
