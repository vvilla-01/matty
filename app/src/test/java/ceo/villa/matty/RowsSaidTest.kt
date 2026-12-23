package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What a screen reader hears of the rows the app's pages are made of. Read from the source: a composable can't run here. */
class RowsSaidTest {
    private val ui = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/ui") }.first { it.isDirectory }
    private val components = File(ui, "components/Components.kt").readText()

    private fun body(text: String, from: String): String = text.substring(text.indexOf(from).also { assertTrue(from, it >= 0) }).substringBefore("\n}\n")

    /** One stop, with the label and "on" or "off", and not a row that says nothing of its state beside a switch without a name. */
    @Test fun aSwitchsRowIsTheSwitch() {
        val row = body(components, "fun SwitchRow(")
        assertTrue(row.contains(".toggleable(checked, role = Role.Switch, onValueChange = onChange)"))
        assertTrue(row.contains("Switch(checked = checked, onCheckedChange = null, modifier = Modifier.minimumInteractiveComponentSize())"))
        assertFalse(row.contains(".clickable"))
    }

    @Test fun aRowOfOneLineIsStillTallEnoughToTouch() {
        assertTrue(body(components, "fun ActionRow(").contains(".heightIn(min = 48.dp)"))
    }

    /** With large text the line under a page's title stays readable: on a sign-in page it is the address of the page. */
    @Test fun aPagesBarGrowsWithItsText() {
        val bar = body(components, "fun FloatingTopBar(")
        assertTrue(bar.contains(".heightIn(min = 48.dp)"))
        assertFalse(bar.contains(".height(48.dp)"))
    }

    /** And so does the line under a conversation's name: what the channel is for, or what the other person is doing. */
    @Test fun aConversationsBarGrowsWithItsText() {
        val name = body(File(ui, "chat/ChatScreen.kt").readText(), "private fun ChatHeader(").substringBefore("nav.push(Route.ChannelInfo(channelId))")
        assertTrue(name.contains("Modifier.weight(1f).heightIn(min = 48.dp)"))
    }

    @Test fun whatStandsOverACardIsAHeading() {
        assertTrue(body(components, "fun SectionLabel(").contains(".semantics { heading() }"))
    }

    /** Theme, accent and the two qualities: one of each is chosen, and is said to be. */
    @Test fun theChoicesInSettingsSayWhichIsChosen() {
        val chips = File(ui, "settings/SettingsScreen.kt").readLines().filter { it.contains("ChipPill(label") }
        assertEquals(4, chips.size)
        chips.forEach { assertTrue(it, it.contains("role = Role.RadioButton")) }
    }

    /** Signing out takes what is unsent with it, so both ways to it on the You page ask first. */
    @Test fun signingOutIsAskedAboutFromEitherPlace() {
        val card = File(ui, "profile/ServersCard.kt").readText()
        assertTrue(card.contains("onSignOut = { leaving = s.id }"))
        assertTrue(card.contains("tint = c.destructive) { leaving = repo.server.id }"))
        assertFalse("nothing here signs out without the question", card.contains("sessions.signOut()"))
    }
}
