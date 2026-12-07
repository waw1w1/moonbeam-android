package com.limelight.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.rememberGraphicsLayer

private class FadeFrames {
    var identity: Any? = null
    var index = 0
    var initialized = false
    var order = 0
    var previous = false
}

/** Blend successive UI states without moving their shapes. A zero system animator scale
 * disables regular Compose animations, so this short opacity-only blend uses the frame clock. */
@Composable
fun Modifier.reducedTransition(identity: Any?): Modifier {
    if (!LocalMotion.current.reduced) return this
    val first = rememberGraphicsLayer()
    val second = rememberGraphicsLayer()
    val frames = remember { FadeFrames() }
    val progress = remember(identity) { mutableFloatStateOf(if (frames.initialized) 0f else 1f) }
    LaunchedEffect(identity) {
        if (progress.floatValue == 1f) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (progress.floatValue < 1f) {
            progress.floatValue = withFrameNanos { ((it - start) / 100_000_000f).coerceIn(0f, 1f) }
        }
    }
    return drawWithContent {
        if (frames.initialized && frames.identity != identity) {
            frames.index = 1 - frames.index
            frames.previous = true
        }
        frames.initialized = true
        frames.identity = identity
        val live = if (frames.index == 0) first else second
        val old = if (frames.index == 0) second else first
        val amount = progress.floatValue
        live.record { this@drawWithContent.drawContent() }
        if (frames.previous && amount < 1f) {
            old.alpha = 1f - amount
            drawLayer(old)
        }
        live.alpha = amount
        drawLayer(live)
    }
}

/** Keep the outgoing drawing, not a second set of focus targets or input handlers. */
@Composable
fun Modifier.pageTransition(identity: Any?, order: Int): Modifier {
    val motion = LocalMotion.current
    if (motion.reduced) return reducedTransition(identity)
    val frames = remember { FadeFrames() }
    val first = rememberGraphicsLayer()
    val second = rememberGraphicsLayer()
    val direction = remember(identity) { if (order < frames.order) -1f else 1f }
    val progress = remember(identity) { Animatable(if (frames.initialized) 0f else 1f) }
    LaunchedEffect(progress) {
        if (progress.value < 1f) progress.animateTo(1f, motion.spring(Springs.OrbShow))
    }
    return drawWithContent {
        if (frames.initialized && frames.identity != identity) {
            frames.index = 1 - frames.index
            frames.previous = true
        }
        frames.initialized = true
        frames.identity = identity
        frames.order = order
        val live = if (frames.index == 0) first else second
        val old = if (frames.index == 0) second else first
        live.record { this@drawWithContent.drawContent() }
        val t = progress.value
        val distance = minOf(size.width * 0.18f, 56.dp.toPx()) * direction *
            (if (layoutDirection == LayoutDirection.Rtl) -1f else 1f)
        if (frames.previous && t < 1f) {
            old.alpha = (1f - t * 1.5f).coerceIn(0f, 1f)
            translate(left = -distance * 0.5f * t) { drawLayer(old) }
        }
        live.alpha = (t * 1.2f).coerceIn(0f, 1f)
        translate(left = distance * (1f - t)) { drawLayer(live) }
    }
}
