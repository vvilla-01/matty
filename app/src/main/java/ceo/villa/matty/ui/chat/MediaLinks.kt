package ceo.villa.matty.ui.chat

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.OpenGraph
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostEmbed

/**
 * A YouTube or Spotify link, read from the address alone, with the one address a tap opens: built
 * from the checked id only, so nothing else the link carried (a share tracker, another site) goes
 * along.
 */
sealed interface MediaLink {
    val canonical: String

    data class YouTube(val kind: Kind, val id: String, override val canonical: String) : MediaLink {
        enum class Kind { Video, Shorts, Live, Playlist }
    }

    data class Spotify(val kind: String, val id: String, override val canonical: String) : MediaLink {
        /** What the link is, in the card's words; from the address, never from the page. */
        val kindLabel: String get() = SPOTIFY_KINDS.getValue(kind)
    }
}

private val YOUTUBE_HOSTS = setOf(
    "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be",
    "youtube-nocookie.com", "www.youtube-nocookie.com",
)
private val SPOTIFY_HOSTS = setOf("open.spotify.com", "play.spotify.com")
private val SPOTIFY_KINDS = linkedMapOf(
    "track" to "Song", "album" to "Album", "playlist" to "Playlist", "artist" to "Artist",
    "episode" to "Podcast episode", "show" to "Podcast", "audiobook" to "Audiobook", "chapter" to "Chapter",
)
private val videoId = Regex("^[A-Za-z0-9_-]{11}$")
private val playlistId = Regex("^[A-Za-z0-9_-]{13,64}$")
private val spotifyId = Regex("^[0-9A-Za-z]{22}$")
private val spotifyIntl = Regex("^intl-[a-z]{2}(-[A-Za-z]{2,4})?$")
private val seconds = Regex("^(\\d{1,5})s?$")
private val clock = Regex("^(?:(\\d{1,2})h)?(?:(\\d{1,4})m)?(?:(\\d{1,5})s)?$")

/** The host as it is compared: lowercase, without a trailing dot. */
private fun hostOf(url: String): String? = webAddressOf(url)?.host?.lowercase()?.trimEnd('.')

/** [url] as a YouTube or Spotify link, or null for anything else, a look-alike included. */
fun mediaLinkOf(url: String): MediaLink? {
    val u = webAddressOf(url) ?: return null
    // Another port is another server, whatever its name.
    if (u.port != okhttp3.HttpUrl.defaultPort(u.scheme)) return null
    val host = u.host.lowercase().trimEnd('.')
    val path = u.pathSegments.filter { it.isNotEmpty() }
    return when (host) {
        in YOUTUBE_HOSTS -> youTube(host, path, u)
        in SPOTIFY_HOSTS -> spotify(path)
        else -> null
    }
}

private fun youTube(host: String, path: List<String>, u: okhttp3.HttpUrl): MediaLink.YouTube? {
    val site = if (host == "music.youtube.com") "https://music.youtube.com" else "https://www.youtube.com"
    fun video(id: String?, kind: MediaLink.YouTube.Kind = MediaLink.YouTube.Kind.Video): MediaLink.YouTube? {
        if (id == null || !videoId.matches(id)) return null
        val start = startOf(u.queryParameter("t") ?: u.queryParameter("start"))
        return MediaLink.YouTube(kind, id, "$site/watch?v=$id" + (start?.let { "&t=${it}s" } ?: ""))
    }
    if (host == "youtu.be") return path.singleOrNull()?.let { video(it) }
    return when {
        path == listOf("watch") -> video(u.queryParameter("v"))
        path == listOf("playlist") -> u.queryParameter("list")?.takeIf { playlistId.matches(it) }
            ?.let { MediaLink.YouTube(MediaLink.YouTube.Kind.Playlist, it, "$site/playlist?list=$it") }
        path.size != 2 -> null
        path[0] == "shorts" -> path[1].takeIf { videoId.matches(it) }
            ?.let { MediaLink.YouTube(MediaLink.YouTube.Kind.Shorts, it, "https://www.youtube.com/shorts/$it") }
        path[0] == "live" -> path[1].takeIf { videoId.matches(it) }
            ?.let { MediaLink.YouTube(MediaLink.YouTube.Kind.Live, it, "https://www.youtube.com/watch?v=$it") }
        path[0] == "embed" || path[0] == "v" -> video(path[1])
        else -> null
    }
}

/** A start time written N, Ns or XhYmZs, in whole seconds from 1 to 86400; anything else is none. */
private fun startOf(t: String?): Int? {
    if (t.isNullOrEmpty()) return null
    val total = seconds.matchEntire(t)?.groupValues?.get(1)?.toLong()
        ?: clock.matchEntire(t)?.takeIf { m -> (1..3).any { m.groupValues[it].isNotEmpty() } }?.let { m ->
            val (h, mi, s) = (1..3).map { m.groupValues[it].toLongOrNull() ?: 0L }
            h * 3600 + mi * 60 + s
        }
        ?: return null
    return total.takeIf { it in 1..86400 }?.toInt()
}

private fun spotify(segments: List<String>): MediaLink.Spotify? {
    val path = if (segments.firstOrNull()?.let { spotifyIntl.matches(it) } == true) segments.drop(1) else segments
    val (kind, id) = when {
        path.size == 2 -> path[0] to path[1]
        path.size == 3 && path[0] == "embed" -> path[1] to path[2]
        path.size == 4 && path[0] == "user" && path[2] == "playlist" -> path[2] to path[3]
        else -> return null
    }
    if (kind !in SPOTIFY_KINDS || !spotifyId.matches(id)) return null
    return MediaLink.Spotify(kind, id, "https://open.spotify.com/$kind/$id")
}

/** A YouTube or Spotify card, as it is drawn: the link, the server's preview of it, and the embed it came in. */
data class MediaCard(val link: MediaLink, val og: OpenGraph, val embed: PostEmbed) {
    /**
     * The title the card shows, and so the one a screen reader says: a Spotify preview's without
     * Spotify's wrapper ([spotifyTitle]), a YouTube preview's as it is.
     */
    val title: String = if (link is MediaLink.Spotify) spotifyTitle(og.title) else og.title

    /** The preview's first picture, the one every link preview shows (and Load ahead fetches). */
    val picture: String? get() = og.images?.firstOrNull()?.let { it.secureUrl.ifBlank { it.url } }?.takeIf { it.isNotBlank() }
}

/**
 * The YouTube or Spotify card [post] is drawn with, or null when it has none: link previews off,
 * no preview of such a link, a preview with no title, or one whose own address leads elsewhere (a
 * consent page). The one decision both the card and the hidden text go by.
 */
fun mediaCardOf(post: Post, linkPreviews: Boolean): MediaCard? {
    if (!linkPreviews) return null
    val embed = post.metadata.embeds.orEmpty().firstOrNull { it.type == "opengraph" && mediaLinkOf(it.url) != null } ?: return null
    val link = mediaLinkOf(embed.url) ?: return null
    val og = embed.data?.let { runCatching { MattermostJson.decodeFromJsonElement(OpenGraph.serializer(), it) }.getOrNull() } ?: return null
    if (og.title.isBlank()) return null
    if (og.url.isNotBlank()) {
        val hosts = if (link is MediaLink.YouTube) YOUTUBE_HOSTS else SPOTIFY_HOSTS
        if (hostOf(og.url) !in hosts) return null
    }
    return MediaCard(link, og, embed)
}

/**
 * Whether [card] stands for [message], whose text is then not drawn: the message is that one link
 * alone, written bare or in angle brackets (never as words linking to it), and it is the link the
 * card shows.
 */
fun cardStandsForText(message: String, card: MediaCard): Boolean {
    val text = message.trim()
    val paragraph = Markdown.parse(text).singleOrNull() as? MdBlock.Paragraph ?: return false
    val link = paragraph.inlines.singleOrNull() as? MdInline.Link ?: return false
    val shown = (link.children.singleOrNull() as? MdInline.Text)?.text ?: return false
    val bare = shown == link.url || (shown.startsWith("www.", ignoreCase = true) && link.url == "https://$shown")
    if (!bare || (text != shown && text != "<$shown>")) return false
    val target = mediaLinkOf(link.url) ?: return false
    return target.canonical == card.link.canonical
}

private val spotifyPieceKinds = setOf("song", "album", "single", "ep", "playlist", "artist", "episode", "podcast")

/**
 * The line under a Spotify card's title, from the preview's description: for "Artist · Album ·
 * Song · 1987", what comes before the kind ("Artist · Album"); a description of other words, on
 * one line.
 */
fun spotifySubtitle(description: String): String {
    var d = description.trim().removeSuffix("[...]").trim()
    val listen = d.indexOf(" on Spotify. ")
    if (listen >= 0) d = d.substring(listen + " on Spotify. ".length).trim()
    val pieces = d.split(" · ")
    val kind = pieces.indexOfFirst { it.trim().lowercase() in spotifyPieceKinds }
    if (kind >= 0) return pieces.take(kind).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")
    return d.replace(Regex("\\s+"), " ").trim()
}

private const val SPOTIFY_LISTEN = "Listen to "
private val spotifyTail = Regex("^(?:Spotify|\\S.* on Spotify)$")
private val spotifyBy = Regex("^(.*\\S) - (?:Album|Single|EP|Song|Compilation|Playlist|Podcast|Episode|Audiobook|Chapter) by \\S.*$")

/**
 * A Spotify card's title from the preview's [title]. Only a title wrapped whole, "Listen to
 * <name> | Spotify" or "Listen to <name> | <words> on Spotify", loses the wrapper, and then a last
 * " - Album by <who>" (or Single, EP, Song, Compilation, Playlist, Podcast, Episode, Audiobook,
 * Chapter); any other title is kept as Spotify gave it.
 */
fun spotifyTitle(title: String): String {
    if (!title.startsWith(SPOTIFY_LISTEN)) return title
    val bar = title.lastIndexOf(" | ")
    if (bar < SPOTIFY_LISTEN.length || !spotifyTail.matches(title.substring(bar + 3))) return title
    val name = title.substring(SPOTIFY_LISTEN.length, bar).trim()
    if (name.isEmpty()) return title
    return spotifyBy.matchEntire(name)?.groupValues?.get(1) ?: name
}
