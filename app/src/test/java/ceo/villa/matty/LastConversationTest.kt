package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.data.session.SessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Matty opens on the conversation opened last, also when it was closed and opened again in a process
 * that went on meanwhile (the background connection keeps it): the live session is then still the
 * one of the first start, and so is the saved server it was started with.
 */
class LastConversationTest {
    /** The phone's storage: it outlives the store that reads it, as it does the process. */
    private val prefs = MemoryPrefs()
    private fun store() = SessionStore(object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    })

    private fun saved(id: String, channel: String = "") =
        SavedServer(id = id, url = "https://$id.example.test", name = id, userId = "u", username = "victor", sealedToken = "x", lastTeamId = "team", lastChannelId = channel)

    @Test fun theLastConversationIsTheOneOpenedSinceTheSessionStarted() {
        val store = store()
        store.upsert(saved("s", channel = "myself"))
        store.upsert(saved("other", channel = "elsewhere"))
        // What a session holds of its server: a copy from its start.
        val atStart = store.servers.value.first { it.id == "s" }
        assertEquals("myself", store.lastChannel("s"))

        store.rememberLocation("s", "team", "main-chat")
        assertEquals("the session's own copy stays as it was", "myself", atStart.lastChannelId)
        assertEquals("main-chat", store.lastChannel("s"))
        assertEquals("each server has its own", "elsewhere", store.lastChannel("other"))
        assertEquals("a new process finds the same", "main-chat", store().lastChannel("s"))
    }

    @Test fun noConversationIsOpenedWhereNoneWasOrItWasLeft() {
        val store = store()
        store.upsert(saved("s"))
        assertNull("just signed in", store.lastChannel("s"))
        store.rememberLocation("s", "team", "main-chat")
        // Left or archived: Navigator.conversationGone saves that none is open.
        store.rememberLocation("s", "team", "")
        assertNull(store.lastChannel("s"))
        assertNull("a server that is not saved", store.lastChannel("gone"))
    }

    // ---- the code, as it must stay: the navigator needs the whole app ------------------------------

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    @Test fun theNavigatorAsksTheStoreAndNobodyAsksTheSessionsOldCopy() {
        val navigator = File(main, "ui/Navigator.kt").readText()
        assertTrue("var channelId by mutableStateOf<String?>(c.sessionStore.lastChannel(repo.server.id))" in navigator)
        assertTrue("c.sessions.rememberLocation(repo.currentTeamId.value, id)" in navigator.substringAfter("fun selectChannel("))
        for (f in main.walkTopDown().filter { it.extension == "kt" && it.name != "SessionStore.kt" }) assertFalse(f.name, "lastChannelId" in f.readText())
    }
}
