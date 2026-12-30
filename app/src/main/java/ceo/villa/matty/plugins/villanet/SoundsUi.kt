package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Hearing
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ceo.villa.matty.container
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.chat.EmojiGlyph
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.WordsDialog
import ceo.villa.matty.ui.components.rememberSheetScrolling
import ceo.villa.matty.ui.picker.ExpressionPicker
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

// ---- where it opens ----------------------------------------------------------------------------

/** Whether the reader has the soundboard now ([soundboardOffered]). */
@Composable
internal fun soundboardOffered(plugin: VillaNetPlugin): Boolean {
    val access by plugin.access.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val status by plugin.voice.state.collectAsState()
    return soundboardOffered(access, snap, plugin.repo?.myId.orEmpty(), status.inCall)
}

/** The voice screen's way to the soundboard, at the end of its top; nothing while the server has none. */
@Composable
internal fun SoundboardIcon(plugin: VillaNetPlugin) {
    if (!soundboardOffered(plugin)) return
    ceo.villa.matty.ui.components.Pill(Modifier.padding(start = 10.dp)) { PillIconButton(Icons.Outlined.MusicNote, "Soundboard") { plugin.sounds.sheet.value = true } }
}

/** The Live tab's way to it, beside "In voice", for a reader who is in voice from any device. */
@Composable
internal fun SoundboardButton(plugin: VillaNetPlugin, modifier: Modifier = Modifier) {
    if (soundboardOffered(plugin)) PillButton("Soundboard", modifier, icon = Icons.Outlined.MusicNote, height = 40.dp) { plugin.sounds.sheet.value = true }
}

/** The soundboard's sheets, over whatever is on screen: the board, the system admins' list, and the screen a sound is made on. */
@Composable
internal fun SoundsOverlay(plugin: VillaNetPlugin, host: PluginHost) {
    val sounds = plugin.sounds
    val desk by sounds.desk.collectAsState()
    val maker by sounds.maker.collectAsState()
    val open by sounds.sheet.collectAsState()
    val admin by sounds.adminSheet.collectAsState()
    val me by host.repo.me.collectAsState()
    // Like the other admin pages, it closes for a reader who is no longer a system admin.
    LaunchedEffect(me?.isSystemAdmin) { if (me?.isSystemAdmin == false) sounds.adminSheet.value = false }
    desk?.let { d -> if (open) SoundboardSheet(plugin, host, d) { sounds.sheet.value = false } }
    if (admin && me?.isSystemAdmin != false) AdminSoundsSheet(plugin, host) { sounds.adminSheet.value = false }
    maker?.let { SoundMakingOverlay(plugin, host, it) }
    DisposableEffect(Unit) { onDispose { sounds.stopListening() } }
}

// ---- the board ---------------------------------------------------------------------------------

/**
 * What the board is doing now, kept up to date by the clock for as long as something on it runs out
 * by itself. It is told again when a word or a tile changes; how far a bar has run between two of
 * those is [everyFrame]'s, so that the sheet isn't made again for it.
 */
@Composable
private fun phaseNow(s: BoardShown, now: () -> Long): BoardPhase {
    var at by remember(s.board, s.waits, s.ahead) { mutableLongStateOf(now()) }
    LaunchedEffect(s.board, s.waits, s.ahead) {
        while (true) {
            at = now()
            delay((nextChangeAt(s.waits, at + s.ahead) ?: break) - at - s.ahead)
        }
    }
    return s.phaseAt(at)
}

/** [share], asked again for every frame while it is on screen. To be read where it is drawn, so that nothing else is done for it. */
@Composable
private fun everyFrame(share: () -> Float): FloatState {
    val latest by rememberUpdatedState(share)
    val shown = remember { mutableFloatStateOf(share()) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { shown.floatValue = latest() } }
    return shown
}

/** As much as [share] says of what it is on in [color], from where a line of text starts. */
private fun Modifier.filled(color: Color, round: Boolean = false, share: () -> Float): Modifier = drawBehind {
    val wide = size.width * share()
    if (wide <= 0f) return@drawBehind
    val from = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - wide else 0f, 0f)
    drawRoundRect(color, from, Size(wide, size.height), if (round) CornerRadius(size.height / 2) else CornerRadius.Zero)
}

@Composable
private fun SoundboardSheet(plugin: VillaNetPlugin, host: PluginHost, desk: SoundDesk, onDismiss: () -> Unit) {
    val sounds = plugin.sounds
    val s by desk.shown.collectAsState()
    val me by host.repo.me.collectAsState()
    val name = plugin.displayName()
    var menuOf by rememberSaveable { mutableStateOf<String?>(null) }
    var wiping by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(desk) {
        desk.opened()
        onDispose { desk.closed(); sounds.stopListening() }
    }
    val haptics = LocalHapticFeedback.current
    val settings by LocalContext.current.container.settings.state.collectAsState()
    val voice = plugin.voice
    val status by voice.state.collectAsState()
    val muted by voice.muted.collectAsState()
    val deafened by voice.deafened.collectAsState()
    val c = Matty.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.card,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Soundboard(
            s, phaseNow(s, sounds::now), { s.phaseAt(sounds.now()) }, name, admin = me?.isSystemAdmin == true,
            onPlay = { sound ->
                if (settings.haptics) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                sounds.stopListening()
                desk.play(sound.id)
            },
            onMenu = { menuOf = it.id },
            onAdd = {
                val trouble = addTrouble(s.board, name)
                if (trouble != null) desk.say(trouble)
                else s.board?.limits.let { l -> sounds.maker.value?.open(l?.maxMs ?: SOUND_MAX_MS, l?.name ?: SOUND_NAME_MOST) }
            },
            onAgain = desk::read,
            onDeleteAll = { wiping = true },
            onAdmin = { sounds.adminSheet.value = true },
            // Only what this phone can undo: being muted in another client is undone there.
            fix = when {
                !status.inCall -> null
                deafened -> "Undeafen" to { voice.setDeafened(false) }
                muted -> "Unmute" to { voice.setMuted(false) }
                else -> null
            },
        )
    }
    val chosen = s.sounds.firstOrNull { it.id == menuOf }
    if (chosen != null) SoundMenu(plugin, host, desk, chosen, mayChange = mayChangeOwn(s.board), admin = me?.isSystemAdmin == true) { menuOf = null }
    if (wiping) DeleteAllDialog(onDismiss = { wiping = false }) { wiping = false; desk.removeAll() }
}

/** The soundboard, whatever it stands at: loading, a list, an empty one, or why it isn't here. [phase] is what it is doing, and [live] the same at this very moment, for what moves. */
@Composable
private fun Soundboard(
    s: BoardShown, phase: BoardPhase, live: () -> BoardPhase, name: String, admin: Boolean,
    onPlay: (VnSound) -> Unit, onMenu: (VnSound) -> Unit, onAdd: () -> Unit, onAgain: () -> Unit, onDeleteAll: () -> Unit, onAdmin: () -> Unit,
    fix: Pair<String, () -> Unit>?,
) {
    val c = Matty.colors
    var query by rememberSaveable { mutableStateOf("") }
    val board = s.board
    val searched = s.sounds.size >= SEARCH_FROM
    val found = remember(s.sounds, query, searched) { if (searched) soundsFound(s.sounds, query) else s.sounds }
    val grid = rememberLazyGridState()
    val scrolling = rememberSheetScrolling { grid.canScrollForward || grid.canScrollBackward }
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Soundboard", color = c.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                // A space while there is nothing to say, so that nothing moves when there is.
                val note = if (board == null || s.sounds.isEmpty() && phase == BoardPhase.Ready) "" else boardNote(phase, board.voice.channel)
                Text(note.ifEmpty { "\u00a0" }, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = if (note.isEmpty()) Modifier.clearAndSetSemantics {} else Modifier)
            }
            // Somebody muted may still add one, the first one too. Out of voice or blocked, the page says why below.
            if (board?.sounds != null && !board.blocked) PillButton("Add", icon = Icons.Outlined.Add, onClick = onAdd)
        }
        OthersLine(playing = phase is BoardPhase.Busy, live)
        s.said?.let { said ->
            Text(said, color = c.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(Matty.RowShape).background(c.pill).padding(horizontal = 14.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (phase is BoardPhase.Off && board != null) MattyCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), color = c.pill) {
            Text(soundWhyWords(phase.why, name, board.voice.channel), color = c.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (fix != null && (phase.why == WHY_MUTED || phase.why == WHY_DEAFENED)) {
                Spacer(Modifier.height(10.dp))
                PillButton(fix.first, onClick = fix.second)
            }
        }
        // The board is here, but asking for it again failed: what is shown may be old.
        if (s.trouble != null && board != null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.trouble, color = c.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            PillButton("Try again", height = 40.dp, onClick = onAgain)
        }
        if (searched) SearchBox(query, "Search sounds") { query = it }
        when {
            board == null && s.trouble != null -> LoadFailed(Icons.Outlined.MusicNote, s.trouble, onAgain)
            board == null -> CenteredLoading()
            s.sounds.isNotEmpty() || board.sounds == null -> {}
            unreadable(board) -> EmptyState(Icons.Outlined.MusicNote, "The sounds aren't here", UNREADABLE_BOARD)
            else -> EmptyState(
                Icons.Outlined.MusicNote, "No sounds yet",
                if (board.blocked) "Nobody has added one." else "Add the first one: a few seconds from a file, your microphone or a clip.",
            )
        }
        if (board != null) LazyVerticalGrid(
            GridCells.Adaptive(100.dp * scale), Modifier.weight(1f, fill = false).nestedScroll(scrolling.connection), grid,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), overscrollEffect = scrolling.overscroll,
        ) {
            items(found, key = { it.id }) { sound ->
                SoundTile(
                    sound, phase, live, pressed = s.pressed == sound.id, busy = sound.id in s.busy, waiting = s.pressed != null, menu = sound.mine || admin,
                    onPlay = { onPlay(sound) }, onMenu = { onMenu(sound) }, modifier = Modifier.animateItem(),
                )
            }
            if (found.isEmpty() && s.sounds.isNotEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                Text("No sound matches.", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
            }
            item(key = "end", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 8.dp)) {
                    val mine = s.sounds.count { it.mine }
                    if (mine > 0) Text(yoursLine(mine, board.limits), color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    if (mine > 0) ActionRow(Icons.Outlined.DeleteOutline, "Delete all my sounds", tint = c.destructive, onClick = onDeleteAll)
                    if (admin) ActionRow(Icons.Outlined.AdminPanelSettings, "Manage everybody's sounds", "For system admins", onClick = onAdmin)
                }
            }
        }
    }
}

/** How many of the board's places are the reader's. */
internal fun yoursLine(mine: Int, limits: VnSoundLimits?): String =
    if (limits == null || limits.perPerson <= 0) "You have ${soundCount(mine)} here." else "You have ${soundCount(mine)} here, of ${limits.perPerson} at most."

/**
 * A thin line under the title that empties while somebody else's sound plays. The reader's own sound and
 * their wait after it are on its tile. The words beside it say the same, so a screen reader skips it.
 */
@Composable
private fun OthersLine(playing: Boolean, live: () -> BoardPhase) {
    val c = Matty.colors
    val line = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().height(3.dp).clearAndSetSemantics {}
    // The same height without a line in it, so that nothing below moves.
    if (!playing) return Spacer(line)
    val left = everyFrame { othersLeft(live()) }
    Box(line.clip(CircleShape).background(c.selected).filled(c.accent, round = true) { left.floatValue })
}

/** One sound of the board: its emoji, its name and how long it is. A tap plays it; the dots, or holding it, open what else can be done with it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SoundTile(
    sound: VnSound, phase: BoardPhase, live: () -> BoardPhase, pressed: Boolean, busy: Boolean, waiting: Boolean, menu: Boolean,
    onPlay: () -> Unit, onMenu: () -> Unit, modifier: Modifier = Modifier,
) {
    val c = Matty.colors
    val playing = (phase as? BoardPhase.Playing)?.id == sound.id
    val waited = (phase as? BoardPhase.Cooldown)?.id == sound.id
    val free = phase == BoardPhase.Ready && !waiting && !busy
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(c.pill)) {
        if (playing || waited) {
            val bar = everyFrame { barOf(live()) }
            // Grey at once: the wait starts full also where the sound was stopped early, which would look like it playing out.
            val color = if (playing) c.accent else c.textSecondary
            Box(Modifier.matchParentSize().filled(color.copy(alpha = 0.28f)) { bar.floatValue })
        }
        Column(
            // Held, it opens the menu even while nothing can be played.
            Modifier.fillMaxWidth().heightIn(min = 104.dp)
                .combinedClickable(
                    onClickLabel = "Play", role = Role.Button, onLongClickLabel = if (menu) "More for ${sound.name}" else null,
                    onLongClick = if (menu) onMenu else null, onClick = { if (free) onPlay() },
                )
                .semantics {
                    contentDescription = soundTileWords(sound)
                    // Not marked as disabled, which would take the menu of a held tile away with it.
                    if (playing) stateDescription = "Playing" else if (!free) stateDescription = "Can't be played now"
                }
                .padding(horizontal = 6.dp, vertical = 10.dp)
                .alpha(if (free || playing || waited || pressed) 1f else 0.45f),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Column(Modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) { SoundGlyph(sound.emoji, 32.dp) }
                Spacer(Modifier.height(4.dp))
                Text(sound.name, color = c.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text(soundSeconds(sound.ms), color = c.textSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (sound.mine) PillIconButton(Icons.Outlined.MoreHoriz, "Change ${sound.name}", Modifier.align(Alignment.TopEnd), tint = c.textSecondary, enabled = !busy, onClick = onMenu)
    }
}

/** A sound's emoji: the server's own by its picture, any other as this phone draws it. */
@Composable
internal fun SoundGlyph(emoji: VnSoundEmoji, size: Dp, modifier: Modifier = Modifier) {
    val repo = ceo.villa.matty.ui.LocalRepo.current
    if (emoji.kind == "custom" && emoji.id.isNotEmpty()) AsyncImage(repo.client.customEmojiUrl(emoji.id), null, modifier.size(size))
    else EmojiGlyph(emoji.name, size, modifier)
}

// ---- one sound ---------------------------------------------------------------------------------

/** What can be done with [sound]: the reader's own are theirs to hear, change and delete, and a system admin may take any away. */
@Composable
private fun SoundMenu(plugin: VillaNetPlugin, host: PluginHost, desk: SoundDesk, sound: VnSound, mayChange: Boolean, admin: Boolean, onDismiss: () -> Unit) {
    val c = Matty.colors
    val sounds = plugin.sounds
    val board by desk.shown.collectAsState()
    var renaming by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    val playing by sounds.player.playing.collectAsState()
    val fetching by sounds.fetching.collectAsState()
    val key = "sound:${sound.id}"
    val hearing = playing?.key == key
    DisposableEffect(Unit) { onDispose { sounds.stopListening() } }
    val off = "Join a voice channel to change it.".takeIf { !mayChange }
    RowsSheet(sound.name, "${soundSeconds(sound.ms)} · ${if (sound.mine) "yours" else "added by ${sound.owner}"}", onDismiss) {
        trouble?.let { Text(it, color = c.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
        ActionRow(
            if (hearing) Icons.Filled.Stop else Icons.Outlined.Hearing, if (hearing) "Stop" else if (fetching == key) "Getting it" else "Listen", "Only you hear it",
        ) {
            trouble = null
            sounds.listen(key, { a -> if (sound.mine) a.mySoundPackets(sound.id) else a.adminSoundPackets(sound.id) }) { trouble = it }
        }
        if (sound.mine) {
            ActionRow(Icons.Outlined.DriveFileRenameOutline, "Rename", off, enabled = mayChange) { renaming = true }
            ActionRow(Icons.Outlined.AddReaction, "Change the emoji", off, enabled = mayChange) { picking = true }
        }
        ActionRow(Icons.Outlined.DeleteOutline, if (sound.mine) "Delete" else "Delete ${sound.owner}'s sound", tint = c.destructive) { deleting = true }
    }
    if (renaming) {
        val most = board.board?.limits?.name?.takeIf { it > 0 } ?: SOUND_NAME_MOST
        WordsDialog(
            "Rename the sound", "Name", "Save", initial = sound.name, icon = Icons.Outlined.DriveFileRenameOutline, max = most,
            problem = { typed -> if (soundNameOk(typed, most) && soundNameTyped(typed.trim(), most) == typed.trim()) null else "A name has 1 to $most characters, on one line." },
            onDismiss = { renaming = false },
        ) { typed ->
            val new = typed.trim()
            (if (new == sound.name) null else desk.rename(sound.id, new)).also { if (it == null) { renaming = false; onDismiss() } }
        }
    }
    if (picking) ExpressionPicker(false, false, { name -> desk.setEmoji(sound.id, pickedSoundEmoji(host.repo, name)); picking = false; onDismiss() }, null) { picking = false }
    if (deleting) ConfirmDialog("Delete “${sound.name}”?", "It goes from the soundboard for everybody.", "Delete", Icons.Outlined.DeleteOutline, onDismiss = { deleting = false }) {
        deleting = false
        onDismiss()
        if (sound.mine) desk.remove(sound.id)
        else plugin.doing("Couldn't delete the sound") { api, _ ->
            api.adminRemoveSound(sound.id)
            desk.tell("Deleted “${sound.name}”.")
            desk.read()
        }
    }
}

@Composable
internal fun DeleteAllDialog(onDismiss: () -> Unit, onDelete: () -> Unit) = ConfirmDialog(
    "Delete all your sounds?", "Every sound you added goes from the soundboard for everybody. You can't get them back.", "Delete all", Icons.Outlined.DeleteOutline,
    onDismiss = onDismiss, onConfirm = onDelete,
)

// ---- the reader's own page ---------------------------------------------------------------------

/** On [YouScreen]: the sounds the reader added to the soundboard, and a way to take them all away. */
@Composable
internal fun YouSoundsSection(plugin: VillaNetPlugin, host: PluginHost) {
    val access by plugin.access.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    val me by host.repo.me.collectAsState()
    val desk by plugin.sounds.desk.collectAsState()
    val board by (desk?.shown ?: return).collectAsState()
    val admin = me?.isSystemAdmin == true
    val offered = soundboardOffered(plugin)
    var count by remember(desk) { mutableStateOf<Int?>(null) }
    var failed by remember(desk) { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var wiping by rememberSaveable { mutableStateOf(false) }
    // Read again when the board changed while this page was open: a sound may have been added or deleted from here.
    val version = snap?.soundboard?.v
    val mineShown = board.sounds.count { it.mine }
    LaunchedEffect(desk, tries, version, mineShown, access != null, outdated) {
        if (access == null || outdated != null) return@LaunchedEffect
        failed = plugin.trying("Couldn't load your sounds") { count = it.takebacks().sounds }
    }
    if (outdated != null) return
    val n = count
    // Somebody with no sounds, on a server with no soundboard, has nothing to read here.
    if ((n == null || n == 0) && version == null && !admin) return
    YouSounds(
        n, failed, offered, on = version != null, linked = access?.linked == true, admin = admin,
        onOpen = { plugin.sounds.sheet.value = true }, onAgain = { tries++ }, onDeleteAll = { wiping = true }, onAdmin = { plugin.sounds.adminSheet.value = true },
    )
    if (wiping) DeleteAllDialog(onDismiss = { wiping = false }) { wiping = false; desk?.removeAll { tries++ } }
}

@Composable
private fun YouSounds(
    count: Int?, failed: String?, offered: Boolean, on: Boolean, linked: Boolean, admin: Boolean,
    onOpen: () -> Unit, onAgain: () -> Unit, onDeleteAll: () -> Unit, onAdmin: () -> Unit,
) {
    val c = Matty.colors
    SectionLabel("Soundboard")
    MattyCard(Modifier.fillMaxWidth()) {
        when {
            count != null -> {
                Text(if (count == 0) "You haven't added any sounds." else "You have ${soundCount(count)} on the soundboard.", color = c.text, style = MaterialTheme.typography.bodyLarge)
                val how = when {
                    !on || offered -> null
                    !linked -> "Link your stream to play and add sounds."
                    else -> "Join a voice channel to play and add sounds."
                }
                if (how != null) Text(how, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
            failed != null -> {
                Text(failed, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
                PillButton("Try again", onClick = onAgain)
            }
            else -> CenteredLoading()
        }
        if (offered) {
            Spacer(Modifier.height(12.dp))
            PillButton("Open the soundboard", icon = Icons.AutoMirrored.Filled.VolumeUp, primary = true, onClick = onOpen)
        }
        if ((count ?: 0) > 0 || admin) Spacer(Modifier.height(4.dp))
        if ((count ?: 0) > 0) ActionRow(Icons.Outlined.DeleteOutline, "Delete all my sounds", tint = c.destructive, onClick = onDeleteAll)
        if (admin) ActionRow(Icons.Outlined.AdminPanelSettings, "Manage everybody's sounds", "For system admins", onClick = onAdmin)
    }
}
