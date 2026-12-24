package ceo.villa.matty.data.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The most characters that may stand where an address names its site: the name itself has at most 253, and a port may follow it. */
internal const val LONGEST_SITE = 300

/**
 * This text as an http or https address, or null when it isn't one.
 *
 * Every address Matty reads is read here, whoever wrote it. What stands in the site's place has a
 * greatest length ([LONGEST_SITE]), and what is longer is not read as an address.
 */
internal fun String.toWebUrlOrNull(): HttpUrl? {
    var from = indexOf(':') + 1
    while (from < length && (this[from] == '/' || this[from] == '\\')) from++
    val end = indexOfAny(SITE_ENDS, from).let { if (it < 0) length else it }
    return if (end - from > LONGEST_SITE) null else toHttpUrlOrNull()
}

private val SITE_ENDS = charArrayOf('/', '\\', '?', '#')
