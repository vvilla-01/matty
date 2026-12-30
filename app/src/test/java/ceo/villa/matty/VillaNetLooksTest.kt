package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.Settings
import ceo.villa.matty.plugins.NAME_PICTURE_BLUR_DP
import ceo.villa.matty.plugins.NAME_SCRIM_OPACITY
import ceo.villa.matty.plugins.PersonLook
import ceo.villa.matty.plugins.isDarkSurface
import ceo.villa.matty.plugins.relativeLuminance
import ceo.villa.matty.plugins.villanet.BANNER_SHAPE
import ceo.villa.matty.plugins.villanet.CROP_BESIDE_ALIGNMENT
import ceo.villa.matty.plugins.villanet.CROP_BESIDE_PADDING
import ceo.villa.matty.plugins.villanet.CROP_PREVIEW_BESIDE_SHARE
import ceo.villa.matty.plugins.villanet.CUSTOM_LIGHTNESS
import ceo.villa.matty.plugins.villanet.CropPreviewPlace
import ceo.villa.matty.plugins.villanet.CustomColor
import ceo.villa.matty.plugins.villanet.LOOK_SWATCHES
import ceo.villa.matty.plugins.villanet.LookDraft
import ceo.villa.matty.plugins.villanet.LookPart
import ceo.villa.matty.plugins.villanet.ROW_CROP_PREVIEW_HEIGHT
import ceo.villa.matty.plugins.villanet.ROW_SHAPE
import ceo.villa.matty.plugins.villanet.VnLook
import ceo.villa.matty.plugins.villanet.VnLooks
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.WireCrop
import ceo.villa.matty.plugins.villanet.bannerCut
import ceo.villa.matty.plugins.villanet.bannerCutFor
import ceo.villa.matty.plugins.villanet.cropAccepted
import ceo.villa.matty.plugins.villanet.cropFrameIn
import ceo.villa.matty.plugins.villanet.cropHintShift
import ceo.villa.matty.plugins.villanet.cropPreviewFit
import ceo.villa.matty.plugins.villanet.draftOf
import ceo.villa.matty.plugins.villanet.gifCropPossible
import ceo.villa.matty.plugins.villanet.hueColor
import ceo.villa.matty.plugins.villanet.hueOf
import ceo.villa.matty.plugins.villanet.lightnessOf
import ceo.villa.matty.plugins.villanet.lookBody
import ceo.villa.matty.plugins.villanet.lookColor
import ceo.villa.matty.plugins.villanet.lookHex
import ceo.villa.matty.plugins.villanet.lookPicturesOffered
import ceo.villa.matty.plugins.villanet.middleCrop
import ceo.villa.matty.plugins.villanet.namePicturePlays
import ceo.villa.matty.plugins.villanet.namePictureRequest
import ceo.villa.matty.plugins.villanet.personLookOf
import ceo.villa.matty.plugins.villanet.personLooksOf
import ceo.villa.matty.plugins.villanet.previewLook
import ceo.villa.matty.plugins.villanet.rowCropLook
import ceo.villa.matty.plugins.villanet.swatchName
import ceo.villa.matty.plugins.villanet.swatches
import ceo.villa.matty.ui.home.ROW_TEXT_ON_LIGHT
import ceo.villa.matty.ui.home.accentButton
import ceo.villa.matty.ui.home.headerNameColor
import ceo.villa.matty.ui.home.memberRowColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Profile looks in the app (Matty Plugin 4.8.0): `GET /looks` as the app reads it, the colours of
 * a member row's words and a post header's name for every reader (colorful names on and off, both
 * themes), the accent, the picture behind a name cut in the row's shape, and when its GIF moves.
 */
class VillaNetLooksTest {
    // The app's own surfaces: OLED black, Dim, and Light, with their cards.
    private val oledCard = Color(0xFF0E0E10)
    private val dimCard = Color(0xFF1B1B1F)
    private val lightCard = Color(0xFFF3F3F6)
    private val darkTitle = Color(0xFFF2F2F2)
    private val lightTitle = Color(0xFF111114)
    private val darkSecondary = Color(0xFF9A9AA2)
    private val lightSecondary = Color(0xFF5E5E66)
    private val handed = Color(0xFF46DAAE)

    private val onDark = Color(0xFFFFA098)
    private val onLight = Color(0xFFB2403D)
    private val nameOnly = PersonLook(name = Color(0xFFE05050), nameOnDark = onDark, nameOnLight = onLight)
    private val yellowRow = nameOnly.copy(background = Color(0xFFF2D640), text = ROW_TEXT_ON_LIGHT)
    private val pictureRow = PersonLook(picture = true, text = Color.White, nameOnDark = onDark, nameOnLight = onLight, name = Color(0xFFE05050))

    @Test
    fun looksAreReadAsTheContractWritesThem() {
        val looks = MattermostJson.decodeFromString(
            VnLooks.serializer(),
            """{"version":"k3","people":{
                "u-alice":{"name":"#e05050","nameOnDark":"#ffa098","nameOnLight":"#b2403d"},
                "u-bob":{"background":"#f2d640","text":"#111114","picture":{"v":"p1","type":"gif","crop":[0,0.25,1,0.1667]}},
                "u-carol":{"accent":"#3366ff","accentOnDark":"#7799ff","accentOnLight":"#2244cc"}}}""",
        )
        val people = personLooksOf(looks)!!
        assertEquals(onDark, people["u-alice"]?.nameOnDark)
        assertFalse(people["u-alice"]!!.surfaced)
        val bob = people["u-bob"]!!
        assertTrue(bob.picture)
        assertTrue(bob.surfaced)
        assertEquals(ROW_TEXT_ON_LIGHT, bob.text)
        assertNull("a look may be a background alone", bob.name)
        assertEquals(Color(0xFF7799FF), people["u-carol"]?.accentOnDark)
        // Colours it can't read are left out; nothing left is no look at all.
        assertNull(personLookOf(VnLook(name = "red", background = "#12345")))
        assertEquals(Color(0xFF0A0B0C), lookColor("#0a0b0c"))
        assertEquals("#0a0b0c", lookHex(Color(0xFF0A0B0C)))
    }

    @Test
    fun theSurfaceRuleIsLuminanceUnder018() {
        assertTrue(isDarkSurface(Color.Black))
        assertTrue(isDarkSurface(oledCard))
        assertTrue(isDarkSurface(dimCard))
        assertFalse(isDarkSurface(lightCard))
        assertFalse(isDarkSurface(Color.White))
        // Either side of 0.18.
        assertTrue(relativeLuminance(Color(0xFF737373)) < 0.18)
        assertTrue(isDarkSurface(Color(0xFF737373)))
        assertFalse(isDarkSurface(Color(0xFF777777)))
    }

    @Test
    fun aRowWithNothingChosenIsAsBefore() {
        for ((card, title, secondary) in listOf(Triple(oledCard, darkTitle, darkSecondary), Triple(lightCard, lightTitle, lightSecondary))) {
            val on = memberRowColors(null, true, handed, title, secondary, card)
            assertEquals(handed, on.name)
            assertEquals(secondary, on.second)
            assertNull(on.words)
            assertTrue("offline dims the whole row", on.dimRow)
            assertEquals(title, memberRowColors(null, false, handed, title, secondary, card).name)
        }
    }

    @Test
    fun aChosenNameShowsOnlyWithColorfulNamesOnInTheColourForTheSurface() {
        assertEquals(onDark, memberRowColors(nameOnly, true, handed, darkTitle, darkSecondary, oledCard).name)
        assertEquals(onDark, memberRowColors(nameOnly, true, handed, darkTitle, darkSecondary, dimCard).name)
        assertEquals(onLight, memberRowColors(nameOnly, true, handed, lightTitle, lightSecondary, lightCard).name)
        assertEquals(darkTitle, memberRowColors(nameOnly, false, handed, darkTitle, darkSecondary, oledCard).name)
        assertEquals(lightTitle, memberRowColors(nameOnly, false, handed, lightTitle, lightSecondary, lightCard).name)
        // A post header: the chat's background decides.
        assertEquals(onDark, headerNameColor(nameOnly, true, false, handed, darkTitle, Color.Black))
        assertEquals(onLight, headerNameColor(nameOnly, true, false, handed, lightTitle, Color.White))
        assertEquals(darkTitle, headerNameColor(nameOnly, false, false, handed, darkTitle, Color.Black))
        assertEquals("a post under another name", darkTitle, headerNameColor(nameOnly, true, true, handed, darkTitle, Color.Black))
        assertEquals(handed, headerNameColor(null, true, false, handed, darkTitle, Color.Black))
    }

    @Test
    fun everyWordOnARowWithItsOwnSurfaceIsInItsTextForEveryReader() {
        for ((card, title, secondary) in listOf(Triple(oledCard, darkTitle, darkSecondary), Triple(lightCard, lightTitle, lightSecondary))) {
            // A light background: the server's text, whatever the theme, with colorful names off.
            val off = memberRowColors(yellowRow, false, handed, title, secondary, card)
            assertEquals(ROW_TEXT_ON_LIGHT, off.name)
            assertEquals(ROW_TEXT_ON_LIGHT, off.second)
            assertEquals("the chip, BotTag and the red words", ROW_TEXT_ON_LIGHT, off.words)
            assertFalse("offline dims only the picture", off.dimRow)
            // With them on, the chosen name in its colour for that background (light, so nameOnLight).
            val on = memberRowColors(yellowRow, true, handed, title, secondary, card)
            assertEquals(onLight, on.name)
            assertEquals(ROW_TEXT_ON_LIGHT, on.second)
            // A picture under the black scrim: dark, so nameOnDark, and the server's white.
            val pic = memberRowColors(pictureRow, true, handed, title, secondary, card)
            assertEquals(onDark, pic.name)
            assertEquals(Color.White, pic.second)
            assertEquals(Color.White, memberRowColors(pictureRow, false, handed, title, secondary, card).name)
            // A background with no name chosen: the text, never the handed-out colour.
            val plain = PersonLook(background = Color(0xFF202040), text = Color.White)
            assertEquals(Color.White, memberRowColors(plain, true, handed, title, secondary, card).name)
        }
        // A look the server sent no text with: white or near black by the surface rule.
        assertEquals(Color.White, memberRowColors(PersonLook(background = Color(0xFF102030)), false, handed, darkTitle, darkSecondary, oledCard).second)
        assertEquals(ROW_TEXT_ON_LIGHT, memberRowColors(PersonLook(background = Color(0xFFE0E0E0)), false, handed, darkTitle, darkSecondary, oledCard).second)
    }

    @Test
    fun theAccentButtonReadsInBothThemes() {
        val look = PersonLook(accent = Color(0xFF3366FF), accentOnDark = Color(0xFF7799FF), accentOnLight = Color(0xFF2244CC))
        assertEquals(Color(0xFF7799FF) to Color.Black, accentButton(look, dark = true))
        assertEquals(Color(0xFF2244CC) to Color.White, accentButton(look, dark = false))
        assertNull(accentButton(nameOnly, true))
        assertNull(accentButton(null, false))
    }

    @Test
    fun aSaveNamesEveryColourAndClearsTheOnesNotChosen() {
        val body = Json.parseToJsonElement(lookBody(LookDraft(name = "#e05050"))) as JsonObject
        assertEquals("#e05050", body["name"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, body["background"])
        assertEquals(JsonNull, body["accent"])
        assertEquals(setOf("name", "background", "accent"), body.keys)
        assertEquals(LookDraft("#e05050", "#f2d640", null), draftOf(VnLook(name = "#e05050", nameOnDark = "#ffa098", background = "#f2d640")))
    }

    @Test
    fun thePreviewShowsTheServersColoursOnceSaved() {
        val saved = VnLook(name = "#e05050", nameOnDark = "#ffa098", nameOnLight = "#b2403d", background = "#f2d640", text = "#111114")
        val shown = previewLook(draftOf(saved), saved, picture = false)!!
        assertEquals(onDark, shown.nameOnDark)
        assertEquals(ROW_TEXT_ON_LIGHT, shown.text)
        // A choice not yet saved shows the colours the server will save for it.
        val draft = previewLook(LookDraft(background = "#101010"), saved, picture = false)!!
        assertEquals(Color(0xFF101010), draft.background)
        assertEquals(Color.White, draft.text)
        assertNull(previewLook(LookDraft(), null, picture = false))
        assertTrue(previewLook(LookDraft(), null, picture = true)!!.surfaced)
    }

    @Test
    fun theCropScreenShowsTheRowAsItWillLookAfterUse() {
        // Alice's look saved without a picture: a light blue name on yellow.
        val saved = VnLook(name = "#78c7ff", nameOnDark = "#78c7ff", nameOnLight = "#00527c", background = "#d7bd44", text = "#111114")
        val shown = rowCropLook(saved)!!
        // What the server saves for it once the picture is used.
        assertEquals(Color(0xFF78C7FF), shown.nameOnDark)
        assertEquals(Color(0xFF002035), shown.nameOnLight)
        assertEquals(Color(0xFFD7BD44), shown.background)
        assertEquals(Color(0xFF111114), shown.text)
        assertTrue(shown.picture)
        val teal = rowCropLook(VnLook(name = "#78c7ff", nameOnDark = "#fcfeff", nameOnLight = "#1970a3", background = "#004557", text = "#ffffff"))!!
        assertEquals(Color(0xFF004557), teal.background)
        assertEquals(Color.White, teal.text)
        assertTrue("with no colours of their own too", rowCropLook(null)!!.picture)
        val ui = source("plugins/villanet/VillaNetLooksUi.kt")
        val crop = body(ui, "internal fun RowCropPreview(")
        assertTrue(crop.contains("val look = rowCropLook(looks?.people?.get(session.userId))"))
        assertTrue("the scrim is its background", crop.contains("OwnRow(plugin, look) { m -> PainterBackdrop(painter, session.width, session.height, shown, look?.background ?: Color.Black, m) }"))
    }

    @Test
    fun thePictureBehindANameIsCutSixByOne() {
        // A photo 1200 by 800: its middle 1200 by 200, sent at 600 by 100.
        val c = bannerCut(1200, 800, ROW_SHAPE)
        assertEquals(1200, c.cutWidth)
        assertEquals(200, c.cutHeight)
        assertEquals(300, c.y)
        assertEquals(600 to 100, c.outWidth to c.outHeight)
        // A small one is never sent under 16 high.
        val small = bannerCut(120, 100, ROW_SHAPE)
        assertEquals(120 to 20, small.cutWidth to small.cutHeight)
        val tiny = bannerCut(60, 60, ROW_SHAPE)
        assertEquals(96 to 16, tiny.outWidth to tiny.outHeight)
        // A part chosen on the crop screen is cut six by one about its middle.
        val part = bannerCutFor(middleCrop(1200, 800, ROW_SHAPE), 1200, 800, ROW_SHAPE)
        assertEquals(c, part)
        // The window on the crop screen.
        val frame = cropFrameIn(0.0, 0.0, 360.0, 600.0, ROW_SHAPE.aspect)
        assertEquals(60.0, frame.height, 1e-9)
        // A banner's own arithmetic is as it was.
        assertEquals(bannerCut(1200, 800), bannerCut(1200, 800, BANNER_SHAPE))
        assertEquals(400, bannerCut(1200, 800).cutHeight)
    }

    @Test
    fun theServerKeepsAPartFromFiveToSevenAndAHalfWide() {
        // On a square GIF: a part 1 wide and 1/6 high is 6 to 1.
        assertTrue(cropAccepted(WireCrop(0, 4167, 10_000, 1667), 400, 400, ROW_SHAPE))
        assertTrue(cropAccepted(WireCrop(0, 0, 10_000, 2000), 400, 400, ROW_SHAPE))
        assertTrue(cropAccepted(WireCrop(0, 0, 7500, 1000), 400, 400, ROW_SHAPE))
        assertFalse("4 to 1", cropAccepted(WireCrop(0, 0, 10_000, 2500), 400, 400, ROW_SHAPE))
        assertFalse("8 to 1", cropAccepted(WireCrop(0, 0, 8000, 1000), 400, 400, ROW_SHAPE))
        assertFalse("a banner's three to one", cropAccepted(WireCrop(0, 0, 9000, 3000), 400, 400, ROW_SHAPE))
        assertTrue("and a banner keeps it", cropAccepted(WireCrop(0, 0, 9000, 3000), 400, 400))
        assertTrue(gifCropPossible(480, 270, ROW_SHAPE))
        // Seven times as high as wide: its widest six-by-one part is under 0.05 high.
        assertFalse(gifCropPossible(50, 1000, ROW_SHAPE))
        assertEquals(1L shl 20, ROW_SHAPE.gifMaxBytes)
        assertFalse("the row takes no PNG", ROW_SHAPE.png)
        assertEquals(82, ROW_SHAPE.webpQuality)
    }

    @Test
    fun aGifBehindANameMovesOnlyOnScreenInFrontAndNotHeldStill() {
        assertTrue(namePicturePlays(onScreen = true, inFront = true, holdStill = false))
        assertFalse(namePicturePlays(onScreen = false, inFront = true, holdStill = false))
        assertFalse(namePicturePlays(onScreen = true, inFront = false, holdStill = false))
        assertFalse(namePicturePlays(onScreen = true, inFront = true, holdStill = true))
        assertFalse("off by default", Settings().holdNamePictures)
        val settings = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/ceo/villa/matty/ui/settings/SettingsScreen.kt") }.first { it.isFile }.readText()
        assertTrue(settings.contains("SwitchRow(\"Hold member list pictures still\""))
    }

    @Test
    fun theSlidersStartFromTheColourChosen() {
        val c = hueColor(200f, 0.4f)
        assertEquals(200f, hueOf(c), 1.5f)
        assertEquals(0.4f, lightnessOf(c), 0.01f)
        assertEquals(0f, hueOf(Color.Gray))
    }

    @Test
    fun aSwatchIsSpokenAsAColourAndItsPlaceNeverAsItsCode() {
        val n = LOOK_SWATCHES.size
        assertEquals(40, n)
        assertEquals("Light red, 1 of 40", swatchName(LOOK_SWATCHES[0], 1, n))
        assertEquals("Dark green, 27 of 40", swatchName(Color(0xFF477D01), 27, n))
        assertEquals("Blue, 29 of 40", swatchName(Color(0xFF585FC0), 29, n))
        assertEquals("Grey, 3 of 9", swatchName(Color.Gray, 3, 9))
        val names = LOOK_SWATCHES.mapIndexed { i, c -> swatchName(c, i + 1, n) }
        assertEquals("every swatch is told apart", n, names.toSet().size)
        names.forEachIndexed { i, it -> assertFalse(it, it.contains('#') || it.contains(lookHex(LOOK_SWATCHES[i]).drop(1), ignoreCase = true)) }
    }

    /** A person sees twenty at a time, in the rainbow's order: light ones for a name and an accent, dark ones for what white words stand on. */
    @Test
    fun eachPartOffersItsOwnTwentySwatchesInTheRainbowsOrder() {
        assertEquals(LookPart.Name.swatches, LookPart.Accent.swatches)
        assertEquals("all of them, each once", LOOK_SWATCHES.toSet(), (LookPart.Name.swatches + LookPart.Background.swatches).toSet())
        for (part in LookPart.entries) {
            val offered = part.swatches
            assertEquals(20, offered.size)
            val turns = offered.map { (hueOf(it) + 20f) % 360f }
            assertEquals(part.label, turns.sorted(), turns)
            assertEquals("no two are the same to choose", 20, offered.map { lookHex(it) }.toSet().size)
        }
        // On each of the dark ones the server writes in white, without moving it.
        LookPart.Background.swatches.forEach { swatch ->
            val drawn = previewLook(LookDraft(background = lookHex(swatch)), null, picture = false)!!
            assertEquals(lookHex(swatch), Color.White to swatch, drawn.text to drawn.background)
        }
    }

    @Test
    fun theCustomSlidersKeepTheirPlaceWhileTheyAreMoved() {
        val custom = CustomColor("#78c7ff")
        assertEquals(hueOf(Color(0xFF78C7FF)), custom.hue, 0f)
        // Down to the darkest, where the colour written says next to nothing about its hue, and up again.
        val hue = custom.hue
        val darkest = custom.move(lightness = CUSTOM_LIGHTNESS.start)
        custom.follow(darkest)
        assertEquals("the hue stays under the finger", hue, custom.hue, 0f)
        assertEquals(CUSTOM_LIGHTNESS.start, custom.lightness, 0f)
        assertEquals(lookHex(hueColor(hue, 0.5f)), custom.move(lightness = 0.5f))
        assertEquals(lookHex(hueColor(120f, 0.5f)), custom.move(hue = 120f))
        // The red at the far end is the red at the near end: the thumb doesn't jump across.
        custom.follow(custom.move(hue = 360f))
        assertEquals(360f, custom.hue, 0f)
        // Another colour, picked among the swatches: both go to it. None moves nothing.
        custom.follow("#ffa757")
        assertEquals(hueOf(Color(0xFFFFA757)), custom.hue, 0f)
        assertEquals(lightnessOf(Color(0xFFFFA757)), custom.lightness, 0f)
        custom.follow(null)
        assertEquals(hueOf(Color(0xFFFFA757)), custom.hue, 0f)
        // Black and white stand inside the slider's ends.
        assertEquals(CUSTOM_LIGHTNESS.start, CustomColor("#000000").lightness, 0f)
        assertEquals(CUSTOM_LIGHTNESS.endInclusive, CustomColor("#ffffff").lightness, 0f)
    }

    /**
     * TalkBack and touch in the look editor's colours: None and each swatch a target 48 dp high,
     * and at least as wide, a radio button that says whether it is the one chosen, all in one
     * group; a swatch named by [swatchName], never by its code; the sliders named, with what they
     * stand at in words.
     */
    @Test
    fun theSwatchesAreRadioButtonsWithNamesAndTheSlidersAreNamed() {
        val ui = source("plugins/villanet/VillaNetLookEditorUi.kt")
        val choice = body(ui, "private fun ColorChoice(")
        val group = braced(choice, "FlowRow(Modifier.selectableGroup(), maxItemsInEachRow = across)")
        assertTrue(choice.contains("val across = (maxWidth / 48.dp).toInt().coerceIn(1, 7)"))
        assertTrue("None is one of the group", group.contains("Swatch(null, \"None\", chosen == null, width) { onPick(null) }"))
        assertTrue(group.contains("Swatch(color, swatchName(color, i + 1, swatches.size), hex == chosen, width) {"))
        val swatch = body(ui, "private fun Swatch(")
        assertTrue(swatch.contains("Modifier.width(width).height(48.dp)"))
        assertTrue(swatch.contains(".selectable(selected = chosen,") && swatch.contains("role = Role.RadioButton, onClick = onClick)"))
        assertTrue(swatch.contains(".semantics { contentDescription = name }"))
        assertTrue(choice.contains("ColorSlider(\"Color\", \"${'$'}{colorName(now)}, ${'$'}{(custom.hue / 3.6f).roundToInt()} percent\", custom.hue, 0f..360f,"))
        assertTrue(choice.contains("ColorSlider(\"Brightness\", \"${'$'}{(custom.lightness * 100).roundToInt()} percent\", custom.lightness, CUSTOM_LIGHTNESS,"))
        assertTrue(body(ui, "private fun ColorSlider(").contains(".semantics { contentDescription = name; stateDescription = says }"))
    }

    /** A chip that is one of a group, as the choices in Settings are: a radio button spoken by its word. */
    @Test
    fun aChipOfAGroupIsARadioButton() {
        val pill = body(source("ui/components/Components.kt"), "fun ChipPill(")
        assertTrue(pill.contains("if (role != null) Modifier.selectable(selected = selected, role = role, onClick = onClick) else Modifier.clickable(onClick = onClick)"))
        assertTrue(pill.contains(".then(tap)"))
        assertTrue("spoken by its word", pill.contains("Text(text,"))
    }

    /** Your look stands on Your profile, not among the cards of a profile: a round button for each part, which says what is chosen now. */
    @Test
    fun yourLookIsOnYourProfileWithAButtonForEachPart() {
        assertTrue(source("ui/profile/YourProfile.kt").contains("p.YourProfile(nav)"))
        assertTrue(source("plugins/villanet/VillaNetPlugin.kt").contains("override fun YourProfile(host: PluginHost) = VillaNetYourLook(this, host)"))
        assertFalse(source("plugins/villanet/VillaNetLooksUi.kt").contains("Your look"))
        val ui = source("plugins/villanet/VillaNetLookEditorUi.kt")
        val look = body(ui, "internal fun VillaNetYourLook(")
        assertTrue(look.contains("if (outdated != null || snap?.looks == null || !looksOffered(access?.version)) return"))
        assertTrue("not before the saved look is known, or a save would clear the rest", look.contains("val ready = looks != null && !busy"))
        assertTrue(look.contains("LookTile(p.label, if (looks == null) \"Not read yet\" else color?.let { colorName(it) } ?: \"None\", ready, m, { plugin.editLook(p) }"))
        assertTrue(look.contains("LookTile(\"Picture\", if (looks == null) \"Not read yet\" else if (picture == null) \"None\" else \"Chosen\", ready, m, { if (picture == null) pickPicture() else pictureRows = true }"))
        assertTrue("a bot or a guest has none", look.contains("if (me?.takeIf { !it.isBot && !isGuest(it) } == null) return"))
        assertTrue(body(ui, "private fun LookTile(").contains("role = Role.Button, onClick = onClick)"))
        assertTrue("each part once, in the look's order", body(ui, "private fun LookColors(").contains("SegmentedPill(LookPart.entries.map { it.label }, selected = part.ordinal, onSelect = { plugin.lookPart.value = LookPart.entries[it] }"))
        val pill = body(source("plugins/villanet/VillaNetUi.kt"), "internal fun SegmentedPill(")
        assertTrue("one group, which says which is chosen", pill.contains(".selectableGroup()") && pill.contains(".selectable(selected = on,") && pill.contains("role = Role.Tab"))
    }

    /** A look that couldn't be read is asked for again while the page is open, and the page says so: a tile that does nothing isn't drawn as one that does. */
    @Test
    fun yourProfileKeepsAskingForALookItCouldNotRead() {
        val ui = source("plugins/villanet/VillaNetLookEditorUi.kt")
        val asking = braced(body(ui, "internal fun VillaNetYourLook("), "LaunchedEffect(plugin, looks == null)")
        assertTrue(asking.contains("while (plugin.looks.value == null) {"))
        assertEquals("at once, and again after each wait", 2, Regex("""plugin\.peopleLookedAt\(\)""").findAll(asking).count())
        assertTrue(ui.contains("if (looks == null && waiting) Text(\"Your look couldn't be read yet. Trying again.\""))
        assertTrue(body(ui, "private fun LookTile(").contains(".alpha(waitingAlpha(enabled || busy))"))
    }

    /** One change at a time to a banner and a look, which stand on the same page: only the one that is changing turns. */
    @Test
    fun onlyThePartThatIsChangingShowsIt() {
        val plugin = source("plugins/villanet/VillaNetPlugin.kt")
        assertEquals("set with the lock and cleared with it", 2, Regex("""_bannerBusy\.value = false\n +_changing\.value = null""").findAll(plugin).count())
        assertTrue(plugin.contains("_bannerBusy.value = true\n        _changing.value = OwnChange.Banner"))
        assertTrue(plugin.contains("_bannerBusy.value = true\n        _changing.value = what"))
        for (action in listOf("internal fun pickedLookPicture(", "internal fun adjustLookPicture(", "internal fun removeLookPicture(", "private fun useLookCrop(")) {
            val from = plugin.indexOf(action)
            assertTrue(action, from >= 0 && plugin.substring(from, plugin.indexOf(") { a, r ->", from)).contains("OwnChange.Picture"))
        }
        assertTrue(source("plugins/villanet/VillaNetLookEditorUi.kt").contains("busy = changing == OwnChange.Picture)"))
        val banner = body(source("plugins/villanet/VillaNetBannerUi.kt"), "internal fun VillaNetProfileBanner(")
        assertTrue(banner.contains("if (changing) LoadingIndicator("))
        assertTrue(banner.contains("contentDescription = if (changing) \"Changing the banner\" else label"))
    }

    /** Reset asks first, then takes the colours, and the picture when there is one; a failure half way leaves what is still there. */
    @Test
    fun resetTakesTheColoursAndThePicture() {
        val look = body(source("plugins/villanet/VillaNetLookEditorUi.kt"), "internal fun VillaNetYourLook(")
        assertEquals("only from the question", 1, Regex("""plugin\.resetMyLook\(\)""").findAll(look).count())
        assertTrue(look.indexOf("ConfirmDialog(") in 0 until look.indexOf("plugin.resetMyLook()"))
        val plugin = source("plugins/villanet/VillaNetPlugin.kt")
        val reset = braced(plugin, "internal fun resetMyLook()")
        val steps = listOf("a.clearLook()", "VnLook(picture = it)", "if (picture == null) return@lookAction", "a.removeLookPicture()", "lookTaken(held, r.myId, null)").map { reset.indexOf(it) }
        assertTrue("$steps", steps.all { it >= 0 } && steps == steps.sorted())
    }

    private fun source(path: String): String = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/$path") }.first { it.isFile }.readText()

    /** The text inside the braces of the first block that opens after [start] in [code]. */
    private fun braced(code: String, start: String): String {
        val i = code.indexOf(start)
        assertTrue(start, i >= 0)
        val open = code.indexOf('{', i)
        var depth = 0
        for (j in open until code.length) {
            when (code[j]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return code.substring(open + 1, j)
            }
        }
        throw AssertionError("$start never closes")
    }

    /** The text of [code] from [start] to the first line that closes it at the top level. */
    private fun body(code: String, start: String): String {
        val i = code.indexOf(start)
        assertTrue(start, i >= 0)
        return code.substring(i, code.indexOf("\n}\n", i))
    }

    @Test
    fun thePictureIsSoftenedBy1UnderTheirBackgroundAt07() {
        assertEquals(1, NAME_PICTURE_BLUR_DP)
        assertEquals(0.7f, NAME_SCRIM_OPACITY)
        val ui = source("plugins/villanet/VillaNetLooksUi.kt")
        val backdrop = body(ui, "internal fun VillaNetNameBackdrop(")
        assertTrue("the scrim is their background, black with none", backdrop.contains(".background((scrim ?: lookColor(look.background) ?: Color.Black).copy(alpha = NAME_SCRIM_OPACITY))"))
        assertTrue("it moves only with Matty in front", backdrop.contains("inFront = lifecycle.isAtLeast(Lifecycle.State.STARTED)"))
        assertTrue(backdrop.contains("holdStill = settings.holdNamePictures"))
        assertTrue(body(ui, "private fun NamePicture(").contains("Modifier.fillMaxSize().softened()"))
        val softened = body(ui, "private fun Modifier.softened()")
        assertTrue("a standard deviation, not Android's radius", softened.contains("((NAME_PICTURE_BLUR_DP.dp.toPx() - 0.5f) / 0.57735f)"))
        assertTrue("its edges stay full", softened.contains("blur(radius, BlurredEdgeTreatment.Rectangle)"))
        // The crop screen's preview draws it the same way.
        val painted = body(ui, "private fun PainterBackdrop(")
        assertTrue(painted.contains("Modifier.fillMaxSize().softened()"))
        assertTrue(painted.contains(".background(scrim.copy(alpha = NAME_SCRIM_OPACITY))"))
    }

    @Test
    fun aMemberRowDrawsItsWordsInItsTextAndDimsOnlyThePictureOfARowWithASurface() {
        val list = source("ui/home/MemberList.kt")
        val row = list.substring(list.indexOf("fun MemberRow("), list.indexOf("sealed interface StatusLineContent"))
        assertTrue("the chip", row.contains("LevelChip(it, colors.words ?: c.textSecondary)"))
        assertTrue("BotTag", row.contains("BotTag(colors.words)"))
        assertTrue("the red words of the status line", row.contains("colors.second, strong = colors.words)"))
        assertTrue("offline dims the whole row only without a surface", row.contains(".alpha(if (offline && colors.dimRow) 0.55f else 1f)"))
        assertTrue("and only the avatar with one", row.contains("modifier = Modifier.alpha(if (offline && !colors.dimRow) 0.55f else 1f)"))
    }

    @Test
    fun aGifHeldStillIsKeptApartFromOneThatMoves() {
        val ctx = object : ContextWrapper(null) {}
        val url = "https://chat.example.com/plugins/ceo.villa.matty/api/look/picture?user=u-bob&v=p1"
        val held = namePictureRequest(ctx, url, gif = true, still = true, width = 300, height = 50)
        assertEquals("name-still:$url", held.memoryCacheKey)
        assertTrue(held.decoderFactory is coil3.decode.BitmapFactoryDecoder.Factory)
        // Moving: under the picture's own key, never the still one, which shows until it is read.
        val moving = namePictureRequest(ctx, url, gif = true, still = false, width = 300, height = 50)
        assertNull(moving.memoryCacheKey)
        assertEquals("name-still:$url", moving.placeholderMemoryCacheKey?.key)
        assertNull(moving.decoderFactory)
        // A still picture is just itself.
        val jpeg = namePictureRequest(ctx, url, gif = false, still = true, width = 300, height = 50)
        assertNull(jpeg.memoryCacheKey)
        assertNull(jpeg.placeholderMemoryCacheKey)
        assertNull(jpeg.decoderFactory)
        // The row's picture asks for it by the setting, and asks again when the setting changes.
        val picture = body(source("plugins/villanet/VillaNetLooksUi.kt"), "private fun NamePicture(")
        assertTrue(picture.contains("val request = remember(url, crop, w, h, still) {"))
        assertTrue(picture.contains("namePictureRequest(ctx, url, gif, still, "))
    }

    @Test
    fun holdMemberListPicturesStillIsKept() {
        val prefs = MemoryPrefs()
        val ctx = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }
        AppSettings(ctx).update { it.copy(holdNamePictures = true) }
        assertTrue("read back after a restart", AppSettings(ctx).value.holdNamePictures)
        AppSettings(ctx).update { it.copy(holdNamePictures = false) }
        assertFalse(AppSettings(ctx).value.holdNamePictures)
    }

    @Test
    fun whatIsHeldOfTheLevelsAndLooksFollowsTheSnapshotAndThePluginsVersion() {
        val plugin = source("plugins/villanet/VillaNetPlugin.kt")
        val follow = body(plugin, "    private fun followPeople(").substringBefore("\n    }\n")
        assertTrue("the looks go when the snapshot drops them", follow.contains("if (s?.looks == null) { lookShelf?.clear(); lookEditing.value = null }"))
        assertTrue(follow.contains("if (s?.levels == null) levelShelf?.clear()"))
        assertTrue(plugin.contains("internal fun levelsOn(): Boolean = _outdated.value == null && levelsOffered(_access.value?.version) && _snapshot.value?.levels != null"))
        assertTrue(plugin.contains("internal fun looksOn(): Boolean = _outdated.value == null && looksOffered(_access.value?.version) && _snapshot.value?.looks != null"))
        val cards = body(source("plugins/villanet/VillaNetLooksUi.kt"), "internal fun VillaNetProfileLevel(")
        assertTrue(cards.contains("val levelsOn = snap?.levels != null && levelsOffered(access?.version)"))
        assertTrue(cards.contains("val looksOn = snap?.looks != null && looksOffered(access?.version)"))
    }

    @Test
    fun thePictureBehindANameIsOfferedOnlyWhileTheServerHasPicturesOn() {
        // As the snapshot says it from 4.8.0: `looks.pictures` while pictures are on, absent otherwise.
        val on = MattermostJson.decodeFromString(VnSnapshot.serializer(), """{"streams":[],"people":{},"looks":{"version":"k2","pictures":true}}""")
        val off = MattermostJson.decodeFromString(VnSnapshot.serializer(), """{"streams":[],"people":{},"looks":{"version":"k2"}}""")
        assertTrue(lookPicturesOffered(on.looks))
        assertFalse(lookPicturesOffered(off.looks))
        assertFalse("looks off", lookPicturesOffered(null))
        val look = body(source("plugins/villanet/VillaNetLookEditorUi.kt"), "internal fun VillaNetYourLook(")
        assertTrue(look.contains("val picturesOn = lookPicturesOffered(snap?.looks)"))
        assertTrue("its button waits for it", look.contains("if (picturesOn) add(LookPart.Background.ordinal + 1) { m ->\n                    LookTile(\"Picture\","))
        assertEquals("and only the button opens the rest", 1, Regex("pictureRows = true").findAll(look).count())
        val plugin = source("plugins/villanet/VillaNetPlugin.kt")
        assertTrue(plugin.contains("internal fun lookPicturesOn(): Boolean = looksOn() && lookPicturesOffered(_snapshot.value?.looks)"))
        for (action in listOf("internal fun pickedLookPicture(", "internal fun adjustLookPicture(")) {
            val i = plugin.indexOf(action)
            assertTrue(action, plugin.substring(i, plugin.indexOf("\n", plugin.indexOf("\n", i) + 1)).contains("if (!lookPicturesOn()) return@lookAction"))
        }
    }

    @Test
    fun theRowCropScreenKeepsTheWindowUsableHoweverThePhoneIsHeld() {
        val least = 48.0
        val gap = 12.0
        val beside = 360.0
        val aspect = ROW_SHAPE.aspect
        // The row alone, as it is drawn, fits under the window either way up.
        for ((width, height) in listOf(328.0 to 560.0, 740.0 to 190.0)) {
            val fit = cropPreviewFit(width, height, ROW_CROP_PREVIEW_HEIGHT.value.toDouble(), gap, least, beside, aspect)
            assertEquals(CropPreviewPlace.Below, fit.place)
            assertTrue(cropFrameIn(0.0, 0.0, fit.width, fit.height, aspect).height >= least)
        }
        // In a window cut very short it goes beside the crop window, or away.
        assertEquals(CropPreviewPlace.Beside, cropPreviewFit(740.0, 90.0, ROW_CROP_PREVIEW_HEIGHT.value.toDouble(), gap, least, beside, aspect).place)
        assertEquals(CropPreviewPlace.Hidden, cropPreviewFit(328.0, 90.0, ROW_CROP_PREVIEW_HEIGHT.value.toDouble(), gap, least, beside, aspect).place)
        // A preview much higher than the row is fitted too. Upright on a 360 by 800 phone: under the window, which keeps its width.
        val upright = cropPreviewFit(328.0, 560.0, 216.0, gap, least, beside, aspect)
        assertEquals(CropPreviewPlace.Below, upright.place)
        assertTrue(cropFrameIn(0.0, 0.0, upright.width, upright.height, aspect).height >= least)
        // On its side (800 by 360): no room under it, so beside it, and the window keeps its least.
        val sideways = cropPreviewFit(740.0, 190.0, 216.0, gap, least, beside, aspect)
        assertEquals(CropPreviewPlace.Beside, sideways.place)
        assertEquals(740.0 * CROP_PREVIEW_BESIDE_SHARE, sideways.previewWidth, 1e-9)
        assertEquals(740.0 - sideways.previewWidth - gap, sideways.width, 1e-9)
        assertTrue(cropFrameIn(0.0, 0.0, sideways.width, sideways.height, aspect).height >= least)
        // A higher one still, upright on a small phone: under it, scrolled, leaving the window its least.
        val large = cropPreviewFit(328.0, 400.0, 420.0, gap, least, beside, aspect)
        assertEquals(CropPreviewPlace.Scrolled, large.place)
        assertEquals(400.0 - gap - least, large.previewMost, 1e-9)
        assertEquals(least, large.height, 1e-9)
        assertTrue(cropFrameIn(0.0, 0.0, large.width, large.height, aspect).height >= least)
        // No room for even a little of it: none, and the window has all there is.
        val tiny = cropPreviewFit(300.0, 90.0, 216.0, gap, least, beside, aspect)
        assertEquals(CropPreviewPlace.Hidden, tiny.place)
        assertEquals(90.0, tiny.height, 1e-9)
        // Room under the window, but under its least with the rows there: not below, which would leave it 32.
        val short = cropPreviewFit(328.0, 260.0, 216.0, gap, least, beside, aspect)
        assertTrue(short.place.toString(), short.place == CropPreviewPlace.Scrolled || short.place == CropPreviewPlace.Beside)
        assertTrue(cropFrameIn(0.0, 0.0, short.width, short.height, aspect).height >= least)
        // The screen measures the preview and puts it by this; a banner, with none, is as it was.
        val screen = source("plugins/villanet/BannerCropScreen.kt")
        assertTrue(screen.contains("val fit = if (preview == null) null else with(density) {"))
        assertTrue(screen.contains("(previewPx ?: previewHeight.roundToPx()).toDouble()"))
        assertTrue(screen.contains("val frame = cropFrameIn(left.toDouble(), top.toDouble(), fit?.width ?: roomWidth, fit?.height ?: roomHeight, session.shape.aspect)"))
        assertTrue(screen.contains("val controls = with(density) { 96.dp.toPx() }"))
        assertTrue(screen.contains("Box(Modifier.fillMaxWidth().onSizeChanged { measured(it.height) }) { content() }"))
        assertTrue(screen.contains("if (preview != null && fit?.place == CropPreviewPlace.Beside) {"))
        // Under the window, below it or scrolled; beside it, as wide as the fit says. Both measure it.
        assertTrue(screen.contains("if (preview != null && fit != null && (fit.place == CropPreviewPlace.Below || fit.place == CropPreviewPlace.Scrolled)) {\n                    CropPreviewBox(fit.previewMost, { previewPx = it }) {"))
        assertTrue(screen.contains(".width(with(density) { fit.previewWidth.toFloat().toDp() }),\n                ) {\n                    CropPreviewBox(fit.previewMost + with(density) { 40.dp.toPx() }, { previewPx = it }) {"))
        assertTrue(screen.contains("Box(Modifier.fillMaxWidth().heightIn(max = high).verticalScroll(rememberScrollState())) {"))
        // The hint stands under the window's middle.
        assertTrue(screen.contains(".absoluteOffset { IntOffset(cropHintShift(fit?.place, frame, constraints.maxWidth), (frame.bottom + 14.dp.toPx()).roundToInt()) }"))
    }

    @Test
    fun thePreviewBesideTheWindowStandsClearOfItWhicheverWayTheWordsRun() {
        // A phone on its side, 800 by 360 at density 1 with no system bars, worked out as the crop screen does.
        val screen = IntSize(800, 360)
        val margin = 16.0
        val roomWidth = screen.width - 2 * margin
        val roomHeight = screen.height - margin - 96.0 - 40.0
        val fit = cropPreviewFit(roomWidth, roomHeight, 216.0, 12.0, 48.0, 360.0, ROW_SHAPE.aspect)
        assertEquals(CropPreviewPlace.Beside, fit.place)
        val frame = cropFrameIn(margin, margin, fit.width, fit.height, ROW_SHAPE.aspect)
        val density = Density(1f)
        val width = fit.previewWidth.toInt()
        for (direction in LayoutDirection.entries) {
            val padLeft = with(density) { CROP_BESIDE_PADDING.calculateLeftPadding(direction).roundToPx() }
            val padRight = with(density) { CROP_BESIDE_PADDING.calculateRightPadding(direction).roundToPx() }
            val box = IntSize(padLeft + width + padRight, roomHeight.toInt())
            val left = CROP_BESIDE_ALIGNMENT.align(box, screen, direction).x + padLeft
            assertTrue("$direction: clear of the window", left >= frame.right + 11)
            assertEquals("$direction: at the margin on the right", screen.width - margin.toInt(), left + width)
            // The hint, counted from the left as the window is, under the window's middle.
            assertEquals(frame.centerX, screen.width / 2.0 + cropHintShift(fit.place, frame, screen.width), 1.0)
        }
        // Below the window, the hint is in the screen's middle.
        assertEquals(0, cropHintShift(CropPreviewPlace.Below, frame, screen.width))
        assertEquals(0, cropHintShift(null, frame, screen.width))
        // The screen places them by these, not by its start and end.
        val code = source("plugins/villanet/BannerCropScreen.kt")
        assertTrue(code.contains("Modifier.align(CROP_BESIDE_ALIGNMENT).windowInsetsPadding(insets).padding(CROP_BESIDE_PADDING)"))
        assertFalse(code.contains("Alignment.TopEnd"))
        assertFalse(code.contains(".offset {"))
    }

    @Test
    fun theBannersOwnChangeKeepsItsDescription() {
        val plugin = source("plugins/villanet/VillaNetPlugin.kt")
        val before = plugin.substring(0, plugin.indexOf("    private fun bannerAction(")).trimEnd()
        assertTrue(before.endsWith("that closing the sheet doesn't cut it short and a failure is told with the server's sentence.\n     */"))
    }
}
