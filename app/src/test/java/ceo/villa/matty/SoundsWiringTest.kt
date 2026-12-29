package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Where the soundboard is joined to the app, held by the source itself. */
class SoundsWiringTest {
    private val dir = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }

    private fun lines(file: String) = File(dir, file).readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("//") && !it.startsWith("*") && !it.startsWith("/*") }

    @Test
    fun theSheetsOpenOverTheVoiceOnesAndGoWithTheOthers() {
        val plugin = lines("VillaNetPlugin.kt")
        val voice = plugin.indexOf("if (theirs == null) VillaNetColors { VoiceSheetHost(this, host) }")
        val sounds = plugin.indexOf("if (theirs == null) VillaNetColors { SoundsOverlay(this, host) }")
        assertTrue("$voice $sounds", voice in 0 until sounds)
        assertTrue(plugin.contains("sounds.closeOverlays()"))
    }

    @Test
    fun theBoardIsOfferedWhereVoiceIs() {
        assertTrue(lines("VoiceUi.kt").any { it.startsWith("VoiceHeader(") && it.endsWith("{ SoundboardIcon(plugin) }") })
        assertTrue(lines("VillaNetLiveUi.kt").any { it.startsWith("if (soundboard) item(") && "SoundboardButton(plugin)" in it })
    }

    @Test
    fun nothingIsSentBeforeThePhoneHasHeldItToTheServersRules() {
        val codec = File(dir, "SoundCodec.kt").readText()
        val made = codec.substringAfter("internal suspend fun soundPackets(").substringBefore("private fun encodeOpus(")
        assertTrue("its count, its sizes, its shape and how loud it comes out", "packetTrouble(packets, maxMs) ?: ceilingTrouble(floatsOf(decodeOpus(packets, active))) ?: return packets" in made)
        assertTrue("the smaller ones too, and only where they sound as good", "made(encoder, rate)?.takeIf { soundsAsGood(it, plain) } } ?: plain" in made)
        val making = File(dir, "SoundMaking.kt").readText()
        val add = making.substringAfter("fun add() {").substringBefore("private fun send(")
        assertTrue(add.indexOf("bench.section(") in 0 until add.indexOf("send(source, name, d.emoji, section)"))
        assertEquals("and only from there", 1, Regex("bench\\.add\\(").findAll(making).count())
    }

    /** A recording never touches the phone's storage, and what was decoded goes with the screen. */
    @Test
    fun whatIsHeardStaysInMatty() {
        val player = File(dir, "SoundPlayer.kt").readText()
        assertFalse("File" in player.substringAfter("internal suspend fun recordSound("))
        val codec = File(dir, "SoundCodec.kt").readText()
        assertTrue("if (!kept) file.delete()" in codec)
        assertTrue("signing out empties it too", "soundDir(app.cacheDir).deleteRecursively()" in File(dir, "../../MattyApp.kt").readText().substringAfter("private fun wipeDiskCaches()").substringBefore("\n    }\n"))
        assertFalse(listOf("SoundCodec.kt", "SoundPlayer.kt", "SoundsFeature.kt", "SoundMaking.kt").any { "Log." in File(dir, it).readText() })
    }

    /** A call or another app that cuts a sound off isn't talked over by the stream that went quiet for it. */
    @Test
    fun theStreamStaysQuietWhenASoundIsCutOff() {
        val player = File(dir, "SoundPlayer.kt").readText()
        assertTrue("setOnAudioFocusChangeListener({ if (it < 0) stop(lost) }" in player)
        val refused = player.substringAfter("AUDIOFOCUS_REQUEST_GRANTED) {").substringBefore("}")
        assertTrue("lost()" in refused && "back()" !in refused)
        assertTrue("over by itself, or stopped by the reader", "fun stop() { stop(back) }" in player)
        assertTrue("lost = { plugin.clipMaking.staySilent() }" in File(dir, "SoundsFeature.kt").readText())
    }

    /** What a person reads has no long dashes and no exclamation marks. */
    @Test
    fun theWordsArePlain() {
        for (f in dir.listFiles().orEmpty().filter { it.name.startsWith("Sound") || it.name == "AdminSoundsUi.kt" }) {
            for (words in Regex("\"([^\"\\n]*)\"").findAll(lines(f.name).joinToString("\n")).map { it.groupValues[1] }) {
                assertFalse("${f.name}: $words", '\u2014' in words || Regex("[a-z]!").containsMatchIn(words))
            }
        }
    }
}
