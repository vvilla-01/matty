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

/** One of somebody's accounts on their profile: [name] and the [line] under it, and its page on Steam ([url]) if it has one. */
internal data class SteamRow(val name: String, val line: String, val online: Boolean, val url: String?)

private val STEAM_PROFILE = Regex("\\Ahttps://steamcommunity\\.com/profiles/[0-9]{17}/?\\z")

/** [url] when it is a profile on Steam, which the server builds from a SteamID; anything else isn't followed. */
internal fun steamProfileUrl(url: String): String? = url.takeIf { STEAM_PROFILE.matches(it) }

/**
 * [userId]'s Steam account while they aren't in a game (that has a card of its own): online, busy
 * or away as Steam says. Offline, private and not known read the same, so nothing is said of them.
 */
internal fun steamRowOf(a: VnAccounts?, userId: String): SteamRow? {
    val steam = a?.people?.get(userId)?.steam?.takeIf { a.steam.on && !it.inGame } ?: return null
    val state = when (steam.state) {
        "online" -> "Online"
        "busy" -> "Busy"
        "away" -> "Away"
        else -> null
    }
    val url = steamProfileUrl(steam.url)
    val name = steam.name.trim()
    if (name.isEmpty() && url == null && state == null) return null
    return SteamRow(name.ifEmpty { "Steam" }, if (state != null) "$state on Steam" else "Steam account", state != null, url)
}

/** [userId]'s name in Hytale, or null when they haven't connected it, or the server has it off. */
internal fun hytaleNameOf(a: VnAccounts?, userId: String): String? =
    a?.takeIf { it.hytale.on }?.people?.get(userId)?.hytale?.name?.trim()?.ifEmpty { null }
