package app.glassfm.core.designsystem

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.model.FileCategory

/** Палитра стекла, фонового света и материалов значков. */
@Immutable
class GlassPalette(
    val isDark: Boolean,
    /** Фон под всем. */
    val ink: Color,
    /** Глубже фона: подложка поверх контента. */
    val inkDeep: Color,
    /** Холодный свет в стекле, дальний план и отражение. */
    val blobA: Color,
    val blobB: Color,
    val blobC: Color,
    /** Непрозрачные листы, меню, диалоги. */
    val panel: Color,
    /** Стекло: цвет и сила заливки (в светлой — молочное и плотное). */
    val glass: Color,
    val glassBase: Float,
    val glassGain: Float,
    /** Кромка стекла: блик сверху и тень снизу. */
    val edgeHi: Color,
    val edgeLo: Color,
    /** Цвет тени поднятой панели. */
    val shadow: Color,
    /** Контрастная подкраска: светлая на тёмном, тёмная на светлом (поля, дорожки, чипы). */
    val tint: Color,
    val textHigh: Color,
    val textMid: Color,
    val textLow: Color,
    val line: Color,
    val aqua: Color,
    val onAqua: Color,
    val violet: Color,
    val amber: Color,
    val danger: Color,
    val success: Color,
    val system: Color,
    val free: Color,
    val folderTop: Color,
    val folderBottom: Color,
    val folderBack: Color,
    val folderEmblem: Color,
    /** По порядку [FileCategory]. */
    val categories: List<Color>,
) {
    companion object {
        val Dark = GlassPalette(
            isDark = true,
            ink = Color(0xFF0B192D),
            inkDeep = Color(0xFF060E1C),
            blobA = Color(0xA2118FA1),
            blobB = Color(0x995078E8),
            blobC = Color(0x805A54C1),
            panel = Color(0xFF132337),
            glass = Color(0xFFD5F0FF),
            glassBase = 0.018f,
            glassGain = 0.91f,
            edgeHi = Color(0xFFF3FDFF),
            edgeLo = Color(0xFFB1DCFF),
            shadow = Color(0x52000819),
            tint = Color(0xFFE8F5FF),
            textHigh = Color(0xFFF5FAFF),
            textMid = Color(0xFFC3D3E6),
            textLow = Color(0xFFA6BCD4),
            line = Color(0x22D2E9FF),
            aqua = Color(0xFF68EFDF),
            onAqua = Color(0xFF062F36),
            violet = Color(0xFFC4B2FF),
            amber = Color(0xFFFFCD79),
            danger = Color(0xFFFF949E),
            success = Color(0xFF7DE8A2),
            system = Color(0xFF8193AE),
            free = Color(0x28B6CEE9),
            folderTop = Color(0xFF92F3FF),
            folderBottom = Color(0xFF378DFF),
            folderBack = Color(0xFF3276DD),
            folderEmblem = Color(0xFF065391),
            categories = listOf(
                Color(0xFF68EFDF), Color(0xFFFF938E), Color(0xFFC3A7FF), Color(0xFF7DBBFF),
                Color(0xFFFFC66E), Color(0xFF80E3AB), Color(0xFFB4C7DB),
            ),
        )

        val Light = GlassPalette(
            isDark = false,
            ink = Color(0xFFEAF4FF),
            inkDeep = Color(0xFFDBE8F8),
            blobA = Color(0x9266E4D9),
            blobB = Color(0x8D84B2FF),
            blobC = Color(0x73AB9FF3),
            panel = Color(0xFFF9FCFF),
            glass = Color.White,
            glassBase = 0.42f,
            glassGain = 1.68f,
            edgeHi = Color.White,
            edgeLo = Color(0xFF7B9DC1),
            shadow = Color(0x311F5883),
            tint = Color(0xFF0C2D4D),
            textHigh = Color(0xFF0C2238),
            textMid = Color(0xFF405972),
            textLow = Color(0xFF53687D),
            line = Color(0x2212355A),
            aqua = Color(0xFF006D69),
            onAqua = Color.White,
            violet = Color(0xFF6540C1),
            amber = Color(0xFF945400),
            danger = Color(0xFFB52340),
            success = Color(0xFF137445),
            system = Color(0xFF758AA6),
            free = Color(0x201D4269),
            folderTop = Color(0xFF66E4FC),
            folderBottom = Color(0xFF2176F4),
            folderBack = Color(0xFF2D62C4),
            folderEmblem = Color(0xFF083F80),
            categories = listOf(
                Color(0xFF00746D), Color(0xFFBD3D37), Color(0xFF6F40C1), Color(0xFF155EB4),
                Color(0xFF975500), Color(0xFF0B733D), Color(0xFF4D6177),
            ),
        )

        /** Промежуточная палитра — для плавного перехода между темами. */
        fun lerp(a: GlassPalette, b: GlassPalette, t: Float): GlassPalette = when {
            t <= 0f -> a
            t >= 1f -> b
            else -> GlassPalette(
                isDark = if (t < 0.5f) a.isDark else b.isDark,
                ink = lerp(a.ink, b.ink, t),
                inkDeep = lerp(a.inkDeep, b.inkDeep, t),
                blobA = lerp(a.blobA, b.blobA, t),
                blobB = lerp(a.blobB, b.blobB, t),
                blobC = lerp(a.blobC, b.blobC, t),
                panel = lerp(a.panel, b.panel, t),
                glass = lerp(a.glass, b.glass, t),
                glassBase = a.glassBase + (b.glassBase - a.glassBase) * t,
                glassGain = a.glassGain + (b.glassGain - a.glassGain) * t,
                edgeHi = lerp(a.edgeHi, b.edgeHi, t),
                edgeLo = lerp(a.edgeLo, b.edgeLo, t),
                shadow = lerp(a.shadow, b.shadow, t),
                tint = lerp(a.tint, b.tint, t),
                textHigh = lerp(a.textHigh, b.textHigh, t),
                textMid = lerp(a.textMid, b.textMid, t),
                textLow = lerp(a.textLow, b.textLow, t),
                line = lerp(a.line, b.line, t),
                aqua = lerp(a.aqua, b.aqua, t),
                onAqua = lerp(a.onAqua, b.onAqua, t),
                violet = lerp(a.violet, b.violet, t),
                amber = lerp(a.amber, b.amber, t),
                danger = lerp(a.danger, b.danger, t),
                success = lerp(a.success, b.success, t),
                system = lerp(a.system, b.system, t),
                free = lerp(a.free, b.free, t),
                folderTop = lerp(a.folderTop, b.folderTop, t),
                folderBottom = lerp(a.folderBottom, b.folderBottom, t),
                folderBack = lerp(a.folderBack, b.folderBack, t),
                folderEmblem = lerp(a.folderEmblem, b.folderEmblem, t),
                categories = a.categories.zip(b.categories) { x, y -> lerp(x, y, t) },
            )
        }
    }

    fun scheme(): ColorScheme {
        val base = if (isDark) darkColorScheme() else lightColorScheme()
        return base.copy(
            primary = aqua,
            onPrimary = onAqua,
            primaryContainer = aqua.copy(alpha = 0.15f),
            onPrimaryContainer = textHigh,
            secondary = violet,
            tertiary = amber,
            background = Color.Transparent,
            surface = Color.Transparent,
            surfaceContainer = panel,
            surfaceContainerHigh = panel,
            surfaceContainerHighest = panel,
            surfaceContainerLow = panel,
            onSurface = textHigh,
            onSurfaceVariant = textMid,
            onBackground = textHigh,
            outline = line,
            outlineVariant = line,
            inverseSurface = textHigh,
            inverseOnSurface = ink,
            inversePrimary = if (isDark) Light.aqua else Dark.aqua,
            error = danger,
        )
    }
}

/**
 * Токены цвета. Читаются из текущей палитры — состояния снимков Compose: всё, что их читает
 * (композиция, раскладка, рисование), перерисуется при смене темы само.
 */
object GlassColors {
    var palette: GlassPalette by mutableStateOf(GlassPalette.Dark)
        internal set

    val isDark: Boolean get() = palette.isDark
    val Ink: Color get() = palette.ink
    val InkDeep: Color get() = palette.inkDeep
    /** Непрозрачная подложка листов и диалогов: стекло поверх стекла читается плохо. */
    val Panel: Color get() = palette.panel
    val Aqua: Color get() = palette.aqua
    /** Текст и значки на акценте (галочка выбора, кнопка). */
    val OnAccent: Color get() = palette.onAqua
    val Amber: Color get() = palette.amber
    val Violet: Color get() = palette.violet
    val Danger: Color get() = palette.danger
    /** Сцена просмотра фото и видео — тёмная в обеих темах: так снимки выглядят вернее. */
    val Stage: Color get() = Color(0xFF05080A)
    /** Текст и значки на сцене просмотра. */
    val OnStage: Color get() = Color(0xFFF1F5F7)
    val Success: Color get() = palette.success
    val TextHigh: Color get() = palette.textHigh
    val TextMid: Color get() = palette.textMid
    val TextLow: Color get() = palette.textLow
    val Line: Color get() = palette.line
    /** Контрастная подкраска с прозрачностью: поля ввода, дорожки, чипы. */
    val Tint: Color get() = palette.tint
    /** Занятое не пользователем (система, недоступное): серее категорий, но заметнее свободного. */
    val System: Color get() = palette.system
    /** Свободное место на диаграммах. */
    val Free: Color get() = palette.free

    fun category(c: FileCategory): Color = palette.categories[c.ordinal]
}

/** Отступы: только отсюда, чтобы ритм был одинаковым на всех экранах. */
object Spacing {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

object Radius {
    val s = 12.dp
    val m = 16.dp
    val l = 20.dp
    val xl = 26.dp
    val xxl = 32.dp
}

object GlassMotion {
    /** Общая «пружина» для всех интерактивных анимаций */
    fun <T> spring() = spring<T>(dampingRatio = 0.82f, stiffness = 460f)
    fun <T> soft() = spring<T>(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium)
    /** Отзывчивое нажатие: быстро вниз, с лёгкой отдачей назад. */
    fun <T> press() = spring<T>(dampingRatio = 0.7f, stiffness = 1150f)
    /** «Хлопок» значка выбора: заметный перелёт и быстрое успокоение. */
    fun <T> pop() = spring<T>(dampingRatio = 0.58f, stiffness = 650f)
}

// Без фиксированной высоты у базового стиля. Подписи 12 sp не наследуют строку в 24 sp.
private val GlassTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
)

/**
 * Тема приложения. Смена темы — круговая волна новой палитры от места последнего касания
 * (см. [ThemeReveal]); на стенде и при первом показе — сразу.
 */
@Composable
fun GlassTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    ThemeReveal(dark) { palette ->
        MaterialTheme(colorScheme = palette.scheme(), typography = GlassTypography) {
            CompositionLocalProvider(LocalContentColor provides palette.textHigh, content = content)
        }
    }
}
