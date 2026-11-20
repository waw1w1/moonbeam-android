package com.limelight.ui.library

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.limelight.Game
import com.limelight.ui.data.CoverArt
import com.limelight.ui.library.LibraryModel.Companion.SCOPE_LIBRARY
import com.limelight.ui.stream.StreamCover
import com.limelight.ui.stream.StreamCoverArtwork
import com.limelight.ui.stream.StreamCoverHandoff
import com.limelight.ui.theme.Dimens
import com.limelight.ui.theme.LocalMotion
import kotlin.math.exp
import kotlin.math.roundToInt

// The critically-damped 150 spring, normalized to reach the next window at 500 ms.
private val CoverFillEasing = Easing { t ->
    val w = 6.124f
    (1f - (1f + w * t) * exp(-w * t)) / (1f - (1f + w) * exp(-w))
}

@Composable
internal fun LibraryCoverFlight(
    model: LibraryModel,
    actions: LibraryActions,
    arts: Map<String, CoverArt>,
    stage: StageContent,
    origin: Offset,
    width: Dp,
    height: Dp,
    wallTop: Dp,
    insetBottom: Dp,
    scroll: ScrollState,
    content: @Composable () -> Unit,
) {
    val intent = model.streamLaunch
    val returning = model.returningFromStream
    val hub = model.hub
    val appId = intent?.getIntExtra(Game.EXTRA_APP_ID, -1)
    val hostId = intent?.getStringExtra(Game.EXTRA_PC_UUID)
    val focusKey = "cover:$appId"
    val selectedWall by rememberUpdatedState(stage as? StageContent.Wall)
    val currentOrigin by rememberUpdatedState(origin)
    val density = LocalDensity.current
    val lift = with(density) { 4.dp.toPx() }
    val viewport = with(density) { Rect(Offset.Zero, Size(width.toPx(), height.toPx())) }
    val galleryTop = with(density) { wallTop.toPx() }
    val galleryBottom = viewport.bottom - with(density) { (Dimens.WallBottom + insetBottom).toPx() }
    val hasCoverTarget = { selectedWall?.let { it.host.uuid == hostId && it.apps.any { app -> app.id == appId } } == true }
    fun currentCoverRect(): Rect? = hub.node(focusKey)?.rect()?.translate(-currentOrigin)
    fun focusedCoverRect(rect: Rect): Rect {
        val center = rect.center - Offset(0f, lift)
        val half = Offset(rect.width * 0.525f, rect.height * 0.525f)
        return Rect(center - half, center + half)
    }

    val motion = LocalMotion.current
    val progress = remember(intent) { Animatable(0f) }
    var anchor by remember(intent) { mutableStateOf<Rect?>(null) }
    var cover by remember(intent) { mutableStateOf<StreamCover?>(null) }
    LaunchedEffect(intent, returning) {
        if (intent == null) return@LaunchedEffect
        val animation = if (motion.reduced) motion.ease<Float>(120) else tween(500, easing = CoverFillEasing)
        if (!returning) {
            anchor = currentCoverRect()?.let(::focusedCoverRect)?.takeIf { hasCoverTarget() && it.overlaps(viewport) }
            cover = StreamCover(intent.getStringExtra(Game.EXTRA_APP_NAME).orEmpty(), arts["$hostId:$appId"])
            progress.animateTo(1f, animation)
            withFrameNanos { }
            StreamCoverHandoff.offer(intent, checkNotNull(cover))
            actions.launchPreparedStream(intent)
        } else {
            // The running cover may have moved to the first row while the stream was open.
            withFrameNanos { }
            withFrameNanos { }
            anchor = if (hasCoverTarget()) {
                hub.enterScope(SCOPE_LIBRARY)
                hub.setFocus(focusKey, scroll = false)
                currentCoverRect()?.let { rect ->
                    val shift = when {
                        rect.top < galleryTop || rect.height > galleryBottom - galleryTop -> rect.top - galleryTop
                        rect.bottom > galleryBottom -> rect.bottom - galleryBottom
                        else -> 0f
                    }
                    if (shift != 0f) {
                        scroll.scrollTo((scroll.value + shift.roundToInt()).coerceIn(0, scroll.maxValue))
                        withFrameNanos { }
                    }
                }
                currentCoverRect()?.let(::focusedCoverRect)?.takeIf { it.overlaps(viewport) }
            } else null
            progress.animateTo(0f, animation)
            model.finishStreamTransition()
        }
    }

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer {
                val amount = progress.value
                alpha = 1f - amount
                renderEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !motion.reduced && amount > 0.02f) {
                    val radius = 14.dp.toPx() * amount
                    BlurEffect(radius, radius, TileMode.Clamp)
                } else null
            }
            .drawWithContent {
                val zoom = if (motion.reduced) 1f else 1f + 0.04f * progress.value
                scale(zoom, zoom) { this@drawWithContent.drawContent() }
            },
    ) { content() }

    val image = cover
    if (image != null) {
        val p = progress.value
        val start = anchor?.takeUnless { motion.reduced }?.let { initial ->
            // Reflow and automatic scrolling can still finish during the return.
            val tracked = if (returning) remember(hub.layoutTick, origin) {
                currentCoverRect()?.let(::focusedCoverRect)?.takeIf { it.overlaps(viewport) }
            } else null
            tracked ?: initial
        }
        val frame = if (start == null) viewport else lerp(start, viewport, p)
        StreamCoverArtwork(
            image,
            Modifier
                .offset { IntOffset(frame.left.roundToInt(), frame.top.roundToInt()) }
                .size(with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() })
                .graphicsLayer { alpha = if (start == null) p else 1f }
                .clip(RoundedCornerShape(if (start == null) 0.dp else Dimens.CoverRadius * (1f - p))),
            titleAlpha = if (image.art == null || image.art is CoverArt.Missing) 1f else 1f - p,
        )
    }
}
