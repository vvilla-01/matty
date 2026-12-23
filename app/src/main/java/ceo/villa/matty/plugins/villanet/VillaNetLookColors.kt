package ceo.villa.matty.plugins.villanet

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// The colours of a look, worked out as Matty Plugin's server works them out (its
// server/looks_color.go, deriveLook), so that the look editor can show a choice before it is
// saved as readers will see it once it is. The server still decides: what it saves is what every
// reader is drawn.
//
// Contrast is WCAG 2.1's. A colour is moved toward readable by changing its lightness in OKLCH
// alone, keeping its hue and as much of its chroma as sRGB can show. Names and accents read at
// least 6.7:1 on black (on dark) and 5.4:1 on white (on light); everything on a row reads at
// least 4.5:1 on the row: its background, or with a picture the scrim over pure black and over
// pure white, per channel 0.7 B + 0.3 x {0, 255}, B the background (black with none). A row is
// dark when that colour's relative luminance is under 0.18. A background in the middle, where
// neither white nor near black reads, is moved toward black or white, whichever is nearer, until
// one does ([readableBackground]). A plugin before 4.11.1 refuses such a background instead
// ([savedReadably], [sentOverReadable]).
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

/** The code of a plugin before 4.11.1 refusing a background that no text can be read on. */
internal const val BAD_LOOK = "bad_look"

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
    /** The background as chosen, when [background] is a shade moved from it. */
    val chosenBackground: String? = null,
)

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

/** The chosen colour, or the nearest lightness of it that meets [target] (lighter when [up]); the last step is white or black, which reads wherever this is asked. */
private fun readableLightness(chosen: Rgb, chosenHex: String, up: Boolean, target: LookTarget): String {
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
    return at(end).first.hex()
}

/** What a row's text is read on: the background, or with a picture its scrim over black and over white. */
private fun rowSurfaces(background: Rgb, picture: Boolean): List<Rgb> =
    if (picture) listOf(scrimOver(background, 0.0), scrimOver(background, 255.0)) else listOf(background)

/** One way to carry words on a row: near black on a light surface or white on a dark one, and the colour a background is moved toward for it. */
private enum class RowSide(val text: String, val toward: Rgb) { LIGHT(LOOK_TEXT_DARK, WHITE), DARK(LOOK_TEXT_LIGHT, BLACK) }

/**
 * The background a row is drawn with for the one [chosen], and the text on it, as the server works
 * them out: the one chosen when white or near black reads there (the row's own side first), or the
 * nearest shade where one does: toward black until white reads on a dark surface, or toward white
 * until near black reads on a light one, whichever is fewer whole hundredths of the way, the same
 * for every channel (the row's own side when they are as many). Black and white always read.
 */
private fun readableBackground(chosen: Rgb, picture: Boolean): Pair<Rgb, String> {
    val sides = if (chosen.luminance() < LOOK_DARK_BELOW) listOf(RowSide.DARK, RowSide.LIGHT) else listOf(RowSide.LIGHT, RowSide.DARK)
    fun reads(text: String, on: Rgb) = readsOn(parseLookColor(text)!!, LOOK_ON_ROW, rowSurfaces(on, picture))
    for (side in sides) if (reads(side.text, chosen)) return chosen to side.text
    for (step in 1 until 100) {
        for (side in sides) {
            fun moved(i: Int) = StrictMath.floor((chosen[i] * (100 - step) + side.toward[i] * step + 50) / 100)
            val background = Rgb(moved(0), moved(1), moved(2))
            if ((background.luminance() < LOOK_DARK_BELOW) == (side == RowSide.DARK) && reads(side.text, background)) return background to side.text
        }
    }
    return sides[0].toward to sides[0].text
}

/**
 * What the server saves for [choice] on a row with a picture behind it ([picture]) or without:
 * the colours a client draws. A colour is given back as it was chosen, but a background that had
 * to be moved; one that is not `#rrggbb` is passed on and given no variants, as the server does.
 */
internal fun deriveLookColors(choice: LookDraft, picture: Boolean): LookColors {
    val onDark = LookTarget(listOf(BLACK), LOOK_ON_BLACK)
    val onLight = LookTarget(listOf(WHITE), LOOK_ON_WHITE)
    var nameOnDark = onDark
    var nameOnLight = onLight
    var background = choice.background?.ifEmpty { null }
    var chosenBackground: String? = null
    var text: String? = null
    val chosen = parseLookColor(background)
    if (chosen != null || picture) {
        val (drawn, words) = readableBackground(chosen ?: BLACK, picture)
        text = words
        if (chosen != null && drawn !== chosen) {
            chosenBackground = background
            background = drawn.hex()
        }
        // The variant drawn on the row is held to the row as well.
        val rows = rowSurfaces(drawn, picture)
        if (drawn.luminance() < LOOK_DARK_BELOW) nameOnDark = onDark.withRows(rows) else nameOnLight = onLight.withRows(rows)
    }
    val name = parseLookColor(choice.name)
    val accent = parseLookColor(choice.accent)
    return LookColors(
        name = choice.name?.ifEmpty { null },
        nameOnDark = name?.let { readableLightness(it, choice.name!!.lowercase(), true, nameOnDark) },
        nameOnLight = name?.let { readableLightness(it, choice.name!!.lowercase(), false, nameOnLight) },
        background = background, chosenBackground = chosenBackground,
        accent = choice.accent?.ifEmpty { null },
        accentOnDark = accent?.let { readableLightness(it, choice.accent!!.lowercase(), true, onDark) },
        accentOnLight = accent?.let { readableLightness(it, choice.accent!!.lowercase(), false, onLight) },
        text = text,
    )
}

/** [hex] as it is drawn behind a name with a picture there ([picture]) or without: itself, or the shade it is moved to. */
internal fun drawnBackground(hex: String, picture: Boolean): String = deriveLookColors(LookDraft(background = hex), picture).background ?: hex

/** The relative luminance of `#rrggbb`, as the server works it out; null for anything else. */
internal fun lookLuminance(hex: String): Double? = parseLookColor(hex)?.luminance()

/**
 * Saves a look through [save], given the background to send: the one [chosen], for a row with a
 * picture behind the name ([picture]) or without. A plugin before 4.11.1 refuses one that no text
 * can be read on ([BAD_LOOK]), and is then sent the shade it is drawn in here, which is the one a
 * newer plugin draws. It may hold a picture that the app's copy of the looks doesn't show, so the
 * last one sent is the shade for a row with a picture, which reads without one too. Any other
 * refusal is passed on.
 */
internal suspend fun <T> savedReadably(chosen: String?, picture: Boolean, save: suspend (String?) -> T): T {
    val tries = if (chosen == null) listOf(null) else listOf(chosen, drawnBackground(chosen, picture), drawnBackground(chosen, picture = true)).distinct()
    for (background in tries.dropLast(1)) {
        try {
            return save(background)
        } catch (e: VillaNetException) {
            if (e.code != BAD_LOOK) throw e
        }
    }
    return save(tries.last())
}

/**
 * Sends the picture behind the reader's name through [send]. A plugin before 4.11.1 refuses it
 * ([BAD_LOOK]) when the background it has saved for them ([saved]) carries no text over every
 * picture: then that background is saved in the shade it is drawn in here ([save]), as a newer
 * plugin draws it, and the picture goes again. Should that fail for another reason, there is no
 * picture, and the background is saved again as it was.
 */
internal suspend fun sentOverReadable(saved: suspend () -> String?, save: suspend (String) -> Unit, send: suspend () -> Unit) {
    try {
        return send()
    } catch (e: VillaNetException) {
        if (e.code != BAD_LOOK) throw e
        val background = saved() ?: throw e
        val drawn = drawnBackground(background, picture = true)
        if (drawn == background) throw e
        save(drawn)
        try {
            send()
        } catch (again: Exception) {
            // Refused by the plugin if the picture did arrive, which is right: it needs the shade.
            withContext(NonCancellable) { runCatching { save(background) } }
            throw again
        }
    }
}
