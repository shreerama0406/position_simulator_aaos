package com.possim.sim.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Radius = RoundedCornerShape(12.dp)

@Composable
fun StatusChip(text: String, bg: Color = C.Chip, fg: Color = C.Text2, dot: Color? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(bg)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (dot != null) Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
        Text(text, color = fg, fontSize = 15.sp, maxLines = 1)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, color = C.Muted, fontSize = 14.sp, modifier = modifier.padding(bottom = 4.dp))

/** Segmented single-choice control sized for touch and rotary. */
@Composable
fun <T> Segmented(options: List<T>, selected: T?, label: (T) -> String, modifier: Modifier = Modifier, enabled: Boolean = true, onSelect: (T) -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(Radius).background(C.Field).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { o ->
            val on = o == selected
            Surface(
                onClick = { if (enabled) onSelect(o) },
                shape = RoundedCornerShape(9.dp),
                color = if (on) C.AccentDim else Color.Transparent,
                modifier = Modifier.weight(1f).height(44.dp).semantics { contentDescription = label(o) + if (on) ", selected" else "" },
                enabled = enabled,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(label(o), color = if (on) C.Text else C.Text2, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 60.dp), shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = C.Accent, contentColor = C.OnAccent, disabledContainerColor = C.Raised, disabledContentColor = C.Muted),
        contentPadding = PaddingValues(horizontal = 18.dp),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, warn: Boolean = false, height: Dp = 60.dp, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = height), shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (warn) Color(0xFF1D232C) else C.Raised,
            contentColor = if (warn) C.WarnText else C.Text,
            disabledContainerColor = C.Field, disabledContentColor = C.Muted,
        ),
        border = if (warn) BorderStroke(1.dp, C.WarnLine) else null,
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp)); if (text.isNotEmpty()) Spacer(Modifier.width(8.dp)) }
        if (text.isNotEmpty()) Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun IconAction(icon: ImageVector, description: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = C.Text, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp), color = C.Chip.copy(alpha = 0.93f), modifier = modifier.size(56.dp)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, tint = if (enabled) tint else C.Muted, modifier = Modifier.size(26.dp)) }
    }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    numeric: Boolean = false, singleLine: Boolean = true, isError: Boolean = false, placeholder: String? = null,
    imeAction: ImeAction = ImeAction.Done, onIme: (() -> Unit)? = null, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier, singleLine = singleLine, isError = isError,
        label = { Text(label, fontSize = 14.sp) },
        placeholder = placeholder?.let { { Text(it, color = C.Muted) } },
        leadingIcon = leading, trailingIcon = trailing,
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 19.sp, color = C.Text),
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text, imeAction = imeAction),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onAny = { onIme?.invoke() }),
        shape = Radius,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = C.Field, unfocusedContainerColor = C.Field, focusedBorderColor = C.Accent,
            unfocusedBorderColor = Color(0xFF333B48), focusedLabelColor = C.AccentText, unfocusedLabelColor = C.Muted,
        ),
    )
}

@Composable
fun ToggleRow(title: String, checked: Boolean, subtitle: String? = null, modifier: Modifier = Modifier, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, color = if (enabled) C.Text else C.Muted)
            if (subtitle != null) Text(subtitle, fontSize = 14.sp, color = C.Muted)
        }
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = C.Accent, checkedThumbColor = C.OnAccent, uncheckedTrackColor = Color(0xFF3A4452), uncheckedThumbColor = C.Text2),
        )
    }
}

@Composable
fun LabeledSlider(
    title: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, color: Color = C.Warn, steps: Int = 0, onChange: (Float) -> Unit, onDone: (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.width(180.dp), fontSize = 16.sp, color = if (enabled) C.Text else C.Muted, maxLines = 1)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range, enabled = enabled, steps = steps,
            onValueChangeFinished = onDone, modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = C.Text, activeTrackColor = color, inactiveTrackColor = C.Raised),
        )
        Text(valueText, Modifier.widthIn(min = 84.dp).padding(start = 8.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, color: Color = C.Panel, content: @Composable () -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(14.dp), color = color) { Box(Modifier.padding(16.dp)) { content() } }
}

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = C.Text, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Text(key, Modifier.weight(1f), color = C.Text2, fontSize = 15.sp)
        Text(
            value, color = valueColor, fontSize = if (mono) 14.sp else 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontFamily = if (mono) androidx.compose.ui.text.font.FontFamily.Monospace else null,
        )
    }
}

@Composable
fun ChipButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, modifier = modifier.heightIn(min = 44.dp), shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Color(0xFF3A4452)), contentPadding = PaddingValues(horizontal = 12.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = C.AccentText),
    ) { Text(text, fontSize = 15.sp, maxLines = 1) }
}

@Composable
fun Banner(text: String, modifier: Modifier = Modifier, warn: Boolean = true, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().clip(Radius).background(if (warn) C.WarnBg else C.AccentBg)
            .border(1.dp, if (warn) C.WarnLine else C.AccentDim, Radius).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), color = if (warn) C.WarnText else C.AccentText, fontSize = 15.sp)
        if (action != null && onAction != null) ChipButton(action, onClick = onAction)
    }
}

@Composable
fun RowScope.Grow() = Spacer(Modifier.weight(1f))
