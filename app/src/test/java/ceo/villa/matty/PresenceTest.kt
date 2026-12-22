package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.service.BackgroundSocket
import ceo.villa.matty.service.BackgroundSocket.Plan
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Mattermost shows a person Offline only once their last connection closes: in the background the
 * chat socket is held and closed unless the background connection, a stream or a voice call needs
 * it, and while Matty is used it says the person is active.
 */
class PresenceTest {
    private fun plan(fg: Boolean = false, conn: Boolean = false, stream: Boolean = false, voice: Boolean = false, open: Boolean = true) =
        BackgroundSocket.plan(fg, conn, stream, voice, open)

    @Test fun inFrontTheSocketIsKeptWhateverRuns() {
        for (conn in listOf(false, true)) for (stream in listOf(false, true)) for (voice in listOf(false, true)) for (open in listOf(false, true)) {
            assertEquals(Plan.Keep, plan(fg = true, conn = conn, stream = stream, voice = voice, open = open))
        }
    }

    @Test fun inTheBackgroundTheStayConnectedServiceKeepsTheSocketAndItsReconnectLoop() {
        assertEquals(Plan.Keep, plan(conn = true))
        // A socket that dropped keeps being tried again, as before (Wi-Fi to mobile data).
        assertEquals(Plan.Keep, plan(conn = true, open = false))
    }

    @Test fun inTheBackgroundAStreamPlayingOnKeepsTheSocket() {
        assertEquals(Plan.Keep, plan(stream = true))
        assertEquals(Plan.Keep, plan(stream = true, open = false))
    }

    @Test fun inTheBackgroundAVoiceCallKeepsTheSocket() {
        assertEquals(Plan.Keep, plan(voice = true))
        assertEquals(Plan.Keep, plan(voice = true, open = false))
    }

    @Test fun inTheBackgroundWithNothingRunningAnOpenSocketIsHeldAndClosedAfter15Seconds() {
        assertEquals(Plan.CloseAfter(15_000L), plan())
        assertEquals(15_000L, BackgroundSocket.CLOSE_AFTER_MS)
    }

    @Test fun inTheBackgroundWithNothingRunningAClosedSocketIsOnlyHeld() {
        assertEquals(Plan.Hold, plan(open = false))
    }

    @Test fun aHeldSocketIsNotOpenedAgainAfterADrop() {
        assertTrue(MattermostSocket.reopensAfterDrop(wanted = true, held = false))
        assertFalse(MattermostSocket.reopensAfterDrop(wanted = true, held = true))
        assertFalse(MattermostSocket.reopensAfterDrop(wanted = false, held = false))
        assertFalse(MattermostSocket.reopensAfterDrop(wanted = false, held = true))
    }

    @Test fun theActiveFrameIsMattermostsAndNeverManual() {
        val obj = MattermostJson.parseToJsonElement(MattermostSocket.activeFrame(7)).jsonObject
        assertEquals("user_update_active_status", obj["action"]!!.jsonPrimitive.content)
        assertEquals(7L, obj["seq"]!!.jsonPrimitive.long)
        val data = obj["data"]!!.jsonObject
        assertTrue(data["user_is_active"]!!.jsonPrimitive.boolean)
        assertFalse(data["manual"]!!.jsonPrimitive.boolean)
        assertEquals(setOf("action", "seq", "data"), obj.keys)
        assertEquals(setOf("user_is_active", "manual"), data.keys)
    }

    @Test fun touchesSayActiveAtMostOnceAMinute() {
        val a = BackgroundSocket.Activity()
        assertTrue(a.interaction(1_000, foreground = true, live = true))
        assertFalse(a.interaction(1_500, foreground = true, live = true))
        assertFalse(a.interaction(60_999, foreground = true, live = true))
        assertTrue(a.interaction(61_000, foreground = true, live = true))
        assertEquals(60_000L, BackgroundSocket.ACTIVE_GAP_MS)
    }

    @Test fun neverFromTheBackgroundNorWithoutALiveSocket() {
        val a = BackgroundSocket.Activity()
        assertFalse(a.interaction(0, foreground = false, live = true))
        assertFalse(a.interaction(0, foreground = true, live = false))
        // Neither counts as a send: the first touch over a live socket in front still says it.
        assertTrue(a.interaction(1, foreground = true, live = true))
    }

    @Test fun comingToTheFrontSaysItAtOnceOverALiveSocketAndCountsAsTheMinutesOne() {
        val a = BackgroundSocket.Activity()
        assertTrue(a.interaction(0, foreground = true, live = true))
        // Ten seconds later Matty is back in front over a socket that stayed up: said at once.
        assertTrue(a.cameToFront(10_000, live = true))
        assertFalse(a.interaction(20_000, foreground = true, live = true))
        assertTrue(a.interaction(70_000, foreground = true, live = true))
        // A socket opened again on coming back says it by connecting: nothing is sent, nothing counted.
        val b = BackgroundSocket.Activity()
        assertFalse(b.cameToFront(0, live = false))
        assertTrue(b.interaction(1, foreground = true, live = true))
    }

    @Test fun aTouchSoonAfterComingToTheFrontSaysNothingMore() {
        val a = BackgroundSocket.Activity()
        assertTrue(a.cameToFront(0, live = true))
        assertFalse(a.interaction(30_000, foreground = true, live = true))
        assertTrue(a.interaction(60_000, foreground = true, live = true))
    }

    // The socket, the services and the session manager need a phone to run, so these hold the source itself.

    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    private fun source(path: String) = File(root, path).readText()

    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        val open = text.indexOf('{', start + signature.length - 1)
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) { '{' -> depth++; '}' -> if (--depth == 0) return text.substring(open, i + 1) }
        }
        error("unbalanced $signature")
    }

    @Test fun theSocketAsksTheHoldBeforeEveryNewAttempt() {
        val socket = source("data/api/MattermostSocket.kt")
        val dropped = body(socket, "private fun dropped(socket: WebSocket) {")
        assertTrue("if (!reopensAfterDrop(wanted, held)) return" in dropped)
        assertTrue("if (reopensAfterDrop(wanted, held) && ws == null) open()" in dropped)
        assertFalse("if (!wanted) return" in dropped)
        assertTrue("if (!reopensAfterDrop(wanted, held)) return" in body(socket, "fun kick() {"))
        val hold = body(socket, "fun hold() {")
        assertTrue("held = true" in hold && "retryJob?.cancel()" in hold)
        assertFalse("close(" in hold)
        val close = body(socket, "fun closeHeld() {")
        assertTrue("if (!held) return" in close && "ws?.close(1000, \"bye\")" in close)
        assertFalse("connectionId" in close)
        val resume = body(socket, "fun resume() {")
        assertTrue("held = false" in resume && "open()" in resume)
        assertTrue("held = false" in body(socket, "fun disconnect() {"))
        val active = body(socket, "fun sendActive(): Boolean {")
        assertTrue("SocketState.Connected" in active && "activeFrame(sendSeq.getAndIncrement())" in active)
    }

    @Test fun theServicesSayWhileTheyRun() {
        for (name in listOf("StreamService", "VoiceService")) {
            val s = source("plugins/villanet/$name.kt")
            assertTrue(name, "_runningFlow.value = true" in body(s, "override fun onCreate() {"))
            assertTrue(name, "_runningFlow.value = live != null" in body(s, "override fun onDestroy() {"))
            assertTrue(name, "val runningFlow: StateFlow<Boolean> = _runningFlow" in s)
        }
    }

    @Test fun aVideoBeingMadeSmallerDoesNotKeepTheSocket() {
        // Preparing and sending a video goes over HTTP: its service keeps Matty running, not connected.
        val app = source("MattyApp.kt")
        for (signature in listOf("private fun watchSocket() {", "private fun socketPlan(repo: ChatRepository): BackgroundSocket.Plan =")) {
            val text = if (signature.endsWith("{")) body(app, signature) else app.substring(app.indexOf(signature)).substringBefore("\n    /**")
            assertFalse(signature, "VideoWorkService" in text)
        }
        val work = source("service/VideoWorkService.kt")
        assertFalse("socket" in work.lowercase())
    }

    @Test fun theSessionFollowsThePlan() {
        val app = source("MattyApp.kt")
        val watch = body(app, "private fun watchSocket() {")
        assertTrue("combine(front, ConnectionService.running, StreamService.runningFlow, VoiceService.runningFlow, _current)" in watch)
        assertTrue("every change makes the socket follow the plan", ".collect { followSocket() }" in watch)
        assertTrue("watchSocket()" in body(app, "fun ensureActive(serverId: String? = null) {"))
        val follow = body(app, "private fun followSocket() {")
        assertTrue("BackgroundSocket.Plan.Keep -> repo.socket.resume()" in follow)
        assertTrue("BackgroundSocket.Plan.Hold -> repo.socket.hold()" in follow)
        assertTrue("delay(plan.ms)" in follow)
        val closeAfter = body(follow, "is BackgroundSocket.Plan.CloseAfter ->")
        val h = closeAfter.indexOf("repo.socket.hold()"); val d = closeAfter.indexOf("delay(plan.ms)")
        assertTrue("held at once, before the wait, so closeHeld closes it and a drop is not tried again", h in 0 until d)
        assertTrue("if (_current.value === repo && socketPlan(repo) != BackgroundSocket.Plan.Keep) repo.socket.closeHeld()" in follow)
        val fg = body(app, "fun onForeground(fg: Boolean) {")
        assertTrue("front.value = fg" in fg)
        val f = fg.indexOf("followSocket()"); val k = fg.indexOf("repo.socket.kick()"); val s = fg.indexOf("activity.cameToFront(")
        assertTrue("held socket let go before the kick, which a hold would refuse", f in 0 until k)
        assertTrue("said after the socket is followed", s > f)
        assertTrue("val live = repo.socket.state.value == SocketState.Connected" in fg)
        assertTrue("if (activity.cameToFront(SystemClock.elapsedRealtime(), live)) repo.socket.sendActive()" in fg)
        val touch = body(app, "fun onUserInteraction() {")
        assertTrue("activity.interaction(SystemClock.elapsedRealtime(), foreground && screenShown, live)" in touch)
        assertTrue("container.sessions.onUserInteraction()" in body(source("MainActivity.kt"), "override fun onUserInteraction() {"))
    }

    @Test fun nothingButTheScreenSaysActive() {
        val callers = root.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { "sendActive()" in it.readText() }.map { it.relativeTo(root).path }.toSet()
        assertEquals(setOf("MattyApp.kt", "data/api/MattermostSocket.kt"), callers)
        val app = source("MattyApp.kt")
        assertEquals(2, Regex("""sendActive\(\)""").findAll(app).count())
    }

    @Test fun stayConnectedSaysWhatItDoesToPresence() {
        assertTrue("While Matty stays connected, Mattermost shows you as Away instead of Offline." in source("ui/settings/SettingsScreen.kt"))
    }
}
