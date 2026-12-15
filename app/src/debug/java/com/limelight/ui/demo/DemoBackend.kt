package com.limelight.ui.demo

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.limelight.Game
import com.limelight.R
import com.limelight.clientText
import com.limelight.nvstream.StreamStartPolicy
import com.limelight.nvstream.SuperScreenConfig
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.preferences.SuperScreenSettings
import com.limelight.ui.data.ActionResult
import com.limelight.ui.data.AppUi
import com.limelight.ui.data.AppsState
import com.limelight.ui.data.CoverArt
import com.limelight.ui.data.CoverCache
import com.limelight.ui.data.HostState
import com.limelight.ui.data.HostUi
import com.limelight.ui.data.LibraryBackend
import com.limelight.ui.data.PairStep
import com.limelight.utils.ShortcutHelper
import com.limelight.utils.ServerHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Debug-only stand-in for real hosts: the prototype's three hosts, apps and
 * covers, plus optional hosts that show the remaining states. Selected with
 * `adb shell am start ... --es demo <scenario>`.
 */
class DemoBackend(private val activity: Activity, private val scenario: String) : LibraryBackend {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private class DemoHost(
        var host: HostUi,
        var appKeys: List<String>,
        val apps: MutableStateFlow<AppsState>,
        var hidden: MutableSet<Int> = mutableSetOf(),
        var failure: AppsState.Failed? = null,
        var neverLoads: Boolean = false,
    )

    private val hostMap = LinkedHashMap<String, DemoHost>()
    private val attemptedCovers = mutableSetOf<Int>()
    private val _hosts = MutableStateFlow<List<HostUi>>(emptyList())
    override val hosts: StateFlow<List<HostUi>> = _hosts
    private val _ready = MutableStateFlow(false)
    override val ready: StateFlow<Boolean> = _ready
    override val isDemo: Boolean get() = true

    init {
        if (scenario != "none") {
            add("demo-study", "书房 PC", HostState.Online, true, "tide", listOf("tide", "ashen", "zero", "beacon", "kite", "iron", "well", "halcyon", "echo", "polar", "courier", "night", "desk", "steam"))
            add("demo-living", "客厅主机", HostState.Online, true, null, listOf("ferry", "snow", "ember", "isles", "desk", "steam"))
            add("demo-work", "工作站", HostState.Offline, true, null, listOf("cad", "desk"))
            if (scenario == "loading") hostMap["demo-study"]!!.neverLoads = true
            if (scenario == "states") {
                add("demo-bedroom", "卧室笔记本", HostState.Online, false, null, listOf("desk", "steam"))
                add("demo-media", "影音小主机", HostState.Online, true, null, emptyList())
                add("demo-old", "旧电脑", HostState.Online, true, null, emptyList()).failure = AppsState.Failed(
                    activity.clientText(R.array.ui_error_host_said, 503, "Service Unavailable"),
                    activity.clientText(R.array.ui_advice_restart_host),
                )
            }
        }
        scope.launch {
            delay(300)
            _ready.value = true
            publish()
            for (h in hostMap.values) refreshApps(h)
        }
    }

    private fun add(uuid: String, name: String, state: HostState, paired: Boolean, running: String?, apps: List<String>): DemoHost {
        val h = HostUi(
            uuid = uuid, name = name, state = state, paired = paired,
            runningAppId = running?.let { DemoArt.IDS[it] } ?: 0,
            runningAppName = running?.let { DemoArt.ALL[it]!!.title },
            supportsSuperScreen = uuid == "demo-study", superScreenEnabled = false,
            nvidiaServer = false, canWake = true,
        )
        return DemoHost(h, apps, MutableStateFlow(AppsState.Loading)).also { hostMap[uuid] = it }
    }

    private fun publish() {
        _hosts.value = hostMap.values.map {
            it.host.copy(superScreenEnabled = SuperScreenSettings.load(activity, it.host.uuid).enabled)
        }
    }

    private fun refreshApps(h: DemoHost) {
        if (h.neverLoads) return
        h.failure?.let { h.apps.value = it; return }
        val apps = h.appKeys.map { key ->
            val id = DemoArt.IDS[key]!!
            AppUi(id, DemoArt.ALL[key]!!.title, hdr = key == "zero", hidden = id in h.hidden)
        }
        val extra = if (scenario == "long-library" && h.host.uuid == "demo-study") {
            (1..120).map { n ->
                val id = 10000 + n
                AppUi(id, "Library Game " + n.toString().padStart(3, '0'), hdr = false, hidden = id in h.hidden)
            }
        } else emptyList()
        h.apps.value = AppsState.Ready(apps + extra)
    }

    private fun update(uuid: String, change: (HostUi) -> HostUi) {
        val h = hostMap[uuid] ?: return
        h.host = change(h.host)
        publish()
    }

    override fun apps(uuid: String): StateFlow<AppsState> = hostMap[uuid]?.apps ?: MutableStateFlow(AppsState.Loading)
    override fun start() {}
    override fun stop() {}
    override fun destroy() = scope.cancel()
    override fun selectHost(uuid: String?, userInitiated: Boolean) {}

    override suspend fun loadCover(uuid: String, app: AppUi): CoverArt {
        if (scenario == "recovery" && attemptedCovers.add(app.id)) return CoverArt.Missing(CoverCache.NeutralPalette)
        val key = DemoArt.IDS.entries.firstOrNull { it.value == app.id }?.key ?: return CoverArt.Missing(CoverCache.NeutralPalette)
        val art = DemoArt.ALL[key]!!
        return CoverArt.Painted({ art.draw(this) }, art.c)
    }

    override suspend fun pair(uuid: String, onStep: (PairStep) -> Unit) {
        onStep(PairStep.Connecting)
        delay(700)
        onStep(PairStep.ShowPin("4071"))
        delay(6000)
        update(uuid) { it.copy(paired = true) }
        hostMap[uuid]?.let { refreshApps(it) }
        onStep(PairStep.Done)
    }

    override suspend fun unpair(uuid: String): ActionResult {
        delay(500)
        update(uuid) { it.copy(paired = false) }
        return ActionResult(true, activity.clientText(R.array.unpair_success).trim())
    }

    override suspend fun wake(uuid: String): ActionResult {
        scope.launch {
            delay(2600)
            if (scenario == "recovery") return@launch
            update(uuid) { it.copy(state = HostState.Online) }
            hostMap[uuid]?.let { refreshApps(it) }
        }
        return ActionResult(true, activity.clientText(R.array.wol_waking_msg))
    }

    override fun delete(uuid: String) {
        hostMap.remove(uuid)
        publish()
    }

    override suspend fun quit(uuid: String, appId: Int): ActionResult {
        delay(800)
        val host = hostMap[uuid]?.host
        if (host == null || !StreamStartPolicy.matchesRunningApp(appId, host.runningAppId)) {
            return ActionResult(false, activity.clientText(R.array.ui_running_app_changed))
        }
        val name = host.runningAppName.orEmpty()
        update(uuid) { it.copy(runningAppId = 0, runningAppName = null) }
        return ActionResult(true, activity.clientText(R.array.applist_quit_success).trim() + " " + name)
    }

    override suspend fun testNetwork(): String {
        delay(2000)
        return activity.clientText(R.array.nettest_text_success)
    }

    override suspend fun addHost(input: String): ActionResult {
        delay(1500)
        if (input.contains("fail")) return ActionResult(false, activity.clientText(R.array.addpc_fail))
        val uuid = "demo-manual-" + input.hashCode()
        add(uuid, input.trim(), HostState.Online, false, null, listOf("desk"))
        publish()
        return ActionResult(true, activity.clientText(R.array.addpc_success).trim())
    }

    override fun hostDetails(uuid: String): String {
        val h = hostMap[uuid]?.host ?: return ""
        return "Name: ${h.name}\nState: ${h.state.name.uppercase()}\nActive Address: 192.168.1.20:47989\nUUID: $uuid\n" +
            "Local Address: 192.168.1.20:47989\nRemote Address: null\nIPv6 Address: null\nManual Address: null\n" +
            "MAC Address: 3C:7C:3F:12:9A:40\nPair State: ${if (h.paired) "PAIRED" else "NOT_PAIRED"}\n" +
            "Running Game ID: ${h.runningAppId}\nHTTPS Port: 47984\n" +
            if (scenario == "long-library") (1..32).joinToString("\n") { "Diagnostic line $it" } else ""
    }

    override fun appDetails(uuid: String, appId: Int): String {
        val key = DemoArt.IDS.entries.firstOrNull { it.value == appId }?.key ?: return ""
        return NvApp(DemoArt.ALL[key]!!.title, appId, key == "zero").toString()
    }

    override fun startIntent(uuid: String, app: AppUi, startPolicy: StreamStartPolicy): Pair<Intent?, String?> {
        val h = hostMap[uuid]?.host ?: return null to null
        val action = startPolicy.actionFor(app.id, h.runningAppId)
        if (action == StreamStartPolicy.Action.REJECT) {
            val message = when {
                startPolicy.isResumeOnly -> R.array.ui_resume_unavailable
                startPolicy.confirmedAppId != 0 -> R.array.ui_running_app_changed
                else -> R.array.ui_launch_other_running
            }
            return null to activity.clientText(message)
        }
        val intent = Intent(activity, DemoStreamActivity::class.java)
            .putExtra(Game.EXTRA_APP_NAME, app.name)
            .putExtra(Game.EXTRA_APP_ID, app.id)
            .putExtra(Game.EXTRA_APP_HDR, app.hdr)
            .putExtra(Game.EXTRA_PC_UUID, uuid)
            .putExtra(Game.EXTRA_PC_NAME, h.name)
            .putExtra(DemoStreamActivity.EXTRA_HAS_SUPER_SCREEN, h.supportsSuperScreen)
            .putExtra(DemoStreamActivity.EXTRA_SCENE, activity.intent.getStringExtra("demoStream"))
        // Exercise the production connection, error and retry UI with no streaming host.
        if (scenario == "connection-failure") {
            intent.setClass(activity, Game::class.java)
                .putExtra(Game.EXTRA_HOST, "127.0.0.1")
                .putExtra(Game.EXTRA_PORT, 47989)
                .putExtra(Game.EXTRA_HTTPS_PORT, 47984)
                .putExtra(Game.EXTRA_UNIQUEID, "0123456789ABCDEF")
            ServerHelper.setStartPolicy(intent, startPolicy)
        } else if (action != StreamStartPolicy.Action.RESUME) {
            update(uuid) { it.copy(runningAppId = app.id, runningAppName = app.name) }
        }
        return intent to null
    }

    fun onStreamResult(intent: Intent) {
        val uuid = intent.getStringExtra(Game.EXTRA_PC_UUID) ?: return
        val app = intent.getIntExtra(Game.EXTRA_APP_ID, -1)
        if (intent.getBooleanExtra(DemoStreamActivity.EXTRA_QUIT, false)) {
            update(uuid) {
                if (StreamStartPolicy.matchesRunningApp(app, it.runningAppId)) {
                    it.copy(runningAppId = 0, runningAppName = null)
                } else it
            }
        }
    }

    override fun setHidden(uuid: String, appId: Int, hidden: Boolean) {
        val h = hostMap[uuid] ?: return
        if (hidden) h.hidden.add(appId) else h.hidden.remove(appId)
        refreshApps(h)
    }

    override fun canPinShortcut(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    override fun pinShortcut(uuid: String, app: AppUi, art: CoverArt?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val h = hostMap[uuid]?.host ?: return false
        val bmp = Bitmap.createBitmap(216, 324, Bitmap.Config.ARGB_8888)
        if (art is CoverArt.Painted) {
            val canvas = androidx.compose.ui.graphics.Canvas(bmp.asImageBitmap())
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(216f, 324f)) { art.paint(this) }
        }
        val details = ComputerDetails().apply { this.uuid = uuid; name = h.name }
        return ShortcutHelper(activity).createPinnedGameShortcut(details, NvApp(app.name, app.id, app.hdr), bmp)
    }

    override fun superScreen(uuid: String): SuperScreenConfig = SuperScreenSettings.load(activity, uuid)

    override fun saveSuperScreen(uuid: String, config: SuperScreenConfig) {
        SuperScreenSettings.save(activity, uuid, config)
        publish()
    }
}
