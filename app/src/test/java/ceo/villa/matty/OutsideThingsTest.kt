package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.PostImage
import ceo.villa.matty.plugins.Ongoing
import ceo.villa.matty.ui.asksBefore
import ceo.villa.matty.ui.chat.TappedPictures
import ceo.villa.matty.ui.chat.apartIn
import ceo.villa.matty.ui.chat.measureOf
import ceo.villa.matty.ui.chat.pictureWaits
import ceo.villa.matty.ui.chat.shapeOf
import ceo.villa.matty.ui.chat.standsApart
import ceo.villa.matty.ui.components.dockLine
import ceo.villa.matty.ui.components.videoClock
import ceo.villa.matty.ui.realHost
import ceo.villa.matty.ui.saysItsSite
import ceo.villa.matty.ui.switchWarning
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What leads out of a conversation: links to other sites, their pictures, a video taken along, another server. */
class OutsideThingsTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private fun source(path: String) = File(main, path).readText()
    private val own = { url: String -> url.startsWith("https://chat.example/") }

    // ---- links ----------------------------------------------------------------------------

    @Test fun `with the question on, every web address but the server's own asks`() {
        assertTrue(asksBefore("https://example.com/a", on = true, own = own))
        assertTrue(asksBefore("http://example.com", on = true, own = own))
        assertTrue("one without a scheme opens as https", asksBefore("example.com/a", on = true, own = own))
        assertFalse(asksBefore("https://chat.example/team/pl/abc", on = true, own = own))
        assertFalse(asksBefore("mailto:a@example.com", on = true, own = own))
        assertFalse(asksBefore("tel:+4412345", on = true, own = own))
        assertFalse(asksBefore("https://example.com/a", on = false, own = own))
    }

    @Test fun `the question names the site the browser would go to`() {
        assertEquals("example.com", realHost("https://example.com/login?next=bank.example"))
        assertEquals("what stands before the @ is a name, not the site", "evil.example", realHost("https://bank.example@evil.example/"))
        assertEquals("a look-alike in another alphabet as it is really called", "xn--exmple-4nf.com", realHost("https://ex\u0430mple.com/"))
        assertEquals("example.com", realHost("HTTPS://EXAMPLE.com:443/A"))
    }

    @Test fun `an address that can't be read is asked about too, by the site written in it`() {
        // Not a name by the rules, so nothing here can read it. A browser opens it all the same.
        for ((url, site) in listOf(
            "https://xn--zzzzzzzzz99999.evil.example/login" to "xn--zzzzzzzzz99999.evil.example",
            "https://bank.example@xn--0.evil.example/" to "xn--0.evil.example",
            "https://ev\til.example/" to "evil.example",
            "https:\\\\${"a".repeat(64)}.example?x" to "${"a".repeat(64)}.example",
        )) {
            assertTrue(url, asksBefore(url, on = true, own = own))
            assertFalse(url, asksBefore(url, on = false, own = own))
            assertEquals(url, site, realHost(url))
        }
        assertFalse(asksBefore("/team/pl/abc", on = true, own = own))
        assertFalse(asksBefore("", on = true, own = own))
    }

    @Test fun `an address held down is agreed to only when it says where it goes`() {
        assertTrue(saysItsSite("https://example.com/login"))
        assertTrue(saysItsSite("HTTPS://Example.com:443"))
        assertTrue(saysItsSite("https://xn--exmple-4nf.com/"))
        assertFalse("a name before the @", saysItsSite("https://bank.example@evil.example/"))
        assertFalse("a look-alike in another alphabet", saysItsSite("https://ex\u0430mple.com/"))
        assertFalse("letters written as numbers", saysItsSite("https://%65vil.example/"))
        assertFalse("one that can't be read", saysItsSite("https://xn--0.evil.example/"))
        assertFalse(saysItsSite("example.com/a"))
    }

    @Test fun `every way out asks, and what was agreed to opens without a second question`() {
        val nav = source("ui/Navigator.kt")
        val open = nav.substringAfter("override fun openUrl(url: String) {").substringBefore("\n    }\n")
        // Permalinks and other places inside Matty are opened before the question is reached.
        assertTrue(open.indexOf("openChannelByName(") in 0 until open.indexOf("if (asks(target, inApp = false)) return"))
        assertTrue(open.indexOf("if (asks(target, inApp = false)) return") < open.indexOf("Uri.parse(asOpened(target))"))
        assertTrue("if (url.toWebUrlOrNull()?.isHttps != true || asks(url, inApp = true)) return" in nav)
        val root = source("ui/MattyRoot.kt")
        assertTrue("nav.pendingLink = null; nav.openAgreed(OutsideLink(url))" in root)
        assertTrue("nav.heldLink = null; if (saysItsSite(url)) nav.openAgreed(OutsideLink(url)) else nav.openUrl(url)" in root)
        assertTrue("a command's address is asked about by the site it goes to", "showSnackbar(\"Open ${'$'}{realHost(url)}?\"" in root)
        assertTrue("OutsideLinkDialog(link, onOpen = { nav.outsideLink = null; nav.openAgreed(link) }, onDismiss = { nav.outsideLink = null })" in root)
    }

    // ---- pictures from other sites --------------------------------------------------------

    @Test fun `another site's picture waits for its tap only while the switch is off`() {
        val gif = "https://media.giphy.com/media/x/giphy.gif"
        assertFalse(pictureWaits(gif, remote = true, tapped = false, own = own))
        assertTrue(pictureWaits(gif, remote = false, tapped = false, own = own))
        assertFalse(pictureWaits(gif, remote = false, tapped = true, own = own))
        assertFalse("the server's own", pictureWaits("https://chat.example/api/v4/files/x", remote = false, tapped = false, own = own))
        assertTrue("words around the address change nothing", pictureWaits(" $gif ", remote = false, tapped = false, own = own))
    }

    @Test fun `another site's picture waits behind the server's image proxy too`() {
        // A server with its proxy on writes every picture in a post and a link preview this way.
        val client = MattermostClient("https://chat.example/mm", "token", OkHttpClient())
        val gif = "https://media.giphy.com/media/x/giphy.gif"
        val proxied = "https://chat.example/mm/api/v4/image?url=https%3A%2F%2Fmedia.giphy.com%2Fmedia%2Fx%2Fgiphy.gif"
        assertEquals(gif, client.behindProxy(proxied))
        val copy = proxied.replace("api/v4/image", "plugins/ceo.villa.matty/api/v1/picture")
        val dots = listOf(proxied.replace("/image", "/x%2F..%2Fimage"), copy.replace("/picture", "/x%2F..%2Fpicture"), copy.replace("/v1/", "/v1/x/..%2F"), copy.replace("/picture", "/%2E%2F/picture"))
        for (url in dots + listOf(proxied, " $proxied ", proxied.replace("/api/", "//api/"), proxied.replace("/image", "/im%61ge"), copy, copy.replace("ceo.villa", "ceo%2Evilla"), copy.replace("/api/", "//api/"))) {
            assertEquals(url, gif, client.behindProxy(url))
            assertTrue(url, pictureWaits(url, remote = false, tapped = false, own = client::isOwnPicture))
        }
        // Whatever else is at the server's address may lead to another site too.
        for (path in listOf("mm/api/v4/image", "mm/api/v4/redirect_location?url=x", "mm/api/v4/files%2F..%2Fimage?url=x", "mm/api/v4/users/x/status", "mm/plugins/other/image?url=x", "mm/oauth/complete", "mm/", "", "other/api/v4/files/x", "mm/static/..%2Fapi/v4/image?url=x")) {
            assertTrue(path, pictureWaits("https://chat.example/$path", remote = false, tapped = false, own = client::isOwnPicture))
        }
        assertFalse("tapped", pictureWaits(proxied, remote = false, tapped = true, own = client::isOwnPicture))
        val own = listOf(
            "api/v4/files/x/preview", "api/v4/files/x", "api/v4/emoji/x/image", "api/v4/users/x/image?_=5", "api/v4/teams/x/image", "api/v4/brand/image",
            "files/x/public?h=y", "static/emoji/1f600.png", "plugins/any.thing/public/icon.png", "plugins/ceo.villa.matty/static/announce/0123456789abcdef",
        ).map { "https://chat.example/mm/$it" }
        for (url in own) {
            assertNull(url, client.behindProxy(url))
            assertFalse(url, pictureWaits(url, remote = false, tapped = false, own = client::isOwnPicture))
        }
        // What only ends as the proxy's address does is the server's own, and stands for no other site.
        for (own in own.map { it.substringBefore('?') } + "https://chat.example/mm/files" + "https://chat.example/mm/static") for (end in listOf("api/v4/image", "plugins/ceo.villa.matty/api/v1/picture")) {
            assertNull("$own/$end", client.behindProxy("$own/$end?url=x"))
        }
        for (path in listOf("mm/x/api/v4/image", "api/v4/image", "mm/mm/api/v4/image", "mm/api/v4/image/x")) assertNull(path, client.behindProxy("https://chat.example/$path?url=x"))
        for (query in listOf("", "?", "?url", "?url=", "?url=https://a.example/x;y&url=https://b.example/x", "?url=a&%75rl=b")) {
            assertEquals("no one address: $query", "", client.behindProxy("https://chat.example/mm/api/v4/image$query"))
        }
        assertFalse("another site's own path means nothing", client.isOwnPicture("https://other.example/api/v4/files/x"))
        assertNull(client.behindProxy("https://other.example/api/v4/image?url=x"))
        val pictures = source("ui/chat/RemotePictures.kt")
        assertTrue("url in TappedPictures, repo.client::isOwnPicture)" in pictures)
        assertTrue("the site named is the one it would come from", "webAddressOf(from)?.host" in pictures && "client.behindProxy(url) ?: url" in pictures)
    }

    @Test fun `a picture among words is drawn below them unless it is a small one, a drawing, or never loaded`() {
        val gif = "https://media.giphy.com/media/x/200.gif?cid=1&rid=200.gif"
        assertTrue(standsApart(gif, PostImage(200, 200, "gif")))
        assertTrue("sent just now, not measured yet", standsApart(gif, null))
        assertTrue("measured in vain", standsApart(gif, PostImage()))
        assertTrue(standsApart(gif, PostImage(48, 48, "png")))
        assertFalse("a badge", standsApart("https://a.example/badge.png", PostImage(90, 20, "png")))
        assertFalse("an icon", standsApart("https://a.example/i.png", PostImage(16, 16, "png")))
        assertFalse(standsApart("https://a.example/badge", PostImage(0, 0, "svg")))
        for (svg in listOf("https://a.example/b.svg", "https://a.example/b.SVG?style=flat", "https://a.example/b.svgz#x")) assertFalse(svg, standsApart(svg, null))
        assertTrue("only the path counts", standsApart("https://a.example/b.gif?from=x.svg", null))
        val client = MattermostClient("https://chat.example/mm", "token", OkHttpClient())
        val badge = "https://chat.example/mm/api/v4/image?url=https%3A%2F%2Fa.example%2Fb.svg%3Fstyle%3Dflat"
        val icon = "https://a.example/i.png"
        val apart = apartIn(mapOf(icon to PostImage(16, 16, "png")), client, proxy = false)
        assertTrue(apart(gif))
        assertTrue("one behind the server's image proxy", apart("https://chat.example/mm/api/v4/image?url=https%3A%2F%2Fa.example%2Fb.gif"))
        for (url in listOf(icon, badge, "http://a.example/b.gif", "file:///sdcard/b.gif", "b.gif")) assertFalse(url, apart(url))
        val view = source("ui/chat/MarkdownView.kt")
        assertTrue("Markdown.parse(text, apart)" in view)
        assertTrue("drawn like any other picture, by the same switch", "is MdBlock.Image -> PostMediaImage(b.url, images, alt = b.alt, link = b.link, size = b.size)" in view)
    }

    @Test fun `a picture posted just now has the size the server measured, though the message leads through its image proxy`() {
        val client = MattermostClient("https://chat.example/mm", "token", OkHttpClient())
        val gif = "https://media.giphy.com/media/x/200.gif?cid=1&rid=200.gif"
        val icon = "https://a.example/i.png"
        fun behind(route: String, url: String) = "https://chat.example/mm/$route?url=" + java.net.URLEncoder.encode(url, "UTF-8")
        for (route in listOf("api/v4/image", "plugins/ceo.villa.matty/api/v1/picture")) {
            val shown = behind(route, gif)
            val size = PostImage(200, 150, "gif")
            // Mattermost measures a new message first and changes the addresses in it after, so what it sends out
            // has the size under the picture's own address. Loaded later, the same message has it under the new one.
            assertEquals("posted just now", size, measureOf(shown, mapOf(gif to size), client))
            assertEquals("loaded later", size, measureOf(shown, mapOf(shown to size), client))
            assertEquals("no image proxy", size, measureOf(gif, mapOf(gif to size), client))
            assertNull("another picture's size", measureOf(shown, mapOf(icon to size), client))
            assertNull(measureOf(shown, emptyMap(), client))
            // An icon posted just now stays among its words, as it does later.
            val apart = apartIn(mapOf(icon to PostImage(16, 16, "png"), gif to size), client, proxy = true)
            assertFalse("an icon", apart(behind(route, icon)))
            assertTrue(apart(shown))
        }
        assertNull("no one address", measureOf("https://chat.example/mm/api/v4/image?url=", mapOf(gif to PostImage(2, 1, "gif")), client))
    }

    @Test fun `a picture the server hasn't measured takes its own shape once it is in, not a box with bars`() {
        assertEquals(4f / 3f, shapeOf(PostImage(200, 150, "gif"))!!, 0.001f)
        for (nothing in listOf(null, PostImage(), PostImage(200, 0, "gif"), PostImage(0, 150, "gif"))) assertNull("$nothing", shapeOf(nothing))
        val parts = source("ui/chat/MessageParts.kt")
        val picture = parts.substring(parts.indexOf("fun PostMediaImage("), parts.indexOf("fun FileAttachments("))
        // The server's size first, then the shape learned from the picture, and only until that is in what its writer says or a 16:9 box.
        assertTrue("val shape = shapeOf(meta) ?: own ?: shapeOf(null, size)" in picture)
        assertTrue("val ratio by animateFloatAsState(shape, tween(TILE_RESIZE_MS)" in picture)
        assertEquals(16f / 9f, shapeOf(null, null), 0.001f)
        assertTrue("var own by remember(address) { mutableStateOf(container.mediaShapes.shape(address)) }" in picture)
        assertTrue("val meta = remember(url, images, repo) { measureOf(url, images, repo.client) }" in picture)
        // A message on its way has the picture's own address and the one that comes back has the proxy's: one shape for both.
        assertTrue("val address = remember(url, repo) { repo.client.behindProxy(url).orEmpty().ifEmpty { url } }" in picture)
        assertTrue("if (shapeOf(meta) == null) container.mediaShapes.learn(address, seen)" in picture)
        // Not told of every shape learned anywhere: a message can hold 150 pictures.
        assertFalse("mediaShapes.version" in picture)
        // Read once, for the largest its box can get: in the box it has before its shape is known it would be too small.
        assertTrue("if (contentScale == ContentScale.Fit) request?.newBuilder()?.size(largest)?.build() else request" in picture)
        for (file in listOf("ui/chat/MessageParts.kt", "ui/chat/MarkdownView.kt")) assertFalse("$file: sizes are looked up in one place", Regex("""images\[""").containsMatchIn(source(file)))
    }

    @Test(timeout = 60_000) fun `an address whose site is far too long to be one is not read as a picture`() {
        val client = MattermostClient("https://chat.example/mm", "token", OkHttpClient())
        val apart = apartIn(emptyMap(), client, proxy = false)
        val letters = (0 until 16_300).map { '\u4e00' + it }.joinToString("")
        for (site in listOf(letters, "@".repeat(16_300), "a".repeat(16_300))) for (start in listOf("https://", "https:", "https:\\/\\", "")) {
            val began = System.nanoTime()
            assertFalse(apart("$start$site/c.gif"))
            assertTrue((System.nanoTime() - began) / 1_000_000 < 200)
        }
        assertTrue("a long address is fine", apart("https://a.example/" + "c".repeat(9_000) + ".gif"))
    }

    @Test fun `a tapped picture stays shown until the sign-in ends`() {
        TappedPictures.clear()
        assertFalse("https://a.example/1.gif" in TappedPictures)
        TappedPictures.add("https://a.example/1.gif")
        assertTrue("https://a.example/1.gif" in TappedPictures)
        assertFalse("https://a.example/2.gif" in TappedPictures)
        repeat(501) { TappedPictures.add("https://b.example/$it.gif") }
        assertTrue("https://b.example/500.gif" in TappedPictures)
        TappedPictures.clear()
        assertFalse("https://b.example/500.gif" in TappedPictures)
        val wipe = source("MattyApp.kt").substringAfter("fun wipeSessionData()").substringBefore("\n    }\n")
        assertTrue("ceo.villa.matty.ui.chat.TappedPictures.clear()" in wipe)
        assertTrue("nor which songs were linked", "ceo.villa.matty.ui.chat.SnippetPreviews.clear()" in wipe)
    }

    @Test fun `no picture in a message is asked for around the switch`() {
        // Everywhere a message draws another site's picture, the address passes the check first.
        val parts = source("ui/chat/MessageParts.kt")
        assertEquals("only the picture itself, once it doesn't wait", 1, Regex("proxiedImage\\(").findAll(parts).count())
        assertTrue("val src = remember(url, waits) { if (waits) null else repo.client.proxiedImage(url, repo.imageProxyEnabled) }" in parts)
        assertTrue("if (waits) null else card.picture?.let { repo.client.proxiedImage(it, repo.imageProxyEnabled) }" in source("ui/chat/MediaCards.kt"))
        assertFalse("proxiedImage(" in source("ui/chat/MessageItem.kt"))
        // Nor ahead of time, and GIF search, which shows nothing else, is away.
        assertTrue("if (!previews || (!remote && !client.isOwnPicture(url))) null else client.proxiedImage(url, proxy)" in source("data/repo/ChatRepository.kt"))
        listOf("ui/chat/Composer.kt", "ui/chat/ChatScreen.kt", "ui/chat/ThreadScreen.kt").forEach { f ->
            assertTrue(f, "gifsOffered(repo)" in source(f))
            assertFalse(f, "repo.gifEnabled" in source(f))
        }
    }

    // ---- the small player -----------------------------------------------------------------

    @Test fun `the small player says where the video stands`() {
        assertEquals("0:00", videoClock(-5))
        assertEquals("0:42", videoClock(42_900))
        assertEquals("12:05", videoClock(725_000))
        assertEquals("1:02:07", videoClock(3_727_000))
        assertEquals("0:42 of 1:30", dockLine(failed = false, loading = false, playing = true, atMs = 42_000, lengthMs = 90_000))
        assertEquals("Paused · 0:42 of 1:30", dockLine(failed = false, loading = false, playing = false, atMs = 42_000, lengthMs = 90_000))
        assertEquals("a video that doesn't say how long it is", "0:42", dockLine(failed = false, loading = false, playing = true, atMs = 42_000, lengthMs = 0))
        assertEquals("Loading…", dockLine(failed = false, loading = true, playing = true, atMs = 0, lengthMs = 0))
        assertEquals("Couldn't play. Tap to try again.", dockLine(failed = true, loading = true, playing = false, atMs = 0, lengthMs = 0))
    }

    @Test fun `a player has one owner, and is let go of exactly once`() {
        val media = source("ui/components/Media.kt")
        assertTrue("onDispose { player.removeListener(heard); if (hold?.given != true) player.release() }" in media)
        val dock = source("ui/components/VideoDock.kt")
        // Taking a second one along lets go of the first.
        val take = dock.substringAfter("fun take(").substringBefore("\n    }\n")
        assertTrue(take.indexOf("close()") in 0 until take.indexOf("hold.given = true"))
        assertTrue("player == null || hold.given" in take)
        // It ends with the session's screen, and pauses when Matty leaves the front.
        assertTrue("DisposableEffect(Unit) { onDispose { VideoDock.close() } }" in dock)
        // Also while its pill isn't there: on another screen, or while something is typed.
        val ends = dock.substringAfter("fun DockEndsHere() {").substringBefore("\n}\n")
        assertTrue("LifecycleEventEffect(Lifecycle.Event.ON_STOP) { VideoDock.playing?.player?.playWhenReady = false }" in ends)
        val bar = source("ui/FloatingBar.kt")
        assertTrue(bar.indexOf("DockEndsHere()") in 0 until bar.indexOf("VideoDockPill("))
    }

    // ---- another server -------------------------------------------------------------------

    @Test fun `leaving a call or a stream for another server is asked about`() {
        assertNull(switchWarning(null, "Work"))
        assertNull(switchWarning(Ongoing(voice = false, watching = false), "Work"))
        val said = listOf(Ongoing(voice = true, watching = false), Ongoing(voice = false, watching = true), Ongoing(voice = true, watching = true)).map { switchWarning(it, "Work")!! }
        assertEquals(3, said.toSet().size)
        assertTrue(said.all { "on Work" in it && "switch to another server" in it })
        assertTrue("voice channel" in said[0] && "stream" !in said[0])
        assertTrue("stream" in said[1] && "voice channel" !in said[1])
    }

    @Test fun `every switch the person makes goes through the question`() {
        // Each place outside the session manager that switches, and what stands before it.
        val switches = main.walkTopDown().filter { it.extension == "kt" && it.name != "MattyApp.kt" }
            .flatMap { f -> val text = f.readText(); Regex("sessions\\.switchTo\\(").findAll(text).map { m -> f.name to text.substring(maxOf(0, m.range.first - 420), m.range.first) } }.toList()
        assertEquals(listOf("LockGate.kt", "LockGate.kt", "MattyRoot.kt", "ServersCard.kt"), switches.map { it.first }.sorted())
        switches.forEach { (file, before) -> assertTrue(file, "serverSwitch.ask" in before) }
        assertTrue("serverSwitch.ask { nav.push(Route.AddServer) }" in source("ui/profile/ServersCard.kt"))
    }
}
