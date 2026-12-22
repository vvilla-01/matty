package ceo.villa.matty.plugins.villanet

// The colours of a look, worked out as Matty Plugin's server works them out (its
// server/looks_color.go, deriveLook), so that the look editor can show a choice before it is
// saved as readers will see it once it is, or the server's sentence refusing it. The server still
// decides: what it saves is what every reader is drawn.
//
// Contrast is WCAG 2.1's. A colour is moved toward readable by changing its lightness in OKLCH
// alone, keeping its hue and as much of its chroma as sRGB can show. Names and accents read at
// least 6.7:1 on black (on dark) and 5.4:1 on white (on light); everything on a row reads at
// least 4.5:1 on the row: its background, or with a picture the scrim over pure black and over
// pure white, per channel 0.7 B + 0.3 x {0, 255}, B the background (black with none). A row is
// dark when that colour's relative luminance is under 0.18.
//
// The arithmetic is StrictMath's, the same on every phone, and in the server's order.

private const val LOOK_ON_BLACK = 6.7
private const val LOOK_ON_WHITE = 5.4
private const val LOOK_ON_ROW = 4.5
internal const val LOOK_DARK_BELOW = 0.18
private const val LOOK_SCRIM = 0.7
/** What of the picture shows through the scrim: 0.3, written out as the server's constant 1 - 0.7 is. */
private const val LOOK_UNDER = 0.3
private const val LOOK_TEXT_LIGHT = "#ffffff"
private const val LOOK_TEXT_DARK = "#111114"

/** The server's sentences refusing a look that cannot be drawn readably (its server/looks.go). */
internal const val LOOK_BACKGROUND_TEXT = "No text can be read on that background. Choose a darker or a lighter background."
internal const val LOOK_BACKGROUND_PICTURE_TEXT = "No text can be read on that background over a picture. Choose a darker or a lighter background."
internal const val LOOK_NAME_TEXT = "That name colour cannot be read on that background. Choose a darker or a lighter background."

/** The colours a client draws for a look, each `#rrggbb` or null, as `GET /looks` writes them. */
internal data class LookColors(
    val name: String? = null,
    val nameOnDark: String? = null,
    val nameOnLight: String? = null,
    val background: String? = null,
    val accent: String? = null,
    val accentOnDark: String? = null,
    val accentOnLight: String? = null,
    val text: String? = null,
)

/** What the server makes of a choice: the [colors] it saves, or the [refusal] it answers with. */
internal data class DerivedLook(val colors: LookColors? = null, val refusal: String? = null)

/** A colour in sRGB, each channel from 0 to 255, not always whole. */
private class Rgb(val r: Double, val g: Double, val b: Double) {
    operator fun get(i: Int) = when (i) { 0 -> r; 1 -> g; else -> b }
}

private val BLACK = Rgb(0.0, 0.0, 0.0)
private val WHITE = Rgb(255.0, 255.0, 255.0)

private fun hexDigit(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

/** `#rrggbb`, in either case, as a colour; null for anything else. */
private fun parseLookColor(text: String?): Rgb? {
    if (text == null || text.length != 7 || text[0] != '#') return null
    val v = IntArray(3)
    for (i in 0 until 3) {
        val hi = hexDigit(text[1 + 2 * i])
        val lo = hexDigit(text[2 + 2 * i])
        if (hi < 0 || lo < 0) return null
        v[i] = hi * 16 + lo
    }
    return Rgb(v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
}

/** Rounded half away from zero, as Go's math.Round. */
private fun goRound(x: Double): Double {
    val t = if (x < 0) StrictMath.ceil(x) else StrictMath.floor(x)
    return if (StrictMath.abs(x - t) >= 0.5) t + StrictMath.signum(x) else t
}

private fun Rgb.hex(): String {
    fun channel(v: Double) = goRound(StrictMath.min(255.0, StrictMath.max(0.0, v))).toInt()
    return "#%02x%02x%02x".format(channel(r), channel(g), channel(b))
}

private fun linear(channel: Double): Double {
    val v = channel / 255
    return if (v <= 0.04045) v / 12.92 else StrictMath.pow((v + 0.055) / 1.055, 2.4)
}

private fun gamma(v: Double): Double = if (v <= 0.0031308) 12.92 * v else 1.055 * StrictMath.pow(v, 1 / 2.4) - 0.055

private fun Rgb.luminance(): Double = 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)

private fun contrast(a: Rgb, b: Rgb): Double {
    var la = a.luminance()
    var lb = b.luminance()
    if (la < lb) la = lb.also { lb = la }
    return (la + 0.05) / (lb + 0.05)
}

private fun scrimOver(surface: Rgb, under: Double): Rgb = Rgb(
    LOOK_SCRIM * surface.r + LOOK_UNDER * under,
    LOOK_SCRIM * surface.g + LOOK_UNDER * under,
    LOOK_SCRIM * surface.b + LOOK_UNDER * under,
)

/** Go's math.Hypot. */
private fun goHypot(x: Double, y: Double): Double {
    var p = StrictMath.abs(x)
    var q = StrictMath.abs(y)
    if (p < q) p = q.also { q = p }
    if (p == 0.0) return 0.0
    q /= p
    return p * StrictMath.sqrt(1 + q * q)
}

private class Oklch(val l: Double, val c: Double, val h: Double)

private fun Rgb.toOklch(): Oklch {
    val lr = linear(r)
    val lg = linear(g)
    val lb = linear(b)
    val l = StrictMath.cbrt(0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb)
    val m = StrictMath.cbrt(0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb)
    val s = StrictMath.cbrt(0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb)
    val lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
    val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
    val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
    return Oklch(lightness, goHypot(a, bb), StrictMath.atan2(bb, a))
}

private fun Oklch.linearOf(): DoubleArray {
    val a = c * StrictMath.cos(h)
    val b = c * StrictMath.sin(h)
    var l = this.l + 0.3963377774 * a + 0.2158037573 * b
    var m = this.l - 0.1055613458 * a - 0.0638541728 * b
    var s = this.l - 0.0894841775 * a - 1.2914855480 * b
    l = l * l * l
    m = m * m * m
    s = s * s * s
    return doubleArrayOf(
        +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
    )
}

private fun Oklch.inGamut(): Boolean = linearOf().all { it >= -1e-7 && it <= 1 + 1e-7 }

private fun Oklch.toRgb(): Rgb {
    var o = Oklch(StrictMath.min(1.0, StrictMath.max(0.0, l)), c, h)
    if (!o.inGamut()) {
        var low = 0.0
        var high = o.c
        repeat(24) {
            val middle = (low + high) / 2
            if (Oklch(o.l, middle, o.h).inGamut()) low = middle else high = middle
        }
        o = Oklch(o.l, low, o.h)
    }
    val v = o.linearOf().map { 255 * gamma(StrictMath.min(1.0, StrictMath.max(0.0, it))) }
    return Rgb(v[0], v[1], v[2])
}

private fun readsOn(c: Rgb, ratio: Double, surfaces: List<Rgb>): Boolean = surfaces.all { contrast(c, it) >= ratio - 1e-9 }

private class LookTarget(val surfaces: List<Rgb>, val ratio: Double, val rows: List<Rgb> = emptyList()) {
    fun met(c: Rgb) = readsOn(c, ratio, surfaces) && readsOn(c, LOOK_ON_ROW, rows)
    fun withRows(rows: List<Rgb>) = LookTarget(surfaces, ratio, rows)
}

/** The chosen colour, or the nearest lightness of it that meets [target] (lighter when [up]); null for none. */
private fun readableLightness(chosen: Rgb, chosenHex: String, up: Boolean, target: LookTarget): String? {
    if (target.met(chosen)) return chosenHex
    val start = chosen.toOklch()
    fun at(lightness: Double): Pair<Rgb, Boolean> {
        val rounded = parseLookColor(Oklch(lightness, start.c, start.h).toRgb().hex())!!
        return rounded to target.met(rounded)
    }
    val end = if (up) 1.0 else 0.0
    val steps = 50
    var before = start.l
    for (step in 1..steps) {
        val lightness = start.l + (end - start.l) * step.toDouble() / steps
        if (!at(lightness).second) {
            before = lightness
            continue
        }
        var found = lightness
        repeat(16) {
            val middle = (before + found) / 2
            if (at(middle).second) found = middle else before = middle
        }
        return at(found).first.hex()
    }
    return null
}

/** What a row's text is read on, and whether the row is dark; none for a row with no background and no picture. */
private fun rowSurfaces(background: Rgb, hasBackground: Boolean, picture: Boolean): Pair<List<Rgb>, Boolean> = when {
    picture -> listOf(scrimOver(background, 0.0), scrimOver(background, 255.0)) to (background.luminance() < LOOK_DARK_BELOW)
    hasBackground -> listOf(background) to (background.luminance() < LOOK_DARK_BELOW)
    else -> emptyList<Rgb>() to false
}

/**
 * What the server saves for [choice] on a row with a picture behind it ([picture]) or without:
 * the colours a client draws, or the server's sentence refusing it. A colour is given back as it
 * was chosen; one that is not `#rrggbb` is passed on and given no variants, as the server does.
 */
internal fun deriveLookColors(choice: LookDraft, picture: Boolean): DerivedLook {
    val chosenBackground = parseLookColor(choice.background)
    val background = chosenBackground ?: BLACK
    val (rows, dark) = rowSurfaces(background, chosenBackground != null, picture)
    var text: String? = null
    if (rows.isNotEmpty()) {
        val order = if (dark) listOf(LOOK_TEXT_LIGHT, LOOK_TEXT_DARK) else listOf(LOOK_TEXT_DARK, LOOK_TEXT_LIGHT)
        text = order.firstOrNull { readsOn(parseLookColor(it)!!, LOOK_ON_ROW, rows) }
            ?: return DerivedLook(refusal = if (picture) LOOK_BACKGROUND_PICTURE_TEXT else LOOK_BACKGROUND_TEXT)
    }
    // The variant drawn on the row is held to the row as well.
    val onDark = LookTarget(listOf(BLACK), LOOK_ON_BLACK)
    val onLight = LookTarget(listOf(WHITE), LOOK_ON_WHITE)
    val nameOnDark = if (dark) onDark.withRows(rows) else onDark
    val nameOnLight = if (dark) onLight else onLight.withRows(rows)
    var nameDark: String? = null
    var nameLight: String? = null
    parseLookColor(choice.name)?.let { name ->
        val hex = choice.name!!.lowercase()
        nameDark = readableLightness(name, hex, true, nameOnDark) ?: return DerivedLook(refusal = LOOK_NAME_TEXT)
        nameLight = readableLightness(name, hex, false, nameOnLight) ?: return DerivedLook(refusal = LOOK_NAME_TEXT)
    }
    var accentDark: String? = null
    var accentLight: String? = null
    parseLookColor(choice.accent)?.let { accent ->
        val hex = choice.accent!!.lowercase()
        accentDark = readableLightness(accent, hex, true, onDark) ?: return DerivedLook(refusal = LOOK_NAME_TEXT)
        accentLight = readableLightness(accent, hex, false, onLight) ?: return DerivedLook(refusal = LOOK_NAME_TEXT)
    }
    return DerivedLook(LookColors(
        name = choice.name?.ifEmpty { null }, nameOnDark = nameDark, nameOnLight = nameLight,
        background = choice.background?.ifEmpty { null }, accent = choice.accent?.ifEmpty { null },
        accentOnDark = accentDark, accentOnLight = accentLight, text = text,
    ))
}

/** Whether the server keeps [background] as a background over a picture. */
internal fun acceptedOverPicture(background: String): Boolean = deriveLookColors(LookDraft(background = background), picture = true).refusal == null

/** The relative luminance of `#rrggbb`, as the server works it out; null for anything else. */
internal fun lookLuminance(hex: String): Double? = parseLookColor(hex)?.luminance()

/**
 * [hex] as a background over a picture: itself when the server keeps it, or else the nearest shade
 * it keeps, moved in OKLCH lightness in steps of 0.01, darker for a dark colour (relative luminance
 * under 0.18) and lighter for a light one, keeping the hue. Null when no shade is kept.
 */
internal fun nearestOverPicture(hex: String): String? {
    val chosen = parseLookColor(hex) ?: return null
    if (acceptedOverPicture(hex)) return hex
    val start = chosen.toOklch()
    val down = chosen.luminance() < LOOK_DARK_BELOW
    for (step in 1..100) {
        val lightness = start.l + (if (down) -0.01 else 0.01) * step
        if (lightness < 0 || lightness > 1) break
        val shade = Oklch(lightness, start.c, start.h).toRgb().hex()
        if (acceptedOverPicture(shade)) return shade
    }
    return null
}
