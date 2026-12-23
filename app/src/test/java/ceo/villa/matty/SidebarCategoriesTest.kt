package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.SidebarCategory
import ceo.villa.matty.data.repo.CategoryDocuments
import ceo.villa.matty.data.repo.CategorySorting
import ceo.villa.matty.data.repo.ChangeRefused
import ceo.villa.matty.data.repo.asShown
import ceo.villa.matty.data.repo.canMove
import ceo.villa.matty.data.repo.categoriesFor
import ceo.villa.matty.data.repo.categoryNameProblem
import ceo.villa.matty.data.repo.categoryOf
import ceo.villa.matty.data.repo.isFavorite
import ceo.villa.matty.data.repo.keptStay
import ceo.villa.matty.data.repo.placedAfter
import ceo.villa.matty.data.repo.sidebarSections
import ceo.villa.matty.data.repo.sortings
import ceo.villa.matty.data.repo.stepped
import ceo.villa.matty.data.repo.unseenCategories
import ceo.villa.matty.data.repo.withMoved
import ceo.villa.matty.ui.home.addable
import ceo.villa.matty.ui.home.categoryLine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of the channel list's categories: what goes where, in which order, and what is sent back. */
class SidebarCategoriesTest {
    private val general = Channel(id = "general", teamId = "t", type = "O", displayName = "General", lastPostAt = 10)
    private val zebra = Channel(id = "zebra", teamId = "t", type = "P", displayName = "Zebra", lastPostAt = 30)
    private val apple = Channel(id = "apple", teamId = "t", type = "O", displayName = "apple", lastPostAt = 20)
    private val bob = Channel(id = "bob", type = "D", name = "u-me__u-bob", displayName = "Bob", lastPostAt = 40)
    private val crew = Channel(id = "crew", type = "G", displayName = "me, bob, carol")
    private val held = listOf(general, zebra, apple, bob, crew).associateBy { it.id }

    private fun cat(id: String, type: String = "custom", vararg ch: String, sorting: String = "", name: String = id) =
        SidebarCategory(id = id, type = type, displayName = name, channelIds = ch.toList(), sorting = sorting)

    private val all = listOf(
        cat("fav", "favorites", "zebra"), cat("mine", "custom"), cat("chans", "channels", "general", "apple"), cat("dms", "direct_messages"),
    )

    private fun title(c: Channel) = c.displayName
    private fun refusal(block: () -> Unit): String? = try { block(); null } catch (e: ChangeRefused) { e.serverMessage }

    @Test fun aCategorySentBackKeepsWhatMattyDoesNotKnow() {
        val answer = Json.parseToJsonElement("""{"categories":[
            {"id":"b","user_id":"me","team_id":"t","sort_order":20,"sorting":"alpha","type":"custom","display_name":"Work","muted":true,"collapsed":true,"channel_ids":["x","y"],"color":"teal"},
            {"id":"a","user_id":"me","team_id":"t","sort_order":10,"sorting":"","type":"channels","display_name":"Channels","channel_ids":["z"]}],"order":["a","b"]}""").jsonObject
        val docs = CategoryDocuments(answer, "me", "t")
        assertEquals("in the order the server says", listOf("a", "b"), docs.list.map { it.id })
        val back = docs.whole(docs.list[1].copy(displayName = "Home"))
        assertEquals("teal", back["color"]!!.jsonPrimitive.content)
        assertEquals("Home", back["display_name"]!!.jsonPrimitive.content)
        for ((k, v) in mapOf("user_id" to "me", "team_id" to "t", "sorting" to "alpha", "type" to "custom", "muted" to "true", "collapsed" to "true", "sort_order" to "20"))
            assertEquals(k, v, back[k]!!.jsonPrimitive.content)
        assertEquals("""["x","y"]""", back["channel_ids"].toString())
    }

    @Test fun oneTheOrderLeavesOutComesLastAndABrokenAnswerIsNone() {
        val docs = CategoryDocuments(Json.parseToJsonElement("""{"categories":[{"id":"a"},{"id":"b"},{"name":"no id"}],"order":["b","gone"]}""").jsonObject, "me", "t")
        assertEquals(listOf("b", "a"), docs.list.map { it.id })
        assertEquals("one without an owner is the reader's", "me", docs.list[0].userId)
        assertTrue(CategoryDocuments(Json.parseToJsonElement("""{"status":"OK"}""").jsonObject, "me", "t").list.isEmpty())
    }

    @Test fun namesAreShortAndTheirOwn() {
        assertNull(categoryNameProblem("Work", all))
        assertNotNull(categoryNameProblem("   ", all))
        assertNotNull("whatever the case", categoryNameProblem(" MINE ", all))
        assertNull("its own name, in another case", categoryNameProblem("Mine", all, except = "mine"))
        assertNull(categoryNameProblem("a".repeat(64), all))
        assertNotNull(categoryNameProblem("a".repeat(65), all))
        assertNull("an emoji is one character", categoryNameProblem("\uD83D\uDE80".repeat(64), all))
        assertNotNull(categoryNameProblem("two\nlines", all))
    }

    @Test fun aConversationGoesOnlyWhereItsKindMay() {
        assertEquals(listOf("fav", "mine", "chans"), categoriesFor(all, general).map { it.id })
        assertEquals(listOf("fav", "mine", "dms"), categoriesFor(all, bob).map { it.id })
        assertEquals("nobody moved it: it is at home", "dms", categoryOf(all, bob)?.id)
        assertEquals("fav", categoryOf(all, zebra)?.id)
    }

    @Test fun movingSendsEveryCategoryThatChangesAndNoOther() {
        val changed = withMoved(all, listOf(general), "fav")
        assertEquals(mapOf("fav" to listOf("general", "zebra"), "chans" to listOf("apple")), changed.associate { it.id to it.channelIds })
        assertEquals("one that is in no list only needs the one it goes to", listOf("mine"), withMoved(all, listOf(bob), "mine").map { it.id })
        assertTrue("there already", withMoved(all, listOf(zebra), "fav").isEmpty())
        assertTrue("at home already", withMoved(all, listOf(bob), "dms").isEmpty())
        val several = withMoved(all, listOf(general, bob, apple), "mine")
        assertEquals(listOf("general", "bob", "apple"), several.first { it.id == "mine" }.channelIds)
        assertEquals(emptyList<String>(), several.first { it.id == "chans" }.channelIds)
    }

    @Test fun oneInTwoCategoriesEndsUpInOne() {
        val twice = all.map { if (it.id == "mine") it.copy(channelIds = listOf("zebra")) else it }
        val changed = withMoved(twice, listOf(zebra), "fav")
        assertEquals(mapOf("fav" to listOf("zebra"), "mine" to emptyList()), changed.associate { it.id to it.channelIds })
    }

    @Test fun whatTheAdminsKeepStaysAsItIs() {
        val kept = all + cat("team", "managed", "news")
        val news = Channel(id = "news", teamId = "t", type = "O")
        assertFalse(canMove(kept, news))
        assertNotNull(refusal { withMoved(kept, listOf(news), "mine") })
        assertNotNull(refusal { withMoved(kept, listOf(general), "team") })
        assertNotNull(refusal { withMoved(kept, listOf(bob), "chans") })
        assertNotNull(refusal { withMoved(kept, listOf(general), "gone") })
        assertTrue(keptStay(listOf("a", "K", "b", "c"), listOf("a", "K", "c", "b"), setOf("K")))
        assertFalse(keptStay(listOf("a", "K", "b"), listOf("K", "a", "b"), setOf("K")))
        assertFalse("left out", keptStay(listOf("a", "K"), listOf("a"), setOf("K")))
    }

    @Test fun puttingOneAfterAnother() {
        val ids = listOf("a", "b", "c", "d")
        assertEquals(listOf("c", "a", "b", "d"), placedAfter(ids, "c", null))
        assertEquals(listOf("b", "c", "d", "a"), placedAfter(ids, "a", "d"))
        assertEquals(listOf("a", "c", "b", "d"), placedAfter(ids, "b", "c"))
        assertNull("the one it goes after is gone", placedAfter(ids, "a", "x"))
        assertNull(placedAfter(ids, "x", "a"))
    }

    @Test fun aStepGoesPastWhatIsNotDrawn() {
        val list = listOf(cat("fav", "favorites"), cat("a"), cat("dms", "direct_messages"), cat("b"), cat("team", "managed"), cat("c"))
        val unseen = setOf("fav", "dms")
        assertEquals(listOf("fav", "dms", "b", "a", "team", "c"), stepped(list, "a", up = false, unseen))
        assertEquals(listOf("fav", "b", "a", "dms", "team", "c"), stepped(list, "b", up = true, unseen))
        assertNull("only what isn't drawn is above it", stepped(list, "a", up = true, unseen))
        assertEquals("on the page of all of them every one counts", listOf("a", "fav", "dms", "b", "team", "c"), stepped(list, "a", up = true))
        assertNull("not past the admins' own", stepped(list, "b", up = false, unseen))
        assertNull(stepped(list, "c", up = true, unseen))
        assertNull(stepped(list, "team", up = true))
        assertNull(stepped(list, "c", up = false))
    }

    @Test fun anOrderMadeByHandStartsFromTheOneOnTheScreen() {
        assertEquals(listOf("a", "b", "c"), asShown(listOf("c", "a", "b"), listOf("a", "b", "c")))
        assertEquals("one not on the screen stays behind its neighbour", listOf("a", "hidden", "b"), asShown(listOf("b", "a", "hidden"), listOf("a", "b")))
        assertEquals("one just moved in is first", listOf("new", "a", "b"), asShown(listOf("new", "b", "a"), listOf("a", "b")))
        assertEquals("one gone meanwhile stays gone", listOf("a"), asShown(listOf("a"), listOf("gone", "a")))
    }

    @Test fun theListDrawsAnEmptyCategoryOfOnesOwnAndNoOther() {
        val list = listOf(cat("fav", "favorites"), cat("mine"), cat("chans", "channels", "general", "gone"), cat("dms", "direct_messages", "bob"))
        val sections = sidebarSections(list, held, "t", ::title)
        assertEquals(listOf("mine", "chans"), sections.map { it.category.id })
        assertEquals("the ones in no category are never missing", listOf("general", "apple", "zebra"), sections[1].channels.map { it.id })
        assertEquals(setOf("fav", "dms"), unseenCategories(list, sections))
    }

    @Test fun aCategoryListsInItsOwnOrder() {
        fun order(sorting: String) = sidebarSections(listOf(cat("mine", "custom", "general", "zebra", "apple", "bob", sorting = sorting)), held, "t", ::title).first().channels.map { it.id }
        assertEquals(listOf("general", "zebra", "apple", "bob"), order(""))
        assertEquals(listOf("general", "zebra", "apple", "bob"), order("manual"))
        assertEquals(listOf("apple", "bob", "general", "zebra"), order("alpha"))
        assertEquals(listOf("bob", "zebra", "apple", "general"), order("recent"))
        assertEquals(CategorySorting.Manual, CategorySorting.of("something new"))
    }

    @Test fun directMessagesAreNotOfferedAnOrderByHandTheServerWouldNotKeep() {
        assertEquals(listOf(CategorySorting.Recent, CategorySorting.Alphabetical), cat("dms", "direct_messages").sortings)
        for (type in listOf("custom", "favorites", "channels")) assertEquals(type, CategorySorting.entries.toList(), cat("c", type).sortings)
    }

    @Test fun withoutCategoriesEveryChannelIsListed() {
        val sections = sidebarSections(emptyList(), held, "t", ::title)
        assertEquals(1, sections.size)
        assertEquals(listOf("apple", "general", "zebra"), sections[0].channels.map { it.id })
        assertTrue(sidebarSections(emptyList(), emptyMap(), "t", ::title).isEmpty())
        val stray = sidebarSections(listOf(cat("mine", "custom", "zebra")), held, "t", ::title)
        assertEquals("one the server lists nowhere has a place all the same", listOf("apple", "general"), stray[1].channels.map { it.id })
    }

    @Test fun aDirectMessageIsAFavoriteInAnyTeam() {
        val cats = mapOf("t" to all, "u" to listOf(cat("f2", "favorites", "bob")))
        assertTrue(isFavorite(cats, bob))
        assertTrue(isFavorite(cats, zebra))
        assertFalse(isFavorite(cats, general))
        assertFalse("another team's list says nothing about a channel", isFavorite(mapOf("u" to listOf(cat("f2", "favorites", "general"))), general))
    }

    @Test fun whatCanBeAddedToACategory() {
        val other = Channel(id = "other", teamId = "u", type = "O", displayName = "Other team")
        val gone = Channel(id = "old", teamId = "t", type = "O", displayName = "Old", deleteAt = 5)
        val from = held.values + other + gone
        assertEquals("channels first, by name", listOf("apple", "general", "zebra", "bob", "crew"), addable(all, from, "t", "mine", "", ::title).map { it.id })
        assertEquals("not the one in it", listOf("apple", "general", "bob", "crew"), addable(all, from, "t", "fav", "", ::title).map { it.id })
        assertEquals("a direct message isn't a channel", listOf("zebra"), addable(all, from, "t", "chans", "", ::title).map { it.id })
        assertEquals(listOf("general"), addable(all, from, "t", "mine", " GEN ", ::title).map { it.id })
        assertTrue(addable(all, from, "t", "gone", "", ::title).isEmpty())
    }

    @Test fun aCategorySaysHowMuchIsInIt() {
        assertEquals("Empty", categoryLine(cat("a"), 0))
        assertEquals("1 conversation, A to Z", categoryLine(cat("a", sorting = "alpha"), 1))
        assertEquals("3 conversations, latest first", categoryLine(cat("a", sorting = "recent"), 3))
        assertEquals("2 conversations, kept by your server's admins", categoryLine(cat("a", "managed"), 2))
    }
}
