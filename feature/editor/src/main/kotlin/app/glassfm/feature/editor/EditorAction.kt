package app.glassfm.feature.editor

import app.glassfm.core.model.IndentMode

sealed interface EditorAction {
    data object Retry : EditorAction
    data object Back : EditorAction
    data object Save : EditorAction
    data class Answer(val prompt: EditorPrompt, val reply: EditorReply) : EditorAction
    data object ToggleWrap : EditorAction
    data object ToggleNumbers : EditorAction
    data object ToggleSyntax : EditorAction
    data object ToggleCodeBar : EditorAction
    data class Configure(val size: Int, val indent: IndentMode) : EditorAction
    data class Code(val tool: CodeTool) : EditorAction
    data object OpenOutline : EditorAction
    data class GoToEntry(val outline: OutlineState, val index: Int) : EditorAction
    data class Jump(val line: Int, val column: Int) : EditorAction
    data object ToggleFind : EditorAction
    data object ToggleReplace : EditorAction
    data object ReplaceNext : EditorAction
    data object ReplaceAll : EditorAction
    data class Options(val options: MatchOptions) : EditorAction
    data class Replacement(val value: String) : EditorAction
    data class Page(val index: Int) : EditorAction
    class LargeInput(val part: Int, val original: String, val value: String?, val cursor: Int) : EditorAction
    data object Undo : EditorAction
    data object Redo : EditorAction
    data class Find(val query: String) : EditorAction
    data class FindNext(val backward: Boolean) : EditorAction
}

fun EditorViewModel.onAction(a: EditorAction) {
    when (a) {
        EditorAction.Back -> requestClose()
        EditorAction.Retry -> retry()
        EditorAction.Save -> save()
        is EditorAction.Answer -> answer(a.prompt, a.reply)
        EditorAction.ToggleWrap -> toggleWrap()
        EditorAction.ToggleNumbers -> toggleNumbers()
        EditorAction.ToggleSyntax -> toggleSyntax()
        EditorAction.ToggleCodeBar -> toggleCodeBar()
        is EditorAction.Configure -> configure(a.size, a.indent)
        is EditorAction.Code -> editCode(a.tool)
        EditorAction.OpenOutline -> openOutline()
        is EditorAction.GoToEntry -> goToEntry(a.outline, a.index)
        is EditorAction.Jump -> jump(a.line, a.column)
        is EditorAction.Page -> goToPage(a.index)
        is EditorAction.LargeInput -> insertLarge(a)
        EditorAction.Undo -> undo()
        EditorAction.Redo -> redo()
        EditorAction.ToggleFind -> toggleFind()
        EditorAction.ToggleReplace -> toggleReplace()
        is EditorAction.Options -> setOptions(a.options)
        is EditorAction.Replacement -> setReplacement(a.value)
        EditorAction.ReplaceNext -> replaceNext()
        EditorAction.ReplaceAll -> replaceAll()
        is EditorAction.Find -> setFind(a.query)
        is EditorAction.FindNext -> findNext(a.backward)
    }
}
