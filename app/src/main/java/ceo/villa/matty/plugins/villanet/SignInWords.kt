package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.net.TransportPolicy
import ceo.villa.matty.data.net.toWebUrlOrNull
import okhttp3.HttpUrl

/*
 * The accounts a reader can connect (Twitch, Steam, Hytale): their words, and the rules of the
 * window the reader signs in with. Nothing here asks anybody anything.
 */

/**
 * A service whose account can be connected. [id] is its name in the plugin's routes; [home] is
 * where its sign-in begins, at that host or one under it.
 */
internal enum class SignInService(
    val id: String, val title: String, private val home: String,
    /**
     * Its page can't work without cookies for the frames in it: Hytale's asks whether a person is
     * there through Cloudflare Turnstile, which needs them in a WebView. Off for the others.
     */
    val framesNeedCookies: Boolean = false,
) {
    Twitch("twitch", "Twitch", "id.twitch.tv"),
    Steam("steam", "Steam", "steamcommunity.com"),
    Hytale("hytale", "Hytale", "hytale.com", framesNeedCookies = true);

    /** Whether [host] is the service's own, for the first page. (Where that page leads after is the service's business, and shown.) */
    fun isHome(host: String): Boolean = host.equals(home, ignoreCase = true) || host.endsWith(".$home", ignoreCase = true)

    companion object {
        fun of(id: String?): SignInService? = entries.firstOrNull { it.id == id }
    }
}

/** One service in the reader's own document, whichever of its two shapes it came in. */
internal data class HeldAccount(
    val available: Boolean, val name: String?, val live: Boolean = false, val hidden: Boolean = false,
    val blocked: Boolean = false, val problem: String = "", val lostName: String = "", val lostAt: Long? = null,
)

internal fun heldAccount(me: VnMe?, service: SignInService): HeldAccount? {
    fun of(a: VnMeAccount) = HeldAccount(
        available = a.available, name = if (a.connected) a.name else null, hidden = a.hidden, blocked = a.blocked, problem = a.problem,
        lostName = a.lost?.name.orEmpty(), lostAt = a.lost?.at,
    )
    return when (service) {
        SignInService.Twitch -> me?.twitch?.let { t ->
            HeldAccount(
                available = t.available, name = if (t.login.isEmpty()) null else t.displayName.ifBlank { t.login }, live = t.live, blocked = t.blocked,
                problem = t.problem, lostName = t.lost?.login.orEmpty(), lostAt = t.lost?.at,
            )
        }
        SignInService.Steam -> me?.steam?.let(::of)
        SignInService.Hytale -> me?.hytale?.let(::of)
    }
}

/** The name the reader's account carries, or null while none is connected. */
internal fun connectedAs(me: VnMe?, service: SignInService): String? = heldAccount(me, service)?.name

enum class AccountStep { Connect, Disconnect, None }

/** A service's row: its name, the reader's name there while connected, what more there is to say, and what can be done. */
internal data class AccountRow(val service: SignInService, val name: String?, val line: String, val step: AccountStep)

/**
 * The rows of the connected accounts. Connecting is for a [linked] reader; disconnecting is for
 * everybody, so somebody who unlinked still has a row for what is connected. A service an admin
 * keeps the reader from has no row, as on the web, and one that isn't set up only an admin's.
 */
internal fun accountRows(me: VnMe, linked: Boolean, steam: VnSteamStatus?): List<AccountRow> = SignInService.entries.mapNotNull { service ->
    val a = heldAccount(me, service)?.takeUnless { it.blocked } ?: return@mapNotNull null
    when {
        a.name != null -> AccountRow(service, a.name, connectedLine(service, a, steam), AccountStep.Disconnect)
        !linked -> null
        a.available -> AccountRow(service, null, connectPrompt(service), AccountStep.Connect)
        me.isAdmin -> AccountRow(service, null, "Not available: ${a.problem.ifBlank { "${service.title} is not set up on this server yet." }}", AccountStep.None)
        else -> null
    }
}

/**
 * Which services this server has, "Twitch, Steam and Hytale", or null without any. Before 4.14.0
 * only the reader's own document knows of Twitch.
 */
internal fun accountsHint(a: VnAccounts?, me: VnMe? = null): String? {
    val on = SignInService.entries.filter { service ->
        when (service) {
            SignInService.Twitch -> a != null && (a.twitch.on || me?.twitch?.let { it.available && !it.blocked } == true)
            SignInService.Steam -> a?.steam?.on
            SignInService.Hytale -> a?.hytale?.on
        } == true
    }.map { it.title }
    return if (on.size < 2) on.firstOrNull() else on.dropLast(1).joinToString(", ") + " and " + on.last()
}

private fun connectedLine(service: SignInService, a: HeldAccount, steam: VnSteamStatus?): String = when {
    a.live -> "Live now"
    !a.available -> "${service.title} is switched off here"
    service != SignInService.Steam -> ""
    a.hidden -> "Your profile is private, so people here see you as offline"
    else -> steamWords(steam)
}

/** What everybody here sees of the reader's own Steam status; "" while the server hasn't heard from Steam lately. */
internal fun steamWords(s: VnSteamStatus?): String = when {
    s == null -> ""
    s.inGame -> s.game?.trim().orEmpty().let { if (it.isEmpty()) "In a game" else "Playing $it" }
    s.state == "online" -> "Online"
    s.state == "busy" -> "Busy"
    s.state == "away" -> "Away"
    s.state == "offline" -> "Offline"
    else -> ""
}

private fun connectPrompt(service: SignInService): String = when (service) {
    SignInService.Twitch -> "Show when you are live on Twitch"
    SignInService.Steam -> "Show your Steam status here"
    SignInService.Hytale -> "Show your Hytale name here"
}

/** What connecting shows to whom and what the plugin ([name] on this server) keeps, said before anything is opened. */
internal fun connectWords(service: SignInService, name: String): List<String> = when (service) {
    SignInService.Twitch -> listOf(
        "Everyone who can open $name here sees which Twitch channel is yours. While you are live on Twitch, everyone here sees your Twitch title, category, viewers and picture. Your time live on Twitch counts on the airtime boards.",
        "$name keeps your Twitch name and those hours, never a password or token. Disconnect removes them.",
    )
    SignInService.Steam -> listOf(
        "Everyone who can open $name here sees your Steam name, whether you are online, busy or away, and the game you are playing. Steam shares the game only if your profile and its game details are public.",
        "$name keeps your Steam ID and name, never a password, and asks Steam about you once a minute while you stay connected. Disconnect removes it all.",
    )
    SignInService.Hytale -> listOf(
        "Everyone who can open $name here sees the Hytale username you pick, so friends can find you in the game. Hytale tells $name nothing else: not whether you are playing, nor where.",
        "$name keeps that username and its profile ID, never a password or token. If you rename the profile, the old name shows until you connect again. Disconnect removes it.",
    )
}

/** Said under [connectWords] for every service: what the window is. */
internal fun windowWords(service: SignInService): String =
    "You sign in on ${service.title}'s own page, which opens here in Matty. Matty never sees your password, and clears what the page kept when you are done."

/** [account] is blank while the server has no name for it yet: Steam's can come a minute after the account. */
internal fun disconnectWarning(service: SignInService, account: String, name: String): String {
    val whose = if (account.isBlank()) "Your ${service.title} account" else "Your ${service.title} account, $account,"
    return "$whose is connected to $name. Disconnecting removes it" + if (service == SignInService.Twitch) " and your Twitch hours." else "."
}

internal fun disconnected(service: SignInService, name: String): String = when (service) {
    SignInService.Twitch -> "Twitch is disconnected, and your Twitch hours are off the boards."
    SignInService.Steam -> "Steam is disconnected. $name has deleted your Steam ID and name."
    SignInService.Hytale -> "Hytale is disconnected. $name has deleted your Hytale username and profile ID."
}

/** Said with the warning before Twitch is disconnected: what the button doesn't do, which people expect of it. */
internal const val TWITCH_ELSEWHERE =
    "Twitch also lists this server's application under Settings, Connections. Removing it there does not disconnect you here, and disconnecting here leaves it there."

/** The reader's account at [service], called [name] there, was connected by somebody else at [at] (ms). */
internal data class LostAccount(val service: SignInService, val name: String, val at: Long)

/** Newest first; nothing of a service an admin keeps the reader from. */
internal fun lostAccounts(me: VnMe?): List<LostAccount> = SignInService.entries.mapNotNull { service ->
    val a = heldAccount(me, service)?.takeUnless { it.blocked } ?: return@mapNotNull null
    a.lostAt?.let { LostAccount(service, a.lostName, it) }
}.sortedByDescending { it.at }

internal fun lostWords(lost: LostAccount, date: String): String {
    val whose = if (lost.name.isBlank()) "Your ${lost.service.title} account" else "Your ${lost.service.title} account ${lost.name}"
    return "$whose was connected to another Mattermost account" + (if (date.isEmpty()) "" else " on $date") + ". If that was not you, tell an admin."
}

/** Whether a sign-in may begin at [given]: https, at the service itself ([devHost] for a developer's own server). */
internal fun signInBegins(service: SignInService, given: String, devHost: (HttpUrl) -> Boolean): Boolean {
    val url = given.toWebUrlOrNull() ?: return false
    return devHost(url) || (url.isHttps && service.isHome(url.host))
}

/** Where a sign-in may end, for the server asked for it. */
internal enum class SignInEnd { Here, Elsewhere, Nowhere }

/**
 * Whether a sign-in may end at [given]: only the plugin's own address for [service] at [server], the
 * one Matty is signed in to and asks ([devHost] for a developer's own, which goes by several names).
 * What comes back there is handed to that server and to no other: [given] at any other address is
 * [SignInEnd.Elsewhere], also when it is only another name of the same server, which can't be told.
 */
internal fun signInEnds(service: SignInService, given: HttpUrl, server: HttpUrl, devHost: (HttpUrl) -> Boolean = { false }): SignInEnd {
    val path = "/plugins/$VILLANET_ID/api/v1/${service.id}/callback"
    return when {
        TransportPolicy.sameOrigin(given, server) && given.encodedPath == server.encodedPath.trimEnd('/') + path -> SignInEnd.Here
        !given.encodedPath.endsWith(path) -> SignInEnd.Nowhere
        devHost(given) && devHost(server) -> SignInEnd.Here
        else -> SignInEnd.Elsewhere
    }
}

/** Said when the server's own address, [theirs], is not the one Matty is signed in at, [here]. */
internal fun signInElsewhere(service: SignInService, theirs: HttpUrl, here: HttpUrl): String {
    fun shown(u: HttpUrl) = u.host + (if (u.port == HttpUrl.defaultPort(u.scheme)) "" else ":${u.port}") + u.encodedPath.substringBefore("/plugins/").trimEnd('/')
    return "This server names ${shown(theirs)} as its address, and you are signed in at ${shown(here)}. ${service.title} can only be connected at the server's own address, so nothing was opened. Sign in to Matty at ${shown(theirs)}, or connect it there in a browser."
}

/**
 * What came back with [target] when it is the address the sign-in ends at ([finishAt]): everything
 * after its question mark, exactly as it was written ("" for nothing). Null for any other address: the
 * scheme, host, port and path must all be the same, so nothing that only looks like it is taken.
 */
internal fun signInAnswer(target: String, finishAt: String): String? {
    val to = target.toWebUrlOrNull() ?: return null
    val end = finishAt.toWebUrlOrNull() ?: return null
    if (to.scheme != end.scheme || to.host != end.host || to.port != end.port || to.encodedPath != end.encodedPath) return null
    if (to.username.isNotEmpty() || to.password.isNotEmpty()) return null
    return target.substringBefore('#').substringAfter('?', "")
}

/** What becomes of an address the sign-in window wants to go to. */
internal enum class SignInStep {
    /** The window goes there. */
    Go,
    /** It is the end of the sign-in: caught, never loaded. */
    Finish,
    /** Not over https: not opened, and said. */
    Unsafe,
    /** An app's own address (steam:, intent:, market:) or anything else a page is not: not opened. */
    Drop,
}

/** [allowed] is the app's rule for the network: https, or a developer's own server. */
internal fun signInStep(target: String, finishAt: String, mainFrame: Boolean, allowed: (HttpUrl) -> Boolean): SignInStep {
    if (mainFrame && signInAnswer(target, finishAt) != null) return SignInStep.Finish
    val to = target.toWebUrlOrNull()
    if (to != null) return if (allowed(to)) SignInStep.Go else if (mainFrame) SignInStep.Unsafe else SignInStep.Drop
    // A page builds small frames of its own out of these; as a page of their own they are nothing.
    val scheme = target.substringBefore(':', "").lowercase()
    return if (!mainFrame && scheme in FRAME_SCHEMES) SignInStep.Go else SignInStep.Drop
}

private val FRAME_SCHEMES = setOf("about", "blob", "data")
