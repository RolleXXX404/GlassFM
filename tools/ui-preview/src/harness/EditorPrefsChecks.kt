package harness

import androidx.compose.ui.text.TextRange
import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.model.EditorPrefs
import app.glassfm.core.model.IndentMode
import app.glassfm.feature.editor.CodeTool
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

internal fun editorPrefsChecks() = runBlocking {
    val root = Files.createTempDirectory("glassfm-prefs-").toFile()
    try {
        withTimeout(30_000) {
            val small = root.resolve("note.html")
            val large = root.resolve("large.html")
            val original = "<h1>Свет</h1>\n<p>Хвост</p>"
            small.writeText(original)
            large.writeText("a".repeat(2_100_000))
            val v = LocalVfs()
            val changes = mutableListOf<EditorPrefs>()
            suspend fun open(name: String, run: suspend (EditorViewModel) -> Unit) {
                val vm = EditorViewModel(VfsResolver { v }, name, changes.lastOrNull() ?: EditorPrefs()) { changes += it }
                try {
                    check(vm.state.first { !it.loading }.error == null)
                    run(vm)
                } finally {
                    vm.viewModelScope.cancel()
                }
            }
            withContext(Dispatchers.Main) {
                open(small.path) { vm ->
                    val old = TextRange(4, 8)
                    vm.text.edit { selection = old }
                    vm.onAction(EditorAction.Configure(20, IndentMode.FOUR))
                    vm.onAction(EditorAction.Configure(20, IndentMode.FOUR))
                    check(changes.size == 1)
                    vm.toggleNumbers()
                    vm.toggleSyntax()
                    vm.toggleCodeBar()
                    check(changes.size == 4 && changes.last() == vm.state.value.prefs)
                    check(vm.text.selection == old && vm.text.text.toString() == original)
                    check(!vm.state.value.canUndo && !vm.state.value.modified)
                }
                open(large.path) { vm ->
                    val state = vm.state.value
                    check(state.readOnly && !state.wrap && state.prefs.textSize == 20)
                    vm.toggleWrap()
                    check(vm.state.value.wrap && changes.last().wrapReadOnly && changes.last().wrap)
                    vm.editCode(CodeTool.INDENT)
                    check(!vm.state.value.modified)
                }
                open(small.path) { vm ->
                    val prefs = vm.state.value.prefs
                    check(!prefs.codeBar && !prefs.showNumbers && !prefs.syntax)
                    vm.toggleWrap()
                    check(!changes.last().wrap && changes.last().wrapReadOnly)
                    vm.editCode(CodeTool.INDENT)
                    check(vm.text.text.toString() == "    " + original)
                    vm.undo()
                    vm.configure(Int.MAX_VALUE, IndentMode.TAB)
                    check(vm.state.value.prefs.textSize == EditorPrefs.MAX_SIZE)
                    vm.editCode(CodeTool.INDENT)
                    check(vm.text.text.toString() == "\t" + original)
                    vm.undo()
                    check(!vm.state.value.modified)
                }
            }
            check(small.readText() == original && large.length() == 2_100_000L)
            println("OK • повторное открытие, независимый перенос в чтении, четыре пробела и табуляция без переписывания файла")
        }
    } finally { root.deleteRecursively() }
}
