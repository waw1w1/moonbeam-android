package com.limelight.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.result.ActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import com.limelight.ui.library.DesktopHome
import com.limelight.ui.library.LibraryActions
import com.limelight.ui.library.LibraryModel
import com.limelight.ui.library.LibraryScreen
import com.limelight.ui.data.LibraryBackend
import com.limelight.ui.demo.DemoBackend
import com.limelight.ui.glass.GlassCaps
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Debug builds can swap the real host manager for the demo data source:
 *
 *     adb shell am start -n com.limelight.debug/com.limelight.PcView --es demo default
 *
 * Scenarios: `default` (the prototype's three hosts), `states` (adds unpaired,
 * empty and failing hosts), `loading` (apps never arrive), `none` (no hosts),
 * and `recovery` (art fails on its first attempt and Wake-on-LAN times out).
 * `--es demo off` returns to real hosts. The choice is remembered.
 * `--es demoStream network`, `decode`, or `host` sets the initial demo stream condition.
 *
 * Diagnostics: `--es glass off` turns refraction and blur off for this run, and
 * recomposition counts are logged once a second under the tag `UiRecompose`.
 */
object VariantHooks {
    @Composable
    internal fun home(backend: LibraryBackend, model: LibraryModel, actions: LibraryActions, padding: Dp) {
        if (backend.isDemo) LibraryScreen(model, actions, padding)
        else DesktopHome(model, actions, padding)
    }

    private const val PREFS = "ui_demo"

    fun demoBackend(activity: Activity, intent: Intent): LibraryBackend? {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val glass = intent.getStringExtra("glass")
        GlassCaps.disabled = glass == "off"
        GlassCaps.blurOnly = glass == "blur"
        intent.getStringExtra("demo")?.let { prefs.edit().putString("scenario", it).apply() }
        val scenario = prefs.getString("scenario", "off") ?: "off"
        return if (scenario == "off") null else DemoBackend(activity, scenario)
    }

    fun onStreamResult(backend: LibraryBackend, result: ActivityResult) {
        if (backend is DemoBackend && result.resultCode == Activity.RESULT_OK) {
            result.data?.let(backend::onStreamResult)
        }
    }

    private val counts = ConcurrentHashMap<String, AtomicInteger>()
    private var logging = false

    fun recomposed(tag: String) {
        counts.getOrPut(tag) { AtomicInteger() }.incrementAndGet()
        if (!logging) {
            logging = true
            val main = Handler(Looper.getMainLooper())
            main.post(object : Runnable {
                override fun run() {
                    Log.d("UiRecompose", counts.entries.sortedBy { it.key }.joinToString(" ") { "${it.key}=${it.value.get()}" })
                    main.postDelayed(this, 1000)
                }
            })
        }
    }
}
