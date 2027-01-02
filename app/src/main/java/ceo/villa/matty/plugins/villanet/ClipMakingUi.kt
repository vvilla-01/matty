package ceo.villa.matty.plugins.villanet

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.LoadControl
import androidx.media3.ui.PlayerView
import ceo.villa.matty.container
import ceo.villa.matty.data.net.VideoStill
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.chat.dateLabel
import ceo.villa.matty.ui.chat.timeLabel
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.ChannelPickerSheet
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.components.Pill
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.PlayPauseOverlay
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.renderersFor
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * The server's clock while this is on screen, for words that change by themselves: read again
 * when one of [keys] does, and each time [changesIn] (what it is given is the clock) says.
 */
@Composable
private fun clipNow(plugin: VillaNetPlugin, vararg keys: Any?, changesIn: (Long) -> Long?): Long {
    var now by remember(plugin, *keys) { mutableLongStateOf(plugin.clipMaking.now()) }
    LaunchedEffect(plugin, *keys) {
        while (true) {
            now = plugin.clipMaking.now()
            delay((changesIn(now) ?: return@LaunchedEffect).coerceAtLeast(250))
        }
    }
    return now
}

/** The server's clock, looked at now and then: for how old a clip is and when it goes. */
@Composable
internal fun rememberMinuteClock(plugin: VillaNetPlugin): Long = clipNow(plugin) { MINUTES_EVERY_MS }

/** How often "3 min ago" and "goes in 52 min" are looked at. */
private const val MINUTES_EVERY_MS = 20_000L

// ---- the scissors ----------------------------------------------------------------------------

/**
 * The scissors among the playing stream's controls ([overPicture]: on the full-screen picture);
 * nothing while there is nothing to clip. A stream that can't be clipped just now keeps them,
 * dimmed, and a tap says why. While the server cuts, they open the editor again.
 */
@Composable
internal fun ClipButton(plugin: VillaNetPlugin, s: VnStream, overPicture: Boolean = false) {
    val access by plugin.access.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val making by plugin.clipMaking.maker.collectAsState()
    val maker = making ?: return
    val cutting by maker.cutting.collectAsState()
    val listed = snap?.streams?.firstOrNull { it.handle == s.handle }
    val stream = listed ?: s
    val tails = snap?.clipTails.orEmpty()
    val clips = snap?.clips
    val now = clipNow(plugin, stream.handle, stream.clip, stream.clipFrom, stream.clipTail, listed != null, tails, clips) {
        scissorsChangeIn(stream, listed != null, tails, clips, it)
    }
    val scissors = scissorsOn(stream, listed != null, tails, clips, access, now) ?: return
    val tint = if (overPicture) Color.White else Matty.colors.icon
    val haptics = LocalHapticFeedback.current
    val settings by LocalContext.current.container.settings.state.collectAsState()
    if (cutting?.handle == s.handle) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .clickable(onClickLabel = "Open the editor") { maker.showCutting() }
                .semantics { contentDescription = "Clipping" },
            contentAlignment = Alignment.Center,
        ) { LoadingIndicator(Modifier.size(28.dp), color = tint) }
        return
    }
    PillIconButton(Icons.Outlined.ContentCut, scissors.label, tint = tint, modifier = if (scissors.source == null) Modifier.alpha(0.4f) else Modifier) {
        val source = scissors.source
        if (source == null) plugin.repo?.emitNotice(scissors.label + ".")
        else {
            if (settings.haptics) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            maker.cut(s.handle, source, streamOf(stream.userId, stream.name), clipLength(clips))
        }
    }
}

/** Whether [s] has scissors for this reader, pressable just now or not. */
@Composable
internal fun clipOffered(plugin: VillaNetPlugin, s: VnStream): Boolean {
    val access by plugin.access.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    return mayClip(access, snap?.clips) && !s.alwaysOn && !s.isTwitch
}

/** The ends of streams that can still be clipped, followed: one goes from the list the moment it does on the server. */
@Composable
internal fun clipTailsNow(plugin: VillaNetPlugin, snap: VnSnapshot?): List<VnClipTail> {
    val access by plugin.access.collectAsState()
    val tails = snap?.clipTails.orEmpty()
    val now = clipNow(plugin, tails) { now -> tails.map { it.until - now }.filter { it > 0 }.minOrNull() }
    return heldTails(snap, access, now)
}

/** The ends of streams that have stopped and can still be clipped, in the live feed and at the top of the clips. */
@Composable
internal fun ClipTailsSection(plugin: VillaNetPlugin, snap: VnSnapshot) {
    val tails = clipTailsNow(plugin, snap)
    if (tails.isEmpty()) return
    val making by plugin.clipMaking.maker.collectAsState()
    val maker = making ?: return
    val cutting by maker.cutting.collectAsState()
    val now = clipNow(plugin, tails) { MINUTES_EVERY_MS }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Just ended", Modifier.padding(top = 8.dp))
        tails.forEach { tail ->
            val whose = streamOf(tail.userId, tail.title)
            TailRow(
                tailWords(tail, snap.clips, now), tail.title, plugin.repo?.takeIf { tail.userId.isNotEmpty() }?.avatarUrl(tail.userId),
                busy = cutting?.handle == tail.handle,
            ) { maker.cut(tail.handle, DRAFT_TAIL, whose, clipLength(snap.clips)) }
        }
    }
}

@Composable
private fun TailRow(words: TailWords, name: String, picture: String?, busy: Boolean, onClip: () -> Unit) {
    val c = Matty.colors
    // In large text the button goes under the words, which it would otherwise squeeze until they break mid-word.
    val under = LocalDensity.current.fontScale > 1.3f
    val clip: @Composable () -> Unit = {
        PillButton("Clip", icon = Icons.Outlined.ContentCut, loading = busy, height = 40.dp,
            modifier = Modifier.minimumInteractiveComponentSize().semantics { contentDescription = words.label }, onClick = onClip)
    }
    Column(Modifier.fillMaxWidth().clip(Matty.CardShape).background(c.card).padding(12.dp), horizontalAlignment = Alignment.End) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Avatar(picture, name, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(words.title, color = c.title, style = MaterialTheme.typography.titleSmall)
                Text(words.body, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            if (!under) {
                Spacer(Modifier.width(8.dp))
                clip()
            }
        }
        if (under) clip()
    }
}

/** What is new behind the Clips tab, as its dot is read out; null for no dot. */
@Composable
internal fun clipsTabNews(plugin: VillaNetPlugin): String? {
    val snap by plugin.snapshot.collectAsState()
    val seen by plugin.clipMaking.seen.collectAsState()
    return clipsTabWords(clipDraftsNow(plugin).size, clipsUnseen(snap?.clips, seen))
}

// ---- the reader's drafts -------------------------------------------------------------------------

/** The drafts to show as waiting, followed: one goes from the list as its time is up. */
@Composable
internal fun clipDraftsNow(plugin: VillaNetPlugin): List<VnDraft> {
    val access by plugin.access.collectAsState()
    val making by plugin.clipMaking.maker.collectAsState()
    val drafts = making?.drafts?.collectAsState()?.value.orEmpty()
    val now = clipNow(plugin, drafts) { now -> drafts.map { it.expiresAt - now }.filter { it > 0 }.minOrNull() }
    return if (access?.linked == true) waitingDrafts(drafts, now) else emptyList()
}

/** The reader's drafts, at the top of the clips: a tap goes on with one. */
@Composable
internal fun ClipDraftsSection(plugin: VillaNetPlugin, drafts: List<VnDraft>) {
    if (drafts.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Your drafts", Modifier.padding(top = 8.dp))
        ClipDraftRows(plugin, drafts)
    }
}

@Composable
private fun ClipDraftRows(plugin: VillaNetPlugin, drafts: List<VnDraft>) {
    val making by plugin.clipMaking.maker.collectAsState()
    val maker = making ?: return
    val api = plugin.api ?: return
    val snap by plugin.snapshot.collectAsState()
    val going by maker.discarding.collectAsState()
    val now = clipNow(plugin, drafts) { MINUTES_EVERY_MS }
    var asked by remember { mutableStateOf<VnDraft?>(null) }
    drafts.forEach { d ->
        key(d.id) {
            DraftRow(
                d, now, VideoStill("draft-${d.id}", api.draftVideoUrl(d.id), refusalPasses = true), busy = d.id in going,
                onOpen = { maker.open(d, clipLength(snap?.clips)) }, onDiscard = { asked = d },
            )
        }
    }
    asked?.let { d -> DiscardDialog(onDismiss = { asked = null }) { asked = null; maker.discard(d) } }
}

@Composable
private fun DraftRow(d: VnDraft, now: Long, picture: Any, busy: Boolean, onOpen: () -> Unit, onDiscard: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().clip(Matty.CardShape).background(c.card).alpha(if (busy) 0.5f else 1f)
            .clickable(enabled = !busy, onClickLabel = "Go on with this draft", onClick = onOpen).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RowThumbShape).background(Color.Black)) {
            AsyncImage(model = picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("From ${streamOf(d.streamer.userId, d.streamer.name)}", color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(draftLine(d, now), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (d.state != DRAFT_PUBLISHING) PillIconButton(Icons.Outlined.DeleteOutline, "Discard this draft", enabled = !busy, onClick = onDiscard)
    }
}

@Composable
private fun DiscardDialog(onDismiss: () -> Unit, onDiscard: () -> Unit) {
    val c = Matty.colors
    MattyDialog("Discard this draft?", onDismiss = onDismiss, icon = Icons.Outlined.DeleteOutline, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = onDiscard) { Text("Discard", color = c.destructive) }
    }) {
        Text("It can't be brought back.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
    }
}

// ---- sharing, and getting to the clips ---------------------------------------------------------------

/**
 * Posts clip [id] in the conversation the reader picked, called [name]. On the session's scope, so
 * closing what it was picked from can't cut it short.
 */
internal fun shareClipTo(api: VillaNetApi, repo: ChatRepository, id: String, channelId: String, name: String) {
    repo.launchAction("Couldn't share the clip") {
        val shared = api.shareClip(id, channelId)
        repo.emitNotice(when {
            !shared.repeat -> "Shared to $name"
            shared.postId.isNotEmpty() && repo.postStillThere(shared.postId) -> "Already shared here a moment ago"
            // The server answers a repeat within a minute with the earlier post, even a deleted one.
            else -> "You shared this clip here less than a minute ago. You can share it again in a minute."
        })
    }
}

/** In the panel: [onAsked] when the editor sends the reader to the clips. */
@Composable
internal fun ClipsAskedFor(plugin: VillaNetPlugin, onAsked: () -> Unit) {
    val making = plugin.clipMaking
    val asked by making.clipsAsked.collectAsState()
    val show by rememberUpdatedState(onAsked)
    DisposableEffect(making) {
        making.panels++
        onDispose { making.panels-- }
    }
    LaunchedEffect(asked) { if (asked != null) show() }
}

// ---- the editor ------------------------------------------------------------------------------------------

/** The clip editor, over whatever is on screen while a clip is being made. */
@Composable
internal fun ClipMakingOverlay(plugin: VillaNetPlugin, host: PluginHost) {
    val making by plugin.clipMaking.maker.collectAsState()
    val maker = making ?: return
    val editing by maker.editing.collectAsState()
    val e = editing ?: return
    key(e) { ClipEditor(plugin, host, maker, e) }
}

/**
 * The preview of a draft: its player, kept to the chosen part, round and round. The player itself
 * goes from the end of the file back to its start, so it never stops there.
 */
@Stable
private class DraftPreview(val player: ExoPlayer, private val e: ClipEditing) {
    var positionMs by mutableLongStateOf(e.positionMs)
    var playing by mutableStateOf(false)
    var failed by mutableStateOf(false)
    /** A handle or the playhead is held: the picture follows the finger. */
    var held by mutableStateOf(false)

    fun seek(ms: Long) {
        positionMs = ms
        player.seekTo(ms)
    }

    @OptIn(UnstableApi::class)
    fun grab() {
        held = true
        // Shows each frame it is asked for before it looks for the next, and is silent meanwhile.
        player.isScrubbingModeEnabled = true
    }

    @OptIn(UnstableApi::class)
    fun letGo(at: Long) {
        player.isScrubbingModeEnabled = false
        held = false
        seek(at)
    }

    fun again() {
        failed = false
        // Told to play first: the stream then goes quiet before the player, preparing, asks for the sound.
        player.play()
        player.prepare()
    }
}

@OptIn(UnstableApi::class)
/**
 * What the preview's player holds in memory. It plays the chosen part over and over, so the last
 * minute of what it has played stays: a part of up to a minute is loaded once. And it loads 15
 * seconds ahead, no further, as most of that would lie behind the part and never be played.
 */
@OptIn(UnstableApi::class)
internal fun draftLoadControl(): LoadControl =
    DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 15_000, 1_000, 2_000).setBackBuffer(60_000, true).build()

@Composable
private fun rememberDraftPreview(plugin: VillaNetPlugin, maker: ClipMaker, e: ClipEditing, draft: VnDraft, api: VillaNetApi): DraftPreview {
    val context = LocalContext.current
    val making = plugin.clipMaking
    val preview = remember(draft.id, api) {
        val url = api.draftVideoUrl(draft.id)
        val container = context.container
        val http = OkHttpDataSource.Factory(container.baseHttp).setDefaultRequestProperties(api.mediaHeaders(url))
        val player = ExoPlayer.Builder(context, renderersFor(context) { container.settings.value.evenVolume })
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(http))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
            .setLoadControl(draftLoadControl())
                setMediaItem(MediaItem.fromUri(url))
                repeatMode = Player.REPEAT_MODE_ONE
                seekTo(e.positionMs)
                prepare()
            }
        DraftPreview(player, e)
    }
    DisposableEffect(preview) {
        val player = preview.player
        val heard = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                preview.playing = playWhenReady
                e.playing = playWhenReady
                when {
                    playWhenReady -> making.quietStream()
                    streamStaysQuiet(reason, player.playbackSuppressionReason) -> making.staySilent()
                    else -> making.soundBack()
                }
            }

            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (!preview.held) preview.positionMs = new.positionMs
            }

            override fun onPlayerError(error: PlaybackException) {
                preview.failed = true
                // It would go on meaning to play: the stream gets its sound back, and the screen may go dark.
                player.pause()
                // The draft may have gone, which the editor then says instead.
                maker.refresh()
            }
        }
        player.addListener(heard)
        if (e.playing) {
            // Before the player asks Android for the sound, which would stop the stream.
            making.quietStream()
            player.play()
            preview.playing = true
        }
        onDispose {
            e.positionMs = player.currentPosition
            player.removeListener(heard)
            // Closed or published during a call: the stream isn't to be heard over it.
            if (streamStaysQuiet(Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST, player.playbackSuppressionReason)) making.staySilent()
            player.release()
            making.soundBack()
        }
    }
    // Kept to the chosen part, whatever has become of it since the last frame.
    LaunchedEffect(preview, preview.playing) {
        while (preview.playing) {
            withFrameMillis { }
            if (preview.held || preview.failed) continue
            val at = preview.player.currentPosition
            val to = previewJump(e.trim, at)
            if (to != null) preview.seek(to) else preview.positionMs = at
        }
    }
    // Left behind for another app, it falls silent, and stays so until it is played again.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { preview.player.pause() }
    return preview
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipEditor(plugin: VillaNetPlugin, host: PluginHost, maker: ClipMaker, e: ClipEditing) {
    val api = plugin.api ?: return
    val c = Matty.colors
    var leaving by rememberSaveable { mutableStateOf(false) }
    var discarding by rememberSaveable { mutableStateOf(false) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    val draft = e.draft
    val trimming = draft != null && (e.step == ClipStep.Ready || e.step == ClipStep.Publishing)
    // Outside the window, which a change of text size builds afresh: the preview plays on.
    val preview = if (draft != null && trimming) rememberDraftPreview(plugin, maker, e, draft, api) else null
    val back = { if (e.step == ClipStep.Ready) leaving = true else maker.close() }
    fun later() {
        val until = draft?.expiresAt?.takeIf { it > 0 }?.let { " until ${timeLabel(it)}" }.orEmpty()
        maker.close()
        host.repo.emitNotice("Your draft is in Clips$until.")
    }

    // Movable, so turning the phone carries the same picture across.
    val shown by rememberUpdatedState(preview)
    val picture = remember(e) {
        movableContentOf { m: Modifier ->
            Box(m.aspectRatio(16f / 9f).clip(VideoShape).background(Color.Black), contentAlignment = Alignment.Center) {
                EditorPicture(api, maker, e, shown)
            }
        }
    }
    val words: @Composable () -> Unit = { EditorWords(plugin, host, maker, e, preview) }
    val buttons: @Composable () -> Unit = {
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (e.step) {
                ClipStep.Ready, ClipStep.Publishing -> {
                    val busy = e.step == ClipStep.Publishing
                    PillButton("Discard", enabled = !busy) { discarding = true }
                    PillButton("Later", enabled = !busy) { later() }
                    PillButton("Publish", primary = true, loading = busy, icon = Icons.Outlined.ContentCut) { maker.publish(e) }
                }
                ClipStep.Published -> {
                    PillButton("Done") { maker.close() }
                    e.clip?.let { clip ->
                        if (clip.canShare) PillButton("Share", icon = Icons.Outlined.Share) { sharing = true }
                        PillButton("Watch it", primary = true, icon = Icons.Outlined.PlayArrow) { maker.close(); plugin.poppedClip.value = clip.id }
                    }
                }
                ClipStep.Failed -> {
                    PillButton("Close") { maker.close() }
                    when (e.trouble?.offer) {
                        ClipOffer.Again, ClipOffer.Drafts -> PillButton("Try again", primary = true) { maker.cutAgain(e) }
                        ClipOffer.YourClips -> PillButton("Your clips", primary = true) { maker.close(); plugin.clipMaking.showClips(host, ClipsAsked.Yours) }
                        ClipOffer.Clips -> PillButton("Open clips", primary = true) { maker.close(); plugin.clipMaking.showClips(host, ClipsAsked.All) }
                        else -> {}
                    }
                }
                ClipStep.Gone -> PillButton("Close") { maker.close() }
                ClipStep.Cutting -> {}
            }
        }
    }

    Dialog(
        onDismissRequest = back,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        val view = LocalView.current
        val dark = c.isDark
        DisposableEffect(view, dark) {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                WindowCompat.getInsetsController(w, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            onDispose {}
        }
        val awake = preview?.playing == true
        DisposableEffect(view, awake) {
            view.keepScreenOn = awake
            onDispose { view.keepScreenOn = false }
        }
        val conf = LocalConfiguration.current
        val side = conf.screenWidthDp > conf.screenHeightDp && conf.screenWidthDp >= 600
        Column(
            Modifier.fillMaxSize().background(c.background).windowInsetsPadding(WindowInsets.safeDrawing).semantics { paneTitle = "New clip" },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill { PillIconButton(Icons.Outlined.Close, "Close", onClick = back) }
                Spacer(Modifier.width(12.dp))
                Text("New clip", color = c.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            }
            if (side) Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                    picture(Modifier.fillMaxWidth())
                    if (preview != null) Trimming(e, preview)
                }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    words()
                    buttons()
                }
            } else Column(
                Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            ) {
                picture(Modifier.fillMaxWidth())
                if (preview != null) Trimming(e, preview)
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    words()
                    buttons()
                }
            }
        }
    }
    // Composed after the editor, so their windows open over it.
    if (leaving && draft != null && e.step == ClipStep.Ready) MattyDialog("Keep this draft?", onDismiss = { leaving = false }, icon = Icons.Outlined.Schedule, actions = {
        TextButton(onClick = { leaving = false }) { Text("Cancel") }
        TextButton(onClick = { leaving = false; maker.discard(draft) }) { Text("Discard", color = c.destructive) }
        TextButton(onClick = { leaving = false; later() }) { Text("Keep") }
    }) {
        Text("It can wait at the top of Clips until ${timeLabel(draft.expiresAt)}, with the name and the part you chose.",
            style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
    }
    if (discarding && draft != null && e.step == ClipStep.Ready) DiscardDialog(onDismiss = { discarding = false }) { discarding = false; maker.discard(draft) }
    val clip = e.clip
    if (sharing && clip != null) ChannelPickerSheet(host.repo, "Share the clip to", onDismiss = { sharing = false }) { id, name ->
        sharing = false
        shareClipTo(api, host.repo, clip.id, id, name)
        maker.close()
    }
}

/** What fills the picture's place: the wait, the preview, the clip that came of it, or why there is none. */
@OptIn(UnstableApi::class)
@Composable
private fun androidx.compose.foundation.layout.BoxScope.EditorPicture(api: VillaNetApi, maker: ClipMaker, e: ClipEditing, preview: DraftPreview?) {
    when (e.step) {
        ClipStep.Cutting -> Column(
            Modifier.padding(20.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LoadingIndicator(Modifier.size(40.dp), color = Color.White)
            Spacer(Modifier.height(10.dp))
            Text(cuttingWords(e.lengthSeconds, e.whose), color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        ClipStep.Failed, ClipStep.Gone -> Box(Modifier.matchParentSize().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            ClipClosed(Icons.Outlined.ContentCut, if (e.step == ClipStep.Gone) "This draft is gone" else "That stream wasn't clipped", e.trouble?.words)
        }
        ClipStep.Published -> e.clip?.let { clip ->
            AsyncImage(model = api.clipPicture(clip.id, clip.thumb), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            GlassBadge(clipTime(clip.durationMs), small = true, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp))
        }
        ClipStep.Ready, ClipStep.Publishing -> if (preview != null) {
            if (preview.failed) ClipClosed(Icons.Outlined.ContentCut, "The draft's video didn't load", "You can still publish it.", "Try again") { preview.again() }
            else {
                AndroidView(
                    factory = { ctx -> android.view.LayoutInflater.from(ctx).inflate(ceo.villa.matty.R.layout.texture_player_view, null) as PlayerView },
                    update = { v ->
                        v.player = preview.player
                        v.useController = false
                        v.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    },
                    onRelease = { v -> v.player = null },
                    modifier = Modifier.fillMaxSize(),
                )
                PlayPauseOverlay(preview.player, e.trim.inMs)
                GlassBadge(trimClock(e.trim, preview.positionMs), small = true, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).clearAndSetSemantics {})
            }
        }
    }
}

/** Under the picture: the track with its handles, how much is chosen, and the two buttons that put a handle where the picture is. */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Trimming(e: ClipEditing, preview: DraftPreview) {
    val c = Matty.colors
    val enabled = e.step == ClipStep.Ready
    // A handle still held as the trimmer goes, or stops taking drags (another finger on Publish), is never heard to be let go of.
    DisposableEffect(preview, enabled) { onDispose { if (preview.held) preview.letGo(preview.positionMs) } }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        ClipTrimmer(
            e.trim, { preview.positionMs }, enabled = enabled,
            onStart = { e.trim = e.trim.startAt(it); preview.seek(e.trim.inMs) },
            // A frame before the end: at the very end the player would show the start again.
            onEnd = { e.trim = e.trim.endAt(it); preview.seek((e.trim.outMs - 50).coerceAtLeast(e.trim.inMs)) },
            onSeek = { preview.seek(it.coerceIn(0, e.trim.durationMs)) },
            onGrab = { preview.grab() },
            onLetGo = { part ->
                preview.letGo(if (part == TrimPart.Position) preview.positionMs else previewAfter(part == TrimPart.Start, e.trim))
            },
        )
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(trimReadout(e.trim), color = c.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { contentDescription = "The clip is ${trimReadout(e.trim)}" })
            PillButton("Start here", enabled = enabled, height = 40.dp, modifier = Modifier.minimumInteractiveComponentSize()) { e.trim = e.trim.startAt(preview.positionMs) }
            PillButton("End here", enabled = enabled, height = 40.dp, modifier = Modifier.minimumInteractiveComponentSize()) { e.trim = e.trim.endAt(preview.positionMs) }
        }
    }
}

/** What there is to read and type: where the draft is from, its name, how publishing goes, and what went wrong. */
@Composable
private fun EditorWords(plugin: VillaNetPlugin, host: PluginHost, maker: ClipMaker, e: ClipEditing, preview: DraftPreview?) {
    val c = Matty.colors
    val draft = e.draft
    val snap by plugin.snapshot.collectAsState()
    when (e.step) {
        ClipStep.Cutting, ClipStep.Ready, ClipStep.Publishing -> {
            OutlinedTextField(
                e.title, { e.title = clipTitleTyped(it) }, label = { Text("Name") }, placeholder = { Text("What happened?") },
                singleLine = true, enabled = e.step != ClipStep.Publishing, shape = Matty.FieldShape,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, focusedLabelColor = c.accent, unfocusedBorderColor = c.rim),
                modifier = Modifier.fillMaxWidth(),
            )
            if (e.step == ClipStep.Cutting) Text("You can close this while it is cut. The draft waits for you in Clips.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            if (draft != null && preview != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(draftFromLine(draft, ::timeLabel), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                draftNotes(draft).forEach { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
                if (snap?.clips?.shareNew == true) Text(SHARES_NEW_CLIP, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            if (e.step == ClipStep.Publishing) Text(
                if (e.slow) "Still working. Longer clips take a moment." else "Publishing ${clipTime(e.trim.lengthMs)} of it.",
                color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            e.trouble?.takeIf { e.step == ClipStep.Ready }?.let { t -> TroubleCard(plugin, host, maker, t) }
        }
        ClipStep.Published -> e.clip?.let { clip ->
            Text(publishedWords(clip, clip.expiresAt.takeIf { it > 0 }?.let { dateLabel(it) }), color = c.title, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        // Three drafts are the most there can be: here they are, to go on with or let go.
        ClipStep.Failed -> if (e.trouble?.offer == ClipOffer.Drafts) {
            val drafts = clipDraftsNow(plugin)
            if (drafts.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Your drafts")
                ClipDraftRows(plugin, drafts)
            }
        }
        ClipStep.Gone -> {}
    }
}

/** Why it wasn't published, above the buttons to try again with; and the way to the clips when one of them has to go first. */
@Composable
private fun TroubleCard(plugin: VillaNetPlugin, host: PluginHost, maker: ClipMaker, t: ClipTrouble) {
    val c = Matty.colors
    Column(
        Modifier.fillMaxWidth().clip(Matty.CardShape).background(c.card).padding(14.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(t.words, color = c.error, style = MaterialTheme.typography.bodyMedium)
        val which = when (t.offer) { ClipOffer.YourClips -> ClipsAsked.Yours; ClipOffer.Clips -> ClipsAsked.All; else -> null }
        if (which != null) PillButton(if (which == ClipsAsked.Yours) "Your clips" else "Open clips", height = 40.dp, modifier = Modifier.minimumInteractiveComponentSize()) {
            // The draft waits in the list the reader is sent to.
            maker.close()
            plugin.clipMaking.showClips(host, which)
        }
    }
}
