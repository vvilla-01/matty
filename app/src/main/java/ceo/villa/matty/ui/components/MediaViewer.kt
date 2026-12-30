package ceo.villa.matty.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.MediaItem
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long a picture takes to the full screen, and back into its message. */
private const val OPEN_MS = 320
private const val CLOSE_MS = 260

/** How long the dots show over a video that has just come up, and how high they stand there. */
private const val DOTS_MS = 2_500L
private val DotsOverVideo = 88.dp

/** Off quickly, and slowly into place. */
private val Settling = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** One page's picture as it lies there now: what is drawn once the full one is in, and how far it is zoomed and moved. */
private class PageView {
    var picture by mutableStateOf<Painter?>(null)
    var zoom by mutableStateOf(Zoom())
    /** Where a double tap is taking it; null while it lies still or follows the fingers. */
    var goal by mutableStateOf<Zoom?>(null)
    private var way: Job? = null

    /** Zoomed in, or on the way there: not while it goes back to fitting the page. */
    val near: Boolean get() = (goal ?: zoom).scale > 1f

    /** It lies at [zoom] at once. */
    fun lay(zoom: Zoom) { way?.cancel(); goal = null; this.zoom = zoom }

    /** It goes to [to], with a little bounce at the end. */
    fun go(to: Zoom, scope: CoroutineScope) {
        way?.cancel()
        val from = zoom
        goal = to
        way = scope.launch {
            // The goal is read every time: a finger may move it meanwhile.
            animate(0f, 1f, animationSpec = ZoomBounce) { t, _ -> zoom = zoomBetween(from, goal ?: to, t) }
            // To the very end: at 1.0000001 the page would stay locked against swiping.
            zoom = goal ?: to
            goal = null
        }
    }
}

/**
 * Full-screen photos and videos. A post's media opens together at the one tapped, and a swipe
 * left or right moves through the rest, the dots at the bottom saying where you are. Photos pinch or
 * double-tap to zoom (a zoomed photo pans instead of swiping on); a single tap hides everything but
 * the picture.
 *
 * The picture tapped grows out of its place [from] its message, over the page that is on, and the
 * one shown last shrinks back into its own ([PictureFlight]). One without a place in sight fades.
 */
@Composable
fun AnimatedVisibilityScope.MediaViewer(nav: Navigator, items: List<MediaItem>, start: Int, from: PictureSpots?) {
    if (items.isEmpty()) return
    val repo = LocalRepo.current
    val pager = rememberPagerState(initialPage = start.coerceIn(0, items.lastIndex)) { items.size }
    // Open, or on the way there: not while it closes.
    val staying = transition.targetState == EnterExitState.Visible
    // How far it is open. It changes with every frame: read it only to draw.
    val open = transition.animateFloat(
        { tween(if (targetState == EnterExitState.Visible) OPEN_MS else CLOSE_MS, easing = Settling) }, label = "open",
    ) { if (it == EnterExitState.Visible) 1f else 0f }
    val whollyOpen by remember(open) { derivedStateOf { open.value >= 1f } }
    val mostlyOpen by remember(open) { derivedStateOf { open.value > 0.5f } }
    val views = remember { HashMap<Int, PageView>() }
    fun viewOf(page: Int) = views.getOrPut(page) { PageView() }
    val stage = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // Its video went on in the small player, not back into the message.
    var docked by remember { mutableStateOf(false) }
    val flight = remember(staying) {
        val page = pager.currentPage.coerceIn(0, items.lastIndex)
        val view = viewOf(page)
        val size = stage[0]?.size?.toSize()
        val full = view.picture?.takeIf { drawable(it.intrinsicSize) }?.let { p -> size?.let { Drawn(p, pictureIn(p.intrinsicSize, Rect(Offset.Zero, it)).size) } }
        if (docked) null else from?.flight(items[page].place, full) { rect, whole ->
            // Let go in the middle of a swipe, it leaves from where the swipe had it.
            zoomedIn(rect, whole, view.zoom.scale, view.zoom.offset).translate(pager.getOffsetDistanceInPages(page) * whole.width, 0f)
        }
    }
    // On its way, the picture is drawn by itself over the pages, and is gone from its message.
    val apart = flight != null && !(staying && whollyOpen)
    if (from != null && flight != null) DisposableEffect(flight) {
        val away = derivedStateOf { open.value > 0f }
        from.lift(items[pager.currentPage.coerceIn(0, items.lastIndex)].place, away)
        onDispose { from.putDown(away) }
    }
    // A second press while it closes isn't for the page beneath.
    fun leave() { if (staying) nav.pop() }
    BackHandler(enabled = staying) { nav.pop() }
    // Whoever was typing on the page beneath is done with that: its keyboard would stay up over the picture.
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.clearFocus(); keyboard?.hide() }
    // One tap hides everything but the picture (top bar and system bars); another brings it back.
    var chrome by remember { mutableStateOf(true) }
    // The controls of the video on screen are up. They start hidden, and its player says nothing of that.
    var controlsUp by remember { mutableStateOf(false) }
    // The photo on screen is zoomed in: one-finger drags pan it rather than turning the page.
    var zoomed by remember { mutableStateOf(false) }
    // The player of the video on screen, for the small player to take along.
    var playerHold by remember { mutableStateOf<PlayerHold?>(null) }
    val activity = LocalContext.current as? android.app.Activity
    if (mostlyOpen) DisposableEffect(activity) {
        // Always on black: light icons here, even in the light theme; put back on the way out.
        val ctl = activity?.window?.let { w -> WindowCompat.getInsetsController(w, w.decorView) }
        val lightStatus = ctl?.isAppearanceLightStatusBars
        val lightNav = ctl?.isAppearanceLightNavigationBars
        ctl?.isAppearanceLightStatusBars = false
        ctl?.isAppearanceLightNavigationBars = false
        ceo.villa.matty.ui.StatusBarScrim.suppressed++
        onDispose {
            ceo.villa.matty.ui.StatusBarScrim.suppressed--
            ctl?.show(WindowInsetsCompat.Type.systemBars())
            lightStatus?.let { ctl.isAppearanceLightStatusBars = it }
            lightNav?.let { ctl.isAppearanceLightNavigationBars = it }
        }
    }
    LaunchedEffect(chrome, staying) {
        activity?.window?.let { w ->
            val ctl = WindowCompat.getInsetsController(w, w.decorView)
            ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (chrome || !staying) ctl.show(WindowInsetsCompat.Type.systemBars()) else ctl.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    val tile = Matty.colors.pill
    val play = rememberVectorPainter(Icons.Outlined.PlayArrow)
    // No touch goes through it to the page beneath.
    Box(Modifier.fillMaxSize().onPlaced { stage[0] = it }.pointerInput(Unit) {}.drawBehind { drawRect(Color.Black, alpha = open.value) }) {
        HorizontalPager(
            pager,
            Modifier.fillMaxSize().graphicsLayer {
                if (apart) alpha = 0f else {
                    alpha = open.value
                    scaleX = 0.92f + 0.08f * open.value
                    scaleY = scaleX
                }
            },
            beyondViewportPageCount = 1,
            userScrollEnabled = staying && !zoomed,
            key = { "$it:" + items[it].url },
        ) { page ->
            val item = items[page]
            // Only the page that has come to rest plays or keeps a zoom.
            val onScreen = pager.settledPage == page
            val spot = from?.of(item.place)
            if (item.video) {
                // A video grown out of its message plays once it is there.
                VideoPage(item, spot, playing = onScreen && staying && !apart, onControlsVisible = { if (onScreen) { chrome = it; controlsUp = it } }, onHold = { h, here ->
                    // Two pages change over in any order: the one that goes takes only its own away.
                    if (here) playerHold = h else if (playerHold === h) { playerHold = null; controlsUp = false }
                })
            } else {
                ZoomablePhoto(
                    item, viewOf(page), spot, onScreen,
                    pagerMoving = { pager.isScrollInProgress },
                    onZoomed = { z -> if (pager.settledPage == page) zoomed = z },
                    onTap = { chrome = !chrome },
                )
            }
        }
        if (flight != null && apart) Canvas(Modifier.fillMaxSize()) {
            with(flight) { draw(open.value, stage[0], tile, play.takeIf { items[pager.currentPage.coerceIn(0, items.lastIndex)].video }) }
        }
        val current = items[pager.currentPage.coerceIn(0, items.lastIndex)]
        // The bars come once the picture is nearly there, and go before it.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((open.value - 0.5f) * 2f).coerceIn(0f, 1f) }) {
            AnimatedVisibility(chrome, modifier = Modifier.align(Alignment.TopStart),
                enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut() + slideOutVertically { -it / 2 }) {
                // No title: the dots say where you are, and a file name says nothing here (the download and TalkBack keep it).
                FloatingTopBar("", onBack = ::leave, overPicture = true) {
                    val hold = playerHold.takeIf { current.video }
                    val fileId = current.fileId
                    // A picture that is no attachment (a GIF from the picker) is saved as it is shown, from where it is loaded.
                    val shownFrom = if (fileId == null && !current.video) repo.client.proxiedImage(current.url, repo.imageProxyEnabled) else null
                    val elsewhere = fileId == null && !repo.client.isSameOrigin(current.url)
                    // Never a pill with no button in it: that is a short upright bar, which looks like a scroll bar.
                    if (hold != null || fileId != null || shownFrom != null || elsewhere) Pill {
                        if (hold != null) PillIconButton(Icons.Outlined.PictureInPictureAlt, "Keep playing in a small player") {
                            // The page at rest is the one that plays, also halfway to the next.
                            if (VideoDock.take(repo.server.id, items, pager.settledPage, hold)) { docked = true; leave() }
                        }
                        if (fileId != null) PillIconButton(Icons.Outlined.Download, "Download") {
                            nav.downloadAttachment(fileId, current.title.ifBlank { "matty-file" }, current.mime)
                        } else if (shownFrom != null) PillIconButton(Icons.Outlined.Download, "Download") { nav.downloadPicture(shownFrom) }
                        if (elsewhere) PillIconButton(Icons.Outlined.OpenInBrowser, "Open in browser") { nav.openUrl(current.url) }
                    }
                }
            }
            if (items.size > 1) {
                // Over a video only for a moment, and then with its controls: they would lie on the picture as it plays.
                var arriving by remember { mutableStateOf(true) }
                LaunchedEffect(pager.currentPage) { arriving = true; delay(DOTS_MS); arriving = false }
                val dots = chrome && (!current.video || (controlsUp || arriving) && roomForDotsOverVideo())
                AnimatedVisibility(dots, modifier = Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                    // There they stand above its controls: the seek bar's line is 76 dp up.
                    val up by animateDpAsState(if (current.video) DotsOverVideo else 18.dp, label = "dots")
                    PageDots(items.size, pager.currentPage, Modifier.navigationBarsPadding().padding(bottom = up))
                }
            }
        }
    }
}

/** Whether the window is high enough for the dots to stand clear of a video's play button in its middle: not in a low split screen. */
@Composable
private fun roomForDotsOverVideo(): Boolean {
    val high = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val bar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // From the middle down: half the button (26 dp), the dots (22 dp), and what is beneath them.
    return high / 2 >= 26.dp + 22.dp + DotsOverVideo + bar
}

/** Where you are in the post's photos and videos, MarkOut-style: the current one stretched into a pill. */
@Composable
private fun PageDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    Row(
        modifier.background(OverPicture, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics { contentDescription = "${current + 1} of $count" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            val width by animateDpAsState(if (i == current) 18.dp else 6.dp, label = "dot")
            val color by animateColorAsState(if (i == current) Color.White else Color.White.copy(alpha = 0.45f), label = "dotColor")
            Box(Modifier.height(6.dp).width(width).background(color, CircleShape))
        }
    }
}

@Composable
private fun VideoPage(item: MediaItem, spot: PictureSpot?, playing: Boolean, onControlsVisible: (Boolean) -> Unit, onHold: (PlayerHold, here: Boolean) -> Unit) {
    val repo = LocalRepo.current
    val hold = if (playing) remember(item.url) { PlayerHold(repo.server.id) } else null
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (hold != null) {
            DisposableEffect(hold) {
                onHold(hold, true)
                onDispose { onHold(hold, false) }
            }
            val headers = ceo.villa.matty.data.net.TransportPolicy.mediaHeaders(item.url, repo.client.origin, repo.client.token)
            VideoPlayer(item.url, headers, Modifier.fillMaxSize(), onControlsVisible = onControlsVisible, hold = hold, poster = item.poster)
        }
        // Not the page on screen: a still, so a video beside the current photo neither plays nor
        // holds a player. It stays over the player too until that has a picture of its own, or the
        // video would go black between the two.
        val before = remember(spot) { spot?.drawn() }
        var still by remember { mutableStateOf(before != null) }
        if (hold?.shows != true) {
            Box(Modifier.fillMaxSize().drawBehind { before?.let { picture(it, it.on(size)) } }) {
                if (item.poster != null) AsyncImage(model = item.poster, contentDescription = item.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(), onSuccess = { still = true })
            }
        }
        if (hold == null) Box(Modifier.size(64.dp).background(PlayDisc, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.PlayArrow, null, tint = Color.White, modifier = Modifier.size(36.dp))
        } else if (still && !hold.shows) {
            // The still hides the player's own sign that it is loading.
            var slow by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { delay(700); slow = true }
            if (slow) LoadingIndicator(Modifier.size(48.dp), color = Color.White)
        }
    }
}

@Composable
private fun ZoomablePhoto(
    item: MediaItem,
    view: PageView,
    spot: PictureSpot?,
    onScreen: Boolean,
    pagerMoving: () -> Boolean,
    onZoomed: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    val repo = LocalRepo.current
    // Swiped away: back to fitting the screen for when it comes round again.
    LaunchedEffect(onScreen) { if (!onScreen) view.lay(Zoom()) }
    val near by remember(view) { derivedStateOf { view.near } }
    LaunchedEffect(near, onScreen) { if (onScreen) onZoomed(near) }
    val scope = rememberCoroutineScope()

    // The message's own picture, until the full one has faded in over it: the screen is never empty meanwhile.
    val before = remember(spot) { spot?.drawn() }
    var covered by remember { mutableStateOf(false) }
    if (view.picture != null && !covered) LaunchedEffect(Unit) { delay(250); covered = true }
    // Not on the page beside the one on screen any more: its picture may go.
    DisposableEffect(view) { onDispose { view.picture = null } }
    AsyncImage(
        model = repo.client.proxiedImage(item.url, repo.imageProxyEnabled), contentDescription = item.title, contentScale = ContentScale.Fit,
        onSuccess = { view.picture = it.painter },
        modifier = Modifier.fillMaxSize()
            .pointerInput(Unit) {
                // Pinch to zoom, and pan once zoomed. A one-finger drag on a photo at its normal
                // size is left alone, so it turns the page.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    // Once a pinch, one until the last finger is up: the pager would take over from the
                    // finger that stays, and slide the photo by all the pinch moved.
                    var pinched = false
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 && !pagerMoving() && event.changes.any { it.positionChanged() }) pinched = true
                        if (pinched || view.near) {
                            val goal = view.goal
                            // A finger on a photo still zooming in moves where it is going; two take it over.
                            if (goal != null && !pinched) view.goal = Zoom(goal.scale, goal.offset + event.calculatePan()).within(size.toSize())
                            else {
                                val s = (view.zoom.scale * event.calculateZoom()).coerceIn(1f, MOST_ZOOM)
                                view.lay(Zoom(s, view.zoom.offset + event.calculatePan()).within(size.toSize()))
                            }
                            event.changes.forEach { if (pinched || it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    // A pinch let go just short of fitting the screen looks unzoomed: settle it there,
                    // or the page would stay locked against swiping at an invisible 1.0-something.
                    if (pinched && view.zoom.scale < 1.1f) view.lay(Zoom())
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    // In on the spot tapped, not the middle; out again also from halfway in.
                    onDoubleTap = { at -> view.go(if (view.near) Zoom() else view.zoom.around(at, TAP_ZOOM, size.toSize()), scope) },
                )
            }
            .graphicsLayer { scaleX = view.zoom.scale; scaleY = scaleX; translationX = view.zoom.offset.x; translationY = view.zoom.offset.y }
            .drawBehind { if (!covered) before?.let { picture(it, it.on(size)) } },
    )
}
