package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.dismiss
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import ceo.villa.matty.ui.components.VideoControls
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.min
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import ceo.villa.matty.ui.NoticesHere
import ceo.villa.matty.ui.components.MattyDialog
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.ThumbUp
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.togetherWith
import ceo.villa.matty.container
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ChannelPickerSheet
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.MarkedImage
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.VideoPlayer
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.theme.VillaNetRed
import ceo.villa.matty.ui.theme.VillaNetRedOnBlack
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

// ---- clips --------------------------------------------------------------------------------

/** [open]: the tab is the chosen one, not only looking in from the side while a swipe goes past it or turns back. */
@Composable
internal fun ClipsTab(plugin: VillaNetPlugin, host: PluginHost, open: Boolean, top: Dp, bottom: Dp, onOpen: (String) -> Unit) {
    // The plugin's one copy of the list, which the viewer and the cards in chats share. Coming to
    // this tab reads it only when the clips have changed since it was last read (the snapshot
    // says when), and while the tab is here it's read again whenever they do.
    val held by plugin.clipList.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    // While the server keeps its 3 most upvoted clips, the tab says so under New and Top.
    val keepTop = snap?.clips?.keepTop == true
    var topVoted by rememberSaveable { mutableStateOf(false) }
    val access by plugin.access.collectAsState()
    val linked = access?.linked == true
    var yoursAlone by rememberSaveable { mutableStateOf(false) }
    val yours = yoursAlone && linked
    val place = rememberLazyListState()
    // Sent here by the clip editor, to every clip or to the reader's own.
    val asked by plugin.clipMaking.clipsAsked.collectAsState()
    LaunchedEffect(asked) {
        asked?.let {
            yoursAlone = it == ClipsAsked.Yours; topVoted = false
            place.requestScrollToItem(0)
            plugin.clipMaking.clipsAsked.value = null
        }
    }
    // The tab comes back as it was left, unless there is a dot on it: what that is about is at the top of New.
    val news = clipsTabNews(plugin) != null
    DisposableEffect(plugin) {
        if (news) { yoursAlone = false; topVoted = false; place.requestScrollToItem(0) }
        plugin.clipsShown(true)
        plugin.clipMaking.clipsOpened()
        onDispose { plugin.clipsShown(false) }
    }
    // What was new as the tab opened stays marked while it is open; what it shows is news no more.
    val seenBefore = remember(plugin) { plugin.clipMaking.seen.value }
    val newest = held.clips?.maxOfOrNull { it.createdAt } ?: 0
    LaunchedEffect(newest, open) { if (open && newest > 0) plugin.clipMaking.sawClips(newest) }
    val drafts = clipDraftsNow(plugin)
    val tails = clipTailsNow(plugin, snap)
    val waiting = drafts.isNotEmpty() || tails.isNotEmpty()
    val all = held.clips
    if (all == null && !waiting) {
        val failed = held.error
        if (failed == null) CenteredLoading(Modifier.padding(top = top))
        else PanelMessage(Icons.Outlined.Movie, "Clips aren't loading", host.repo.failureText("Couldn't load clips", failed), top) {
            PillButton("Try again") { plugin.reloadClips() }
        }
        return
    }
    val none = if (mayClip(access, snap?.clips)) "Watch a stream and tap the scissors to clip its best moments. The clips land here."
    else "The best moments people clip from the streams land here."
    if (all != null && all.isEmpty() && !waiting) { PanelMessage(Icons.Outlined.Movie, "No clips yet", none, top); return }
    val list = if (yours) yourClips(all.orEmpty()) else all.orEmpty()
    val sorted = if (topVoted) topVotedOrder(list) else list
    val now = rememberMinuteClock(plugin)
    // Rows of equal-height tiles, as many columns as the window holds (2 upright, 3 on a phone on
    // its side), whatever the number of clips: the name sits right under the title.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gap = 12.dp
        val minTile = when {
            maxWidth < 600.dp -> 150.dp     // upright phone: 2 columns from 344dp
            maxHeight < 480.dp -> 210.dp    // a phone on its side: 3 columns
            else -> 240.dp                  // tablet or large window
        }
        val cols = ((maxWidth - 32.dp + gap) / (minTile + gap)).toInt().coerceIn(1, 6)
        val rows = remember(sorted, cols) { sorted.chunked(cols) }
        LazyColumn(
            state = place,
            contentPadding = PaddingValues(start = 16.dp, top = top, end = 16.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // What is waiting for the reader comes first: it goes by itself, the clips stay.
            if (drafts.isNotEmpty()) item(key = "drafts") { ClipDraftsSection(plugin, drafts) }
            if (tails.isNotEmpty()) item(key = "tails") { snap?.let { ClipTailsSection(plugin, it) } }
            if (all.isNullOrEmpty()) item(key = "none") {
                val failed = held.error
                when {
                    all != null -> EmptyState(Icons.Outlined.Movie, "No clips yet", none)
                    failed == null -> CenteredLoading()
                    else -> EmptyState(Icons.Outlined.Movie, "Clips aren't loading", host.repo.failureText("Couldn't load clips", failed)) {
                        PillButton("Try again") { plugin.reloadClips() }
                    }
                }
            } else {
                item(key = "sort") {
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        SegmentedPill(listOf("New", "Top"), selected = if (topVoted) 1 else 0, onSelect = { topVoted = it == 1 }, modifier = Modifier.width(176.dp))
                        // The reader's own clips, and the ones of their stream: only for somebody with a stream.
                        if (linked) ChipPill("Yours", selected = yours, role = Role.Checkbox) { yoursAlone = !yours }
                    }
                }
                if (keepTop) item(key = "keepTop") {
                    Text("The 3 most upvoted clips are kept.", color = Matty.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
                if (list.isEmpty()) item(key = "noneYours") {
                    EmptyState(Icons.Outlined.Movie, "None of these are yours", "The clips you make, and the ones others make of your stream, show up here.")
                }
            }
            items(rows, key = { r -> r.first().id }) { row ->
                Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { clip -> ClipTile(plugin, clip, now, clipIsNew(clip, seenBefore), Modifier.weight(1f).fillMaxHeight()) { onOpen(clip.id) } }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ClipTile(plugin: VillaNetPlugin, clip: VnClip, now: Long, isNew: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Matty.colors
    // Picture and words on the canvas, like the stream tiles; the words inset a little.
    Column(
        modifier.clip(PanelTileShape).clickable(onClickLabel = "Play", onClick = onClick)
            // Heard as one sentence, badges and all.
            .semantics(mergeDescendants = true) { contentDescription = clipTileWords(clip, now, isNew) },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(PanelTileShape).background(Color.Black)) {
            AsyncImage(model = plugin.api?.clipPicture(clip.id, clip.thumb), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            GlassBadge(duration(clip.durationMs), small = true, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
            TopBadge(clip.top, small = true, modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
            // Never beside the badge above: a clip the server keeps doesn't go by age.
            lastDaysWords(clip.expiresAt, now)?.let { GlassBadge(it, small = true, modifier = Modifier.align(Alignment.TopStart).padding(6.dp)) }
            if (isNew) NewBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        Text(clip.title.ifBlank { "Untitled clip" }, color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp)) {
            Text(clip.streamer.name.ifBlank { clip.streamer.displayName }, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, modifier = Modifier.weight(1f))
            Icon(if (clip.voted) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, null, tint = if (clip.voted) votedTint(c.isDark) else c.textTertiary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(3.dp))
            Text(clip.upvotes.toString(), color = c.textSecondary, style = MaterialTheme.typography.labelSmall)
        }
        Text(clipTileLine(clip, now), color = c.textTertiary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 1.dp, bottom = 4.dp))
    }
}

/** On a clip made since the reader last looked at the clips. */
@Composable
private fun NewBadge(modifier: Modifier = Modifier) {
    Text("New", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        modifier = modifier.background(VillaNetRed, CircleShape).padding(horizontal = 7.dp, vertical = 2.dp))
}

private fun duration(ms: Long): String = clipTime(ms)

/** The thumb of a clip the reader gave one: the red that reads on the ground it is on. */
private fun votedTint(dark: Boolean): Color = if (dark) VillaNetRedOnBlack else VillaNetRed

/** The ground of a card that has only [ClipClosed]'s white words to show, in the light theme too. */
private val ClosedGround = Color(0xFF1C1C20)

/**
 * Where the video would be, when there is none to play: why, and what can be done about it. Small
 * enough for the 16:9 box on an upright phone, button and all.
 */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.ClipClosed(icon: ImageVector, title: String, body: String?, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.align(Alignment.Center).padding(horizontal = 20.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(8.dp))
        Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        if (body != null) {
            Spacer(Modifier.height(2.dp))
            Text(body, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
        if (action != null) {
            Spacer(Modifier.height(10.dp))
            PillButton(action, height = 36.dp, modifier = Modifier.minimumInteractiveComponentSize(), onClick = onAction)
        }
    }
}

/**
 * A clip, popped out over whatever it was opened from (the Clips tab, or the chat it was shared
 * in): the video, its name, whose it is, and the thumbs up as the one big button in the middle, so
 * it's one tap while it plays. All else there is to know or do is behind the dots beside it (see
 * [ClipMoreSheet]). The video has one play-and-pause button and nothing else; a tap anywhere but
 * on the card closes it, as Back does.
 */
@Composable
internal fun ClipViewer(plugin: VillaNetPlugin, host: PluginHost, clipId: String, onUnlock: () -> Unit, onClose: () -> Unit) {
    val api = plugin.api ?: return
    val c = Matty.colors
    // One in the list shows at once, as the list has it: its video needn't wait until it has been asked about.
    var clip by remember { mutableStateOf(plugin.clipList.value.clips?.firstOrNull { it.id == clipId }) }
    // Why there is no clip to play, when there isn't: gone, locked, or not answered. Three
    // different things to be told, and only the first is about the clip.
    var closed by remember { mutableStateOf<ClipOpen?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    // Its video wouldn't play: the clip is asked about once more, to tell why (see
    // clipOpenAfterPlay). Counted, and each failure is used by the one asking it starts, so an
    // asking started by anything else (Try again, the reader's access changing) never takes an
    // old failure for its own.
    var playErrors by remember { mutableIntStateOf(0) }
    val playErrorsSeen = remember { intArrayOf(0) }
    // Its video failed: the video area waits for why, while the rest of the card stays.
    var videoFailed by remember { mutableStateOf(false) }
    var voting by remember { mutableStateOf(false) }
    // How many votes were cast here.
    val votes = remember { intArrayOf(0) }
    val access by plugin.access.collectAsState()
    val mayWatch = access?.canWatch == true
    // Asked for by its id: one clip, not everybody's. Again on Try again, and when the reader's
    // access changes, so that a clip that was locked opens by itself once they unlock.
    LaunchedEffect(clipId, tries, mayWatch, playErrors) {
        val afterFailure = playErrors != playErrorsSeen[0]
        playErrorsSeen[0] = playErrors
        // Anything but a failed video (Try again, the reader's access changing) tries the video again.
        if (!afterFailure) videoFailed = false
        closed = null
        // A vote cast while it is asked about, or still on its way then, isn't taken back by the answer.
        val votesBefore = if (voting) -1 else votes[0]
        val shown = clipShownAfter(plugin.openClip(clipId), afterFailure, clip)
        clip = if (votes[0] == votesBefore) shown.clip else withVoteInHand(shown.clip, clip)
        closed = shown.closed
    }
    fun vote(cl: VnClip) {
        if (voting) return
        val before = cl
        val up = !cl.voted
        // Counted straight away; the server's answer then settles the real total.
        clip = cl.copy(voted = up, upvotes = (cl.upvotes + if (up) 1 else -1).coerceAtLeast(0))
        voting = true
        votes[0]++
        host.repo.launchAction("Couldn't vote") {
            try {
                val v = plugin.vote(cl.id, up)
                clip = clip?.copy(voted = v.voted, upvotes = v.upvotes)
            } catch (e: Exception) {
                // Only the thumb: the clip may have been asked about meanwhile, and have gone.
                clip = clip?.copy(voted = before.voted, upvotes = before.upvotes)
                throw e
            } finally {
                voting = false
            }
        }
    }
    // The clip whose report waits to be confirmed; null for none.
    var confirmReport by remember { mutableStateOf<VnClip?>(null) }
    var reporting by remember { mutableStateOf(false) }
    fun report(cl: VnClip) {
        if (reporting) return
        reporting = true
        // On the session's scope, so closing the viewer can't cut the report short.
        host.repo.launchAction("Couldn't report the clip") {
            try {
                plugin.reportClip(cl.id)
                clip = clip?.let { if (it.id == cl.id) it.copy(reported = true) else it }
                host.repo.emitNotice(CLIP_REPORTED_WORDS)
            } finally {
                reporting = false
            }
        }
    }
    val self by host.repo.me.collectAsState()
    val admin = self?.isSystemAdmin == true
    // The clip whose deletion waits to be confirmed; null for none.
    var confirmDelete by remember { mutableStateOf<VnClip?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val closeViewer by rememberUpdatedState(onClose)
    // Closed meanwhile, there may be another clip open, which isn't this one's to close.
    val open = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { open[0] = false } }
    fun delete(cl: VnClip) {
        if (deleting) return
        deleting = true
        // On the session's scope, so closing the viewer can't cut it short.
        host.repo.launchAction("Couldn't delete the clip") {
            try {
                plugin.deleteClip(cl)
                host.repo.emitNotice("Clip deleted")
                if (open[0]) closeViewer()
            } finally {
                deleting = false
            }
        }
    }
    var sharing by remember { mutableStateOf<VnClip?>(null) }
    // Movable, so turning the phone (side by side <-> stacked) carries the same player across
    // instead of starting the clip over.
    val video = remember(api) {
        androidx.compose.runtime.movableContentOf { m: Modifier ->
            // With nothing known of the clip this box is the whole card, which black on black wouldn't show.
            Box(m.aspectRatio(16f / 9f).background(if (clip == null && closed != null) ClosedGround else Color.Black)) {
                val cl = clip
                when (val why = closed) {
                    // Drawn through a TextureView (clippable), so the card's rounded corners round the video too.
                    null -> if (cl != null && !videoFailed) api.clipVideoUrl(cl.id).let { url ->
                        VideoPlayer(url, api.mediaHeaders(url), Modifier.fillMaxSize(), startMs = cl.leadMs, controls = VideoControls.PlayPause, keepsPlayed = clipKept(cl), clippable = true, poster = api.clipPicture(cl.id, cl.thumb), onError = {
                            // The player that failed leaves at once: the wait for why is a
                            // spinner, not a black box. The clip itself stays.
                            videoFailed = true
                            playErrors++
                        })
                    } else CenteredLoading(Modifier.align(Alignment.Center))
                    is ClipOpen.Found -> {}
                    // The server's own sentence when it sent one; the app's words only for none.
                    is ClipOpen.Gone -> ClipClosed(Icons.Outlined.Movie, why.words ?: "This clip is gone", if (why.words == null) "It expired or was deleted." else null)
                    is ClipOpen.Locked -> ClipClosed(Icons.Outlined.Lock, why.words ?: clipLockedWords(nameOf(access)), null, "Unlock", onUnlock)
                    is ClipOpen.Failed -> ClipClosed(Icons.Outlined.Movie, "This clip didn't load", why.words, "Try again") { tries++ }
                }
            }
        }
    }
    val title = clip?.title?.ifBlank { "Untitled clip" } ?: "Clip"
    val downloads by plugin.clipDownloads.collectAsState()
    // The rest about this clip is open; not of the next one, nor of one that has gone meanwhile.
    var more by remember(clip?.id) { mutableStateOf(false) }
    val words: @Composable () -> Unit = {
        val cl = clip
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (cl != null) {
                // The one place that has a long name in full; it scrolls where there is no room.
                Text(title, color = c.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(2.dp))
                ClippedBy(plugin, cl)
            } else {
                // The room of a name and a line, so that the card doesn't jump as they come.
                Text("", style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics {})
                Spacer(Modifier.height(2.dp))
                Text("", style = MaterialTheme.typography.bodySmall, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
    val buttons: @Composable () -> Unit = {
        val cl = clip
        // Until it is known, as high as the thumbs up.
        if (cl == null) Spacer(Modifier.height(64.dp)) else ThumbsUpAndMore(
            thumbsUp = { ThumbsUpButton(cl.voted, cl.upvotes, enabled = cl.canVote && mayDo(access, CAN_VOTE), busy = voting) { vote(cl) } },
            more = { ClipMoreButton(downloads[cl.id]) { more = true } },
        )
    }
    // What stands beside or under the video. A name too long for its room, in large text, scrolls; the buttons stay.
    val rest: @Composable (Modifier) -> Unit = { m ->
        // Nothing is known of a clip that is gone, locked or never came: the card is the video's box, which says so.
        if (clip != null || closed == null) Column(
            m.padding(horizontal = 12.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        ) {
            Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) { words() }
            buttons()
        }
    }
    val close by rememberUpdatedState(onClose)
    // The card takes its own taps; TalkBack names it and offers Close among its actions.
    val card = Modifier.clip(Matty.DialogShape).background(c.pill)
        .pointerInput(Unit) { detectTapGestures { } }
        .semantics { paneTitle = title; dismiss(label = "Close") { close(); true } }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        // Sized to the window, so the thumbs up is always on screen: beside the video when the
        // window is wide (a phone on its side), under it otherwise, the video shrinking to fit.
        // The whole window, so there is always somewhere to tap: a tap anywhere but on the card
        // closes it, even in the margin round the card.
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }.padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            val panel = 240.dp
            if (maxWidth > maxHeight && maxWidth >= 600.dp) {
                val videoWidth = minOf(maxWidth - panel, maxHeight * (16f / 9f))
                Row(card) {
                    video(Modifier.width(videoWidth))
                    rest(Modifier.width(panel).height(videoWidth * (9f / 16f)))
                }
            } else {
                // Room under the video for a name of two lines, whose it is and the buttons (about 190dp).
                val width = minOf(maxWidth, 720.dp, (maxHeight - 190.dp).coerceAtLeast(120.dp) * (16f / 9f))
                Column(Modifier.width(width).then(card)) {
                    video(Modifier.fillMaxWidth())
                    rest(Modifier.weight(1f, fill = false))
                }
            }
            // A vote that didn't count, a report that was sent: told here, over the card, not behind this
            // window. While the sheet of the rest is over it, there.
            if (!more) NoticesHere(Modifier.align(Alignment.BottomCenter))
        }
    }
    // Composed after the viewer, so its window opens over it.
    clip?.takeIf { more }?.let { cl ->
        ClipMoreSheet(
            cl, rememberMinuteClock(plugin), downloads[cl.id], reporting, deleting,
            onDismiss = { more = false },
            onShare = if (cl.canShare) ({ sharing = cl }) else null,
            onDownload = if (clipDownloadShown(cl, access)) ({ if (downloads[cl.id] == null) plugin.downloadClip(cl) else plugin.cancelDownload(cl.id) }) else null,
            onReport = if (clipReportShown(cl, access)) ({ if (!reporting) confirmReport = cl }) else null,
            onDelete = if (clipDeleteShown(cl, access, admin)) ({ if (!deleting) confirmDelete = cl }) else null,
        )
    }
    confirmReport?.let { cl ->
        MattyDialog("Report this clip?", onDismiss = { confirmReport = null }, icon = Icons.Outlined.Flag, actions = {
            TextButton(onClick = { confirmReport = null }) { Text("Cancel") }
            TextButton(onClick = { confirmReport = null; report(cl) }) { Text("Report", color = c.destructive) }
        }) {
            Text("The server's admins will be asked to look at this clip. You can't take a report back.",
                style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
    }
    confirmDelete?.let { cl ->
        MattyDialog("Delete this clip?", onDismiss = { confirmDelete = null }, icon = Icons.Outlined.DeleteOutline, actions = {
            TextButton(onClick = { confirmDelete = null }) { Text("Cancel") }
            TextButton(onClick = { confirmDelete = null; delete(cl) }) { Text("Delete", color = c.destructive) }
        }) {
            Text(clipDeleteWords(cl, admin), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
    }
    sharing?.let { cl ->
        ChannelPickerSheet(host.repo, "Share the clip to", onDismiss = { sharing = null }) { channelId, name ->
            sharing = null
            shareClipTo(api, host.repo, cl.id, channelId, name)
        }
    }
}

/** What a screen reader hears of the thumbs up, before its action: "Thumbs up, 12". */
internal fun thumbsUpDescription(count: Int) = "Thumbs up, $count"

/** The clip viewer's big button, a pill of its icon and count: VillaNET red once you've given it a thumbs up. */
@Composable
private fun ThumbsUpButton(voted: Boolean, count: Int, enabled: Boolean, busy: Boolean, onClick: () -> Unit) {
    val c = Matty.colors
    val settings by LocalContext.current.container.settings.state.collectAsState()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val bg by androidx.compose.animation.animateColorAsState(if (voted) VillaNetRed else c.selected, label = "thumbBg")
    val fg = if (voted) Color.White else c.title
    val pop = remember { androidx.compose.animation.core.Animatable(1f) }
    val scope = rememberCoroutineScope()
    Row(
        Modifier.widthIn(min = 64.dp).height(64.dp).clip(RoundedCornerShape(32.dp)).background(bg)
            .clickable(enabled = enabled, onClickLabel = if (voted) "Take back your thumbs up" else "Give it a thumbs up") {
                // The last tap is still on its way to the server: this one would be dropped.
                if (busy) return@clickable
                if (settings.haptics) haptics.performHapticFeedback(
                    if (voted) androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOff else androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOn)
                if (!voted) scope.launch {
                    pop.snapTo(0.7f)
                    pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.35f, stiffness = 500f))
                }
                onClick()
            }
            // Heard as one: what it is and how many, then the action.
            .semantics(mergeDescendants = true) { contentDescription = thumbsUpDescription(count) }
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(if (voted) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, null, tint = fg,
            modifier = Modifier.size(30.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value })
        Spacer(Modifier.width(10.dp))
        androidx.compose.animation.AnimatedContent(count, modifier = Modifier.clearAndSetSemantics {}, label = "thumbCount", transitionSpec = {
            val dir = if (targetState > initialState) 1 else -1
            (androidx.compose.animation.slideInVertically { -it * dir } + fadeIn()) togetherWith (androidx.compose.animation.slideOutVertically { it * dir } + fadeOut())
        }) { n ->
            Text(n.toString(), color = fg.copy(alpha = 0.85f), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** The thumbs up in the middle of its line and the [more] button at the end of it, which a wide thumbs up (large text, a long count) makes room for. */
@Composable
private fun ThumbsUpAndMore(thumbsUp: @Composable () -> Unit, more: @Composable () -> Unit) =
    Layout(content = { Box { thumbsUp() }; Box { more() } }, modifier = Modifier.fillMaxWidth()) { (thumbsUpBox, moreBox), limits ->
        val loose = limits.copy(minWidth = 0, minHeight = 0)
        val dots = moreBox.measure(loose)
        val beside = (limits.maxWidth - dots.width).coerceAtLeast(0)
        val thumb = thumbsUpBox.measure(loose.copy(maxWidth = beside))
        val height = maxOf(thumb.height, dots.height)
        layout(limits.maxWidth, height) {
            thumb.placeRelative(minOf((limits.maxWidth - thumb.width) / 2, beside - thumb.width), (height - thumb.height) / 2)
            dots.placeRelative(limits.maxWidth - dots.width, (height - dots.height) / 2)
        }
    }

/** Three quiet dots: everything about the clip but its thumbs up. While the clip comes down, a ring round them says how far it has got ([percent]). */
@Composable
private fun ClipMoreButton(percent: Int?, onClick: () -> Unit) {
    val c = Matty.colors
    Box(contentAlignment = Alignment.Center) {
        // Before the first of the file, or where its length isn't known, it only turns.
        val ring = Modifier.size(44.dp).clearAndSetSemantics {}
        if (percent == 0) CircularProgressIndicator(ring, color = c.icon, strokeWidth = 3.dp, trackColor = c.selected)
        else if (percent != null) CircularProgressIndicator({ percent / 100f }, ring, color = c.icon, strokeWidth = 3.dp, trackColor = c.selected)
        PillIconButton(
            Icons.Outlined.MoreHoriz, "More about this clip",
            if (percent == null) Modifier else Modifier.semantics { stateDescription = "Downloading, $percent%" },
            onClick = onClick,
        )
    }
}

/**
 * Behind the dots in the clip viewer: what there is to know about [clip], and what else can be done
 * with it. What is null isn't offered. A row closes the sheet; what it opens comes over the viewer.
 * A report or a deletion that is on its way says so in its row, which is off meanwhile.
 */
@Composable
private fun ClipMoreSheet(
    clip: VnClip, now: Long, percent: Int?, reporting: Boolean, deleting: Boolean, onDismiss: () -> Unit,
    onShare: (() -> Unit)?, onDownload: (() -> Unit)?, onReport: (() -> Unit)?, onDelete: (() -> Unit)?,
) = RowsSheet(clip.title.ifBlank { "Untitled clip" }, clipDetails(clip, now), onDismiss, notices = true) {
    if (onShare != null) ActionRow(Icons.Outlined.Share, "Share to a channel") { onDismiss(); onShare() }
    if (onDownload != null) ActionRow(if (percent == null) Icons.Outlined.Download else Icons.Outlined.Close, downloadTapWords(percent), downloadHint(percent, clip.bytes)) { onDismiss(); onDownload() }
    // Once reported it stays, filled and off: there is no taking a report back.
    if (onReport != null) {
        if (clip.reported) ActionRow(Icons.Filled.Flag, "Reported", "The admins will take a look", enabled = false) {}
        else ActionRow(Icons.Outlined.Flag, "Report this clip", if (reporting) "Sending your report…" else null, enabled = !reporting) { onDismiss(); onReport() }
    }
    if (onDelete != null) ActionRow(Icons.Outlined.DeleteOutline, "Delete this clip", if (deleting) "Deleting…" else null, tint = Matty.colors.destructive, enabled = !deleting) { onDismiss(); onDelete() }
}

@Composable
fun ClipPostCard(plugin: VillaNetPlugin, post: Post, host: PluginHost) {
    val c = Matty.colors
    val id = post.prop("villanet_clip_id").orEmpty()
    val me by plugin.access.collectAsState()
    val cards by plugin.cards.collectAsState()
    val mayWatch = me?.canWatch == true
    // While it's on screen its clip is asked about, with the other cards' in one request, and
    // again when the clips change (a vote, a new title). Only for a reader who may watch.
    // A card whose id can't be a clip's (made while VillaNET wasn't there to check it) is drawn
    // from the post alone, and asks and opens nothing.
    val real = isClipId(id)
    DisposableEffect(plugin, id, mayWatch) {
        val asks = real && mayWatch
        if (asks) plugin.cardShown(id, true)
        onDispose { if (asks) plugin.cardShown(id, false) }
    }
    val card = cards[id]
    val snap by plugin.snapshot.collectAsState()
    val unchecked by plugin.cardsUnchecked.collectAsState()
    // The card in hand says when its clip goes: it turns at that moment, without asking again.
    val expired by androidx.compose.runtime.produceState(cardExpired(card, System.currentTimeMillis()), card?.expiresAt) {
        value = cardExpired(card, System.currentTimeMillis())
        val at = card?.expiresAt ?: 0
        if (at > 0 && !value) {
            kotlinx.coroutines.delay((at - System.currentTimeMillis()).coerceAtLeast(0))
            value = true
        }
    }
    // Gone, and how: the server's mark on the post, or, for a reader who is given cards, its answer
    // that the clip has gone or the card's own word that it has expired. See cardGone.
    val how = cardGone(
        post.prop("villanet_clip_gone"), card, cards.containsKey(id), mayWatch,
        post.prop("villanet_clip_created_at")?.toDoubleOrNull()?.toLong() ?: 0, snap?.clips, System.currentTimeMillis(),
    ) ?: CardGone.Expired.takeIf { mayWatch && expired }
    val gone = how != null
    // Of a clip somebody deleted nothing more is said: not its name, nor whose it was.
    val named = how == null || how == CardGone.Expired
    val title = card?.title ?: post.prop("villanet_clip_title").orEmpty()
    val durMs = card?.durationMs ?: post.prop("villanet_clip_duration_ms")?.toLongOrNull() ?: 0
    val streamer = card?.streamer?.name ?: post.prop("villanet_clip_streamer").orEmpty()
    val by = cardByLine(
        if (card != null) card.tag?.title.orEmpty() else post.prop("villanet_clip_tag").orEmpty(),
        card?.clipper?.name ?: post.prop("villanet_clip_clipper").orEmpty(),
    )
    Column(
        Modifier.widthIn(max = 340.dp).fillMaxWidth().clip(Matty.CardShape).background(c.card)
            // Pops the clip out right here over the chat, rather than leaving for the Clips tab.
            .clickable(enabled = !gone && real) { if (me?.canWatch == true) plugin.poppedClip.value = id else host.openPanel(VILLANET_ID, mapOf("clip" to id)) }
            .padding(bottom = 10.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            if (card != null && me?.canWatch == true) {
                MarkedImage(plugin.api?.clipPicture(id, card.thumb))
            } else Box(Modifier.fillMaxSize().background(VillaNetRed.copy(alpha = 0.2f)))
            if (!gone) Box(Modifier.align(Alignment.Center).size(52.dp).background(Color(0x99000000), CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (me?.canWatch == true) Icons.Outlined.PlayArrow else Icons.Outlined.Lock, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            // How long it is, as the Clips tab's tiles say it.
            if (durMs > 0) GlassBadge(duration(durMs), small = true, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp))
            if (card != null && !gone) TopBadge(card.top, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
        }
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (named) {
                    Text(title.ifBlank { "Untitled clip" }, color = if (gone) c.textTertiary else c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (streamer.isNotBlank()) Text(streamer, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (by != null) Text(by, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (how != null) Text(how.words, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                else if (mayWatch && card == null && id in unchecked) Text(CARD_UNCHECKED, color = c.textTertiary, style = MaterialTheme.typography.bodySmall)
            }
            if (card != null && !gone) {
                Row(
                    Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(16.dp)).background(if (card.voted) VillaNetRed.copy(alpha = 0.2f) else c.pill)
                        .clickable(enabled = card.canVote && mayDo(me, CAN_VOTE), onClickLabel = if (card.voted) "Take back your thumbs up" else "Give it a thumbs up") {
                            host.repo.launchAction("Couldn't vote") { plugin.vote(id, !card.voted) }
                        }
                        .semantics(mergeDescendants = true) { contentDescription = thumbsUpDescription(card.upvotes) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (card.voted) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, null, tint = if (card.voted) votedTint(c.isDark) else c.textSecondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(card.upvotes.toString(), color = c.textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.clearAndSetSemantics {})
                }
            }
        }
    }
}
