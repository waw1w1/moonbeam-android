package com.limelight.ui.library

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import com.limelight.ui.VariantHooks
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorMatrixColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.ui.data.AppUi
import com.limelight.ui.data.CoverArt
import com.limelight.ui.glass.drawOuterShadow
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Springs
import com.limelight.ui.theme.Type
import kotlin.math.max
import kotlin.math.roundToInt

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** saturate(s) brightness(b) as a matrix. */
private fun dimMatrix(s: Float, b: Float) = ColorMatrix().apply {
    setToSaturation(s)
    val v = values
    for (row in 0 until 3) for (col in 0 until 5) v[row * 5 + col] *= b
}

/**
 * One cover on the wall. Unfocused covers sit slightly dimmed; the focused one
 * lifts 4 dp, grows to 1.05 and regains its colour. When the host changes,
 * covers pour in one after another.
 */
@Composable
fun Cover(
    app: AppUi,
    art: CoverArt?,
    /** Read through derivedStateOf, so a focus move recomposes two covers, not the wall. */
    isFocused: () -> Boolean,
    running: Boolean,
    width: Dp,
    height: Dp,
    index: Int,
    swapTick: Int,
    modifier: Modifier = Modifier,
    runningLabel: String,
    hiddenLabel: String,
) {
    SideEffect { VariantHooks.recomposed("Cover") }
    val motion = LocalMotion.current
    val focused by remember { derivedStateOf(isFocused) }
    val f by animateFloatAsState(if (focused) 1f else 0f, motion.spring(Springs.CoverLift), label = "lift")
    val pour = remember { Animatable(1f) }
    LaunchedEffect(swapTick) {
        if (swapTick == 0) return@LaunchedEffect
        pour.snapTo(0f)
        pour.animateTo(1f, motion.ease(600, delayMs = minOf(index, 24) * 32))
    }
    val paint = remember { Paint() }
    Box(
        modifier
            .size(width, height)
            .graphicsLayer {
                val p = pour.value
                alpha = p * (if (app.hidden) 0.4f else 1f)
                translationY = if (motion.reduced) 0f else (1f - p) * 18.dp.toPx()
                scaleX = if (motion.reduced) 1f else 0.96f + 0.04f * p
                scaleY = scaleX
                if (!motion.reduced && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && p < 0.999f) {
                    val r = (1f - p) * 12.dp.toPx()
                    renderEffect = if (r > 0.5f) BlurEffect(r, r, TileMode.Decal) else null
                } else renderEffect = null
            }
            .semantics { contentDescription = if (running) "${app.name}, $runningLabel" else app.name },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = -4.dp.toPx() * f
                    scaleX = 1f + 0.05f * f
                    scaleY = scaleX
                }
                .drawBehind {
                    drawOuterShadow(20.dp.toPx(), lerp(8f, 26f, f).dp.toPx(), lerp(22f, 54f, f).dp.toPx(), lerp(0.35f, 0.5f, f))
                }
                .clip(RoundedCornerShape(20.dp))
                .drawWithContent {
                    // filter: saturate(.86) brightness(.82) on everything but the focused cover
                    if (f >= 0.999f) {
                        drawContent()
                    } else {
                        paint.colorFilter = ColorMatrixColorFilter(dimMatrix(lerp(0.86f, 1f, f), lerp(0.82f, 1f, f)))
                        drawIntoCanvas { canvas ->
                            canvas.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, size), paint)
                            drawContent()
                            canvas.restore()
                        }
                    }
                },
        ) {
            CoverArtwork(art, app.name)
            // The art's own bottom shade keeps the title legible on light covers
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.605f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.62f))
                )
            )
            BasicText(
                app.name,
                style = Type.CoverTitle,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
            )
        }
        if (running || app.hidden) {
            Tag(
                text = if (running) runningLabel else hiddenLabel,
                accent = running,
                modifier = Modifier
                    .offset { IntOffset((12.dp.toPx() - 4.dp.toPx() * f).roundToInt(), (12.dp.toPx() - 12.dp.toPx() * f).roundToInt()) },
            )
        }
    }
}

/** The 28 dp「继续」mark (and a quiet「已隐藏」variant). */
@Composable
fun Tag(text: String, accent: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier
            .height(28.dp)
            .background(if (accent) Color(0xFF8FC2FF) else Color.Black.copy(alpha = 0.54f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (accent) Box(Modifier.size(7.dp).background(Palette.AccentDot, RoundedCornerShape(50)))
        BasicText(text, style = Type.style(13.sp, androidx.compose.ui.text.font.FontWeight.Bold,
            color = if (accent) Palette.OnAccent else Color.White))
    }
}

/** Draws box art cropped to the 2:3 frame, vector demo art, or a quiet placeholder. */
@Composable
fun CoverArtwork(art: CoverArt?, title: String) {
    when (art) {
        is CoverArt.Image -> Canvas(Modifier.fillMaxSize()) {
            val bmp = art.bitmap
            // The disk cache may decode to a fixed size; crop by the original aspect instead
            val srcAspect = if (art.aspect > 0f) art.aspect else bmp.width.toFloat() / bmp.height
            val dstAspect = size.width / size.height
            var sw = bmp.width.toFloat()
            var sh = bmp.height.toFloat()
            var sx = 0f
            var sy = 0f
            if (srcAspect > dstAspect) {
                val visible = dstAspect / srcAspect
                sw = bmp.width * visible
                sx = (bmp.width - sw) / 2
            } else {
                val visible = srcAspect / dstAspect
                sh = bmp.height * visible
                sy = (bmp.height - sh) / 2
            }
            drawImage(
                bmp,
                srcOffset = IntOffset(sx.roundToInt(), sy.roundToInt()),
                srcSize = IntSize(max(1, sw.roundToInt()), max(1, sh.roundToInt())),
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
            )
        }
        is CoverArt.Painted -> Canvas(Modifier.fillMaxSize()) { art.paint(this) }
        is CoverArt.Missing, null -> Canvas(Modifier.fillMaxSize()) {
            val c = art?.palette?.takeIf { it.size >= 2 } ?: listOf(Color(0xFF1A1D25), Color(0xFF272C38))
            drawRect(Brush.verticalGradient(listOf(c[0], c[1])))
            if (art == null) drawRect(Color.White.copy(alpha = 0.03f))
        }
    }
}

/** Grey cover-shaped placeholders while a host's apps load. */
@Composable
fun SkeletonCover(width: Dp, height: Dp, alpha: Float) {
    Box(
        Modifier
            .size(width, height)
            .background(Palette.PaperSecondary.copy(alpha = alpha), RoundedCornerShape(20.dp))
    )
}
