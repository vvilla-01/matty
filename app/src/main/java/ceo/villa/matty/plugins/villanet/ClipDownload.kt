package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.net.Downloader
import ceo.villa.matty.data.net.TransportPolicy
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URLDecoder

/** What a failed download of a clip is said as, with the server's sentence after it when it gave one. */
internal const val CLIP_DOWNLOAD_FAILED = "Couldn't download the clip"

/** Said once a clip is saved. */
internal const val CLIP_SAVED = "Saved to Movies/Matty."

/**
 * Whether the clip viewer offers Download: the clip says it may be downloaded (the server's admin
 * allows downloads and its streamer has not stopped them) and the reader is linked. Let-in and
 * locked readers get no downloads.
 */
internal fun clipDownloadShown(clip: VnClip?, access: VnAccess?): Boolean = clip?.canDownload == true && access?.linked == true

/** What the Download button says: "Download", or while the clip comes down, how far it has got. */
internal fun downloadWords(percent: Int?): String = if (percent == null) "Download" else "$percent%"

/** What a tap on the button does, and what a screen reader hears it called: while the clip comes down, it stops it. */
internal fun downloadTapWords(percent: Int?): String = if (percent == null) "Download" else "Cancel download"

/** The widest words the button can show: it keeps their width, so it never narrows while it counts. */
internal val DOWNLOAD_RESERVED = listOf(downloadWords(null), downloadWords(100))

/** Only for reading the query of a path the server gave: never asked. */
private val SOMEWHERE = "https://somewhere.invalid/".toHttpUrl()

/** The ticket's `t` from the address the server gave (a path, or a whole address): nothing else of it is used. */
internal fun ticketValue(url: String): String? =
    SOMEWHERE.resolve(url.trim())?.queryParameter("t")?.takeIf { TICKET.matches(it) }

private val TICKET = Regex("^[A-Za-z0-9._~-]{1,256}$")

/**
 * Where the download goes after the ticket is spent: the redirect's [location], resolved against
 * the address of the answer that carried it ([from]; the server makes it relative to that), and
 * taken only when it is this plugin's download route under [base] (the plugin's base on this
 * server, a subpath kept) on the exact same origin, with an address `d`. Null for anything else,
 * which is then never asked.
 */
internal fun clipDownloadNext(base: HttpUrl, from: HttpUrl, location: String?): HttpUrl? {
    if (location.isNullOrBlank()) return null
    val next = from.resolve(location.trim()) ?: return null
    val route = base.newBuilder().addPathSegments("api/v1/clips/download").build().encodedPath
    return next.takeIf {
        TransportPolicy.sameOrigin(it, base) && it.encodedPath == route && it.encodedFragment == null &&
            !it.queryParameter("d").isNullOrEmpty() && it.queryParameter("t") == null
    }
}

/** The longest name a saved clip gets, in UTF-8 bytes with its ".mp4": under the file system's 255, with room for Android's " (1)". */
internal const val CLIP_NAME_MAX_BYTES = 240

/** When the clip was made, as the end of the server's name says it (" - yyyy-MM-dd HHmm"). */
private val CLIP_WHEN = Regex(""" - \d{4}-\d{2}-\d{2} \d{4}$""")

/**
 * The name a downloaded clip is saved under: the one the server's Content-Disposition gives (the
 * UTF-8 `filename*` before the plain `filename`), made a bare, harmless file name
 * ([Downloader.safeName]), always ending in .mp4; `clip-<id>.mp4` when it gives none. A name too
 * long for [CLIP_NAME_MAX_BYTES] loses the end of its title, never when the clip was made, and is
 * cut between characters.
 */
internal fun clipFileName(disposition: String?, id: String): String {
    val d = disposition.orEmpty()
    val utf8 = Regex("""filename\*\s*=\s*UTF-8''([^;\s]+)""", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)
        ?.let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrNull() }
    val plain = Regex("""filename\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)
    val raw = (utf8 ?: plain).orEmpty().trim()
    val whole = raw.removeSuffix(".mp4").removeSuffix(".MP4")
    val made = CLIP_WHEN.find(whole)?.value.orEmpty()
    val head = Downloader.safeName(whole.removeSuffix(made)).dropLoneHalf().trim()
    if (raw.isEmpty() || head.isEmpty() || head == "file") return "clip-$id.mp4"
    val room = CLIP_NAME_MAX_BYTES - "$made.mp4".toByteArray().size
    val kept = head.fitBytes(room)
    val stem = if (kept.length == head.length) kept else kept.trimEnd { it == ' ' || it == '-' }
    return "$stem$made.mp4"
}

/** This, without a last character cut in half (a high surrogate left at the end by a cut). */
private fun String.dropLoneHalf(): String = if (isNotEmpty() && Character.isHighSurrogate(last())) dropLast(1) else this

/** The longest start of this that takes at most [bytes] in UTF-8, ending between characters. */
private fun String.fitBytes(bytes: Int): String {
    var used = 0
    var end = 0
    while (end < length) {
        val cp = codePointAt(end)
        val size = when {
            cp < 0x80 -> 1
            cp < 0x800 -> 2
            cp < 0x10000 -> 3
            else -> 4
        }
        if (used + size > bytes) break
        used += size
        end += Character.charCount(cp)
    }
    return substring(0, end)
}
