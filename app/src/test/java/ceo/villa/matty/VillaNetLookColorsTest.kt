package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import ceo.villa.matty.plugins.villanet.LOOK_DARK_BELOW
import ceo.villa.matty.plugins.villanet.LOOK_SWATCHES
import ceo.villa.matty.plugins.villanet.LookColors
import ceo.villa.matty.plugins.villanet.LookDraft
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnLook
import ceo.villa.matty.plugins.villanet.deriveLookColors
import ceo.villa.matty.plugins.villanet.draftOf
import ceo.villa.matty.plugins.villanet.drawnBackground
import ceo.villa.matty.plugins.villanet.lookBackgroundBody
import ceo.villa.matty.plugins.villanet.lookHex
import ceo.villa.matty.plugins.villanet.lookLuminance
import ceo.villa.matty.plugins.villanet.previewLook
import ceo.villa.matty.plugins.villanet.savedReadably
import ceo.villa.matty.plugins.villanet.sentOverReadable
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The look editor shows a choice as the server will save it: the colours of Matty Plugin's
 * deriveLook, worked out in the app ([deriveLookColors]).
 */
class VillaNetLookColorsTest {
    private class Row(val name: String?, val background: String?, val accent: String?, val picture: Boolean, val colors: LookColors)

    /**
     * Each row's answer is what deriveLook in Matty Plugin's server/looks_color.go gives for it,
     * not worked out by hand. Every colour must be the same hex. The last field, where there is
     * one, is the background as chosen, moved to the one drawn because no text reads on it.
     */
    private val table = listOf(
        Row(null, "#7a7a7a", null, false, LookColors(null, null, null, "#7d7d7d", null, null, null, "#111114", "#7a7a7a")),
        Row(null, "#1d2b4f", null, true, LookColors(null, null, null, "#1d2b4f", null, null, null, "#ffffff")),
        Row(null, "#01566c", null, true, LookColors(null, null, null, "#014657", null, null, null, "#ffffff", "#01566c")),
        Row("#4e90ff", "#d7bd44", null, false, LookColors("#4e90ff", "#4e90ff", "#0046ae", "#d7bd44", null, null, null, "#111114")),
        Row("#4e90ff", "#f2d640", null, false, LookColors("#4e90ff", "#4e90ff", "#1758c2", "#f2d640", null, null, null, "#111114")),
        Row("#4e90ff", "#d7bd44", null, true, LookColors("#4e90ff", "#4e90ff", "#001a4c", "#d7bd44", null, null, null, "#111114")),
        Row("#e05050", null, null, false, LookColors("#e05050", "#f36260", "#c33439", null, null, null, null, null)),
        Row("#4e90ff", null, null, false, LookColors("#4e90ff", "#4e90ff", "#2565d1", null, null, null, null, null)),
        Row("#000000", null, null, false, LookColors("#000000", "#929292", "#000000", null, null, null, null, null)),
        Row("#ffffff", null, null, false, LookColors("#ffffff", "#ffffff", "#6a6a6a", null, null, null, null, null)),
        Row("#808080", null, null, false, LookColors("#808080", "#929291", "#6a6a6a", null, null, null, null, null)),
        Row("#ffff00", null, null, false, LookColors("#ffff00", "#ffff00", "#6d6d00", null, null, null, null, null)),
        Row("#0000ff", null, null, false, LookColors("#0000ff", "#5b8eff", "#0000ff", null, null, null, null, null)),
        Row("#4e90ff", null, null, true, LookColors("#4e90ff", "#96beff", "#2565d1", null, null, null, null, "#ffffff")),
        Row(null, "#000000", null, false, LookColors(null, null, null, "#000000", null, null, null, "#ffffff")),
        Row(null, "#ffffff", null, false, LookColors(null, null, null, "#ffffff", null, null, null, "#111114")),
        Row(null, "#767676", null, false, LookColors(null, null, null, "#767676", null, null, null, "#ffffff")),
        Row(null, "#777777", null, false, LookColors(null, null, null, "#757575", null, null, null, "#ffffff", "#777777")),
        Row(null, "#f2d640", null, false, LookColors(null, null, null, "#f2d640", null, null, null, "#111114")),
        Row(null, "#3b3b3b", null, true, LookColors(null, null, null, "#3b3b3b", null, null, null, "#ffffff")),
        Row(null, "#ffffff", null, true, LookColors(null, null, null, "#ffffff", null, null, null, "#111114")),
        Row(null, "#000000", null, true, LookColors(null, null, null, "#000000", null, null, null, "#ffffff")),
        Row(null, "#808080", null, true, LookColors(null, null, null, "#b2b2b2", null, null, null, "#111114", "#808080")),
        Row(null, "#025d2b", null, true, LookColors(null, null, null, "#024b23", null, null, null, "#ffffff", "#025d2b")),
        Row(null, "#1b4a92", null, true, LookColors(null, null, null, "#163d79", null, null, null, "#ffffff", "#1b4a92")),
        Row(null, "#ffa098", null, true, LookColors(null, null, null, "#ffa098", null, null, null, "#111114")),
        Row(null, "#d7bd44", null, true, LookColors(null, null, null, "#d7bd44", null, null, null, "#111114")),
        Row("#e05050", "#f2d640", null, false, LookColors("#e05050", "#f36260", "#b4222c", "#f2d640", null, null, null, "#111114")),
        Row("#e05050", "#202040", null, false, LookColors("#e05050", "#f36260", "#c33439", "#202040", null, null, null, "#ffffff")),
        Row("#4e90ff", "#1d2b4f", null, true, LookColors("#4e90ff", "#e1edff", "#2565d1", "#1d2b4f", null, null, null, "#ffffff")),
        Row("#ff0000", "#00ff00", null, false, LookColors("#ff0000", "#ff5746", "#c50000", "#00ff00", null, null, null, "#111114")),
        Row("#ffff00", "#ffffff", null, false, LookColors("#ffff00", "#ffff00", "#6d6d00", "#ffffff", null, null, null, "#111114")),
        Row("#0000ff", "#000000", null, false, LookColors("#0000ff", "#5b8eff", "#0000ff", "#000000", null, null, null, "#ffffff")),
        Row("#7a7a7a", "#767676", null, false, LookColors("#7a7a7a", "#929291", "#040404", "#767676", null, null, null, "#ffffff")),
        Row("#ffa098", "#01566c", null, false, LookColors("#ffa098", "#ffaaa2", "#a6504b", "#01566c", null, null, null, "#ffffff")),
        Row("#46daae", "#2a2a2a", null, true, LookColors("#46daae", "#8effd8", "#00785c", "#2a2a2a", null, null, null, "#ffffff")),
        Row("#800080", "#e0e0e0", null, true, LookColors("#800080", "#d666d4", "#630063", "#e0e0e0", null, null, null, "#111114")),
        Row(null, null, "#3366ff", false, LookColors(null, null, null, null, "#3366ff", "#5e8dff", "#2a5af3", null)),
        Row(null, null, "#ffff00", false, LookColors(null, null, null, null, "#ffff00", "#ffff00", "#6d6d00", null)),
        Row(null, null, "#101010", true, LookColors(null, null, null, null, "#101010", "#929292", "#101010", "#ffffff")),
        Row("#e05050", "#f2d640", "#3366ff", false, LookColors("#e05050", "#f36260", "#b4222c", "#f2d640", "#3366ff", "#5e8dff", "#2a5af3", "#111114")),
        Row(null, "#6a6a6a", null, true, LookColors(null, null, null, "#3c3c3c", null, null, null, "#ffffff", "#6a6a6a")),
        Row(null, "#7a7a7a", null, true, LookColors(null, null, null, "#b1b1b1", null, null, null, "#111114", "#7a7a7a")),
        Row(null, "#e0802f", null, true, LookColors(null, null, null, "#e8a267", null, null, null, "#111114", "#e0802f")),
        Row(null, "#c62828", null, true, LookColors(null, null, null, "#8b1c1c", null, null, null, "#ffffff", "#c62828")),
        Row("#4e90ff", "#808080", null, true, LookColors("#4e90ff", "#4e90ff", "#001036", "#b2b2b2", null, null, null, "#111114", "#808080")),
        Row("#4e90ff", "#01566c", null, true, LookColors("#4e90ff", "#feffff", "#2565d1", "#014657", null, null, null, "#ffffff", "#01566c")),
        Row("#4e90ff", "#7a7a7a", null, false, LookColors("#4e90ff", "#4e90ff", "#001136", "#7d7d7d", null, null, null, "#111114", "#7a7a7a")),
        Row(null, "#ff0000", null, true, LookColors(null, null, null, "#b30000", null, null, null, "#ffffff", "#ff0000")),
        Row(null, "#ff0000", null, false, LookColors(null, null, null, "#ff0000", null, null, null, "#111114")),
        Row(null, "#f00000", null, false, LookColors(null, null, null, "#eb0000", null, null, null, "#ffffff", "#f00000")),
        Row(null, "#e91e63", null, true, LookColors(null, null, null, "#93133e", null, null, null, "#ffffff", "#e91e63")),
        Row(null, "#757575", null, true, LookColors(null, null, null, "#b2b2b2", null, null, null, "#111114", "#757575")),
        Row("#a181ef", "#1d2b4f", "#c68c01", true, LookColors("#a181ef", "#ede9ff", "#7856bf", "#1d2b4f", "#c68c01", "#c68c01", "#8d6200", "#ffffff")),
    )

    @Test
    fun theAppWorksOutEveryColourAsTheServersDeriveLookDoes() {
        assertTrue(table.size >= 30)
        for (r in table) {
            val what = "${r.name} ${r.background} ${r.accent} picture=${r.picture}"
            assertEquals(what, r.colors, deriveLookColors(LookDraft(r.name, r.background, r.accent), r.picture))
        }
    }

    @Test
    fun aChoiceNotYetSavedIsPreviewedInTheColoursTheServerWillSave() {
        val saved = VnLook(name = "#e05050", nameOnDark = "#f36260", nameOnLight = "#c33439")
        // Light blue on yellow: on light, the darker blue the server saves, never the blue as chosen.
        val shown = previewLook(LookDraft(name = "#4e90ff", background = "#d7bd44"), saved, picture = false)!!
        assertEquals(Color(0xFF4E90FF), shown.nameOnDark)
        assertEquals(Color(0xFF0046AE), shown.nameOnLight)
        assertEquals(Color(0xFF111114), shown.text)
        // The accent too.
        val accent = previewLook(LookDraft(accent = "#3366ff"), saved, picture = false)!!
        assertEquals(Color(0xFF5E8DFF), accent.accentOnDark)
        assertEquals(Color(0xFF2A5AF3), accent.accentOnLight)
        // A background no text reads on shows in the shade the server will draw, over a picture too.
        assertEquals(Color(0xFF7D7D7D), previewLook(LookDraft(background = "#7a7a7a"), saved, picture = false)!!.background)
        val teal = previewLook(LookDraft(background = "#01566c"), saved, picture = true)!!
        assertEquals(Color(0xFF014657), teal.background)
        assertEquals(Color.White, teal.text)
    }

    @Test
    fun theEditorOpensOnABackgroundAsChosenThoughAnotherShadeIsDrawn() {
        val saved = VnLook(background = "#014657", text = "#ffffff", chosenBackground = "#01566c")
        assertEquals(LookDraft(background = "#01566c"), draftOf(saved))
        assertEquals("the row is drawn in the shade", Color(0xFF014657), previewLook(draftOf(saved), saved, picture = true)!!.background)
        assertEquals(LookDraft(background = "#f2d640"), draftOf(VnLook(background = "#f2d640")))
    }

    @Test
    fun theEditorRefusesNothingAndTintsThePictureAsTheRowWillBe() {
        val ui = source("plugins/villanet/VillaNetLooksUi.kt")
        val backdrop = body(ui, "internal fun VillaNetNameBackdrop(")
        assertTrue(backdrop.contains("modifier: Modifier, scrim: Color? = null)"))
        assertTrue(backdrop.contains(".background((scrim ?: lookColor(look.background) ?: Color.Black).copy(alpha = NAME_SCRIM_OPACITY))"))
        val sheet = source("plugins/villanet/VillaNetLookEditorUi.kt")
        assertTrue(body(sheet, "private fun LookPreview(").contains("OwnRow(plugin, look) { m -> VillaNetNameBackdrop(plugin, myId, m, look?.background ?: Color.Black) }"))
        val editor = body(sheet, "private fun LookColors(")
        assertTrue("nothing said against a colour", !sheet.contains("refusal"))
        assertTrue(editor.contains("val shown = remember(draft, saved, picture) { previewLook(draft, saved, picture) }"))
        assertTrue(editor.contains("ColorChoice(part, draft.get(part), custom.getValue(part), scroll, onPick = { hex -> plugin.lookEditing.value = draft.with(part, hex) })"))
        assertTrue("one Save for the three, once something is chosen", editor.contains("PillButton(\"Save\", primary = true, enabled = draft != draftOf(saved), loading = busy,"))
        assertTrue(editor.trimEnd().endsWith("{ plugin.saveLook(draft) }\n    }"))
    }

    @Test
    fun everySwatchCarriesTextOverAPicture() {
        assertEquals(40, LOOK_SWATCHES.size)
        LOOK_SWATCHES.forEachIndexed { i, swatch ->
            val was = lookHex(swatch)
            val drawn = drawnBackground(was, picture = true)
            assertEquals("${i + 1} $was: a drawn shade is drawn as it is", drawn, drawnBackground(drawn, picture = true))
            assertNull("and by a plugin before 4.11.1 too, with or without the picture", deriveLookColors(LookDraft(background = drawn), picture = false).chosenBackground)
            // The dark half stays dark, the light half light.
            if (i >= 20) assertTrue("${i + 1} $drawn", lookLuminance(drawn)!! < LOOK_DARK_BELOW) else assertTrue("${i + 1} $drawn", lookLuminance(drawn)!! >= LOOK_DARK_BELOW)
        }
        // Dark teal is drawn a little darker.
        assertEquals("#014657", drawnBackground("#01566c", picture = true))
        assertEquals("#01566c", drawnBackground("#01566c", picture = false))
    }

    private val refused = VillaNetException("bad_look", "No text can be read on that background over a picture. Choose a darker or a lighter background.", 400)

    @Test
    fun anOlderPluginsRefusalOfABackgroundIsAnsweredWithTheShadeDrawn() = runBlocking {
        val sent = mutableListOf<String?>()
        // The rule of a plugin before 4.11.1: only a background that is drawn as it is.
        suspend fun save(hex: String?): String {
            sent += hex
            if (hex != null && drawnBackground(hex, picture = true) != hex) throw refused
            return "saved"
        }
        assertEquals("saved", savedReadably("#01566c", picture = true, ::save))
        assertEquals(listOf<String?>("#01566c", "#014657"), sent)
        sent.clear()
        assertEquals("saved", savedReadably("#1d2b4f", picture = true, ::save))
        assertEquals("saved", savedReadably(null, picture = true, ::save))
        assertEquals("asked once", listOf<String?>("#1d2b4f", null), sent)
        // A picture the app doesn't know of, or not yet: the plugin's refusal says there is one.
        sent.clear()
        assertEquals("saved", savedReadably("#01566c", picture = false, ::save))
        assertEquals(listOf<String?>("#01566c", "#014657"), sent)
        sent.clear()
        assertEquals("saved", savedReadably("#7a7a7a", picture = false, ::save))
        assertEquals(listOf<String?>("#7a7a7a", "#7d7d7d", "#b1b1b1"), sent)
        // A refusal that is not about the background, or that another shade can't help, is passed on.
        for ((hex, e) in listOf("#01566c" to VillaNetException("rate_limited", "Too many", 429), "#1d2b4f" to refused, null to refused)) {
            var asked = 0
            assertEquals(e, assertThrows(VillaNetException::class.java) { runBlocking { savedReadably<Unit>(hex, picture = true) { asked++; throw e } } })
            assertEquals(1, asked)
        }
    }

    @Test
    fun aPictureAnOlderPluginRefusesOverTheSavedBackgroundGoesAgainOverTheShade() = runBlocking {
        var background: String? = "#808080"
        val done = mutableListOf<String>()
        suspend fun send() {
            background?.let { if (drawnBackground(it, picture = true) != it) { done += "refused"; throw refused } }
            done += "sent"
        }
        sentOverReadable({ background }, { done += "saved $it"; background = it }) { send() }
        assertEquals(listOf("refused", "saved #b2b2b2", "sent"), done)
        done.clear()
        sentOverReadable({ throw AssertionError("not read again") }, { throw AssertionError("nor saved") }) { send() }
        assertEquals(listOf("sent"), done)
        // Taken over the shade and then refused for itself: the background is again as it was.
        done.clear()
        background = "#808080"
        val large = VillaNetException("bad_image", "A GIF of at most 640 by 640 pixels", 400)
        assertEquals(large, assertThrows(VillaNetException::class.java) {
            runBlocking { sentOverReadable({ background }, { done += "saved $it"; background = it }) { send(); throw large } }
        })
        assertEquals(listOf("refused", "saved #b2b2b2", "sent", "saved #808080"), done)
        // Nothing to move, or another trouble: the server's own answer stands.
        for ((saved, e) in listOf<Pair<String?, VillaNetException>>(null to refused, "#1d2b4f" to refused, "#808080" to VillaNetException("too_large", "Too big", 413))) {
            assertEquals(e, assertThrows(VillaNetException::class.java) { runBlocking { sentOverReadable({ saved }, { throw AssertionError("saved") }) { throw e } } })
        }
        assertEquals("""{"background":"#b2b2b2"}""", lookBackgroundBody("#b2b2b2"))
        val plugin = source("plugins/villanet/VillaNetPlugin.kt")
        assertEquals("every picture goes through it", 1, Regex("""a\.setLookPicture\(""").findAll(plugin).count())
        assertEquals(4, Regex("""sendLookPicture\(""").findAll(plugin).count())
    }

    @Test
    fun thePictureRowSaysWhenAGifMovesInAWholeSentence() {
        val look = body(source("plugins/villanet/VillaNetLookEditorUi.kt"), "internal fun VillaNetYourLook(")
        assertTrue(look.contains("RowsSheet(\"Picture behind your name\", \"In the member list. A GIF moves while your name is on screen.\","))
    }

    private fun source(path: String): String = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/$path") }.first { it.isFile }.readText()

    /** The text of [code] from [start] to the first line that closes it at the top level. */
    private fun body(code: String, start: String): String {
        val i = code.indexOf(start)
        assertTrue(start, i >= 0)
        return code.substring(i, code.indexOf("\n}\n", i))
    }
}
