package ceo.villa.matty.data.api

import ceo.villa.matty.data.net.TILE_MOST_BYTES
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/*
 * Mattermost REST v4 models. Only the fields Matty uses are declared; the shared Json
 * instance ignores the rest, so new server fields never break parsing.
 */

@Serializable
data class User(
    val id: String,
    val username: String = "",
    @SerialName("first_name") val firstName: String = "",
    @SerialName("last_name") val lastName: String = "",
    val nickname: String = "",
    val email: String = "",
    val position: String = "",
    val roles: String = "",
    val locale: String = "",
    val timezone: Map<String, String> = emptyMap(),
    val props: Map<String, String> = emptyMap(),
    @SerialName("last_picture_update") val lastPictureUpdate: Long = 0,
    @SerialName("is_bot") val isBot: Boolean = false,
    @SerialName("bot_description") val botDescription: String = "",
    /** When the account was made: the order name colours are handed out in. */
    @SerialName("create_at") val createAt: Long = 0,
    @SerialName("update_at") val updateAt: Long = 0,
    @SerialName("delete_at") val deleteAt: Long = 0,
    /** How they sign in: "" or "email" for an email and password, else the service (gitlab, ldap, saml…). */
    @SerialName("auth_service") val authService: String = "",
    /** Two-factor is on. Mattermost leaves it out when it is off. */
    @SerialName("mfa_active") val mfaActive: Boolean = false,
    /** Their notification preferences: only the signed-in person's own come with it. */
    @SerialName("notify_props") val notifyProps: NotifyProps = NotifyProps(),
) {
    val fullName: String get() = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")

    /** Discord-style display name: nickname, then full name, then username. Always one line. */
    val displayName: String
        get() = oneLineName(nickname).ifEmpty { oneLineName(fullName).ifEmpty { username } }

    val isSystemAdmin: Boolean get() = roles.split(' ').contains("system_admin")

    val customStatus: CustomStatus?
        get() = props["customStatus"]?.takeIf { it.isNotBlank() }?.let {
            runCatching { MattermostJson.decodeFromString(CustomStatus.serializer(), it) }.getOrNull()
        }?.let { if (it.emoji.isEmpty() || EMOJI_NAME.matches(it.emoji)) it else it.copy(emoji = "") }?.takeIf { it.isActive() }

    /** IANA zone the user shows to others, honoring automatic vs manual timezone. */
    val zoneId: String?
        get() = if (timezone["useAutomaticTimezone"] == "true") timezone["automaticTimezone"]?.ifBlank { null }
        else timezone["manualTimezone"]?.ifBlank { null }
}

/**
 * One of somebody's sign-ins, as a system admin reads them: when it was made, when it was last
 * used, and what the server noted of the device ([props]). Its token, its device id and every
 * other prop are never read, and its id is never printed.
 */
@Serializable
data class Session(
    val id: String = "",
    @SerialName("create_at") val createAt: Long = 0,
    @SerialName("last_activity_at") val lastActivityAt: Long = 0,
    val props: SessionProps = SessionProps(),
) {
    override fun toString(): String = "Session(lastActivityAt=$lastActivityAt, props=$props)"
}

/** What the server noted of a session's device when it was made; [type] is "UserAccessToken" for a personal access token's. */
@Serializable
data class SessionProps(
    val platform: String = "",
    val os: String = "",
    val browser: String = "",
    val type: String = "",
)

/**
 * The end of the User-Agent of Matty's requests, and of the GitLab sign-in's web view. Mattermost keeps
 * the word after "Mattermost/" in the browser it notes of a session ([MATTY_BROWSER]), and that is
 * how the list of somebody's sign-ins knows Matty. Matty Plasma says the same.
 */
const val MATTY_AGENT_MARK = "Mattermost/Matty"

/** What the server notes as the browser of a session made by an agent that ends in [MATTY_AGENT_MARK]. */
const val MATTY_BROWSER = "Desktop App/Matty"

/** The User-Agent of a Matty of [version] on Android [release]. The Matty Plugin reads the version from its first word. */
fun mattyAgent(version: String, release: String): String = "Matty/$version (Android $release; Mattermost client) $MATTY_AGENT_MARK"

/** What of a person's Mattermost notification preferences Matty reads. */
@Serializable
data class NotifyProps(
    /** When Mattermost sends them mobile pushes: "all", "mention" or "none". */
    val push: String = "",
)

/**
 * Somebody's own [name] on one line, as Matty Plasma and the plugin write it: a line break is a space, and
 * marks that turn the text's direction are left out. Mattermost keeps both in a name.
 */
internal fun oneLineName(name: String): String {
    fun gap(c: Char) = c.isWhitespace() || c.isISOControl()
    fun turns(c: Char) = c == '\u061C' || c == '\u200E' || c == '\u200F' || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069'
    if (name.none { it != ' ' && (gap(it) || turns(it)) }) return name.trim()
    return buildString(name.length) {
        for (c in name) when {
            gap(c) -> if (isNotEmpty() && last() != ' ') append(' ')
            !turns(c) -> append(c)
        }
    }.trimEnd()
}

/** What an emoji can be called; anything else in a status is no emoji. */
private val EMOJI_NAME = Regex("[A-Za-z0-9_+-]{1,80}")

@Serializable
data class CustomStatus(
    val emoji: String = "",
    val text: String = "",
    val duration: String = "",
    @SerialName("expires_at") val expiresAt: String = "",
) {
    fun isActive(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (emoji.isBlank() && text.isBlank()) return false
        if (expiresAt.isBlank() || duration == "dont_clear") return true
        val t = runCatching { java.time.Instant.parse(expiresAt).toEpochMilli() }.getOrNull() ?: return true
        // Go's zero time means "never".
        return t <= 0 || t > nowMs || expiresAt.startsWith("0001")
    }
}

@Serializable
data class UserStatus(
    @SerialName("user_id") val userId: String,
    val status: String = "offline",
    val manual: Boolean = false,
    @SerialName("last_activity_at") val lastActivityAt: Long = 0,
)

@Serializable
data class Team(
    val id: String,
    @SerialName("display_name") val displayName: String = "",
    val name: String = "",
    val description: String = "",
    val type: String = "O",
    @SerialName("last_team_icon_update") val lastTeamIconUpdate: Long = 0,
    @SerialName("allow_open_invite") val allowOpenInvite: Boolean = false,
    @SerialName("delete_at") val deleteAt: Long = 0,
)

@Serializable
data class Channel(
    val id: String,
    @SerialName("team_id") val teamId: String = "",
    val type: String = "O",
    @SerialName("display_name") val displayName: String = "",
    val name: String = "",
    val header: String = "",
    val purpose: String = "",
    @SerialName("last_post_at") val lastPostAt: Long = 0,
    @SerialName("last_root_post_at") val lastRootPostAt: Long = 0,
    @SerialName("total_msg_count") val totalMsgCount: Long = 0,
    @SerialName("total_msg_count_root") val totalMsgCountRoot: Long = 0,
    @SerialName("creator_id") val creatorId: String = "",
    /** When its name, header, purpose or kind last changed. */
    @SerialName("update_at") val updateAt: Long = 0,
    @SerialName("delete_at") val deleteAt: Long = 0,
    /** Only people of the groups it is tied to may be in it, and nobody is removed by hand. Null on most servers. */
    @SerialName("group_constrained") val groupConstrained: Boolean = false,
) {
    val isDirect get() = type == "D"
    val isGroup get() = type == "G"
    val isPrivate get() = type == "P"
    val isDmOrGm get() = type == "D" || type == "G"

    /** This channel, with what is counted in it from [known]. */
    fun countedAs(known: Channel) = copy(
        lastPostAt = known.lastPostAt, lastRootPostAt = known.lastRootPostAt,
        totalMsgCount = known.totalMsgCount, totalMsgCountRoot = known.totalMsgCountRoot,
    )

    /**
     * This channel as an answer has it, or [known], which an event changed while that answer was on
     * its way: whichever changed last, and the higher counts.
     */
    fun newerOf(known: Channel) = (if (known.updateAt > updateAt) known else this).copy(
        lastPostAt = maxOf(lastPostAt, known.lastPostAt), lastRootPostAt = maxOf(lastRootPostAt, known.lastRootPostAt),
        totalMsgCount = maxOf(totalMsgCount, known.totalMsgCount), totalMsgCountRoot = maxOf(totalMsgCountRoot, known.totalMsgCountRoot),
    )

    /** For a DM channel named "<a>__<b>", the other participant's id. */
    fun otherUserId(myId: String): String? =
        if (!isDirect) null else name.split("__").firstOrNull { it != myId } ?: myId
}

@Serializable
data class ChannelMember(
    @SerialName("channel_id") val channelId: String,
    @SerialName("user_id") val userId: String = "",
    val roles: String = "",
    @SerialName("last_viewed_at") val lastViewedAt: Long = 0,
    @SerialName("msg_count") val msgCount: Long = 0,
    @SerialName("msg_count_root") val msgCountRoot: Long = 0,
    @SerialName("mention_count") val mentionCount: Long = 0,
    @SerialName("mention_count_root") val mentionCountRoot: Long = 0,
    @SerialName("notify_props") val notifyProps: Map<String, String> = emptyMap(),
    /** An ordinary member, a channel admin, a guest: null when the server didn't say. */
    @SerialName("scheme_user") val schemeUser: Boolean? = null,
    @SerialName("scheme_admin") val schemeAdmin: Boolean? = null,
    @SerialName("scheme_guest") val schemeGuest: Boolean? = null,
) {
    val isMuted: Boolean get() = notifyProps["mark_unread"] == "mention"

    /**
     * This record as an answer has it, with how far the reader has read as in [known], which an event changed
     * while that answer was on its way, unless the answer is further. Where the two differ, the team is read
     * once more (ChatRepository.loadTeam).
     */
    fun newerOf(known: ChannelMember): ChannelMember = when {
        known.msgCount < msgCount -> this
        known.msgCount > msgCount -> copy(
            msgCount = known.msgCount, msgCountRoot = maxOf(msgCountRoot, known.msgCountRoot),
            mentionCount = known.mentionCount, mentionCountRoot = known.mentionCountRoot, lastViewedAt = maxOf(lastViewedAt, known.lastViewedAt),
        )
        else -> copy(
            msgCountRoot = maxOf(msgCountRoot, known.msgCountRoot),
            mentionCount = maxOf(mentionCount, known.mentionCount), mentionCountRoot = maxOf(mentionCountRoot, known.mentionCountRoot),
            lastViewedAt = maxOf(lastViewedAt, known.lastViewedAt),
        )
    }
}

@Serializable
data class SidebarCategory(
    val id: String,
    /** Whose it is: Mattermost refuses a category sent back without it. */
    @SerialName("user_id") val userId: String = "",
    @SerialName("team_id") val teamId: String = "",
    val type: String = "custom",
    @SerialName("display_name") val displayName: String = "",
    val sorting: String = "",
    @SerialName("channel_ids") val channelIds: List<String> = emptyList(),
    val collapsed: Boolean = false,
    val muted: Boolean = false,
    @SerialName("sort_order") val sortOrder: Int = 0,
)

/** The kinds of message that say who joined, left, was added or was removed. */
private val COMING_AND_GOING = setOf(
    "system_join_leave", "system_add_remove", "system_join_channel", "system_leave_channel", "system_join_team", "system_leave_team",
    "system_add_to_channel", "system_remove_from_channel", "system_add_to_team", "system_remove_from_team",
)

@Serializable
data class Post(
    val id: String,
    @SerialName("create_at") val createAt: Long = 0,
    @SerialName("update_at") val updateAt: Long = 0,
    @SerialName("edit_at") val editAt: Long = 0,
    @SerialName("delete_at") val deleteAt: Long = 0,
    @SerialName("is_pinned") val isPinned: Boolean = false,
    @SerialName("user_id") val userId: String = "",
    @SerialName("channel_id") val channelId: String = "",
    @SerialName("root_id") val rootId: String = "",
    val message: String = "",
    val type: String = "",
    val props: JsonObject = JsonObject(emptyMap()),
    @SerialName("file_ids") val fileIds: List<String> = emptyList(),
    @SerialName("pending_post_id") val pendingPostId: String = "",
    @SerialName("reply_count") val replyCount: Int = 0,
    @SerialName("last_reply_at") val lastReplyAt: Long = 0,
    val participants: List<User>? = null,
    @SerialName("is_following") val isFollowing: Boolean? = null,
    val metadata: PostMetadata = PostMetadata(),
) {
    val isSystem: Boolean get() = type.startsWith("system_")

    /** Whether it counts as a message of its channel: Mattermost leaves out who came and went, and what is posted silently. */
    val isCounted: Boolean get() = type !in COMING_AND_GOING && (prop("silent_notification") != "true" || prop("force_notification") == "true")

    val isReply: Boolean get() = rootId.isNotEmpty()

    fun prop(key: String): String? = (props[key] as? JsonPrimitive)?.contentOrNull

    /**
     * The name a webhook's or a bot's post is shown under instead of its author's, as Mattermost's
     * web app does it: only when the server [allowed] it (EnablePostUsernameOverride). The marks
     * themselves (from_webhook, from_bot) are props any member can set on their own post on a
     * server in its default mode, so without the setting the post shows its real author.
     */
    fun overrideUsername(allowed: Boolean): String? =
        if (!allowed) null
        else prop("override_username")?.takeIf { it.isNotBlank() && (prop("from_webhook") == "true" || prop("from_bot") == "true") }

    /** The picture a webhook's post is shown with instead of its author's: only when the server [allowed] it (EnablePostIconOverride). */
    fun overrideIconUrl(allowed: Boolean): String? =
        if (!allowed) null else prop("override_icon_url")?.takeIf { it.isNotBlank() && prop("from_webhook") == "true" }
    val fromBot: Boolean get() = prop("from_bot") == "true" || prop("from_webhook") == "true"

    val attachments: List<MessageAttachment>
        get() = props["attachments"]?.let {
            runCatching { MattermostJson.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(MessageAttachment.serializer()), it) }.getOrNull()
        } ?: emptyList()
}

@Serializable
data class PostMetadata(
    val embeds: List<PostEmbed>? = null,
    val emojis: List<CustomEmoji>? = null,
    val files: List<FileInfo>? = null,
    val images: Map<String, PostImage>? = null,
    val reactions: List<Reaction>? = null,
)

@Serializable
data class PostEmbed(
    val type: String = "",
    val url: String = "",
    val data: JsonElement? = null,
)

@Serializable
data class OpenGraph(
    val type: String = "",
    val url: String = "",
    val title: String = "",
    val description: String = "",
    @SerialName("site_name") val siteName: String = "",
    val images: List<OgImage>? = null,
)

@Serializable
data class OgImage(
    val url: String = "",
    @SerialName("secure_url") val secureUrl: String = "",
    val width: Int = 0,
    val height: Int = 0,
)

@Serializable
data class PostImage(
    val width: Int = 0,
    val height: Int = 0,
    val format: String = "",
    @SerialName("frame_count") val frameCount: Int = 0,
)

@Serializable
data class PostList(
    val order: List<String> = emptyList(),
    val posts: Map<String, Post> = emptyMap(),
    @SerialName("next_post_id") val nextPostId: String = "",
    @SerialName("prev_post_id") val prevPostId: String = "",
    @SerialName("has_next") val hasNext: Boolean = false,
) {
    /** Its messages in the order it has them, each once whatever the server says: a list can't draw two of one id. */
    fun ordered(): List<Post> = order.mapNotNull { posts[it] }.distinctBy { it.id }
}

@Serializable
data class Reaction(
    @SerialName("user_id") val userId: String,
    /** Left out where it stands on its message already (a stream's chat). */
    @SerialName("post_id") val postId: String = "",
    @SerialName("emoji_name") val emojiName: String,
    @SerialName("create_at") val createAt: Long = 0,
)

@Serializable
data class FileInfo(
    val id: String,
    @SerialName("user_id") val userId: String = "",
    @SerialName("post_id") val postId: String = "",
    val name: String = "",
    val extension: String = "",
    val size: Long = 0,
    @SerialName("mime_type") val mimeType: String = "",
    val width: Int = 0,
    val height: Int = 0,
    @SerialName("has_preview_image") val hasPreviewImage: Boolean = false,
    @SerialName("mini_preview") val miniPreview: String? = null,
) {
    val isImage get() = mimeType.startsWith("image/")
    /** Mattermost files a .webm under audio/webm whatever is in it; like its web app, treat it as video. */
    private val webm get() = extension.equals("webm", ignoreCase = true) && mimeType == "audio/webm"
    val isVideo get() = mimeType.startsWith("video/") || webm
    val isAudio get() = mimeType.startsWith("audio/") && !webm
    val isGif get() = mimeType == "image/gif" || extension.equals("gif", true)
    /** A WebP that moves: Mattermost says it has a preview of one but makes none, and sends no miniature with it either. */
    val movingWebp get() = mimeType.equals("image/webp", true) && hasPreviewImage && miniPreview.isNullOrEmpty()
    /**
     * Whether the tile of this picture is drawn from the file itself: Mattermost made no preview of
     * it (it can't of an AVIF or a HEIC), the phone can draw one, and it isn't too large to fetch
     * for a tile. The full view shows the file in any case.
     */
    val tileFromFile get() = (!hasPreviewImage || movingWebp) && size in 1..TILE_MOST_BYTES && mimeType.lowercase() in DRAWN_BY_THE_PHONE
}

/** The still pictures Android draws by itself. */
private val DRAWN_BY_THE_PHONE = setOf("image/avif", "image/heic", "image/heif", "image/webp", "image/jpeg", "image/png", "image/bmp", "image/x-ms-bmp")

@Serializable
data class FileUploadResponse(
    @SerialName("file_infos") val fileInfos: List<FileInfo> = emptyList(),
    @SerialName("client_ids") val clientIds: List<String> = emptyList(),
)

@Serializable
data class CustomEmoji(
    val id: String,
    @SerialName("creator_id") val creatorId: String = "",
    val name: String = "",
    @SerialName("create_at") val createAt: Long = 0,
    @SerialName("delete_at") val deleteAt: Long = 0,
)

@Serializable
data class Preference(
    @SerialName("user_id") val userId: String,
    val category: String,
    val name: String,
    val value: String,
)

@Serializable
data class MessageAttachment(
    val fallback: String = "",
    val color: String = "",
    val pretext: String = "",
    @SerialName("author_name") val authorName: String = "",
    @SerialName("author_link") val authorLink: String = "",
    @SerialName("author_icon") val authorIcon: String = "",
    val title: String = "",
    @SerialName("title_link") val titleLink: String = "",
    val text: String = "",
    val fields: List<AttachmentField>? = null,
    @SerialName("image_url") val imageUrl: String = "",
    @SerialName("thumb_url") val thumbUrl: String = "",
    val footer: String = "",
    @SerialName("footer_icon") val footerIcon: String = "",
    val actions: List<AttachmentAction>? = null,
)

@Serializable
data class AttachmentField(
    val title: String = "",
    val value: JsonElement? = null,
    val short: Boolean = false,
) {
    val valueText: String
        get() = when (val v = value) {
            null -> ""
            is JsonPrimitive -> v.contentOrNull ?: ""
            else -> v.toString()
        }
}

@Serializable
data class AttachmentAction(
    val id: String = "",
    val name: String = "",
    val type: String = "button",
    val style: String = "",
    @SerialName("data_source") val dataSource: String = "",
    val options: List<ActionOption>? = null,
    @SerialName("default_option") val defaultOption: String = "",
    val disabled: Boolean = false,
)

@Serializable
data class ActionOption(val text: String = "", val value: String = "")

@Serializable
data class PostActionResponse(
    val update: Post? = null,
    @SerialName("ephemeral_text") val ephemeralText: String = "",
)

@Serializable
data class AutocompleteSuggestion(
    @SerialName("Complete") val complete: String = "",
    @SerialName("Suggestion") val suggestion: String = "",
    @SerialName("Hint") val hint: String = "",
    @SerialName("Description") val description: String = "",
    @SerialName("IconData") val iconData: String = "",
)

@Serializable
data class CommandResponse(
    @SerialName("response_type") val responseType: String = "",
    val text: String = "",
    @SerialName("goto_location") val gotoLocation: String = "",
    @SerialName("trigger_id") val triggerId: String = "",
)

@Serializable
data class SlashCommand(
    val id: String = "",
    val trigger: String = "",
    @SerialName("display_name") val displayName: String = "",
    val description: String = "",
    @SerialName("auto_complete") val autoComplete: Boolean = false,
    @SerialName("auto_complete_desc") val autoCompleteDesc: String = "",
    @SerialName("auto_complete_hint") val autoCompleteHint: String = "",
    @SerialName("plugin_id") val pluginId: String = "",
)

@Serializable
data class UserThread(
    val id: String,
    @SerialName("reply_count") val replyCount: Int = 0,
    @SerialName("last_reply_at") val lastReplyAt: Long = 0,
    @SerialName("last_viewed_at") val lastViewedAt: Long = 0,
    val participants: List<User> = emptyList(),
    val post: Post,
    @SerialName("unread_replies") val unreadReplies: Int = 0,
    @SerialName("unread_mentions") val unreadMentions: Int = 0,
    @SerialName("is_following") val isFollowing: Boolean = true,
)

@Serializable
data class UserThreads(
    val total: Int = 0,
    @SerialName("total_unread_threads") val totalUnreadThreads: Int = 0,
    @SerialName("total_unread_mentions") val totalUnreadMentions: Int = 0,
    val threads: List<UserThread> = emptyList(),
)

@Serializable
data class WebappPlugin(
    val id: String,
    val version: String = "",
)

/** Interactive dialog opened by a plugin or integration (websocket "open_dialog"). */
@Serializable
data class OpenDialogRequest(
    @SerialName("trigger_id") val triggerId: String = "",
    val url: String = "",
    val dialog: InteractiveDialog = InteractiveDialog(),
)

@Serializable
data class InteractiveDialog(
    @SerialName("callback_id") val callbackId: String = "",
    val title: String = "",
    @SerialName("introduction_text") val introductionText: String = "",
    @SerialName("icon_url") val iconUrl: String = "",
    val elements: List<DialogElement>? = null,
    @SerialName("submit_label") val submitLabel: String = "",
    @SerialName("notify_on_cancel") val notifyOnCancel: Boolean = false,
    val state: String = "",
)

@Serializable
data class DialogElement(
    @SerialName("display_name") val displayName: String = "",
    val name: String = "",
    val type: String = "text",
    @SerialName("subtype") val subType: String = "",
    val default: String = "",
    val placeholder: String = "",
    @SerialName("help_text") val helpText: String = "",
    val optional: Boolean = false,
    @SerialName("min_length") val minLength: Int = 0,
    @SerialName("max_length") val maxLength: Int = 0,
    @SerialName("data_source") val dataSource: String = "",
    val options: List<DialogOption>? = null,
)

@Serializable
data class DialogOption(val text: String = "", val value: String = "")

@Serializable
data class DialogSubmitResponse(
    val error: String = "",
    val errors: Map<String, String> = emptyMap(),
)

@Serializable
data class ApiError(
    val id: String = "",
    val message: String = "",
    @SerialName("status_code") val statusCode: Int = 0,
)

/** Giphy v1 search/trending payloads (only what the picker needs). */
@Serializable
data class GiphyResponse(val data: List<GiphyGif> = emptyList(), val pagination: GiphyPagination? = null)

@Serializable
data class GiphyPagination(@SerialName("total_count") val totalCount: Int = 0, val count: Int = 0, val offset: Int = 0)

@Serializable
data class GiphyGif(
    val id: String = "",
    val title: String = "",
    val images: GiphyImages = GiphyImages(),
    /** What the picker shows of it (see `GiphyClient.previewOf`). */
    @Transient val preview: GifPreview = GifPreview(),
)

/** A GIF's preview: where it is loaded from, and its shape in pixels. */
data class GifPreview(val address: String = "", val width: String = "0", val height: String = "0")

@Serializable
data class GiphyImages(
    @SerialName("fixed_height") val fixedHeight: GiphyImage = GiphyImage(),
    @SerialName("fixed_width_small") val fixedWidthSmall: GiphyImage = GiphyImage(),
    @SerialName("fixed_height_small") val fixedHeightSmall: GiphyImage = GiphyImage(),
    @SerialName("preview_gif") val previewGif: GiphyImage = GiphyImage(),
)

@Serializable
data class GiphyImage(
    val url: String = "",
    val width: String = "0",
    val height: String = "0",
    val webp: String = "",
)

fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

fun JsonObject.str(key: String): String? = this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
