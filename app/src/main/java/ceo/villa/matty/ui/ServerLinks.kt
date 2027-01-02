package ceo.villa.matty.ui

import ceo.villa.matty.data.api.Channel

/** What an address of the server leads to, where Matty opens it itself. */
internal sealed interface ServerPlace {
    data class Message(val id: String) : ServerPlace
    /** A channel by its [name], or by its id, in the team that the address calls [team]. */
    data class InTeam(val team: String, val name: String) : ServerPlace
    data class Person(val username: String) : ServerPlace
    data class Group(val name: String) : ServerPlace

    companion object {
        /** What stands for the team in an address made for everybody: whichever one the reader is in. */
        const val ANY_TEAM = "_redirect"
    }
}

/** Where [path] leads, an address on the server without the part that the server's own address has of it; null for anywhere else. */
internal fun serverPlaceOf(path: String): ServerPlace? {
    Regex("^/[^/]+/pl/([a-z0-9]{26})").find(path)?.let { return ServerPlace.Message(it.groupValues[1]) }
    Regex("^/([^/]+)/channels/([a-z0-9_\\-]+)").find(path)?.let { return ServerPlace.InTeam(it.groupValues[1], it.groupValues[2]) }
    Regex("^/[^/]+/messages/@([a-zA-Z0-9._\\-]+)").find(path)?.let { return ServerPlace.Person(it.groupValues[1]) }
    Regex("^/[^/]+/messages/([a-z0-9]+)").find(path)?.let { return ServerPlace.Group(it.groupValues[1]) }
    return null
}

/**
 * Which of the reader's [channels] is the one called [name] in the team [teamId]. Never another team's: the same name
 * can be in each of them, as Town Square's is. A direct message belongs to none, and its name is its own.
 */
internal fun channelLinked(teamId: String, name: String, channels: Collection<Channel>): Channel? {
    val there = channels.filter { it.teamId == teamId || it.teamId.isEmpty() }
    return there.firstOrNull { it.name == name } ?: there.firstOrNull { it.id == name }
}
