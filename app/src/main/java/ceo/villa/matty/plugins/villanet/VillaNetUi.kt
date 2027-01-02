package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Link
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.Pill
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.SwipedTabs
import ceo.villa.matty.ui.rememberOnPage
import ceo.villa.matty.ui.settings.MiniVerification
import ceo.villa.matty.ui.settings.VerificationSheet
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.theme.VillaNetRed
import ceo.villa.matty.ui.theme.VillaNetRedOnBlack
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val LiveRed = Color(0xFFFF3B47)
internal val VideoShape = RoundedCornerShape(20.dp)
internal val PanelTileShape = RoundedCornerShape(16.dp)
internal val RowThumbShape = RoundedCornerShape(12.dp)
/** Badges over pictures. */
internal val Glass = Color(0x99000000)
/** Buttons over the playing stream. */
internal val ControlGlass = Color(0x66000000)

/**
 * Paints [color] outside a rounded rect, over everything drawn inside. A SurfaceView (the stream)
 * ignores Compose clipping, so this is what rounds its corners. Goes before `clip` in the chain.
 */
internal fun Modifier.cornerMask(radius: Dp, color: Color) = drawWithCache {
    val r = radius.toPx()
    val path = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(Offset.Zero, size))
        addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(r)))
    }
    onDrawWithContent { drawContent(); drawPath(path, color) }
}

/** Lets a sideways rail run to the screen's edges, past the feed's side padding. */
internal fun Modifier.bleed(x: Dp) = layout { m, c ->
    val px = x.roundToPx()
    val p = m.measure(c.copy(minWidth = c.minWidth + 2 * px, maxWidth = c.maxWidth + 2 * px))
    layout(c.maxWidth, p.height) { p.placeRelative(-px, 0) }
}

internal fun openStream(plugin: VillaNetPlugin, host: PluginHost, s: VnStream) {
    // Twitch is watched on its own screen when the server allows it (else on Twitch); everything else plays here.
    if (s.isTwitch) plugin.openTwitch(host, s) else plugin.play(s.handle)
}

private fun liveCount(snap: VnSnapshot?) = snap?.streams.orEmpty().count { !it.alwaysOn && !it.paused && it.coveredBy.isEmpty() }

// ---- panel --------------------------------------------------------------------------------

@Composable
fun VillaNetPanel(plugin: VillaNetPlugin, host: PluginHost, args: Map<String, String>, onClose: () -> Unit) {
    VillaNetColors { VillaNetPanelBody(plugin, host, args, onClose) }
}

/** Inside VillaNET (and its bar elsewhere), the accent is VillaNET's own red, whatever the app accent is. */
@Composable
internal fun VillaNetColors(content: @Composable () -> Unit) {
    val base = Matty.colors
    val red = if (base.isDark) VillaNetRedOnBlack else VillaNetRed
    androidx.compose.runtime.CompositionLocalProvider(
        ceo.villa.matty.ui.theme.LocalMattyColors provides base.copy(accent = red, onAccent = Color.White, mentionBar = red, mention = red.copy(alpha = 0.10f)),
        content = content,
    )
}

@Composable
private fun VillaNetPanelBody(plugin: VillaNetPlugin, host: PluginHost, args: Map<String, String>, onClose: () -> Unit) {
    val me by plugin.access.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val snapError by plugin.error.collectAsState()
    val refused by plugin.appRefused.collectAsState()
    DisposableEffect(Unit) {
        plugin.setVisible(true)
        onDispose { plugin.setVisible(false) }
    }
    // Back from the app's own lock, which had taken the panel off the screen: where it was.
    val before = remember { plugin.watching.placeBefore(args) }
    // Each board is a page beside the others, so a swipe goes on through them.
    val heldBoards by plugin.boards.collectAsState()
    val pages = rememberPanelPages(
        before?.tab ?: if (args.containsKey("clip")) 1 else if (args.containsKey("plan")) 2 else 0, boardsNow(snap, heldBoards.boards, me),
    ) { there -> boardOpened(there, plugin.awards.notes.board, plugin.boards.value.boards ?: VnBoards()) }
    var tab by pages
    val boardsPlace = rememberBoardsPlace()
    var openClip by rememberOnPage("panel clip") { mutableStateOf(if (before != null) before.clip else args["clip"]) }
    // A stream started from a plan, or from a profile over the panel, plays on the Live tab.
    LaunchedEffect(plugin) { plugin.plans.toLive.collect { tab = 0 } }
    // Streaming was set up, on the lock screen or in Link my stream, maybe while the panel was away: the token is what is needed next.
    val setUp by plugin.myStream.toToken.collectAsState()
    LaunchedEffect(setUp) { if (setUp && plugin.myStream.takeToToken()) openToken(host) }
    val c = Matty.colors

    // The window, not the device: a phone on its side has a short window, a tablet a wide one.
    val conf = LocalConfiguration.current
    val landscape = conf.screenWidthDp > conf.screenHeightDp
    val compactHeight = conf.screenHeightDp < 480
    val wide = conf.screenWidthDp >= 600
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // The header floats over the content (no band): this is how far down the content starts.
    val headerH = statusTop + if (compactHeight) 56.dp else 64.dp

    val playing by plugin.playingHandle.collectAsState()
    // One that dropped is still being watched while it is waited for.
    val held by plugin.watching.held.collectAsState()
    val watched = watchedStream(snap, playing, held)

    // Full screen follows from the situation rather than being switched on and off: watching on
    // the Live tab with the phone on its side, or asked for with the button. Leaving it on a
    // phone that's still sideways keeps the side-by-side view until the phone is upright again.
    var fsRequested by rememberSaveable { mutableStateOf(false) }
    var rotatedByUs by rememberSaveable { mutableStateOf(false) }
    var sideBySide by rememberSaveable { mutableStateOf(false) }
    // Never over the page that says why the server refuses this Matty.
    val fullscreen = watched != null && refused == null && (fsRequested || (landscape && compactHeight && tab == 0 && !sideBySide))
    val activity = LocalContext.current as? android.app.Activity
    fun restoreOrientation() {
        if (rotatedByUs) {
            rotatedByUs = false
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    fun enterFullscreen() {
        fsRequested = true
        // An upright phone turns for it, as video apps do; a tablet letterboxes in its window.
        if (!landscape && !wide) {
            rotatedByUs = true
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
    fun leaveFullscreen() {
        fsRequested = false
        if (landscape) sideBySide = true
        restoreOrientation()
    }
    val watching = watched != null
    // On the plugin's own signal, which arrives even while the app is in the background (the
    // stream stops there) and the screen isn't being drawn.
    LaunchedEffect(Unit) {
        plugin.playingHandle.collect { if (it == null) { fsRequested = false; restoreOrientation() } }
    }
    LaunchedEffect(landscape) { if (!landscape) { sideBySide = false; if (!rotatedByUs) fsRequested = false } }
    DisposableEffect(Unit) {
        onDispose { if (rotatedByUs) activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    // While a stream plays (or connects, or is waited for), the screen stays on; an error lets it sleep.
    // By the modifier: a page that is leaving and the one that comes are both there for a moment, and it counts them.
    val playerFailed = plugin.player?.state?.collectAsState()?.value == WhepState.Failed && held == null
    val holdScreen = watching && !playerFailed
    BackHandler(enabled = fullscreen) { leaveFullscreen() }

    // The streamer ended it (it didn't come back in time): the slot says so for a moment rather
    // than vanishing under the finger.
    var lastWatched by remember { mutableStateOf<VnStream?>(null) }
    LaunchedEffect(watched) { if (watched != null) lastWatched = watched }
    val ended by plugin.watching.ended.collectAsState()
    // Where the app's lock found it, once: full screen by its button, which turned the phone.
    LaunchedEffect(Unit) { if (before?.fullScreen == true && watched != null) enterFullscreen() }
    DisposableEffect(Unit) { onDispose { plugin.watching.leftFrom(host.repo, PanelPlace(args, tab, openClip, fsRequested)) } }
    // Opened by its own button, it is the panel that was asked for, not a stream from before.
    LaunchedEffect(Unit) { if (args.isEmpty() && before == null) plugin.watching.openedPlainly() }
    // The lock is open: what waited for that plays.
    val asked by plugin.watching.asked.collectAsState()
    val mayWatch = outdated == null && me?.canWatch == true && me?.configured == true && refused == null
    LaunchedEffect(mayWatch, asked, snap == null) { if (mayWatch && asked != null && snap != null && plugin.watching.goOn(host)) tab = 0 }
    ClipsAskedFor(plugin) { if (fullscreen) leaveFullscreen(); tab = 1 }

    val tabsVisible = outdated == null && me != null && me?.configured == true && me?.access != "locked"
    val name = nameOf(me)
    Box(Modifier.fillMaxSize().background(c.background).semantics { paneTitle = name }.then(if (holdScreen) Modifier.keepScreenOn() else Modifier)) {
        Box(
            Modifier.fillMaxSize()
                // The camera cutout and side navigation bar, once, for the header and every tab.
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .then(if (fullscreen) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            // On the Live tab too while a refusal takes the player's place, until the stream stops.
            val mini = (tab != 0 || refused != null) && watched != null
            val bottom = navBottom + 24.dp + if (mini) 68.dp else 0.dp
            when (panelPage(outdated, me, refused)) {
                PanelPage.OutOfStep -> OutOfStep(host, outdated.orEmpty(), top = headerH)
                PanelPage.Waiting -> if (snapError != null) SnapshotPending(plugin, snapError, Icons.Outlined.LiveTv, headerH) else CenteredLoading(Modifier.padding(top = headerH))
                PanelPage.Refused -> SnapshotPending(plugin, snapError, tabIcons[tab.coerceIn(tabIcons.indices)], headerH)
                PanelPage.NotSetUp -> PanelMessage(Icons.Outlined.Lock, "$name is not set up yet", "An admin sets the Broadcast Box URL in the System Console.", top = headerH)
                PanelPage.Locked -> LockScreen(plugin, clip = openClip != null, top = headerH, bottom = navBottom + 16.dp)
                // A swipe across the page goes to the one beside it: the next tab, and among the boards the next board.
                PanelPage.Tabs -> SwipedTabs(pages.strip, id = pages::idOf, over = { BoardsOver(plugin, pages, boardsPlace, top = headerH) }) { page ->
                    when (page) {
                        0 -> LiveTab(
                            plugin, host, snap, snapError,
                            shown = watched ?: ended, ended = watched == null && ended != null,
                            side = landscape && wide, top = headerH, navBottom = navBottom,
                            videoElsewhere = fullscreen, open = tab == 0,
                            onFullscreen = { enterFullscreen() },
                            onCloseEnded = { plugin.watching.closeEnded() },
                        )
                        1 -> ClipsTab(plugin, host, open = tab == 1, top = headerH, bottom = bottom) { openClip = it }
                        2 -> PlansTab(plugin, host, snap, snapError, highlight = args["plan"], top = headerH, bottom = bottom)
                        else -> BoardPage(plugin, host, snap, snapError, pages, pages.boardAt(page), boardsPlace, top = headerH, bottom = bottom) { openClip = it }
                    }
                }
            }
            // Another tab while a stream plays: a pill to get back to it (or stop it), so its
            // sound never plays on with nothing to control it.
            AnimatedVisibility(
                mini, modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
                exit = slideOutVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it } + fadeOut(),
            ) {
                (watched ?: lastWatched)?.let { s -> MiniPlayer(plugin, host, s, onOpen = { tab = 0 }) }
            }
            VillaNetHeader(
                plugin, host, me, tabsVisible = tabsVisible, tab = tab, onTab = { tab = it }, between = { pages.between },
                liveCount = liveCount(snap), wide = wide, compactHeight = compactHeight, onBack = onClose,
            )
        }
        if (fullscreen && watched != null) FullscreenPlayer(plugin, host, snap, watched, onExit = { leaveFullscreen() })
        // Only while the reader may watch, and never over a VillaNET too old for this app: a
        // locked reader unlocks on the lock screen, and the clip asked for opens after that.
        if (clipViewerShown(outdated, me)) openClip?.let { id ->
            // Here the lock is already under the viewer: the server saying "locked" has the
            // reader's access asked again, and the lock screen takes the viewer's place.
            ClipViewer(plugin, host, id, onUnlock = { plugin.resync() }) { openClip = null }
        }
    }
}

/** One floating row: back, the tabs (or the name, before there are any), and the menu. */
@Composable
private fun VillaNetHeader(
    plugin: VillaNetPlugin, host: PluginHost, me: VnAccess?, tabsVisible: Boolean, tab: Int, onTab: (Int) -> Unit, between: () -> Float?,
    liveCount: Int, wide: Boolean, compactHeight: Boolean, onBack: () -> Unit,
) {
    val c = Matty.colors
    val clipsNews = clipsTabNews(plugin)
    Row(
        Modifier.fillMaxWidth().statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = if (compactHeight) 4.dp else 8.dp).height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Pill { PillIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onBack) }
        if (!tabsVisible || wide) {
            // A pill like the rest, so the feed scrolling under it never shows through the name.
            Spacer(Modifier.width(8.dp))
            Pill {
                Spacer(Modifier.width(8.dp))
                AsyncImage(model = plugin.api?.iconUrl, contentDescription = null, modifier = Modifier.size(28.dp).clip(CircleShape))
                Spacer(Modifier.width(8.dp))
                // The server's name for the plugin, up to 32 characters: never at the cost of the tabs.
                Text(nameOf(me), style = MaterialTheme.typography.titleMedium, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp))
                Spacer(Modifier.width(14.dp))
            }
        }
        if (tabsVisible) {
            Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                SegmentedPill(
                    labels = listOf("Live", "Clips", "Plans", "Boards"),
                    icons = tabIcons,
                    selected = tab, onSelect = onTab, between = between,
                    // Someone's live and you're elsewhere: a dot on Live.
                    dotAt = if (liveCount > 0 && tab != 0) 0 else -1,
                    dotLabel = "Live, $liveCount live now",
                    // Clips not seen yet, or drafts waiting: a dot on Clips.
                    alsoDotAt = if (clipsNews != null && tab != 1) 1 else -1, alsoDotLabel = clipsNews,
                    modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth(),
                )
            }
        } else Spacer(Modifier.weight(1f))
        if (me != null) Pill { PanelMenu(plugin, host, me) }
        // Still waiting on VillaNET: the one thing worth doing is asking again.
        else Pill { PillIconButton(Icons.Outlined.Refresh, "Refresh") { plugin.askAgain() } }
    }
}

/** What the panel shows under its header: see [panelPage]. */
internal enum class PanelPage { OutOfStep, Waiting, Refused, NotSetUp, Locked, Tabs }

/**
 * What the panel shows under its header, for the plugin [outdated] (too old for this app), the
 * reader's [access] and [refused] (the server's sentence while it refuses this Matty for the app
 * check). A refusal is shown on every tab, whether or not a snapshot is in hand, until a gated
 * read is answered again: never what the server is refusing.
 */
internal fun panelPage(outdated: String?, access: VnAccess?, refused: String?): PanelPage = when {
    outdated != null -> PanelPage.OutOfStep
    access == null -> PanelPage.Waiting
    refused != null -> PanelPage.Refused
    !access.configured -> PanelPage.NotSetUp
    access.access == "locked" -> PanelPage.Locked
    else -> PanelPage.Tabs
}

/** The tabs' icons, in the tabs' order: Live, Clips, Plans, Boards. */
private val tabIcons = listOf(Icons.Outlined.LiveTv, Icons.Outlined.Movie, Icons.Outlined.CalendarMonth, Icons.Outlined.EmojiEvents)

/**
 * MarkOut's segmented control: one solid pill, a bubble that travels to the picked segment.
 * Labels share the width evenly; when they don't fit (large text), each gets what its label
 * needs; failing that, icons stand in (the labels still read out).
 */
@Composable
internal fun SegmentedPill(
    labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier,
    icons: List<ImageVector>? = null, dotAt: Int = -1, dotLabel: String? = null,
    /** A second dot, for another reason than the first's. */
    alsoDotAt: Int = -1, alsoDotLabel: String? = null,
    /** While a swipe is between two segments' pages, where it is (1.5: halfway from the second to the third): the bubble goes with it. */
    between: () -> Float? = { null },
) {
    val c = Matty.colors
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    // The measurer is a new one when the text size, or how bold Android draws text, changes.
    val natural = remember(labels, style, density, measurer) {
        labels.map { l -> with(density) { measurer.measure(l, style, maxLines = 1).size.width.toDp() } }
    }
    BoxWithConstraints(modifier.height(48.dp)) {
        val n = labels.size
        val avail = maxWidth - 4.dp
        val fittedTotal = natural.fold(0.dp) { a, w -> a + w + 12.dp }
        val equal = (natural.maxOrNull() ?: 0.dp) + 16.dp <= avail / n
        val fitted = !equal && fittedTotal <= avail
        val iconsOnly = !equal && !fitted && icons != null
        val widths = if (fitted) {
            val extra = (avail - fittedTotal) / n
            natural.map { it + 12.dp + extra }
        } else List(n) { avail / n }
        val offsets = widths.runningFold(0.dp) { a, w -> a + w }
        val sel = selected.coerceIn(0, n - 1)
        val left = remember { Animatable(offsets[sel], Dp.VectorConverter) }
        val right = remember { Animatable(offsets[sel + 1], Dp.VectorConverter) }
        val shownSel = remember { intArrayOf(sel) }
        val where by rememberUpdatedState(between)
        val swiped by remember { derivedStateOf { where() != null } }
        // The segment whose page fills most of the window lights up.
        val lit by remember(sel) { derivedStateOf { where()?.roundToInt() ?: sel } }
        LaunchedEffect(sel, offsets, swiped) {
            if (swiped) snapshotFlow { where() }.collect { at ->
                if (at == null) return@collect
                val i = at.toInt().coerceIn(0, n - 1)
                val next = (i + 1).coerceAtMost(n - 1)
                left.snapTo(lerp(offsets[i], offsets[next], at - i)); right.snapTo(lerp(offsets[i + 1], offsets[next + 1], at - i))
            } else if (sel == shownSel[0]) {
                // Widths changed (rotation, text size): the bubble just goes there.
                left.snapTo(offsets[sel]); right.snapTo(offsets[sel + 1])
            } else {
                shownSel[0] = sel
                // The edge facing the new segment sets off first and the other catches up.
                val goingRight = offsets[sel] > left.value
                val leads = spring<Dp>(dampingRatio = 0.72f, stiffness = 600f)
                val follows = spring<Dp>(dampingRatio = 0.9f, stiffness = 240f)
                launch { left.animateTo(offsets[sel], if (goingRight) follows else leads) }
                launch { right.animateTo(offsets[sel + 1], if (goingRight) leads else follows) }
            }
        }
        val bubble = c.selected
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        Row(
            Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)).background(c.pill).pointerInput(Unit) {}
                .drawBehind {
                    val l = (2.dp + left.value + 3.dp).toPx()
                    val w = (right.value - left.value - 6.dp).toPx().coerceAtLeast(0f)
                    val x = if (rtl) size.width - l - w else l
                    drawRoundRect(bubble, topLeft = Offset(x, 4.dp.toPx()), size = Size(w, 40.dp.toPx()), cornerRadius = CornerRadius(20.dp.toPx()))
                }
                .padding(horizontal = 2.dp).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            labels.forEachIndexed { i, label ->
                val on = i == sel
                val tint by animateColorAsState(if (i == lit) c.title else c.textSecondary, label = "segment")
                Box(
                    Modifier.width(widths[i]).fillMaxHeight()
                        .selectable(selected = on, interactionSource = null, indication = null, role = Role.Tab) { onSelect(i) }
                        .semantics {
                            if (i == dotAt && dotLabel != null) contentDescription = dotLabel
                            else if (i == alsoDotAt && alsoDotLabel != null) contentDescription = alsoDotLabel
                            else if (iconsOnly) contentDescription = label
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (iconsOnly) Icon(icons!![i], null, tint = tint, modifier = Modifier.size(22.dp))
                        else Text(label, color = tint, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // A badge on the corner: shown in either tier, and it never moves the layout.
                        if (i == dotAt || i == alsoDotAt) Box(
                            Modifier.align(Alignment.TopEnd).offset(x = 7.dp, y = if (iconsOnly) (-1).dp else 1.dp)
                                .size(6.dp).background(c.accent, CircleShape),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LockScreen(plugin: VillaNetPlugin, clip: Boolean, top: Dp, bottom: Dp) {
    val c = Matty.colors
    val name = plugin.displayName()
    val cause by plugin.watching.cause.collectAsState()
    // Looked at again now and then: a stream asked for a while ago lapses.
    val asked by plugin.watching.asked.collectAsState()
    val now = rememberNow()
    val wanted = remember(asked, now) { plugin.watching.wanted() }
    val lines = lockLines(name, cause, wanted, clip)
    // Scrolls, so a phone on its side with the keyboard up can still reach the field and button.
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = top + 8.dp, bottom = bottom),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MattyCard(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
            Box(Modifier.size(64.dp).background(c.pill, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Lock, null, tint = c.accent, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text("Unlock $name", style = MaterialTheme.typography.titleLarge, color = c.title)
            // Why it is locked, and what opening it leads to.
            Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(top = 6.dp)) }
            }
            Spacer(Modifier.height(6.dp))
            LinkForm(plugin, "Unlock", explained = false)
        }
    }
}

/**
 * The bearer token's form: why, the field, the server's word on a failure, and the button called
 * [button]. On the lock screen, and in Link my stream's dialog, which [onLinked] closes. On a server
 * that makes bearer tokens there is a second, quieter button for a reader who has none, with a line
 * that says so where [explained]. One of the two at a time: each waits for the other.
 */
@Composable
internal fun LinkForm(plugin: VillaNetPlugin, button: String, onLinked: () -> Unit = {}, explained: Boolean = true) {
    val c = Matty.colors
    val access by plugin.access.collectAsState()
    val settingUp by plugin.myStream.settingUp.collectAsState()
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // From the press on: [settingUp] is so only once the server is asked, and two presses can come before that.
    var making by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val linked by rememberUpdatedState(onLinked)
    val send = {
        if (!busy && !making && !settingUp) {
            busy = true
            scope.launch {
                status = plugin.myStream.link(token)
                if (status == null) { token = ""; linked() }
                busy = false
            }
        }
    }
    val setUp = {
        if (!busy && !making && !settingUp) {
            making = true
            status = null
            scope.launch {
                status = plugin.myStream.setUp()
                making = false
                if (status == null) { token = ""; linked() }
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Text(
            "Paste the bearer token your streaming software publishes with. It is checked once by Broadcast Box and never stored on this phone.",
            style = MaterialTheme.typography.bodyMedium, color = c.textSecondary,
        )
        Spacer(Modifier.height(16.dp))
        TokenField(token, sending = busy, onSend = send) { token = it; status = null }
        AnimatedVisibility(status != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Text(status.orEmpty(), color = c.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        Spacer(Modifier.height(16.dp))
        PillButton(button, primary = true, enabled = !settingUp, loading = busy, modifier = Modifier.fillMaxWidth(), height = 56.dp, onClick = send)
        if (setUpOffered(access) || settingUp) {
            if (explained) Text(
                setUpLine(plugin.displayName()), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 20.dp),
            )
            Spacer(Modifier.height(12.dp))
            PillButton(SET_UP, enabled = !busy, loading = settingUp, loadingText = SETTING_UP, modifier = Modifier.fillMaxWidth(), onClick = setUp)
        }
    }
}

/** The header's ⋮: who you are on the plugin, Refresh, and the rarely-used account action. */
@Composable
private fun PanelMenu(plugin: VillaNetPlugin, host: PluginHost, me: VnAccess) {
    val c = Matty.colors
    val self by host.repo.me.collectAsState()
    var open by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Box {
        PillIconButton(Icons.Outlined.MoreVert, "More") { open = true }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(24.dp), containerColor = c.pill) {
            Row(
                Modifier.widthIn(max = 280.dp).padding(horizontal = 12.dp, vertical = 10.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(model = plugin.api?.iconUrl, contentDescription = null, modifier = Modifier.size(24.dp).clip(CircleShape))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(nameOf(me), color = c.title, style = MaterialTheme.typography.titleSmall)
                    Text(accessLine(me, self?.username), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
            // Whether this Matty is the official build, which release this server presents, and
            // whether it verified this app. As wide as a menu's rows get, so nothing moves as they come.
            MiniVerification(plugin.checks(), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp).width(264.dp)) { open = false; verifying = true }
            // Where streaming software publishes, as the server's admin set it: a tap copies it.
            whipShown(me)?.let { address ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text("Stream to", color = c.title)
                            Text(address, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, tint = c.icon) },
                    // Android shows its own word that it was copied.
                    onClick = { open = false; clipboard.setText(AnnotatedString(address)) },
                    modifier = Modifier.widthIn(max = 320.dp),
                )
            }
            HorizontalDivider(color = c.divider)
            DropdownMenuItem(
                text = { Text("Refresh", color = c.title) },
                leadingIcon = { Icon(Icons.Outlined.Refresh, null, tint = c.icon) },
                // While the server refuses this Matty for the app check, Refresh proves it once more, as Try again does.
                onClick = { open = false; plugin.askAgain() },
            )
            DropdownMenuItem(
                text = { Text(YOU_TITLE, color = c.title) },
                leadingIcon = { Icon(Icons.Outlined.AccountCircle, null, tint = c.icon) },
                onClick = { open = false; host.openPanel(VILLANET_ID, mapOf(YOU_ARG to "1")) },
            )
            // Let in (by the list or because every member is): the lock screen's form, for a
            // member who starts streaming.
            if (linkOffered(me)) DropdownMenuItem(
                text = { Text("Link my stream", color = c.title) },
                leadingIcon = { Icon(Icons.Outlined.Link, null, tint = c.icon) },
                onClick = { open = false; linking = true },
            )
            if (me.linked) DropdownMenuItem(
                text = { Text("Unlink my stream", color = c.destructive) },
                leadingIcon = { Icon(Icons.Outlined.LinkOff, null, tint = c.destructive) },
                onClick = { open = false; confirm = true },
            )
        }
    }
    // Closes by itself once linked: the menu then offers Unlink.
    if (linking && linkOffered(me)) LinkStreamDialog(plugin, "Link your stream", null) { linking = false }
    if (confirm) UnlinkDialog(plugin, host) { confirm = false }
    if (verifying) VerificationSheet(plugin.checks(), plugin::checkAgain, host::openUrl) { verifying = false }
}

/** A full-panel message under the header; it scrolls, so a short window never squeezes it. */
@Composable
internal fun PanelMessage(icon: ImageVector, title: String, body: String, top: Dp, action: (@Composable () -> Unit)? = null) {
    EmptyState(icon, title, body, Modifier.verticalScroll(rememberScrollState()).padding(top = top), action = action)
}

/**
 * The server's VillaNET is older than this app is written for. The two are released as a pair;
 * rather than guess at what an older plugin means, the app says which one it needs.
 */
@Composable
private fun OutOfStep(host: PluginHost, theirs: String, top: Dp) {
    val self by host.repo.me.collectAsState()
    val admin = self?.isSystemAdmin == true
    PanelMessage(
        Icons.Outlined.SystemUpdate, "Matty Plugin needs an update",
        outOfStepWords(theirs) + if (admin) " Install it in System Console → Plugins." else " Ask an admin to update it.",
        top,
    )
}

/**
 * Before the plugin's first answer, or while it refuses this Matty for the app check: a spinner,
 * or (if the answer didn't come, or was a refusal) why, and the way to ask again.
 */
@Composable
internal fun SnapshotPending(plugin: VillaNetPlugin, error: String?, icon: ImageVector, top: Dp) {
    val refused by plugin.appRefused.collectAsState()
    val proving = plugin.proving()
    val words = if (error != null || refused != null) pendingWords(plugin.displayName(), refused, proving, notRunning = error == VillaNetApi.notRunning(plugin.shownName)) else null
    if (words != null) {
        val (title, body) = words
        // Refused for the app check: the person's tap proves this Matty once more.
        PanelMessage(icon, title, body, top, action = { PillButton("Try again", icon = Icons.Outlined.Refresh) { plugin.askAgain() } })
    } else CenteredLoading(Modifier.padding(top = top))
}

/**
 * The title and the sentence of [SnapshotPending] for the plugin called [name]: [refused] is the
 * server's sentence while it refuses this Matty for not having passed its app check, null when it
 * simply didn't answer. Null while a refusal for the app check is in hand and this Matty's proof
 * is still on its way ([proving]): the answer is waited for. [notRunning]: the server did answer,
 * and the plugin isn't running on it.
 */
internal fun pendingWords(name: String, refused: String?, proving: Boolean = false, notRunning: Boolean = false): Pair<String, String>? = when {
    refused != null && proving -> null
    refused != null -> "$name is for the official Matty app" to refused
    notRunning -> "Can't reach $name" to VillaNetApi.notRunning(name)
    else -> "Can't reach $name" to "Check your connection, then try again."
}
