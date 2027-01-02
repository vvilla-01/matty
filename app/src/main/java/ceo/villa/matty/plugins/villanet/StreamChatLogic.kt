package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.Reaction
import ceo.villa.matty.data.api.shallowJson
import ceo.villa.matty.data.api.str
import ceo.villa.matty.data.repo.SendState
import ceo.villa.matty.ui.chat.timeLabel
import kotlinx.serialization.json.JsonObject

/*
 * What the chat of a stream is made of, without a screen, a clock or a server (the plugin's
 * contract/README.md, "Chatting with a stream"): how a read and what was told meanwhile become one list.
 */

/** As many messages as the server hands over at once, and as many characters as it takes in one, counted as people count them. */
internal const val CHAT_PAGE = 200
internal const val CHAT_MOST = 4000

/** Kept at most, in a chat that runs all evening. */
internal const val CHAT_KEPT = 600

/** A message of the reader's own that the server hasn't answered for yet, or that it refused, with [trouble] saying why. */
internal data class ChatWaiting(val key: String, val message: String, val at: Long, val trouble: String? = null) {
    /** A colon is in no id of the server's: the rows know by it that a message isn't there yet. */
    val id: String get() = "stream:$key"
}

/** The chat of the stream [handle] as it stands. [loaded] once it was read at all; [trouble], why not, when that failed. */
internal data class StreamTalk(
    val handle: String = "",
    val room: String = "",
    val moderate: Boolean = false,
    /** As [VnStreamChat.clears]. */
    val clears: Long = 0,
    val loaded: Boolean = false,
    val trouble: String? = null,
    /** Oldest first. */
    val posts: List<VnChatPost> = emptyList(),
    val waiting: List<ChatWaiting> = emptyList(),
) {
    /** As a list that grows from the bottom draws it: newest first, and the reader's own that aren't there yet below all. */
    fun newestFirst(myId: String): List<Post> =
        waiting.asReversed().map { Post(id = it.id, createAt = it.at, updateAt = it.at, userId = myId, message = it.message) } + posts.asReversed().map { it.post }

    val sending: Map<String, SendState> get() = waiting.associate { it.id to if (it.trouble == null) SendState.Sending else SendState.Failed }
}

/** What came by event since the read being answered was asked: messages the answer may not know of yet, and deleted ones it may still have. */
internal class Meanwhile {
    val told = HashSet<String>()
    val deleted = HashSet<String>()
}

/** With an id as the server gives them. One of a row that waits ([ChatWaiting.id]) would be in the list twice, which the list can't draw. */
private val VnChatPost.real: Boolean get() = id.isNotEmpty() && ':' !in id

private val inOrder = compareBy<VnChatPost>({ it.createAt }, { it.id })

private fun List<ChatWaiting>.without(arrived: List<VnChatPost>): List<ChatWaiting> {
    if (isEmpty()) return this
    val keys = arrived.mapNotNullTo(HashSet()) { it.pendingPostId.ifEmpty { null } }
    return if (keys.isEmpty()) this else filter { it.key !in keys }
}

/**
 * The chat after a read. The answer is the latest [CHAT_PAGE] messages: what is older than all of
 * them stays, unless this answer stands for the [whole] chat, as older ones may have been deleted
 * without a word. What it lacks otherwise is gone, unless it was told of while the read was out.
 */
internal fun StreamTalk.withPage(page: VnStreamChat, meanwhile: Meanwhile, whole: Boolean = false): StreamTalk {
    val read = page.posts.filter { it.real }
    val held = if (page.room == room) posts.associateBy { it.id } else emptyMap()
    val oldest = if (whole || read.size < CHAT_PAGE) Long.MIN_VALUE else read.minOf { it.createAt }
    val all = held.filterValues { it.createAt < oldest || it.id in meanwhile.told }.toMutableMap()
    for (p in read) if (p.id !in meanwhile.deleted) all[p.id] = held[p.id]?.takeIf { it.updateAt > p.updateAt } ?: p
    val list = all.values.sortedWith(inOrder).takeLast(CHAT_KEPT)
    return copy(room = page.room, moderate = page.moderate, clears = page.clears, loaded = true, trouble = null, posts = list, waiting = waiting.without(list))
}

/** The chat with one message more, or a newer look at one it has. */
internal fun StreamTalk.withPost(p: VnChatPost): StreamTalk {
    if (!p.real || posts.any { it.id == p.id && it.updateAt > p.updateAt }) return this
    return copy(posts = (posts.filter { it.id != p.id } + p).sortedWith(inOrder).takeLast(CHAT_KEPT), waiting = waiting.without(listOf(p)))
}

internal fun StreamTalk.withoutPost(id: String): StreamTalk = copy(posts = posts.filter { it.id != id })

/** [me]'s reaction on [id] as it will be, shown before the server has answered. */
internal fun StreamTalk.reacted(id: String, me: String, emoji: String, on: Boolean, at: Long): StreamTalk = copy(posts = posts.map { p ->
    if (p.id != id) return@map p
    val others = p.metadata.reactions.orEmpty().filterNot { it.userId == me && it.emojiName == emoji }
    p.copy(metadata = p.metadata.copy(reactions = if (on) others + Reaction(me, id, emoji, at) else others))
})

internal fun StreamTalk.reactedBy(id: String, me: String, emoji: String): Boolean =
    posts.firstOrNull { it.id == id }?.metadata?.reactions.orEmpty().any { it.userId == me && it.emojiName == emoji }

/** What a chat without a message says. One that is deleted every day says at what time, this phone's. */
internal fun chatHello(clears: Long): String =
    "Everybody who watches can read and write here. It's deleted ${if (clears > 0) "every day at ${timeLabel(clears)}" else "when the stream ends"}."

/** What the event `stream_chat` says: one of [post] and [deleted], which is the last chat itself where all of it went while its stream goes on. */
internal class ChatNews(val handle: String, val room: String, val post: VnChatPost?, val deleted: String?, /** As [VnStreamChat.clears], of the chat after that one. */ val clears: Long = 0) {
    /** The chat that is over, if that is what it says. */
    val over: String? get() = deleted.takeIf { room.isEmpty() }
}

/** Null for anything else than the contract has. */
internal fun chatNews(data: JsonObject): ChatNews? {
    val handle = data.str("handle") ?: return null
    val room = data.str("room") ?: return null
    data.str("deleted")?.takeIf { it.isNotEmpty() }?.let { return ChatNews(handle, room, null, it, data.str("clears")?.toLongOrNull() ?: 0) }
    val post = data.str("post")?.let { runCatching { MattermostJson.decodeFromString(VnChatPost.serializer(), shallowJson(it)) }.getOrNull() }
    return if (post == null || post.id.isEmpty()) null else ChatNews(handle, room, post, null)
}

/** Why [message] can't be sent, or null. Counted as the server counts it: an emoji is one character, not two. */
internal fun chatTooLong(message: String): String? {
    val n = message.codePointCount(0, message.length)
    return if (n <= CHAT_MOST) null else "A message here can have ${"%,d".format(java.util.Locale.US, CHAT_MOST)} characters. This one has ${"%,d".format(java.util.Locale.US, n)}."
}
