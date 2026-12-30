package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The routes for the reader's hours and for when everybody is free, asked of a server that keeps what it was sent. */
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
    fun noFixedHoursIsSentAsEmptyLists() {
        val (_, asked) = asking(200, fixture("hours.json")) { it.saveHours(VnHours(zone = "UTC")) }
        assertEquals(json("""{"zone":"UTC","shifts":[],"off":[]}"""), json(asked.body))
    }

    @Test
    fun aRefusalKeepsTheServersSentence() {
        FakePluginServer { FakePluginServer.Answer(400, fixture("refusal-hours-days.json")) }.use { server ->
            val e = runCatching { runBlocking { VillaNetApi(server.client()).saveHours(VnHours(zone = "UTC", shifts = listOf(VnShift()))) } }.exceptionOrNull() as VillaNetException
            assertEquals("the app says the same before it has to", HOURS_DAYS, e.serverMessage)
        }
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
