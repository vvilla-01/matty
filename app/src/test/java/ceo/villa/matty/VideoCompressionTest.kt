package ceo.villa.matty

import androidx.media3.common.Metadata
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.container.Mp4LocationData
import androidx.media3.container.Mp4OrientationData
import androidx.media3.container.Mp4TimestampData
import androidx.media3.container.XmpData
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.media.AfterPass
import ceo.villa.matty.data.media.ArraySource
import ceo.villa.matty.data.media.MediaKind
import ceo.villa.matty.data.media.Orientation
import ceo.villa.matty.data.media.OnlyOrientation
import ceo.villa.matty.data.media.OutgoingMedia
import ceo.villa.matty.data.media.PickedFrom
import ceo.villa.matty.data.media.SentShape
import ceo.villa.matty.data.media.VideoFacts
import ceo.villa.matty.data.media.VideoPlan
import ceo.villa.matty.data.media.VideoPlans
import ceo.villa.matty.data.media.VideoQuality
import ceo.villa.matty.data.media.VideoTarget
import ceo.villa.matty.data.media.cleanLossless
import ceo.villa.matty.data.media.cleanMovie
import ceo.villa.matty.data.media.compressesVideos
import ceo.villa.matty.data.media.compressingPercent
import ceo.villa.matty.data.media.compressingWords
import ceo.villa.matty.data.media.couldNotCompress
import ceo.villa.matty.data.media.isMatroska
import ceo.villa.matty.data.media.learnSentShape
import ceo.villa.matty.data.media.limitWords
import ceo.villa.matty.data.media.maxFileSizeOf
import ceo.villa.matty.data.media.tooBigToSend
import ceo.villa.matty.data.media.turnOf
import ceo.villa.matty.data.net.MediaShapes
import ceo.villa.matty.data.net.VideoStills
import ceo.villa.matty.service.VideoWorkCount
import ceo.villa.matty.service.VideoWorkStops
import ceo.villa.matty.ui.chat.tileShapeOf
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream

/**
 * Videos from Photos & videos and shares are made smaller before they go, by Signal's rules and
 * the server's file limit; what the muxer writes carries no position or other detail of the
 * source; and your own uploads take their shape at once.
 */
class VideoCompressionTest {
    private val mb = 1024L * 1024

    private fun facts(
        width: Int = 1920, height: Int = 1080, durationMs: Long = 60_000, bytes: Long = 150 * mb,
        videoMime: String? = "video/avc", mp4: Boolean = true, videoBitrate: Int? = 20_000_000, audioBitrate: Int? = 256_000,
        hasAudio: Boolean = true, hdr: Boolean = false,
    ) = VideoFacts(width, height, durationMs, bytes, videoMime, mp4, videoBitrate, audioBitrate, hasAudio, hdr)

    // ---- the plan --------------------------------------------------------------------------

    @Test fun `Standard is 720 at 2 Mbit up to ten minutes and 1_5 beyond, High is 720 at 4, audio 128k`() {
        assertEquals(VideoTarget(720, 2_000_000, 128_000), VideoPlans.tier(VideoQuality.Standard, 10 * 60_000L))
        assertEquals(VideoTarget(720, 1_500_000, 128_000), VideoPlans.tier(VideoQuality.Standard, 10 * 60_000L + 1))
        assertEquals(VideoTarget(720, 4_000_000, 128_000), VideoPlans.tier(VideoQuality.High, 60 * 60_000L))
    }

    @Test fun `a target is never above the source, and never under Signal's floors`() {
        val small = facts(width = 640, height = 360, videoBitrate = 800_000, audioBitrate = 96_000)
        assertEquals(VideoTarget(360, 800_000, 96_000), VideoPlans.capped(VideoPlans.tier(VideoQuality.Standard, 60_000), small))
        val tiny = facts(width = 160, height = 90, videoBitrate = 20_000, audioBitrate = 8_000)
        assertEquals(VideoTarget(240, 64_000, 32_000), VideoPlans.capped(VideoPlans.tier(VideoQuality.Standard, 60_000), tiny))
        // No sound: none is asked for. Bitrates the tracks don't give, in a file well over the tier: the tier's.
        assertEquals(0, VideoPlans.capped(VideoPlans.tier(VideoQuality.High, 60_000), facts(hasAudio = false)).audioBitrate)
        assertEquals(VideoTarget(720, 4_000_000, 128_000), VideoPlans.capped(VideoPlans.tier(VideoQuality.High, 60_000), facts(videoBitrate = null, audioBitrate = null)))
        // No duration either: nothing to hold it under, so the tier's.
        assertEquals(VideoTarget(720, 4_000_000, 128_000), VideoPlans.capped(VideoPlans.tier(VideoQuality.High, 0), facts(durationMs = 0, videoBitrate = null, audioBitrate = null)))
    }

    @Test fun `tracks that don't say their bitrate are held under the whole file's, so a small video is never asked to grow`() {
        // 60 s of 1080p VP9 in WebM at 1 Mbit/s in all: Matroska gives no track bitrates.
        val webm = facts(videoMime = "video/x-vnd.on2.vp9", mp4 = false, bytes = 1_000_000L * 60 / 8, videoBitrate = null, audioBitrate = null)
        val webmPlan = VideoPlans.plan(webm, VideoQuality.Standard, 100 * mb) as VideoPlan.Compress
        assertEquals(VideoTarget(720, 872_000, 128_000), webmPlan.target)
        assertTrue(webmPlan.target.totalBitrate <= webm.totalBitrate!!)
        // 60 s of 1080 by 1920 H.264 in MP4 at 1.5 Mbit/s, its video track without a bitrate box.
        val mp4 = facts(width = 1080, height = 1920, bytes = 1_500_000L * 60 / 8, videoBitrate = null, audioBitrate = null)
        val mp4Plan = VideoPlans.plan(mp4, VideoQuality.Standard, 100 * mb) as VideoPlan.Compress
        assertEquals(VideoTarget(720, 1_372_000, 128_000), mp4Plan.target)
        assertTrue(mp4Plan.target.totalBitrate <= mp4.totalBitrate!!)
        // The sound's stated bitrate counts; a stated picture bitrate wins over the whole file's.
        assertEquals(VideoTarget(720, 904_000, 96_000), VideoPlans.capped(VideoPlans.tier(VideoQuality.Standard, 60_000), webm.copy(audioBitrate = 96_000)))
        assertEquals(VideoTarget(720, 700_000, 128_000), VideoPlans.capped(VideoPlans.tier(VideoQuality.Standard, 60_000), webm.copy(videoBitrate = 700_000)))
        // No sound: the whole file's bitrate is the picture's.
        assertEquals(VideoTarget(720, 1_000_000, 0), VideoPlans.capped(VideoPlans.tier(VideoQuality.Standard, 60_000), webm.copy(hasAudio = false)))
        // A file under the floors: the floors.
        assertEquals(VideoTarget(720, 64_000, 32_000), VideoPlans.capped(VideoPlans.tier(VideoQuality.Standard, 60_000), webm.copy(bytes = 20_000L * 60 / 8)))
        // 60 s of WebM at 150 kbit/s in all, too little for 128k of sound and the picture's floor:
        // the picture gets its floor and the sound the rest, so the whole stays at 150k.
        val thin = webm.copy(bytes = 150_000L * 60 / 8)
        for (quality in listOf(VideoQuality.Standard, VideoQuality.High)) {
            val thinPlan = VideoPlans.plan(thin, quality, 100 * mb) as VideoPlan.Compress
            assertEquals(VideoTarget(720, 64_000, 86_000), thinPlan.target)
            assertTrue(thinPlan.target.totalBitrate <= 150_000)
        }
        // The same file whose sound says 40k: the sound keeps its own 40k and the picture has the rest.
        assertEquals(VideoTarget(720, 110_000, 40_000), (VideoPlans.plan(thin.copy(audioBitrate = 40_000), VideoQuality.Standard, 100 * mb) as VideoPlan.Compress).target)
        // Under 96k in all the floors win: 64k of picture and 32k of sound.
        assertEquals(VideoTarget(720, 64_000, 32_000), VideoPlans.capped(VideoPlans.tier(VideoQuality.Standard, 60_000), webm.copy(bytes = 90_000L * 60 / 8)))
    }

    @Test fun `tracks that say their bitrates never add up to more than the whole file, where the floors allow`() {
        val webm = facts(videoMime = "video/x-vnd.on2.vp9", mp4 = false, videoBitrate = null, audioBitrate = null)
        // 150 kbit/s in all, only the picture saying its bitrate (100k): the picture gives way to its floor.
        val pictureSays = webm.copy(bytes = 150_000L * 60 / 8, videoBitrate = 100_000)
        val pictureSaysPlan = VideoPlans.plan(pictureSays, VideoQuality.Standard, 100 * mb) as VideoPlan.Compress
        assertEquals(VideoTarget(720, 64_000, 86_000), pictureSaysPlan.target)
        assertTrue(pictureSaysPlan.target.totalBitrate <= pictureSays.totalBitrate!!)
        // 100 kbit/s in all, the sound saying 40k: the picture is at its floor, so the sound gives way.
        val soundSays = webm.copy(bytes = 100_000L * 60 / 8, audioBitrate = 40_000)
        val soundSaysPlan = VideoPlans.plan(soundSays, VideoQuality.Standard, 100 * mb) as VideoPlan.Compress
        assertEquals(VideoTarget(720, 64_000, 36_000), soundSaysPlan.target)
        assertTrue(soundSaysPlan.target.totalBitrate <= soundSays.totalBitrate!!)
        // No sound: the picture alone is held under the whole, whatever it says.
        assertEquals(VideoTarget(720, 150_000, 0), VideoPlans.capped(VideoPlans.tier(VideoQuality.Standard, 60_000), pictureSays.copy(hasAudio = false, videoBitrate = 200_000)))
    }

    @Test fun `a made file no smaller than the source isn't sent when the source may go as it is`() {
        val mp4 = facts(bytes = 10 * mb)
        // Smaller: it goes.
        assertTrue(VideoPlans.keepMade(10 * mb - 1, mp4, 100 * mb))
        // No smaller, and an MP4 within the limit (or with none): the original goes instead.
        assertFalse(VideoPlans.keepMade(10 * mb, mp4, 100 * mb))
        assertFalse(VideoPlans.keepMade(20 * mb, mp4, 100 * mb))
        assertFalse(VideoPlans.keepMade(20 * mb, mp4, null))
        // The original can't go (WebM, or over the limit): the made file is all there is.
        assertTrue(VideoPlans.keepMade(20 * mb, mp4.copy(mp4Family = false), 100 * mb))
        assertTrue(VideoPlans.keepMade(20 * mb, mp4, 5 * mb))
        val outgoing = code("java/ceo/villa/matty/data/media/OutgoingMedia.kt")
        val keep = "if (!VideoPlans.keepMade(out.length(), facts, limit)) { out.delete(); return null }"
        assertTrue(keep in outgoing)
        // Asked before the limit's check, so a file over the limit whose original fits sends the original.
        assertTrue(outgoing.indexOf(keep) < outgoing.indexOf("VideoPlans.afterPass(out.length()"))
    }

    @Test fun `a phone's recording is made 720 on its short side, whichever way up`() {
        val plan = VideoPlans.plan(facts(), VideoQuality.Standard, 100 * mb) as VideoPlan.Compress
        assertEquals(VideoTarget(720, 2_000_000, 128_000), plan.target)
        assertTrue(plan.scale)
        val upright = VideoPlans.plan(facts(width = 1080, height = 1920), VideoQuality.High, 100 * mb) as VideoPlan.Compress
        assertEquals(720, upright.target.shortSide)
        assertEquals(4_000_000, upright.target.videoBitrate)
    }

    @Test fun `H_264 in MP4 near the target, no bigger and within the limit, goes as it is`() {
        // 60 s at 2.1 Mbit/s in all: within 1.2 times 2.128.
        val near = facts(width = 1280, height = 720, bytes = 2_100_000L * 60 / 8, videoBitrate = 2_000_000, audioBitrate = 128_000)
        assertEquals(VideoPlan.AsItIs, VideoPlans.plan(near, VideoQuality.Standard, 100 * mb))
        assertEquals(VideoPlan.AsItIs, VideoPlans.plan(near, VideoQuality.Standard, null))
        // Each rule on its own makes it compressed.
        assertTrue(VideoPlans.plan(near.copy(videoMime = "video/hevc"), VideoQuality.Standard, 100 * mb) is VideoPlan.Compress)
        assertTrue(VideoPlans.plan(near.copy(mp4Family = false), VideoQuality.Standard, 100 * mb) is VideoPlan.Compress)
        assertTrue(VideoPlans.plan(near.copy(bytes = 3_000_000L * 60 / 8), VideoQuality.Standard, 100 * mb) is VideoPlan.Compress)
        assertTrue(VideoPlans.plan(near.copy(width = 1920, height = 1080), VideoQuality.Standard, 100 * mb) is VideoPlan.Compress)
        assertTrue(VideoPlans.plan(near, VideoQuality.Standard, near.bytes - 1) is VideoPlan.Compress)
        // No duration: its bitrate can't be told, so it is made smaller.
        assertTrue(VideoPlans.plan(near.copy(durationMs = 0), VideoQuality.Standard, 100 * mb) is VideoPlan.Compress)
    }

    @Test fun `a small video is never made bigger, and isn't scaled`() {
        val plan = VideoPlans.plan(facts(width = 640, height = 480, videoMime = "video/x-vnd.on2.vp9", mp4 = false, videoBitrate = 1_000_000, audioBitrate = 64_000, bytes = 8 * mb), VideoQuality.High, 100 * mb) as VideoPlan.Compress
        assertEquals(VideoTarget(480, 1_000_000, 64_000), plan.target)
        assertFalse(plan.scale)
    }

    @Test fun `a long video is fitted to 95 percent of the limit, counting its audio`() {
        // 20 minutes at Standard (1.5 Mbit/s) is 225 MB with its audio: over a 100 MB limit.
        val long = facts(durationMs = 20 * 60_000L, bytes = 2_000 * mb)
        val plan = VideoPlans.plan(long, VideoQuality.Standard, 100 * mb) as VideoPlan.Compress
        val seconds = 20 * 60.0
        val expected = ((100 * mb * 0.95 * 8 - 128_000 * seconds) / seconds).toInt()
        assertEquals(VideoTarget(720, expected, 128_000), plan.target)
        assertTrue((plan.target.totalBitrate * seconds / 8) <= 100 * mb * 0.95 + 1)
    }

    @Test fun `under 0_5 Mbit at 720 it goes to 480, under 0_3 there it isn't sent`() {
        // 25 minutes in 100 MB leaves about 0.4 Mbit/s for the picture; an hour about 0.1.
        val long = facts(durationMs = 25 * 60_000L, bytes = 4_000 * mb)
        val down = VideoPlans.plan(long, VideoQuality.Standard, 100 * mb) as VideoPlan.Compress
        assertEquals(480, down.target.shortSide)
        assertTrue(down.target.videoBitrate in VideoPlans.SMALL_FIT_FLOOR until VideoPlans.FIT_FLOOR)
        assertTrue(down.scale)
        assertEquals(VideoPlan.TooBig(100 * mb), VideoPlans.plan(facts(durationMs = 60 * 60_000L, bytes = 4_000 * mb), VideoQuality.Standard, 100 * mb))
        // Already 480 or smaller: the floor is 0.3 from the start.
        val small = facts(width = 854, height = 480, durationMs = 25 * 60_000L, bytes = 4_000 * mb)
        assertEquals(480, (VideoPlans.plan(small, VideoQuality.Standard, 100 * mb) as VideoPlan.Compress).target.shortSide)
        // A limit the server doesn't give fits anything.
        assertEquals(VideoTarget(720, 1_500_000, 128_000), (VideoPlans.plan(long, VideoQuality.Standard, null) as VideoPlan.Compress).target)
    }

    @Test fun `a video that came out over the limit is made once more at 85 percent`() {
        assertEquals(VideoTarget(720, 1_700_000, 128_000), VideoPlans.again(VideoTarget(720, 2_000_000, 128_000)))
        val target = VideoTarget(720, 2_000_000, 128_000)
        val limit = 50L * 1024 * 1024
        // Within the limit, or no limit at all: it goes.
        assertEquals(AfterPass.Send, VideoPlans.afterPass(limit, limit, target, firstPass = true))
        assertEquals(AfterPass.Send, VideoPlans.afterPass(limit + 1, null, target, firstPass = true))
        assertEquals(AfterPass.Send, VideoPlans.afterPass(limit + 1, 0, target, firstPass = false))
        // Over it after the first pass: once more at 85 percent; over it after that one: not sent.
        assertEquals(AfterPass.Again(VideoTarget(720, 1_700_000, 128_000)), VideoPlans.afterPass(limit + 1, limit, target, firstPass = true))
        assertEquals(AfterPass.TooBig(limit), VideoPlans.afterPass(limit + 1, limit, VideoTarget(720, 1_700_000, 128_000), firstPass = false))
        val outgoing = code("java/ceo/villa/matty/data/media/OutgoingMedia.kt")
        assertTrue("when (val next = VideoPlans.afterPass(out.length(), limit, target, firstPass = !again)) {" in outgoing)
        assertTrue("is AfterPass.Again -> { out.delete(); again = true; target = next.target; continue }" in outgoing)
        assertTrue("is AfterPass.TooBig -> { out.delete(); return Outcome.TooBig(next.limit) }" in outgoing)
    }

    @Test fun `a failed compression is retried in OpenGL once, for HDR only, then the original goes only as MP4 within the limit`() {
        assertTrue(VideoPlans.retryInOpenGl(facts(hdr = true), attempt = 1))
        assertFalse(VideoPlans.retryInOpenGl(facts(hdr = true), attempt = 2))
        assertFalse(VideoPlans.retryInOpenGl(facts(hdr = false), attempt = 1))
        assertTrue(VideoPlans.originalInstead(facts(bytes = 50 * mb), 100 * mb))
        assertTrue(VideoPlans.originalInstead(facts(bytes = 500 * mb), null))
        assertFalse(VideoPlans.originalInstead(facts(bytes = 150 * mb), 100 * mb))
        assertFalse(VideoPlans.originalInstead(facts(mp4 = false, bytes = 5 * mb), 100 * mb))
    }

    @Test fun `only Photos & videos and shares are made smaller, and Standard is the default`() {
        assertTrue(compressesVideos(PickedFrom.PhotosAndVideos))
        assertTrue(compressesVideos(PickedFrom.Share))
        assertFalse(compressesVideos(PickedFrom.Files))
        assertEquals(VideoQuality.Standard, VideoQuality.saved(null))
        assertEquals(VideoQuality.Standard, VideoQuality.saved("Ultra"))
        assertEquals(VideoQuality.Original, VideoQuality.saved("Original"))
        // Settings says what each choice does, and that Files are never made smaller.
        assertTrue("made smaller" in ceo.villa.matty.ui.settings.videoQualityWords(VideoQuality.Standard))
        assertTrue("Files always keep their size" in ceo.villa.matty.ui.settings.videoQualityWords(VideoQuality.High))
        assertEquals("Videos keep their full quality, as long as the server takes files that large. Hidden details are still removed, and the subtitles of an MP4 or MOV with them", ceo.villa.matty.ui.settings.videoQualityWords(VideoQuality.Original))
    }

    @Test fun `WebM and Matroska are told by their bytes`() {
        assertTrue(isMatroska(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x01)))
        assertFalse(isMatroska("....ftypisom".toByteArray()))
        assertFalse(isMatroska(ByteArray(2)))
    }

    @Test fun `the server's limit is read from its config and said plainly`() {
        assertEquals(104_857_600L, maxFileSizeOf(mapOf("MaxFileSize" to "104857600")))
        assertNull(maxFileSizeOf(emptyMap()))
        assertNull(maxFileSizeOf(mapOf("MaxFileSize" to "0")))
        assertNull(maxFileSizeOf(mapOf("MaxFileSize" to "lots")))
        assertEquals("100 MB", limitWords(100 * mb))
        assertEquals("1.5 GB", limitWords(1536 * mb))
        assertEquals("Holiday.mp4 wasn't sent because it can't be made smaller than this server's limit of 50 MB.", tooBigToSend("Holiday.mp4", 50 * mb))
        assertEquals("Holiday.webm wasn't sent because this phone couldn't make it smaller.", couldNotCompress("Holiday.webm"))
        assertEquals("Compressing… 0%", compressingWords(0f))
        assertEquals("Compressing… 42%", compressingWords(0.425f))
        assertEquals("Compressing… 100%", compressingWords(1.2f))
    }

    @Test fun `the upload chip shows the percent alone, from 0 to 100`() {
        assertEquals("13%", compressingPercent(0.134f))
        assertEquals("0%", compressingPercent(0f))
        assertEquals("0%", compressingPercent(-0.5f))
        assertEquals("100%", compressingPercent(1f))
        assertEquals("100%", compressingPercent(1.7f))
    }

    // ---- what the muxer writes ---------------------------------------------------------------

    private fun gz(name: String) = GZIPInputStream(javaClass.getResourceAsStream("/media/$name")!!).use { it.readBytes() }
    private fun ByteArray.has(text: String) = has(text.toByteArray(Charsets.ISO_8859_1))
    private fun ByteArray.has(needle: ByteArray): Boolean = (0..size - needle.size).any { i -> needle.indices.all { this[i + it] == needle[it] } }

    /** The boxes down the tree, as (path, start, size). */
    private fun boxes(b: ByteArray, start: Int = 0, end: Int = b.size, path: String = ""): List<Triple<String, Int, Int>> {
        val out = ArrayList<Triple<String, Int, Int>>()
        var i = start
        while (i + 8 <= end) {
            val n = ByteBuffer.wrap(b, i, 4).int.let { if (it == 0) end - i else it }
            val t = String(b, i + 4, 4, Charsets.ISO_8859_1)
            out += Triple("$path/$t", i, n)
            if (t in setOf("moov", "trak", "mdia", "udta")) out += boxes(b, i + 8, i + n, "$path/$t")
            if (t == "meta") out += boxes(b, i + 8, i + n, "$path/$t")
            i += n
        }
        return out
    }

    private fun rotationOf(b: ByteArray): List<Int> {
        val tkhd = boxes(b).single { it.first == "/moov/trak/tkhd" }.second
        // Version 0: the matrix starts 48 bytes into the payload.
        val m = ByteBuffer.wrap(b, tkhd + 8 + 40, 36)
        return List(4) { m.int }
    }

    @Test fun `the muxer is left only the video's turn`() {
        val entries = mutableSetOf<Metadata.Entry>(
            Mp4LocationData(48.8577f, 2.2945f),
            MdtaMetadataEntry("com.android.manufacturer", "SecretMaker".toByteArray(), MdtaMetadataEntry.TYPE_INDICATOR_STRING),
            XmpData("<x:xmpmeta>SecretXmp</x:xmpmeta>".toByteArray()),
            Mp4TimestampData(3_900_000_000L, 3_900_000_001L),
            Mp4OrientationData(90),
        )
        OnlyOrientation.updateMetadataEntries(entries)
        assertEquals(setOf<Metadata.Entry>(Mp4OrientationData(90)), entries)
    }

    /**
     * Two files written by media3's own InAppMp4Muxer 1.11.1 (the muxer Transformer uses), on a
     * desktop JVM, for an H.264 track turned 90 degrees whose source carried a position, a maker
     * (an mdta key), XMP and its times, the entries Transformer copies from a phone's recording:
     * muxed-default with the muxer as it comes, muxed-only-orientation with [OnlyOrientation].
     * Gzipped: the muxer leaves 390 KB of room for its index.
     */
    @Test fun `as it comes the muxer writes the source's position, keys, XMP and times, and the cleaner takes them all`() {
        val made = gz("muxed-default.mp4.gz")
        val tree = boxes(made)
        // Where Mp4Muxer puts them: moov/udta/©xyz, moov/meta with keys and ilst, a top-level uuid.
        assertTrue(tree.any { it.first == "/moov/udta/\u00A9xyz" })
        assertTrue(tree.any { it.first == "/moov/meta/keys" } && tree.any { it.first == "/moov/meta/ilst" })
        assertTrue(tree.any { it.first == "/uuid" })
        assertTrue(made.has("+48.8577") && made.has("SecretMaker") && made.has("SecretXmp") && made.has("xmpmeta"))
        val src = ArraySource(made)
        val cleaned = cleanMovie(src)!!.toByteArray(src)
        assertEquals(made.size, cleaned.size)
        listOf("+48.8577", "SecretMaker", "SecretXmp", "xmpmeta", "\u00A9xyz", "keys", "ilst", "mdta").forEach { assertFalse("\"$it\" survived", cleaned.has(it)) }
        val after = boxes(cleaned)
        assertTrue(after.none { it.first.endsWith("/udta") || it.first.endsWith("/meta") || it.first == "/uuid" })
        // Its times are zero, its turn and its picture as they were.
        for (head in after.filter { it.first.endsWith("/mvhd") || it.first.endsWith("/tkhd") || it.first.endsWith("/mdhd") }) {
            assertTrue(cleaned.copyOfRange(head.second + 12, head.second + 20).all { it == 0.toByte() })
        }
        assertEquals(listOf(0, 65536, 0, -65536), rotationOf(cleaned))
        val mdat = tree.single { it.first == "/mdat" }
        assertArrayEquals(made.copyOfRange(mdat.second, mdat.second + mdat.third), cleaned.copyOfRange(mdat.second, mdat.second + mdat.third))
    }

    @Test fun `with only the turn left to it the muxer writes nothing of the source, and the cleaner still runs`() {
        val made = gz("muxed-only-orientation.mp4.gz")
        val tree = boxes(made)
        assertTrue(tree.none { it.first.endsWith("/udta") || it.first.endsWith("/meta") || it.first == "/uuid" })
        listOf("+48.8577", "SecretMaker", "SecretXmp", "xmpmeta", "\u00A9xyz", "mdta").forEach { assertFalse("\"$it\" written", made.has(it)) }
        assertEquals(listOf(0, 65536, 0, -65536), rotationOf(made))
        val src = ArraySource(made)
        val cleaned = cleanMovie(src)!!.toByteArray(src)
        assertEquals(listOf(0, 65536, 0, -65536), rotationOf(cleaned))
        val mvhd = boxes(cleaned).single { it.first == "/moov/mvhd" }.second
        assertTrue(cleaned.copyOfRange(mvhd + 12, mvhd + 20).all { it == 0.toByte() })
    }

    // ---- your own uploads' shapes -----------------------------------------------------------

    private fun stills() = VideoStills({ OkHttpClient() }, MemoryPrefs())

    @Test fun `an EXIF turn of 5 to 8 swaps a picture's sides`() {
        assertEquals(listOf(0, 0, 0, 0, 0, 90, 90, 90, 90, 0), (0..9).map { turnOf(it) })
    }

    @Test fun `a video you just sent is the right shape at once, and stays it`() {
        val shapes = MediaShapes()
        val stills = stills()
        val video = FileInfo(id = "v1", name = "a.mp4", mimeType = "video/mp4")
        learnSentShape(video, 1080 to 1920, shapes, stills)
        assertEquals(1080f / 1920, tileShapeOf(video, shapes, stills::aspect), 0.001f)
        assertNull(shapes.shape("v1"))
        // A still decoded later at another scale doesn't move it.
        assertFalse(stills.learn("v1", 320, 576))
        assertEquals(1080f / 1920, stills.aspect("v1")!!, 0.0001f)
    }

    @Test fun `a picture you just sent is the right shape at once, whatever size the server stored`() {
        val shapes = MediaShapes()
        val stills = stills()
        // A photo turned by its EXIF: the server stored the sensor's 4000 by 3000.
        val photo = FileInfo(id = "p1", name = "a.jpg", mimeType = "image/jpeg", width = 4000, height = 3000)
        learnSentShape(photo, 3000 to 4000, shapes, stills)
        assertEquals(0.75f, tileShapeOf(photo, shapes, stills::aspect), 0.001f)
        assertNull(stills.aspect("p1"))
        // Nothing known, or not a picture or video: nothing learned.
        learnSentShape(FileInfo(id = "d1", mimeType = "application/pdf"), 100 to 50, shapes, stills)
        learnSentShape(FileInfo(id = "p2", mimeType = "image/png"), null, shapes, stills)
        assertNull(shapes.shape("d1"))
        assertNull(shapes.shape("p2"))
    }

    private fun media(name: String) = javaClass.getResourceAsStream("/media/$name")!!.use { it.readBytes() }

    /** [kind]'s sample cleaned, with the Orientation its cleaner wrote ([from]) made 6 (a PNG's checksum put right too). */
    private fun turnedTo6(kind: MediaKind, name: String, from: Int): ByteArray {
        val src = ArraySource(media(name))
        val out = cleanLossless(kind, src)!!.toByteArray(src)
        val old = Orientation.tiff(from)
        val at = (0..out.size - old.size).single { i -> old.indices.all { out[i + it] == old[it] } }
        Orientation.tiff(6).copyInto(out, at)
        if (kind == MediaKind.Png) {
            val crc = CRC32().apply { update(out, at - 4, 4 + old.size) }.value
            ByteBuffer.wrap(out, at + old.size, 4).putInt(crc.toInt())
        }
        return out
    }

    @Test fun `a sent JPEG, PNG or WebP turned by Orientation 6 learns its turned size`() {
        val shapes = MediaShapes()
        val stills = stills()
        val turned = listOf(
            MediaKind.Jpeg to media("photo.jpg"), // the sample is turned by 6
            MediaKind.Png to turnedTo6(MediaKind.Png, "photo.png", 8),
            MediaKind.Webp to turnedTo6(MediaKind.Webp, "photo.webp", 3),
        )
        turned.forEach { (kind, bytes) ->
            val src = ArraySource(bytes)
            val cleaned = cleanLossless(kind, src)!!
            // The cleaner carries the Orientation it read and wrote.
            assertEquals(kind.name, 6, cleaned.orientation)
            val shown = SentShape.picture(cleaned.orientation) { 1600 to 1200 }
            assertEquals(kind.name, 1200 to 1600, shown)
            // The server stored the sensor's 1600 by 1200; the tile is upright, taller than wide.
            val photo = FileInfo(id = "t${kind.name}", name = "a", mimeType = kind.mime!!, width = 1600, height = 1200)
            learnSentShape(photo, shown, shapes, stills)
            assertEquals(kind.name, 0.75f, tileShapeOf(photo, shapes, stills::aspect), 0.001f)
        }
        // A picture drawn again is upright: its bounds as they are.
        assertEquals(1600 to 1200, SentShape.picture(1) { 1600 to 1200 })
    }

    @Test fun `the image loader turns every picture it decodes by its EXIF orientation, a PNG's too`() {
        val png = turnedTo6(MediaKind.Png, "photo.png", 8)
        // Coil's default turns only JPEG, WebP and HEIF; the strategy Matty sets turns a PNG as well.
        assertFalse(coil3.decode.ExifOrientationStrategy.RESPECT_PERFORMANCE.supports("image/png", okio.Buffer().write(png)))
        assertTrue(coil3.decode.ExifOrientationStrategy.RESPECT_ALL.supports("image/png", okio.Buffer().write(png)))
        // The app's one loader (the viewer, the composer's chips and every other picture) is built with it.
        val app = code("java/ceo/villa/matty/MattyApp.kt")
        assertTrue(".bitmapFactoryExifOrientationStrategy(coil3.decode.ExifOrientationStrategy.RESPECT_ALL)" in body(app, "val imageLoader: ImageLoader by lazy {"))
        assertTrue("override fun newImageLoader(context: PlatformContext): ImageLoader = container.imageLoader" in app)
        val builders = main.walkTopDown().filter { it.extension == "kt" }
            .sumOf { f -> Regex("""\bImageLoader\.Builder\(|\bImageLoader\(""").findAll(code(f.relativeTo(main).path)).count() }
        assertEquals("one image loader in the app", 1, builders)
    }

    @Test fun `a picture whose Orientation Matty can't read learns no shape, so the server's size is used`() {
        // A GIF's cleaner reads no Orientation: no guess that it isn't turned.
        val src = ArraySource(media("anim.gif"))
        val gif = cleanLossless(MediaKind.Gif, src)!!
        assertNull(gif.orientation)
        val unread = SentShape.picture(gif.orientation) { 1600 to 1200 }
        assertNull(unread)
        val shapes = MediaShapes()
        val stills = stills()
        val photo = FileInfo(id = "p3", name = "a.gif", mimeType = "image/gif", width = 1200, height = 1600)
        learnSentShape(photo, unread, shapes, stills)
        assertNull(shapes.shape("p3"))
        assertEquals(0.75f, tileShapeOf(photo, shapes, stills::aspect), 0.001f)
        // Bounds that can't be read: nothing either.
        assertNull(SentShape.picture(1) { throw IllegalStateException() })
        assertNull(SentShape.picture(1) { -1 to -1 })
    }

    @Test fun `a Ready learns the turn its cleaner carried, upright when drawn again, and nothing for a GIF`() {
        val dir = Files.createTempDirectory("ready").toFile()
        try {
            // Reads what the Ready sends, which must be [sent], and gives [stored] as its stored size.
            fun reader(sent: ByteArray, stored: Pair<Int, Int>): (() -> java.io.InputStream) -> Pair<Int, Int> = { open ->
                assertArrayEquals(sent, open().use { it.readBytes() })
                stored
            }
            // A camera JPEG turned by Orientation 6, stored 1600 by 1200, cleaned as it is sent.
            val jpegBytes = media("photo.jpg")
            val jpeg = File(dir, "jpeg").apply { writeBytes(jpegBytes) }
            val cleaned = cleanLossless(MediaKind.Jpeg, ArraySource(jpegBytes))!!
            val sentJpeg = cleaned.toByteArray(ArraySource(jpegBytes))
            val ready = OutgoingMedia.Outcome.Ready(jpeg, cleaned, "image/jpeg")
            assertEquals(1200 to 1600, ready.shownSize(reader(sentJpeg, 1600 to 1200)))
            // A picture drawn again is upright: its stored size as it is.
            val drawn = File(dir, "drawn").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val redrawn = OutgoingMedia.redrawn(drawn, "image/webp")
            assertEquals("image/webp", redrawn.mime)
            assertEquals(1600 to 1200, redrawn.shownSize(reader(byteArrayOf(1, 2, 3), 1600 to 1200)))
            // A GIF's cleaner reads no Orientation: nothing, so the server's size is used.
            val gifBytes = media("anim.gif")
            val gif = File(dir, "gif").apply { writeBytes(gifBytes) }
            val gifReady = OutgoingMedia.Outcome.Ready(gif, cleanLossless(MediaKind.Gif, ArraySource(gifBytes))!!, "image/gif")
            assertNull(gifReady.shownSize { 1600 to 1200 })
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- the work around it -----------------------------------------------------------------

    @Test fun `the background work is held while any video needs it, and each hold lets go once`() {
        val count = VideoWorkCount()
        val a = count.take()
        val b = count.take()
        assertEquals(2, count.value.value)
        a.release()
        a.release()
        assertEquals(1, count.value.value)
        b.release()
        assertEquals(0, count.value.value)
    }

    @Test fun `the service stops with its latest start once nothing is held, even a start that came after the count reached zero`() {
        val stops = VideoWorkStops()
        assertNull(stops.started(1, count = 1))
        assertNull(stops.counted(2))
        // The count reaches zero while start 2 is on its way: the stop names start 1, which Android ignores.
        assertEquals(1, stops.counted(0))
        // Start 2 arrives with nothing held: it stops the service itself.
        assertEquals(2, stops.started(2, count = 0))
        assertNull(stops.started(3, count = 1))
        assertEquals(3, stops.counted(0))
        val service = code("java/ceo/villa/matty/service/VideoWorkService.kt")
        assertTrue("stops.started(startId, count.value.value)?.let { stopSelf(it) }" in service)
        assertTrue("count.value.collect { n -> stops.counted(n)?.let { stopSelf(it) } }" in service)
    }

    /** The block of [signature] in [text], braces included. */
    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        val open = text.indexOf('{', start + signature.length - 1)
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) { '{' -> depth++; '}' -> if (--depth == 0) return text.substring(open, i + 1) }
        }
        error("unbalanced $signature")
    }

    @Test fun `the service keeps the phone awake while it is up, and lets go when it ends or times out`() {
        val service = code("java/ceo/villa/matty/service/VideoWorkService.kt")
        val start = body(service, "override fun onStartCommand(")
        // Taken once it is in the foreground: one lock, not counted, for at most Android's 6 hours.
        val take = start.indexOf("newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, \"matty:video\")")
        assertTrue(take > start.indexOf("startForeground("))
        assertTrue("if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(" in start)
        assertTrue("setReferenceCounted(false)" in start)
        assertTrue("acquire(MAX_AWAKE_MS)" in start)
        assertTrue("private const val MAX_AWAKE_MS = 6 * 60 * 60 * 1000L" in service)
        // Let go of in both ends.
        val letGo = body(service, "private fun letGo() {")
        assertTrue("wake?.let { runCatching { if (it.isHeld) it.release() } }" in letGo)
        assertTrue("wake = null" in letGo)
        assertTrue("letGo()" in body(service, "override fun onDestroy() {"))
        assertTrue("letGo()" in body(service, "override fun onTimeout(startId: Int, fgsType: Int) {"))
        assertTrue("android.permission.WAKE_LOCK" in code("AndroidManifest.xml"))
    }

    @Test fun `the upload's chip shows the size of what is sent`() {
        val dir = Files.createTempDirectory("outgoing").toFile()
        try {
            val made = File(dir, "made.mp4").apply { writeBytes(ByteArray(30_000)) }
            val picked = 400L * mb
            // A video made smaller: the made file's size, not the picked one's.
            val compressed = OutgoingMedia.Outcome.Ready(made, ceo.villa.matty.data.media.Cleaned(listOf(ceo.villa.matty.data.media.Piece.Copy(0, 29_000))), "video/mp4", compressed = true)
            assertEquals(29_000L, ceo.villa.matty.ui.chat.uploadSize(picked, compressed))
            // A file cleaned and not made smaller (an original sent instead, an MP4, a HEIC sent as
            // JPEG): the cleaned file's size, not the picked one's.
            val cleaned = OutgoingMedia.Outcome.Ready(made, ceo.villa.matty.data.media.Cleaned(listOf(ceo.villa.matty.data.media.Piece.Copy(0, 27_000))), "video/mp4")
            assertFalse(cleaned.compressed)
            assertEquals(27_000L, ceo.villa.matty.ui.chat.uploadSize(picked, cleaned))
            // Anything else that is not made ready: the picked file's.
            assertEquals(picked, ceo.villa.matty.ui.chat.uploadSize(picked, OutgoingMedia.Outcome.AsIs))
            val composer = code("java/ceo/villa/matty/ui/chat/Composer.kt")
            assertTrue("var size by mutableStateOf(size)" in composer)
            assertTrue("up.size = uploadSize(up.size, out)" in composer)
            assertTrue("Text(humanSize(up.size), color = Color.White" in composer)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `while a video is made smaller its chip shows the compress sign and the percent with no play mark`() {
        val chip = body(code("java/ceo/villa/matty/ui/chat/Composer.kt"), "private fun UploadChip(")
        assertEquals("one play mark in the chip", 1, Regex("""Icons\.Outlined\.PlayArrow""").findAll(chip).count())
        assertTrue(Regex("""if \(compressing == null\) Box\(Modifier\.align\(Alignment\.Center\)\.size\(28\.dp\)[^\n]*\n\s*Icon\(Icons\.Outlined\.PlayArrow""").containsMatchIn(chip))
        assertTrue("if (compressing != null && !up.failed) {" in chip)
    }

    @Test fun `what a stopped run left in the outgoing folder is deleted`() {
        val dir = Files.createTempDirectory("outgoing").toFile()
        val left = listOf(File(dir, "copy"), File(dir, "made.mp4")).onEach { it.writeText("x") }
        OutgoingMedia.sweep(dir)
        assertTrue(left.none { it.exists() })
        dir.delete()
    }

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main") }.first { it.isDirectory }

    private fun code(path: String): String = File(main, path).readLines()
        .filterNot { val t = it.trimStart(); t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("<!--") }
        .joinToString("\n")

    @Test fun `the work runs in a media processing service, Files sends as it is, and leftovers go at start`() {
        val manifest = code("AndroidManifest.xml")
        assertTrue("android.permission.FOREGROUND_SERVICE_MEDIA_PROCESSING" in manifest)
        assertTrue(Regex("""android:name="\.service\.VideoWorkService"[^>]*android:foregroundServiceType="mediaProcessing"""").containsMatchIn(manifest))
        val composer = code("java/ceo/villa/matty/ui/chat/Composer.kt")
        assertTrue("picked(it, ceo.villa.matty.data.media.PickedFrom.Files)" in composer)
        assertTrue("picked(it, ceo.villa.matty.data.media.PickedFrom.PhotosAndVideos)" in composer)
        assertTrue("PickedFrom.Share)" in composer)
        assertTrue("VideoWorkService.hold(appContext)" in composer)
        // Files go as they are, whatever the setting; the server's limit is read from its config.
        assertTrue("val quality = if (ceo.villa.matty.data.media.compressesVideos(from)) container.settings.value.videoQuality else ceo.villa.matty.data.media.VideoQuality.Original" in composer)
        assertTrue("val limit = ceo.villa.matty.data.media.maxFileSizeOf(repo.config.value)" in composer)
        assertTrue("ceo.villa.matty.data.media.OutgoingMedia.VideoWork(quality, limit)" in composer)
        // The made video carries only its turn, a key frame each second, and HDR made ordinary.
        val compressor = code("java/ceo/villa/matty/data/media/VideoCompressor.kt")
        assertTrue(".setMuxerFactory(InAppMp4Muxer.Factory(OnlyOrientation))" in compressor)
        assertTrue(".setiFrameIntervalSeconds(1f)" in compressor)
        assertTrue("Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL else Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC" in compressor)
        assertTrue("OutgoingMedia.sweep(" in code("java/ceo/villa/matty/MattyApp.kt"))
    }
}
