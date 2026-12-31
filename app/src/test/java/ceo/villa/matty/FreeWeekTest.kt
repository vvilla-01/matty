package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

/** The week somebody is usually free in, held to every case of the plugin's contract (free-weeks.json): what it shows, its exact times, and what is saved. */
class FreeWeekTest {
    private val before = Locale.getDefault() to TimeZone.getDefault()

    @Before
    fun inLondon() {
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
    }

    @After
    fun asBefore() {
        Locale.setDefault(before.first)
        TimeZone.setDefault(before.second)
    }

    private val fixture = Json.parseToJsonElement(checkNotNull(javaClass.getResource("/villanet/free-weeks.json")).readText()).jsonObject
    private fun rows(of: JsonElement?): List<VnShift> = Json.decodeFromJsonElement(checkNotNull(of))
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun partOf(name: String) = DayPart.entries.first { it.name.lowercase() == name }
    private fun parts(of: JsonArray) = of.map { it.jsonArray.let { (day, part) -> WeekPart(day.jsonPrimitive.int, partOf(part.jsonPrimitive.content)) } }

    /** What a part says, in the fixture's own words for one that is free for all of it or for none. */
    private fun word(p: PartFree) = if (p.all) "all" else if (p.none) "none" else partWords(p).lowercase()

    @Test
    fun thePartsOfADayAreTheContracts() {
        val parts = fixture.getValue("parts").jsonObject
        assertEquals(parts.keys.toList(), DayPart.entries.map { it.name.lowercase() })
        parts.forEach { (name, at) ->
            val part = partOf(name)
            assertEquals(name, at.jsonObject.text("from") to at.jsonObject.text("to"), clockAt(part.from) to clockAt(part.to))
        }
    }

    private fun clockAt(minute: Int) = "%02d:%02d".format(Locale.ROOT, minute / 60 % 24, minute % 60)

    @Test
    fun everyWeekOfTheContractIsShownAndSavedAsItSays() {
        val weeks = fixture.getValue("weeks").jsonArray.map { it.jsonObject }
        assertTrue("they were read", weeks.size >= 12)
        for (case in weeks) {
            val what = case.text("what")
            val week = FreeWeek.without(rows(case["shifts"]))
            case.getValue("week").jsonObject.forEach { (day, says) ->
                assertEquals("$what: day $day", says.jsonArray.map { it.jsonPrimitive.content }, DayPart.entries.map { word(week.part(WeekPart(day.toInt(), it))) })
            }
            assertEquals("$what: exact times", rows(case["times"]), week.times())
            assertEquals("$what: saved", rows(case["saved"]), week.shifts())
            assertEquals("$what: the same week again from what was saved", week, FreeWeek.without(week.shifts()))
        }
    }

    @Test
    fun everyPressOfTheContractIsSavedAsItSays() {
        val presses = fixture.getValue("presses").jsonArray.map { it.jsonObject }
        assertTrue("they were read", presses.size >= 8)
        for (case in presses) {
            val draft = HoursDraft(VnHours(set = true, zone = "UTC", shifts = rows(case["shifts"])), "UTC")
            case.getValue("presses").jsonArray.forEach { draft.press(parts(it.jsonArray)) }
            assertEquals(case.text("what"), rows(case["saved"]), draft.now.shifts)
        }
    }

    @Test
    fun exactTimesAreTheWholeAnswer() {
        // Every week of the contract that its exact times say in full: those leave out only hours that nobody is asked about.
        for (case in fixture.getValue("weeks").jsonArray.map { it.jsonObject }) {
            val week = FreeWeek.without(rows(case["shifts"]))
            val again = FreeWeek.of(week.times())
            for (day in 0..6) for (part in DayPart.entries) assertEquals(case.text("what"), week.part(WeekPart(day, part)), again.part(WeekPart(day, part)))
        }
        val evening = FreeWeek.of(listOf(VnShift(listOf(1), "18:00", "23:00")))
        assertEquals(listOf(VnShift(listOf(1), "02:00", "18:00"), VnShift(listOf(1), "23:00", "02:00"), VnShift(listOf(0, 2, 3, 4, 5, 6), "02:00", "02:00")), evening.shifts())
        assertEquals("a night long is a row of its own past 24 hours", listOf(VnShift(listOf(5), "03:00", "03:00"), VnShift(listOf(6), "03:00", "05:00")),
            FreeWeek.of(listOf(VnShift(listOf(5), "03:00", "03:00"), VnShift(listOf(6), "03:00", "05:00"))).times())
    }

    @Test
    fun exactTimesComeBackAsTheyWereTyped() {
        listOf(
            listOf(VnShift(listOf(6), "00:00", "00:00")),
            listOf(VnShift(listOf(0, 6), "00:00", "00:00")),
            listOf(VnShift(listOf(6), "00:00", "23:00")),
            listOf(VnShift(listOf(1, 2, 3, 4, 5), "18:00", "22:00"), VnShift(listOf(0, 6), "00:00", "00:00")),
            listOf(VnShift(listOf(5, 6), "22:00", "07:00")),
            listOf(VnShift(listOf(0, 1, 2, 3, 4, 5, 6), "20:00", "00:00")),
        ).forEach { typed -> assertEquals("a whole day and a night through included", typed, FreeWeek.of(typed).times()) }
        assertEquals("free all week, which nobody typed", listOf(VnShift((0..6).toList(), "06:00", "02:00")), FreeWeek.without(emptyList()).times())
    }

    @Test
    fun aWeekIsWhatIsFreeInItHoweverItWasWritten() {
        assertEquals(FreeWeek.without(listOf(VnShift(listOf(1, 2), "09:00", "17:00"))), FreeWeek.without(listOf(VnShift(listOf(2), "09:00", "17:00"), VnShift(listOf(1), "09:00", "12:00"), VnShift(listOf(1), "11:00", "17:00"))))
        assertEquals(FreeWeek.without(emptyList()).hashCode(), FreeWeek.of(listOf(VnShift((0..6).toList(), "00:00", "00:00"))).hashCode())
        assertNotEquals(FreeWeek.without(emptyList()), FreeWeek.without(NEVER_FREE))
        assertTrue(FreeWeek.without(emptyList()).ever)
        assertFalse(FreeWeek.without(NEVER_FREE).ever)
        assertFalse("only in the hours that nobody is asked about", FreeWeek.of(listOf(VnShift(listOf(1), "03:00", "05:00"))).ever)
    }

    @Test
    fun aRowThatMakesNoSenseIsLeftOut() {
        val nonsense = listOf(VnShift(listOf(1), "9", "17:00"), VnShift(listOf(1), "09:00", "24:00"), VnShift(listOf(7, -1), "09:00", "17:00"), VnShift())
        assertEquals(FreeWeek.without(emptyList()), FreeWeek.without(nonsense))
    }

    @Test
    fun aPartIsFilledForAsMuchAsIsFree() {
        val week = FreeWeek.without(listOf(VnShift(listOf(1), "09:00", "17:00"), VnShift(listOf(2), "07:30", "10:30")))
        assertEquals(PartFree(listOf(0f to 0.5f), until = "09:00"), week.part(WeekPart(1, DayPart.Morning)))
        assertEquals(PartFree(listOf(5 / 6f to 1f), since = "17:00"), week.part(WeekPart(1, DayPart.Afternoon)))
        assertEquals(PartFree(listOf(0f to 1f)), week.part(WeekPart(1, DayPart.Evening)))
        assertEquals("at both ends", PartFree(listOf(0f to 0.25f, 0.75f to 1f)), week.part(WeekPart(2, DayPart.Morning)))
        assertEquals("Partly", partWords(week.part(WeekPart(2, DayPart.Morning))))
        assertEquals("", partWords(FreeWeek.without(NEVER_FREE).part(WeekPart(1, DayPart.Morning))))
        assertEquals("Free", partWords(week.part(WeekPart(1, DayPart.Evening))))
    }

    @Test
    fun theColumnsSayWhenThePartsAre() {
        assertEquals(listOf("6:00–12:00", "12:00–18:00", "from 18:00"), DayPart.entries.map(::partTimes))
        assertEquals("from 17:30", partWords(PartFree(listOf(0.5f to 1f), since = "17:30")))
        Locale.setDefault(Locale.US)
        assertEquals("on a phone that writes them so", listOf("6 AM–12 PM", "12 PM–6 PM", "from 6 PM"), DayPart.entries.map { partTimes(it).replace('\u202f', ' ') })
        assertEquals("from 5 PM", partWords(PartFree(listOf(0.5f to 1f), since = "17:00")).replace('\u202f', ' '))
        assertEquals("and in the exact times", listOf("5 PM", "5:30 PM", "12 AM"), listOf("17:00", "17:30", "00:00").map { timeWords(it).replace('\u202f', ' ') })
        Locale.setDefault(Locale.UK)
        assertEquals(listOf("17:00", "00:00"), listOf("17:00", "00:00").map(::timeWords))
    }
}
