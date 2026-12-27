package app.glassfm.core.designsystem

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.model.ViewMode

/** Единый заголовок экрана. Меняется только текст, фокус на кнопках сохраняется. */
@Composable
fun ScreenHeading(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    fileTitle: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val tight = maxWidth < 396.dp || LocalDensity.current.fontScale > 1.15f
        val titleSize = when {
            tight && fileTitle -> 16.sp
            tight -> 18.sp
            else -> 21.sp
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .padding(horizontal = if (tight) Spacing.m else Spacing.l, vertical = Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (tight) Spacing.xs else Spacing.s),
        ) {
            if (leading != null) Box(Modifier.glass(CircleShape, fill = 0.13f), contentAlignment = Alignment.Center) { leading() }
            Column(Modifier.weight(1f).padding(horizontal = Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                AnimatedContent(
                    title,
                    transitionSpec = {
                        (fadeIn(tween(160)) + slideInVertically(tween(210)) { it / 3 }) togetherWith
                            (fadeOut(tween(90)) + slideOutVertically(tween(135)) { -it / 3 })
                    },
                    label = "title",
                ) { text ->
                    Text(
                        text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                        fontSize = titleSize, lineHeight = titleSize * 1.16f,
                        maxLines = if (tight && !fileTitle) 2 else 1,
                        overflow = if (fileTitle) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
                    )
                }
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (actions != null) {
                Row(Modifier.glass(CircleShape, fill = 0.13f), verticalAlignment = Alignment.CenterVertically, content = actions)
            }
        }
    }
}

@Composable
fun BackHeading(
    title: String, onBack: () -> Unit, subtitle: String? = null, fileTitle: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
) = ScreenHeading(
    title, subtitle = subtitle, fileTitle = fileTitle,
    leading = { GlassIconButton(GlassIcons.Back, "Назад", onBack) }, actions = actions,
)

@Composable
fun ToolbarDivider() {
    Box(Modifier.padding(horizontal = Spacing.xs).width(1.dp).height(22.dp).background(GlassColors.Line))
}

val ViewMode.icon get() = when (this) {
    ViewMode.LIST -> GlassIcons.List
    ViewMode.COMPACT -> GlassIcons.Rows
    ViewMode.GRID -> GlassIcons.Grid
}

/** Выбор вида в настройках и листе сортировки. */
@Composable
fun ModePicker(selected: ViewMode, onSelect: (ViewMode) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        val withIcons = maxWidth >= 338.dp * scale
        Row(
            Modifier.fillMaxWidth().selectableGroup()
                .background(GlassColors.Tint.copy(alpha = 0.05f), RoundedCornerShape(Radius.xl))
                .padding(Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
        ) {
            ViewMode.entries.forEach { mode ->
                val onClick = { onSelect(mode) }
                if (this@BoxWithConstraints.maxWidth < 270.dp * scale) {
                    GlassIconButton(mode.icon, mode.label, onClick, Modifier.weight(1f), active = selected == mode)
                } else {
                    GlassChip(mode.label, selected == mode, onClick, Modifier.weight(if (mode == ViewMode.COMPACT) 1.22f else 1f), icon = if (withIcons) mode.icon else null)
                }
            }
        }
    }
}
