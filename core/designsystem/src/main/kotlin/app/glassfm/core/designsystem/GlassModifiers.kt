package app.glassfm.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Стеклянная панель: полупрозрачная градиентная заливка и кромка с бликом сверху.
 * В тёмной теме — светлое стекло без тени; в светлой — молочное, плотнее, с мягкой цветной тенью
 * (иначе белая карточка на светлом фоне не отделяется).
 * [scrim] подкладывает подложку цвета фона — для панелей поверх контента (нижняя панель действий).
 */
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(20.dp),
    fill: Float = 0.10f,
    border: Float = 0.26f,
    scrim: Float = 0f,
): Modifier {
    val p = GlassColors.palette
    val top = (p.glassBase + (fill + 0.07f) * p.glassGain).coerceIn(0f, 1f)
    val bottom = (p.glassBase * 0.8f + fill * 0.4f * p.glassGain).coerceIn(0f, 1f)
    val elevated = if (p.shadow.alpha > 0f) this.shadow(if (fill > 0.12f) 10.dp else 5.dp, shape, clip = false, ambientColor = p.shadow, spotColor = p.shadow) else this
    return elevated
        .clip(shape)
        .background(p.inkDeep.copy(alpha = scrim))
        .background(Brush.linearGradient(listOf(p.glass.copy(alpha = top), p.glass.copy(alpha = bottom))))
        .border(
            1.dp,
            Brush.linearGradient(
                listOf(
                    p.edgeHi.copy(alpha = if (p.isDark) border else 0.9f),
                    p.edgeLo.copy(alpha = if (p.isDark) border * 0.15f else 0.06f + border * 0.12f),
                ),
            ),
            shape,
        )
}

/** Выделенная (активная) панель: кромка цвета акцента. */
fun Modifier.accentBorder(shape: Shape, active: Boolean): Modifier =
    if (!active) this else this.border(1.5.dp, GlassColors.Aqua.copy(alpha = 0.7f), shape)
