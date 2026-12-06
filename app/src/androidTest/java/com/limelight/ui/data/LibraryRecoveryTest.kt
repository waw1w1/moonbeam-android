package com.limelight.ui.data

import android.app.Instrumentation
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.content.Intent
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Color
import android.view.accessibility.AccessibilityNodeInfo
import com.limelight.binding.crypto.AndroidCryptoProvider
import com.limelight.computers.ComputerDatabaseManager
import com.limelight.grid.assets.DiskAssetLoader
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.library.LibraryActivity
import com.limelight.ui.library.LibraryModel
import com.limelight.ui.library.StageContent
import com.limelight.utils.CacheHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread

object LibraryRecoveryTest {
    @JvmStatic
    fun run(instrumentation: Instrumentation) {
        val context = instrumentation.targetContext
        verifyLegacyDatabases(context)
        val demoPrefs = context.getSharedPreferences("ui_demo", Context.MODE_PRIVATE)
        val libraryPrefs = context.getSharedPreferences("ui_library", Context.MODE_PRIVATE)
        val previousDemo = demoPrefs.getString("scenario", null)
        val previousHost = libraryPrefs.getString("host", null)
        val activity = instrumentation.startActivitySync(
            Intent(context, LibraryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("demo", "none"),
        )
        val main = Dispatchers.Main.immediate
        try {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + main)
                val backend = withContext(main) { CmsBackend(activity) }
                val model = withContext(main) { LibraryModel(backend, FocusHub(), scope, activity) }
                try {
                    withTimeout(12_000) { backend.ready.first { it } }
                    FakeHost("Pairing fixture").use { pairing ->
                        FakeHost("Wake fixture").use { other ->
                            try {
                                val first = add(backend, pairing)
                                val second = add(backend, other)
                                other.online = false
                                awaitHost(backend, second.uuid, HostState.Offline)

                                withContext(main) {
                                    model.select(first.uuid)
                                    model.pair(first)
                                }
                                await("The client never issued its PIN request") { pairing.pinRequests.get() == 1 }
                                DatagramSocket(other.port + 9, InetAddress.getByName("127.0.0.1")).use { wakeSocket ->
                                    wakeSocket.soTimeout = 8_000
                                    withContext(main) {
                                        check((model.stage(backend.hosts.value, null) as? StageContent.Pairing)?.step is PairStep.ShowPin)
                                        model.select(second.uuid)
                                        model.wake(second)
                                    }
                                    val packet = DatagramPacket(ByteArray(128), 128)
                                    withContext(Dispatchers.IO) { wakeSocket.receive(packet) }
                                    check(packet.length == 102) { "No Wake-on-LAN magic packet was sent" }
                                }
                                other.online = true
                                awaitHost(backend, second.uuid, HostState.Online)
                                check(withContext(main) { model.isPairing(first.uuid) }) { "Switching hosts closed the PIN request" }
                                withContext(main) { model.cancelPairing(first.uuid) }
                                await("Cancelling did not close the pending connection") { pairing.cancelledRequests.get() == 1 }
                                await("The cancelled pairing stayed active") { withContext(main) { !model.isPairing(first.uuid) } }

                                pairing.rejectPin = true
                                withContext(main) {
                                    model.select(first.uuid)
                                    model.pair(first)
                                }
                                await("The rejected pairing did not show a failure") {
                                    withContext(main) {
                                        (model.stage(backend.hosts.value, null) as? StageContent.Pairing)?.step is PairStep.Failed
                                    }
                                }
                                pairing.online = false
                                awaitHost(backend, first.uuid, HostState.Offline)
                                check(withContext(main) { model.stage(backend.hosts.value, null) is StageContent.Offline }) {
                                    "The earlier pairing error obscured the offline page"
                                }
                                verifyShortcutRecovery(instrumentation, activity, backend, pairing)
                            } finally {
                                withContext(main) {
                                    model.deleteHost(pairing.uuid)
                                    model.deleteHost(other.uuid)
                                }
                            }
                        }
                    }
                    val covers = CoverCache(activity)
                    val uuid = UUID.randomUUID().toString()
                    val app = NvApp("Cover fixture", 15, false)
                    fun loadHost() = ComputerDetails().apply { this.uuid = uuid }
                    val file = DiskAssetLoader(activity).getFile(uuid, app.appId)
                    fun writeCover(color: Int) {
                        file.parentFile!!.mkdirs()
                        val image = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
                        image.eraseColor(color)
                        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                        image.recycle()
                    }
                    try {
                        writeCover(Color.RED)
                        val old = covers.load(loadHost(), app, null)
                        check(old is CoverArt.Image)
                        covers.deleteHost(uuid)
                        check(covers.load(loadHost(), app, null) is CoverArt.Missing)
                        writeCover(Color.BLUE)
                        val fresh = covers.load(loadHost(), app, null)
                        check(fresh is CoverArt.Image && fresh !== old && fresh.palette != old.palette)
                    } finally {
                        covers.deleteHost(uuid)
                    }
                    verifyInFlightCoverDeletion(activity)
                } finally {
                    withContext(main) {
                        scope.cancel()
                        backend.stop()
                        backend.destroy()
                        activity.finish()
                    }
                }
            }
        } finally {
            instrumentation.runOnMainSync { if (!activity.isFinishing) activity.finish() }
            demoPrefs.edit().putString("scenario", previousDemo).commit()
            libraryPrefs.edit().putString("host", previousHost).commit()
        }
    }

    private fun verifyLegacyDatabases(context: Context) {
        val folder = File(context.cacheDir, "migration-" + UUID.randomUUID()).apply { check(mkdir()) }
        val isolated = object : ContextWrapper(context) {
            override fun getDatabasePath(name: String) = File(folder, name)
            override fun deleteDatabase(name: String) = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
                SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory)
        }
        val cert = AndroidCryptoProvider(context).clientCertificate
        fun seed(name: String, vararg rows: Array<out Any?>) {
            isolated.openOrCreateDatabase(name, 0, null).use { db ->
                db.execSQL("CREATE TABLE Computers (" + rows.first().indices.joinToString { "c$it" } + ")")
                for (row in rows) db.execSQL("INSERT INTO Computers VALUES (" + row.joinToString { "?" } + ")", row)
            }
        }
        try {
            seed("computers.db", arrayOf("One", "v1", byteArrayOf(10, 0, 0, 1), "ADDRESS_PREFIX__old.local", "mac"))
            seed("computers2.db", arrayOf("v2", "Two", "local", "remote", "manual", "mac", cert.encoded))
            seed("computers3.db", arrayOf("v3", "Three", ";remote_49999;;2001:db8::1_48000", "mac", cert.encoded))
            val db = ComputerDatabaseManager(isolated)
            try {
                check(db.allComputers.size == 3)
                val first = db.getComputerByName("One")
                check(first.localAddress.address == "10.0.0.1" && first.manualAddress.address == "old.local")
                val second = db.getComputerByUUID("v2")
                check(second.manualAddress.address == "manual" && second.serverCert == cert)
                val third = db.getComputerByUUID("v3")
                check(third.externalPort == 49999 && third.ipv6Address.address == "2001:db8::1")
                check(third.localAddress == null && third.serverCert == cert)
            } finally { db.close() }
            check(!isolated.getDatabasePath("computers2.db").exists())
            seed("computers2.db", arrayOf("rollback", "Valid", "local", "remote", "manual", "mac"),
                arrayOf("bad", null, "local", "remote", "manual", "mac"))
            val retry = ComputerDatabaseManager(isolated)
            try {
                check(retry.getComputerByUUID("rollback") == null && isolated.getDatabasePath("computers2.db").exists())
            } finally { retry.close() }
        } finally {
            for (name in listOf("computers.db", "computers2.db", "computers3.db", "computers4.db")) {
                isolated.deleteDatabase(name)
            }
            folder.delete()
        }
    }

    private suspend fun verifyShortcutRecovery(
        instrumentation: Instrumentation,
        activity: android.app.Activity,
        backend: CmsBackend,
        host: FakeHost,
    ) {
        val appId = 42
        val appXml = "<root status_code=\"200\"><App><AppTitle>Shortcut fixture</AppTitle>" +
            "<ID>$appId</ID><IsHdrSupported>0</IsHdrSupported></App></root>"
        val cache = CacheHelper.openPath(true, activity.cacheDir, "applist", host.uuid)
        cache.writeText(appXml)
        try {
            val main = Dispatchers.Main.immediate
            withContext(main) {
                backend.selectHost(null, userInitiated = false)
            }
            val app = AppUi(appId, "Shortcut fixture", hdr = false, hidden = false)
            host.paired = true
            host.online = true
            await("The fixture did not report its initial pairing") {
                backend.hosts.value.any { it.uuid == host.uuid && it.paired }
            }

            val manager = checkNotNull(activity.getSystemService(ShortcutManager::class.java))
            val shortcutId = host.uuid + appId
            fun enabled(): Boolean? = manager.pinnedShortcuts.firstOrNull { it.id == shortcutId }?.isEnabled
            check(withContext(main) { backend.pinShortcut(host.uuid, app, null) }) {
                "The emulator launcher rejected the pin request"
            }
            val automation = instrumentation.uiAutomation
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            val clicked = kotlinx.coroutines.withTimeoutOrNull(5_000) {
                while (enabled() != true) {
                    val button = automation.rootInActiveWindow
                        ?.takeIf { it.packageName?.toString()?.contains("launcher", ignoreCase = true) == true }
                        ?.let(::findPinButton)
                    if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true ||
                        button?.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                    ) break
                    delay(100)
                }
                true
            }
            check(clicked == true) { "The launcher confirmation button was not found" }
            await("The game shortcut was not pinned") { enabled() == true }
            host.paired = false
            await("Losing the pairing did not disable the pinned game") { enabled() == false }
            host.paired = true
            await("Re-pairing did not restore the pinned game with the unchanged cached app list") { enabled() == true }
            check(cache.readText() == appXml)
        } finally {
            cache.delete()
        }
    }

    private fun findPinButton(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val id = node.viewIdResourceName?.substringAfterLast('/')
        val text = node.text?.toString()
        if (id == "add_automatically" || id == "button1" ||
            // On API 30 the dialog title has the same text as the newer action.
            (node.isClickable && text.equals("Add to Home screen", ignoreCase = true)) ||
            text.equals("Add automatically", ignoreCase = true)
        ) {
            return node
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findPinButton(child)?.let { return it }
        }
        return null
    }

    private suspend fun verifyInFlightCoverDeletion(activity: android.app.Activity) = coroutineScope {
        val provider = AndroidCryptoProvider(activity)
        val password = CharArray(0)
        val keys = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("fixture", provider.clientPrivateKey, password, arrayOf(provider.clientCertificate))
        }
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keys, password)
        }
        val tls = SSLContext.getInstance("TLS").apply { init(keyManagers.keyManagers, null, null) }
        val delayedArt = AtomicBoolean(false)
        val finishDownload = CountDownLatch(1)
        val image = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val redPng = java.io.ByteArrayOutputStream().use {
            image.eraseColor(Color.RED)
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
        val server = tls.serverSocketFactory.createServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        FakeHost("Cover fixture", server) { socket ->
            val output = socket.getOutputStream()
            output.write("HTTP/1.1 200 OK\r\nContent-Length: ${redPng.size}\r\nConnection: close\r\n\r\n".toByteArray())
            output.write(redPng, 0, 1)
            output.flush()
            delayedArt.set(true)
            if (finishDownload.await(8, TimeUnit.SECONDS)) output.write(redPng, 1, redPng.size - 1)
        }.use { host ->
            val covers = CoverCache(activity)
            val app = NvApp("Cover fixture", 16, false)
            val details = ComputerDetails().apply {
                uuid = host.uuid
                activeAddress = ComputerDetails.AddressTuple("127.0.0.1", host.port)
                httpsPort = host.port
                serverCert = provider.clientCertificate
            }
            val old = async { covers.load(details, app, "0123456789ABCDEF") }
            try {
                await("The old cover did not start downloading") { delayedArt.get() }
                covers.deleteHost(host.uuid)
                val file = DiskAssetLoader(activity).getFile(host.uuid, app.appId)
                file.parentFile!!.mkdirs()
                image.eraseColor(Color.BLUE)
                file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                val expected = file.readBytes()
                finishDownload.countDown()
                check(old.await() is CoverArt.Missing) { "The deleted host's in-flight cover was returned" }
                check(file.readBytes().contentEquals(expected)) { "The deleted host's download overwrote the new cover" }
                check(covers.load(ComputerDetails(details), app, null) is CoverArt.Image)
            } finally {
                finishDownload.countDown()
                old.join()
                covers.deleteHost(host.uuid)
                image.recycle()
            }
        }
    }

    private suspend fun add(backend: CmsBackend, host: FakeHost): HostUi {
        val result = backend.addHost("127.0.0.1:${host.port}")
        check(result.ok) { "Could not add loopback fixture: ${result.message}" }
        return awaitHost(backend, host.uuid, HostState.Online)
    }

    private suspend fun awaitHost(backend: CmsBackend, uuid: String, state: HostState): HostUi {
        return withTimeout(12_000) {
            backend.hosts.first { hosts -> hosts.any { it.uuid == uuid && it.state == state } }
                .first { it.uuid == uuid }
        }
    }

    private suspend fun await(failure: String, condition: suspend () -> Boolean) {
        val passed = kotlinx.coroutines.withTimeoutOrNull(12_000) {
            while (!condition()) delay(25)
            true
        }
        check(passed == true) { failure }
    }

    private class FakeHost(
        private val name: String,
        private val server: ServerSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")),
        private val serveAsset: ((Socket) -> Unit)? = null,
    ) : Closeable {
        val uuid: String = UUID.randomUUID().toString()
        private val sockets = ConcurrentHashMap.newKeySet<Socket>()
        val port: Int = server.localPort
        val pinRequests = AtomicInteger()
        val cancelledRequests = AtomicInteger()
        @Volatile var online = true
        @Volatile var rejectPin = false
        @Volatile var paired = false

        init {
            thread(isDaemon = true, name = name) {
                try {
                    while (!server.isClosed) {
                        val socket = server.accept()
                        sockets += socket
                        thread(isDaemon = true) {
                            try {
                                socket.use(::serve)
                            } catch (_: IOException) {
                                // An offline probe or teardown may close a connection.
                            } finally {
                                sockets -= socket
                            }
                        }
                    }
                } catch (_: IOException) {
                    // The fixture closes the listener after the checks.
                }
            }
        }

        private fun serve(socket: Socket) {
            if (!online) return
            socket.soTimeout = 18_000
            val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
            val request = reader.readLine() ?: return
            while (!reader.readLine().isNullOrEmpty()) Unit
            val output = socket.getOutputStream()
            when {
                "GET /serverinfo?" in request -> {
                    val xml = "<root status_code=\"200\"><hostname>$name</hostname><uniqueid>$uuid</uniqueid>" +
                        "<HttpsPort>$port</HttpsPort><ExternalPort>$port</ExternalPort><mac>02:00:00:00:00:01</mac>" +
                        "<PairStatus>${if (paired) 1 else 0}</PairStatus>" +
                        "<appversion>7.1.0.0</appversion><state>SUNSHINE_SERVER_FREE</state></root>"
                    output.write(response(xml))
                }
                "phrase=getservercert" in request -> {
                    if (rejectPin) {
                        pinRequests.incrementAndGet()
                        output.write(response("<root status_code=\"200\"><paired>0</paired></root>"))
                    } else {
                        // Withhold the rest of the body after headers have already arrived.
                        output.write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\nConnection: close\r\n\r\n<root".toByteArray())
                        output.flush()
                        pinRequests.incrementAndGet()
                        if (reader.read() == -1) cancelledRequests.incrementAndGet()
                    }
                }
                "GET /appasset?" in request && serveAsset != null -> serveAsset.invoke(socket)
                else -> output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            }
        }

        private fun response(body: String): ByteArray {
            return ("HTTP/1.1 200 OK\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body").toByteArray()
        }

        override fun close() {
            server.close()
            sockets.forEach { it.close() }
        }
    }
}
