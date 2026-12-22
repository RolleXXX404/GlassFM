package app.glassfm.feature.browser

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.glassfm.core.designsystem.FocusRingIndication
import app.glassfm.core.designsystem.LocalKeyRepeat

/**
 * «OK» пульта (и Enter): короткое нажатие или удержание. Пока клавиша зажата, система повторяет KeyDown,
 * и первый повтор приходит только после таймаута долгого нажатия — он и означает удержание.
 * Часам не верим: события могут прийти пачкой, а повтор Android шлёт сам (автоповтор ядра он отключает).
 */
internal class HoldKey {
    private var down = false
    private var held = false

    /**
     * Нажатие или его повтор; [repeat] — номер повтора от системы (0 — само нажатие), null — неизвестен.
     * true — пора выполнить действие удержания (один раз).
     */
    fun down(repeat: Int? = null): Boolean {
        val first = if (repeat != null) repeat == 0 else !down
        if (first) {
            down = true
            held = false
            return false
        }
        // Повторы нажатия, начатого на другом элементе (фокус пришёл сюда, пока «OK» зажата), — не наши.
        if (!down || held) return false
        held = true
        return true
    }

    /** Отпускание. true — это было короткое нажатие. */
    fun up(): Boolean {
        val short = down && !held
        reset()
        return short
    }

    /** Фокус ушёл, пока клавиша зажата: отпускание придёт уже не сюда. */
    fun reset() {
        down = false
        held = false
    }
}

/**
 * Жесты элемента списка:
 *  • 1 тап   -> [onTap] СРАЗУ (выделение без задержки);
 *  • 2 тапа  -> [onDoubleTap] (открыть) — второй тап в пределах [doubleTapWindowMs];
 *  • долгое  -> [onLongPress] (множественный выбор);
 *  • правая кнопка мыши -> [onSecondary] (меню, как в Dolphin и Проводнике).
 *
 * С пульта ТВ элемент получает фокус (кольцо — [FocusRingIndication]):
 *  • «OK» -> то, что открывает элемент: [onDoubleTap], если двойное касание включено, иначе [onTap]
 *    (в режиме выбора двойное выключено — «OK» отмечает);
 *  • удержание «OK» -> [onLongPress];  клавиша «Меню» -> [onSecondary].
 *
 * Почему не detectTapGestures(onDoubleTap = ...): при заданном onDoubleTap Compose откладывает
 * onTap до истечения окна двойного тапа (~300 мс) и выделение «залипает». Здесь окно считаем сами.
 */
@Composable
fun Modifier.itemGestures(
    doubleTapEnabled: Boolean,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
    onSecondary: () -> Unit,
    doubleTapWindowMs: Long = 300L,
    /** Палец на элементе (true) и отпущен (false) — для отклика нажатием. */
    onPress: ((Boolean) -> Unit)? = null,
    fileActions: Boolean = false,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val tap by rememberUpdatedState(onTap)
    val double by rememberUpdatedState(onDoubleTap)
    val long by rememberUpdatedState(onLongPress)
    val secondary by rememberUpdatedState(onSecondary)
    val press by rememberUpdatedState(onPress)
    val lastTapAt = remember { longArrayOf(0L) }
    // Режим выбора выключает двойной тап, выход включает его снова: старую метку тапа сбрасываем,
    // иначе одинарный тап в течение 300 мс после смены режима ложно распознается как двойной.
    LaunchedEffect(doubleTapEnabled) { lastTapAt[0] = 0L }
    val ok = remember { HoldKey() }
    val repeatOf = LocalKeyRepeat.current
    val focusSource = remember { MutableInteractionSource() }

    return this
        .semantics(mergeDescendants = true) {
            role = Role.Button
            onClick(label = if (fileActions && doubleTapEnabled) "Открыть" else null) {
                if (doubleTapEnabled) double() else tap()
                true
            }
            if (fileActions) {
                onLongClick("Выбрать") { long(); true }
                customActions = listOf(CustomAccessibilityAction("Действия") { secondary(); true })
            } else if (onLongPress !== onTap) {
                onLongClick("Действия") { long(); true }
            }
        }
        .onFocusChanged { if (!it.isFocused) ok.reset() }
        .onKeyEvent { e ->
            when (e.key) {
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                    when (e.type) {
                        KeyEventType.KeyDown -> if (ok.down(repeatOf(e))) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            long()
                        }
                        KeyEventType.KeyUp -> if (ok.up()) { if (doubleTapEnabled) double() else tap() }
                    }
                    true
                }
                Key.Menu -> {
                    if (e.type == KeyEventType.KeyUp) secondary()
                    true
                }
                else -> false
            }
        }
        .focusable(interactionSource = focusSource)
        .indication(focusSource, FocusRingIndication)
        .pointerInput(Unit) {
            awaitEachGesture {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    secondary()
                }
            }
        }
        .pointerInput(doubleTapEnabled, doubleTapWindowMs) {
            detectTapGestures(
                onPress = {
                    press?.invoke(true)
                    try {
                        tryAwaitRelease()
                    } finally {
                        press?.invoke(false)
                    }
                },
                onLongPress = {
                    lastTapAt[0] = 0L
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    long()
                },
                onTap = {
                    val now = System.nanoTime() / 1_000_000L
                    if (doubleTapEnabled && lastTapAt[0] != 0L && now - lastTapAt[0] in 0L..doubleTapWindowMs) {
                        lastTapAt[0] = 0L
                        double()
                    } else {
                        lastTapAt[0] = now
                        tap()
                    }
                },
            )
        }
}

/**
 * Свайп вправо от левого края = «назад». Не перехватывает события (наблюдает в Initial-проходе),
 * поэтому тапы и свайпы по элементам под краем продолжают работать.
 */
fun Modifier.edgeSwipeBack(onBack: () -> Unit): Modifier = pointerInput(Unit) {
    val edge = 24.dp.toPx()
    val threshold = 96.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.position.x > edge) return@awaitEachGesture
        var dx = 0f
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            dx += change.positionChange().x
            if (dx > threshold) {
                onBack()
                break
            }
        }
    }
}
