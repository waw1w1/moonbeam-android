package com.limelight.ui.library

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import com.limelight.ui.VariantHooks
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.limelight.R
import com.limelight.nvstream.StreamStartPolicy
import com.limelight.ui.data.AppUi
import com.limelight.ui.data.AppsState
import com.limelight.ui.data.CoverArt
import com.limelight.ui.data.CoverCache
import com.limelight.ui.data.HostUi
import com.limelight.ui.focus.FocusLens
import com.limelight.ui.focus.LensKind
import com.limelight.ui.focus.Nav
import com.limelight.ui.focus.focusTarget
import com.limelight.ui.glass.GlassCaps
import com.limelight.ui.glass.Icon
import com.limelight.ui.glass.LineIcon
import com.limelight.ui.glass.LocalBackdrop
import com.limelight.ui.glass.libraryGlass
import com.limelight.ui.library.LibraryModel.Companion.KEY_HOST_FACE
import com.limelight.ui.library.LibraryModel.Companion.KEY_SEARCH
import com.limelight.ui.library.LibraryModel.Companion.KEY_SEARCH_CLOSE
import com.limelight.ui.library.LibraryModel.Companion.KEY_SEARCH_FIELD
import com.limelight.ui.library.LibraryModel.Companion.KEY_SETTINGS
import com.limelight.ui.library.LibraryModel.Companion.SCOPE_LIBRARY
import com.limelight.ui.theme.Dimens
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.reducedTransition
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Springs
import com.limelight.ui.theme.Type
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What the library asks of its activity. */
interface LibraryActions {
    fun launch(intent: Intent)
    fun launchPreparedStream(intent: Intent)
    fun openSettings()
    fun openHelp()
    fun openEolFaq()
    fun onSearchInputFocused()
}

private val DimPalette = listOf(Color(0xFF14161D), Color(0xFF1C2029), Color(0xFF262B36), Color(0xFF171A22))

/** Wall geometry for the current window: five 200 x 300 columns on a 1280 dp tablet. */
private data class WallGeometry(val columns: Int, val coverW: Dp, val coverH: Dp)

private fun wallGeometry(avail: Dp, smallIcons: Boolean): WallGeometry {
    val minGap = 24f
    val twoColumnWidth = ((avail.value - minGap) / 2).coerceAtLeast(1f)
    val targetWidth = if (smallIcons) min(Dimens.CoverW.value, twoColumnWidth) * 0.8f else Dimens.CoverW.value
    val cols = floor((avail.value + minGap) / (targetWidth + minGap)).toInt().coerceIn(2, 8)
    val w = min(targetWidth, (avail.value - (cols - 1) * minGap) / cols).coerceAtLeast(1f)
    return WallGeometry(cols, w.dp, (w * 1.5f).dp)
}

@Composable
fun LibraryScreen(model: LibraryModel, actions: LibraryActions, tvPadding: Dp) {
    SideEffect { VariantHooks.recomposed("LibraryScreen") }
    val backend = model.backend
    val hub = model.hub
    val density = LocalDensity.current
    val hosts by backend.hosts.collectAsState()
    val ready by backend.ready.collectAsState()
    LaunchedEffect(hosts) { model.reconcile(hosts) }
    val host = model.selectedHost(hosts)
    val apps: AppsState? = if (host == null) null else key(host.uuid) { backend.apps(host.uuid).collectAsState().value }
    val stage = model.stage(hosts, apps)

    // System bars and cutouts, but not the keyboard: nothing on the stage moves for the IME
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val insetTop = max(insets.calculateTopPadding().value, tvPadding.value).dp
    val insetLeft = max(insets.calculateLeftPadding(LayoutDirection.Ltr).value, tvPadding.value).dp
    val insetRight = max(insets.calculateRightPadding(LayoutDirection.Ltr).value, tvPadding.value).dp
    val insetBottom = max(insets.calculateBottomPadding().value, tvPadding.value).dp

    val backdrop = rememberLayerBackdrop()
    val focusManager = LocalFocusManager.current
    LaunchedEffect(model.clearFocusTick) { if (model.clearFocusTick > 0) focusManager.clearFocus() }
    val arts = remember { mutableStateMapOf<String, CoverArt>() }
    val libraryScroll = key(model.selected) { rememberScrollState() }
    val searchTerm = model.query.trim()
    // Keep the original wall where the reader left it, even if a filter has just one row.
    val scroll = if (searchTerm.isEmpty()) libraryScroll
        else key(model.selected, searchTerm) { rememberScrollState() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val wallApps = (stage as? StageContent.Wall)?.apps

    // When the host changes or the stage changes kind, focus starts over like the
    // prototype's pickHost(): the first cover, or the first action of a state page
    val stageKind = stage::class
    LaunchedEffect(model.selected, stageKind) {
        withFrameNanos { }
        if (model.hostOpen || model.appMenu != null || model.searchOpen) return@LaunchedEffect
        if (hub.current == KEY_SEARCH && hub.node(KEY_SEARCH)?.enabled == true) return@LaunchedEffect
        if (hub.scope != SCOPE_LIBRARY) hub.enterScope(SCOPE_LIBRARY)
        val first = if (wallApps != null) {
            hub.firstVisibleCover()?.key ?: wallApps.firstOrNull()?.takeIf { scroll.value == 0 }?.let { "cover:${it.id}" }
        } else null
        when {
            first != null -> hub.setFocus(first, scroll = false)
            else -> {
                val action = hub.items().filter { (it.key as? String)?.startsWith("stage:") == true }
                    .minByOrNull { it.rect()!!.left }
                hub.setFocus(action?.key ?: KEY_HOST_FACE, scroll = false)
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(if (LocalMotion.current.reduced) Modifier.reducedTransition(
                listOf(model.selected, stageKind, model.hostPages?.lastOrNull(), model.appMenu?.page, model.searchOpen, hub.current)
            ) else Modifier)
            .background(Palette.Stage)
            .onGloballyPositioned { origin = it.positionInRoot() },
    ) {
        val screenW = maxWidth
        val screenH = maxHeight
        hub.onEdge = { node, nav ->
            val k = node.key
            if (nav == Nav.Up && k is String && k.startsWith("cover:")) {
                val r = node.rect()
                val w = with(density) { screenW.toPx() }
                if (r != null && r.center.x - origin.x > w * 0.7f) {
                    when {
                        hub.node(KEY_SEARCH)?.enabled == true -> KEY_SEARCH
                        hub.node(KEY_SEARCH_FIELD)?.enabled == true -> KEY_SEARCH_FIELD
                        else -> KEY_SETTINGS
                    }
                } else KEY_HOST_FACE
            } else null
        }
        val available = screenW - insetLeft - insetRight
        val stacked = available < 660.dp || (density.fontScale > 1.35f && available < 960.dp)
        val margin = if (stacked) 16.dp else Dimens.Margin
        val contentWidth = (available - margin * 2).coerceAtLeast(48.dp)
        val faceHeight = if (stacked) (28 + 42 * density.fontScale).dp else Dimens.CapsuleHeight
        val toolOffset = if (stacked) faceHeight + 8.dp else 0.dp
        val geom = wallGeometry(contentWidth, model.smallIcons)
        val wallTop = insetTop + Dimens.WallTop + toolOffset
        SideEffect {
            hub.coverViewport = with(density) {
                Rect(origin.x, origin.y + wallTop.toPx(), origin.x + screenW.toPx(),
                    origin.y + (screenH - insetBottom - 38.dp).toPx())
            }
        }

        LibraryCoverFlight(model, actions, arts, stage, origin, screenW, screenH, wallTop, insetBottom, scroll) {
            // Everything the glass samples: ambient light and the cover wall
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                StageAmbient(model, stage, arts)
                when (stage) {
                    is StageContent.Wall -> Wall(model, stage.host, stage.apps, arts, geom, scroll, insetLeft + margin, insetRight + margin, wallTop, insetBottom, actions)
                    is StageContent.Loading -> SkeletonWall(geom.columns, geom.coverW, geom.coverH,
                        insetLeft + margin, insetRight + margin, wallTop, stringResource(R.string.ui_loading_apps))
                    else -> Unit
                }
            }

            CompositionLocalProvider(LocalBackdrop provides backdrop) {
                // Covers slide under the capsules: blur instead of a divider line
                EdgeBand(insetTop + Dimens.EdgeBand + toolOffset, backdrop)

                if (stage !is StageContent.Wall && stage !is StageContent.Loading) {
                    StagePage(model, stage, actions, insetLeft + margin, (screenH.value * 0.3125f).dp.coerceAtLeast(wallTop))
                }

                if (stage is StageContent.Wall) {
                    MorePill(stage.apps.size, geom, scroll, wallTop, screenH, insetBottom, hub::manuallyScrolled)
                }

                // Tapping outside an open panel closes it, and the wall under it stays put
                if (model.hostOpen || model.appMenu != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures {
                                    if (model.appMenu != null) model.closeAppFully() else model.closeHosts()
                                }
                            }
                    )
                }

                val faceWidth = if (stacked) contentWidth else (contentWidth - (if (model.searchOpen) 424.dp else 144.dp)).coerceAtLeast(72.dp)
                HostCapsule(model, hosts, ready, insetTop, insetLeft + margin,
                    (screenH - insetTop - Dimens.CapsuleTop - 24.dp - insetBottom).coerceAtLeast(64.dp),
                    faceWidth, minOf(Dimens.HostListWidth, contentWidth), faceHeight, stacked, actions)
                if (!stacked || !model.hostOpen) {
                    ToolsCapsule(model, insetTop + toolOffset, insetRight + margin, minOf(400.dp, contentWidth),
                        actions, canSearch = stage is StageContent.Wall || stage is StageContent.NoMatch)
                }

                val menu = model.appMenu
                if (menu != null && host != null && menu.uuid == host.uuid) {
                    val anchor = hub.node("cover:${menu.app.id}")?.rect()
                    val appNow = (apps as? AppsState.Ready)?.apps?.firstOrNull { it.id == menu.app.id } ?: menu.app
                    AppPanel(model, host, menu.copy(app = appNow), arts["${host.uuid}:${menu.app.id}"], anchor, origin,
                        with(density) { screenW.toPx() }, with(density) { screenH.toPx() }, with(density) { insetTop.toPx() }, actions)
                }

                HintBar(model.toast, insetTop)

                FocusLens(hub, origin, backdrop, coverRect = { r ->
                    // The focused cover is lifted 4 dp and scaled to 1.05 around its centre
                    val dy = with(density) { 4.dp.toPx() }
                    val s = 1.05f
                    val cx = r.center.x
                    val cy = r.center.y - dy
                    Rect(cx - r.width * s / 2, cy - r.height * s / 2, cx + r.width * s / 2, cy + r.height * s / 2)
                })
            }
        }
    }
}

/**
 * Ambient light for the stage. It is its own composable so that following the
 * focus recomposes only this, not the whole screen.
 */
@Composable
private fun StageAmbient(model: LibraryModel, stage: StageContent, arts: Map<String, CoverArt>) {
    val hub = model.hub
    val wall = stage as? StageContent.Wall
    var lastCover by remember(wall?.host?.uuid) { mutableStateOf<Int?>(null) }
    LaunchedEffect(hub, wall?.host?.uuid) {
        snapshotFlow { hub.current }.collect { cur ->
            if (cur is String && cur.startsWith("cover:")) lastCover = cur.removePrefix("cover:").toIntOrNull()
        }
    }
    val palette: List<Color> = when (stage) {
        is StageContent.Offline -> Palette.OfflineAmbient
        is StageContent.Wall -> {
            val id = lastCover?.takeIf { c -> stage.apps.any { it.id == c } } ?: stage.apps.first().id
            val artKey = "${stage.host.uuid}:$id"
            val currentPalette = arts[artKey]?.palette
            var lastPalette by remember(artKey) { mutableStateOf<List<Color>?>(null) }
            LaunchedEffect(artKey, currentPalette) {
                if (currentPalette != null) lastPalette = currentPalette
            }
            currentPalette ?: lastPalette ?: DimPalette
        }
        else -> DimPalette
    }
    Ambient(palette)
}

@Composable
private fun Wall(
    model: LibraryModel,
    host: HostUi,
    apps: List<AppUi>,
    arts: MutableMap<String, CoverArt>,
    geom: WallGeometry,
    scroll: ScrollState,
    insetLeft: Dp,
    insetRight: Dp,
    top: Dp,
    insetBottom: Dp,
    actions: LibraryActions,
) {
    SideEffect { VariantHooks.recomposed("Wall") }
    val hub = model.hub
    val runningLabel = stringResource(R.string.ui_tag_resume)
    val hiddenLabel = stringResource(R.string.ui_tag_hidden)
    val density = LocalDensity.current
    val topPx = with(density) { top.roundToPx() }
    val rowHeight = with(density) { geom.coverH.roundToPx() }
    val rowStep = rowHeight + with(density) { Dimens.CoverRowGap.roundToPx() }
    val lifetime by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val foreground = lifetime == Lifecycle.State.RESUMED
    val backend = model.backend
    val ready by backend.ready.collectAsState()
    val menuApp = model.appMenu?.takeIf { it.uuid == host.uuid }?.app?.id
    val rows = remember(apps, geom.columns) { apps.chunked(geom.columns) }
    Box(
        Modifier
            .fillMaxSize()
            // mask-image: the wall fades out over its last 50 dp
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val h = size.height
                val fadeStart = ((h - 50.dp.toPx()) / h).coerceIn(0f, 1f)
                val fadeEnd = ((h - 38.dp.toPx()) / h).coerceIn(0f, 1f)
                drawRect(
                    Brush.verticalGradient(0f to Color.Black, fadeStart to Color.Black, fadeEnd to Color.Transparent),
                    blendMode = BlendMode.DstIn,
                )
            },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .pointerInput(hub) {
                    awaitPointerEventScope {
                        while (true) {
                            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Scroll) {
                                hub.manuallyScrolled()
                            }
                        }
                    }
                }
                .verticalScroll(scroll, enabled = model.appMenu == null && !model.hostOpen)
                .padding(start = insetLeft, end = insetRight, top = top, bottom = Dimens.WallBottom + insetBottom),
            verticalArrangement = Arrangement.spacedBy(Dimens.CoverRowGap),
        ) {
            rows.forEachIndexed { row, items ->
                val rowTop = topPx + row * rowStep
                val nearViewport by remember(scroll, rowTop, rowHeight, rowStep) {
                    derivedStateOf {
                        val viewport = scroll.viewportSize
                        // Keep positions for controller navigation and build covers around the viewport.
                        viewport > 0 && rowTop + rowHeight >= scroll.value - rowStep &&
                            rowTop <= scroll.value + viewport + rowStep
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    items.forEachIndexed { col, app ->
                        val index = row * geom.columns + col
                        val focusKey = "cover:${app.id}"
                        key(host.uuid, app.id) {
                            val showCover = nearViewport || menuApp == app.id
                            Box(Modifier.focusTarget(
                                hub, focusKey, SCOPE_LIBRARY, LensKind.Cover, radius = Dimens.CoverRadius,
                                pointerEnabled = showCover,
                                scrollPadTop = top + 8.dp, scrollPadBottom = Dimens.WallBottom,
                                onMenu = { model.openApp(host.uuid, app) },
                            ) { activateCover(model, host, app, actions) }.size(geom.coverW, geom.coverH)) {
                                if (showCover) {
                                    val art = key(model.coverRevision(host.uuid)) {
                                        RetainedCover(model, host, app, arts, foreground, ready, nearViewport)
                                    }
                                    val entrance = remember { if (scroll.value == 0) model.swapTick else 0 }
                                    Cover(
                                        app = app,
                                        art = art,
                                        isFocused = { hub.current == focusKey },
                                        running = host.runningAppId == app.id,
                                        width = geom.coverW,
                                        height = geom.coverH,
                                        index = index,
                                        swapTick = entrance,
                                        runningLabel = runningLabel,
                                        hiddenLabel = hiddenLabel,
                                    )
                                }
                            }
                        }
                    }
                    repeat(geom.columns - items.size) { Spacer(Modifier.width(geom.coverW)) }
                }
            }
        }
    }
}

@Composable
private fun RetainedCover(
    model: LibraryModel,
    host: HostUi,
    app: AppUi,
    arts: MutableMap<String, CoverArt>,
    foreground: Boolean,
    ready: Boolean,
    nearViewport: Boolean,
): CoverArt? {
    val artKey = "${host.uuid}:${app.id}"
    var art by remember(artKey) { mutableStateOf<CoverArt?>(null) }
    val inViewport by rememberUpdatedState(nearViewport)
    DisposableEffect(artKey) {
        onDispose { arts.remove(artKey) }
    }
    LaunchedEffect(artKey, foreground, ready, host.state) {
        if (!foreground || (art != null && art !is CoverArt.Missing)) return@LaunchedEffect
        suspend fun load() {
            val loaded = model.backend.loadCover(host.uuid, app)
            art = loaded
            arts[artKey] = loaded
        }
        val initialTick = model.coverNetworkTick
        load()
        if (art is CoverArt.Missing) {
            val networkChanges = snapshotFlow { model.coverNetworkTick }.filter { it != initialTick }.map { Unit }
            val oneDelayedRetry = flow {
                if (!model.backend.isDemo) {
                    delay(CoverCache.RETRY_AFTER_MS + 1_000)
                    emit(Unit)
                }
            }
            merge(networkChanges, oneDelayedRetry).first {
                if (inViewport && art is CoverArt.Missing) load()
                art !is CoverArt.Missing
            }
        }
    }
    return art
}

/** A: start, or resume the running game; with another game running, ask first. */
private fun activateCover(model: LibraryModel, host: HostUi, app: AppUi, actions: LibraryActions) {
    if (host.runningAppId != 0 && host.runningAppId != app.id) {
        model.openApp(host.uuid, app)
        return
    }
    val policy = if (host.runningAppId == app.id) StreamStartPolicy.RESUME_ONLY else StreamStartPolicy.START_OR_RESUME
    val (intent, why) = model.backend.startIntent(host.uuid, app, policy)
    if (intent != null) actions.launch(intent) else model.toast(why)
}

/** The top 124 dp band: backdrop blur under a fading scrim, no divider line. */
@Composable
private fun EdgeBand(height: Dp, backdrop: com.kyant.backdrop.backdrops.LayerBackdrop) {
    var m = Modifier.fillMaxWidth().height(height)
    if (GlassCaps.blur) {
        m = m.drawPlainBackdrop(
            backdrop = backdrop,
            shape = { androidx.compose.ui.graphics.RectangleShape },
            effects = { blur(22.dp.toPx()) },
            onDrawBackdrop = { draw ->
                // mask-image: linear-gradient(#000 58%, transparent)
                drawContext.canvas.saveLayer(Rect(Offset.Zero, size), androidx.compose.ui.graphics.Paint())
                draw()
                drawRect(Brush.verticalGradient(0.58f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                drawContext.canvas.restore()
            },
        )
    }
    Box(
        m.drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(
                0f to Palette.Scrim.copy(alpha = 0.6f), 0.6f to Palette.Scrim.copy(alpha = 0.35f), 1f to Color.Transparent,
            ))
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
/**「还有 N 个」: how many covers sit below the fold; a tap scrolls one row. */
@Composable
private fun MorePill(count: Int, geom: WallGeometry, scroll: ScrollState, wallTop: Dp, screenH: Dp, insetBottom: Dp,
                     onScroll: () -> Unit) {
    val density = LocalDensity.current
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val backdrop = LocalBackdrop.current
    val rowStep = with(density) { (geom.coverH + Dimens.CoverRowGap).toPx() }
    val top = with(density) { wallTop.toPx() }
    val viewport = with(density) { (screenH - 60.dp).toPx() }
    val below by remember(count, geom.columns, scroll, top, viewport, rowStep) {
        derivedStateOf {
            val row = ceil((scroll.value + viewport - top) / rowStep).toInt().coerceAtLeast(0)
            (count - row * geom.columns).coerceAtLeast(0)
        }
    }
    val visible by animateFloatAsState(if (below > 0) 1f else 0f, motion.spring(Springs.CoverLift), label = "more")
    if (visible < 0.01f && below == 0) return
    // While the keyboard is up the pill would only sit on top of the covers
    if (WindowInsets.isImeVisible) return
    val text = stringResource(R.string.ui_more, max(below, 1))
    Box(Modifier.fillMaxSize().padding(bottom = 10.dp + insetBottom), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier
                .graphicsLayer {
                    alpha = visible.coerceIn(0f, 1f)
                    translationY = (1f - visible) * 10.dp.toPx()
                }
                .height(36.dp)
                .libraryGlass(backdrop, radius = { 18.dp })
                .then(Modifier.clickableNoFocus {
                    onScroll()
                    scope.launch { scroll.animateScrollBy(with(density) { 330.dp.toPx() }) }
                })
                .padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicText(text, style = Type.style(14.sp, androidx.compose.ui.text.font.FontWeight.SemiBold, onGlass = true))
            LineIcon(Icon.ChevronDown, size = 18.dp)
        }
    }
}

@Composable
private fun Modifier.clickableNoFocus(onClick: () -> Unit): Modifier = this.clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
    onClick = onClick,
)

/** Search and settings, top right. Search pours the capsule open into a field. */
@Composable
private fun ToolsCapsule(model: LibraryModel, insetTop: Dp, insetRight: Dp, expandedWidth: Dp, actions: LibraryActions, canSearch: Boolean) {
    val hub = model.hub
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val backdrop = LocalBackdrop.current
    val keyboard = LocalSoftwareKeyboardController.current
    val p = remember { Animatable(0f) }
    LaunchedEffect(model.searchOpen) { p.animateTo(if (model.searchOpen) 1f else 0f, motion.spring(Springs.HostOpen)) }
    // Search only exists when there is a wall to search (nothing unusable is shown)
    val showSearch = canSearch || model.searchOpen
    val closedW = with(density) { (4.dp * 2 + Dimens.ToolButtonW * (if (showSearch) 2 else 1) + (if (showSearch) 2.dp else 0.dp)).toPx() }
    val openW = with(density) { expandedWidth.toPx() }
    val requester = remember { FocusRequester() }
    LaunchedEffect(model.searchFocusPending) {
        if (model.searchFocusPending) {
            fun requestFocus(): Boolean = try { requester.requestFocus() } catch (ignored: IllegalStateException) { false }
            if (!requestFocus()) {
                withFrameNanos { }
                if (!requestFocus()) model.clearTextFocus()
            }
            if (model.textEditing) keyboard?.show()
        }
    }
    Box(Modifier.fillMaxSize().padding(top = insetTop + Dimens.CapsuleTop, end = insetRight), contentAlignment = Alignment.TopEnd) {
        Box(
            Modifier
                .layout { measurable, _ ->
                    val w = (closedW + (openW - closedW) * p.value).roundToInt()
                    val h = Dimens.CapsuleHeight.roundToPx()
                    val placeable = measurable.measure(Constraints.fixed(w, h))
                    layout(w, h) { placeable.place(0, 0) }
                }
                .libraryGlass(backdrop, radius = { 28.dp }, refract = { p.targetValue == 0f && !p.isRunning }),
        ) {
            val open = model.searchOpen
            // Closed: two buttons
            Row(
                Modifier
                    .wrapContentSize(Alignment.TopEnd, unbounded = true)
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .graphicsLayer { alpha = (1f - p.value * 2.5f).coerceIn(0f, 1f) },
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val searchLabel = stringResource(R.string.ui_search)
                val settingsLabel = stringResource(R.string.ui_settings)
                if (showSearch) ToolButton(model, KEY_SEARCH, Icon.Search, searchLabel, enabled = !open) { model.openSearch() }
                ToolButton(model, KEY_SETTINGS, Icon.Sliders, settingsLabel, enabled = !open) { actions.openSettings() }
            }
            if (p.value > 0.001f || open) {
                Row(
                    Modifier
                        .wrapContentSize(Alignment.TopEnd, unbounded = true)
                        .align(Alignment.TopEnd)
                        .width(expandedWidth)
                        .height(Dimens.CapsuleHeight)
                        .graphicsLayer { alpha = ((p.value - 0.3f) / 0.5f).coerceIn(0f, 1f) }
                        .padding(start = 20.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LineIcon(Icon.Search, color = Palette.Ink2)
                    val placeholder = stringResource(R.string.ui_search_placeholder)
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val e = awaitPointerEvent(PointerEventPass.Initial)
                                        if (e.type == PointerEventType.Press) model.requestSearchFocus()
                                    }
                                }
                            }
                            .focusTarget(hub, KEY_SEARCH_FIELD, SCOPE_LIBRARY, radius = 24.dp, enabled = open, role = null, clickable = false) {
                                if (model.textEditing) keyboard?.show() else model.requestSearchFocus()
                            },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (model.query.isEmpty()) BasicText(placeholder, style = Type.style(16.sp, color = Palette.Ink2), maxLines = 1)
                        BasicTextField(
                            value = model.query,
                            onValueChange = { model.query = it },
                            singleLine = true,
                            textStyle = Type.style(16.sp),
                            cursorBrush = SolidColor(Palette.Accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(requester)
                                .focusProperties { canFocus = open && (model.searchFocusPending || model.textEditing) }
                                .onFocusChanged {
                                    model.onSearchFocusChanged(it.isFocused)
                                    if (it.isFocused) {
                                        hub.setFocus(KEY_SEARCH_FIELD, scroll = false)
                                        actions.onSearchInputFocused()
                                    }
                                }
                                .semantics { contentDescription = placeholder },
                        )
                    }
                    val closeLabel = stringResource(R.string.ui_close_search)
                    ToolButton(model, KEY_SEARCH_CLOSE, Icon.Close, closeLabel, enabled = open) {
                        keyboard?.hide()
                        model.closeSearch()
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolButton(model: LibraryModel, key: String, icon: Icon, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(Dimens.ToolButtonW, Dimens.ToolButtonH)
            .clip(RoundedCornerShape(24.dp))
            .focusTarget(model.hub, key, SCOPE_LIBRARY, radius = 24.dp, enabled = enabled, onActivate = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { LineIcon(icon) }
}

/** The hint bar: 48 dp glass at the top centre, gone after 2.4 s. */
@Composable
private fun HintBar(text: String?, insetTop: Dp) {
    val motion = LocalMotion.current
    val backdrop = LocalBackdrop.current
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    val v by animateFloatAsState(if (text != null) 1f else 0f, motion.spring(Springs.CoverLift), label = "hint")
    if (v < 0.01f && text == null) return
    Box(Modifier.fillMaxWidth().padding(top = insetTop + 26.dp), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier
                .graphicsLayer {
                    alpha = v.coerceIn(0f, 1f)
                    translationY = (1f - v) * -14.dp.toPx()
                    scaleX = 0.94f + 0.06f * v
                    scaleY = scaleX
                }
                .height(48.dp)
                .libraryGlass(backdrop, radius = { 24.dp })
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(last, style = Type.style(15.sp, androidx.compose.ui.text.font.FontWeight.Medium, onGlass = true), maxLines = 2)
        }
    }
}

