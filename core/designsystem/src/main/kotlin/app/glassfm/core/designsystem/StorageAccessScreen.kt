package app.glassfm.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.model.StorageAccess
import app.glassfm.core.model.StoragePage

/** На ТВ все действия идут одной колонкой, фокус начинает с основного действия. */
@Composable
fun StorageAccessScreen(
    access: StorageAccess,
    appName: String,
    opened: StoragePage?,
    unavailable: Boolean,
    onOpen: (StoragePage) -> Unit,
    onRecheck: () -> Unit,
    onLimited: () -> Unit,
    storageLabel: String? = null,
) {
    val tv = access.television
    BoxWithConstraints(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        val wide = tv && maxWidth >= 560.dp
        val compact = wide && maxWidth < 720.dp
        val card = Modifier.widthIn(max = if (wide) 812.dp else 440.dp).fillMaxWidth()
            .fadeSlideIn().glass(RoundedCornerShape(Radius.xxl), scrim = 0.24f, glow = true)
            .padding(if (compact) Spacing.l else if (wide) Spacing.xxl else Spacing.xl)
        val actions: @Composable () -> Unit = {
            // BoxWithConstraints создаёт дочерние элементы только при измерении. Запрашиваем
            // фокус в той же композиции, что и кнопка, когда она уже прикреплена.
            val first = remember { FocusRequester() }
            if (tv) LaunchedEffect(unavailable) { first.requestFocus() }
            val focus = LocalFocusManager.current
            val arrows = if (!tv) Modifier else Modifier.onPreviewKeyEvent { event ->
                val direction = when (event.key) {
                    Key.DirectionDown -> FocusDirection.Down
                    Key.DirectionUp -> FocusDirection.Up
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) focus.moveFocus(direction)
                true
            }
            Column(arrows, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Button(
                    { onOpen(access.preferred) },
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRequester(first).focusRing(CircleShape, GlassColors.TextHigh),
                ) {
                    Text(
                        if (access.legacyTv) "Настройки приложения" else "Открыть настройки",
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    )
                }
                if (tv || opened != null || unavailable) {
                    val apps = access.legacyTv || opened == StoragePage.APP_DETAILS
                    OutlinedButton(
                        { onOpen(if (apps) StoragePage.APPLICATIONS else StoragePage.APP_DETAILS) },
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(CircleShape),
                        border = BorderStroke(1.dp, GlassColors.Line),
                    ) {
                        Text(if (apps) "Все приложения" else "Настройки приложения", color = GlassColors.TextHigh)
                    }
                    TextButton(onRecheck, Modifier.fillMaxWidth().focusRing(CircleShape)) {
                        Text("Проверить доступ", color = GlassColors.Aqua)
                    }
                }
                if (tv) {
                    TextButton(onLimited, Modifier.fillMaxWidth().focusRing(CircleShape)) {
                        Text(
                            if (access.legacyTv) "Медиа и сеть" else "Папка Glass FM и сеть",
                            color = GlassColors.TextMid,
                        )
                    }
                }
            }
        }
        if (wide) {
            Row(card, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) Spacing.l else Spacing.xxl)) {
                AccessGuide(access, appName, opened, unavailable, storageLabel, Modifier.weight(1.35f), compact)
                Box(Modifier.weight(1f)) { actions() }
            }
        } else {
            Column(card, verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
                AccessGuide(access, appName, opened, unavailable, storageLabel, Modifier.fillMaxWidth())
                actions()
            }
        }
    }
}

@Composable
private fun AccessGuide(
    access: StorageAccess, appName: String, opened: StoragePage?, unavailable: Boolean, storageLabel: String?,
    modifier: Modifier, compact: Boolean = false,
) {
    val tv = access.television
    val manual = unavailable || opened == StoragePage.APPLICATIONS || opened == StoragePage.SETTINGS
    val align = if (tv) TextAlign.Start else TextAlign.Center
    Column(
        modifier,
        horizontalAlignment = if (tv) Alignment.Start else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) Spacing.s else Spacing.m),
    ) {
        if (!compact) FolderArt(if (tv) 68.dp else 100.dp, Modifier.floating(amplitude = 3f), emblem = GlassIcons.Shield)
        Text(
            "Доступ к файлам", Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall, textAlign = align,
        )
        val reason = when {
            unavailable -> "Настройки не открылись. Откройте «Приложения» в настройках устройства и выберите $appName."
            access.canReadMedia -> "Медиа доступны. Для управления файлами и папками нужен полный доступ."
            tv -> "Чтобы работать с файлами в памяти телевизора и на флешках, разрешите $appName доступ ко всем файлам."
            else -> "Чтобы работать с папками в памяти устройства, на SD-карте и флешках, разрешите $appName доступ ко всем файлам."
        }
        Text(reason, textAlign = align, fontSize = 15.sp, lineHeight = 21.sp, color = GlassColors.TextMid)
        if (access.legacyTv && opened != StoragePage.APP_FILES && opened != StoragePage.ALL_FILES) {
            GuideStep(1, if (manual && !unavailable) "Выберите $appName → «Разрешения»" else "Откройте «Разрешения»")
            GuideStep(2, "Выберите «${storageLabel ?: "Файлы и медиаконтент"}»")
            GuideStep(3, "Нажмите «Разрешить в любом режиме»")
        } else if (tv || manual) {
            GuideStep(1, "Откройте «Доступ ко всем файлам»")
            GuideStep(2, "Включите доступ для $appName")
        }
        if (tv) {
            Text("Подтвердите и нажмите «Назад» на пульте.", fontSize = 14.sp, color = GlassColors.TextMid)
        }
    }
}

@Composable
private fun GuideStep(number: Int, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).background(GlassColors.Aqua.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
            Text(number.toString(), color = GlassColors.Aqua, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Text(label, color = GlassColors.TextHigh, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    }
}
