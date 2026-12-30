package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.HelpRun
import ceo.villa.matty.plugins.villanet.MINIMUM_UNTYPED
import ceo.villa.matty.plugins.villanet.MinimumChoice
import ceo.villa.matty.plugins.villanet.SETTINGS_CONFLICT
import ceo.villa.matty.plugins.villanet.SETTINGS_NEEDED
import ceo.villa.matty.plugins.villanet.SETTINGS_SAME
import ceo.villa.matty.plugins.villanet.SETTINGS_UNREADABLE
import ceo.villa.matty.plugins.villanet.SettingField
import ceo.villa.matty.plugins.villanet.SettingKind
import ceo.villa.matty.plugins.villanet.SettingsEditing
import ceo.villa.matty.plugins.villanet.SettingsPort
import ceo.villa.matty.plugins.villanet.SettingsRead
import ceo.villa.matty.plugins.villanet.TEST_UNREADABLE
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnSettingOption
import ceo.villa.matty.plugins.villanet.VnSettingsForm
import ceo.villa.matty.plugins.villanet.VnSettingsSaved
import ceo.villa.matty.plugins.villanet.VnSettingsTested
import ceo.villa.matty.plugins.villanet.SignInService
import ceo.villa.matty.plugins.villanet.adminPlaceOf
import ceo.villa.matty.plugins.villanet.drafted
import ceo.villa.matty.plugins.villanet.helpRuns
import ceo.villa.matty.plugins.villanet.minimumOf
import ceo.villa.matty.plugins.villanet.minimumValue
import ceo.villa.matty.plugins.villanet.movedWords
import ceo.villa.matty.plugins.villanet.oneLineTyped
import ceo.villa.matty.plugins.villanet.plainHelp
import ceo.villa.matty.plugins.villanet.rebased
import ceo.villa.matty.plugins.villanet.saveSettings
import ceo.villa.matty.plugins.villanet.saveWords
import ceo.villa.matty.plugins.villanet.settingsSavedWords
import ceo.villa.matty.plugins.villanet.sectionRows
import ceo.villa.matty.plugins.villanet.settingProblem
import ceo.villa.matty.plugins.villanet.settingsBody
import ceo.villa.matty.plugins.villanet.settingsForm
import ceo.villa.matty.plugins.villanet.settingsOffered
import ceo.villa.matty.plugins.villanet.settingsReadOf
import ceo.villa.matty.plugins.villanet.testBody
import ceo.villa.matty.plugins.villanet.testSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** The plugin's settings, changed from Matty: what is shown, what is kept while it is typed, what is sent, and what never is. */
class PluginSettingsTest {
    private fun fixture(name: String) = checkNotNull(javaClass.getResourceAsStream("/villanet/$name")).bufferedReader().use { it.readText() }
    private fun form(json: String): VnSettingsForm = MattermostJson.decodeFromString(VnSettingsForm.serializer(), json)
    private val sent = form(fixture("admin-settings-form.json"))
    private val read: SettingsRead = checkNotNull(settingsReadOf(sent))
    private fun field(key: String): SettingField = checkNotNull(read.field(key))

    /** One section holding [settings], each as the server writes one. */
    private fun small(revision: String, vararg settings: String) =
        form("""{"revision":"$revision","sections":[{"key":"s","title":"Some","settings":[${settings.joinToString(",")}]}]}""")

    private val number = { v: Int -> """{"key":"N","name":"Every","type":"number","value":$v}""" }
    private val text = { v: String -> """{"key":"T","name":"Address","type":"text","value":"$v"}""" }
    private val secret = { set: Boolean -> """{"key":"P","name":"Password","type":"text","secret":true${if (set) ""","set":true""" else ""}}""" }
    private val tryOut = """{"key":"Try","name":"Test these","type":"test","help":"Sends one.","route":"/admin/some/test"}"""

    // ---- reading the form --------------------------------------------------------------------------

    @Test
    fun theFormIsReadAsTheServerDescribesIt() {
        assertEquals(listOf("origin", "access", "appcheck", "ntfy"), read.sections.map { it.key })
        assertEquals(SettingKind.Text, field("BroadcastBoxURL").kind)
        assertEquals("http://192.168.1.20:8080", field("BroadcastBoxURL").value)
        assertEquals(SettingKind.Number to "10", field("PollIntervalSeconds").let { it.kind to it.value })
        assertEquals(SettingKind.Switch to "false", field("LetEverybodyIn").let { it.kind to it.value })
        assertEquals(SettingKind.Choice to "report", field("AppCheck").let { it.kind to it.value })
        assertEquals(3, field("AppCheck").options.size)
        assertEquals(SettingKind.LongText, field("AppCheckComputers").kind)
        assertEquals(SettingKind.Minimum, field("MinimumAppVersion").kind)
        assertEquals(listOf("Results"), read.section("appcheck")?.console)
        assertEquals(SettingKind.Test to "/admin/ntfy/test", field("NtfyTest").let { it.kind to it.route })
        val password = field("BasicAuthPassword")
        assertTrue(password.secret && password.saved)
        assertEquals("", password.value)
    }

    @Test
    fun whatThisAppCannotShowIsNamedAsBeingInTheConsole() {
        val r = settingsReadOf(small("r",
            """{"key":"A","name":"A colour","type":"colour","value":"#fff"}""",
            """{"key":"B","name":"A number that is text","type":"number","value":"5"}""",
            """{"key":"C","name":"A switch that is text","type":"bool","value":"true"}""",
            """{"key":"D","name":"Nothing","type":"text"}""",
            """{"key":"","name":"No key","type":"text","value":""}""",
            """{"key":"E","name":"Half","type":"number","value":1.5}""",
            text("x"),
        ))!!
        assertEquals(listOf("T"), r.sections.single().fields.map { it.key })
        assertEquals(listOf("A colour", "A number that is text", "A switch that is text", "Nothing", "No key", "Half"), r.sections.single().console)
        assertNull("no revision is no form", settingsReadOf(form("{}")))
        // Whatever a server sent with a secret is not taken.
        val leaked = settingsReadOf(small("r", """{"key":"P","name":"Password","type":"text","secret":true,"set":true,"value":"hunter2"}"""))!!
        assertEquals("", leaked.field("P")!!.value)
        assertFalse(leaked.toString().contains("hunter2"))
    }

    /** The route comes from the server: nothing but one of the plugin's own for admins is ever asked. */
    @Test
    fun aTestGoesOnlyToARouteOfThePlugin() {
        fun of(route: String) = settingsReadOf(small("r", """{"key":"Try","name":"Test these","type":"test","route":"$route"}"""))!!.sections.single()
        assertEquals("/admin/some/test", of("/admin/some/test").fields.single().route)
        for (odd in listOf("", "/admin", "/admin/", "/me/link", "admin/some/test", "/admin/../me/link", "/admin/%2e%2e/me", "/admin/some/test?x=1", "/admin//test", "https://elsewhere.example/admin/test")) {
            assertEquals(odd, 0, of(odd).fields.size)
            assertEquals(odd, listOf("Test these"), of(odd).console)
        }
    }

    @Test
    fun thePageIsForAPluginThatHasTheForm() {
        assertTrue(settingsOffered("4.10.0") && settingsOffered("4.11.0"))
        assertFalse(settingsOffered("4.9.0") || settingsOffered(""))
    }

    // ---- changing ----------------------------------------------------------------------------------

    @Test
    fun aChangeBackToWhatTheServerHasIsNoChange() {
        val n = field("PollIntervalSeconds")
        val once = drafted(emptyMap(), n, "15")
        assertEquals(mapOf(n.key to "15"), once)
        assertEquals(emptyMap<String, String>(), drafted(once, n, "10"))
        val on = field("LetEverybodyIn")
        assertEquals(emptyMap<String, String>(), drafted(drafted(emptyMap(), on, "true"), on, "false"))
        // An emptied password leaves the saved one alone.
        val p = field("BasicAuthPassword")
        assertEquals(emptyMap<String, String>(), drafted(drafted(emptyMap(), p, "new"), p, ""))
        assertEquals("nor do spaces alone replace it", emptyMap<String, String>(), drafted(emptyMap(), p, "  "))
        assertEquals(mapOf(p.key to " new"), drafted(emptyMap(), p, " new"))
    }

    @Test
    fun aPastedLineBreakNeverGoesIntoAOneLineSetting() {
        assertEquals("http://a", oneLineTyped("http://a\n", secret = false))
        assertEquals("a b", oneLineTyped("a\r\nb", secret = false))
        assertEquals("tok-1234", oneLineTyped("\ntok-\n1234\n", secret = true))
        val many = field("AppCheckComputers")
        assertEquals("AA\nBB", drafted(emptyMap(), many, "AA\nBB")[many.key])
    }

    @Test
    fun whatCannotBeSentIsSaidUnderTheSetting() {
        val n = field("PollIntervalSeconds")
        for (wrong in listOf("", "1.5", "ten", "1 0", "99999999999")) assertEquals(wrong, "Enter a whole number.", settingProblem(n, wrong))
        for (right in listOf("0", "15", "-1", " 7 ")) assertNull(right, settingProblem(n, right))
        val m = field("MinimumAppVersion")
        for (wrong in listOf(MINIMUM_UNTYPED, "0.1", "v0.1.41", "0.1.41.2")) assertEquals(wrong, "Enter a version such as 0.1.41.", settingProblem(m, wrong))
        for (right in listOf("", "latest", "LATEST", "0.1.41")) assertNull(right, settingProblem(m, right))
        val long = field("AppCheckComputers")
        assertNull(settingProblem(long, "x".repeat(64 * 1024)))
        assertEquals("This is longer than 64 KB.", settingProblem(long, "x".repeat(64 * 1024 + 1)))
        // Counted in bytes, as the server counts.
        assertEquals("This is longer than 64 KB.", settingProblem(long, "é".repeat(33 * 1024)))
    }

    @Test
    fun aVersionChosenAndNotTypedIsNeverNoMinimum() {
        assertEquals(MinimumChoice.None, minimumOf(""))
        assertEquals(MinimumChoice.Latest, minimumOf(" Latest "))
        assertEquals(MinimumChoice.Version, minimumOf("0.1.41"))
        val chosen = minimumValue(MinimumChoice.Version, now = "latest")
        assertEquals(MinimumChoice.Version, minimumOf(chosen))
        assertNotNull(settingProblem(field("MinimumAppVersion"), chosen))
        // Choosing it again keeps what was typed.
        assertEquals("0.1.41", minimumValue(MinimumChoice.Version, now = "0.1.41"))
        // And coming back to it brings the server's, where it has one.
        assertEquals("0.1.40", minimumValue(MinimumChoice.Version, now = "", saved = "0.1.40"))
        assertEquals("0.1.41", minimumValue(MinimumChoice.Version, now = "0.1.41", saved = "0.1.40"))
        assertEquals(chosen, minimumValue(MinimumChoice.Version, now = "", saved = "latest"))
        assertEquals("", minimumValue(MinimumChoice.None, now = "0.1.41"))
        assertEquals("latest", minimumValue(MinimumChoice.Latest, now = ""))
    }

    @Test
    fun aSaveSendsOnlyWhatChangedEachAsItsKind() {
        val drafts = mapOf(
            "PollIntervalSeconds" to " 15", "LetEverybodyIn" to "true", "BasicAuthPassword" to "", "AppCheck" to "off", "MinimumAppVersion" to " 0.1.41 ",
            "GoneMeanwhile" to "x",
        )
        assertEquals(
            """{"revision":"0123456789abcdef0123456789abcdef","changes":{"PollIntervalSeconds":15,"LetEverybodyIn":true,"BasicAuthPassword":"","AppCheck":"off","MinimumAppVersion":"0.1.41"},"confirm":false}""",
            settingsBody(read, drafts, confirm = false).toString(),
        )
        assertTrue(settingsBody(read, mapOf("AppCheck" to "off"), confirm = true).toString().endsWith(""""confirm":true}"""))
    }

    @Test
    fun aTestSendsWhatIsUnsavedInItsOwnSection() {
        val r = settingsReadOf(form("""{"revision":"r","sections":[
            {"key":"s","title":"S","settings":[${number(10)},${text("x")},${secret(true)},{"key":"B","name":"On","type":"bool","value":false},$tryOut]},
            {"key":"t","title":"T","settings":[{"key":"O","name":"Other","type":"text","value":""}]}]}"""))!!
        assertEquals("""{"changes":{}}""", testBody(r, r.section("s")!!, emptyMap()).toString())
        assertEquals(
            """{"changes":{"N":15,"T":"y","P":"typed","B":true}}""",
            testBody(r, r.section("s")!!, mapOf("N" to " 15", "T" to "y", "P" to "typed", "B" to "true", "O" to "elsewhere", "Try" to "x")).toString(),
        )
    }

    // ---- somebody else at the same time --------------------------------------------------------------

    @Test
    fun changesAreKeptOverWhatSomebodyElseSaved() {
        val old = settingsReadOf(small("a", number(10), text("x"), secret(true)))!!
        val new = settingsReadOf(small("b", number(20), text("y"), secret(false)))!!
        val over = rebased(old, new, mapOf("N" to "15", "T" to "y", "P" to "typed", "Gone" to "z"))
        assertEquals("the same change is on the server already, and a setting that went is no change", mapOf("N" to "15", "P" to "typed"), over.drafts)
        assertEquals(setOf("N", "P"), over.moved)
        // There is nothing left to remove.
        assertEquals(emptyMap<String, String>(), rebased(old, new, mapOf("P" to "")).drafts)
        assertEquals(emptySet<String>(), rebased(old, old, mapOf("N" to "15")).moved)
        assertEquals("Somebody else changed this meanwhile. On the server it is now: 20.", movedWords(new.field("N")!!))
        assertEquals("Somebody else changed this meanwhile.", movedWords(new.field("P")!!))
        assertEquals("Somebody else changed this meanwhile. On the server it is now: Off.",
            movedWords(SettingField("C", "Check", SettingKind.Choice, options = listOf(VnSettingOption("Off", "off")), value = "off")))
    }

    // ---- words and the list --------------------------------------------------------------------------

    @Test
    fun theListIsSearchedByTitleAndByWhatIsInASection() {
        assertEquals(4, sectionRows(read, emptyMap(), "").size)
        val url = sectionRows(read, mapOf("PollIntervalSeconds" to "15"), "broadcast box u").single()
        assertEquals("origin" to "Broadcast Box URL", url.key to url.note)
        assertEquals(1, url.edited)
        assertEquals(listOf("access"), sectionRows(read, emptyMap(), " ACCESS ").map { it.key })
        assertEquals("a name that is only in the console is found too", listOf("appcheck"), sectionRows(read, emptyMap(), "results").map { it.key })
        assertEquals(emptyList<Any>(), sectionRows(read, emptyMap(), "zzz"))
    }

    @Test
    fun helpIsDrawnWithItsMarksAndReadWithoutThem() {
        assertEquals(
            listOf(HelpRun("The "), HelpRun("one", bold = true), HelpRun(" at "), HelpRun("x = 1", code = true), HelpRun(".")),
            helpRuns("The **one** at `x = 1`."),
        )
        assertEquals("2 ** 3 and a ` left alone", plainHelp("2 ** 3 and a ` left alone"))
        assertEquals("", plainHelp(""))
    }

    @Test
    fun whatWasSavedIsSaid() {
        assertEquals("Save 1 change", saveWords(1))
        assertEquals("Save 3 changes", saveWords(3))
        assertEquals("Matty Plugin settings saved.", settingsSavedWords(VnSettingsSaved(changed = 1)))
        assertEquals("Matty Plugin settings saved. The server corrected: Hour, Days. Saved, but there is nothing to watch.",
            settingsSavedWords(VnSettingsSaved(2, listOf("Hour", "Days"), "Saved, but there is nothing to watch.")))
    }

    @Test
    fun whatTheConsoleHasAndMattyToo() {
        // The cleanup's page is told where it was opened from: its way to the settings is then the way back.
        assertEquals("history" to "settings", adminPlaceOf("history", "Count and confirm")?.let { it.page to it.of })
        assertEquals("status" to "push", adminPlaceOf("push", "Status")?.let { it.page to it.of })
        assertEquals("status" to "updates", adminPlaceOf("updates", "Status")?.let { it.page to it.of })
        // Talking from Matty was in the Mumble section before it had one of its own.
        listOf("voice", "voicetalk").forEach { section ->
            assertEquals("status" to "voice", adminPlaceOf(section, "Talking from Matty")?.let { it.page to it.of })
        }
        assertNull(adminPlaceOf("origin", "Status"))
        assertEquals("people" to "clips", adminPlaceOf("clips", "Clips on the server")?.let { it.page to it.of })
        // Each service's connections open at its own, not at the first of the three.
        SignInService.entries.forEach { s ->
            val place = adminPlaceOf(s.id, "${s.title} connections")
            assertEquals("people" to "accounts", place?.let { it.page to it.of })
            assertEquals(s, place?.service)
        }
        assertNull(adminPlaceOf("backup", "Settings file"))
    }

    // ---- the page's own state ------------------------------------------------------------------------

    /** The server as a test has it answer, and what the app was told. */
    private class Port(var form: () -> VnSettingsForm) : SettingsPort {
        var onSave: suspend (JsonObject) -> VnSettingsSaved = { VnSettingsSaved() }
        var onTest: suspend () -> VnSettingsTested = { VnSettingsTested("It arrived.") }
        val tests = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        val notices = mutableListOf<String>()
        var reads = 0
        var saves = 0
        override suspend fun read(): VnSettingsForm { reads++; return form() }
        override suspend fun save(body: JsonObject): VnSettingsSaved { bodies += body.toString(); return onSave(body) }
        override suspend fun test(route: String, body: JsonObject): VnSettingsTested { tests += "$route $body"; return onTest() }
        override fun words(failure: String, e: Throwable) = (e as? VillaNetException)?.serverMessage ?: failure
        override fun notice(text: String) { notices += text }
        override fun saved() { saves++ }
    }

    private fun refusal(code: String, status: Int, words: String, setting: String = "", warnings: List<String> = emptyList()) =
        VillaNetException(code, words, status, words, 0, setting, warnings)

    @Test
    fun aSaveTakesTheServersAnswerAndClearsTheChanges() = runBlocking {
        val port = Port { small("a", number(10), text("x")) }
        port.onSave = { VnSettingsSaved(2, listOf("Every"), "", small("b", number(60), text("y"))) }
        val e = SettingsEditing(port)
        e.opened(null)
        e.show("s")
        e.edit("N", "100"); e.edit("T", "y")
        assertTrue(e.state.canSave)
        e.save()
        assertEquals(listOf("""{"revision":"a","changes":{"N":100,"T":"y"},"confirm":false}"""), port.bodies)
        assertEquals("60", e.state.read?.field("N")?.value)
        assertEquals("s" to 0, e.state.section to e.state.drafts.size)
        assertEquals("The server corrected: Every.", e.state.note)
        assertEquals(listOf("Matty Plugin settings saved. The server corrected: Every."), port.notices)
        assertEquals(1, port.saves)
        // The next save starts from what is there now.
        e.edit("N", "61"); e.save()
        assertTrue(port.bodies.last().contains(""""revision":"b""""))
    }

    @Test
    fun nothingIsSentWhileAChangeCannotBe() = runBlocking {
        val port = Port { small("a", number(10)) }
        val e = SettingsEditing(port)
        e.save()
        e.opened(null)
        e.save()
        e.edit("N", "ten")
        assertFalse(e.state.canSave)
        assertEquals(mapOf("N" to "Enter a whole number."), e.state.problems)
        e.save(); e.save(confirm = true)
        assertEquals(emptyList<String>(), port.bodies)
    }

    @Test
    fun aConflictKeepsTheChangesOverTheNewValues() = runBlocking {
        var now = small("a", number(10), text("x"))
        val port = Port { now }
        port.onSave = { throw refusal("conflict", 409, "The settings were changed somewhere else meanwhile. Nothing was saved.") }
        val e = SettingsEditing(port)
        e.opened(null)
        e.edit("N", "15"); e.edit("T", "y")
        now = small("b", number(20), text("y"))
        e.save()
        assertEquals(SETTINGS_CONFLICT, e.state.trouble)
        assertEquals(mapOf("N" to "15"), e.state.drafts)
        assertEquals(setOf("N"), e.state.moved)
        assertEquals("b", e.state.read?.revision)
        assertTrue(e.state.canSave)
        // The same change made by somebody else leaves nothing to save.
        now = small("c", number(15), text("y"))
        e.save()
        assertNull(e.state.trouble)
        assertEquals(SETTINGS_SAME, e.state.note)
        assertEquals(emptyMap<String, String>(), e.state.drafts)
    }

    @Test
    fun aChangeTheServerAsksAboutIsSentAgainOnlyWhenConfirmed() = runBlocking {
        val port = Port { small("a", text("x")) }
        port.onSave = { body ->
            if (!body.toString().contains(""""confirm":true""")) throw refusal("confirm", 409, "This change needs confirming.", warnings = listOf("The web panel stops working."))
            VnSettingsSaved(1, form = small("b", text("y")))
        }
        val e = SettingsEditing(port)
        e.opened(null)
        e.edit("T", "y")
        e.save()
        assertEquals(listOf("The web panel stops working."), e.state.warnings)
        assertEquals(mapOf("T" to "y"), e.state.drafts)
        e.notConfirmed()
        e.save(confirm = true)
        assertEquals("nothing was asked any more", 1, port.bodies.size)
        e.save()
        e.save(confirm = true)
        assertEquals(3, port.bodies.size)
        assertEquals(emptyMap<String, String>(), e.state.drafts)
        assertEquals("y", e.state.read?.field("T")?.value)
    }

    @Test
    fun aRefusedSettingIsSaidAtTheSetting() = runBlocking {
        val port = Port { small("a", text("x"), number(1)) }
        val why = "Address must be one line. Nothing was saved."
        port.onSave = { throw refusal("bad_setting", 400, why, setting = "T") }
        val e = SettingsEditing(port)
        e.opened(null)
        e.edit("T", "y")
        e.save()
        assertEquals(mapOf("T" to why), e.state.refused)
        assertEquals(why, e.state.trouble)
        e.edit("T", "z")
        assertEquals(emptyMap<String, String>(), e.state.refused)
        assertNull(e.state.trouble)
        // One the page doesn't have (it went from the plugin meanwhile) is said for the page.
        port.onSave = { throw refusal("bad_setting", 400, "This server has no such setting.", setting = "") }
        e.save()
        assertEquals("This server has no such setting.", e.state.trouble)
        assertEquals(mapOf("T" to "z"), e.state.drafts)
    }

    @Test
    fun anOlderPluginAndAnOddAnswerAreSaid() = runBlocking {
        // As every older plugin answers for a route it doesn't have.
        val port = Port { throw VillaNetException("not_found", "Unknown endpoint.", 404, "Unknown endpoint.") }
        val e = SettingsEditing(port)
        e.opened(null)
        assertEquals(SETTINGS_NEEDED, e.state.trouble)
        assertEquals("These settings need Matty Plugin 4.10.0 or newer.", SETTINGS_NEEDED)
        // Mattermost's own bare 404: the plugin isn't running, which says nothing about how old it is.
        port.form = { throw VillaNetException("", "The Matty plugin isn't running on this server right now.", 404) }
        e.load()
        assertTrue(e.state.trouble != SETTINGS_NEEDED)
        port.form = { form("""{"hello":1}""") }
        e.load()
        assertEquals(SETTINGS_UNREADABLE, e.state.trouble)
        port.form = { throw IOException("away") }
        e.load()
        assertEquals("Couldn't load the settings", e.state.trouble)
        port.form = { small("a", number(1)) }
        e.load()
        assertNull(e.state.trouble)
        assertNotNull(e.state.read)
    }

    @Test
    fun aSavedSecretIsRemovedOnlyWhenAsked() = runBlocking {
        val port = Port { small("a", secret(true)) }
        val e = SettingsEditing(port)
        e.opened(null)
        e.remove("P")
        assertEquals(mapOf("P" to ""), e.state.drafts)
        e.undo("P")
        assertEquals(emptyMap<String, String>(), e.state.drafts)
        e.edit("P", "hunter2")
        assertFalse("a typed password is in no log", e.state.toString().contains("hunter2"))
        port.form = { small("a", secret(false)) }
        e.left(); e.opened(null)
        e.remove("P")
        assertEquals("there is none to remove", emptyMap<String, String>(), e.state.drafts)
    }

    @Test
    fun changesStayWhileThePageIsCoveredAndGoWhenItIsLeft() = runBlocking {
        val port = Port { small("a", number(10), secret(true)) }
        val e = SettingsEditing(port)
        e.opened(null)
        e.show("s")
        e.covered()
        assertNull("nothing changed, nothing kept but the place", e.state.read)
        e.opened(null)
        assertEquals("s", e.state.section)
        e.edit("N", "15"); e.edit("P", "typed")
        e.covered()
        e.opened(null)
        assertEquals(mapOf("N" to "15", "P" to "typed"), e.state.drafts)
        assertEquals(3, port.reads)
        e.left()
        assertEquals(emptyMap<String, String>(), e.state.drafts)
        assertNull(e.state.read)
        assertNull(e.state.section)
    }

    @Test
    fun aPageThatHasOnlyNowSlidAwayTakesNothingFromTheNextOne() = runBlocking {
        val e = SettingsEditing(Port { small("a", number(10)) })
        val first = Any()
        val second = Any()
        e.opened("s", first)
        e.left()
        e.opened("s", second)
        e.covered(first)
        assertNotNull("the page on screen keeps its settings", e.state.read)
        e.covered(second)
        assertNull(e.state.read)
    }

    /** A page that slides away for longer than it is waited for takes itself for opened again: nothing of that shows on the next one. */
    @Test
    fun theWholeListIsNotOpenedAtTheSectionOfThePageBefore() = runBlocking {
        val e = SettingsEditing(Port { small("a", number(10)) })
        val slow = Any()
        e.opened("s", slow)
        e.left()
        assertFalse("free for a page that comes back", e.shown)
        e.opened("s", slow)
        e.covered(slow)
        e.opened(null, Any())
        assertNull(e.state.section)
        assertTrue("and taken for any other", e.shown)
        val main = File("src/main/java/ceo/villa/matty").takeIf { it.isDirectory } ?: File("app/src/main/java/ceo/villa/matty")
        assertTrue("it comes back only while no other page is open", "do delay(SLIDES_AWAY_MS) while (editing.shown); gone = null; editing.opened(of, page)" in File(main, "plugins/villanet/PluginSettingsUi.kt").readText())
    }

    @Test
    fun thePageIsFoundWhereItWas() = runBlocking {
        val e = SettingsEditing(Port { form("""{"revision":"a","sections":[{"key":"s","title":"S","settings":[${number(10)}]},{"key":"t","title":"T","settings":[${text("x")}]}]}""") })
        e.opened("s")
        e.show("t")
        e.search("days")
        // The phone was turned, or another page was over it.
        e.covered(); e.opened("s")
        assertEquals("t", e.state.section)
        assertEquals("days", e.state.query)
        e.edit("N", "15"); e.save()
        assertEquals("days", e.state.query)
        // Opened for something else, or again after it was left, it is where it was asked for.
        e.covered(); e.opened("u")
        assertEquals("u", e.state.section)
        e.left(); e.opened("u")
        assertEquals("u", e.state.section)
        assertEquals("", e.state.query)
    }

    @Test
    fun aQuestionAboutOlderValuesIsAskedAnew() = runBlocking {
        var now = small("a", text("x"), number(1))
        val port = Port { now }
        port.onSave = { throw refusal("confirm", 409, "This change needs confirming.", warnings = listOf("The web panel stops working.")) }
        val e = SettingsEditing(port)
        e.opened(null)
        e.edit("T", "y")
        e.save()
        // The page made again (a turned phone) over the same values: the question stands.
        e.covered(); e.opened(null)
        assertEquals(listOf("The web panel stops working."), e.state.warnings)
        now = small("b", text("z"), number(1))
        e.covered(); e.opened(null)
        assertEquals(emptyList<String>(), e.state.warnings)
        assertEquals(setOf("T"), e.state.moved)
        e.save(confirm = true)
        assertEquals("a yes to the old question saves nothing", 1, port.bodies.size)
    }

    @Test
    fun aRefusalThatIsNotThePluginsKeepsWhatWasTyped() = runBlocking {
        val port = Port { small("a", number(10), secret(true)) }
        port.onSave = { throw VillaNetException("", "Matty returned 403", 403) }
        val e = SettingsEditing(port)
        e.opened(null)
        e.edit("N", "15"); e.edit("P", "typed")
        e.save()
        assertEquals("Couldn't save the settings", e.state.trouble)
        assertEquals(mapOf("N" to "15", "P" to "typed"), e.state.drafts)
        assertNotNull(e.state.read)
    }

    @Test
    fun aServerThatRefusesThisMattyOrThisReaderLeavesNothing() = runBlocking {
        for (e403 in listOf(refusal("app_unverified", 403, "Not the official Matty."), refusal("app_outdated", 426, "Update Matty."), refusal("", 403, "Only a system admin can see or change the settings."))) {
            val port = Port { small("a", secret(true)) }
            port.onSave = { throw e403 }
            val e = SettingsEditing(port)
            e.opened(null)
            e.edit("P", "typed")
            e.save()
            assertNull(e.state.read)
            assertEquals(emptyMap<String, String>(), e.state.drafts)
            assertEquals(e403.message, e.state.trouble)
        }
    }

    @Test
    fun aSaveOnItsWayOutlivesThePageAndIsAnsweredOnce() = runBlocking {
        val port = Port { small("a", number(10)) }
        val gate = CompletableDeferred<VnSettingsSaved>()
        port.onSave = { gate.await() }
        val e = SettingsEditing(port)
        e.opened(null)
        e.edit("N", "15")
        val saving = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { e.save() }
        assertTrue(e.state.saving)
        // A second tap, and typing, change nothing meanwhile.
        e.save(); e.edit("N", "16")
        assertEquals(1, port.bodies.size)
        assertEquals("15", e.state.drafts["N"])
        e.left()
        e.covered()
        gate.complete(VnSettingsSaved(1, form = small("b", number(15))))
        saving.join()
        assertEquals(listOf("Matty Plugin settings saved."), port.notices)
        assertEquals(emptyMap<String, String>(), e.state.drafts)
        assertNull(e.state.read)
    }

    @Test
    fun aSaveThatFailsAfterThePageWasLeftIsSaidAndItsChangesAreThere() = runBlocking {
        val port = Port { small("a", number(10)) }
        val gate = CompletableDeferred<Unit>()
        port.onSave = { gate.await(); throw refusal("store", 503, "This server could not read its app check records. Try again in a moment.") }
        val e = SettingsEditing(port)
        e.opened(null)
        e.edit("N", "15")
        val saving = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { e.save() }
        e.left(); e.covered()
        gate.complete(Unit)
        saving.join()
        assertEquals(listOf("This server could not read its app check records. Try again in a moment."), port.notices)
        e.opened(null)
        assertEquals(mapOf("N" to "15"), e.state.drafts)
    }

    @Test
    fun anAnswerForAServerThatWasLeftIsDropped() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val port = object : SettingsPort {
            override suspend fun read(): VnSettingsForm { gate.await(); return small("a", number(10)) }
            override suspend fun save(body: JsonObject) = VnSettingsSaved()
            override suspend fun test(route: String, body: JsonObject) = VnSettingsTested()
            override fun words(failure: String, e: Throwable) = failure
            override fun notice(text: String) {}
            override fun saved() {}
        }
        val e = SettingsEditing(port)
        val opening = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { e.opened(null) }
        assertTrue(e.state.loading)
        e.forget()
        gate.complete(Unit)
        opening.join()
        assertNull(e.state.read)
        assertFalse(e.state.loading)
    }

    @Test
    fun aTestSaysHowItWentUntilSomethingChanges() = runBlocking {
        val port = Port { small("a", number(10), text("x"), secret(true), tryOut) }
        val e = SettingsEditing(port)
        e.opened("s")
        val said = { e.state.test?.let { Triple(it.running, it.done, it.failed) } }
        e.test("Try")
        assertEquals(Triple(false, "It arrived.", ""), said())
        e.edit("T", "y")
        assertNull("it was about what stood there before", e.state.test)
        port.onTest = { VnSettingsTested("One arrived.", "The other did not.") }
        e.test("Try")
        assertEquals(Triple(false, "One arrived.", "The other did not."), said())
        assertEquals("nothing was saved, and the changes are still there", mapOf("T" to "y"), e.state.drafts)
        assertEquals(listOf("""/admin/some/test {"changes":{}}""", """/admin/some/test {"changes":{"T":"y"}}"""), port.tests)
        // Each of these changes what it was about, or what is looked at.
        for (change in listOf<suspend () -> Unit>({ e.remove("P") }, { e.undo("P") }, { e.show(null) }, { e.load() }, { e.save() })) {
            e.test("Try")
            assertNotNull(e.state.test)
            change()
            assertNull(e.state.test)
        }
        assertEquals(1, port.bodies.size)
        // It is no setting: nothing makes it one, and no setting is a test.
        e.edit("Try", "x")
        assertEquals(emptyMap<String, String>(), e.state.drafts)
        val asked = port.tests.size
        e.test("T"); e.test("Gone")
        assertEquals(asked, port.tests.size)
    }

    @Test
    fun aTestWaitsForWhatCannotBeSentAndForASave() = runBlocking {
        val port = Port { form("""{"revision":"a","sections":[{"key":"s","title":"S","settings":[${number(10)},$tryOut]},{"key":"t","title":"T","settings":[{"key":"M","name":"Other","type":"number","value":1}]}]}""") }
        val e = SettingsEditing(port)
        e.test("Try")
        e.opened("s")
        val section = e.state.read!!.section("s")!!
        assertTrue(e.state.canTest(section))
        e.edit("N", "ten")
        assertFalse(e.state.canTest(section))
        e.test("Try")
        assertEquals(emptyList<String>(), port.tests)
        // What is wrong in another section is not in its way.
        e.undo("N"); e.edit("M", "ten")
        e.test("Try")
        assertEquals(1, port.tests.size)
        e.undo("M"); e.edit("N", "15")
        val gate = CompletableDeferred<VnSettingsSaved>()
        port.onSave = { gate.await() }
        val saving = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { e.save() }
        assertFalse(e.state.canTest(section))
        e.test("Try")
        assertEquals(1, port.tests.size)
        gate.complete(VnSettingsSaved(1, form = port.form()))
        saving.join()
    }

    @Test
    fun aTestThatAnswersLateIsNotTakenForWhatStandsThereNow() = runBlocking {
        val port = Port { small("a", text("x"), tryOut) }
        val gate = CompletableDeferred<VnSettingsTested>()
        port.onTest = { gate.await() }
        val e = SettingsEditing(port)
        e.opened("s")
        val testing = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { e.test("Try") }
        assertTrue(e.state.test!!.running)
        e.test("Try")
        assertEquals("a second tap asks for no second one", 1, port.tests.size)
        e.edit("T", "y")
        gate.complete(VnSettingsTested("It arrived."))
        testing.join()
        assertNull(e.state.test)
        assertEquals(mapOf("T" to "y"), e.state.drafts)
    }

    @Test
    fun aTestThatWasRefusedSaysWhyAtTheButton() = runBlocking {
        val port = Port { small("a", text("x"), tryOut) }
        val e = SettingsEditing(port)
        e.opened("s")
        e.edit("T", "y")
        port.onTest = { throw refusal("", 400, "The address must start with https://.") }
        e.test("Try")
        assertEquals("" to "The address must start with https://.", e.state.test?.let { it.done to it.failed })
        assertNull("the page itself is all right", e.state.trouble)
        port.onTest = { throw IOException("gone") }
        e.test("Try")
        assertEquals("Couldn't run the test", e.state.test?.failed)
        port.onTest = { VnSettingsTested(" ", "") }
        e.test("Try")
        assertEquals(TEST_UNREADABLE, e.state.test?.failed)
        assertEquals(mapOf("T" to "y"), e.state.drafts)
        // One who is no system admin any more is shown nothing.
        port.onTest = { throw refusal("", 403, "Only a system admin can see or change the settings.") }
        e.test("Try")
        assertNull(e.state.read)
        assertEquals("Only a system admin can see or change the settings.", e.state.trouble)
    }

    // ---- on the wire -------------------------------------------------------------------------------

    @Test
    fun theFormIsAskedForAndSavedAsTheContractSays() = runBlocking {
        FakePluginServer { q ->
            if (q.method == "GET") FakePluginServer.Answer(200, fixture("admin-settings-form.json"))
            else if (q.body.contains(""""confirm":true""")) FakePluginServer.Answer(200, """{"ok":true,"changed":1,"form":${fixture("admin-settings-form.json")}}""")
            else FakePluginServer.Answer(409, fixture("refusal-settings-confirm.json"))
        }.use { server ->
            val api = VillaNetApi(server.client())
            val r = settingsReadOf(api.settingsForm())!!
            val refused = runCatching { api.saveSettings(settingsBody(r, mapOf("AppCheck" to "require"), confirm = false)) }.exceptionOrNull() as VillaNetException
            assertEquals("confirm" to 409, refused.code to refused.status)
            assertEquals(1, refused.warnings.size)
            assertEquals(1, api.saveSettings(settingsBody(r, mapOf("AppCheck" to "require"), confirm = true)).changed)
            assertEquals(listOf("GET", "PUT", "PUT"), server.asked.map { it.method })
            assertTrue(server.asked.all { it.path == "/plugins/ceo.villa.matty/api/v1/admin/settings/form" })
        }
    }

    @Test
    fun aTestIsAskedForWhereTheFormSays() = runBlocking {
        FakePluginServer { q -> FakePluginServer.Answer(200, fixture(if (q.method == "GET") "admin-settings-form.json" else "admin-ntfy-test.json")) }.use { server ->
            val api = VillaNetApi(server.client())
            val r = settingsReadOf(api.settingsForm())!!
            val button = r.field("NtfyTest")!!
            val tested = api.testSettings(button.route, testBody(r, r.sectionOf("NtfyTest")!!, mapOf("NtfyServer" to "https://ntfy.example.org", "AppCheck" to "off")))
            assertTrue(tested.done.startsWith("ntfy has taken the test for Server."))
            assertTrue(tested.failed.startsWith("Members: "))
            val asked = server.asked.last()
            assertEquals("POST" to "/plugins/ceo.villa.matty/api/v1/admin/ntfy/test", asked.method to asked.path)
            assertEquals("""{"changes":{"NtfyServer":"https://ntfy.example.org"}}""", asked.body)
        }
    }

    // ---- secrets -----------------------------------------------------------------------------------

    @Test
    fun whatIsTypedIsKeptInMemoryOnlyAndOutOfCaptures() {
        val main = File("src/main/java/ceo/villa/matty").takeIf { it.isDirectory } ?: File("app/src/main/java/ceo/villa/matty")
        fun code(name: String) = File(main, "plugins/villanet/$name").readText()
        val page = code("PluginSettingsUi.kt")
        assertTrue(page.substringAfter("internal fun PluginSettingsScreen(").substringBefore("\n}").contains("KeepOutOfCaptures()"))
        assertTrue(page.contains("contentDataType = ContentDataType.None"))
        for (name in listOf("PluginSettingsUi.kt", "SettingsEditing.kt", "SettingsForm.kt")) {
            val text = code(name)
            for (never in listOf("rememberSaveable", "Log.", "println", "SharedPreferences", "java.io.File")) assertFalse("$name: $never", text.contains(never))
        }
    }
}
