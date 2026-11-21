package com.limelight.ui.glass

import androidx.compose.animation.core.animateRectAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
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
            DotKind.Offline -> drawCircle(Palette.Ink2, radius = size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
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
    onVideo: Boolean = false,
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
            val ink = if (onVideo) (if (danger) Palette.VideoDanger else Palette.VideoInk) else (if (danger) Palette.Bad else Palette.Ink)
            val edge = if (onVideo) Shadow(Color.Black, Offset(0f, 1f), 3f) else null
            BasicText(label, style = Type.Row.copy(color = ink, shadow = edge, fontSize = 16.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
            if (detail != null) BasicText(detail, style = if (onVideo) Type.Caption.copy(color = Palette.VideoSecondary, shadow = edge) else Type.Caption,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke(this)
    }
}

/** 52 x 30 switch with a 24 dp knob. Always paired with a text label by the caller. */
@Composable
fun GlassSwitch(checked: Boolean) {
    val motion = LocalMotion.current
    val t by animateFloatAsState(if (checked) 1f else 0f, motion.spring(Springs.GlassSlide), label = "switch")
    Box(
        Modifier.size(52.dp, 30.dp).drawBehind {
            val track = androidx.compose.ui.graphics.lerp(Color(0x4891A9BA), Color(0x8056B3CE), t.coerceIn(0f, 1f))
            drawRoundRect(track, cornerRadius = CornerRadius(15.dp.toPx()))
            val knob = 24.dp.toPx()
            val x = 3.dp.toPx() + 22.dp.toPx() * t
            drawRim(15.dp.toPx(), RimLight.Diagonal)
            // Stretch in transit, then compress against the end of the track.
            val progress = t.coerceIn(0f, 1f)
            val stretch = 4f * progress * (1f - progress) - 5f * kotlin.math.abs(t - progress)
            val rx = knob / 2 + 3.dp.toPx() * stretch
            val ry = knob / 2 - 2.dp.toPx() * stretch
            val center = Offset((x + knob / 2).coerceIn(rx, size.width - rx), size.height / 2)
            val topLeft = center - Offset(rx, ry)
            val oval = Size(2 * rx, 2 * ry)
            drawOval(Palette.PaperInk.copy(alpha = 0.32f), topLeft + Offset(0f, 1.5.dp.toPx()), oval)
            drawOval(Brush.linearGradient(listOf(Color.White, Color(0xFFEDF9FF), Color(0xFFA9C8DB)),
                topLeft, center + Offset(rx, ry)), topLeft, oval)
            drawOval(Color.White.copy(alpha = 0.9f), topLeft, oval, style = Stroke(1.dp.toPx()))

        }
    )
}

internal fun DrawScope.drawGlassRange(left: Float, right: Float, x: Float, y: Float) {
    val path = Offset(left, y) to Offset(right, y)
    drawLine(Color(0x666E9AB2), path.first, path.second, 7.dp.toPx(), StrokeCap.Round)
    drawLine(Color(0x70F4FCFF), path.first - Offset(0f, 1.4.dp.toPx()), path.second - Offset(0f, 1.4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
    drawLine(Color(0x8B6CC9E1), path.first, Offset(x, y), 5.dp.toPx(), StrokeCap.Round)
    val radius = 10.dp.toPx()
    val center = Offset(x, y)
    drawCircle(Color(0x3A23445D), radius + 1.dp.toPx(), center + Offset(0f, 1.dp.toPx()))
    drawCircle(Brush.radialGradient(listOf(Color(0xEDFFFFFF), Color(0x9EB8EBF6), Color(0xA46BB6CE)),
        center - Offset(radius * .3f, radius * .35f), radius * 1.35f), radius, center)
    drawCircle(Color(0xC9E9F9FF), radius, center, style = Stroke(.8.dp.toPx()))
}

/** One moving thumb, measured from the actual labels (including wrapped rows and RTL). */
@Composable
internal fun BoxScope.SlidingGlassThumb(target: Rect?, radius: Dp) {
    if (target == null) return
    val rect by animateRectAsState(target, LocalMotion.current.spring(Springs.GlassSlide), label = "glass selection")
    val density = LocalDensity.current
    Box(Modifier.matchParentSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        Box(Modifier.absoluteOffset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
            .size(with(density) { rect.width.coerceAtLeast(1f).toDp() }, with(density) { rect.height.coerceAtLeast(1f).toDp() })
            .clearGlass({ radius }, Color(0x3682BCEB), RimLight.Diagonal))
    }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val bounds = remember(options) { mutableStateMapOf<Int, Rect>() }
    Box(modifier.background(Palette.PaperAccent.copy(alpha = .08f), RoundedCornerShape(20.dp)).padding(3.dp)) {
        SlidingGlassThumb(bounds[selected], 17.dp)
        Row {
            options.forEachIndexed { i, label ->
                val on = i == selected
                Box(Modifier.height(34.dp)
                    .onPlaced { bounds[i] = Rect(it.positionInParent(), it.size.toSize()) }
                    .clip(RoundedCornerShape(17.dp))
                    .semantics { stateDescription = if (on) "selected" else "" }
                    .clickableNoIndication { onSelect(i) }
                    .padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                    BasicText(label, style = Type.style(13.5.sp, androidx.compose.ui.text.font.FontWeight.SemiBold,
                        color = if (on) Palette.Ink else Palette.Ink2), maxLines = 1)
                }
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
    light: Boolean = true,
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
            .background(if (light) Palette.PaperAccent.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.09f), RoundedCornerShape(18.dp))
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
        if (value.isEmpty()) BasicText(placeholder, style = Type.Row.copy(color = if (light) Palette.PaperSecondary else Palette.VideoSecondary), maxLines = 1)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = Type.Row.copy(color = if (light) Palette.PaperInk else Palette.VideoInk, fontSize = 16.sp),
            cursorBrush = SolidColor(if (light) Palette.PaperAccent else Palette.VideoInk),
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
