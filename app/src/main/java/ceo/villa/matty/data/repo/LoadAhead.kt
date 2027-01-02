package ceo.villa.matty.data.repo

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.CustomEmoji
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.OpenGraph
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostList
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.net.VideoStill
import ceo.villa.matty.ui.chat.MdPiece
import kotlinx.coroutines.ensureActive

/** How many conversations one round of loading ahead fetches, at most. */
const val AHEAD_CHANNELS = 12

/** Between one conversation's page and the next: one after another, never all at once. */
const val AHEAD_GAP_MS = 250L

/** Coming back to the front loads ahead again only this long after the last round began. */
const val AHEAD_EVERY_MS = 5 * 60_000L

/** How many pictures one round fetches ahead, at most. */
const val AHEAD_PICTURES = 60

/** How many videos one round measures, at most; each one counts against the round's [AHEAD_PICTURES]. */
const val AHEAD_VIDEOS = 12

/** A page as long as this says there may be older messages above it. */
private const val PAGE = 60

/**
 * The conversations loaded ahead, best first: those with unread messages, then the rest, each by
 * when the reader last viewed it. Never one in [open] (it has a timeline in memory, which is
 * kept by its own rules), one with nothing in it, an archived one, or one the reader isn't in.
 */
internal fun aheadChannels(
    all: Collection<Channel>,
    members: Map<String, ChannelMember>,
    open: Set<String>,
    limit: Int = AHEAD_CHANNELS,
    unread: (Channel, ChannelMember) -> Boolean,
): List<Channel> =
    all.asSequence()
        .filter { it.deleteAt == 0L && it.lastPostAt > 0 && it.id !in open }
        .mapNotNull { ch -> members[ch.id]?.let { m -> Triple(ch, m, unread(ch, m)) } }
        .sortedWith(compareByDescending<Triple<Channel, ChannelMember, Boolean>> { it.third }.thenByDescending { it.second.lastViewedAt })
        .take(limit)
        .map { it.first }
        .toList()

/**
 * A channel's newest page ([list]) as the disk cache keeps it: in the timeline's own order and
 * kind ([collapsed] keeps only the messages that start threads), nothing deleted or only shown to
 * this session, and the server's latest change in it as the watermark that "what changed since?"
 * is later asked from. Null when nothing in it can be kept.
 */
internal fun aheadSnapshot(list: PostList, collapsed: Boolean, known: Map<String, User>, savedAt: Long): ChatCache.Snapshot? {
    val posts = list.order.distinct().mapNotNull { id -> list.posts[id] }
        .filter { p -> (!collapsed || p.rootId.isEmpty()) && p.deleteAt == 0L && p.type != "system_ephemeral" }
        .take(ChatCache.MAX_POSTS)
    if (posts.isEmpty()) return null
    val watermark = list.posts.values.maxOf { maxOf(it.updateAt, it.createAt, it.deleteAt) }
    if (watermark <= 0) return null
    val people = HashSet<String>()
    posts.forEach { p -> people += p.userId; p.metadata.reactions?.forEach { r -> people += r.userId } }
    return ChatCache.Snapshot(
        collapsed = collapsed, posts = posts, users = people.mapNotNull { known[it] },
        hasMoreOlder = list.order.size >= PAGE, watermark = watermark, savedAt = savedAt,
    )
}

/**
 * The pictures of [posts] worth having before they are scrolled to, at most [limit]: the
 * writers' (and thread participants') avatars, the attachments' previews, the custom emoji used,
 * and link preview images. [avatar] is null for somebody not known yet (their picture's address
 * isn't either); [linkImage] is null for a link preview image that is not fetched ahead (previews
 * off, or not served from the server itself); [custom] is the server's custom emoji by name.
 */
internal fun aheadPictures(
    posts: Collection<Post>,
    custom: Map<String, CustomEmoji>,
    avatar: (userId: String) -> String?,
    preview: (fileId: String) -> String,
    emoji: (emojiId: String) -> String,
    linkImage: (url: String) -> String?,
    limit: Int = AHEAD_PICTURES,
): List<String> {
    val avatars = LinkedHashSet<String>()
    val previews = LinkedHashSet<String>()
    val emojis = LinkedHashSet<String>()
    val links = LinkedHashSet<String>()
    for (p in posts) {
        avatars += p.userId
        p.participants?.forEach { avatars += it.id }
        // As the message's tile draws them: a GIF or a moving WebP plays from the file itself, so only stills.
        p.metadata.files?.filter { (it.isImage || it.isVideo) && it.hasPreviewImage && !it.isGif && !it.movingWebp }?.forEach { previews += preview(it.id) }
        p.metadata.emojis?.forEach { emojis += it.id }
        p.metadata.reactions?.forEach { r -> custom[r.emojiName]?.let { emojis += it.id } }
        MdPiece.emojiNames(p.message).forEach { name -> custom[name]?.let { emojis += it.id } }
        p.metadata.embeds?.forEach { e ->
            val image = when (e.type) {
                "image" -> e.url
                "opengraph" -> e.data?.let { runCatching { MattermostJson.decodeFromJsonElement(OpenGraph.serializer(), it) }.getOrNull() }
                    ?.images?.firstOrNull()?.let { it.secureUrl.ifBlank { it.url } }
                else -> null
            }
            image?.takeIf { it.isNotBlank() }?.let(linkImage)?.let { links += it }
        }
    }
    val all = LinkedHashSet<String>()
    avatars.filter { it.isNotEmpty() }.forEach { id -> avatar(id)?.let { all += it } }
    all += previews
    emojis.forEach { all += emoji(it) }
    all += links
    return all.take(limit)
}

/**
 * The videos of [posts] to measure before they are scrolled to, at most [limit]: those the server
 * gave no size (it never measures a video) whose shape is not [known] yet, each as the still it
 * would show, at [url].
 */
internal fun aheadVideos(
    posts: Collection<Post>,
    known: (fileId: String) -> Boolean,
    url: (fileId: String) -> String,
    limit: Int = AHEAD_VIDEOS,
): List<VideoStill> =
    posts.asSequence()
        .flatMap { p -> p.metadata.files.orEmpty().asSequence() }
        .filter { it.isVideo && (it.width <= 0 || it.height <= 0) }
        .map { it.id }
        .filter { it.isNotEmpty() }
        .distinct()
        .filterNot(known)
        .take(limit)
        .map { VideoStill(it, url(it)) }
        .toList()

/**
 * One round's pictures: at most [limit] of them, whoever fetches them (the conversations' and a
 * plugin's), each taken just before it is fetched.
 */
class PictureBudget(limit: Int = AHEAD_PICTURES) {
    private val left = java.util.concurrent.atomic.AtomicInteger(limit)

    /** Whether one more picture may be fetched; if so, it is counted. */
    fun take(): Boolean = left.getAndUpdate { if (it > 0) it - 1 else 0 } > 0
}

/**
 * Fetches [urls] (pictures, or videos to measure) one at a time, each only while [goesOn] still
 * says so (asked before each one) and while [budget] has one left.
 */
internal suspend fun <T> preloadEach(urls: List<T>, budget: PictureBudget, goesOn: () -> Boolean, fetch: suspend (T) -> Unit) {
    for (url in urls.distinct()) {
        kotlin.coroutines.coroutineContext.ensureActive()
        if (!goesOn() || !budget.take()) return
        fetch(url)
    }
}
