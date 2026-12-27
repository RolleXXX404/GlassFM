package app.glassfm.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassSheet
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.model.Location
import app.glassfm.core.model.ReviewKind

internal val ReviewKind.icon: ImageVector
    get() = when (this) {
        ReviewKind.LARGE -> GlassIcons.Drive
        ReviewKind.DOWNLOADS -> GlassIcons.Download
        ReviewKind.SCREENSHOTS -> GlassIcons.Image
    }

@Composable
internal fun StorageReviewSheet(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    fun close() = onAction(WsAction.DismissDialog)
    GlassSheet(
        title = "Освободить место",
        onDismiss = ::close,
        leading = { Icon(GlassIcons.Sparkles, null, tint = GlassColors.Aqua) },
    ) {
        Text(
            "Откройте подборку и выберите файлы. Ничего не удаляется автоматически.",
            Modifier.padding(start = Spacing.s, end = Spacing.s, bottom = Spacing.m),
            color = GlassColors.TextMid, fontSize = 14.sp, lineHeight = 19.sp,
        )
        val first = remember { FocusRequester() }
        val remote = LocalRemoteNav.current
        if (remote) LaunchedEffect(Unit) { first.requestFocus() }
        val focus = LocalFocusManager.current
        Column(Modifier.onPreviewKeyEvent { event ->
            if (!remote) return@onPreviewKeyEvent false
            val direction = when (event.key) {
                Key.DirectionDown -> FocusDirection.Down
                Key.DirectionUp -> FocusDirection.Up
                else -> return@onPreviewKeyEvent false
            }
            if (event.type == KeyEventType.KeyDown) focus.moveFocus(direction)
            true
        }) {
            for (kind in ReviewKind.entries) {
                val color = when (kind) {
                    ReviewKind.LARGE -> GlassColors.Aqua
                    ReviewKind.DOWNLOADS -> GlassColors.Amber
                    ReviewKind.SCREENSHOTS -> GlassColors.Violet
                }
                val modifier = if (kind == ReviewKind.LARGE) Modifier.focusRequester(first) else Modifier
                ReviewRow(kind.icon, color, kind.label, kind.hint, modifier) {
                    close()
                    onAction(WsAction.Open(Location.Review(kind)))
                }
            }
            ui.duplicateRoot?.let { root ->
                ReviewRow(GlassIcons.Copy, GlassColors.Success, "Дубликаты", "Сравнить в «${folderLabel(root, ui.roots)}» и подпапках") {
                    onAction(WsAction.FindDuplicates(root))
                }
            }
        }
    }
}

@Composable
private fun ReviewRow(icon: ImageVector, color: Color, title: String, hint: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radius.l)
    Row(
        modifier.fillMaxWidth().focusRing(shape).clip(shape).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.s, vertical = Spacing.m),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).background(color.copy(alpha = 0.13f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(24.dp), tint = color)
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = GlassColors.TextHigh)
            Text(hint, fontSize = 13.sp, color = GlassColors.TextMid)
        }
        Icon(GlassIcons.Chevron, null, Modifier.size(18.dp), tint = GlassColors.TextLow)
    }
}
