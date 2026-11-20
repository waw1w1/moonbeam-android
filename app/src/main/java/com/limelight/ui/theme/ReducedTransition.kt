package com.limelight.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer

private class FadeFrames {
    var identity: Any? = null
    var index = 0
    var initialized = false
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
