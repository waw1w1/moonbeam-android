package com.limelight.ui.data

import android.app.Activity
import android.app.ActivityManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ShortcutManager
import android.os.Build
import android.os.IBinder
import com.limelight.LimeLog
import com.limelight.R
import com.limelight.clientText
import com.limelight.binding.PlatformBinding
import com.limelight.computers.ComputerManagerListener
import com.limelight.computers.ComputerManagerService
import com.limelight.nvstream.SuperScreenConfig
import com.limelight.nvstream.StreamStartPolicy
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.HostHttpResponseException
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.NvHTTP
import com.limelight.nvstream.http.PairingManager
import com.limelight.nvstream.jni.MoonBridge
import com.limelight.nvstream.wol.WakeOnLanSender
import com.limelight.preferences.SuperScreenSettings
import com.limelight.utils.CacheHelper
import com.limelight.utils.ServerHelper
import com.limelight.utils.ShortcutHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParserException
import java.io.FileNotFoundException
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/**
 * The real backend: ComputerManagerService for discovery and polling, the
 * existing NvHTTP / PairingManager / WakeOnLanSender calls for actions, and the
 * three-level cover cache. It does what PcView, AppView and
 * AddComputerManually did, without their UI.
 */
class CmsBackend(private val activity: Activity) : LibraryBackend {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val shortcuts = ShortcutHelper(activity)
    private val covers by lazy { CoverCache(activity) }

    @Volatile private var binder: ComputerManagerService.ComputerManagerBinder? = null
    private var bound = false

    /** Live objects owned by the service, keyed by UUID. */
    private val computers = ConcurrentHashMap<String, ComputerDetails>()
    private val appLists = ConcurrentHashMap<String, List<NvApp>>()
    private val lastRaw = ConcurrentHashMap<String, String>()
    private val appStates = ConcurrentHashMap<String, MutableStateFlow<AppsState>>()
    private val pairedBefore = ConcurrentHashMap<String, Boolean>()
    private val shortcutNames = mutableMapOf<String, String>()
    private val listLoads = mutableMapOf<String, Job>()
    private val requestedLists = mutableMapOf<String, String?>()

    private val _hosts = MutableStateFlow<List<HostUi>>(emptyList())
    override val hosts: StateFlow<List<HostUi>> = _hosts
    private val _ready = MutableStateFlow(false)
    override val ready: StateFlow<Boolean> = _ready

    @Volatile private var foreground = true
    @Volatile private var polling = false
    @Volatile private var frozen = false
    private var selected: String? = null
    private var poller: ComputerManagerService.ApplistPoller? = null
    private var pollerUuid: String? = null
    private var watchdog: Job? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val local = service as ComputerManagerService.ComputerManagerBinder
            Thread {
                local.waitForReady()
                binder = local
                main.launch {
                    _ready.value = true
                    startPolling()
                    selected?.let { startAppPoller(it) }
                }
                // Generate the client certificate early to avoid discovery delays
                PlatformBinding.getCryptoProvider(activity).clientCertificate
            }.start()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            binder = null
        }
    }

    init {
        bound = activity.bindService(Intent(activity, ComputerManagerService::class.java), connection, Service.BIND_AUTO_CREATE)
    }

    private val listener = ComputerManagerListener { details ->
        val uuid = details.uuid ?: return@ComputerManagerListener
        if (frozen) return@ComputerManagerListener
        main.launch {
            // An in-flight poll may still report the old object after deletion.
            if (frozen || binder?.getComputer(uuid) !== details) return@launch
            val previous = computers.put(uuid, details)
            if (previous != null && previous !== details) {
                listLoads.remove(uuid)?.cancel()
                requestedLists.remove(uuid)
            }
            onHostChanged(details)
        }
    }

    private fun onHostChanged(details: ComputerDetails) {
        val uuid = details.uuid
        val paired = details.pairState == PairingManager.PairState.PAIRED
        if (paired || details.runningGameId != 0 || uuid == selected) requestAppList(details)
        if (!paired || details.state != ComputerDetails.State.ONLINE) shortcutNames.remove(uuid)
        if (details.state == ComputerDetails.State.ONLINE) {
            val previouslyPaired = pairedBefore.put(uuid, paired)
            if (paired) {
                if (shortcutNames.put(uuid, details.name.orEmpty()) != details.name) {
                    shortcuts.createAppViewShortcutForOnlineHost(details)
                }
                if (previouslyPaired != true) {
                    restoreGameShortcuts(details)
                }
            } else if (previouslyPaired == true) {
                // Same as AppView: the host forgot us, so its shortcuts stop working
                shortcuts.disableComputerShortcut(details, activity.clientText(R.array.scut_not_paired))
            }
        }
        publishHosts()
        if (uuid == selected && details.state == ComputerDetails.State.ONLINE && paired && poller == null) {
            startAppPoller(uuid)
        }
    }

    private fun publishHosts() {
        _hosts.value = computers.values.map { it.toUi() }.sortedBy { it.name.lowercase() }
    }

    private fun ComputerDetails.toUi(): HostUi {
        val ss = SuperScreenSettings.load(activity, uuid)
        val running = runningGameId
        val runningName = if (running != 0) appLists[uuid]?.firstOrNull { it.appId == running }?.appName else null
        return HostUi(
            uuid = uuid,
            name = name ?: uuid,
            state = when (state) {
                ComputerDetails.State.ONLINE -> HostState.Online
                ComputerDetails.State.OFFLINE -> HostState.Offline
                else -> HostState.Unknown
            },
            paired = pairState == PairingManager.PairState.PAIRED,
            runningAppId = running,
            runningAppName = runningName,
            supportsSuperScreen = supportsSuperScreen,
            superScreenEnabled = ss.enabled,
            nvidiaServer = nvidiaServer,
            canWake = macAddress != null,
        )
    }

    // Only the latest request for a host may publish. A live list supersedes a
    // disk read, while ordinary status polls can temporarily have no raw list.
    private fun requestAppList(details: ComputerDetails) {
        val uuid = details.uuid
        val raw = details.rawAppList
        if (raw == null && (requestedLists.containsKey(uuid) || appLists.containsKey(uuid))) return
        if (raw != null && requestedLists[uuid] == raw) return
        listLoads.remove(uuid)?.cancel()
        requestedLists[uuid] = raw
        if (raw != null && lastRaw[uuid] == raw) return
        listLoads[uuid] = main.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val text = raw ?: CacheHelper.readInputStreamToString(
                        CacheHelper.openCacheFileForInput(activity.cacheDir, "applist", uuid))
                    text to NvHTTP.getAppListByReader(StringReader(text))
                } catch (_: IOException) {
                    null
                } catch (_: XmlPullParserException) {
                    null
                }
            }
            if (computers[uuid] !== details) return@launch
            listLoads.remove(uuid)
            if (result == null) {
                if (raw != null) requestedLists.remove(uuid)
                return@launch
            }
            val (text, list) = result
            lastRaw[uuid] = text
            val old = appLists.put(uuid, list)
            if (pairedBefore[uuid] == true) syncAppShortcuts(details, old, list)
            appStates[uuid]?.value = AppsState.Ready(toUi(uuid, list))
            if (selected == uuid) watchdog?.cancel()
            if (details.runningGameId != 0) publishHosts()
        }
    }

    /** AppView kept pinned game shortcuts in step with the host's list; so do we. */
    private fun syncAppShortcuts(details: ComputerDetails, old: List<NvApp>?, new: List<NvApp>) {
        val oldIds = old?.map { it.appId }?.toSet() ?: emptySet()
        val newIds = new.map { it.appId }.toSet()
        for (app in new) if (app.appId !in oldIds) shortcuts.enableAppShortcut(details, app)
        if (old != null) for (app in old) if (app.appId !in newIds) shortcuts.disableAppShortcut(details, app, "App removed from PC")
    }

    private fun restoreGameShortcuts(details: ComputerDetails) {
        val list = appLists[details.uuid]
        if (list != null) list.forEach { shortcuts.enableAppShortcut(details, it) }
        else if (details.uuid !in listLoads) {
            // A cache file may have appeared since the last unpaired poll.
            requestedLists.remove(details.uuid)
            requestAppList(details)
        }
    }

    override fun apps(uuid: String): StateFlow<AppsState> =
        appStates.getOrPut(uuid) { MutableStateFlow(initialAppState(uuid)) }

    private fun initialAppState(uuid: String): AppsState =
        appLists[uuid]?.let { AppsState.Ready(toUi(uuid, it)) } ?: AppsState.Loading

    private fun hiddenIds(uuid: String): Set<Int> =
        activity.getSharedPreferences(HIDDEN_APPS, Context.MODE_PRIVATE)
            .getStringSet(uuid, emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()

    private fun toUi(uuid: String, list: List<NvApp>): List<AppUi> {
        val hidden = hiddenIds(uuid)
        return list.map { AppUi(it.appId, it.appName, it.isHdrSupported, it.appId in hidden) }
            .sortedBy { it.name.lowercase() }
    }

    override fun start() {
        foreground = true
        shortcutNames.clear()
        startPolling()
        selected?.let { startAppPoller(it) }
    }

    override fun stop() {
        foreground = false
        stopPolling()
        stopAppPoller()
    }

    override fun destroy() {
        main.cancel()
        if (bound) {
            activity.unbindService(connection)
            bound = false
        }
    }

    private fun startPolling() {
        val b = binder ?: return
        if (polling || !foreground) return
        frozen = false
        b.startPolling(listener)
        polling = true
    }

    private fun stopPolling() {
        val b = binder ?: return
        if (!polling) return
        frozen = true
        b.stopPolling()
        polling = false
    }

    override fun selectHost(uuid: String?, userInitiated: Boolean) {
        if (uuid == selected && !userInitiated) return
        selected = uuid
        stopAppPoller()
        if (uuid == null) return
        apps(uuid)
        val b = binder
        val details = computers[uuid] ?: b?.getComputer(uuid)
        computers[uuid]?.let(::requestAppList)
        if (details != null && userInitiated &&
            details.pairState == PairingManager.PairState.PAIRED
        ) {
            // AppView did this every time a PC was opened
            shortcuts.createAppViewShortcut(details, true, false)
            shortcuts.reportComputerShortcutUsed(details)
        }
        startAppPoller(uuid)
    }

    private fun startAppPoller(uuid: String) {
        val b = binder ?: return
        if (!foreground) return
        if (pollerUuid == uuid && poller != null) return
        stopAppPoller()
        val details = b.getComputer(uuid) ?: return
        if (details.state != ComputerDetails.State.ONLINE || details.pairState != PairingManager.PairState.PAIRED) return
        poller = b.createAppListPoller(details).also { it.start() }
        pollerUuid = uuid
        armWatchdog(uuid)
    }

    private fun stopAppPoller() {
        poller?.stop()
        poller = null
        pollerUuid = null
        watchdog?.cancel()
    }

    /**
     * The service only logs app-list failures. If nothing arrives in time, ask
     * the host once ourselves so the error state can say what went wrong.
     */
    private fun armWatchdog(uuid: String) {
        watchdog?.cancel()
        if (appLists[uuid] != null) return
        watchdog = main.launch {
            delay(8000)
            if (appLists[uuid] != null || selected != uuid) return@launch
            val details = computers[uuid] ?: return@launch
            val failure = withContext(Dispatchers.IO) {
                try {
                    val http = NvHTTP(ServerHelper.getCurrentAddressFromComputer(details), details.httpsPort,
                        binder?.uniqueId, details.serverCert, PlatformBinding.getCryptoProvider(activity))
                    val raw = http.appListRaw
                    NvHTTP.getAppListByReader(StringReader(raw))
                    null
                } catch (e: Exception) {
                    e
                }
            }
            if (appLists[uuid] != null) return@launch
            if (failure != null) {
                (apps(uuid) as MutableStateFlow).value = describe(failure)
            }
        }
    }

    private fun describe(e: Exception): AppsState.Failed = when (e) {
        is UnknownHostException -> AppsState.Failed(activity.clientText(R.array.error_unknown_host).trim(), activity.clientText(R.array.ui_advice_check_address))
        is FileNotFoundException -> AppsState.Failed(activity.clientText(R.array.error_404).trim(), activity.clientText(R.array.ui_advice_restart_host))
        is HostHttpResponseException -> AppsState.Failed(activity.clientText(R.array.ui_error_host_said, e.errorCode, e.message ?: ""), activity.clientText(R.array.ui_advice_restart_host))
        is XmlPullParserException -> AppsState.Failed(activity.clientText(R.array.ui_error_bad_list), activity.clientText(R.array.ui_advice_restart_host))
        else -> AppsState.Failed(e.message ?: e.javaClass.simpleName, activity.clientText(R.array.ui_advice_network))
    }

    override suspend fun loadCover(uuid: String, app: AppUi): CoverArt {
        val details = computers[uuid] ?: return CoverArt.Missing(CoverCache.NeutralPalette)
        val uniqueId = if (details.state == ComputerDetails.State.ONLINE) binder?.uniqueId else null
        return covers.load(details, NvApp(app.name, app.id, app.hdr), uniqueId)
    }

    override suspend fun pair(uuid: String, onStep: (PairStep) -> Unit) {
        val computer = computers[uuid]
        val b = binder
        if (computer == null || computer.state == ComputerDetails.State.OFFLINE) {
            onStep(PairStep.Failed(activity.clientText(R.array.pair_pc_offline).trim()))
            return
        }
        if (b == null) {
            onStep(PairStep.Failed(activity.clientText(R.array.error_manager_not_running)))
            return
        }
        val address = computer.activeAddress
        if (address == null) {
            onStep(PairStep.Failed(activity.clientText(R.array.pair_pc_offline).trim()))
            return
        }
        onStep(PairStep.Connecting)
        val result = withContext(Dispatchers.IO) {
            try {
                val http = NvHTTP(address, computer.httpsPort,
                    b.uniqueId, computer.serverCert, PlatformBinding.getCryptoProvider(activity))
                val serverInfo = http.cancellableRequest { http.getServerInfo(true) }
                if (http.getPairState(serverInfo) == PairingManager.PairState.PAIRED) {
                    PairStep.Done
                } else {
                    val pin = PairingManager.generatePinString()
                    withContext(Dispatchers.Main) { onStep(PairStep.ShowPin(pin)) }
                    val pm = http.pairingManager
                    when (http.cancellableRequest { pm.pair(serverInfo, pin) }) {
                        PairingManager.PairState.PIN_WRONG -> PairStep.Failed(activity.clientText(R.array.pair_incorrect_pin).trim())
                        PairingManager.PairState.FAILED -> PairStep.Failed(
                            if (computer.runningGameId != 0) activity.clientText(R.array.pair_pc_ingame)
                            else activity.clientText(R.array.pair_fail).trim()
                        )
                        PairingManager.PairState.ALREADY_IN_PROGRESS -> PairStep.Failed(activity.clientText(R.array.pair_already_in_progress).trim())
                        PairingManager.PairState.PAIRED -> {
                            // Pin this certificate for later HTTPS use
                            if (b.getComputer(uuid) === computer) {
                                computer.serverCert = pm.pairedCert
                                b.invalidateStateForComputer(uuid)
                            }
                            PairStep.Done
                        }
                        else -> PairStep.Failed(activity.clientText(R.array.pair_fail).trim())
                    }
                }
            } catch (e: UnknownHostException) {
                PairStep.Failed(activity.clientText(R.array.error_unknown_host).trim())
            } catch (e: FileNotFoundException) {
                PairStep.Failed(activity.clientText(R.array.error_404).trim())
            } catch (e: XmlPullParserException) {
                PairStep.Failed(e.message ?: activity.clientText(R.array.pair_fail).trim())
            } catch (e: IOException) {
                PairStep.Failed(e.message ?: activity.clientText(R.array.pair_fail).trim())
            }
        }
        if (result == PairStep.Done && computers[uuid] === computer) {
            shortcuts.createAppViewShortcut(computer, true, true)
            if (pairedBefore.put(uuid, true) != true) restoreGameShortcuts(computer)
        }
        onStep(result)
    }

    override suspend fun unpair(uuid: String): ActionResult {
        val computer = computers[uuid]
        val b = binder
        if (computer == null || computer.state == ComputerDetails.State.OFFLINE || computer.activeAddress == null) {
            return ActionResult(false, activity.clientText(R.array.error_pc_offline).trim())
        }
        if (b == null) return ActionResult(false, activity.clientText(R.array.error_manager_not_running))
        return withContext(Dispatchers.IO) {
            try {
                val http = NvHTTP(ServerHelper.getCurrentAddressFromComputer(computer), computer.httpsPort,
                    b.uniqueId, computer.serverCert, PlatformBinding.getCryptoProvider(activity))
                if (http.pairState == PairingManager.PairState.PAIRED) {
                    http.unpair()
                    if (http.pairState == PairingManager.PairState.NOT_PAIRED) {
                        b.invalidateStateForComputer(uuid)
                        ActionResult(true, activity.clientText(R.array.unpair_success).trim())
                    } else ActionResult(false, activity.clientText(R.array.unpair_fail).trim())
                } else ActionResult(false, activity.clientText(R.array.unpair_error).trim())
            } catch (e: UnknownHostException) {
                ActionResult(false, activity.clientText(R.array.error_unknown_host).trim())
            } catch (e: FileNotFoundException) {
                ActionResult(false, activity.clientText(R.array.error_404).trim())
            } catch (e: XmlPullParserException) {
                ActionResult(false, e.message)
            } catch (e: IOException) {
                ActionResult(false, e.message)
            }
        }
    }

    override suspend fun wake(uuid: String): ActionResult {
        val computer = computers[uuid] ?: return ActionResult(false, null)
        if (computer.state == ComputerDetails.State.ONLINE) return ActionResult(false, activity.clientText(R.array.wol_pc_online).trim())
        if (computer.macAddress == null) return ActionResult(false, activity.clientText(R.array.wol_no_mac))
        return withContext(Dispatchers.IO) {
            try {
                WakeOnLanSender.sendWolPacket(computer)
                ActionResult(true, activity.clientText(R.array.wol_waking_msg))
            } catch (e: IOException) {
                ActionResult(false, activity.clientText(R.array.wol_fail).trim())
            }
        }
    }

    override fun delete(uuid: String) {
        if (ActivityManager.isUserAMonkey()) {
            LimeLog.info("Ignoring delete PC request from monkey")
            return
        }
        val b = binder ?: return
        val details = computers.remove(uuid) ?: return
        b.removeComputer(details)
        covers.deleteHost(uuid)
        activity.getSharedPreferences(HIDDEN_APPS, Context.MODE_PRIVATE).edit().remove(uuid).apply()
        shortcuts.disableComputerShortcut(details, activity.clientText(R.array.scut_deleted_pc))
        listLoads.remove(uuid)?.cancel()
        requestedLists.remove(uuid)
        shortcutNames.remove(uuid)
        appLists.remove(uuid)
        lastRaw.remove(uuid)
        appStates.remove(uuid)
        pairedBefore.remove(uuid)
        if (selected == uuid) {
            stopAppPoller()
            selected = null
        }
        publishHosts()
    }

    override suspend fun quit(uuid: String, appId: Int): ActionResult {
        val computer = computers[uuid]
        val b = binder
        if (computer == null || b == null) return ActionResult(false, activity.clientText(R.array.error_manager_not_running))
        val appName = appLists[uuid]?.firstOrNull { it.appId == appId }?.appName.orEmpty()
        val result = withContext(Dispatchers.IO) {
            try {
                val http = NvHTTP(ServerHelper.getCurrentAddressFromComputer(computer), computer.httpsPort,
                    b.uniqueId, computer.serverCert, PlatformBinding.getCryptoProvider(activity))
                when (http.quitAppIfRunning(appId)) {
                    NvHTTP.QuitResult.QUIT -> ActionResult(true, activity.clientText(R.array.applist_quit_success).trim() + " " + appName)
                    NvHTTP.QuitResult.FAILED -> ActionResult(false, activity.clientText(R.array.applist_quit_fail).trim() + " " + appName)
                    NvHTTP.QuitResult.APP_CHANGED -> ActionResult(false, activity.clientText(R.array.ui_running_app_changed))
                }
            } catch (e: HostHttpResponseException) {
                if (e.errorCode == 599) ActionResult(false, activity.clientText(R.array.ui_quit_not_ours))
                else ActionResult(false, e.message)
            } catch (e: UnknownHostException) {
                ActionResult(false, activity.clientText(R.array.error_unknown_host).trim())
            } catch (e: FileNotFoundException) {
                ActionResult(false, activity.clientText(R.array.error_404).trim())
            } catch (e: IOException) {
                ActionResult(false, e.message)
            } catch (e: XmlPullParserException) {
                ActionResult(false, e.message)
            }
        }
        poller?.pollNow()
        return result
    }

    override suspend fun testNetwork(): String = withContext(Dispatchers.IO) {
        val ret = MoonBridge.testClientConnectivity(ServerHelper.CONNECTION_TEST_SERVER, 443, MoonBridge.ML_PORT_FLAG_ALL)
        when (ret) {
            MoonBridge.ML_TEST_RESULT_INCONCLUSIVE -> activity.clientText(R.array.nettest_text_inconclusive)
            0 -> activity.clientText(R.array.nettest_text_success)
            else -> activity.clientText(R.array.nettest_text_failure) + MoonBridge.stringifyPortFlags(ret, "\n")
        }
    }

    override suspend fun addHost(input: String): ActionResult {
        val b = binder ?: return ActionResult(false, activity.clientText(R.array.error_manager_not_running))
        return withContext(Dispatchers.IO) { ManualAdd.add(activity, b, input) }
    }

    override fun hostDetails(uuid: String): String = computers[uuid]?.toString() ?: ""

    override fun appDetails(uuid: String, appId: Int): String =
        appLists[uuid]?.firstOrNull { it.appId == appId }?.toString() ?: ""

    override fun startIntent(uuid: String, app: AppUi, startPolicy: StreamStartPolicy): Pair<Intent?, String?> {
        val computer = computers[uuid]
        val b = binder ?: return null to activity.clientText(R.array.error_manager_not_running)
        if (computer == null || computer.state == ComputerDetails.State.OFFLINE || computer.activeAddress == null) {
            return null to activity.clientText(R.array.pair_pc_offline).trim()
        }
        return ServerHelper.createStartIntent(activity, NvApp(app.name, app.id, app.hdr), computer, b, startPolicy) to null
    }

    override fun setHidden(uuid: String, appId: Int, hidden: Boolean) {
        val prefs = activity.getSharedPreferences(HIDDEN_APPS, Context.MODE_PRIVATE)
        val set = HashSet(prefs.getStringSet(uuid, emptySet())!!)
        if (hidden) set.add(appId.toString()) else set.remove(appId.toString())
        prefs.edit().putStringSet(uuid, set).apply()
        appLists[uuid]?.let { appStates[uuid]?.value = AppsState.Ready(toUi(uuid, it)) }
    }

    override fun canPinShortcut(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            activity.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true

    override fun pinShortcut(uuid: String, app: AppUi, art: CoverArt?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val computer = computers[uuid] ?: return false
        val bitmap = (art as? CoverArt.Image)?.source
        return shortcuts.createPinnedGameShortcut(computer, NvApp(app.name, app.id, app.hdr), bitmap)
    }

    override fun superScreen(uuid: String): SuperScreenConfig = SuperScreenSettings.load(activity, uuid)

    override fun saveSuperScreen(uuid: String, config: SuperScreenConfig) {
        SuperScreenSettings.save(activity, uuid, config)
        publishHosts()
    }

    companion object {
        /** Same file AppView used, so hidden apps survive the upgrade. */
        const val HIDDEN_APPS = "HiddenApps"
    }
}

/** Interrupting a worker alone cannot stop the pairing request's unbounded read. */
private suspend fun <T> NvHTTP.cancellableRequest(request: () -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancelTextRequests() }
        if (continuation.isActive) continuation.resumeWith(runCatching(request))
    }

/** The manual-add flow from AddComputerManually, minus its dialogs. */
internal object ManualAdd {
    private fun parse(raw: String): URI? {
        try {
            val uri = URI("moonlight://$raw")
            if (!uri.host.isNullOrEmpty()) return uri
        } catch (ignored: URISyntaxException) {
        }
        try {
            val uri = URI("moonlight://[$raw]")
            if (!uri.host.isNullOrEmpty()) return uri
        } catch (ignored: URISyntaxException) {
        }
        return null
    }

    private fun isWrongSubnetSiteLocalAddress(address: String): Boolean = try {
        val target = java.net.InetAddress.getByName(address)
        if (target !is java.net.Inet4Address || !target.isSiteLocalAddress) {
            false
        } else {
            var match = false
            for (iface in java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                for (addr in iface.interfaceAddresses) {
                    if (addr.address !is java.net.Inet4Address || !addr.address.isSiteLocalAddress) continue
                    val t = target.address
                    val a = addr.address.address
                    var same = true
                    for (i in 0 until addr.networkPrefixLength) {
                        if ((a[i / 8].toInt() and (1 shl (i % 8))) != (t[i / 8].toInt() and (1 shl (i % 8)))) {
                            same = false
                            break
                        }
                    }
                    if (same) match = true
                }
            }
            !match
        }
    } catch (e: Exception) {
        // Some broken devices throw from inside getNetworkInterfaces()
        e.printStackTrace()
        false
    }

    fun add(context: Context, binder: ComputerManagerService.ComputerManagerBinder, input: String): ActionResult {
        val raw = input.trim()
        if (raw.isEmpty()) return ActionResult(false, context.clientText(R.array.addpc_enter_ip))
        var invalid = false
        var wrongSiteLocal = false
        val success = try {
            val uri = parse(raw)
            if (uri != null) {
                val port = if (uri.port == -1) NvHTTP.DEFAULT_HTTP_PORT else uri.port
                val details = ComputerDetails()
                details.manualAddress = ComputerDetails.AddressTuple(uri.host, port)
                binder.addComputerBlocking(details).also { ok ->
                    if (!ok) wrongSiteLocal = isWrongSubnetSiteLocalAddress(uri.host)
                }
            } else {
                invalid = true
                false
            }
        } catch (e: InterruptedException) {
            return ActionResult(false, null)
        } catch (e: IllegalArgumentException) {
            // OkHttp throws this when the host fails to canonicalize
            e.printStackTrace()
            invalid = true
            false
        }
        val portTest = if (!success && !wrongSiteLocal && !invalid) {
            MoonBridge.testClientConnectivity(ServerHelper.CONNECTION_TEST_SERVER, 443,
                MoonBridge.ML_PORT_FLAG_TCP_47984 or MoonBridge.ML_PORT_FLAG_TCP_47989)
        } else MoonBridge.ML_TEST_RESULT_INCONCLUSIVE
        return when {
            invalid -> ActionResult(false, context.clientText(R.array.addpc_unknown_host))
            wrongSiteLocal -> ActionResult(false, context.clientText(R.array.addpc_wrong_sitelocal).trim())
            !success -> ActionResult(false,
                if (portTest != MoonBridge.ML_TEST_RESULT_INCONCLUSIVE && portTest != 0) context.clientText(R.array.nettest_text_blocked)
                else context.clientText(R.array.addpc_fail))
            else -> ActionResult(true, context.clientText(R.array.addpc_success).trim())
        }
    }
}
