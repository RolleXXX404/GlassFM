package app.glassfm.core.designsystem

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import app.glassfm.core.model.FileCategory

/**
 * Палитра Glass FM. Две темы с одной логикой: стекло поверх живого фона из трёх цветных пятен.
 *
 * Тёмная — «ночная лагуна»: глубокий сине-зелёный, стекло светлее фона, акцент — бирюза.
 * Светлая — «утренний туман»: прохладный почти белый, стекло — молочное с мягкой тенью,
 * акценты темнее (контраст текста не ниже 4.3:1 на карточке, основной — 13:1).
 *
 * Цвета категорий в обеих темах одного тона, но в светлой — темнее: на белом им нужен контраст.
 */
@Immutable
class GlassPalette(
    val isDark: Boolean,
    /** Фон под всем. */
    val ink: Color,
    /** Глубже фона: подложка поверх контента. */
    val inkDeep: Color,
    /** Три пятна света на фоне. */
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
    /** Тень под стеклом (видна только в светлой теме). */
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
            ink = Color(0xFF071820),
            inkDeep = Color(0xFF050F15),
            blobA = Color(0x8C3DD6C6),
            blobB = Color(0x737C6CFF),
            blobC = Color(0x4DFFB454),
            panel = Color(0xFF112630),
            glass = Color.White,
            glassBase = 0f,
            glassGain = 1f,
            edgeHi = Color(0xFFFFFFFF),
            edgeLo = Color(0xFFFFFFFF),
            shadow = Color(0x00000000),
            tint = Color.White,
            textHigh = Color(0xF2FFFFFF),
            textMid = Color(0xB8FFFFFF),
            textLow = Color(0x85FFFFFF),
            line = Color(0x26FFFFFF),
            aqua = Color(0xFF3DD6C6),
            onAqua = Color(0xFF04221F),
            violet = Color(0xFF9A8CFF),
            amber = Color(0xFFFFB454),
            danger = Color(0xFFFF7070),
            success = Color(0xFF5ED68F),
            system = Color(0xFF55606B),
            free = Color(0x24FFFFFF),
            folderTop = Color(0xFFFFCB6E),
            folderBottom = Color(0xFFF5A623),
            folderBack = Color(0xFFD98A1E),
            folderEmblem = Color(0xFF8A4B00),
            categories = listOf(
                Color(0xFF3DD6C6), Color(0xFFFF7A59), Color(0xFFB08CFF), Color(0xFF5AA9FF),
                Color(0xFFFFC857), Color(0xFF7DDB8A), Color(0xFF9AA5B1),
            ),
        )

        val Light = GlassPalette(
            isDark = false,
            ink = Color(0xFFEEF3F8),
            inkDeep = Color(0xFFDCE5EE),
            blobA = Color(0x7A6FE0D3),
            blobB = Color(0x66B3A9FF),
            blobC = Color(0x66FFC994),
            panel = Color(0xFFFBFDFE),
            glass = Color.White,
            glassBase = 0.52f,
            glassGain = 1.6f,
            edgeHi = Color(0xFFFFFFFF),
            edgeLo = Color(0xFF0B1A24),
            shadow = Color(0x330B3A55),
            tint = Color(0xFF0B1A24),
            textHigh = Color(0xEB0B1A24),
            textMid = Color(0xA80B1A24),
            textLow = Color(0x940B1A24),
            line = Color(0x1A0B1A24),
            aqua = Color(0xFF08857A),
            onAqua = Color(0xFFFFFFFF),
            violet = Color(0xFF5B4BDB),
            amber = Color(0xFFB26A00),
            danger = Color(0xFFC9302C),
            success = Color(0xFF1A8A4C),
            system = Color(0xFF8A97A3),
            free = Color(0x1A0B1A24),
            folderTop = Color(0xFFFFC94D),
            folderBottom = Color(0xFFF59E0B),
            folderBack = Color(0xFFE08A0B),
            folderEmblem = Color(0xFF8A4B00),
            categories = listOf(
                Color(0xFF0B8F84), Color(0xFFD9481F), Color(0xFF7A4FE0), Color(0xFF1F6FD1),
                Color(0xFFB87D00), Color(0xFF23884A), Color(0xFF5E6B78),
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
}

object Radius {
    val s = 12.dp
    val m = 16.dp
    val l = 20.dp
    val xl = 26.dp
}

object GlassMotion {
    /** Общая «пружина» для всех интерактивных анимаций */
    fun <T> spring() = spring<T>(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)
    fun <T> soft() = spring<T>(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium)
    /** Отзывчивое нажатие: быстро вниз, с лёгкой отдачей назад. */
    fun <T> press() = spring<T>(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)
    /** «Хлопок» значка выбора: заметный перелёт и быстрое успокоение. */
    fun <T> pop() = spring<T>(dampingRatio = 0.42f, stiffness = 520f)
}

/**
 * Тема приложения. Смена темы — круговая волна новой палитры от места последнего касания
 * (см. [ThemeReveal]); на стенде и при первом показе — сразу.
 */
@Composable
fun GlassTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    ThemeReveal(dark) { palette ->
        MaterialTheme(colorScheme = palette.scheme()) {
            CompositionLocalProvider(LocalContentColor provides palette.textHigh, content = content)
        }
    }
}
