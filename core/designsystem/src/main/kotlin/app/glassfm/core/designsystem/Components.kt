package app.glassfm.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SecureTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Область нажатия 48 dp. Источник взаимодействий общий для жеста и анимации. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalContentColor.current,
    active: Boolean = false,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val hovered by interactions.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            active -> GlassColors.Aqua.copy(alpha = 0.16f)
            enabled && hovered -> GlassColors.Tint.copy(alpha = 0.09f)
            else -> Color.Transparent
        },
        GlassMotion.soft(), label = "button",
    )
    val color = when {
        !enabled -> tint.copy(alpha = 0.38f)
        active -> GlassColors.Aqua
        else -> tint
    }
    Box(
        modifier.size(48.dp)
            .focusRing(CircleShape)
            .clip(CircleShape)
            .background(bg)
            .then(if (active) Modifier.semantics { selected = true } else Modifier)
            .clickable(enabled = enabled, role = Role.Button, interactionSource = interactions, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, Modifier.size(23.dp).pressScale(pressed, 0.16f).hoverScale(hovered && enabled), tint = color)
    }
}

/** Действие панели с подписью под значком. */
@Composable
fun ActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = GlassColors.TextHigh,
    enabled: Boolean = true,
    active: Boolean = false,
    description: String = label,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val shape = RoundedCornerShape(Radius.m)
    val c = if (enabled) tint else tint.copy(alpha = tint.alpha * 0.78f)
    val bg by animateColorAsState(if (active) GlassColors.Aqua.copy(alpha = 0.14f) else Color.Transparent, GlassMotion.soft(), label = "action")
    Column(
        modifier.focusRing(shape).clip(shape).background(bg)
            .then(if (description != label) Modifier.semantics { contentDescription = description } else Modifier)
            .clickable(enabled = enabled, role = Role.Button, interactionSource = interactions, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = Spacing.xxs, vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterVertically),
    ) {
        Icon(icon, null, Modifier.size(23.dp).pressScale(pressed, 0.15f), tint = c)
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GlassChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val bg by animateColorAsState(
        if (selected) GlassColors.Aqua else GlassColors.Tint.copy(alpha = 0.065f),
        GlassMotion.soft(), label = "chip",
    )
    val ink = if (selected) GlassColors.OnAccent else GlassColors.TextHigh
    Row(
        modifier.focusRing(CircleShape).clip(CircleShape).background(bg)
            .selectable(selected, role = Role.Button, onClick = onClick)
            .heightIn(min = 38.dp)
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(17.dp), tint = ink)
            Spacer(Modifier.width(Spacing.xs))
        }
        Text(label, fontSize = 13.sp, color = ink, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Счётчик может расти вместе со шрифтом. */
@Composable
fun GlassBadge(count: Int, modifier: Modifier = Modifier, color: Color = GlassColors.Aqua, size: Dp = 20.dp) {
    if (count <= 0) return
    Box(
        modifier.widthIn(min = size).heightIn(min = size).clip(CircleShape).background(color).padding(horizontal = Spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 99) "99+" else count.toString(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = GlassColors.OnAccent, maxLines = 1)
    }
}

/** Меню на непрозрачной панели. */
@Composable
fun GlassMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier.border(1.dp, GlassColors.Line, RoundedCornerShape(Radius.l)),
        offset = offset,
        shape = RoundedCornerShape(Radius.l),
        containerColor = GlassColors.Panel,
        content = content,
    )
}

@Composable
fun GlassMenuItem(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    checked: Boolean? = null,
    hint: String? = null,
    danger: Boolean = false,
) {
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text,
                    Modifier.weight(1f),
                    fontSize = 15.sp,
                    color = if (danger) GlassColors.Danger else Color.Unspecified,
                )
                if (hint != null) {
                    Spacer(Modifier.width(Spacing.l))
                    Text(hint, fontSize = 12.sp, color = GlassColors.TextLow)
                }
            }
        },
        onClick = onClick,
        modifier = Modifier.focusRing(RoundedCornerShape(Radius.s))
            .then(if (checked != null) Modifier.semantics { selected = checked } else Modifier),
        enabled = enabled,
        leadingIcon = icon?.let { { Icon(it, null, Modifier.size(20.dp), tint = if (danger) GlassColors.Danger else GlassColors.TextMid) } },
        trailingIcon = checked?.let { { if (it) Icon(GlassIcons.Done, null, Modifier.size(18.dp), tint = GlassColors.Aqua) } },
        colors = MenuDefaults.itemColors(textColor = GlassColors.TextHigh, disabledTextColor = GlassColors.TextLow),
    )
}

@Composable
fun MenuDivider() = HorizontalDivider(Modifier.padding(vertical = Spacing.xs), color = GlassColors.Line)

/** Тонкий разделитель секции с подписью слева. */
@Composable
fun SectionDivider(text: String?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (text != null) {
            Text(
                text.uppercase(),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp,
                color = GlassColors.TextLow,
                modifier = Modifier.padding(end = Spacing.s),
            )
        }
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(GlassColors.Line),
        )
    }
}

@Composable
fun DialogButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    danger: Boolean = false,
    accent: Boolean = false,
    tint: Color = GlassColors.TextHigh,
) {
    val background = when {
        danger -> GlassColors.Danger.copy(alpha = 0.12f)
        accent -> GlassColors.Aqua
        else -> Color.Transparent
    }
    TextButton(
        onClick = onClick,
        modifier = Modifier.focusRing(CircleShape, if (accent) GlassColors.TextHigh else GlassColors.Aqua),
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = Spacing.l, vertical = Spacing.s),
        colors = ButtonDefaults.textButtonColors(
            containerColor = background,
            contentColor = when {
                danger -> GlassColors.Danger
                accent -> GlassColors.OnAccent
                else -> tint
            },
            disabledContainerColor = GlassColors.Tint.copy(alpha = 0.065f),
            disabledContentColor = GlassColors.TextLow,
        ),
    ) {
        Text(text, fontWeight = if (accent || danger) FontWeight.SemiBold else FontWeight.Medium)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(start = Spacing.xs, top = Spacing.m, bottom = Spacing.s),
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        color = GlassColors.TextMid,
    )
}

@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    isError: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    transparent: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    label: String? = null,
) {
    val interactions = remember { MutableInteractionSource() }
    TextField(
        interactionSource = interactions,
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fieldBorder(interactions, isError, transparent),
        singleLine = singleLine,
        isError = isError,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        label = label?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        placeholder = placeholder?.let { { Text(it, color = GlassColors.TextLow, maxLines = if (singleLine) 1 else 2, overflow = TextOverflow.Ellipsis) } },
        leadingIcon = leading,
        trailingIcon = trailing,
        shape = RoundedCornerShape(Radius.m),
        colors = fieldColors(transparent),
    )
}

/** Вариант, сохраняющий выделение и позицию курсора при переименовании. */
@Composable
fun GlassTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val interactions = remember { MutableInteractionSource() }
    TextField(
        interactionSource = interactions,
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fieldBorder(interactions, isError, transparent = false),
        singleLine = true,
        isError = isError,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        leadingIcon = leading,
        shape = RoundedCornerShape(Radius.m),
        colors = fieldColors(transparent = false),
    )
}

@Composable
private fun Modifier.fieldBorder(interactions: MutableInteractionSource, isError: Boolean, transparent: Boolean): Modifier {
    val focused by interactions.collectIsFocusedAsState()
    val shape = RoundedCornerShape(Radius.m)
    val edge by animateColorAsState(when {
        isError -> GlassColors.Danger
        transparent -> Color.Transparent
        focused -> GlassColors.Aqua
        else -> GlassColors.Line
    }, GlassMotion.soft(), label = "field")
    return border(if (focused) 1.5.dp else 1.dp, edge, shape)
}

@Composable
private fun fieldColors(transparent: Boolean) = TextFieldDefaults.colors(
    focusedContainerColor = if (transparent) Color.Transparent else GlassColors.Tint.copy(alpha = 0.07f),
    unfocusedContainerColor = if (transparent) Color.Transparent else GlassColors.Tint.copy(alpha = 0.05f),
    errorContainerColor = GlassColors.Danger.copy(alpha = 0.08f),
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    errorIndicatorColor = Color.Transparent,
    focusedLabelColor = GlassColors.Aqua,
    unfocusedLabelColor = GlassColors.TextMid,
    cursorColor = GlassColors.Aqua,
    focusedTextColor = GlassColors.TextHigh,
    unfocusedTextColor = GlassColors.TextHigh,
)

/** Поле пароля: точки вместо букв; «глаз» показывает введённое, чтобы проверить опечатку. */
@Composable
fun GlassPasswordField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String = "Пароль",
    label: String? = null,
) {
    // Потеря фокуса окном и смена записи возвращают маску. Секрет не сохраняем в Bundle.
    var visible by remember(state, LocalWindowInfo.current.isWindowFocused) { mutableStateOf(false) }
    val interactions = remember { MutableInteractionSource() }
    SecureTextField(
        state = state,
        interactionSource = interactions,
        modifier = modifier.fieldBorder(interactions, isError = false, transparent = false),
        label = label?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        placeholder = { Text(placeholder, color = GlassColors.TextLow, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        shape = RoundedCornerShape(Radius.m),
        colors = fieldColors(transparent = false),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            GlassIconButton(
                if (visible) GlassIcons.EyeOff else GlassIcons.Eye,
                if (visible) "Скрыть пароль" else "Показать пароль",
                { visible = !visible },
                tint = GlassColors.TextMid,
            )
        },
    )
}

/** Строка с переключателем — для настроек и диалогов. Весь ряд кликабельный. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .focusRing(RoundedCornerShape(Radius.s))
            .clip(RoundedCornerShape(Radius.s))
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 52.dp)
            .padding(vertical = Spacing.s, horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = if (enabled) GlassColors.TextHigh else GlassColors.TextMid)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = GlassColors.TextMid)
        }
        Spacer(Modifier.width(Spacing.m))
        Switch(
            enabled = enabled,
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = GlassColors.Aqua,
                checkedThumbColor = GlassColors.OnAccent,
                uncheckedTrackColor = GlassColors.Tint.copy(alpha = 0.08f),
                uncheckedThumbColor = GlassColors.TextMid,
                uncheckedBorderColor = GlassColors.TextLow,
            ),
        )
    }
}

@Composable
fun CheckRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .focusRing(RoundedCornerShape(Radius.s))
            .clip(RoundedCornerShape(Radius.s))
            .toggleable(checked, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = 48.dp)
            .padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, null, Modifier.padding(end = Spacing.m), colors = CheckboxDefaults.colors(checkedColor = GlassColors.Aqua, checkmarkColor = GlassColors.OnAccent, uncheckedColor = GlassColors.TextMid))
        Text(title, fontSize = 14.sp)
    }
}

@Composable
fun RadioRow(title: String, selected: Boolean, onClick: () -> Unit, subtitle: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .focusRing(RoundedCornerShape(Radius.s))
            .clip(RoundedCornerShape(Radius.s))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null, Modifier.padding(end = Spacing.m), colors = RadioButtonDefaults.colors(selectedColor = GlassColors.Aqua, unselectedColor = GlassColors.TextMid))
        Column {
            Text(title, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = GlassColors.TextMid)
        }
    }
}

/** Бегущая полоса при неизвестном объёме, точная доля при известном. */
@Composable
fun ThinProgress(fraction: Float?, modifier: Modifier = Modifier, color: Color = GlassColors.Aqua) {
    val progress = fraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val moving = if (progress == null) {
        rememberInfiniteTransition(label = "progress").animateFloat(
            -0.32f, 1f, infiniteRepeatable(tween(1150, easing = LinearEasing)), label = "run",
        )
    } else null
    val track = GlassColors.Tint.copy(alpha = 0.12f)
    Box(
        modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
            .then(if (progress == null) Modifier.progressSemantics() else Modifier.progressSemantics(progress))
            .drawBehind {
                drawRect(track)
                val start = moving?.value ?: 0f
                val length = progress ?: 0.32f
                if (length > 0f) {
                    val left = size.width * start
                    val end = size.width * (start + length)
                    val inset = minOf(size.height / 2f, (end - left) / 2f)
                    drawLine(color, Offset(left + inset, center.y), Offset(end - inset, center.y), size.height, StrokeCap.Round)
                }
            },
    )
}

@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = GlassColors.TextHigh) {
    BoxWithConstraints(modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
        if (maxWidth < 260.dp * LocalDensity.current.fontScale) {
            Column {
                Text(label, fontSize = 12.sp, color = GlassColors.TextMid)
                Text(value, fontSize = 14.sp, color = valueColor)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(label, Modifier.weight(0.37f), fontSize = 13.sp, color = GlassColors.TextMid)
                Text(value, Modifier.weight(0.63f), fontSize = 13.sp, color = valueColor)
            }
        }
    }
}

/** Ряд кнопок слева направо. */
@Composable
fun ButtonRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically, content = content)
}
