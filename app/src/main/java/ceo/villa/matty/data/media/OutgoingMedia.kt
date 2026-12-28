package ceo.villa.matty.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The one stage every picture and video passes through before it goes to a server: attached to a
 * message (from the photo picker, the file picker or a share from another app) or made a profile
 * picture. What the file is comes from its first bytes. A JPEG, PNG, WebP or GIF is cleaned in its
 * own format, losslessly; a video of the MP4 family is cleaned in place; any other picture the
 * phone can read is drawn again from its pixels. A picture or video that can't be cleaned
 * either way doesn't go at all. A video from Photos & videos or a share is first made smaller
 * ([VideoWork]), WebM and Matroska too (as MP4), and a photo or a screenshot from there as well
 * ([PhotoPlans]).
 * A sound file, WebM or Matroska loses its tags and cover art in place ([LooseKind]); a video that
 * can't be followed doesn't go, and a sound that can't goes as it is, which the person is told.
 */
object OutgoingMedia {
    /** The most pixels a picture is drawn again at: about 24 megapixels, under 100 MB while it is held. */
    const val REDRAW_MAX_PIXELS = 24_000_000L

    sealed interface Outcome {
        /** Not a picture or a video: send the file as it is. */
        data object AsIs : Outcome
        /** A sound file whose tags couldn't be removed: it goes as it is, and the person is told. */
        data object Uncleaned : Outcome
        /** A picture or video that couldn't be cleaned: it isn't sent. */
        data object Refused : Outcome
        /** A picture or video too big for the phone's free space to hold its private copy: it isn't sent. */
        data object NoRoom : Outcome
        /** A video that can't be made smaller than the server's limit of [limit] bytes: it isn't sent. */
        data class TooBig(val limit: Long) : Outcome
        /** A video the phone couldn't make smaller, which can't go as it is: it isn't sent. */
        data object NotCompressed : Outcome
        /**
         * Ready to send, as [mime], [size] bytes, read by [open]. The work lives in a private copy
         * that [discard] deletes, once it has been sent or isn't wanted any more. [compared]: how
         * its WebP and its AVIF came out, for a photo made both ways ([AvifTest]).
         */
        class Ready(
            private val file: File, private val cleaned: Cleaned, val mime: String, val compressed: Boolean = false, val compared: AvifCompared? = null,
        ) : Outcome {
            val size get() = cleaned.size
            internal fun holds(f: File) = f == file
            /** The same file, and how it compared. */
            internal fun with(compared: AvifCompared) = Ready(file, cleaned, mime, compressed, compared)
            fun open(): InputStream {
                val src = FileSource(file)
                val stream = cleaned.open(src)
                return object : java.io.FilterInputStream(stream) {
                    override fun close() { try { super.close() } finally { src.close() } }
                }
            }
            fun bytes(): ByteArray = open().use { it.readBytes() }
            /**
             * The size it shows at, its turn applied ([SentShape]); null when that can't be told.
             * A picture's width and height as stored come from [bounds], which reads what is sent.
             */
            internal fun shownSize(bounds: (() -> InputStream) -> Pair<Int, Int> = SentShape::bounds): Pair<Int, Int>? = when {
                mime.startsWith("video/") -> SentShape.video { it.setDataSource(file.path) }
                mime.startsWith("image/") -> SentShape.picture(cleaned.orientation) { bounds(::open) }
                else -> null
            }
            fun discard() { file.delete() }
        }
    }

    private var swept = false

    /** Where the private copies and the made-smaller videos live, in the cache. */
    fun dir(context: Context) = File(context.cacheDir, "outgoing")

    /**
     * Deletes what an earlier run left behind (it ended mid-upload, or was stopped in the middle
     * of making a video smaller), once: when Matty starts, or before this run's first copy.
     */
    @Synchronized fun sweep(dir: File) {
        if (swept) return
        swept = true
        dir.listFiles()?.forEach { it.delete() }
    }

    /**
     * How a video is made smaller before it goes: at [quality] (Original: not at all), for a
     * server whose limit is [limit] bytes (null when it doesn't say). [compressing] hears the
     * share done, 0 to 1, while it is made, and null once that is over.
     */
    class VideoWork(val quality: VideoQuality, val limit: Long?, val compressing: (Float?) -> Unit)

    /**
     * Makes the file at [uri] ready to send. [claimedMime] is only a hint, for files whose bytes
     * don't say. What has to be drawn again is written as [drawnAs]. With [photo] at Smaller, a
     * photo is made smaller and a screenshot written shorter, where that is worth it (a profile
     * picture asks for neither). Runs off the main thread; cancellable, and a copy made just as
     * the caller was cancelled is deleted too; throws when the file can't be read at all.
     */
    suspend fun prepare(context: Context, uri: Uri, claimedMime: String, video: VideoWork? = null, drawnAs: DrawnAs = DrawnAs.JpegOrPng, photo: PhotoQuality = PhotoQuality.Original): Outcome = withContextOrDiscard<Outcome>(Dispatchers.IO, { (it as? Outcome.Ready)?.discard() }) {
        val cr = context.contentResolver
        val head = cr.openInputStream(uri)?.use { it.readNBytes(MediaKind.HEAD) } ?: throw java.io.IOException("Can't open the file")
        val route = Route.of(head, claimedMime)
        val shrink = video != null && video.quality != VideoQuality.Original
        val lighter = photo == PhotoQuality.Smaller
        if (route == Route.AsIs && LooseKind.of(head) == null) return@withContextOrDiscard Outcome.AsIs
        // A private copy, so what is cleaned is exactly what is sent: the other app can't change
        // the file between the two.
        val dir = dir(context)
        sweep(dir)
        dir.mkdirs()
        // The whole file is copied first: on a nearly full phone that would fail half-way with a
        // disk error, so a file that can't fit is turned down plainly before it starts.
        val length = runCatching { cr.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
        if (!roomToClean(length, dir.usableSpace)) return@withContextOrDiscard Outcome.NoRoom
        val copy = File(dir, UUID.randomUUID().toString())
        try {
            (cr.openInputStream(uri) ?: throw java.io.IOException("Can't open the file")).use { input ->
                copy.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            val copiedHead = FileSource(copy).use { s -> ByteArray(minOf(MediaKind.HEAD.toLong(), s.size).toInt()).also { s.read(0, it, 0, it.size) } }
            // Taken back while it is being cleaned, the walk through it ends at its next read.
            val asked = currentCoroutineContext()
            fun source(f: File) = FileSource(f) { asked.ensureActive() }
            // Decided again on the copy: it is the copy that goes.
            val copiedRoute = Route.of(copiedHead, claimedMime)
            val made = if (shrink && (copiedRoute == Route.Movie || isMatroska(copiedHead))) smaller(context, copy, dir, copiedRoute == Route.Movie, video!!) else null
            val outcome = made ?: when (val r = copiedRoute) {
                Route.AsIs -> source(copy).use { cleanLoose(it) }?.let { Outcome.Ready(copy, it.cleaned, it.mime) } ?: uncleaned(copiedHead)
                is Route.Lossless -> source(copy).use { cleanLossless(r.kind, it) }?.let { c ->
                    when {
                        !lighter -> null
                        PhotoPlans.tries(r.kind, c.size) -> redraw(copy, dir, drawnAs, smaller = true) { PhotoPlans.keepMade(it, c.size) }
                        drawnAs != DrawnAs.JpegOrPng && PhotoPlans.triesLossless(r.kind, c.size) -> losslessWebp(copy, dir, c)
                        else -> null
                    } ?: Outcome.Ready(copy, c, r.kind.mime!!)
                } ?: redraw(copy, dir, drawnAs, lighter) ?: Outcome.Refused
                Route.Movie -> source(copy).use { cleanMovie(it) }?.let { Outcome.Ready(copy, it, movieMime(copiedHead, claimedMime)) }
                    ?: Outcome.Refused
                is Route.Redraw -> redraw(copy, dir, drawnAs, lighter) ?: if (r.picture) Outcome.Refused else Outcome.AsIs
            }
            // A picture drawn again lives in a file of its own.
            if (outcome !is Outcome.Ready || !outcome.holds(copy)) copy.delete()
            outcome
        } catch (e: OutOfMemoryError) {
            // Too much for this phone to hold at once: the same as a file that can't be followed.
            copy.delete()
            Outcome.Refused
        } catch (e: Throwable) {
            copy.delete()
            throw e
        }
    }

    /** What becomes of a file that starts with [head] and isn't a picture or an MP4, when its tags couldn't be removed. */
    internal fun uncleaned(head: ByteArray): Outcome = when (LooseKind.of(head)) {
        null -> Outcome.AsIs
        LooseKind.Matroska -> Outcome.Refused
        else -> Outcome.Uncleaned
    }

    /**
     * The video in [copy] made smaller as [work] asks ([VideoPlans]), cleaned, in a file of its
     * own; null when it goes as it is instead (already small enough, no picture in it, the phone
     * can't read it, or couldn't make it smaller and it may go as it is), and then it is cleaned,
     * or sent untouched, as any other video.
     */
    private suspend fun smaller(context: Context, copy: File, dir: File, mp4Family: Boolean, work: VideoWork): Outcome? {
        val facts = VideoProbe.read(copy, mp4Family) ?: return null
        val plan = when (val p = VideoPlans.plan(facts, work.quality, work.limit)) {
            VideoPlan.AsItIs -> return null
            is VideoPlan.TooBig -> return Outcome.TooBig(p.limit)
            is VideoPlan.Compress -> p
        }
        val limit = work.limit?.takeIf { it > 0 }
        // The made file sits beside the copy until the copy goes: room for it too, as for the copy.
        val estimate = if (facts.durationMs > 0) plan.target.totalBitrate.toLong() * facts.durationMs / 8_000 else facts.bytes
        if (!roomToClean(minOf(estimate, limit ?: Long.MAX_VALUE), dir.usableSpace)) return Outcome.NoRoom
        var target = plan.target
        var again = false
        var openGl = false
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val out = File(dir, UUID.randomUUID().toString() + ".mp4")
                work.compressing(0f)
                val result = VideoCompressor.compress(context, copy, out, target, plan.scale, openGl) { work.compressing(it) }
                if (result !is VideoCompressor.Result.Made) {
                    if (!openGl && VideoPlans.retryInOpenGl(facts, attempt = 1)) { openGl = true; continue }
                    return when {
                        VideoPlans.originalInstead(facts, limit) -> null
                        facts.mp4Family && limit != null -> Outcome.TooBig(limit)
                        else -> Outcome.NotCompressed
                    }
                }
                // A file that came out no smaller than the source isn't sent when the source may go instead.
                if (!VideoPlans.keepMade(out.length(), facts, limit)) { out.delete(); return null }
                // The encoder may overshoot what it was asked for: once more a little lower, then no.
                when (val next = VideoPlans.afterPass(out.length(), limit, target, firstPass = !again)) {
                    AfterPass.Send -> Unit
                    is AfterPass.Again -> { out.delete(); again = true; target = next.target; continue }
                    is AfterPass.TooBig -> { out.delete(); return Outcome.TooBig(next.limit) }
                }
                val cleaned = try { FileSource(out).use { cleanMovie(it) } } catch (e: Throwable) { out.delete(); throw e }
                if (cleaned == null) { out.delete(); return Outcome.Refused }
                return Outcome.Ready(out, cleaned, "video/mp4", compressed = true)
            }
        } finally {
            work.compressing(null)
        }
    }

    /** One at a time: writing one takes several times the picture's own memory. */
    private val oneLossless = Mutex()

    /**
     * The PNG in [copy] (a screenshot, say) as a WebP with the very same pixels, in the same
     * colours; null when something of it would be lost ([pngInWebp]), when it has see-through parts
     * ([DrawnAs.Webp]), when the phone can't, or when that saves too little against the [cleaned]
     * PNG it goes as otherwise.
     */
    private suspend fun losslessWebp(copy: File, dir: File, cleaned: Cleaned): Outcome.Ready? = oneLossless.withLock {
        // A WebP is written upright: one that has to be turned is left as it is.
        if (cleaned.orientation != 1 || !FileSource(copy).use { pngInWebp(it) }) return null
        val bitmap = decoded(copy) { _, _ -> } ?: return null
        try {
            val same = bitmap.config == Bitmap.Config.ARGB_8888 &&
                (bitmap.colorSpace == ColorSpace.get(ColorSpace.Named.SRGB) || bitmap.colorSpace == ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
            if (same && !(bitmap.hasAlpha() && seeThrough(bitmap))) written(bitmap, dir, Written.LosslessWebp, smaller = true) { PhotoPlans.keepMade(it, cleaned.size) } else null
        } finally {
            bitmap.recycle()
        }
    }

    /** The picture in [file] read into memory as [ask] sets it; null when the phone can't read it. */
    private fun decoded(file: File, ask: (ImageDecoder, ImageDecoder.ImageInfo) -> Unit): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            ask(decoder, info)
        }
    } catch (e: java.io.IOException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    /**
     * The picture in [file] drawn again from its pixels, upright, as [drawnAs] says, carrying
     * nothing but the pixels and their colour profile. An HDR
     * picture goes as its ordinary picture, without its gain map (the cleaner of a JPEG leaves it
     * out as well). [smaller]: at the size and quality of [PhotoPlans]. Null when the phone can't
     * read it, or when what came out, so many bytes long, isn't [worth] sending.
     */
    private suspend fun redraw(file: File, dir: File, drawnAs: DrawnAs, smaller: Boolean, worth: (Long) -> Boolean = { true }): Outcome.Ready? {
        val bitmap = decoded(file) { decoder, info ->
            val (fw, fh) = if (smaller) PhotoPlans.fit(info.size.width, info.size.height) else info.size.width to info.size.height
            val w = fw.toLong()
            val h = fh.toLong()
            // A very large picture is sampled down rather than failing for want of memory.
            if (w * h > REDRAW_MAX_PIXELS) {
                val s = sqrt(REDRAW_MAX_PIXELS.toDouble() / (w * h))
                decoder.setTargetSize(maxOf(1, (w * s).roundToInt()), maxOf(1, (h * s).roundToInt()))
            } else if (fw != info.size.width || fh != info.size.height) {
                decoder.setTargetSize(fw, fh)
            }
            // HDR transfer curves don't belong in an ordinary picture.
            val cs = info.colorSpace
            if (cs == ColorSpace.get(ColorSpace.Named.BT2020_HLG) || cs == ColorSpace.get(ColorSpace.Named.BT2020_PQ)) {
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
            }
        } ?: return null
        try {
            currentCoroutineContext().ensureActive()
            // Otherwise an Ultra HDR picture would be written with its gain map again.
            bitmap.gainmap = null
            val seeThrough = bitmap.hasAlpha() && seeThrough(bitmap)
            val start = SystemClock.elapsedRealtime()
            val made = written(bitmap, dir, PhotoPlans.writtenAs(drawnAs, bitmap.width, bitmap.height, seeThrough), smaller, worth) ?: return null
            // At its full size a photo is to look like the original, which no AVIF of Android's does.
            if (drawnAs != DrawnAs.WebpOrAvif || made.mime != Written.Webp.mime || !smaller) return made
            return orAvif(made, bitmap, dir, SystemClock.elapsedRealtime() - start)
        } finally {
            bitmap.recycle()
        }
    }

    /** [bitmap] written to a file of its own in [dir]; null when that failed, or when what came out isn't [worth] sending. */
    private fun written(bitmap: Bitmap, dir: File, written: Written, smaller: Boolean, worth: (Long) -> Boolean): Outcome.Ready? {
        val out = File(dir, UUID.randomUUID().toString())
        val format = when (written) {
            Written.Jpeg -> Bitmap.CompressFormat.JPEG
            Written.Png -> Bitmap.CompressFormat.PNG
            Written.Webp -> Bitmap.CompressFormat.WEBP_LOSSY
            Written.LosslessWebp -> Bitmap.CompressFormat.WEBP_LOSSLESS
        }
        try {
            val done = out.outputStream().use { bitmap.compress(format, PhotoPlans.quality(written, smaller), it) }
            if (done && worth(out.length())) return redrawn(out, written.mime)
            out.delete()
            return null
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
    }

    /** [webp], or the AVIF of the same [bitmap] when that is smaller ([AvifTest]): the other is deleted. */
    private suspend fun orAvif(webp: Outcome.Ready, bitmap: Bitmap, dir: File, took: Long): Outcome.Ready {
        val out = File(dir, UUID.randomUUID().toString())
        try {
            val c = AvifTest.compare(bitmap, webp.size, took, out) ?: return webp
            if (c.avifGoes) { webp.discard(); return redrawn(out, "image/avif", c) }
            out.delete()
            return webp.with(c)
        } catch (e: Throwable) {
            webp.discard()
            out.delete()
            throw e
        }
    }

    /** The picture drawn again into [out] as [mime], ready to send: upright. */
    internal fun redrawn(out: File, mime: String, compared: AvifCompared? = null) =
        Outcome.Ready(out, Cleaned(listOf(Piece.Copy(0, out.length())), orientation = 1), mime, compared = compared)

    /** Whether any pixel lets something show through: read a row at a time. */
    private fun seeThrough(b: Bitmap): Boolean {
        val row = IntArray(b.width)
        for (y in 0 until b.height) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            if (row.any { it ushr 24 != 0xFF }) return true
        }
        return false
    }
}

/**
 * [block] in [context], as withContext runs it, except that what it made is handed to [discard]
 * when the caller was cancelled meanwhile. withContext then throws instead of returning the
 * result, so the private copy that result holds would otherwise stay behind in the cache.
 */
internal suspend fun <T : Any> withContextOrDiscard(context: CoroutineContext, discard: (T) -> Unit, block: suspend CoroutineScope.() -> T): T {
    val made = AtomicReference<T?>(null)
    try {
        return withContext(context) { block().also { made.set(it) } }
    } catch (e: CancellationException) {
        made.getAndSet(null)?.let(discard)
        throw e
    }
}
