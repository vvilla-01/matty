package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.MessageAttachment
import ceo.villa.matty.ui.ChatActions
import ceo.villa.matty.ui.chat.LinkUrlTag
import ceo.villa.matty.ui.chat.Markdown
import ceo.villa.matty.ui.chat.buildInline
import ceo.villa.matty.ui.theme.Palette
import ceo.villa.matty.ui.theme.mattyColors
import ceo.villa.matty.ui.chat.MdInline
import ceo.villa.matty.ui.chat.asOpened
import ceo.villa.matty.ui.chat.drawnAttachments
import ceo.villa.matty.ui.chat.openShown
import ceo.villa.matty.ui.chat.linkTextNamesAnotherHost
import ceo.villa.matty.ui.chat.readable
import ceo.villa.matty.ui.chat.shownText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** A link whose words show the address of another site than the one it opens: asked about before it opens. */
class LinkHostsTest {
    private fun asks(text: String, url: String) = linkTextNamesAnotherHost(text, url)

    @Test
    fun anotherHostIsNamed() {
        assertEquals("chat-example.evil", asks("https://chat.example.com/login", "https://chat-example.evil/login"))
        assertEquals("chat.example.com.evil.net", asks("chat.example.com", "https://chat.example.com.evil.net/"))
        assertEquals("evil.net", asks("www.example.com/docs", "http://evil.net/docs"))
        assertEquals("evil.net", asks("example.com:8443", "https://evil.net"))
        // A look-alike in other letters: named as the browser will show it.
        assertEquals("xn--exmple-4nf.com", asks("example.com", "https://exаmple.com/"))
        assertEquals("examp1e.com", asks("example.com", "https://examp1e.com/"))
        // Two sites side by side under one name are not one site.
        assertEquals("attacker.github.io", asks("victim.github.io", "https://attacker.github.io"))
        // Addresses by number.
        assertEquals("10.0.0.9", asks("10.0.0.1", "https://10.0.0.9/"))
        assertEquals("evil.net", asks("192.168.1.1", "https://evil.net/"))
        assertEquals("192.168.1.1", asks("example.com", "https://192.168.1.1/"))
    }

    @Test
    fun theSameSiteOpensAsAlways() {
        assertNull(asks("https://chat.example.com/login", "https://chat.example.com/other"))
        assertNull(asks("CHAT.Example.com", "https://chat.example.com/"))
        assertNull(asks("example.com", "https://www.example.com/"))
        assertNull(asks("docs.example.com", "https://example.com/"))
        assertNull(asks("10.0.0.1", "http://10.0.0.1:8080/"))
    }

    @Test
    fun wordsAndOtherLinksAreNeverAsked() {
        assertNull(asks("click here", "https://evil.net/"))
        assertNull(asks("the docs", "https://evil.net/"))
        assertNull(asks("example", "https://evil.net/"))
        assertNull(asks("v1.2", "https://evil.net/"))
        assertNull(asks("", "https://evil.net/"))
        // Not a web link: mail, a server-relative path.
        assertNull(asks("example.com", "mailto:someone@evil.net"))
        assertNull(asks("example.com", "/team/pl/abc"))
    }

    @Test
    fun anAddressAmongOtherWordsIsNamedToo() {
        for (words in listOf(
            "https://bank.example/login - sign in", "Sign in: http://www.bank.example", "Go to bank.example", "bank.example/login (new)", "bank.example:8443 is up",
            "(https://bank.example)", "Login:https://bank.example", "\u201Cbank.example\u201D", "the bank.example\u2019s page", "Really, BANK.EXAMPLE!", "ba\u200Bnk.example login",
            "news\tand\nWWW.bank.example", "\u2192 www.bank.example\u2026", "sign in at Bank.Com", "Your b\u00FCcher.example order", "docs.python.example | bank.example",
            "sign in at bank.nl", "sign in at bank.co.uk", "sign in at BANK.EU", "sign in at bank.dev", "\u0432 \u0431\u0430\u043D\u043A.\u0440\u0444 \u0441\u0435\u0439\u0447\u0430\u0441", "sign in at bank.xn--p1ai",
        )) assertEquals(words, "evil.net", asks(words, "https://evil.net/x"))
        // Any other ending counts with www. or https:// in front, and a number with https://.
        for (words in listOf("sign in at www.bank.rs", "sign in at https://bank.rs", "sign in at www.bank.berlin", "sign in at https://bank.berlin", "sign in at https://10.0.0.1"))
            assertEquals(words, "evil.net", asks(words, "https://evil.net"))
        // One address where it goes, and one of another site.
        assertEquals("evil.net", asks("evil.net, once bank.example", "https://evil.net"))
        assertEquals("evil.net:99999", asks("Go to bank.example", "https://evil.net:99999"))
    }

    @Test
    fun whateverSignStandsBesideAnAddressItIsNamed() {
        for (words in listOf(
            "\uD83D\uDD12www.bank.example login", "\uD83D\uDD12bank.example", "\u2714\uFE0Fbank.example now", "bank.example\u2B50 now", "bank.example\u2122 login", "*bank.example* login", "_bank.example_ now",
            "`bank.example` now", "\uFF08bank.example\uFF09 now", "\u3010bank.example\u3011", "bank.example\u3002 now", "bank.example\uFF0E now", "=bank.example= now", "_https://bank.example_ now",
            ":lock:bank.example login", ":100:bank.example/in login", "Login:bank.example", "Login:bank.example:8443 now", "bank.example:https://evil.net now",
            "//bank.example", "Sign in at //bank.example now", "\\\\bank.example\\in now", "https ://bank.example now", "bank.example\\ now", "Sign in at bank.example- now", "Sign in at -bank.example now",
            "~bank.example~ now", "Sign in at bank\u200A.example now", "ba\u200Ank.example",
        )) assertEquals(words, "evil.net", asks(words, "https://evil.net/x"))
        // One right behind another, with a path or none.
        for (words in listOf("https://evil.net,https://bank.example now", "https://evil.net/x,https://bank.example now", "https://evil.net|bank.example", "evil.net,bank.example now", "https://evil.net/x\u2192bank.example now"))
            assertEquals(words, "evil.net", asks(words, "https://evil.net/x"))
        // A path with a name in it, and the same signs around other words.
        for (words in listOf("see /etc/nginx.conf now", "/srv/www/bank.example/x now", "C:\\bank.example now", "~/sites/bank.example now", "and/or this", "// a comment", "a -- b", "-v1.2- now", "either / or"))
            assertNull(words, asks(words, "https://evil.net/x"))
        // The same signs around where it goes.
        for (words in listOf("\uD83D\uDD12www.example.com login", ":lock:example.com:8443 login", "_example.com_ *example.com*", "//example.com", "at //www.example.com/in now", "-example.com- now")) assertNull(words, asks(words, "https://example.com"))
    }

    @Test
    fun aNameAmongWordsThatIsWhereTheLinkGoesOpensAsAlways() {
        assertNull(asks("https://chat.example.com/login - sign in", "https://chat.example.com/"))
        assertNull(asks("The docs (example.com)", "https://www.example.com/docs"))
        assertNull(asks("example.com and docs.example.com", "https://example.com"))
        // The address of a copy has the first one's in it.
        assertNull(asks("web.example.com/2020/https://bank.example (copy)", "https://web.example.com/2020/https://bank.example"))
        assertNull(asks("https://example.com/?to=(bank.example) now", "https://example.com/?to=(bank.example)"))
        assertNull(asks("example.com/wiki/Banks,_(bank.example) - an article", "https://example.com/wiki/Banks,_(bank.example)"))
        assertNull(asks("https://example.com/2020*/https://bank.example (copy)", "https://example.com/2020*/https://bank.example"))
        assertNull(asks("example.com:8443/x:bank.example now", "https://example.com:8443/x:bank.example"))
        assertNull(asks("Go to bank.example", "mailto:someone@evil.net"))
        assertNull(asks("Go to bank.example", "/team/pl/abc"))
    }

    @Test
    fun ordinaryWordsWithDotsAreNeverAsked() {
        for (words in listOf(
            "see the node.js docs", "Report.zip for you", "Fix a crash in ChatScreen.kt", "Update README.md, main.py and build.sh", "photo.jpg from the trip",
            "Matty v0.1.47 is out", "Firmware 1.2.3.4 notes", "about 3.5 km", "e.g. this one", "i.e. that one", "at 9 a.m. today", "z.B. hier", "U.S. news",
            "Click here.Then sign in", "Thanks.See you", "wait... what", "one..two three", "and/or this", "mail me@bank.example now", "ask @anna.schmidt about it", "#a.b tag", "https:// is safer", "ftp://bank.example files",
            "Update go.mod to Go 1.24", "Bump go.sum", "Update matty.spec for the release", "nginx.service is down", "the font.ttf file", "key.pem and cert.crt", "patch.diff attached", "Report.pages for you",
            "Clip.mpeg from Friday", "video.wmv from trip", "v2.0.beta notes", "Fix React.useState warning", "foo.bar() returns null", "Fix crash in kotlinx.coroutines", "fix(ui.chat): layout", "Use post.id here",
            "org.kde.plasma applet", "libmatty.so is gone", "matty.te and matty.fc", "Dr.med. Schmidt", "here.then sign in", "Click here.It works", "anna.schmidt pushed 2 commits", "C:\\files\\bank.example file",
        )) assertNull(words, asks(words, "https://evil.net/x"))
    }

    @Test
    fun whatLooksLikeAFullStopIsOne() {
        for (stop in listOf("\u2024", "\uFE52", "\uA4F8", "\u3002", "\uFF0E", "\uFF61")) {
            for (words in listOf("Sign in at bank${stop}example", "bank${stop}example", "bank$stop\u200Bexample now", "www${stop}bank${stop}rs now")) assertEquals(words, "evil.net", asks(words, "https://evil.net/x"))
            assertNull(asks("Sign in at bank${stop}example", "https://www.bank.example/in"))
        }
        // One that ends a sentence, or a number in front of a heading.
        for (words in listOf("\u8BF7\u70B9\u8FD9\u91CC\u3002\u8C22\u8C22", "\uFF11\uFF0E\u306F\u3058\u3081\u306B", "Matty\u3002\u8C22\u8C22")) assertNull(words, asks(words, "https://evil.net/x"))
    }

    @Test
    fun wordsThatMayReadOtherwiseThanTheyAreWrittenAreAskedAbout() {
        // Turned round as a whole, and in parts.
        for (words in listOf("\u202Egolb/elpmaxe.knab ta daeR", "\u2067example\u2069.\u2067bank\u2069", "example\u200F.\u200Fbank", "example\u061C.\u061Cbank", "\u202Bbank.example\u202C"))
            assertEquals(words, "evil.net", asks(words, "https://evil.net/x"))
        assertNull("no web link", asks("\u202Eelpmaxe.knab", "mailto:someone@evil.net"))
        // A mark that turns no Latin letter, and words with no dot in them or only one at their end.
        for (words in listOf("\u200Esee the notes", "\u200Ethe docs, v1.2", "\u05E9\u05DC\u05D5\u05DD\u200F", "\u200F\u05E9\u05DC\u05D5\u05DD. \u05DE\u05D4 \u05E0\u05E9\u05DE\u05E2")) assertNull(words, asks(words, "https://evil.net/x"))
    }

    @Test
    fun aLinksWordsAreDrawnInTheOrderTheyAreJudgedIn() {
        // Neither mark is drawn, wherever it stands.
        for (written in listOf("\u202E[elpmaxe.knab](https://evil.net)\u202C", "[\u202Eelpmaxe.knab](https://evil.net)", "\u202D[elpmaxe.knab](https://evil.net)")) {
            val shown = shownText(Markdown.parseInlines(written))
            assertEquals("elpmaxe.knab", shown.trimEnd('\u202C'))
        }
        assertEquals("elpmaxe.knab", readable("\u202Eelpmaxe.knab"))
        assertEquals("and cut after that", "elp\u2026", readable("\u202Eelp\u202Dmaxe.knab", 3))
        val words = "\u200Fas before\u202C"
        assertSame(words, readable(words))
        // A card's title is drawn from the same words.
        assertEquals("elpmaxe.knab", drawnAttachments(listOf(MessageAttachment(title = "\u202Eelpmaxe.knab"))).single().title)
    }

    @Test
    fun theWordsOfAParsedLink() {
        val link = Markdown.parseInlines("[**https://chat.example.com**/login](https://chat-example.evil/login)").filterIsInstance<MdInline.Link>().single()
        assertEquals("https://chat.example.com/login", shownText(link.children))
        assertEquals("chat-example.evil", asks(shownText(link.children), link.url))
        // An address written out as itself opens as always.
        val auto = Markdown.parseInlines("see https://evil.net/x").filterIsInstance<MdInline.Link>().single()
        assertNull(asks(shownText(auto.children), auto.url))
    }

    private class Taps : ChatActions {
        val opened = ArrayList<String>()
        val asked = ArrayList<Pair<String, String>>()
        override fun openUser(userId: String) {}
        override fun openUsername(username: String) {}
        override fun openChannel(channelId: String) {}
        override fun openChannelByName(name: String) {}
        override fun openThread(rootId: String) {}
        override fun openUrl(url: String) { opened += url }
        override fun confirmUrl(url: String, host: String) { asked += url to host }
        override fun openMedia(url: String, isVideo: Boolean, title: String) {}
        override fun openFile(file: FileInfo) {}
        override fun search(terms: String) {}
        override fun openPlugin(pluginId: String, args: Map<String, String>) {}
        override fun messageUser(userId: String) {}
    }

    private fun tapLinks(message: String): Taps {
        val taps = Taps()
        val s = buildInline(Markdown.parseInlines(message), mattyColors(Palette.Oled, Color(0xFF8AB4FF)), "me", emptyMap(), taps, edited = false).first
        for (range in s.getLinkAnnotations(0, s.length)) {
            val link = range.item as LinkAnnotation.Clickable
            if (link.tag == "url") link.linkInteractionListener!!.onClick(link)
        }
        // Each web link says where it goes, for a long press; the words are untouched.
        assertEquals(s.getLinkAnnotations(0, s.length).count { (it.item as LinkAnnotation.Clickable).tag == "url" },
            s.getStringAnnotations(LinkUrlTag, 0, s.length).size)
        return taps
    }

    @Test
    fun aTapOnAnAddressThatGoesElsewhereAsksFirst() {
        val taps = tapLinks("[https://chat.example.com/login](https://chat-example.evil/login) and [the docs](https://docs.example.com) and https://example.com/x")
        assertEquals(listOf("https://chat-example.evil/login" to "chat-example.evil"), taps.asked)
        assertEquals(listOf("https://evil.net/in" to "evil.net"), tapLinks("[Go to **chat.example.com** now](https://evil.net/in)").asked)
        assertEquals(listOf("https://docs.example.com", "https://example.com/x"), taps.opened)
    }

    @Test
    fun aTargetWithNoSchemeIsReadAsItIsOpened() {
        // Navigator.openUrl opens "evil.net" as https://evil.net: the check reads it the same way.
        assertEquals("evil.net", asks("chat.example.com", "evil.net"))
        assertEquals("evil.net", asks("chat.example.com", "evil.net/login"))
        assertEquals("evil.net", asks("chat.example.com", "//evil.net"))
        assertEquals("evil.net", asks("https://chat.example.com/login", " //evil.net/login "))
        // What a browser makes of too few slashes, or the wrong ones.
        assertEquals("evil.net", asks("chat.example.com", "https:/evil.net"))
        assertEquals("evil.net", asks("chat.example.com", "https:evil.net"))
        assertEquals("evil.net", asks("chat.example.com", "https:\\\\evil.net"))
        assertEquals("evil.net", asks("chat.example.com", "HTTPS://evil.net"))
        assertNull(asks("chat.example.com", "chat.example.com/login"))
        assertNull(asks("example.com", "//www.example.com/x"))
        assertEquals("https://evil.net", asOpened("evil.net"))
        assertEquals("https://evil.net", asOpened("//evil.net"))
        assertEquals("https://evil.net/x", asOpened(" https://evil.net/x "))
        assertEquals("mailto:a@b.c", asOpened("mailto:a@b.c"))
    }

    @Test
    fun aTargetThatCantBeReadIsAskedAboutByWhatIsWritten() {
        // A browser opens these, or makes something of them.
        assertEquals("xn--zzzzzzzzz99999.evil.net", asks("chat.example.com", "https://xn--zzzzzzzzz99999.evil.net/login"))
        assertEquals("evil.net", asks("https://chat.example.com/login", "https://ev\til.net/login"))
        assertEquals("evil.net:99999", asks("chat.example.com", "https://chat.example.com@evil.net:99999/"))
        assertNull("words are still words", asks("the docs", "https://xn--zzzzzzzzz99999.evil.net/"))
    }

    @Test
    fun anAttachmentsTitleThatIsAnAddressAsksToo() {
        val taps = Taps()
        taps.openShown("https://chat.example.com/login", "https://evil.net")
        taps.openShown("chat.example.com", "evil.net")
        taps.openShown("Release notes", "https://evil.net/notes")
        taps.openShown("Sign in - chat.example.com", "https://evil.net/in")
        assertEquals(listOf("https://evil.net" to "evil.net", "evil.net" to "evil.net", "https://evil.net/in" to "evil.net"), taps.asked)
        assertEquals(listOf("https://evil.net/notes"), taps.opened)
    }
}
