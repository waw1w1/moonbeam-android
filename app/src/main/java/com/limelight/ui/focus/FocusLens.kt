package com.limelight.ui.focus

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import com.limelight.ui.VariantHooks
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.lens
import com.limelight.ui.glass.GlassCaps
import com.limelight.ui.glass.RimLight
import com.limelight.ui.glass.drawOuterShadow
import com.limelight.ui.glass.drawRim
import com.limelight.ui.theme.Dimens
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Springs
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The one focus lens. It slides between elements on springs instead of
 * jumping, becomes a thick glass lens on covers, and a ring elsewhere.
 *
 * @param origin the lens container's position in root coordinates.
 * @param coverRect maps a cover's layout rect to its lifted, scaled rect.
 */
@Composable
fun FocusLens(
    hub: FocusHub,
    origin: Offset,
    backdrop: Backdrop?,
    coverRect: (Rect) -> Rect,
    elevated: Boolean = false,
    ringColor: Color = com.limelight.ui.theme.Palette.PaperAccent,
) {
    SideEffect { VariantHooks.recomposed("FocusLens") }
    val density = LocalDensity.current
    val motion = LocalMotion.current
    val node = hub.currentNode()
    @Suppress("UNUSED_VARIABLE") val tick = hub.layoutTick
    val raw = node?.rect()
    val show = hub.lensOn && node != null && node.scope == hub.scope && raw != null && node.enabled
    val alpha by animateFloatAsState(if (show) 1f else 0f, motion.ease(250), label = "lensAlpha")

    val kind = node?.kind ?: LensKind.Soft
    val target: Rect? = raw?.let { r ->
        val base = if (kind == LensKind.Cover) coverRect(r) else r
        val pad = with(density) { (if (kind == LensKind.Cover) Dimens.LensCoverPad else Dimens.LensSoftPad).toPx() }
        Rect(base.left - pad - origin.x, base.top - pad - origin.y, base.right + pad - origin.x, base.bottom + pad - origin.y)
    }
    val targetRadius = with(density) {
        when {
            kind == LensKind.Cover -> Dimens.LensCoverRadius.toPx()
            node != null && node.radius != androidx.compose.ui.unit.Dp.Unspecified -> (node.radius + 4.dp).toPx()
            raw != null -> raw.height / 2 + 4.dp.toPx()
            else -> 20.dp.toPx()
        }
    }

    val x = remember { Animatable(0f) }
    val y = remember { Animatable(0f) }
    val w = remember { Animatable(60f) }
    val h = remember { Animatable(60f) }
    val r = remember { Animatable(20f) }
    var fresh by remember { mutableStateOf(true) }
    var settled by remember { mutableStateOf(false) }

    LaunchedEffect(target, targetRadius, show) {
        if (target == null) return@LaunchedEffect
        if (!show) {
            fresh = true
            return@LaunchedEffect
        }
        if (fresh || alpha < 0.01f) {
            x.snapTo(target.left); y.snapTo(target.top); w.snapTo(target.width); h.snapTo(target.height); r.snapTo(targetRadius)
            fresh = false
            settled = true
            return@LaunchedEffect
        }
        val resized = abs(w.value - target.width) > 1f || abs(h.value - target.height) > 1f
        if (resized) settled = false
        val pos = motion.spring<Float>(Springs.LensPosition)
        val sz = motion.spring<Float>(Springs.LensSize)
        val jobs = listOf(
            launch { x.animateTo(target.left, pos) },
            launch { y.animateTo(target.top, pos) },
            launch { w.animateTo(target.width, sz) },
            launch { h.animateTo(target.height, sz) },
            launch { r.animateTo(targetRadius, sz) },
        )
        jobs.forEach { it.join() }
        settled = true
    }

    if (alpha <= 0.001f && !show) return
    val cover = kind == LensKind.Cover
    val refract = cover && settled && backdrop != null && GlassCaps.refraction
    var m = Modifier
        .offset { IntOffset(x.value.roundToInt(), y.value.roundToInt()) }
        .size(with(density) { max(8f, w.value).toDp() }, with(density) { max(8f, h.value).toDp() })
        .graphicsLayer { this.alpha = alpha }
    m = if (cover) {
        m.drawBehind { drawOuterShadow(r.value, 26.dp.toPx(), 50.dp.toPx(), 0.42f) }
    } else {
        m.drawBehind { drawOuterShadow(r.value, 8.dp.toPx(), 22.dp.toPx(), 0.30f) }
    }
    if (refract) {
        m = m.drawPlainBackdrop(
            backdrop = backdrop!!,
            shape = { RoundedCornerShape(with(density) { r.value.toDp() }) },
            effects = { lens(14.dp.toPx(), 34.dp.toPx()) },
        )
    }
    m = m.drawWithContent {
        drawContent()
        val rad = r.value
        if (cover) drawCoverLensBody(rad) else drawSoftRing(rad, ringColor)
    }
    Box(m)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCoverLensBody(rad: Float) {
    // inset 0 0 0 8px rgba(255,255,255,.06): the glass body
    val body = 8.dp.toPx()
    drawRoundRect(
        Color.White.copy(alpha = 0.06f), topLeft = Offset(body / 2, body / 2),
        size = Size(size.width - body, size.height - body), cornerRadius = CornerRadius(max(0f, rad - body / 2)),
        style = Stroke(body),
    )
    // inset 0 0 20px 4px rgba(255,255,255,.14): inner light, fading inwards
    val glow = 24.dp.toPx()
    val steps = 6
    for (i in 0 until steps) {
        val t = (i + 0.5f) / steps
        val inset = glow * t * 0.5f
        drawRoundRect(
            Color.White.copy(alpha = 0.14f * (1f - t) * 0.55f), topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            cornerRadius = CornerRadius(max(0f, rad - inset)), style = Stroke(glow / steps),
        )
    }
    // inset 0 -8px 14px -8px rgba(0,0,0,.35): a little depth along the bottom
    drawRoundRect(
        brush = Brush.verticalGradient(
            0f to Color.Transparent, 0.9f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.35f),
        ),
        cornerRadius = CornerRadius(rad), style = Stroke(4.dp.toPx()),
    )
    drawRim(rad, RimLight.Diagonal, 2.dp.toPx())
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSoftRing(rad: Float, color: Color) {
    drawRoundRect(Color.White.copy(alpha = 0.10f), cornerRadius = CornerRadius(rad))
    val w = 2.dp.toPx()
    drawRoundRect(
        color.copy(alpha = 0.92f), topLeft = Offset(w / 2, w / 2),
        size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(max(0f, rad - w / 2)),
        style = Stroke(w),
    )
}
