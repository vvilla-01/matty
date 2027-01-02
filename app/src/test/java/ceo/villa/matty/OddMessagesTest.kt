package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import ceo.villa.matty.data.api.ActionOption
import ceo.villa.matty.data.api.AttachmentAction
import ceo.villa.matty.data.api.AttachmentField
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.CustomEmoji
import ceo.villa.matty.data.api.DEEPEST_JSON
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MessageAttachment
import ceo.villa.matty.data.api.OpenGraph
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostEmbed
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.api.shallowJson
import ceo.villa.matty.data.net.LONGEST_SITE
import ceo.villa.matty.data.net.TransportPolicy
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.Timeline
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.ui.ChatActions
import ceo.villa.matty.ui.chat.BoxEmoji
import ceo.villa.matty.ui.chat.ChipTag
import ceo.villa.matty.ui.chat.CodeTheme
import ceo.villa.matty.ui.chat.Drafts
import ceo.villa.matty.ui.chat.LONGEST_MARKDOWN
import ceo.villa.matty.ui.chat.LinkUrlTag
import ceo.villa.matty.ui.chat.MOST_CARD_PICTURES
import ceo.villa.matty.ui.chat.MOST_CARD_PIECES
import ceo.villa.matty.ui.chat.MOST_CARD_TEXT
import ceo.villa.matty.ui.chat.MOST_CHIPS
import ceo.villa.matty.ui.chat.MOST_MENU_ENTRIES
import ceo.villa.matty.ui.chat.MOST_PICTURES
import ceo.villa.matty.ui.chat.MOST_TAPS
import ceo.villa.matty.ui.chat.Markdown
import ceo.villa.matty.ui.chat.MdBlock
import ceo.villa.matty.ui.chat.MdInline
import ceo.villa.matty.ui.chat.MdPiece
import ceo.villa.matty.ui.chat.MediaCard
import ceo.villa.matty.ui.chat.Mentions
import ceo.villa.matty.ui.chat.buildInline
import ceo.villa.matty.ui.chat.Quotes
import ceo.villa.matty.ui.chat.UP_TO_NOW
import ceo.villa.matty.ui.chat.drawnAttachments
import ceo.villa.matty.ui.chat.highlightCode
import ceo.villa.matty.ui.chat.linkTextNamesAnotherHost
import ceo.villa.matty.ui.chat.mediaLinkOf
import ceo.villa.matty.ui.chat.quoteKey
import ceo.villa.matty.ui.chat.readQuote
import ceo.villa.matty.ui.chat.readable
import ceo.villa.matty.ui.chat.spotifySnippet
import ceo.villa.matty.ui.chat.textBesideCard
import ceo.villa.matty.ui.theme.Palette
import ceo.villa.matty.ui.theme.mattyColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Whatever somebody writes, everybody else's Matty reads it quickly, draws a bounded amount of it, and goes on. */
class OddMessagesTest {
    @After fun stop() = Drafts.clear()

    /** Texts of the longest a message gets, each made of what a reader could trip over. */
    private val odd: Map<String, String> = run {
        val n = LONGEST_MARKDOWN
        fun full(piece: String) = piece.repeat(n / piece.length)
        val gap = " ".repeat(n / 2 - 20)
        mapOf(
            "a heading with a gap" to "# a$gap$gap" + "b", "a table with a gap" to "a|b\n$gap--$gap" + "x", "a table line with bars" to "a|b\n" + "|-".repeat(n / 4) + "x",
            "a fence with a gap" to "```$gap$gap!", "a rule with a gap" to "---$gap$gap" + "x", "a list with a gap" to "- $gap$gap\u0085", "a picture with a gap" to "![a](b$gap\"$gap",
            "a quote in a quote" to full(">"), "a list in a list" to full("- "), "a counted list in a list" to full("1. "), "a quote in a list" to full("> - "),
            "a link in a link" to "[".repeat(n / 6) + "](u)".repeat(n / 6), "bold in bold" to full("**a "), "stars" to full("*"), "a star before each word" to full("*a "),
            "a line under each word" to full("_a "), "lines under words" to full("_a_b "), "strikes" to full("~~a "), "brackets" to full("["), "links with no end" to full("[a]("),
            "links with no address" to full("[a]()"), "backticks" to full("`"), "backticks and fewer" to "`".repeat(n / 3) + "a" + "`".repeat(n / 6) + "b", "fewer and fewer backticks" to (180 downTo 1).joinToString("a") { "`".repeat(it) },
            "angles" to full("<"), "angled addresses" to full("<www.a "), "an address and brackets" to "https://a.b/" + ")".repeat(n - 20), "addresses" to full("www.a.b "), "a tag of dashes" to "#abc" + "-".repeat(n - 10),
            "tags" to full("#abc "), "mentions" to full("@a "), "one long mention" to "@a" + ".a".repeat(n / 2 - 2), "emoji" to full(":a:"), "colons" to full(":a"),
            "lines" to full("\n"), "words on lines" to full("a\n\n"), "rules" to full("---\n"), "items" to full("- a\n"), "headings" to full("# a\n"), "pictures" to full("![](u)\n"),
            "pictures on one line" to full("![](u) "), "pictures side by side" to full("![](u)"), "pictures among words" to full("a ![](u) "), "pictures in bold in italics" to full("*a **b ![](u)*** "),
            "pictures in one bold piece" to "~~**__*_" + "x![](u)".repeat(n / 7 - 5) + "x_*__**~~", "a picture on a line and one after it" to full("![](u)\n![](u) ![](u)\n"),
            "addresses with brackets" to full("![](() "), "addresses with open brackets" to full("[a](("), "titles with no end" to full("[a](b \"c "), "pictures and smileys" to full("![](u):)\n"),
            "a picture in a quote and a list" to full("> - a ![](u) b\n"), "headings with pictures" to full("# a ![](u)\n"),
            "a table of nothing" to "|".repeat(n / 4) + "\n" + "|-".repeat(n / 4) + "|\n" + "|\n".repeat(n / 8), "a table that grows" to "a|b\n-|-\n" + (1..180).joinToString("\n") { "|".repeat(it) },
            "channels" to full("~a "), "half a name" to full("www.bb.") + "1", "names of two letters" to "www." + full("bb.").take(n - 5) + "1", "Spotify's code with a gap" to "<iframe style=\"border-radius:1px$gap${gap}x\"></iframe>",
            "a video and colons" to "https://youtu.be/jNQXAC9IVRw\n".repeat(20) + ":".repeat(n - 700),
            "code" to "```\n" + full("{"), "code of quotes" to "```js\n" + full("\\\""), "one address again and again" to full("https://youtu.be/dQw4w9WgXcQ\n"), "fences" to full("```\n"), "backslashes" to full("\\"),
            "cards' own text" to full("*a ").repeat(12),
        )
    }

    /** How long [what] takes; the machine running this may be busy, so the best of three counts. */
    private fun quick(name: String, what: () -> Unit) {
        val took = (1..3).minOf { val t = System.nanoTime(); what(); (System.nanoTime() - t) / 1_000_000 }
        assertTrue("$name took $took ms", took < 400)
    }

    @Test(timeout = 120_000) fun everyMessageIsReadQuickly() {
        for ((name, text) in odd) quick(name) {
            Markdown.parse(text) { true }
            Markdown.parseInlines(text)
            Markdown.plain(text) { null }
        }
    }

    @Test(timeout = 120_000) fun whatElseIsReadOfAMessageIsReadQuicklyToo() {
        val card = MediaCard(mediaLinkOf("https://youtu.be/jNQXAC9IVRw")!!, OpenGraph(title = "Me at the zoo"), PostEmbed())
        for ((name, text) in odd) quick(name) {
            linkTextNamesAnotherHost(text, "https://example.com")
            spotifySnippet(text)
            textBesideCard(text, card)
            Mentions.unknown(listOf(text), { false })
            MdPiece.emojiNames(text)
            readQuote(text)
            readQuote("> x\n\n$text")
            quoteKey(text) { "\uD83C\uDF55" }
            // Quoted almost as it was said, by the last of many who said it.
            val message = text.take(16_000)
            val said = List(20) { Post(id = "p$it", rootId = "root", userId = "u", createAt = it.toLong(), message = "x$message") }
            val reply = Post(id = "reply", rootId = "root", createAt = 100, message = "> ${message.take(message.length / 2)}b\n\nlol")
            Quotes().run { read(said + reply, setOf("root"), mapOf("root" to UP_TO_NOW)); of(reply) }
            Markdown.plain(text, whole = true) { null }
        }
    }

    @Test fun aThreadFullOfLongMessagesIsLookedThroughInTime() {
        fun quick(name: String, said: List<String>, replies: List<String>) {
            val posts = said.mapIndexed { i, text -> Post(id = "p$i", rootId = "root", userId = "u", createAt = 1L + i, message = text) } +
                replies.mapIndexed { i, text -> Post(id = "r$i", rootId = "root", createAt = 1_000L + i, message = "$text\n\n$i") }
            val start = System.nanoTime()
            Quotes().run { read(posts, setOf("root"), mapOf("root" to UP_TO_NOW)); posts.forEach { of(it) } }
            val ms = (System.nanoTime() - start) / 1_000_000
            assertTrue("$name: $ms ms", ms < 3_000)
        }
        // Quoted almost as they were said.
        for (part in listOf("一", "a", "a ", "so many words ")) {
            val text = part.repeat(16_000 / part.length)
            quick(part, List(100) { "$text$it" }, List(100) { "> ${text.take(8_000)}b${text.take(7_900)}\nabc" })
        }
        // The same words, and marks that are no words.
        for (marks in listOf("*", "<>", "<", ">")) {
            val text = "ok" + marks.repeat(16_000 / marks.length)
            quick(marks, List(300) { if (it == 0) "ok" else text }, List(100) { "> ok" })
            // Nearly the same everywhere.
            quick("$marks nearly", List(300) { text }, List(100) { "> ok" + marks.repeat(48) + (if (marks == "<") ">" else "<") + marks.repeat(49) })
            quick("$marks as well", List(300) { text }, List(100) { if (it % 2 == 0) "> $text" else "> ok${text.drop(8_000)}<<" })
        }
    }

    /**
     * Android's regular expressions are another engine than the one these tests run on, so a time taken here says
     * nothing of it. What reads a whole message is written by hand; a new expression here is one for a line or a
     * short word, and is counted once somebody has looked at that.
     */
    @Test fun noRegularExpressionReadsAWholeMessage() {
        val files = File("src/main/java/ceo/villa/matty/ui/chat").listFiles()!!.filter { it.extension == "kt" }
        val count = files.associate { it.nameWithoutExtension to Regex("\\bRegex\\(|toRegex|Pattern\\.compile").findAll(it.readText()).count() }.filterValues { it > 0 }
        assertEquals(mapOf("CodeHighlight" to 1, "LinkHosts" to 4, "Markdown" to 2, "MediaLinks" to 10, "MessageItem" to 2, "SpotifySnippet" to 3), count.toSortedMap())
        for (f in files) assertFalse(f.name, "findAll(" in f.readText())
    }

    @Test fun aMessageIsDrawnInItsOwnRowOnly() {
        // However many marks are stacked on a letter: the row is clipped before anything of it is drawn.
        val item = File("src/main/java/ceo/villa/matty/ui/chat/MessageItem.kt").readText()
        val row = item.substringAfter("val glow = if (flash != 0)").substringBefore(".combinedClickable(")
        assertTrue(row, ".drawWithContent { clipRect(top = -3.dp.toPx()) { this@drawWithContent.drawContent() } }" in row)
        assertTrue(row.indexOf("clipRect") < row.indexOf(".background("))
        // One of the server's own too: a channel's new header is in it as somebody wrote it.
        val system = item.substringAfter("private fun SystemRow(post: Post) {").substringBefore("\n}\n")
        assertTrue(system, ".fillMaxWidth().drawWithContent { clipRect { this@drawWithContent.drawContent() } }.padding(" in system)
    }

    @Test(timeout = 120_000) fun whatIsWrittenInTheBoxIsReadQuicklyToo() {
        for ((name, text) in odd) quick(name) { BoxEmoji.pieces(text, { null }, { false }) }
    }

    @Test(timeout = 60_000) fun codeIsColouredQuicklyAndNotWithoutEnd() {
        for (piece in listOf("{", "\\\"", "\"\\", "' ", "`\\", "a ", "1 ", "\"a\" ", "/*", "<a", "@a ", "'\\")) for (lang in listOf("", "js", "rust", "html", "diff")) {
            val code = piece.repeat(19_000 / piece.length)
            quick("$piece in $lang") { assertTrue(highlightCode(code, lang, CodeTheme.of(true)).spanStyles.size <= 4_001) }
        }
    }

    /** Letters of another alphabet, no two alike. */
    private fun letters(count: Int) = String(CharArray(count) { '\u4E00' + it })

    @Test(timeout = 60_000) fun anAddressIsReadQuicklyHoweverLongItsSite() {
        val n = LONGEST_MARKDOWN - 20
        val sites = listOf(letters(n), letters(n / 2).chunked(1).joinToString("."), "@".repeat(n), ":".repeat(n), "%E4%B8%80".repeat(n / 9), "a.".repeat(n / 2), "-".repeat(n), "[" + ":".repeat(n), "1.".repeat(n / 2))
        for (site in sites + sites.map { it.take(LONGEST_SITE) }) for (address in listOf("https://$site/c", "https:$site", site)) quick(address.take(20)) {
            linkTextNamesAnotherHost(address, address)
            linkTextNamesAnotherHost("https://example.com", address)
            TransportPolicy.isWebAddress(address)
        }
        // As many as fit in one message, each as long as is still read.
        val many = List(n / LONGEST_SITE) { "https://" + letters(LONGEST_SITE) + "/$it" }
        quick("many") { many.forEach { linkTextNamesAnotherHost(it, it) } }
        for (rest in listOf("/", "?", "#", "/../", "/%", "?a=b&")) quick(rest) { TransportPolicy.isWebAddress("https://example.com" + rest.repeat(n / rest.length)) }
    }

    private fun depth(b: MdBlock): Int = when (b) {
        is MdBlock.Quote -> 1 + (b.blocks.maxOfOrNull(::depth) ?: 0)
        is MdBlock.ListBlock -> 1 + (b.items.flatten().maxOfOrNull(::depth) ?: 0)
        else -> 0
    }

    private fun drawn(b: MdBlock): Int = when (b) {
        is MdBlock.Quote -> 1 + b.blocks.sumOf(::drawn)
        is MdBlock.ListBlock -> 1 + b.items.sumOf { item -> 1 + item.sumOf(::drawn) }
        is MdBlock.Table -> maxOf(b.header.size, b.rows.maxOfOrNull { it.size } ?: 0) * (b.rows.size + 1)
        else -> 1
    }

    private fun depth(i: MdInline): Int = when (i) {
        is MdInline.Bold -> 1 + (i.children.maxOfOrNull(::depth) ?: 0)
        is MdInline.Italic -> 1 + (i.children.maxOfOrNull(::depth) ?: 0)
        is MdInline.Strike -> 1 + (i.children.maxOfOrNull(::depth) ?: 0)
        is MdInline.Link -> 1 + (i.children.maxOfOrNull(::depth) ?: 0)
        else -> 0
    }

    private fun pictures(b: MdBlock): Int = when (b) {
        is MdBlock.Quote -> b.blocks.sumOf(::pictures)
        is MdBlock.ListBlock -> b.items.flatten().sumOf(::pictures)
        is MdBlock.Image -> 1
        else -> 0
    }

    private fun pieces(b: MdBlock): Int = when (b) {
        is MdBlock.Quote -> b.blocks.sumOf(::pieces)
        is MdBlock.ListBlock -> b.items.flatten().sumOf(::pieces)
        is MdBlock.Table -> (b.rows.flatten() + b.header).flatten().sumOf(::pieces)
        is MdBlock.Paragraph -> b.inlines.sumOf(::pieces)
        is MdBlock.Heading -> b.inlines.sumOf(::pieces)
        else -> 0
    }

    private fun pieces(i: MdInline): Int = when (i) {
        is MdInline.Text, MdInline.LineBreak -> 0
        is MdInline.Bold -> 1 + i.children.sumOf(::pieces)
        is MdInline.Italic -> 1 + i.children.sumOf(::pieces)
        is MdInline.Strike -> 1 + i.children.sumOf(::pieces)
        is MdInline.Link -> 1 + i.children.sumOf(::pieces)
        else -> 1
    }

    @Test(timeout = 120_000) fun noMessageIsDrawnWithoutEnd() {
        for ((name, text) in odd) {
            val blocks = Markdown.parse(text) { true }
            val deep = blocks.maxOfOrNull(::depth) ?: 0
            assertTrue("$name goes $deep deep", deep <= Markdown.DEEPEST_BLOCKS)
            assertTrue("$name is ${blocks.sumOf(::drawn)} blocks", blocks.sumOf(::drawn) <= 2 * Markdown.MOST_BLOCKS + Markdown.DEEPEST_BLOCKS)
            assertTrue("$name has ${blocks.sumOf(::pictures)} pictures", blocks.sumOf(::pictures) <= Markdown.MOST_BLOCKS / 10)
            assertTrue("$name has ${blocks.sumOf(::pieces)} pieces", blocks.sumOf(::pieces) <= Markdown.MOST_INLINES + Markdown.DEEPEST_INLINES)
            val inlines = Markdown.parseInlines(text)
            assertTrue(name, (inlines.maxOfOrNull(::depth) ?: 0) <= Markdown.DEEPEST_INLINES)
            assertTrue(name, inlines.count { it !is MdInline.Text && it != MdInline.LineBreak } <= Markdown.MOST_INLINES)
        }
    }

    @Test fun whatDoesntFitIsStillThereAsText() {
        fun words(b: MdBlock): String = when (b) {
            is MdBlock.Paragraph -> b.inlines.joinToString("") { (it as? MdInline.Text)?.text ?: "\n" }
            is MdBlock.Quote -> b.blocks.joinToString("\n", transform = ::words)
            is MdBlock.ListBlock -> b.items.joinToString("\n") { it.joinToString("\n", transform = ::words) }
            else -> ""
        }
        assertEquals("deep", words(Markdown.parse("> ".repeat(Markdown.DEEPEST_BLOCKS) + "deep").single()))
        assertEquals("> > deeper", words(Markdown.parse("> ".repeat(Markdown.DEEPEST_BLOCKS + 2) + "deeper").single()))
        val pictures = Markdown.parse("![](u)\n".repeat(1_000))
        assertEquals("a picture takes the room of ten blocks", Markdown.MOST_BLOCKS / 10, pictures.count { it is MdBlock.Image })
        assertEquals(1, pictures.count { it is MdBlock.Paragraph })
        val inARow = Markdown.parse("![](u) ".repeat(1_500)) { true }
        assertEquals("on one line they take as much", Markdown.MOST_BLOCKS / 10, inARow.count { it is MdBlock.Image })
        assertEquals("and the rest are links, then text", 1, inARow.count { it is MdBlock.Paragraph })
        val many = Markdown.parse((1..4_000).joinToString("\n") { "- $it" })
        assertTrue(words(many.last()).endsWith("- 4000"))
        // A wide table has so many columns and no more, and its last one what the others have no room for.
        val wide = Markdown.parse((1..50).joinToString("|") + "\n" + "-|".repeat(50) + "\n" + (51..100).joinToString("|")).single() as MdBlock.Table
        fun cell(c: List<MdInline>) = (c.single() as MdInline.Text).text
        assertEquals(List(2) { Markdown.MOST_COLUMNS }, listOf(wide.header.size, wide.rows.single().size))
        assertEquals("39", cell(wide.header[38]))
        assertEquals((40..50).joinToString(" | "), cell(wide.header.last()))
        assertEquals((90..100).joinToString(" | "), cell(wide.rows.single().last()))
        // A month has room in one: a name, 31 days and their sum.
        val month = Markdown.parse("Name|" + (1..31).joinToString("|") + "|Sum\n" + "-|".repeat(33) + "\nKim|" + "x|".repeat(31) + "31").single() as MdBlock.Table
        assertEquals(listOf("31", "Sum", "31"), listOf(cell(month.header[31]), cell(month.header[32]), cell(month.rows.single()[32])))
        // The line everybody reads first is the last to lose its looks.
        val long1 = Markdown.parse("|**Team**|:x:|\n|-|-|\n" + "|:x:|:o:|\n".repeat(600)).first() as MdBlock.Table
        assertEquals(listOf(listOf(MdInline.Bold(listOf(MdInline.Text("Team")))), listOf(MdInline.Emoji("x"))), long1.header)
        val long = "a".repeat(LONGEST_MARKDOWN - 1) + "\uD83D\uDE00 and more"
        assertEquals("a".repeat(LONGEST_MARKDOWN - 1) + "…", readable(long))
        assertSame("a message as long as they get is read whole", odd.getValue("stars"), readable(odd.getValue("stars")))
    }

    @Test fun aParagraphHasOnlySoManyChipsAndTaps() {
        val colors = mattyColors(Palette.Oled, Color(0xFF8AB4FF))
        val pepe = mapOf("pepe" to CustomEmoji(id = "e1", name = "pepe"))
        for (piece in listOf("~a ", "@here ", "@bob ", "[a](https://b.example) ", "www.a.b ", "#abc ", ":pepe: ", "**[a](b) ~a** ")) {
            val inlines = Markdown.parseInlines(piece.repeat(900))
            val drawn = mapOf("bob" to Mentions.Drawn("bob", "Bob", ""))
            fun build(tappable: Boolean) = buildInline(inlines, colors, "me", pepe, NoActions, edited = false, interactive = tappable, mentions = drawn).first
            val s = build(true)
            assertTrue(piece, s.getStringAnnotations(ChipTag, 0, s.length).size <= MOST_CHIPS)
            assertTrue(piece, s.getLinkAnnotations(0, s.length).size <= MOST_TAPS)
            assertTrue(piece, s.getStringAnnotations(LinkUrlTag, 0, s.length).size <= MOST_TAPS)
            assertTrue(piece, s.getStringAnnotations("androidx.compose.foundation.text.inlineContent", 0, s.length).size <= MOST_PICTURES)
            assertEquals("the words are all there", build(false).text, s.text)
        }
    }

    @Test fun nothingButAUsernameIsAskedAfter() {
        val one = "@a" + ".a".repeat(8_000)
        val asked = Mentions.unknown(listOf(one), { false })
        assertTrue(asked.all { it.length <= 64 })
        assertEquals(32, asked.size)
        val longest = "b".repeat(64)
        assertEquals(listOf(longest), Mentions.candidates(longest))
        assertEquals("the longest name there is, and what follows it", listOf(longest), Mentions.candidates("$longest.thanks"))
        assertTrue(Mentions.candidates("b".repeat(65)).isEmpty())
        assertEquals(Mentions.MOST_ASKED, Mentions.unknown((1..3_000).map { "@n$it" }, { false }).size)
        // One message of nothing but names leaves room for the others', and none is asked after twice.
        val names = (1..600).joinToString(" ") { "@x$it" }
        val first = Mentions.unknown(listOf(names, "thanks @dave"), { false })
        assertEquals(Mentions.MOST_ASKED_OF_ONE + 1, first.size)
        assertTrue("dave" in first)
        assertEquals(Mentions.MOST_ASKED_OF_ONE, Mentions.unknown(listOf(names, "thanks @dave"), { false }, first).size)
        assertEquals(setOf("dave.thanks"), Mentions.unknown(listOf("@dave.thanks"), { false }, setOf("dave")))
        // It is people who are counted, not what each may be called.
        assertTrue(Mentions.unknown(listOf((1..40).joinToString(" ") { "@anna$it.smith" }), { false }).containsAll((1..40).map { "anna$it.smith" }))
        assertTrue(Mentions.unknown(listOf((1..40).joinToString(" ") { "@a$it" + ".a".repeat(28) }), { false }).size < Mentions.MOST_ASKED / 2)
    }

    private object NoActions : ChatActions {
        override fun openUser(userId: String) {}
        override fun openUsername(username: String) {}
        override fun openChannel(channelId: String) {}
        override fun openChannelByName(name: String) {}
        override fun openThread(rootId: String) {}
        override fun openUrl(url: String) {}
        override fun openMedia(url: String, isVideo: Boolean, title: String) {}
        override fun openFile(file: FileInfo) {}
        override fun search(terms: String) {}
        override fun openPlugin(pluginId: String, args: Map<String, String>) {}
        override fun messageUser(userId: String) {}
    }

    @Test fun aLinksWordsAreReadAsTheyLook() {
        for (unseen in listOf("\u200B", "\u200E", "\u2060", "\u00AD", "\u202E", "\uFEFF", "\u0000", "\u034F", "\u3164", "\uFE0F", "\u061C", "\u2065", "\uFFF0", "\u2800", "\uDB40\uDD00", "\uDB40\uDC61", "\uDB43\uDFFF", "\uD834\uDD73"))
            for (words in listOf("${unseen}https://bank.example", "https://ba${unseen}nk.example", "bank.example$unseen", "bank$unseen.example"))
                assertEquals("%04x".format(unseen[0].code), "evil.example", linkTextNamesAnotherHost(words, "https://evil.example/x"))
        assertNull(linkTextNamesAnotherHost("\u200Bbank.example", "https://bank.example/x"))
        for (name in listOf("bank.example", "BANK.example.", "a.b.c.de", "1-2.xn--p1ai", "b\u00FCcher.example", "\u4F8B\u5B50.\u6D4B\u8BD5", "\u0909\u0926\u093E\u0939\u0930\u0923.\u092A\u0930\u0940\u0915\u094D\u0937\u093E", "\uD801\uDC37\uD801\uDC37.\uD801\uDC37\uD801\uDC37"))
            assertEquals(name, "evil.example", linkTextNamesAnotherHost(name, "https://evil.example/x"))
        for (words in listOf("bank", "v1.2", "a.b", "b.-a.example", "a-.example", "a..example", ".example", "e.g.", "file.7z", "bb.".repeat(40) + "1", "a_b.example"))
            assertNull(words, linkTextNamesAnotherHost(words, "https://evil.example/x"))
        assertNull(linkTextNamesAnotherHost("the\u00ADdocs", "https://evil.example/x"))
    }

    // ---- what a server passes on ----

    private fun nested(open: String, close: String, deep: Int) = open.repeat(deep) + "1" + close.repeat(deep)

    @Test fun onePostsPropsNeverKeepTheOthersFromBeingRead() {
        for (props in listOf(nested("[", "]", 9_000), nested("{\"a\":", "}", 9_000), nested("[{\"a\":", "}]", 4_500))) {
            val page = """[{"id":"p1","message":"one ]]} \" [["},{"id":"p2","message":"two","props":{"x":$props,"y":"kept"}},{"id":"p3","message":"three"}]"""
            val posts = MattermostJson.decodeFromString(ListSerializer(Post.serializer()), shallowJson(page))
            assertEquals(listOf("one ]]} \" [[", "two", "three"), posts.map { it.message })
            assertEquals("kept", posts[1].prop("y"))
        }
    }

    @Test fun onlyWhatIsTooDeepIsLeftOut() {
        val plain = """{"a":[1,{"b":"[[[{{{"}],"c":"\\\"]"}"""
        assertSame("most answers aren't touched", plain, shallowJson(plain))
        val deepest = nested("[", "]", DEEPEST_JSON)
        assertSame(deepest, shallowJson(deepest))
        assertEquals("[".repeat(DEEPEST_JSON) + "null" + "]".repeat(DEEPEST_JSON), shallowJson(nested("[", "]", DEEPEST_JSON + 1)))
        val two = """{"x":${nested("[", "]", 200)},"y":2,"z":${nested("[", "]", 300)},"end":"]"}"""
        val read = MattermostJson.parseToJsonElement(shallowJson(two)).jsonObject
        assertEquals(setOf("x", "y", "z", "end"), read.keys)
        assertEquals(JsonPrimitive("]"), read["end"])
        for (broken in listOf("[".repeat(9_000), "{\"a\":".repeat(9_000), "]".repeat(9_000), "\"", "\"\\", "")) runCatching { MattermostJson.parseToJsonElement(shallowJson(broken)) }.exceptionOrNull().let { assertFalse(broken.take(9), it is StackOverflowError) }
    }

    @Test fun aMessagesCardsAreDrawnAsFarAsTheyFit() {
        val usual = MessageAttachment(
            fallback = "f", pretext = "before", authorName = "Jenkins", authorLink = "https://ci.example", title = "Build 5", titleLink = "https://ci.example/5", text = "*done*",
            fields = listOf(AttachmentField("Branch", JsonPrimitive("main"), short = true), AttachmentField("Took", JsonPrimitive(5)), AttachmentField("None", null)),
            imageUrl = "https://ci.example/5.png", footer = "ci", actions = listOf(AttachmentAction(id = "a", name = "Again")),
        )
        val shown = drawnAttachments(listOf(usual, usual)).also { assertEquals(2, it.size) }.first()
        assertEquals(usual.copy(fields = shown.fields), shown)
        assertEquals(listOf("main", "5", ""), shown.fields!!.map { it.valueText })
        val many = drawnAttachments(List(5_000) { MessageAttachment(text = "a") })
        assertEquals("and one that says there are more", MOST_CARD_PIECES + 1, many.size)
        assertEquals("…", many.last().text)
        val pictures = drawnAttachments(List(400) { MessageAttachment(text = "a", imageUrl = "https://a.b/1", thumbUrl = "https://a.b/2", authorIcon = "https://a.b/3", footerIcon = "https://a.b/4") })
        assertEquals(MOST_CARD_PICTURES, pictures.sumOf { a -> listOf(a.imageUrl, a.thumbUrl, a.authorIcon, a.footerIcon).count { it.isNotEmpty() } })
        // A long text takes nothing from what is short: a button says what it does, a field what it holds.
        val buttons = listOf(AttachmentAction(id = "y", name = "Approve"), AttachmentAction(id = "n", name = "Reject"))
        for (text in listOf("`a` ".repeat(1_100), "|".repeat(12).let { "$it\n|--$it\n" + "|a$it\n".repeat(200) }, "a".repeat(32_000))) {
            val report = MessageAttachment(text = text, fields = listOf(AttachmentField("Status", JsonPrimitive("FAILED"))), actions = buttons, footer = "ci")
            val (one, two) = drawnAttachments(listOf(report, MessageAttachment(title = "Next", text = "all well")))
            assertEquals(listOf(report, "Next", "all well"), listOf(one, two.title, two.text))
        }
        val cut = drawnAttachments(List(3) { MessageAttachment(title = "$it", text = "`a` ".repeat(1_100)) })
        assertEquals(listOf("0", "1", "2"), cut.map { it.title })
        assertTrue("of each its beginning: ${cut.map { it.text.length }}", cut.all { it.text.startsWith("`a` `a`") && it.text.length > 1_000 })
        // One that takes more than half stays whole beside another that leaves it the room.
        val uneven = listOf(MessageAttachment(text = "`a` ".repeat(600)), MessageAttachment(text = "all well ".repeat(1_000)))
        assertEquals(uneven, drawnAttachments(uneven))
        val dozen = drawnAttachments(List(12) { MessageAttachment(text = "**Step $it** ran `make` on [main](https://ci.example/$it), took a while. ".repeat(45)) })
        assertTrue("${dozen.map { it.text.length }}", dozen.all { it.text.length > 900 })
        // Long ones without any formatting share the letters.
        val plain = drawnAttachments(List(30) { MessageAttachment(text = "a".repeat(20_000)) })
        assertTrue("${plain.map { it.text.length }}", plain.all { it.text.length > 2_000 } && plain.sumOf { it.text.length } <= MOST_CARD_TEXT + plain.size)
        val menu = drawnAttachments(listOf(MessageAttachment(actions = listOf(AttachmentAction(name = "Zone", options = List(420) { ActionOption("$it", "$it") }), AttachmentAction(name = "OK"))))).single().actions!!
        assertEquals(listOf("Zone" to 420, "OK" to null), menu.map { it.name to it.options?.size })
        assertEquals(MOST_MENU_ENTRIES, drawnAttachments(List(3) { MessageAttachment(actions = listOf(AttachmentAction(options = List(5_000) { ActionOption("$it") }))) }).sumOf { it.actions!!.single().options!!.size })
        val long = drawnAttachments(List(40) { MessageAttachment(text = "a".repeat(20_000), footer = "b".repeat(20_000), imageUrl = "https://a.b/" + "c".repeat(20_000)) })
        assertTrue(long.sumOf { it.text.length + it.footer.length } <= MOST_CARD_TEXT + 2 * long.size)
        assertTrue(long.all { it.imageUrl.isEmpty() })
        // Together they are drawn with what one message may have, and at most one text more.
        for (text in listOf("![](u)\n", "a\n\n", "@a ", "|".repeat(1_400) + "\n--\n")) {
            val cards = drawnAttachments(List(60) { MessageAttachment(text = text.repeat(1_000 / text.length + 1)) })
            assertTrue(cards.isNotEmpty())
            assertTrue("$text: ${cards.size}", cards.sumOf { Markdown.shareOf(it.text).toDouble() } < 2)
        }
        // A picture that stays a link takes a link's room, and so leaves the other cards theirs.
        val badges = List(3) { MessageAttachment(text = "- ![ok](https://ci.example/ok.svg) test\n".repeat(70), footer = "ci") }
        assertEquals(badges, drawnAttachments(badges) { false })
        val drawn = drawnAttachments(badges).map { it.text }
        assertTrue("drawn as pictures they don't all fit, and each card shows some: ${drawn.map { it.length }}", drawn.all { it.startsWith("- ![ok]") && it.length > 1_000 })
        val fields = drawnAttachments(listOf(MessageAttachment(fields = List(9_000) { AttachmentField("a", JsonPrimitive("b")) }, actions = List(9_000) { AttachmentAction(name = "x") })))
        assertTrue(fields.sumOf { 1 + it.fields!!.size + it.actions!!.size } <= MOST_CARD_PIECES)
    }

    // ---- whose message it is ----

    private val c = "c".padEnd(26, '0')
    private val d = "d".padEnd(26, '0')
    private val e = "e".padEnd(26, '0')

    @Test fun aMessageTakesOnlyThePlaceOfTheReadersOwnOneOnItsWay() {
        val server = FakeMattermost { null }
        try {
            val repo = server.repo
            val mine = "${repo.myId}:5"
            val waiting = Post(id = mine, channelId = c, userId = repo.myId, message = "mine", pendingPostId = mine)
            repo.channels.value = listOf(Channel(id = c, teamId = "t"), Channel(id = d, teamId = "t")).associateBy { it.id }
            repo.members.value = listOf(ChannelMember(channelId = c), ChannelMember(channelId = d)).associateBy { it.channelId }
            fun again() {
                repo.posts.value = listOf(Post(id = "p1", channelId = c, userId = "u-kim", message = "the first"), waiting).associateBy { it.id }
                repo.timelines.value = mapOf(c to Timeline(order = listOf(mine, "p1"), loaded = true), d to Timeline(loaded = true))
            }
            fun posted(p: Post) = repo.handle(WsEvent("posted", buildJsonObject { put("post", MattermostJson.encodeToString(Post.serializer(), p)) }, JsonObject(mapOf("channel_id" to JsonPrimitive(p.channelId))), 1))
            // Somebody else's, naming another message or the one the reader is sending; and the reader's own, from elsewhere.
            for (other in listOf(
                Post(id = "p2", channelId = d, userId = "u-bob", message = "another", pendingPostId = "p1"), Post(id = "p2", channelId = c, userId = "u-bob", message = "another", pendingPostId = "p1"),
                Post(id = "p2", channelId = c, userId = "u-bob", message = "another", pendingPostId = mine), Post(id = "p2", channelId = d, userId = repo.myId, message = "another", pendingPostId = mine),
                Post(id = "p2", channelId = c, userId = repo.myId, message = "another", pendingPostId = "p1"),
            )) {
                again()
                posted(other)
                assertEquals("the first", repo.posts.value["p1"]?.message)
                assertEquals("mine", repo.posts.value[mine]?.message)
                assertEquals("it is a new message", if (other.channelId == c) listOf("p2", mine, "p1") else listOf(mine, "p1"), repo.timelines.value.getValue(c).order)
                assertEquals(if (other.channelId == d) listOf("p2") else emptyList<String>(), repo.timelines.value.getValue(d).order)
            }
            again()
            posted(waiting.copy(id = "p3"))
            assertEquals(listOf("p3", "p1"), repo.timelines.value.getValue(c).order)
            assertNull(repo.posts.value[mine])
        } finally { server.close() }
    }

    @Test fun aStatusHasAnEmojiOrNone() {
        fun status(emoji: String, text: String = "away") = User(id = "u", props = mapOf("customStatus" to buildJsonObject { put("emoji", emoji); put("text", text) }.toString())).customStatus
        for (name in listOf("tada", "+1", "woman_technologist_light_skin_tone", "e-mail", "x".repeat(80))) assertEquals(name, status(name)?.emoji)
        for (other in listOf("a" + "\n".repeat(50_000), "x".repeat(81), "two words", ":tada:", "\u202Ebob")) {
            assertEquals("", status(other)?.emoji)
            assertEquals("away", status(other)?.text)
            assertNull("nothing left of it", status(other, ""))
        }
    }

    @Test(timeout = 30_000) fun howeverOftenAChannelIsChangedItIsReadWithCare() {
        val server = FakeMattermost { a -> if ("/teams/" in a.path) ok("[]") else null }
        try {
            val repo = server.repo
            repo.teams.value = listOf(Team(id = "t"), Team(id = "t2"))
            repo.channels.value = mapOf(c to Channel(id = c, teamId = "t", displayName = "old", totalMsgCount = 9, lastPostAt = 9))
            repo.members.value = mapOf(c to ChannelMember(channelId = c))
            fun event(name: String, data: JsonObject = JsonObject(emptyMap())) = repo.handle(WsEvent(name, data, JsonObject(mapOf("channel_id" to JsonPrimitive(c))), 1))
            // Changed: the channel comes with the event, so the server isn't asked, and what was counted since stays.
            repeat(200) { event("channel_updated", buildJsonObject { put("channel", MattermostJson.encodeToString(Channel.serializer(), Channel(id = c, teamId = "t", displayName = "new $it", totalMsgCount = 3))) }) }
            assertEquals(Channel(id = c, teamId = "t", displayName = "new 199", totalMsgCount = 9, lastPostAt = 9), repo.channels.value[c])
            assertEquals(emptyList<String>(), server.asked.map { it.path })
            // Anything else is asked for at once, and however many more come, once more a moment later.
            fun reads() = server.asked.toList().count { it.path.endsWith("/teams/t/channels") }
            repeat(200) { event("channel_member_updated") }
            val until = System.nanoTime() + 20_000_000_000L
            while (reads() < 2 && System.nanoTime() < until) Thread.sleep(20)
            Thread.sleep(1_500)
            assertEquals(2, reads())
            assertEquals("each team", 2, server.asked.toList().count { it.path.endsWith("/teams/t2/channels") })
            // And the next one is asked for at once again.
            event("channel_created")
            val soon = System.nanoTime() + 5_000_000_000L
            while (reads() < 3 && System.nanoTime() < soon) Thread.sleep(20)
            assertEquals(3, reads())
        } finally { server.close() }
    }

    @Test(timeout = 30_000) fun aReadUnderWayNeverBringsAnOldNameBack() {
        val asked = java.util.concurrent.CountDownLatch(1)
        val answer = java.util.concurrent.CountDownLatch(1)
        fun list(vararg ch: Channel) = ok(MattermostJson.encodeToString(ListSerializer(Channel.serializer()), ch.toList()))
        val server = FakeMattermost { a ->
            when {
                a.path.endsWith("/teams/t/channels") -> { asked.countDown(); answer.await(); list(Channel(id = c, teamId = "t", displayName = "old", updateAt = 5, totalMsgCount = 12), Channel(id = d, teamId = "t", displayName = "both", updateAt = 9)) }
                "/teams/" in a.path -> ok("[]")
                else -> null
            }
        }
        try {
            val repo = server.repo
            repo.teams.value = listOf(Team(id = "t"))
            repo.channels.value = listOf(Channel(id = c, teamId = "t", displayName = "old", updateAt = 5, totalMsgCount = 9), Channel(id = d, teamId = "t", displayName = "neither", updateAt = 5)).associateBy { it.id }
            fun event(name: String, data: JsonObject = JsonObject(emptyMap())) = repo.handle(WsEvent(name, data, JsonObject(emptyMap()), 1))
            val reading = kotlin.concurrent.thread { event("multiple_channels_viewed") }
            asked.await()
            event("channel_updated", buildJsonObject { put("channel", MattermostJson.encodeToString(Channel.serializer(), Channel(id = c, teamId = "t", displayName = "new", updateAt = 7))) })
            assertEquals("new", repo.channels.value[c]?.displayName)
            answer.countDown()
            reading.join()
            while (repo.channels.value[d]?.displayName != "both") Thread.sleep(10)
            assertEquals(Channel(id = c, teamId = "t", displayName = "new", updateAt = 7, totalMsgCount = 12), repo.channels.value[c])
            // With nothing told meanwhile, the server's word is what counts, also when its clock was set back.
            event("channel_updated", buildJsonObject { put("channel", MattermostJson.encodeToString(Channel.serializer(), Channel(id = c, teamId = "t", displayName = "newer", type = "P", updateAt = 6))) })
            assertEquals(Channel(id = c, teamId = "t", displayName = "newer", type = "P", updateAt = 6, totalMsgCount = 12), repo.channels.value[c])
            runBlocking { repo.loadTeam("t") }
            assertEquals(Channel(id = c, teamId = "t", displayName = "old", updateAt = 5, totalMsgCount = 12), repo.channels.value[c])
        } finally { answer.countDown(); server.close() }
    }

    @Test(timeout = 30_000) fun aChannelReadStaysReadAfterItsTeamIsReadAgain() {
        // As Mattermost counts: who comes and goes, and what is posted silently, is no message.
        var total = 100L
        val server = FakeMattermost { a ->
            when {
                a.path.endsWith("/teams/t/channels") -> ok(MattermostJson.encodeToString(ListSerializer(Channel.serializer()), listOf(Channel(id = c, teamId = "t", totalMsgCount = total, totalMsgCountRoot = total))))
                a.path.endsWith("/teams/t/channels/members") -> ok("""[{"channel_id":"$c","user_id":"u-me","msg_count":$total,"msg_count_root":$total}]""")
                "/teams/" in a.path -> ok("[]")
                else -> null
            }
        }
        try {
            val repo = server.repo
            repo.teams.value = listOf(Team(id = "t"))
            runBlocking { repo.loadTeam("t") }
            fun posted(p: Post) = repo.handle(WsEvent("posted", buildJsonObject { put("post", MattermostJson.encodeToString(Post.serializer(), p)) }, JsonObject(mapOf("channel_id" to JsonPrimitive(p.channelId))), 1))
            fun unread() = repo.unreadOf(repo.channels.value.getValue(c)).unread
            for (type in listOf("system_join_channel", "system_leave_channel", "system_add_to_channel", "system_remove_from_channel", "system_join_team")) posted(Post(id = type, channelId = c, userId = "u-bob", type = type))
            posted(Post(id = "quiet", channelId = c, userId = "u-bob", message = "a", props = buildJsonObject { put("silent_notification", true) }))
            assertFalse(unread())
            posted(Post(id = "p1", channelId = c, userId = "u-bob", message = "a", createAt = 5))
            assertTrue(unread())
            assertEquals(101L, repo.channels.value.getValue(c).totalMsgCount)
            // Read elsewhere; and an event told of a message the answer had already counted.
            total = 101
            runBlocking { repo.loadTeam("t") }
            assertFalse(unread())
            posted(Post(id = "p1", channelId = c, userId = "u-bob", message = "a", createAt = 5))
            runBlocking { repo.loadTeam("t") }
            assertFalse(unread())
        } finally { server.close() }
    }

    /** A read of a team that was asked for before something came doesn't undo it, whether or not the phone was up to date; and nothing more is asked for than what settles it. */
    @Test(timeout = 60_000) fun aReadUnderWayKeepsWhatCameMeanwhile() {
        /** A channel as the server has it: how many messages, how many of them read, and how many mentions unread. */
        class Counts(var total: Int, var read: Int, var mentions: Int = 0)
        val names = (1..8).map { "$it".repeat(26) }
        var gate = java.util.concurrent.CountDownLatch(0)
        var eachRead = {}
        // Answers as they are now, which the gate may hold back.
        val written = java.util.concurrent.atomic.AtomicInteger()
        fun answer(body: String): Reply { written.incrementAndGet(); gate.await(); return ok(body) }
        val held = java.util.concurrent.ConcurrentHashMap<String, Counts>()
        fun member(id: String) = held.getValue(id).let { """{"channel_id":"$id","user_id":"u-me","msg_count":${it.read},"msg_count_root":${it.read},"mention_count":${it.mentions},"mention_count_root":${it.mentions}}""" }
        val server = FakeMattermost { a ->
            when {
                a.path.endsWith("/teams/t/channels") -> MattermostJson.encodeToString(ListSerializer(Channel.serializer()), names.map { Channel(id = it, teamId = "t", totalMsgCount = held.getValue(it).total.toLong(), totalMsgCountRoot = held.getValue(it).total.toLong()) }).let(::answer)
                a.path.endsWith("/teams/t/channels/members") -> names.joinToString(",", "[", "]", transform = ::member).let { eachRead(); answer(it) }
                a.path.endsWith("/channels/members/me/view") -> { names.first { it in a.body }.let { held.getValue(it) }.apply { read = total; mentions = 0 }; ok("{}") }
                a.path.endsWith("/members/me") -> ok(member(a.path.split('/')[2]))
                "/teams/" in a.path -> ok("[]")
                else -> null
            }
        }
        try {
            val repo = server.repo
            repo.teams.value = listOf(Team(id = "t"))
            fun event(name: String, id: String, data: JsonObject) = repo.handle(WsEvent(name, data, JsonObject(mapOf("channel_id" to JsonPrimitive(id))), 1))
            /** Somebody writes in [id], naming the reader or not. */
            fun posted(id: String, named: Boolean = false) {
                held.getValue(id).apply { total++; if (named) mentions++ }
                event("posted", id, buildJsonObject {
                    put("post", MattermostJson.encodeToString(Post.serializer(), Post(id = "p$id${held.getValue(id).total}", channelId = id, userId = "u-bob", message = "a", createAt = 5)))
                    if (named) put("mentions", "[\"u-me\"]")
                })
            }
            fun of(id: String) = repo.unreadOf(repo.channels.value.getValue(id))
            fun wrong() = names.indices.filter { i -> val h = held.getValue(names[i]); of(names[i]).unread != (h.total > h.read) || of(names[i]).mentions.toInt() != h.mentions }
            fun soon(what: String, done: () -> Boolean) { val until = System.nanoTime() + 5_000_000_000L; while (!done()) { assertTrue(what, System.nanoTime() < until); Thread.sleep(10) } }
            fun reads() = server.asked.toList().count { it.path.endsWith("/teams/t/channels") }
            val (viewed, elsewhere) = names
            val (named, header, marked, quiet) = names.drop(2)

            for (away in listOf(false, true)) {
                names.forEach { held[it] = Counts(5, 5) }
                // Two have something unread before the read is asked for.
                listOf(viewed, elsewhere).forEach { held[it] = Counts(5, 3, 1) }
                runBlocking { repo.loadTeam("t") }
                assertEquals(emptyList<Int>(), wrong())
                // While the phone was away, more came, some of it read on another device, where one was marked unread too.
                if (away) {
                    listOf(viewed, elsewhere).forEach { held[it] = Counts(8, 5, 1) }
                    held[named] = Counts(8, 8)
                    held[header] = Counts(5, 3, 2)
                }

                gate = java.util.concurrent.CountDownLatch(1)
                val before = written.get()
                val counted = reads()
                val read = server.scope.launch { repo.loadTeam("t") }
                soon("both answers are on their way") { written.get() == before + 2 }
                repo.markViewed(viewed)
                held.getValue(elsewhere).apply { this.read = total; mentions = 0 }
                event("channel_viewed", elsewhere, buildJsonObject { put("channel_id", elsewhere) })
                posted(named, named = true)
                event("channel_updated", header, buildJsonObject { put("channel", MattermostJson.encodeToString(Channel.serializer(), Channel(id = header, teamId = "t", header = "new"))) })
                held.getValue(marked).apply { this.read = 2; mentions = 1 }
                runBlocking { repo.markUnread(Post(id = "p", channelId = marked, createAt = 3)) }
                posted(quiet)
                soon("it is read") { held.getValue(viewed).mentions == 0 && of(viewed).mentions == 0L }
                gate.countDown()
                runBlocking { read.join() }
                soon("as the server has them: ${wrong()}") { wrong().isEmpty() }
                Thread.sleep(1_500)
                assertEquals(emptyList<Int>(), wrong())
                assertEquals("read once more, and no more than that", counted + 2, reads())
            }

            /** How many reads of the team it takes when something [happens] during one. */
            fun taken(happens: () -> Unit): Int {
                gate = java.util.concurrent.CountDownLatch(1)
                val before = written.get()
                val counted = reads()
                val read = server.scope.launch { repo.loadTeam("t") }
                soon("both answers are on their way") { written.get() == before + 2 }
                happens()
                gate.countDown()
                runBlocking { read.join() }
                Thread.sleep(3_500)
                assertEquals(emptyList<Int>(), wrong())
                return reads() - counted
            }
            assertEquals("a message more is no reason to read again on a phone that is up to date", 1, taken { posted(quiet) })
            assertEquals("marked unread by hand", 2, taken { held.getValue(marked).read = 1; runBlocking { repo.markUnread(Post(id = "p", channelId = marked, createAt = 3)) } })
            eachRead = { posted(named, named = true) }
            assertEquals("something during that one, too", 2, taken { })
        } finally { gate.countDown(); server.close() }
    }

    @Test(timeout = 30_000) fun aTeamThatCantBeReadDoesntKeepMattyFromOpening() {
        fun start(vararg answers: Pair<String, () -> Reply>, wait: suspend (Long) -> Unit = { delay(it) }): Pair<ChatRepository, FakeMattermost> {
            val teams = answers.toMap()
            val server = FakeMattermost(startWait = wait) { a ->
                val team = Regex("/users/me/teams/([^/]+)/channels").matchEntire(a.path)?.groupValues?.get(1)
                when {
                    a.path == "/users/me" -> ok("""{"id":"u-me","username":"me"}""")
                    a.path == "/users/me/teams" -> ok(teams.keys.joinToString(",", "[", "]") { """{"id":"$it","display_name":"$it"}""" })
                    a.path.endsWith("/preferences") -> ok("[]")
                    team != null -> teams.getValue(team)()
                    "/teams/" in a.path -> ok("[]")
                    else -> null
                }
            }
            return server.repo to server
        }
        val fine = { ok("""[{"id":"$c","team_id":"t2"}]""") }
        val none = { Reply(404, """{"id":"app.channel.get_channels.not_found.app_error","message":"No channels were found.","status_code":404}""") }
        val broken = { refused(500, "Unable to get the channels.") }
        // Nothing to list in one: it is an empty team.
        start("t1" to none, "t2" to fine).let { (repo, server) ->
            assertNull(runBlocking { repo.startUntilReady(); repo.fatalError.value })
            assertTrue(repo.ready.value)
            assertEquals(setOf(c), repo.channels.value.keys)
            server.close()
        }
        // An error in one: the others open, and it is read again.
        start("t1" to broken, "t2" to fine).let { (repo, server) ->
            runBlocking { repo.startUntilReady() }
            assertTrue(repo.ready.value)
            assertEquals(setOf(c), repo.channels.value.keys)
            val until = System.nanoTime() + 5_000_000_000L
            while (server.asked.toList().count { it.path.endsWith("/teams/t1/channels") } < 2) { assertTrue("it is read again", System.nanoTime() < until); Thread.sleep(20) }
            server.close()
        }
        // However often it can't be, until it is there; and one the server refuses for good isn't asked for again.
        var answers = 0
        start("t1" to { if (++answers < 3) refused(503, "Not now.") else ok("""[{"id":"$d","team_id":"t1"}]""") }, "t2" to fine, "t3" to { refused(403, "No.") }).let { (repo, server) ->
            runBlocking { repo.startUntilReady() }
            assertTrue(repo.ready.value)
            val until = System.nanoTime() + 20_000_000_000L
            while (repo.channels.value.keys != setOf(c, d)) { assertTrue("the team is there", System.nanoTime() < until); Thread.sleep(20) }
            assertTrue(server.asked.toList().count { it.path.endsWith("/teams/t3/channels") } <= 2)
            server.close()
        }
        // Not in the background, and at the front without the longer wait; a channel joined during a slow read stays.
        val slow = java.util.concurrent.CountDownLatch(1)
        val waits = java.util.Collections.synchronizedList(ArrayList<Long>())
        val over = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        var joined = false
        val reads = java.util.concurrent.atomic.AtomicInteger()
        start("t1" to {
            val answer = ok(if (joined) """[{"id":"$d","team_id":"t1"},{"id":"$e","team_id":"t1"}]""" else """[{"id":"$d","team_id":"t1"}]""")
            when (reads.incrementAndGet()) {
                1, 2 -> refused(503, "Not now.")
                3 -> { slow.await(); answer }
                else -> answer
            }
        }, "t2" to fine, wait = { waits += it; over.receive() }).let { (repo, server) ->
            fun soon(what: String, done: () -> Boolean) { val until = System.nanoTime() + 10_000_000_000L; while (!done()) { assertTrue(what, System.nanoTime() < until); Thread.sleep(10) } }
            runBlocking { repo.startUntilReady() }
            soon("the first wait") { waits.toList() == listOf(2_000L) }
            repo.appInForeground = false
            over.trySend(Unit)
            Thread.sleep(500)
            assertEquals("nothing is asked for in the background", 1, reads.get())
            repo.appInForeground = true
            repo.tryStartAgain(front = true)
            soon("at the front it waits as at first") { waits.toList() == listOf(2_000L, 2_000L) }
            over.trySend(Unit)
            soon("and longer the next time") { waits.toList() == listOf(2_000L, 2_000L, 4_000L) }
            repo.tryStartAgain(front = true)
            soon("until it is at the front again") { waits.toList() == listOf(2_000L, 2_000L, 4_000L, 2_000L) }
            over.trySend(Unit)
            soon("the slow read") { reads.get() == 3 }
            joined = true
            repo.handle(WsEvent("user_added", buildJsonObject { put("user_id", "u-me"); put("team_id", "t1") }, JsonObject(mapOf("channel_id" to JsonPrimitive(e))), 1))
            Thread.sleep(300)
            slow.countDown()
            soon("the channel is there") { repo.channels.value.keys == setOf(c, d, e) }
            Thread.sleep(500)
            assertEquals(setOf(c, d, e), repo.channels.value.keys)
            server.close()
        }
        // Not one could be read: that is a start that failed.
        start("t1" to broken).let { (repo, server) ->
            val job = server.scope.launch { repo.startUntilReady() }
            val until = System.nanoTime() + 5_000_000_000L
            while (repo.fatalError.value == null) { assertTrue(System.nanoTime() < until); Thread.sleep(20) }
            assertFalse(repo.ready.value)
            job.cancel()
            server.close()
        }
    }

    @Test(timeout = 30_000) fun aTeamThatCantBeReadKeepsNothingElseFromBeingRead() {
        var broken = 0
        val server = FakeMattermost { a ->
            when {
                a.path == "/users/me/teams" -> ok("""[{"id":"t","display_name":"a"},{"id":"t2","display_name":"b"}]""")
                a.path.endsWith("/teams/t/channels") -> if (broken++ == 0) throw OutOfMemoryError("an answer too large") else Reply(503, "{}")
                "/teams/" in a.path -> ok("[]")
                else -> null
            }
        }
        try {
            val repo = server.repo
            repo.teams.value = listOf(Team(id = "t"), Team(id = "t2"))
            fun event(name: String) = repo.handle(WsEvent(name, JsonObject(emptyMap()), JsonObject(emptyMap()), 1))
            fun reads(team: String) = server.asked.toList().count { it.path.endsWith("/teams/$team/channels") }
            fun soon(what: String, done: () -> Boolean) { val until = System.nanoTime() + 5_000_000_000L; while (!done()) { assertTrue(what, System.nanoTime() < until); Thread.sleep(20) } }
            event("multiple_channels_viewed")
            soon("the other team is read all the same") { reads("t2") == 1 }
            event("update_team")
            soon("and what is asked for later") { reads("t") >= 2 && reads("t2") == 2 }
        } finally { server.close() }
    }

    @Test fun whatIsWrittenForOneServerNeverStandsOnAnother() {
        fun saved(url: String) = SavedServer(id = url, url = url, name = "x", userId = "u1", username = "me", sealedToken = "")
        val home = saved("https://chat.example.com")
        val other = saved("https://chat.example.net")
        Drafts.of(home.account)
        Drafts.map["$c|"] = "for home"
        Drafts.of(other.account)
        assertNull(Drafts.map["$c|"])
        Drafts.of(home.copy(id = "signed in again").account)
        assertEquals("for home", Drafts.map["$c|"])
        Drafts.keepOnly(setOf(other.account))
        Drafts.of(home.account)
        assertNull("signed out of", Drafts.map["$c|"])
    }
}
