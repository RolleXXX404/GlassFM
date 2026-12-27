package harness

import androidx.lifecycle.viewModelScope
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.feature.editor.EditorEvent
import app.glassfm.feature.editor.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files

/** Сохранение из модели через настоящий локальный Vfs, без доступа к файлам пользователя. */
internal fun editorSaveChecks() = runBlocking {
    val tmp = Files.createTempDirectory("glassfm-editor-").toFile()
    try {
        withTimeout(30_000) {
            val file = File(tmp, "old.txt")
            val cp1251 = Charset.forName("windows-1251")
            val original = "Заметки\r\n".toByteArray(cp1251)
            file.writeBytes(original)
            val vfs = LocalVfs()
            val vm = withContext(Dispatchers.Main) { EditorViewModel(VfsResolver { vfs }, file.absolutePath) }
            try {
                check(vm.state.first { !it.loading }.error == null)
                withContext(Dispatchers.Main) {
                    vm.text.edit { append("Дописано 🌅") }
                    vm.save(thenClose = true)
                }
                check(vm.state.first { !it.saving }.askUtf8)
                check(file.readBytes().contentEquals(original))
                withContext(Dispatchers.Main) {
                    vm.overwrite()
                    check(vm.state.value.askUtf8)
                    vm.dismissAsk()
                    vm.saveUtf8()
                    check(!vm.state.value.saving)
                    vm.save(thenClose = true)
                }
                check(vm.state.first { !it.saving }.askUtf8)
                file.writeText("Другая редакция")
                withContext(Dispatchers.Main) { vm.saveUtf8() }
                check(vm.state.first { !it.saving }.changedOnDisk)
                check(file.readText() == "Другая редакция")
                withContext(Dispatchers.Main) {
                    vm.saveUtf8()
                    check(!vm.state.value.saving)
                    vm.overwrite()
                }
                val state = vm.state.first { !it.saving }
                check(!state.askUtf8 && !state.changedOnDisk && state.format?.charset == "UTF-8")
                check(file.readText() == "Заметки\r\nДописано 🌅") { file.readText() }
                check(vm.events.first() == EditorEvent.Message("Сохранено"))
                check(vm.events.first() == EditorEvent.Close)
                check(tmp.list()!!.size == 1)
                println("OK • отмена смены кодировки, внешняя правка и сохранение в UTF-8 с переносами CRLF")
            } finally {
                vm.viewModelScope.cancel()
            }
        }
    } finally {
        tmp.deleteRecursively()
    }
}
