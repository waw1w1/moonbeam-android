package com.limelight.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Design tokens translated from DESIGN.md and the approved prototype
 * (.impeccable/prototype/index.html). Every length is dp, every text size sp.
 */
object Palette {
    val Stage = Color(0xFFFAFCFF)
    val PaperInk = Color(0xFF192D43)
    val PaperSecondary = Color(0xFF44596E)
    val PaperAccent = Color(0xFF225B91)
    val Ink = PaperInk
    val Ink2 = PaperSecondary
    val Accent = PaperAccent
    val OnAccent = Color(0xFF06121F)
    val AccentDot = Color(0xFF0A7A3C)
    val PrimaryFill = Color(111, 176, 255).copy(alpha = 0.90f)
    val Ok = Color(0xFF13704D)
    val Warn = Color(0xFF975008)
    val Bad = Color(0xFFAC342C)

    /** Library glass tint, drawn over a blurred and saturated backdrop. */
    val LibraryTint = Stage.copy(alpha = 0.76f)
    /** Below Android 12 there is no backdrop blur, so the tint has to carry legibility alone. */
    val LibraryTintNoBlur = Stage.copy(alpha = 0.90f)
    val StreamTint = Color(0xFFEDF5FC)
    val VideoInk = Color(0xFFF2F8FF)
    val VideoSecondary = Color(0xFFD4E4F3)
    val VideoWarning = Color(0xFFFFC27D)
    val VideoDanger = Color(0xFFFFAAA2)
    val Scrim = Color(8, 9, 13)

    val OfflineAmbient = listOf(Color(0xFFFBFCFF), Color(0xFF95BBE3), Color(0xFFB4ABDF), Color(0xFF9BD7D0))
}

object Dimens {
    val CapsuleHeight = 56.dp
    val CapsuleTop = 22.dp
    val Margin = 40.dp
    val ToolButtonW = 52.dp
    val ToolButtonH = 48.dp
    val IconSize = 22.dp
    val HostListWidth = 372.dp
    val HostRowHeight = 64.dp
    val CoverW = 200.dp
    val CoverH = 300.dp
    val CoverRadius = 20.dp
    val CoverRowGap = 30.dp
    val WallTop = 116.dp
    val WallBottom = 76.dp
    val EdgeBand = 124.dp
    val LensCoverPad = 8.dp
    val LensCoverRadius = 29.dp
    val LensSoftPad = 4.dp
    val PillHeight = 52.dp
    val RowMinHeight = 52.dp
    val MinTouch = 48.dp
}

/** Spring parameters from the prototype (mass 1). */
object Springs {
    val GlassSlide = SpringParam(215f, 0.52f)
    val LensPosition = SpringParam(420f, 0.83f)
    val LensSize = SpringParam(420f, 0.88f)
    val HostOpen = SpringParam(230f, 0.73f)
    val OrbPosition = SpringParam(280f, 0.63f)
    val OrbOpen = SpringParam(210f, 0.76f)
    val OrbAlert = SpringParam(240f, 0.77f)
    val OrbShow = SpringParam(260f, 0.62f)
    val IslandHeight = SpringParam(260f, 0.84f)
    val CoverFill = SpringParam(150f, 1.0f)
    /** CSS `cubic-bezier(.2,1.3,.35,1)` over 0.5s, used for the cover lift. */
    val CoverLift = SpringParam(300f, 0.62f)
}

@Immutable
data class SpringParam(val stiffness: Float, val damping: Float)

/** CSS `cubic-bezier(.16,1,.3,1)`: the prototype's ease-out. */
val EaseOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/**
 * Motion policy. When the system turns animations off, every movement becomes a
 * cross-fade no longer than 120 ms (DESIGN.md, 动效).
 */
@Immutable
class Motion(val reduced: Boolean) {
    fun <T> spring(p: SpringParam): AnimationSpec<T> =
        if (reduced) snap() else spring(dampingRatio = p.damping, stiffness = p.stiffness)

    fun <T> ease(durationMs: Int, delayMs: Int = 0): FiniteAnimationSpec<T> =
        if (reduced) tween(minOf(durationMs, 120)) else tween(durationMs, delayMs, EaseOut)

    fun <T> water(durationMs: Int, delayMs: Int = 0): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(durationMs, delayMs, CubicBezierEasing(.26f, .08f, .24f, 1f))

    companion object {
        fun from(context: Context): Motion {
            val scale = try {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            } catch (e: Exception) {
                1f
            }
            return Motion(scale == 0f)
        }
    }
}

val LocalMotion = staticCompositionLocalOf { Motion(false) }

/** One family (Roboto plus the system CJK face), the prototype's type ramp. */
object Type {
    private val glassShadow = Shadow(Color.White.copy(alpha = 0.5f), Offset(0f, 2f), 12f)

    fun style(
        size: TextUnit,
        weight: FontWeight = FontWeight.Normal,
        color: Color = Palette.Ink,
        lineHeight: TextUnit = TextUnit.Unspecified,
        tabular: Boolean = false,
        onGlass: Boolean = false,
        letterSpacing: TextUnit = TextUnit.Unspecified,
    ) = TextStyle(
        fontSize = size,
        fontWeight = weight,
        color = color,
        lineHeight = lineHeight,
        letterSpacing = letterSpacing,
        fontFeatureSettings = if (tabular) "tnum" else null,
        shadow = if (onGlass) glassShadow else null,
    )

    val Display = style(34.sp, FontWeight.Bold, letterSpacing = (-0.01).em)
    val CoverTitle = style(25.sp, FontWeight.ExtraBold, color = Color.White, lineHeight = 27.sp, letterSpacing = 0.01.em)
    val Title = style(22.sp, FontWeight.Bold)
    val Body = style(17.sp, color = Palette.Ink2, lineHeight = 24.sp)
    val Label = style(17.sp, FontWeight.SemiBold)
    val Button = style(16.sp, FontWeight.SemiBold)
    val Row = style(15.sp)
    val Small = style(14.sp, color = Palette.Ink2)
    val Caption = style(13.sp, color = Palette.Ink2)
}

@Composable
fun rememberMotion(context: Context): Motion {
    val policy = remember(context) { mutableStateOf(Motion.from(context)) }
    DisposableEffect(context) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { policy.value = Motion.from(context) }
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return policy.value
}
