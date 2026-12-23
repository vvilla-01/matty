package ceo.villa.matty

import ceo.villa.matty.ui.profile.nicknameHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Edit profile, and the pages with something to type in that share its shape. */
class EditProfileTest {
    private val ui = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/ui") }.first { it.isDirectory }

    /** The words follow the server's setting, as `ChatRepository.nameOf` does. */
    @Test fun aNicknameIsNotPromisedWhereTheServerShowsAnotherName() {
        assertTrue(nicknameHint("username").startsWith("This server shows usernames in chat"))
        assertTrue(nicknameHint("full_name").startsWith("This server shows full names in chat"))
        val shown = "This is what people see in chat. Leave it empty to use your full name."
        assertEquals(shown, nicknameHint("nickname_full_name"))
        assertEquals("a server that says nothing", shown, nicknameHint(null))
    }

    /** The window reaches under the keyboard, so a page that doesn't make room for it hides its last field and its button. */
    @Test fun aPageWithAFieldMakesRoomForTheKeyboard() {
        listOf("profile/Profile.kt" to "FloatingTopBar(\"Edit profile\"", "settings/SettingsScreen.kt" to "FloatingTopBar(\"Settings\"").forEach { (file, bar) ->
            val text = File(ui, file).readText()
            val page = text.substring(0, text.indexOf(bar).also { assertTrue(bar, it > 0) }).trimEnd().lines().last()
            assertTrue(page, page.contains(".imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding()"))
        }
    }
}
