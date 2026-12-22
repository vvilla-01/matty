package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import ceo.villa.matty.plugins.villanet.TitlePart
import ceo.villa.matty.plugins.villanet.hashtagLeast
import ceo.villa.matty.plugins.villanet.titleParts
import ceo.villa.matty.plugins.villanet.titleText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What in a stream's title can be tapped: the web panel's rules (its titleParts.ts), case by case. */
class StreamTitleTest {
    private fun pieces(title: String, least: Int = 3, names: Boolean = true) = titleParts(title, least, names).map {
        when (it) {
            is TitlePart.Words -> it.text
            is TitlePart.Link -> "link:${it.url}"
            is TitlePart.Tag -> "tag:${it.tag}"
            is TitlePart.Name -> "name:${it.username}:${it.text}"
        }
    }

    private fun names(title: String) = titleParts(title).filterIsInstance<TitlePart.Name>().map { it.username }
    private fun tags(title: String, least: Int = 1) = titleParts(title, least).filterIsInstance<TitlePart.Tag>().map { it.tag }

    @Test
    fun aTitleIsCutIntoItsPiecesInOrderAndNothingOfItIsLost() {
        assertEquals(
            listOf("Arma night with ", "name:dave:@dave", " and ", "name:bob:@bob", " ", "tag:arma3"),
            pieces("Arma night with @dave and @bob #arma3"),
        )
        assertEquals(emptyList<String>(), pieces(""))
        assertEquals(listOf("just words"), pieces("just words"))
        for (t in listOf("a https://example.com/x, b #tag. @dave_ c", "((#one)) @all www.x.org).", "x".repeat(5_000) + " #end")) {
            assertEquals("every character is still there", t, titleParts(t).joinToString("") { it.text })
        }
    }

    @Test
    fun onlyWebAddressesAreLinks() {
        assertEquals(listOf("see ", "link:https://www.example.com/x", " now"), pieces("see www.example.com/x now"))
        assertEquals(listOf("(", "link:https://example.com/a", ")."), pieces("(https://example.com/a)."))
        assertEquals("a bracket of the address's own stays", listOf("link:https://en.wikipedia.org/wiki/Arma_(series)"), pieces("https://en.wikipedia.org/wiki/Arma_(series)"))
        for (t in listOf("javascript:alert(1)", "data:text/html,x", "intent://x", "file:///etc", "example.com", "https://", "xhttps://example.com")) {
            assertTrue(t, titleParts(t).none { it is TitlePart.Link })
        }
    }

    @Test
    fun hashtagsAreTheOnesTheServerFiles() {
        assertEquals(listOf("arma3", "arma3", "co-op", "last"), tags("(#arma3) #arma3, #co-op! ##last"))
        assertEquals("punctuation inside belongs to it", listOf("a.b_c"), tags("#a.b_c."))
        assertEquals(listOf("été"), tags("#été"))
        for (t in listOf("#3d", "x#arma3", "#arma3's", "#", "#a", "# arma")) assertEquals(t, emptyList<String>(), tags(t))
        assertEquals("shorter than the server files", emptyList<String>(), tags("#ab", least = 3))
        assertEquals(listOf("ab"), tags("#ab", least = 2))
        assertEquals("from the last # of a run", listOf("#", "tag:arma3"), pieces("##arma3"))
        assertEquals(3, hashtagLeast(emptyMap()))
        assertEquals(5, hashtagLeast(mapOf("MinimumHashtagLength" to "5")))
        assertEquals(3, hashtagLeast(mapOf("MinimumHashtagLength" to "0")))
        assertEquals(3, hashtagLeast(mapOf("MinimumHashtagLength" to "x")))
    }

    @Test
    fun namesAreMattermostsOwnMentions() {
        assertEquals(listOf("dave"), names("Racing (@Dave)"))
        assertEquals("@Dave", titleParts("Racing (@Dave)").filterIsInstance<TitlePart.Name>().single().text)
        assertEquals(listOf("erin"), names("co-op,@erin"))
        assertEquals(listOf("bob"), names("__@bob__"))
        assertEquals(listOf("victor.demo"), names("with @victor.demo."))
        assertEquals(listOf("dave"), names("@dave\u2019s stream"))
        for (t in listOf("mail me@example.com", "mailto:a@b.c", "room4@ten", "@all welcome", "@ALL", "ping @channel.", "who is @here!", "with @dave:other.server tonight", "hi @" + "a".repeat(65), "@", "@...")) {
            assertEquals(t, emptyList<String>(), names(t))
        }
        assertEquals(listOf("a".repeat(64)), names("hi @" + "a".repeat(64)))
    }

    @Test
    fun anAddressWinsOverWhatIsInItAndTwitchNamesAreNobodyHere() {
        assertEquals(listOf("link:https://twitch.tv/@dave"), pieces("https://twitch.tv/@dave"))
        assertEquals(listOf("link:https://example.com/#top"), pieces("https://example.com/#top"))
        assertEquals("a Twitch title's names are Twitch's", listOf("GG @shroud ", "tag:arma3"), pieces("GG @shroud #arma3", names = false))
    }

    @Test
    fun aNameIsOnlyAMentionOnceThereIsSuchAPerson() {
        val parts = titleParts("with @dave and @nobody, #arma3")
        val tapped = mutableListOf<TitlePart>()
        val text = titleText(parts, mapOf("dave" to "Dave Jones"), Color.Blue, Color.Red) { tapped += it }
        assertEquals("with @Dave Jones and @nobody, #arma3", text.text)
        val links = text.getLinkAnnotations(0, text.length)
        assertEquals(listOf("@Dave Jones", "#arma3"), links.map { text.text.substring(it.start, it.end) })
        links.forEach { l -> (l.item as LinkAnnotation.Clickable).let { it.linkInteractionListener?.onClick(it) } }
        assertEquals(listOf("@dave", "#arma3"), tapped.map { it.text })
        assertTrue(titleText(titleParts("with @nobody"), emptyMap(), Color.Blue, Color.Red) {}.getLinkAnnotations(0, 12).isEmpty())
    }
}
