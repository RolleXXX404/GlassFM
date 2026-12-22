package app.glassfm.debug

import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.Vfs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Мутации сохраняют количество файлов и их данные. Проверяем имена и восстановимость отдельно. */
class FuzzInvariantTest {
    @get:Rule val tmp = TemporaryFolder()

    init {
        Out.enabled = false
    }

    @Test
    fun `repeat command retains the verification mode and fault settings`() {
        val project = Project(tmp.newFolder())
        for (rate in listOf("--no-faults", "--faults 0.25")) for (verify in listOf("", " --verify")) {
            val flags = "--seed 42002 --rounds 2 $rate$verify"
            val report = Report("fuzz")
            Fuzz.run(report, project, Args(flags.split(' ')))
            assertEquals(0, report.exitCode)
            assertEquals("glassfm-debug fuzz $flags", report.checks.single().details["repeat"])
        }
    }

    @Test
    fun `a failed rename with a misplaced file but no data loss is detected`() {
        var injected = false
        val check = Check("fuzz", "пакет")
        val world = FuzzWorld(File(tmp.newFolder(), "vol"), seed = 42002, rate = 0.0, wrap = { inner ->
            object : Vfs by inner {
                override fun rename(from: String, to: String) {
                    if (!injected && File(to).name.startsWith(".glassfm-rename-") && to.endsWith("-0")) {
                        injected = true
                        inner.rename(from, File(File(from).parent, "другое имя").path)
                        throw IOException("неполный откат")
                    }
                    inner.rename(from, to)
                }
            }
        })
        world.populate()
        for (round in 1..100) {
            world.step(round, check)
            if (injected) break
        }
        assertTrue(injected)
        assertTrue(check.findings.any { it.code == "FS-009" })
    }

    @Test
    fun `an existing but broken trash record is detected`() {
        val volume = tmp.newFolder()
        val check = Check("fuzz", "корзина")
        var injected = false
        val world = FuzzWorld(volume, seed = 42002, rate = 0.0, wrap = { inner ->
            object : Vfs by inner {
                override fun rename(from: String, to: String) {
                    inner.rename(from, to)
                    if (File(to).parentFile == File(volume, "${TrashStore.DIR}/files")) {
                        val info = File(volume, "${TrashStore.DIR}/info/${File(to).name}.trashinfo")
                        info.writeText("[Trash Info]\nPath=%")
                        injected = true
                    }
                }
            }
        })
        world.populate()
        for (round in 1..80) {
            world.step(round, check)
            if (injected) break
        }
        assertTrue(injected)
        assertTrue(check.findings.any { it.code == "FS-007" })
    }
}
