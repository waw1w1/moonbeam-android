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

@Composable
internal fun PearlBackground(modifier: Modifier = Modifier) {
    Ambient(Palette.OfflineAmbient, modifier, pearlLight = true)
}

/**
 * Ambient light from the focused cover: three radial washes on a base colour,
 * under a translucent pearl-white wash. A new palette fades in over 900 ms on the other
 * of two layers while the old one fades out, exactly like the prototype.
 */
@Composable
fun Ambient(palette: List<Color>, modifier: Modifier = Modifier, pearlLight: Boolean = false) {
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
        drawRect(Brush.verticalGradient(listOf(Palette.Stage.copy(alpha = 0.66f), Palette.Stage.copy(alpha = 0.88f))))
        if (pearlLight) {
            // Broad curved highlights give the glass edges a visible pattern to refract.
            val center = Offset(size.width * 0.78f, -size.height * 0.45f)
            val radius = size.height * 1.7f
            scale(1.35f, 1f, center) {
                drawCircle(Brush.radialGradient(
                    0f to Color.Transparent, 0.47f to Color.Transparent,
                    0.58f to Color(0x3EADB8ED), 0.625f to Color(0xBFFFFFFF),
                    0.64f to Color(0x5685BCD7), 0.70f to Color.Transparent,
                    0.83f to Color.Transparent, 0.89f to Color(0x428ECAC4),
                    0.92f to Color(0xCCFFFFFF), 1f to Color.Transparent,
                    center = center, radius = radius), radius, center)
            }
        }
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
