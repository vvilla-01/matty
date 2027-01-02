package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostMetadata
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * The routes of a stream's chat (from 4.17.0). Its messages are posts in a channel that nobody is a
 * member of, so Mattermost's own API is never asked about them: everything goes through the plugin.
 */

/** `GET /stream-chat`: the latest messages, oldest first. [room] is which chat this is, empty while nobody has written anything; [moderate], whether the reader may delete anybody's message; [lasts], from 4.18.0, how many milliseconds after it was sent each message is deleted, where that is done one by one, as in the chat of a 24/7 channel it can be. */
@Serializable
data class VnStreamChat(
    val handle: String = "",
    val room: String = "",
    val moderate: Boolean = false,
    val lasts: Long = 0,
    val posts: List<VnChatPost> = emptyList(),
)

/** One message, in the shape of Mattermost's own posts, with its writer's [username] and the name to show, [who], for an app that hasn't met them. */
@Serializable
data class VnChatPost(
    val id: String = "",
    @SerialName("create_at") val createAt: Long = 0,
    @SerialName("update_at") val updateAt: Long = 0,
    @SerialName("edit_at") val editAt: Long = 0,
    @SerialName("user_id") val userId: String = "",
    val message: String = "",
    /** What was typed, where [message] has its pictures going through Mattermost's image proxy. */
    @SerialName("message_source") val messageSource: String = "",
    @SerialName("pending_post_id") val pendingPostId: String = "",
    val metadata: PostMetadata = PostMetadata(),
    val username: String = "",
    val who: String = "",
) {
    /** As the chat draws it. */
    val post: Post by lazy { Post(id = id, createAt = createAt, updateAt = updateAt, editAt = editAt, userId = userId, message = message, pendingPostId = pendingPostId, metadata = metadata) }
    /** The words as their writer typed them. */
    val typed: String get() = messageSource.ifEmpty { message }
}

/** `streamChat` in `GET /me`, for somebody linked while the server has chats: whether the streams of theirs have one. */
@Serializable
data class VnMeStreamChat(val on: Boolean = true)

/** The chat of [handle], or null when the copy held under [tag] is still current. Asking is also how the server learns that somebody is looking. */
internal suspend fun VillaNetApi.streamChat(handle: String, tag: String?): VillaNetApi.Tagged<VnStreamChat>? =
    conditional("/stream-chat?handle=${enc(handle)}", tag, VnStreamChat.serializer())

/** [key] is a word of this phone's own that comes back with the message, in the event too. */
internal suspend fun VillaNetApi.sayInStreamChat(handle: String, message: String, key: String): VnChatPost? =
    post("/stream-chat", buildJsonObject { put("handle", handle); put("message", message); put("pending_post_id", key) }, VnChatPost.serializer())

internal suspend fun VillaNetApi.editInStreamChat(handle: String, id: String, message: String): VnChatPost? =
    put("/stream-chat", buildJsonObject { put("handle", handle); put("id", id); put("message", message) }, VnChatPost.serializer())

internal suspend fun VillaNetApi.deleteInStreamChat(handle: String, id: String) {
    delete<JsonObject>("/stream-chat?handle=${enc(handle)}&id=${enc(id)}", null)
}

internal suspend fun VillaNetApi.reactInStreamChat(handle: String, id: String, emoji: String, on: Boolean): VnChatPost? =
    post("/stream-chat/reaction", buildJsonObject { put("handle", handle); put("id", id); put("emoji_name", emoji); put("on", on) }, VnChatPost.serializer())

/** Whether the reader's streams have a chat, this one and later ones. */
internal suspend fun VillaNetApi.streamChatOn(on: Boolean) {
    put<JsonObject>("/me/stream-chat", buildJsonObject { put("on", on) }, null)
}
