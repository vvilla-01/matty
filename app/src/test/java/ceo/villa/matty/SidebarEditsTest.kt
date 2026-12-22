package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.repo.CategorySorting
import ceo.villa.matty.data.repo.isFavorite
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Changes to the categories, against a server that keeps them as Mattermost does. */
class SidebarEditsTest {
    private val cats = FakeCategories("u-me", "t").apply {
        add("fav", "favorites", "Favorites", listOf("zebra"))
        add("work", "custom", "Work", listOf("plans"), mapOf("color" to JsonPrimitive("teal"), "muted" to JsonPrimitive(true)))
        add("chans", "channels", "Channels", listOf("general", "apple"))
        add("dms", "direct_messages", "Direct Messages")
    }
    private val second = FakeCategories("u-me", "t2").apply {
        add("fav2", "favorites", "Favorites")
        add("chans2", "channels", "Channels")
        add("dms2", "direct_messages", "Direct Messages")
    }
    private var refusePuts = false
    private val server = FakeMattermost { a ->
        if (refusePuts && a.method == "PUT") refused(500, "Try later") else cats.answer(a) ?: second.answer(a)
    }
    private val edits = server.repo.sidebar
    private val general = Channel(id = "general", teamId = "t", type = "O")
    private val bob = Channel(id = "bob", type = "D", name = "u-me__u-bob")

    @After fun stop() = server.close()

    private fun shown(team: String = "t") = server.repo.categories.value[team].orEmpty()
    private fun refusal(block: suspend () -> Unit): String? = runBlocking { try { block(); null } catch (e: Exception) { (e as ServerError).serverMessage } }

    @Test fun aNewCategoryIsMadeAndShown() = runBlocking {
        val made = edits.create("t", "  Games ")
        assertEquals("Games", made.displayName)
        assertEquals(listOf("fav", made.id, "work", "chans", "dms"), shown().map { it.id })
        assertNotNull("the same name twice", refusal { edits.create("t", "games") })
        assertEquals(1, server.writes().size)
    }

    @Test fun aRenameKeepsEverythingElse() = runBlocking {
        edits.rename("t", "work", "Projects")
        assertEquals("Projects", cats.field("work", "display_name"))
        assertEquals("teal", cats.field("work", "color"))
        assertEquals("true", cats.field("work", "muted"))
        assertEquals(listOf("plans"), cats.channels("work"))
        assertNotNull("not the server's own", refusal { edits.rename("t", "fav", "Best") })
        assertNotNull(refusal { edits.rename("t", "work", "channels") })
    }

    @Test fun nothingAnotherClientChangedIsLost() = runBlocking {
        edits.refresh("t")
        // The web app moves a channel after Matty last read the list.
        cats.docs["work"] = kotlinx.serialization.json.JsonObject(cats.docs.getValue("work") + ("channel_ids" to kotlinx.serialization.json.JsonArray(listOf("plans", "budget").map(::JsonPrimitive))))
        edits.sort("t", "work", CategorySorting.Alphabetical)
        assertEquals("alpha", cats.field("work", "sorting"))
        assertEquals(listOf("plans", "budget"), cats.channels("work"))
        assertEquals(listOf("plans", "budget"), shown().first { it.id == "work" }.channelIds)
    }

    @Test fun movingTakesItOutOfWhereItWasInOneCall() = runBlocking {
        edits.move("t", listOf(general), "work")
        assertEquals(listOf("general", "plans"), cats.channels("work"))
        assertEquals(listOf("apple"), cats.channels("chans"))
        assertEquals(1, server.writes().size)
        edits.move("t", listOf(general), "work")
        assertEquals("nothing to do, nothing sent", 1, server.writes().size)
        assertNotNull(refusal { edits.move("t", listOf(general), "dms") })
    }

    @Test fun theOrderIsSentWhole() = runBlocking {
        edits.place("t", "chans", null)
        assertEquals(listOf("chans", "fav", "work", "dms"), cats.order)
        // Past the direct messages, which a team's list doesn't draw.
        edits.place("t", "dms", "chans")
        edits.step("t", "chans", up = false, unseen = setOf("dms"))
        assertEquals(listOf("dms", "fav", "chans", "work"), cats.order)
        assertEquals(cats.order, shown().map { it.id })
        assertNotNull(refusal { edits.place("t", "work", "gone") })
    }

    @Test fun nothingGoesPastWhatTheAdminsKeep() = runBlocking {
        cats.add("team", "managed", "Company", listOf("news"))
        assertNotNull(refusal { edits.place("t", "work", "team") })
        assertNotNull(refusal { edits.place("t", "team", null) })
        assertNotNull(refusal { edits.sort("t", "team", CategorySorting.Recent) })
        assertNotNull(refusal { edits.delete("t", "team") })
        assertTrue(server.writes().isEmpty())
    }

    @Test fun arrangingKeepsTheOrderMadeByHand() = runBlocking {
        cats.docs["chans"] = kotlinx.serialization.json.JsonObject(cats.docs.getValue("chans") + ("sorting" to JsonPrimitive("alpha")))
        // On the screen from A to Z: apple, general.
        edits.arrange("t", "chans", listOf("apple", "general"), "general", null)
        assertEquals(listOf("general", "apple"), cats.channels("chans"))
        assertEquals("manual", cats.field("chans", "sorting"))
        edits.arrange("t", "chans", listOf("general", "apple"), "general", "apple")
        assertEquals(listOf("apple", "general"), cats.channels("chans"))
        assertNotNull(refusal { edits.arrange("t", "chans", listOf("apple", "general"), "gone", null) })
    }

    @Test fun aDeletedCategoryGivesItsConversationsBack() = runBlocking {
        edits.delete("t", "work")
        assertEquals(listOf("fav", "chans", "dms"), shown().map { it.id })
        assertTrue("plans" in shown().first { it.id == "chans" }.channelIds)
        assertNotNull(refusal { edits.delete("t", "chans") })
        assertEquals("That category is gone.", refusal { edits.rename("t", "work", "Again") })
    }

    @Test fun aDirectMessageIsAFavoriteInEveryTeamOrInNone() = runBlocking {
        server.repo.teams.value = listOf(Team("t"), Team("t2"))
        edits.setFavorite(bob, true)
        assertEquals(listOf("bob", "zebra"), cats.channels("fav"))
        assertEquals(listOf("bob"), second.channels("fav2"))
        assertTrue(isFavorite(server.repo.categories.value, bob))
        edits.setFavorite(bob, false)
        assertEquals(listOf("zebra"), cats.channels("fav"))
        assertEquals(emptyList<String>(), second.channels("fav2"))
        assertFalse(isFavorite(server.repo.categories.value, bob))
    }

    @Test fun aChannelIsAFavoriteInItsOwnTeam() = runBlocking {
        server.repo.teams.value = listOf(Team("t"), Team("t2"))
        edits.setFavorite(general, true)
        assertEquals(listOf("general", "zebra"), cats.channels("fav"))
        assertTrue(server.asked.none { "/t2/" in it.path })
        edits.setFavorite(general, false)
        assertEquals(listOf("general", "apple"), cats.channels("chans"))
    }

    @Test fun aFoldIsKeptOnTheServer() = runBlocking {
        edits.refresh("t")
        edits.fold("t", "work", true)
        assertTrue(waitFor { cats.field("work", "collapsed") == "true" && edits.folds.value.isEmpty() })
        assertTrue(shown().first { it.id == "work" }.collapsed)
        assertEquals("teal", cats.field("work", "color"))
    }

    @Test fun aFoldHoldsHereWhenTheServerCannotTakeIt() = runBlocking {
        edits.refresh("t")
        server.offline = true
        edits.fold("t", "work", true)
        assertEquals(true, edits.folds.value["work"])
        server.offline = false
        // Opened again: that is what the server has already, so nothing more is held here.
        edits.fold("t", "work", false)
        assertTrue(waitFor { edits.folds.value.isEmpty() })
        assertEquals("false", cats.field("work", "collapsed"))
    }

    @Test fun aFoldMadeOfflineIsSentWhenTheServerIsBack() = runBlocking {
        edits.refresh("t")
        server.offline = true
        edits.fold("t", "work", true)
        assertTrue(runCatching { edits.refresh("t") }.isFailure)
        assertEquals(true, edits.folds.value["work"])
        server.offline = false
        // The list is read again after every reconnection, and with every event about it.
        repeat(200) { if (edits.folds.value.isNotEmpty()) { edits.refresh("t"); kotlinx.coroutines.delay(10) } }
        assertTrue(edits.folds.value.isEmpty())
        assertEquals("true", cats.field("work", "collapsed"))
    }

    /** A proxy in front of the server may let nothing through but questions: each fold is tried, not one after the other for ever. */
    @Test fun foldsTheServerRefusesAreNotSentOverAndOver() = runBlocking {
        edits.refresh("t")
        refusePuts = true
        edits.fold("t", "work", true)
        edits.fold("t", "chans", true)
        assertTrue(waitFor { server.writes().size >= 2 })
        kotlinx.coroutines.delay(300)
        assertTrue("${server.writes().size} tries", server.writes().size <= 3)
        assertEquals("both hold here", setOf("work", "chans"), edits.folds.value.keys)
        refusePuts = false
        edits.refresh("t")
        assertTrue("and go with the next reading", waitFor { edits.folds.value.isEmpty() })
        assertEquals("true", cats.field("work", "collapsed"))
        assertEquals("true", cats.field("chans", "collapsed"))
    }

    @Test fun aCategoryTheAdminsKeepFoldsOnThisPhoneOnly() = runBlocking {
        cats.add("team", "managed", "Company", listOf("news"))
        edits.refresh("t")
        edits.fold("t", "team", true)
        assertTrue(waitFor { server.asked.count { it.method == "GET" } >= 2 })
        assertEquals(true, edits.folds.value["team"])
        assertTrue(server.writes().isEmpty())
    }

    @Test fun aRefusalIsTheServersOwnSentenceAndChangesNothing() = runBlocking {
        refusePuts = true
        assertEquals("Try later", refusal { edits.rename("t", "work", "Projects") })
        assertEquals("Work", shown().first { it.id == "work" }.displayName)
    }

    @Test fun anAnswerAskedForEarlierNeverReplacesALaterOne() = runBlocking {
        val early = edits.read("t")
        edits.rename("t", "work", "Projects")
        edits.show("t", early)
        assertEquals("Projects", shown().first { it.id == "work" }.displayName)
    }

    @Test fun aTeamWhoseCategoriesDoNotComeIsAPlainListAndKeepsWhatItHad() = runBlocking {
        edits.show("t", null)
        assertEquals(emptyList<Any>(), server.repo.categories.value["t"])
        edits.refresh("t")
        edits.show("t", null)
        assertEquals(4, shown().size)
        assertNull(server.repo.categories.value["nobody's"])
    }

    @Test fun aServerWithoutCategoriesSaysSo() {
        assertEquals("This server doesn't offer categories.", refusal { edits.create("t3", "Games") })
    }

    @Test fun aChangeInAnotherClientShowsHere() = runBlocking {
        edits.refresh("t")
        cats.add("new", "custom", "Made on the desktop")
        for (event in listOf("sidebar_category_created", "sidebar_category_updated", "sidebar_category_deleted", "sidebar_category_order_updated")) {
            cats.docs["new"] = kotlinx.serialization.json.JsonObject(cats.docs.getValue("new") + ("display_name" to JsonPrimitive(event)))
            server.repo.handle(WsEvent(event, buildJsonObject {}, buildJsonObject { put("team_id", "t"); put("user_id", "u-me") }, 1))
            assertTrue(event, waitFor { shown().any { it.displayName == event } })
        }
    }

    /** A favorite made through the preferences changes every team's list at once, and the event names none of them. */
    @Test fun aChangeInNoTeamInParticularIsReadInAllOfThem() = runBlocking {
        server.repo.teams.value = listOf(Team("t"), Team("t2"))
        edits.refresh("t"); edits.refresh("t2")
        cats.docs["fav"] = kotlinx.serialization.json.JsonObject(cats.docs.getValue("fav") + ("channel_ids" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("bob")))))
        second.docs["fav2"] = kotlinx.serialization.json.JsonObject(second.docs.getValue("fav2") + ("channel_ids" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("bob")))))
        // The direct messages are open: no team is.
        assertNull(server.repo.currentTeamId.value)
        server.repo.handle(WsEvent("sidebar_category_updated", buildJsonObject {}, buildJsonObject { put("team_id", ""); put("user_id", "u-me") }, 1))
        assertTrue(waitFor { shown("t").first { it.id == "fav" }.channelIds == listOf("bob") && shown("t2").first { it.id == "fav2" }.channelIds == listOf("bob") })
    }

    private suspend fun waitFor(what: () -> Boolean): Boolean {
        repeat(200) { if (what()) return true; kotlinx.coroutines.delay(10) }
        return what()
    }
}
