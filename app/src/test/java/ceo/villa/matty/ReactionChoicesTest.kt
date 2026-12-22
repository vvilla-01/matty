package ceo.villa.matty

import ceo.villa.matty.data.emoji.SkinTone
import ceo.villa.matty.data.session.DEFAULT_REACTIONS
import ceo.villa.matty.data.session.doubleTapEmoji
import ceo.villa.matty.data.session.pinsOf
import ceo.villa.matty.data.session.quickReactions
import ceo.villa.matty.data.session.withPin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reactions kept at hand: pinned for one server or for all, never one a server doesn't have. */
class ReactionChoicesTest {
    private val known = mapOf("+1" to "👍", "thumbsup" to "👍", "heart" to "❤", "joy" to "😂", "fire" to "🔥", "eyes" to "👀", "tada" to "🎉", "wave" to "👋", "cake" to "🍰")
    private val unicode: (String) -> String? = known::get
    private val same: (String) -> String = { known[it] ?: it }
    private fun names(own: List<String> = emptyList(), shared: List<String> = emptyList(), favourite: String? = "heart", recents: List<String> = emptyList(), customs: Map<String, String> = emptyMap()) =
        quickReactions(own, shared, favourite, recents, customs, unicode)

    @Test fun withNothingChosenTheUsualOnesStandThere() {
        assertEquals(listOf("heart", "+1", "joy", "fire", "eyes", "tada"), names().map { it.name })
        assertTrue(names().none { it.pinned || it.missing || it.shared })
    }

    @Test fun whatWasUsedLastComesBeforeTheUsualOnes() {
        assertEquals(listOf("heart", "cake", "wave", "+1", "joy", "fire"), names(recents = listOf("cake", "wave", "heart")).map { it.name })
    }

    @Test fun aPinKeepsItsPlaceAndGoesBeforeTheOneForAllServers() {
        val q = names(own = listOf("", "cake"), shared = listOf("wave", "fire", "eyes"))
        assertEquals(listOf("wave", "cake", "eyes"), q.take(3).map { it.name })
        assertTrue(q[1].pinned && !q[1].shared)
        assertTrue(q[0].shared && !q[0].pinned)
    }

    @Test fun noEmojiStandsTwiceUnderTwoNames() {
        val q = names(own = listOf("thumbsup"), recents = listOf("+1"))
        assertEquals(1, q.count { known[it.name] == "👍" })
        assertEquals(6, q.size)
    }

    @Test fun aServersOwnEmojiIsKeptByItsIdAndNotSwappedSilentlyWhenItIsGone() {
        assertEquals("party_new", names(own = listOf("@e1"), customs = mapOf("party_new" to "e1"))[0].name)
        val gone = names(own = listOf("@e1"))[0]
        assertTrue(gone.pinned && gone.missing)
        assertEquals("heart", gone.name)
        assertEquals("another server's has no place here", listOf("heart"), names(recents = listOf("party")).take(1).map { it.name })
    }

    @Test fun pinningMovesAnEmojiRatherThanDoublingIt() {
        assertEquals(listOf("", "", "+1"), withPin(listOf("+1"), 2, "thumbsup", same).map { if (it == "thumbsup") "+1" else it })
        assertEquals("nothing pinned is nothing kept", emptyList<String>(), withPin(listOf("+1"), 0, "", same))
        assertEquals(listOf("+1"), withPin(listOf("+1"), -1, "heart", same))
        assertEquals(listOf("+1"), withPin(listOf("+1"), 6, "heart", same))
    }

    @Test fun whatWasKeptIsReadBack() {
        assertEquals(emptyList<String>(), pinsOf(null))
        assertEquals(listOf("", "+1", "@e1"), pinsOf(",+1,@e1"))
        assertEquals(6, pinsOf("a,b,c,d,e,f,g,h").size)
        assertEquals(6, DEFAULT_REACTIONS.size)
    }

    @Test fun theDoubleTapHasOneOfItsOwnPerServer() {
        val customs = mapOf("party" to "e1")
        assertEquals("party", doubleTapEmoji("@e1", "fire", customs, unicode))
        assertNull("gone: another has to be chosen", doubleTapEmoji("@e2", "fire", customs, unicode))
        assertEquals("fire", doubleTapEmoji(null, "fire", customs, unicode))
        assertEquals("chosen on another server, before each had its own", "heart", doubleTapEmoji(null, "blob", customs, unicode))
        assertEquals("party", doubleTapEmoji(null, "party", customs, unicode))
    }

    @Test fun aToneIsOnlyForEmojiThatComeInTones() {
        val toned = setOf("wave_medium_light_skin_tone", "wave_dark_skin_tone")
        assertEquals("wave_medium_light_skin_tone", SkinTone.MediumLight.of("wave") { it in toned })
        assertEquals("heart", SkinTone.Dark.of("heart") { it in toned })
        assertEquals("wave", SkinTone.Plain.of("wave") { true })
        assertEquals("already in a tone", "wave_dark_skin_tone", SkinTone.Dark.of("wave_dark_skin_tone") { it in toned })
        assertEquals(SkinTone.Dark, SkinTone.saved("dark"))
        assertEquals(SkinTone.Plain, SkinTone.saved("purple"))
        assertEquals(SkinTone.Plain, SkinTone.saved(null))
        assertFalse(SkinTone.entries.map { it.label }.any { it.isBlank() })
    }
}
