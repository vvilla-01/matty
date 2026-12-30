package ceo.villa.matty.plugins.villanet

import java.util.Locale

// What people play and which accounts they connected, from everyone's accounts ([VnAccounts]),
// which only a reader who may watch is sent.

/** Somebody in a game on Steam now; [name] is the one Mattermost shows for them. */
internal data class Player(val userId: String, val name: String)

/** Everybody in one game: [game] is "" for people in a game Steam gives no name for. */
internal data class PlayingGroup(val key: String, val game: String, val people: List<Player>) {
    /** "Alice, Bob, Carol +2" */
    val names: String get() = people.take(NAMES_SHOWN).joinToString(", ") { it.name } + if (people.size > NAMES_SHOWN) " +${people.size - NAMES_SHOWN}" else ""
    val title: String get() = game.ifEmpty { "In a game" }
    /** For a screen reader, everybody by name: "Factorio, Alice and Bob". */
    val said: String get() = "$title, ${listed(people.map { it.name })}"

    private companion object { const val NAMES_SHOWN = 3 }
}

/** Who is in a game now, by user id, with the game's name as Steam gives it. Nobody while the server's Steam side is off. */
internal fun inGameNow(a: VnAccounts?): Map<String, String> =
    if (a?.steam?.on != true) emptyMap()
    else a.people.entries.mapNotNull { (id, p) -> p.steam?.takeIf { it.inGame }?.let { id to it.game?.trim().orEmpty() } }.toMap()

/**
 * [playing] (user id to game) by game: most people first, a game without a name after the named
 * ones as many play, then by title. Titles that differ only in case are one game, written as most
 * of its people have it. [nameOf] is null for somebody the app doesn't know yet.
 */
internal fun playingGroups(playing: Map<String, String>, nameOf: (String) -> String?): List<PlayingGroup> =
    playing.entries
        .map { (id, game) -> Player(id, nameOf(id) ?: "Someone") to game }
        .groupBy { (_, game) -> game.lowercase(Locale.ROOT) }
        .map { (key, all) ->
            val spellings = all.groupingBy { it.second }.eachCount().entries
            val game = spellings.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key == key }.thenBy { it.key }).first().key
            PlayingGroup(key, game, all.map { it.first }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Player::name).thenBy(Player::userId)))
        }
        .sortedWith(compareByDescending<PlayingGroup> { it.people.size }.thenBy { it.key.isEmpty() }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.game })

private val STEAM_PROFILE = Regex("\\Ahttps://steamcommunity\\.com/profiles/[0-9]{17}/?\\z")

/** [url] when it is a profile on Steam, which the server builds from a SteamID; anything else isn't followed. */
internal fun steamProfileUrl(url: String): String? = url.takeIf { STEAM_PROFILE.matches(it) }

/**
 * An account somebody connected, for its icon beside their @username and its row in the list behind
 * that: their name there, a [line] about it, and its page ([url]). Without a page, the name is what
 * a tap copies.
 */
internal data class LinkedAccount(val service: SignInService, val name: String, val line: String, val url: String?)

/**
 * What [userId] connected, of the services that are on: Steam, Twitch, Hytale. Of Steam it is said
 * whether they are online, busy or away there; offline, private and not known read the same, so
 * nothing is said of them. A Matty Plugin before 4.14.0 doesn't say who connected Twitch.
 */
internal fun linkedAccounts(a: VnAccounts?, userId: String): List<LinkedAccount> {
    val person = a?.people?.get(userId) ?: return emptyList()
    val steam = person.steam?.takeIf { a.steam.on }?.let { s ->
        val state = when {
            s.inGame -> "In a game"
            s.state == "online" -> "Online"
            s.state == "busy" -> "Busy"
            s.state == "away" -> "Away"
            else -> null
        }
        val url = steamProfileUrl(s.url)
        val name = s.name.trim()
        if (name.isEmpty() && url == null) null
        else LinkedAccount(SignInService.Steam, name.ifEmpty { "Steam" }, if (state != null) "$state on Steam" else "Steam profile", url)
    }
    val twitch = person.twitch?.takeIf { a.twitch.on }?.let { t ->
        twitchPage(t.login)?.let { LinkedAccount(SignInService.Twitch, t.name.trim().ifEmpty { t.login }, "Twitch channel", it) }
    }
    val hytale = person.hytale?.takeIf { a.hytale.on }?.name?.trim()?.ifEmpty { null }
        ?.let { LinkedAccount(SignInService.Hytale, it, "Hytale username, tap to copy", null) }
    return listOfNotNull(steam, twitch, hytale)
}

/** The icons to a screen reader: "Connected: Steam, Twitch and Hytale". */
internal fun linkedSaid(accounts: List<LinkedAccount>): String = "Connected: ${listed(accounts.map { it.service.title })}"
