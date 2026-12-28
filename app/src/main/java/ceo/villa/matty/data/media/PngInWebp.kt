package ceo.villa.matty.data.media

import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Whether the PNG in [src] can be written as a lossless WebP with nothing of it lost, as far as its
 * chunks say: a still of at most 8 bits a channel, no larger than [PhotoPlans] allows, without the
 * marks of an HDR picture, and with no colour profile that Android only comes near to. What colours
 * the phone really read it in is looked at once it has been ([OutgoingMedia]). False for one that
 * can't be followed.
 */
internal fun pngInWebp(src: Source): Boolean = try {
    val c = Cursor(src)
    c.skip(8 + 8)
    val width = c.u32be()
    val height = c.u32be()
    val depth = c.u8()
    c.skip(4 + 4)
    var keeps = depth <= 8 && maxOf(width, height) <= PhotoPlans.WEBP_MAX_SIDE && width * height <= PhotoPlans.LOSSLESS_MAX_PIXELS
    while (keeps) {
        val length = c.u32be()
        val type = String(c.bytes(4), Charsets.ISO_8859_1)
        when (type) {
            "IDAT", "IEND" -> break
            // It moves, or it is an HDR picture: a WebP can't say either the way this does.
            "acTL", "cICP", "mDCV", "cLLI" -> keeps = false
            "iCCP" -> keeps = length <= MAX_PROFILE && plainProfile(c.bytes(length.toInt()))
            else -> c.skip(length)
        }
        if (keeps) c.skip(4)
    }
    keeps
} catch (e: NotFollowed) {
    false
}

/** A longer profile than any screen's or camera's: those are a few kilobytes, a printer's megabytes. */
private const val MAX_PROFILE = 256L * 1024
private const val PROFILE_HEAD = 4 * 1024

/**
 * Whether the profile in this iCCP chunk's [data] is one of three colours and their curves, which
 * Android follows exactly. One made of tables ("A2B0" and the like) it replaces with a near one.
 */
private fun plainProfile(data: ByteArray): Boolean {
    // Its name, a zero, how it is packed (0, the only way there is), then the profile itself.
    val name = data.indexOf(0)
    if (name < 0 || name + 2 >= data.size || data[name + 1].toInt() != 0) return false
    val head = ByteArray(PROFILE_HEAD)
    val inflater = Inflater()
    val n = try {
        inflater.setInput(data, name + 2, data.size - name - 2)
        var got = 0
        while (got < head.size) { val read = inflater.inflate(head, got, head.size - got); if (read <= 0) break; got += read }
        got
    } catch (e: DataFormatException) {
        return false
    } finally {
        inflater.end()
    }
    // 128 bytes of header, how many tags there are, and 12 bytes for each, starting with its name.
    if (n < 132) return false
    val tags = Cursor(ArraySource(head.copyOf(n)), 128).u32be()
    if (tags > 64 || 132 + tags * 12 > n) return false
    return (0 until tags.toInt()).none { String(head, 132 + it * 12, 3, Charsets.ISO_8859_1) == "A2B" }
}
