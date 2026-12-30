package ceo.villa.matty

import ceo.villa.matty.ui.PagesKept
import ceo.villa.matty.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A page is as it was left when the page over it closes, and when Android makes the activity again under the running app. */
class PagesKeptTest {
    private class Held

    @Test fun whatAPageHeldIsThereWhenThePageOverItCloses() {
        val kept = PagesKept()
        val list = Route.Admin
        val stack = mutableListOf<Route>(list)
        val held = kept.of(list).keep("list", null) { Held() }
        assertNotSame("each name holds its own", held, kept.of(list).keep("query", null) { Held() })
        // A person's page over it, then Back.
        kept.keepOnly(stack)
        stack += Route.ManageUser("u-bob")
        stack.removeAt(stack.lastIndex)
        kept.keepOnly(stack)
        assertSame(held, kept.of(list).keep("list", null) { Held() })
    }

    @Test fun aPageOpenedAnewStartsAnew() {
        val kept = PagesKept()
        val held = kept.of(Route.Admin).keep("list", null) { Held() }
        kept.keepOnly(emptyList())
        assertNotSame(held, kept.of(Route.Admin).keep("list", null) { Held() })
    }

    @Test fun twoPagesOfOneKindHoldTheirOwn() {
        val kept = PagesKept()
        val one = Route.Plugin("p", mapOf("people" to "clips"))
        val other = Route.Plugin("p", mapOf("people" to "clips"))
        val held = kept.of(one).keep("list", null) { Held() }
        assertNotSame(held, kept.of(other).keep("list", null) { Held() })
        kept.keepOnly(listOf(one))
        assertSame(held, kept.of(one).keep("list", null) { Held() })
    }

    @Test fun whatWasReadOfOneSessionIsNotShownInAnother() {
        val page = PagesKept.Page()
        val api = Any()
        val read = page.keep("list", api) { Held() }
        assertSame(read, page.keep("list", api) { Held() })
        val later = page.keep("list", Any()) { Held() }
        assertNotSame(read, later)
        assertNotSame("the first is held no longer", read, page.keep("list", api) { Held() })
    }

    // ---- the code, as it must stay ---------------------------------------------------------------

    private val app = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main") }.first { it.isDirectory }
    private fun source(name: String) = File(app, "java/ceo/villa/matty/$name").readText()

    @Test fun aTextSizeChangedInAndroidsSettingsLeavesTheActivityAsItIs() {
        val manifest = File(app, "AndroidManifest.xml").readText()
        val activity = manifest.substring(manifest.indexOf("android:name=\".MainActivity\""), manifest.indexOf("</activity>"))
        val handled = Regex("android:configChanges=\"([^\"]*)\"").find(activity)!!.groupValues[1].split('|')
        for (change in listOf("orientation", "screenSize", "uiMode", "density", "fontScale", "fontWeightAdjustment", "keyboard")) assertTrue(change, change in handled)
        // Another language is not among them: the app's own dates and numbers are made for one, so the activity is made again.
        assertFalse("locale" in handled)
    }

    @Test fun anActivityMadeAgainOpensWhereTheLastOneWas() {
        val root = source("ui/MattyRoot.kt")
        assertTrue("DisposableEffect(nav) { onDispose { if (activity.isChangingConfigurations) PlaceKept.leave(nav.kept()) } }" in root)
        val navigator = source("ui/Navigator.kt")
        assertTrue("init { PlaceKept.take(repo)?.let(::goOnFrom) }" in navigator)
        // Every field of the place goes in and comes out again.
        val out = navigator.substring(navigator.indexOf("private fun goOnFrom("), navigator.indexOf("\n    }\n", navigator.indexOf("private fun goOnFrom(")))
        for (part in listOf("k.channelId", "k.place.tab", "k.place.stack", "k.place.railPages", "k.place.profileUserId", "k.place.panel", "k.peopleSearched", "k.search", "k.pages", "k.buttons")) assertTrue(part, part in out)
        // Kotlin makes the fields in the order they are written in: one made after this would be empty again.
        val taken = navigator.indexOf("init { PlaceKept.take(repo)?.let(::goOnFrom) }")
        for (field in listOf("var searchKept = ", "var pagesKept = ", "var pageButtons = ")) assertTrue(field, navigator.indexOf(field) in 1 until taken)
        // Taken once, and only by the session it was left in.
        assertTrue("kept.also { kept = null }?.takeIf { it.repo === repo }" in source("ui/PagesKept.kt"))
    }

    @Test fun theListsOfPeopleKeepTheirPlaceAndWhatTheyFound() {
        assertTrue("state: LazyListState = ceo.villa.matty.ui.rememberListOnPage()" in source("ui/home/HomeScreen.kt"))
        val pages = source("plugins/villanet/ModerationPages.kt")
        assertTrue("PageRead<T> = rememberOnPage(name, plugin.api) { PageRead() }" in pages)
        for (page in listOf("ModerationAccessUi.kt", "ModerationAccountsUi.kt", "ModerationClipsUi.kt")) assertTrue(page, "var query by rememberQuery(" in source("plugins/villanet/$page"))
        val admin = source("ui/admin/AdminScreens.kt")
        assertTrue("val kept = rememberOnPage(\"found\") { PeopleFound() }" in admin)
        assertEquals("the page is given what it holds", 1, Regex("LocalPageKept provides remember\\(route\\) \\{ nav\\.pagesKept\\.of\\(route\\) \\}").findAll(source("ui/MattyRoot.kt")).count())
    }

    /** Two things of a page under one name would each be given the other's: "Who may watch" reads two lists. */
    @Test fun eachThingAPageHoldsHasANameOfItsOwn() {
        val named = Regex("(?:rememberRead<\\w+>\\(plugin, |rememberOnPage\\(|rememberQuery\\(|rememberListOnPage\\(|rememberGridOnPage\\()\"([^\"]+)\"")
        val names = File(app, "java").walkTopDown().filter { it.extension == "kt" }.flatMap { f -> named.findAll(f.readText()).map { it.groupValues[1] } }.toList()
        assertTrue("$names", names.containsAll(listOf("let in", "everybody", "found", "clips")))
        assertEquals("$names", names.distinct(), names)
        for (own in listOf("list", "query")) assertFalse(own, own in names)
        // A sheet about one announcement never shows what was read of the last one.
        assertTrue("val read = remember(plugin.api) { PageRead<AnnounceHistory>() }" in source("plugins/villanet/AnnounceUi.kt"))
    }
}
