package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.Image
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.min
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.HeadsetOff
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import ceo.villa.matty.container
import ceo.villa.matty.data.net.LocalNetwork
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.Pill
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.theme.VillaNetRed
import ceo.villa.matty.ui.twitchWords
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

// ---- live ---------------------------------------------------------------------------------

/**
 * Browsing: a feed of streams (a grid on a wide window). Watching: the stream pinned at the top
 * with its chat under it, or (folded away, or where it has none) what else is on; on a wide window,
 * the stream on the left and the rest beside it. The picture itself never scrolls, moves or
 * animates, but with the whole tab as a swipe turns it, and gives way where the keyboard leaves no room.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveTab(
    plugin: VillaNetPlugin, host: PluginHost, snap: VnSnapshot?, snapError: String?,
    shown: VnStream?, ended: Boolean, side: Boolean, top: Dp, navBottom: Dp, videoElsewhere: Boolean,
    /** Off while another tab is the one that is open. */
    open: Boolean,
    onFullscreen: () -> Unit, onCloseEnded: () -> Unit,
) {
    var refreshing by remember { mutableStateOf(false) }
    val onRefresh: () -> Unit = {
        refreshing = true
        host.repo.launchSafe { try { plugin.resyncAndWait() } finally { refreshing = false } }
    }
    if (snap == null) { SnapshotPending(plugin, snapError, Icons.Outlined.LiveTv, top); return }
    when {
        shown == null -> StreamFeed(
            plugin, host, snap, compact = false, exclude = null,
            padding = PaddingValues(start = 16.dp, top = top, end = 16.dp, bottom = navBottom + 24.dp), gutter = 16.dp,
            refreshing = refreshing, onRefresh = onRefresh,
        )
        else -> {
            val chat = rememberChatPlace(plugin, host, shown, ended)
            // Only in the chat: a dialog has a window of its own, and one that is opened above the chat
            // (the title of the stream) would go with what is hidden here once its keyboard comes.
            val typing = chat?.open == true && WindowInsets.isImeVisible && LocalWindowInfo.current.isWindowFocused
            // The chat, or what else is on. While somebody types there is room for the words only.
            val under: @Composable ColumnScope.(gutter: Dp, feed: PaddingValues, width: Modifier) -> Unit = { gutter, feed, width ->
                if (chat != null && !typing) StreamChatHead(plugin, chat, width.padding(horizontal = gutter))
                if (chat?.open == true) StreamChat(plugin, host, shown, active = open && !videoElsewhere, modifier = width.weight(1f))
                else StreamFeed(
                    plugin, host, snap, compact = true, exclude = shown.handle,
                    padding = feed, gutter = gutter, refreshing = refreshing, onRefresh = onRefresh, modifier = width.weight(1f),
                )
            }
            val keyboard = if (chat?.open == true) Modifier.imePadding() else Modifier
            if (!side) BoxWithConstraints(Modifier.fillMaxSize().padding(top = top)) {
                // Where the keyboard will stand, not where it is on its way there: the picture changes its size once.
                val typed = if (typing) with(LocalDensity.current) { WindowInsets.imeAnimationTarget.getBottom(this).toDp() } else 0.dp
                // Whole, but never so tall that it pushes the controls (64dp) and the start of the list
                // off a short window; over the keyboard, nor the box with a name or a message above it.
                val colW = min(maxWidth, 720.dp) - 32.dp
                val playerW = pictureWidth(colW, maxHeight - typed, chat = chat?.open == true, typing = typing, bar = navBottom)
                val room = factsRoom(maxHeight, maxHeight - playerW * (9f / 16f) - 64.dp, chat = chat?.open == true, bar = navBottom)
                Column(Modifier.fillMaxSize().then(keyboard), horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.widthIn(max = 720.dp).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        InlinePlayer(plugin, host, snap, shown, ended, videoElsewhere, onFullscreen, Modifier.size(playerW, playerW * (9f / 16f)))
                        // With the scissors among the buttons, a phone has no room for the face beside the name.
                        NowPlaying(plugin, host, shown, ended, avatar = colW >= 388.dp || !clipOffered(plugin, shown), facts = !typing && room > 0.dp, room = room, gutter = 16.dp, onFullscreen = onFullscreen, onCloseEnded = onCloseEnded)
                    }
                    under(16.dp, PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = navBottom + 24.dp), Modifier.widthIn(max = 720.dp))
                }
            } else BoxWithConstraints(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = top + 4.dp)) {
                // As big as fits beside a usable column, always whole, never scrolled away.
                val playerW = min(maxWidth * 0.6f, (maxHeight - navBottom - 8.dp) * (16f / 9f))
                val railW = maxWidth - playerW - 16.dp
                val room = if (chat?.open == true) factsRoom(maxHeight, maxHeight - 64.dp, chat = true, bar = navBottom) else (maxHeight * 0.5f).coerceAtLeast(96.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    InlinePlayer(plugin, host, snap, shown, ended, videoElsewhere, onFullscreen, Modifier.size(playerW, playerW * (9f / 16f)))
                    Column(Modifier.width(railW).fillMaxHeight().then(keyboard)) {
                        NowPlaying(plugin, host, shown, ended, avatar = railW >= if (clipOffered(plugin, shown)) 388.dp else 340.dp, facts = !typing && room > 0.dp, room = room, gutter = 0.dp, onFullscreen = onFullscreen, onCloseEnded = onCloseEnded)
                        under(0.dp, PaddingValues(top = 4.dp, bottom = navBottom + 16.dp), Modifier)
                    }
                }
            }
        }
    }
}

/** What is left for the chat, its line and its box, where there is that much, whatever there is to say of the stream above it. */
private val CHAT_LEAST = 300.dp
/** The line over an open chat and its message box, which it can't be without. */
private val CHAT_FRAME = 48.dp + 84.dp

/**
 * How wide the picture is over the rest of the Live tab, in a [column] of a window [height] high (what the
 * keyboard leaves of it): whole, and smaller where the controls (64dp) and what is under them would have no
 * room, such as in half a split screen. An open chat keeps its frame, a message or two and the navigation [bar].
 */
internal fun pictureWidth(column: Dp, height: Dp, chat: Boolean, typing: Boolean, bar: Dp): Dp {
    val under = if (typing) 168.dp else if (chat) CHAT_FRAME + 64.dp + bar else 120.dp
    return min(column, ((height - 64.dp - under) * (16f / 9f)).coerceAtLeast(160.dp))
}

/** How much of the [rest] under the controls is for what there is to say of the stream: nothing where an open chat would have no room for a message then. */
internal fun factsRoom(height: Dp, rest: Dp, chat: Boolean, bar: Dp): Dp = when {
    !chat -> (rest - 120.dp).coerceAtLeast(96.dp)
    rest < 56.dp + CHAT_FRAME + 48.dp + bar -> 0.dp
    else -> (rest - CHAT_LEAST).coerceIn(56.dp, maxOf(height * 0.5f, 56.dp))
}

/** Everything on VillaNET right now: who's live, who's in voice, what's planned, the 24/7 channels. */
@Composable
private fun StreamFeed(
    plugin: VillaNetPlugin, host: PluginHost, snap: VnSnapshot, compact: Boolean, exclude: String?,
    padding: PaddingValues, gutter: Dp, refreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier,
) {
    val api = plugin.api ?: return
    val c = Matty.colors
    val live = snap.streams.filter { it.coveredBy.isEmpty() && !it.alwaysOn && it.handle != exclude }
    val channels = snap.streams.filter { it.alwaysOn && it.handle != exclude }
    val voice = snap.voice?.takeIf { it.connected && it.people.isNotEmpty() }
    val now = rememberNow()
    val upcoming = plansListed(snap.schedule, now)
    val tails = clipTailsNow(plugin, snap)
    val playing = playingNow(plugin, host.repo)
    val previews = snap.livePreviews
    val soundboard = soundboardOffered(plugin)
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier.fillMaxSize(), state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state, isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()),
                containerColor = c.pill, color = c.title,
            )
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewport = maxHeight
            val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            LazyVerticalGrid(
                columns = if (compact) GridCells.Fixed(1) else GridCells.Adaptive(240.dp),
                contentPadding = padding,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                val nothing = live.isEmpty() && channels.isEmpty() && voice == null && upcoming.isEmpty() && tails.isEmpty() && playing.isEmpty()
                if (!compact && nothing) {
                    // A stream hidden from the list is one reason for there being nothing.
                    item(key = "mine", span = full) { MyStreamNotices(plugin, host, snap) }
                    // Inside the grid, so pulling down still refreshes.
                    item(key = "empty", span = full) {
                        Box(Modifier.fillMaxWidth().heightIn(min = (viewport - padding.calculateTopPadding() - padding.calculateBottomPadding()).coerceAtLeast(0.dp)), contentAlignment = Alignment.Center) {
                            EmptyState(Icons.Outlined.LiveTv, "Nobody's live", "Streams show up here the moment someone goes live.")
                        }
                    }
                    return@LazyVerticalGrid
                }
                item(key = "mine", span = full) { MyStreamNotices(plugin, host, snap) }
                if (live.isNotEmpty()) item(key = "hdr-live", span = full) {
                    SectionLabel(if (compact) "Also live · ${live.size}" else "Live now · ${live.size}", Modifier.padding(top = 8.dp).animateItem())
                } else if (!compact) item(key = "nobody", span = full) { NobodyLive(Modifier.animateItem()) }
                else if (channels.isEmpty()) item(key = "none-else", span = full) {
                    Text("Nobody else is live right now.", color = c.textTertiary, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 12.dp).animateItem())
                }
                items(live, key = { "live:" + it.handle }, contentType = { if (compact) 1 else 0 }) { s ->
                    if (compact) StreamRow(plugin, api, host, s, previews, now, Modifier.animateItem())
                    else StreamHero(plugin, api, host, s, previews, now, Modifier.animateItem())
                }
                if (tails.isNotEmpty()) item(key = "tails", span = full) { ClipTailsSection(plugin, snap) }
                voice?.let { v ->
                    item(key = "hdr-voice", span = full) { SectionLabel("In voice · ${v.people.size}", Modifier.padding(top = 8.dp).animateItem()) }
                    item(key = "voice", span = full) {
                        // With the voice server's channels (from 4.3.0), a person opens their channel's sheet.
                        VoiceRow(
                            host, v.people, gutter, Modifier.bleed(gutter).padding(bottom = 20.dp).animateItem(),
                            onOpen = if (v.channels.isNotEmpty()) { p -> openVoiceChannel(plugin, host, p.channel) } else null,
                        )
                    }
                    if (soundboard) item(key = "soundboard", span = full) { Box(Modifier.padding(bottom = 20.dp).animateItem()) { SoundboardButton(plugin) } }
                }
                if (playing.isNotEmpty()) {
                    item(key = "hdr-playing", span = full) { SectionLabel("Playing · ${playing.sumOf { it.people.size }}", Modifier.padding(top = 8.dp).animateItem()) }
                    item(key = "playing", span = full) { PlayingRow(host, playing, gutter, Modifier.bleed(gutter).padding(bottom = 20.dp).animateItem()) }
                }
                if (upcoming.isNotEmpty()) {
                    item(key = "hdr-next", span = full) { SectionLabel("Up next", Modifier.padding(top = 8.dp).animateItem()) }
                    item(key = "next", span = full) {
                        LazyRow(
                            Modifier.bleed(gutter).padding(bottom = 20.dp).animateItem(),
                            contentPadding = PaddingValues(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) { items(upcoming, key = { it.id }) { PlanChip(plugin, host, it, snap.people, now) } }
                    }
                }
                if (channels.isNotEmpty()) {
                    item(key = "hdr-247", span = full) { SectionLabel("24/7 channels", Modifier.padding(top = 8.dp).animateItem()) }
                    item(key = "247", span = full) {
                        LazyRow(
                            Modifier.bleed(gutter).padding(bottom = 20.dp).animateItem(),
                            contentPadding = PaddingValues(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) { items(channels, key = { it.handle }) { s -> ChannelTile(plugin, api, host, s, previews) } }
                    }
                }
            }
        }
    }
}

/** Nobody's live, said once and quietly, with the rest of the feed still under it. */
@Composable
private fun NobodyLive(modifier: Modifier = Modifier) {
    val c = Matty.colors
    Row(modifier.padding(top = 8.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(c.pill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.LiveTv, null, tint = c.icon, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text("Nobody's live", color = c.title, style = MaterialTheme.typography.titleSmall)
            Text("Streams show up here the moment someone goes live.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun VoiceRow(host: PluginHost, people: List<VnVoicePerson>, gutter: Dp, modifier: Modifier = Modifier, onOpen: ((VnVoicePerson) -> Unit)? = null) {
    val c = Matty.colors
    LazyRow(modifier, contentPadding = PaddingValues(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(people) { p ->
            Column(
                Modifier.width(60.dp).clip(RoundedCornerShape(12.dp))
                    .then(if (onOpen != null) Modifier.clickable(onClickLabel = "Voice channel") { onOpen(p) } else Modifier)
                    .semantics(mergeDescendants = true) { contentDescription = if (p.deaf) "${p.name}, deafened" else if (p.muted) "${p.name}, muted" else p.name },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box {
                    Avatar(if (p.userId.isNotEmpty()) host.repo.avatarUrl(p.userId) else null, p.name, 44.dp)
                    // Only the exception gets a mark: being in voice is the point of the row.
                    if (p.muted || p.deaf) Icon(if (p.deaf) Icons.Filled.HeadsetOff else Icons.Outlined.MicOff, null, tint = Color.White,
                        modifier = Modifier.align(Alignment.BottomEnd).size(16.dp).background(c.dnd, CircleShape).padding(3.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(p.name, style = MaterialTheme.typography.labelSmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---- tiles ---------------------------------------------------------------------------------

@Composable
internal fun LiveBadge(small: Boolean = false) {
    Box(
        Modifier.heightIn(min = if (small) 16.dp else 20.dp).background(VillaNetRed, CircleShape)
            .padding(horizontal = if (small) 5.dp else 7.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("LIVE", color = Color.White, fontSize = if (small) 9.sp else 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
    }
}

@Composable
internal fun GlassBadge(text: String, icon: ImageVector? = null, small: Boolean = false, modifier: Modifier = Modifier) {
    Row(
        modifier.heightIn(min = if (small) 16.dp else 20.dp).background(Glass, CircleShape)
            .padding(horizontal = if (small) 5.dp else 7.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(if (small) 10.dp else 12.dp))
            Spacer(Modifier.width(3.dp))
        }
        Text(text, color = Color.White, fontSize = if (small) 9.sp else 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
    }
}

/**
 * A clip's place among the 3 most upvoted clips the server keeps: a trophy and "Top 1" to "Top 3",
 * heard as its words. Nothing for any other clip.
 */
@Composable
internal fun TopBadge(top: Int, small: Boolean = false, modifier: Modifier = Modifier) {
    val words = topBadgeWords(top) ?: return
    GlassBadge(words, Icons.Outlined.EmojiEvents, small = small, modifier = modifier.clearAndSetSemantics { contentDescription = words })
}

/** Who's behind a stream: their Matty picture, a 24/7 channel's own picture, or initials. */
@Composable
private fun StreamAvatar(api: VillaNetApi, host: PluginHost, s: VnStream, size: Dp, modifier: Modifier = Modifier) {
    when {
        s.userId.isNotEmpty() -> Avatar(host.repo.avatarUrl(s.userId), s.name, size, modifier)
        s.alwaysOn && s.pictureVersion.isNotEmpty() ->
            AsyncImage(model = api.pictureUrl(s), contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier.size(size).clip(CircleShape))
        else -> Avatar(null, s.name, size, modifier)
    }
}

/**
 * The line under a stream's name: watchers, their note, what they're playing. On a [small] card,
 * whose picture has no room for them, also how long it has been live at [now], and that it is on Twitch too.
 */
private fun streamMeta(s: VnStream, count: Boolean, small: Boolean = false, now: Long = 0): String = listOfNotNull(
    if (count) watchingWords(s) else null,
    if (small) uptimeOf(s, now) else null,
    if (small && alsoTwitchUrl(s) != null) ALSO_ON_TWITCH else null,
    s.motd.ifBlank { null },
    s.nowPlaying?.let(::onNowWords),
    s.twitchCategory.ifBlank { null },
).joinToString(" · ")

/** [s] in a sentence. For a card, how long it has been live at [now], and its streamer in voice and on Twitch too. */
internal fun streamDescription(s: VnStream, now: Long? = null, voice: VoiceHere? = null): String {
    val what = when {
        s.alwaysOn -> "24/7 channel"
        s.isTwitch -> "live on Twitch"
        s.paused -> "paused"
        else -> "live"
    }
    val count = watchingCount(s).takeIf { it > 0 }?.let { ", $it watching" }.orEmpty()
    val meta = streamMeta(s, count = false).ifBlank { null }?.let { ". $it" }.orEmpty()
    val w = s.watchers.orEmpty().map { it.who }.filter { it.isNotBlank() }
    val by = when {
        w.isEmpty() -> ""
        s.others > 0 -> ". Watched by ${w.joinToString(", ")} and ${s.others} others"
        w.size == 1 -> ". Watched by ${w[0]}"
        else -> ". Watched by ${w.dropLast(1).joinToString(", ")} and ${w.last()}"
    }
    val card = listOfNotNull(now?.let { liveForWords(s, it) }, voice?.let(::voiceWords), if (now != null && alsoTwitchUrl(s) != null) ALSO_ON_TWITCH else null)
        .joinToString("") { ". $it" }
    return "${s.name}, $what$count$meta$by$card"
}

/**
 * The address of the picture on a stream's card, or null when it has none now. In the web panel's
 * order: a 24/7 channel's card picture first (whatever its source), then a Twitch preview, then a
 * live stream's latest still, the last two only while the server's live previews are on.
 */
internal fun cardPictureUrl(api: VillaNetApi, s: VnStream, livePreviews: Boolean): String? = when {
    s.alwaysOn -> if (s.thumbnailVersion.isEmpty()) null else api.thumbnailUrl(s)
    !livePreviews -> null
    s.isTwitch -> if (s.previewVersion.isEmpty()) null else api.twitchPreviewUrl(s)
    else -> if (s.stillVersion.isEmpty()) null else api.stillUrl(s)
}

/** The stream's picture: its cover or latest still, or (failing that) a soft poster of who it is. */
@Composable
private fun StreamThumb(
    api: VillaNetApi, host: PluginHost, s: VnStream, livePreviews: Boolean, modifier: Modifier,
    badges: Boolean = true, small: Boolean = false, twitchOutside: Boolean = true, uptime: String? = null,
) {
    val img = cardPictureUrl(api, s, livePreviews)
    var failed by remember(img) { mutableStateOf(false) }
    val context = LocalPlatformContext.current
    // A new still is taken every so often: this stream's last one stays until it is in.
    var last by remember(s.handle) { mutableStateOf<MemoryCache.Key?>(null) }
    val request = remember(img) { ImageRequest.Builder(context).data(img).placeholderMemoryCacheKey(last).build() }
    Box(modifier.background(Color.Black)) {
        if (img != null && !failed) AsyncImage(
            model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            onSuccess = { last = it.result.memoryCacheKey },
            onError = { e ->
                android.util.Log.w("Matty", "VillaNET card picture for ${s.name} didn't load: ${e.result.throwable}")
                failed = true
            },
        ) else PosterFallback(api, host, s, small, face = badges)
        if (badges) {
            val inset = if (small) 6.dp else 10.dp
            // One badge, saying the one thing that matters about it.
            Box(Modifier.align(Alignment.TopStart).padding(inset)) {
                when {
                    s.alwaysOn -> GlassBadge("24/7", small = small)
                    s.paused -> GlassBadge("Paused", Icons.Outlined.Pause, small = small)
                    else -> LiveBadge(small)
                }
            }
            if (uptime != null) GlassBadge(uptime, small = small, modifier = Modifier.align(Alignment.BottomStart).padding(inset))
            // The same stream there as well: said here, opened from the sheet about it. A small card says it in words.
            if (!small && alsoTwitchUrl(s) != null) GlassBadge(ALSO_ON_TWITCH, modifier = Modifier.align(Alignment.BottomEnd).padding(inset))
            // Opened outside, it says so; played here, it is only named.
            if (s.isTwitch) GlassBadge("Twitch", if (twitchOutside) Icons.AutoMirrored.Outlined.OpenInNew else null, small = small, modifier = Modifier.align(Alignment.BottomEnd).padding(inset))
        }
    }
}

@Composable
private fun PosterFallback(api: VillaNetApi, host: PluginHost, s: VnStream, small: Boolean, face: Boolean) {
    val c = Matty.colors
    Box(Modifier.fillMaxSize().background(c.card)) {
        val pic = when {
            s.userId.isNotEmpty() -> host.repo.avatarUrl(s.userId)
            s.alwaysOn && s.pictureVersion.isNotEmpty() -> api.pictureUrl(s)
            else -> null
        }
        if (!small && pic != null) {
            // Blurred to a wash of their colours: no ghost of a face or an initial.
            AsyncImage(model = pic, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().scale(1.8f).blur(64.dp))
            Box(Modifier.fillMaxSize().background(Color(0x73000000)))
        }
        when {
            // Behind the player its middle is where the words go (waiting, ended, paused), and who it is stands under it.
            !face -> {}
            // In the corner across from the badge, which in large text reaches past the middle ("Twitch" has the lower one).
            small -> StreamAvatar(api, host, s, 28.dp, Modifier.align(if (s.isTwitch) Alignment.TopEnd else Alignment.BottomEnd).padding(6.dp))
            else -> StreamAvatar(api, host, s, 56.dp, Modifier.align(Alignment.Center))
        }
    }
}

@Composable
private fun WatcherFaces(host: PluginHost, s: VnStream, modifier: Modifier = Modifier) {
    val c = Matty.colors
    val watchers = s.watchers.orEmpty()
    val faces = watchers.take(3)
    val more = watchers.size - faces.size + s.others
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
            faces.forEach { w ->
                Avatar(if (w.userId.isNotEmpty()) host.repo.avatarUrl(w.userId) else null, w.who, 22.dp,
                    modifier = Modifier.border(2.dp, c.background, CircleShape))
            }
        }
        if (more > 0) Text("+$more", color = c.textTertiary, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp))
    }
}

/** A stream in the feed while browsing: the picture, then who and what, YouTube-style. */
@Composable
private fun StreamHero(plugin: VillaNetPlugin, api: VillaNetApi, host: PluginHost, s: VnStream, livePreviews: Boolean, now: Long, modifier: Modifier = Modifier) {
    val c = Matty.colors
    val snap by plugin.snapshot.collectAsState()
    val about = { plugin.watching.show(s, inPanel = true) }
    val outside = s.isTwitch && !plugin.twitchHereNow()
    Column(
        modifier.fillMaxWidth().padding(bottom = 20.dp).clip(VideoShape)
            .combinedClickable(onClickLabel = if (outside) twitchWords(twitchChannelUrl(s.twitchLogin)) else "Watch", onLongClickLabel = ABOUT_STREAM, onLongClick = about) { openStream(plugin, host, s) }
            .semantics { contentDescription = streamDescription(s, now, voiceHere(snap, s.userId)) },
    ) {
        StreamThumb(api, host, s, livePreviews, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(VideoShape), twitchOutside = outside, uptime = uptimeOf(s, now))
        Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.Top) {
            StreamAvatar(api, host, s, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StreamName(s, cardAwards(s), Modifier.weight(1f, fill = false))
                    VoiceMark(plugin, s.userId, Modifier.padding(start = 6.dp).clearAndSetSemantics {})
                }
                val meta = streamMeta(s, count = s.watchers.isNullOrEmpty())
                if (meta.isNotBlank()) Text(meta, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                BiggestFanLine(plugin, s)
            }
            OnNowCover(plugin, s, Modifier.padding(start = 8.dp))
            if (!s.watchers.isNullOrEmpty()) {
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier.heightIn(min = 48.dp).clip(Matty.RowShape).clickable(onClickLabel = "Who is watching", role = Role.Button, onClick = about)
                        .semantics { contentDescription = "Who is watching" }.padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { WatcherFaces(host, s) }
                // The faces open the sheet already: a phone has no room for a second way beside them.
            } else PillIconButton(Icons.Outlined.MoreVert, ABOUT_STREAM, onClick = about)
        }
    }
}

/** A stream in the list under the one you're watching: tap to switch, the player stays put. */
@Composable
private fun StreamRow(plugin: VillaNetPlugin, api: VillaNetApi, host: PluginHost, s: VnStream, livePreviews: Boolean, now: Long, modifier: Modifier = Modifier) {
    val c = Matty.colors
    val snap by plugin.snapshot.collectAsState()
    val outside = s.isTwitch && !plugin.twitchHereNow()
    Row(
        modifier.fillMaxWidth().padding(bottom = 4.dp).heightIn(min = 72.dp).clip(Matty.RowShape)
            .combinedClickable(
                onClickLabel = when { outside -> twitchWords(twitchChannelUrl(s.twitchLogin)); s.isTwitch -> "Watch"; else -> "Switch to this stream" },
                onLongClickLabel = ABOUT_STREAM, onLongClick = { plugin.watching.show(s, inPanel = true) },
            ) { openStream(plugin, host, s) }
            .semantics { contentDescription = streamDescription(s, now, voiceHere(snap, s.userId)) }
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StreamThumb(api, host, s, livePreviews, Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RowThumbShape), small = true, twitchOutside = outside)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StreamName(s, cardAwards(s), Modifier.weight(1f, fill = false))
                VoiceMark(plugin, s.userId, Modifier.padding(start = 6.dp).clearAndSetSemantics {})
            }
            val meta = streamMeta(s, count = true, small = true, now = now)
            if (meta.isNotBlank()) Text(meta, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        OnNowCover(plugin, s, Modifier.padding(start = 8.dp))
    }
}

/** A 24/7 channel in its sideways rail. */
@Composable
private fun ChannelTile(plugin: VillaNetPlugin, api: VillaNetApi, host: PluginHost, s: VnStream, livePreviews: Boolean) {
    val c = Matty.colors
    val outside = s.isTwitch && !plugin.twitchHereNow()
    Column(
        Modifier.width(200.dp).clip(PanelTileShape)
            .combinedClickable(onClickLabel = "Watch", onLongClickLabel = ABOUT_STREAM, onLongClick = { plugin.watching.show(s, inPanel = true) }) { openStream(plugin, host, s) }
            .semantics { contentDescription = streamDescription(s) },
    ) {
        StreamThumb(api, host, s, livePreviews, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(PanelTileShape), twitchOutside = outside)
        StreamName(s, cardAwards(s), Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp))
        if (s.motd.isNotBlank()) Text(s.motd, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp))
        Spacer(Modifier.height(4.dp))
    }
}

// ---- player -------------------------------------------------------------------------------

/**
 * The stream's picture, letterboxed in black, with its cover over it until the first frame
 * arrives (then it fades away), and what's happening when it isn't playing.
 *
 * Minimised, a stream plays on for its sound and its picture stops being received
 * ([WhepPlayer.picture]). Back on screen the surface is new and empty, and stays so until the
 * stream's next key frame: until then what was on screen when Matty was left is shown, as if the
 * picture had only frozen for a moment.
 */
@Composable
private fun StreamVideo(plugin: VillaNetPlugin, s: VnStream, poster: @Composable () -> Unit, modifier: Modifier) {
    val player = plugin.player ?: return
    val state by player.state.collectAsState()
    val error by player.error.collectAsState()
    val session by player.session.collectAsState()
    val picture by player.picture.collectAsState()
    val pictureFails by player.pictureFails.collectAsState()
    val held by plugin.watching.held.collectAsState()
    val waiting = held?.takeIf { it.stream.handle == s.handle }
    // A renderer per stream and per play (Try again, Resume): its first-frame signal comes once
    // per renderer, and a fresh start must never show the last frame of an old one.
    key(s.handle, session) {
        // A view made while the stream already plays (full screen, rotation) has frames at once.
        var firstFrame by remember { mutableStateOf(player.state.value == WhepState.Playing) }
        // A paused streamer sends no frames: their poster stays up under the Paused badge.
        val showing = firstFrame && picture && state == WhepState.Playing && !s.paused

        val view = remember { arrayOfNulls<SurfaceViewRenderer>(1) }
        // The picture as it was when Matty was last left, and whether that is what to show: from
        // the moment the picture is found not to be arriving until the new one has faded in.
        var left by remember { mutableStateOf<ImageBitmap?>(null) }
        var returning by remember { mutableStateOf(false) }
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
            val r = view[0]
            // Only ever the stream's own picture, and only one that is there to copy.
            if (r != null && showing && r.width > 0 && r.height > 0 && r.holder.surface.isValid) runCatching {
                val shot = android.graphics.Bitmap.createBitmap(r.width, r.height, android.graphics.Bitmap.Config.ARGB_8888)
                android.view.PixelCopy.request(
                    r, shot, { result -> if (result == android.view.PixelCopy.SUCCESS) left = shot.asImageBitmap() },
                    android.os.Handler(android.os.Looper.getMainLooper()),
                )
            }
        }
        // Back before the picture was ever switched off: it never stopped, and the copy isn't needed.
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (picture && !returning) left = null }
        LaunchedEffect(picture) {
            if (!picture) returning = true
            else if (returning) {
                kotlinx.coroutines.delay(POSTER_FADE_MS.toLong())
                returning = false
                left = null
            }
        }

        // SurfaceViewRenderer measures to fill whatever it's given, and the renderer then crops
        // to that shape: wrapped (centred, sized to fit), the picture is letterboxed instead.
        Box(modifier.background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    val renderer = SurfaceViewRenderer(ctx).apply {
                        init(Rtc.egl.eglBaseContext, object : RendererCommon.RendererEvents {
                            // On the render thread: hand it to the main one.
                            override fun onFirstFrameRendered() { post { firstFrame = true } }
                            override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {}
                        })
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                        setEnableHardwareScaler(true)
                        player.attachSink(this)
                    }
                    view[0] = renderer
                    android.widget.FrameLayout(ctx).apply {
                        addView(renderer, android.widget.FrameLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER))
                    }
                },
                // Each view lets go only of itself, whichever order layouts come and go in.
                onRelease = { f -> (f.getChildAt(0) as SurfaceViewRenderer).let { r -> player.detachSink(r); r.release() } },
                modifier = Modifier.fillMaxSize(),
            )
            // Over the surface until there is a picture to see, fading away when there is. Put
            // back at once (no fade in over an empty surface) when the picture has stopped being
            // received, which is only ever found out on coming back.
            val fade by animateFloatAsState(if (showing) 0f else 1f, if (picture) tween(POSTER_FADE_MS) else snap(), label = "poster")
            val coverAlpha = if (picture) fade else 1f
            if (coverAlpha > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = coverAlpha }) {
                val kept = left.takeIf { !picture || returning }
                // The copy is of the picture alone, with none of the black around it.
                if (kept != null) Image(kept, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) else poster()
            }
            if (waiting != null) WaitingOverlay(waiting) else when (state) {
                WhepState.Connecting -> Box(
                    Modifier.fillMaxSize().background(Color(0x66000000))
                        .semantics { contentDescription = "Connecting"; liveRegion = LiveRegionMode.Polite },
                    contentAlignment = Alignment.Center,
                ) { LoadingIndicator(Modifier.size(40.dp), color = Color.White) }
                WhepState.Failed -> FailedOverlay(error, onRetry = { plugin.play(s.handle) })
                else -> {}
            }
            if (state == WhepState.Playing && s.paused) GlassBadge("Paused", Icons.Outlined.Pause, modifier = Modifier.align(Alignment.Center))
            else if (state == WhepState.Playing && pictureFails) GlassBadge(PICTURE_FAILS, Icons.Outlined.VideocamOff, modifier = Modifier.align(Alignment.Center))
        }
    }
}

private const val POSTER_FADE_MS = 250

/** Over the still of a stream that is heard and can't be seen. */
private const val PICTURE_FAILS = "Matty can't show this stream's picture"

/** What opens the sheet about a stream is called: its whole title, who is watching, and the rest. */
private const val ABOUT_STREAM = "About this stream"

@Composable
private fun FailedOverlay(error: String?, onRetry: () -> Unit) {
    val resume = error == WhepPlayer.PAUSED_FOR_AUDIO
    val network = LocalContext.current.container.localNetwork
    val allowed by network.allowed.collectAsState()
    // Android keeps Matty from the network the stream comes over: asked for here, and played once it is allowed.
    val blocked = error == LocalNetwork.STREAM_NEEDS && !allowed
    var waits by remember { mutableStateOf(false) }
    LaunchedEffect(blocked) { if (blocked) waits = true else if (waits) { waits = false; onRetry() } }
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = if (blocked) 344.dp else 280.dp).padding(horizontal = 16.dp, vertical = if (blocked) 8.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                error?.takeUnless { it == LocalNetwork.STREAM_NEEDS && allowed } ?: "Couldn't play this stream.", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                // With large text it is the words that give way, never the buttons under them.
                modifier = Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                if (blocked) PillButton("Allow", primary = true, height = 40.dp, modifier = Modifier.minimumInteractiveComponentSize(), onClick = network::ask)
                PillButton(
                    if (resume) "Resume" else "Try again", icon = if (resume) Icons.Outlined.PlayArrow else Icons.Outlined.Refresh.takeUnless { blocked },
                    height = 40.dp, modifier = Modifier.minimumInteractiveComponentSize(), onClick = onRetry,
                )
            }
        }
    }
}

/** The stream in the panel: a clean picture (tap it for full screen) with rounded corners. */
@Composable
private fun InlinePlayer(
    plugin: VillaNetPlugin, host: PluginHost, snap: VnSnapshot, s: VnStream, ended: Boolean, videoElsewhere: Boolean,
    onFullscreen: () -> Unit, modifier: Modifier,
) {
    val api = plugin.api ?: return
    val c = Matty.colors
    // Failed: the overlay's button is the thing to tap, and a near miss mustn't go full screen.
    val failed = plugin.player?.state?.collectAsState()?.value == WhepState.Failed
    val poster = @Composable { StreamThumb(api, host, s, snap.livePreviews, Modifier.fillMaxSize(), badges = false) }
    Box(
        modifier.cornerMask(20.dp, c.background).clip(VideoShape).background(Color.Black)
            .then(if (!ended && !failed) Modifier.clickable(interactionSource = null, indication = null, onClickLabel = "Full screen", onClick = onFullscreen) else Modifier)
            .semantics { contentDescription = "${s.name}'s stream" },
    ) {
        when {
            ended -> {
                poster()
                Box(Modifier.fillMaxSize().background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
                    Text("${s.name} ended the stream", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
            // Full screen draws the only picture; this is just the stand-in behind it.
            videoElsewhere -> {}
            else -> StreamVideo(plugin, s, poster, Modifier.fillMaxSize())
        }
    }
}

/**
 * [parts] on one line with dots between, as many of them as fit whole ([partsThatFit]): beside four
 * buttons on a narrow phone with large text, "LIVE" says more than "LIVE ·…". TalkBack reads them all.
 */
@Composable
private fun WholeParts(parts: List<String>, color: Color, style: TextStyle) {
    Layout(
        content = { parts.forEachIndexed { i, p -> Text(if (i == 0) p else " · $p", color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(parts.joinToString(" · ")) },
    ) { all, room ->
        val fit = partsThatFit(all.map { it.maxIntrinsicWidth(Constraints.Infinity) }, room.maxWidth)
        val shown = all.take(fit).map { it.measure(Constraints(maxWidth = room.maxWidth)) }
        layout(shown.sumOf { it.width }.coerceIn(room.minWidth, room.maxWidth), (shown.maxOfOrNull { it.height } ?: 0).coerceAtLeast(room.minHeight)) {
            var x = 0
            shown.forEach { it.placeRelative(x, 0); x += it.width }
        }
    }
}

/**
 * Under (or beside) the picture: who it is and how it's going, then sound, full screen, stop. Under
 * that, what else there is to say of the stream, which scrolls by itself where it needs more than
 * [room]: what is left for it in this window with the start of the list still showing.
 */
@Composable
private fun NowPlaying(
    plugin: VillaNetPlugin, host: PluginHost, s: VnStream, ended: Boolean, avatar: Boolean,
    /** Off while the keyboard has their room. */
    facts: Boolean,
    room: Dp, gutter: Dp,
    onFullscreen: () -> Unit, onCloseEnded: () -> Unit,
) {
    val api = plugin.api ?: return
    val player = plugin.player ?: return
    val muted by player.mutedState.collectAsState()
    val held by plugin.watching.held.collectAsState()
    val access by plugin.access.collectAsState()
    val waiting = held?.stream?.handle == s.handle
    val now = rememberNow()
    val c = Matty.colors
    Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (avatar) {
            StreamAvatar(api, host, s, 40.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            StreamName(s, cardAwards(s))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(if (!ended && !waiting && !s.paused) c.accent else c.textTertiary, CircleShape))
                Spacer(Modifier.width(6.dp))
                WholeParts(
                    // The title has lines of its own, under this.
                    if (ended) listOf("Offline") else if (waiting) listOf("Waiting") else listOfNotNull(
                        if (s.paused) "Paused" else if (s.alwaysOn) "24/7" else "LIVE",
                        // With the faces, a line lower, it stands there.
                        watchingWords(s).takeIf { watchersShown(s).isNullOrEmpty() },
                        uptimeOf(s, now),
                    ),
                    color = c.textSecondary, style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Pill {
            if (ended) {
                // Its end can still be clipped for a while.
                ClipButton(plugin, s)
                PillIconButton(Icons.Outlined.Close, "Close", onClick = onCloseEnded)
            } else {
                ClipButton(plugin, s)
                PillIconButton(if (muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp, if (muted) "Unmute" else "Mute") { player.muted = !muted }
                PillIconButton(Icons.Outlined.Fullscreen, "Full screen", onClick = onFullscreen)
                PillIconButton(Icons.Outlined.Close, "Stop watching") { plugin.stop() }
            }
        }
    }
    val myId = host.repo.me.collectAsState().value?.id.orEmpty()
    val own = myId.isNotEmpty() && s.userId == myId
    if (!ended && facts) Column(Modifier.fillMaxWidth().heightIn(max = room).verticalScroll(rememberScrollState())) {
        // The reader's own title is with the way to change it.
        if (!(own && access?.linked == true && s.linkSource == "manual")) FoldedTitle(host, s)
        WatchedFacts(plugin, host, s, gutter)
        if (own) {
            MyStreamControls(plugin, host, s)
            WhatsOnSection(plugin, host, s)
        } else OnNowLine(plugin, s)
    }
}

/** On another tab while a stream plays: where it is, and the way back. No picture, just sound. */
@Composable
internal fun MiniPlayer(plugin: VillaNetPlugin, host: PluginHost, s: VnStream, onOpen: () -> Unit) {
    MiniPlayerPill(
        plugin, host, s, openLabel = "Back to the stream", onOpen = onOpen,
        modifier = Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).widthIn(max = 480.dp).fillMaxWidth(),
    )
}

/** The playing stream in one pill: who, how it's going, sound (or Resume) and stop; a tap opens it. */
@Composable
internal fun MiniPlayerPill(plugin: VillaNetPlugin, host: PluginHost, s: VnStream, openLabel: String, onOpen: () -> Unit, modifier: Modifier) {
    val api = plugin.api ?: return
    val player = plugin.player ?: return
    val muted by player.mutedState.collectAsState()
    val state by player.state.collectAsState()
    val error by player.error.collectAsState()
    val held by plugin.watching.held.collectAsState()
    val waiting = held?.takeIf { it.stream.handle == s.handle }
    val pausedForAudio = state == WhepState.Failed && error == WhepPlayer.PAUSED_FOR_AUDIO
    val c = Matty.colors
    Row(
        modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(c.pill)
            .clickable(onClickLabel = openLabel, onClick = onOpen).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StreamAvatar(api, host, s, 32.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, color = chosenNameColor(s.userId, c.pill) ?: c.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val live = waiting == null && state != WhepState.Connecting && state != WhepState.Failed && !s.paused
                if (live) { Box(Modifier.size(6.dp).background(c.accent, CircleShape)); Spacer(Modifier.width(5.dp)) }
                Text(
                    when {
                        waiting != null -> if (waiting.gone) "Waiting for it to come back" else "Connecting again…"
                        state == WhepState.Connecting -> "Connecting…"
                        pausedForAudio -> "Stopped for other audio"
                        state == WhepState.Failed -> "Couldn't play"
                        else -> (if (s.paused) "Paused" else if (s.alwaysOn) "24/7" else "LIVE") + if (muted) " · Muted" else ""
                    },
                    color = c.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (pausedForAudio) PillIconButton(Icons.Outlined.PlayArrow, "Resume") { plugin.play(s.handle) }
        else PillIconButton(if (muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp, if (muted) "Unmute" else "Mute") { player.muted = !muted }
        PillIconButton(Icons.Outlined.Close, "Stop watching") { plugin.stop() }
    }
}

/** Controls that show on a tap and fade a few seconds later; never while there's nothing to watch, or with TalkBack on. */
@Stable
private class AutoHide {
    var shown by mutableStateOf(true)
    var pokes by mutableIntStateOf(0)
    fun toggle() { shown = !shown; pokes++ }
    fun poke() { pokes++ }
}

/** The controls, whether they're showing, and whether they can hide at all. */
private data class AutoHideState(val auto: AutoHide, val visible: Boolean, val canHide: Boolean)

@Composable
private fun rememberAutoHide(playing: Boolean): AutoHideState {
    val h = remember { AutoHide() }
    val ctx = LocalContext.current
    val am = remember(ctx) { ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java) }
    var exploring by remember { mutableStateOf(am?.isTouchExplorationEnabled == true) }
    DisposableEffect(am) {
        val l = android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener { exploring = it }
        am?.addTouchExplorationStateChangeListener(l)
        onDispose { am?.removeTouchExplorationStateChangeListener(l) }
    }
    val timeout = LocalAccessibilityManager.current
        ?.calculateRecommendedTimeoutMillis(3_500, containsIcons = true, containsText = true, containsControls = true) ?: 3_500
    val canHide = playing && !exploring
    LaunchedEffect(canHide) { if (!canHide) h.shown = true }
    LaunchedEffect(h.shown, h.pokes, canHide) {
        if (h.shown && canHide) { kotlinx.coroutines.delay(timeout); h.shown = false }
    }
    return AutoHideState(h, h.shown || !canHide, canHide)
}

/**
 * The stream filling the screen, bars hidden. One way out (top left, or Back), sound and stop
 * together bottom right; all of it shows on a tap and fades away again, so the picture is all
 * there is.
 */
@Composable
internal fun FullscreenPlayer(plugin: VillaNetPlugin, host: PluginHost, snap: VnSnapshot?, s: VnStream, onExit: () -> Unit) {
    val api = plugin.api ?: return
    val player = plugin.player ?: return
    val muted by player.mutedState.collectAsState()
    val state by player.state.collectAsState()
    val held by plugin.watching.held.collectAsState()
    val waiting = held?.stream?.handle == s.handle
    val now = rememberNow()
    val (auto, visible, canHide) = rememberAutoHide(state == WhepState.Playing)
    val activity = LocalContext.current as? android.app.Activity
    // The page it is drawn in reaches up under the server's system-wide notification, which isn't there meanwhile.
    ceo.villa.matty.ui.TakesWholeScreen()
    DisposableEffect(activity) {
        val ctl = activity?.window?.let { w -> androidx.core.view.WindowCompat.getInsetsController(w, w.decorView) }
        ctl?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        ctl?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        ceo.villa.matty.ui.StatusBarScrim.suppressed++
        onDispose {
            ceo.villa.matty.ui.StatusBarScrim.suppressed--
            ctl?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }
    val poster = @Composable { StreamThumb(api, host, s, snap?.livePreviews != false, Modifier.fillMaxSize(), badges = false) }
    Box(
        // Solid (nothing beneath takes a touch); a tap shows or hides the controls when they can hide.
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}
            .then(if (canHide) Modifier.clickable(interactionSource = null, indication = null, onClickLabel = if (visible) "Hide controls" else "Show controls") { auto.toggle() } else Modifier),
    ) {
        StreamVideo(plugin, s, poster, Modifier.fillMaxSize())
        AnimatedVisibility(visible, enter = fadeIn(tween(150)), exit = fadeOut(tween(250)), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(112.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent))))
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(112.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000)))))
                Row(
                    Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(start = 12.dp, end = 16.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OverlayButton(Icons.AutoMirrored.Outlined.ArrowBack, "Exit full screen", onExit)
                    Spacer(Modifier.width(12.dp))
                    StreamAvatar(api, host, s, 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(s.name, color = chosenNameColor(s.userId, Color.Black) ?: Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!waiting && !s.paused && !s.alwaysOn) { Box(Modifier.size(6.dp).background(VillaNetRed, CircleShape)); Spacer(Modifier.width(5.dp)) }
                            Text(
                                if (waiting) "Waiting" else listOfNotNull(
                                    if (s.paused) "Paused" else if (s.alwaysOn) "24/7" else "LIVE",
                                    watchingWords(s),
                                    uptimeOf(s, now),
                                ).joinToString(" · "),
                                color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (s.motd.isNotBlank()) {
                            var whole by rememberSaveable(s.handle) { mutableStateOf(false) }
                            StreamTitle(
                                host, s, MaterialTheme.typography.bodySmall, Color.White.copy(alpha = 0.9f),
                                Modifier.widthIn(max = 560.dp).clip(Matty.RowShape)
                                    .clickable(onClickLabel = if (whole) "Show less" else "Show the whole title") { whole = !whole; auto.poke() }
                                    .then(if (whole) Modifier.background(ControlGlass).heightIn(max = 160.dp).verticalScroll(rememberScrollState()).padding(8.dp) else Modifier),
                                maxLines = if (whole) Int.MAX_VALUE else 1, link = Color.White, name = Color.White, underlined = true,
                            )
                        }
                    }
                }
                Row(
                    Modifier.align(Alignment.BottomEnd)
                        .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBarsIgnoringVisibility))
                        .padding(16.dp)
                        .height(48.dp).clip(RoundedCornerShape(24.dp)).background(ControlGlass).pointerInput(Unit) {}.padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PillIconButton(if (muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp, if (muted) "Unmute" else "Mute", tint = Color.White) {
                        player.muted = !muted; auto.poke()
                    }
                    ClipButton(plugin, s, overPicture = true)
                    PillIconButton(Icons.Outlined.Close, "Stop watching", tint = Color.White) { plugin.stop() }
                }
            }
        }
    }
}

@Composable
private fun OverlayButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(ControlGlass).clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp)) }
}
