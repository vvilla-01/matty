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
        path == listOf("playlist") || path == listOf("embed", "videoseries") -> u.queryParameter("list")?.takeIf { playlistId.matches(it) }
            ?.let { MediaLink.YouTube(MediaLink.YouTube.Kind.Playlist, it, "$site/playlist?list=$it") }
        path.size != 2 -> null
        // Whatever a channel sends now. It has the length of a video's id.
        path == listOf("embed", "live_stream") -> null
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

/** The address that the one link card of [post] opens (the one in the message where no card is drawn), or null without one or with several. */
fun cardAddress(post: Post, linkPreviews: Boolean): String? {
    val embed = post.metadata.embeds.orEmpty().singleOrNull { it.type == "opengraph" } ?: return null
    mediaCardOf(post, linkPreviews)?.let { return it.link.canonical }
    val og = embed.data?.takeIf { linkPreviews }?.let { runCatching { MattermostJson.decodeFromJsonElement(OpenGraph.serializer(), it) }.getOrNull() }
    return og?.takeIf { it.title.isNotBlank() || it.description.isNotBlank() }?.url?.ifBlank { null } ?: embed.url
}

/**
 * The text drawn beside [card] for [message]: the message without each address of the card's link
 * that stands where leaving it out cannot break a sentence, and without the blank lines and spaces
 * that address leaves at its edges. Such an address is written bare or in angle brackets (never as words
 * linking to it), sits in a plain paragraph (never in code, a quote, a list, a heading, a table or
 * emphasis), touches nothing but whitespace, and is the whole message, a line of its own, or the
 * first or last thing in the message. The answer is empty when nothing is left, and [message]
 * itself when no address goes or when leaving them out would make the rest read as other Markdown.
 */
fun textBesideCard(message: String, card: MediaCard): String {
    if (CARD_MARK in message || message.length > LONGEST_MARKDOWN) return message
    val lines = message.split('\n')
    val firstLine = lines.indexOfFirst { it.isNotBlank() }
    val lastLine = lines.indexOfLast { it.isNotBlank() }
    if (firstLine < 0) return message
    val dropped = BooleanArray(lines.size)
    val cuts = arrayOfNulls<MutableList<IntRange>>(lines.size)
    var lineStart = 0
    var addresses = 0
    for ((li, line) in lines.withIndex()) {
        val words = MdPiece.words(line)
        for ((wi, w) in words.withIndex()) {
            val first = li == firstLine && wi == 0
            val last = li == lastLine && wi == words.lastIndex
            if (!(words.size == 1 || first || last)) continue
            val word = line.substring(w)
            if (!isCardAddress(word, card)) continue
            if (++addresses > MOST_ADDRESSES) return message
            if (!standsInParagraph(message, lineStart + w.first, word)) continue
            when {
                words.size == 1 -> dropped[li] = true
                // The first thing in the message: it goes with the spaces up to the next word.
                first -> (cuts[li] ?: mutableListOf<IntRange>().also { cuts[li] = it }) += 0 until words[1].first
                // The last thing: it goes with the spaces after the word before it.
                else -> (cuts[li] ?: mutableListOf<IntRange>().also { cuts[li] = it }) += words[wi - 1].last + 1 until line.length
            }
        }
        lineStart += line.length + 1
    }
    if (dropped.none { it } && cuts.all { it == null }) return message
    // A line of its own between blank lines takes the blank lines before it along, so one gap is left.
    val gone = dropped.copyOf()
    for (li in lines.indices) {
        if (!dropped[li]) continue
        val blankBefore = li == 0 || lines[li - 1].isBlank()
        val blankAfter = li == lines.lastIndex || lines[li + 1].isBlank()
        if (blankBefore && blankAfter) {
            var k = li - 1
            while (k >= 0 && lines[k].isBlank() && !dropped[k]) { gone[k] = true; k-- }
        }
    }
    val kept = lines.indices.filterNot { gone[it] }.map { li ->
        val line = lines[li]
        val cut = cuts[li] ?: return@map line
        line.filterIndexed { i, _ -> cut.none { i in it } }
    }
    val from = kept.indexOfFirst { it.isNotBlank() }
    if (from < 0) return ""
    val text = kept.subList(from, kept.indexOfLast { it.isNotBlank() } + 1).joinToString("\n").trimEnd()
    // What is left must read as it did, but for the addresses: the same blocks, the same words.
    return if (shapeOf(Markdown.parse(text), card) == shapeOf(Markdown.parse(message), card)) text else message
}

/** How many addresses of the card are looked at in one message, as each means reading the whole message again. */
private const val MOST_ADDRESSES = 5

/** The start of a stand-in address no message carries, used to ask the parser where an address sits. */
private const val CARD_MARK = "https://matty.invalid/"

/** Whether [word] is the card's link written bare or in angle brackets. */
private fun isCardAddress(word: String, card: MediaCard): Boolean {
    val address = if (word.length > 2 && word.startsWith('<') && word.endsWith('>')) word.substring(1, word.length - 1) else word
    if (!address.startsWith("https://", true) && !address.startsWith("http://", true) && !address.startsWith("www.", true)) return false
    return mediaLinkOf(address)?.canonical == card.link.canonical
}

/**
 * Whether the parser reads [word], at [at] in [message], as a whole web address directly in a
 * paragraph of the message's own: the word is swapped for a stand-in address carrying the same
 * characters, and that stand-in must come back once, whole, in such a paragraph.
 */
private fun standsInParagraph(message: String, at: Int, word: String): Boolean {
    val angled = word.startsWith('<')
    val address = CARD_MARK + if (angled) word.substring(1, word.length - 1) else word
    val swapped = message.substring(0, at) + (if (angled) "<$address>" else address) + message.substring(at + word.length)
    val blocks = Markdown.parse(swapped)
    var anywhere = 0
    fun count(inlines: List<MdInline>) {
        for (i in inlines) when (i) {
            is MdInline.Link -> { if (i.url == address) anywhere++; count(i.children) }
            is MdInline.Bold -> count(i.children)
            is MdInline.Italic -> count(i.children)
            is MdInline.Strike -> count(i.children)
            else -> {}
        }
    }
    fun countBlocks(list: List<MdBlock>) {
        for (b in list) when (b) {
            is MdBlock.Paragraph -> count(b.inlines)
            is MdBlock.Heading -> count(b.inlines)
            is MdBlock.Quote -> countBlocks(b.blocks)
            is MdBlock.ListBlock -> b.items.forEach { countBlocks(it) }
            is MdBlock.Table -> (listOf(b.header) + b.rows).forEach { row -> row.forEach { count(it) } }
            else -> {}
        }
    }
    countBlocks(blocks)
    val direct = blocks.sumOf { b ->
        if (b !is MdBlock.Paragraph) 0
        else b.inlines.count { it is MdInline.Link && it.url == address && it.children == listOf(MdInline.Text(address)) }
    }
    return anywhere == 1 && direct == 1
}

/**
 * The blocks of a message as far as leaving the card's addresses out may change them: a paragraph
 * as its words and other pieces, without line breaks and links to the card (and none when nothing
 * else is in it); every other block as it is.
 */
private fun shapeOf(blocks: List<MdBlock>, card: MediaCard): List<Any> = blocks.mapNotNull { b ->
    if (b !is MdBlock.Paragraph) return@mapNotNull b
    b.inlines.flatMap { i ->
        when {
            i is MdInline.Text -> i.text.split(spaces).filter { it.isNotEmpty() }
            i is MdInline.LineBreak -> emptyList()
            i is MdInline.Link && mediaLinkOf(i.url)?.canonical == card.link.canonical -> emptyList()
            else -> listOf(i)
        }
    }.ifEmpty { null }
}

private val spaces = Regex("\\s+")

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
