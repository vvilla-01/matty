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
        listOf("_editing.value = null", "_saying.value = null", "closeSheets()", "_onNow.value = OnNowRead()", "titles.clear()").forEach { assertTrue(it, it in forget) }
        val sheets = part(source("PlansFeature.kt"), "private fun closeSheets() {", "\n    }")
        listOf("closeShown()", "_cancelling.value = null", "_sharing.value = null").forEach { assertTrue(it, it in sheets) }
        // Something shared from another app has the screen to itself.
        assertTrue("plans.closeOverlays()" in part(source("VillaNetPlugin.kt"), "override fun closeOverlays() {", "\n    }"))
    }

    @Test
    fun cancellingAsksFirst() {
        val calls = listOf("PlansEditUi.kt", "PlanDetailsUi.kt", "VillaNetPlansUi.kt").associateWith { Regex("""plans\.cancel\(""").findAll(source(it)).count() }
        assertEquals("only the question's own button cancels", mapOf("PlansEditUi.kt" to 1, "PlanDetailsUi.kt" to 0, "VillaNetPlansUi.kt" to 0), calls)
        assertTrue("plugin.plans.cancel(p)" in part(source("PlansEditUi.kt"), "private fun CancelPlanDialog(", "\n}\n"))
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
        assertTrue("LaunchedEffect(kind, query) {" in fields)
        assertTrue("plugin.plans.titles.look(kind, query" in fields)
    }
}
