package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.WsEvent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a fresh connection asks for, since nothing that happened meanwhile is told again: the open
 * conversation's messages.
 */
class BackOnlineTest {
    private var answer: (Asked) -> Reply? = { null }
    private val server = FakeMattermost(startWait = { }) { a ->
        answer(a) ?: when {
            a.path == "/users/me/teams" -> ok("""[{"id":"t1","name":"t1","display_name":"T"}]""")
            a.path == "/users/me/teams/t1/channels" -> ok("""[{"id":"c","team_id":"t1","type":"O","name":"c","display_name":"C"}]""")
            "/teams/" in a.path || a.path == "/emoji" -> ok("[]")
            else -> null
        }
    }
    private val repo = server.repo

    init {
        repo.teams.value = listOf(Team(id = "t1"))
        repo.channels.value = mapOf("c" to Channel(id = "c", teamId = "t1", type = "O"))
    }

    @After fun stop() = server.close()

    private fun until(what: String, test: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!test()) { assertTrue(what, System.nanoTime() < end); Thread.sleep(5) }
    }

    private fun told(name: String, data: JsonObject) = repo.handle(WsEvent(name, data, JsonObject(emptyMap()), 1))
    private fun posted(id: String, at: Long) = told("posted", buildJsonObject {
        put("channel_type", "O"); put("post", """{"id":"$id","channel_id":"c","user_id":"bob","create_at":$at,"update_at":$at,"message":"$id"}""")
    })

    private fun page(vararg posts: Pair<String, Long>) = ok(posts.sortedByDescending { it.second }.let { l ->
        """{"order":[${l.joinToString(",") { "\"${it.first}\"" }}],"posts":{${l.joinToString(",") { (id, at) -> "\"$id\":{\"id\":\"$id\",\"channel_id\":\"c\",\"create_at\":$at,\"update_at\":$at}" }}}}"""
    })

    /** "c" open with one message, or none; "m" is written while the connection is away, and the first [lost] answers about it don't come. */
    private fun missedOne(lost: Int, empty: Boolean = false) {
        var left = 0
        answer = { a ->
            when {
                a.path != "/channels/c/posts" -> null
                left > 0 -> { left--; refused(502, "Bad gateway") }
                "since=" in a.query -> page("m" to 12L)
                server.asked.count { it.path == "/channels/c/posts" } == 1 -> if (empty) page() else page("a" to 9L)
                else -> page("m" to 12L, "a" to 9L)
            }
        }
        runBlocking { repo.openChannel("c") }
        assertEquals(if (empty) emptyList() else listOf("a"), order())
        left = lost
        runBlocking { repo.resync() }
    }

    private fun order() = repo.timelines.value.getValue("c").order

    @Test(timeout = 60_000) fun theOpenConversationIsAskedForBeforeAnythingElse() {
        var held: List<String>? = null
        answer = { a ->
            when {
                a.path == "/users/me/teams" -> { until("there while the teams are still to come") { "m" in order() }; held = order(); null }
                a.path != "/channels/c/posts" -> null
                "since=" in a.query -> page("m" to 12L)
                else -> page("a" to 9L)
            }
        }
        runBlocking { repo.openChannel("c"); repo.resync() }
        assertEquals(listOf("m", "a"), held)
        assertEquals("asked once", 1, server.asked.count { "since=" in it.query })
    }

    @Test(timeout = 60_000) fun oneLostAnswerIsAskedForAgainAtOnce() {
        missedOne(lost = 1)
        assertEquals(listOf("m", "a"), order())
        assertNull(repo.gaps.value["c"])
    }

    @Test(timeout = 60_000) fun theMissedMessagesAreAskedForUntilTheyCome() {
        missedOne(lost = 2)
        posted("n", 20)
        assertEquals("one that comes meanwhile", listOf("n", "a"), order())
        until("asked for again by itself") { "m" in order() }
        assertEquals(listOf("n", "m", "a"), order())
        until("whole again") { repo.gaps.value["c"] == null }
    }

    @Test(timeout = 60_000) fun aConversationThatWasEmptyIsAskedForUntilItComes() {
        missedOne(lost = 1, empty = true)
        posted("n", 20)
        assertEquals(listOf("n"), order())
        until("asked for again by itself") { "m" in order() }
        assertTrue(order().containsAll(listOf("m", "a")))
    }

    @Test(timeout = 60_000) fun onceTheConversationIsLeftNothingMoreIsAskedForIt() {
        missedOne(lost = 2)
        repo.activeChannelId.value = null
        val asked = server.asked.count { it.path == "/channels/c/posts" }
        Thread.sleep(3_500)
        assertEquals(asked, server.asked.count { it.path == "/channels/c/posts" })
        runBlocking { repo.openChannel("c") }
        until("opened again") { "m" in order() }
    }
}
