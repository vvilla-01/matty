package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** How the screens use what [PlanLogicTest] holds: read from their source, as a screen can't be drawn here. */
class PlanWiringTest {
    private fun source(name: String): String {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }
        return File(dir, name).readText()
    }

    private fun part(text: String, from: String, to: String): String {
        val a = text.indexOf(from).also { assertTrue("$from is there", it >= 0) }
        return text.substring(a, text.indexOf(to, a + from.length).also { assertTrue("$to is there", it >= 0) })
    }

    @Test
    fun everyListOfPlansKeepsThoseThatHaveStarted() {
        // Up next, the Plans tab and a profile: one rule, the server's three hours.
        assertTrue("val upcoming = plansListed(snap.schedule, now)" in source("VillaNetLiveUi.kt"))
        assertTrue("val plans = plansListed(snap.schedule, now)" in source("VillaNetPlansUi.kt"))
        assertTrue("val plans = plansOf(snap?.schedule.orEmpty(), userId, now)" in source("PlansEditUi.kt"))
    }

    @Test
    fun nothingOfTheServerLeftStaysOpen() {
        val forget = part(source("PlansFeature.kt"), "override fun forget() {", "\n    }")
        listOf("_editing.value = null", "_saying.value = null", "aside.clear()", "closeSheets()", "_onNow.value = OnNowRead()", "titles.clear()").forEach { assertTrue(it, it in forget) }
        val sheets = part(source("PlansFeature.kt"), "private fun closeSheets() {", "\n    }")
        listOf("closeShown()", "_cancelling.value = null", "_sharing.value = null").forEach { assertTrue(it, it in sheets) }
        // Something shared from another app has the screen to itself.
        assertTrue("plans.closeOverlays()" in part(source("VillaNetPlugin.kt"), "override fun closeOverlays() {", "\n    }"))
        // What was typed is put aside for the next time, not dropped.
        val overlays = part(source("PlansFeature.kt"), "fun closeOverlays() {", "\n    }")
        assertTrue(overlays.indexOf("_editing.value?.let(aside::put)") in 0 until overlays.indexOf("_editing.value = null"))
        assertTrue(overlays.indexOf("_saying.value?.let(aside::put)") in 0 until overlays.indexOf("_saying.value = null"))
    }

    @Test
    fun cancellingAsksFirst() {
        val calls = listOf("PlansEditUi.kt", "PlanDetailsUi.kt", "VillaNetPlansUi.kt").associateWith { Regex("""plans\.cancel\(""").findAll(source(it)).count() }
        assertEquals("only the question's own button cancels", mapOf("PlansEditUi.kt" to 1, "PlanDetailsUi.kt" to 0, "VillaNetPlansUi.kt" to 0), calls)
        assertTrue("plugin.plans.cancel(p)" in part(source("PlansEditUi.kt"), "private fun CancelPlanDialog(", "\n}\n"))
    }

    @Test
    fun whatAProfileOverThePanelStartsIsSeen() {
        // The panel is open under the profile already: it turns to its Live tab, and the profile goes.
        val watch = part(source("PlansFeature.kt"), "fun watch(", "\n    }")
        val play = watch.substringAfter("plugin.play(s.handle)")
        assertTrue(play.indexOf("_toLive.tryEmit(Unit)") in 0 until play.indexOf("if (!inPanel) host.openPanel(VILLANET_ID)"))
        assertTrue("plugin.plans.toLive.collect { tab = 0 }" in source("VillaNetUi.kt"))
        assertTrue("plugin.watching.watchFrom(host, s, inPanel = false)" in source("VillaNetProfileUi.kt"))
        assertTrue("plugin.plans.watch(host, s.handle, planId = null, inPanel = inPanel)" in source("WatchFeature.kt"))
        val open = part(source("../../ui/Navigator.kt"), "override fun openPanel(", "\n    }")
        assertTrue(open.indexOf("if (top == Route.Plugin(pluginId, args)) profileUserId = null") in 0 until open.indexOf("openPlugin(pluginId, args)"))
    }

    @Test
    fun picturesOfTitlesComeFromThePluginAlone() {
        val screens = listOf("PlansEditUi.kt", "PlanDetailsUi.kt", "VillaNetPlansUi.kt").joinToString("\n") { source(it) }
        assertEquals("one place draws them", 1, Regex("""AsyncImage\(""").findAll(screens).count())
        assertTrue("plugin.asking?.mediaImageUrl(ref, size)" in screens)
        assertFalse("https://" in screens)
        // A title's own page is opened only once it is known to be one of the plugin's.
        assertEquals(1, Regex("""openUrl\(""").findAll(screens).count())
        assertTrue("d.link?.let { link ->" in screens)
    }

    @Test
    fun aSearchEndsWithTheWordsItWasFor() {
        val fields = part(source("PlansEditUi.kt"), "private fun TitleFields(", "\n}\n")
        assertTrue("LaunchedEffect(kind, query, tries) {" in fields)
        assertTrue("plugin.plans.titles.look(kind, query" in fields)
        // One that failed is asked for again with the same words.
        assertTrue("onAgain = { tries++ }" in fields)
        assertTrue("TextButton(onClick = onAgain) { Text(\"Try again\") }" in part(source("PlansEditUi.kt"), "is TitleLookup.Failed -> {", "\n        }"))
    }

    @Test
    fun whenEverybodyIsFreeStandsOnTopAlsoOfNothingPlanned() {
        val tab = part(source("VillaNetPlansUi.kt"), "internal fun PlansTab(", "\n}\n")
        assertTrue("val freeTimes = freeTimesOffered(access, snap)" in tab)
        assertTrue("if (plans.isEmpty() && !freeTimes) {" in tab)
        val list = tab.substringAfter("LazyVerticalStaggeredGrid(")
        val rows = listOf("item(key = \"free\"", "item(key = \"none\"", "item(key = \"plan\"", "item(key = \"gone\"").map { list.indexOf(it) }
        assertEquals("in this order, whatever is there", rows.sorted(), rows)
        assertTrue("the plan a link names is found under it", "val before = (if (over) 1 else 0) + (if (linked) 1 else 0) + (if (gone) 1 else 0)" in tab)
        assertTrue("only for who may plan", "onPlan = if (linked)" in source("FreeTimesUi.kt"))
    }

    @Test
    fun freeTimesAreReadWhenTheContractSaysSo() {
        val keep = part(source("FreeTimesUi.kt"), "internal fun KeepFreeTimes(", "\n}\n")
        assertTrue("LaunchedEffect(plugin, snap.freeTimes, snap.schedule, answering, zone) { plugin.freeTimes.read() }" in keep)
        // What failed to come, or has passed, is asked for again until it is there, while Matty is on screen; opening Plans reads once.
        val again = part(keep, "LaunchedEffect(plugin, none, passed, owner) {", "\n    }")
        assertTrue("if (none || passed) owner.repeatOnLifecycle(Lifecycle.State.STARTED) {" in again)
        assertTrue(again.indexOf("if (none) delay(READ_AGAIN_MS)") in 0 until again.indexOf("while (true) { plugin.freeTimes.read(); delay(READ_AGAIN_MS) }"))
        // A time being chosen is asked about once it has rested, and the answer to an earlier one is dropped with its question.
        val under = part(source("FreeTimesUi.kt"), "internal fun FreeAtTime(", "\n}\n")
        val asking = part(under, "LaunchedEffect(plugin, at, plan, offered, snap?.freeTimes, snap?.schedule, zone) {", "\n    }")
        assertTrue(asking.indexOf("delay(ASK_AFTER_MS)") in 0 until asking.indexOf("plugin.freeTimes.readAt(at, plan)"))
        assertTrue("private const val ASK_AFTER_MS = 300L" in source("FreeTimesUi.kt"))
        assertTrue("the plan being moved keeps nobody from it", "FreeAtTime(plugin, draft.startsAt, draft.plan?.id, now" in source("PlansEditUi.kt"))
        assertTrue("which the card's own answer doesn't know", "mutableStateOf(if (plan == null) plugin.freeTimes.knownAt(at) else null)" in under)
        assertTrue("in another time zone the days are written anew", "remember(free, me, zone) { dayCells(free, me) }" in source("FreeTimesUi.kt"))
        // Nothing here keeps a plan from being saved.
        assertTrue("TextButton(onClick = { plans.save(draft) }, enabled = !draft.busy)" in source("PlansEditUi.kt"))
        // What was just saved is read at once, and nothing of a server that was left stays.
        val feature = source("FreeTimesFeature.kt")
        assertTrue("if (d.done) read()" in part(feature, "private fun working(", "\n    }"))
        val forget = part(feature, "override fun forget() {", "\n    }")
        listOf("_free.value = null", "_draft.value = null", "_unread.value = null", "shown = asked").forEach { assertTrue(it, it in forget) }
    }

    @Test
    fun theHoursCloseWhereTheyWereOpened() {
        // The panel under their page holds what was open in it, and only that very panel does: one opened anew starts anew.
        assertTrue("TextButton(onClick = { host.openPanel(VILLANET_ID, mapOf(HOURS_ARG to \"1\")) }" in source("FreeTimesUi.kt"))
        assertTrue("val pages = rememberOnPage(\"panel pages\") { PanelPages(tab, boards, last) }" in source("PanelPages.kt"))
        assertTrue("var openClip by rememberOnPage(\"panel clip\")" in source("VillaNetUi.kt"))
        assertTrue("var chosen by rememberOnPage(\"free day\")" in source("FreeTimesUi.kt"))
        val tab = part(source("VillaNetPlansUi.kt"), "internal fun PlansTab(", "\n}\n")
        listOf("val state = rememberGridOnPage(\"plans\")", "var found by rememberOnPage(\"plan found\")").forEach { assertTrue(it, it in tab) }
        // Something changed isn't lost without a word.
        val screen = part(source("HoursUi.kt"), "internal fun HoursScreen(", "\n}\n")
        assertTrue("if (draft?.changed == true) leaving = true else close()" in screen)
        assertTrue("BackHandler { leave() }" in screen)
        assertTrue("others learn whether somebody is free, and it says so", "Others see when you’re free or on holiday and your local time, never your hours." in source("HoursUi.kt"))
    }

    @Test
    fun aPlanFromALinkStaysInSightWhenTheFreeTimesComeInOverIt() {
        val tab = part(source("VillaNetPlansUi.kt"), "internal fun PlansTab(", "\n}\n")
        // Their row is new when they come: a list keeps its place under one, but not under one that grows.
        assertTrue("val over = freeTimes && (free != null || plans.none { it.id == highlight })" in tab)
        assertTrue("if (over) item(key = \"free\"" in tab)
    }

    @Test
    fun removingTheHoursAsksFirst() {
        val screen = part(source("HoursUi.kt"), "internal fun HoursScreen(", "\n}\n")
        assertTrue("HoursForm(draft, dayless, onRemove = { removing = true })" in screen)
        assertEquals("only the question's own button removes them", 1, Regex("removeHours\\(").findAll(source("HoursUi.kt")).count())
        assertTrue("{ removing = false; desk.removeHours(draft) }" in screen.substringAfter("\"Remove your hours?\""))
    }

    @Test
    fun hoursOnNoDaySayWhySaveWaits() {
        val screen = part(source("HoursUi.kt"), "internal fun HoursScreen(", "\n}\n")
        // Over the form and in the place of its note, so that no day moves away under the finger.
        val form = part(source("HoursUi.kt"), "private fun HoursForm(", "\n}\n")
        assertTrue(".alpha(if (dayless) 0f else 1f))" in part(form, "Text(\"Others see", "\n"))
        assertTrue(form.indexOf("\n    }\n") in 0 until form.indexOf("\n    if (dayless) Text(HOURS_DAYS,"))
        assertTrue("PillButton(\"Save\", if (dayless) Modifier.semantics { stateDescription = HOURS_DAYS } else Modifier," in screen)
    }

    @Test
    fun theHoursPageSaysWhatEachButtonIsFor() {
        val page = source("HoursUi.kt")
        listOf("contentDescription = \"Use \$place\"", "\"Remove \$from to \$to\"", "\"Remove \$days\"", "Text(\"–\", color = c.textSecondary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.clearAndSetSemantics {})").forEach { assertTrue(it, it in page) }
        assertTrue("the letter of a day that is off can be read", "Text(day.letter, color = if (on) c.accent else c.textSecondary" in page)
        assertTrue("somebody away has no time zone to choose", "if (!o.away) TextButton(onClick = { picking = PICK_ZONE }" in page)
    }
}
