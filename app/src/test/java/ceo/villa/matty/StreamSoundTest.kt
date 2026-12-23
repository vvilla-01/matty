package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.STREAM_SOUND_REFUSED
import ceo.villa.matty.plugins.villanet.StreamSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** When the stream being watched may be heard, and when it stays quiet: see [StreamSound]. */
class StreamSoundTest {
    /** Whether Android gives the sound; it refuses it during a phone call. */
    private var free = true
    private var asked = 0
    private var held = false
    private var told = 0
    private val sound = StreamSound(ask = { asked++; free.also { if (it) held = true } }, letGo = { held = false }, refused = { told++ })

    private fun heard() = !sound.muted.value

    @Test
    fun aStreamHoldsThePhonesSoundWhileItIsHeard() {
        sound.begin()
        assertTrue(heard() && held)
        sound.mute(true)
        assertFalse("a silent picture stops nobody's music", heard() || held)
        sound.mute(false)
        assertTrue(heard() && held)
        sound.end()
        assertFalse(held)
        assertEquals(0, told)
    }

    @Test
    fun oneThatStartsDuringAPhoneCallIsMutedAndSaysSo() {
        free = false
        sound.begin()
        assertFalse(heard())
        assertEquals(1, told)
        // It connects again by itself during the call: still muted, and that isn't said again.
        sound.end()
        sound.begin()
        assertFalse(heard())
        assertEquals(1, told)
        // The call is over, and nothing starts to sound by itself.
        free = true
        assertFalse(heard())
        sound.mute(false)
        assertTrue(heard() && held)
    }

    @Test
    fun unmutingDuringAPhoneCallIsRefusedAndSaid() {
        sound.begin()
        sound.mute(true)
        free = false
        sound.mute(false)
        assertFalse(heard())
        assertEquals(1, told)
        sound.mute(false)
        assertEquals("said for each try: the button did nothing", 2, told)
    }

    @Test
    fun itMakesRoomForAnotherSoundAndComesBack() {
        sound.begin()
        sound.makeRoom()
        assertFalse(heard() || held)
        sound.comeBack()
        assertTrue(heard() && held)
        sound.comeBack()
        assertEquals("only once", 2, asked)
    }

    @Test
    fun oneThatWasMutedAlreadyStaysMuted() {
        sound.begin()
        sound.mute(true)
        sound.makeRoom()
        sound.comeBack()
        assertFalse(heard())
    }

    @Test
    fun headphonesOutDuringAnotherSoundKeepItMuted() {
        sound.begin()
        sound.makeRoom()
        // What the player does when the headphones come out, though it was muted already.
        sound.mute(true)
        sound.comeBack()
        assertFalse("it would start up on the loudspeaker", heard())
    }

    @Test
    fun aSoundThatWasCutOffDoesNotBringItBack() {
        sound.begin()
        sound.makeRoom()
        sound.stayQuiet()
        sound.comeBack()
        assertFalse(heard())
    }

    @Test
    fun itDoesNotComeBackOverAPhoneCall() {
        sound.begin()
        sound.makeRoom()
        free = false
        sound.comeBack()
        assertFalse(heard())
        assertEquals(1, told)
    }

    @Test
    fun whileNothingPlaysTheButtonOnlyChoosesForTheNextOne() {
        sound.mute(true)
        sound.begin()
        assertFalse(heard())
        sound.end()
        val before = asked
        sound.mute(false)
        assertTrue(heard())
        assertFalse("nothing to hear yet", held)
        assertEquals(before, asked)
        sound.begin()
        assertTrue(held)
    }

    @Test
    fun whatIsSaidIsPlain() {
        assertTrue(STREAM_SOUND_REFUSED.endsWith("."))
        assertTrue("phone call" in STREAM_SOUND_REFUSED && "muted" in STREAM_SOUND_REFUSED)
    }

    // ---- wiring ----

    private fun source(name: String): String {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }
        return File(dir, name).readText()
    }

    private fun inOrder(text: String, vararg parts: String) {
        var at = 0
        for (p in parts) at = text.indexOf(p, at).also { assertTrue("$p comes after what stands before it", it >= 0) } + p.length
    }

    @Test
    fun theStreamAsksForTheSoundInOnePlaceOnly() {
        val player = source("WhepPlayer.kt")
        assertEquals(1, player.split("requestAudioFocus(").size - 1)
        assertEquals(1, player.split("abandonAudioFocusRequest(").size - 1)
        assertTrue("(audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)" in player)
        assertEquals("three ways to fail, and stopping it", 4, player.split("sound.end()").size - 1)
        assertTrue("soundRefused = { repo.emitNotice(STREAM_SOUND_REFUSED) }" in source("VillaNetPlugin.kt"))
    }

    /** Stopped while it connects, the connection is closed: its next step must not touch it any more. */
    @Test
    fun aConnectionThatWasClosedIsLeftAlone() {
        val player = source("WhepPlayer.kt")
        val still = "if (gen != generation) return@launch"
        inOrder(player.substringAfter("setup = scope.launch {"),
            still, "peer.awaitOffer(", still, "peer.awaitSetLocal(", still, "api.whep(", still, "peer.awaitSetRemote(")
        inOrder(player.substringAfter("\n    fun stop() {").substringBefore("\n    }"), "generation++", "setup?.cancel()", "closePeer()")
    }

    @Test
    fun headphonesOutSilenceASoundThatIsListenedTo() {
        val player = source("SoundPlayer.kt")
        assertTrue("if (i.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) stop(lost)" in player)
        assertEquals("let go of whichever way it ends", 1, player.substringAfter("private fun stop(").substringBefore("\n    }").split("context.unregisterReceiver(noisy)").size - 1)
    }
}
