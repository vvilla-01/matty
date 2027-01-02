package ceo.villa.matty.data.net

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * A still from the video attachment [fileId] (at [url]), as something the image loader can show.
 * With [refusalPasses], a 403 says nothing about the video and it is asked for again later: a
 * plugin's clip is refused while the plugin is locked or the app check has yet to pass.
 */
data class VideoStill(val fileId: String, val url: String, val refusalPasses: Boolean = false)

/** There is no still for this video, and it isn't read for one again. */
class NoStill : IOException("No still for this video")

/** The most of a file that is fetched for its tile alone, a video's still or a picture without a preview: no more than a thumbnail is worth. */
const val TILE_MOST_BYTES = 24L * 1024 * 1024

/**
 * The size a video of [width] by [height] shows at, turned by its [rotation] in degrees (a phone
 * held upright records 1920 by 1080 turned 90); null when either side is unknown.
 */
fun shownSize(width: Int, height: Int, rotation: Int): Pair<Int, Int>? {
    if (width <= 0 || height <= 0) return null
    val turn = ((rotation % 360) + 360) % 360
    return if (turn == 90 || turn == 270) height to width else width to height
}

/** [shownSize] from what MediaMetadataRetriever.extractMetadata answers (each may be missing or not a number). */
internal fun shownSizeOf(width: String?, height: String?, rotation: String?): Pair<Int, Int>? =
    shownSize(width?.trim()?.toIntOrNull() ?: 0, height?.trim()?.toIntOrNull() ?: 0, rotation?.trim()?.toIntOrNull() ?: 0)

/** What reading a video's header came to. */
internal sealed interface Measured {
    /** Its size as shown. */
    data class Size(val width: Int, val height: Int) : Measured
    /** The connection cut it short, which says nothing about the video: read it again later. */
    data object Again : Measured
    /** It couldn't be read, or not within its budget: not again until Matty starts again. */
    data object Unreadable : Measured
}

/** What a header read that found [size] came to, the source [interrupted] or [starved] on the way. */
internal fun measuredOf(size: Pair<Int, Int>?, interrupted: Boolean, starved: Boolean): Measured = when {
    interrupted -> Measured.Again
    starved || size == null -> Measured.Unreadable
    else -> Measured.Size(size.first, size.second)
}

/**
 * Stills for video attachments. Mattermost makes previews for pictures only, so a video's tile in
 * the chat would be blank; the app takes a frame itself. It reads just the parts of the file the
 * decoder asks for (ranged requests through Matty's own HTTP client, with its rules about where
 * the session token may go), never the whole video, and the frame is kept as a WebP in the image
 * cache, so each video is read once.
 */
class VideoStills(private val http: () -> OkHttpClient, private val prefs: SharedPreferences) {
    /** Two at a time: each one holds a decoder and a connection. */
    private val gate = Semaphore(2)

    /**
     * Videos no still can be had from: a codec this phone can't decode, a file the server won't
     * serve in ranges, one whose first frame lies further in than a thumbnail is worth
     * downloading. Remembered across launches, since asking again costs the same bytes for the
     * same nothing. Never for a failure of the connection, which says nothing about the video.
     */
    private val failed = LinkedHashSet<String>().apply { addAll(prefs.getString(NO_STILL, "").orEmpty().split(';').filter { it.isNotEmpty() }) }

    /**
     * Videos whose header couldn't be read ahead ([measure]): unreadable, or longer than its
     * budget. Kept in memory only, so they are read again once Matty starts again; a still taken
     * later still measures them as before.
     */
    private val unmeasurable = HashSet<String>()

    /**
     * Width over height of the videos seen so far, latest last, so their tiles take the right
     * shape. The first shape learned for a video is kept ([learn]).
     */
    private val shapes = LinkedHashMap<String, Float>().apply {
        prefs.getString(SHAPES, "").orEmpty().split(';').forEach { e ->
            val (id, ratio) = e.split('=').takeIf { it.size == 2 } ?: return@forEach
            ratio.toFloatOrNull()?.takeIf { it > 0f }?.let { put(id, it) }
        }
    }

    private val learned = MutableStateFlow(0)

    /**
     * Moves each time a video is first [known] (its shape learned, or no still to be had from it)
     * and when the memory is wiped, so a tile on screen takes it at once.
     */
    val version: StateFlow<Int> = learned.asStateFlow()

    fun aspect(fileId: String): Float? = synchronized(shapes) { shapes[fileId] }

    /** Whether nothing more is to be learned about [fileId]'s shape: it is known, or no still can be had from it. */
    fun known(fileId: String): Boolean = aspect(fileId) != null || givenUpOn(fileId)

    /** Whether load ahead has nothing to read for [fileId]: its shape is [known], or its header couldn't be read before. */
    fun nothingToMeasure(fileId: String): Boolean = known(fileId) || synchronized(unmeasurable) { fileId in unmeasurable }

    /** Keeps what reading [fileId]'s header came to: the shape it found, or that it isn't to be read again ([Measured]). */
    internal fun record(fileId: String, measured: Measured) {
        when (measured) {
            is Measured.Size -> learn(fileId, measured.width, measured.height)
            Measured.Unreadable -> synchronized(unmeasurable) { unmeasurable += fileId }
            Measured.Again -> Unit
        }
    }

    /**
     * Learns that the video [fileId] shows at [width] by [height] (as it is shown, its turn
     * applied: see [shownSize]), unless a shape is already kept for it: the first one wins, so a
     * scaled still never replaces a size measured exactly. Whether it was new.
     */
    fun learn(fileId: String, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        var new = false
        val saved = synchronized(shapes) {
            // Back in at the end, as the latest, with the shape it had; the eldest go once there are too many.
            val kept = shapes.remove(fileId)
            shapes[fileId] = kept ?: (width.toFloat() / height)
            new = kept == null
            val eldest = shapes.keys.iterator()
            while (shapes.size > MAX_KEPT) { eldest.next(); eldest.remove() }
            shapes.entries.joinToString(";") { "${it.key}=${it.value}" }
        }
        prefs.edit().putString(SHAPES, saved).apply()
        if (new) learned.update { it + 1 }
        return new
    }

    private fun givenUpOn(fileId: String): Boolean = synchronized(failed) { fileId in failed }

    internal fun giveUpOn(fileId: String) {
        val wasKnown = known(fileId)
        val saved = synchronized(failed) {
            failed.remove(fileId)
            failed += fileId
            val eldest = failed.iterator()
            while (failed.size > MAX_KEPT) { eldest.next(); eldest.remove() }
            failed.joinToString(";")
        }
        prefs.edit().putString(NO_STILL, saved).apply()
        if (!wasKnown) learned.update { it + 1 }
    }

    fun forget() {
        synchronized(shapes) { shapes.clear() }
        synchronized(failed) { failed.clear() }
        synchronized(unmeasurable) { unmeasurable.clear() }
        prefs.edit().remove(SHAPES).remove(NO_STILL).apply()
        learned.update { it + 1 }
    }

    /**
     * A frame of the video behind [source], or null when it has none to give. Throws when the
     * connection failed on the way: that is no verdict on the video, and it's tried again.
     */
    private fun grab(source: HttpRangeSource): Bitmap? {
        val retriever = MediaMetadataRetriever()
        val frame = try {
            retriever.setDataSource(source)
            // "Any representative frame", no bigger than a tile needs.
            retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, MAX_EDGE, MAX_EDGE) ?: retriever.frameAtTime
        } catch (e: RuntimeException) {
            null
        } finally {
            runCatching { retriever.release() }
            source.close()
        }
        if (source.interrupted) throw IOException("Couldn't read the video just now")
        // Cut short by the byte budget: what was decoded may be half a frame, and isn't kept.
        return frame.takeUnless { source.starved }
    }

    /**
     * Measures the video [still] without taking a frame of it: only its header is read (where the
     * file says its size and turn, at its start or its end), at most [MEASURE_BUDGET] bytes,
     * through the same client and rules as a still. Nothing for a video with [nothingToMeasure].
     * A read the connection cut short is tried again on a later round; one that couldn't be read
     * or ran past its budget isn't, until Matty starts again. A still taken later measures it as before.
     */
    suspend fun measure(still: VideoStill) {
        if (nothingToMeasure(still.fileId) || !TransportPolicy.isAllowed(still.url)) return
        val measured = gate.withPermit {
            coroutineScope {
                val source = HttpRangeSource(http(), still.url, MEASURE_BUDGET)
                val work = async(Dispatchers.IO) { readSize(source).let { measuredOf(it, source.interrupted, source.starved) } }
                try { work.await() } catch (e: CancellationException) { source.cancel(); throw e }
            }
        }
        record(still.fileId, measured)
    }

    /**
     * The first frame of the video at [url] that [takes] of those at [timesMs], at most [maxEdge]
     * across, or null when none does or it can't be read. Nothing of it is kept.
     */
    internal suspend fun frameAt(url: String, timesMs: List<Long>, maxEdge: Int, takes: (Bitmap) -> Boolean): Bitmap? {
        if (!TransportPolicy.isAllowed(url)) return null
        return gate.withPermit {
            coroutineScope {
                val source = HttpRangeSource(http(), url)
                val work = async(Dispatchers.IO) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(source)
                        timesMs.firstNotNullOfOrNull { at ->
                            retriever.getScaledFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST, maxEdge, maxEdge)?.takeIf(takes)
                        }
                    } catch (e: RuntimeException) {
                        null
                    } finally {
                        runCatching { retriever.release() }
                        source.close()
                    }
                }
                try { work.await() } catch (e: CancellationException) { source.cancel(); throw e }
            }
        }
    }

    /** The size the video behind [source] shows at, from its header alone; null when it can't be had. */
    private fun readSize(source: HttpRangeSource): Pair<Int, Int>? {
        val retriever = MediaMetadataRetriever()
        val size = try {
            retriever.setDataSource(source)
            shownSizeOf(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION),
            )
        } catch (e: RuntimeException) {
            null
        } finally {
            runCatching { retriever.release() }
            source.close()
        }
        return size
    }

    inner class FetcherFactory : Fetcher.Factory<VideoStill> {
        override fun create(data: VideoStill, options: Options, imageLoader: ImageLoader): Fetcher = Fetcher {
            val key = cacheKey(data)
            val cache = imageLoader.diskCache
            cache?.openSnapshot(key)?.let { snap ->
                // A still kept from before the shape memory let this video go: measured again (its header only).
                if (aspect(data.fileId) == null) runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(snap.data.toString(), bounds)
                    learn(data.fileId, bounds.outWidth, bounds.outHeight)
                }
                return@Fetcher SourceFetchResult(ImageSource(snap.data, cache.fileSystem, key, snap), "image/webp", DataSource.DISK)
            }
            if (givenUpOn(data.fileId)) throw NoStill()
            val frame = gate.withPermit {
                if (!TransportPolicy.isAllowed(data.url)) null else coroutineScope {
                    val source = HttpRangeSource(http(), data.url, refusalPasses = data.refusalPasses)
                    val work = async(Dispatchers.IO) { grab(source) }
                    // The tile scrolled away: the read stops there, and the slot is free for one on screen.
                    try { work.await() } catch (e: CancellationException) { source.cancel(); throw e }
                }
            }
            if (frame == null) { giveUpOn(data.fileId); throw NoStill() }
            learn(data.fileId, frame.width, frame.height)
            cache?.openEditor(key)?.let { editor ->
                try {
                    cache.fileSystem.write(editor.data) { frame.compress(Bitmap.CompressFormat.WEBP_LOSSY, STILL_QUALITY, outputStream()) }
                    editor.commit()
                } catch (e: Exception) {
                    runCatching { editor.abort() }
                }
            }
            ImageFetchResult(frame.asImage(), isSampled = true, dataSource = DataSource.NETWORK) as FetchResult
        }
    }

    class StillKeyer : Keyer<VideoStill> {
        override fun key(data: VideoStill, options: Options): String = cacheKey(data)
    }

    companion object {
        private const val SHAPES = "video_shapes"
        private const val NO_STILL = "video_no_still"
        /** The latest few hundred are plenty: an older video is simply looked at again when it's next seen. */
        private const val MAX_KEPT = 400
        private const val MAX_EDGE = 960
        /** Looks like a JPEG of 84. */
        private const val STILL_QUALITY = 80
        /** A header is a block or two; a long video's index at the end of the file may take a few more. */
        private const val MEASURE_BUDGET = 2L * 1024 * 1024
        /** Not "video-still:": up to 0.1.43 what was kept under that was a JPEG. */
        fun cacheKey(still: VideoStill) = "video-still-webp:${still.fileId}"
    }
}

/**
 * A remote file read a block at a time, as the media framework asks for it: the index of an MP4
 * can sit at either end, so the decoder jumps about, and only what it touches is fetched. Gives
 * up (end of file) past [limit] bytes ([BUDGET] for a still), or when the server won't serve
 * ranges, rather than pull a whole video down for one frame. Of each answer it reads no more than
 * the block it asked for.
 */
internal class HttpRangeSource(
    private val http: OkHttpClient,
    private val url: String,
    limit: Long = BUDGET,
    private val refusalPasses: Boolean = false,
) : MediaDataSource() {
    private var total = -1L
    private var spent = 0L
    private var budget = limit
    private var dead = false
    private val blocks = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > KEPT
    }

    /** A request failed on the way (no connection, a timeout, a busy server): that says nothing about the video. */
    @Volatile var interrupted = false
        private set

    /** The decoder asked for more than a still is worth: whatever it made of the rest isn't to be trusted. */
    @Volatile var starved = false
        private set

    @Volatile private var cancelled = false
    @Volatile private var call: okhttp3.Call? = null

    /** Stops the read from any thread (never synchronized: [readAt] holds the lock while a block is on the wire). */
    fun cancel() {
        cancelled = true
        call?.cancel()
    }

    @Synchronized
    override fun getSize(): Long {
        if (total < 0 && !dead) block(0)
        return total
    }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (dead || position < 0) return -1
        val index = position / BLOCK
        val data = block(index) ?: return -1
        val within = (position - index * BLOCK).toInt()
        val n = minOf(size, data.size - within)
        if (n <= 0) return -1
        System.arraycopy(data, within, buffer, offset, n)
        return n
    }

    private fun block(index: Long): ByteArray? {
        blocks[index]?.let { return it }
        val start = index * BLOCK
        if (cancelled || total in 0..start) return null
        if (spent >= budget) { starved = true; return null }
        val data = try { fetch(start) } catch (e: IOException) { interrupted = true; null }
        if (data == null) { dead = true; return null }
        // Matroska (WebM, MKV) isn't laid out for finding one frame: Android's reader walks it
        // cluster after cluster, megabytes of it, and often past the whole budget for nothing.
        // Its first frame is near the start or it isn't worth having.
        if (index == 0L && data.size >= 4 && data[0] == 0x1A.toByte() && data[1] == 0x45.toByte() && data[2] == 0xDF.toByte() && data[3] == 0xA3.toByte()) {
            budget = minOf(budget, MATROSKA_BUDGET)
        }
        spent += data.size
        blocks[index] = data
        return data
    }

    private fun fetch(start: Long): ByteArray? {
        val request = Request.Builder().url(url)
            .header("Range", "bytes=$start-${start + BLOCK - 1}")
            .build()
        val asked = http.newCall(request).also { call = it }
        if (cancelled) asked.cancel()
        asked.execute().use { resp ->
            val body = resp.body ?: return null
            when (resp.code) {
                206 -> {
                    // "bytes 0-262143/7340032"
                    resp.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull()?.let { total = it }
                }
                // No ranges here: the start of the file is still the start, anything further isn't worth the whole download.
                200 -> {
                    if (start != 0L) return null
                    if (total < 0) total = body.contentLength()
                }
                // Gone, or not this reader's to see: that won't change by asking again.
                403 -> { interrupted = refusalPasses; return null }
                404, 410, 416 -> return null
                // Busy, signed out for a moment, a gateway hiccup: nothing to hold against the video.
                else -> { interrupted = true; return null }
            }
            val source = body.source()
            val buffer = okio.Buffer()
            while (buffer.size < BLOCK) { if (source.read(buffer, BLOCK - buffer.size) == -1L) break }
            return buffer.readByteArray()
        }
    }

    @Synchronized
    override fun close() { blocks.clear(); dead = true }

    private companion object {
        const val BLOCK = 256L * 1024
        const val KEPT = 32
        const val BUDGET = TILE_MOST_BYTES
        /** Eight blocks: fewer than [KEPT], so nothing read is ever fetched twice. */
        const val MATROSKA_BUDGET = 2L * 1024 * 1024
    }
}
