package ceo.villa.matty.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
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
import kotlinx.coroutines.delay

/** How long a picture takes to the full screen, and back into its message. */
private const val OPEN_MS = 320
private const val CLOSE_MS = 260

/** Off quickly, and slowly into place. */
private val Settling = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** One page's picture as it lies there now: what is drawn once the full one is in, how far it is zoomed, and moved. */
private class PageView {
    var picture by mutableStateOf<Painter?>(null)
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
}

/**
 * Full-screen photos and videos. A post's media opens together at the one tapped, and a swipe
 * left or right moves through the rest. Photos pinch or double-tap to zoom (a zoomed photo pans
 * instead of swiping on); a single tap hides everything but the picture.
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
            zoomedIn(rect, whole, view.scale, view.offset).translate(pager.getOffsetDistanceInPages(page) * whole.width, 0f)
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
                VideoPage(item, spot, playing = onScreen && staying && !apart, onControlsVisible = { if (onScreen) chrome = it }, onHold = { h, here ->
                    // Two pages change over in any order: the one that goes takes only its own away.
                    if (here) playerHold = h else if (playerHold === h) playerHold = null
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
        val onServer = repo.client.isSameOrigin(current.url)
        // The bars come once the picture is nearly there, and go before it.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((open.value - 0.5f) * 2f).coerceIn(0f, 1f) }) {
            AnimatedVisibility(chrome, modifier = Modifier.align(Alignment.TopStart),
                enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut() + slideOutVertically { -it / 2 }) {
                // No file name: it says nothing here (the download and TalkBack keep it).
                FloatingTopBar(
                    viewerTitle(pager.currentPage, items.size),
                    onBack = ::leave,
                    overPicture = true,
                ) {
                    Pill {
                        val hold = playerHold
                        if (current.video && hold != null) PillIconButton(Icons.Outlined.PictureInPictureAlt, "Keep playing in a small player") {
                            // The page at rest is the one that plays, also halfway to the next.
                            if (VideoDock.take(repo.server.id, items, pager.settledPage, hold)) { docked = true; leave() }
                        }
                        // Only real Mattermost attachments can be saved with your session; anything else opens in the browser.
                        val fileId = current.fileId
                        if (fileId != null) PillIconButton(Icons.Outlined.Download, "Download") {
                            nav.downloadAttachment(fileId, current.title.ifBlank { "matty-file" }, current.mime)
                        } else if (!onServer) PillIconButton(Icons.Outlined.OpenInBrowser, "Open in browser") { nav.openUrl(current.url) }
                    }
                }
            }
            if (items.size > 1) {
                // Not over a video, whose own controls (and seek bar) live down there.
                AnimatedVisibility(chrome && !current.video, modifier = Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                    PageDots(items.size, pager.currentPage)
                }
            }
        }
    }
}

/** The viewer's title: where you are among several ("2 of 5"), nothing for one. */
internal fun viewerTitle(page: Int, count: Int): String = if (count > 1) "${page.coerceIn(0, count - 1) + 1} of $count" else ""

/** Where you are in the post's photos, MarkOut-style: the current one stretched into a pill. */
@Composable
private fun PageDots(count: Int, current: Int) {
    Row(
        Modifier.navigationBarsPadding().padding(bottom = 18.dp).background(OverPicture, RoundedCornerShape(12.dp))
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
            VideoPlayer(item.url, headers, Modifier.fillMaxSize(), onControlsVisible = onControlsVisible, hold = hold)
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
    LaunchedEffect(onScreen) { if (!onScreen) { view.scale = 1f; view.offset = Offset.Zero } }
    val isZoomed = view.scale > 1f
    LaunchedEffect(isZoomed, onScreen) { if (onScreen) onZoomed(isZoomed) }

    fun clamp(o: Offset, s: Float, size: IntSize): Offset {
        val maxX = (s - 1f) * size.width / 2f
        val maxY = (s - 1f) * size.height / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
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
                        if (pinched || view.scale > 1f) {
                            val s = (view.scale * event.calculateZoom()).coerceIn(1f, 6f)
                            view.offset = if (s == 1f) Offset.Zero else clamp(view.offset + event.calculatePan(), s, size)
                            view.scale = s
                            event.changes.forEach { if (pinched || it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    // A pinch let go just short of fitting the screen looks unzoomed: settle it there,
                    // or the page would stay locked against swiping at an invisible 1.0-something.
                    if (view.scale < 1.1f) { view.scale = 1f; view.offset = Offset.Zero }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { at ->
                        if (view.scale > 1f) { view.scale = 1f; view.offset = Offset.Zero }
                        else {
                            // Zoom in on the spot tapped, not the middle.
                            val s = 2.5f
                            val center = Offset(size.width / 2f, size.height / 2f)
                            view.offset = clamp((center - at) * (s - 1f), s, size)
                            view.scale = s
                        }
                    },
                )
            }
            .graphicsLayer { scaleX = view.scale; scaleY = view.scale; translationX = view.offset.x; translationY = view.offset.y }
            .drawBehind { if (!covered) before?.let { picture(it, it.on(size)) } },
    )
}
