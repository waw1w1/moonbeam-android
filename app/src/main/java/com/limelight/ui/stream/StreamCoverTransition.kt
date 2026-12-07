package com.limelight.ui.stream

import android.app.Activity
import android.content.Intent
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.limelight.Game
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.ui.data.CoverArt
import com.limelight.ui.data.CoverCache
import com.limelight.ui.library.CoverArtwork
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Type
import com.limelight.ui.library.Ambient
import com.limelight.ui.theme.Dimens
import com.limelight.ui.theme.Palette
import kotlin.math.roundToInt
import java.util.UUID

internal data class StreamCover(val title: String, val art: CoverArt?, val desktop: Boolean = false)

/** Both activities live in one process. Keep one cover out of the Intent's Binder payload. */
internal object StreamCoverHandoff {
    private const val EXTRA_TOKEN = "com.limelight.ui.stream.COVER_TOKEN"
    private var entry: Pair<String, StreamCover>? = null

    fun offer(intent: Intent, cover: StreamCover) {
        val token = UUID.randomUUID().toString()
        entry = token to cover
        intent.putExtra(EXTRA_TOKEN, token)
    }

    fun find(intent: Intent): StreamCover? =
        entry?.takeIf { it.first == intent.getStringExtra(EXTRA_TOKEN) }?.second

    fun clear(intent: Intent) {
        if (entry?.first == intent.getStringExtra(EXTRA_TOKEN)) entry = null
    }
}

/** The same poster composition on both sides of the activity handoff. */
@Composable
internal fun StreamCoverScene(
    cover: StreamCover,
    modifier: Modifier = Modifier,
    anchor: Rect? = null,
    progress: Float = 1f,
) {
    val density = LocalDensity.current
    if (cover.desktop) {
        com.limelight.ui.library.PearlBackground(modifier.fillMaxSize())
        return
    }
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        Ambient(cover.art?.palette?.takeIf { it.size >= 4 } ?: Palette.OfflineAmbient,
            Modifier.graphicsLayer { alpha = progress })
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val posterHeight = minOf(height * 0.54f, width * 0.9f, with(density) { 420.dp.toPx() })
        val posterWidth = posterHeight * 2f / 3f
        val left = (width - posterWidth) / 2f
        val top = height * 0.42f - posterHeight / 2f
        val resting = Rect(left, top, left + posterWidth, top + posterHeight)
        val frame = if (anchor == null) resting else lerp(anchor, resting, progress)
        Box(Modifier.absoluteOffset { IntOffset(frame.left.roundToInt(), frame.top.roundToInt()) }
            .size(with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() })
            .graphicsLayer { alpha = if (anchor == null) progress else 1f }
            .shadow(12.dp * progress, RoundedCornerShape(Dimens.CoverRadius), clip = true)
            .background(Color(0xFF1A1D25))) {
            CoverArtwork(cover.art, cover.title)
            if (cover.title.isNotBlank()) {
                Box(Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.605f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.62f)),
                ))
                BasicText(cover.title, Modifier.align(Alignment.BottomStart).padding(16.dp),
                    style = Type.CoverTitle, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The centered poster is already in place when the window opens. Video is revealed beneath it. */
@Composable
fun StreamCoverTransition(host: StreamOverlayHost) {
    val activity = host.activity
    val intent = activity.intent
    val handedOff = remember(intent) { StreamCoverHandoff.find(intent) }
    var cover by remember(intent) {
        mutableStateOf(handedOff ?: StreamCover(intent.getStringExtra(Game.EXTRA_APP_NAME).orEmpty(), null))
    }
    LaunchedEffect(intent) {
        if (handedOff != null) return@LaunchedEffect
        // Launcher shortcuts bypass the library. Read disk art without issuing a host request.
        val uuid = intent.getStringExtra(Game.EXTRA_PC_UUID) ?: return@LaunchedEffect
        val appId = intent.getIntExtra(Game.EXTRA_APP_ID, -1)
        if (appId < 0) return@LaunchedEffect
        val computer = ComputerDetails().apply { this.uuid = uuid }
        val app = NvApp(cover.title, appId, false)
        val art = CoverCache(activity.applicationContext).load(computer, app, null)
        if (art is CoverArt.Image) cover = cover.copy(art = art)
    }
    DisposableEffect(activity) {
        if (Build.VERSION.SDK_INT >= 34 && handedOff != null) {
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        onDispose { }
    }

    val motion = LocalMotion.current
    val veil = remember(intent) { Animatable(if (host.reconnecting) 0f else 1f) }
    var coldStartSettled by remember(intent) { mutableStateOf(false) }
    val phase = host.phase
    LaunchedEffect(intent, phase, host.reconnecting) {
        when (phase) {
            StreamPhase.CONNECTING -> if (!host.reconnecting && !coldStartSettled) veil.snapTo(1f)
            StreamPhase.LIVE -> if (!coldStartSettled) {
                veil.animateTo(0f, motion.ease(700))
                coldStartSettled = true
                host.onCoverTransitionSettled()
            }
            StreamPhase.ERROR -> if (host.reconnecting || coldStartSettled) veil.snapTo(0f)
            StreamPhase.LEAVING -> veil.animateTo(1f, motion.ease(500))
        }
    }
    if (veil.value > 0f) {
        StreamCoverScene(
            cover,
            Modifier.fillMaxSize().graphicsLayer {
                alpha = veil.value
                if (!motion.reduced && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val radius = (1f - veil.value) * 22.dp.toPx()
                    renderEffect = if (radius > 0.5f) BlurEffect(radius, radius, TileMode.Clamp) else null
                }
            },
        )
    }
}
