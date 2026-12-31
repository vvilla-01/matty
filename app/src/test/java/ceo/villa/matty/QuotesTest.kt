package ceo.villa.matty

import androidx.compose.runtime.snapshots.Snapshot
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostEmbed
import ceo.villa.matty.data.api.PostMetadata
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.ui.chat.Markdown
import ceo.villa.matty.ui.chat.QuoteRead
import ceo.villa.matty.ui.chat.QuotedIn
import ceo.villa.matty.ui.chat.Quotes
import ceo.villa.matty.ui.chat.UP_TO_NOW
import ceo.villa.matty.ui.chat.belowQuote
import ceo.villa.matty.ui.chat.buildRows
import ceo.villa.matty.ui.chat.ownAndQuoted
import ceo.villa.matty.ui.chat.quoteKey
import ceo.villa.matty.ui.chat.readQuote
import ceo.villa.matty.ui.chat.signedKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A reply in the channel stands under what it quotes, not under the first message of its thread (Plasma: tests/test_quotes.py). */
class QuotesTest {
    private fun post(id: String, message: String, at: Long, user: String = "mara", root: String = "root") =
        Post(id = id, message = message, createAt = 1_000 + at, userId = user, channelId = "town", rootId = if (id == root) "" else root)

    /** The message a reply with [message] takes its quote from, among [posts], and whether its writer is named. */
    private fun source(message: String, vararg posts: Post): Pair<String?, Boolean> {
        val quotes = Quotes()
        quotes.read(posts.toList(), setOf("root"), mapOf("root" to UP_TO_NOW))
        val found = quotes.of(post("reply", message, 100, "zara"))
        return found?.post?.id to (found?.certain == true)
    }

    @Test fun aQuoteAndTheWordsBelowIt() {
        for ((text, wanted) in listOf(
            "> one\n>\n> two\n\nanswer" to listOf(QuoteRead("one\n\ntwo", "answer")),
            // Either all of it was pasted behind one mark, or Matty Plasma before 0.45 left no blank line.
            "> one\nanswer" to listOf(QuoteRead("one\nanswer", ""), QuoteRead("one", "answer")),
            "> one\r\n\r\nanswer\r\n" to listOf(QuoteRead("one", "answer")),
            "> one\n\n> two\n\nanswer" to listOf(QuoteRead("one", "> two\n\nanswer")),
            "> one\n\n    code" to listOf(QuoteRead("one", "    code")),
            "> one" to listOf(QuoteRead("one", "")),
            "Look:\n\n> one\n\nanswer" to listOf(QuoteRead("one", null)),
            "```\n> one\n```\n> two" to listOf(QuoteRead("two", null)),
            "```\n> one\n```" to emptyList(), "    > code" to emptyList(), ">\n\nanswer" to emptyList(), "a > b" to emptyList(), "" to emptyList(),
            // Faces, not quotes. But one may be quoted.
            ">:(" to emptyList(), ">_>" to emptyList(), "> :(" to emptyList(),
            "> :(\n\nWhy?" to listOf(QuoteRead(":(", "Why?")),
            // An answer that has no words, or is a block of code, is never taken for a line of the quote.
            "> one\n-_-" to listOf(QuoteRead("one", "-_-")),
            "> one\n```sh\n\nls\n```" to listOf(QuoteRead("one", "```sh\n\nls\n```")),
        )) assertEquals(text, wanted, readQuote(text))
    }

    @Test fun theWriterIsFoundByTheWords() {
        val root = post("root", "Eight tonight?", 0)
        val one = post("one", "Only *after* nine, and _with_ [snacks](https://example.org)\n\n- chips\n- dip", 10)
        for ((quote, wanted) in listOf(
            "> Eight tonight?" to "root",
            one.message.lines().joinToString("\n") { "> $it" } to "one",
            // A browser writes its own Markdown for selected text.
            "> Only _after_ nine" to "one", "> with snacks\n>\n> -   chips" to "one",
            // Selected from the middle of a word.
            "> y after nine, and wi" to "one",
            "> ne" to null, "> Something else" to null,
        )) assertEquals(quote, wanted to (wanted != null), source(quote, root, one))
        assertEquals(" Only after 🍕 nine ", quoteKey("**Only** after:pizza:nine") { "🍕".takeIf { _ -> it == "pizza" } })
        // Also in the words of a link.
        for ((text, key) in listOf(
            "[:pizza: Menu](https://e.org/m)" to " 🍕 Menu ", "See [Menu :pizza:](u) here" to " See Menu 🍕 here ", "[:pizza:](u)" to " 🍕 ",
            "[:pizza:](u) :pizza:[a :pizza: b](u)c" to " 🍕 🍕 a 🍕 bc ", "[x [:pizza:](u)" to " x 🍕 ", "![:pizza:](u)" to " ! 🍕 ( u ) ", "[:pizza: a](b c)" to " 🍕 a ( b c ) ",
        )) assertEquals(text, key, quoteKey(text) { "🍕".takeIf { _ -> it == "pizza" } })
        assertEquals(" C # , a heading", quoteKey("C#,\n## a heading").trimEnd())
        assertEquals(" with snacks ", quoteKey("with [snack](https://example.org)s"))
        // A picture is told from another by its address.
        val (cat, dog) = listOf("cat", "dog").map { post(it, "![gif](https://media.giphy.com/media/$it/giphy.gif)", 20, it) }
        assertEquals("cat" to true, source("> ${cat.message}\n\nlol", root, cat, dog))
    }

    @Test fun whoeverQuotedItBeforeDidNotWriteIt() {
        val root = post("root", "Eight tonight?", 0)
        val one = post("one", "Only after nine", 10, "finn")
        val why = post("why", "> Only after nine\n\nWhy?", 20)
        val bare = post("bare", "> Only after nine", 30)
        for (quote in listOf("> Only after nine", "> after nine", "> > Only after nine")) {
            assertEquals("one" to true, source(quote, root, one, why, bare))
            assertEquals("deleted or changed", null to false, source(quote, root, why, bare))
        }
        assertEquals("why" to true, source("> > Only after nine\n>\n> Why?", root, one, why))
        assertEquals("flyer" to false, source("> after nine", root, one, post("flyer", "The flyer:\n\n> Doors at eight\n\nSo after nine", 40)))
        assertEquals("Why?" to "Only after nine", ownAndQuoted(why.message).let { it.first.trim() to it.second })
    }

    @Test fun nobodyIsNamedForWordsThatAreNotQuiteTheirs() {
        val root = post("root", "I took the money from the register", 0, "mia")
        val one = post("one", "> I took the money from the register\n\nI see.", 10, "finn")
        val two = post("two", "My therapist is now here, near this place", 20, "ana")
        for ((quote, wanted) in listOf(
            // What the message quotes and its answer, selected together: with all of the marks, with none and with some.
            "> > I took the money from the register\n>\n> I see." to ("one" to true),
            "> I took the money from the register\n> I see." to ("one" to false),
            "> > I took the money\n> from the register\n> I see." to ("one" to false),
            "> from the register\n> I see." to ("one" to false),
            "> > from the register\n>\n> I see." to ("one" to true),
            // The same letters, with other spaces between them.
            "> My the rapist is now here" to ("two" to false),
            "> My therapist is nowhere, near this" to ("two" to false),
            "> y therapist is now here, ne" to ("two" to true),
            "> therapist is **now** here" to ("two" to true),
        )) assertEquals(quote, wanted, source(quote, root, one, two))
        assertEquals("only marks", "stars" to true, source("> ***\n\nWhy?", post("stars", "***", 0)))
    }

    @Test fun fewLettersAreNotFoundInsideOtherWords() {
        val know = post("know", "I know a place", 0)
        val minus = post("minus", "-1", 10)
        assertEquals(null to false, source("> no", know))
        assertEquals(null to false, source("> +1", know, minus))
        assertEquals("minus" to true, source("> -1", know, minus))
        // Without spaces between words any part can be selected.
        assertEquals("jp" to true, source("> 九時", post("jp", "今夜九時以降だけ", 0)))
    }

    @Test fun signsAreToldApart() {
        val (sharp, plain) = post("sharp", "C#", 0, "finn") to post("plain", "C", 10, "bob")
        assertEquals("sharp" to true, source("> C#", sharp, plain))
        assertEquals("plain" to true, source("> C", sharp, plain))
        val (more, less) = post("more", "x > 5", 0, "finn") to post("less", "x < 5", 10, "bob")
        assertEquals("more" to true, source("> x > 5\n\nNo", more, less))
        // The other one was changed since: he did not say the opposite. Nor in a part of it.
        assertEquals("more" to false, source("> x < 5\n\nNo", more, less.copy(message = "x is 5")))
        assertEquals("more" to true, source("> **x** > 5\n\nNo", more, less))
        val price = post("price", "Buy when the price > 5, please", 0, "finn")
        assertEquals("price" to true, source("> price > 5\n\nNo", price))
        assertEquals("price" to false, source("> price < 5\n\nNo", price))
        assertEquals("low" to true, source("> price < 5\n\nNo", price, post("low", "Or the price < 5?", 10, "bob")))
        assertEquals("the marks of quotes in the quote are none", "price" to true, source("> > > the price > 5", price))
        // One who quotes the other and says the opposite is no second writer, nor the only one once the other is gone.
        val opposite = post("opposite", "> x < 5\n\nx > 5", 20, "finn")
        assertEquals("less" to true, source("> x < 5\n\nYes", less, opposite))
        assertEquals("opposite" to false, source("> x < 5\n\nYes", less.copy(message = "x is 5"), opposite))
        assertEquals("less" to true, source("> x < 5\n\nYes", less.copy(message = "Only if x < 5"), opposite.copy(message = "> Only if x < 5\n\nNo, x > 5!")))
        assertEquals("a part with the right one before the whole of another", "less" to true, source("> x < 5\n\nYes", more, less.copy(message = "No, x < 5")))
        val (three, heart) = post("three", "3", 0, "finn") to post("heart", "<3", 10, "bob")
        assertEquals("three" to true, source("> 3\n\nGreat", three, heart))
        assertEquals("heart" to true, source("> <3\n\nGreat", three, heart))
        // An address in < and > is shown without them.
        val link = post("link", "See <https://e.org/a_b> first", 0, "finn")
        assertEquals("link" to true, source("> See [https://e.org/a_b](https://e.org/a_b)\n\nOK", link))
        assertEquals("link" to true, source("> See <https://e.org/a_b>\n\nOK", link))
        for (address in listOf("HTTPS://e.org/a_b", "ftp://e.org", "www.e.org", "www2.e.org/a", "ana@e.org")) {
            val asked = post("link", "Ana <$address> asked", 0)
            for (quoted in listOf(address, "[$address](mailto:$address)", "<$address>")) assertEquals("link" to true, source("> Ana $quoted\n\nOK", asked))
        }
        for (text in listOf("<@ana>", "<ana@>", "<a b@c>", "<b@c", "<www.>", "<e.org>", "<www", "<", "<>")) assertTrue(text, signedKey(text) { null }.startsWith(" < "))
        // Much of it.
        val rows = List(40) { "<item>$it</item>" }
        assertEquals("code" to true, source(rows.take(30).joinToString("\n") { "> $it" } + "\n\nOK", post("code", "```\n${rows.joinToString("\n")}\n```", 0)))
        // Only signs: the whole of a message or nothing.
        val asked = post("asked", "Eight tonight?", 0)
        assertEquals("what" to true, source("> ?\n\nWhat?", asked, post("what", "?", 10, "finn")))
        assertEquals(null to false, source("> ?\n\nWhat?", asked))
        assertEquals("face" to true, source("> -_-\n\nWhat?", asked, post("face", "-_-", 10, "finn")))
        // Quoted by somebody who added only a line of signs.
        assertEquals(null to false, source("> gone", asked, post("bare", "> gone\n\n---", 10, "finn")))
    }

    @Test fun nobodyIsNamedWhileThereMayBeMoreOfTheThread() {
        val late = post("late", "ok, see you Friday then", 20, "anna")
        val reply = post("reply", "> Friday\n\nFine", 100, "zara")
        val quotes = Quotes()
        quotes.read(listOf(late, reply), setOf("root"), emptyMap())
        assertEquals(QuotedIn(late, certain = false, words = "Friday", below = "Fine", whole = false), quotes.of(reply))
        val said = post("said", "Friday", 10, "finn")
        quotes.read(listOf(late, reply, said), setOf("root"), mapOf("root" to UP_TO_NOW))
        assertEquals(QuotedIn(said, certain = true, words = "Friday", below = "Fine"), quotes.of(reply))
    }

    @Test fun nobodyIsNamedForWhatWasWrittenAfterAGap() {
        val said = post("said", "Friday", 10, "finn")
        val quotes = Quotes()
        quotes.read(listOf(said), setOf("root"), mapOf("root" to 1_050L))
        assertEquals(QuotedIn(said, certain = true, words = "Friday", below = "Fine"), quotes.of(post("before", "> Friday\n\nFine", 50, "zara")))
        assertEquals(QuotedIn(said, certain = false, words = "Friday", below = "Fine", whole = false), quotes.of(post("after", "> Friday\n\nFine", 51, "zara")))
    }

    @Test fun onlyWhatChangedBeforeAReplyIsLookedUpAgain() {
        val one = post("one", "Only after nine", 10, "finn")
        val reply = post("reply", "> Only after nine\n\nFine", 100, "zara")
        val quotes = Quotes()
        fun of(vararg posts: Post) = posts.toList().let { quotes.read(it, setOf("root"), mapOf("root" to UP_TO_NOW)); quotes.of(reply) }
        assertEquals("one" to true, of(one, reply)!!.let { it.post?.id to it.certain })
        assertEquals("later", "one" to true, of(one, reply, post("later", "Only after nine", 200, "bob"))!!.let { it.post?.id to it.certain })
        assertEquals("before", "two" to false, of(one, reply, post("two", "Only after nine", 50, "bob"))!!.let { it.post?.id to it.certain })
        assertEquals("changed", null, of(one.copy(message = "Only after ten"), reply)!!.post)
        assertEquals("back again", "one" to true, of(one, reply)!!.let { it.post?.id to it.certain })
    }

    @Test fun aWebhooksPostsAreAsManyWritersAsTheyHaveNames() {
        fun hook(id: String, name: String, at: Long) = post(id, "Build failed", at, "owner").copy(
            props = kotlinx.serialization.json.JsonObject(mapOf("from_webhook" to "true", "override_username" to name).mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }),
        )
        assertEquals("b" to false, source("> Build failed", hook("a", "Grafana", 0), hook("b", "Jenkins", 10)))
        assertEquals("b" to true, source("> Build failed", hook("a", "Jenkins", 0), hook("b", "Jenkins", 10)))
    }

    @Test fun theSameWordsOfTwoPeopleNameNobody() {
        val (a, b, late) = listOf(10L, 20L, 200L).mapIndexed { i, at -> post("p$i", "ok", at, "user$i") }
        assertEquals("p1" to false, source("> ok", a, b, late))
        assertEquals("p0" to true, source("> ok", a, late))
        assertEquals("p1" to true, source("> ok", a, b.copy(userId = "user0")))
    }

    @Test fun theSameWordsWithOtherMarksAreTheSameWords() {
        // Somebody selected them, and got the marks of the browser: those the other one wrote.
        for ((one, two) in listOf("*so*" to "_so_", "- pizza" to "pizza", "**ok**" to "ok", "see [this](https://e.org)" to "see this")) {
            val (a, b) = post("a", one, 0, "finn") to post("b", two, 10, "bob")
            assertEquals(one, "a" to false, source("> $one", a, b))
            assertEquals(two, "b" to false, source("> $two", a, b))
            assertEquals("b" to true, source("> $two", a.copy(userId = "bob"), b))
        }
    }

    @Test fun aPartIsLookedForInTheNewestMessagesOnly() {
        val long = "Only words. ".repeat(1_300)
        val one = post("one", "It starts after nine", 0, "finn")
        val more = List(10) { post("m$it", long, 1L + it, "bob") }
        assertEquals("one" to true, source("> after nine", one, *more.toTypedArray()))
        val full = List(20) { post("m$it", long, 1L + it, "bob") }.toTypedArray()
        assertEquals("too far back", null to false, source("> after nine", one, *full))
        assertEquals("the whole of one is found wherever it is", "one" to true, source("> It starts _after_ nine", one, *full))
        assertEquals("somebody further back may have written the same", "m19" to false, source("> Only words", one, *full))
    }

    @Test fun aRowHoldsWhatItsReplyQuotes() {
        val root = post("root", "Eight tonight?", 0)
        val one = post("one", "Only after nine", 10, "finn")
        val plain = post("plain", "Yes", 20, "zara")
        val reply = post("reply", "> Only after nine\n\nFine :wink:", 30, "zara")
        val next = post("next", "See you", 35, "zara")
        val lost = post("lost", "> Never said\n\nWho?", 40, "zara")
        val more = post("more", "Anyone?", 45, "zara")
        val list = listOf(more, lost, next, reply, plain, one, root)
        val quotes = Quotes()
        fun rows(posts: List<Post>, inThread: Boolean = false) = quotes.read(posts, setOf("root"), mapOf("root" to UP_TO_NOW)).let {
            buildRows(list.filter { it in posts }, 0, "me", emptyMap(), inThread, quotes = quotes).associateBy { it.post.id }
        }
        val shown = rows(list)
        assertNull(shown.getValue("plain").quoted)
        assertEquals("Fine :wink:", shown.getValue("reply").quoted!!.below)
        assertEquals("one", shown.getValue("reply").quoted!!.post!!.id)
        // The line above it would be missing on a row that goes on under the one before.
        assertFalse(shown.getValue("reply").grouped)
        // Nor would the next one be about that quote. Then they go on as ever.
        assertFalse(shown.getValue("next").grouped)
        assertNull(shown.getValue("next").quoted)
        assertFalse(shown.getValue("more").grouped)
        // Not found: nothing of the message is left out.
        assertTrue(shown.getValue("lost").grouped)
        assertNull(shown.getValue("lost").quoted!!.post)
        assertNull(shown.getValue("lost").quoted!!.below)
        // Changed since, then deleted; and in the thread itself nothing is moved.
        assertNull(rows(list.map { if (it.id == "one") it.copy(message = "Only after ten") else it }).getValue("reply").quoted!!.post)
        assertNull(rows(list - one).getValue("reply").quoted!!.post)
        assertEquals("one", rows(list).getValue("reply").quoted!!.post!!.id)
        assertNull(rows(list, inThread = true).getValue("reply").quoted)
        assertTrue(rows(list, inThread = true).getValue("next").grouped)
    }

    @Test fun aPictureInTheQuoteIsNotDrawnUnderTheReply() {
        val gif = "https://media.giphy.com/media/abc/giphy.gif"
        val p = post("reply", "> ![gif]($gif)\n\nlol", 10).copy(metadata = PostMetadata(embeds = listOf(PostEmbed(type = "image", url = gif), PostEmbed(type = "opengraph", url = "https://example.org"))))
        assertEquals("lol", p.belowQuote("lol").message)
        assertEquals(listOf("opengraph"), p.belowQuote("lol").metadata.embeds!!.map { it.type })
        assertEquals(p, p.belowQuote(null))
        // As a bare address, and with a card.
        val cat = "https://i.example.org/cat.png"
        val bare = post("reply", "> $cat https://a.example.org\n\nlol https://b.example.org", 10).copy(metadata = PostMetadata(embeds = listOf(PostEmbed(type = "image", url = cat), PostEmbed(type = "opengraph", url = "https://a.example.org"), PostEmbed(type = "opengraph", url = "https://b.example.org"), PostEmbed(type = "message_attachment"))))
        assertEquals(listOf("https://b.example.org", ""), bare.belowQuote("lol https://b.example.org").metadata.embeds!!.map { it.url })
    }

    @Test fun theLineAboveHasEveryWordOfTheQuote() {
        val text = "Bring **these**:\n\n- chips\n- dip\n\n```sh\nmake\nmake install\n```\n\n| a | b |\n|---|---|\n| 1 | 2 |"
        assertEquals("Bring these: • chips • dip make make install a · b · 1 · 2", Markdown.plain(text, whole = true) { null })
        assertEquals("Bring these: • … make [table]", Markdown.plain(text) { null })
        // A date is a list to Markdown.
        for ((said, shown) in listOf("24. Dezember passt mir" to "24. Dezember passt mir", "2. Pasta\n3. Pizza" to "2. Pasta 3. Pizza", "- [ ] buy milk\n- [x] pay rent" to "☐ buy milk ☑ pay rent"))
            assertEquals(shown, Markdown.plain(said, whole = true) { null })
    }

    @Test fun theChatDrawsItThatWay() {
        val chat = File("src/main/java/ceo/villa/matty/ui/chat")
        val item = File(chat, "MessageItem.kt").readText()
        assertTrue("ReplyQuote(post.rootId, info.quoted, users)" in item)
        assertTrue("Body(remember(post, info.quoted?.below) { post.belowQuote(info.quoted?.below) })" in item)
        assertTrue("if (info.quoted?.whole == false) {" in item && "LaunchedEffect(post.rootId, connection) { repo.askWholeThread(post.rootId, post.channelId) }" in item)
        assertTrue("overrideUsername(repo.postUsernameOverride) ?: repo.nameOf(users[it.userId])" in item)
        assertTrue("clickable { actions.openPostInThread(from.id, from.channelId, rootId) }" in item)
        assertTrue("quotes = quotes)" in File(chat, "ChatScreen.kt").readText())
    }

    /** A preview reads its whole message: it is made once for each, not whenever something else is drawn. */
    @Test fun aPreviewIsMadeOnceForItsMessage() {
        val ui = File("src/main/java/ceo/villa/matty/ui")
        val item = File(ui, "chat/MessageItem.kt").readText()
        assertTrue("val root by remember(rootId) { derivedStateOf { posts.value[rootId] } }" in item)
        for (file in listOf("chat/MessageItem.kt", "activity/ActivityScreen.kt")) {
            val made = File(ui, file).readLines().filter { "plainPreview(" in it }
            assertEquals(file, 1, made.size)
            assertTrue(made.single(), Regex("val line = remember\\((shown|t\\.post), EmojiStore\\.loaded\\) \\{ plainPreview\\(\\1, repo\\) \\}").matches(made.single().trim()))
        }
        assertTrue("val words = remember(quoted, EmojiStore.loaded) { quotedPreview(quoted.words, from, repo) }" in item)
        // The emoji come a moment after the start, and a line made before them is made again then.
        var told = 0
        Snapshot.observe(readObserver = { told++ }) { EmojiStore.loaded }
        assertEquals(1, told)
    }
}
