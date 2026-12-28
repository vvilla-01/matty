package ceo.villa.matty.data.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import androidx.heifwriter.AvifWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

/** A photo made both ways: how long it is as a WebP and as an AVIF (null when that couldn't be made), and how many ms [longer] the AVIF took. */
data class AvifCompared(val webp: Long, val avif: Long?, val longer: Long) {
    /** The AVIF goes where it is smaller, else the WebP. */
    val avifGoes: Boolean get() = avif != null && avif < webp
}

/**
 * The test of AVIF for photos (Settings, Send photos as AVIF): while it is on, a photo that would go
 * as a WebP is made as an AVIF as well, and the smaller goes. It is there only while the server's
 * admin tries AVIF too ([ceo.villa.matty.plugins.MattyPlugin.triesAvif]), and never for a profile
 * picture or anything that goes to a plugin. What it needs beside this file is a setting and its
 * row, [DrawnAs.WebpOrAvif] and the library heifwriter, so that it can be taken out again.
 */
object AvifTest {
    /**
     * Out of 100, so the best there is. The library takes the first encoder that can aim at a
     * quality, and Android's own can, but only so high: its best (libaom's quantizer 15 of 63) looks
     * a little softer than the WebP of [PhotoPlans.WEBP_QUALITY], like a WebP of 83, which is just
     * as small.
     */
    const val QUALITY = 100
    /**
     * How long the longer side of a picture that is tried may be. One of up to 512 the library
     * writes as a single piece, its width filled up to a multiple of 64, and what it was filled
     * with then shows. The most is what every graphics chip can hold, by which it goes to the encoder.
     */
    private val SIDES = 514..4096
    /** Longer than any photo takes. */
    private const val MOST_MS = 20_000L

    /** One at a time: a phone has few encoders, and each holds a whole picture. */
    private val one = Mutex()

    /** Set once an encoder hung: it isn't tried again until Matty starts again. */
    @Volatile private var hung = false

    private val _last = MutableStateFlow<AvifCompared?>(null)

    /** The last photo sent that was made both ways, since Matty started: what Settings says of it. */
    val last: StateFlow<AvifCompared?> = _last.asStateFlow()

    /** Whether a picture of that size is made an AVIF too. */
    internal fun takes(width: Int, height: Int): Boolean = maxOf(width, height) in SIDES

    /** A photo has gone up; [compared] when it was made both ways. */
    fun sent(compared: AvifCompared?) { if (compared != null) _last.value = compared }

    /**
     * [bitmap], which nothing shows through, made an AVIF in [out] too, beside its WebP of [webp]
     * bytes that took [took] ms; null when it isn't tried, as a picture in wider colours than sRGB
     * isn't: the library writes no others. An odd side is a pixel shorter, and it carries nothing but
     * the picture.
     * [out] is there only when there is an AVIF. Taken back meanwhile, the coroutine doesn't wait
     * for the encoder.
     */
    suspend fun compare(bitmap: Bitmap, webp: Long, took: Long, out: File): AvifCompared? = one.withLock {
        if (hung || !takes(bitmap.width, bitmap.height) || bitmap.colorSpace != ColorSpace.get(ColorSpace.Named.SRGB)) return null
        val made = CompletableDeferred<AvifCompared>()
        val start = SystemClock.elapsedRealtime()
        fun failed() = AvifCompared(webp, null, SystemClock.elapsedRealtime() - start - took)
        // On a thread of its own: an encoder that takes no more input would hold this one for good.
        thread(name = "matty-avif", isDaemon = true) {
            val c = try {
                write(bitmap, out)
                val longer = SystemClock.elapsedRealtime() - start - took
                if (whole(out, even(bitmap.width), even(bitmap.height))) AvifCompared(webp, out.length(), longer) else failed()
            } catch (e: Throwable) {
                // No encoder on this phone, one that failed, a picture it can't take, no memory for it.
                if (e is TimeoutException) hung = true
                failed()
            }
            // Nobody waits any more: the file is nobody's either.
            if (!made.complete(c) || c.avif == null) out.delete()
        }
        try {
            withTimeoutOrNull(MOST_MS) { made.await() } ?: failed().also { hung = true }
        } finally {
            made.cancel()
        }
    }

    private fun write(bitmap: Bitmap, out: File) {
        val picture = asTaken(bitmap)
        val thread = HandlerThread("matty-avif-codec").apply { start() }
        val handler = Handler(thread.looper)
        // What goes wrong in the library's own callbacks it lets go up, which would end Matty: it
        // stops here, and the wait below runs out instead.
        handler.post { while (true) try { Looper.loop(); break } catch (_: RuntimeException) {} }
        try {
            val writer = AvifWriter.Builder(out.path, picture.width, picture.height, AvifWriter.INPUT_MODE_BITMAP)
                .setQuality(QUALITY).setHandler(handler).build()
            try {
                val end = SystemClock.elapsedRealtime() + MOST_MS
                writer.start()
                writer.addBitmap(picture)
                writer.stop(maxOf(1, end - SystemClock.elapsedRealtime()))
            } finally {
                writer.close()
            }
        } finally {
            // Not at once: closing, the library posts one step from the other, and the encoder is let go in the last.
            handler.post { thread.quitSafely() }
            if (picture !== bitmap) picture.recycle()
        }
    }

    /** The library makes tiles, and browsers refuse tiles that come to an odd size: the last row or column of pixels is left out. */
    internal fun even(side: Int): Int = side - side % 2

    /** [bitmap] as the library has to be given it: 8 bits a channel, in sRGB, its sides even. */
    private fun asTaken(bitmap: Bitmap): Bitmap {
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        val width = even(bitmap.width)
        val height = even(bitmap.height)
        if (bitmap.config == Bitmap.Config.ARGB_8888 && bitmap.colorSpace == srgb && bitmap.width == width && bitmap.height == height) return bitmap
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, false, srgb).also { Canvas(it).drawBitmap(bitmap, 0f, 0f, null) }
    }

    /** Whether [file] is a picture of that size the phone can read to its end: the library says nothing when it couldn't finish the file. */
    private fun whole(file: File, width: Int, height: Int): Boolean {
        var right = false
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            right = info.size.width == width && info.size.height == height
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(8)
        }.recycle()
        return right
    }
}

/** What the test's row in Settings says: what it does, and what came of the [last] photo. */
fun avifTestWords(last: AvifCompared?): String =
    "Where a photo is made smaller and would go as WebP, an AVIF is made too, and the smaller is sent. Android makes it a little softer than the WebP. Mattermost's website shows an AVIF as a file, without a picture. A photo in wide colours stays a WebP" +
        (last?.let { ".\n" + avifComparedWords(it) } ?: "")

/** "Last photo made both ways: 412 KB as WebP, 298 KB as AVIF (28% smaller), 1.3 s longer to make". */
internal fun avifComparedWords(c: AvifCompared): String {
    val avif = c.avif ?: return "Last photo made both ways: ${sizeWords(c.webp)} as WebP. This phone couldn't make an AVIF of it"
    val percent = (abs(c.webp - avif) * 100.0 / c.webp).roundToInt()
    val against = when {
        c.avifGoes -> if (percent == 0) "hardly smaller" else "$percent% smaller"
        percent == 0 -> "no smaller, so the WebP was sent"
        else -> "$percent% larger, so the WebP was sent"
    }
    return "Last photo made both ways: ${sizeWords(c.webp)} as WebP, ${sizeWords(avif)} as AVIF ($against), " +
        "%.1f s %s to make".format(Locale.ROOT, abs(c.longer) / 1000.0, if (c.longer < 0) "less" else "longer")
}

private fun sizeWords(bytes: Long): String =
    if (bytes < 1000L * 1024) "${maxOf(1, (bytes / 1024.0).roundToInt())} KB" else "%.1f MB".format(Locale.ROOT, bytes / (1024.0 * 1024))
