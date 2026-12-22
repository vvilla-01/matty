package ceo.villa.matty.data.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4OrientationData
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.coroutines.resume

/**
 * What the muxer writes beside the picture and sound: only which way up the video is. The
 * source's position (©xyz in moov/udta), its maker and other keys (moov/meta), its XMP (a
 * top-level uuid box) and its times would otherwise be copied into the made file. The cleaner
 * runs on the made file all the same.
 */
@OptIn(UnstableApi::class)
object OnlyOrientation : InAppMp4Muxer.MetadataProvider {
    override fun updateMetadataEntries(metadataEntries: MutableSet<Metadata.Entry>) {
        metadataEntries.retainAll { it is Mp4OrientationData }
    }
}

/** Reads a picked video's facts before anything is sent: its size, length, codec and bitrates. */
object VideoProbe {
    /** Null when the phone can't read it as a video. */
    fun read(file: File, mp4Family: Boolean): VideoFacts? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.path)
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return null
            val width = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (width <= 0 || height <= 0) return null
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val transfer = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()
            val tracks = tracks(file)
            val video = tracks.firstOrNull { it.mime.startsWith("video/") }
            val audio = tracks.firstOrNull { it.mime.startsWith("audio/") }
            return VideoFacts(
                width = width, height = height, durationMs = duration, bytes = file.length(),
                videoMime = video?.mime, mp4Family = mp4Family,
                videoBitrate = video?.bitrate, audioBitrate = audio?.bitrate,
                hasAudio = audio != null || r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
                hdr = transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084,
            )
        } catch (e: RuntimeException) {
            return null
        } finally {
            runCatching { r.release() }
        }
    }

    private class Track(val mime: String, val bitrate: Int?)

    private fun tracks(file: File): List<Track> {
        val x = MediaExtractor()
        return try {
            x.setDataSource(file.path)
            (0 until x.trackCount).mapNotNull { i ->
                val f = x.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: return@mapNotNull null
                Track(mime, if (f.containsKey(MediaFormat.KEY_BIT_RATE)) f.getInteger(MediaFormat.KEY_BIT_RATE).takeIf { it > 0 } else null)
            }
        } catch (e: Exception) {
            emptyList()
        } finally {
            runCatching { x.release() }
        }
    }
}

/**
 * Makes a video smaller with media3 Transformer, the way Signal sends videos: H.264 and AAC in an
 * MP4 whose index comes first, a key frame every second, the source's frame rate, and an HDR
 * recording tone-mapped to an ordinary picture. One video at a time: each holds the phone's
 * hardware codecs.
 */
@OptIn(UnstableApi::class)
object VideoCompressor {
    private val one = Mutex()

    /** How often the progress is read. */
    private const val PROGRESS_MS = 250L

    sealed interface Result {
        class Made(val file: File) : Result
        class Failed(val error: ExportException?) : Result
    }

    /**
     * [source] made into [out] at [target] (its short side brought down when [scale]), with the
     * picture tone-mapped by the decoder, or in OpenGL when [openGl]. [progress] hears 0 to 1.
     * Cancelling stops the work; [out] is deleted whenever nothing was made.
     */
    suspend fun compress(context: Context, source: File, out: File, target: VideoTarget, scale: Boolean, openGl: Boolean, progress: (Float) -> Unit): Result = one.withLock {
        val thread = HandlerThread("matty-video").apply { start() }
        val handler = Handler(thread.looper)
        var transformer: Transformer? = null
        try {
            val result = suspendCancellableCoroutine<Result> { cont ->
                cont.invokeOnCancellation { handler.post { transformer?.cancel() } }
                handler.post {
                    try {
                        val t = build(context, thread, target, out, cont)
                        transformer = t
                        t.start(composition(source, target, scale, openGl), out.path)
                        val holder = ProgressHolder()
                        val tick = object : Runnable {
                            override fun run() {
                                if (!cont.isActive) return
                                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress / 100f)
                                handler.postDelayed(this, PROGRESS_MS)
                            }
                        }
                        handler.post(tick)
                    } catch (e: RuntimeException) {
                        if (cont.isActive) cont.resume(Result.Failed(null))
                    }
                }
            }
            if (result !is Result.Made) out.delete()
            return result
        } catch (e: Throwable) {
            // Cancelled: the cancel posted above runs first, then what it left is deleted.
            out.delete()
            handler.post { out.delete() }
            throw e
        } finally {
            thread.quitSafely()
        }
    }

    private fun build(context: Context, thread: HandlerThread, target: VideoTarget, out: File, cont: CancellableContinuation<Result>): Transformer {
        val video = VideoEncoderSettings.Builder().setBitrate(target.videoBitrate).setiFrameIntervalSeconds(1f).build()
        val encoders = DefaultEncoderFactory.Builder(context.applicationContext)
            .setRequestedVideoEncoderSettings(video)
            .apply { if (target.audioBitrate > 0) setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(target.audioBitrate).build()) }
            .setEnableFallback(true)
            .build()
        return Transformer.Builder(context.applicationContext)
            .setLooper(thread.looper)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoders)
            .setMuxerFactory(InAppMp4Muxer.Factory(OnlyOrientation))
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (cont.isActive) cont.resume(Result.Made(out))
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    if (cont.isActive) cont.resume(Result.Failed(exportException))
                }
            })
            .build()
    }

    private fun composition(source: File, target: VideoTarget, scale: Boolean, openGl: Boolean): Composition {
        val effects = if (scale) listOf(Presentation.createForShortSide(target.shortSide).copyWithUnsetSideRoundedTo(2)) else emptyList()
        val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source)))
            .setEffects(Effects(emptyList(), effects))
            .build()
        return Composition.Builder(EditedMediaItemSequence.Builder(item).build())
            .setHdrMode(if (openGl) Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL else Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC)
            .build()
    }
}
