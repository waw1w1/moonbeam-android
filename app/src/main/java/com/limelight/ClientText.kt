@file:JvmName("ClientText")

package com.limelight

import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.util.SparseArray
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import java.io.DataInputStream

@JvmName("get")
fun Context.clientText(id: Int): String = Translations.text(resources, id)

@JvmName("get")
fun Context.clientText(id: Int, vararg args: Any): String = Translations.format(resources, id, args)

@Composable
fun clientText(id: Int): String = Translations.text(LocalResources.current, id)

@Composable
fun clientText(id: Int, vararg args: Any): String = Translations.format(LocalResources.current, id, args)

// Internal labels in strings*.xml compile to a pair [slot, language selector].
// Android resolves each selector, including regional and partial translations.
// System and manifest labels remain regular Android strings.
private object Translations {
    private var languages: Any? = null
    private val values = SparseArray<String>()
    private val packs = mutableMapOf<Int, Array<String>>()

    @Suppress("DEPRECATION")
    fun format(res: Resources, id: Int, args: Array<out Any>): String =
        String.format(res.configuration.locale, text(res, id), *args)

    @Synchronized
    fun text(res: Resources, id: Int): String {
        @Suppress("DEPRECATION")
        val current = if (Build.VERSION.SDK_INT >= 24) res.configuration.locales else res.configuration.locale
        if (languages != current) {
            values.clear()
            packs.clear()
            languages = current
        }
        values[id]?.let { return it }
        val result = if (res.getResourceTypeName(id) == "string") res.getString(id) else {
            val (slot, number) = res.getIntArray(id)
            packs.getOrPut(number) {
                DataInputStream(res.assets.open("texts/$number").buffered()).use { input ->
                    Array(input.readUnsignedShort()) { input.readUTF() }
                }
            }[slot]
        }
        values.put(id, result)
        return result
    }
}
