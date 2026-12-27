package app.glassfm.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TestReportInvariantTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun project(): Project {
        val root = tmp.newFolder()
        File(root, "settings.gradle.kts").writeText("""
            // include(":obsolete")
            include(
                ":core:model",
                // Сборка для телефона (см. docs/build.md).
                ":app",
                /* ":unused" */
                ":debugcli",
            )
            include (":extra", ":core:model")
        """.trimIndent())
        for (dir in listOf("core/model", "app", "debugcli", "extra")) {
            File(root, "$dir/src/test").mkdirs()
        }
        File(root, "app/build.gradle.kts").writeText("plugins { alias(libs.plugins.android.application) }")
        return Project(root)
    }

    private fun record(p: Project, variant: String, data: String, name: String = "Sample") {
        p.file("app/build/test-results/$variant/TEST-$name.xml").apply {
            parentFile.mkdirs()
            writeText(data)
        }
    }

    @Test
    fun includeBlocksIgnoreCommentsAndTheUtilityRunsOnlyWhenRequested() {
        val p = project()
        assertEquals(listOf(":core:model", ":app", ":debugcli", ":extra"), p.modules)
        assertEquals(listOf(":core:model:test", ":app:testDebugUnitTest", ":extra:test"), Tests.kotlinTasks(p, null))
        assertEquals(listOf(":debugcli:test"), Tests.kotlinTasks(p, "debugcli"))
    }

    @Test
    fun aStaleReleaseFailureAndSkippedDebugCaseCannotChangeThePassedCount() {
        val p = project()
        record(p, "testReleaseUnitTest", """<testsuite><testcase name="old"><failure/></testcase></testsuite>""")
        record(p, "testDebugUnitTest", """
            <testsuite>
                <testcase name="pass"/>
                <testcase name="later"><skipped/></testcase>
                <testcase name="current" classname="Example"><error message="проверка"/></testcase>
            </testsuite>
        """)
        val c = Check("test.kotlin", "отчёты")
        Tests.collectResults(c, p, Tests.kotlinTasks(p, "app"))
        assertEquals(3, c.details["tests"])
        assertEquals(1, c.details["passed"])
        assertEquals(1, c.details["skipped"])
        assertEquals(1, c.details["failed"])
        assertEquals(1, c.errors)
        assertTrue(c.findings.any { it.code == "TEST-001" && "current" in it.message })
        assertTrue(c.findings.any { it.code == "TEST-006" })
    }

    @Test
    fun missingEmptyOrTruncatedReportsCannotPass() {
        for (body in listOf(null, "<testsuite/>", "<testsuite><testcase")) {
            val p = project()
            if (body != null) record(p, "testDebugUnitTest", body)
            val c = Check("test.kotlin", "проверка")
            Tests.collectResults(c, p, Tests.kotlinTasks(p, "app"))
            assertEquals(0, c.details["passed"])
            assertEquals("TEST-005", c.findings.single().code)
        }
    }
}
