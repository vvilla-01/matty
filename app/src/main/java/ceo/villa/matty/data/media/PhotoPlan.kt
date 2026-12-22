package ceo.villa.matty.data.media

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How photos from Photos & videos and from shares go up (Settings, Photo quality). */
enum class PhotoQuality {
    /** Made smaller: the long side at most [PhotoPlans.LONG_EDGE], as a JPEG that looks the same on a screen. */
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
 * When a photo is made smaller, and how: the same numbers as Matty on the computer, so a photo
 * looks the same whichever of the two sent it.
 */
object PhotoPlans {
    /** The long side of a photo made smaller, in pixels: more than any phone's screen shows at once. */
    const val LONG_EDGE = 2560
    /** A long, narrow picture (a panorama, a whole page captured) keeps this much across, or its details would be lost. */
    const val SHORT_EDGE = 1080
    const val JPEG_QUALITY = 90
    /** Below this there is nothing worth saving. */
    const val MIN_BYTES = 128L * 1024
    /** Above this it is no ordinary photo, and it goes as it is. */
    const val MAX_BYTES = 64L * 1024 * 1024

    /**
     * Whether a picture of [kind], [bytes] long, is tried: only a JPEG, which is what a camera
     * makes. A PNG is a screenshot or a drawing, whose sharp edges a JPEG would smear; a GIF or
     * a WebP may move.
     */
    fun tries(kind: MediaKind, bytes: Long): Boolean = kind == MediaKind.Jpeg && bytes in MIN_BYTES..MAX_BYTES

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
