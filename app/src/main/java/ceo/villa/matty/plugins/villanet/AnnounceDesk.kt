package ceo.villa.matty.plugins.villanet

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ceo.villa.matty.container
import ceo.villa.matty.data.media.DrawnAs
import ceo.villa.matty.data.media.OutgoingMedia
import ceo.villa.matty.data.repo.ChatRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** The pictures of a card, each with its address in it. */
internal enum class CardPicture(val label: String, val of: (VnCard) -> String, val put: (VnCard, String) -> VnCard) {
    Image("Picture", { it.image }, { c, url -> c.copy(image = url) }),
    Thumb("Small picture in the corner", { it.thumb }, { c, url -> c.copy(thumb = url) }),
    AuthorIcon("Picture beside the author", { it.authorIcon }, { c, url -> c.copy(authorIcon = url) }),
    FooterIcon("Picture beside the footer", { it.footerIcon }, { c, url -> c.copy(footerIcon = url) }),
}

/**
 * An announcement being written: [now] as it stands, [was] as the server has it (null for a new
 * one). [like] is what the server sent of the one it was made from: see [announcementSent].
 */
@Stable
internal class AnnounceDraft(private val opened: VnAnnouncement, val was: Announcement?, val like: JsonObject? = was?.raw) {
    var now by mutableStateOf(opened)
        private set
    /** Change the copies already posted too. */
    var editLast by mutableStateOf(false)
    /** What is on its way: [SAVING], [TESTING], or the name of a [CardPicture]; null for nothing. */
    var busy by mutableStateOf<String?>(null)
    var trouble by mutableStateOf<String?>(null)
    var said by mutableStateOf<String?>(null)

    /** The private ones among the channels picked here: the announcement itself only has their names. */
    var privatePicked by mutableStateOf(emptySet<String>())

    val changed: Boolean get() = tidied(now) != tidied(opened)
    /** Whether it has a history. The newest line may be of a channel it couldn't be posted in while its copies stand in the others, so any will do: the server changes those that stand. */
    val hasCopy: Boolean get() = was?.view?.last != null

    fun change(with: (VnAnnouncement) -> VnAnnouncement) {
        now = with(now)
        trouble = null
        said = null
    }

    fun card(with: (VnCard) -> VnCard) = change { it.copy(card = with(it.card)) }
    fun schedule(with: (VnAnnounceSchedule) -> VnAnnounceSchedule) = change { it.copy(schedule = with(it.schedule)) }

    companion object {
        const val SAVING = "save"
        const val TESTING = "test"
    }
}

/**
 * The announcement being written, kept here so that what was typed outlives its page: a message
 * opened from a notification (on another server too), a picture being chosen. Like a message's
 * draft it is in memory only. What is asked of the server for it runs on the session's scope.
 */
internal class AnnounceDesk(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private val _draft = MutableStateFlow<AnnounceDraft?>(null)
    val draft: StateFlow<AnnounceDraft?> = _draft

    /** The largest picture the server keeps for a card. */
    private val pictureMost = 2 * 1024 * 1024

    /** What is being written on each server, by its id. */
    private val held = HashMap<String, AnnounceDraft>()

    /** Moves when one was saved: a list read before is out of date. */
    var saves by mutableIntStateOf(0)
        private set

    override fun attached(repo: ChatRepository, api: VillaNetApi) {
        tidy()
        _draft.value = held[repo.server.id]
    }

    override fun forget() {
        // The server was left before it answered a save: brought back, a new one could be saved twice.
        _draft.value?.let { if (it.busy == AnnounceDraft.SAVING) held.values.remove(it) }
        _draft.value = null
        tidy()
    }

    /** What was being written on a server signed out of goes. */
    private fun tidy() { held.keys.retainAll(plugin.app.container.sessionStore.servers.value.mapTo(HashSet()) { it.id }) }

    private fun put(d: AnnounceDraft?) {
        repo?.server?.id?.let { if (d == null) held.remove(it) else held[it] = d }
        _draft.value = d
    }

    fun write(a: VnAnnouncement, was: Announcement? = null, like: JsonObject? = was?.raw) = put(AnnounceDraft(a, was, like))

    fun close() = put(null)

    fun origin(): String = repo?.client?.baseUrl?.trimEnd('/').orEmpty()

    fun save(d: AnnounceDraft) {
        if (d.busy != null) return
        announceProblem(d.now, d.was?.view, System.currentTimeMillis(), origin())?.let { d.trouble = it; return }
        working(d, AnnounceDraft.SAVING, "Couldn't save it") { api, repo ->
            val copies = d.editLast && d.hasCopy
            val saved = api.saveAnnouncement(tidied(d.now), d.like, copies)
            saves++
            if (_draft.value === d) put(null)
            repo.emitNotice(savedWords(saved, copies))
        }
    }

    fun test(d: AnnounceDraft) {
        if (d.busy != null) return
        contentProblem(d.now, origin())?.let { d.trouble = it; return }
        working(d, AnnounceDraft.TESTING, "Couldn't send the test") { api, _ ->
            val warnings = api.testAnnouncement(tidied(d.now), d.like)
            d.said = (listOf("A test is in your own messages. It notified nobody else.") + warnings).joinToString(" ")
        }
    }

    /** Puts the picture at [uri] on the server and its address in the card, without its hidden details. A photo the server would find too large is made to fit. */
    fun upload(d: AnnounceDraft, place: CardPicture, uri: Uri) {
        if (d.busy != null) return
        working(d, place.name, "Couldn't add the picture") { api, _ ->
            val mime = plugin.app.contentResolver.getType(uri).orEmpty()
            val made = OutgoingMedia.prepare(plugin.app, uri, mime, drawnAs = DrawnAs.Webp) as? OutgoingMedia.Outcome.Ready
            if (made == null || !made.mime.startsWith("image/")) {
                made?.discard()
                d.trouble = "That picture can't be used here."
                return@working
            }
            try {
                val fits = made.size <= pictureMost
                // Only a photo: a drawing would lose its sharp edges, and a moving picture its movement.
                val bytes = if (fits || made.mime in PHOTO_TYPES) withContext(Dispatchers.IO) { made.bytes().let { if (fits) it else photoToFit(it, pictureMost) } } else null
                if (bytes == null) { d.trouble = "The picture is larger than 2 MB. Choose a smaller one."; return@working }
                val url = api.uploadAnnouncePicture(bytes, if (fits) made.mime else FIT_TYPE)
                d.card { place.put(it, url) }
            } finally {
                made.discard()
            }
        }
    }

    private fun working(d: AnnounceDraft, what: String, failure: String, work: suspend (VillaNetApi, ChatRepository) -> Unit) {
        val r = repo ?: return
        val api = asking
        if (api == null) { d.trouble = VillaNetApi.notAnswering(plugin.shownName); return }
        d.busy = what
        d.trouble = null
        d.said = null
        r.scope.launch {
            try {
                work(api, r)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                d.trouble = refusalOf(r, failure, e)
            } finally {
                d.busy = null
            }
        }
    }
}

/** The longest sides tried for a photo that has to fit, the largest first: a card shows it no wider than a phone. */
private val FIT_SIDES = listOf(2048, 1600, 1080, 720)

/** The size a picture of [width] by [height] is drawn at to have no side longer than [side]. Never larger than it was. */
internal fun sizeWithin(width: Int, height: Int, side: Int): Pair<Int, Int> {
    val long = maxOf(width, height)
    if (long <= side) return width to height
    return maxOf(1, (width.toLong() * side / long).toInt()) to maxOf(1, (height.toLong() * side / long).toInt())
}

/** What a photo comes as: a JPEG from the camera, or the WebP Matty made of a HEIC and the like. */
private val PHOTO_TYPES = setOf("image/jpeg", "image/webp")

/** What [photoToFit] makes, at a quality that looks like a JPEG of 85. Every plugin with announcements takes it. */
private const val FIT_TYPE = "image/webp"
private const val FIT_QUALITY = 88

/** [photo] drawn again as a WebP, no larger than [most] bytes; null when it can't be read or made to fit, or when it moves. */
private fun photoToFit(photo: ByteArray, most: Int): ByteArray? {
    for (side in FIT_SIDES) {
        val drawn = try {
            // Its turn is applied as it is read, so nothing of the old file has to go along.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(photo))) { decoder, info, _ ->
                if (info.isAnimated) throw java.io.IOException("It moves")
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val (w, h) = sizeWithin(info.size.width, info.size.height, side)
                decoder.setTargetSize(w, h)
            }
        } catch (e: java.io.IOException) {
            return null
        } catch (e: OutOfMemoryError) {
            continue
        }
        val made = ByteArrayOutputStream().also { drawn.compress(Bitmap.CompressFormat.WEBP_LOSSY, FIT_QUALITY, it) }.toByteArray()
        drawn.recycle()
        if (made.isNotEmpty() && made.size <= most) return made
    }
    return null
}
