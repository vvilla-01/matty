package ceo.villa.matty.plugins.villanet

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import ceo.villa.matty.data.net.VideoStills
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

// A clip's picture, taken from its draft on the phone, for a plugin that doesn't make it itself
// (see CLIP_PICTURE_SINCE).

private const val PICTURE_WIDTH = 640
private const val PICTURE_HEIGHT = 360

/** The largest picture the server takes. */
private const val PICTURE_MAX_BYTES = 200 * 1024

/** The first frame of the draft at [url] that shows something, of those at [timesMs], as the JPEG the server takes; null when there is none. */
internal suspend fun clipPicture(stills: VideoStills, url: String, timesMs: List<Long>): ByteArray? {
    val frame = stills.frameAt(url, timesMs, PICTURE_WIDTH * 2) { !allDark(sampled(it)) } ?: return null
    return withContext(Dispatchers.Default) {
        val picture = Bitmap.createBitmap(PICTURE_WIDTH, PICTURE_HEIGHT, Bitmap.Config.ARGB_8888)
        val part = middlePart(frame.width, frame.height)
        Canvas(picture).drawBitmap(frame, Rect(part.left, part.top, part.right, part.bottom), Rect(0, 0, PICTURE_WIDTH, PICTURE_HEIGHT), Paint(Paint.FILTER_BITMAP_FLAG))
        listOf(80, 60, 40).firstNotNullOfOrNull { quality ->
            ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray().takeIf { it.size <= PICTURE_MAX_BYTES }
        }
    }
}

/** A small copy's pixels: enough to tell a black frame from a picture. */
private fun sampled(frame: Bitmap): IntArray {
    val small = Bitmap.createScaledBitmap(frame, 32, 18, true)
    return IntArray(32 * 18).also { small.getPixels(it, 0, 32, 0, 0, 32, 18) }
}

/** Whether these pixels (0xAARRGGBB) are as good as black: a stream that opens on a dark screen, or on nothing. */
internal fun allDark(pixels: IntArray): Boolean = pixels.none { p ->
    val light = 0.2126 * ((p shr 16) and 0xFF) + 0.7152 * ((p shr 8) and 0xFF) + 0.0722 * (p and 0xFF)
    light > 24
}

internal data class PicturePart(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** The middle of a [width] by [height] frame that fills sixteen by nine with nothing left over. */
internal fun middlePart(width: Int, height: Int): PicturePart {
    val wide = width.toLong() * 9 > height.toLong() * 16
    val w = if (wide) (height * 16L / 9).toInt() else width
    val h = if (wide) height else (width * 9L / 16).toInt()
    val left = (width - w) / 2
    val top = (height - h) / 2
    return PicturePart(left, top, left + w, top + h)
}
