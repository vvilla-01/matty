package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.repo.ChannelCounts
import ceo.villa.matty.data.repo.ChannelField
import ceo.villa.matty.data.repo.ChannelRights
import ceo.villa.matty.data.repo.canLeave
import ceo.villa.matty.data.repo.channelCounts
import ceo.villa.matty.data.repo.channelFieldProblem
import ceo.villa.matty.data.repo.channelRights
import ceo.villa.matty.data.repo.memberChoices
import ceo.villa.matty.data.repo.membersLine
import ceo.villa.matty.data.repo.roleNames
import ceo.villa.matty.ui.chat.deleteQuestion
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is offered to change about a channel and its people: what the reader's roles allow on this server, and no more. */
class ChannelRightsTest {
    private val open = Channel(id = "c", teamId = "t", type = "O", name = "plans", displayName = "Plans")
    private val private = open.copy(type = "P")
    private val square = open.copy(name = "town-square")
    private val everything = ChannelRights(edit = true, address = true, people = true, roles = true, convert = true, archive = true)

    @Test fun eachRightHasItsPermission() {
        assertEquals(ChannelRights(), channelRights(open, emptySet()))
        assertEquals(ChannelRights(edit = true, address = true), channelRights(open, setOf("manage_public_channel_properties")))
        assertEquals(ChannelRights(people = true), channelRights(open, setOf("manage_public_channel_members")))
        assertEquals(ChannelRights(roles = true), channelRights(open, setOf("manage_channel_roles")))
        assertEquals(ChannelRights(convert = true), channelRights(open, setOf("convert_public_channel_to_private")))
        assertEquals(ChannelRights(archive = true), channelRights(open, setOf("delete_public_channel")))
    }

    @Test fun aPrivateChannelHasItsOwnPermissions() {
        val public = setOf("manage_public_channel_properties", "manage_public_channel_members", "convert_public_channel_to_private", "delete_public_channel")
        assertFalse(channelRights(private, public).any)
        val own = setOf("manage_private_channel_properties", "manage_private_channel_members", "manage_channel_roles", "convert_private_channel_to_public", "delete_private_channel")
        assertEquals(everything, channelRights(private, own))
    }

    @Test fun aSystemAdminMayDoAllOfIt() = assertEquals(everything, channelRights(private, setOf("manage_system")))

    @Test fun whenTheServerDoesNotSayEverythingIsOfferedAndSaid() {
        assertEquals(everything.copy(known = false), channelRights(open, null))
        assertEquals("what no server allows is never offered", ChannelRights(edit = true, people = true, roles = true, known = false), channelRights(square, null))
    }

    @Test fun theDefaultChannelStaysWhereItIs() {
        val r = channelRights(square, setOf("manage_system"))
        assertTrue(r.edit && r.people && r.roles)
        assertFalse(r.address || r.convert || r.archive)
    }

    @Test fun directMessagesAndArchivedChannelsHaveNothingToManage() {
        for (ch in listOf(open.copy(type = "D"), open.copy(type = "G"), open.copy(deleteAt = 1))) {
            assertFalse(channelRights(ch, setOf("manage_system")).any)
            assertFalse(channelRights(ch, null).any)
        }
    }

    // ---- one person

    private val bob = User(id = "bob", username = "bob", roles = "system_user")
    private val member = ChannelMember(channelId = "c", userId = "bob", schemeUser = true, schemeAdmin = false, schemeGuest = false)

    @Test fun somebodyElseCanBeRemovedAndMadeAnAdmin() {
        val c = memberChoices(open, everything, bob, member, "me")
        assertTrue(c.remove && c.changeRole && !c.isAdmin)
        assertTrue(memberChoices(open, everything, bob, member.copy(schemeAdmin = true), "me").isAdmin)
        assertFalse(memberChoices(open, ChannelRights(), bob, member, "me").any)
    }

    @Test fun neverOneself() = assertFalse(memberChoices(open, everything, bob, member, "bob").any)

    @Test fun aGuestIsNoAdminButCanBeRemoved() {
        val guest = bob.copy(roles = "system_guest")
        val c = memberChoices(open, everything, guest, member.copy(schemeUser = false, schemeGuest = true), "me")
        assertTrue(c.remove)
        assertFalse(c.changeRole)
        assertTrue("and from the default channel too", memberChoices(square, everything, guest, null, "me").remove)
        assertFalse(memberChoices(square, everything, bob, member, "me").remove)
    }

    @Test fun aRoleTheServerDidNotTellIsNotOffered() {
        assertFalse(memberChoices(open, everything, bob, null, "me").changeRole)
        assertFalse(memberChoices(open, everything, bob, member.copy(schemeAdmin = null), "me").changeRole)
    }

    @Test fun aChannelTiedToGroupsKeepsItsPeople() {
        val tied = open.copy(groupConstrained = true)
        assertFalse(memberChoices(tied, everything, bob, member, "me").remove)
        assertTrue(memberChoices(tied, everything, bob.copy(isBot = true), member, "me").remove)
    }

    @Test fun whoCanLeave() {
        assertTrue(canLeave(open, guest = false))
        assertFalse(canLeave(square, guest = false))
        assertTrue(canLeave(square, guest = true))
        assertFalse(canLeave(open.copy(type = "G"), guest = false))
        assertFalse(canLeave(open.copy(type = "D"), guest = false))
    }

    // ---- its words

    @Test fun theLimitsAreMattermosts() {
        assertNull(channelFieldProblem(ChannelField.Name, "Plans"))
        assertNotNull(channelFieldProblem(ChannelField.Name, "  "))
        assertNull(channelFieldProblem(ChannelField.Name, " " + "a".repeat(64) + " "))
        assertNotNull(channelFieldProblem(ChannelField.Name, "a".repeat(65)))
        assertNull("nothing in it is fine", channelFieldProblem(ChannelField.Purpose, ""))
        assertNotNull(channelFieldProblem(ChannelField.Purpose, "a".repeat(251)))
        assertNull(channelFieldProblem(ChannelField.Header, "\uD83D\uDE80".repeat(1024)))
        assertNotNull(channelFieldProblem(ChannelField.Header, "a".repeat(1025)))
    }

    @Test fun anAddressIsSmallLettersAndNobodyElses() {
        assertNull(channelFieldProblem(ChannelField.Address, "plans-2_b"))
        for (bad in listOf("", "Plans", "-plans", "_a", "pl ans", "pläne", "a".repeat(65), "town-square", "taken")) {
            assertNotNull(bad, channelFieldProblem(ChannelField.Address, bad, setOf("taken")))
        }
    }

    @Test fun theCounts() {
        val stats = MattermostJson.parseToJsonElement("""{"channel_id":"c","member_count":12,"guest_count":1,"pinnedpost_count":3,"files_count":-1}""") as kotlinx.serialization.json.JsonObject
        assertEquals(ChannelCounts(12, 1, 3), channelCounts(stats))
        assertEquals("an older server leaves some out", ChannelCounts(2), channelCounts(kotlinx.serialization.json.JsonObject(mapOf("member_count" to JsonPrimitive(2)))))
        assertEquals("12 members, including 1 guest", membersLine(ChannelCounts(12, 1, 3)))
        assertEquals("5 members, including 2 guests", membersLine(ChannelCounts(5, 2)))
        assertEquals("1 member", membersLine(ChannelCounts(1, 0)))
        assertNull(membersLine(ChannelCounts()))
    }

    // ---- learning them

    private var channelRoles = "channel_user"
    private var rolesFail = false
    private val permissions = mutableMapOf("channel_user" to """["manage_public_channel_members"]""", "team_user" to "[]", "team_admin" to """["delete_public_channel"]""", "system_user" to "[]")
    private val server = FakeMattermost { a ->
        when {
            a.path == "/channels/c/members/me" -> ok("""{"channel_id":"c","user_id":"u-me","roles":"$channelRoles"}""")
            a.path == "/teams/t/members/me" -> ok("""{"team_id":"t","user_id":"u-me","roles":"team_user team_admin"}""")
            a.path == "/roles/names" && rolesFail -> refused(500, "Later")
            a.path == "/roles/names" -> ok(a.json.jsonArray.map { it.jsonPrimitive.content }.filter { it in permissions }
                .joinToString(",", "[", "]") { """{"name":"$it","permissions":${permissions[it]}}""" })
            else -> null
        }
    }
    private val keeper = server.repo.channelRights.also { server.repo.me.value = User(id = "u-me", roles = "system_user") }
    private fun asks() = server.asked.count { it.path == "/roles/names" }

    @Test fun rolesFromTheChannelTheTeamAndTheSystemCountTogether() = runBlocking {
        assertEquals(ChannelRights(people = true, archive = true), keeper.of(open))
        assertEquals(ChannelRights(people = true, archive = true), keeper.of(open))
        assertEquals("asked once", 1, asks())
    }

    @Test fun changedRolesAreAskedForAgain() = runBlocking {
        keeper.of(open)
        permissions["team_admin"] = "[]"
        assertTrue("kept for a while", keeper.of(open).archive)
        val before = keeper.changes.value
        keeper.forget()
        assertTrue("whoever shows them asks again", keeper.changes.value > before)
        assertFalse(keeper.of(open).archive)
        permissions["team_admin"] = """["delete_public_channel"]"""
        assertTrue("a page about it asks at once", keeper.of(open, fresh = true).archive)
        channelRoles = "channel_user channel_admin"
        permissions["channel_admin"] = """["manage_channel_roles"]"""
        server.repo.members.value = mapOf("c" to ChannelMember(channelId = "c", roles = "channel_user channel_admin"))
        assertTrue("only the new role is asked for", keeper.of(open).roles)
        assertEquals("""["channel_admin"]""", server.asked.last { it.path == "/roles/names" }.body)
    }

    @Test fun aServerThatDoesNotAnswerLeavesItOpen() = runBlocking {
        rolesFail = true
        assertFalse(keeper.of(open).known)
        rolesFail = false
        assertTrue("and is asked again the next time", keeper.of(open).known)
    }

    // ---- drawn at once with what the server last said

    /** The member panel's rows came in after its list and pushed it down: what they go by is known before it opens. */
    @Test fun whatTheServerLastSaidIsKnownWithoutAsking() = runBlocking {
        assertNull("nothing to go by yet", keeper.last(open))
        keeper.ask(open).join()
        assertEquals("asked ahead", 1, asks())
        assertEquals(ChannelRights(people = true, archive = true), keeper.last(open))
        keeper.forget()
        assertEquals("still drawn while it is asked again", ChannelRights(people = true, archive = true), keeper.last(open))
        assertEquals("looking doesn't ask", 1, asks())
        permissions["channel_user"] = "[]"
        assertEquals("the new answer takes its place", ChannelRights(archive = true), keeper.of(open))
        assertEquals(ChannelRights(archive = true), keeper.last(open))
        assertNull("of this channel, not of another", keeper.last(open.copy(id = "other")))
        assertFalse("an archived channel has nothing to manage, whatever was said", keeper.last(open.copy(deleteAt = 1))!!.any)
        assertFalse("nor has a direct message, which needs no answer", keeper.last(open.copy(id = "d", type = "D"))!!.any)
    }

    @Test fun whenTheServerDoesNotAnswerWhatItLastSaidHolds() = runBlocking {
        keeper.of(open)
        rolesFail = true
        permissions["team_admin"] = "[]"
        keeper.forget()
        assertEquals("the rows stay as they were", ChannelRights(people = true, archive = true), keeper.of(open))
        assertFalse("a page about them says that it didn't answer", keeper.of(open, fresh = true).known)
        assertEquals("no answer changes nothing", ChannelRights(people = true, archive = true), keeper.last(open))
        assertFalse("nor turns anybody away by an old answer", keeper.of(open, orLast = false).known)
        rolesFail = false
        assertFalse("and it is asked again the next time", keeper.of(open).archive)
    }

    private fun source(name: String) = java.io.File("src/main/java/ceo/villa/matty/$name").readText()

    @Test fun theMemberPanelOpensWithItsRows() {
        assertTrue("an open chat asks ahead", "repo.refreshChannelMembers(ch.id, maxAgeMs = 5 * 60_000L); repo.channelRights.ask(ch) }" in source("ui/chat/ChatScreen.kt"))
        assertTrue("whoever draws by the rights starts with what was last said", "mutableStateOf(if (fresh) null else ch?.let(repo.channelRights::last))" in source("ui/home/ManageChannelScreen.kt"))
        // The page that adds people turns away only by an answer the server gave for it.
        assertTrue("val rights = rememberChannelRights(ch, fresh = true)" in source("ui/home/ChannelPeopleScreens.kt").substringAfter("fun AddPeopleScreen(").substringBefore("ListPage("))
        val list = source("ui/home/MemberList.kt")
        assertTrue("the list waits for its rows", "if (l == null || !rightsHeard) { CenteredLoading(); return@Box }" in list)
        // But never for long: a server that is slow to answer still shows its people.
        assertTrue("withTimeoutOrNull(RIGHTS_WAIT_MS) { repo.channelRights.ask(ch).join() }" in source("ui/home/ChannelPeopleScreens.kt"))
    }

    @Test fun nothingIsAskedAboutADirectMessage() = runBlocking {
        assertFalse(keeper.of(open.copy(type = "G", teamId = "")).any)
        assertTrue(server.asked.isEmpty())
    }

    @Test fun othersMessagesAreDeletedOnlyByThoseWhoMay() = runBlocking {
        val repo = server.repo
        val dm = Channel(id = "d", type = "D", name = "u-bob__u-me")
        repo.channels.value = mapOf("c" to open, "d" to dm)
        repo.members.value = listOf("c", "d").associateWith { ChannelMember(channelId = it, roles = "channel_user") }
        assertFalse("an ordinary member", keeper.mayDeleteOthers("c"))
        permissions["team_admin"] = """["delete_others_posts"]"""
        keeper.forget()
        assertTrue("a team's admin", keeper.mayDeleteOthers("c"))
        assertTrue("a menu opens with the last answer", keeper.deletedOthers("c"))
        assertFalse("not in a direct message, which is in no team", keeper.mayDeleteOthers("d"))
        assertFalse(server.asked.any { it.path == "/teams//members/me" })
        repo.me.value = User(id = "u-me", roles = "system_user system_admin")
        permissions["system_admin"] = """["manage_system"]"""
        assertTrue("a system admin everywhere", keeper.mayDeleteOthers("d"))
        assertFalse("nowhere Matty doesn't have", keeper.mayDeleteOthers("gone"))
        repo.channels.value = mapOf("c" to open.copy(deleteAt = 5))
        assertFalse("nothing goes from an archived channel", keeper.mayDeleteOthers("c"))
        keeper.forget()
        assertFalse("changed roles are asked about first", keeper.deletedOthers("d"))
    }

    @Test fun withoutTheServersWordDeletingOthersIsNotOffered() = runBlocking {
        server.repo.channels.value = mapOf("c" to open)
        permissions["team_admin"] = """["delete_others_posts"]"""
        rolesFail = true
        assertFalse(keeper.mayDeleteOthers("c"))
        rolesFail = false
        assertTrue(keeper.mayDeleteOthers("c"))
    }

    @Test fun theQuestionNamesWhoseMessageItIs() {
        assertEquals("Delete message?", deleteQuestion(null))
        assertEquals("Delete the message by Alice?", deleteQuestion("Alice"))
    }

    @Test fun roleListsAreReadWordByWord() = assertEquals(listOf("a", "b", "c"), roleNames("a b", "", " b  c "))
}
