package ceo.villa.matty.plugins.villanet

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** In `can` of `GET /access`: the reader may upvote clips. */
const val CAN_VOTE = "vote"

/** In `can` of `GET /access`: the reader may join plans. */
const val CAN_JOIN = "join"

/** In `can` of `GET /access` (4.8.0): the reader may choose the awards beside their name. */
const val CAN_AWARDS = "awards"

/**
 * Whether the reader [access] describes may do [what] ([CAN_VOTE], [CAN_JOIN], [CAN_AWARDS]): a linked reader
 * may do all of it; a reader let in only what the server's `can` names (none, for a reader let in
 * by the list or by a plugin that doesn't send it); anybody else nothing.
 */
internal fun mayDo(access: VnAccess?, what: String): Boolean =
    access != null && (access.linked || (access.access == "letIn" && what in access.can))

/**
 * The line under the plugin's name in the More menu: who the reader is to the plugin. A reader
 * let in because the server lets every member in is a Member; one let in by the list watches only.
 */
internal fun accessLine(access: VnAccess, username: String?): String = when (access.access) {
    "linked" -> username?.let { "Logged in as @$it" } ?: "Linked"
    "letIn" -> if (access.everybody) "Member" else "Watch only"
    "locked" -> "Locked"
    else -> "Not connected"
}

/**
 * Whether the More menu offers Link my stream: to every reader let in (by the list or because the
 * server lets every member in), who never sees the lock screen's form. A linked reader has
 * Unlink, and a locked one the lock screen.
 */
internal fun linkOffered(access: VnAccess?): Boolean = access?.access == "letIn"

/**
 * The address streaming software publishes to, for the More menu: while the server sends one, to
 * a reader who may watch, and only an https address with nothing after its path. Null otherwise.
 */
internal fun whipShown(access: VnAccess?): String? {
    if (access == null || !access.canWatch) return null
    val address = access.whip.trim()
    val url = address.toHttpUrlOrNull() ?: return null
    return address.takeIf { url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null }
}
