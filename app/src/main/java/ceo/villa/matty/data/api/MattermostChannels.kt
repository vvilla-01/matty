package ceo.villa.matty.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URLEncoder

/*
 * Mattermost's routes for looking after channels: the reader's own sidebar categories, a
 * channel's details, its people and their roles, and joining another team. Beside
 * MattermostClient, whose plumbing they use.
 */

/** Somebody's place in a team, and the roles it gives them there. */
@Serializable
data class TeamMember(
    @SerialName("team_id") val teamId: String = "",
    @SerialName("user_id") val userId: String = "",
    val roles: String = "",
    @SerialName("delete_at") val deleteAt: Long = 0,
)

/** One of the server's roles: what whoever has it may do. */
@Serializable
data class Role(
    val name: String = "",
    val permissions: List<String> = emptyList(),
    @SerialName("delete_at") val deleteAt: Long = 0,
)

private fun part(s: String) = URLEncoder.encode(s, "UTF-8")

private fun ids(list: Collection<String>): JsonArray = buildJsonArray { list.forEach { add(it) } }

// ---- sidebar categories -----------------------------------------------------------------------

private fun categoriesPath(userId: String, teamId: String) = "/users/${part(userId)}/teams/${part(teamId)}/channels/categories"

/** The reader's categories as the server says them, every field kept (see [ceo.villa.matty.data.repo.CategoryDocuments]). */
suspend fun MattermostClient.categoryDocuments(userId: String, teamId: String): JsonObject =
    get(categoriesPath(userId, teamId), JsonObject.serializer())

/** A new category with nothing in it. Mattermost puts it first, or after Favorites when that is first. */
suspend fun MattermostClient.createCategory(userId: String, teamId: String, name: String): SidebarCategory =
    post(categoriesPath(userId, teamId), buildJsonObject {
        put("user_id", userId); put("team_id", teamId); put("type", "custom"); put("display_name", name)
        put("sorting", ""); put("muted", false); put("collapsed", false)
        put("channel_ids", buildJsonArray {})
    }, SidebarCategory.serializer())

/**
 * Replaces the categories in [documents], each whole: Mattermost takes what is left out as empty.
 * A conversation that moves needs the category it leaves and the one it goes to in one call.
 */
suspend fun MattermostClient.putCategories(userId: String, teamId: String, documents: List<JsonObject>) {
    send("PUT", categoriesPath(userId, teamId), JsonArray(documents))
}

/** The order of the categories: every id the team has, or Mattermost refuses it. */
suspend fun MattermostClient.putCategoryOrder(userId: String, teamId: String, order: List<String>) =
    send("PUT", categoriesPath(userId, teamId) + "/order", ids(order))

suspend fun MattermostClient.deleteCategory(userId: String, teamId: String, categoryId: String) =
    send("DELETE", categoriesPath(userId, teamId) + "/" + part(categoryId))

// ---- a channel --------------------------------------------------------------------------------

/** Changes one or more of a channel's own words: display_name, name (its address), purpose, header. */
suspend fun MattermostClient.patchChannel(channelId: String, patch: Map<String, String>): Channel =
    put("/channels/${part(channelId)}/patch", buildJsonObject { patch.forEach { (k, v) -> put(k, v) } }, Channel.serializer())

suspend fun MattermostClient.setChannelPrivate(channelId: String, private: Boolean): Channel =
    put("/channels/${part(channelId)}/privacy", buildJsonObject { put("privacy", if (private) "P" else "O") }, Channel.serializer())

/** Archives the channel for everybody. */
suspend fun MattermostClient.archiveChannel(channelId: String) = send("DELETE", "/channels/${part(channelId)}")

/** The channels of a team open to everybody, [perPage] at a time, by name. */
suspend fun MattermostClient.publicChannels(teamId: String, page: Int, perPage: Int): List<Channel> =
    get("/teams/${part(teamId)}/channels?page=$page&per_page=$perPage", ListSerializer(Channel.serializer()))

/** The team's open channels whose name, address or purpose match [term], archived ones among them. */
suspend fun MattermostClient.searchChannels(teamId: String, term: String): List<Channel> =
    post("/teams/${part(teamId)}/channels/search", buildJsonObject { put("term", term) }, ListSerializer(Channel.serializer()))

// ---- its people -------------------------------------------------------------------------------

/** People of the team who are not in the channel yet; with [groupsOnly], those its groups allow. */
suspend fun MattermostClient.usersOutside(channelId: String, teamId: String, groupsOnly: Boolean, page: Int, perPage: Int): List<User> =
    get("/users?in_team=${part(teamId)}&not_in_channel=${part(channelId)}&active=true" + (if (groupsOnly) "&group_constrained=true" else "") +
        "&page=$page&per_page=$perPage", ListSerializer(User.serializer()))

suspend fun MattermostClient.usersInside(channelId: String, page: Int, perPage: Int): List<User> =
    get("/users?in_channel=${part(channelId)}&page=$page&per_page=$perPage", ListSerializer(User.serializer()))

/** People whose name or username match [term]: in the channel, or in its team but not in it ([outside]). */
suspend fun MattermostClient.searchChannelPeople(term: String, channelId: String, teamId: String, outside: Boolean, groupsOnly: Boolean): List<User> =
    post("/users/search", buildJsonObject {
        put("term", term); put("team_id", teamId); put("allow_inactive", false); put("limit", 100)
        put(if (outside) "not_in_channel_id" else "in_channel_id", channelId)
        if (outside && groupsOnly) put("group_constrained", true)
    }, ListSerializer(User.serializer()))

/** The places [userIds] have in the channel: who is a channel admin, and who a guest. */
suspend fun MattermostClient.channelMembersByIds(channelId: String, userIds: Collection<String>): List<ChannelMember> =
    if (userIds.isEmpty()) emptyList()
    else post("/channels/${part(channelId)}/members/ids", ids(userIds), ListSerializer(ChannelMember.serializer()))

/** Makes somebody a channel admin, or an ordinary member again. Never for a guest, whom Mattermost refuses. */
suspend fun MattermostClient.setChannelAdmin(channelId: String, userId: String, admin: Boolean) =
    send("PUT", "/channels/${part(channelId)}/members/${part(userId)}/schemeRoles", buildJsonObject {
        put("scheme_guest", false); put("scheme_user", true); put("scheme_admin", admin)
    })

// ---- what the reader may do -------------------------------------------------------------------

suspend fun MattermostClient.myTeamMember(teamId: String): TeamMember = get("/teams/${part(teamId)}/members/me", TeamMember.serializer())

/** The roles called [names], with their permissions as the server's scheme has them now (100 at most). */
suspend fun MattermostClient.rolesByNames(names: Collection<String>): List<Role> =
    if (names.isEmpty()) emptyList() else post("/roles/names", ids(names), ListSerializer(Role.serializer()))

// ---- teams ------------------------------------------------------------------------------------

/** The teams this server lets the reader see, a page of [perPage] at a time: the open ones, and the ones they are in. */
suspend fun MattermostClient.listedTeams(page: Int, perPage: Int): List<Team> =
    get("/teams?page=$page&per_page=$perPage", ListSerializer(Team.serializer()))

/** The team an invitation is for: its name and what it says of itself. Mattermost tells of open teams only. */
suspend fun MattermostClient.invitedTeam(invite: TeamInvite.Id): Team = get("/teams/invite/${part(invite.id)}", Team.serializer())

/** Joins the team an invitation is for; gives back its id. */
suspend fun MattermostClient.joinByInvite(invite: TeamInvite): String {
    val query = when (invite) {
        is TeamInvite.Id -> "invite_id=" + part(invite.id)
        is TeamInvite.Token -> "token=" + part(invite.token)
    }
    // The answer is the reader's new place in the team.
    val answer: JsonElement = post("/teams/members/invite?$query", buildJsonObject {}, JsonElement.serializer())
    return ((answer as? JsonObject)?.get("team_id") as? JsonPrimitive)?.contentOrNull.orEmpty()
}

/** What an invitation to a team carries: the team's own code, or a token made for one person. */
sealed interface TeamInvite {
    data class Id(val id: String) : TeamInvite
    data class Token(val token: String) : TeamInvite
}
