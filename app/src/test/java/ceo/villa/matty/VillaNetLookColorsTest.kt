package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import ceo.villa.matty.plugins.villanet.DerivedLook
import ceo.villa.matty.plugins.villanet.LOOK_BACKGROUND_PICTURE_TEXT
import ceo.villa.matty.plugins.villanet.LOOK_BACKGROUND_TEXT
import ceo.villa.matty.plugins.villanet.LOOK_DARK_BELOW
import ceo.villa.matty.plugins.villanet.LOOK_SWATCHES
import ceo.villa.matty.plugins.villanet.LOOK_SWATCHES_OVER_PICTURE
import ceo.villa.matty.plugins.villanet.LookColors
import ceo.villa.matty.plugins.villanet.LookDraft
import ceo.villa.matty.plugins.villanet.LookPart
import ceo.villa.matty.plugins.villanet.VnLook
import ceo.villa.matty.plugins.villanet.acceptedOverPicture
import ceo.villa.matty.plugins.villanet.deriveLookColors
import ceo.villa.matty.plugins.villanet.lookHex
import ceo.villa.matty.plugins.villanet.lookLuminance
import ceo.villa.matty.plugins.villanet.lookSwatches
import ceo.villa.matty.plugins.villanet.nameScrimColor
import ceo.villa.matty.plugins.villanet.previewLook
import ceo.villa.matty.plugins.villanet.previewRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The look editor shows a choice as the server will save it: the colours of Matty Plugin's
 * deriveLook, worked out in the app ([deriveLookColors]), and its refusals in its own words.
 */
class VillaNetLookColorsTest {
    private class Row(val name: String?, val background: String?, val accent: String?, val picture: Boolean, val colors: LookColors? = null, val refusal: String? = null)

    /**
     * Each row's answer is what deriveLook in Matty Plugin's server/looks_color.go gives for it,
     * not worked out by hand. Every colour must be the same hex, and every refusal the same
     * sentence.
     */
    private val table = listOf(
        Row(null, "#7a7a7a", null, false, refusal = LOOK_BACKGROUND_TEXT),
        Row(null, "#1d2b4f", null, true, LookColors(null, null, null, "#1d2b4f", null, null, null, "#ffffff")),
        Row(null, "#01566c", null, true, refusal = LOOK_BACKGROUND_PICTURE_TEXT),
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
        Row(null, "#777777", null, false, refusal = LOOK_BACKGROUND_TEXT),
        Row(null, "#f2d640", null, false, LookColors(null, null, null, "#f2d640", null, null, null, "#111114")),
        Row(null, "#3b3b3b", null, true, LookColors(null, null, null, "#3b3b3b", null, null, null, "#ffffff")),
        Row(null, "#ffffff", null, true, LookColors(null, null, null, "#ffffff", null, null, null, "#111114")),
        Row(null, "#000000", null, true, LookColors(null, null, null, "#000000", null, null, null, "#ffffff")),
        Row(null, "#808080", null, true, refusal = LOOK_BACKGROUND_PICTURE_TEXT),
        Row(null, "#025d2b", null, true, refusal = LOOK_BACKGROUND_PICTURE_TEXT),
        Row(null, "#1b4a92", null, true, refusal = LOOK_BACKGROUND_PICTURE_TEXT),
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
        Row("#a181ef", "#1d2b4f", "#c68c01", true, LookColors("#a181ef", "#ede9ff", "#7856bf", "#1d2b4f", "#c68c01", "#c68c01", "#8d6200", "#ffffff")),
    )

    @Test
    fun theAppWorksOutEveryColourAsTheServersDeriveLookDoes() {
        assertTrue(table.size >= 30)
        for (r in table) {
            val what = "${r.name} ${r.background} ${r.accent} picture=${r.picture}"
            assertEquals(what, DerivedLook(r.colors, r.refusal), deriveLookColors(LookDraft(r.name, r.background, r.accent), r.picture))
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
        assertNull(previewRefusal(LookDraft(name = "#4e90ff", background = "#d7bd44"), saved, picture = false))
        // The accent too.
        val accent = previewLook(LookDraft(accent = "#3366ff"), saved, picture = false)!!
        assertEquals(Color(0xFF5E8DFF), accent.accentOnDark)
        assertEquals(Color(0xFF2A5AF3), accent.accentOnLight)
        // A refusal is said in the server's words, and the preview keeps the colours as chosen.
        assertEquals(LOOK_BACKGROUND_TEXT, previewRefusal(LookDraft(background = "#7a7a7a"), saved, picture = false))
        assertEquals(LOOK_BACKGROUND_PICTURE_TEXT, previewRefusal(LookDraft(background = "#01566c"), saved, picture = true))
        assertEquals(Color(0xFF7A7A7A), previewLook(LookDraft(background = "#7a7a7a"), saved, picture = false)!!.background)
        // What was saved is the server's own, and is never refused again here.
        assertNull(previewRefusal(LookDraft("#e05050", null, null), saved, picture = false))
    }

    @Test
    fun theServersSentencesAreItsOwnWords() {
        val looks = File(System.getenv("VILLANET_REPO") ?: return, "server/looks.go").takeIf { it.isFile }?.readText() ?: return
        assertTrue(looks.contains("lookBackgroundText    = \"$LOOK_BACKGROUND_TEXT\""))
        assertTrue(looks.contains("lookBackgroundPicText = \"$LOOK_BACKGROUND_PICTURE_TEXT\""))
        assertTrue(looks.contains("lookNameText          = \"${ceo.villa.matty.plugins.villanet.LOOK_NAME_TEXT}\""))
    }

    @Test
    fun theEditorSaysARefusalUnderThePreviewAndTintsThePictureWithTheDraft() {
        // The scrim is the background being chosen, black for none; outside the editor, the saved one.
        val saved = VnLook(background = "#f2d640")
        assertEquals(Color(0xFF01566C), nameScrimColor(saved, LookDraft(background = "#01566c")))
        assertEquals(Color.Black, nameScrimColor(saved, LookDraft(name = "#e05050")))
        assertEquals(Color(0xFFF2D640), nameScrimColor(saved, null))
        val ui = source("plugins/villanet/VillaNetLooksUi.kt")
        val backdrop = body(ui, "internal fun VillaNetNameBackdrop(")
        assertTrue(backdrop.contains("modifier: Modifier, draft: LookDraft? = null)"))
        assertTrue(backdrop.contains(".background(nameScrimColor(look, draft).copy(alpha = NAME_SCRIM_OPACITY))"))
        val editor = body(ui, "internal fun LookEditor(")
        assertTrue(editor.contains("LookPreviews(plugin, shown) { m -> VillaNetNameBackdrop(plugin, repo.myId, m, draft) }"))
        val previews = editor.indexOf("LookPreviews(plugin, shown)")
        val said = editor.indexOf("refusal?.let { Text(it, color = c.destructive")
        assertTrue("under the preview", said > previews && said < editor.indexOf("FlowRow(Modifier.selectableGroup()"))
        assertTrue(editor.contains("val refusal = remember(draft, saved, picture != null) { previewRefusal(draft, saved, picture != null) }"))
        assertTrue("Save stays", editor.contains("TextButton(enabled = !busy, onClick = { plugin.saveLook(draft) }) { Text(\"Save\") }"))
    }

    @Test
    fun overAPictureEveryBackgroundSwatchIsOneTheServerKeeps() {
        assertEquals(40, LOOK_SWATCHES_OVER_PICTURE.size)
        LOOK_SWATCHES_OVER_PICTURE.forEachIndexed { i, swatch ->
            val hex = lookHex(swatch)
            assertTrue("${i + 1} $hex", acceptedOverPicture(hex))
            val was = lookHex(LOOK_SWATCHES[i])
            // One the server already keeps is offered as it is.
            if (acceptedOverPicture(was)) assertEquals(was, hex)
            // The dark half stays dark, the light half light.
            if (i >= 20) assertTrue("${i + 1} $hex", lookLuminance(hex)!! < LOOK_DARK_BELOW) else assertTrue("${i + 1} $hex", lookLuminance(hex)!! >= LOOK_DARK_BELOW)
        }
        // Dark teal is refused as it is, and offered as a darker teal.
        assertTrue(!acceptedOverPicture("#01566c"))
        assertEquals("#004557", lookHex(LOOK_SWATCHES_OVER_PICTURE[37]))
        // Only the background, and only with a picture, is offered the shades.
        assertEquals(LOOK_SWATCHES_OVER_PICTURE, lookSwatches(LookPart.Background, picture = true))
        assertEquals(LOOK_SWATCHES, lookSwatches(LookPart.Background, picture = false))
        assertEquals(LOOK_SWATCHES, lookSwatches(LookPart.Name, picture = true))
        assertEquals(LOOK_SWATCHES, lookSwatches(LookPart.Accent, picture = true))
        val editor = body(source("plugins/villanet/VillaNetLooksUi.kt"), "internal fun LookEditor(")
        assertTrue(editor.contains("ColorChoice(draft.get(part), lookSwatches(part, picture != null), onPick = { hex -> edit(draft.with(part, hex)) })"))
    }

    @Test
    fun thePictureRowSaysWhenAGifMovesInAWholeSentence() {
        val editor = body(source("plugins/villanet/VillaNetLooksUi.kt"), "internal fun LookEditor(")
        assertTrue(editor.contains("ActionRow(Icons.Outlined.Image, \"Choose a picture\", \"Blurred behind your name. A GIF moves while your name is on screen.\", enabled = !busy)"))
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
