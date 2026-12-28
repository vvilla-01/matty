package ceo.villa.matty.data.net

import android.webkit.MimeTypeMap
import java.security.SecureRandom

/**
 * Upload names for photos, videos and sound, the way MarkOut names what it saves: 128 random bits as
 * 32 lowercase hex characters, then the file's real extension. Camera names like
 * "PXL_20261110_221530123.jpg" give away when and on what a picture was taken; these give
 * away nothing. Documents keep their names — those are usually meaningful.
 */
object MediaNames {
    private val random = SecureRandom()

    fun isMedia(mime: String) = mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/")

    fun random(mime: String, originalName: String): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return "$hex.${extension(mime, originalName)}"
    }

    /**
     * What Matty itself calls the sound files and open video containers it cleaned. The phone's own
     * list knows some of them by names a server doesn't play (oga), and some not at all.
     */
    private val SOUND = mapOf(
        "audio/mpeg" to "mp3", "audio/aac" to "aac", "audio/flac" to "flac", "audio/wav" to "wav", "audio/x-wav" to "wav",
        "audio/aiff" to "aiff", "audio/x-aiff" to "aiff", "audio/ogg" to "ogg", "video/ogg" to "ogv",
        "audio/mp4" to "m4a", "audio/x-m4a" to "m4a", "audio/webm" to "webm", "video/webm" to "webm",
        "audio/x-matroska" to "mka", "video/x-matroska" to "mkv",
    )

    /** The two pictures Matty makes itself: a photo from a HEIC, say, never keeps that name. */
    private val PICTURES = mapOf("image/webp" to "webp", "image/avif" to "avif")

    private fun extension(mime: String, originalName: String): String =
        extension(mime, originalName, MimeTypeMap.getSingleton().getExtensionFromMimeType(mime))

    /** [phones]: the extension the phone's own list gives [mime], or null. */
    internal fun extension(mime: String, originalName: String, phones: String?): String {
        val fromMime = SOUND[mime.lowercase()] ?: PICTURES[mime.lowercase()] ?: phones?.lowercase()
        val fromName = originalName.substringAfterLast('.', "").lowercase().takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
        return when {
            fromMime == "jpeg" -> "jpg"
            !fromMime.isNullOrBlank() -> fromMime
            fromName != null -> fromName
            mime.startsWith("video/") -> "mp4"
            mime.startsWith("audio/") -> "m4a"
            else -> "jpg"
        }
    }
}
