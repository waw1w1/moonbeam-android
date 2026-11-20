package com.limelight.ui.data

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.limelight.nvstream.SuperScreenConfig
import com.limelight.nvstream.StreamStartPolicy
import kotlinx.coroutines.flow.StateFlow

enum class HostState { Online, Offline, Unknown }

@Immutable
data class HostUi(
    val uuid: String,
    val name: String,
    val state: HostState,
    val paired: Boolean,
    /** 0 when nothing runs. */
    val runningAppId: Int,
    /** Resolved from the host's app list when known. */
    val runningAppName: String?,
    val supportsSuperScreen: Boolean,
    val superScreenEnabled: Boolean,
    val nvidiaServer: Boolean,
    val canWake: Boolean,
)

@Immutable
data class AppUi(
    val id: Int,
    val name: String,
    val hdr: Boolean,
    val hidden: Boolean,
)

/** What the library shows for one host's apps. */
sealed interface AppsState {
    data object Loading : AppsState
    data class Ready(val apps: List<AppUi>) : AppsState
    /** The list could not be fetched: why, and what the user can do about it. */
    data class Failed(val reason: String, val advice: String) : AppsState
}

/** Box art, decoded and ready to draw, plus the four ambient colours taken from it. */
@Immutable
sealed interface CoverArt {
    val palette: List<Color>

    class Image(
        val bitmap: ImageBitmap,
        val source: Bitmap?,
        override val palette: List<Color>,
        /** Width / height of the original art; the cached bitmap may be resampled to another shape. */
        val aspect: Float = 0f,
    ) : CoverArt
    /** Vector art (only the debug demo source uses it). */
    class Painted(val paint: DrawScope.() -> Unit, override val palette: List<Color>) : CoverArt
    class Missing(colors: List<Color>) : CoverArt {
        override val palette = colors.takeIf { it.size >= 4 } ?: CoverCache.NeutralPalette
    }
}

sealed interface PairStep {
    data object Connecting : PairStep
    data class ShowPin(val pin: String) : PairStep
    data object Done : PairStep
    data class Failed(val message: String) : PairStep
}

/** Outcome of a one-shot action; [message] is shown in the hint bar or in place. */
data class ActionResult(val ok: Boolean, val message: String?)

/**
 * Everything the library needs from the backend. The real implementation wraps
 * ComputerManagerService and the existing helpers; the debug build adds a demo
 * source with the prototype's sample data.
 */
interface LibraryBackend {
    /** Known hosts, sorted by name. */
    val hosts: StateFlow<List<HostUi>>
    /** False until the host manager is up and the first poll is running. */
    val ready: StateFlow<Boolean>

    fun apps(uuid: String): StateFlow<AppsState>

    /** The activity is in the foreground: poll hosts and the given host's apps. */
    fun start()
    fun stop()
    fun destroy()

    /** The user is looking at this host now; its app list is polled. */
    fun selectHost(uuid: String?, userInitiated: Boolean)

    suspend fun loadCover(uuid: String, app: AppUi): CoverArt
    fun retryCovers(uuid: String) {}

    suspend fun pair(uuid: String, onStep: (PairStep) -> Unit)
    suspend fun unpair(uuid: String): ActionResult
    suspend fun wake(uuid: String): ActionResult
    fun delete(uuid: String)
    suspend fun quit(uuid: String, appId: Int): ActionResult
    suspend fun testNetwork(): String
    suspend fun addHost(input: String): ActionResult

    fun hostDetails(uuid: String): String
    fun appDetails(uuid: String, appId: Int): String

    /** An intent for the existing Game activity, or null with a reason. */
    fun startIntent(uuid: String, app: AppUi): Pair<Intent?, String?> =
        startIntent(uuid, app, StreamStartPolicy.START_OR_RESUME)

    fun startIntent(uuid: String, app: AppUi, startPolicy: StreamStartPolicy): Pair<Intent?, String?>
    fun setHidden(uuid: String, appId: Int, hidden: Boolean)
    fun canPinShortcut(): Boolean
    fun pinShortcut(uuid: String, app: AppUi, art: CoverArt?): Boolean

    fun superScreen(uuid: String): SuperScreenConfig
    fun saveSuperScreen(uuid: String, config: SuperScreenConfig)

    val isDemo: Boolean get() = false
}
