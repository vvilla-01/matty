package ceo.villa.matty

import android.media.AudioManager
import ceo.villa.matty.plugins.villanet.VoiceHold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A phone call holds voice, whatever else plays beside it: see [VoiceHold]. */
class VoiceHoldTest {
    private var held = false
    private val hold = VoiceHold { held = it }

    @Test
    fun aPhoneCallHoldsVoiceUntilItIsOver() {
        hold.focusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertTrue(held)
        hold.focusChanged(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(false, held)
    }

    @Test
    fun aStreamOrMusicBesideItDoesNot() {
        hold.focusChanged(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(false, held)
        hold.focusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(false, held)
        hold.modeChanged(AudioManager.MODE_IN_COMMUNICATION)
        assertEquals(false, held)
    }

    /** The stream took the focus for good, so Android has none to take for the phone call, nor to give back. */
    @Test
    fun aPhoneCallHoldsItBesideAStreamToo() {
        hold.focusChanged(AudioManager.AUDIOFOCUS_LOSS)
        hold.modeChanged(AudioManager.MODE_RINGTONE)
        assertTrue("it rings", held)
        hold.modeChanged(AudioManager.MODE_IN_CALL)
        assertTrue("answered", held)
        hold.modeChanged(AudioManager.MODE_IN_COMMUNICATION)
        assertEquals("over", false, held)
    }

    @Test
    fun whicheverSaysItLastEndsIt() {
        hold.focusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        hold.modeChanged(AudioManager.MODE_IN_CALL)
        hold.focusChanged(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue("the phone still says there is a call", held)
        hold.modeChanged(AudioManager.MODE_NORMAL)
        assertEquals(false, held)
    }

    @Test
    fun theNextCallStartsAfresh() {
        hold.modeChanged(AudioManager.MODE_IN_CALL)
        hold.focusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        hold.reset()
        hold.modeChanged(AudioManager.MODE_IN_COMMUNICATION)
        assertEquals(false, held)
    }

    @Test
    fun bothAreListenedToWhileInVoiceOnly() {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }
        val audio = File(dir, "VoiceAudio.kt").readText()
        assertTrue(".setOnAudioFocusChangeListener(hold::focusChanged, main)" in audio)
        val start = audio.substringAfter("fun start() {").substringBefore("\n    }")
        assertTrue(start.indexOf("addOnModeChangedListener(") in 0 until start.indexOf("hold.modeChanged(am.mode)"))
        val stop = audio.substringAfter("fun stop() {").substringBefore("\n    }")
        assertTrue("before the mode is put back", stop.indexOf("removeOnModeChangedListener(modes)") in 0 until stop.indexOf("am.mode = "))
        assertTrue("hold.reset()" in stop)
    }
}
