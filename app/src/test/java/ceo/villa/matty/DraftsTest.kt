package ceo.villa.matty

import ceo.villa.matty.ui.chat.Drafts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class DraftsTest {
    @After fun clear() { Drafts.clear(); Drafts.live.clear(); Drafts.of("") }

    @Test
    fun picksStayWithTheirDraftWhenItsBoxGoes() {
        // A new box for the same conversation (after the lock, or coming back to it) gets the
        // same chips the last one had; another conversation has its own.
        val chips = Drafts.uploads("c|")
        assertSame(chips, Drafts.uploads("c|"))
        assertNotSame(chips, Drafts.uploads("d|"))
        // Signing out forgets them.
        Drafts.forgetUploads()
        assertNotSame(chips, Drafts.uploads("c|"))
    }

    @Test
    fun mentionsJoinWithASpace() {
        assertEquals("@bob ", Drafts.join("", "@bob "))
        assertEquals("hey @bob ", Drafts.join("hey  ", "@bob "))
    }

    @Test
    fun quotesGoOnLinesOfTheirOwn() {
        assertEquals("> hi\n\n", Drafts.join("  ", "> hi\n\n", block = true))
        assertEquals("so\n\n> hi\n\n", Drafts.join("so ", "> hi\n\n", block = true))
    }

    @Test
    fun aDraftWithNoBoxIsWrittenAndAnnounced() {
        Drafts.map["c|"] = "draft"
        Drafts.append("c|", "> q\n\n", block = true)
        assertEquals("draft\n\n> q\n\n", Drafts.map["c|"])
        assertEquals(true, Drafts.added?.block)
        // The box made for it starts from that draft: it isn't added a second time.
        assertEquals("draft\n\n> q\n\n", Drafts.shownWith(Drafts.map["c|"]!!, Drafts.added!!, editing = false))
    }

    @Test
    fun aLiveBoxIsLeftToAddItItself() {
        // The box on screen adds it to what's typed there (which the saved draft may lag behind).
        Drafts.live += "c|"
        Drafts.map["c|"] = "old"
        Drafts.append("c|", "> q\n\n", block = true)
        assertEquals("old", Drafts.map["c|"])
        assertEquals("> q\n\n", Drafts.added?.text)
        assertEquals("typed\n\n> q\n\n", Drafts.shownWith("typed", Drafts.added!!, editing = false))
        assertEquals("a quote may go into an edit", "typed\n\n> q\n\n", Drafts.shownWith("typed", Drafts.added!!, editing = true))
    }

    @Test
    fun aMessageOfItsOwnStaysOutOfAnEdit() {
        // Cancelling the edit throws away what is in the box: words that are nowhere else can't be there.
        Drafts.live += "c|"
        Drafts.map["c|"] = "draft"
        Drafts.append("c|", "not sent", block = true, own = true)
        assertEquals(null, Drafts.shownWith("an older message", Drafts.added!!, editing = true))
        assertEquals("draft\n\nnot sent", Drafts.map["c|"])
    }

    @Test
    fun twoAccountsOnOneServerDontShareABox() {
        Drafts.of("alice")
        Drafts.map["c|"] = "from alice"
        val hers = Drafts.uploads("c|")
        Drafts.live += "c|"
        Drafts.append("c|", "more")
        Drafts.of("bob")
        assertEquals(null, Drafts.map["c|"])
        assertEquals(null, Drafts.added)
        assertNotSame("the server drops a file somebody else uploaded", hers, Drafts.uploads("c|"))
        Drafts.of("alice")
        assertEquals("from alice more", Drafts.map["c|"])
        assertSame(hers, Drafts.uploads("c|"))
        // The wipe at a sign-out leaves nobody's.
        Drafts.of("bob")
        Drafts.clear()
        Drafts.of("alice")
        assertEquals(null, Drafts.map["c|"])
        assertNotSame(hers, Drafts.uploads("c|"))
    }

    @Test
    fun aServerSignedOutOfTakesItsDraftsAndNoOthers() {
        Drafts.of("alice")
        Drafts.map["c|"] = "from alice"
        Drafts.append("c|", "more")
        Drafts.of("bob")
        Drafts.map["c|"] = "from bob"
        Drafts.append("c|", "more")
        Drafts.keepOnly(setOf("bob"))
        assertEquals("from bob more", Drafts.map["c|"])
        assertEquals("more", Drafts.added?.text)
        Drafts.of("alice")
        assertEquals(null, Drafts.map["c|"])
        Drafts.append("c|", "later")
        Drafts.keepOnly(setOf("bob"))
        assertEquals("nothing of a draft that is gone goes into a box", null, Drafts.added)
    }
}
