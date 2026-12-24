package ceo.villa.matty.data.api

/** How many lists and objects may stand in one another in what a server sends. Mattermost's own answers use about ten. */
internal const val DEEPEST_JSON = 64

/**
 * [text] with every list and object that stands deeper than [DEEPEST_JSON] others left out as null.
 * [text] itself when nothing is that deep, which one look over it says.
 */
internal fun shallowJson(text: String): String {
    var out: StringBuilder? = null
    // How much of [text] is in [out]: everything before here.
    var copied = 0
    var depth = 0
    var cutFrom = -1
    var i = 0
    while (i < text.length) {
        when (text[i]) {
            '"' -> {
                i++
                while (i < text.length && text[i] != '"') i += if (text[i] == '\\') 2 else 1
            }
            '[', '{' -> if (++depth == DEEPEST_JSON + 1) cutFrom = i
            ']', '}' -> if (depth-- == DEEPEST_JSON + 1) {
                out = (out ?: StringBuilder(text.length)).append(text, copied, cutFrom).append("null")
                copied = i + 1
            }
        }
        i++
    }
    // Never closed: not JSON, and what is wrong with it must not be found by going into it.
    if (depth > DEEPEST_JSON) return (out ?: StringBuilder()).append(text, copied, cutFrom).toString()
    return out?.append(text, copied, text.length)?.toString() ?: text
}
