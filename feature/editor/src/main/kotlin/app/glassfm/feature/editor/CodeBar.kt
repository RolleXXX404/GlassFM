package app.glassfm.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.focusRing

private fun tools(language: CodeLanguage) = buildList {
    when (language) {
        CodeLanguage.HTML, CodeLanguage.XML -> {
            add(CodeTool.ANGLES)
            add(CodeTool.END_TAG)
            add(CodeTool.QUOTES)
            add(CodeTool.EQUALS)
        }
        CodeLanguage.JSON -> {
            add(CodeTool.QUOTES)
            add(CodeTool.COLON)
            add(CodeTool.BRACES)
            add(CodeTool.SQUARE)
        }
        else -> {
            add(CodeTool.PARENS)
            add(CodeTool.BRACES)
            add(CodeTool.SQUARE)
            add(CodeTool.QUOTES)
        }
    }
    add(CodeTool.INDENT)
    add(CodeTool.OUTDENT)
    add(CodeTool.DUPLICATE)
    if (language != CodeLanguage.JSON) {
        add(CodeTool.COMMENT)
        add(CodeTool.SINGLE_QUOTES)
        add(CodeTool.SLASH)
        add(CodeTool.COLON)
        add(CodeTool.SEMICOLON)
        for (extra in listOf(CodeTool.PARENS, CodeTool.BRACES, CodeTool.SQUARE, CodeTool.EQUALS)) {
            if (extra !in this) add(extra)
        }
    }
}

@Composable
internal fun CodeBar(language: CodeLanguage, enabled: Boolean, run: (CodeTool) -> Unit) {
    val items = remember(language) { tools(language) }
    val focus = if (LocalRemoteNav.current) remember(items) { List(items.size) { FocusRequester() } } else null
    val shape = RoundedCornerShape(Radius.s)
    HorizontalDivider(color = GlassColors.Line)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((index, tool) in items.withIndex()) {
            val accent = tool == CodeTool.INDENT || tool == CodeTool.OUTDENT || tool == CodeTool.DUPLICATE
            val color = when {
                !enabled -> GlassColors.TextLow
                accent -> GlassColors.Aqua
                else -> GlassColors.TextHigh
            }
            // Прокручиваемый ряд иначе может забрать стрелку себе, оставив фокус на прежней команде.
            val nav = if (focus == null) Modifier else Modifier.focusRequester(focus[index]).onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val next = when (it.key) {
                    Key.DirectionRight -> index + 1
                    Key.DirectionLeft -> index - 1
                    else -> return@onPreviewKeyEvent false
                }
                focus.getOrNull(next)?.requestFocus() == true
            }
            Box(
                nav.sizeIn(minWidth = 48.dp, minHeight = 48.dp).focusRing(shape).clip(shape)
                    .semantics { contentDescription = tool.description }
                    .clickable(enabled = enabled, role = Role.Button) { run(tool) }
                    .padding(Spacing.xs),
                contentAlignment = Alignment.Center,
            ) {
                val key = Modifier.background(GlassColors.Tint.copy(alpha = 0.065f), shape)
                    .sizeIn(minWidth = 40.dp, minHeight = 34.dp).padding(horizontal = Spacing.xs)
                Box(key, contentAlignment = Alignment.Center) {
                    if (tool == CodeTool.DUPLICATE) Icon(GlassIcons.Copy, null, tint = color)
                    else Text(
                        when {
                            tool != CodeTool.COMMENT -> tool.label
                            language == CodeLanguage.HTML || language == CodeLanguage.XML || language == CodeLanguage.MARKDOWN -> "<!--"
                            language == CodeLanguage.PYTHON || language == CodeLanguage.SHELL -> "#"
                            language == CodeLanguage.SQL -> "--"
                            language == CodeLanguage.CSS -> "/*"
                            else -> "//"
                        },
                        color = color, fontSize = if (accent) 13.sp else 15.sp, maxLines = 1,
                        fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}
