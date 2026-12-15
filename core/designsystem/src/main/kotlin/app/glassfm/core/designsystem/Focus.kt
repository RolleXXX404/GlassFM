package app.glassfm.core.designsystem

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Фокус с пульта ТВ и клавиатуры: кольцо цвета акцента вокруг элемента в фокусе. Касание фокус
 * не ставит, поэтому на телефоне кольца нет; ripple нажатия остаётся за Material.
 *
 *  • [focusRing] — для clickable и компонентов Material (IconButton, TextButton…);
 *  • [FocusRingIndication] — для элементов со своими жестами (focusable + indication, см. itemGestures);
 *  • [LocalRemoteNav] — ТВ: фокус сам встаёт на список, «Места» — панелью, корень экрана фокус не берёт;
 *  • [LocalKeyRepeat] — номер автоповтора клавиши: отличить удержание от нового нажатия.
 */
val LocalRemoteNav = staticCompositionLocalOf { false }

/** Номер автоповтора KeyEvent: 0 — само нажатие, 1+ — клавиша зажата; null — платформа не сообщает (стенд). */
val LocalKeyRepeat = staticCompositionLocalOf<(KeyEvent) -> Int?> { { null } }

private val RingWidth = 2.5.dp
private val RingShape = RoundedCornerShape(Radius.l)

/**
 * Кольцо фокуса вокруг элемента: следит за фокусом ближайшей фокус-цели после себя в цепочке.
 * [color] — для элементов цвета акцента (кнопка «Играть»), где бирюзовое кольцо не видно.
 */
@Composable
fun Modifier.focusRing(shape: Shape = RingShape, color: Color = GlassColors.Aqua): Modifier {
    var focused by remember { mutableStateOf(false) }
    // Ширину читает только отрисовка: анимация кольца не перекомпоновывает экран вокруг.
    val width = animateDpAsState(if (focused) RingWidth else 0.dp, GlassMotion.soft(), label = "focusRing")
    return onFocusChanged { focused = it.hasFocus }
        .drawWithContent {
            drawContent()
            val w = width.value.toPx()
            if (w > 0f) drawRing(shape, color, w)
        }
}

/**
 * Индикация «только кольцо» для `Modifier.indication`. Ripple не рисует: у таких элементов нажатие
 * своё (проседание карточки), а ripple темы здесь лишний. Скругление — как у карточек; у мелких
 * элементов форма сама сводится к пилюле.
 */
object FocusRingIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = RingNode(interactionSource)

    override fun equals(other: Any?) = other === this

    override fun hashCode() = System.identityHashCode(this)

    private class RingNode(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
        private var focused = false

        override fun onAttach() {
            coroutineScope.launch {
                val focuses = ArrayList<FocusInteraction.Focus>()
                source.interactions.collect { interaction ->
                    when (interaction) {
                        is FocusInteraction.Focus -> focuses += interaction
                        is FocusInteraction.Unfocus -> focuses -= interaction.focus
                    }
                    val now = focuses.isNotEmpty()
                    if (now != focused) {
                        focused = now
                        invalidateDraw()
                    }
                }
            }
        }

        override fun onDetach() {
            focused = false
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (focused) drawRing(RingShape, GlassColors.Aqua, RingWidth.toPx())
        }
    }
}

/** Обводка по форме [shape] внутри границ элемента: отступ на половину толщины, чтобы не обрезалась. */
private fun DrawScope.drawRing(shape: Shape, color: Color, width: Float) {
    val outline = shape.createOutline(Size(size.width - width, size.height - width), layoutDirection, this)
    translate(width / 2, width / 2) { drawOutline(outline, color, style = Stroke(width)) }
}
