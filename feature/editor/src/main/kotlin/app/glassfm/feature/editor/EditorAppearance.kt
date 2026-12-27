package app.glassfm.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassDialog
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.RadioRow
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.model.EditorPrefs
import app.glassfm.core.model.IndentMode

@Composable
internal fun EditorAppearance(prefs: EditorPrefs, dismiss: () -> Unit, apply: (EditorAction.Configure) -> Unit) {
    var size by remember { mutableIntStateOf(prefs.textSize) }
    var mode by remember { mutableStateOf(prefs.indent) }
    GlassDialog(
        title = "Шрифт и отступы", onDismiss = dismiss,
        dismiss = { DialogButton("Отмена", dismiss) },
        confirm = { DialogButton("Применить", { apply(EditorAction.Configure(size, mode)) }, accent = true) },
    ) {
        val focus = remember { FocusRequester() }
        val larger = size < EditorPrefs.MAX_SIZE
        if (LocalRemoteNav.current) LaunchedEffect(Unit) { focus.requestFocus() }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text("Размер текста", fontSize = 14.sp, color = GlassColors.TextMid)
            Row(
                Modifier.fillMaxWidth().background(GlassColors.Tint.copy(alpha = 0.065f), RoundedCornerShape(Radius.m)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val initial = remember { larger }
                Box(if (!initial) Modifier.focusRequester(focus) else Modifier) {
                    DialogButton("A−", { size-- }, enabled = size > EditorPrefs.MIN_SIZE)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text("Аа $size", color = GlassColors.Aqua, fontSize = size.sp, fontFamily = FontFamily.Monospace,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics {
                            contentDescription = "Размер текста $size"
                        })
                }
                Box(if (initial) Modifier.focusRequester(focus) else Modifier) {
                    DialogButton("A+", { size++ }, enabled = larger)
                }
            }
            Text("Отступ в коде", Modifier.padding(top = Spacing.s), fontSize = 14.sp, color = GlassColors.TextMid)
            Column {
                for (choice in IndentMode.entries) RadioRow(choice.label, choice == mode, { mode = choice })
            }
            Text("Отступ применяется к новым правкам. Текст в файле останется прежним.", fontSize = 13.sp, color = GlassColors.TextMid)
        }
    }
}
