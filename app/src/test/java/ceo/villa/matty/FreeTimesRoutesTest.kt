package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The routes for the reader's free times and for when everybody is free, asked of a server that keeps what it was sent. */
class FreeTimesRoutesTest {
    private val api = "/plugins/$VILLANET_ID/api/v1"

    private fun <T> asking(status: Int, body: String, work: suspend (VillaNetApi) -> T): Pair<T, FakePluginServer.Asked> =
        FakePluginServer { FakePluginServer.Answer(status, body) }.use { server ->
            runBlocking { work(VillaNetApi(server.client())) } to server.asked.single()
        }

    private fun fixture(name: String) = checkNotNull(javaClass.getResource("/villanet/$name")).readText()
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test
    fun theHoursAreReadAsTheyWereSaved() {
        val (hours, asked) = asking(200, fixture("hours.json")) { it.myHours() }
        assertEquals("GET" to "$api/me/hours", asked.method to asked.target)
        assertEquals("America/Chicago" to 2, hours.zone to hours.shifts.size)
        assertFalse(asking(200, fixture("hours-none.json")) { it.myHours() }.first.set)
    }

    @Test
    fun aSaveSendsAllOfThemAndTakesTheServersWordForIt() {
        val mine = VnHours(zone = "Europe/London", shifts = listOf(VnShift(listOf(1), "22:00", "06:00")), off = listOf(VnDaysOff("2027-01-02", "2027-01-03", true, "Europe/London"), VnDaysOff("2027-02-02", "2027-02-03", zone = "Asia/Tokyo")))
        val (saved, asked) = asking(200, fixture("hours.json")) { it.saveHours(mine) }
        assertEquals("PUT" to "$api/me/hours", asked.method to asked.target)
        assertEquals(
            json("""{"zone":"Europe/London","shifts":[{"days":[1],"from":"22:00","to":"06:00"}],"off":[{"first":"2027-01-02","last":"2027-01-03","away":true},{"first":"2027-02-02","last":"2027-02-03","away":false,"zone":"Asia/Tokyo"}]}"""),
            json(asked.body),
        )
        assertEquals("America/Chicago", saved.zone)
    }

    @Test
    fun aWeekThatIsAllFreeIsSentAsEmptyLists() {
        val (_, asked) = asking(200, fixture("hours.json")) { it.saveHours(VnHours(zone = "UTC")) }
        assertEquals(json("""{"zone":"UTC","shifts":[],"off":[]}"""), json(asked.body))
    }

    @Test
    fun aRefusalKeepsTheServersSentence() {
        FakePluginServer { FakePluginServer.Answer(400, fixture("refusal-hours-days.json")) }.use { server ->
            val e = runCatching { runBlocking { VillaNetApi(server.client()).saveHours(VnHours(zone = "UTC", shifts = listOf(VnShift()))) } }.exceptionOrNull() as VillaNetException
            assertEquals("Choose at least one day of the week for each of your times.", e.serverMessage)
        }
    }

    @Test
    fun anOlderServersWorkHoursAreSaidAsFreeTimes() {
        // Those of plugins 4.14 and 4.15: the words the page no longer has, which would be back on it with the first failure.
        val said = listOf("did not get through. Try again.", "could not be saved just now. Try again in a moment.", "could not be read just now. Try again in a moment.", "could not be removed just now. Try again in a moment.")
        said.forEach { assertEquals("Your free times $it", freeTimesSaid("Your work hours $it")) }
        assertEquals("This server already keeps the free times of 100 people, which is as many as it can.", freeTimesSaid("This server already keeps the work hours of 100 people, which is as many as it can."))
        val other = "Too many changes in a short time. Wait a few minutes, then try again."
        assertEquals(other, freeTimesSaid(other))
        val feature = File("src/main/java/ceo/villa/matty/plugins/villanet/FreeTimesFeature.kt").readText()
        assertTrue("what is said over Save, and where the page couldn't be read", "d.trouble = freeTimesSaid(refusalOf(r, failure, e))" in feature && "{ read = it.myHours() }?.let(::freeTimesSaid)" in feature)
    }

    @Test
    fun removingAsksForNothingBack() {
        val (_, asked) = asking(200, """{"ok":true}""") { it.removeHours() }
        assertEquals("DELETE" to "$api/me/hours", asked.method to asked.target)
    }

    @Test
    fun theFreeTimesAreAskedForByThePhonesCalendar() {
        val (free, asked) = asking(200, fixture("free-times.json")) { it.freeTimes("America/New_York") }
        assertEquals("GET" to "$api/free-times?zone=America%2FNew_York", asked.method to asked.target)
        assertEquals(14, free.days.size)
    }

    @Test
    fun aChosenTimeNamesThePlanItWouldMove() {
        assertEquals("$api/free-times?zone=UTC&at=1791421200000", asking(200, fixture("free-times.json")) { it.freeTimes("UTC", 1_791_421_200_000) }.second.target)
        val (free, asked) = asking(200, fixture("free-times.json")) { it.freeTimes("UTC", 1_791_421_200_000, "00000000000000d4") }
        assertEquals("$api/free-times?zone=UTC&at=1791421200000&plan=00000000000000d4", asked.target)
        assertTrue(free.asked?.better != null)
    }
}
