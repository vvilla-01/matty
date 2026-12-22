package ceo.villa.matty.data.media

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.net.MediaShapes
import ceo.villa.matty.data.net.VideoStills
import ceo.villa.matty.data.net.shownSize
import ceo.villa.matty.data.net.shownSizeOf
import java.io.InputStream

/**
 * The size your own picture or video shows at, measured before it is sent, so its tile is right
 * the moment the message appears: a video's width, height and turn as its file says; a picture's
 * size and the EXIF Orientation its cleaner kept. Read on the phone only; nothing of it is sent.
 */
object SentShape {
    /** What [ready] shows at; null when it can't be told. Off the main thread. */
    fun of(ready: OutgoingMedia.Outcome.Ready): Pair<Int, Int>? = ready.shownSize()

    /** What the file at [uri], going as it is, shows at (a video only); null when it can't be told. Off the main thread. */
    fun of(context: Context, uri: Uri, mime: String): Pair<Int, Int>? =
        if (mime.startsWith("video/")) video { it.setDataSource(context, uri) } else null

    internal fun video(source: (MediaMetadataRetriever) -> Unit): Pair<Int, Int>? {
        val r = MediaMetadataRetriever()
        return try {
            source(r)
            shownSizeOf(
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION),
            )
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    /** A picture's width and height as stored, read by [open]; each under 1 when the phone can't read them. */
    internal fun bounds(open: () -> InputStream): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, o) }
        return o.outWidth to o.outHeight
    }

    /**
     * A picture's [bounds] turned by the EXIF [orientation] its cleaner read and wrote, which is
     * what everybody's phone shows it with. A picture drawn again is upright (1). With no
     * [orientation] (the cleaner of its format reads none, as for a GIF), or bounds that can't be
     * read, nothing: the server's size is used then, rather than a guess that it isn't turned.
     */
    internal fun picture(orientation: Int?, bounds: () -> Pair<Int, Int>): Pair<Int, Int>? {
        if (orientation == null) return null
        return try {
            val (w, h) = bounds()
            shownSize(w, h, turnOf(orientation))
        } catch (e: Exception) {
            null
        }
    }
}

/** The turn an EXIF Orientation (1 to 8) puts on a picture's sides: 5 to 8 swap them. */
fun turnOf(orientation: Int): Int = if (orientation in 5..8) 90 else 0

/**
 * Learns the [shown] size of a file you just sent under the id the server gave it ([info]): a
 * video the server gave no size goes where videos' shapes are kept, anything else where pictures'
 * are. The first shape learned for a file is the one kept, so this exact one wins.
 */
fun learnSentShape(info: FileInfo, shown: Pair<Int, Int>?, shapes: MediaShapes, stills: VideoStills) {
    val (w, h) = shown ?: return
    if (w <= 0 || h <= 0) return
    when {
        info.isVideo && (info.width <= 0 || info.height <= 0) -> stills.learn(info.id, w, h)
        info.isImage || info.isVideo -> shapes.learn(info.id, w.toFloat() / h)
    }
}
