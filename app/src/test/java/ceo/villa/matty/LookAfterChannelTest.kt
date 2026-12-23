package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.api.SidebarCategory
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.TeamInvite
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.api.searchChannelPeople
import ceo.villa.matty.data.api.setChannelAdmin
import ceo.villa.matty.data.api.usersOutside
import ceo.villa.matty.data.repo.ChannelField
import ceo.villa.matty.data.repo.ChatCache
import ceo.villa.matty.data.repo.Timeline
import ceo.villa.matty.data.repo.attempt
import ceo.villa.matty.data.repo.isFavorite
import ceo.villa.matty.ui.chat.Drafts
import ceo.villa.matty.ui.home.addPeople
import ceo.villa.matty.ui.home.addedWords
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import javax.crypto.spec.SecretKeySpec

/** Changing a channel, its people and its place, and joining a team, as the requests the server gets and what stays on the phone. */
class LookAfterChannelTest {
    private val id = "c".padEnd(26, '0')
    private val other = "d".padEnd(26, '0')
    private var header = "Old header"
    private var teams = "[]"
    private var preferences = "[]"
    /** What it says from the second time on, and what happens while it answers. */
    private var preferencesAfter: String? = null
    private var whilePreferencesAreRead: () -> Unit = {}
    /** How many more times the reader's teams can't be read, and whether what is in a team can't. */
    private var teamsFail = 0
    private var teamFails = false
    /** What the server says of the channel once the reader is out of it. */
    private var archived = false
    private var left = false
    private val dir = Files.createTempDirectory("matty-look-after").toFile()
    private val cache = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES").let { key -> ChatCache(dir, { true }) { key } }

    private fun channel(more: String = "") = """{"id":"$id","team_id":"t","type":"O","name":"plans","display_name":"Plans","header":"$header","total_msg_count":1$more}"""

    private val server = FakeMattermost(cache = cache) { a ->
        when {
            a.path == "/channels/$id" && a.method == "GET" -> ok(channel(if (archived) ""","delete_at":5""" else ""))
            a.path == "/channels/$id/members/me" && !left -> ok("""{"channel_id":"$id","user_id":"u-me"}""")
            a.path == "/channels/$id/members/me" -> refused(404, "No such member")
            a.path == "/channels/new-dm" -> ok("""{"id":"new-dm","type":"D","name":"u-bob__u-me"}""")
            // Mattermost refuses everything about a team to somebody who isn't on it.
            a.path.startsWith("/users/me/teams/gone/") || a.path.startsWith("/users/u-me/teams/gone/") -> refused(403, "Not on that team")
            a.path == "/channels/$id/patch" -> { header = a.json.jsonObject["header"]?.jsonPrimitive?.content ?: header; ok(channel()) }
            a.path == "/channels/$id/privacy" -> ok(channel(""","x":1""").replace("\"O\"", "\"P\""))
            a.path == "/channels/$id/members" && "\"u-carol\"" in a.body -> refused(403, "Carol can't be in this channel")
            a.path == "/users/me/teams" && teamsFail > 0 -> { teamsFail--; refused(503, "Not yet") }
            a.path == "/users/me/teams" -> ok(teams)
            a.path == "/users/me/preferences" -> { whilePreferencesAreRead(); ok(preferences).also { preferencesAfter?.let { p -> preferences = p; preferencesAfter = null } } }
            teamFails && a.path.startsWith("/users/me/teams/t/channels") -> refused(500, "Not now")
            a.path == "/teams/members/invite" -> { teams = """[{"id":"t9","display_name":"New"}]"""; Reply(201, """{"team_id":"t9","user_id":"u-me"}""") }
            a.path == "/teams/t8/members" -> refused(403, "That team needs an invitation")
            a.path.endsWith("/channels") || a.path.endsWith("/channels/members") -> ok("[]")
            a.path == "/users" || a.path == "/users/search" -> ok("[]")
            else -> null
        }
    }
    private val repo = server.repo

    init {
        repo.channels.value = listOf(Channel(id = id, teamId = "t", type = "O", name = "plans", displayName = "Plans", header = header, totalMsgCount = 7), Channel(id = other, teamId = "t", type = "O")).associateBy { it.id }
        repo.members.value = mapOf(id to ChannelMember(channelId = id), other to ChannelMember(channelId = other))
        repo.channelMemberIds.value = mapOf(id to listOf("u-me", "u-bob"))
        repo.posts.value = listOf(Post(id = "p1", channelId = id), Post(id = "p2", channelId = other)).associateBy { it.id }
        repo.timelines.value = mapOf(id to Timeline(order = listOf("p1"), loaded = true), other to Timeline(order = listOf("p2"), loaded = true))
    }

    @After fun stop() { server.close(); dir.deleteRecursively(); Drafts.map.clear() }

    private fun refusal(block: suspend () -> Unit): String? = runBlocking { try { block(); null } catch (e: Exception) { (e as ServerError).serverMessage } }

    @Test fun oneFieldIsSavedAndTheCountsStay() = runBlocking {
        repo.saveChannelField(id, ChannelField.Header, "Old header", "New header")
        assertEquals("""{"header":"New header"}""", server.writes().single().body)
        val ch = repo.channels.value.getValue(id)
        assertEquals("New header", ch.header)
        assertEquals("what the phone counts is not the channel's to change", 7, ch.totalMsgCount)
    }

    @Test fun somebodyElsesWordsAreNotWrittenOver() {
        header = "Changed on the desktop"
        assertNotNull(refusal { repo.saveChannelField(id, ChannelField.Header, "Old header", "New header") })
        assertTrue(server.writes().isEmpty())
        assertEquals("and theirs show", "Changed on the desktop", repo.channels.value.getValue(id).header)
    }

    @Test fun aNameLosesTheSpacesAroundItAndATextKeepsThem() {
        assertEquals("Plans", ChannelField.Name.tidy(" Plans "))
        assertEquals(" two\nlines ", ChannelField.Purpose.tidy(" two\nlines "))
    }

    @Test fun privateIsAskedForByItsLetter() = runBlocking {
        val before = repo.channelRights.changes.value
        repo.setChannelPrivate(id, true)
        assertEquals("PUT /channels/$id/privacy", server.writes().single().toString())
        assertEquals("""{"privacy":"P"}""", server.writes().single().body)
        assertEquals("P", repo.channels.value.getValue(id).type)
        assertTrue("what the reader may do goes by the kind of channel", repo.channelRights.changes.value > before)
    }

    @Test fun nothingOfAChannelLeftStaysOnThePhone() = runBlocking {
        cache.write(id, ChatCache.Snapshot(collapsed = false, posts = listOf(Post(id = "p1", channelId = id)), users = emptyList(), hasMoreOlder = false, watermark = 1, savedAt = 1))
        assertNotNull(cache.read(id))
        Drafts.map["$id|"] = "half a thought"
        Drafts.map["$id|p1"] = "and a reply"
        Drafts.map["$other|"] = "this one stays"
        repo.leaveChannel(id)
        assertEquals("DELETE /channels/$id/members/u-me", server.writes().first().toString())
        assertEquals(setOf(other), repo.channels.value.keys)
        assertEquals(setOf(other), repo.members.value.keys)
        assertEquals(setOf(other), repo.timelines.value.keys)
        assertEquals(setOf("p2"), repo.posts.value.keys)
        assertFalse(id in repo.channelMemberIds.value)
        assertNull(cache.read(id))
        assertEquals(setOf("$other|"), Drafts.map.keys.toSet())
    }

    @Test fun anArchivedChannelGoesTheSameWay() = runBlocking {
        repo.archiveChannel(id)
        assertEquals("DELETE /channels/$id", server.writes().first().toString())
        assertEquals(setOf(other), repo.channels.value.keys)
    }

    private fun posted(channelId: String) = server.repo.handle(WsEvent("posted", buildJsonObject {
        put("post", """{"id":"last-$channelId","channel_id":"$channelId","user_id":"u-me","type":"system_leave_channel"}"""); put("channel_type", "O")
    }, buildJsonObject { put("channel_id", channelId) }, 1))

    /** The server says who left, and who archived it, in the channel itself: that message may come after the answer. */
    @Test fun theLastMessageOfAChannelDoesNotBringItBack() = runBlocking {
        repo.archiveChannel(id)
        archived = true
        posted(id)
        assertFalse("archived", waitFor(30) { id in repo.channels.value })
        archived = false
        left = true
        posted(id)
        assertFalse("left", waitFor(30) { id in repo.channels.value })
        posted("new-dm")
        assertTrue("a new conversation still comes up", waitFor { "new-dm" in repo.channels.value })
    }

    private fun onTwoTeams() {
        repo.teams.value = listOf(Team("gone", displayName = "Gone"), Team("t", displayName = "Team"))
        repo.categories.value = mapOf(
            "gone" to listOf(SidebarCategory("fav", type = "favorites", channelIds = listOf("bob"))),
            "t" to listOf(SidebarCategory("fav2", type = "favorites")),
        )
        teams = """[{"id":"t","display_name":"Team"}]"""
    }

    @Test fun aTeamTheReaderIsOutOfIsNotTheOpenOneAnyMore() = runBlocking {
        onTwoTeams()
        repo.currentTeamId.value = "gone"
        repo.handle(WsEvent("leave_team", buildJsonObject { put("team_id", "gone"); put("user_id", "u-me") }, buildJsonObject { put("user_id", "u-me") }, 1))
        assertTrue(waitFor { repo.teams.value.size == 1 && repo.currentTeamId.value == "t" })
        val bob = Channel(id = "bob", type = "D", name = "u-bob__u-me")
        assertFalse("a favorite only there is none any more", isFavorite(repo.categories.value, bob))
        // With direct messages open, they stay open; out of every team, there is nothing else.
        repo.currentTeamId.value = null
        repo.loadTeams()
        assertNull(repo.currentTeamId.value)
        repo.currentTeamId.value = "t"
        teams = "[]"
        repo.loadTeams()
        assertNull(repo.currentTeamId.value)
    }

    @Test fun beingTakenOutOfATeamWhileAwayDoesNotStopCatchingUp() = runBlocking {
        onTwoTeams()
        repo.currentTeamId.value = "t"
        repo.resync()
        assertEquals(listOf("t"), repo.teams.value.map { it.id })
        assertTrue("the other team is read all the same", server.asked.any { it.path == "/users/me/teams/t/channels" })
    }

    private fun saved(postId: String) = """[{"user_id":"u-me","category":"flagged_post","name":"$postId","value":"true"}]"""

    @Test fun whatWasSavedElsewhereWhileAwayShowsAfterAReconnect() = runBlocking {
        teams = """[{"id":"t","display_name":"One"}]"""
        preferences = saved("p2")
        assertFalse(repo.isFlagged("p2"))
        repo.resync()
        assertTrue(repo.isFlagged("p2"))
        assertEquals("one request more", 1, server.asked.count { it.path == "/users/me/preferences" })
        preferences = "[]"
        repo.resync()
        assertFalse("and what was taken out goes", repo.isFlagged("p2"))
    }

    /** Saved here while the answer was on its way: the answer doesn't know of it yet. */
    @Test fun anOlderAnswerDoesNotUndoWhatWasJustSaved() = runBlocking {
        teams = """[{"id":"t","display_name":"One"}]"""
        whilePreferencesAreRead = {
            whilePreferencesAreRead = {}
            repo.preferences.value = listOf(ceo.villa.matty.data.api.Preference("u-me", "flagged_post", "p1", "true"))
            preferences = "[]".also { preferencesAfter = saved("p1") }
        }
        repo.resync()
        assertTrue(repo.isFlagged("p1"))
        assertEquals("asked again", 2, server.asked.count { it.path == "/users/me/preferences" })
    }

    @Test fun aChannelArchivedWhileAwayGoesEvenWhenTheFirstReadFails() = runBlocking {
        teams = """[{"id":"t","display_name":"One"}]"""
        repo.activeChannelId.value = id
        teamsFail = 1
        repo.resync()
        assertFalse("its message box goes with it", id in repo.channels.value)
        assertEquals("tried again once", 2, server.asked.count { it.path == "/users/me/teams" })
        assertTrue("and the open conversation is caught up", server.asked.any { it.path == "/channels/$id/posts" })
    }

    private val joined = Channel(id = "e".padEnd(26, '0'), teamId = "t", type = "O", name = "new", displayName = "New")

    @Test fun joinedIsJoinedWhenTheTeamCannotBeReadAfterIt() = runBlocking {
        teamFails = true
        assertNull(repo.attempt("Couldn't join the channel") { repo.joinChannel(joined, "t") })
        assertEquals("POST /channels/${joined.id}/members", server.writes().first().toString())
        assertEquals("it opens at once", joined, repo.channels.value[joined.id])
        assertTrue("and nothing else is lost", id in repo.channels.value)
    }

    @Test fun notJoinedIsSaidAndLeavesNothing() = runBlocking {
        server.offline = true
        assertNotNull(repo.attempt("Couldn't join the channel") { repo.joinChannel(joined, "t") })
        assertFalse(joined.id in repo.channels.value)
    }

    private suspend fun waitFor(times: Int = 200, what: () -> Boolean): Boolean {
        repeat(times) { if (what()) return true; kotlinx.coroutines.delay(10) }
        return what()
    }

    @Test fun aChannelThatCouldNotBeLeftStays() {
        server.offline = true
        runBlocking { assertNotNull(repo.attempt("Couldn't leave") { repo.leaveChannel(id) }) }
        assertTrue(id in repo.channels.value)
    }

    @Test fun oneRefusedDoesNotKeepTheOthersOut() = runBlocking {
        val people = listOf("u-bob", "u-carol", "u-dan").map { User(id = it, username = it.removePrefix("u-")) }
        val r = addPeople(repo, id, people)
        assertEquals(listOf("u-bob", "u-dan"), r.done.map { it.id })
        assertEquals("Added 2 people to Plans. Couldn't add carol: Carol can't be in this channel", addedWords(r, "Plans") { it.username })
        assertEquals("""{"user_id":"u-dan"}""", server.writes().last().body)
    }

    @Test fun whatIsSaidOfPeopleAdded() {
        val bob = User(id = "b", username = "bob"); val dan = User(id = "d", username = "dan")
        fun say(done: List<User>, refused: List<Pair<User, String>>) = addedWords(ceo.villa.matty.ui.home.Added(done, refused), "Plans") { it.username }
        assertEquals("Added bob to Plans", say(listOf(bob), emptyList()))
        assertEquals("Couldn't add bob and 1 more: No", say(emptyList(), listOf(bob to "No", dan to "No")))
        assertEquals("Couldn't add bob", say(emptyList(), listOf(bob to "")))
    }

    @Test fun somebodyRemovedLeavesTheMemberList() = runBlocking {
        repo.removeFromChannel(id, "u-bob")
        assertEquals("DELETE /channels/$id/members/u-bob", server.writes().single().toString())
        assertEquals(listOf("u-me"), repo.channelMemberIds.value[id])
        assertTrue("the reader is still in it", id in repo.channels.value)
    }

    @Test fun aRoleIsSentWhole() = runBlocking {
        server.client.setChannelAdmin(id, "u-bob", true)
        assertEquals("PUT /channels/$id/members/u-bob/schemeRoles", server.writes().single().toString())
        assertEquals("""{"scheme_guest":false,"scheme_user":true,"scheme_admin":true}""", server.writes().single().body)
    }

    @Test fun peopleToAddAreTheTeamsAndTheGroupsWhereThereAreAny() = runBlocking {
        server.client.usersOutside(id, "t", groupsOnly = false, page = 1, perPage = 60)
        assertEquals("GET /users?in_team=t&not_in_channel=$id&active=true&page=1&per_page=60", server.asked.last().toString())
        server.client.usersOutside(id, "t", groupsOnly = true, page = 0, perPage = 60)
        assertTrue("group_constrained=true" in server.asked.last().query)
        server.client.searchChannelPeople("bo", id, "t", outside = true, groupsOnly = false)
        val sent = server.asked.last().json.jsonObject
        assertEquals(id, sent["not_in_channel_id"]!!.jsonPrimitive.content)
        assertEquals("the server asks for the team with it", "t", sent["team_id"]!!.jsonPrimitive.content)
        assertFalse("group_constrained" in sent)
    }

    @Test fun anInvitationJoinsAndPicksTheTeam() = runBlocking {
        assertEquals("t9", repo.joinTeam(TeamInvite.Token("a b&c")))
        assertEquals("POST /teams/members/invite?token=a+b%26c", server.writes().first().toString())
        assertEquals("t9", repo.currentTeamId.value)
        assertEquals(listOf("t9"), repo.teams.value.map { it.id })
    }

    @Test fun aTeamThatIsNotOpenSaysSo() {
        assertEquals("That team needs an invitation", refusal { repo.joinTeam("t8") })
        assertNull(repo.currentTeamId.value)
    }

    @Test fun whatADialogIsToldWhenItCouldNotBeDone() = runBlocking {
        assertNull(repo.attempt("Couldn't do it") {})
        assertEquals("Couldn't join: That team needs an invitation", repo.attempt("Couldn't join") { repo.joinTeam("t8") })
        server.offline = true
        assertTrue(repo.attempt("Couldn't join") { repo.joinTeam("t8") }!!.startsWith("Couldn't join. "))
    }
}
