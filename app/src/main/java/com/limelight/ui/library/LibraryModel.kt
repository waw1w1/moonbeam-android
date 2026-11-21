package com.limelight.ui.library

import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.limelight.R
import com.limelight.preferences.PreferenceConfiguration
import com.limelight.ui.data.AppUi
import com.limelight.ui.data.AppsState
import com.limelight.ui.data.HostState
import com.limelight.ui.data.HostUi
import com.limelight.ui.data.LibraryBackend
import com.limelight.ui.data.PairStep
import com.limelight.ui.focus.FocusHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Pages that live inside the host capsule once it pours open. */
sealed interface HostPage {
    data object List : HostPage
    data class Actions(val uuid: String) : HostPage
    data object Add : HostPage
    data class SuperScreen(val uuid: String) : HostPage
    data class Details(val uuid: String) : HostPage
    data object NetTest : HostPage
}

sealed interface AppPage {
    data object Actions : AppPage
    data object Details : AppPage
}

data class AppMenu(val uuid: String, val app: AppUi, val page: AppPage = AppPage.Actions)

enum class WakeState(val labelRes: Int) {
    Sending(R.string.ui_wake_sending),
    Waiting(R.string.ui_wake_waiting),
}

/** What fills the stage under the capsules for the selected host. */
sealed interface StageContent {
    data object Searching : StageContent
    data class Offline(val host: HostUi) : StageContent
    data class Unpaired(val host: HostUi) : StageContent
    data class Pairing(val host: HostUi, val step: PairStep) : StageContent
    data class Loading(val host: HostUi) : StageContent
    data class Failed(val host: HostUi, val reason: String, val advice: String) : StageContent
    data class Empty(val host: HostUi, val hiddenCount: Int) : StageContent
    data class NoMatch(val host: HostUi, val query: String) : StageContent
    data class Wall(val host: HostUi, val apps: List<AppUi>) : StageContent
}

/**
 * State of the library screen. Plain Compose state, owned by the activity
 * (which handles configuration changes itself, so nothing needs saving).
 */
@Stable
class LibraryModel(
    val backend: LibraryBackend,
    val hub: FocusHub,
    private val scope: CoroutineScope,
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences("ui_library", Context.MODE_PRIVATE)

    var selected: String? by mutableStateOf(prefs.getString("host", null))
        private set
    /** Bumped on every host switch so covers pour in again. */
    var swapTick by mutableIntStateOf(0)
        private set

    var hostPages: List<HostPage>? by mutableStateOf(null)
        private set
    val hostOpen: Boolean get() = hostPages != null
    var appMenu: AppMenu? by mutableStateOf(null)
        private set

    var searchOpen by mutableStateOf(false)
        private set
    var searchFocusPending by mutableStateOf(false)
        private set
    private val pendingSearchKeys = ArrayDeque<KeyEvent>()
    var query by mutableStateOf("")

    var toast: String? by mutableStateOf(null)
        private set
    private var toastJob: Job? = null

    /** Keys of rows waiting for their second press, with the auto-revert job. */
    val armed = mutableStateMapOf<String, Boolean>()
    private val armJobs = HashMap<String, Job>()

    private val pairing = mutableStateMapOf<String, PairStep>()
    private val pairingJobs = HashMap<String, Job>()
    private val coverRevisions = mutableStateMapOf<String, Int>()
    private val wakingHosts = mutableStateMapOf<String, WakeState>()
    val showHidden = mutableStateMapOf<String, Boolean>()
    var smallIcons by mutableStateOf(false)
        private set
    var textEditing by mutableStateOf(false)
    /** Bumped to make the screen drop keyboard focus from any text field. */
    var clearFocusTick by mutableIntStateOf(0)
        private set

    fun clearTextFocus() {
        textEditing = false
        searchFocusPending = false
        pendingSearchKeys.clear()
        clearFocusTick++
    }

    var ambient: List<Color>? by mutableStateOf(null)

    var coverNetworkTick by mutableIntStateOf(0)
        private set

    fun retryVisibleCovers() {
        val host = selected ?: return
        backend.retryCovers(host)
        coverNetworkTick++
    }

    var streamLaunch: Intent? by mutableStateOf(null)
        private set
    var returningFromStream by mutableStateOf(false)
        private set

    fun requestStream(intent: Intent) {
        if (streamLaunch != null) return
        clearTextFocus()
        streamLaunch = intent
    }

    fun returnFromStream() {
        if (streamLaunch != null) returningFromStream = true
    }

    fun finishStreamTransition() {
        streamLaunch = null
        returningFromStream = false
    }

    /** Runs work that must outlive the panel that started it (pairing, waking, quitting). */
    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)

    fun selectedHost(hosts: List<HostUi>): HostUi? = hosts.firstOrNull { it.uuid == selected }

    fun refreshLayoutPreference() {
        smallIcons = PreferenceConfiguration.getSmallIconMode(context)
    }

    fun wakeState(uuid: String): WakeState? = wakingHosts[uuid]

    internal fun pairingStep(uuid: String): PairStep? = pairing[uuid]

    fun isPairing(uuid: String): Boolean =
        pairing[uuid].let { it == PairStep.Connecting || it is PairStep.ShowPin }

    fun pair(host: HostUi) {
        val uuid = host.uuid
        if (pairingJobs.containsKey(uuid)) return
        pairing[uuid] = PairStep.Connecting
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                backend.pair(uuid) { step ->
                    pairing[uuid] = step
                    if (step == PairStep.Done) toast(context.getString(R.string.ui_paired, host.name))
                }
            } finally {
                pairingJobs.remove(uuid)
                if (pairing[uuid] !is PairStep.Failed) pairing.remove(uuid)
            }
        }
        pairingJobs[uuid] = job
        job.start()
    }

    fun cancelPairing(uuid: String) {
        pairingJobs[uuid]?.cancel()
    }

    fun deleteHost(uuid: String) {
        cancelPairing(uuid)
        pairing.remove(uuid)
        showHidden.remove(uuid)
        coverRevisions[uuid] = coverRevision(uuid) + 1
        backend.delete(uuid)
    }

    fun coverRevision(uuid: String): Int = coverRevisions[uuid] ?: 0

    fun wake(host: HostUi) {
        val uuid = host.uuid
        if (uuid in wakingHosts) return
        wakingHosts[uuid] = WakeState.Sending
        launch {
            try {
                val result = backend.wake(uuid)
                if (!result.ok) {
                    toast(result.message)
                    return@launch
                }

                wakingHosts[uuid] = WakeState.Waiting
                val hosts = withTimeoutOrNull(WAKE_TIMEOUT_MS) {
                    backend.hosts.first { list -> list.none { it.uuid == uuid && it.state != HostState.Online } }
                }
                val online = hosts?.firstOrNull { it.uuid == uuid }
                if (online != null) {
                    toast(context.getString(R.string.ui_host_woke, online.name))
                } else if (hosts == null) {
                    toast(context.getString(R.string.ui_wake_timeout, host.name))
                }
            } finally {
                wakingHosts.remove(uuid)
            }
        }
    }

    /** Picks a sensible host when none is chosen or the chosen one vanished. */
    fun reconcile(hosts: List<HostUi>) {
        if (hosts.isEmpty()) return
        if (hosts.any { it.uuid == selected }) {
            backend.selectHost(selected, userInitiated = false)
            return
        }
        val pick = hosts.firstOrNull { it.state == HostState.Online && it.paired && it.runningAppId != 0 }
            ?: hosts.firstOrNull { it.state == HostState.Online && it.paired }
            ?: hosts.first()
        select(pick.uuid, user = false)
    }

    fun select(uuid: String, user: Boolean = true) {
        if (uuid == selected && !user) return
        val changed = uuid != selected
        selected = uuid
        prefs.edit().putString("host", uuid).apply()
        if (changed) {
            swapTick++
            disarmAll()
        }
        backend.selectHost(uuid, userInitiated = user)
    }

    fun cycleHost(hosts: List<HostUi>, d: Int) {
        if (hosts.size < 2) return
        val i = hosts.indexOfFirst { it.uuid == selected }.coerceAtLeast(0)
        select(hosts[(i + d + hosts.size) % hosts.size].uuid)
        hub.ensureFocus()
    }

    fun stage(hosts: List<HostUi>, apps: AppsState?): StageContent {
        val h = selectedHost(hosts) ?: return StageContent.Searching
        val step = pairing[h.uuid]
        if (step == PairStep.Connecting || step is PairStep.ShowPin) return StageContent.Pairing(h, step)
        if (h.state == HostState.Offline) return StageContent.Offline(h)
        if (step is PairStep.Failed && !h.paired) return StageContent.Pairing(h, step)
        if (h.state == HostState.Online && !h.paired) return StageContent.Unpaired(h)
        return when (apps) {
            null, AppsState.Loading -> StageContent.Loading(h)
            is AppsState.Failed -> if (h.state == HostState.Online) StageContent.Failed(h, apps.reason, apps.advice) else StageContent.Loading(h)
            is AppsState.Ready -> {
                val all = apps.apps
                val visible = if (showHidden[h.uuid] == true) all else all.filter { !it.hidden }
                // The running game comes first; the backend already sorted the rest
                val ordered = visible.sortedBy { it.id != h.runningAppId }
                val q = query.trim()
                when {
                    all.isEmpty() || visible.isEmpty() -> StageContent.Empty(h, all.count { it.hidden })
                    q.isNotEmpty() -> {
                        val hit = ordered.filter { it.name.contains(q, ignoreCase = true) }
                        if (hit.isEmpty()) StageContent.NoMatch(h, q) else StageContent.Wall(h, hit)
                    }
                    else -> StageContent.Wall(h, ordered)
                }
            }
        }
    }

    // ---- host capsule ----------------------------------------------------

    fun openHosts(page: HostPage = HostPage.List) {
        appMenu = null
        hostPages = listOf(page)
        hub.enterScope(SCOPE_HOSTS, focus = if (page == HostPage.List) "host:$selected" else null)
    }

    fun pushHostPage(page: HostPage) {
        disarmAll()
        hostPages = (hostPages ?: emptyList()) + page
        hub.enterScope(SCOPE_HOSTS, focus = null)
        hub.setFocus(null)
    }

    /** B / back inside the host capsule: one page up, then close. */
    fun popHostPage(): Boolean {
        val pages = hostPages ?: return false
        disarmAll()
        if (pages.size > 1) {
            hostPages = pages.dropLast(1)
            hub.setFocus(null)
            return true
        }
        closeHosts()
        return true
    }

    fun closeHosts() {
        if (hostPages == null) return
        hostPages = null
        disarmAll()
        hub.enterScope(SCOPE_LIBRARY, focus = KEY_HOST_FACE)
    }

    // ---- app panel -------------------------------------------------------

    fun openApp(uuid: String, app: AppUi) {
        hostPages = null
        appMenu = AppMenu(uuid, app)
        hub.enterScope(SCOPE_APP, focus = null)
    }

    fun appPage(page: AppPage) {
        val m = appMenu ?: return
        disarmAll()
        appMenu = m.copy(page = page)
        hub.setFocus(null)
    }

    fun closeApp(): Boolean {
        val m = appMenu ?: return false
        if (m.page != AppPage.Actions) {
            appPage(AppPage.Actions)
            return true
        }
        appMenu = null
        disarmAll()
        hub.enterScope(SCOPE_LIBRARY, focus = "cover:${m.app.id}", scroll = true)
        return true
    }

    /** Closes the app panel whatever page it is on (tap outside). */
    fun closeAppFully() {
        val m = appMenu ?: return
        appMenu = null
        disarmAll()
        hub.enterScope(SCOPE_LIBRARY, focus = "cover:${m.app.id}", scroll = false)
    }

    // ---- search ----------------------------------------------------------

    fun openSearch() {
        searchOpen = true
        requestSearchFocus()
    }

    fun requestSearchFocus() {
        if (searchOpen && !textEditing) searchFocusPending = true
    }

    fun onSearchFocusChanged(focused: Boolean) {
        textEditing = focused
        if (focused) searchFocusPending = false
    }

    fun bufferSearchKey(event: KeyEvent): Boolean {
        if (!searchFocusPending) return false
        if (event.action == KeyEvent.ACTION_UP) {
            val sawKeyDown = pendingSearchKeys.any {
                it.deviceId == event.deviceId && it.keyCode == event.keyCode && it.action == KeyEvent.ACTION_DOWN
            }
            if (!sawKeyDown) return false
        }
        if (pendingSearchKeys.size < 64) pendingSearchKeys.addLast(KeyEvent(event))
        return true
    }

    fun takeSearchKeys(): List<KeyEvent> {
        if (!searchOpen || !textEditing || pendingSearchKeys.isEmpty()) return emptyList()
        val keys = pendingSearchKeys.toList()
        pendingSearchKeys.clear()
        return keys
    }

    fun closeSearch() {
        searchOpen = false
        query = ""
        clearTextFocus()
        hub.setFocus(KEY_SEARCH)
    }

    // ---- feedback --------------------------------------------------------

    fun toast(text: String?) {
        if (text.isNullOrBlank()) return
        toast = text
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(2400)
            toast = null
        }
    }

    /** Two-step confirmation: the first press arms the row, the second runs [action]. */
    fun twoStep(key: String, action: () -> Unit) {
        if (armed[key] == true) {
            disarm(key)
            action()
            return
        }
        armed[key] = true
        armJobs[key]?.cancel()
        armJobs[key] = scope.launch {
            delay(4000)
            armed.remove(key)
        }
    }

    private fun disarm(key: String) {
        armed.remove(key)
        armJobs.remove(key)?.cancel()
    }

    fun disarmAll() {
        armJobs.values.forEach { it.cancel() }
        armJobs.clear()
        armed.clear()
    }

    /** Back for the whole screen; false when there is nothing to close. */
    fun back(): Boolean = when {
        streamLaunch != null -> true
        // B while typing a search closes the search, like the prototype's Esc
        textEditing && searchOpen -> { closeSearch(); true }
        textEditing -> { clearTextFocus(); true }
        appMenu != null -> closeApp()
        hostPages != null -> popHostPage()
        searchOpen -> { closeSearch(); true }
        else -> false
    }

    val canGoBack: Boolean get() = streamLaunch != null || textEditing || appMenu != null || hostPages != null || searchOpen

    companion object {
        private const val WAKE_TIMEOUT_MS = 30_000L

        const val SCOPE_LIBRARY = "library"
        const val SCOPE_HOSTS = "hosts"
        const val SCOPE_APP = "app"
        const val KEY_HOST_FACE = "hostFace"
        const val KEY_SEARCH = "tool:search"
        const val KEY_SETTINGS = "tool:settings"
        const val KEY_SEARCH_FIELD = "search:field"
        const val KEY_SEARCH_CLOSE = "search:close"
    }
}
