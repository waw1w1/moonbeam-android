package com.limelight.ui.settings

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.XmlResourceParser
import android.os.Build
import android.os.Vibrator
import android.preference.PreferenceManager
import com.limelight.R
import com.limelight.clientText
import com.limelight.binding.input.virtual_controller.VirtualControllerConfigurationLoader
import com.limelight.preferences.PreferenceConfiguration
import org.xmlpull.v1.XmlPullParser

enum class SettingKind { TOGGLE, CHOICE, RANGE, ACTION }

data class SettingChoice(val value: String, val label: String, val native: Boolean = false)

data class SettingEntry(
    val key: String,
    val title: String,
    val summary: String,
    val kind: SettingKind,
    val options: List<SettingChoice> = emptyList(),
    val min: Int = 0,
    val max: Int = 0,
    val step: Int = 1,
    val category: String = "",
    val dependency: String? = null,
    val enabled: Boolean = true,
    val unit: String = "",
    val divisor: Int = 1,
    val keyStep: Int = step,
    internal val defaultValue: String = "",
)

/** Shares option labels, defaults and storage with the original preferences screen. */
class SettingsCatalog(private val activity: Activity) {
    @Suppress("DEPRECATION")
    private val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
    private val definitions by lazy { readDefinitions() }
    private val displayChoices by lazy { DisplaySettingChoices(activity) }
    private val hiddenKeys by lazy { hiddenKeysForDevice() }
    private val hdrDisabled by lazy { PreferenceConfiguration.isShieldAtvFirmwareWithBrokenHdr() }
    private var cachedEntries: List<SettingEntry>? = null

    init {
        // Run the existing preference migrations before reading the stored keys directly.
        PreferenceConfiguration.readPreferences(activity)
    }

    val entries: List<SettingEntry>
        get() = cachedEntries ?: definitions.mapNotNull { entry ->
            when (entry.key) {
                in hiddenKeys -> null
                RESOLUTION -> entry.copy(options = displayChoices.resolutions(entry.options, value(entry)))
                FRAME_RATE -> frameRateEntry(unlocked = value(UNLOCK_FPS).toBoolean())
                HDR -> if (hdrDisabled) entry.copy(enabled = false, summary = activity.clientText(R.array.settings_hdr_firmware)) else entry
                else -> entry
            }
        }.also { cachedEntries = it }

    fun entry(key: String): SettingEntry? = entries.firstOrNull { it.key == key }

    fun value(key: String): String = value(definitions.first { it.key == key })

    fun isEnabled(entry: SettingEntry): Boolean = entry.enabled &&
        (entry.dependency == null || value(entry.dependency).toBoolean())

    internal fun frameRateEntry(unlocked: Boolean, locking: Boolean = false): SettingEntry {
        val entry = definitions.first { it.key == FRAME_RATE }
        val available = displayChoices.frameRates(entry.options, unlocked)
        val saved = value(entry)
        // Keep an existing selection visible if this activity moved to a slower display.
        val options = if (locking || available.any { it.value == saved }) available else {
            available + (entry.options.firstOrNull { it.value == saved } ?: SettingChoice(saved, saved))
        }
        return entry.copy(options = options)
    }

    internal fun frameRateAfterLock(requested: String): String {
        val options = frameRateEntry(unlocked = false, locking = true).options
        if (options.any { it.value == requested }) return requested
        val fps = requested.toIntOrNull()
        return options.filter { fps != null && it.value.toInt() <= fps }
            .maxByOrNull { it.value.toInt() }?.value
            ?: options.first().value
    }

    fun resetControllerLayout() {
        activity.getSharedPreferences(VirtualControllerConfigurationLoader.OSC_PREFERENCE, Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    private fun value(entry: SettingEntry): String = when {
        entry.key == BITRATE -> PreferenceConfiguration.readPreferences(activity).bitrate.toString()
        entry.key == HDR && hdrDisabled -> "false"
        entry.kind == SettingKind.TOGGLE -> prefs.getBoolean(entry.key, entry.defaultValue.toBoolean()).toString()
        entry.kind == SettingKind.RANGE -> prefs.getInt(entry.key, entry.defaultValue.toInt()).toString()
        entry.kind == SettingKind.CHOICE -> prefs.getString(entry.key, entry.defaultValue) ?: entry.defaultValue
        else -> ""
    }

    fun save(updates: Map<String, String>) {
        if (updates.isEmpty()) return
        val locking = updates[UNLOCK_FPS] == "false"
        val unlocked = updates[UNLOCK_FPS]?.toBooleanStrict() ?: value(UNLOCK_FPS).toBoolean()
        val effectiveUpdates = if (locking) {
            updates + (FRAME_RATE to frameRateAfterLock(updates[FRAME_RATE] ?: value(FRAME_RATE)))
        } else updates
        val editor = prefs.edit()
        for ((key, newValue) in effectiveUpdates) {
            val entry = if (key == FRAME_RATE) frameRateEntry(unlocked, locking) else
                requireNotNull(entry(key)) { "Unavailable setting: $key" }
            require(entry.enabled) { "Disabled setting: $key" }
            when (entry.kind) {
                SettingKind.TOGGLE -> editor.putBoolean(key, newValue.toBooleanStrict())
                SettingKind.CHOICE -> {
                    require(entry.options.any { it.value == newValue }) { "Invalid choice for $key: $newValue" }
                    editor.putString(key, newValue)
                }
                SettingKind.RANGE -> {
                    val number = newValue.toInt()
                    require(number in entry.min..entry.max) { "Out of range for $key: $newValue" }
                    editor.putInt(key, number)
                }
                SettingKind.ACTION -> error("Cannot store an action: $key")
            }
        }
        editor.apply()
        if (effectiveUpdates.keys.any { it == RESOLUTION || it == FRAME_RATE || it == UNLOCK_FPS }) cachedEntries = null
    }

    private fun hiddenKeysForDevice(): Set<String> = buildSet {
        val pm = activity.packageManager
        val version = Build.VERSION.SDK_INT
        if (!pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
            definitions.filter { it.category == activity.clientText(R.array.category_on_screen_controls_settings) }
                .forEach { add(it.key) }
        }
        if (version < Build.VERSION_CODES.O || pm.hasSystemFeature("com.nvidia.feature.shield")) {
            add("checkbox_absolute_mouse_mode")
        }
        if (version < Build.VERSION_CODES.S) add("checkbox_gamepad_motion_sensors")
        if (!pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER) &&
            !pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_GYROSCOPE)
        ) add("checkbox_gamepad_motion_fallback")
        if (!pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) {
            add("checkbox_usb_driver")
            add("checkbox_usb_bind_all")
        }
        if (version < Build.VERSION_CODES.O ||
            !pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) ||
            pm.hasSystemFeature("com.amazon.software.fireos")
        ) add("checkbox_enable_pip")

        @Suppress("DEPRECATION")
        val vibrator = activity.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        if (vibrator?.hasVibrator() != true) {
            add("checkbox_vibrate_fallback")
            add("checkbox_vibrate_osc")
        }
        if (vibrator?.hasVibrator() != true || Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !vibrator.hasAmplitudeControl()) {
            add("seekbar_vibrate_fallback_strength")
        }
        if (!displayChoices.supportsHdr10()) add(HDR)
    }

    private fun readDefinitions(): List<SettingEntry> = buildList {
        activity.resources.getXml(R.xml.preferences).use { xml ->
            var category = ""
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                if (xml.name == "PreferenceCategory") {
                    category = xml.text("title")
                    continue
                }
                val kind = when (xml.name) {
                    "CheckBoxPreference" -> SettingKind.TOGGLE
                    "ListPreference" -> SettingKind.CHOICE
                    "RangePreference" -> SettingKind.RANGE
                    "ResetControllerLayout" -> SettingKind.ACTION
                    else -> continue
                }
                val key = if (kind == SettingKind.ACTION) "reset_osc_layout" else xml.text("key")
                val options = if (kind == SettingKind.CHOICE) {
                    val names = xml.choiceLabels()
                    val values = activity.resources.getStringArray(xml.getAttributeResourceValue(ANDROID_NS, "entryValues", 0))
                    values.zip(names, ::SettingChoice)
                } else emptyList()
                val default = when (key) {
                    "checkbox_small_icon_mode" -> PreferenceConfiguration.getDefaultSmallMode(activity).toString()
                    else -> xml.text("defaultValue")
                }
                val step = xml.getAttributeIntValue(SEEKBAR_NS, "step", 1)
                val keyStep = xml.getAttributeIntValue(SEEKBAR_NS, "keyStep", step)
                add(SettingEntry(
                    key = key,
                    title = xml.text("title"),
                    summary = xml.text("summary"),
                    kind = kind,
                    options = options,
                    min = xml.getAttributeIntValue(SEEKBAR_NS, "min", 1),
                    max = xml.getAttributeIntValue(ANDROID_NS, "max", 100),
                    step = step,
                    category = category,
                    dependency = xml.getAttributeValue(ANDROID_NS, "dependency"),
                    unit = xml.text("text"),
                    divisor = xml.getAttributeIntValue(SEEKBAR_NS, "divisor", 1),
                    keyStep = keyStep,
                    defaultValue = default,
                ))
            }
        }
        add(SettingEntry(
            key = PreferenceConfiguration.TRACKPAD_SPEED,
            title = activity.clientText(R.array.island_trackpad_speed),
            summary = "",
            kind = SettingKind.RANGE,
            min = 50, max = 400, step = 10,
            defaultValue = "100",
        ))
        val category = activity.clientText(R.array.settings_stream_shortcuts)
        add(SettingEntry(
            key = "stream_key_open",
            title = activity.clientText(R.array.settings_keyboard_shortcut),
            summary = activity.clientText(R.array.settings_stream_shortcut_summary),
            kind = SettingKind.CHOICE,
            options = listOf(SettingChoice("m", "Ctrl + Alt + Shift + M"), SettingChoice("f8", "F8")),
            category = category,
            defaultValue = "m",
        ))
        add(SettingEntry(
            key = "stream_pad_open",
            title = activity.clientText(R.array.settings_controller_shortcut),
            summary = activity.clientText(R.array.settings_stream_shortcut_summary),
            kind = SettingKind.CHOICE,
            options = listOf(SettingChoice("lb_rb_back", "LB + RB + Back"), SettingChoice("lb_rb_start", "LB + RB + Start")),
            category = category,
            defaultValue = "lb_rb_back",
        ))
    }

    private fun XmlResourceParser.choiceLabels(): List<String> {
        val labels = activity.resources.obtainTypedArray(getAttributeResourceValue(ANDROID_NS, "entries", 0))
        try {
            return List(labels.length()) { i ->
                val id = labels.getResourceId(i, 0)
                if (id == 0) labels.getString(i).orEmpty() else activity.clientText(id)
            }
        } finally {
            labels.recycle()
        }
    }

    private fun XmlResourceParser.text(name: String): String {
        val resource = getAttributeResourceValue(ANDROID_NS, name, 0)
        return if (resource != 0) activity.clientText(resource) else getAttributeValue(ANDROID_NS, name).orEmpty()
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val SEEKBAR_NS = "http://schemas.moonlight-stream.com/apk/res/seekbar"
        const val RESOLUTION = "list_resolution"
        const val FRAME_RATE = "list_fps"
        const val BITRATE = "seekbar_bitrate_kbps"
        const val UNLOCK_FPS = "checkbox_unlock_fps"
        const val HDR = "checkbox_enable_hdr"
    }
}
