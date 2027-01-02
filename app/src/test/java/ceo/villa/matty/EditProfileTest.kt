package ceo.villa.matty

import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.repo.profilePatch
import ceo.villa.matty.ui.profile.nicknameHint
import ceo.villa.matty.ui.profile.otherNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Your profile, and the pages with something to type in. */
class EditProfileTest {
    private val ui = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/ui") }.first { it.isDirectory }

    /** Both Matty apps show nicknames; where the server shows another name, its own pages do, and the words say so. */
    @Test fun aNicknameIsPromisedOnlyWhereItShows() {
        assertEquals("This is what people see in chats in the Matty apps. In the browser this server shows usernames.", nicknameHint("username"))
        assertEquals("This is what people see in chats in the Matty apps. In the browser this server shows full names.", nicknameHint("full_name"))
        val shown = "This is what people see in chat. Leave it empty to use your full name."
        assertEquals(shown, nicknameHint("nickname_full_name"))
        assertEquals("a server that says nothing", shown, nicknameHint(null))
    }

    /** Each name can be changed here, so each is seen here, the one people see first and none twice. */
    @Test fun theNamesPeopleDontSeeStandUnderTheOneTheyDo() {
        val u = User(id = "u", username = "alice", firstName = "Alice", lastName = "Moreau", nickname = "Ali")
        assertEquals("@alice · Alice Moreau", otherNames(u, "Ali"))
        assertEquals("@alice · Ali", otherNames(u, "Alice Moreau"))
        assertEquals("@alice · Ali · Alice Moreau", otherNames(u, "alice"))
        assertEquals("@alice · Alice", otherNames(u.copy(nickname = "Alice", lastName = ""), "alice"))
        assertEquals("@alice", otherNames(User(id = "u", username = "alice"), "alice"))
        val spaced = User(id = "u", username = "alice", nickname = "Ali \n")
        assertEquals("no name twice", "@alice", otherNames(spaced, spaced.displayName))
    }

    /** Mattermost keeps line breaks in a name. */
    @Test fun aNameIsAlwaysOneLine() {
        fun shown(nickname: String) = User(id = "u", username = "eve", firstName = "Eve", lastName = "\nStone", nickname = nickname).displayName
        assertEquals("Eve !", shown("Eve\n\n\n!"))
        assertEquals("Eve of the hill", shown("Eve\r\nof the hill"))
        assertEquals("a b c", shown("\na\u2028b\u0085\tc "))
        assertEquals("marks that turn the text go", "ab", shown("a\u2067\u202Eb\u200F"))
        assertEquals("joiners and accents stay", "👩\u200D💻 Zoë", shown("👩\u200D💻 Zoë"))
        assertEquals("nothing left of it", "Eve Stone", shown("\n\u2067 \n"))
        assertEquals("eve", User(id = "u", username = "eve", nickname = "\n").displayName)
    }

    /** The window reaches under the keyboard, so a page that doesn't make room for it hides its last field and its button. */
    @Test fun aPageWithAFieldMakesRoomForTheKeyboard() {
        val bar = "FloatingTopBar(\"Settings\""
        val text = File(ui, "settings/SettingsScreen.kt").readText()
        val page = text.substring(0, text.indexOf(bar).also { assertTrue(bar, it > 0) }).trimEnd().lines().last()
        assertTrue(page, page.contains(".imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding()"))
    }

    /**
     * Your profile types in sheets, which Material keeps over the keyboard. On a phone on its side
     * what is left is less than the title and Save take, so all of it scrolls, the fields with them.
     */
    @Test fun aSheetOfYourProfileScrollsWholeOverTheKeyboard() {
        val text = File(ui, "profile/YourProfile.kt").readText()
        val sheet = text.substring(text.indexOf("private fun WordsSheet("))
        val order = listOf(".sheetVerticalScroll(rememberScrollState())", "Text(title", "fields(focus, send)", "refused?.let {", "PillButton(\"Save\"").map { sheet.indexOf(it) }
        assertTrue("$order", order.all { it >= 0 } && order == order.sorted())
        assertFalse("nothing in it keeps its height while a field has none", sheet.contains("weight("))
        assertEquals("every word is changed in one of them", 1, Regex("""OutlinedTextField\(""").findAll(text).count())
        assertEquals("a name and a line, each on its own", 2, Regex("""    WordsSheet\(""").findAll(text).count())
    }

    /** A name saved leaves the line about you alone, and the other way round, though this phone's copy of it may be old: it isn't sent. */
    @Test fun eachSheetSendsOnlyWhatItChanges() {
        val text = File(ui, "profile/YourProfile.kt").readText()
        assertTrue(text.contains("repo.updateProfile(firstName = first.words, lastName = last.words, nickname = nick.words)"))
        assertTrue(text.contains("repo.updateProfile(position = about.words)"))
        assertEquals("""{"position":"Hades again."}""", profilePatch(null, null, null, "Hades again.").toString())
        assertEquals("""{"first_name":"Alice","last_name":"","nickname":"Ali"}""", profilePatch("Alice", "", "Ali", null).toString())
    }

    /**
     * A sheet that saves can't be closed while what it sent is on its way, and is gone once it was
     * taken even if a touch stops its slide: Material's sheet left there hidden covers the whole app.
     */
    @Test fun aSheetThatSavesIsHeldMeanwhileAndAlwaysGoesAfter() {
        val shared = File(ui, "components/PageParts.kt").readText().substringAfter("fun SavingSheet(").substringBefore("\n)\n")
        assertTrue(shared.contains("gestures = !held"))
        assertTrue(shared.contains("ModalBottomSheetProperties(shouldDismissOnBackPress = !held, shouldDismissOnClickOutside = !held)"))
        val words = File(ui, "profile/YourProfile.kt").readText()
        assertTrue(words.contains("SavingSheet(held = busy, sheet, onDismiss) {"))
        assertTrue(words.contains("if (taken) try { sheet.hide() } finally { onDismiss() } else busy = false"))
        val look = File(ui.parentFile, "plugins/villanet/VillaNetLookEditorUi.kt").readText()
        assertTrue(look.contains("SavingSheet(held = busy || editing == null, sheet, onDismiss = { plugin.closeLookEditor(); last = null }) { LookColors(plugin, draft) }"))
        assertTrue(look.contains("try { sheet.hide() } finally { if (plugin.lookEditing.value == null) last = null }"))
    }
}
