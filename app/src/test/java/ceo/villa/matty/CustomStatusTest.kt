package ceo.villa.matty

import ceo.villa.matty.data.api.CustomStatus
import ceo.villa.matty.data.api.User
import ceo.villa.matty.ui.profile.STATUS_DURATIONS
import ceo.villa.matty.ui.profile.expiryFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** What the custom status dialog asks Mattermost for: it refuses a status whose duration it doesn't know, or one without the end that belongs to it. */
class CustomStatusTest {
    /** Mattermost's `validCustomStatusDuration`, and the empty one, which is for a status that stays. */
    private val taken = setOf("", "thirty_minutes", "one_hour", "four_hours", "today", "this_week", "date_and_time")

    @Test fun everyChoiceIsOneTheServerTakes() {
        assertTrue(taken.containsAll(STATUS_DURATIONS.map { it.first }))
        assertEquals("Never", STATUS_DURATIONS.first { it.first.isEmpty() }.second)
    }

    @Test fun onlyAStatusThatStaysHasNoEnd() {
        STATUS_DURATIONS.forEach { (duration, label) ->
            val end = expiryFor(duration)
            if (duration.isEmpty()) assertNull(label, end)
            else assertTrue(label, Instant.parse(end!!).isAfter(Instant.now().minusSeconds(1)))
        }
    }

    @Test fun everyEmojiThereIsShowsInAStatus() {
        fun shown(emoji: String) = User("u1", "kim", props = mapOf("customStatus" to """{"emoji":"$emoji","text":"away"}""")).customStatus?.emoji
        val names = File("src/main/assets/emoji.tsv").readLines().flatMap { it.split('\t')[1].split(',') }
        assertEquals("the longest", 72, names.maxOf { it.length })
        for (name in names) assertEquals(name, shown(name))
    }

    @Test fun aStatusThatStaysIsShownAsTheServerSendsItBack() {
        assertTrue(CustomStatus("coffee", "Q6", duration = "", expiresAt = "0001-01-01T00:00:00Z").isActive())
    }
}
