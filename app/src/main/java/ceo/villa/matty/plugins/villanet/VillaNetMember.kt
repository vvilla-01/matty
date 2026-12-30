package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.net.toWebUrlOrNull

/**
 * The reader's access as [now] gives it, with what a link's answer doesn't say as it was learnt
 * [before]: which plugin it is, and what only an answer that names its version says.
 */
internal fun accessAfter(before: VnAccess?, now: VnAccess): VnAccess {
    val whole = now.version.isNotEmpty()
    return now.copy(
        contract = if (now.contract == 0) before?.contract ?: 0 else now.contract,
        version = now.version.ifEmpty { before?.version.orEmpty() },
        name = now.name.ifBlank { before?.name.orEmpty() },
        release = now.release ?: before?.release,
        app = now.app ?: before?.app,
        // Whether a newer one is out, whether it keeps copies of pictures, whether it asks Giphy for the GIF picker.
        update = if (whole) now.update else before?.update,
        pictures = if (whole) now.pictures else before?.pictures,
        gifSearch = if (whole) now.gifSearch else before?.gifSearch == true,
        // The address to stream to, which is for a reader who may watch.
        whip = if (whole || !now.canWatch) now.whip else before?.whip.orEmpty(),
    )
}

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
 * Whether **Set up streaming** stands beside a place for a bearer token: only while the server says
 * that this reader may have it make them one, on the lock screen as well as in Link my stream.
 */
internal fun setUpOffered(access: VnAccess?): Boolean = access != null && !access.linked && access.publishKey?.canMake == true

/** Whether the reader's bearer token was made here, so that it can be shown, copied and replaced. */
internal fun tokenMadeHere(access: VnAccess?): Boolean = access?.linked == true && access.publishKey?.made == true

/** Whether that token is another one than the reader was last shown, which they are told until they have seen it. */
internal fun tokenReplaced(access: VnAccess?): Boolean = tokenMadeHere(access) && access?.publishKey?.replaced == true

/**
 * What to say of a new token the reader hasn't seen yet, on the Live tab and beside the token; null for
 * nothing. [unseen]: what this app itself knows of one the server counts as seen already ([MyStreamFeature.unseen]).
 */
internal fun tokenNews(access: VnAccess?, unseen: String?): String? =
    if (!tokenMadeHere(access)) null else unseen ?: TOKEN_REPLACED.takeIf { tokenReplaced(access) }

/**
 * Whether a refusal with [code] says that what was offered about a bearer token made here no longer
 * stands, so that the reader's access is worth reading again. The others ("busy", "unreachable",
 * "gone") say nothing against it.
 */
internal fun offerOver(code: String): Boolean = code in setOf("off", "blocked", "guest", "linked", "not_made")

/**
 * The address streaming software publishes to, for the More menu: while the server sends one, to
 * a reader who may watch, and only an https address with nothing after its path. Null otherwise.
 */
internal fun whipShown(access: VnAccess?): String? {
    if (access == null || !access.canWatch) return null
    val address = access.whip.trim()
    val url = address.toWebUrlOrNull() ?: return null
    return address.takeIf { url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null }
}
