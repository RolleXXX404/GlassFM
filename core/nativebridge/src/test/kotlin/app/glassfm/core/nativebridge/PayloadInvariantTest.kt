package app.glassfm.core.nativebridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

class PayloadInvariantTest {
    private val summary = "S/1/1/0/0/0/1/0/0/0"

    @Test
    fun `a damaged record cannot become an empty file or a path outside the directory`() {
        for (invalid in listOf(
            "-/1/2/-1/..", "-/1/2/-1/.", "-/1/2/-1/a/b", "-/1/2/-1/",
            "-/-1/2/-1/a", "-/9223372036854775808/2/-1/a", "-/1/18446744073709551616/-1/a",
            "-/1/2/2147483648/a", "-/1/2/-2/a", "d/0//-1/b", "x/1/2/-1/a", "-/0/0",
        )) {
            val payload = "-/7/2/-1/начало\u0000$invalid\u0000-/0/0/-1/конец"
            assertTrue(invalid, runCatching { NativePayload.list("/диск", payload) }.exceptionOrNull() is IOException)
        }
    }

    @Test
    fun `numeric boundaries preserve the exact signed time and size`() {
        val rng = Random(52317)
        val times = listOf(Long.MIN_VALUE, -1, 0, 1, Long.MAX_VALUE) + List(500) { rng.nextLong() }
        val payload = times.mapIndexed { i, t -> "-/${t and Long.MAX_VALUE}/$t/-1/имя $i 🌅" }.joinToString("\u0000")
        for ((i, file) in NativePayload.list("/a", payload).withIndex()) {
            assertEquals(times[i], file.modifiedMs)
            assertEquals(times[i] and Long.MAX_VALUE, file.sizeBytes)
            assertEquals("/a/имя $i 🌅", file.path)
        }
        assertEquals(times.size, NativePayload.list("/a", payload).size)
    }

    @Test
    fun `invalid search paths and broken scan headers fail closed`() {
        for (path in listOf("/a/../file", "/a/./file", "/a//file", "/a/", "")) {
            assertTrue(path, runCatching { NativePayload.search("-/0/0/$path") }.exceptionOrNull() is IOException)
        }
        assertTrue(runCatching { NativePayload.search("-/0/0//ab/file", "/a") }.exceptionOrNull() is IOException)
        assertEquals("/a/файл", NativePayload.search("-/1/0//a/файл", "/a/").single().path)
        for (report in listOf(
            "S/1/1/0", "S/1/-1/0/0/0/0/0/0/0", "$summary\u0000$summary",
            "S/2/1/9223372036854775807/1/0/0/0/0/0",
            "$summary\u0000C/d/1/1/0/../x", "$summary\u0000T/1/0//ab/file", "$summary\u0000T/1/0//a/../outside",
            "$summary\u0000X/0/a",
        )) {
            assertTrue(report, runCatching { NativePayload.scan("/a", report) }.exceptionOrNull() is IOException)
        }
    }

    @Test
    fun `literal separators in paths and punctuation in names keep their meaning`() {
        val names = listOf(".скрытый", "!ошибка", "в две\nстроки", "имя %2F", "😀", "a\\b")
        val payload = names.joinToString("\u0000") { "dl/0/-1/10/$it" }
        val rows = NativePayload.list("/", payload)
        assertEquals(names, rows.map { it.name })
        assertTrue(rows.all { it.isDirectory && it.isSymlink && it.childCount == 10 })
        val path = "/a/ещё/раз/документ"
        assertEquals(path, NativePayload.scan("/a/", "$summary\u0000T/1/0/$path").largestFiles.single().path)
    }
}
