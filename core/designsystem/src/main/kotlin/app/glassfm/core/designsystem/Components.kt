package app.glassfm.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties

/** Кнопка-значок: касание 44 dp, сам значок 22 dp. */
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
    val bg by animateColorAsState(if (active) GlassColors.Aqua.copy(alpha = 0.18f) else Color.Transparent, GlassMotion.soft(), label = "btn")
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.focusRing(CircleShape).size(44.dp),
        colors = IconButtonDefaults.iconButtonColors(containerColor = bg, disabledContentColor = GlassColors.TextLow),
    ) {
        Icon(icon, contentDescription, Modifier.size(22.dp), tint = if (enabled) (if (active) GlassColors.Aqua else tint) else GlassColors.TextLow)
    }
}

/** Кнопка панели действий: значок над подписью. */
@Composable
fun ActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = GlassColors.TextHigh,
    enabled: Boolean = true,
) {
    Column(
        modifier
            .focusRing(RoundedCornerShape(Radius.s))
            .clip(RoundedCornerShape(Radius.s))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = Spacing.s, vertical = Spacing.xs)
            .heightIn(min = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val c = if (enabled) tint else GlassColors.TextLow
        Icon(icon, null, Modifier.size(22.dp), tint = c)
        Text(label, fontSize = 11.sp, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    val bg by animateColorAsState(if (selected) GlassColors.Aqua.copy(alpha = 0.22f) else GlassColors.Tint.copy(alpha = 0.06f), GlassMotion.soft(), label = "chip")
    Row(
        modifier
            .focusRing(RoundedCornerShape(50))
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.m, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(16.dp), tint = if (selected) GlassColors.Aqua else GlassColors.TextMid)
            Spacer(Modifier.width(Spacing.xs))
        }
        Text(label, fontSize = 13.sp, color = if (selected) GlassColors.Aqua else GlassColors.TextHigh, maxLines = 1)
    }
}

/** Меню на непрозрачной панели. */
@Composable
fun GlassMenu(expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier = Modifier, offset: DpOffset = DpOffset(0.dp, 0.dp), content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier,
        offset = offset,
        shape = RoundedCornerShape(Radius.m),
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
                Text(text, Modifier.weight(1f), color = if (danger) GlassColors.Danger else Color.Unspecified)
                if (hint != null) {
                    Spacer(Modifier.width(Spacing.l))
                    Text(hint, fontSize = 12.sp, color = GlassColors.TextLow)
                }
            }
        },
        onClick = onClick,
        modifier = Modifier.focusRing(RoundedCornerShape(Radius.s)),
        enabled = enabled,
        leadingIcon = icon?.let { { Icon(it, null, Modifier.size(20.dp), tint = if (danger) GlassColors.Danger else GlassColors.TextMid) } },
        trailingIcon = checked?.let { { if (it) Icon(GlassIcons.Done, null, Modifier.size(18.dp), tint = GlassColors.Aqua) } },
        colors = MenuDefaults.itemColors(textColor = GlassColors.TextHigh, disabledTextColor = GlassColors.TextLow),
    )
}

@Composable
fun MenuDivider() = HorizontalDivider(Modifier.padding(vertical = Spacing.xs), color = GlassColors.Line)

/** Диалог на непрозрачной панели; [wide] — шире стандартного (свойства, переименование группы). */
@Composable
fun GlassDialog(
    title: String,
    onDismiss: () -> Unit,
    confirm: @Composable () -> Unit,
    dismiss: (@Composable () -> Unit)? = null,
    wide: Boolean = false,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GlassColors.Panel,
        titleContentColor = GlassColors.TextHigh,
        textContentColor = GlassColors.TextHigh,
        shape = RoundedCornerShape(Radius.xl),
        title = { Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = content,
        confirmButton = confirm,
        dismissButton = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = !wide),
        modifier = if (wide) Modifier.padding(horizontal = Spacing.l).fillMaxWidth() else Modifier,
    )
}

@Composable
fun DialogButton(text: String, onClick: () -> Unit, enabled: Boolean = true, danger: Boolean = false, accent: Boolean = false) {
    TextButton(onClick = onClick, modifier = Modifier.focusRing(RoundedCornerShape(50)), enabled = enabled) {
        Text(
            text,
            color = when {
                !enabled -> GlassColors.TextLow
                danger -> GlassColors.Danger
                accent -> GlassColors.Aqua
                else -> GlassColors.TextHigh
            },
            fontWeight = if (accent || danger) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier.padding(start = Spacing.xs, top = Spacing.m, bottom = Spacing.xs),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        color = GlassColors.TextLow,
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
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = singleLine,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        placeholder = placeholder?.let { { Text(it, color = GlassColors.TextLow) } },
        leadingIcon = leading,
        trailingIcon = trailing,
        shape = RoundedCornerShape(Radius.s),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = if (transparent) Color.Transparent else GlassColors.Tint.copy(alpha = 0.07f),
            unfocusedContainerColor = if (transparent) Color.Transparent else GlassColors.Tint.copy(alpha = 0.05f),
            errorContainerColor = GlassColors.Danger.copy(alpha = 0.08f),
            focusedIndicatorColor = if (transparent) Color.Transparent else GlassColors.Aqua,
            unfocusedIndicatorColor = Color.Transparent,
            errorIndicatorColor = GlassColors.Danger,
            cursorColor = GlassColors.Aqua,
            focusedTextColor = GlassColors.TextHigh,
            unfocusedTextColor = GlassColors.TextHigh,
        ),
    )
}

/** Поле пароля: точки вместо букв; «глаз» показывает введённое, чтобы проверить опечатку. */
@Composable
fun GlassPasswordField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "Пароль") {
    var visible by remember { mutableStateOf(false) }
    GlassTextField(
        value,
        onValueChange,
        modifier,
        placeholder = placeholder,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailing = {
            GlassIconButton(
                if (visible) GlassIcons.EyeOff else GlassIcons.Eye,
                if (visible) "Скрыть пароль" else "Показать пароль",
                { visible = !visible },
                tint = GlassColors.TextMid,
            )
        },
    )
}

/** Строка с переключателем — для настроек и диалогов. */
@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, subtitle: String? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().focusRing(RoundedCornerShape(Radius.s)).clip(RoundedCornerShape(Radius.s)).clickable { onChange(!checked) }.padding(vertical = Spacing.s, horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = GlassColors.TextMid)
        }
        Spacer(Modifier.width(Spacing.m))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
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
        modifier.fillMaxWidth().focusRing(RoundedCornerShape(Radius.s)).clip(RoundedCornerShape(Radius.s)).clickable { onChange(!checked) }.padding(end = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onChange, colors = CheckboxDefaults.colors(checkedColor = GlassColors.Aqua, checkmarkColor = GlassColors.OnAccent, uncheckedColor = GlassColors.TextMid))
        Text(title, fontSize = 14.sp)
    }
}

@Composable
fun RadioRow(title: String, selected: Boolean, onClick: () -> Unit, subtitle: String? = null) {
    Row(
        Modifier.fillMaxWidth().focusRing(RoundedCornerShape(Radius.s)).clip(RoundedCornerShape(Radius.s)).clickable(onClick = onClick).padding(end = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick, colors = RadioButtonDefaults.colors(selectedColor = GlassColors.Aqua, unselectedColor = GlassColors.TextMid))
        Column {
            Text(title, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = GlassColors.TextMid)
        }
    }
}

/** Тонкая полоса прогресса; [fraction] = null — неопределённый (пульс). */
@Composable
fun ThinProgress(fraction: Float?, modifier: Modifier = Modifier, color: Color = GlassColors.Aqua) {
    Box(modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(GlassColors.Tint.copy(alpha = 0.10f))) {
        if (fraction != null) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0.01f, 1f)).height(4.dp).clip(CircleShape).background(color))
        } else {
            Box(Modifier.fillMaxWidth(0.3f).height(4.dp).clip(CircleShape).background(color.copy(alpha = 0.6f)))
        }
    }
}

/** Строка «подпись — значение» (свойства). */
@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = GlassColors.TextHigh) {
    Row(modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.width(118.dp), fontSize = 13.sp, color = GlassColors.TextMid)
        Text(value, Modifier.weight(1f), fontSize = 13.sp, color = valueColor)
    }
}

/** Ряд кнопок слева направо с переносом не нужен: панели короткие. */
@Composable
fun ButtonRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically, content = content)
}
