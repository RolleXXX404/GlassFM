package app.glassfm.feature.browser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.model.FoundServer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * «Найти в сети»: радар, по которому бежит луч, пока идёт поиск, — найденные серверы
 * загораются на нём точками и вспыхивают, когда луч проходит над ними; ниже — карточки с
 * тем, что на сервере отвечает. Нажатие на службу — диалог подключения с готовыми полями.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscoverSheet(ui: DiscoverUi, onAction: (WsAction) -> Unit) {
    ModalBottomSheet(onDismissRequest = { onAction(WsAction.DismissDialog) }, containerColor = GlassColors.Panel) {
        Column(
            Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.xl).navigationBarsPadding().verticalScroll(rememberScrollState()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Radar(ui.found, scanning = ui.scanning, Modifier.size(112.dp))
                Spacer(Modifier.width(Spacing.l))
                Column(Modifier.weight(1f)) {
                    Text("Поиск в сети", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    ui.network?.let { Text(it, fontSize = 13.sp, color = GlassColors.TextMid) }
                    Spacer(Modifier.height(Spacing.xs))
                    AnimatedContent(status(ui), transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "status") { text ->
                        Text(text, fontSize = 13.sp, color = if (ui.error != null) GlassColors.Danger else GlassColors.Aqua)
                    }
                }
            }
            Spacer(Modifier.height(Spacing.m))
            when {
                ui.needsPermission -> Notice(
                    "Чтобы видеть компьютеры и NAS в вашей сети, Glass FM нужно разрешение «Устройства поблизости» — " +
                        "Android 17 спрашивает его у всех приложений, которые ходят в локальную сеть.",
                )
                ui.error != null && ui.found.isEmpty() -> Notice(ui.error)
                ui.found.isEmpty() && !ui.scanning -> Notice(
                    "Никто не ответил. На компьютере включите общий доступ к папкам (SMB), SSH или FTP; " +
                        "у NAS — службу файлов. Не пускать могут брандмауэр и VPN на телефоне (он часто уводит в туннель и локальную сеть).",
                )
                ui.found.isEmpty() -> Notice("Спрашиваю mDNS и проверяю адреса сети: SMB, SFTP, FTP, WebDAV…")
            }
            ui.found.forEachIndexed { i, server -> ServerCard(server, i, onAction) }
            Spacer(Modifier.height(Spacing.s))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                DialogButton("Ввести вручную", { onAction(WsAction.AddServer) })
                when {
                    ui.needsPermission -> DialogButton("Разрешить", { onAction(WsAction.DiscoverServers) }, accent = true)
                    !ui.scanning -> DialogButton("Искать снова", { onAction(WsAction.DiscoverServers) }, accent = true)
                }
            }
        }
    }
}

private fun status(ui: DiscoverUi): String = when {
    ui.needsPermission -> "Нужно разрешение"
    ui.error != null -> "Не удалось"
    ui.scanning -> "Ищу… ${(ui.progress * 100).toInt()}%" + if (ui.found.isNotEmpty()) " · найдено: ${ui.found.size}" else ""
    ui.found.isEmpty() -> "Ничего не найдено"
    else -> "Готово · найдено: ${ui.found.size}"
}

@Composable
private fun Notice(text: String) {
    Text(text, Modifier.padding(vertical = Spacing.s), fontSize = 14.sp, color = GlassColors.TextMid)
}

@Composable
private fun ServerCard(server: FoundServer, index: Int, onAction: (WsAction) -> Unit) {
    // Новая карточка выезжает и проявляется; та же (дополненная) — остаётся на месте.
    val shown = remember(server.address) { Animatable(0f) }
    LaunchedEffect(server.address) {
        kotlinx.coroutines.delay(40L * (index % 4))
        shown.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 260f))
    }
    Column(
        Modifier
            .padding(vertical = Spacing.xs)
            .graphicsLayerIn(shown.value)
            .fillMaxWidth()
            .glass(RoundedCornerShape(18.dp), fill = 0.08f)
            .padding(Spacing.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (server.isSelf) GlassIcons.Phone else GlassIcons.Server, null, Modifier.size(26.dp), tint = GlassColors.Aqua)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(server.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(server.address, server.name?.takeIf { server.isSelf }).joinToString(" · ")
                Text(sub, fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(Spacing.s))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            server.services.forEach { s ->
                GlassChip(s.label + (s.detail?.let { " · $it" } ?: ""), selected = false, onClick = { onAction(WsAction.ConnectFound(server, s)) })
            }
        }
    }
}

/** Проявление карточки: снизу вверх, из прозрачности, чуть увеличиваясь. */
private fun Modifier.graphicsLayerIn(t: Float): Modifier = this.then(
    Modifier.graphicsLayer {
        alpha = t.coerceIn(0f, 1f)
        translationY = (1f - t) * 28.dp.toPx()
        val s = 0.94f + 0.06f * t
        scaleX = s
        scaleY = s
    },
)

/**
 * Радар: кольца, расходящаяся волна, вращающийся луч с хвостом и точки найденных. Место
 * точки — от адреса (одно и то же при каждом поиске), яркость — от того, давно ли над ней
 * прошёл луч.
 */
@Composable
private fun Radar(found: List<FoundServer>, scanning: Boolean, modifier: Modifier) {
    val accent = GlassColors.Aqua
    val blip = GlassColors.Violet
    val ring = GlassColors.TextLow
    val transition = rememberInfiniteTransition(label = "radar")
    val sweep by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "sweep")
    val wave by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "wave")
    // Поиск кончился — луч гаснет, точки остаются гореть ровно.
    val beam by animateFloatAsState(if (scanning) 1f else 0f, tween(700), label = "beam")
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(112.dp)) {
            val r = size.minDimension / 2f
            val c = center
            for (k in 1..3) drawCircle(ring.copy(alpha = 0.35f), r * k / 3f, c, style = Stroke(1.dp.toPx()))
            drawLine(ring.copy(alpha = 0.22f), Offset(c.x - r, c.y), Offset(c.x + r, c.y), 1.dp.toPx())
            drawLine(ring.copy(alpha = 0.22f), Offset(c.x, c.y - r), Offset(c.x, c.y + r), 1.dp.toPx())
            if (beam > 0f) {
                drawCircle(accent.copy(alpha = 0.35f * (1f - wave) * beam), r * wave, c, style = Stroke(2.dp.toPx()))
                rotate(sweep, c) {
                    drawCircle(
                        Brush.sweepGradient(
                            0f to Color.Transparent,
                            0.80f to Color.Transparent,
                            0.995f to accent.copy(alpha = 0.42f * beam),
                            1f to Color.Transparent,
                            center = c,
                        ),
                        r,
                        c,
                    )
                    drawLine(accent.copy(alpha = 0.9f * beam), c, Offset(c.x + r, c.y), 2.dp.toPx())
                }
            }
            for (s in found) {
                // Последний октет адреса через «золотой угол»: соседние адреса расходятся по кругу.
                val n = s.address.substringAfterLast('.').toIntOrNull() ?: (s.address.hashCode() and 0xFF)
                val angle = (n * 137.508f) % 360f
                val dist = 0.4f + ((n * 0.618034f) % 1f) * 0.48f
                val rad = angle * PI.toFloat() / 180f
                val p = Offset(c.x + cos(rad) * r * dist, c.y + sin(rad) * r * dist)
                // Сколько градусов назад над точкой прошёл луч: только что — ярко.
                val behind = ((sweep - angle) % 360f + 360f) % 360f
                val flash = if (beam > 0f) (1f - behind / 300f).coerceIn(0f, 1f) * beam else 0f
                val glow = 0.35f + 0.65f * maxOf(flash, 1f - beam)
                drawCircle(blip.copy(alpha = 0.22f * glow), 9.dp.toPx() * (0.8f + 0.4f * flash), p)
                drawCircle(blip.copy(alpha = glow), 3.6.dp.toPx(), p)
            }
            drawCircle(accent, 4.dp.toPx(), c)
            drawCircle(accent.copy(alpha = 0.25f), 8.dp.toPx(), c)
            if (abs(beam) < 0.001f && found.isEmpty()) drawCircle(ring.copy(alpha = 0.4f), r, c, style = Stroke(1.5.dp.toPx()))
        }
    }
}
