package app.glassfm.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Первый запуск. На телевизорах без нужного экрана настроек доступ можно проверить повторно. */
@Composable
fun StorageAccessScreen(packageName: String, noSettings: Boolean, onOpenSettings: () -> Unit, onRecheck: () -> Unit) {
    val button = remember { FocusRequester() }
    if (LocalRemoteNav.current) LaunchedEffect(noSettings) { button.requestFocus() }
    Box(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth()
                .fadeSlideIn().glass(RoundedCornerShape(Radius.xxl), scrim = 0.24f, glow = true)
                .padding(Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.l),
        ) {
            FolderArt(108.dp, Modifier.floating(amplitude = 3f), emblem = GlassIcons.Shield)
            Text(
                "Доступ к файлам", Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            )
            Text(
                if (noSettings) "На устройстве нет нужного раздела настроек. Подключитесь с компьютера через ADB и выполните команду."
                else "Чтобы работать с папками в памяти устройства, на SD-карте и флешках, разрешите Glass FM доступ ко всем файлам.",
                textAlign = TextAlign.Center, fontSize = 15.sp, lineHeight = 21.sp, color = GlassColors.TextMid,
            )
            if (noSettings) {
                SelectionContainer {
                    Text(
                        "adb shell appops set --uid $packageName MANAGE_EXTERNAL_STORAGE allow",
                        Modifier.mutedCard().padding(Spacing.m), fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                    )
                }
            }
            Button(
                if (noSettings) onRecheck else onOpenSettings,
                Modifier.fillMaxWidth().focusRequester(button).focusRing(CircleShape, GlassColors.TextHigh),
            ) {
                Text(if (noSettings) "Проверить снова" else "Открыть настройки", Modifier.padding(vertical = Spacing.xs), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
