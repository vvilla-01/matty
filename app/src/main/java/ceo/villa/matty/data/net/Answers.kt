package ceo.villa.matty.data.net

import okhttp3.Response
import java.io.IOException

/**
 * The most of an answer that is read into memory, unzipped. The longest that Mattermost gives are
 * every channel of a team a person is in, with how far they are in each (about 1 KB a channel),
 * and up to a thousand messages written since the last look: a few MB on a large server.
 */
internal const val ANSWER_MOST_BYTES = 32L * 1024 * 1024

/** The most of a refusal that is read: it is a sentence or two, or the page of something in front of the server. */
internal const val REFUSAL_MOST_BYTES = 1024L * 1024

/**
 * The text of this answer, read into memory whole. One that is longer than [most] bytes is a
 * request that failed, like one cut short. A refusal is read as far as [REFUSAL_MOST_BYTES] and
 * stays the refusal it is, however long.
 */
@Throws(IOException::class)
internal fun Response.text(most: Long = ANSWER_MOST_BYTES): String {
    if (!isSuccessful) return peekBody(REFUSAL_MOST_BYTES).string()
    if (body.source().request(most + 1)) throw IOException("The answer is larger than it can be")
    return body.string()
}
