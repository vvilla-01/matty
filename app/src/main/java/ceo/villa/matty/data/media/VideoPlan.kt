package ceo.villa.matty.data.media

import kotlin.math.min

/** How videos from Photos & videos and from shares go up (Settings, Video quality). */
enum class VideoQuality {
    /** Made smaller: the short side at most 720, 2 Mbit/s up to 10 minutes and 1.5 beyond. */
    Standard,
    /** Made smaller, sharper: the short side at most 720, 4 Mbit/s. */
    High,
    /** Sent as they are (cleaned, as every video is). */
    Original;

    companion object {
        /** The saved choice; Standard when nothing (or nothing known) was saved. */
        fun saved(name: String?): VideoQuality = entries.firstOrNull { it.name == name } ?: Standard
    }
}

/** Where a picked file came from: only Photos & videos and shares are made smaller; Files sends files as they are. */
enum class PickedFrom { PhotosAndVideos, Files, Share }

/** Whether videos picked from [from] are made smaller before they go. */
fun compressesVideos(from: PickedFrom): Boolean = from != PickedFrom.Files

/** What is known of a picked video, read from it before anything is sent. */
data class VideoFacts(
    /** The picture's size as stored (its turn doesn't change its short side). */
    val width: Int,
    val height: Int,
    /** 0 when the file doesn't say. */
    val durationMs: Long,
    val bytes: Long,
    /** The video track's codec ("video/avc" is H.264); null when unknown. */
    val videoMime: String?,
    /** Whether the file is of the MP4 family (MP4, MOV, 3GP), as opposed to WebM or Matroska. */
    val mp4Family: Boolean,
    /** The tracks' own bitrates in bit/s, where they say; null when they don't. */
    val videoBitrate: Int?,
    val audioBitrate: Int?,
    val hasAudio: Boolean,
    /** An HDR recording (HLG or PQ), which is tone-mapped to an ordinary picture. */
    val hdr: Boolean,
) {
    val shortSide: Int get() = min(width, height)

    /** The whole file's bitrate in bit/s, Signal's way (bytes over duration); null without a duration. */
    val totalBitrate: Long? get() = if (durationMs > 0) bytes * 8_000L / durationMs else null
}

/** What a video is made into: the short side, and the video and audio bitrates in bit/s. */
data class VideoTarget(val shortSide: Int, val videoBitrate: Int, val audioBitrate: Int) {
    val totalBitrate: Int get() = videoBitrate + audioBitrate
}

/** What happens to a picked video. */
sealed interface VideoPlan {
    /** Already small enough, H.264 in MP4: sent as it is (cleaned). */
    data object AsItIs : VideoPlan
    /** Made smaller to [target]; [scale] when its short side comes down. */
    data class Compress(val target: VideoTarget, val scale: Boolean) : VideoPlan
    /** Can't be made small enough for the server's limit of [limit] bytes: not sent. */
    data class TooBig(val limit: Long) : VideoPlan
}

/** What happens to a video once a pass has made it ([VideoPlans.afterPass]). */
sealed interface AfterPass {
    /** It fits: it is sent. */
    data object Send : AfterPass
    /** Over the limit: made once more at [target]. */
    data class Again(val target: VideoTarget) : AfterPass
    /** Still over the server's limit of [limit] bytes: not sent. */
    data class TooBig(val limit: Long) : AfterPass
}

/**
 * Signal's rules for sending videos (its 720p tier), with the server's file limit. Every number is
 * in bit/s or bytes; durations in milliseconds.
 */
object VideoPlans {
    const val KBIT = 1_000
    const val MBIT = 1_000_000

    const val SHORT_SIDE = 720
    const val STANDARD_BITRATE = 2 * MBIT
    /** Standard, for a video over [STANDARD_LONG_MS]. */
    const val STANDARD_LONG_BITRATE = 1_500 * KBIT
    const val STANDARD_LONG_MS = 10L * 60 * 1000
    const val HIGH_BITRATE = 4 * MBIT
    const val AUDIO_BITRATE = 128 * KBIT

    /** Signal's floors: what a target is never capped below, whatever the source. */
    const val MIN_SHORT_SIDE = 240
    const val MIN_VIDEO_BITRATE = 64 * KBIT
    const val MIN_AUDIO_BITRATE = 32 * KBIT

    /** A source within this of its target's total bitrate (and H.264 in MP4) is sent as it is. */
    const val SKIP_FACTOR = 1.2

    /** The share of the server's limit a video is planned for: what the encoder overshoots stays under it. */
    const val PLAN_SHARE = 0.95
    /** Below this, a video with a short side over [SMALL_SHORT_SIDE] goes down to it to fit. */
    const val FIT_FLOOR = 500 * KBIT
    const val SMALL_SHORT_SIDE = 480
    /** Below this at [SMALL_SHORT_SIDE], a video can't be made to fit. */
    const val SMALL_FIT_FLOOR = 300 * KBIT
    /** A video that came out over the limit is made again at this share of its bitrate, once. */
    const val AGAIN_SHARE = 0.85

    /** The target for [quality] and a video of [durationMs], before it is capped to the source. */
    fun tier(quality: VideoQuality, durationMs: Long): VideoTarget = when (quality) {
        VideoQuality.High -> VideoTarget(SHORT_SIDE, HIGH_BITRATE, AUDIO_BITRATE)
        else -> VideoTarget(SHORT_SIDE, if (durationMs > STANDARD_LONG_MS) STANDARD_LONG_BITRATE else STANDARD_BITRATE, AUDIO_BITRATE)
    }

    /**
     * [target] never above the source (so a small video never grows), and never under Signal's
     * floors. A track that doesn't say its bitrate is held under the whole file's bitrate instead:
     * its audio at most that, and its picture at most that less the audio it is given. When that
     * whole is too small for the target's audio and the picture's floor, the audio gets what the
     * picture's floor leaves (never under its own floor). When the two still add up to more than
     * the whole, the picture gives up the difference first, down to its floor, then the sound,
     * down to its own. So the two add up to no more than the whole wherever the floors allow:
     * from 96 kbit/s with sound, from 64 kbit/s without.
     */
    fun capped(target: VideoTarget, source: VideoFacts): VideoTarget {
        fun cap(t: Int, s: Int?, floor: Int) = if (s == null || s <= 0) t else min(t, maxOf(s, floor))
        val total = source.totalBitrate?.takeIf { it > 0 }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
        var audio = when {
            !source.hasAudio -> 0
            source.audioBitrate == null && total != null && total < target.audioBitrate + MIN_VIDEO_BITRATE ->
                maxOf(total - MIN_VIDEO_BITRATE, MIN_AUDIO_BITRATE)
            else -> cap(target.audioBitrate, source.audioBitrate ?: total, MIN_AUDIO_BITRATE)
        }
        var video = cap(target.videoBitrate, source.videoBitrate ?: total?.let { maxOf(it - audio, 1) }, MIN_VIDEO_BITRATE)
        if (total != null && video + audio > total) {
            val over = video + audio - total
            val fromVideo = min(over, maxOf(video - MIN_VIDEO_BITRATE, 0))
            video -= fromVideo
            audio -= min(over - fromVideo, maxOf(audio - MIN_AUDIO_BITRATE, 0))
        }
        return VideoTarget(
            shortSide = cap(target.shortSide, source.shortSide, MIN_SHORT_SIDE),
            videoBitrate = video,
            audioBitrate = audio,
        )
    }

    /**
     * What to do with [source] at [quality] (never Original), for a server whose file limit is
     * [limit] bytes (null when it doesn't say).
     */
    fun plan(source: VideoFacts, quality: VideoQuality, limit: Long?): VideoPlan {
        val tier = tier(quality, source.durationMs)
        val target = capped(tier, source)
        val fits = limit == null || limit <= 0 || source.bytes <= limit
        val total = source.totalBitrate
        // Signal's rule: already H.264 in MP4, near the target's bitrate, no bigger than it, and within the limit.
        if (source.mp4Family && source.videoMime == "video/avc" && total != null && total <= target.totalBitrate * SKIP_FACTOR &&
            source.shortSide <= tier.shortSide && fits) return VideoPlan.AsItIs
        val fitted = fit(target, source.durationMs, limit, source.shortSide) ?: return VideoPlan.TooBig(limit!!)
        return VideoPlan.Compress(fitted, scale = fitted.shortSide < source.shortSide)
    }

    /**
     * [target] lowered to fit [PLAN_SHARE] of [limit] over [durationMs], counting its audio: the
     * video bitrate first, then (under [FIT_FLOOR]) the short side down to [SMALL_SHORT_SIDE].
     * Null when even that can't fit; [target] itself when there is no limit or no duration.
     */
    fun fit(target: VideoTarget, durationMs: Long, limit: Long?, sourceShortSide: Int): VideoTarget? {
        if (limit == null || limit <= 0 || durationMs <= 0) return target
        val seconds = durationMs / 1000.0
        val room = (limit * PLAN_SHARE * 8 - target.audioBitrate * seconds) / seconds
        if (room >= target.videoBitrate) return target
        val video = room.toInt()
        if (target.shortSide > SMALL_SHORT_SIDE) {
            if (room >= FIT_FLOOR) return target.copy(videoBitrate = video)
            if (room >= SMALL_FIT_FLOOR) return target.copy(shortSide = min(SMALL_SHORT_SIDE, sourceShortSide), videoBitrate = video)
            return null
        }
        return if (room >= SMALL_FIT_FLOOR) target.copy(videoBitrate = video) else null
    }

    /** The one more pass for a video that came out over the limit: [AGAIN_SHARE] of its bitrate. */
    fun again(target: VideoTarget): VideoTarget = target.copy(videoBitrate = (target.videoBitrate * AGAIN_SHARE).toInt())

    /**
     * What follows a pass at [target] that made a file of [made] bytes, for a server whose file
     * limit is [limit] bytes (null when it doesn't say): it goes when it fits; over the limit after
     * the first pass, one more pass at [again]; over it after that one, it isn't sent.
     */
    fun afterPass(made: Long, limit: Long?, target: VideoTarget, firstPass: Boolean): AfterPass = when {
        limit == null || limit <= 0 || made <= limit -> AfterPass.Send
        firstPass -> AfterPass.Again(again(target))
        else -> AfterPass.TooBig(limit)
    }

    /**
     * Whether a failed compression is tried once more with the picture tone-mapped in OpenGL: only
     * for an HDR video, whose first try asked the decoder to tone-map, and only once.
     */
    fun retryInOpenGl(source: VideoFacts, attempt: Int): Boolean = source.hdr && attempt == 1

    /**
     * After the compression failed, or made a file no smaller ([keepMade]): whether the original
     * goes instead (cleaned), which only an MP4-family file within the limit may.
     */
    fun originalInstead(source: VideoFacts, limit: Long?): Boolean = source.mp4Family && (limit == null || limit <= 0 || source.bytes <= limit)

    /**
     * Whether a file of [made] bytes that a pass made from [source] is sent: not when it came out
     * no smaller than the source and the source may go as it is ([originalInstead]); the original
     * goes then, cleaned.
     */
    fun keepMade(made: Long, source: VideoFacts, limit: Long?): Boolean = made < source.bytes || !originalInstead(source, limit)
}

/** The server's largest file in bytes, from its client config; null when it doesn't say. */
fun maxFileSizeOf(config: Map<String, String>): Long? = config["MaxFileSize"]?.trim()?.toLongOrNull()?.takeIf { it > 0 }

/** A server's limit as people read it: "100 MB", "1.5 GB". */
fun limitWords(bytes: Long): String {
    fun words(v: Double, unit: String) = if (v == Math.floor(v)) "${v.toLong()} $unit" else "%.1f %s".format(java.util.Locale.ROOT, v, unit)
    return when {
        bytes >= 1L shl 30 -> words(bytes / (1L shl 30).toDouble(), "GB")
        bytes >= 1L shl 20 -> words(bytes / (1L shl 20).toDouble(), "MB")
        bytes >= 1L shl 10 -> words(bytes / (1L shl 10).toDouble(), "KB")
        else -> "$bytes bytes"
    }
}

/** What the person is told when a video can't be made small enough for the server. */
fun tooBigToSend(name: String, limit: Long) = "$name wasn't sent because it can't be made smaller than this server's limit of ${limitWords(limit)}."

/** What the person is told when this phone couldn't make a video smaller and it can't go as it is. */
fun couldNotCompress(name: String) = "$name wasn't sent because this phone couldn't make it smaller."

/** What is said of the upload chip while a video is made smaller: [fraction] from 0 to 1. */
fun compressingWords(fraction: Float): String = "Compressing… ${compressingPercent(fraction)}"

/** The percent the upload chip shows under its compress sign while a video is made smaller: [fraction] from 0 to 1. */
fun compressingPercent(fraction: Float): String = "${(fraction.coerceIn(0f, 1f) * 100).toInt()}%"
