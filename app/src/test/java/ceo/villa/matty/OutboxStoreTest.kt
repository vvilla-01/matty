package ceo.villa.matty

import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.repo.Held
import ceo.villa.matty.data.repo.OutboxStore
import ceo.villa.matty.data.repo.Outboxes
import ceo.villa.matty.data.repo.Unsent
import ceo.villa.matty.data.session.SessionStore.Unseal
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Messages not sent yet outlast the app, encrypted, for their own server only, and go when that is signed out of. */
class OutboxStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Stands in for the phone's keystore: reversible here, and marked so that it can be told apart. */
    private val seal: (String) -> String = { "sealed:" + it.reversed() }
    private val unlock: (String) -> Unseal = { if (it.startsWith("sealed:")) Unseal.Ok(it.removePrefix("sealed:").reversed()) else Unseal.Gone }

    private val photo = FileInfo(id = "f1", name = "beach.jpg", mimeType = "image/jpeg", size = 12)
    private val first = Unsent("me:1", "c1", "", "tangerine marmalade", listOf(photo), JsonObject(mapOf("a" to JsonPrimitive("b"))), writtenAt = 1, shownAt = 2, heard = 3, triedAt = 4)
    private val second = Unsent("me:2", "c1", "r1", "second", writtenAt = 5, held = Held.Refused, words = "Too long")

    private fun file() = File(tmp.root, "a.unsent")
    private fun store(id: String = "s1", keep: () -> Boolean = { true }, unlock: (String) -> Unseal = this.unlock) = OutboxStore(file(), id, keep, seal, unlock)

    @Test fun whatWasNotSentIsThereAfterARestartWithEverythingItNeeds() = runBlocking {
        val before = store()
        before.open()
        before.add(first)
        before.add(second)
        before.keep()
        val after = store()
        after.open()
        assertEquals(listOf(first, second), after.items.value)
    }

    @Test fun nothingOfItCanBeReadInTheFile() = runBlocking {
        store().apply { open(); add(first); keep() }
        val text = String(file().readBytes(), Charsets.ISO_8859_1)
        assertFalse("marmalade" in text)
        assertFalse("beach" in text)
        assertTrue("the key stands there sealed", text.startsWith("sealed:"))
        assertFalse("nothing half written is left", File(tmp.root, "a.unsent.tmp").exists())
    }

    @Test fun itOpensForItsOwnServerOnly() = runBlocking {
        store("s1").apply { open(); add(first); keep() }
        val other = store("s2")
        other.open()
        assertEquals(emptyList<Unsent>(), other.items.value)
    }

    @Test fun aKeystoreThatIsBusyCostsNothing() = runBlocking {
        store().apply { open(); add(first); keep() }
        val kept = file().readBytes()
        var busy = true
        val s = store(unlock = { if (busy) Unseal.Retry else unlock(it) })
        s.open()
        s.add(second)
        s.keep()
        assertTrue("the file is not touched", kept.contentEquals(file().readBytes()))
        busy = false
        s.keep()
        assertEquals("what was there comes first", listOf(first, second), s.items.value)
        val again = store()
        again.open()
        assertEquals(listOf(first, second), again.items.value)
    }

    @Test fun aKeyThatIsGoneForGoodOrADamagedFileStartsEmpty() = runBlocking {
        store().apply { open(); add(first); keep() }
        val gone = store(unlock = { Unseal.Gone })
        gone.open()
        assertEquals(emptyList<Unsent>(), gone.items.value)
        assertFalse(file().exists())
        file().writeText("nonsense")
        val s = store()
        s.open()
        s.add(second)
        s.keep()
        val again = store()
        again.open()
        assertEquals(listOf(second), again.items.value)
    }

    @Test fun theFileGoesWithTheLastMessage() = runBlocking {
        val s = store()
        s.open()
        s.add(first)
        s.keep()
        assertTrue(file().exists())
        assertTrue(s.remove(listOf(first.id)))
        assertFalse("once", s.remove(listOf(first.id)))
        s.keep()
        assertFalse(file().exists())
    }

    @Test fun withKeepingOffNothingIsOnTheDisk() = runBlocking {
        var on = true
        val s = store(keep = { on })
        s.open()
        s.add(first)
        s.keep()
        assertTrue(file().exists())
        on = false
        s.keep()
        assertFalse(file().exists())
        assertEquals("still there while the app runs", listOf(first), s.items.value)
        on = true
        s.keep()
        assertTrue(file().exists())
    }

    @Test fun signingOutTakesItAll() = runBlocking {
        val folder = File(tmp.root, "unsent")
        var saved = listOf("s1", "s2")
        fun boxes() = Outboxes(folder, { true }, seal, unlock)
        val before = boxes()
        for (id in saved) before.of(id).apply { open(); add(first); keep() }
        assertEquals(2, folder.list()!!.size)
        saved = listOf("s2")
        val gone = before.of("s1")
        before.dropAllBut { saved }()
        assertTrue(gone.closed)
        assertEquals(emptyList<Unsent>(), gone.items.value)
        gone.add(second)
        gone.keep()
        assertEquals("nothing is kept for it again", 1, folder.list()!!.size)
        assertEquals(listOf(first), before.of("s2").items.value)
        // One left by an app that ended in the middle of it.
        saved = emptyList()
        boxes().dropAllBut { saved }()
        assertEquals(0, folder.list()!!.size)
    }

    @Test fun signingInAgainLosesNothing() = runBlocking {
        val folder = File(tmp.root, "unsent")
        fun boxes() = Outboxes(folder, { true }, seal, unlock)
        // Left by an earlier run, for a server that this run has not opened.
        boxes().of("old").apply { open(); add(first); keep() }
        val now = boxes()
        now.signedInAgain("old", "new")
        val s = now.of("new")
        s.add(second)
        s.open()
        assertEquals("what was there comes first", listOf(first, second), s.items.value)
        assertEquals("the old sign-in's file went", 1, folder.list()!!.size)
        s.keep()
        val later = boxes()
        later.dropAllBut { listOf("new") }()
        assertEquals("kept under the new sign-in", listOf(first, second), later.of("new").run { open(); items.value })
    }

    @Test fun signingInAgainTakesAlongWhatIsOnlyInMemory() = runBlocking {
        val folder = File(tmp.root, "unsent")
        val boxes = Outboxes(folder, { false }, seal, unlock)
        val old = boxes.of("old").apply { open(); add(first) }
        boxes.signedInAgain("old", "new")
        assertEquals(listOf(first), boxes.of("new").run { open(); items.value })
        assertTrue("the old one is over", old.closed)
        assertEquals(0, folder.list().orEmpty().size)
    }

    @Test fun changingOneLeavesTheOthers() {
        val s = OutboxStore(null, "s1")
        s.add(first)
        s.add(first)
        s.add(second)
        assertEquals(2, s.items.value.size)
        assertEquals(9L, s.change(first.id) { it.copy(triedAt = 9) }?.triedAt)
        assertEquals(second, s[second.id])
        assertNull(s.change("me:3") { it.copy(triedAt = 9) })
    }
}
