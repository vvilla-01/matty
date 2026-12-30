package ceo.villa.matty

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The expression picker's wiring: the emoji button's card is the header over the grid with no
 * search (the reaction picker keeps its own), and the GIF tab's results and box live with the sheet,
 * not the tab, with a grid per kept search and the keyboard's Search key searching at once. A failed
 * first page offers "Try again", which does what the Search key does, unless it failed on Giphy's limit.
 */
class PickerSourceTest {
    private val picker = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/ui/picker/ExpressionPicker.kt") }.first { it.isFile }.readText()

    /** The code of [signature]'s body, without the comments. */
    private fun body(signature: String): String {
        val start = picker.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        val open = picker.indexOf(") {\n", start) + 2
        var depth = 0
        for (i in open until picker.length) {
            when (picker[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) {
                    return picker.substring(open, i + 1).lines().map { it.substringBefore("//").trim() }
                        .filterNot { it.startsWith("*") || it.startsWith("/*") }.joinToString("\n")
                }
            }
        }
        error("unbalanced $signature")
    }

    @Test
    fun theEmojiCardHasNoSearch() {
        val card = body("fun CustomEmojiPopup(")
        assertFalse(card.contains("SearchField"))
        assertFalse(card.contains("query"))
        assertFalse(card.contains("No custom emoji match"))
        assertTrue("the header stays", card.contains("\"\${repo.siteName} emoji\""))
        assertTrue("the empty server's line stays", card.contains("has no custom emoji yet."))
        assertTrue("every custom emoji, by name", card.contains("customs.values.sortedBy { it.name }"))
    }

    @Test
    fun theReactionPickerKeepsItsSearch() {
        assertTrue(body("private fun EmojiTab(").contains("SearchField(query, \"Find the perfect emoji\")"))
    }

    @Test
    fun theGifResultsLiveWithTheSheetNotTheTab() {
        val sheet = body("fun ExpressionPicker(")
        assertTrue(sheet.contains("remember { GifFeed("))
        assertTrue(sheet.contains("var gifText by remember"))
        val tab = body("private fun ColumnScope.GifTab(")
        assertFalse("the tab makes no feed of its own", tab.contains("GifFeed("))
        assertFalse("the tab calls Giphy only through the feed", tab.contains("giphy"))
    }

    @Test
    fun eachSearchHasItsOwnGridAndTheSearchKeySearches() {
        val tab = body("private fun ColumnScope.GifTab(")
        assertTrue(tab.contains("grids.getOrPut(view.query)"))
        assertTrue(tab.contains("val searchNow: () -> Unit = { feed.search(text); keyboard?.hide() }"))
        assertTrue(tab.contains("onSearch = searchNow"))
        assertTrue(tab.contains("feed.type(it)"))
        assertTrue(picker.contains("KeyboardOptions(imeAction = ImeAction.Search)"))
    }

    @Test
    fun aSearchNoLongerKeptTakesItsGridWithIt() {
        assertTrue(body("fun ExpressionPicker(").contains("GifFeed(giphy, { repo.client }, { repo.giphyKey }, scope, onDrop = { gifGrids.remove(it) })"))
    }

    @Test
    fun aFailedFirstPageOffersTryAgainAsTheSearchKey() {
        val tab = body("private fun ColumnScope.GifTab(")
        val failed = tab.indexOf("if (view.failed && !view.limited) {")
        assertTrue("Try again shows only for a failed first page, never during Giphy's limit", failed >= 0)
        assertTrue(tab.indexOf("PillButton(\"Try again\", onClick = searchNow)", failed) > failed)
    }
}
