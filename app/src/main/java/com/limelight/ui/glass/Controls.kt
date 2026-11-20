package com.limelight.ui.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.focusTarget
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Springs
import com.limelight.ui.theme.Type

/** Status dot: filled green online, hollow ring offline, amber when attention is needed. */
@Composable
fun StatusDot(kind: DotKind, modifier: Modifier = Modifier) {
    Box(modifier.size(9.dp).drawBehind {
        when (kind) {
            DotKind.Online -> drawCircle(Palette.Ok)
            DotKind.Attention -> drawCircle(Palette.Warn)
            DotKind.Offline -> drawCircle(Color.White.copy(alpha = 0.6f), radius = size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
        }
    })
}

enum class DotKind { Online, Offline, Attention }

enum class PillStyle { Primary, Glass, Disabled }

/** 52 dp pill button: the sky-blue primary action, or glass. */
@Composable
fun Pill(
    hub: FocusHub,
    key: Any,
    scope: String,
    text: String,
    style: PillStyle,
    modifier: Modifier = Modifier,
    icon: Icon? = null,
    onClick: () -> Unit,
) {
    val backdrop = LocalBackdrop.current
    val shapeMod = when (style) {
        PillStyle.Primary -> Modifier
            .drawBehind {
                val r = size.height / 2
                drawOuterShadow(r, 10.dp.toPx(), 26.dp.toPx(), 0.4f)
                drawRoundRect(Palette.PrimaryFill, cornerRadius = CornerRadius(r))
                // inset 1.5px 1.5px .5px -.5px rgba(255,255,255,.8): a lit top-left edge
                drawRoundRect(
                    Color.White.copy(alpha = 0.8f), topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
                    size = Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()),
                    cornerRadius = CornerRadius(r), style = Stroke(1.dp.toPx()),
                    alpha = 0.55f,
                )
            }
        PillStyle.Glass -> Modifier.libraryGlass(backdrop, radius = { 26.dp })
        PillStyle.Disabled -> Modifier.drawBehind {
            val r = size.height / 2
            drawRoundRect(Color.White.copy(alpha = 0.14f), cornerRadius = CornerRadius(r))
            drawInnerGlow(r)
        }
    }
    val color = when (style) {
        PillStyle.Primary -> Palette.OnAccent
        PillStyle.Glass -> Palette.Ink
        PillStyle.Disabled -> Palette.Ink2
    }
    Row(
        modifier
            .height(52.dp)
            .then(shapeMod)
            .focusTarget(hub, key, scope, radius = 26.dp, enabled = style != PillStyle.Disabled, onActivate = onClick)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) LineIcon(icon, color = color)
        BasicText(text, style = Type.Button.copy(color = color), maxLines = 1)
    }
}

/** A row inside a glass panel: 52 dp minimum, concentric radius, optional trailing content. */
@Composable
fun PanelRow(
    hub: FocusHub,
    key: Any,
    scope: String,
    label: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    danger: Boolean = false,
    radius: Dp = 22.dp,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    onAdjust: ((Int) -> Boolean)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(radius))
            .focusTarget(hub, key, scope, radius = radius, enabled = enabled, onAdjust = onAdjust, onActivate = onClick)
            .padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            BasicText(label, style = Type.Row.copy(color = if (danger) Palette.Bad else Palette.Ink, fontSize = 16.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
            if (detail != null) BasicText(detail, style = Type.Caption, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke(this)
    }
}

/** 52 x 30 switch with a 24 dp knob. Always paired with a text label by the caller. */
@Composable
fun GlassSwitch(checked: Boolean) {
    val motion = LocalMotion.current
    val t by animateFloatAsState(if (checked) 1f else 0f, motion.spring(Springs.CoverLift), label = "switch")
    Box(
        Modifier.size(52.dp, 30.dp).drawBehind {
            val track = Color.White.copy(alpha = 0.16f + (0.88f - 0.16f) * t)
            drawRoundRect(track, cornerRadius = CornerRadius(15.dp.toPx()))
            val knob = 24.dp.toPx()
            val x = 3.dp.toPx() + 22.dp.toPx() * t
            drawCircle(Color.Black.copy(alpha = 0.35f), knob / 2, Offset(x + knob / 2, 3.dp.toPx() + knob / 2 + 2.dp.toPx()))
            drawCircle(if (t > 0.5f) Color(0xFF14161C) else Color.White, knob / 2, Offset(x + knob / 2, 3.dp.toPx() + knob / 2))
        }
    )
}

/** In-row segmented choice: options 34 dp high, the selected one lifted on a glass thumb. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(Color.White.copy(alpha = 0.09f), RoundedCornerShape(20.dp))
            .padding(3.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .then(if (on) Modifier.background(Color.White.copy(alpha = 0.2f), RoundedCornerShape(17.dp)) else Modifier)
                    .semantics { stateDescription = if (on) "selected" else "" }
                    .then(Modifier.clickableNoIndication { onSelect(i) })
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(label, style = Type.style(13.5.sp, androidx.compose.ui.text.font.FontWeight.SemiBold,
                    color = if (on) Palette.Ink else Palette.Ink2), maxLines = 1)
            }
        }
    }
}

@Composable
private fun Modifier.clickableNoIndication(onClick: () -> Unit): Modifier =
    this.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        role = Role.RadioButton,
        onClick = onClick,
    )

/**
 * Single-line text input on a quiet fill. The focus system reaches it like
 * any row; confirming it raises the keyboard.
 */
@Composable
fun GlassTextField(
    hub: FocusHub,
    key: Any,
    scope: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    number: Boolean = false,
    autoFocus: Boolean = false,
    onEditing: (Boolean) -> Unit = {},
    onDone: () -> Unit = {},
) {
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var editing by remember { mutableStateOf(false) }
    // Only focusable while the user asked to type: otherwise Android hands focus
    // back to the first focusable view in key mode and the field steals the d-pad.
    var allowFocus by remember { mutableStateOf(autoFocus) }
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            try { requester.requestFocus() } catch (ignored: IllegalStateException) {}
        }
    }
    LaunchedEffect(allowFocus) {
        if (allowFocus) {
            try { requester.requestFocus() } catch (ignored: IllegalStateException) {}
            keyboard?.show()
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(Color.White.copy(alpha = 0.09f), RoundedCornerShape(18.dp))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type == PointerEventType.Press) allowFocus = true
                    }
                }
            }
            .focusTarget(hub, key, scope, radius = 18.dp, role = null, clickable = false) {
                if (allowFocus) {
                    try { requester.requestFocus() } catch (ignored: IllegalStateException) {}
                    keyboard?.show()
                } else allowFocus = true
            }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) BasicText(placeholder, style = Type.Row.copy(color = Palette.Ink2), maxLines = 1)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = Type.Row.copy(color = Palette.Ink, fontSize = 16.sp),
            cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (number) KeyboardType.Number else KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { keyboard?.hide(); onDone() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(requester)
                .focusProperties { canFocus = allowFocus }
                .onFocusChanged {
                    if (editing != it.isFocused) {
                        editing = it.isFocused
                        if (!it.isFocused) allowFocus = false
                        onEditing(it.isFocused)
                        if (it.isFocused) hub.setFocus(key, scroll = false)
                    }
                }
                .semantics { contentDescription = placeholder },
        )
    }
}
