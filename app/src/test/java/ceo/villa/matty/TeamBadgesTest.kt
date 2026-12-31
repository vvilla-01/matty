package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.repo.ChannelUnread
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The mark on every team in the rail is what its own channels add up to, the open team's and the others' alike. */
class TeamBadgesTest {
    private var answer: (path: String) -> Reply? = { null }
    private val server = FakeMattermost { answer(it.path) }
    private val repo = server.repo

    @After fun stop() = server.close()

    private fun channel(id: String, team: String, total: Long, roots: Long = total) = Channel(id = id, teamId = team, type = if (team.isEmpty()) "D" else "O", totalMsgCount = total, totalMsgCountRoot = roots)
    private fun member(id: String, read: Long, roots: Long = read, mentions: Long = 0, mentionsInRoots: Long = mentions, muted: Boolean = false) = ChannelMember(
        channelId = id, userId = "u-me", msgCount = read, msgCountRoot = roots, mentionCount = mentions, mentionCountRoot = mentionsInRoots,
        notifyProps = if (muted) mapOf("mark_unread" to "mention") else emptyMap(),
    )

    private fun marks(collapsed: Boolean = repo.collapsedThreads) =
        repo.teamUnreads(repo.channels.value.values, repo.members.value, collapsed).mapValues { (_, u) -> u.unread to u.mentions }

    @Test fun aTeamIsMarkedByItsOwnChannels() {
        repo.channels.value = listOf(
            channel("read", "t1", 5), channel("also read", "t1", 9), channel("new", "t2", 5), channel("named", "t2", 7), channel("named too", "t2", 7),
            channel("quiet", "t3", 5), channel("quiet but named", "t4", 5), channel("reply", "t5", 5, roots = 2), channel("not in it", "t6", 5), channel("dm", "", 5),
        ).associateBy { it.id }
        repo.members.value = listOf(
            member("read", 5), member("also read", 9), member("new", 4), member("named", 5, mentions = 2), member("named too", 7, mentions = 1),
            member("quiet", 1, muted = true), member("quiet but named", 1, mentions = 1, muted = true), member("reply", 3, roots = 2, mentions = 1, mentionsInRoots = 0), member("dm", 1, mentions = 4),
        ).associateBy { it.channelId }
        val others = mapOf("t1" to (false to 0L), "t2" to (true to 3L), "t3" to (false to 0L), "t4" to (false to 1L), "t6" to (false to 0L))
        assertEquals(others + ("t5" to (true to 1L)), marks(collapsed = false))
        assertEquals("with collapsed threads a reply counts in its thread", others + ("t5" to (false to 0L)), marks(collapsed = true))
        assertEquals(emptyMap<String, ChannelUnread>(), repo.teamUnreads(emptyList(), emptyMap()))
    }

    private fun event(name: String, channel: String, data: JsonObject, team: String = "") =
        repo.handle(WsEvent(name, data, JsonObject(mapOf("channel_id" to JsonPrimitive(channel), "team_id" to JsonPrimitive(team))), 1))

    private var written = 0
    private fun posted(channel: String, team: String, root: String = "", named: Boolean = false) = event("posted", channel, buildJsonObject {
        put("post", MattermostJson.encodeToString(Post.serializer(), Post(id = "p${++written}", channelId = channel, rootId = root, userId = "u-bob", message = "a", createAt = 5L + written)))
        put("team_id", team)
        if (named) put("mentions", "[\"u-me\"]")
    })

    @Test fun anotherTeamIsMarkedAsSomethingIsWrittenThereAndNoLongerOnceItIsRead() {
        repo.teams.value = listOf(Team(id = "t1"), Team(id = "t2"))
        repo.currentTeamId.value = "t1"
        repo.config.value = mapOf("CollapsedThreads" to "always_on")
        repo.channels.value = listOf(channel("here", "t1", 5), channel("there", "t2", 5), channel("quiet", "t2", 5)).associateBy { it.id }
        repo.members.value = listOf(member("here", 5), member("there", 5), member("quiet", 5, muted = true)).associateBy { it.channelId }
        val none = mapOf("t1" to (false to 0L), "t2" to (false to 0L))
        posted("quiet", "t2")
        assertEquals("a muted channel is quiet", none, marks())
        posted("there", "t2", root = "r")
        assertEquals("a reply counts in its thread", none, marks())
        posted("there", "t2")
        assertEquals(none + ("t2" to (true to 0L)), marks())
        posted("there", "t2", named = true)
        assertEquals(none + ("t2" to (true to 1L)), marks())
        event("channel_viewed", "there", buildJsonObject { put("channel_id", "there") })
        assertEquals("read here or elsewhere", none, marks())
        assertTrue("the channels are held, so nothing is asked for it", server.asked.none { it.path.endsWith("/unread") })
    }

    @Test(timeout = 60_000) fun aMessageMarkedUnreadElsewhereMarksItsTeam() {
        val there = channel("there", "t2", 5)
        repo.teams.value = listOf(Team(id = "t1"), Team(id = "t2"))
        repo.currentTeamId.value = "t1"
        repo.channels.value = listOf(channel("here", "t1", 5), there).associateBy { it.id }
        repo.members.value = listOf(member("here", 5), member("there", 5)).associateBy { it.channelId }
        answer = { path ->
            when {
                path.endsWith("/teams/t2/channels") -> ok(MattermostJson.encodeToString(ListSerializer(Channel.serializer()), listOf(there)))
                path.endsWith("/teams/t2/channels/members") -> ok(MattermostJson.encodeToString(ListSerializer(ChannelMember.serializer()), listOf(member("there", 3, mentions = 1))))
                "/teams/" in path -> ok("[]")
                else -> null
            }
        }
        event("post_unread", "there", buildJsonObject { put("msg_count", 3); put("post_id", "p") }, team = "t2")
        while (marks()["t2"]?.first != true) Thread.sleep(10)
        assertEquals(mapOf("t1" to (false to 0L), "t2" to (true to 1L)), marks())
        assertTrue("only its team is read", server.asked.toList().none { "/teams/t1/" in it.path })
    }

    @Test fun theRailShowsThem() {
        val rail = File("src/main/java/ceo/villa/matty/ui/home/Sidebar.kt").readText().substringAfter("fun ServerRail(").substringBefore("\n}\n")
        assertTrue("val unreads = remember(channels, members, crt) { repo.teamUnreads(channels.values, members, crt) }" in rail)
        assertTrue("val u = unreads[t.id]" in rail && "unread = u?.unread == true, mentions = u?.mentions?.toInt() ?: 0" in rail)
    }
}
