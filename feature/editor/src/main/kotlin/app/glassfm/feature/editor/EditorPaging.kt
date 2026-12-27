package app.glassfm.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.Spacing
import kotlin.math.roundToInt

/** Перелистываем после отпускания ползунка. При движении меняются только число и полоса. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorPaging(page: EditorPage, onPage: (Int) -> Unit) {
    val max = page.count - 1
    var preview by remember(page.index, max) { mutableStateOf<Int?>(null) }
    val selected = preview ?: page.index
    val position = selected.toFloat() / max
    val slider = remember(max) { SliderState(position) }
    SideEffect { if (preview == null) slider.value = position }
    val range = if (preview == null && page.last != selected) "${selected + 1}–${page.last + 1}" else (selected + 1).toString()
    val label = "Часть $range из ${page.count}"
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(GlassIcons.Back, "Предыдущая часть", { onPage(page.index - 1) }, enabled = page.index > 0)
        Text(label, color = if (preview != null) GlassColors.Aqua else GlassColors.TextMid,
            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Slider(
            state = slider,
            modifier = Modifier.weight(1f).semantics {
                contentDescription = "Позиция в документе"
                stateDescription = label
            },
            onValueChange = { preview = (it * max).roundToInt().coerceIn(0, max) },
            onValueChangeFinished = {
                preview?.takeIf { it != page.index }?.let(onPage)
                preview = null
            },
            thumb = { Box(Modifier.size(14.dp).background(GlassColors.Aqua, CircleShape)) },
            track = {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(GlassColors.Line)) {
                    Box(Modifier.fillMaxWidth(position).height(4.dp).background(GlassColors.Aqua))
                }
            },
        )
        GlassIconButton(GlassIcons.Forward, "Следующая часть", { onPage(page.last + 1) }, enabled = page.last < max)
    }
}
