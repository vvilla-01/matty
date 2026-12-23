package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.ui.components.pickableChannels
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which conversations the channel picker offers, and in what order. */
class ChannelPickerTest {
    private val channels = listOf(
        Channel(id = "old", teamId = "t", type = "O", name = "off-topic", displayName = "Off-Topic", lastPostAt = 1),
        Channel(id = "new", teamId = "t", type = "P", name = "raids", displayName = "Raid Nights", lastPostAt = 9),
        Channel(id = "dm", type = "D", name = "me__them", lastPostAt = 5),
        Channel(id = "gone", teamId = "t", type = "O", name = "archive", displayName = "Archive", lastPostAt = 99, deleteAt = 3),
    )
    private fun ids(query: String, open: String? = null) =
        pickableChannels(channels, query, open, { if (it.isDirect) "Dave" else it.displayName }, { if (it.teamId == "t") "Home" else "" }).map { it.id }

    @Test
    fun theOpenOneComesFirstThenTheLatestAndNoneArchived() {
        assertEquals(listOf("new", "dm", "old"), ids(""))
        assertEquals(listOf("old", "new", "dm"), ids("", open = "old"))
    }

    @Test
    fun aSearchLooksAtNamesAsShownAndAsWrittenInLinks() {
        assertEquals(listOf("new"), ids("raid n"))
        assertEquals(listOf("new"), ids("~raids"))
        assertEquals(listOf("dm"), ids("@dave"))
        assertEquals("a direct message's own name is ids, which nobody types", emptyList<String>(), ids("me__"))
        assertEquals(emptyList<String>(), ids("archive"))
    }
}
