package ceo.villa.matty

import ceo.villa.matty.data.api.ApiException
import ceo.villa.matty.ui.chat.threadGone
import ceo.villa.matty.ui.components.ListLoad
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** A list that could not be loaded says so, with a way to ask again; it never looks like an empty one. */
class ListLoadTest {
    private val why: (Throwable) -> String = { "Couldn't load: ${it.message}" }

    @Test fun aFailureIsNotAnEmptyList() = runBlocking {
        val list = ListLoad<String>()
        assertNull(list.items)
        assertNull(list.failed)
        list.read(why) { throw IOException("offline") }
        assertNull(list.items)
        assertEquals("Couldn't load: offline", list.failed)
    }

    @Test fun anEmptyAnswerIsNotAFailure() = runBlocking {
        val list = ListLoad<String>()
        list.read(why) { emptyList() }
        assertEquals(emptyList<String>(), list.items)
        assertNull(list.failed)
    }

    @Test fun askingAgainShowsLoadingThenWhatCame() = runBlocking {
        val list = ListLoad<String>()
        list.read(why) { throw IOException("offline") }
        val answer = CompletableDeferred<List<String>>()
        val again = launch(start = CoroutineStart.UNDISPATCHED) { list.read(why) { answer.await() } }
        assertNull(list.items)
        assertNull(list.failed)
        answer.complete(listOf("a"))
        again.join()
        assertEquals(listOf("a"), list.items)
        assertNull(list.failed)
    }

    @Test fun aFailureAfterAListTakesItsPlace() = runBlocking {
        val list = ListLoad<String>()
        list.read(why) { listOf("a") }
        list.read(why) { throw IOException("offline") }
        assertNull(list.items)
        assertEquals("Couldn't load: offline", list.failed)
    }

    @Test fun leavingThePageIsNotAFailure() = runBlocking {
        val list = ListLoad<String>()
        val running = launch(start = CoroutineStart.UNDISPATCHED) { list.read(why) { awaitCancellation() } }
        running.cancelAndJoin()
        assertNull(list.items)
        assertNull(list.failed)
    }

    @Test fun onlyTheServersWordMakesAThreadGone() {
        assertTrue(threadGone(ApiException(404, null, "x")))
        assertTrue(threadGone(ApiException(403, null, "x")))
        assertFalse(threadGone(ApiException(500, null, "x")))
        assertFalse(threadGone(IOException("offline")))
    }

    private val ui = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/ui") }.first { it.isDirectory }

    @Test fun noPageTurnsAFailureIntoAnEmptyList() {
        val pages = mapOf("activity/ActivityScreen.kt" to 2, "home/ChannelScreens.kt" to 3, "settings/SettingsScreen.kt" to 1, "chat/ThreadScreen.kt" to 2,
            "home/CategoriesScreen.kt" to 3, "home/ChannelPeopleScreens.kt" to 2, "home/TeamsScreen.kt" to 1)
        for ((name, places) in pages) {
            val text = File(ui, name).readText()
            assertFalse(name, "getOrDefault(emptyList())" in text)
            assertEquals(name, places, Regex("""-> (\S+\.)?LoadFailed\(|\{ (\S+\.)?LoadFailed\(""").findAll(text).count())
        }
    }
}
