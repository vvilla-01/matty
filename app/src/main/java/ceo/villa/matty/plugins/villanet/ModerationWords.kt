package ceo.villa.matty.plugins.villanet

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

// What the pages about people say and decide, for system admins, without anything drawn. What takes
// something away from somebody asks first, in words that say what happens to them.

/** A question before something is done: its [title], what will happen ([body]), and the button that does it. [destructive]: it takes something away. */
internal data class AskWords(val title: String, val body: String, val confirm: String, val destructive: Boolean = true)

// ---- names and dates ------------------------------------------------------------------------------

/** What to call somebody: their name, else their username, else their id, so that no sentence has a hole in it. */
internal fun personCalled(name: String, username: String, userId: String): String =
    name.trim().ifEmpty { username.trim().let { if (it.isEmpty()) "" else "@$it" } }.ifEmpty { userId }

/** The day of [at], "3 Oct 2026" as the phone writes dates; null when it isn't known. */
internal fun dayWords(at: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String? =
    if (at <= 0) null else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).withZone(zone).format(Instant.ofEpochMilli(at))

/** A moment written as RFC 3339, in milliseconds; 0 when it can't be read. */
internal fun momentOf(text: String): Long = runCatching { OffsetDateTime.parse(text.trim()).toInstant().toEpochMilli() }.getOrDefault(0L)

/** The rows of [list] about whom [query] says something, by any of the words [wordsOf] gives for one. */
internal fun <T> matching(list: List<T>, query: String, wordsOf: (T) -> List<String>): List<T> {
    val q = query.trim().removePrefix("@").trim()
    return if (q.isEmpty()) list else list.filter { row -> wordsOf(row).any { it.contains(q, ignoreCase = true) } }
}

/** Whether a list of [size] rows has its search box. One with something typed in it stays however short the list gets: without it the words would go on hiding rows. */
internal fun searchShown(size: Int, query: String): Boolean = size >= SEARCH_FROM || query.isNotBlank()

// ---- who may watch --------------------------------------------------------------------------------

/** How many people are on the list, and how many fit once it is nearly full. */
internal fun letInHead(list: VnLetInList): String = when {
    list.people.isEmpty() -> "Nobody is let in"
    list.max > 0 && list.people.size >= list.max * 9 / 10 -> "${counted(list.people.size.toLong(), "person", "people")} let in, of ${list.max} at most"
    else -> "${counted(list.people.size.toLong(), "person", "people")} let in"
}

/** Under somebody on the list: their username, what became of their account, and since when and by whom. */
internal fun letInLine(p: VnLetInPerson, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
    personFacts(p, letInSince(p, zone, locale).replaceFirstChar { it.lowercase() })

/** The username of [p] where their name stands over it, what became of their account, and [since]. */
private fun personFacts(p: VnLetInPerson, since: String): String = listOfNotNull(
    p.username.trim().takeIf { it.isNotEmpty() && p.name.isNotBlank() }?.let { "@$it" },
    when (p.state) { LET_IN_DEACTIVATED -> "account deactivated"; LET_IN_GONE -> "account deleted"; else -> null },
    since.takeIf { it.isNotEmpty() },
).joinToString(" · ").replaceFirstChar { it.uppercase() }

/** "Let in since 3 Oct 2026 by @ann", as far as it is known. */
internal fun letInSince(p: VnLetInPerson, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String = listOfNotNull(
    "Let in",
    dayWords(p.at, zone, locale)?.let { "since $it" },
    p.byUsername.trim().takeIf { it.isNotEmpty() }?.let { "by @$it" },
).joinToString(" ")

internal fun letInDone(username: String, answer: VnLetInAdded): String =
    (if (answer.added) "@$username can now watch." else "@$username is already let in.") +
        if (answer.linked) " They have linked a stream, so this only matters if they unlink." else ""

/** [everybody]: Let everybody in is on, so somebody who is a member stays able to watch; null when that isn't known. */
internal fun takeOffWords(who: String, everybody: Boolean?): AskWords = AskWords(
    "Take $who off the list?",
    when (everybody) {
        true -> "While everybody is let in, a member can still watch. A guest needs their own bearer token from then on."
        false -> "They can no longer watch without a bearer token of their own."
        null -> "They can no longer watch without a bearer token of their own, unless this server lets every member in."
    },
    "Take off",
)

internal fun takenOffWords(who: String): String = "$who is off the list."

/** [makes]: this server makes people's bearer tokens, which somebody unlinked can't have again until an admin allows it. */
internal fun unlinkWords(who: String, makes: Boolean = false): AskWords = AskWords(
    "Unlink the stream of $who?",
    if (makes) "Their stream stops counting as theirs at once, and a bearer token that this server looks after stops working. They can't set up streaming again until you allow it. A token set up by hand still works on Broadcast Box until you remove it there."
    else "Their stream stops counting as theirs at once. They can link it again with their bearer token, unless you revoke it in Broadcast Box too.",
    "Unlink",
)

/** What unlinking did, and what it leaves them. [product]: what this server calls the plugin. */
internal fun unlinkedWords(who: String, answer: VnUnlinkedPerson, product: String): String = when {
    !answer.wasLinked -> "$who had no linked stream."
    answer.member -> "Unlinked. $who can still watch, as every member can."
    answer.letIn -> "Unlinked. $who is still let in to watch."
    else -> "Unlinked. $product is locked for $who."
} + when {
    !answer.blocked -> ""
    !answer.wasLinked -> " They can't set up streaming until you allow it."
    answer.made && answer.replaced -> " Their bearer token no longer works, and they can't set up streaming again until you allow it."
    answer.made -> " Their bearer token stops working once Broadcast Box answers, and they can't set up streaming again until you allow it."
    else -> " They can't set up streaming until you allow it. Their own bearer token still works on Broadcast Box, so remove it there."
}

/** Over the people an admin unlinked, on a server that makes bearer tokens. */
internal const val NO_SET_UP = "Can't set up streaming"
internal const val ALLOW_AGAIN = "Allow again"

/** What a screen reader says for that button, which stands once beside each of them. */
internal fun allowAgainWords(who: String): String = "Allow $who to set up streaming again"

/** Under one of them: their username, what became of their account, and who unlinked them and when. */
internal fun keptFromSetUpLine(p: VnLetInPerson, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
    val by = p.byUsername.trim().takeIf { it.isNotEmpty() }?.let { "by @$it" }
    val day = dayWords(p.at, zone, locale)
    return personFacts(p, if (by != null && day != null) "unlinked $by, $day" else listOfNotNull("unlinked", by, day).joinToString(" "))
}

internal fun allowedSetUpWords(who: String): String = "$who can set up streaming again."

// ---- everybody's streams and bearer tokens ---------------------------------------------------------

/** Over everybody who has a stream, on a server that makes bearer tokens. [product]: what this server calls the plugin. */
internal const val STREAMS_HEAD = "Streams and bearer tokens"
internal fun streamsHint(product: String): String =
    "$product looks after the bearer tokens it makes: their owners can look at them, and get another one when their password changes. A stream you set up by hand can be taken over. It keeps its name, its hours and the token it has, so nobody has to change anything in OBS."

internal const val TAKE_OVER = "Take over their stream"
internal const val RESET_TOKEN = "Reset their bearer token"
internal const val RESET_TOKEN_HINT = "They get a new one, and the old one stops working"
internal fun takeAllLabel(count: Int): String = "Take over all $count"
internal fun takeOverHint(product: String): String = "$product looks after its bearer token from then on"

/** The stream of [p], and who looks after its token. */
internal fun streamFacts(p: VnStreamPerson, product: String): String =
    listOfNotNull(p.streamKey.takeIf { it.isNotBlank() }, if (p.made) "Token looked after by $product" else "Token set up by hand").joinToString(" · ")

/** Under somebody who has a stream: their username, what became of their account, the stream (as Broadcast Box writes it), and why it can't be taken over or what ends if it is. */
internal fun streamLine(p: VnStreamPerson, product: String): String =
    listOf(personFacts(VnLetInPerson(p.userId, p.username, p.name, state = p.state), ""), streamFacts(p, product)).filter { it.isNotEmpty() }.joinToString(" · ") +
        when {
            p.why.isNotBlank() -> ". ${p.why}"
            p.ends.isNotBlank() -> ". Taking it over ends their other stream, ${p.ends}."
            else -> ""
        }

/** [ends]: another stream of theirs that taking this one over ends, or "". */
internal fun takeOverWords(who: String, product: String, ends: String = ""): AskWords = AskWords(
    "Take over the stream of $who?",
    "$product looks after its bearer token from then on: $who can look at it, and gets another one when their password changes. The stream stays theirs for good, and keeps its name, its hours and the token it has" +
        if (ends.isBlank()) ", so nothing changes in their OBS." else ". Their other stream, $ends, ends: its token stops working.",
    "Take over", destructive = ends.isNotBlank(),
)

internal fun takeAllWords(count: Int, product: String): AskWords = AskWords(
    "Take over ${counted(count.toLong(), "stream")}?",
    "$product looks after their bearer tokens from then on: their owners can look at them, and get another one when their password changes. The streams keep their names, their hours and their tokens, so nothing changes in anybody's OBS. Each stays for good with whoever has it linked now.",
    "Take over", destructive = false,
)

/** What taking over came to. [who]: the one person it was asked for; null for all of them. [ends] as in [takeOverWords]. */
internal fun tookOverWords(answer: VnTakenStreams, who: String?, product: String, ends: String = ""): String = listOfNotNull(
    when {
        answer.taken > 0 && who != null -> "$product looks after the stream of $who now. " + if (ends.isBlank()) "Nothing changes in their OBS." else "Their other one, $ends, no longer works."
        answer.taken > 0 -> "$product took over ${counted(answer.taken.toLong(), "stream")}. Nothing changes in anybody's OBS."
        answer.failed.isEmpty() -> "There was no stream to take over."
        else -> null
    },
    *answer.failed.map { if (who != null || it.username.isBlank()) it.error else "@${it.username}: ${it.error}" }.toTypedArray(),
).joinToString(" ")

internal fun resetTokenWords(who: String): AskWords = AskWords(
    "Reset the bearer token of $who?",
    "They get a new one, and the one in their OBS stops working. A stream that is running goes on until it stops.",
    "Reset",
)

internal fun tokenResetWords(answer: VnTokenReset, who: String, product: String): String = "$who has a new bearer token. " +
    if (answer.told) "$product tells them to put it into OBS." else "They have unlinked their stream, so $product can't tell them until they set up streaming again."

/** Beside the switch that lets every member in. */
internal const val EVERYBODY_HINT =
    "Members can watch without a stream of their own, vote for clips, join plans and choose their awards. Guests still need a token, or to be on the list."

internal fun letEverybodyWords(on: Boolean): AskWords = if (on) AskWords(
    "Let everybody in?",
    "Every member of this server can watch streams and clips from then on, without a stream of their own. Guests still have to be let in one by one.",
    "Let everybody in", destructive = false,
) else AskWords(
    "Stop letting everybody in?",
    "Members who have linked no stream and aren't on the list are locked out at once, and their votes for clips stop counting.",
    "Stop",
)

// ---- points and levels ----------------------------------------------------------------------------

internal fun levelsHead(d: VnLevelsAdmin): String =
    if (d.people <= 0) "Nobody has any XP yet"
    else "${counted(d.people.toLong(), "person", "people")} with ${thousands(d.xp)} XP"

internal const val LEVELS_OFF = "Levels are off: nobody earns XP and no level shows. The XP is kept."

/** What is wrong with [text] as an amount of XP; null when it can be sent. */
internal fun xpProblem(text: String): String? =
    if (xpTyped(text) == null) "XP is a whole number from 0 to ${thousands(XP_MOST)}." else null

/** The amount [text] says, however its thousands are written; null when it is no such amount. */
internal fun xpTyped(text: String): Long? {
    val digits = text.trim().filterNot { it == ',' || it == '.' || it == ' ' || it == '\u00A0' || it == '\u202F' || it == '\'' }
    return digits.takeIf { it.isNotEmpty() && it.length <= 10 && it.all { c -> c in '0'..'9' } }?.toLong()?.takeIf { it <= XP_MOST }
}

/** Under somebody's points: "Level 12 · 14,200 XP · number 3 of everybody". */
internal fun pointsLine(p: VnLevelPerson): String =
    if (p.xp <= 0) "No XP"
    else listOfNotNull("Level ${p.level}", "${thousands(p.xp)} XP", "number ${p.rank} of everybody".takeIf { p.rank > 0 }).joinToString(" · ")

internal fun resetXpWords(who: String, xp: Long?): AskWords = AskWords(
    "Take all of $who's XP away?",
    (if (xp != null && xp > 0) "Their ${thousands(xp)} XP and their level go." else "Their XP and their level go.") + " They earn again from their next message on. This can't be undone.",
    "Take away",
)

// ---- clips ----------------------------------------------------------------------------------------

internal fun reportWords(n: Int): String = if (n == 1) "Reported by 1 person" else "Reported by $n people"

/** The clips somebody has reported. The server lists the most reported first. */
internal fun reportedClips(clips: List<VnClip>): List<VnClip> = clips.filter { (it.reports ?: 0) > 0 }

/** Under a clip in the admins' list: who clipped whom, how long, how old and how big it is, and its upvotes. */
internal fun adminClipLine(clip: VnClip, now: Long): String = listOfNotNull(
    "${clip.clipper.let { personCalled(it.name.ifBlank { it.displayName }, it.username, it.userId).ifEmpty { "Somebody" } }} clipped ${streamOf(clip.streamer.userId, clip.streamer.name.ifBlank { clip.streamer.displayName })}",
    clipTime(clip.durationMs),
    agoWords(clip.createdAt, now),
    sizeWords(clip.bytes),
    counted(clip.upvotes.toLong(), "upvote").takeIf { clip.upvotes > 0 },
).joinToString(" · ")

internal fun dismissWords(clip: VnClip): AskWords = AskWords(
    "Dismiss the reports?",
    "${clipNamed(clip)} stays for everybody, and its reports are cleared. It can be reported again.",
    "Dismiss", destructive = false,
)

internal fun removePictureWords(clip: VnClip): AskWords = AskWords(
    "Remove the clip's picture?",
    "The clip stays. Its card shows the streamer's picture instead.",
    "Remove",
)

internal fun blockClippingWords(who: String): AskWords = AskWords(
    "Stop $who from clipping?",
    "They can't make clips until you let them again, and the drafts they have are thrown away. Their clips stay.",
    "Stop them",
)

internal fun blockedClippingWords(who: String, drafts: Int): String =
    "$who can't make clips now." + if (drafts > 0) " ${counted(drafts.toLong(), "draft")} of theirs ${if (drafts == 1) "is" else "are"} gone." else ""

internal fun resetScoreWords(who: String, upvotes: Int?): AskWords = AskWords(
    "Reset the score of $who?",
    (if (upvotes != null && upvotes > 0) "Their ${counted(upvotes.toLong(), "upvote")} so far stop counting for Best Clipper." else "Their upvotes so far stop counting for Best Clipper.") +
        " Their clips and the votes on them stay. This can't be undone.",
    "Reset",
)

internal fun wipeWords(stream: String): AskWords = AskWords(
    "Wipe what is kept of $stream?",
    "The part kept for clipping is thrown away, with every draft cut from it. Clips already made stay.",
    "Wipe",
)

internal fun wipedWords(stream: String, drafts: Int): String =
    "Wiped what was kept of $stream." + if (drafts > 0) " ${counted(drafts.toLong(), "draft")} made from it ${if (drafts == 1) "is" else "are"} gone." else ""

/** How a stream's recording is doing, in words. */
internal fun recorderWords(r: VnClipRecorder): String {
    val because = r.reason.trim().let { if (it.isEmpty()) "" else ": $it" }
    return when (r.state) {
        "ready" -> "The last ${clipTime((r.heldSeconds * 1000).toLong())} is kept"
        "starting" -> "Starting"
        "queued" -> "Waiting, busy with other streams"
        "failed" -> "Not working$because"
        "full" -> "Out of room$because"
        "unsupported" -> "Can't be clipped$because"
        "off" -> "Switched off by its streamer"
        else -> r.state.ifBlank { "Not known" }.replaceFirstChar { it.uppercase() } + because
    }
}

internal fun clipTailAdminWords(t: VnClipTail, now: Long): String =
    (if (t.reason == "dropped") "Dropped " else "Ended ") + agoWords(t.endedAt, now) + ", its end is still kept"

/** Above the clips: how many there are, and the room they take. */
internal fun clipsHead(d: VnClipsAdmin): String = listOfNotNull(
    if (d.clips.isEmpty()) "No clips" else counted(d.clips.size.toLong(), "clip"),
    sizeWords(d.usedBytes)?.let { used -> sizeWords(d.limitBytes)?.let { "$used of $it" } ?: used },
).joinToString(" · ")

internal fun clipPersonLine(p: VnClipPerson): String = listOfNotNull(
    counted(p.clips.toLong(), "clip"), sizeWords(p.bytes), counted(p.upvotes.toLong(), "upvote"),
).joinToString(" · ")

// ---- preview pictures -----------------------------------------------------------------------------

internal fun stillsHead(d: VnStillsAdmin): String =
    if (d.stills.isEmpty()) "No preview pictures" else counted(d.stills.size.toLong(), "preview picture")

internal fun stillSharer(s: VnStillAdmin): String = personCalled(s.byDisplayName, s.byUsername, s.byUserId).ifEmpty { "Somebody" }

internal fun stillLine(s: VnStillAdmin, now: Long): String = listOfNotNull(
    "Shared by ${stillSharer(s)}",
    momentOf(s.at).takeIf { it > 0 }?.let { agoWords(it, now) },
).joinToString(" · ")

internal fun removeStillWords(s: VnStillAdmin): AskWords = AskWords(
    "Take this picture down?",
    "It goes from the card of ${s.title.ifBlank { "the stream" }} for everybody. ${stillSharer(s)} may share another.",
    "Take down",
)

internal fun blockStillsWords(who: String): AskWords = AskWords(
    "Stop $who from sharing preview pictures?",
    "Everything they have shared comes down, and they can't share more until you let them again.",
    "Stop them",
)

// ---- the soundboard ------------------------------------------------------------------------------

internal fun blockSoundsWords(who: String): AskWords = AskWords(
    "Stop $who from using the soundboard?",
    "They can't play or add sounds until you let them again. The sounds they added stay.",
    "Stop them",
)

// ---- connected accounts ---------------------------------------------------------------------------

/** Their name in Mattermost, or their id where it has none to give. */
internal fun connectedCalled(p: VnConnectedPerson): String = p.name.trim().ifEmpty { p.userId }

/** The name of the account itself, in the [service]'s own words. */
internal fun accountCalled(service: SignInService, p: VnConnectedPerson): String = when (service) {
    SignInService.Twitch -> p.twitchName.ifBlank { p.login }
    SignInService.Steam -> p.steamName
    SignInService.Hytale -> p.hytaleName
}.trim()

/** What Mattermost says of an account that isn't in use; "deactivated or deleted" when it could not be asked. */
internal fun inactiveWords(p: VnConnectedPerson): String? = when {
    p.deleted -> "account deleted"
    p.active -> null
    p.name.isBlank() -> "account deactivated or deleted"
    else -> "account deactivated"
}

/** Under somebody connected. Steam's own status is never in what the server sends, and nothing here suggests one. */
internal fun connectedLine(service: SignInService, p: VnConnectedPerson, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String = listOfNotNull(
    accountCalled(service, p).takeIf { it.isNotEmpty() },
    "live now".takeIf { service == SignInService.Twitch && p.live },
    "always on".takeIf { service == SignInService.Twitch && p.allDay },
    inactiveWords(p),
    dayWords(p.since, zone, locale)?.let { "since $it" },
).joinToString(" · ")

/** Steam's page for the account, only at Steam's own address. */
internal fun steamPageOf(p: VnConnectedPerson): String? = p.url.takeIf { STEAM_PAGE.matches(it) }
private val STEAM_PAGE = Regex("https://steamcommunity\\.com/profiles/[0-9]{1,20}/?")

/** Twitch's page for the account, from its login name alone. */
internal fun twitchPageOf(p: VnConnectedPerson): String? = twitchPage(p.login)
internal fun twitchPage(login: String): String? = login.takeIf { TWITCH_LOGIN.matches(it) }?.let { "https://www.twitch.tv/$it" }
private val TWITCH_LOGIN = Regex("[A-Za-z0-9_]{1,25}")

internal fun disconnectWords(service: SignInService, who: String, block: Boolean): AskWords {
    val gone = if (service == SignInService.Twitch) " Their Twitch hours are deleted." else ""
    return if (block) AskWords("Disconnect and block $who?", "Their ${service.title} account is disconnected, and they can't connect one until you let them again.$gone", "Disconnect and block")
    else AskWords("Disconnect $who from ${service.title}?", "Their ${service.title} account stops showing at once. They can connect it again.$gone", "Disconnect")
}

/** Stopping somebody who has nothing connected: there is nothing to disconnect. */
internal fun blockConnectingWords(service: SignInService, who: String): AskWords = AskWords(
    "Stop $who from connecting ${service.title}?",
    "They can't connect a ${service.title} account until you let them again.",
    "Stop them",
)

internal fun disconnectedWords(service: SignInService, who: String, block: Boolean): String =
    if (block) "$who is disconnected from ${service.title} and can't connect again." else "$who is disconnected from ${service.title}."

/** The section's own line: how many are connected, or that nobody is, and whether people may connect at all. */
internal fun connectionsHead(service: SignInService, d: VnConnections): String {
    val live = if (service == SignInService.Twitch) d.people.count { it.live } else 0
    return listOfNotNull(
        if (d.people.isEmpty()) "Nobody has connected a ${service.title} account" else "${counted(d.people.size.toLong(), "person", "people")} connected",
        "$live live now".takeIf { live > 0 && d.enabled },
        "connecting is off".takeIf { !d.enabled },
    ).joinToString(" · ")
}
