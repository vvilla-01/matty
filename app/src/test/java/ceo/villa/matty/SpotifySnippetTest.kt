package ceo.villa.matty

import ceo.villa.matty.data.api.OgImage
import ceo.villa.matty.data.api.OpenGraph
import ceo.villa.matty.ui.chat.snippetCard
import ceo.villa.matty.ui.chat.spotifySnippet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Spotify's "Copy embed code", pasted whole, is drawn as its card; any other HTML stays text. */
class SpotifySnippetTest {
    private val id = "4PTG3Z6ehGkBFwjybzWkR8"
    private val track = "https://open.spotify.com/track/$id"
    private val code = "<iframe data-testid=\"embed-iframe\" style=\"border-radius:12px\" " +
        "src=\"https://open.spotify.com/embed/track/$id?utm_source=generator&amp;theme=0&amp;t=42\" " +
        "width=\"420\" height=\"152\" frameBorder=\"0\" allowfullscreen=\"\" " +
        "allow=\"autoplay; clipboard-write; encrypted-media; fullscreen; picture-in-picture\" loading=\"lazy\"></iframe>"

    @Test fun theCodeIsReadForItsKindAndIdOnly() {
        assertEquals(track, spotifySnippet(code)?.canonical)
        assertEquals("with a line under it", track, spotifySnippet("\n$code\n")?.canonical)
        assertEquals("Playlist", spotifySnippet(code.replace("/track/", "/playlist/"))?.kindLabel)
        assertEquals(track, spotifySnippet(code.replace('"', '\''))?.canonical)
        assertEquals("written plain", track, spotifySnippet(code.replace("allowfullscreen=\"\"", "allowfullscreen").replace("\"420\"", "100%"))?.canonical)
    }

    @Test fun anythingElseStaysText() {
        for (other in listOf(
            "look $code", "$code $code", "`$code`", track, "",
            code.replace("open.spotify.com", "open.spotify.com.evil.example"),
            code.replace("https://", "http://"),
            code.replace("/embed/track", "/track"),
            code.replace("/embed/", "/embed/../"),
            code.replace("https://open", "https://open:8443").replace(":8443.spotify", ".spotify").replace("spotify.com/", "spotify.com:8443/"),
            code.replace("loading=\"lazy\"", "onload=\"alert(1)\""),
            code.replace("loading=\"lazy\"", "loading=\"lazy\" src=\"$track\""),
            code.replace("loading=\"lazy\"", "srcdoc=\"x\""),
            code.replace("border-radius:12px", "position:fixed"),
            code.replace("></iframe>", "><b>x</b></iframe>"),
            code.replace(id, "short"),
            code.replace("lazy", "l".repeat(9000)),
        )) assertNull(other, spotifySnippet(other))
    }

    @Test fun theCardSaysWhatTheServersPreviewSays() {
        val link = spotifySnippet(code)!!
        val card = snippetCard(link, OpenGraph(url = track, title = "Listen to Summer - Song by Emma | Spotify", images = listOf(OgImage(url = "https://i.example/x.jpg"))))
        assertEquals("Summer", card.title)
        assertEquals("https://i.example/x.jpg", card.picture)
    }

    @Test fun withoutAPreviewTheCardIsNamedByItsKind() {
        val link = spotifySnippet(code)!!
        for (none in listOf(null, OpenGraph(), OpenGraph(title = "Sorry", url = "https://www.google.com/sorry"))) {
            val card = snippetCard(link, none)
            assertEquals("Song on Spotify", card.title)
            assertNull(card.picture)
        }
    }

    @Test fun nothingOfTheCodeIsEverOpened() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        val file = File(main, "ui/chat/SpotifySnippet.kt").readText()
        assertTrue("the server is asked, for the address built here", "repo.client.openGraph(link.canonical)" in file)
        assertTrue(listOf("WebView", "OkHttp", "openUrl", "AsyncImage").none { it in file })
        val body = File(main, "ui/chat/MessageItem.kt").readText()
        assertTrue("if (snippet != null) (if (settings.linkPreviews) \"\" else snippet.canonical)" in body)
    }
}
