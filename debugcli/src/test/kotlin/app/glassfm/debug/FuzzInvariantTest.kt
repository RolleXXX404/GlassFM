package app.glassfm.debug

import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.Vfs
import app.glassfm.core.model.FileItem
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
    fun reversingDirectoryListingsDoesNotChangeTheSeededReplay() {
        fun run(reverse: Boolean): List<String> {
            val root = File(tmp.newFolder(), "vol")
            val world = FuzzWorld(root, seed = 272310, rate = 0.25, verify = true, wrap = { inner ->
                object : Vfs by inner {
                    override fun list(path: String): List<FileItem> =
                        inner.list(path).let { if (reverse) it.reversed() else it }
                }
            })
            world.populate()
            val check = Check("fuzz", "порядок выдачи")
            for (round in 1..45) world.step(round, check)
            world.finish(check)
            assertEquals(check.findings.toString(), 0, check.errors)
            assertTrue(world.faultsInjected > 0)
            val temp = Regex("""(\.glassfm-(?:part|old|rename)-)\d+""")
            return world.log.map { line ->
                temp.replace(line.replace(root.path, "<том>")) { it.groupValues[1] + "N" }
            }
        }
        assertEquals(run(false), run(true))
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
