package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.runCatchingCancellable

/** The first plugin version that can note when people were last on: before it, `lastSeen` and `/people/seen` don't exist. */
const val LAST_SEEN_SINCE = "4.6.0"

/** Whether the server [access] describes answers `GET /people/seen`: 4.6.0 or newer, with its admin's setting on. */
fun lastSeenOffered(access: VnAccess?): Boolean =
    access != null && access.lastSeen && access.version.isNotBlank() && !olderThan(access.version, LAST_SEEN_SINCE)

/**
 * When the plugin last saw [userId] connected, asked with [ask] only while [access] offers it: the
 * time in ms (0 for never), or null for a refusal, no answer, or an answer about somebody else.
 * A null leaves the profile's line as Mattermost alone has it.
 */
internal suspend fun lastSeenAnswer(access: VnAccess?, userId: String, ask: suspend (String) -> VnSeen): Long? {
    if (!lastSeenOffered(access)) return null
    val seen = runCatchingCancellable { ask(userId) }.getOrNull() ?: return null
    return seen.seen.takeIf { seen.id == userId && it >= 0 }
}
