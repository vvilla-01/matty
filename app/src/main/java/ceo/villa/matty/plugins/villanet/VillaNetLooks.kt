package ceo.villa.matty.plugins.villanet

import androidx.compose.ui.graphics.Color
import ceo.villa.matty.plugins.PersonLook
import ceo.villa.matty.plugins.isDarkSurface
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

// Profile looks (Matty Plugin 4.8.0): the colour somebody's name is drawn in, a background colour
// behind it in the member list, an accent for their profile, and a picture behind their name,
// blurred under a scrim. The server makes every colour readable; the app draws what it is given.

/** The picture behind a name: six wide by one high, a still sent as a JPEG of at most 600 by 100, a GIF of at most 1 MB with its part. */
internal const val ROW_ASPECT = 6.0

internal const val ROW_GIF_TOO_LARGE = "That GIF is larger than 1 MB, the most a picture behind your name can be."

/** The row's shape, as VillaNET keeps it: a part from 5 to 7.5 times as wide as it is high. */
internal val ROW_SHAPE = PictureShape(
    ROW_ASPECT, 600, 100, 16,
    5, 1, 15, 2, 1L shl 20, ROW_GIF_TOO_LARGE, png = false,
)

/** `#rrggbb` as a colour; null for anything else. */
internal fun lookColor(hex: String?): Color? {
    val h = hex?.trim() ?: return null
    if (h.length != 7 || h[0] != '#') return null
    val v = h.substring(1).toLongOrNull(16) ?: return null
    return Color(0xFF000000 or v)
}

/** A colour as the contract writes one: `#rrggbb`, lower case. */
internal fun lookHex(color: Color): String {
    fun part(f: Float) = (f.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return "#%02x%02x%02x".format(part(color.red), part(color.green), part(color.blue))
}

/** Somebody's look from `GET /looks`, as the app draws it; colours it can't read are left out. Null when nothing is left. */
internal fun personLookOf(l: VnLook): PersonLook? {
    val look = PersonLook(
        name = lookColor(l.name), nameOnDark = lookColor(l.nameOnDark), nameOnLight = lookColor(l.nameOnLight),
        background = lookColor(l.background), accent = lookColor(l.accent),
        accentOnDark = lookColor(l.accentOnDark), accentOnLight = lookColor(l.accentOnLight),
        text = lookColor(l.text), picture = l.picture?.v?.isNotEmpty() == true,
    )
    return look.takeIf { it != PersonLook() }
}

/** Everybody's look from `GET /looks`, by user id. */
internal fun personLooksOf(looks: VnLooks?): Map<String, PersonLook>? =
    looks?.people?.mapNotNull { (id, l) -> personLookOf(l)?.let { id to it } }?.toMap()

/** What somebody chooses in the look editor: each colour `#rrggbb`, or null for none. */
internal data class LookDraft(val name: String? = null, val background: String? = null, val accent: String? = null)

/** The choice a saved look was made from (the colours as chosen, not as drawn). */
internal fun draftOf(l: VnLook?): LookDraft = LookDraft(l?.name, l?.background, l?.accent)

/** The body of `PUT /me/look` for [d]: every colour named, null clearing one not chosen. */
internal fun lookBody(d: LookDraft): String = buildJsonObject {
    put("name", d.name?.let { JsonPrimitive(it) } ?: JsonNull)
    put("background", d.background?.let { JsonPrimitive(it) } ?: JsonNull)
    put("accent", d.accent?.let { JsonPrimitive(it) } ?: JsonNull)
}.toString()

/**
 * The look the editor's preview shows for [draft]: the server's own colours while it is what was
 * saved ([saved]); a choice not yet saved shows the colours the server will save for it
 * ([deriveLookColors]). One the server would refuse shows its colours as chosen, with the words
 * white or near black by the surface rule, and [previewRefusal] gives the server's sentence.
 * [picture]: whether the row has a picture behind it.
 */
internal fun previewLook(draft: LookDraft, saved: VnLook?, picture: Boolean): PersonLook? {
    if (saved != null && draftOf(saved) == draft) {
        val drawn = personLookOf(saved)
        return when {
            drawn != null -> drawn.copy(picture = picture)
            picture -> PersonLook(picture = true, text = Color.White)
            else -> null
        }
    }
    deriveLookColors(draft, picture).colors?.let { d ->
        val look = VnLook(d.name, d.nameOnDark, d.nameOnLight, d.background, d.accent, d.accentOnDark, d.accentOnLight, d.text)
        return personLookOf(look)?.copy(picture = picture)
    }
    val name = lookColor(draft.name)
    val background = lookColor(draft.background)
    val accent = lookColor(draft.accent)
    if (name == null && background == null && accent == null && !picture) return null
    val surfaced = background != null || picture
    val text = if (surfaced) (if (isDarkSurface(background ?: Color.Black)) Color.White else Color(0xFF111114)) else null
    return PersonLook(name, name, name, background, accent, accent, accent, text, picture)
}

/**
 * The look the crop screen shows for the picture behind the reader's name: the look being edited
 * ([editing], while the editor is open) or else the saved one ([saved]), in the colours the server
 * saves for it once the picture is used ([deriveLookColors] with a picture). Its background is the
 * scrim's colour, black with none.
 */
internal fun rowCropLook(saved: VnLook?, editing: LookDraft?): PersonLook? =
    previewLook(editing ?: draftOf(saved), null, picture = true)

/** The server's sentence refusing [draft] on Save, while it is not what was saved ([saved]); null when it would keep it. */
internal fun previewRefusal(draft: LookDraft, saved: VnLook?, picture: Boolean): String? =
    if (saved != null && draftOf(saved) == draft) null else deriveLookColors(draft, picture).refusal

/**
 * The colour of the scrim over the picture behind a name: the background of the look being edited
 * ([draft]) while there is one in the editor, or else the saved one ([saved]); black for none.
 */
internal fun nameScrimColor(saved: VnLook?, draft: LookDraft?): Color =
    lookColor(if (draft != null) draft.background else saved?.background) ?: Color.Black

/**
 * Whether a GIF behind a name moves: while its row is on screen ([onScreen]: composed in the
 * list), Matty is in front ([inFront]), and the reader has not asked them to hold still
 * ([holdStill], Settings, Appearance).
 */
internal fun namePicturePlays(onScreen: Boolean, inFront: Boolean, holdStill: Boolean): Boolean = onScreen && inFront && !holdStill

/** The swatches the look editor offers: the colorful names' palettes, the light colours first, then the dark. */
internal val LOOK_SWATCHES: List<Color> =
    (ceo.villa.matty.data.repo.NamePalette.dark.toList() + ceo.villa.matty.data.repo.NamePalette.light.toList()).map { Color(it) }

/**
 * The swatches for a background over a picture: each one the server keeps there as it is, and each
 * one it refuses as its nearest shade it keeps ([nearestOverPicture]), so all 40 hues stay.
 */
internal val LOOK_SWATCHES_OVER_PICTURE: List<Color> by lazy {
    LOOK_SWATCHES.map { swatch -> nearestOverPicture(lookHex(swatch))?.let { lookColor(it) } ?: swatch }
}

/** The swatches the look editor offers for [part]: for a background with a picture behind the name, those the server keeps there. */
internal fun lookSwatches(part: LookPart, picture: Boolean): List<Color> =
    if (part == LookPart.Background && picture) LOOK_SWATCHES_OVER_PICTURE else LOOK_SWATCHES

/** A colour of [hue] (0 to 360) and [lightness] (0 to 1) at a fixed, clear saturation: the editor's sliders. */
internal fun hueColor(hue: Float, lightness: Float, saturation: Float = 0.75f): Color =
    Color.hsl(hue.coerceIn(0f, 360f), saturation, lightness.coerceIn(0f, 1f))

/** The hue of [color], 0 to 360 (0 for a grey): where the editor's hue slider starts. */
internal fun hueOf(color: Color): Float {
    val r = color.red; val g = color.green; val b = color.blue
    val max = maxOf(r, g, b); val min = minOf(r, g, b)
    val d = max - min
    if (d <= 0f) return 0f
    val h = when (max) {
        r -> ((g - b) / d).let { if (it < 0) it + 6f else it }
        g -> (b - r) / d + 2f
        else -> (r - g) / d + 4f
    }
    return (h * 60f).coerceIn(0f, 360f)
}

/** The lightness of [color] as HSL has it, 0 to 1: where the editor's lightness slider starts. */
internal fun lightnessOf(color: Color): Float = (maxOf(color.red, color.green, color.blue) + minOf(color.red, color.green, color.blue)) / 2f

/**
 * What TalkBack says for a swatch of the look editor: a plain name from its hue and lightness, and
 * its place among the swatches, since several share a name: "Dark green, 27 of 40". [place] counts
 * from 1.
 */
internal fun swatchName(color: Color, place: Int, count: Int): String {
    val r = color.red; val g = color.green; val b = color.blue
    val max = maxOf(r, g, b); val min = minOf(r, g, b)
    val light = (max + min) / 2f
    val d = max - min
    val saturation = if (d <= 0f) 0f else d / (1f - kotlin.math.abs(2f * light - 1f))
    val hue = hueOf(color)
    val base = when {
        saturation < 0.15f -> "grey"
        hue < 15f || hue >= 345f -> "red"
        hue < 40f -> "orange"
        hue < 70f -> "yellow"
        hue < 160f -> "green"
        hue < 195f -> "teal"
        hue < 255f -> "blue"
        hue < 290f -> "purple"
        else -> "pink"
    }
    val name = when {
        light > 0.6f -> "Light $base"
        light < 0.35f -> "Dark $base"
        else -> base.replaceFirstChar { it.uppercase() }
    }
    return "$name, $place of $count"
}

/** What the look editor's three colours are called, in its order. */
internal enum class LookPart(val label: String) { Name("Name color"), Background("Background"), Accent("Profile accent") }

internal fun LookDraft.get(part: LookPart): String? = when (part) {
    LookPart.Name -> name
    LookPart.Background -> background
    LookPart.Accent -> accent
}

internal fun LookDraft.with(part: LookPart, hex: String?): LookDraft = when (part) {
    LookPart.Name -> copy(name = hex)
    LookPart.Background -> copy(background = hex)
    LookPart.Accent -> copy(accent = hex)
}
