package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.ASKED_MS
import ceo.villa.matty.plugins.villanet.AskedStream
import ceo.villa.matty.plugins.villanet.LockCause
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.lockCauseOf
import ceo.villa.matty.plugins.villanet.lockLines
import ceo.villa.matty.plugins.villanet.stillWanted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Why the panel's lock closed, and what plays once it is open again. */
class PanelLockTest {
    @Test
    fun whyItClosed() {
        assertEquals(LockCause.LetOut, lockCauseOf(VnAccess(access = "letIn"), ownUnlink = true))
        assertEquals(LockCause.OwnUnlink, lockCauseOf(VnAccess(access = "linked"), ownUnlink = true))
        assertEquals(LockCause.Unlinked, lockCauseOf(VnAccess(access = "linked"), ownUnlink = false))
        assertNull("it was never open here", lockCauseOf(VnAccess(access = "locked"), ownUnlink = true))
        assertNull(lockCauseOf(null, ownUnlink = false))
    }

    @Test
    fun whatTheLockSays() {
        val asked = AskedStream("a", "Dave", 0, goOn = false)
        assertEquals(emptyList<String>(), lockLines("Matty", null, null, clip = false))
        assertEquals(listOf("Unlock Matty to watch Dave."), lockLines("Matty", null, asked, clip = false))
        assertEquals(listOf("Unlock Matty to watch this stream."), lockLines("Matty", null, asked.copy(name = " "), clip = false))
        assertEquals(
            listOf("You are no longer let in.", "Unlock Matty to go on watching Dave."),
            lockLines("Matty", LockCause.LetOut, asked.copy(goOn = true), clip = true),
        )
        assertEquals(listOf("You unlinked your stream.", "Unlock Matty to watch this clip."), lockLines("Matty", LockCause.OwnUnlink, null, clip = true))
        // It never says that anybody can be let in without a token, or whom to ask.
        val all = LockCause.entries.flatMap { lockLines("Matty", it, asked, clip = false) }
        assertTrue(all.none { it.contains("ask", ignoreCase = true) && it.contains("admin") })
    }

    @Test
    fun aStreamAskedForLongAgoIsNotStarted() {
        val a = AskedStream("a", "Dave", 1_000, goOn = true)
        assertEquals(a, a.stillWanted(1_000))
        assertEquals(a, a.stillWanted(1_000 + ASKED_MS - 1))
        assertNull(a.stillWanted(1_000 + ASKED_MS))
        assertNull("no clock goes back", a.stillWanted(999))
        assertNull((null as AskedStream?).stillWanted(5))
    }

    // ---- wiring ----

    private fun source(name: String): String {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }
        return File(dir, name).readText()
    }

    private fun part(text: String, from: String, to: String): String {
        val a = text.indexOf(from).also { assertTrue("$from is there", it >= 0) }
        return text.substring(a, text.indexOf(to, a + from.length).also { assertTrue("$to is there", it >= 0) })
    }

    @Test
    fun theStreamIsRememberedBeforeTheLockStopsIt() {
        val took = part(source("VillaNetPlugin.kt"), "private fun took(now: VnAccess) {", "\n    }")
        assertTrue(took.indexOf("watching.accessMoved(before, next)") in 0 until took.indexOf("if (next.access == \"locked\" || !next.configured) stop()"))
        val unlink = part(source("VillaNetPlugin.kt"), "suspend fun unlink(): String? {", "\n    }")
        assertTrue(unlink.indexOf("watching.unlinking(true)") in 0 until unlink.indexOf("changeLink(a)"))
        assertTrue("one that failed explains nothing", "if (it != null) watching.unlinking(false)" in unlink)
    }

    @Test
    fun watchingFromOutsideGoesThroughTheLock() {
        val profile = source("VillaNetProfileUi.kt")
        assertTrue("plugin.watching.watchFrom(host, s, inPanel = false)" in profile)
        assertTrue("nothing plays from a profile without asking whether it may", "plugin.play(" !in profile && "plugin.play(" !in source("StreamSheetUi.kt"))
        val watch = part(source("PlansFeature.kt"), "fun watch(host: PluginHost, handle: String, planId: String?, inPanel: Boolean) {", "\n    }")
        assertTrue(watch.indexOf("plugin.watching.ask(it)") in 0 until watch.indexOf("plugin.play(s.handle)"))
        // The panel plays it once the reader may watch, and never under a refusal.
        val panel = source("VillaNetUi.kt")
        assertTrue("val mayWatch = outdated == null && me?.canWatch == true && me?.configured == true && refused == null" in panel)
        assertTrue("if (mayWatch && asked != null && snap != null && plugin.watching.goOn(host)) tab = 0" in panel)
        assertTrue("DisposableEffect(Unit) { onDispose { plugin.watching.leftFrom(host.repo, PanelPlace(args, tab, openClip, fsRequested)) } }" in panel)
    }

    @Test
    fun accountsAreOnlyShownToAReaderWhoMayWatch() {
        val ui = source("PlayingUi.kt")
        assertTrue("if (access?.canWatch == true) inGameNow(accounts) else emptyMap()" in ui)
        val now = part(ui, "internal fun ProfileNow(", "\n}\n")
        assertTrue("val accounts = held.takeIf { access?.canWatch == true }" in now)
        assertEquals("nothing reads them past that", 1, Regex("\\bheld\\b").findAll(now.substringAfter("plugin.accounts.collectAsState()")).count())
    }
}
