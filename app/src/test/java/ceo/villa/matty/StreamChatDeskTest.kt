package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chat of the stream being watched as it is held: when the server is asked, and what becomes of a message on its way. */
class StreamChatDeskTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private var clock = 1_790_000_000_000L

    @After fun over() = scope.cancel()

    private fun post(id: String, at: Long = clock, message: String = id, user: String = "ana", key: String = "") =
        VnChatPost(id = id, createAt = at, updateAt = at, userId = user, message = message, pendingPostId = key)

    private fun refused(code: String, words: String = "No: $code.") = VillaNetException(code, words, 409, words, 0)

    private inner class Port : StreamChatDesk.Port {
        val asked = mutableListOf<String>()
        val notices = mutableListOf<String>()
        val met = mutableListOf<String>()
        var chat = VnStreamChat("h", "r1", posts = listOf(post("a", 1)))
        var onRead: suspend (String?) -> VillaNetApi.Tagged<VnStreamChat>? = { VillaNetApi.Tagged(chat, "t") }
        var onSay: suspend (String, String) -> VnChatPost? = { message, key -> post("said", message = message, user = "me", key = key) }
        var onChange: suspend () -> VnChatPost? = { null }
        override val myId = "me"
        override suspend fun read(handle: String, tag: String?): VillaNetApi.Tagged<VnStreamChat>? { asked += "read $handle ${tag ?: "-"}"; return onRead(tag) }
        override suspend fun say(handle: String, message: String, key: String): VnChatPost? { asked += "say $handle $message"; return onSay(message, key) }
        override suspend fun edit(handle: String, id: String, message: String): VnChatPost? { asked += "edit $handle $id $message"; return onChange() }
        override suspend fun delete(handle: String, id: String) { asked += "delete $handle $id"; onChange() }
        override suspend fun react(handle: String, id: String, emoji: String, on: Boolean): VnChatPost? { asked += "react $handle $id $emoji $on"; return onChange() }
        override fun words(failure: String, e: Throwable) = sentenceOf(e) ?: failure
        override fun notice(words: String) { notices += words }
        override fun meet(posts: List<VnChatPost>) { met += posts.map { it.id } }
        override fun now() = clock
        fun reads() = asked.filter { it.startsWith("read") }
    }

    private val port = Port()
    private val desk = StreamChatDesk(scope, port)
    private val eye = Any()
    private val t get() = desk.talk.value
    private val ids get() = t.posts.map { it.id }

    @Test
    fun nothingIsAskedUnlessSomebodyLooks() {
        desk.ask()
        desk.heard(ChatNews("h", "r1", post("x"), null))
        assertEquals(emptyList<String>(), port.asked)
        desk.look(eye, "h")
        assertEquals(listOf("read h -"), port.asked)
        assertEquals(listOf("a"), ids)
        assertEquals("their names are asked for", listOf("a"), port.met)
        desk.ask()
        assertEquals("the copy it has", "read h t", port.asked.last())
        desk.away(eye)
        desk.ask()
        desk.foreground(false)
        desk.foreground(true)
        assertEquals(2, port.asked.size)
    }

    @Test
    fun awayFromTheAppItWaitsAndComesBackWithARead() {
        desk.look(eye, "h")
        desk.foreground(false)
        desk.ask()
        assertEquals(1, port.reads().size)
        desk.foreground(true)
        assertEquals(2, port.reads().size)
        assertEquals("what was there stays meanwhile", listOf("a"), ids)
    }

    @Test
    fun twoPlacesShowItWhileTheWindowTurns() {
        val other = Any()
        desk.look(eye, "h")
        desk.look(other, "h")
        desk.away(eye)
        desk.ask()
        assertEquals(3, port.reads().size)
    }

    @Test
    fun anotherStreamsChatHasNothingOfThisOne() {
        desk.look(eye, "h")
        desk.say("hi")
        port.chat = VnStreamChat("other", "r9")
        desk.look(eye, "other")
        assertEquals("other", desk.handle)
        assertTrue(t.loaded && t.posts.isEmpty() && t.waiting.isEmpty())
        assertEquals("nor its tag", "read other -", port.asked.last())
        desk.heard(ChatNews("h", "r1", post("late"), null))
        assertEquals(emptyList<String>(), ids)
    }

    @Test
    fun whatIsToldWhileAReadIsOutIsKept() {
        val answer = CompletableDeferred<VillaNetApi.Tagged<VnStreamChat>?>()
        desk.look(eye, "h")
        port.onRead = { answer.await() }
        desk.ask()
        desk.heard(ChatNews("h", "r1", post("b"), null))
        desk.heard(ChatNews("h", "r1", null, "a"))
        desk.heard(ChatNews("h", "r1", post("a", 1), null))
        assertEquals("deleted stays deleted", listOf("b"), ids)
        answer.complete(VillaNetApi.Tagged(port.chat, "t2"))
        assertEquals(listOf("b"), ids)
    }

    @Test
    fun aMessageWhoseDeletionWasNotToldOfDoesNotStay() {
        // The server says "nothing has changed" to whoever names the answer it would give again.
        port.onRead = { if (it == "t") null else VillaNetApi.Tagged(port.chat, "t") }
        desk.look(eye, "h")
        desk.heard(ChatNews("h", "r1", post("b"), null))
        assertEquals(listOf("a", "b"), ids)
        desk.ask()
        assertEquals("what it has is no longer that answer", "read h -", port.asked.last())
        assertEquals("it came and went, and the chat is as it was", listOf("a"), ids)
        desk.ask()
        assertEquals("now it is", "read h t", port.asked.last())
    }

    @Test
    fun neitherDoesOneThatCameWhileAReadWasOut() {
        val answer = CompletableDeferred<Unit>()
        desk.look(eye, "h")
        desk.delete("a")
        port.onRead = { answer.await(); if (it == "t") null else VillaNetApi.Tagged(port.chat, "t") }
        port.chat = port.chat.copy(posts = listOf(post("c", 3)))
        desk.ask()
        desk.heard(ChatNews("h", "r1", post("b"), null))
        answer.complete(Unit)
        assertEquals("the answer is older than it", listOf("c", "b"), ids)
        desk.ask()
        assertEquals(listOf("c"), ids)
    }

    @Test
    fun whatThePhoneDidItselfIsNotTheLastAnswerEither() = runBlocking {
        desk.look(eye, "h")
        desk.say("hi")
        desk.ask()
        assertEquals("read h -", port.asked.last())
        port.onChange = { post("a", 1, "better").copy(updateAt = 9, editAt = 9) }
        desk.edit("a", "better")
        desk.ask()
        assertEquals("read h -", port.asked.last())
        desk.react("a", "tada")
        desk.ask()
        assertEquals("read h -", port.asked.last())
        desk.delete("a")
        desk.ask()
        assertEquals("read h -", port.asked.last())
        desk.ask()
        assertEquals("read h t", port.asked.last())
    }

    @Test
    fun whoeverWasAwayGetsTheChatAsItIsNow() {
        // A full page, and an older message above it that an earlier page had.
        port.chat = VnStreamChat("h", "r1", posts = List(CHAT_PAGE) { post("p$it", 100L + it) })
        desk.look(eye, "h")
        desk.heard(ChatNews("h", "r1", post("old", 50), null))
        assertEquals("old", ids.first())
        desk.ask()
        assertEquals("above the page it stays while every change is told of", "old", ids.first())
        listOf<() -> Unit>(
            { desk.back() },
            { desk.foreground(false); desk.foreground(true) },
            { desk.away(eye); desk.look(eye, "h") },
        ).forEach {
            desk.heard(ChatNews("h", "r1", post("old", 50), null))
            it()
            assertEquals("read h -", port.asked.last())
            assertEquals("p0", ids.first())
        }
    }

    @Test
    fun aReadThatFailedAfterTheWayBackIsMadeUpFor() {
        port.chat = VnStreamChat("h", "r1", posts = List(CHAT_PAGE) { post("p$it", 100L + it) })
        desk.look(eye, "h")
        desk.heard(ChatNews("h", "r1", post("old", 50), null))
        port.onRead = { throw java.io.IOException("no network") }
        desk.back()
        assertEquals("old", ids.first())
        port.onRead = { VillaNetApi.Tagged(port.chat, "t") }
        desk.ask()
        assertEquals("p0", ids.first())
    }

    @Test
    fun soIsOneThatFailedWhileNothingWasMissedYet() {
        port.chat = VnStreamChat("h", "r1", posts = List(CHAT_PAGE) { post("p$it", 100L + it) })
        desk.look(eye, "h")
        desk.heard(ChatNews("h", "r1", post("old", 50), null))
        // The server stops telling whoever hasn't asked for a while.
        port.onRead = { throw refused("store") }
        desk.ask()
        assertEquals("old", ids.first())
        port.onRead = { VillaNetApi.Tagged(port.chat, "t") }
        desk.ask()
        assertEquals("read h -", port.asked.last())
        assertEquals("p0", ids.first())
        desk.ask()
        assertEquals("read h t", port.asked.last())
    }

    @Test
    fun aDeletedMessageIsNotBroughtBackByALateAnswer() = runBlocking {
        listOf<() -> Unit>(
            { desk.say("hi") },
            { desk.react("b", "tada") },
            { scope.launch { desk.edit("b", "better") } },
        ).forEach { doing ->
            desk.begin()
            port.onRead = { VillaNetApi.Tagged(port.chat, "t") }
            desk.look(eye, "h")
            desk.heard(ChatNews("h", "r1", post("b"), null))
            val answer = CompletableDeferred<VnChatPost?>()
            port.onChange = { answer.await() }
            port.onSay = { _, _ -> answer.await() }
            doing()
            desk.heard(ChatNews("h", "r1", null, "b"))
            // A read in between, which knows nothing of the deletion either.
            desk.ask()
            desk.heard(ChatNews("h", "r1", post("b", message = "worse"), null))
            answer.complete(post("b", message = "better", user = "me"))
            assertEquals(listOf("a"), ids)
        }
    }

    @Test
    fun whileNothingCanBeReadOnlyTheBeatAsks() {
        port.onRead = { throw refused("store", "The chat can't be read just now.") }
        desk.look(eye, "h")
        repeat(20) { desk.heard(ChatNews("h", "r1", post("n$it", 10L + it), null)) }
        assertEquals(1, port.reads().size)
        port.onRead = { VillaNetApi.Tagged(port.chat, "t") }
        desk.ask()
        assertEquals("a", ids.first())
        assertTrue(t.loaded)
    }

    @Test
    fun askedAgainWhileAReadIsOutItReadsOnceMore() {
        val answer = CompletableDeferred<Unit>()
        port.onRead = { answer.await(); VillaNetApi.Tagged(port.chat, "t") }
        desk.look(eye, "h")
        desk.ask()
        desk.ask()
        assertEquals(1, port.reads().size)
        answer.complete(Unit)
        assertEquals("once, however often", 2, port.reads().size)
    }

    @Test
    fun theFirstMessageOfAChatThatHadNone() {
        port.chat = VnStreamChat("h", "", moderate = true)
        desk.look(eye, "h")
        assertEquals("", t.room)
        port.chat = VnStreamChat("h", "r1", moderate = true, posts = listOf(post("first")))
        desk.heard(ChatNews("h", "r1", post("first"), null))
        assertEquals(listOf("first"), ids)
        assertEquals("r1", t.room)
        assertTrue(t.moderate)
        assertEquals("read without a tag: it is another chat", "read h -", port.asked.last())
    }

    @Test
    fun aChatThatEndedAndBeganAgainIsANewOne() {
        desk.look(eye, "h")
        port.chat = VnStreamChat("h", "r2", posts = listOf(post("z")))
        desk.heard(ChatNews("h", "r2", post("z"), null))
        assertEquals("nothing of the one before", listOf("z"), ids)
    }

    @Test
    fun aChatThatIsDeletedEveryDayGoesAtOnceAndKeepsWhatIsOnItsWay() {
        port.chat = VnStreamChat("h", "r1", clears = 500, posts = listOf(post("a"), post("b")))
        port.onSay = { _, _ -> throw refused("locked") }
        desk.look(eye, "h")
        desk.say("good morning")
        port.onRead = { throw refused("locked") }
        desk.heard(ChatNews("h", "", null, "r1"))
        assertEquals("gone before anything is read again", emptyList<String>(), ids)
        assertEquals("", t.room)
        assertEquals("it still says when", 500L, t.clears)
        assertEquals("the same people read it", listOf("good morning"), t.waiting.map { it.message })
        // A chat that isn't any more, because its admin switched that off.
        port.chat = VnStreamChat("h", "r2", posts = listOf(post("z")))
        port.onRead = { VillaNetApi.Tagged(port.chat, null) }
        desk.ask()
        assertEquals(listOf("z") to 0L, ids to t.clears)
    }

    @Test
    fun whatComesLateOfADayThatIsOverStaysAway() {
        val read = CompletableDeferred<VillaNetApi.Tagged<VnStreamChat>?>()
        val said = CompletableDeferred<VnChatPost?>()
        val reacted = CompletableDeferred<VnChatPost?>()
        val yesterday = VnStreamChat("h", "r1", clears = 500, posts = listOf(post("a", 1), post("b", 2)))
        port.chat = yesterday
        desk.look(eye, "h")
        port.onSay = { _, _ -> said.await() }
        port.onChange = { reacted.await() }
        port.onRead = { read.await() }
        desk.say("across")
        desk.react("a", "tada")
        desk.ask()
        desk.heard(ChatNews("h", "", null, "r1", clears = 900))
        desk.heard(ChatNews("h", "r1", post("c", 3), null))
        assertEquals(emptyList<String>() to 900L, ids to t.clears)
        reacted.complete(post("a", 1).copy(updateAt = 9))
        assertEquals("the answer to a reaction", emptyList<String>(), ids)

        // The read that was out has the old chat, and the one after it today's, with the message in it.
        port.chat = VnStreamChat("h", "r2", clears = 900, posts = listOf(post("m", 20, "across", "me")))
        port.onRead = { VillaNetApi.Tagged(port.chat, "t2") }
        val before = port.reads().size
        read.complete(VillaNetApi.Tagged(yesterday, "t1"))
        assertEquals(listOf("m") to "r2", ids to t.room)
        assertEquals(before + 1, port.reads().size)
        said.complete(post("old", 3, "across", "me"))
        assertEquals("where a message went is read, not guessed", listOf("m"), ids)
        assertEquals(before + 2, port.reads().size)
        assertTrue(t.waiting.isEmpty())

        // The word of it comes after the first message of the new day.
        desk.heard(ChatNews("h", "", null, "r1", clears = 900))
        assertEquals(listOf("m") to "r2", ids to t.room)
    }

    /** Between the hour and the server's next look nobody has been told that the day is over, and once somebody has begun the next chat nobody is. */
    @Test
    fun theFirstMessageOfTheDayIsAMessageLikeAnyOther() {
        for (before in listOf(VnStreamChat("h", "r1", clears = 900, posts = listOf(post("a", 1))), VnStreamChat("h", "", clears = 900))) for (answerFirst in listOf(true, false)) {
            val case = "${before.room} $answerFirst"
            desk.begin()
            port.onRead = { VillaNetApi.Tagged(port.chat, "t1") }
            port.chat = before
            desk.look(eye, "h")
            val said = CompletableDeferred<VnChatPost?>()
            val read = CompletableDeferred<VillaNetApi.Tagged<VnStreamChat>?>()
            port.onSay = { _, key -> said.await()?.copy(pendingPostId = key) }
            port.onRead = { read.await() }
            desk.say("morning")
            val m = post("m", 20, "morning", "me")
            val told = { desk.heard(ChatNews("h", "r2", m, null)) }
            if (answerFirst) { said.complete(m); told() } else { told(); said.complete(m) }
            port.chat = VnStreamChat("h", "r2", clears = 900, posts = listOf(m))
            port.onRead = { VillaNetApi.Tagged(port.chat, "t3") }
            assertEquals(case, listOf("m"), ids)
            read.complete(VillaNetApi.Tagged(port.chat, "t2"))
            assertEquals(case, listOf("m") to "r2", ids to t.room)
            desk.heard(ChatNews("h", "r2", m.copy(message = "changed", updateAt = 30), null))
            assertEquals(case, listOf("changed"), t.posts.map { it.message })
            port.onChange = { m.copy(message = "changed by me", updateAt = 40) }
            runBlocking { desk.edit("m", "changed by me") }
            assertEquals(case, listOf("changed by me"), t.posts.map { it.message })
        }
    }

    @Test
    fun aReadFromBeforeTodaysChatBeganDoesNotTakeItAway() {
        // One that was asked before the day was over, or between it and the first message.
        val yesterday = VnStreamChat("h", "r1", clears = 900, posts = listOf(post("a", 1)))
        for (known in listOf(true, false)) {
            desk.begin()
            port.onRead = { VillaNetApi.Tagged(port.chat, "t1") }
            port.chat = yesterday
            desk.look(eye, "h")
            val read = CompletableDeferred<VillaNetApi.Tagged<VnStreamChat>?>()
            port.onRead = { read.await() }
            if (known) desk.heard(ChatNews("h", "", null, "r1", 1800)) else desk.ask()
            desk.heard(ChatNews("h", "r2", post("m", 20), null))
            assertEquals(listOf("m"), ids)
            // And the next one fails.
            port.onRead = { throw refused("store") }
            read.complete(VillaNetApi.Tagged(if (known) VnStreamChat("h", "", clears = 1800) else yesterday, "t2"))
            assertEquals("$known", listOf("m") to "r2", ids to t.room)
            port.onRead = { VillaNetApi.Tagged(VnStreamChat("h", "r2", clears = 1800, posts = listOf(post("m", 20), post("n", 21))), "t3") }
            desk.ask()
            assertEquals(listOf("m", "n"), ids)
        }
    }

    @Test
    fun whatBeganAChatThatIsOverStaysAwayToo() {
        for (reaction in listOf(false, true)) {
            desk.begin()
            port.onRead = { VillaNetApi.Tagged(port.chat, "t1") }
            port.chat = VnStreamChat("h", "", clears = 900)
            desk.look(eye, "h")
            val answer = CompletableDeferred<VnChatPost?>()
            port.onSay = { _, _ -> answer.await() }
            port.onChange = { answer.await() }
            val m = post("m", 20, "night", "me")
            if (!reaction) desk.say("night")
            desk.heard(ChatNews("h", "r1", m.copy(pendingPostId = t.waiting.firstOrNull()?.key.orEmpty()), null))
            if (reaction) desk.react("m", "tada")
            desk.heard(ChatNews("h", "", null, "r1", 1800))
            assertEquals(emptyList<String>(), ids)
            port.onRead = { null }
            answer.complete(m.copy(updateAt = 30))
            assertEquals("$reaction", emptyList<String>(), ids)
        }
    }

    @Test
    fun whatWasToldOfBeforeTheFirstAnswerGoesWithItsDay() {
        port.onRead = { throw refused("store") }
        desk.look(eye, "h")
        desk.heard(ChatNews("h", "r1", post("a", 1), null))
        assertEquals(listOf("a"), ids)
        desk.heard(ChatNews("h", "", null, "r1", 1800))
        assertEquals(emptyList<String>(), ids)
        desk.heard(ChatNews("h", "r2", post("z", 20), null))
        assertEquals(listOf("z"), ids)
    }

    @Test
    fun anAnswerOfYesterdayIsNotForToday() {
        port.chat = VnStreamChat("h", "r1", clears = 900, posts = listOf(post("a", 1)))
        desk.look(eye, "h")
        val reacted = CompletableDeferred<VnChatPost?>()
        port.onChange = { reacted.await() }
        desk.react("a", "tada")
        port.chat = VnStreamChat("h", "r2", clears = 900, posts = listOf(post("z", 20)))
        desk.ask()
        reacted.complete(post("a", 1).copy(updateAt = 9))
        assertEquals(listOf("z"), ids)
    }

    @Test
    fun aChatThatIsOverBeforeItWasReadOnceIsReadAgain() {
        val read = CompletableDeferred<VillaNetApi.Tagged<VnStreamChat>?>()
        port.onRead = { read.await() }
        desk.look(eye, "h")
        desk.heard(ChatNews("h", "", null, "r1", clears = 900))
        port.onRead = { VillaNetApi.Tagged(VnStreamChat("h", "", clears = 900), "t2") }
        read.complete(VillaNetApi.Tagged(port.chat, "t1"))
        assertTrue(t.loaded)
        assertEquals(emptyList<String>() to "", ids to t.room)
        assertEquals(2, port.reads().size)
    }

    @Test
    fun aMessageShowsAtOnceAndIsThereOnce() {
        val answer = CompletableDeferred<VnChatPost?>()
        desk.look(eye, "h")
        port.onSay = { _, _ -> answer.await() }
        desk.say("hi")
        val one = t.waiting.single()
        assertNull(one.trouble)
        // The event is faster than the answer.
        desk.heard(ChatNews("h", "r1", post("b", message = "hi", user = "me", key = one.key), null))
        assertEquals(listOf("a", "b"), ids)
        assertEquals(emptyList<ChatWaiting>(), t.waiting)
        answer.complete(post("b", message = "hi", user = "me", key = one.key))
        assertEquals(listOf("a", "b"), ids)
        port.onSay = { m, k -> post("c", clock + 1, m, "me", k) }
        desk.say("ho")
        assertEquals("the answer is faster", listOf("a", "b", "c"), ids)
        assertEquals(emptyList<ChatWaiting>(), t.waiting)
    }

    @Test
    fun twoOfTheSameMomentAreTwo() {
        desk.look(eye, "h")
        port.onSay = { _, _ -> kotlinx.coroutines.awaitCancellation() }
        desk.say("hi")
        desk.say("hi")
        assertEquals(2, t.waiting.map { it.key }.toSet().size)
    }

    @Test
    fun aRefusedMessageSaysWhyAndCanGoAgain() {
        desk.look(eye, "h")
        port.onSay = { _, _ -> throw refused("not_watching", "You can chat while you watch the stream.") }
        desk.say("hi")
        val one = t.waiting.single()
        assertEquals("You can chat while you watch the stream.", one.trouble)
        port.onSay = { m, k -> post("b", message = m, user = "me", key = k) }
        desk.sendAgain(one.id)
        assertEquals(emptyList<ChatWaiting>(), t.waiting)
        assertEquals(listOf("a", "b"), ids)
        desk.sendAgain(one.id)
        assertEquals("gone: nothing to send", 2, port.asked.count { it.startsWith("say") })
        port.onSay = { _, _ -> throw java.io.IOException("no network") }
        desk.say("ho")
        desk.giveUp(t.waiting.single().id)
        assertEquals(emptyList<ChatWaiting>(), t.waiting)
    }

    @Test
    fun aReadThatFailedIsSaidOnlyWhereThereIsNothingToShow() {
        port.onRead = { throw refused("store", "The chat can't be read just now.") }
        desk.look(eye, "h")
        assertEquals("The chat can't be read just now.", t.trouble)
        port.onRead = { VillaNetApi.Tagged(port.chat, "t") }
        desk.ask()
        assertNull(t.trouble)
        port.onRead = { throw java.io.IOException("no network") }
        desk.ask()
        assertNull(t.trouble)
        assertEquals(listOf("a"), ids)
    }

    @Test
    fun aReactionIsShownAtOnceAndTakenBackWhenRefused() {
        desk.look(eye, "h")
        val answer = CompletableDeferred<Unit>()
        port.onChange = { answer.await(); throw refused("gone", "That message is gone.") }
        desk.react("a", "tada")
        assertTrue(t.reactedBy("a", "me", "tada"))
        answer.complete(Unit)
        assertFalse(t.reactedBy("a", "me", "tada"))
        assertEquals(listOf("That message is gone."), port.notices)
        port.onChange = { null }
        desk.react("a", "tada")
        desk.react("a", "tada")
        assertEquals(listOf("react h a tada true", "react h a tada true", "react h a tada false"), port.asked.filter { it.startsWith("react") })
    }

    @Test
    fun aDeletedMessageGoesWhenTheServerSaysSo() {
        desk.look(eye, "h")
        port.onChange = { throw refused("not_yours", "It isn't yours.") }
        desk.delete("a")
        assertEquals(listOf("a"), ids)
        assertEquals(listOf("It isn't yours."), port.notices)
        port.onChange = { null }
        desk.delete("a")
        assertEquals(emptyList<String>(), ids)
    }

    @Test
    fun anEditThrowsWhatIsInTheWayForTheMessageBox() = runBlocking {
        desk.look(eye, "h")
        port.onChange = { post("a", 1, "better").copy(updateAt = 9, editAt = 9) }
        desk.edit("a", "better")
        assertEquals("better", t.posts.single().message)
        port.onChange = { throw refused("gone") }
        assertTrue(runCatching { desk.edit("a", "worse") }.exceptionOrNull() is VillaNetException)
        assertEquals("better", t.posts.single().message)
    }

    @Test
    fun whenItIsOverNothingIsLeft() {
        desk.look(eye, "h")
        desk.say("hi")
        desk.begin()
        assertEquals(StreamTalk(), t)
        desk.ask()
        val asked = port.asked.size
        desk.close()
        desk.foreground(true)
        assertEquals(asked, port.asked.size)
    }

    @Test
    fun anAnswerForAStreamLeftMeanwhileIsDropped() {
        desk.look(eye, "h")
        val answer = CompletableDeferred<VnChatPost?>()
        port.onSay = { _, _ -> answer.await() }
        desk.say("hi")
        desk.begin("other")
        answer.complete(post("b", user = "me"))
        assertEquals(StreamTalk("other"), t)
    }

    @Test
    fun itsBoxIsInViewWhileItIsShown() {
        assertFalse(desk.inView)
        desk.look(eye, "h")
        assertTrue(desk.inView)
        desk.foreground(false)
        assertTrue("under another window it is there still", desk.inView)
        desk.away(eye)
        assertFalse("folded away, or under another tab", desk.inView)
        desk.look(eye, "h")
        desk.close()
        assertFalse(desk.inView)
    }
}
