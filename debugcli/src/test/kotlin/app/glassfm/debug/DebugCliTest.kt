package app.glassfm.debug

import app.glassfm.core.fs.Vfs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Утилита должна ловить то, ради чего написана: подложенные нарушения находятся. */
class DebugCliTest {
    @get:Rule val tmp = TemporaryFolder()

    init {
        Out.enabled = false
    }

    private fun codes(c: Check) = c.findings.map { it.code }.toSet()

    @Test
    fun jsonEscapesAndNests() {
        val text = Json.write(mapOf("a" to "кавычка \" и \\ и\nперевод", "b" to listOf(1, 2.5, null, true), "c" to mapOf("d" to Double.NaN)))
        assertTrue(text, text.contains("\"кавычка \\\" и \\\\ и\\nперевод\""))
        assertTrue(text, text.contains("[1, 2.5, null, true]"))
        assertTrue(text, text.contains("\"d\": null"))
    }

    @Test
    fun editorCheckDistinguishesMixedNewlinesFromInvalidEncoding() {
        val file = tmp.newFile().apply { writeText("a\rb\r\nc\nd") }
        val report = Report("text")
        Tools.text(report, file.path)
        val mixed = report.checks.single()
        assertTrue(mixed.findings.isEmpty())
        assertEquals("MIXED", mixed.details["line_ending"])
        assertEquals(4, mixed.details["lines"])
        file.writeBytes(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte(), 0xf1.toByte()))
        Tools.text(report, file.path)
        val broken = report.checks.last()
        assertEquals(Status.OK, broken.status)
        assertEquals(setOf("TXT-004"), codes(broken))
    }

    @Test
    fun auditFindsPlantedViolations() {
        val root = tmp.newFolder("proj")
        fun file(rel: String, text: String) = File(root, rel).apply { parentFile.mkdirs(); writeText(text.trimIndent()) }
        file("settings.gradle.kts", """include(":core:model", ":core:fs", ":feature:a", ":feature:b")""")
        File(root, "native/fmnative/src").mkdirs()
        file("core/model/build.gradle.kts", """plugins { id("org.jetbrains.kotlin.jvm") }""")
        file("core/fs/build.gradle.kts", """plugins { id("org.jetbrains.kotlin.jvm") }
            dependencies { api(project(":core:model")); implementation(project(":feature:a")) }""")
        file("feature/a/build.gradle.kts", """plugins { alias(libs.plugins.android.library) }
            dependencies { implementation(project(":feature:b")) }""")
        file("feature/b/build.gradle.kts", """plugins { alias(libs.plugins.android.library) }""")
        file("core/fs/src/main/kotlin/X.kt", """
            import android.content.Context
            fun f() { throw java.io.IOException("Something went wrong") }
        """)
        file("feature/a/src/main/kotlin/S.kt", """
            import androidx.compose.material.icons.Icons
            val c = Color(0xFF00FF00)
            fun g(f: java.io.File) = f.delete()
            // debugcli:allow CODE-006 — проверка подавления
            fun h() = runBlocking { }
            val x1 = 1
            val x2 = 2
            fun k() = runBlocking { }
        """)
        val project = Project(root)
        val modules = project.modules.map { Audit.load(project, it) }
        val deps = Check("deps", "deps").also { Audit.deps(it, modules) }
        assertEquals(setOf("DEP-001", "DEP-002"), codes(deps))
        val code = Check("code", "code").also { Audit.code(it, project, modules) }
        assertEquals(setOf("CODE-001", "CODE-002", "CODE-003", "CODE-004", "CODE-006", "CODE-007"), codes(code))
        assertEquals("подавленная строка не считается", 1, code.findings.count { it.code == "CODE-006" })
    }

    @Test
    fun jniMismatchIsFound() {
        val root = tmp.newFolder("jni")
        File(root, "core/nativebridge/src/main/kotlin/app/glassfm/core/nativebridge").mkdirs()
        File(root, "core/nativebridge/src/main/kotlin/app/glassfm/core/nativebridge/NativeBridge.kt").writeText(
            "package app.glassfm.core.nativebridge\nobject NativeBridge {\n @JvmStatic external fun nativeA(): String\n @JvmStatic external fun nativeB(): String\n}\n",
        )
        File(root, "native/fmnative/src").mkdirs()
        File(root, "native/fmnative/src/lib.rs").writeText("pub extern \"system\" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeA() {}\npub extern \"system\" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeC() {}\n")
        val c = Check("jni", "jni").also { Audit.jni(it, Project(root)) }
        assertTrue(c.findings.any { it.code == "JNI-001" && "nativeB" in it.message })
        assertTrue(c.findings.any { it.code == "JNI-002" && "nativeC" in it.message })
        assertTrue("нет keep-правил", c.findings.any { it.code == "JNI-005" })
    }

    @Test
    fun fuzzIsCleanOnTheRealEngine() {
        val c = Check("fuzz", "fuzz")
        val world = FuzzWorld(File(tmp.newFolder("w"), "vol"), seed = 20261006, rate = 0.15)
        world.populate()
        for (round in 1..80) world.step(round, c)
        world.finish(c)
        assertEquals(c.findings.joinToString("\n") { "${it.code} ${it.message} ${it.context}" }, 0, c.errors)
    }

    @Test
    fun fuzzCatchesPlantedDataLoss() {
        // Файловая система, которая «переносит» .jpg, теряя содержимое, — ровно то, что должен поймать FS-001.
        val lossy: (Vfs) -> Vfs = { inner ->
            object : Vfs by inner {
                override fun rename(from: String, to: String) {
                    if (from.endsWith(".jpg") && File(from).isFile && !File(to).exists()) {
                        File(to).writeText("")
                        File(from).delete()
                        return
                    }
                    inner.rename(from, to)
                }
            }
        }
        val c = Check("fuzz", "fuzz")
        val world = FuzzWorld(File(tmp.newFolder("w"), "vol"), seed = 3, rate = 0.0, wrap = lossy)
        world.populate()
        for (round in 1..200) {
            world.step(round, c)
            if (c.errors > 0) break
        }
        // Потеря видна как пропажа содержимого, как «перенесено не то» или как неудачная отмена — смотря где случилась.
        assertTrue(c.findings.joinToString("\n") { "${it.code} ${it.message}" }, c.findings.any { it.code in setOf("FS-001", "FS-003", "FS-004") })
    }

    @Test
    fun leftoversExplainAndRestoreTheOnlyCopy() {
        val dir = tmp.newFolder("d")
        File(dir, ".отчёт.pdf.glassfm-old-123").writeText("единственная копия")
        File(dir, ".фото.jpg.glassfm-part-456").writeText("недописано")
        val report = Report("leftovers")
        Tools.leftovers(report, dir.path, Args(listOf("--clean")))
        val found = report.findings.map { it.second.code }.toSet()
        assertEquals(setOf("LO-001", "LO-002"), found)
        assertEquals("единственная копия", File(dir, "отчёт.pdf").readText())
        assertFalse(File(dir, ".фото.jpg.glassfm-part-456").exists())
    }

    @Test
    fun cleanupPreservesAnonymousBackupsBusyTargetsAndOldTrees() {
        val root = tmp.newFolder()
        val anonymous = File(root, ".glassfm-old-123").apply { writeText("единственная копия") }
        val target = File(root, "документ").apply { writeText("новый") }
        val other = File(root, ".документ.glassfm-old-234").apply { writeText("прежний") }
        val tree = File(root, ".glassfm-old-345").apply { mkdir() }
        val nested = File(tree, ".фото.glassfm-part-1").apply { writeText("часть дерева") }
        val complex = File(root, ".a.glassfm-part-2.glassfm-old-456").apply { writeText("пользовательский файл") }
        val link = File(root, "ссылка")
        java.nio.file.Files.createSymbolicLink(link.toPath(), File(root, "нет цели").toPath())
        val linked = File(root, ".ссылка.glassfm-old-567").apply { writeText("резерв") }
        val report = Report("leftovers")
        Tools.leftovers(report, root.path, Args(listOf("--clean")))
        assertEquals("единственная копия", anonymous.readText())
        assertEquals("новый", target.readText())
        assertEquals("прежний", other.readText())
        assertEquals("часть дерева", nested.readText())
        assertTrue(java.nio.file.Files.isSymbolicLink(link.toPath()))
        assertEquals("резерв", linked.readText())
        assertFalse(complex.exists())
        assertEquals("пользовательский файл", File(root, "a.glassfm-part-2").readText())
    }

    @Test
    fun serverAddressesParse() {
        val s = Net.parse("sftp://me%40home@nas.local:2222/srv/Фото", "секрет")
        assertEquals("me@home", s.user)
        assertEquals("nas.local", s.host)
        assertEquals(2222, s.port)
        assertEquals("srv/Фото", s.path)
        try {
            Net.parse("http://x", "")
            throw AssertionError("ожидалась ошибка")
        } catch (_: UsageError) {
        }
    }

    @Test
    fun exitCodesFollowTheContract() {
        val clean = Report("x").apply { check("a", "a") { } }
        assertEquals(0, clean.exitCode)
        val bad = Report("x").apply { check("a", "a") { it.error("FS-001", "потеря") } }
        assertEquals(1, bad.exitCode)
        val crashed = Report("x").apply { check("a", "a") { throw IOException("сломалось") } }
        assertEquals(2, crashed.exitCode)
        val skipped = Report("x").apply { check("a", "a") { it.skip("нет окружения") } }
        assertEquals(3, skipped.exitCode)
    }

    /** Минимальный DEX: заголовок и таблица строк — ровно то, что читает verify-release. */
    private fun fakeDex(strings: List<String>): ByteArray {
        val idsOff = 0x70
        val dataOff = idsOff + strings.size * 4
        val data = java.io.ByteArrayOutputStream()
        val offsets = strings.map { str ->
            val at = dataOff + data.size()
            val b = str.toByteArray()
            data.write(b.size)
            data.write(b)
            data.write(0)
            at
        }
        val buf = java.nio.ByteBuffer.allocate(dataOff + data.size()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf.put("dex\n035\u0000".toByteArray())
        buf.putInt(0x38, strings.size)
        buf.putInt(0x3C, idsOff)
        offsets.forEachIndexed { i, o -> buf.putInt(idsOff + i * 4, o) }
        buf.position(dataOff)
        buf.put(data.toByteArray())
        return buf.array()
    }

    @Test
    fun verifyReleaseCatchesPlantedDebugCodeAndMissingCore() {
        val root = tmp.newFolder("rel")
        val apk = File(root, "app-release.apk")
        java.util.zip.ZipOutputStream(apk.outputStream()).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("classes.dex"))
            z.write(fakeDex(listOf("Lapp/glassfm/core/nativebridge/NativeBridge;", "Lapp/glassfm/debug/Planted;", "nativeList")))
            z.closeEntry()
        }
        assertEquals(3, Release.dexStrings(fakeDex(listOf("a", "bb", "Lx;"))).size)
        val report = Report("verify-release")
        Release.run(report, Project(root), apk.path)
        val codes = report.findings.map { it.second.code }.toSet()
        assertTrue(codes.toString(), "REL-009" in codes)
        assertTrue("нет ядра", "REL-002" in codes)
        assertTrue("нет RarSink, сервиса Shizuku и почти всех native-методов", report.findings.count { it.second.code == "REL-008" } >= 3)
    }
}
