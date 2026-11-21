package com.limelight.ui.glass

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.limelight.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The glass material from DESIGN.md (玻璃材质).
 *
 * Library glass samples the content behind it through Backdrop: Android 13+
 * bends the rim (refraction), Android 12 blurs, older versions only tint. All
 * levels share the specular rim, the inner glow and the outer shadow.
 */
val LocalBackdrop = compositionLocalOf<Backdrop?> { null }

/** Where the specular rim catches light. Wide capsules are lit from above. */
enum class RimLight { Top, Diagonal }

object GlassCaps {
    /** Diagnostics switch (debug builds only set it): tint-only glass everywhere. */
    @Volatile var disabled = false
    @Volatile var blurOnly = false
    val blur: Boolean get() = !disabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val refraction: Boolean get() = !disabled && !blurOnly && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
}

private fun pearlSheen(selected: Boolean) = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (selected) 0.82f else 0.55f),
    0.20f to Color.White.copy(alpha = 0.15f),
    0.59f to Color.Transparent,
    0.86f to Palette.PaperAccent.copy(alpha = if (selected) 0.15f else 0.045f),
    1f to Color.White.copy(alpha = 0.64f),
)

private val pearl = pearlSheen(false)
private val selectedPearl = pearlSheen(true)

private fun white(a: Float) = Color.White.copy(alpha = a)

fun rimBrush(light: RimLight, size: Size): Brush = when (light) {
    RimLight.Top -> Brush.verticalGradient(
        0f to white(0.85f), 0.42f to white(0.12f), 0.62f to white(0f), 1f to white(0.30f),
        startY = 0f, endY = size.height,
    )
    RimLight.Diagonal -> {
        // CSS linear-gradient(135deg): the gradient line runs at 45 degrees through the
        // centre and is long enough for both corners to sit on its end points.
        val a = Math.toRadians(135.0)
        val dx = sin(a).toFloat()
        val dy = -cos(a).toFloat()
        val len = abs(size.width * dx) + abs(size.height * dy)
        val c = Offset(size.width / 2, size.height / 2)
        Brush.linearGradient(
            0f to white(0.95f), 0.24f to white(0.26f), 0.46f to white(0f), 0.72f to white(0f), 1f to white(0.34f),
            start = c - Offset(dx, dy) * (len / 2), end = c + Offset(dx, dy) * (len / 2),
        )
    }
}

/** 1.5 dp gradient rim drawn inside the shape edge. */
fun DrawScope.drawRim(radius: Float, light: RimLight, width: Float = 1.5.dp.toPx()) {
    val h = width / 2
    drawRoundRect(
        brush = rimBrush(light, size),
        topLeft = Offset(h, h),
        size = Size(size.width - width, size.height - width),
        cornerRadius = CornerRadius(max(0f, radius - h)),
        style = Stroke(width),
    )
}

/** `inset 0 0 16px rgba(255,255,255,.07)` approximated by stacked inner strokes. */
fun DrawScope.drawInnerGlow(radius: Float, spread: Float = 16.dp.toPx(), alpha: Float = 0.07f) {
    val steps = 6
    for (i in 0 until steps) {
        val t = (i + 0.5f) / steps
        val inset = spread * t * 0.5f
        val w = spread / steps
        val a = alpha * (1f - t) * 1.6f / steps * 2f
        drawRoundRect(
            color = white(a),
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            cornerRadius = CornerRadius(max(0f, radius - inset)),
            style = Stroke(w),
        )
    }
    // inset 0 1px 0 rgba(255,255,255,.06): a hairline of light under the top edge
    drawRoundRect(
        color = white(0.06f), topLeft = Offset(0f, 1.dp.toPx()), size = size,
        cornerRadius = CornerRadius(radius), style = Stroke(1.dp.toPx()),
    )
}

private val shadowPaint by lazy { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }

/**
 * Outer shadow (`0 y blur rgba(0,0,0,alpha)`) that is never painted under the
 * translucent glass itself, matching CSS box-shadow.
 */
fun DrawScope.drawOuterShadow(radius: Float, y: Float, blur: Float, alpha: Float) {
    if (alpha <= 0f) return
    val shape = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius))) }
    clipPath(shape, ClipOp.Difference) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // CSS blur B is a Gaussian with sigma B/2; Skia's radius maps to sigma 0.577r + 0.5
            val r = max(0.5f, (blur / 2f - 0.5f) / 0.57735f)
            drawIntoCanvas { canvas ->
                shadowPaint.color = Color.Black.copy(alpha = alpha).toArgb()
                shadowPaint.maskFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL)
                canvas.nativeCanvas.drawRoundRect(0f, y, size.width, size.height + y, radius, radius, shadowPaint)
            }
        } else {
            // Hardware canvases before Android 9 ignore mask filters: fake the falloff.
            val steps = 8
            for (i in steps downTo 1) {
                val g = blur / 2f * i / steps
                drawRoundRect(
                    color = Color.Black.copy(alpha = alpha / steps * 1.2f),
                    topLeft = Offset(-g, y - g),
                    size = Size(size.width + g * 2, size.height + g * 2),
                    cornerRadius = CornerRadius(radius + g),
                )
            }
        }
    }
}

/**
 * The library glass surface: shadow, backdrop (blur and saturation, plus rim
 * refraction when [refract] is true and the device can do it), tint, inner glow
 * and rim. The modifier also clips the element's content to the shape.
 */
fun Modifier.libraryGlass(
    backdrop: Backdrop?,
    radius: () -> Dp,
    refract: () -> Boolean = { false },
    light: RimLight = RimLight.Top,
    shadowY: Dp = 12.dp,
    shadowBlur: Dp = 34.dp,
    shadowAlpha: Float = 0.32f,
    tint: Color = Palette.LibraryTint,
    fallbackTint: Color = Palette.LibraryTintNoBlur,
    selected: Boolean = false,
): Modifier {
    val withShadow = this.drawBehind { drawOuterShadow(radius().toPx(), shadowY.toPx(), shadowBlur.toPx(), shadowAlpha) }
    val surface = if (backdrop != null && GlassCaps.blur) {
        withShadow.drawPlainBackdrop(
            backdrop = backdrop,
            shape = { RoundedCornerShape(radius()) },
            effects = {
                val rf = refract() && GlassCaps.refraction
                blur((if (rf) 8.dp else 14.dp).toPx())
                if (rf) lens(16.dp.toPx(), 44.dp.toPx())
            },
            onDrawSurface = { drawRect(tint) },
            onDrawFront = {
                val r = radius().toPx()
                drawInnerGlow(r)
                drawRim(r, light)
            },
        )
    } else {
        withShadow
            .drawBehind {
                val r = radius().toPx()
                drawRoundRect(fallbackTint, cornerRadius = CornerRadius(r))
            }
            .drawWithRim(radius, light)
            .clipRound(radius)
    }
    return surface.drawBehind { drawRoundRect(if (selected) selectedPearl else pearl, cornerRadius = CornerRadius(radius().toPx())) }
}

/** Tinted glass without any backdrop sampling (stream overlay, fallbacks). */
fun Modifier.tintGlass(
    color: () -> Color,
    radius: () -> Dp,
    light: RimLight = RimLight.Top,
    shadowY: Dp = 12.dp,
    shadowBlur: Dp = 34.dp,
    shadowAlpha: Float = 0.32f,
): Modifier = this
    .drawBehind {
        val r = radius().toPx()
        drawOuterShadow(r, shadowY.toPx(), shadowBlur.toPx(), shadowAlpha)
        drawRoundRect(color(), cornerRadius = CornerRadius(r))
        drawRoundRect(pearl, cornerRadius = CornerRadius(r))
    }
    .drawWithRim(radius, light)
    .clipRound(radius)

private fun Modifier.drawWithRim(radius: () -> Dp, light: RimLight): Modifier =
    this.drawWithContent {
        drawContent()
        val r = radius().toPx()
        drawInnerGlow(r)
        drawRim(r, light)
    }

/** Clear glass leaves the surface below legible and concentrates the highlight at the edge. */
fun Modifier.clearGlass(
    radius: () -> Dp,
    tint: Color = Color.White.copy(alpha = .065f),
    light: RimLight = RimLight.Top,
): Modifier = drawBehind {
    val corner = CornerRadius(radius().toPx())
    drawOuterShadow(corner.x, 3.dp.toPx(), 9.dp.toPx(), .12f)
    drawRoundRect(tint, cornerRadius = corner)
    drawRoundRect(Brush.verticalGradient(
        0f to Color.White.copy(alpha = .14f),
        .28f to Color.Transparent,
        .76f to Color.Transparent,
        1f to Color(0x1463AED2),
    ), cornerRadius = corner)
}.drawWithContent {
    drawContent()
    drawRim(radius().toPx(), light, .8.dp.toPx())
}.clipRound(radius)

private fun Modifier.clipRound(radius: () -> Dp): Modifier =
    this.graphicsLayer {
        clip = true
        shape = RoundedCornerShape(radius())
    }
