package ceo.villa.matty

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import ceo.villa.matty.plugins.villanet.StreamEvenness
import ceo.villa.matty.ui.components.EvenVolumeProcessor
import ceo.villa.matty.ui.components.PlaybackGain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/** "Even out volume" for a live stream: what WebRTC decoded is measured, and the stream's volume follows. */
class StreamEvennessTest {
    /** 10 ms of a tone whose level (root mean square) is [rms], as WebRTC hands it over: its own memory, which Java takes for big-endian. */
    private fun ten(rms: Double, rate: Int = 48_000, channels: Int = 2, side: Int? = null, at: Int = 0): ByteBuffer {
        val n = rate / 100
        val b = ByteBuffer.allocateDirect(n * channels * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until n) repeat(channels) { c ->
            val v = if (side == null || side == c) rms * sqrt(2.0) * sin(2 * PI * 500 * (at * n + i) / rate) else 0.0
            b.putShort((v * 32767).toInt().toShort())
        }
        b.flip()
        return b.order(ByteOrder.BIG_ENDIAN)
    }

    private class Turned { var times = 0; lateinit var of: StreamEvenness; var volume = 1.0; var takes = true }

    private fun listening(takes: Boolean = true) = Turned().apply { this.takes = takes; of = StreamEvenness { times++; if (this.takes) volume = of.take() } }

    private fun Turned.hear(rms: Double, seconds: Double, rate: Int = 48_000, channels: Int = 2, side: Int? = null) = apply {
        repeat((seconds * 100).toInt()) { of.onData(ten(rms, rate, channels, side, it), 16, rate, channels, rate / 100, 0L) }
    }

    @Test fun `a loud stream comes down to how loud talk is, and quiet comes back slowly`() {
        val t = listening().hear(0.5, 0.4)
        assertEquals("a quarter as loud", 0.25, t.volume, 0.01)
        t.hear(0.05, 0.5)
        assertTrue("half a second later still well down: ${t.volume}", t.volume < 0.5)
        t.hear(0.05, 15.0)
        assertTrue(t.volume > 0.99)
    }

    @Test fun `a quiet stream is left alone, silence holds the volume, and nothing is ever made louder`() {
        val t = listening().hear(0.1, 5.0)
        assertEquals("never touched", 0, t.times)
        t.hear(0.5, 1.0)
        // The end of the loud passage is still in the last 80 ms.
        t.hear(0.0, 0.1)
        val low = t.volume
        t.hear(0.0, 10.0)
        assertEquals(low, t.volume, 0.0)
        t.hear(0.01, 60.0)
        assertTrue(t.volume <= 1.0)
    }

    @Test fun `it goes by the louder side, in mono and at other rates too`() {
        val both = listening().hear(0.5, 1.0).volume
        assertEquals(both, listening().hear(0.5, 1.0, side = 1).volume, 0.001)
        assertEquals(both, listening().hear(0.5, 1.0, channels = 1).volume, 0.001)
        for (rate in listOf(8_000, 16_000, 24_000, 44_100)) assertEquals("$rate", both, listening().hear(0.5, 1.0, rate).volume, 0.005)
    }

    @Test fun `a stream and a clip of the same sound play equally loud`() {
        for (rms in listOf(0.06, 0.2, 0.6)) {
            val stream = listening().hear(rms, 1.0).volume
            val clip = EvenVolumeProcessor { true }.apply { configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)); flush() }
            var last = 0.0
            repeat(100) {
                clip.queueInput(ten(rms, at = it).order(ByteOrder.nativeOrder()))
                val out = clip.output
                last = sqrt((0 until 960).sumOf { i -> (out.getShort(2 * i) / 32768.0).let { v -> v * v } } / 960)
            }
            assertEquals(minOf(rms, PlaybackGain.TARGET), last, 0.005)
            assertEquals(last, rms * stream, 0.005)
        }
    }

    @Test fun `it is left in peace over changes nobody hears`() {
        val t = listening().hear(0.5, 0.4)
        t.times = 0
        t.hear(0.05, 60.0)
        assertTrue("a minute of coming back in ${t.times} steps", t.times in 100..500)
        assertTrue(t.volume > 0.994)
    }

    @Test fun `it is told once until the volume was taken, and then takes the newest`() {
        val t = listening(takes = false).hear(0.5, 1.0)
        assertEquals("a busy moment leaves no queue", 1, t.times)
        assertEquals(0.25, t.of.take(), 0.01)
        t.hear(0.9, 0.1)
        assertEquals(2, t.times)
    }

    @Test fun `what it can't read is passed over, and a change of format is measured afresh`() {
        val t = listening()
        repeat(10) {
            t.of.onData(ten(0.5), 8, 48_000, 2, 480, 0L)
            t.of.onData(ten(0.5), 16, -1, 2, 480, 0L)
            t.of.onData(ten(0.5), 16, 48_000, -1, 480, 0L)
            t.of.onData(ten(0.5), 16, 48_000, 2, 4800, 0L)
        }
        assertEquals(0, t.times)
        assertEquals("one side, then two", 0.25, listening().hear(0.5, 0.4, channels = 1).hear(0.5, 0.4).volume, 0.01)
        assertTrue("the old rate's loud sound isn't counted any more", listening().hear(0.5, 0.4).hear(0.05, 0.2, rate = 8_000).volume > 0.3)
    }

    // ---- wiring ----

    private val player = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet/WhepPlayer.kt") }.first { it.isFile }.readText()

    private fun inOrder(text: String, vararg parts: String) {
        var at = 0
        for (p in parts) at = text.indexOf(p, at).also { assertTrue("$p comes after what stands before it", it >= 0) } + p.length
    }

    /** The volume is worked out in one place, so that evening out never undoes a phone call's silence, nor the other way round. */
    @Test fun `the stream's volume is set in one place`() {
        assertEquals(1, player.split(".setVolume(").size - 1)
        assertTrue("audioTrack?.setVolume(focusGain * (evenness?.take() ?: 1.0))" in player)
        // Not worked out while nobody hears it, so whatever brings the sound back has to: it all goes through the audio focus.
        assertTrue("fun followEvenness() = synchronized(volumeLock) { if (!muted && focusGain > 0) setVolume() }" in player)
        assertTrue("(audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED).also { if (it) setGain(1.0) }" in player)
        assertEquals("setVolume()", player.substringAfter("private fun setGain(g: Double) = synchronized(volumeLock) {").substringBefore("}").trim().lines().last().trim())
    }

    /** Unmuting sets the volume first and ends the muting after it: a change of volume in between was passed over, and none came after it. */
    @Test fun `unmuting is one step for the evening out`() {
        inOrder(player.substringAfter("private fun heard(change: () -> Unit) {").substringBefore("\n    }"), "synchronized(volumeLock) { change() }", "setEnabled(!muted)")
        for (way in listOf("sound.mute(value)", "sound.makeRoom()", "sound.comeBack()")) assertTrue(way, "heard { $way }" in player)
    }

    /** It waits for WebRTC, up to fifty times a second: on the main thread that held up everything Matty draws. */
    @Test fun `following the sound is not the main thread's work`() {
        assertTrue("StreamEvenness { scope.launch(volumeWork) { followEvenness() } }" in player)
        assertTrue("volumeWork = Dispatchers.IO.limitedParallelism(1)" in player)
        assertTrue("fun setVolume() = synchronized(volumeLock) {" in player)
        inOrder(player.substringAfter("private fun closePeer() {").substringBefore("\n    }"), "synchronized(volumeLock) {", "audioTrack = null", "}", "it.close(); it.dispose()")
    }

    /** "Connected", said just before the connection was lost for good and handled after, left a black picture and no sound. */
    @Test fun `what a closed connection still had to say is not listened to`() {
        assertEquals(2, player.substringAfter("private fun observer(").split("if (gen != generation || closed) return@launch").size - 1)
        assertTrue("closed get() = pc == null" in player)
    }

    /** WebRTC calls it from its own thread: it has to be off the track before the track goes. */
    @Test fun `nobody listens to a connection that is being closed`() {
        inOrder(player.substringAfter("private fun closePeer() {").substringBefore("\n    }"), "letGoOfEvenness()", "audioTrack = null", "it.close(); it.dispose()")
    }
}
