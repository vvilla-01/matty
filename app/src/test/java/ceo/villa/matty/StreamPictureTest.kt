package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.PictureWatch
import ceo.villa.matty.plugins.villanet.StreamDecoders
import ceo.villa.matty.plugins.villanet.withAnotherPicture
import ceo.villa.matty.plugins.villanet.withFewAddresses
import ceo.villa.matty.plugins.villanet.withoutPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoDecoder
import org.webrtc.VideoDecoderFactory
import java.io.File

/** A stream that plays on for its sound: its picture is switched off on this side, and on again. */
class StreamPictureTest {
    private val answer = listOf(
        "v=0", "o=- 1 1 IN IP4 0.0.0.0", "s=-", "t=0 0", "a=group:BUNDLE 0 1",
        "m=audio 9 UDP/TLS/RTP/SAVPF 111", "c=IN IP4 0.0.0.0", "a=mid:0", "a=ice-ufrag:abcd", "a=rtpmap:111 opus/48000/2", "a=ssrc:1 cname:x", "a=sendonly",
        "m=video 9 UDP/TLS/RTP/SAVPF 102", "c=IN IP4 0.0.0.0", "a=mid:1", "a=ice-ufrag:abcd", "a=rtpmap:102 H264/90000", "a=sendonly", "a=ssrc:2 cname:x",
    )

    @Test fun `only the picture's section says it is at rest`() {
        for (end in listOf("\r\n", "\n")) {
            val off = withoutPicture(answer.joinToString("") { it + end })
            assertEquals(answer.toMutableList().also { it[it.lastIndexOf("a=sendonly")] = "a=inactive" }.joinToString("") { it + end }, off)
            assertEquals("once is enough", off, withoutPicture(off))
        }
        val both = answer.joinToString("\r\n").replace("a=sendonly", "a=sendrecv")
        assertEquals(1, withoutPicture(both).split("a=sendrecv").size - 1)
        assertEquals("", withoutPicture(""))
    }

    private val player = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet/WhepPlayer.kt") }.first { it.isFile }.readText()

    private fun inOrder(text: String, vararg parts: String) {
        var at = 0
        for (p in parts) at = text.indexOf(p, at).also { assertTrue("$p comes after what stands before it", it >= 0) } + p.length
    }

    /** The server's own answer is kept as it came, or the picture could never be switched on again. */
    @Test fun `it is switched by the offer and the answer, and the server isn't asked`() {
        val switch = player.substringAfter("private suspend fun switchPicture(on: Boolean) {").substringBefore("\n    }")
        inOrder(switch, "setDirection(", "peer.awaitSetLocal(peer.awaitOffer(MediaConstraints()).inStereo())", "peer.awaitSetRemote(")
        assertEquals("only the first offer begins the connection", 1, player.split("\"IceRestart\"").size - 1)
        assertEquals(1, player.split("api.whep(").size - 1)
    }

    /** Two at once on one connection would mix up their offers and answers. */
    @Test fun `one switch at a time, and none on a connection that is gone`() {
        inOrder(player.substringAfter("private fun receivePicture(on: Boolean) {").substringBefore("\n    }"),
            "if (switching?.isActive == true) return", "while (gen == generation && received != receiving)", "switchPicture(to)", "received = to")
        inOrder(player.substringAfter("private fun closePeer() {").substringBefore("\n    }"), "switching?.cancel()", "received = true", "it.close(); it.dispose()")
    }

    /** Or a stream minimised for its sound would be connected anew every few seconds. */
    @Test fun `a stream that couldn't be switched is connected anew once, and keeps its picture`() {
        inOrder(player.substringAfter("private fun receivePicture(on: Boolean) {"), "(!on && unswitchable == playing)) return", "catch (e: Exception)", "unswitchable = playing", "play(it)")
    }

    /** WebRTC tells of the picture again each time it is received again: shown on the same view twice, every frame was drawn twice. */
    @Test fun `a picture that is received again is the one there was`() {
        assertTrue("is VideoTrack -> if (videoTrack == null) {" in player)
        assertTrue("is AudioTrack -> if (audioTrack == null) {" in player)
    }

    /** The connection lets go of what it handed out by itself when it is closed, and must find it there. */
    @Test fun `what the connection hands out is its own`() {
        assertFalse(".dispose()" in player.substringAfter("private fun observer("))
    }

    /**
     * WebRTC knows a picture's packets by numbers that begin again after 65,536, and keeps the last one it had. So
     * that it doesn't take those after a longer absence for old ones, it is told of another picture before this one rests.
     */
    @Test fun `switched off, WebRTC keeps nothing of it`() {
        val switch = player.substringAfter("private suspend fun switchPicture(on: Boolean) {").substringBefore("\n    }")
        inOrder(switch, "if (on) {", "RECV_ONLY", "agree(answer)", "} else {", "withAnotherPicture(answer)", "agree(another)", "INACTIVE", "agree(withoutPicture(another))")
    }

    @Test fun `another picture has a number of its own`() {
        val named = answer.dropLast(1) + listOf("a=ssrc-group:FID 7 8", "a=ssrc:7 cname:x", "a=ssrc:7 msid:x video", "a=ssrc:8 cname:x")
        for (end in listOf("\r\n", "\n")) {
            val sound = named.take(12)
            val another = withAnotherPicture(named.joinToString("") { it + end }).split(end)
            assertEquals("the sound is the same one", sound, another.take(12))
            assertEquals(named.drop(12).dropLast(4) + listOf("a=ssrc:2 cname:x", "a=ssrc:2 msid:x video", "a=ssrc:2 cname:x", ""), another.drop(12))
        }
        assertTrue("one that nothing else has", "a=ssrc:3 cname:x" in withAnotherPicture(named.joinToString("\r\n").replace("a=ssrc:1 ", "a=ssrc:2 ")))
        val unnamed = named.filterNot { it.startsWith("a=ssrc") }.joinToString("\r\n")
        assertEquals(unnamed, withAnotherPicture(unnamed))
    }

    @Test fun `an answer names as many addresses as a server has, and no more`() {
        fun with(n: Int) = (answer + List(n) { "a=candidate:$it 1 udp 1 10.0.0.1 $it typ host" } + "a=end-of-candidates").joinToString("") { "$it\r\n" }
        assertEquals(with(200), withFewAddresses(with(200)))
        assertEquals(with(200), withFewAddresses(with(5_000)))
        assertEquals(with(0), withFewAddresses(with(3), most = 0))
        assertTrue("withFewAddresses(api.whep(handle, munged.description))" in player)
    }

    /** A stream in H.265 arrives, and nothing can be seen of it: that is said, and its sound plays. */
    @Test fun `a picture that arrives and can't be shown is told from one that is late`() {
        val watch = PictureWatch(4)
        assertFalse("nothing has arrived", (1..10).any { watch.cantBeShown(0, 0) })
        assertEquals(listOf(false, false, false, true, true), (1..5).map { watch.cantBeShown(it * 1_000L, 0) })
        assertFalse("its key frame came after all", watch.cantBeShown(6_000, 1))
        assertFalse("switched off and on again, it is counted anew", (1..3).any { watch.cantBeShown(it * 500L, 0) })
        assertFalse("a paused stream sends none", (1..10).any { watch.cantBeShown(1_500, 0) })
    }

    /** What the phone could decode is offered, but for H.265, which this WebRTC can't take apart. */
    @Test fun `H265 isn't asked for`() {
        var asked = 0
        val made = mutableListOf<String>()
        val decoders = StreamDecoders(object : VideoDecoderFactory {
            override fun getSupportedCodecs() = listOf("VP8", "H264", "H265", "AV1").map { VideoCodecInfo(it, emptyMap()) }.toTypedArray().also { asked++ }
            override fun createDecoder(info: VideoCodecInfo): VideoDecoder? { made += info.name; return null }
        })
        repeat(3) { assertEquals(listOf("VP8", "H264", "AV1"), decoders.supportedCodecs.map { it.name }) }
        assertEquals("the phone is asked once", 1, asked)
        decoders.createDecoder(VideoCodecInfo("H264", emptyMap()))
        assertEquals(listOf("H264"), made)
        assertTrue(".setVideoDecoderFactory(StreamDecoders(DefaultVideoDecoderFactory(" in player)
    }
}
