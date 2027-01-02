package ceo.villa.matty.ui.chat

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import ceo.villa.matty.data.media.OutgoingMedia
import ceo.villa.matty.data.media.limitWords
import ceo.villa.matty.data.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** Mattermost takes at most this many files with one message. */
internal const val FILES_PER_MESSAGE = 10

internal fun tooManyFiles(left: Int) =
    "A message can have $FILES_PER_MESSAGE files, so " + (if (left == 1) "one more wasn't added." else "$left more weren't added.")

/** What is said of a file over the server's [limit], before it is uploaded for nothing. */
internal fun tooBigHere(name: String, limit: Long) = "$name is too big. This server takes files of up to ${limitWords(limit)}."

/** What the keyboard is told the message box takes besides text. */
internal val PICTURE_TYPES = arrayOf("image/png", "image/jpeg", "image/gif", "image/webp", "image/*")

private fun isPicture(type: String) = type.startsWith("image/", ignoreCase = true)

/** Whether a clip of these kinds has a picture to attach. */
internal fun holdsPicture(types: List<String>) = types.any(::isPicture)

/** Whether plain Paste means the clip's picture: words copied along with a picture are pasted as words. */
internal fun pastesPicture(types: List<String>) = holdsPicture(types) && types.none { it.equals("text/plain", ignoreCase = true) }

/** A picture from the keyboard or the clipboard; [release] once it has been read. */
internal class HandedPicture(val uri: Uri, val type: String?, val release: () -> Unit = {})

/** The clipboard, asked only for pictures. Which kinds it holds can be asked without reading it. */
internal class PictureClipboard(context: Context) {
    private val service = context.applicationContext.getSystemService(ClipboardManager::class.java)

    fun types(): List<String> = runCatching {
        service?.primaryClipDescription?.let { d -> List(d.mimeTypeCount) { d.getMimeType(it) } }
    }.getOrNull().orEmpty()

    /** Reads the clipboard: Android tells the person that Matty did. */
    fun pictures(): List<HandedPicture> {
        val clip = runCatching { service?.primaryClip }.getOrNull() ?: return emptyList()
        // One type of the clip speaks for its picture only when there is a single picture in it.
        val only = types().filter(::isPicture).singleOrNull()?.takeIf { clip.itemCount == 1 }
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.filter { it.scheme == "content" }.map { HandedPicture(it, only) }
    }
}

/**
 * The pictures pasted into message boxes. Each is copied into the app's own folder at once: what
 * the keyboard or the clipboard lends can be taken back before the message is sent. A copy lives
 * as long as its chip; one left by an app that was ended goes with the next start
 * ([OutgoingMedia.sweep]). Used from the main thread.
 */
internal object PastedPictures {
    class Copy(val file: File, val name: String, val mime: String)

    private val copies = HashMap<Uri, Copy>()
    /** Copied, and not yet behind a chip. */
    private val onTheirWay = HashSet<Uri>()

    /** What is known of a picture that was pasted; null for any other file. */
    fun of(uri: Uri): Copy? = copies[uri]

    class Taken(val uris: List<Uri>, val notices: List<String>)

    /** Copies [handed], each up to the server's [limit]; what can't be taken is told in the notices. */
    suspend fun take(context: Context, handed: List<HandedPicture>, limit: Long?): Taken {
        val cr = context.contentResolver
        val dir = OutgoingMedia.dir(context)
        val uris = ArrayList<Uri>()
        val notices = LinkedHashSet<String>()
        for (picture in handed) {
            var kept: File? = null
            val copy = try {
                runCatchingCancellable {
                    withContext(Dispatchers.IO) {
                        val type = cr.getType(picture.uri)?.takeIf(::isPicture) ?: picture.type
                        if (type == null || !isPicture(type)) return@withContext null
                        OutgoingMedia.sweep(dir)
                        dir.mkdirs()
                        val file = File(dir, "pasted-" + UUID.randomUUID()).also { kept = it }
                        val max = limit ?: UNTOLD_LIMIT
                        val whole = (cr.openInputStream(picture.uri) ?: throw java.io.IOException("Can't open the picture")).use { from ->
                            file.outputStream().use { to -> copyUpTo(from, to, max) }
                        }
                        if (whole) Copy(file, "picture." + type.substringAfter('/').substringBefore('+').takeIf { it.isNotEmpty() && it.all(Char::isLetterOrDigit) }.let { it ?: "png" }, type)
                        else { file.delete(); notices += tooBigHere("That picture", max); null }
                    }
                }.onFailure { kept?.delete(); notices += "Couldn't paste that picture. Try copying it again." }.getOrNull()
            } catch (e: kotlinx.coroutines.CancellationException) {
                kept?.delete()
                throw e
            } finally {
                runCatching { picture.release() }
            }
            if (copy == null) continue
            val uri = Uri.fromFile(copy.file)
            copies[uri] = copy
            onTheirWay += uri
            uris += uri
        }
        if (uris.isEmpty() && notices.isEmpty()) notices += "There's no picture to paste."
        return Taken(uris, notices.toList())
    }

    /** [uris] have their chips, or never will: a copy that has none goes. */
    fun settled(uris: List<Uri>) {
        if (onTheirWay.removeAll(uris.toSet())) tidy()
    }

    /** Deletes the copies no chip shows any more: sent, or removed. */
    fun tidy() {
        copies.keys.filter { it !in onTheirWay && !Drafts.holds(it) }.forEach { copies.remove(it)?.file?.delete() }
    }

    /** The session is over: every copy goes. */
    fun forget() {
        copies.values.forEach { it.file.delete() }
        copies.clear()
        onTheirWay.clear()
    }

    /** Mattermost's own limit when an admin sets none, for a server that hasn't said. */
    private const val UNTOLD_LIMIT = 100L shl 20
}

/** Copies [from] into [to]; false as soon as there is more than [max] bytes of it. */
internal fun copyUpTo(from: InputStream, to: OutputStream, max: Long): Boolean {
    val buf = ByteArray(64 * 1024)
    var copied = 0L
    while (true) {
        val n = from.read(buf)
        if (n < 0) return true
        copied += n
        if (copied > max) return false
        to.write(buf, 0, n)
    }
}

/** Ctrl+V, or a keyboard's own Paste key. */
internal fun isPasteKey(e: android.view.KeyEvent) =
    e.keyCode == android.view.KeyEvent.KEYCODE_PASTE || e.keyCode == android.view.KeyEvent.KEYCODE_V && e.isCtrlPressed && !e.isAltPressed && !e.isShiftPressed

/**
 * Around a text field: the keyboard may hand over pictures (a GIF, a sticker, one just copied),
 * and Paste in the text's own menu takes the clipboard's picture when there is one. [deselect]
 * lets go of the words that were selected for such a Paste, as a Paste of words does.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PictureInput(clipboard: PictureClipboard, onPictures: (List<HandedPicture>) -> Unit, deselect: () -> Unit, field: @Composable () -> Unit) {
    val take by rememberUpdatedState(onPictures)
    val letGo by rememberUpdatedState(deselect)
    val interceptor = remember {
        PlatformTextInputInterceptor { request, next ->
            next.startInputMethod(object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                    val text = request.createInputConnection(outAttributes)
                    outAttributes.contentMimeTypes = PICTURE_TYPES
                    return PictureConnection(text) { take(listOf(it)) }
                }
            })
        }
    }
    val menu = LocalTextToolbar.current
    val context = LocalContext.current
    val toolbar = remember(menu, clipboard, context) {
        PicturePasteMenu(menu, clipboard::types, { letGo() }, { pressedByService(context) }) { take(clipboard.pictures()) }
    }
    InterceptPlatformTextInput(interceptor) { CompositionLocalProvider(LocalTextToolbar provides toolbar, content = field) }
}

/** The field's own connection to the keyboard, that also takes a picture. */
private class PictureConnection(text: InputConnection, private val onPicture: (HandedPicture) -> Unit) : InputConnectionWrapper(text, false) {
    override fun commitContent(content: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
        val description = content.description
        val type = List(description.mimeTypeCount) { description.getMimeType(it) }.firstOrNull(::isPicture) ?: return false
        val lent = flags and InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0
        if (lent && runCatching { content.requestPermission() }.isFailure) return false
        onPicture(HandedPicture(content.contentUri, type) { if (lent) content.releasePermission() })
        return true
    }
}

/** Whether something presses for the person, such as a screen reader or switches: what it does to the text comes without a touch. */
private fun pressedByService(context: Context): Boolean {
    val service = context.getSystemService(AccessibilityManager::class.java) ?: return false
    return service.isTouchExplorationEnabled || service.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { it.isAccessibilityTool }
}

/**
 * The text's menu, whose Paste takes the clipboard's picture when that is what was copied ([types]),
 * and then closes, as it does after a Paste of words. The field would ask for it again by itself,
 * as its text is still the same: words that were selected are let go ([deselect]), and the menu
 * stays away until the field closes it for its own reasons, which the next touch or letter is.
 * Not so when something presses for the person ([pressedFor]): a screen reader's long press asks for
 * the menu without any touch before it, and has to get it.
 */
internal class PicturePasteMenu(private val menu: TextToolbar, private val types: () -> List<String>, private val deselect: () -> Unit, private val pressedFor: () -> Boolean, private val paste: () -> Unit) : TextToolbar {
    private var done = false

    // The field closes only a menu that is said to be there.
    override val status: TextToolbarStatus get() = if (done) TextToolbarStatus.Shown else menu.status
    override fun hide() {
        done = false
        menu.hide()
    }

    private fun pasteOr(text: (() -> Unit)?, copy: (() -> Unit)?, all: (() -> Unit)?) = if (!pastesPicture(types())) text else ({
        paste()
        menu.hide()
        if (copy != null) deselect()
        // A cursor in the text has a handle, and a tap on that asks for the menu just the same.
        done = (copy != null || all == null) && !pressedFor()
    })

    override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
        if (!done) menu.showMenu(rect, onCopyRequested, pasteOr(onPasteRequested, onCopyRequested, onSelectAllRequested), onCutRequested, onSelectAllRequested)
    }

    override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?, onAutofillRequested: (() -> Unit)?) {
        if (!done) menu.showMenu(rect, onCopyRequested, pasteOr(onPasteRequested, onCopyRequested, onSelectAllRequested), onCutRequested, onSelectAllRequested, onAutofillRequested)
    }
}

/** The clipboard as this message box asks it. */
@Composable
internal fun rememberPictureClipboard(): PictureClipboard {
    val context = LocalContext.current
    return remember(context) { PictureClipboard(context) }
}
