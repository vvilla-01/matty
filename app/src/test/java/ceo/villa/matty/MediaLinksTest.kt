package ceo.villa.matty

import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostMetadata
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.ui.ChatActions
import ceo.villa.matty.ui.chat.MediaLink
import ceo.villa.matty.ui.chat.mediaCardOf
import ceo.villa.matty.ui.chat.mediaLinkOf
import ceo.villa.matty.ui.chat.spotifySubtitle
import ceo.villa.matty.ui.chat.spotifyTitle
import ceo.villa.matty.ui.chat.textBesideCard
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** YouTube and Spotify links drawn as cards: which links, which card, and which of the text the card stands for. */
class MediaLinksTest {
    private fun canonical(url: String) = mediaLinkOf(url)?.canonical

    @Test
    fun youTubeLinksAreRecognisedInEveryForm() {
        val id = "jNQXAC9IVRw"
        val watch = "https://www.youtube.com/watch?v=$id"
        assertEquals(watch, canonical("https://www.youtube.com/watch?v=$id"))
        assertEquals(watch, canonical("https://youtube.com/watch?v=$id&feature=share&si=abc"))
        assertEquals(watch, canonical("http://m.youtube.com/watch?v=$id"))
        assertEquals(watch, canonical("www.youtube.com/watch?v=$id"))
        assertEquals(watch, canonical("https://WWW.YouTube.com./watch?v=$id"))
        assertEquals(watch, canonical("https://youtu.be/$id"))
        assertEquals(watch, canonical("https://youtu.be/$id?si=tracking"))
        assertEquals(watch, canonical("https://www.youtube.com/embed/$id"))
        assertEquals(watch, canonical("https://www.youtube-nocookie.com/embed/$id"))
        assertEquals(watch, canonical("https://youtube-nocookie.com/embed/$id"))
        assertEquals(watch, canonical("https://www.youtube.com/v/$id"))
        assertEquals(watch, canonical("https://www.youtube.com/live/$id"))
        assertEquals("https://www.youtube.com/shorts/$id", canonical("https://www.youtube.com/shorts/$id"))
        assertEquals("https://www.youtube.com/shorts/$id", canonical("https://m.youtube.com/shorts/$id?feature=share"))
        assertEquals("https://music.youtube.com/watch?v=$id", canonical("https://music.youtube.com/watch?v=$id&list=RDAMVM$id"))
        val list = "PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI"
        assertEquals("https://www.youtube.com/playlist?list=$list", canonical("https://www.youtube.com/playlist?list=$list&si=x"))
        assertEquals("https://music.youtube.com/playlist?list=$list", canonical("https://music.youtube.com/playlist?list=$list"))
        // Two names under "embed" are as long as a video's id.
        assertEquals("https://www.youtube.com/playlist?list=$list", canonical("https://www.youtube-nocookie.com/embed/videoseries?list=$list"))
        assertEquals(null, mediaLinkOf("https://www.youtube.com/embed/live_stream?channel=UC1"))
        // The kind drives the card's tag.
        assertEquals(MediaLink.YouTube.Kind.Shorts, (mediaLinkOf("https://youtube.com/shorts/$id") as MediaLink.YouTube).kind)
        assertEquals(MediaLink.YouTube.Kind.Live, (mediaLinkOf("https://youtube.com/live/$id") as MediaLink.YouTube).kind)
        assertEquals(MediaLink.YouTube.Kind.Video, (mediaLinkOf("https://youtu.be/$id") as MediaLink.YouTube).kind)
        assertEquals(MediaLink.YouTube.Kind.Playlist, (mediaLinkOf("https://youtube.com/playlist?list=$list") as MediaLink.YouTube).kind)
    }

    @Test
    fun aStartTimeIsKeptInWholeSeconds() {
        val id = "jNQXAC9IVRw"
        val at = { s: Int -> "https://www.youtube.com/watch?v=$id&t=${s}s" }
        assertEquals(at(90), canonical("https://youtu.be/$id?t=90"))
        assertEquals(at(90), canonical("https://youtu.be/$id?t=90s"))
        assertEquals(at(3723), canonical("https://www.youtube.com/watch?v=$id&t=1h2m3s"))
        assertEquals(at(120), canonical("https://www.youtube.com/watch?v=$id&t=2m"))
        assertEquals(at(45), canonical("https://www.youtube.com/embed/$id?start=45"))
        assertEquals(at(86400), canonical("https://youtu.be/$id?t=86400"))
        // Anything else is dropped, the link still opens.
        val plain = "https://www.youtube.com/watch?v=$id"
        assertEquals(plain, canonical("https://youtu.be/$id?t=0"))
        assertEquals(plain, canonical("https://youtu.be/$id?t=86401"))
        assertEquals(plain, canonical("https://youtu.be/$id?t=-5"))
        assertEquals(plain, canonical("https://youtu.be/$id?t=1.5"))
        assertEquals(plain, canonical("https://youtu.be/$id?t=abc"))
        assertEquals(plain, canonical("https://youtu.be/$id?t=99999999999999999999"))
        assertEquals(plain, canonical("https://youtu.be/$id?t="))
    }

    @Test
    fun spotifyLinksAreRecognisedInEveryForm() {
        val id = "4PTG3Z6ehGkBFwjybzWkR8"
        val track = "https://open.spotify.com/track/$id"
        assertEquals(track, canonical("https://open.spotify.com/track/$id"))
        assertEquals(track, canonical("https://open.spotify.com/track/$id?si=0123456789abcdef"))
        assertEquals(track, canonical("https://open.spotify.com/intl-de/track/$id"))
        assertEquals(track, canonical("https://open.spotify.com/intl-pt-BR/track/$id"))
        assertEquals(track, canonical("https://play.spotify.com/track/$id"))
        assertEquals(track, canonical("https://open.spotify.com/embed/track/$id"))
        for (kind in listOf("album", "playlist", "artist", "episode", "show", "audiobook", "chapter")) {
            assertEquals("https://open.spotify.com/$kind/$id", canonical("https://open.spotify.com/$kind/$id"))
        }
        assertEquals("https://open.spotify.com/playlist/$id", canonical("https://open.spotify.com/user/alice/playlist/$id"))
        assertEquals("Song", (mediaLinkOf(track) as MediaLink.Spotify).kindLabel)
        assertEquals("Podcast episode", (mediaLinkOf("https://open.spotify.com/episode/$id") as MediaLink.Spotify).kindLabel)
        assertEquals("Podcast", (mediaLinkOf("https://open.spotify.com/show/$id") as MediaLink.Spotify).kindLabel)
    }

    @Test
    fun lookAlikesAreNotRecognised() {
        val id = "jNQXAC9IVRw"
        val sid = "4PTG3Z6ehGkBFwjybzWkR8"
        listOf(
            "https://youtube.com.evil.net/watch?v=$id",
            "https://notyoutube.com/watch?v=$id",
            "https://youtube.com@evil.net/watch?v=$id",
            "https://evil.net\\@youtube.com/watch?v=$id",
            "https://www.youtube.com/watch?v=jNQXAC9IVR",
            "https://www.youtube.com/watch?v=jNQXAC9IVRww",
            "https://youtu.be/jNQXAC9IVR",
            "https://youtu.be/$id/more",
            "https://www.youtube.com/watch?v=jNQXAC9IV%2Bw",
            "https://www.youtube.com/playlist?list=short",
            "https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv",
            "https://consent.youtube.com/watch?v=$id",
            "https://www.youtube.com:8443/watch?v=$id",
            "https://spotify.link/abcdef",
            "spotify:track:$sid",
            "https://open.spotify.com/track/4PTG3Z6ehGkBFwjybzWkR",
            "https://open.spotify.com/track/4PTG3Z6ehGkBFwjybzWkR8x",
            "https://open.spotify.com/Track/$sid",
            "https://open.spotify.com/user/alice",
            "https://open.spotify.com/intl-DE/track/$sid",
            "https://open.spotify.com.evil.net/track/$sid",
            "https://evil.net/open.spotify.com/track/$sid",
            "/team/pl/abc",
            "",
        ).forEach { assertNull(it, mediaLinkOf(it)) }
    }

    @Test
    fun theSpotifySubtitleIsTheArtistAndAlbum() {
        assertEquals("Rick Astley · Whenever You Need Somebody", spotifySubtitle("Rick Astley · Whenever You Need Somebody · Song · 1987"))
        assertEquals("Alice · Bob", spotifySubtitle("Listen to Things on Spotify. Alice · Bob · Album · 2020"))
        assertEquals("Carol", spotifySubtitle("Carol · single · 2021"))
        assertEquals("Dave · Erin", spotifySubtitle("Dave · Erin · EP · 2019[...]"))
        // Free text: the description on one line.
        assertEquals("The hottest 50. Cover: Bad Bunny", spotifySubtitle("The hottest 50. Cover: Bad Bunny"))
        assertEquals("One two three", spotifySubtitle("One\ntwo   three[...]"))
        assertEquals("", spotifySubtitle(""))
    }

    // ---- the server's own answers (read on a Mattermost server with link previews on) ----

    private val real: JsonObject = MattermostJson.parseToJsonElement(
        checkNotNull(javaClass.getResourceAsStream("/embeds/real.json")).bufferedReader().use { it.readText() }
    ).jsonObject["meta"]!!.jsonObject

    private fun post(link: String, message: String = link, editAt: Long = 0, metadataOf: String = link): Post =
        Post(id = "p1", message = message, editAt = editAt,
            metadata = MattermostJson.decodeFromJsonElement(PostMetadata.serializer(), real[metadataOf]!!))

    private val video = "https://www.youtube.com/watch?v=jNQXAC9IVRw"
    private val short = "https://www.youtube.com/shorts/jNQXAC9IVRw"
    private val track = "https://open.spotify.com/track/4PTG3Z6ehGkBFwjybzWkR8"
    private val playlist = "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"

    @Test
    fun theServersPreviewsBecomeCards() {
        val yt = mediaCardOf(post(video), linkPreviews = true)!!
        assertEquals(video, yt.link.canonical)
        assertEquals("Me at the zoo", yt.og.title)
        assertEquals("https://i.ytimg.com/vi/jNQXAC9IVRw/hqdefault.jpg", yt.picture)
        val sh = mediaCardOf(post(short), linkPreviews = true)!!
        assertEquals(MediaLink.YouTube.Kind.Shorts, (sh.link as MediaLink.YouTube).kind)
        val song = mediaCardOf(post(track), linkPreviews = true)!!
        assertEquals("Song", (song.link as MediaLink.Spotify).kindLabel)
        assertEquals("Rick Astley · Whenever You Need Somebody", spotifySubtitle(song.og.description))
        val list = mediaCardOf(post(playlist), linkPreviews = true)!!
        assertEquals("Playlist", (list.link as MediaLink.Spotify).kindLabel)
        assertEquals("The hottest 50. Cover: Bad Bunny", spotifySubtitle(list.og.description))
        assertEquals("https://i.scdn.co/image/ab67706f00000002ae9e9a623f64b07a8e706e68", list.picture)
        // With link previews off, nothing changes: no card, and the text stays.
        assertNull(mediaCardOf(post(video), linkPreviews = false))
    }

    /** What is drawn beside the card of [link]'s preview when the message says [message]. */
    private fun drawn(message: String, link: String = video): String {
        val p = post(link, message)
        return textBesideCard(p.message, mediaCardOf(p, linkPreviews = true)!!)
    }

    /** A youtu.be link as the server answered it: written bare, and pasted as a Markdown link. */
    private val youtuBe: JsonObject = MattermostJson.parseToJsonElement(
        checkNotNull(javaClass.getResourceAsStream("/embeds/youtu-be.json")).bufferedReader().use { it.readText() }
    ).jsonObject

    private fun youtuBePost(key: String, message: String? = null): Post {
        val entry = youtuBe[key]!!.jsonObject
        return Post(id = "p1", message = message ?: entry["message"]!!.jsonPrimitive.content,
            metadata = MattermostJson.decodeFromJsonElement(PostMetadata.serializer(), entry["metadata"]!!))
    }

    @Test
    fun aYoutuBeLinkUnderWordsShowsTheWordsAndTheCardOnly() {
        val address = youtuBePost("bare").message
        assertEquals("https://youtu.be/jNQXAC9IVRw?si=PaStE1kQpLmN3oPq", address)
        val words = "Yayaya yayayaya yayayaya  @alice @bob"
        val p = youtuBePost("bare", "$words\n\n$address")
        val card = mediaCardOf(p, linkPreviews = true)!!
        assertEquals(video, card.link.canonical)
        assertEquals("Me at the zoo", card.title)
        assertEquals(words, textBesideCard(p.message, card))
        // The message itself is not changed: copying, editing and quoting still have the address.
        assertEquals("$words\n\n$address", p.message)
        // The link alone: nothing is drawn but the card.
        assertEquals("", textBesideCard(address, card))
        // Pasted as a Markdown link, the server keeps no preview: no card, and the text stays whole.
        assertNull(mediaCardOf(youtuBePost("pasted"), linkPreviews = true))
    }

    @Test
    fun aMessageThatIsOnlyTheLinkDrawsNothingButTheCard() {
        assertEquals("", drawn(video))
        assertEquals("", drawn("  $video \n"))
        assertEquals("", drawn("www.youtube.com/watch?v=jNQXAC9IVRw"))
        assertEquals("", drawn("<$video>"))
        assertEquals("", drawn("https://youtu.be/jNQXAC9IVRw"))
        assertEquals("", drawn(track, track))
        assertEquals("", drawn("$track?si=0123456789abcdef", track))
        assertEquals("", drawn(short, short))
        // Twice, alone on their lines, both go.
        assertEquals("", drawn("$video\n\nhttps://youtu.be/jNQXAC9IVRw"))
    }

    @Test
    fun theAddressGoesAtTheMessagesEdgesAndOnALineOfItsOwn() {
        val yt = "https://youtu.be/jNQXAC9IVRw"
        // First.
        assertEquals("look at this", drawn("$yt\n\nlook at this"))
        assertEquals("look at this", drawn("$yt\nlook at this"))
        assertEquals("look at this", drawn("$yt look at this"))
        assertEquals("look at this", drawn("\n  $yt  \nlook at this"))
        // Last.
        assertEquals("look at this", drawn("look at this\n\n$yt"))
        assertEquals("look at this:", drawn("look at this: $yt"))
        assertEquals("look at this", drawn("look at this\n$yt \n\n"))
        // On a line of its own in the middle.
        assertEquals("Hello\nBye", drawn("Hello\n$yt\nBye"))
        assertEquals("Hello\n\nBye", drawn("Hello\n\n  $yt \n\nBye"))
        assertEquals("Hello\n\nBye", drawn("Hello\n$yt\n\nBye"))
        assertEquals("Hello\n\nBye", drawn("Hello\n\n$yt\nBye"))
        // Every such place goes; between words it stays.
        assertEquals("look", drawn("$yt\n\nlook\n\n$video"))
        assertEquals("look at $yt and", drawn("look at $yt and $yt"))
        assertEquals("a\nb", drawn("$yt\na\n$yt\nb\n$yt"))
        // Written in angle brackets, or as www.
        assertEquals("look", drawn("<$yt>\nlook"))
        assertEquals("look", drawn("look www.youtube.com/watch?v=jNQXAC9IVRw"))
        assertEquals("look", drawn("look\n<www.youtube.com/watch?v=jNQXAC9IVRw>"))
        // What is left keeps its own Markdown: a list, a quote, a code block after it.
        assertEquals("- one\n- two", drawn("$yt\n\n- one\n- two"))
        assertEquals("> said", drawn("> said\n\n$yt"))
        assertEquals("    let x = 1", drawn("$yt\n\n    let x = 1"))
        assertEquals("**bold** and `code`", drawn("**bold** and `code`\n$yt"))
        // Line ends written \r\n.
        assertEquals("Hello\r\nBye", drawn("Hello\r\n$yt\r\nBye"))
    }

    @Test
    fun theAddressStaysWhereLeavingItOutWouldChangeTheText() {
        val yt = "https://youtu.be/jNQXAC9IVRw"
        listOf(
            // Between words, or touching other characters.
            "look $yt now", "look ($yt)", "$yt, look", "look $yt.", "$video.", "look:$yt",
            // A Markdown link's words, emphasis.
            "[watch this]($video)", "[$video]($video)", "look [$yt]($yt)", "**$video**", "**look\n$yt**",
            // Code: inline, fenced, indented.
            "`$yt`", "look `$yt`", "`look\n$yt\nnow`", "```\n$yt\n```", "look\n\n```\n$yt\n```", "~~~\n$yt", "    $yt", "look\n\n    $yt",
            // A quote, a list, a heading, a table.
            "> $yt", "> look\n>\n> $yt", "> look\n    $yt", "- $yt", "1. look\n2. $yt", "# $yt", "a | b\n-- | --\nc | $yt",
            // Another video than the card's.
            "https://youtu.be/aaaaaaaaaaa", "look https://youtu.be/aaaaaaaaaaa", "https://youtu.be/aaaaaaaaaaa\nlook",
            // Where what is left would read as other Markdown.
            "--- $yt", "$yt\n    look", "$yt # look", "$yt - look", "![a](https://example.com/a.png) $yt", "```js $yt",
        ).forEach { assertEquals(it, it, drawn(it)) }
    }

    @Test
    fun whatIsDrawnIsAlwaysTheMessagesOwnCharacters() {
        val card = mediaCardOf(post(video), linkPreviews = true)!!
        val pieces = listOf("https://youtu.be/jNQXAC9IVRw", "<$video>", "www.youtube.com/watch?v=jNQXAC9IVRw", "https://youtu.be/aaaaaaaaaaa",
            "look", "@alice", ":smile:", " ", "  ", "\n", "\n\n", "\r\n", "    ", "`", "```", "> ", "- ", "1. ", "# ", "**", "_", "|", "---", "(", ")", ".", "\t")
        val random = java.util.Random(39)
        repeat(4000) {
            val message = (0 until 1 + random.nextInt(9)).joinToString("") { pieces[random.nextInt(pieces.size)] }
            val shown = textBesideCard(message, card)
            if (shown == message) return@repeat
            // Taken out, never added or changed: what is left is the message's characters in order.
            var at = 0
            for (ch in shown) { at = message.indexOf(ch, at) + 1; assertTrue(message, at > 0) }
            // And what went holds the card's address.
            assertTrue(message, Regex("jNQXAC9IVRw").findAll(shown).count() < Regex("jNQXAC9IVRw").findAll(message).count())
        }
    }

    @Test
    fun aSpotifyLinkGoesTheSameWays() {
        val sp = "https://open.spotify.com/intl-de/track/4PTG3Z6ehGkBFwjybzWkR8?si=a1b2c3d4e5f60718"
        fun d(message: String) = drawn(message, track)
        assertEquals("", d(sp))
        assertEquals("listen", d("$sp\n\nlisten"))
        assertEquals("listen", d("listen $sp"))
        assertEquals("one\ntwo", d("one\n$sp\ntwo"))
        assertEquals("listen", d("<$sp>\nlisten\n$track"))
        listOf(
            "listen $sp now", "[listen]($sp)", "`$sp`", "```\n$sp\n```", "> $sp",
            "https://open.spotify.com/track/0000000000000000000000", "listen https://open.spotify.com/album/4PTG3Z6ehGkBFwjybzWkR8",
        ).forEach { assertEquals(it, it, d(it)) }
        // The playlist's card leaves the song's address alone.
        assertEquals("listen $track", drawn("listen $track\n$playlist", playlist))
    }

    private fun withOg(link: String, change: (JsonObject) -> JsonObject): Post {
        val meta = real[link]!!.jsonObject
        val embed = meta["embeds"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject
        val data = change(embed["data"]!!.jsonObject)
        val changed = JsonObject(meta + ("embeds" to kotlinx.serialization.json.JsonArray(listOf(JsonObject(embed + ("data" to data))))))
        return Post(id = "p1", message = link, metadata = MattermostJson.decodeFromJsonElement(PostMetadata.serializer(), changed))
    }

    private fun JsonObject.with(key: String, value: String) = JsonObject(this + (key to kotlinx.serialization.json.JsonPrimitive(value)))

    @Test
    fun aBlankTitleOrAForeignPageKeepsTheGenericCardAndTheText() {
        assertNull(mediaCardOf(withOg(video) { it.with("title", "  ") }, linkPreviews = true))
        assertNull(mediaCardOf(withOg(video) { it.with("url", "https://consent.youtube.com/m?continue=x") }, linkPreviews = true))
        assertNull(mediaCardOf(withOg(video) { it.with("url", "https://www.google.com/sorry") }, linkPreviews = true))
        assertNull(mediaCardOf(withOg(track) { it.with("url", "https://www.youtube.com/watch?v=jNQXAC9IVRw") }, linkPreviews = true))
        // og.url blank, or on the same service, is fine.
        assertNotNull(mediaCardOf(withOg(video) { it.with("url", "") }, linkPreviews = true))
        assertNotNull(mediaCardOf(withOg(video) { it.with("url", "https://m.youtube.com/watch?v=jNQXAC9IVRw") }, linkPreviews = true))
        // A link the server previewed that isn't YouTube or Spotify.
        assertNull(mediaCardOf(Post(id = "p", message = "x", metadata = PostMetadata(embeds = listOf(
            ceo.villa.matty.data.api.PostEmbed("opengraph", "https://example.com/", MattermostJson.parseToJsonElement("""{"title":"Example"}""")),
        ))), linkPreviews = true))
        assertNull(mediaCardOf(Post(id = "p", message = "x"), linkPreviews = true))
    }

    // ---- Spotify's page titles ----

    /** Spotify's previews of a track, an album, a playlist and an artist, as a Mattermost server sent them. */
    private val spotify: JsonObject = MattermostJson.parseToJsonElement(
        checkNotNull(javaClass.getResourceAsStream("/embeds/spotify.json")).bufferedReader().use { it.readText() }
    ).jsonObject

    private fun spotifyPost(key: String): Post {
        val entry = spotify[key]!!.jsonObject
        return Post(id = "p1", message = entry["message"]!!.jsonPrimitive.content,
            metadata = MattermostJson.decodeFromJsonElement(PostMetadata.serializer(), entry))
    }

    @Test
    fun aSpotifyCardsTitleIsTheNameAlone() {
        val cards = listOf("sp-track", "sp-album", "sp-playlist", "sp-artist").map { mediaCardOf(spotifyPost(it), linkPreviews = true)!! }
        assertEquals("Listen to Abbey Road (Remastered 2009) - Album by The Beatles | Spotify", cards[1].og.title)
        assertEquals(
            listOf("Never Gonna Give You Up", "Abbey Road (Remastered 2009)", "Today\u2019s Top Hits", "Rick Astley"),
            cards.map { it.title },
        )
        // The whole wrapper goes, then a last "- <Kind> by <name>".
        assertEquals("Things", spotifyTitle("Listen to Things | Spotify"))
        assertEquals("Things", spotifyTitle("Listen to Things - Podcast by Alice | Podcast on Spotify"))
        assertEquals("Things - Live", spotifyTitle("Listen to Things - Live - Single by Bob | Spotify"))
        assertEquals("Things - Album by Carol", spotifyTitle("Listen to Things - Album by Carol - EP by Dave | Spotify"))
        assertEquals("Things - Remix by Erin", spotifyTitle("Listen to Things - Remix by Erin | Spotify"))
        listOf("Album", "Single", "EP", "Song", "Compilation", "Playlist", "Podcast", "Episode", "Audiobook", "Chapter")
            .forEach { assertEquals(it, "Things", spotifyTitle("Listen to Things - $it by Alice | Spotify")) }
        // Look-alikes stay whole.
        listOf(
            "Abbey Road",
            "Listen to Abbey Road",
            "Listen to Abbey Road - Album by The Beatles",
            "Abbey Road - Album by The Beatles",
            "Abbey Road - Album by The Beatles | Spotify",
            "Listen to Abbey Road | Spotify and more",
            "Listen to Abbey Road |  on Spotify",
            "Listen to | Spotify",
            "Listen to   | Spotify",
            "",
        ).forEach { assertEquals(it, spotifyTitle(it)) }
        // On a card: a Spotify title that is not wrapped stays whole, and a YouTube title is never changed.
        val bare = "Abbey Road - Album by The Beatles"
        assertEquals(bare, mediaCardOf(withOg(track) { it.with("title", bare) }, linkPreviews = true)!!.title)
        val wrapped = "Listen to Things - Album by Alice | Spotify"
        assertEquals(wrapped, mediaCardOf(withOg(video) { it.with("title", wrapped) }, linkPreviews = true)!!.title)
        assertEquals("Me at the zoo", mediaCardOf(post(video), linkPreviews = true)!!.title)
    }

    // ---- how it is drawn ----

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    private fun code(file: String) = File(main, file).readText().lines().map { it.trim() }
        .filterNot { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }

    @Test
    fun theTextIsHiddenOnlyForTheCardThatIsDrawn() {
        val item = code("ui/chat/MessageItem.kt")
        assertTrue(item.any { it.contains("mediaCardOf(post, settings.linkPreviews)") })
        assertTrue(item.any { it.contains("textBesideCard(post.message, it)") })
        // The text drawn is what is left of the message; nothing when the card stood for all of it.
        assertTrue(item.any { it.startsWith("if (shown.isNotBlank()) MarkdownText(shown, images = images, edited = post.editAt > 0, sizeFrom = post.message)") })
        assertTrue(item.any { it.startsWith("val standsIn = card != null && post.message.isNotBlank() && shown.isBlank()") })
        assertFalse(item.any { it.contains("MarkdownText(post.message, images") })
        assertTrue(item.any { it.contains("EmbedView(e, images, card)") })
        // An edited link-only message keeps its mark, under the card.
        assertTrue(item.any { it.contains("standsIn && e == card?.embed && post.editAt > 0") })
        assertTrue(item.any { it.contains("Text(\"(edited)\", style = MaterialTheme.typography.labelSmall, color = c.textTertiary)") })
        val parts = code("ui/chat/MessageParts.kt")
        assertTrue(parts.any { it.contains("if (card != null && card.embed == embed) { MediaCardView(card); return }") })
    }

    @Test
    fun anEmojiBesideTheCardIsDrawnAtTheSizeOfTheWholeMessage() {
        val yt = "https://youtu.be/jNQXAC9IVRw"
        val customs = setOf("pepe-pray")
        for ((message, left) in listOf("🔥 $yt" to "🔥", ":pepe-pray: $yt" to ":pepe-pray:", "$yt\n\n🔥🔥" to "🔥🔥")) {
            assertEquals(left, drawn(message))
            // Alone, what is left would be drawn large; the whole message holds the address, so it is not.
            assertTrue(message, EmojiStore.isEmojiOnly(left, customs))
            assertFalse(message, EmojiStore.isEmojiOnly(message, customs))
        }
        // A message that is only emoji, with no card, is drawn whole and large.
        val only = Post(id = "p1", message = "🔥 :pepe-pray:")
        assertNull(mediaCardOf(only, linkPreviews = true))
        assertTrue(EmojiStore.isEmojiOnly(only.message, customs))
        // The body decides the size from the whole message, whatever part of it is drawn.
        val item = code("ui/chat/MessageItem.kt")
        assertTrue(item.any { it.startsWith("if (shown.isNotBlank()) MarkdownText(shown, images = images, edited = post.editAt > 0, sizeFrom = post.message)") })
        val view = code("ui/chat/MarkdownView.kt")
        val at = view.indexOfFirst { it.startsWith("fun MarkdownText(") }
        assertTrue(at >= 0)
        val body = view.subList(at, view.indexOfFirst { it.startsWith("private fun MdBlockView(") })
        assertTrue(body.subList(0, body.indexOf(") {")).contains("sizeFrom: String = text,"))
        assertTrue(body.contains("val jumbo = remember(sizeFrom, customs.size) { EmojiStore.isEmojiOnly(sizeFrom, customs.keys) }"))
        assertFalse(body.any { it.contains("isEmojiOnly(text") })
        // Every other caller draws its whole text, so its size still comes from that text.
        for (file in listOf("ui/chat/MessageParts.kt", "ui/home/ChannelScreens.kt", "ui/plugins/InteractiveDialogView.kt", "ui/chat/MessageItem.kt")) {
            val calls = code(file).filter { it.contains("MarkdownText(") && !it.startsWith("import") }
            assertTrue(file, calls.isNotEmpty())
            for (call in calls) assertTrue(call, !call.contains("sizeFrom") || call.contains("MarkdownText(shown, images = images"))
        }
    }

    @Test
    fun theCardsLoadOnlyTheServersPreviewPictureAndOpenOnlyTheCanonicalLink() {
        val cards = code("ui/chat/MediaCards.kt").joinToString("\n")
        assertTrue(cards.contains("repo.client.proxiedImage(it, repo.imageProxyEnabled)"))
        assertFalse(cards.contains("ytimg"))
        assertFalse(cards.contains("img.youtube"))
        assertFalse(cards.contains("scdn"))
        assertFalse(cards.contains("PostMediaImage"))
        assertFalse(cards.contains("openUrl"))
        assertEquals(2, Regex("actions\\.openInApp\\(link\\.canonical\\)").findAll(cards).count())
        assertEquals(2, Regex("onLongClick = longPress").findAll(cards).count())
        assertEquals(2, Regex("widthIn\\(max = 320\\.dp\\)").findAll(cards).count())
        assertTrue(cards.contains("Color(0xFFFF0000)"))
        assertTrue(cards.contains("Color(0xFF1DB954)"))
        // The artwork's shape is the card's, never og's width.
        assertFalse(cards.contains(".width >"))
        // The link card keeps its crop; the others draw whole.
        val parts = code("ui/chat/MessageParts.kt")
        assertTrue(parts.any { it.startsWith("PostMediaImage(img, images, maxWidth = 320.dp, maxHeight = 200.dp, contentScale = ContentScale.Crop)") })
    }

    @Test
    fun bothCardsShowTheCardsTitleAndAScreenReaderHearsIt() {
        val cards = code("ui/chat/MediaCards.kt")
        assertEquals(2, cards.count { it.startsWith("Text(card.title, style = MaterialTheme.typography.titleSmall,") })
        assertFalse(cards.any { "og.title" in it })
        // Each card is read as one, from the texts it shows: nothing else is said in their place.
        assertEquals(2, cards.count { it.removeSuffix(",") == ".semantics(mergeDescendants = true) {}" })
        assertTrue(cards.filter { "contentDescription" in it }.all { "contentDescription = null" in it })
    }

    @Test
    fun aTapOpensTheirAppFirst() {
        val nav = code("ui/Navigator.kt")
        val at = nav.indexOfFirst { it.startsWith("override fun openInApp(url: String)") }
        assertTrue(at > 0)
        val body = nav.subList(at, at + 12).joinToString("\n")
        assertTrue(body.contains("isHttps"))
        assertTrue(body.contains("Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)"))
        assertTrue(body.contains(".addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)"))
        assertTrue(body.contains("catch (_: ActivityNotFoundException) { openUrl(url) }"))
        assertTrue(body.contains("catch (_: SecurityException) { openUrl(url) }"))
        assertFalse(body.contains("resolveActivity"))
        assertFalse(body.contains("queryIntentActivities"))
        // Every other ChatActions keeps compiling: the method has a body that opens as before.
        val opened = ArrayList<String>()
        val actions = object : ChatActions {
            override fun openUser(userId: String) {}
            override fun openUsername(username: String) {}
            override fun openChannel(channelId: String) {}
            override fun openChannelByName(name: String) {}
            override fun openThread(rootId: String) {}
            override fun openUrl(url: String) { opened += url }
            override fun openMedia(url: String, isVideo: Boolean, title: String) {}
            override fun openFile(file: FileInfo) {}
            override fun search(terms: String) {}
            override fun openPlugin(pluginId: String, args: Map<String, String>) {}
            override fun messageUser(userId: String) {}
        }
        actions.openInApp(video)
        assertEquals(listOf(video), opened)
    }

    @Test
    fun theWordsSayWhatHappens() {
        val root = main.parentFile.parentFile.parentFile.parentFile.parentFile.parentFile.parentFile
        val privacy = File(root, "docs/PRIVACY.md").readText().replace(Regex("\\s+"), " ")
        assertTrue(privacy.contains("YouTube and Spotify links show as cards made from your server's link preview. Their pictures load as any link preview's picture does: from YouTube's or Spotify's picture servers, or through your server when it has a copy or its image proxy is on. Matty opens YouTube or Spotify only when you tap a card, and then in their app if you have it."))
        val features = File(root, "docs/FEATURES.md").readText().replace(Regex("\\s+"), " ")
        assertTrue(features.contains("YouTube and Spotify links show as cards"))
        assertTrue(features.contains("The card stands in for the link's address when the address is the whole message, a line of its own, or the first or last thing in it; the rest of the message stays as written"))
        assertFalse(features.contains("When a message is only that link"))
    }
}
