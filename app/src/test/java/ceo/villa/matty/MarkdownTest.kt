package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.ui.chat.Markdown
import ceo.villa.matty.ui.chat.MdBlock
import ceo.villa.matty.ui.chat.MdInline
import ceo.villa.matty.ui.chat.MdSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MarkdownTest {
    private fun inlines(s: String) = (Markdown.parse(s).single() as MdBlock.Paragraph).inlines

    @Test fun mentionsChannelsEmojiAndTags() {
        val i = inlines("hey @bob. see ~off-topic :tada: #release-notes")
        assertTrue(i.any { it == MdInline.Mention("bob") }, "trailing dot is not part of the name")
        assertTrue(i.any { it == MdInline.ChannelLink("off-topic") })
        assertTrue(i.any { it == MdInline.Emoji("tada") })
        assertTrue(i.any { it == MdInline.Hashtag("release-notes") })
    }

    @Test fun emphasisAndCode() {
        val i = inlines("**bold** *it* ~~gone~~ `x = 1` snake_case_name")
        assertIs<MdInline.Bold>(i[0])
        assertTrue(i.any { it is MdInline.Italic })
        assertTrue(i.any { it is MdInline.Strike })
        assertTrue(i.any { it == MdInline.Code("x = 1") })
        assertFalse(i.any { it is MdInline.Italic && it.children.toString().contains("case") }, "underscores inside words are literal")
    }

    /** [s] with the styles it is drawn in, as tags. */
    private fun styled(s: String): String {
        fun walk(list: List<MdInline>): String = list.joinToString("") {
            when (it) {
                is MdInline.Text -> it.text
                is MdInline.Bold -> "<b>${walk(it.children)}</b>"
                is MdInline.Italic -> "<i>${walk(it.children)}</i>"
                is MdInline.Strike -> "<s>${walk(it.children)}</s>"
                is MdInline.Link -> "<a>${walk(it.children)}</a>"
                is MdInline.Mention -> "<@${it.name}>"
                is MdInline.ChannelLink -> "<~${it.name}>"
                MdInline.LineBreak -> "\n"
                else -> it.toString()
            }
        }
        return walk(Markdown.parseInlines(s))
    }

    @Test fun boldAndItalicTogether() {
        for ((written, drawn) in listOf(
            "***so***" to "<b><i>so</i></b>", "___so___" to "<b><i>so</i></b>", "***so\nit is***" to "<b><i>so\nit is</i></b>", "a***b***c" to "a<b><i>b</i></b>c",
            "**a** ***b*** *c*" to "<b>a</b> <b><i>b</i></b> <i>c</i>", "***a b*** c ***d***" to "<b><i>a b</i></b> c <b><i>d</i></b>", "**a**b***c***" to "<b>a</b>b<b><i>c</i></b>",
            "***@bob***" to "<b><i><@bob></i></b>", "***see https://example.com/a now***" to "<b><i>see <a>https://example.com/a</a> now</i></b>", "***both* bold**" to "<b><i>both</i> bold</b>",
            // Runs of marks that are none of it.
            "****" to "****", "***a" to "***a", "**a***" to "<b>a</b>*", "**\\***" to "<b>*</b>", "**5 * 3***" to "<b>5 * 3</b>*",
        )) assertEquals(drawn, styled(written), written)
        assertEquals(listOf<MdBlock>(MdBlock.Heading(1, Markdown.parseInlines("***so***"))), Markdown.parse("# ***so***"))
    }

    @Test fun struckOutWordsAreNoChannels() {
        for ((written, drawn) in listOf(
            "use ~~eight~~ nine" to "use <s>eight</s> nine", "was ~~eight~~ now ~~nine~~ ok" to "was <s>eight</s> now <s>nine</s> ok", "~~20:00~~ 21:00" to "<s>20:00</s> 21:00",
            "~~@bob~~ @alice" to "<s><@bob></s> <@alice>", "~~see ~town-square now~~" to "<s>see <~town-square> now</s>", "(~town-square)" to "(<~town-square>)", "~town-square" to "<~town-square>",
        )) assertEquals(drawn, styled(written), written)
    }

    @Test fun autolinksDropTrailingPunctuation() {
        val i = inlines("see https://example.com/a(b), ok")
        val link = i.filterIsInstance<MdInline.Link>().single()
        assertEquals("https://example.com/a(b)", link.url)
    }

    @Test fun gifMarkdownBecomesImageBlock() {
        val b = Markdown.parse("look\n![party](https://media.giphy.com/x.gif)")
        assertIs<MdBlock.Paragraph>(b[0])
        assertEquals(MdBlock.Image("party", "https://media.giphy.com/x.gif"), b[1])
    }

    private val cat = "https://media4.giphy.com/media/v1.Y2lk/x/200.gif?cid=790b&ep=v1_gifs_search&rid=200.gif&ct=g"
    private val gif = MdBlock.Image("Cat Please GIF", cat)
    private fun words(s: String) = MdBlock.Paragraph(listOf(MdInline.Text(s)))
    /** As a message is drawn whose pictures all stand apart. */
    private fun parsed(s: String) = Markdown.parse(s) { true }

    @Test fun aGifAfterWordsIsShownBelowThem() {
        val written = "![Cat Please GIF]($cat)"
        assertEquals(listOf(words("di"), gif), parsed("di $written "), "as Mattermost's own picker writes it")
        assertEquals(listOf(words("di"), gif, words("da")), parsed("di $written da"))
        assertEquals(listOf(gif, words("da")), parsed("$written da"))
        assertEquals(listOf(words("one"), gif, words("two"), gif, words("three")), parsed("one $written two\n$written\nthree"))
        assertEquals(listOf(words("one"), gif, words("two"), gif, words("three")), parsed("one\n$written two $written\nthree"))
        assertEquals(listOf<MdBlock>(gif, gif), parsed("$written $written"))
        assertEquals(listOf<MdBlock>(gif, gif), parsed(written + written), "nothing between them")
        fun picture(n: Int) = MdBlock.Image("$n", "https://x.example/$n.gif")
        assertEquals(listOf<MdBlock>(picture(1), picture(2)), parsed("![1](https://x.example/1.gif)![2](https://x.example/2.gif)"))
        assertEquals(listOf(picture(1), words(":)")), parsed("![1](https://x.example/1.gif):)"))
        assertEquals(listOf<MdBlock>(gif.copy(size = MdSize(200, 200))), parsed("![Cat Please GIF]($cat =200x200)"), "with a size")
        assertEquals(listOf(words("di"), MdBlock.Image("Cat [HD] GIF", cat)), parsed("di ![Cat [HD] GIF]($cat)"))
    }

    @Test fun aGifAmongWordsIsShownWhereverTheyAre() {
        val written = "![Cat Please GIF]($cat)"
        assertEquals(listOf(words("di"), gif), (parsed("> di $written").single() as MdBlock.Quote).blocks)
        assertEquals(listOf(listOf(words("di"), gif), listOf(words("da"))), (parsed("- di $written\n- da").single() as MdBlock.ListBlock).items)
        assertEquals(listOf(MdBlock.Heading(2, listOf(MdInline.Text("di"))), gif), parsed("## di $written"))
        fun bold(s: String) = MdInline.Bold(listOf(MdInline.Text(s)))
        assertEquals(listOf(MdBlock.Paragraph(listOf(MdInline.Text("oh "), bold("di"))), gif, MdBlock.Paragraph(listOf(bold("da")))), parsed("oh **di $written da**"))
        assertEquals(listOf(MdBlock.Paragraph(listOf(MdInline.Italic(listOf(bold("di"))))), gif), parsed("*__di ${written}__*"))
    }

    @Test fun aGifInStyledWordsLeavesNoEmptyLine() {
        val (a, b) = listOf("a", "b").map { MdBlock.Image(it, "https://x.example/$it.gif") }
        fun bold(s: String) = MdBlock.Paragraph(listOf(MdInline.Bold(listOf(MdInline.Text(s)))))
        val (one, two) = listOf(a, b).map { "![${it.alt}](${it.url})" }
        assertEquals(listOf(bold("look"), a), parsed("**look\n$one**"))
        assertEquals(listOf<MdBlock>(a, b), parsed("**$one $two**"))
        assertEquals(listOf<MdBlock>(a, b), parsed("*~~$one\n$two~~*"))
        assertEquals(listOf(bold("look"), a, bold("here")), parsed("**look $one\nhere**"))
        assertEquals(listOf(MdBlock.Paragraph(listOf(MdInline.Italic(listOf(MdInline.Text("di"))))), gif), parsed("_di ![Cat Please GIF]($cat)_"), "an address with lines in it")
    }

    @Test fun anAddressMayHaveRoundBrackets() {
        val url = "https://x.example/Cat_(1).gif"
        val picture = MdBlock.Image("cat", url)
        assertEquals(listOf(words("di"), picture, words("da")), parsed("di ![cat]($url) da"))
        assertEquals(listOf<MdBlock>(picture), parsed("![cat]($url)"))
        assertEquals(listOf(picture, words("(old)")), parsed("![cat]($url) (old)"))
        for (title in listOf("old", "cat (old)", "happy :)", "sad :(")) {
            assertEquals(listOf(words("di"), picture, words("da")), parsed("di ![cat]($url \"$title\") da"), title)
            assertEquals(listOf<MdBlock>(picture), parsed("![cat]($url \"$title\")"), title)
        }
        fun link(url: String) = MdInline.Link(url, listOf(MdInline.Text("cat")))
        assertEquals(listOf(MdInline.Text("("), link(url), MdInline.Text(")")), inlines("([cat]($url))"))
        assertEquals(listOf(link("https://x.example/a(b"), MdInline.Text(" c")), inlines("[cat](https://x.example/a(b) c"), "one that is never closed ends at the first")
        assertEquals(listOf(link("https://x.example/a(b"), MdInline.Text(" c) d")), inlines("[cat](https://x.example/a(b) c) d"))
    }

    @Test fun aPictureThatIsNoBlockIsStillALink() {
        fun link(picture: Boolean) = MdInline.Link(cat, listOf(MdInline.Text("cat")), picture)
        val table = parsed("| a |\n|---|\n| di ![cat]($cat) |").single() as MdBlock.Table
        assertEquals(listOf(MdInline.Text("di "), link(true)), table.rows.single().single())
        assertEquals(listOf(MdInline.Text("di "), link(false), MdInline.Text(" da")), (Markdown.parse("di ![cat]($cat) da").single() as MdBlock.Paragraph).inlines)
        assertEquals(listOf<MdBlock>(MdBlock.Image("cat", cat)), Markdown.parse("![cat]($cat)"), "alone on its line it always was a picture")
        val asked = ArrayList<String>()
        Markdown.parse("a ![b](https://b.example/1.png) [c](https://c.example/2.png) ![d](https://d.example/3.png) e") { asked += it; true }
        assertEquals(listOf("https://b.example/1.png", "https://d.example/3.png"), asked)
    }

    @Test fun aPictureInALinkIsAPictureThatLeadsThere() {
        val to = "https://x.example/get"
        val button = MdBlock.Image("cat", cat, link = to)
        assertEquals(listOf<MdBlock>(button), parsed("[![cat]($cat)]($to)"))
        assertEquals(listOf(words("Get it:"), button, words("now")), parsed("Get it: [![cat]($cat)]($to) now"))
        val sized = button.copy(size = MdSize(300, 83))
        assertEquals(listOf<MdBlock>(sized, sized), parsed("[![cat]($cat =300x83)]($to) [![cat]($cat =300x83)]($to)"), "two buttons on one line")
        assertEquals(listOf<MdBlock>(button.copy(alt = "image")), parsed("[![]($cat)]($to)"), "one with no words")
        assertEquals(listOf(MdBlock.Paragraph(listOf(MdInline.Bold(listOf(MdInline.Text("di")))))) + button, parsed("**di [![cat]($cat)]($to)**"))

        // Where no picture is drawn its words lead where it would have.
        val link = MdInline.Link(to, listOf(MdInline.Link(cat, listOf(MdInline.Text("cat")))))
        assertEquals(listOf(link), (Markdown.parse("[![cat]($cat)]($to)").single() as MdBlock.Paragraph).inlines)
        val table = parsed("| a |\n|---|\n| [![cat]($cat)]($to) |").single() as MdBlock.Table
        assertEquals(listOf(MdInline.Link(to, listOf(MdInline.Text("cat")), picture = true, shows = cat)), table.rows.single().single())
        val many = parsed("[![cat]($cat)]($to) ".repeat(Markdown.MOST_BLOCKS / 10 + 1))
        assertEquals(Markdown.MOST_BLOCKS / 10, many.count { it == button })
        assertEquals(MdInline.Link(to, listOf(MdInline.Text("cat"))), (many.last() as MdBlock.Paragraph).inlines.first { it is MdInline.Link })

        // With words of its own beside the picture, a link stays a link.
        assertEquals(MdInline.Link(to, listOf(MdInline.Text("see "), MdInline.Link(cat, listOf(MdInline.Text("cat")), picture = true))),
            (parsed("[see ![cat]($cat)]($to)").single() as MdBlock.Paragraph).inlines.single())
    }

    @Test fun aPicturesSizeIsReadAsMattermostWritesOne() {
        fun size(s: String) = (parsed("di ![cat]($cat $s)").last() as? MdBlock.Image)?.also { assertEquals(cat, it.url) }?.size
        assertEquals(MdSize(200, 100), size("=200x100"))
        assertEquals(MdSize(200, 0), size("=200"))
        assertEquals(MdSize(200, 0), size("=200x"))
        assertEquals(MdSize(0, 100), size("=x100"))
        assertEquals(MdSize(200, 100), size("=200x100 \"cat\""))
        for (none in listOf("=", "=x", "=0x0", "=99999", "=200y100", "=-5x5", "200x100", "\"=200x100\"")) assertEquals(null, size(none), none)
    }

    @Test fun whatOnlyLooksLikeAPictureStaysText() {
        fun inlines(s: String) = (parsed(s).single() as MdBlock.Paragraph).inlines
        assertEquals(listOf(MdInline.Text("di "), MdInline.Code("![cat]($cat)")), inlines("di `![cat]($cat)`"))
        assertEquals(listOf(MdInline.Text("di !"), MdInline.Link(cat, listOf(MdInline.Text("cat")))), inlines("di \\![cat]($cat)"))
        assertEquals("di ![cat](", (inlines("di ![cat](").single() as MdInline.Text).text)
        assertEquals(listOf(MdInline.Text(" di "), MdInline.LineBreak, MdInline.Text(" da ")), inlines(" di \n da "), "text with no picture in it keeps its spaces")
    }

    @Test fun blocks() {
        val b = Markdown.parse("# Title\n\n```kotlin\nval a = 1\n```\n> quoted\n\n- one\n- [x] two\n\n| a | b |\n|---|---|\n| 1 | 2 |")
        assertIs<MdBlock.Heading>(b[0])
        assertEquals(MdBlock.Code("kotlin", "val a = 1"), b[1])
        assertIs<MdBlock.Quote>(b[2])
        val list = assertIs<MdBlock.ListBlock>(b[3])
        assertEquals(listOf(null, true), list.tasks)
        val table = assertIs<MdBlock.Table>(b[4])
        assertEquals(1, table.rows.size)
    }

    @Test fun plainPreview() {
        assertEquals("hi 🎉 GIF", Markdown.plain("**hi** :tada:\n![g](https://x/y.gif)") { if (it == "tada") "🎉" else null })
        assertEquals("di Cat Please GIF", Markdown.plain("di ![Cat Please GIF]($cat) ") { null })
    }

    @Test fun villaNetTokenGuard() {
        assertTrue(VillaNetApi.looksLikeToken("Bearer 0f8fad5b-d9cb-469f-a165-70867728950e"))
        assertTrue(VillaNetApi.looksLikeToken("  0F8FAD5B-D9CB-469F-A165-70867728950E "))
        assertFalse(VillaNetApi.looksLikeToken("my token is 0f8fad5b-d9cb-469f-a165-70867728950e"))
        assertEquals("", VillaNetApi.cleanToken("Bearer"))
        assertEquals("abc", VillaNetApi.cleanToken(" bearer   abc "))
    }

    @Test fun indentedCodeAsSlashCodePostsIt() {
        // Mattermost's /code posts "    " + the text.
        assertEquals(listOf<MdBlock>(MdBlock.Code("", "hello from slash code")), Markdown.parse("    hello from slash code"))
        // Lines (and blank lines) keep their own indentation past the first four spaces; trailing blanks go.
        assertEquals(listOf<MdBlock>(MdBlock.Code("", "fun f() {\n    return 1\n\n}")), Markdown.parse("    fun f() {\n        return 1\n\n    }\n\n"))
        assertEquals(listOf<MdBlock>(MdBlock.Code("", "x")), Markdown.parse("\tx"))
    }

    @Test fun anIndentedLineInsideAParagraphIsJustText() {
        val blocks = Markdown.parse("first line\n    still the same paragraph")
        assertIs<MdBlock.Paragraph>(blocks.single())
        // After a blank line it's code, as CommonMark has it.
        val after = Markdown.parse("text\n\n    code")
        assertIs<MdBlock.Paragraph>(after[0]); assertEquals(MdBlock.Code("", "code"), after[1])
    }

    @Test fun indentedLinesInsideListsStayInTheList() {
        // A nested list after a blank line.
        val nested = Markdown.parse("- a\n\n    - b").single()
        assertIs<MdBlock.ListBlock>(nested)
        assertIs<MdBlock.ListBlock>(nested.items.single().last())
        // A second paragraph of the same item.
        val more = Markdown.parse("- item\n\n    more").single()
        assertIs<MdBlock.ListBlock>(more)
        assertEquals(2, more.items.single().size)
        assertTrue(more.items.single().all { it is MdBlock.Paragraph })
        // A fence inside an item is still a fence.
        val fenced = Markdown.parse("- run:\n\n    ```bash\n    ls\n    ```").single()
        assertIs<MdBlock.ListBlock>(fenced)
        assertEquals(MdBlock.Code("bash", "ls"), fenced.items.single().last())
        // Not indented into the item: the list ends, as before.
        val after = Markdown.parse("- a\n\nafter")
        assertIs<MdBlock.ListBlock>(after[0]); assertIs<MdBlock.Paragraph>(after[1])
    }

    @Test fun anIndentedLineCarriesOnAQuote() {
        val q = Markdown.parse("> a\n    b").single()
        assertIs<MdBlock.Quote>(q)
        assertIs<MdBlock.Paragraph>(q.blocks.single())
        // After a blank line, it's code after the quote.
        val after = Markdown.parse("> a\n\n    b")
        assertIs<MdBlock.Quote>(after[0]); assertEquals(MdBlock.Code("", "b"), after[1])
    }

    @Test fun tabsCountAsFourColumns() {
        // CommonMark's tab example: one item, two paragraphs, no code.
        val item = Markdown.parse("- foo\n\n\tbar").single()
        assertIs<MdBlock.ListBlock>(item)
        assertEquals(2, item.items.single().size)
        val nested = Markdown.parse("- a\n\n\t- b").single()
        assertIs<MdBlock.ListBlock>(nested)
        assertIs<MdBlock.ListBlock>(nested.items.single().last())
        assertEquals(listOf<MdBlock>(MdBlock.Code("", "x")), Markdown.parse("\tx"))
    }

    @Test fun lazyQuoteLinesStayText() {
        // A pasted comment after a quoted line isn't a heading inside the quote.
        val q = Markdown.parse("> q\n    # c\n    x").single()
        assertIs<MdBlock.Quote>(q)
        assertIs<MdBlock.Paragraph>(q.blocks.single())
    }

    @Test fun numberedItemsMeasureTheirOwnMarker() {
        // Six spaces under "1." after a blank line: a second paragraph of the item, not code.
        val steps = Markdown.parse("1. Configure:\n\n      set x=1\n\n2. done").first()
        assertIs<MdBlock.ListBlock>(steps)
        assertTrue(steps.items.first().none { it is MdBlock.Code })
        assertEquals(2, steps.items.first().size)
        // Under "10." a six-space bullet list nests rather than turning into code.
        val wide = Markdown.parse("10. Restart\n\n      - check logs\n      - restart").single()
        assertIs<MdBlock.ListBlock>(wide)
        assertIs<MdBlock.ListBlock>(wide.items.single().last())
        // Two-space nesting under numbers stays nested, three deep.
        val deep = Markdown.parse("1. a\n  1. b\n    1. c").single()
        assertIs<MdBlock.ListBlock>(deep)
        val inner = deep.items.single().last()
        assertIs<MdBlock.ListBlock>(inner)
        assertIs<MdBlock.ListBlock>(inner.items.single().last())
    }

    @Test fun oneDashIsEnoughForATable() {
        // Mattermost's own page takes "|:-:|" for a table: here it was shown as the bare characters.
        val table = assertIs<MdBlock.Table>(Markdown.parse("| Who | Brings |\n|:-|:-:|\n| Ann | Cake |").single())
        assertEquals(1, table.rows.size)
        assertIs<MdBlock.Table>(Markdown.parse("Who | Brings\n:-: | -\nAnn | Cake").single())
        // A line of dashes without a bar is still a line, and words between bars no table's head.
        assertTrue(Markdown.parse("a\n\n-\n\nb").none { it is MdBlock.Table })
        assertTrue(Markdown.parse("| a | b |\n| - x | y |").none { it is MdBlock.Table })
    }
}
