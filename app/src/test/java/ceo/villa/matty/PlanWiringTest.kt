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
        listOf("_free.value = null", "_draft.value = null", "_unread.value = null", "_mine.value = null", "_thanked.value = false", "shown = asked").forEach { assertTrue(it, it in forget) }
    }

    @Test
    fun theFreeTimesCloseWhereTheyWereOpened() {
        // The panel under their page holds what was open in it, and only that very panel does: one opened anew starts anew.
        assertTrue("val open = { host.openPanel(VILLANET_ID, mapOf(HOURS_ARG to \"1\")) }" in source("FreeTimesUi.kt"))
        assertTrue("val pages = rememberOnPage(\"panel pages\") { PanelPages(tab, boards, last) }" in source("PanelPages.kt"))
        assertTrue("var openClip by rememberOnPage(\"panel clip\")" in source("VillaNetUi.kt"))
        assertTrue("var chosen by rememberOnPage(\"free day\")" in source("FreeTimesUi.kt"))
        val tab = part(source("VillaNetPlansUi.kt"), "internal fun PlansTab(", "\n}\n")
        listOf("val state = rememberGridOnPage(\"plans\")", "var found by rememberOnPage(\"plan found\")").forEach { assertTrue(it, it in tab) }
        // Something changed isn't lost without a word.
        val screen = part(source("HoursUi.kt"), "internal fun HoursScreen(", "\n}\n")
        assertTrue("if (draft?.changed == true) leaving = true else close()" in screen)
        assertTrue("BackHandler { leave() }" in screen)
        assertTrue("others learn whether somebody is free, and it says so", "Others only see that you added these, whether you’re free or on holiday at a time, and your local time." in source("HoursUi.kt"))
    }

    @Test
    fun aPlanFromALinkStaysInSightWhenTheFreeTimesComeInOverIt() {
        val tab = part(source("VillaNetPlansUi.kt"), "internal fun PlansTab(", "\n}\n")
        // Their row is new when they come: a list keeps its place under one, but not under one that grows.
        assertTrue("val over = freeTimes && (free != null || plans.none { it.id == highlight })" in tab)
        assertTrue("if (over) item(key = \"free\"" in tab)
    }

    @Test
    fun whoIsNotCountedGetsOneBigButtonAndIsToldOnceTheyAre() {
        val card = part(source("FreeTimesUi.kt"), "internal fun FreeTimesCard(", "\n}\n")
        assertTrue("PillButton(\"Add your free times\", Modifier.widthIn(max = 400.dp).fillMaxWidth(), primary = true, textLines = 2, onClick = open)" in card)
        assertTrue("and a quiet one afterwards", "-> TextButton(onClick = open, contentPadding = room) { Text(\"Your free times\"" in card && "if (counted && !under) yours(" in card)
        // The answer that is shown may be older than what was just saved.
        assertTrue("val counted = mine ?: f.people.any { it.userId == me }" in card)
        val feature = source("FreeTimesFeature.kt")
        assertTrue("until one asked for after it is in", "if (turn > before) _mine.value = null" in part(feature, "suspend fun read() {", "\n    }"))
        // Once, after the first time, and not again when Plans is come back to.
        assertTrue("_thanked.value = what == HoursDraft.SAVING && !d.saved.set" in feature)
        assertTrue("Text(\"Saved. You’re counted now.\"" in card.substringAfter("else if (thanked) Row("))
        val tab = part(source("VillaNetPlansUi.kt"), "internal fun PlansTab(", "\n}\n")
        assertTrue("DisposableEffect(plugin) { onDispose { plugin.freeTimes.thanksSaid() } }" in tab)
    }

    @Test
    fun whatTheDaysLookLikeIsSaidUnderThem() {
        val key = part(source("FreeTimesUi.kt"), "private fun DaysKey(", "\n}\n")
        assertTrue("DayLook.Everyone to \"Everyone’s free\", DayLook.Most to \"Some can’t\"" in key)
        val day = part(source("FreeTimesUi.kt"), "private fun Day(", "\n}\n")
        // Drawn with the very colours, and one that some can't make is never filled, or it would say the opposite.
        listOf(key, day).forEach { assertTrue("dayGround(" in it && "dayRim(" in it) }
        assertTrue("val filled = chosen && cell.look != DayLook.Most" in day)
    }

    @Test
    fun removingTheFreeTimesAsksFirst() {
        val screen = part(source("HoursUi.kt"), "internal fun HoursScreen(", "\n}\n")
        assertTrue("HoursForm(draft, Modifier.weight(1f).verticalScroll(scroll), onRemove = { removing = true })" in screen)
        assertEquals("only the question's own button removes them", 1, Regex("removeHours\\(").findAll(source("HoursUi.kt")).count())
        assertTrue("{ removing = false; desk.removeHours(draft) }" in screen.substringAfter("\"Remove your free times?\""))
    }

    @Test
    fun saveStaysInSightAndSaysWhatItWaitsFor() {
        val screen = part(source("HoursUi.kt"), "internal fun HoursScreen(", "\n}\n")
        assertTrue("under the page that scrolls, not in it", screen.indexOf("HoursForm(") in 0 until screen.indexOf("SaveBar(draft, over = scroll.canScrollForward) { desk.saveHours(draft) }"))
        assertTrue("and over the keyboard", ".imePadding()" in screen)
        val bar = part(source("HoursUi.kt"), "private fun SaveBar(", "\n}\n")
        assertTrue(".navigationBarsPadding()" in bar)
        assertTrue("BottomChrome.barSpace" in bar)
        // Beside it, so that no day moves away under the finger, and with it for who only hears it.
        assertTrue(bar.indexOf("Row(") in 0 until bar.indexOf("if (needs != null) Text(needs,"))
        assertTrue("Modifier.semantics { stateDescription = needs }" in bar)
        assertTrue("enabled = draft.savable" in bar)
    }

    @Test
    fun aPartOfTheWeekIsATickWithItsDayAndItsNamesArePressedForAllOfThem() {
        val week = source("FreeWeekUi.kt")
        val part = part(week, "private fun Part(", "\n}\n")
        assertTrue("triStateToggleable(" in part)
        assertTrue("role = Role.Checkbox" in part)
        assertTrue("partly is neither on nor off", "ToggleableState.Indeterminate" in part)
        val name = part(week, "private fun PressName(", "\n}\n")
        assertTrue("role = Role.Button" in name)
        listOf("\"All of ", "\"Every ").forEach { assertTrue(it, it in week) }
        // 48dp to press, however small its words are.
        assertTrue("48.dp" in week)
    }

    @Test
    fun theFreeTimesPageSaysWhatEachButtonIsFor() {
        val page = source("HoursUi.kt")
        listOf("contentDescription = \"Change the time zone\"", "contentDescription = \"Free from \$from\"", "contentDescription = \"Free to \$to\"", "\"Remove \$from to \$to\"", "\"Remove \$days\"", "Text(\"to\", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.clearAndSetSemantics {})").forEach { assertTrue(it, it in page) }
        assertTrue("a day is called by its whole name", "contentDescription = day.name" in page)
        assertTrue("the name of a day that is off can be read", "color = if (chosen) c.onAccent else c.text" in page)
        assertTrue("which of the two times is asked for", "title = if (picking == PICK_FROM) \"Free from\" else \"Free to\"" in page)
        assertTrue("\"Free all day\" is whole in a large text size, which a width in sp doesn't grow with", "labelLarge.fontSize.toDp() * 15" in page && Regex("\\d+\\.sp\\.toDp\\(\\)").findAll(page).none())
        assertTrue("somebody away has no time zone to choose", "if (!o.away) TextButton(onClick = { picking = PICK_ZONE }" in page)
    }

    @Test
    fun nobodyIsAskedForWorkHours() {
        // People typed the times they are free into a page that asked when they work. It says neither word any more.
        val said = Regex("\"[^\"\n]*\"")
        for (file in listOf("HoursUi.kt", "FreeWeekUi.kt", "HoursLogic.kt", "FreeTimesUi.kt", "FreeTimesLogic.kt", "FreeTimesFeature.kt")) {
            val words = source(file).lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/**") }
                .flatMap { said.findAll(it).map { m -> m.value.lowercase() } }
            listOf("work hours", "your hours", "working", "busy").forEach { old -> assertEquals("$file: $old", emptyList<String>(), words.filter { old in it }) }
        }
    }
}
