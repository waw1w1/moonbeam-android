package com.limelight.ui.stream

import android.content.Context
import android.content.SharedPreferences
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.limelight.R
import com.limelight.binding.input.virtual_controller.VirtualController
import com.limelight.binding.input.virtual_controller.VirtualControllerConfigurationLoader
import com.limelight.binding.input.virtual_controller.VirtualControllerElement
import com.limelight.preferences.PreferenceConfiguration
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class LayoutAdjustment { MOVE, RESIZE }

/** On narrower aspect ratios the upstream GUIDE origin crosses the BACK control. */
internal object DefaultGuidePlacement {
    fun hasSavedPositions(prefs: SharedPreferences): Boolean =
        prefs.contains(VirtualControllerElement.EID_BACK.toString()) ||
            prefs.contains(VirtualControllerElement.EID_START.toString()) ||
            prefs.contains(VirtualControllerElement.EID_GDB.toString())

    fun correctedGuide(back: Rect, start: Rect, guide: Rect): Rect? {
        val gap = start.left - back.right
        if (!guide.overlaps(back) || gap < guide.width) return null
        val left = back.right + (gap - guide.width) / 2f
        return guide.translate(left - guide.left, 0f)
    }
}

/** A detached, non-interactive OSC. The existing Canvas controls draw the preview. */
internal class ControllerLayoutDraft(private val context: Context) {
    private data class Snapshot(val positions: List<Rect>, val resetAll: Boolean = false)
    private data class Control(val id: Int, val label: String)

    val preview = object : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent) = false
        override fun dispatchGenericMotionEvent(event: MotionEvent) = false
    }
    private val controller = VirtualController(null, preview, context)
    private val prefs = context.getSharedPreferences(VirtualControllerConfigurationLoader.OSC_PREFERENCE, Context.MODE_PRIVATE)
    private val controls = controlOrder()
    private val defaults: List<Rect>
    private val undo = ArrayDeque<Snapshot>()
    private var snapshot by mutableStateOf(Snapshot(emptyList()))
    private var gestureStart: Snapshot? = null
    private var canvas = IntSize.Zero
    private var initialPositions: List<Rect> = emptyList()
    private val density = context.resources.displayMetrics.density

    val positions: List<Rect> get() = snapshot.positions
    val canUndo: Boolean get() = undoCount != 0
    private var undoCount by mutableIntStateOf(0)
    var active by mutableIntStateOf(-1)
    var mode by mutableStateOf(LayoutAdjustment.MOVE)
    var guides by mutableStateOf(Offset(Float.NaN, Float.NaN))
        private set

    init {
        VirtualControllerConfigurationLoader.createDefaultLayout(controller, context)
        // The preview has no old gear and no event path to the stream.
        controller.setOpacity(75)
        val upstreamDefaults = controller.elements.map { element -> readBounds(element.configuration) }
        check(upstreamDefaults.size == controls.size) { "The OSC layout order changed" }
        defaults = centerDefaultGuide(upstreamDefaults)
        val startingLayout = if (DefaultGuidePlacement.hasSavedPositions(prefs)) upstreamDefaults else defaults
        val saved = startingLayout.mapIndexed { index, bounds ->
            try {
                prefs.getString(controls[index].id.toString(), null)?.let { readBounds(JSONObject(it)) } ?: bounds
            } catch (_: JSONException) {
                bounds
            } catch (_: ClassCastException) {
                bounds
            }
        }
        apply(Snapshot(saved))
    }

    fun label(index: Int): String = controls[index].label
    fun stableId(index: Int): Int = controls[index].id

    fun hitTest(point: Offset, preferred: Int? = null, cycleAfter: Int? = null): Int? {
        val matches = positions.indices.reversed().filter { index ->
            val area = positions[index]
            val minimum = 48f * density
            centered(area.center, max(area.width, minimum), max(area.height, minimum)).contains(point)
        }
        if (matches.isEmpty()) return null
        if (preferred != null && preferred in matches) return preferred
        val previous = cycleAfter?.let(matches::indexOf) ?: -1
        return matches[(previous + 1) % matches.size]
    }

    fun setViewport(size: IntSize) {
        if (canvas == size || size.width <= 0 || size.height <= 0) return
        val initial = canvas == IntSize.Zero
        canvas = size
        apply(snapshot.copy(positions = positions.map(::constrain)))
        initialPositions = if (initial) positions else initialPositions.map(::constrain)
    }

    fun restoreDefaults() {
        val updated = Snapshot(defaults.map(::constrain), resetAll = true)
        if (snapshot == updated) return
        record(snapshot)
        apply(updated)
    }

    fun undoLast() {
        val previous = undo.removeLastOrNull() ?: return
        undoCount = undo.size
        apply(previous.copy(positions = previous.positions.map(::constrain)))
        clearGuides()
    }

    fun beginGesture(index: Int): Rect {
        gestureStart = snapshot
        return positions[index]
    }

    fun updateGesture(index: Int, original: Rect, pan: Offset, zoom: Float, resize: Boolean) {
        if (gestureStart == null) return
        val candidate = if (resize) scaled(original, zoom).translate(pan) else original.translate(pan)
        change(index, candidate, align = true)
    }

    fun finishGesture() {
        val previous = gestureStart ?: return
        gestureStart = null
        if (previous != snapshot) record(previous)
        clearGuides()
    }

    fun step(direction: Offset): Boolean {
        val index = active.takeIf { it in positions.indices } ?: return false
        val at = positions[index]
        val amount = 4f * density
        val candidate = if (mode == LayoutAdjustment.MOVE) {
            at.translate(direction * amount)
        } else {
            val width = (at.width + direction.x * amount).coerceIn(min(24f * density, canvas.width.toFloat()), canvas.width.toFloat())
            val height = (at.height + direction.y * amount).coerceIn(min(24f * density, canvas.height.toFloat()), canvas.height.toFloat())
            centered(at.center, width, height)
        }
        val previous = snapshot
        change(index, candidate, align = false)
        if (previous != snapshot) record(previous)
        return true
    }

    fun resizeWithWheel(index: Int, wheel: Float) {
        val previous = snapshot
        change(index, scaled(positions[index], if (wheel < 0f) 1.1f else 1f / 1.1f), align = false)
        if (previous != snapshot) record(previous)
    }

    fun save() {
        // Keep the upstream OSC SharedPreferences name, element IDs and pixel geometry exactly.
        val edit = prefs.edit()
        val baseline = if (snapshot.resetAll) defaults.map(::constrain) else initialPositions
        val changes = positions.indices.filter { positions[it] != baseline.getOrNull(it) }
        if (snapshot.resetAll) edit.clear()
        for (index in changes) {
            val key = controls[index].id.toString()
            edit.putString(key, controller.elements[index].configuration.toString())
        }
        // If the user moves a neighboring control, preserve the GUIDE they saw in the draft.
        val movesGuideNeighbors = changes.any { index ->
            val id = controls[index].id
            id == VirtualControllerElement.EID_BACK || id == VirtualControllerElement.EID_START
        }
        if (movesGuideNeighbors && (snapshot.resetAll || !DefaultGuidePlacement.hasSavedPositions(prefs))) {
            val guide = controls.indexOfFirst { it.id == VirtualControllerElement.EID_GDB }
            if (guide >= 0 && guide !in changes) edit.putString(controls[guide].id.toString(), controller.elements[guide].configuration.toString())
        }
        edit.apply()
    }

    private fun record(value: Snapshot) {
        if (undo.size == 40) undo.removeFirst()
        undo.addLast(value)
        undoCount = undo.size
    }

    private fun scaled(rect: Rect, zoom: Float): Rect {
        val minimum = max(min(24f * density, canvas.width.toFloat()) / rect.width,
            min(24f * density, canvas.height.toFloat()) / rect.height)
        val maximum = min(canvas.width / rect.width, canvas.height / rect.height)
        val factor = zoom.coerceIn(min(minimum, maximum), maximum)
        return centered(rect.center, rect.width * factor, rect.height * factor)
    }

    private fun centered(center: Offset, width: Float, height: Float): Rect = Rect(
        center.x - width / 2, center.y - height / 2, center.x + width / 2, center.y + height / 2,
    )

    private fun constrain(rect: Rect): Rect {
        if (canvas == IntSize.Zero) return rect
        val width = rect.width.roundToInt().coerceIn(min((24f * density).roundToInt(), canvas.width), canvas.width).toFloat()
        val height = rect.height.roundToInt().coerceIn(min((24f * density).roundToInt(), canvas.height), canvas.height).toFloat()
        val x = rect.left.roundToInt().toFloat().coerceIn(0f, canvas.width - width)
        val y = rect.top.roundToInt().toFloat().coerceIn(0f, canvas.height - height)
        return Rect(x, y, x + width, y + height)
    }

    private fun change(index: Int, candidate: Rect, align: Boolean) {
        if (canvas == IntSize.Zero) return
        var next = constrain(candidate)
        if (align) {
            val others = positions.filterIndexed { other, _ -> other != index }
            val xs = listOf(0f, canvas.width / 2f, canvas.width.toFloat()) + others.flatMap { listOf(it.left, it.center.x, it.right) }
            val ys = listOf(0f, canvas.height / 2f, canvas.height.toFloat()) + others.flatMap { listOf(it.top, it.center.y, it.bottom) }
            val (dx, lineX) = snap(listOf(next.left, next.center.x, next.right), xs)
            val (dy, lineY) = snap(listOf(next.top, next.center.y, next.bottom), ys)
            val aligned = constrain(next.translate(dx, dy))
            guides = Offset(if (abs(aligned.left - next.left - dx) < 1f) lineX else Float.NaN,
                if (abs(aligned.top - next.top - dy) < 1f) lineY else Float.NaN)
            next = aligned
        }
        if (positions[index] == next) return
        val updated = positions.toMutableList().apply { set(index, next) }
        updateView(index, next)
        snapshot = snapshot.copy(positions = updated)
    }

    private fun snap(edges: List<Float>, lines: List<Float>): Pair<Float, Float> {
        var distance = 7f * density
        var delta = 0f
        var aligned = Float.NaN
        for (edge in edges) for (line in lines) {
            val gap = line - edge
            if (abs(gap) < distance) {
                distance = abs(gap)
                delta = gap
                aligned = line
            }
        }
        return delta to aligned
    }

    private fun clearGuides() { guides = Offset(Float.NaN, Float.NaN) }

    private fun apply(next: Snapshot) {
        next.positions.forEachIndexed(::updateView)
        snapshot = next
    }

    private fun updateView(index: Int, rect: Rect) {
        val element = controller.elements[index]
        val params = element.layoutParams as FrameLayout.LayoutParams
        params.leftMargin = rect.left.roundToInt()
        params.topMargin = rect.top.roundToInt()
        params.width = rect.width.roundToInt()
        params.height = rect.height.roundToInt()
        element.layoutParams = params
    }

    private fun readBounds(json: JSONObject): Rect {
        val left = json.getInt("LEFT").toFloat()
        val top = json.getInt("TOP").toFloat()
        val width = json.getInt("WIDTH")
        val height = json.getInt("HEIGHT")
        if (width <= 0 || height <= 0) throw JSONException("Invalid controller dimensions")
        return Rect(left, top, left + width, top + height)
    }

    private fun centerDefaultGuide(upstream: List<Rect>): List<Rect> {
        val back = controls.indexOfFirst { it.id == VirtualControllerElement.EID_BACK }
        val start = controls.indexOfFirst { it.id == VirtualControllerElement.EID_START }
        val guide = controls.indexOfFirst { it.id == VirtualControllerElement.EID_GDB }
        if (back < 0 || start < 0 || guide < 0) return upstream
        val corrected = DefaultGuidePlacement.correctedGuide(upstream[back], upstream[start], upstream[guide]) ?: return upstream
        return upstream.toMutableList().apply { set(guide, corrected) }
    }

    // Same order as VirtualControllerConfigurationLoader.createDefaultLayout. IDs remain the storage keys.
    private fun controlOrder(): List<Control> = buildList {
        val cfg = PreferenceConfiguration.readPreferences(context)
        if (cfg.onlyL3R3) {
            add(Control(VirtualControllerElement.EID_LSB, "L3"))
            add(Control(VirtualControllerElement.EID_RSB, "R3"))
        } else {
            add(Control(VirtualControllerElement.EID_DPAD, context.getString(R.string.osc_editor_dpad)))
            add(Control(VirtualControllerElement.EID_A, if (cfg.flipFaceButtons) "B" else "A"))
            add(Control(VirtualControllerElement.EID_B, if (cfg.flipFaceButtons) "A" else "B"))
            add(Control(VirtualControllerElement.EID_X, if (cfg.flipFaceButtons) "Y" else "X"))
            add(Control(VirtualControllerElement.EID_Y, if (cfg.flipFaceButtons) "X" else "Y"))
            add(Control(VirtualControllerElement.EID_LT, "LT"))
            add(Control(VirtualControllerElement.EID_RT, "RT"))
            add(Control(VirtualControllerElement.EID_LB, "LB"))
            add(Control(VirtualControllerElement.EID_RB, "RB"))
            add(Control(VirtualControllerElement.EID_LS, context.getString(R.string.osc_editor_left_stick)))
            add(Control(VirtualControllerElement.EID_RS, context.getString(R.string.osc_editor_right_stick)))
            add(Control(VirtualControllerElement.EID_BACK, "Back"))
            add(Control(VirtualControllerElement.EID_START, "Start"))
        }
        if (cfg.showGuideButton) add(Control(VirtualControllerElement.EID_GDB, "Guide"))
    }
}
