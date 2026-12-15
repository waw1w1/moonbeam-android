package com.limelight.ui.focus

import android.view.KeyEvent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Springs
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs

/** How the single focus lens dresses the focused element (DESIGN.md, 焦点). */
enum class LensKind {
    /** Thick glass lens 8 dp outside a cover. */
    Cover,
    /** 2 dp ring 4 dp outside any other element. */
    Soft,
}

/** Directions and commands every screen understands, whatever the input device. */
enum class Nav {
    Left, Right, Up, Down, Confirm, Back, Prev, Next, Menu;

    internal val isDirection get() = this == Left || this == Right || this == Up || this == Down

    companion object {
        // System Back, Tab and page keys have different owners on each screen.
        internal fun fromKeyCode(code: Int): Nav? = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Left
            KeyEvent.KEYCODE_DPAD_RIGHT -> Right
            KeyEvent.KEYCODE_DPAD_UP -> Up
            KeyEvent.KEYCODE_DPAD_DOWN -> Down
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE -> Confirm
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> Back
            else -> null
        }
    }
}

@Stable
class FocusNode internal constructor(val key: Any) {
    var scope: String = ""
    var kind: LensKind = LensKind.Soft
    /** Corner radius of the element itself; the ring adds the 4 dp gap. */
    var radius: Dp = Dp.Unspecified
    var enabled: Boolean = true
    var onActivate: () -> Unit = {}
    var onMenu: (() -> Unit)? = null
    /** Left/right adjustment for in-row controls (segments, sliders). Returns true when consumed. */
    var onAdjust: ((Int) -> Boolean)? = null
    /** Extra navigation rule: returns the key to jump to, or null for spatial search. */
    var override: ((Nav) -> Any?)? = null
    /** Scrolls the element into view inside its scrolling ancestor, keeping the padding clear. */
    var bringIntoView: () -> Unit = {}
    internal var coordinates: LayoutCoordinates? = null

    /** Unclipped rectangle in root coordinates (scrolled-away items still have one). */
    fun rect(): Rect? {
        val c = coordinates ?: return null
        if (!c.isAttached) return null
        return Rect(c.positionInRoot(), c.size.toSize())
    }
}

/**
 * One focus for the whole screen, moved by d-pad, stick, keyboard or mouse
 * hover, and rendered by a single sliding [FocusLens]. Touch hides the lens.
 *
 * Navigation follows the prototype's rule: the nearest element in the same row
 * or column first, then the nearest element roughly in that direction.
 */
@Stable
class FocusHub {
    private val nodes = LinkedHashMap<Any, FocusNode>()

    var current: Any? by mutableStateOf(null)
        private set
    var lensOn: Boolean by mutableStateOf(true)
    var scope: String by mutableStateOf("")
        private set
    /** Bumped when the current element moves (layout, scroll) so the lens follows. */
    var layoutTick by mutableIntStateOf(0)
        private set

    /** Called when focus lands on an element; used for ambient colour and auto-scroll. */
    var onFocused: (FocusNode, scroll: Boolean) -> Unit = { _, _ -> }
    /** Called when moving up out of the top of a group finds nothing. */
    var onEdge: (FocusNode, Nav) -> Any? = { _, _ -> null }

    private val scopeMemory = HashMap<String, Any?>()
    private var manualScrollPending = false
    var density: Float = 1f
    /** Usable area of the library wall, excluding floating controls and system insets. */
    var coverViewport: Rect? = null

    fun node(key: Any): FocusNode? = nodes[key]
    fun currentNode(): FocusNode? = current?.let { nodes[it] }

    internal fun register(node: FocusNode) {
        nodes[node.key] = node
    }

    internal fun unregister(node: FocusNode) {
        if (nodes[node.key] === node) nodes.remove(node.key)
    }

    internal fun moved(node: FocusNode) {
        if (node.key == current) layoutTick++
    }

    fun items(scope: String = this.scope): List<FocusNode> =
        nodes.values.filter { it.scope == scope && it.enabled && it.rect() != null }

    internal fun firstVisibleCover(): FocusNode? = closestVisibleCover(null)

    /** Switches the active layer, remembering where focus was in the old one. */
    fun enterScope(scope: String, focus: Any? = null, scroll: Boolean = false) {
        if (this.scope == scope && focus == null) return
        if (this.scope != scope) manualScrollPending = false
        scopeMemory[this.scope] = current
        this.scope = scope
        val target = focus ?: scopeMemory[scope]
        if (target != null && nodes[target]?.let { it.scope == scope && it.enabled } == true) {
            current = null
            setFocus(target, scroll = scroll)
        } else {
            current = null
            firstItem()?.let { setFocus(it.key, scroll = false) }
        }
    }

    /** Top-left element of the active scope; back buttons only when nothing else is there. */
    fun firstItem(): FocusNode? {
        val all = items().filter { it.kind != LensKind.Cover || coverVisible(it.rect()!!) }
        val pool = all.filterNot { (it.key as? String)?.endsWith(":back") == true }.ifEmpty { all }
        return pool.minWithOrNull(compareBy<FocusNode>({ it.rect()!!.top }, { it.rect()!!.left }))
    }

    fun setFocus(key: Any?, scroll: Boolean = true) {
        if (key == null) {
            current = null
            return
        }
        val n = nodes[key] ?: return
        if (current == key) return
        current = key
        layoutTick++
        if (scroll) n.bringIntoView()
        onFocused(n, scroll)
    }

    /** Makes sure something in the active scope has focus (e.g. after its content changed). */
    fun ensureFocus() {
        val c = currentNode()
        if (c == null || c.scope != scope || !c.enabled || c.rect() == null) {
            current = null
            firstItem()?.let { setFocus(it.key, scroll = false) }
        }
    }

    fun handle(nav: Nav): Boolean {
        val lensWasOn = lensOn
        lensOn = true
        val activation = nav == Nav.Confirm || nav == Nav.Menu
        val horizontal = nav == Nav.Left || nav == Nav.Right
        if (manualScrollPending && (activation || horizontal || nav == Nav.Up || nav == Nav.Down)) {
            manualScrollPending = false
            val currentCover = currentNode()
            val currentRect = currentCover?.rect()
            val currentIsVisible = currentCover?.kind == LensKind.Cover && currentCover.scope == scope &&
                    currentCover.enabled && currentRect != null && coverVisible(currentRect)
            val target = if (currentIsVisible) null else closestVisibleCover(currentRect)
            if (target != null) setFocus(target.key, scroll = false)
            if (activation || (target != null && !horizontal)) return true
        }
        val cur = currentNode()
        val from = cur?.rect()
        if (cur == null || cur.scope != scope || !cur.enabled || from == null) {
            val first = (if (cur?.kind == LensKind.Cover || !lensWasOn) closestVisibleCover(from) else null)
                ?: firstItem() ?: return false
            setFocus(first.key)
            return true
        }
        if (cur.kind == LensKind.Cover && (nav == Nav.Confirm || nav == Nav.Menu || !lensWasOn)) {
            if (!coverVisible(from)) {
                val nearest = closestVisibleCover(from) ?: firstItem()
                setFocus(nearest?.key, scroll = false)
                return true
            }
            // Re-entering key navigation after touch must show what A/Y would operate on.
            if (!lensWasOn && (nav == Nav.Confirm || nav == Nav.Menu)) return true
        }
        cur.override?.invoke(nav)?.let { target ->
            setFocus(target)
            return true
        }
        return when (nav) {
            Nav.Confirm -> { cur.onActivate(); true }
            Nav.Menu -> cur.onMenu?.let { it(); true } ?: false
            Nav.Left, Nav.Right -> {
                val d = if (nav == Nav.Left) -1 else 1
                if (cur.onAdjust?.invoke(d) == true) true else move(cur, d, 0, nav)
            }
            Nav.Up -> move(cur, 0, -1, nav)
            Nav.Down -> move(cur, 0, 1, nav)
            else -> false
        }
    }

    private fun coverVisible(rect: Rect): Boolean {
        val viewport = coverViewport ?: return true
        if (viewport.width <= 0 || viewport.height <= 0) return false
        val center = rect.center
        if (rect.height <= viewport.height) return viewport.contains(center)
        // Very tall covers can fill the usable area while their own centers remain outside it.
        return center.x >= viewport.left && center.x < viewport.right &&
                viewport.center.y >= rect.top && viewport.center.y < rect.bottom
    }

    private fun closestVisibleCover(from: Rect?): FocusNode? {
        var nearest: FocusNode? = null
        var distance = Float.POSITIVE_INFINITY
        for (node in nodes.values) {
            if (node.scope != scope || !node.enabled || node.kind != LensKind.Cover) continue
            val rect = node.rect() ?: continue
            if (!coverVisible(rect)) continue
            val score = if (from == null) rect.top else (rect.center - from.center).getDistanceSquared()
            if (score >= distance) continue
            nearest = node
            distance = score
        }
        return nearest
    }

    private fun move(cur: FocusNode, dx: Int, dy: Int, nav: Nav): Boolean {
        val a = cur.rect() ?: return false
        val ax = a.center.x
        val ay = a.center.y
        var best: FocusNode? = null
        var bs = Float.MAX_VALUE
        var alt: FocusNode? = null
        var altS = Float.MAX_VALUE
        var row: FocusNode? = null
        var rs = Float.MAX_VALUE
        val minStep = 4f * density
        for (e in nodes.values) {
            if (e === cur || e.scope != scope || !e.enabled) continue
            val b = e.rect() ?: continue
            if (cur.kind != LensKind.Cover && e.kind == LensKind.Cover && !coverVisible(b)) continue
            val ox = b.center.x - ax
            val oy = b.center.y - ay
            val p = ox * dx + oy * dy
            val q = abs(ox * dy + oy * dx)
            if (p <= minStep) continue
            val lined = if (dx != 0) b.top < a.bottom && b.bottom > a.top else b.left < a.right && b.right > a.left
            val s = p + q * 2.2f
            if (lined && s < rs) { rs = s; row = e }
            if (q <= p * 1.25f) {
                if (s < bs) { bs = s; best = e }
            } else if (s < altS) { altS = s; alt = e }
        }
        val target = row ?: best ?: if (dy != 0) alt else null
        if (target != null) {
            setFocus(target.key)
            return true
        }
        val edge = onEdge(cur, nav) ?: return false
        setFocus(edge)
        return true
    }

    /** Mouse hover moves focus and shows the lens, like the prototype. */
    fun hover(key: Any) {
        val n = nodes[key] ?: return
        if (n.scope != scope || !n.enabled) return
        lensOn = true
        setFocus(key, scroll = false)
    }

    /** Touch and manual scrolling hide the lens until the next key, pad or hover input. */
    fun touched() {
        lensOn = false
    }

    fun manuallyScrolled() {
        // Scrolling can generate hover events when new covers move under a stationary cursor.
        manualScrollPending = true
        touched()
    }

    internal fun pointerActivated() {
        manualScrollPending = false
    }
}

/**
 * Registers an element with the [FocusHub] and makes it clickable. Click and
 * long-press work for touch and mouse; secondary click opens [onMenu].
 */
@Composable
fun Modifier.focusTarget(
    hub: FocusHub,
    key: Any,
    scope: String,
    kind: LensKind = LensKind.Soft,
    radius: Dp,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    clickable: Boolean = true,
    pointerEnabled: Boolean = true,
    onMenu: (() -> Unit)? = null,
    onAdjust: ((Int) -> Boolean)? = null,
    override: ((Nav) -> Any?)? = null,
    interactionSource: MutableInteractionSource? = null,
    scrollPadTop: Dp = 0.dp,
    scrollPadBottom: Dp = 0.dp,
    onActivate: () -> Unit,
): Modifier {
    val node = remember(key) { FocusNode(key) }
    val requester = remember { BringIntoViewRequester() }
    val coroutines = rememberCoroutineScope()
    val density = LocalDensity.current
    node.bringIntoView = {
        val c = node.coordinates
        if (c != null && c.isAttached) {
            val top = with(density) { scrollPadTop.toPx() }
            val bottom = with(density) { scrollPadBottom.toPx() }
            coroutines.launch {
                requester.bringIntoView(Rect(0f, -top, c.size.width.toFloat(), c.size.height + bottom))
            }
        }
    }
    val activate by rememberUpdatedState(onActivate)
    val menu by rememberUpdatedState(onMenu)
    node.scope = scope
    node.kind = kind
    node.radius = radius
    node.enabled = enabled
    node.onActivate = { activate() }
    node.onMenu = if (onMenu != null) ({ menu?.invoke() }) else null
    node.onAdjust = onAdjust
    node.override = override
    DisposableEffect(hub, node) {
        hub.register(node)
        onDispose { hub.unregister(node) }
    }
    val interaction = interactionSource ?: remember { MutableInteractionSource() }
    var m = this
        .bringIntoViewRequester(requester)
        .onGloballyPositioned {
            node.coordinates = it
            hub.moved(node)
        }
    if (pointerEnabled) m = m.pointerInput(key, scope) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    val change = e.changes.firstOrNull() ?: continue
                    if (change.type != PointerType.Mouse) continue
                    when (e.type) {
                        PointerEventType.Enter, PointerEventType.Move -> if (hub.current != key || !hub.lensOn) hub.hover(key)
                        PointerEventType.Press -> if (e.buttons.isSecondaryPressed && node.onMenu != null) {
                            change.consume()
                            hub.pointerActivated()
                            hub.hover(key)
                            node.onMenu?.invoke()
                        }
                        else -> Unit
                    }
                }
            }
        }
    if (clickable && pointerEnabled) {
        if (interactionSource == null && !LocalMotion.current.reduced) {
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(if (pressed) 0.975f else 1f, LocalMotion.current.spring(Springs.OrbShow), label = "glass press")
            m = m.graphicsLayer { scaleX = scale; scaleY = scale }
        }
        m = m.combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role,
            onLongClick = if (onMenu != null) ({
                hub.pointerActivated()
                hub.setFocus(key, scroll = false)
                node.onMenu?.invoke()
            }) else null,
        ) {
            hub.pointerActivated()
            hub.setFocus(key, scroll = false)
            node.onActivate()
        }
    }
    return m
}
