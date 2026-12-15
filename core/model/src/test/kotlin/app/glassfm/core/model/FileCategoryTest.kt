package app.glassfm.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class FileCategoryTest {

    @Test
    fun `extension is matched case-insensitively`() {
        assertEquals(FileCategory.IMAGES, FileCategory.fromExtension("JPG"))
        assertEquals(FileCategory.APPS, FileCategory.fromExtension("apk"))
        assertEquals(FileCategory.OTHER, FileCategory.fromExtension(""))
    }

    @Test
    fun `folder is never categorised by its dotted name`() {
        val dir = FileItem("/x/photos.jpg", "photos.jpg", isDirectory = true, 0, 0, false)
        assertEquals(FileCategory.OTHER, dir.category)
        assertEquals("", dir.extension)
    }

    /**
     * Аналитика считается в Rust, а файлы в списке раскрашиваются по Kotlin-таблице.
     * Если таблицы разойдутся, диаграмма и список будут называть один и тот же файл по-разному.
     */
    @Test
    fun `rust core uses the same extension table in the same order`() {
        val src = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "native/fmnative/src/category.rs") }
            .first { it.exists() }
            .readText()
        val rustLists = listOf("IMAGES", "VIDEO", "AUDIO", "DOCS", "ARCHIVES", "APPS").map { name ->
            val body = Regex("""const $name: &\[&str] = &\[(.*?)];""", RegexOption.DOT_MATCHES_ALL)
                .find(src)?.groupValues?.get(1) ?: error("в category.rs нет списка $name")
            Regex("\"(\\w+)\"").findAll(body).map { it.groupValues[1] }.toList()
        }
        rustLists.forEachIndexed { index, extensions ->
            val category = FileCategory.entries[index]
            assertEquals("список №$index (${category.label}) в Rust и Kotlin", category.extensions, extensions.toSet())
        }
        assertEquals(FileCategory.OTHER, FileCategory.entries.last())
    }
}
