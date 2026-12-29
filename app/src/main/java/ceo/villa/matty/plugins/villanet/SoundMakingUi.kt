package ceo.villa.matty.plugins.villanet

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.Pill
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.picker.ExpressionPicker
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/** Under what [SoundPlayer] plays the sound being made. */
private const val DRAFT_KEY = "draft"

/** Draws the screen for a new sound while one is being made. Composed after the soundboard's sheet, so that it opens over it. */
@Composable
internal fun SoundMakingOverlay(plugin: VillaNetPlugin, host: PluginHost, maker: SoundMaker) {
    val draft by maker.draft.collectAsState()
    draft?.let { SoundMakingScreen(plugin, host, maker, it) }
}

@Composable
private fun SoundMakingScreen(plugin: VillaNetPlugin, host: PluginHost, maker: SoundMaker, d: SoundDraft) {
    val c = Matty.colors
    val ctx = LocalContext.current
    val sounds = plugin.sounds
    val scope = rememberCoroutineScope()
    var leaving by rememberSaveable { mutableStateOf(false) }
    var pickEmoji by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch { maker.read(SoundFrom.Picked(uri.toString(), pickedName(ctx, uri))) }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) maker.record() else maker.trouble("Matty may not use the microphone. Allow it in Android's settings for Matty to record.")
    }
    DisposableEffect(maker) { onDispose { sounds.stopListening() } }

    fun close() { sounds.stopListening(); maker.close() }
    /** Out of a sound that is there already: asked first, since it would be lost. */
    fun leave() { if (d.step == MakingStep.Shape && !d.sending) leaving = true else close() }
    val back = {
        when {
            d.step == MakingStep.Shape && !d.busy -> leaving = true
            d.sending -> close()
            maker.back() -> sounds.stopListening()
            else -> close()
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
        DisposableEffect(view, d.recording) {
            view.keepScreenOn = d.recording
            onDispose { view.keepScreenOn = false }
        }
        Column(
            Modifier.fillMaxSize().background(c.background).windowInsetsPadding(WindowInsets.safeDrawing).semantics { paneTitle = "New sound" },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val within = d.step == MakingStep.Clips || d.step == MakingStep.Record || d.step == MakingStep.Open
                Pill {
                    if (within) PillIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = back)
                    else PillIconButton(Icons.Outlined.Close, "Close", onClick = ::leave)
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    when (d.step) {
                        MakingStep.Clips -> "From a clip"
                        MakingStep.Record -> "Record"
                        else -> "New sound"
                    },
                    color = c.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() },
                )
            }
            when (d.step) {
                MakingStep.Choose -> ChooseSource(
                    d, clips = plugin.snapshot.collectAsState().value?.clips != null,
                    onFile = {
                        runCatching { pick.launch(arrayOf("audio/*", "video/*", "application/ogg")) }.onFailure { maker.trouble("This phone has no app to pick a file with.") }
                    },
                    onRecord = maker::toRecord, onClips = maker::toClips,
                )
                MakingStep.Clips -> ClipSources(plugin, host, d) { clip -> maker.read(SoundFrom.OfClip(clip.id, clip.title.ifBlank { streamOf(clip.streamer.userId, clip.streamer.name) })) }
                MakingStep.Record -> {
                    val heard = heardInCall(plugin, always = true)
                    RecordStep(d, heard, onStart = {
                        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) maker.record()
                        else runCatching { askMic.launch(Manifest.permission.RECORD_AUDIO) }
                    }, onStop = maker::stopRecording)
                }
                MakingStep.Open -> Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Reading ${d.label.ifBlank { "the file" }}", color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    LinearProgressIndicator(progress = { d.progress }, Modifier.fillMaxWidth(), color = c.accent, trackColor = c.selected)
                }
                MakingStep.Shape -> ShapeStep(plugin, maker, d, onEmoji = { pickEmoji = true })
            }
        }
    }
    // Composed after the screen, so that their windows open over it.
    if (pickEmoji) ExpressionPicker(false, false, { name -> maker.withEmoji(pickedSoundEmoji(host.repo, name)); pickEmoji = false }, null) { pickEmoji = false }
    if (leaving && d.step == MakingStep.Shape && !d.sending) ConfirmDialog(
        "Discard this sound?", "It hasn't been added to the soundboard yet.", "Discard", onDismiss = { leaving = false },
    ) { leaving = false; close() }
}

/** The emoji [name] picked for a sound: the server's own when it isn't one everybody has. */
internal fun pickedSoundEmoji(repo: ChatRepository, name: String): VnSoundEmoji = soundEmojiOf(name, custom = !EmojiStore.isKnown(name) && name in repo.customEmojis.value)

/**
 * Whether the reader's channel may hear what sounds here through their microphone: they are in voice
 * from this phone and not muted, and it comes out of a speaker ([always]: whatever it comes out of,
 * for what they say themselves).
 */
@Composable
private fun heardInCall(plugin: VillaNetPlugin, always: Boolean = false): Boolean {
    val voice = plugin.voice
    val status by voice.state.collectAsState()
    val muted by voice.muted.collectAsState()
    val output by voice.output.collectAsState()
    return status.inCall && !muted && (always || output?.private != true)
}

@Composable
private fun Trouble(words: String?) {
    if (words != null) Text(words, color = Matty.colors.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun ChooseSource(d: SoundDraft, clips: Boolean, onFile: () -> Unit, onRecord: () -> Unit, onClips: () -> Unit) {
    if (d.canMake == null) return CenteredLoading()
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!d.canMake) {
            Trouble(NO_ENCODER_WORDS)
            return@Column
        }
        Trouble(d.trouble)
        MattyCard(Modifier.fillMaxWidth()) {
            ActionRow(Icons.Outlined.AudioFile, "Audio or video file", "Choose up to ${soundSeconds(d.maxMs)} of it", onClick = onFile)
            ActionRow(Icons.Outlined.Mic, "Record", "With this phone's microphone", onClick = onRecord)
            if (clips) ActionRow(Icons.Outlined.ContentCut, "From a clip", "Cut it from one of the server's clips", onClick = onClips)
        }
        Text("Everybody in voice can play a sound once it is on the board.", color = Matty.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

/** Past this many clips there is a search over them. */
private const val CLIPS_SEARCHED = 6

@Composable
private fun ClipSources(plugin: VillaNetPlugin, host: PluginHost, d: SoundDraft, onPick: (VnClip) -> Unit) {
    val c = Matty.colors
    val api = plugin.api ?: return
    val held by plugin.clipList.collectAsState()
    DisposableEffect(plugin) { plugin.clipsShown(true); onDispose { plugin.clipsShown(false) } }
    val all = held.clips
    val failed = held.error
    var query by rememberSaveable { mutableStateOf("") }
    val now = rememberMinuteClock(plugin)
    when {
        all == null && failed != null -> EmptyState(Icons.Outlined.ContentCut, "Clips aren't loading", host.repo.failureText("Couldn't load clips", failed)) { PillButton("Try again") { plugin.reloadClips() } }
        all == null -> CenteredLoading()
        all.isEmpty() -> EmptyState(Icons.Outlined.ContentCut, "No clips yet", "The best moments people clip from the streams land here.")
        else -> {
            val words = query.trim()
            val found = remember(all, words) { all.filter { words.isEmpty() || it.title.contains(words, ignoreCase = true) || it.streamer.name.contains(words, ignoreCase = true) } }
            if (all.size > CLIPS_SEARCHED) SearchBox(query, "Search clips", Modifier.widthIn(max = 640.dp)) { query = it }
            Box(Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp)) { Trouble(d.trouble) }
            if (found.isEmpty()) Text("No clip matches.", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            else androidx.compose.foundation.lazy.LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                items(found.size, key = { found[it].id }) { i ->
                    val clip = found[i]
                    val title = clip.title.ifBlank { "Untitled clip" }
                    val line = "${streamOf(clip.streamer.userId, clip.streamer.name)} · ${agoWords(clip.createdAt, now)}"
                    Row(
                        Modifier.fillMaxWidth().clickable(onClickLabel = "Cut a sound from it") { onPick(clip) }.padding(horizontal = 16.dp, vertical = 8.dp)
                            .semantics(mergeDescendants = true) { contentDescription = "$title, $line, ${lengthWords(clip.durationMs / 1000)}" },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(96.dp).aspectRatio(16f / 9f).clip(Matty.RowShape).background(c.pill)) {
                            AsyncImage(api.clipPicture(clip.id, clip.thumb), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).clearAndSetSemantics {}) {
                            Text(title, color = c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$line · ${clipTime(clip.durationMs)}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordStep(d: SoundDraft, heard: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
    val c = Matty.colors
    // The microphone hands over a twentieth of a second at a time: the line runs on evenly between two of them.
    val far by animateFloatAsState(d.recordedMs / d.maxMs.toFloat(), tween(50, easing = LinearEasing), label = "recorded")
    Column(
        Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
            if (d.recording) Box(Modifier.size(112.dp).scale(1f + 0.18f * d.level.coerceIn(0f, 1f)).background(c.dnd.copy(alpha = 0.25f), CircleShape))
            Box(Modifier.size(96.dp).background(if (d.recording) c.dnd else c.pill, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Mic, null, tint = if (d.recording) c.onStatus else c.icon, modifier = Modifier.size(44.dp))
            }
        }
        Text(
            if (d.recording) "${soundSeconds(d.recordedMs)} of ${soundSeconds(d.maxMs)}" else "Up to ${soundSeconds(d.maxMs)}",
            color = c.title, style = MaterialTheme.typography.titleMedium,
        )
        if (d.recording) LinearProgressIndicator(progress = { far }, Modifier.fillMaxWidth().clearAndSetSemantics {}, color = c.dnd, trackColor = c.selected)
        if (heard) Text("You're in voice and not muted, so your channel hears you while you record.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        Trouble(d.trouble)
        if (d.recording) PillButton("Stop", icon = Icons.Filled.Stop, primary = true, onClick = onStop)
        else PillButton("Start recording", icon = Icons.Filled.Mic, primary = true, onClick = onStart)
    }
}

/** The part to keep, what it sounds like, its name and its emoji. */
@Composable
private fun ShapeStep(plugin: VillaNetPlugin, maker: SoundMaker, d: SoundDraft, onEmoji: () -> Unit) {
    val source = d.source ?: return
    val trim = d.trim ?: return
    val sounds = plugin.sounds
    val scope = rememberCoroutineScope()
    val playing by sounds.player.playing.collectAsState()
    val mine = playing?.key == DRAFT_KEY
    var readying by remember { mutableStateOf(false) }
    var at by remember { mutableLongStateOf(0) }
    LaunchedEffect(mine) { while (mine) withFrameNanos { at = sounds.player.positionMs(it) } }
    val heard = heardInCall(plugin)
    fun listen() {
        if (mine) return sounds.stopListening()
        if (readying) return
        readying = true
        scope.launch {
            try {
                val even = maker.preview() ?: return@launch
                if (!sounds.hear(DRAFT_KEY, even)) maker.trouble("Couldn't play it. Another app may be holding the speaker.")
            } finally {
                readying = false
            }
        }
    }
    val viewFrom = d.viewStart
    val viewTo = minOf(source.durationMs, d.viewStart + TRIM_VIEW_MS)
    val bars = remember(source, viewFrom) { waveBars(source, viewFrom, viewTo) }
    val whole = remember(source) { if (source.durationMs > TRIM_VIEW_MS) overviewBars(source) else null }
    val cut: @Composable () -> Unit = {
        ShapeTrim(
            d.label, trim, bars, whole, viewFrom, viewTo, source.cutShort, enabled = !d.busy, playing = mine, readying = readying, heard = heard,
            playhead = { if (mine) trim.inMs + at else null },
            onStart = maker::start, onEnd = maker::end, onSlide = maker::slideTo, onMove = maker::moveTo,
            onGrab = { sounds.stopListening() }, onLetGo = maker::follow, onListen = ::listen,
        )
    }
    val words: @Composable () -> Unit = { ShapeWords(d, maker::named, onEmoji) { sounds.stopListening(); maker.add() } }
    val conf = LocalConfiguration.current
    if (conf.screenWidthDp > conf.screenHeightDp && conf.screenWidthDp >= 600) Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { cut() }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { words() }
    } else Column(
        Modifier.widthIn(max = 640.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column { cut() }
        words()
    }
}

@Composable
private fun ShapeTrim(
    label: String, trim: SoundTrim, bars: FloatArray, whole: FloatArray?, viewFrom: Long, viewTo: Long, cutShort: Boolean,
    enabled: Boolean, playing: Boolean, readying: Boolean, heard: Boolean, playhead: () -> Long?,
    onStart: (Long) -> Unit, onEnd: (Long) -> Unit, onSlide: (Long) -> Unit, onMove: (Long) -> Unit, onGrab: () -> Unit, onLetGo: () -> Unit, onListen: () -> Unit,
) {
    val c = Matty.colors
    if (label.isNotBlank()) Text(label, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 8.dp))
    if (whole != null) {
        SoundOverview(whole, trim, viewFrom, viewTo, enabled, onMove, onGrab)
        Spacer(Modifier.height(8.dp))
    }
    SoundTrimmer(bars, trim, viewFrom, viewTo, playhead, enabled, onStart, onEnd, onSlide, onGrab, onLetGo)
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        PillButton(if (playing) "Stop" else "Listen", icon = if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow, loading = readying, enabled = enabled, onClick = onListen)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(soundSeconds(trim.ms), color = c.title, style = MaterialTheme.typography.titleMedium)
            Text("${soundSeconds(trim.inMs)} to ${soundSeconds(trim.outMs)}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
    val notes = listOfNotNull(
        "Only you hear this, evened out as it will be on the board.",
        "You're in voice and not muted, so your channel may hear it through your microphone.".takeIf { heard },
        "The file is longer than ${lengthWords(SOURCE_MOST_MS / 1000)}. Only its start is here.".takeIf { cutShort },
    )
    notes.forEach { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
}

@Composable
private fun ShapeWords(d: SoundDraft, onName: (String) -> Unit, onEmoji: () -> Unit, onAdd: () -> Unit) {
    val c = Matty.colors
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.padding(top = 8.dp).size(56.dp).clip(RoundedCornerShape(16.dp)).background(c.pill)
                    .clickable(enabled = !d.busy, onClickLabel = "Pick another", onClick = onEmoji).semantics { contentDescription = "Emoji: ${d.emoji.name}" },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.clearAndSetSemantics {}) { SoundGlyph(d.emoji, 32.dp) } }
            OutlinedTextField(
                d.name, onName, label = { Text("Name") }, singleLine = true, enabled = !d.busy, shape = Matty.FieldShape,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                supportingText = { Text("${d.name.codePointCount(0, d.name.length)} of ${d.nameMost}") },
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, focusedLabelColor = c.accent, unfocusedBorderColor = c.rim),
                modifier = Modifier.weight(1f).padding(top = 18.dp),
            )
        }
        Trouble(d.trouble)
        PillButton(
            if (d.making) "Making it" else if (d.sending) "Adding it" else "Add to the soundboard",
            Modifier.fillMaxWidth().heightIn(min = 48.dp), primary = true, enabled = d.busy || d.ready, loading = d.busy, onClick = onAdd,
        )
    }
}
