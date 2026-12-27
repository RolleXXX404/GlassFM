package app.glassfm.core.designsystem

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Видимая полоса прокрутки помогает заметить скрытые поля и кнопки длинной формы. */
@Composable
private fun Modifier.formScroll(state: ScrollState, gutter: Dp = 0.dp): Modifier = drawWithContent {
    drawContent()
    val range = state.maxValue
    if (range <= 0 || range == Int.MAX_VALUE || size.height < 40.dp.toPx()) return@drawWithContent
    val width = 2.5.dp.toPx()
    val inset = Spacing.s.toPx()
    val track = size.height - 2f * inset
    val height = (track * size.height / (size.height + range)).coerceIn(18.dp.toPx(), track)
    drawRoundRect(
        color = GlassColors.TextMid.copy(alpha = 0.48f),
        topLeft = Offset(size.width + gutter.toPx() - width - 2.dp.toPx(), inset + (track - height) * state.value / range),
        size = Size(width, height),
        cornerRadius = CornerRadius(width),
    )
}.verticalScroll(state)

/**
 * Один владелец прокрутки для всех форм. При открытой клавиатуре в альбомном окне
 * прокручивается и заголовок, чтобы до всех полей и действий можно было добраться.
 */
@Composable
fun GlassDialog(
    title: String,
    onDismiss: () -> Unit,
    confirm: @Composable () -> Unit,
    dismiss: (@Composable () -> Unit)? = null,
    wide: Boolean = false,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(
            Modifier.padding(Spacing.m).widthIn(max = if (wide) 560.dp else 420.dp).fillMaxWidth(),
        ) {
            val scrollAll = maxHeight < 230.dp * LocalDensity.current.fontScale
            val scroll = rememberScrollState()
            val shape = RoundedCornerShape(Radius.xl)
            val inset = if (maxWidth < 360.dp) Spacing.l else Spacing.xl
            Column(
                Modifier.fillMaxWidth().semantics { paneTitle = title }
                    .fadeSlideIn(durationMs = 210, slideDp = 10f)
                    .background(GlassColors.Panel, shape).glass(shape, fill = 0.035f)
                    .then(if (scrollAll) Modifier.formScroll(scroll) else Modifier)
                    .padding(horizontal = inset, vertical = Spacing.l),
            ) {
                Text(
                    title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Spacing.l))
                Column(
                    if (scrollAll) Modifier.fillMaxWidth()
                    else Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 590.dp).formScroll(scroll, gutter = Spacing.s),
                ) { content() }
                Spacer(Modifier.height(Spacing.l))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    dismiss?.invoke()
                    confirm()
                }
            }
        }
    }
}

/** Лист открывается целиком и оставляет кнопку закрытия на виду при прокрутке. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassSheet(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        sheetMaxWidth = 560.dp,
        containerColor = GlassColors.Panel,
        shape = shape,
        dragHandle = null,
    ) {
        CompositionLocalProvider(LocalContentColor provides GlassColors.TextHigh) {
            Column(
                Modifier.fillMaxWidth().semantics { paneTitle = title }.glass(shape, fill = 0.04f)
                    .padding(top = Spacing.s),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(36.dp, 4.dp).background(GlassColors.Line, CircleShape))
                Row(
                    Modifier.fillMaxWidth().padding(start = Spacing.l, top = Spacing.s, end = Spacing.s, bottom = Spacing.s),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    leading?.invoke()
                    Column(Modifier.weight(1f)) {
                        Text(
                            title, Modifier.semantics { heading() },
                            style = if (subtitle == null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle != null) Text(
                            subtitle, fontSize = 13.sp, color = GlassColors.TextMid,
                            maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                        )
                    }
                    GlassIconButton(GlassIcons.Close, "Закрыть", onDismiss)
                }
                HorizontalDivider(color = GlassColors.Line)
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).formScroll(rememberScrollState())
                        .padding(horizontal = Spacing.l, vertical = Spacing.m),
                    content = content,
                )
            }
        }
    }
}

/** Действие в листе. Строка занимает всю ширину. */
@Composable
fun SheetAction(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector,
    hint: String? = null,
    danger: Boolean = false,
) {
    val shape = RoundedCornerShape(Radius.m)
    Row(
        Modifier.fillMaxWidth().focusRing(shape).clip(shape).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 50.dp).padding(horizontal = Spacing.s, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(21.dp), tint = if (danger) GlassColors.Danger else GlassColors.TextMid)
        Text(
            text, Modifier.weight(1f), fontSize = 15.sp,
            color = if (danger) GlassColors.Danger else GlassColors.TextHigh,
        )
        if (hint != null) Text(hint, fontSize = 12.sp, color = GlassColors.TextLow)
    }
}

/** Сохраняет таймер, очередь и озвучивание SnackbarHost. При крупном шрифте действие уходит на вторую строку. */
@Composable
fun GlassSnackbarHost(
    host: SnackbarHostState,
    modifier: Modifier = Modifier,
    palette: GlassPalette = GlassColors.palette,
) {
    SnackbarHost(host, modifier) { data ->
        val shape = RoundedCornerShape(Radius.l)
        val action = data.visuals.actionLabel
        BoxWithConstraints(
            Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s).widthIn(max = 536.dp).fillMaxWidth()
                .background(palette.panel, shape).glass(shape, fill = 0.06f, glow = true, palette = palette)
                // Закрываем от нажатий файлы под сообщением. Кнопки внутри остаются активны.
                .pointerInput(Unit) {},
        ) {
            val stack = action != null && maxWidth < 348.dp * LocalDensity.current.fontScale && maxHeight >= 128.dp
            Column(Modifier.fillMaxWidth().padding(start = Spacing.l, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        data.visuals.message, Modifier.weight(1f).padding(vertical = Spacing.xs),
                        fontSize = 14.sp, lineHeight = 19.sp, color = palette.textHigh, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                    if (!stack && action != null) DialogButton(action, data::performAction, tint = palette.aqua)
                    GlassIconButton(GlassIcons.Close, "Закрыть сообщение", data::dismiss, tint = palette.textMid)
                }
                if (stack) Box(Modifier.align(Alignment.End)) {
                    DialogButton(action, data::performAction, tint = palette.aqua)
                }
            }
        }
    }
}
