package ceo.villa.matty.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.OpenGraph
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostEmbed
import ceo.villa.matty.data.api.PostMetadata
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.theme.Matty

private val frame = Regex("<iframe([^<>]*)>\\s*</iframe\\s*>", RegexOption.IGNORE_CASE)
private val frameAttribute = Regex("\\s+([a-zA-Z-]+)(?:\\s*=\\s*(?:\"([^\"<>]*)\"|'([^'<>]*)'|([0-9]+%?)))?")
/** What Spotify's own snippet carries; one with anything else in it is not that snippet. */
private val frameFields = setOf(
    "src", "width", "height", "style", "data-testid", "allow", "loading", "frameborder", "allowfullscreen", "title", "referrerpolicy",
)
/** The longest that code and its style are read at: Spotify's own are a third of it. */
private const val LONGEST_SNIPPET = 1_500
private const val LONGEST_STYLE = 60
private val frameStyle = Regex("\\s*border-radius\\s*:\\s*[0-9]{1,3}px\\s*;?\\s*", RegexOption.IGNORE_CASE)

/**
 * The link in [message] when all of it is the code from Spotify's "Copy embed code": one iframe
 * with only the attributes Spotify writes, showing one of Spotify's embed pages. Null for anything
 * else, which stays text. Nothing of the code is ever loaded or run: only the kind and the id are read.
 */
fun spotifySnippet(message: String): MediaLink.Spotify? {
    val text = message.trim()
    if (!text.startsWith("<iframe", ignoreCase = true) || text.length > LONGEST_SNIPPET) return null
    val raw = frame.matchEntire(text)?.groupValues?.get(1)?.trimEnd() ?: return null
    val attributes = HashMap<String, String>()
    var at = 0
    while (at < raw.length) {
        val m = frameAttribute.matchAt(raw, at) ?: return null
        val name = m.groupValues[1].lowercase()
        val value = m.groups[2] ?: m.groups[3] ?: m.groups[4]
        if (name !in frameFields || name in attributes || value == null && name != "allowfullscreen") return null
        if (name == "style" && (value!!.value.length > LONGEST_STYLE || !frameStyle.matches(value.value))) return null
        attributes[name] = value?.value.orEmpty()
        at = m.range.last + 1
    }
    val address = attributes["src"]?.replace("&amp;", "&") ?: return null
    val link = mediaLinkOf(address) as? MediaLink.Spotify ?: return null
    return link.takeIf { address.substringBefore('?').substringBefore('#') == "https://open.spotify.com/embed/${it.kind}/${it.id}" }
}

/**
 * The card for [link], from what the server's own preview of it says ([preview]); without one it
 * is named by what kind of thing it is.
 */
internal fun snippetCard(link: MediaLink.Spotify, preview: OpenGraph?): MediaCard {
    fun embed(og: OpenGraph) = PostEmbed("opengraph", link.canonical, MattermostJson.encodeToJsonElement(OpenGraph.serializer(), og))
    // Held to the same checks as a preview that came with the message.
    return preview?.let { mediaCardOf(Post(id = "", metadata = PostMetadata(embeds = listOf(embed(it)))), linkPreviews = true) }
        ?: OpenGraph(title = "${link.kindLabel} on Spotify").let { MediaCard(link, it, embed(it)) }
}

/** Previews the server was asked for, until signing out: scrolling doesn't ask again. */
internal object SnippetPreviews {
    private val held = object : LinkedHashMap<String, OpenGraph>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, OpenGraph>?) = size > 100
    }

    fun of(repo: ChatRepository, link: MediaLink): OpenGraph? = held[key(repo, link)]

    /** Signed out: which links the server's messages held goes too. */
    fun clear() = held.clear()

    suspend fun ask(repo: ChatRepository, link: MediaLink): OpenGraph? {
        if (repo.config.value["EnableLinkPreviews"] == "false") return null
        return runCatchingCancellable { repo.client.openGraph(link.canonical) }.getOrNull()?.also { held[key(repo, link)] = it }
    }

    private fun key(repo: ChatRepository, link: MediaLink) = repo.server.id + " " + link.canonical
}

/** Spotify's embed code, drawn as the card a link to the same thing has. */
@Composable
fun SpotifySnippetCard(link: MediaLink.Spotify, edited: Boolean) {
    val repo = LocalRepo.current
    var preview by remember(repo, link) { mutableStateOf(SnippetPreviews.of(repo, link)) }
    LaunchedEffect(repo, link) { if (preview == null) preview = SnippetPreviews.ask(repo, link) }
    MediaCardView(remember(link, preview) { snippetCard(link, preview) })
    if (edited) Text("(edited)", style = MaterialTheme.typography.labelSmall, color = Matty.colors.textTertiary)
}
