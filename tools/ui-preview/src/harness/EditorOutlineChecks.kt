package harness

import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.feature.editor.EditorAction
import app.glassfm.feature.editor.EditorViewModel
import app.glassfm.feature.editor.onAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.file.Files

internal fun outlineChecks() = runBlocking {
    val root = Files.createTempDirectory("glassfm-outline-").toFile()
    try {
        withTimeout(30_000) {
            for (size in listOf(1_400_000, 2_500_000)) {
                val file = root.resolve("report-$size.html")
                val source = "<head><title>Старт</title></head>\n<img src='" + "a".repeat(size) +
                    "'><!-- <h1>Пропуск</h1> -->\r\n<section id='end'><h2>Финиш</h2></section>"
                file.writeText(source)
                val v = LocalVfs()
                val vm = withContext(Dispatchers.Main) { EditorViewModel(VfsResolver { v }, file.path) }
                try {
                    withContext(Dispatchers.Main) {
                        val loaded = vm.state.first { !it.loading }
                        check(loaded.readOnly == (size > 2_000_000))
                        vm.onAction(EditorAction.OpenOutline)
                        val outline = vm.state.first { it.outline?.data != null }.outline!!
                        val items = outline.data!!.entries
                        check(items.none { it.label.contains("Пропуск") })
                        val last = items.indexOfFirst { it.label.contains("Финиш") }
                        check(last >= 0)
                        vm.onAction(EditorAction.Back)
                        check(vm.state.value.outline == null)
                        vm.onAction(EditorAction.OpenOutline)
                        val current = vm.state.first { it.outline?.data != null }.outline!!
                        vm.onAction(EditorAction.GoToEntry(outline, last))
                        check(vm.state.value.outline === current)
                        vm.onAction(EditorAction.GoToEntry(current, last))
                        val after = vm.state.value
                        check(after.outline == null && !after.modified)
                        val position = after.readTarget?.offset ?: (after.page!!.offset + vm.text.selection.end)
                        check(position == source.indexOf("<h2>"))
                        if (!after.readOnly) {
                            check(vm.text.text.drop(vm.text.selection.end).startsWith("<h2>"))
                            vm.onAction(EditorAction.OpenOutline)
                            val visible = vm.state.first { it.outline?.data != null }.outline!!
                            vm.text.edit { append("!") }
                            vm.onAction(EditorAction.GoToEntry(visible, 0))
                            check(vm.state.value.outline == null && vm.state.value.modified)
                            check(vm.text.text.endsWith("!"))
                        }
                    }
                    check(file.readText() == source)
                } finally {
                    vm.viewModelScope.cancel()
                }
            }
        }
        println("OK • переход по структуре HTML после длинного атрибута, смена снимка и режим чтения")
    } finally { root.deleteRecursively() }
}
