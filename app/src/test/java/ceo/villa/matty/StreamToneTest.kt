package ceo.villa.matty

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import ceo.villa.matty.plugins.villanet.StreamTone
import ceo.villa.matty.ui.components.EvenVolumeProcessor
import ceo.villa.matty.ui.components.PlaybackGain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** A live stream's sound on its way to the speaker: "Even out volume", and what the phone's other sounds leave it. */
class StreamToneTest {
    /** 10 ms of a tone whose level (root mean square) is [rms], as WebRTC hands it over. */
    private fun ten(rms: Double, rate: Int = 48_000, channels: Int = 2, side: Int? = null, at: Int = 0): ByteBuffer {
        val n = rate / 100
        val b = ByteBuffer.allocateDirect(n * channels * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until n) repeat(channels) { c ->
            val v = if (side == null || side == c) rms * sqrt(2.0) * sin(2 * PI * 500 * (at * n + i) / rate) else 0.0
            b.putShort((v * 32767).toInt().toShort())
        }
        b.flip()
        return b
    }

    /** A stream being heard: [level] is how loud its last 10 ms came out, [volume] that against how loud they went in. */
    private class Heard(var even: Boolean = true) { val tone = StreamTone { even }; var level = 0.0; var volume = 1.0; var last = ShortArray(0) }

    private fun Heard.hear(rms: Double, seconds: Double, rate: Int = 48_000, channels: Int = 2, side: Int? = null) = apply {
        repeat((seconds * 100).toInt()) {
            val sound = ten(rms, rate, channels, side, it)
            val bytes = sound.remaining()
            val out = tone.through(sound, rate, channels)
            assertEquals("as much comes out as went in", bytes, out.remaining())
            last = ShortArray(bytes / 2) { i -> out.getShort(out.position() + 2 * i) }
            level = sqrt((0 until channels).maxOf { c -> (c until last.size step channels).sumOf { i -> (last[i] / 32768.0).let { v -> v * v } } } / (rate / 100))
            if (rms > 0) volume = level / rms
        }
    }

    @Test fun `a loud stream comes down to how loud talk is, and quiet comes back slowly`() {
        val t = Heard().hear(0.5, 0.4)
        assertEquals("a quarter as loud", 0.25, t.volume, 0.01)
        t.hear(0.05, 0.5)
        assertTrue("half a second later still well down: ${t.volume}", t.volume < 0.5)
        t.hear(0.05, 15.0)
        assertTrue(t.volume > 0.99)
    }

    @Test fun `a quiet stream is left alone, silence holds the volume, and nothing is ever made louder`() {
        val t = Heard().hear(0.1, 5.0)
        assertEquals(1.0, t.volume, 0.002)
        t.hear(0.5, 1.0)
        // The end of the loud passage is still in the last 80 ms.
        t.hear(0.0, 0.1)
        t.hear(0.0, 10.0)
        t.hear(0.01, 0.02)
        assertTrue("still down after the silence: ${t.volume}", t.volume < 0.3)
        t.hear(0.01, 60.0)
        assertTrue(t.volume <= 1.001)
    }

    @Test fun `it goes by the louder side, in mono and at other rates too`() {
        val both = Heard().hear(0.5, 1.0).volume
        assertEquals(both, Heard().hear(0.5, 1.0, side = 1).volume, 0.001)
        assertEquals(both, Heard().hear(0.5, 1.0, channels = 1).volume, 0.001)
        for (rate in listOf(8_000, 16_000, 24_000, 44_100)) assertEquals("$rate", both, Heard().hear(0.5, 1.0, rate).volume, 0.005)
    }

    @Test fun `a stream and a clip of the same sound play equally loud`() {
        for (rms in listOf(0.06, 0.2, 0.6)) {
            val clip = EvenVolumeProcessor { true }.apply { configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)); flush() }
            var last = 0.0
            repeat(100) {
                clip.queueInput(ten(rms, at = it))
                val out = clip.output
                last = sqrt((0 until 960).sumOf { i -> (out.getShort(2 * i) / 32768.0).let { v -> v * v } } / 960)
            }
            assertEquals(minOf(rms, PlaybackGain.TARGET), last, 0.005)
            assertEquals(last, Heard().hear(rms, 1.0).level, 0.005)
        }
    }

    @Test fun `without evening out it plays as it was made, to the last bit`() {
        val sound = ten(0.5)
        val made = ShortArray(960) { sound.getShort(2 * it) }
        val t = Heard(even = false).hear(0.5, 0.01)
        assertTrue(made.contentEquals(t.last))
        t.even = true
        t.hear(0.5, 1.0)
        assertEquals(0.25, t.volume, 0.01)
        t.even = false
        assertEquals("switched off, that is heard at once", 1.0, t.hear(0.5, 0.02).volume, 0.005)
    }

    /** Another app's voice turns a stream down, and the evening out must not take that for a quiet stream and turn it up again. */
    @Test fun `what another sound leaves it comes on top`() {
        for (even in listOf(true, false)) {
            val t = Heard(even).hear(0.5, 1.0)
            val before = t.volume
            t.tone.volume = 0.2
            t.hear(0.5, 10.0)
            assertEquals("a fifth of before, and it stays that", before * 0.2, t.volume, 0.002)
            t.tone.volume = 0.0
            t.hear(0.5, 0.01)
            t.hear(0.5, 5.0)
            assertTrue("silent during a call", t.last.all { it == 0.toShort() })
            t.tone.volume = 1.0
            t.hear(0.5, 0.02)
            assertEquals("and as it was after it", before, t.volume, 0.005)
        }
    }

    @Test fun `no step in the volume is a click`() {
        // One level throughout, not a wave: whatever moves is the volume.
        fun StreamTone.play(): List<Int> {
            val sound = ByteBuffer.allocateDirect(1920).order(ByteOrder.nativeOrder())
            repeat(960) { sound.putShort(10_000) }
            sound.flip()
            val out = through(sound, 48_000, 2)
            return List(480) { out.getShort(out.position() + 4 * it).toInt() }
        }
        val tone = StreamTone { false }
        val before = tone.play()
        tone.volume = 0.2
        val path = before + tone.play()
        assertTrue("it gets there", abs(path.last() - 2_000) < 20)
        assertTrue("in small steps", path.zipWithNext().all { (a, b) -> abs(b - a) < 20 })
    }

    @Test fun `a change of format is measured afresh`() {
        assertEquals("one side, then two", 0.25, Heard().hear(0.5, 0.4, channels = 1).hear(0.5, 0.4).volume, 0.01)
        assertTrue("the old rate's loud sound isn't counted any more", Heard().hear(0.5, 0.4).hear(0.05, 0.2, rate = 8_000).volume > 0.3)
    }

    // ---- wiring ----

    private val villanet = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }
    private val player = File(villanet, "WhepPlayer.kt").readText()

    private fun inOrder(text: String, vararg parts: String) {
        var at = 0
        for (p in parts) at = text.indexOf(p, at).also { assertTrue("$p comes after what stands before it", it >= 0) } + p.length
    }

    /** The volume is set in one place, so that evening out never undoes a phone call's silence, nor the other way round. */
    @Test fun `the stream's volume is set in one place`() {
        assertEquals("not WebRTC's own", 0, player.split(".setVolume(").size - 1)
        assertTrue("private fun setGain(g: Double) { gain = g; setVolume() }" in player)
        assertTrue("private fun setVolume() { tone.volume = if (muted) 0.0 else gain }" in player)
        assertEquals(1, player.split("tone.volume =").size - 1)
        assertTrue("(audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED).also { if (it) setGain(1.0) }" in player)
    }

    /** Each session begins at the volume it was made, or muted; WebRTC plays on until its connection is closed, and no louder than before. */
    @Test fun `each session has its own`() {
        inOrder(player.substringAfter("fun play(handle: String) {").substringBefore("setup = scope.launch"),
            "stop()", "tone = StreamTone { evenOut }", "gain = 1.0", "sound.begin()", "setVolume()", "StreamSpeaker.play(tone)")
        inOrder(player.substringAfter("private fun closePeer() {").substringBefore("\n    }"), "it.close(); it.dispose()", "StreamSpeaker.stop(tone)")
    }

    @Test fun `a muted stream is silent, whatever of it is played`() {
        inOrder(player.substringAfter("private fun heard(change: () -> Unit) {").substringBefore("\n    }"), "change()", "audioTrack?.setEnabled(!muted)", "setVolume()")
    }

    /** Voice channels go out through the same WebRTC code, and are a call: they are left alone. */
    @Test fun `only streams are evened out`() {
        val out = File(villanet, "StreamSpeaker.kt").readText()
        assertTrue("val tone = tone ?: return track.write(sound, bytes, mode)" in out)
        assertTrue("if (track.audioAttributes.usage != AudioAttributes.USAGE_MEDIA) sound\n" in out)
        assertTrue(".setAudioAttributes(MEDIA_AUDIO)" in player)
        assertTrue(".setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)" in File(villanet, "VoiceRtc.kt").readText())
    }

    /** "Connected", said just before the connection was lost for good and handled after, left a black picture and no sound. */
    @Test fun `what a closed connection still had to say is not listened to`() {
        assertEquals(2, player.substringAfter("private fun observer(").split("if (gen != generation || closed) return@launch").size - 1)
        assertTrue("closed get() = pc == null" in player)
    }
}
