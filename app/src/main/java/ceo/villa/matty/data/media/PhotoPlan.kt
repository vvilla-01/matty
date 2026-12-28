package ceo.villa.matty.data.media

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How photos from Photos & videos and from shares go up (Settings, Photo quality). */
enum class PhotoQuality {
    /** Made smaller: the long side at most [PhotoPlans.LONG_EDGE], as a WebP that looks the same on a screen. */
    Smaller,
    /** Sent as they are (cleaned, as every picture is). */
    Original;

    companion object {
        /** The saved choice; Smaller when nothing (or nothing known) was saved. */
        fun saved(name: String?): PhotoQuality = entries.firstOrNull { it.name == name } ?: Smaller
    }
}

/** Whether photos picked from [from] are made smaller before they go: Files sends files as they are. */
fun compressesPhotos(from: PickedFrom): Boolean = from != PickedFrom.Files

/**
 * What a picture is written as where it has to be drawn again from its pixels, or is made smaller:
 * the place it goes to decides.
 */
enum class DrawnAs {
    /** A JPEG, or a PNG when it has see-through parts: for a place that may take nothing newer (Mattermost's profile picture). */
    JpegOrPng,
    /**
     * The same, but a screenshot may go as a WebP that keeps every pixel: for a message on a server
     * where nothing puts Mattermost's previews of a WebP photo right ([photosDrawnAs]).
     */
    JpegPhoto,
    /**
     * A WebP, or a JPEG for one wider or higher than a WebP can be. A picture with see-through parts
     * stays a PNG: of anything else Mattermost makes a preview with those parts filled in.
     */
    Webp,
    /** The same, or for a photo made smaller an AVIF where that has fewer bytes: only while the test of it is on ([AvifTest]). */
    WebpOrAvif,
}

/**
 * What the photos of a message are drawn as. Mattermost makes washed-out previews of a WebP photo
 * (black comes out grey), which its website, its own apps and Matty's own tiles show; of a WebP with
 * every pixel kept they are right. The Matty Plugin puts them right from 4.12.0 on, where it can,
 * and says so ([webp]): anywhere else a photo stays the JPEG it was. [avif]: the test of AVIF is on,
 * for the server and for this person ([AvifTest]).
 */
fun photosDrawnAs(webp: Boolean, avif: Boolean): DrawnAs = when {
    !webp -> DrawnAs.JpegPhoto
    avif -> DrawnAs.WebpOrAvif
    else -> DrawnAs.Webp
}

/** One way a picture is written: its type, and whether every pixel of it is kept. */
internal enum class Written(val mime: String) {
    Jpeg("image/jpeg"), Png("image/png"), Webp("image/webp"), LosslessWebp("image/webp"),
}

/**
 * When a photo is made smaller, and how: the same numbers as Matty on the computer, so a photo
 * looks the same whichever of the two sent it.
 */
object PhotoPlans {
    /** The long side of a photo made smaller, in pixels: more than any phone's screen shows at once. */
    const val LONG_EDGE = 2560
    /** A long, narrow picture (a panorama, a whole page captured) keeps this much across, or its details would be lost. */
    const val SHORT_EDGE = 1080
    /** Of a photo made smaller. */
    const val WEBP_QUALITY = 90
    /** Of a picture drawn again at its own size: it looks like a JPEG of 92 and is about as long. */
    const val WEBP_FULL_QUALITY = 94
    /** The same two for a picture that goes as a JPEG. */
    const val JPEG_QUALITY = 90
    const val JPEG_FULL_QUALITY = 92
    /**
     * How hard the phone looks for a shorter lossless WebP. Android always takes the quickest of
     * the format's methods (a second or so for a screenshot), and in that one only the full effort
     * makes a screenshot clearly shorter than its PNG.
     */
    const val LOSSLESS_EFFORT = 100
    /** A WebP can be no wider or higher than this: the format has 14 bits for a side. */
    const val WEBP_MAX_SIDE = 16_383
    /** The largest picture written as a lossless WebP, in pixels: any screenshot is less. Writing one takes about 18 bytes a pixel beside the picture itself. */
    const val LOSSLESS_MAX_PIXELS = 8_000_000L
    /** Below this there is nothing worth saving. */
    const val MIN_BYTES = 128L * 1024
    /** Above this it is no ordinary photo, and it goes as it is. */
    const val MAX_BYTES = 64L * 1024 * 1024

    /**
     * Whether a picture of [kind], [bytes] long, is tried: only a JPEG, which is what a camera
     * makes. A PNG is a screenshot or a drawing, whose sharp edges this would smear
     * ([triesLossless] is for those); a WebP is as short as it gets, and it or a GIF may move.
     */
    fun tries(kind: MediaKind, bytes: Long): Boolean = kind == MediaKind.Jpeg && bytes in MIN_BYTES..MAX_BYTES

    /** Whether a picture of [kind], [bytes] long, is tried as a WebP that keeps every pixel: a PNG, if [pngInWebp] finds nothing in it that would be lost. */
    fun triesLossless(kind: MediaKind, bytes: Long): Boolean = kind == MediaKind.Png && bytes in MIN_BYTES..MAX_BYTES

    /**
     * What a picture drawn again [width] by [height] is written as, [seeThrough] when something
     * shows through any of it.
     */
    internal fun writtenAs(drawnAs: DrawnAs, width: Int, height: Int, seeThrough: Boolean): Written = when {
        seeThrough -> Written.Png
        drawnAs == DrawnAs.JpegOrPng || drawnAs == DrawnAs.JpegPhoto || max(width, height) > WEBP_MAX_SIDE -> Written.Jpeg
        else -> Written.Webp
    }

    /** The quality (for a lossless one, the effort) a picture is written at. */
    internal fun quality(written: Written, smaller: Boolean): Int = when (written) {
        Written.Jpeg -> if (smaller) JPEG_QUALITY else JPEG_FULL_QUALITY
        Written.Webp -> if (smaller) WEBP_QUALITY else WEBP_FULL_QUALITY
        Written.Png, Written.LosslessWebp -> LOSSLESS_EFFORT
    }

    /**
     * What [width] by [height] becomes: its shape kept and its long side at most [LONG_EDGE],
     * unless that would take its short side under [SHORT_EDGE]; never larger than it was.
     */
    fun fit(width: Int, height: Int): Pair<Int, Int> {
        val long = max(width, height)
        val short = min(width, height)
        if (long <= LONG_EDGE || short <= SHORT_EDGE) return width to height
        val s = max(LONG_EDGE.toDouble() / long, SHORT_EDGE.toDouble() / short)
        return max(1, (width * s).roundToInt()) to max(1, (height * s).roundToInt())
    }

    /** Whether the photo [made] bytes long is worth sending in place of one of [source] bytes: clearly smaller, or the original goes. */
    fun keepMade(made: Long, source: Long): Boolean = made > 0 && made * 8 <= source * 7
}
