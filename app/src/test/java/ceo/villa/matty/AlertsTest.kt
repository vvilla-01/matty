package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.WsEvent
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which of the messages that come over the live connection alert the reader. */
class AlertsTest {
    private val servers = ArrayList<FakeMattermost>()

    @After fun stop() = servers.forEach { it.close() }

    /** A session of "me" in a channel "c" and a direct message "d", threads folded; "quiet" ones are muted. */
    private fun session(everyDm: Boolean = true): FakeMattermost = FakeMattermost(everyDm = everyDm) { null }.also { server ->
        servers += server
        val repo = server.repo
        repo.config.value = mapOf("CollapsedThreads" to "always_on")
        repo.me.value = User(id = "u-me", username = "me")
        repo.channels.value = listOf("c" to "O", "quiet c" to "O", "d" to "D", "quiet d" to "D", "g" to "G", "quiet g" to "G")
            .associate { (id, type) -> id to Channel(id = id, teamId = if (type == "O") "t1" else "", type = type) }
        repo.members.value = repo.channels.value.mapValues { (id, _) ->
            ChannelMember(channelId = id, userId = "u-me", notifyProps = if (id.startsWith("quiet")) mapOf("mark_unread" to "mention") else emptyMap())
        }
        server.scope.launch { repo.alerts.collect { (post, _) -> heard += post.message } }
    }

    private val heard = ArrayList<String>()
    private var written = 0

    /** Bob writes [text] in [channel], and the event names the reader as Mattermost does. */
    private fun FakeMattermost.bob(text: String, channel: String, root: String = "", named: Boolean = channel.last() != 'c', follows: Boolean = false, type: String = "") {
        val post = Post(id = "p${++written}", channelId = channel, rootId = root, userId = "u-bob", type = type, message = text, createAt = 10L + written)
        repo.handle(WsEvent("posted", buildJsonObject {
            put("post", MattermostJson.encodeToString(Post.serializer(), post))
            put("channel_type", repo.channels.value.getValue(channel).type)
            if (named) put("mentions", "[\"u-me\"]")
            if (follows) put("followers", "[\"u-me\"]")
        }, buildJsonObject { put("channel_id", channel) }, 1))
    }

    private fun FakeMattermost.status(status: String) =
        repo.handle(WsEvent("status_change", buildJsonObject { put("user_id", "u-me"); put("status", status) }, JsonObject(emptyMap()), 1))

    @Test fun aMentionADirectMessageAndAReplyInAThreadFollowedAlert() {
        val s = session()
        s.bob("hello", "c")
        s.bob("@me look", "c", named = true)
        s.bob("direct", "d")
        s.bob("group", "g")
        s.bob("reply", "c", root = "r", follows = true)
        s.bob("somebody else's thread", "c", root = "r2")
        s.bob("@me in a thread", "c", root = "r", named = true, follows = true)
        s.bob("bob joined", "c", named = true, type = "system_join_channel")
        assertEquals(listOf("@me look", "direct", "group", "reply", "@me in a thread"), heard)
    }

    @Test fun aMutedConversationAlertsOfNothing() {
        val s = session()
        s.bob("@me look", "quiet c", named = true)
        s.bob("direct", "quiet d")
        s.bob("group", "quiet g")
        s.bob("reply", "quiet c", root = "r", follows = true)
        assertEquals(emptyList<String>(), heard)
    }

    @Test fun doNotDisturbAndOutOfOfficeHoldEveryAlertBack() {
        val s = session()
        fun all() {
            s.bob("@me look", "c", named = true)
            s.bob("direct", "d")
            s.bob("reply", "c", root = "r", follows = true)
        }
        for (quiet in listOf("dnd", "ooo")) { s.status(quiet); all() }
        assertEquals(emptyList<String>(), heard)
        for (there in listOf("online", "away", "offline")) { heard.clear(); s.status(there); all(); assertEquals(there, listOf("@me look", "direct", "reply"), heard) }
    }

    @Test fun withoutEveryDirectMessageOnlyThoseWithTheReadersNameAlert() {
        val s = session(everyDm = false)
        s.bob("direct", "d")
        s.bob("group", "g")
        s.bob("reply", "d", root = "r", follows = true)
        s.bob("are you there, @me?", "d")
        s.bob("@channel lunch", "g")
        s.bob("@me look", "quiet d")
        s.bob("@me in the channel", "c", named = true)
        assertEquals(listOf("are you there, @me?", "@channel lunch", "@me in the channel"), heard)
    }

    @Test fun whatIsOnScreenDoesNotAlert() {
        val s = session()
        s.repo.activeChannelId.value = "d"
        s.repo.threadOnTop("r", true)
        s.bob("direct", "d")
        s.bob("reply", "c", root = "r", follows = true)
        s.bob("other thread", "c", root = "r2", follows = true)
        assertEquals(listOf("other thread"), heard)
        s.repo.appInForeground = false
        s.bob("direct again", "d")
        s.bob("reply again", "c", root = "r", follows = true)
        s.repo.appInForeground = true
        s.repo.threadOnTop("r", false)
        s.bob("reply, the thread closed", "c", root = "r", follows = true)
        assertEquals(listOf("other thread", "direct again", "reply again", "reply, the thread closed"), heard)
    }

}
