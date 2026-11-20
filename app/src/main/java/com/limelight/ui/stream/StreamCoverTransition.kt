package com.limelight.ui.stream

import android.app.Activity
import android.content.Intent
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import java.util.UUID

internal data class StreamCover(val title: String, val art: CoverArt?)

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

@Composable
internal fun StreamCoverArtwork(cover: StreamCover, modifier: Modifier = Modifier, titleAlpha: Float = 1f) {
    Box(modifier.background(Color(0xFF1A1D25))) {
        CoverArtwork(cover.art, cover.title)
        if (titleAlpha > 0f && cover.title.isNotBlank()) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = titleAlpha }.background(
                Brush.verticalGradient(0.605f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.62f)),
            ))
            BasicText(
                cover.title,
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp).graphicsLayer { alpha = titleAlpha },
                style = Type.CoverTitle,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The full cover is already in place when the window opens. Video is revealed beneath it. */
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
        StreamCoverArtwork(
            cover,
            Modifier.fillMaxSize().graphicsLayer {
                alpha = veil.value
                if (!motion.reduced && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val radius = (1f - veil.value) * 22.dp.toPx()
                    renderEffect = if (radius > 0.5f) BlurEffect(radius, radius, TileMode.Clamp) else null
                }
            },
            titleAlpha = if (cover.art == null || cover.art is CoverArt.Missing) 1f else 0f,
        )
    }
}
