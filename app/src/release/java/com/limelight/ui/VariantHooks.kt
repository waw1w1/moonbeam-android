package com.limelight.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.result.ActivityResult
import com.limelight.ui.data.LibraryBackend

/** Release builds have no demo data source; the library always talks to real hosts. */
object VariantHooks {
    @Suppress("UNUSED_PARAMETER")
    fun demoBackend(activity: Activity, intent: Intent): LibraryBackend? = null

    @Suppress("UNUSED_PARAMETER")
    fun onStreamResult(backend: LibraryBackend, result: ActivityResult) = Unit

    /** Debug builds count recompositions per composable; release does nothing. */
    @Suppress("NOTHING_TO_INLINE", "UNUSED_PARAMETER")
    inline fun recomposed(tag: String) {}
}
