package ceo.villa.matty

import ceo.villa.matty.data.session.Settings
import ceo.villa.matty.plugins.villanet.VnVoice
import ceo.villa.matty.plugins.villanet.VnVoiceChannel
import ceo.villa.matty.plugins.villanet.VnVoicePerson
import ceo.villa.matty.plugins.villanet.VoiceOthers
import ceo.villa.matty.plugins.villanet.VoiceSeat
import ceo.villa.matty.plugins.villanet.VoiceSound
import ceo.villa.matty.plugins.villanet.VoiceSoundGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10

/**
 * Voice's four sounds: the files themselves (made by tools/sounds/make-voice-sounds.py), when
 * others coming and going sound, how often anything sounds, the switch, and where they play.
 */
class VoiceSoundsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "app/src/main").isDirectory }
    private val main = File(root, "app/src/main/java/ceo/villa/matty")
    private val raw = File(root, "app/src/main/res/raw")

    // ---- the files ------------------------------------------------------------------------------

    private class Wav(val rate: Int, val channels: Int, val bits: Int, val format: Int, val samples: ShortArray)

    private fun wav(f: File): Wav {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(): String = String(ByteArray(4).also { b.get(it) }, Charsets.US_ASCII)
        assertEquals("RIFF", tag()); b.int; assertEquals("WAVE", tag())
        var rate = 0; var channels = 0; var bits = 0; var format = 0
        while (b.remaining() >= 8) {
            val id = tag(); val size = b.int
            when (id) {
                "fmt " -> {
                    val at = b.position()
                    format = b.short.toInt(); channels = b.short.toInt(); rate = b.int; b.int; b.short; bits = b.short.toInt()
                    b.position(at + size)
                }
                "data" -> {
                    val s = ShortArray(size / 2) { b.short }
                    return Wav(rate, channels, bits, format, s)
                }
                else -> b.position(b.position() + size + (size and 1))
            }
        }
        error("no data in ${f.name}")
    }

    @Test
    fun theFourSoundsAreShortSoftMonoAndStartAndEndInSilence() {
        for (name in listOf("voice_join", "voice_leave", "voice_other_join", "voice_other_leave")) {
            val f = File(raw, "$name.wav")
            assertTrue("$name.wav is there", f.isFile)
            val w = wav(f)
            assertEquals(name, 1, w.format)
            assertEquals(name, 1, w.channels)
            assertEquals(name, 48_000, w.rate)
            assertEquals(name, 16, w.bits)
            val ms = w.samples.size * 1000.0 / w.rate
            assertTrue("$name lasts ${ms}ms", ms in 100.0..399.0)
            val peak = w.samples.maxOf { abs(it.toInt()) }
            val dbfs = 20 * log10(peak / 32768.0)
            assertTrue("$name peaks at $dbfs dBFS", dbfs in -12.1..-11.9)
            // No click: the first and last millisecond are near silence, and the very ends are silent.
            assertTrue("$name starts in silence", abs(w.samples.first().toInt()) <= 1)
            assertTrue("$name ends in silence", abs(w.samples.last().toInt()) <= 1)
            val ms1 = w.rate / 1000
            assertTrue("$name fades in", w.samples.take(ms1).maxOf { abs(it.toInt()) } < peak / 10)
            assertTrue("$name fades out", w.samples.takeLast(ms1).maxOf { abs(it.toInt()) } < peak / 10)
        }
    }

    @Test
    fun theScriptThatMakesThemIsInTheTreeAndAsksForNothingOutside() {
        val script = File(root, "tools/sounds/make-voice-sounds.py")
        assertTrue(script.isFile)
        val text = script.readText()
        for (banned in listOf("import requests", "urllib", "http", "numpy", "subprocess")) assertTrue("no $banned", banned !in text)
        assertTrue("import wave" in text)
    }

    // ---- others coming and going ------------------------------------------------------------------

    private val seat = VoiceSeat(session = 12, name = "dave (Matty)", channel = 1, userId = "u-dave")
    private val channels = listOf(VnVoiceChannel(0, "Root"), VnVoiceChannel(1, "Lounge", parent = 0, depth = 1), VnVoiceChannel(2, "Games", parent = 0, depth = 1))
    private fun p(session: Long, channel: Int, userId: String = "", name: String = "") = VnVoicePerson(name = name, userId = userId, session = session, channel = channel)
    private fun roster(vararg people: VnVoicePerson, connected: Boolean = true) = VnVoice(connected, channels, people.toList())

    @Test
    fun nobodyAlreadyThereSoundsAndThenArrivalsAndDeparturesInYourChannelDo() {
        val o = VoiceOthers()
        // The first roster once you are in is the baseline: Alice and Bob were there already.
        assertNull(o.next(roster(p(20, 1, "u-alice"), p(21, 1, "u-bob")), seat, inCall = true))
        assertEquals(VoiceSound.OtherJoined, o.next(roster(p(20, 1, "u-alice"), p(21, 1, "u-bob"), p(22, 1, "u-carol")), seat, true))
        assertEquals(VoiceSound.OtherLeft, o.next(roster(p(20, 1, "u-alice"), p(22, 1, "u-carol")), seat, true))
        // Somebody in another channel: nothing.
        assertNull(o.next(roster(p(20, 1, "u-alice"), p(22, 1, "u-carol"), p(30, 2, "u-erin")), seat, true))
        // Somebody without an account, by name.
        assertEquals(VoiceSound.OtherJoined, o.next(roster(p(20, 1, "u-alice"), p(22, 1, "u-carol"), p(31, 1, name = "guest")), seat, true))
        assertNull(o.next(roster(p(20, 1, "u-alice"), p(22, 1, "u-carol"), p(31, 1, name = "guest")), seat, true))
    }

    @Test
    fun yourOwnSessionsAndAnotherPhoneOfYourAccountNeverSound() {
        val o = VoiceOthers()
        assertNull(o.next(roster(p(20, 1, "u-alice")), seat, true))
        // This phone's own session arriving late in the roster, and another session of the same account.
        assertNull(o.next(roster(p(20, 1, "u-alice"), p(12, 1, "u-dave")), seat, true))
        assertNull(o.next(roster(p(20, 1, "u-alice"), p(12, 1, "u-dave"), p(13, 1, "u-dave")), seat, true))
        assertNull(o.next(roster(p(20, 1, "u-alice")), seat, true))
    }

    @Test
    fun peopleAreKeyedByPersonSoANewSessionOfSomebodyAlreadyThereIsSilent() {
        val o = VoiceOthers()
        assertNull(o.next(roster(p(20, 1, "u-alice")), seat, true))
        // Alice's connection dropped and came back with a new session number in one push.
        assertNull(o.next(roster(p(40, 1, "u-alice")), seat, true))
        // A second session of Bob's: one person.
        assertEquals(VoiceSound.OtherJoined, o.next(roster(p(40, 1, "u-alice"), p(41, 1, "u-bob")), seat, true))
        assertNull(o.next(roster(p(40, 1, "u-alice"), p(41, 1, "u-bob"), p(42, 1, "u-bob")), seat, true))
    }

    @Test
    fun theBaselineIsTakenAgainSilentlyWhenYourChannelTheServersLinkOrTheCallChanges() {
        val o = VoiceOthers()
        assertNull(o.next(roster(p(20, 1, "u-alice"), p(30, 2, "u-erin"), p(31, 2, "u-bob")), seat, true))
        // You moved to Games: Erin and Bob were there, nobody "joined", and Alice did not "leave".
        val moved = seat.copy(channel = 2)
        assertNull(o.next(roster(p(20, 1, "u-alice"), p(30, 2, "u-erin"), p(31, 2, "u-bob")), moved, true))
        assertEquals(VoiceSound.OtherLeft, o.next(roster(p(20, 1, "u-alice"), p(30, 2, "u-erin")), moved, true))

        // The plugin lost its voice server, then had it again: no crowd leaving and coming back.
        assertNull(o.next(roster(connected = false), moved, true))
        assertNull(o.next(roster(p(20, 1, "u-alice"), p(30, 2, "u-erin"), p(32, 2, "u-carol")), moved, true))
        assertNull(o.next(roster(p(20, 1, "u-alice"), p(30, 2, "u-erin"), p(32, 2, "u-carol")), moved, true))

        // Reconnecting, then in again (a rejoin): the first roster after it is a new baseline.
        assertNull(o.next(roster(p(30, 2, "u-erin")), moved, inCall = false))
        assertNull(o.next(roster(p(30, 2, "u-erin"), p(33, 2, "u-alice")), moved.copy(session = 50), true))
        assertEquals(VoiceSound.OtherJoined, o.next(roster(p(30, 2, "u-erin"), p(33, 2, "u-alice"), p(34, 2, "u-bob")), moved.copy(session = 50), true))

        // No snapshot (a server switch, a sign-out): forgotten.
        assertNull(o.next(null, moved, true))
        assertNull(o.next(roster(p(30, 2, "u-erin")), moved, true))
    }

    @Test
    fun atMostOneSoundEvery300Ms() {
        val g = VoiceSoundGate()
        assertTrue(g.allows(1_000))
        assertTrue(!g.allows(1_299))
        assertTrue(g.allows(1_300))
        assertTrue(!g.allows(1_400))
        assertTrue(g.allows(1_650))
    }

    // ---- the switch and the wiring --------------------------------------------------------------

    @Test
    fun theSwitchIsOnByDefaultInItsOwnVoiceSection() {
        assertTrue(Settings().voiceSounds)
        val settings = File(main, "data/session/AppSettings.kt").readText()
        assertTrue("voiceSounds = p.getBoolean(\"voice_sounds\", true)" in settings)
        assertTrue(".putBoolean(\"voice_sounds\", s.voiceSounds)" in settings)
        val screen = File(main, "ui/settings/SettingsScreen.kt").readText()
        val voice = screen.indexOf("SectionLabel(\"Voice\")")
        assertTrue(voice > 0)
        assertTrue(screen.indexOf("SwitchRow(\"Voice sounds\"", voice) > voice)
    }

    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        val open = text.indexOf('{', start)
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) { '{' -> depth++; '}' -> if (--depth == 0) return text.substring(open, i + 1) }
        }
        error("unbalanced $signature")
    }

    private fun inOrder(text: String, vararg parts: String) {
        var at = 0
        for (part in parts) {
            val i = text.indexOf(part, at)
            assertTrue("'$part' in order", i >= 0)
            at = i + part.length
        }
    }

    @Test
    fun theSoundsPlayOnTheCallsPathAndTheLeavingSoundBeforeItsAudioIsReleased() {
        val sounds = File(main, "plugins/villanet/VoiceSounds.kt").readText()
        inOrder(sounds, ".setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)", ".setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)")
        val session = File(main, "plugins/villanet/VoiceSession.kt").readText()
        // The server is told at once; the call's audio is released after the sound, unless a join comes first.
        inOrder(body(session, "override fun end(tell: Boolean, wasUp: Boolean)"),
            "voiceLeaveTries(post = { leaveOnce(a) }", "wasUp && play(VoiceSound.Left)", "release = later(LEAVE_SOUND_MS)", "else releaseAudio()")
        inOrder(body(session, "override fun begin()"), "release?.invoke()", "release = null", "audio.start()")
        // Never while deafened, only with the switch on, and at most one every 300 ms.
        inOrder(body(session, "private fun play(kind: VoiceSound): Boolean"),
            "c.settings.value.voiceSounds", "core.deafened.value", "gate.allows(", "sounds.play(kind)")
        assertTrue("others.next(" in session)
    }
}
