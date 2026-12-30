package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.OpenGraph
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostEmbed
import ceo.villa.matty.data.api.PostMetadata
import ceo.villa.matty.data.session.Settings
import ceo.villa.matty.data.session.YouTubeApp
import ceo.villa.matty.ui.LinkApp
import ceo.villa.matty.ui.LinkWays
import ceo.villa.matty.ui.chat.cardAddress
import ceo.villa.matty.ui.openWords
import ceo.villa.matty.ui.playsOtherSites
import ceo.villa.matty.ui.settings.youTubeChoices
import ceo.villa.matty.ui.settings.youTubeWords
import ceo.villa.matty.ui.videoLinkOf
import ceo.villa.matty.ui.waysOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Which app a link to a video opens in, and which others are offered for it. */
class VideoAppsTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main") }.first { it.isDirectory }
    private fun source(path: String) = File(main, "java/ceo/villa/matty/$path").readText()

    private val video = videoLinkOf("https://youtu.be/abc123_X-Yz")!!
    private val twitch = videoLinkOf("https://www.twitch.tv/monstercat")!!
    private val post = videoLinkOf("https://x.com/a/status/123")!!
    private val tube = LinkApp.OpenTubeX
    private val free = LinkApp.FreeTube
    private val usual = LinkApp.Usual

    @Test fun `with neither app installed nothing changes`() {
        for (link in listOf(video, twitch, post)) for (app in YouTubeApp.entries) assertEquals(LinkWays(null, emptyList()), waysOf(link, emptyList(), Settings(youTubeApp = app)))
    }

    @Test fun `YouTube opens in the first app installed, or in the one chosen`() {
        assertEquals(LinkWays(tube, listOf(free, usual)), waysOf(video, listOf(tube, free), Settings()))
        assertEquals(LinkWays(free, listOf(usual)), waysOf(video, listOf(free), Settings()))
        assertEquals(LinkWays(free, listOf(tube, usual)), waysOf(video, listOf(tube, free), Settings(youTubeApp = YouTubeApp.FreeTube)))
        assertEquals("both are still offered", LinkWays(null, listOf(tube, free)), waysOf(video, listOf(tube, free), Settings(youTubeApp = YouTubeApp.Usual)))
        assertEquals("the chosen one is gone", LinkWays(null, listOf(tube)), waysOf(video, listOf(tube), Settings(youTubeApp = YouTubeApp.FreeTube)))
        assertEquals("the switch for the other sites says nothing of YouTube", tube, waysOf(video, listOf(tube), Settings(openTubeXLinks = false)).app)
    }

    @Test fun `the other sites open in OpenTubeX unless that is off`() {
        assertEquals(LinkWays(tube, listOf(usual)), waysOf(twitch, listOf(tube), Settings(youTubeApp = YouTubeApp.Usual)))
        assertEquals(LinkWays(null, listOf(tube)), waysOf(twitch, listOf(tube), Settings(openTubeXLinks = false)))
        assertEquals("a post can be text alone: only when it is asked for", LinkWays(null, listOf(tube)), waysOf(post, listOf(tube), Settings()))
    }

    @Test fun `OpenTubeX Lite and FreeTube play YouTube only`() {
        assertEquals(listOf("org.opentubex.app", "org.opentubex.app.nightly", "org.opentubex.app.alpha"), LinkApp.entries.flatMap { it.packages }.filter(::playsOtherSites))
        // Android tells Matty about an app only when the manifest names it.
        val manifest = File(main, "AndroidManifest.xml").readText().substringAfter("<queries>").substringBefore("</queries>")
        assertEquals(LinkApp.entries.flatMap { it.packages }.toSet(), Regex("<package android:name=\"([^\"]+)\"").findAll(manifest).map { it.groupValues[1] }.toSet())
    }

    @Test fun `Settings offers what is installed and says what happens`() {
        fun offered(there: List<LinkApp>, chosen: YouTubeApp = YouTubeApp.Automatic) = youTubeChoices(there, chosen).map { it.second }
        assertEquals(listOf("Automatic", "OpenTubeX", "FreeTube", "YouTube or browser"), offered(listOf(tube, free)))
        assertEquals(listOf("Automatic", "FreeTube", "YouTube or browser"), offered(listOf(free)))
        assertEquals("what was chosen stays in view", listOf("Automatic", "OpenTubeX", "FreeTube", "YouTube or browser"), offered(listOf(tube), YouTubeApp.FreeTube))
        assertEquals("Videos, playlists and channels open in FreeTube", youTubeWords(listOf(free), YouTubeApp.Automatic))
        assertEquals("Videos, playlists and channels open in OpenTubeX. Automatic takes OpenTubeX before FreeTube", youTubeWords(listOf(tube, free), YouTubeApp.Automatic))
        assertEquals("Videos, playlists and channels open in FreeTube", youTubeWords(listOf(tube, free), YouTubeApp.FreeTube))
        assertTrue(youTubeWords(listOf(tube), YouTubeApp.FreeTube).startsWith("FreeTube isn't installed"))
        assertEquals("They open in the YouTube app, or in your browser without it", youTubeWords(listOf(tube), YouTubeApp.Usual))
        assertEquals(listOf("Open", "Open", "Open in FreeTube"), listOf(null, usual, free).map(::openWords))
    }

    @Test fun `every way out asks first, then looks for the app`() {
        val nav = source("ui/Navigator.kt")
        val open = nav.substringAfter("override fun openUrl(url: String) {").substringBefore("\n    }\n")
        assertTrue(open.indexOf("if (asks(target, inApp = false)) return") in 0 until open.indexOf("if (handedOn(target)) return"))
        assertTrue(open.indexOf("if (handedOn(target)) return") < open.indexOf("CustomTabsIntent"))
        val inApp = nav.substringAfter("override fun openInApp(url: String) {").substringBefore("\n    }\n")
        assertTrue(inApp.indexOf("asks(url, inApp = true)") in 0 until inApp.indexOf("if (handedOn(url)) return"))
        assertTrue(inApp.indexOf("if (handedOn(url)) return") < inApp.indexOf("Intent.ACTION_VIEW"))
        // Picked for one link: asked about like any other, and never handed to the app from Settings after all.
        val picked = nav.substringAfter("fun openIn(url: String, app: LinkApp) {").substringBefore("\n    }\n")
        assertTrue(picked.trimStart().startsWith("if (asks(url, inApp = true, app)) return"))
        assertTrue("usualWay = true" in picked && "finally { agreed = null; usualWay = false }" in picked)
        assertTrue("!usualWay && openInLinkApp(context, url)" in nav)
        // Android can have such an app as the one for the address: then it is the browser's.
        assertTrue(inApp.indexOf("if (straysToLinkApp(context, Uri.parse(url), usualWay)) return openUrl(url)") in 0 until inApp.indexOf("Intent.ACTION_VIEW"))
        assertTrue("if (straysToLinkApp(context, uri, usualWay)) intent.toBrowser()" in open)
        val twitch = source("plugins/villanet/TwitchScreen.kt").substringAfter("internal fun openOutside(").substringBefore("\n}\n")
        assertTrue("if (!strays) try { context.startActivity(view)" in twitch && "if (strays) intent.toBrowser()" in twitch && "picked = toTwitch" in twitch)
    }

    @Test fun `a link goes to one screen, and one from YouTube is never shared`() {
        val apps = source("ui/VideoApps.kt")
        // Five of OpenTubeX's screens take a share, and shared from YouTube it opens a menu.
        assertTrue("screen != null -> view.setClassName(pkg, screen)" in apps && ".setClassName(pkg, OPENTUBEX_SCREEN)" in apps)
        assertTrue("link.youTube -> null" in apps && apps.indexOf("link.youTube -> null") < apps.indexOf("Intent(Intent.ACTION_SEND)"))
        assertFalse("only what was rebuilt goes along", "Uri.parse(url)" in apps)
    }

    @Test fun `the message sheet opens what the card opens, and names its site`() {
        fun card(url: String, own: String, title: String = "A title") = PostEmbed("opengraph", url, MattermostJson.encodeToJsonElement(OpenGraph.serializer(), OpenGraph(title = title, url = own)))
        fun post(vararg cards: PostEmbed) = Post(id = "p", metadata = PostMetadata(embeds = cards.toList()))
        val short = "https://short.example/a"
        val rumble = "https://rumble.com/v6abc1.html"
        assertEquals(rumble, cardAddress(post(card(short, rumble)), linkPreviews = true))
        assertEquals("no card, so the link in the text", short, cardAddress(post(card(short, rumble)), linkPreviews = false))
        assertEquals("nothing to draw", short, cardAddress(post(card(short, rumble, title = "")), linkPreviews = true))
        assertEquals(rumble, cardAddress(post(card(rumble, "")), linkPreviews = true))
        assertEquals("https://www.youtube.com/watch?v=abc123_X-Yz", cardAddress(post(card("https://youtu.be/abc123_X-Yz?si=x", "https://www.youtube.com/watch?v=abc123_X-Yz&pp=x")), linkPreviews = true))
        assertEquals("which of the two isn't said", null, cardAddress(post(card(rumble, rumble), card(short, short)), linkPreviews = true))
        assertEquals(null, cardAddress(post(), linkPreviews = true))
        assertTrue("OtherWays(rememberLinkWays(linked).others, site = linked?.let(::realHost))" in source("ui/chat/ChatScreen.kt"))
    }
}
