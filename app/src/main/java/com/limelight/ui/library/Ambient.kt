package com.limelight.ui.library

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import com.limelight.ui.VariantHooks
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Palette
import kotlinx.coroutines.launch

/**
 * Ambient light from the focused cover: three radial washes on a base colour,
 * under a 58 % to 84 % scrim. A new palette fades in over 900 ms on the other
 * of two layers while the old one fades out, exactly like the prototype.
 */
@Composable
fun Ambient(palette: List<Color>, modifier: Modifier = Modifier) {
    SideEffect { VariantHooks.recomposed("Ambient") }
    val motion = LocalMotion.current
    val a = remember { Animatable(1f) }
    val b = remember { Animatable(0f) }
    var pa by remember { mutableStateOf(palette) }
    var pb by remember { mutableStateOf(palette) }
    var on by remember { mutableIntStateOf(0) }
    LaunchedEffect(palette) {
        val current = if (on == 0) pa else pb
        if (current == palette) return@LaunchedEffect
        on = on xor 1
        if (on == 0) pa = palette else pb = palette
        val (fadeIn, fadeOut) = if (on == 0) a to b else b to a
        launch { fadeIn.animateTo(1f, motion.ease(900)) }
        launch { fadeOut.animateTo(0f, motion.ease(900)) }
    }
    Canvas(modifier.fillMaxSize()) {
        drawRect(Palette.Stage)
        if (a.value > 0.003f) drawWash(pa, a.value)
        if (b.value > 0.003f) drawWash(pb, b.value)
        drawRect(Brush.verticalGradient(listOf(Palette.Scrim.copy(alpha = 0.58f), Palette.Scrim.copy(alpha = 0.84f))))
    }
}

private fun DrawScope.drawWash(c: List<Color>, alpha: Float) {
    val w = size.width
    val h = size.height
    drawRect(c[0], alpha = alpha)
    // CSS paints the first listed gradient on top, so draw them in reverse
    ellipse(c[3], 0.60f * w, 1.00f * h, 0.80f * w, 0.70f * h, 0.70f, alpha)
    ellipse(c[2], 0.88f * w, 0.20f * h, 0.60f * w, 0.80f * h, 0.72f, alpha)
    ellipse(c[1], 0.16f * w, 0.12f * h, 0.70f * w, 0.90f * h, 0.70f, alpha)
}

/** `radial-gradient(rx ry at cx cy, color, transparent stop)` */
private fun DrawScope.ellipse(color: Color, cx: Float, cy: Float, rx: Float, ry: Float, stop: Float, alpha: Float) {
    scale(1f, ry / rx, Offset(cx, cy)) {
        drawCircle(
            Brush.radialGradient(0f to color, stop to color.copy(alpha = 0f), center = Offset(cx, cy), radius = rx),
            radius = rx, center = Offset(cx, cy), alpha = alpha,
        )
    }
}
