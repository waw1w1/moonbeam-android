package com.limelight.ui.library

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/** Delivers settled default-network changes while the library is in the foreground. */
internal class LibraryNetworkMonitor(context: Context, private val onRecovery: () -> Unit) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val main = Handler(Looper.getMainLooper())
    private var network: Network? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var receiver: BroadcastReceiver? = null
    private val settled = Runnable {
        if ((callback != null || receiver != null) && network != null && network == manager.activeNetwork) onRecovery()
    }

    fun start() {
        if (callback != null || receiver != null) return
        network = manager.activeNetwork
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val watcher = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(available: Network) {
                    main.post { if (callback === this) changed(available) }
                }

                override fun onLost(lost: Network) {
                    main.post { if (callback === this && network == lost) changed(null) }
                }
            }
            manager.registerDefaultNetworkCallback(watcher)
            callback = watcher
        } else {
            val watcher = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (receiver === this) changed(manager.activeNetwork)
                }
            }
            receiver = watcher
            @Suppress("DEPRECATION")
            ContextCompat.registerReceiver(app, watcher, IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    fun stop() {
        main.removeCallbacks(settled)
        callback?.let(manager::unregisterNetworkCallback)
        receiver?.let(app::unregisterReceiver)
        callback = null
        receiver = null
        network = null
    }

    private fun changed(defaultNetwork: Network?) {
        if (network == defaultNetwork) return
        network = defaultNetwork
        main.removeCallbacks(settled)
        if (defaultNetwork != null) main.postDelayed(settled, 350)
    }
}
