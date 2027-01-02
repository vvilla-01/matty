package ceo.villa.matty.ui.chat

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.height
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import ceo.villa.matty.ui.picker.CustomEmojiPopup
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.DontMemoize
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Gif
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.ui.draw.shadow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Movie
import ceo.villa.matty.container
import ceo.villa.matty.data.api.AutocompleteSuggestion
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.CustomEmoji
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.emoji.EmojiEntry
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.home.BotTag
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A file being sent: it uploads as soon as it's picked, like Discord. */
class PendingUpload(val uri: Uri, name: String, mime: String, size: Long) {
    /** What it goes up as: a picture drawn again to clean it changes type (a HEIC photo goes as a WebP). */
    var name by mutableStateOf(name)
    var mime by mutableStateOf(mime)
    /** The size the chip shows: the picked file's, then what is sent once that is ready ([uploadSize]). */
    var size by mutableStateOf(size)
    /** The upload itself: cancelled (and it stops sending) when the chip is removed or the session ends. */
    var job: Job? = null
    var progress by mutableStateOf(0f)
    /** While a video is made smaller before it uploads: the share done, 0 to 1; null otherwise. */
    var compressing by mutableStateOf<Float?>(null)
    var info by mutableStateOf<FileInfo?>(null)
    var failed by mutableStateOf(false)
}

/**
 * The size an upload's chip shows once [out] says what is sent: the file ready to go (the video
 * made smaller, or the cleaned copy), else the [picked] file's own.
 */
fun uploadSize(picked: Long, out: ceo.villa.matty.data.media.OutgoingMedia.Outcome): Long =
    (out as? ceo.villa.matty.data.media.OutgoingMedia.Outcome.Ready)?.size ?: picked

/** In-memory drafts per channel/thread, of each account since the app started. */
object Drafts {
    /**
     * What one account is writing. Two accounts on one server have the same conversations: the words
     * of one would stand in the other's box, and the server drops a file that somebody else uploaded.
     */
    private class Book {
        val map = HashMap<String, String>()
        val uploads = HashMap<String, SnapshotStateList<PendingUpload>>()
    }

    private val books = HashMap<String, Book>()
    private var account = ""
    private val book: Book get() = books.getOrPut(account) { Book() }

    /** The account [id] ([SavedServer.account][ceo.villa.matty.data.session.SavedServer.account]) is the one on screen now. */
    fun of(id: String) {
        if (id == account) return
        // What no box has taken yet waits in the draft it was for.
        waiting.values.forEach { if (!it.saved) save(it.key, it.text, it.block) }
        account = id
        waiting.clear()
    }

    val map: HashMap<String, String> get() = book.map

    /**
     * The files picked for each draft, kept with its text: the box going away (the server's lock
     * coming up, leaving the conversation) loses neither, and their uploads carry on in the
     * session meanwhile. Emptied when the message is sent, and at sign-out.
     */
    private val uploads get() = book.uploads

    fun uploads(key: String): SnapshotStateList<PendingUpload> = uploads.getOrPut(key) { mutableStateListOf() }

    /** Every picked file goes, and the uploads still running stop. */
    fun forgetUploads() {
        books.values.forEach { b -> b.uploads.values.forEach { list -> list.forEach { it.job?.cancel() } }; b.uploads.clear() }
        PastedPictures.forget()
    }

    /** Everything goes, of every account: words and files. */
    fun clear() {
        forgetUploads()
        books.clear()
        waiting.clear()
    }

    /** What the accounts that are signed in nowhere any more were writing goes; [signedIn] are the others. */
    fun keepOnly(signedIn: Set<String>) {
        val gone = books.keys.filter { it.isNotEmpty() && it !in signedIn }
        if (gone.isEmpty()) return
        for (id in gone) books.remove(id)?.uploads?.values?.forEach { list -> list.forEach { it.job?.cancel() } }
        if (account in gone) waiting.clear()
        PastedPictures.tidy()
    }

    /** What was being written in [channelId], and in its threads, goes with it (the channel left or archived). */
    fun forget(channelId: String) {
        val mine = "$channelId|"
        map.keys.removeAll { it.startsWith(mine) }
        waiting.keys.filter { it.startsWith(mine) }.forEach { waiting.remove(it) }
        uploads.keys.filter { it.startsWith(mine) }.forEach { key -> uploads.remove(key)?.forEach { it.job?.cancel() } }
        PastedPictures.tidy()
    }

    /** Whether a chip of any draft shows the file at [uri]. */
    internal fun holds(uri: Uri): Boolean = books.values.any { b -> b.uploads.values.any { list -> list.any { it.uri == uri } } }

    /** Drafts whose message box exists right now: those boxes add text to what's in them. */
    internal val live = HashSet<String>()

    /**
     * Text to add to a draft from outside its message box (Mention on a profile, Quote on a
     * message). A [block] (a quote) goes on lines of its own; anything else joins with a space.
     * [saved]: it is in the saved draft already, which the box starts from. [own]: a message by
     * itself (one that wasn't sent), which is no part of an older one being edited in the box.
     */
    class Added(val key: String, val text: String, val block: Boolean = false, val own: Boolean = false, val saved: Boolean = false)

    /** By key: a box may be covered (by a thread, by the channel list) while something is added to another. */
    private val waiting = mutableStateMapOf<String, Added>()

    /** What the box that owns [key] has to take, which it does straight away, once it is on screen. */
    fun added(key: String): Added? = waiting[key]

    /**
     * Adds [text] to the end of the draft for [key] ("channelId|rootId"). Always through here,
     * never by writing [map]: a box already showing that draft only reads [map] when it's made,
     * so a direct write showed up only after leaving the conversation and coming back.
     */
    fun append(key: String, text: String, block: Boolean = false, own: Boolean = false) {
        // No box for it right now: write it into the saved draft, which a box starts from.
        val saved = key !in live
        // Something that waits for the same box already goes before it.
        val before = waiting[key]?.takeIf { !it.saved }
        if (saved) {
            before?.let { save(key, it.text, it.block) }
            save(key, text, block)
        }
        waiting[key] = if (saved || before == null) Added(key, text, block, own, saved)
        else Added(key, join(before.text, text, block), before.block, before.own || own)
    }

    private fun save(key: String, text: String, block: Boolean) { map[key] = join(map[key].orEmpty(), text, block) }

    /**
     * What the box that shows [now] shows once it has taken [add]; null when it stays as it is
     * because it is [editing] an older message, and [add] waits in the draft that comes back after.
     */
    internal fun shownWith(now: String, add: Added, editing: Boolean): String? = when {
        editing && (add.own || add.saved) -> { if (!add.saved) save(add.key, add.text, add.block); null }
        add.saved -> map[add.key].orEmpty()
        else -> join(now, add.text, add.block)
    }

    internal fun join(now: String, text: String, block: Boolean = false) = when {
        now.isBlank() -> text
        block -> now.trimEnd() + "\n\n" + text
        else -> now.trimEnd() + " " + text
    }

    internal fun taken(key: String) { waiting.remove(key) }
}

/**
 * Where a box's words go when they are no channel's: the chat of a stream, which the plugin keeps. It
 * takes words only, so there are no files and no slash commands, and nobody is told of typing.
 */
class WordsOutlet(
    /** Why these words can't be sent, or null. */
    val refuses: (String) -> String?,
    val send: (String) -> Unit,
    /** Throws what is in the way. */
    val edit: suspend (id: String, text: String) -> Unit,
)

private sealed interface Suggest {
    data class Users(val token: String, val list: List<User>) : Suggest
    data class Channels(val token: String, val list: List<Channel>) : Suggest
    data class Emojis(val token: String, val list: List<EmojiEntry>, val custom: List<CustomEmoji>) : Suggest
    data class Commands(val list: List<AutocompleteSuggestion>) : Suggest
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Composer(
    channelId: String,
    rootId: String,
    placeholder: String,
    editing: Pair<String, String>?,
    onCancelEdit: () -> Unit,
    onOpenPicker: (mode: PickerMode, insert: (String) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    /** False while something covers this composer (a route on top, the chat panel slid away). */
    active: Boolean = true,
    /**
     * False once the pill itself is off screen (slid away with the chat, or under a full-screen
     * view). Unlike [active] it doesn't blink off while a channel switch settles, so the keyboard
     * only goes away when the box really does.
     */
    onScreen: Boolean = active,
    /**
     * Non-null only while the box has slid out of sight (scrolled away): brings it back. Typing on
     * a physical keyboard still reaches a box that can't be seen, so the first key shows it, and
     * Enter there shows the box rather than sending words nobody has read.
     */
    reveal: (() -> Unit)? = null,
    /** Not a channel's box: [channelId] then only names its draft. */
    outlet: WordsOutlet? = null,
    /** The message of [editing] was deleted, by somebody else or by itself. */
    editGone: Boolean = false,
) {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val container = context.container
    val settings by container.settings.state.collectAsState()
    val customs by repo.customEmojis.collectAsState()
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val draftKey = "$channelId|$rootId"
    // A restored draft carries on where it ends, so anything inserted lands after the text.
    var value by remember(draftKey) { mutableStateOf(Drafts.map[draftKey].orEmpty().let { TextFieldValue(it, TextRange(it.length)) }) }
    val uploads = remember(draftKey) { Drafts.uploads(draftKey) }
    var suggest by remember { mutableStateOf<Suggest?>(null) }
    var attachMenu by remember { mutableStateOf(false) }
    // A tap on + while the menu is open closes it as an outside touch; it mustn't then reopen it.
    // Decided when the finger goes down, so a slow press doesn't count as a fresh one.
    var attachClosedAt by remember { mutableStateOf(0L) }
    var pressedWhileOpen by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var blocked by remember(draftKey) { mutableStateOf<String?>(null) }
    // The edits on their way to the server, by post: one save each, shown while it's out.
    val savingEdits = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val saving = editing != null && editing.first in savingEdits
    // Whether anything of this edit has gone to the server: then its first words are a change too.
    var editSent by remember(editing) { mutableStateOf(false) }
    // When a saved edit gave the box back to what was being written before it.
    var gaveBackAt by remember { mutableStateOf(0L) }
    // The edit as it stands when a save comes back (it may have been cancelled meanwhile).
    val editingNow by androidx.compose.runtime.rememberUpdatedState(editing)

    /**
     * An edit borrows the box and never the conversation's draft: what was being written before
     * it comes back when the edit is saved or cancelled, and an edit that was refused or
     * abandoned never turns up later as an unsent new message.
     */
    fun restoreDraft() {
        val draft = Drafts.map[draftKey].orEmpty()
        value = TextFieldValue(draft, TextRange(draft.length))
    }
    // The server's custom emoji, floating above the box, empty or not, until it's closed or a message goes.
    var emojiPopup by remember { mutableStateOf(false) }
    // While it's up it has the bottom of the screen, as the keyboard does: the app-wide player bar
    // keeps out of the way. Per composer, so one going away only takes back its own.
    val popupOwner = remember { Any() }
    val popupUp = emojiPopup && active
    DisposableEffect(popupUp) {
        if (popupUp) ceo.villa.matty.ui.BottomChrome.popups += popupOwner
        onDispose { ceo.villa.matty.ui.BottomChrome.popups -= popupOwner }
    }
    var reopenKeyboard by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val view = androidx.compose.ui.platform.LocalView.current
    val imeVisible = WindowInsets.isImeVisible
    val field = remember { MutableInteractionSource() }
    val focus = remember { FocusRequester() }
    val density = LocalDensity.current

    fun closeEmoji(showKeyboard: Boolean) {
        if (!emojiPopup) return
        emojiPopup = false
        if (showKeyboard) {
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
    // Another conversation (the composer is reused across channels): start with it closed.
    LaunchedEffect(draftKey) { emojiPopup = false }
    // Covered by a thread, the media viewer or the channel list: close it, so Back goes to them.
    LaunchedEffect(active) { if (!active) closeEmoji(showKeyboard = false) }
    LaunchedEffect(editing) {
        if (editing != null) value = TextFieldValue(editing.second, TextRange(editing.second.length))
    }
    DisposableEffect(draftKey) {
        Drafts.live += draftKey
        onDispose { Drafts.live -= draftKey }
    }
    // A mention (or anything else) added from outside: onto what's in the box now (including
    // anything picked or autocompleted), cursor at the end, ready to type; once the box is in view.
    val added = Drafts.added(draftKey)
    LaunchedEffect(added, draftKey, onScreen) {
        val add = added ?: return@LaunchedEffect
        if (!onScreen) return@LaunchedEffect
        Drafts.taken(draftKey)
        val text = Drafts.shownWith(value.text, add, editingNow != null)
        if (text == null) { repo.emitNotice("Added to your draft. It's there when you finish editing"); return@LaunchedEffect }
        value = TextFieldValue(text, TextRange(text.length))
        if (editingNow == null) Drafts.map[draftKey] = text
        // The profile sheet is a window of its own, closing as this runs: keep asking for the
        // cursor and keyboard (briefly) until the keyboard is really up.
        repeat(15) {
            runCatching { focus.requestFocus() }
            keyboard?.show()
            delay(100)
            if (androidx.core.view.ViewCompat.getRootWindowInsets(view)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true) return@LaunchedEffect
        }
    }

    /**
     * Puts [uris] up in the conversation on screen now, in the order they were picked. Videos are
     * made smaller first ([OutgoingMedia.VideoWork]) unless they were picked [from] Files.
     */
    fun startUploads(uris: List<Uri>, from: ceo.villa.matty.data.media.PickedFrom) {
        if (uris.isEmpty()) return
        // The work belongs to the session, not to this box: it goes on (and its chips stay in
        // the draft) while the box is away, the server's lock in front of it say.
        val appContext = context.applicationContext
        val cr = appContext.contentResolver
        // Taken now: the conversation the files were picked for, whatever is on screen later.
        val channel = channelId
        val chips = uploads
        // Taken now too: the Video quality the files were picked under, and the server's file limit.
        val quality = if (ceo.villa.matty.data.media.compressesVideos(from)) container.settings.value.videoQuality else ceo.villa.matty.data.media.VideoQuality.Original
        val limit = ceo.villa.matty.data.media.maxFileSizeOf(repo.config.value)
        val photo = if (ceo.villa.matty.data.media.compressesPhotos(from)) container.settings.value.photoQuality else ceo.villa.matty.data.media.PhotoQuality.Original
        // As WebP where the server's previews of one come out right. The test of AVIF: the person's choice, while the server's admin tries it too.
        val drawnAs = ceo.villa.matty.data.media.photosDrawnAs(webp = container.plugins.takesWebpPhotos(), avif = container.settings.value.avifTest && container.plugins.triesAvif())
        repo.scope.launch {
            for ((i, uri) in uris.withIndex()) {
                // Look before showing a chip: a file that can't be opened (a recording still being
                // saved, access the picker didn't grant) is reported, never silently skipped. Off
                // the main thread, as a provider can take its time answering.
                var name = "file"
                var size = -1L
                var mime = "application/octet-stream"
                val readable = withContext(Dispatchers.IO) {
                    ceo.villa.matty.data.runCatchingCancellable {
                        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cur ->
                            if (cur.moveToFirst()) {
                                name = cur.getString(0) ?: name
                                size = if (cur.isNull(1)) -1 else cur.getLong(1)
                            }
                        }
                        cr.openAssetFileDescriptor(uri, "r")?.use { fd -> if (size < 0 && fd.length >= 0) size = fd.length } ?: error("no file")
                        cr.getType(uri)?.let { mime = it }
                    }
                }
                PastedPictures.of(uri)?.let { name = it.name; mime = it.mime }
                if (readable.isFailure) {
                    repo.emitNotice("Couldn't open ${if (name == "file") "that file" else name}. If it's a recording you just made, give it a moment to finish saving, then try again.")
                    continue
                }
                if (size == 0L) {
                    repo.emitNotice("${if (name == "file") "That file" else name} is empty, so there's nothing to send.")
                    continue
                }
                // Photos, videos and sound go up under a random MarkOut-style name; documents keep theirs.
                val shownName = name
                val claimedMime = mime
                fun mediaName(type: String) = if (ceo.villa.matty.data.net.MediaNames.isMedia(type)) ceo.villa.matty.data.net.MediaNames.random(type, shownName) else shownName
                val up = PendingUpload(uri, mediaName(mime), mime, size)
                if (chips.count { !it.failed } >= FILES_PER_MESSAGE) { repo.emitNotice(tooManyFiles(uris.size - i)); break }
                chips += up
                // A video that may be made smaller keeps Matty working in the background from now
                // (Matty is on screen, as Android asks) until it is sent, or turns out to need no work.
                val hold = if (quality != ceo.villa.matty.data.media.VideoQuality.Original && mime.startsWith("video/"))
                    ceo.villa.matty.service.VideoWorkService.hold(appContext) else null
                up.job = repo.scope.launch {
                    // Pictures and videos lose their hidden details (where and when, the camera)
                    // first; the copy that work makes goes once the upload is over, either way.
                    var ready: ceo.villa.matty.data.media.OutgoingMedia.Outcome.Ready? = null
                    try {
                        val work = ceo.villa.matty.data.media.OutgoingMedia.VideoWork(quality, limit) { up.compressing = it }
                        val notSent = if (shownName == "file") "That video" else shownName
                        // Removing the chip or leaving the conversation cancels the upload: that isn't a failure.
                        ceo.villa.matty.data.runCatchingCancellable {
                            val out = ceo.villa.matty.data.media.OutgoingMedia.prepare(appContext, uri, claimedMime, work, drawnAs, photo)
                            if (!(out is ceo.villa.matty.data.media.OutgoingMedia.Outcome.Ready && out.compressed)) hold?.release()
                            when (out) {
                                is ceo.villa.matty.data.media.OutgoingMedia.Outcome.TooBig -> {
                                    chips.remove(up)
                                    repo.emitNotice(ceo.villa.matty.data.media.tooBigToSend(notSent, out.limit))
                                    return@launch
                                }
                                ceo.villa.matty.data.media.OutgoingMedia.Outcome.NotCompressed -> {
                                    chips.remove(up)
                                    repo.emitNotice(ceo.villa.matty.data.media.couldNotCompress(notSent))
                                    return@launch
                                }
                                ceo.villa.matty.data.media.OutgoingMedia.Outcome.Refused -> {
                                    chips.remove(up)
                                    repo.emitNotice(ceo.villa.matty.data.media.notAttached(if (shownName == "file") "That file" else shownName))
                                    return@launch
                                }
                                ceo.villa.matty.data.media.OutgoingMedia.Outcome.NoRoom -> {
                                    chips.remove(up)
                                    repo.emitNotice(ceo.villa.matty.data.media.noRoomToClean(if (shownName == "file") "That file" else shownName))
                                    return@launch
                                }
                                ceo.villa.matty.data.media.OutgoingMedia.Outcome.AsIs, ceo.villa.matty.data.media.OutgoingMedia.Outcome.Uncleaned -> Unit
                                is ceo.villa.matty.data.media.OutgoingMedia.Outcome.Ready -> {
                                    ready = out
                                    up.size = uploadSize(up.size, out)
                                    // Named for what it really is now, whatever the other app called it.
                                    if (out.mime != up.mime) { up.mime = out.mime; up.name = mediaName(out.mime) }
                                }
                            }
                            val r = ready
                            val sending = r?.size ?: size
                            if (limit != null && sending > limit) {
                                chips.remove(up)
                                repo.emitNotice(tooBigHere(if (shownName == "file") "That file" else shownName, limit))
                                return@launch
                            }
                            // Said once it is known to go.
                            if (out == ceo.villa.matty.data.media.OutgoingMedia.Outcome.Uncleaned)
                                repo.emitNotice(ceo.villa.matty.data.media.attachedUncleaned(if (shownName == "file") "That file" else shownName))
                            // Measured now, learned under the id the upload returns: the tile is right at once.
                            val shown = withContext(Dispatchers.IO) {
                                if (r != null) ceo.villa.matty.data.media.SentShape.of(r) else ceo.villa.matty.data.media.SentShape.of(appContext, uri, up.mime)
                            }
                            val info = if (r != null) repo.client.uploadFile(channel, up.name, r.mime, r.size, { r.open() }) { p -> up.progress = p }
                            else repo.client.uploadFile(channel, up.name, up.mime, size, { cr.openInputStream(uri)!! }) { p -> up.progress = p }
                            ceo.villa.matty.data.media.learnSentShape(info, shown, appContext.container.mediaShapes, appContext.container.videoStills)
                            info
                        }.onSuccess { up.info = it; up.progress = 1f; ceo.villa.matty.data.media.AvifTest.sent(ready?.compared) }
                            .onFailure { up.failed = true; repo.emitNotice(repo.failureText("Couldn't upload ${up.name}", it)) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        // Removed, or the session ended: a chip that would wait for ever doesn't stay.
                        chips.remove(up)
                        throw e
                    } finally {
                        // The private copy, or the video made smaller, goes from the cache either way.
                        ready?.discard()
                        up.compressing = null
                    }
                }
                // Let go however the work ends, even one cancelled before it began.
                hold?.let { h -> up.job?.invokeOnCompletion { h.release() } }
            }
            PastedPictures.settled(uris)
        }
    }

    /** Pictures from the keyboard or the clipboard, for the conversation they were pasted in. */
    fun pastePictures(handed: List<HandedPicture>) {
        if (outlet != null) { repo.emitNotice("Pictures and files can't be sent here."); return }
        val limit = ceo.villa.matty.data.media.maxFileSizeOf(repo.config.value)
        repo.scope.launch {
            val taken = PastedPictures.take(context.applicationContext, handed, limit)
            taken.notices.forEach(repo::emitNotice)
            startUploads(taken.uris, ceo.villa.matty.data.media.PickedFrom.Files)
        }
    }
    val clipboard = rememberPictureClipboard()
    // Contracts made once (a new one on every redraw re-registers the launcher each time), and ones
    // that tell "backed out" from "said OK but handed nothing over", which is worth saying.
    val mediaContract = remember { PickMedia() }
    val filesContract = remember { PickFiles() }
    fun picked(p: Picked, from: ceo.villa.matty.data.media.PickedFrom) {
        if (p.ok && p.uris.isEmpty()) repo.emitNotice("Nothing came back from the picker. If it's a recording you just made, give it a moment to finish saving, then try again.")
        startUploads(p.uris, from)
    }
    // This box is reused as you switch conversations, and a picker answers after you've been away.
    // The handler is rebuilt on every redraw (never remembered), so what's picked always lands in
    // the conversation on screen. Remembered, it stayed bound to the first conversation the box
    // showed: the file uploaded there, and nothing appeared here.
    val pickMedia = rememberLauncherForActivityResult(mediaContract, @DontMemoize { picked(it, ceo.villa.matty.data.media.PickedFrom.PhotosAndVideos) })
    val pickFiles = rememberLauncherForActivityResult(filesContract, @DontMemoize { picked(it, ceo.villa.matty.data.media.PickedFrom.Files) })

    // Something shared into Matty from another app lands only in the conversation the user
    // picks (Navigator sets the target), even the one already open; never just any composer
    // that happens to appear meanwhile.
    val shareTarget = ceo.villa.matty.ui.ShareInbox.target
    LaunchedEffect(draftKey, shareTarget) {
        val me = if (rootId.isEmpty()) channelId else "thread:$rootId"
        if (ceo.villa.matty.ui.ShareInbox.pending && shareTarget == me) {
            ceo.villa.matty.ui.ShareInbox.text?.let { shared ->
                if (editingNow != null) {
                    // An edit has the box, and what's shared in is a new message, not part of that
                    // old one: it goes to the conversation's draft, which comes back when the edit
                    // is saved or cancelled.
                    val draft = Drafts.map[draftKey].orEmpty()
                    Drafts.map[draftKey] = if (draft.isBlank()) shared else draft.trimEnd() + "\n" + shared
                    repo.emitNotice("Added to your draft. It's there when you finish editing")
                } else {
                    // Added to whatever was already being written there, and kept as the draft.
                    val t = if (value.text.isBlank()) shared else value.text.trimEnd() + "\n" + shared
                    value = TextFieldValue(t, TextRange(t.length))
                    Drafts.map[draftKey] = t
                }
            }
            startUploads(ceo.villa.matty.ui.ShareInbox.uris.toList(), ceo.villa.matty.data.media.PickedFrom.Share)
            ceo.villa.matty.ui.ShareInbox.clear()
        }
    }

    fun insert(text: String) {
        val v = value
        val before = v.text.substring(0, v.selection.start)
        val after = v.text.substring(v.selection.end)
        val pad = if (before.isNotEmpty() && !before.endsWith(" ") && !before.endsWith("\n")) " " else ""
        val t = before + pad + text + " " + after
        value = TextFieldValue(t, TextRange((before + pad + text + " ").length))
        if (editingNow == null) Drafts.map[draftKey] = t
    }

    /** The edit is over, and the box goes back to what was being written before it. */
    fun closeEdit() {
        onCancelEdit()
        restoreDraft()
        gaveBackAt = android.os.SystemClock.uptimeMillis()
        suggest = null
        blocked = null
    }

    // An edit whose message was deleted ends. What it was being changed to is what is being written
    // now, after what was being written before; what the message said stays deleted. One that is on
    // its way to the server may still have been in time.
    LaunchedEffect(editGone, editing, saving) {
        if (!editGone || saving || editing == null) return@LaunchedEffect
        val typed = value.text.takeIf { it.isNotBlank() && (it != editing.second || editSent) }
        if (typed != null) Drafts.map[draftKey] = Drafts.join(Drafts.map[draftKey].orEmpty(), typed)
        closeEdit()
        repo.emitNotice("The message you were changing was deleted." + if (typed != null) " This would be a new one." else "")
    }

    fun send() {
        // The second tap of a double tap was for the edit, not for the words that are back since.
        if (android.os.SystemClock.uptimeMillis() - gaveBackAt < android.view.ViewConfiguration.getDoubleTapTimeout()) return
        val text = value.text
        val ready = uploads.filter { it.info != null }
        if (uploads.any { it.info == null && !it.failed }) { repo.emitNotice("Still uploading…"); return }
        if (text.isBlank() && ready.isEmpty()) return
        // Files put back from a message that wasn't sent come on top of what was picked since.
        if (editing == null && ready.size > FILES_PER_MESSAGE) { repo.emitNotice("A message can have $FILES_PER_MESSAGE files. Remove ${ready.size - FILES_PER_MESSAGE} of them to send it."); return }
        container.plugins.checkOutgoing(text)?.let { blocked = it; return }
        if (container.ownTokens.inside(text)) { blocked = ceo.villa.matty.data.session.HOLDS_SIGN_IN; return }
        outlet?.refuses(text)?.let { blocked = it; return }
        if (editing != null) {
            // The edit stays in the box until the server has it: if it's refused (too old to edit
            // here, no connection…) the words are still there, under a notice saying why.
            val id = editing.first
            // Already on its way: nothing more to do, and nothing to tick about.
            if (id in savingEdits) return
            // Only opened and closed again: nothing to save, whatever the message says by now.
            if (text == editing.second && !editSent) {
                closeEdit()
            } else {
                if (settings.haptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                savingEdits += id
                editSent = true
                scope.launch {
                    val saved = try { repo.runAction("Couldn't save the edit") { if (outlet != null) outlet.edit(id, text) else repo.editPost(id, text); true } } finally { savingEdits -= id }
                    // Typed on since the save went out: still editing, with what's been typed since
                    // (Send saves that too). Otherwise the edit is over, and what was being written
                    // here before it comes back.
                    if (saved == true && editingNow?.first == id && value.text == text) closeEdit()
                }
            }
            closeEmoji(showKeyboard = false)
            return
        }
        if (settings.haptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (outlet != null) outlet.send(text)
        else repo.sendMessage(channelId, rootId, text, ready.mapNotNull { it.info?.id }, files = ready.mapNotNull { it.info })
        value = TextFieldValue("")
        blocked = null
        uploads.clear()
        PastedPictures.tidy()
        Drafts.map.remove(draftKey)
        suggest = null
        closeEmoji(showKeyboard = false)
    }

    /** A line break at the cursor (over the selection, if there is one). */
    fun newLine() {
        val v = value
        val t = v.text.replaceRange(v.selection.min, v.selection.max, "\n")
        value = TextFieldValue(t, TextRange(v.selection.min + 1))
        if (editing == null) Drafts.map[draftKey] = t
        if (outlet == null) repo.userTyping(channelId, rootId)
    }

    // Tapping back into the box to keep typing puts the keyboard back in place of the popup.
    LaunchedEffect(field) {
        field.interactions.collect { if (it is PressInteraction.Release) closeEmoji(showKeyboard = false) }
    }
    BackHandler(enabled = emojiPopup && active) { closeEmoji(showKeyboard = reopenKeyboard) }
    BackHandler(enabled = attachMenu) { attachMenu = false }
    LaunchedEffect(active) { if (!active) attachMenu = false }
    // The pill has slid away (or something covers it): don't leave the keyboard up typing into
    // a box nobody can see.
    LaunchedEffect(onScreen) {
        if (!onScreen && fieldFocused) { focusManager.clearFocus(); keyboard?.hide() }
    }

    // Autocomplete: work out what's being typed at the cursor.
    LaunchedEffect(value.text, value.selection) {
        val upto = value.text.substring(0, value.selection.start.coerceAtMost(value.text.length))
        val word = upto.takeLastWhile { !it.isWhitespace() }
        delay(120)
        suggest = when {
            outlet == null && upto.startsWith("/") && !upto.startsWith("//") && upto.length < 120 && !upto.contains('\n') -> {
                val teamId = repo.channels.value[channelId]?.teamId?.ifEmpty { null } ?: repo.currentTeamId.value ?: repo.teams.value.firstOrNull()?.id
                if (teamId == null) null else ceo.villa.matty.data.runCatchingCancellable { repo.client.commandSuggestions(teamId, channelId, rootId, upto) }.getOrNull()
                    ?.takeIf { it.isNotEmpty() }?.let { Suggest.Commands(it.take(20)) }
            }
            word.startsWith("@") && word.length >= 1 -> {
                val term = word.drop(1)
                val teamId = repo.channels.value[channelId]?.teamId?.ifEmpty { null } ?: repo.currentTeamId.value
                ceo.villa.matty.data.runCatchingCancellable { repo.client.autocompleteUsers(term, teamId, channelId.takeIf { outlet == null }) }.getOrNull()
                    ?.also { list -> repo.users.value = repo.users.value + list.associateBy { it.id } }
                    ?.let { Suggest.Users(word, it.take(12)) }
            }
            word.startsWith("~") && word.length >= 2 -> {
                val term = word.drop(1).lowercase()
                val list = repo.channels.value.values.filter { !it.isDmOrGm && (it.name.contains(term) || it.displayName.lowercase().contains(term)) }.take(10)
                if (list.isEmpty()) null else Suggest.Channels(word, list)
            }
            word.startsWith(":") && word.length >= 3 && !word.drop(1).contains(':') -> {
                val term = word.drop(1)
                val customs = repo.customEmojis.value.values.filter { it.name.contains(term.lowercase()) }.take(8)
                val tone = container.reactions.value.tone
                val list = EmojiStore.search(term, 16).map { e ->
                    val toned = tone.of(e.name)
                    if (toned == e.name) e else e.copy(unicode = EmojiStore.unicode(toned) ?: e.unicode, names = listOf(toned))
                }
                if (list.isEmpty() && customs.isEmpty()) null else Suggest.Emojis(word, list, customs)
            }
            else -> null
        }
    }

    fun complete(token: String, replacement: String) {
        val v = value
        val start = v.selection.start - token.length
        if (start < 0) return
        val t = v.text.substring(0, start) + replacement + " " + v.text.substring(v.selection.start)
        value = TextFieldValue(t, TextRange(start + replacement.length + 1))
        if (editingNow == null) Drafts.map[draftKey] = t
        suggest = null
    }

    val canSend = value.text.isNotBlank() || uploads.any { it.info != null }

    // Emoji shown in the box (see BoxEmoji): a standard one as its character, a server's as its
    // picture drawn over a room as wide as the picture. The text itself stays as typed.
    val boxStyle = MaterialTheme.typography.bodyLarge.copy(color = c.text)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 0)
    val roomStyle = remember(boxStyle, density) {
        val fontPx = with(density) { (if (boxStyle.fontSize.isSp) boxStyle.fontSize else 16.sp).toPx() }
        val roomPx = runCatching { measurer.measure(BoxEmoji.Room.toString(), boxStyle.copy(letterSpacing = 0.sp)).getBoundingBox(0).width }.getOrDefault(0f)
        SpanStyle(letterSpacing = 0.sp, textGeometricTransform = TextGeometricTransform(scaleX = BoxEmoji.roomScale(roomPx, fontPx)))
    }
    val shapes = remember(customs, roomStyle) { BoxShapes({ EmojiStore.unicode(it) }, { it in customs }, roomStyle) }
    val shape = shapes.of(value.text)
    // A change of the box, typed or settled: an emoji is one piece, so Backspace or Delete next to it
    // takes all of it, and the cursor goes before or after it, never inside.
    val onBoxChange: (TextFieldValue) -> Unit = { typed ->
        val v = BoxEmoji.settle(value, typed, shapes.of(value.text).pieces) { shapes.of(it).pieces }
        if (v.text != value.text) {
            if (v.text.isNotEmpty() && outlet == null) repo.userTyping(channelId, rootId)
            // Typed into a box that had slid out of sight (a physical keyboard): show it.
            reveal?.invoke()
        }
        value = v
        if (editing == null) Drafts.map[draftKey] = v.text
    }
    // The pieces change without a keystroke when the server's emoji arrive after the text is in the
    // box, or one is added or goes away. The value is then settled once against them, before the
    // field lays it out with them, and written back as a change of the box, so the keyboard and the
    // draft see it. A settled value comes back as it is and is not written.
    val piecesSettled = remember { arrayOfNulls<BoxShapes>(1) }
    val boxValue = if (piecesSettled[0] === shapes) value else BoxEmoji.settleOnNewPieces(value, shapes.of(value.text).pieces)
    SideEffect {
        if (piecesSettled[0] !== shapes) {
            piecesSettled[0] = shapes
            if (boxValue != value) onBoxChange(boxValue)
        }
    }
    val boxEmoji = shapes.transformation
    // Eight lines at most, then the box scrolls. It scrolls itself (the field inside it is as tall
    // as its text), so the pictures drawn over the text scroll with it.
    val boxScroll = rememberScrollState()
    val boxMaxHeight = with(density) { ((if (boxStyle.lineHeight.isSp) boxStyle.lineHeight else 22.sp) * 8).toDp() }
    // Where the text was last laid out: read only while placing the pictures and keeping the cursor
    // in view, so a new layout never recomposes the box.
    val boxLayout = remember { mutableStateOf<TextLayoutResult?>(null) }
    LaunchedEffect(boxScroll, shapes, draftKey) {
        // The cursor stays in view as the text grows or the cursor moves, as a text field keeps it.
        snapshotFlow { Triple(boxLayout.value, value.text, value.selection) }.collect { (layout, text, selection) ->
            if (layout == null || boxScroll.viewportSize <= 0) return@collect
            val at = shapes.of(text).originalToTransformed(selection.end).coerceIn(0, layout.layoutInput.text.length)
            val cursor = layout.getCursorRect(at)
            val top = boxScroll.value
            val bottom = top + boxScroll.viewportSize
            when {
                cursor.bottom > bottom -> boxScroll.scrollTo(kotlin.math.ceil(cursor.bottom).toInt() - boxScroll.viewportSize)
                cursor.top < top -> boxScroll.scrollTo(cursor.top.toInt())
            }
        }
    }
    // The server's emoji went away: nothing left to pick from. Emptying the box keeps the card.
    LaunchedEffect(customs.isEmpty()) { if (customs.isEmpty()) closeEmoji(showKeyboard = false) }

    Column(modifier.fillMaxWidth()) {
        AnimatedVisibility(
            emojiPopup, Modifier.weight(1f, fill = false),
            enter = fadeIn() + expandVertically(Matty.PillSpring, expandFrom = Alignment.Bottom) +
                scaleIn(initialScale = 0.9f, transformOrigin = TransformOrigin(1f, 1f)),
            exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom) +
                scaleOut(targetScale = 0.9f, transformOrigin = TransformOrigin(1f, 1f)),
        ) {
            // Never more than about half the room left above the keyboard, so the box itself always fits. Read only
            // while the card is there: the keyboard's height changes in every frame of its way.
            val roomDp = with(density) { (LocalWindowInfo.current.containerSize.height - WindowInsets.ime.getBottom(density)).toDp() }
            CustomEmojiPopup(
                onEmoji = { name ->
                    insert(":$name:")
                    if (editing == null) Drafts.map[draftKey] = value.text
                    container.settings.noteEmojiUsed(name)
                    if (settings.haptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                onClose = { closeEmoji(showKeyboard = reopenKeyboard) },
                maxHeight = (roomDp * 0.45f).coerceIn(160.dp, 440.dp),
            )
        }
        // What the box leaves of a low place (a stream's chat over the keyboard), never the box's own room.
        AnimatedVisibility(suggest != null, Modifier.weight(1f, fill = false), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            SuggestionCard(suggest, onUser = { tok, u -> complete(tok, "@${u.username}") }, onChannel = { tok, ch -> complete(tok, "~${ch.name}") },
                onEmoji = { tok, name -> complete(tok, ":$name:") },
                onCommand = { s ->
                    val completed = completeCommand(s.complete)
                    value = TextFieldValue(completed, TextRange(completed.length))
                    if (editing == null) Drafts.map[draftKey] = completed
                })
        }
        // Everything here floats over the conversation, so each part carries its own surface.
        AnimatedVisibility(editing != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(RoundedCornerShape(20.dp)).background(c.pill)
                    .pointerInput(Unit) {}.padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Edit, null, tint = c.accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (saving) "Saving…" else "Editing message", color = c.accent, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                CloseMark("Cancel edit") { onCancelEdit(); restoreDraft() }
            }
        }
        if (uploads.isNotEmpty()) {
            LazyRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(uploads.toList()) { up -> UploadChip(up) { up.job?.cancel(); uploads.remove(up); PastedPictures.tidy() } }
            }
        }
        blocked?.let { reason ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(RoundedCornerShape(20.dp)).background(c.pill)
                    .background(c.error.copy(alpha = 0.14f)).pointerInput(Unit) {}.padding(start = 14.dp),
            ) {
                Text(reason, color = c.text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(vertical = 14.dp))
                CloseMark("Dismiss") { blocked = null }
            }
        }
        // The same pill as the tab bar (60dp tall, fully round, 18dp above the navigation bar),
        // floating with nothing behind it; a little closer to the keyboard while that's up.
        val gap = androidx.compose.animation.core.animateDpAsState(if (imeVisible) 10.dp else 18.dp, label = "pillGap")
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp).padding(RoomBelow(gap))
                .heightIn(min = 60.dp).clip(RoundedCornerShape(30.dp)).background(c.pill)
                // The pill floats over the conversation: a touch on it is the pill's, never the
                // hidden message behind it, and a tap anywhere on it is a tap in the box.
                .pointerInput(Unit) { detectTapGestures { runCatching { focus.requestFocus() }; keyboard?.show() } }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            // The finger itself: inside a page that slides sideways, the button's own "pressed" comes
            // only after the click when the tap is quick.
            if (outlet != null) Spacer(Modifier.width(12.dp)) else ComposerIcon(Icons.Outlined.Add, "Attach", Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pressedWhileOpen = attachMenu || android.os.SystemClock.uptimeMillis() - attachClosedAt < 300
                }
            }) {
                // Used up by this click: an accessibility click later comes without a press.
                val closedByThisPress = pressedWhileOpen
                pressedWhileOpen = false
                if (!closedByThisPress) attachMenu = true
            }
            if (attachMenu) AttachMenu(
                onDismiss = { attachMenu = false; attachClosedAt = android.os.SystemClock.uptimeMillis() },
                onMedia = { attachMenu = false; pickMedia.launch(Unit) },
                onFiles = { attachMenu = false; pickFiles.launch(Unit) },
                onPaste = if (remember { holdsPicture(clipboard.types()) }) ({ attachMenu = false; pastePictures(clipboard.pictures()) }) else null,
            )
            Box(Modifier.weight(1f).padding(vertical = 14.dp, horizontal = 4.dp)) {
                if (value.text.isEmpty()) Text(placeholder, color = c.textTertiary, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    // The box itself says it (below).
                    modifier = Modifier.clearAndSetSemantics {})
                Box(Modifier.fillMaxWidth().heightIn(max = boxMaxHeight).verticalScroll(boxScroll)) {
                    PictureInput(clipboard, { pastePictures(it) }, deselect = { value = value.copy(selection = TextRange(value.selection.max)) }) {
                        BasicTextField(
                            value = boxValue,
                            onValueChange = onBoxChange,
                            textStyle = boxStyle,
                            cursorBrush = SolidColor(c.accent),
                            visualTransformation = boxEmoji,
                            onTextLayout = { boxLayout.value = it },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = if (settings.enterToSend) ImeAction.Send else ImeAction.Default,
                            ),
                            keyboardActions = KeyboardActions(onSend = { send() }),
                            interactionSource = field,
                            modifier = Modifier.fillMaxWidth().focusRequester(focus)
                                .onFocusChanged { fieldFocused = it.isFocused }
                                // A screen reader reads the text as typed, each emoji by its :name:.
                                .semantics { editableText = AnnotatedString(value.text) }
                                // Empty, it says whom the message is for.
                                .semantics { if (value.text.isEmpty()) contentDescription = placeholder }
                                // A physical keyboard (a tablet's, say): Enter sends, Shift+Enter adds a line,
                                // as on a desktop. The on-screen keyboard keeps its own Enter (see Settings).
                                .onPreviewKeyEvent { e ->
                                    val enter = hardwareEnter(e.nativeKeyEvent)
                                    // Out of sight: Enter brings the box back, and sends nothing unread.
                                    if (enter != null && reveal != null) {
                                        if (e.type == KeyEventType.KeyDown) reveal()
                                        return@onPreviewKeyEvent true
                                    }
                                    val emoji = if (e.type == KeyEventType.KeyDown && isPlainBackspace(e.nativeKeyEvent) && boxValue.selection.collapsed)
                                        emojiBefore(boxValue.text, boxValue.selection.start) else null
                                    if (emoji != null) {
                                        onBoxChange(TextFieldValue(boxValue.text.removeRange(emoji, boxValue.selection.start), TextRange(emoji)))
                                        return@onPreviewKeyEvent true
                                    }
                                    when (enter) {
                                        HardwareEnter.Send -> { if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) send(); true }
                                        HardwareEnter.NewLine -> { if (e.type == KeyEventType.KeyDown) newLine(); true }
                                        // Ctrl+V with a picture copied; words are pasted by the box itself.
                                        null -> if (e.type == KeyEventType.KeyDown && isPasteKey(e.nativeKeyEvent) && pastesPicture(clipboard.types())) {
                                            if (e.nativeKeyEvent.repeatCount == 0) pastePictures(clipboard.pictures())
                                            true
                                        } else false
                                    }
                                },
                        )
                    }
                    BoxPictures(shape.pictures, boxLayout, customs, boxStyle.fontSize)
                }
            }
            SendCluster(
                hasContent = canSend,
                gifs = gifsOffered(repo),
                hasCustomEmoji = customs.isNotEmpty(),
                emojiOpen = emojiPopup,
                onGif = { onOpenPicker(PickerMode.Gif) { insert(it) } },
                // The keyboard has the standard emoji: float the server's own above the box, in place
                // of the keyboard, so the message stays in view. A server without any opens the
                // whole picker from an empty box.
                onEmoji = {
                    when (emojiButton(emojiPopup, customs.isNotEmpty())) {
                        EmojiButton.Keyboard -> closeEmoji(showKeyboard = true)
                        EmojiButton.Card -> { reopenKeyboard = imeVisible; keyboard?.hide(); emojiPopup = true }
                        EmojiButton.Picker -> onOpenPicker(PickerMode.Emoji) { insert(it) }
                    }
                },
                onSend = { send() },
                busy = saving,
            )
        }
    }
}

/** The cross at the end of a line above the box, with room around it for a finger. */
@Composable
private fun CloseMark(label: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Close, label, tint = Matty.colors.textSecondary, modifier = Modifier.size(20.dp))
    }
}

enum class PickerMode { Emoji, Gif }

/** What the emoji button does now, and its spoken name. */
internal enum class EmojiButton(val label: String) { Card("Server emoji"), Picker("Emoji"), Keyboard("Back to keyboard") }

/**
 * The server's custom emoji float above the box whenever the server has any, whether the box is
 * empty or not; without them the button opens the whole picker. While the card is open the button
 * goes back to the keyboard.
 */
internal fun emojiButton(cardOpen: Boolean, serverHasEmoji: Boolean): EmojiButton = when {
    cardOpen -> EmojiButton.Keyboard
    serverHasEmoji -> EmojiButton.Card
    else -> EmojiButton.Picker
}

internal enum class HardwareEnter { Send, NewLine }

/**
 * What Enter means when it comes from a physical keyboard: send, or with Shift (or Ctrl, Alt) a
 * new line. Null for any other key, and for an on-screen keyboard's Enter, which arrives marked
 * as such (or from no device at all) and keeps doing what the keyboard's own Enter does.
 */
internal fun hardwareEnter(e: android.view.KeyEvent): HardwareEnter? = hardwareEnter(
    e.keyCode, e.flags, e.deviceId, shift = e.isShiftPressed, ctrlOrAlt = e.isCtrlPressed || e.isAltPressed || e.isMetaPressed,
)

internal fun hardwareEnter(keyCode: Int, flags: Int, deviceId: Int, shift: Boolean, ctrlOrAlt: Boolean): HardwareEnter? {
    if (keyCode != android.view.KeyEvent.KEYCODE_ENTER && keyCode != android.view.KeyEvent.KEYCODE_NUMPAD_ENTER) return null
    val onScreen = flags and android.view.KeyEvent.FLAG_SOFT_KEYBOARD != 0 || deviceId == android.view.KeyCharacterMap.VIRTUAL_KEYBOARD
    if (onScreen) return null
    return if (shift || ctrlOrAlt) HardwareEnter.NewLine else HardwareEnter.Send
}

/** Backspace by itself: with Ctrl or Alt it takes a word or a line, which is the box's own. */
private fun isPlainBackspace(e: android.view.KeyEvent) =
    e.keyCode == android.view.KeyEvent.KEYCODE_DEL && !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed

/**
 * Where the emoji just before [cursor] starts, for a Backspace key to take all of it: one with a skin
 * tone, a flag or a family is several characters, and the box itself takes the last of them only.
 * Null when there is none, or it is a single character, which the box takes whole.
 */
internal fun emojiBefore(text: String, cursor: Int): Int? {
    if (cursor <= 0 || cursor > text.length) return null
    val start = java.text.BreakIterator.getCharacterInstance().run { setText(text); preceding(cursor) }
    if (start < 0 || text.codePointCount(start, cursor) < 2) return null
    // The emoji's own blocks (skin tones and flag letters among them), "show as an emoji", a key's outline.
    val isEmoji = text.substring(start, cursor).codePoints().anyMatch { it in 0x1F000..0x1FBFF || it == 0xFE0F || it == 0x20E3 }
    return if (isEmoji) start else null
}

/** What a picker handed back: [ok] is false when the person backed out. */
class Picked(val ok: Boolean, val uris: List<Uri>)

/** The system photo picker (photos and videos, up to ten). */
private class PickMedia : androidx.activity.result.contract.ActivityResultContract<Unit, Picked>() {
    private val inner = ActivityResultContracts.PickMultipleVisualMedia(10)
    override fun createIntent(context: android.content.Context, input: Unit) =
        inner.createIntent(context, PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    override fun parseResult(resultCode: Int, intent: android.content.Intent?) =
        Picked(resultCode == android.app.Activity.RESULT_OK, inner.parseResult(resultCode, intent))
}

/** Any files, from the system file picker. */
private class PickFiles : androidx.activity.result.contract.ActivityResultContract<Unit, Picked>() {
    private val inner = ActivityResultContracts.OpenMultipleDocuments()
    override fun createIntent(context: android.content.Context, input: Unit) = inner.createIntent(context, arrayOf("*/*"))
    override fun parseResult(resultCode: Int, intent: android.content.Intent?) =
        Picked(resultCode == android.app.Activity.RESULT_OK, inner.parseResult(resultCode, intent))
}

/**
 * Photos & videos / Files, opening just above the message pill from its + end. A menu of its
 * own rather than Material's dropdown, which takes focus: that put the keyboard away under it
 * and left the menu standing high above the box. This one leaves the keyboard as it is and
 * keeps to the pill, wherever the pill is.
 */
@Composable
private fun AttachMenu(onDismiss: () -> Unit, onMedia: () -> Unit, onFiles: () -> Unit, onPaste: (() -> Unit)?) {
    val c = Matty.colors
    val density = LocalDensity.current
    val position = remember(density) {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ): androidx.compose.ui.unit.IntOffset {
                // The anchor is the inside of the pill (6dp in, 4dp down from its edges); the menu
                // opens from the + end, which is the right in right-to-left languages.
                val nudge = with(density) { 2.dp.roundToPx() }
                val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) anchorBounds.right - popupContentSize.width + nudge
                    else anchorBounds.left - nudge
                val y = anchorBounds.top - popupContentSize.height - with(density) { 12.dp.roundToPx() }
                return androidx.compose.ui.unit.IntOffset(x.coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width)), maxOf(0, y))
            }
        }
    }
    androidx.compose.ui.window.Popup(
        popupPositionProvider = position,
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(focusable = false),
    ) {
        val shown = remember { androidx.compose.animation.core.MutableTransitionState(false) }.apply { targetState = true }
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
        AnimatedVisibility(
            shown,
            enter = fadeIn() + scaleIn(androidx.compose.animation.core.spring(0.8f, androidx.compose.animation.core.Spring.StiffnessMediumLow),
                initialScale = 0.85f, transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 1f)),
        ) {
            Column(
                Modifier.padding(4.dp).shadow(10.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(c.pill)
                    // Announced as it opens: the menu doesn't take focus, so the keyboard can stay.
                    .semantics { paneTitle = "Attach" }
                    .width(androidx.compose.foundation.layout.IntrinsicSize.Max).padding(vertical = 6.dp),
            ) {
                AttachRow(Icons.Outlined.Image, "Photos & videos", onMedia)
                AttachRow(Icons.Outlined.AttachFile, "Files", onFiles)
                // Only while something was copied that a message can take.
                if (onPaste != null) AttachRow(Icons.Outlined.ContentPaste, "Paste picture", onPaste)
            }
        }
    }
}

@Composable
private fun AttachRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 22.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.icon, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = c.title, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * The server's pictures in the message box, each drawn over its room from where the text was laid
 * out, the size messages draw them. One that hasn't loaded, or fails, leaves its room empty. The
 * layout gives each room from the field's left edge in either direction, and the field fills this
 * box, so each picture is placed from the box's left edge: a Start alignment or Modifier.offset
 * would mirror it in a right-to-left layout.
 */
@Composable
private fun BoxScope.BoxPictures(pictures: List<BoxPicture>, layout: androidx.compose.runtime.State<TextLayoutResult?>, customs: Map<String, CustomEmoji>, fontSize: androidx.compose.ui.unit.TextUnit) {
    if (pictures.isEmpty()) return
    val repo = LocalRepo.current
    val density = LocalDensity.current
    val sizePx = with(density) { (if (fontSize.isSp) fontSize else 16.sp).toPx() } * BoxEmoji.PictureEm
    val size = with(density) { sizePx.toDp() }
    for ((i, p) in pictures.withIndex()) androidx.compose.runtime.key(i) {
        val emoji = customs[p.name]
        if (emoji != null) AsyncImage(
            model = repo.client.customEmojiUrl(emoji.id), contentDescription = null,
            modifier = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset {
                val l = layout.value
                // Laid out for another text (a frame behind): out of sight until the next layout.
                if (l == null || l.layoutInput.text.text.getOrNull(p.at) != BoxEmoji.Room) return@absoluteOffset IntOffset(0, -100_000)
                val room = l.getBoundingBox(p.at)
                val line = l.getLineForOffset(p.at)
                BoxEmoji.pictureAt(room.left, room.right, l.getLineTop(line), l.getLineBottom(line), sizePx).round()
            }.size(size),
        )
    }
}

/**
 * GIF and emoji while the box is empty. With something to send, the emoji button stays where
 * it is and the send button grows out of it into one accent pill, MarkOut's split button: the
 * left half floats the server's custom emoji above the box, the right half sends. The emoji
 * button floats them from an empty box too, and while they're open it turns into a keyboard
 * button to go back to typing.
 */
@Composable
private fun SendCluster(
    hasContent: Boolean,
    gifs: Boolean,
    hasCustomEmoji: Boolean,
    emojiOpen: Boolean,
    onGif: () -> Unit,
    onEmoji: () -> Unit,
    onSend: () -> Unit,
    /** An edit is on its way to the server: the button says so and waits. */
    busy: Boolean = false,
) {
    val c = Matty.colors
    val showEmoji = !hasContent || hasCustomEmoji
    val pill by animateColorAsState(if (hasContent) c.accent else Color.Transparent, label = "sendPill")
    val emojiTint by animateColorAsState(if (hasContent) c.onAccent else c.icon, label = "emojiTint")
    val grow = expandHorizontally(Matty.PillSpring, expandFrom = Alignment.Start) + fadeIn()
    val fold = shrinkHorizontally(Matty.PillSpring, shrinkTowards = Alignment.Start) + fadeOut()
    Row(verticalAlignment = Alignment.CenterVertically) {
        AnimatedVisibility(gifs && !hasContent, enter = expandHorizontally(Matty.PillSpring, expandFrom = Alignment.End) + fadeIn(),
            exit = shrinkHorizontally(Matty.PillSpring, shrinkTowards = Alignment.End) + fadeOut()) {
            ComposerIcon(Icons.Outlined.Gif, "GIFs", onClick = onGif)
        }
        Row(
            Modifier.padding(vertical = 4.dp, horizontal = 2.dp).height(44.dp).clip(RoundedCornerShape(22.dp)).background(pill),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(showEmoji, enter = grow, exit = fold) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onEmoji)
                    .semantics { contentDescription = emojiButton(emojiOpen, hasCustomEmoji).label },
                    contentAlignment = Alignment.Center) {
                    AnimatedContent(emojiOpen, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.6f)) togetherWith fadeOut() }, label = "emojiIcon") { open ->
                        Icon(if (open) Icons.Outlined.Keyboard else Icons.Outlined.EmojiEmotions, null, tint = emojiTint,
                            modifier = Modifier.size(if (hasContent) 23.dp else 26.dp))
                    }
                }
            }
            AnimatedVisibility(hasContent && showEmoji, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.width(1.dp).height(22.dp).background(c.onAccent.copy(alpha = 0.3f)))
            }
            AnimatedVisibility(hasContent, enter = grow, exit = fold) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = !busy, onClick = onSend).semantics { contentDescription = if (busy) "Saving" else "Send" },
                    contentAlignment = Alignment.Center) {
                    if (busy) androidx.compose.material3.LoadingIndicator(Modifier.size(24.dp), color = c.onAccent)
                    else Icon(Icons.AutoMirrored.Outlined.Send, null, tint = c.onAccent, modifier = Modifier.size(21.dp))
                }
            }
        }
    }
}

@Composable
private fun ComposerIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        Modifier.padding(vertical = 2.dp).size(48.dp).clip(CircleShape).then(modifier)
            .clickable(interactionSource = null, indication = androidx.compose.material3.ripple(), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = Matty.colors.icon, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun UploadChip(up: PendingUpload, onRemove: () -> Unit) {
    val c = Matty.colors
    val context = LocalContext.current
    val compressing = up.compressing
    Box(Modifier.size(84.dp).clip(RoundedCornerShape(16.dp)).background(c.pill).semantics(mergeDescendants = true) {
        contentDescription = up.name + when {
            up.failed -> ", failed"
            compressing != null -> ", " + ceo.villa.matty.data.media.compressingWords(compressing)
            up.info == null -> ", uploading"
            else -> ", ready"
        }
    }) {
        when {
            up.mime.startsWith("image/") ->
                AsyncImage(model = up.uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(84.dp))
            up.mime.startsWith("video/") -> {
                // A frame from the video (the image loader can't read one), with a play mark, so a
                // picked video is plainly there rather than a blank tile. While it is made smaller the
                // compress sign stands there instead.
                val frame by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, up.uri) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { context.contentResolver.loadThumbnail(up.uri, android.util.Size(240, 240), null).asImageBitmap() }.getOrNull()
                    }
                }
                frame?.let { androidx.compose.foundation.Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.size(84.dp)) }
                    ?: Icon(Icons.Outlined.Movie, null, tint = c.textSecondary, modifier = Modifier.align(Alignment.Center).size(30.dp))
                if (compressing == null) Box(Modifier.align(Alignment.Center).size(28.dp).background(Color(0x99000000), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.PlayArrow, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
            else -> Column(Modifier.padding(8.dp)) {
                Icon(Icons.Outlined.InsertDriveFile, null, tint = c.accent)
                Text(up.name, style = MaterialTheme.typography.labelSmall, color = c.text, maxLines = if (up.size > 0) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (up.size > 0) Text(humanSize(up.size), style = MaterialTheme.typography.labelSmall, color = c.textSecondary, maxLines = 1)
            }
        }
        // A video's size sits over its frame; a document's goes under its name instead (below).
        if (up.size > 0 && up.mime.startsWith("video/") && compressing == null) {
            Text(humanSize(up.size), color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = if (up.info == null && !up.failed) 14.dp else 6.dp)
                    .background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
        }
        // While a video is made smaller: a compress sign over how far along, over its frame; then the upload as for any file.
        if (compressing != null && !up.failed) {
            Column(Modifier.align(Alignment.Center).background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.Compress, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Text(ceo.villa.matty.data.media.compressingPercent(compressing), color = Color.White, style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, softWrap = false)
            }
        }
        if (up.info == null && !up.failed) {
            LinearProgressIndicator(progress = { compressing ?: up.progress }, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp))
        }
        Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp).clip(CircleShape).background(c.scrim).clickable(onClick = onRemove), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Close, "Remove", tint = c.title, modifier = Modifier.size(14.dp))
        }
        if (up.failed) Box(Modifier.matchParentSize().background(c.error.copy(alpha = 0.35f)))
    }
}

@Composable
private fun SuggestionCard(
    s: Suggest?,
    onUser: (String, User) -> Unit,
    onChannel: (String, Channel) -> Unit,
    onEmoji: (String, String) -> Unit,
    onCommand: (AutocompleteSuggestion) -> Unit,
) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val statuses by repo.statuses.collectAsState()
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(Matty.CardShape).background(c.pill).pointerInput(Unit) {}) {
        LazyColumn(Modifier.heightIn(max = 260.dp).padding(vertical = 6.dp)) {
            when (s) {
                is Suggest.Users -> items(s.list, key = { it.id }) { u ->
                    SuggestRow(onClick = { onUser(s.token, u) }) {
                        Avatar(repo.avatarUrl(u.id), repo.nameOf(u), 32.dp, status = statuses[u.id], ringColor = c.pill)
                        Spacer(Modifier.width(10.dp))
                        Text(repo.nameOf(u), color = c.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(6.dp))
                        Text("@${u.username}", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (u.isBot) BotTag()
                    }
                }
                is Suggest.Channels -> items(s.list, key = { it.id }) { ch ->
                    SuggestRow(onClick = { onChannel(s.token, ch) }) {
                        Icon(Icons.Outlined.Tag, null, tint = c.textSecondary)
                        Spacer(Modifier.width(10.dp))
                        Text(ch.displayName, color = c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(6.dp))
                        Text("~${ch.name}", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    }
                }
                is Suggest.Emojis -> {
                    items(s.custom, key = { "c:" + it.id }) { e ->
                        SuggestRow(onClick = { onEmoji(s.token, e.name) }) {
                            AsyncImage(model = repo.client.customEmojiUrl(e.id), contentDescription = null, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(":${e.name}:", color = c.title, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    items(s.list, key = { "u:" + it.unicode }) { e ->
                        SuggestRow(onClick = { onEmoji(s.token, e.name) }) {
                            Text(e.unicode, style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.width(10.dp))
                            Text(":${e.name}:", color = c.title, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                is Suggest.Commands -> items(s.list) { cmd ->
                    SuggestRow(onClick = { onCommand(cmd) }) {
                        Box(Modifier.size(32.dp).background(c.selected, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Terminal, null, tint = c.icon, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Row {
                                Text(commandLabel(cmd), color = c.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                if (cmd.hint.isNotBlank()) Text("  ${cmd.hint}", color = c.textTertiary, style = MaterialTheme.typography.bodyMedium)
                            }
                            if (cmd.description.isNotBlank()) Text(cmd.description, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        }
                    }
                }
                null -> {}
            }
        }
    }
}

/**
 * What picking a command suggestion leaves in the box. Mattermost gives the whole command so far
 * without its slash ("code", "call start", "call start " for an argument's hint), so the slash goes
 * back on, and a space follows, ready for what comes next.
 */
internal fun completeCommand(complete: String): String {
    val c = complete.trimStart().removePrefix("/")
    return "/" + if (c.endsWith(' ')) c else "$c "
}

/** A suggestion's name in the list: a command itself with its slash ("/code"), a subcommand bare ("start"). */
internal fun commandLabel(s: ceo.villa.matty.data.api.AutocompleteSuggestion): String {
    val whole = s.complete.trim().removePrefix("/")
    return when {
        s.suggestion.isBlank() -> "/$whole"
        !whole.contains(' ') -> "/" + s.suggestion.removePrefix("/")
        else -> s.suggestion
    }
}

@Composable
private fun SuggestRow(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Suppress("unused")
private val keep = listOf(expandHorizontally(), shrinkHorizontally())
