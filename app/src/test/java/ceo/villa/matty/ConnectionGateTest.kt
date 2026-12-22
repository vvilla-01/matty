package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.User
import ceo.villa.matty.push.PushFacts
import ceo.villa.matty.push.PushLine
import ceo.villa.matty.push.PushRegistration
import ceo.villa.matty.push.PushSide
import ceo.villa.matty.push.Stop
import ceo.villa.matty.service.ConnectionService
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.concurrent.thread

/**
 * Matty stays connected in the background only while the setting is on and push does not work
 * for the live server, "works" being exactly what Settings shows as working, and Mattermost
 * pushing to the person at all. One gate decides it, and every start and stop goes through it.
 */
class ConnectionGateTest {
    private val ntfy = "io.heckel.ntfy"
    private val endpoint = "https://ntfy.example.com/upabc?up=1"
    private val asking = PushRegistration(
        serverId = "s1", distributor = ntfy, token = "t0", vapid = "B" + "A".repeat(86), description = "Chat",
        p256dh = "pub", sealedKey = "k", sealedAuth = "a",
    )
    private val confirmed = asking.on(PushRegistration.Event.NewEndpoint(endpoint)) { "t1" }.registration!!
        .on(PushRegistration.Event.ServerConfirmed(endpoint)) { "t1" }.registration!!
    private val heard = PushSide(offer = PushSide.OFFER_ON, state = "confirmed", host = "ntfy.example.com")

    private fun facts(
        on: Boolean = true, installed: List<String> = listOf(ntfy), chosen: String? = ntfy, permitted: Boolean = true,
        stop: Stop? = null, side: PushSide = heard, registration: PushRegistration? = confirmed,
        chosenInstalled: Boolean = chosen != null && chosen in installed,
    ) = PushFacts(on, installed, chosen, "ntfy", permitted, stop, side, registration, 1, 1, chosenInstalled)

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    private fun source(path: String) = File(main, path).readText()

    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        val open = text.indexOf('{', start)
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) { '{' -> depth++; '}' -> if (--depth == 0) return text.substring(open, i + 1) }
        }
        error("unbalanced $signature")
    }

    /** A function with an expression body: from [signature] to the blank line after it. */
    private fun expression(text: String, signature: String): String {
        val start = text.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        return text.substring(start).substringBefore("\n\n")
    }

    private fun inOrder(text: String, vararg parts: String) {
        var at = -1
        for (p in parts) {
            val i = text.indexOf(p, at + 1)
            assertTrue("\"$p\" after the one before it", i > at)
            at = i
        }
    }

    /** A live session as the watcher sees it: its server's push and its person's Mattermost mobile push. */
    private class Live(val name: String, push: PushFacts) {
        val facts = MutableStateFlow(push)
        val mobilePush = MutableStateFlow<String?>(null)
    }

    /**
     * The watcher's pipeline as SessionManager builds it, with the service as sync drives it,
     * through the real [ConnectionService.move], [ConnectionService.Starts] and
     * [ConnectionService.relabel]: a start is refused in the background unless the service
     * already runs, and every start is refused while [refusing]; one Android accepts runs
     * onStartCommand. [title] is the server its notification names while it shows one.
     */
    private class Rig(live: Live?, setting: Boolean, var front: Boolean, var running: Boolean = false) {
        val changes = MutableStateFlow(0L)
        val setting = MutableStateFlow(setting)
        val live = MutableStateFlow(live)
        val words = mutableListOf<Boolean>()
        var title: String? = if (running) live?.name else null
        /** The names sync posted again on the notification of a service it left as it was. */
        val reposted = mutableListOf<String>()
        var startsAsked = 0
        /** Android refuses every start, whether or not the service runs. */
        var refusing = false
        private val starts = ConnectionService.Starts()
        private var inRun = false
        private var stopAsked = false

        private fun covers(repo: Live) = PushLine.works(repo.facts.value, repo.mobilePush.value)

        /** What sync decides from the live session, the setting and push. */
        fun move(enabled: Boolean): ConnectionService.Move {
            val repo = live.value
            return ConnectionService.move(
                enabled, live = repo != null, setting = setting.value,
                covers = repo != null && covers(repo), meKnown = repo?.mobilePush?.value != null,
            )
        }

        fun sync(enabled: Boolean) = starts.sync(
            move(enabled),
            start = { startsAsked++; if (refusing || (!front && !running)) error("refused in the background"); onStartCommand(restart = false) {} },
            stop = { if (inRun) stopAsked = true else { running = false; title = null } },
            relabel = { ConnectionService.relabel(running, live.value!!.name) { reposted += it; title = it } },
        )

        /** onStartCommand: the app starts inside the run ([startApp]), then the run's own gate decides. */
        fun onStartCommand(restart: Boolean, startApp: () -> Unit) {
            inRun = true
            stopAsked = false
            starts.run(startApp)
            val repo = live.value
            running = repo != null && ConnectionService.gate(setting.value, covers(repo), meKnown = repo.mobilePush.value != null, atRestart = restart)
            inRun = false
            if (stopAsked) running = false
            // startForeground names the live server; a run that ends takes its notification away.
            title = if (running) repo?.name else null
        }

        fun pushMoved(to: PushFacts) { live.value!!.facts.value = to; changes.value++ }

        fun run(block: Rig.() -> Unit) = runBlocking {
            val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                ConnectionService.watch(changes, setting, live, { it.mobilePush }, { r, push -> PushLine.works(r.facts.value, push) })
                    .collect { words += it; sync(it) }
            }
            block()
            job.cancel()
        }
    }

    /**
     * The service as Android runs it, with the real [ConnectionService.Starts] between sync and
     * Android. A stop asked of it before its start has run brings the app down; one asked while
     * its onStartCommand runs ends it once that returns, whatever the run decided.
     */
    private class Service {
        val starts = ConnectionService.Starts()
        var running = false
        var broughtDown = false
        private var asked = false
        private var inRun = false
        private var stopAsked = false

        fun sync(wanted: Boolean) = sync(if (wanted) ConnectionService.Move.START else ConnectionService.Move.STOP)

        fun sync(move: ConnectionService.Move) = starts.sync(
            move,
            start = { asked = true },
            stop = {
                when {
                    asked -> broughtDown = true
                    inRun -> stopAsked = true
                    else -> running = false
                }
            },
            relabel = {},
        )

        /** onStartCommand: the app is started inside the run ([startApp]), then the run asks its own [gate]. */
        fun onStartCommand(startApp: () -> Unit, gate: () -> Boolean) {
            asked = false
            inRun = true
            stopAsked = false
            starts.run(startApp)
            running = gate()
            inRun = false
            if (stopAsked) running = false
        }
    }

    @Test fun aStickyRestartIsNotStoppedByTheSyncOfTheAppItStarts() {
        val works = facts()
        // /users/me has not answered: the person's Mattermost mobile push is not known.
        val covers = PushLine.works(works, null)
        fun gate(atRestart: Boolean) = ConnectionService.gate(true, covers, meKnown = false, atRestart = atRestart)
        Service().run {
            // Android restarts it in a new process: ensureActive activates, and activate ends with
            // sync(true), which leaves the service as it is while the person is not known.
            onStartCommand(
                startApp = { sync(ConnectionService.move(true, live = true, setting = true, covers = covers, meKnown = false)) },
                gate = { gate(atRestart = true) },
            )
            assertTrue("kept by the restart's own gate", running)
            assertFalse(broughtDown)
            // A stop asked while the app starts is left to the run's own gate.
            onStartCommand(startApp = { sync(false) }, gate = { gate(atRestart = true) })
            assertTrue("kept: the stop asked inside the run is left to its gate", running)
            // A stop asked after onStartCommand returned stops it.
            sync(false)
            assertFalse(running)
        }
    }

    @Test fun aStartWhoseOwnGateSaysNoStillStops() {
        val works = facts()
        fun gate(atRestart: Boolean) = ConnectionService.gate(true, PushLine.works(works, "mention"), meKnown = true, atRestart = atRestart)
        Service().run {
            // A start asked of Android, then a stop before its run: left to the run.
            sync(true)
            sync(false)
            assertFalse("a stop before the run is left to it", broughtDown)
            // The run, with an intent: the app's own sync and the run's gate both say no.
            onStartCommand(startApp = { sync(gate(atRestart = false)) }, gate = { gate(atRestart = false) })
            assertFalse(running)
            assertFalse(broughtDown)
        }
        // A sticky restart whose person is known and pushed to stops too.
        Service().run {
            onStartCommand(startApp = { sync(gate(atRestart = false)) }, gate = { gate(atRestart = true) })
            assertFalse(running)
        }
    }

    @Test fun aStopFromAnotherThreadWhileTheAppStartsIsLeftToAGateThatSeesIt() {
        val broken = facts(registration = null)
        var setting = true
        fun gate(atRestart: Boolean) = ConnectionService.gate(setting, PushLine.works(broken, null), meKnown = false, atRestart = atRestart)
        Service().run {
            onStartCommand(
                // While the app starts, the switch is turned off on another thread, whose sync asks a stop.
                startApp = { thread { setting = false; sync(gate(atRestart = false)) }.join() },
                gate = { gate(atRestart = true) },
            )
            assertFalse(running)
            assertFalse(broughtDown)
        }
    }

    @Test fun aStickyRestartKeepsTheServiceWhileThePersonIsNotKnown() {
        val works = facts()
        fun atRestart(setting: Boolean, f: PushFacts, mobilePush: String?) =
            ConnectionService.gate(setting, PushLine.works(f, mobilePush), meKnown = mobilePush != null, atRestart = true)
        assertTrue("push works, mobile push not known yet: kept", atRestart(true, works, null))
        assertFalse("known, and Mattermost pushes to the person", atRestart(true, works, "mention"))
        assertTrue("known, and Mattermost never pushes to the person", atRestart(true, works, "none"))
        assertTrue("push does not work", atRestart(true, facts(registration = null), null))
        assertFalse("the setting off", atRestart(false, facts(registration = null), null))
        // Everywhere else a person not known yet counts as pushing.
        assertFalse(ConnectionService.gate(true, PushLine.works(works, null), meKnown = false, atRestart = false))
        assertTrue(ConnectionService.gate(true, PushLine.works(facts(registration = null), null), meKnown = false, atRestart = false))
    }

    @Test fun syncLeavesTheServiceOnlyWhilePushWorksAndThePersonIsNotKnown() {
        val works = PushLine.works(facts(), null)
        val broken = PushLine.works(facts(registration = null), null)
        fun move(enabled: Boolean = true, live: Boolean = true, setting: Boolean = true, covers: Boolean = works, meKnown: Boolean = false) =
            ConnectionService.move(enabled, live, setting, covers, meKnown)
        assertEquals("push works, the person not known yet", ConnectionService.Move.LEAVE, move())
        assertEquals("known, and Mattermost pushes to the person", ConnectionService.Move.STOP, move(covers = PushLine.works(facts(), "mention"), meKnown = true))
        assertEquals("known, and Mattermost never pushes to the person", ConnectionService.Move.START, move(covers = PushLine.works(facts(), "none"), meKnown = true))
        assertEquals("push does not work", ConnectionService.Move.START, move(covers = broken))
        assertEquals("the setting off", ConnectionService.Move.STOP, move(setting = false))
        assertEquals("sync(false), the switch turned off", ConnectionService.Move.STOP, move(enabled = false))
        assertEquals("no live session", ConnectionService.Move.STOP, move(live = false))
        // Nowhere else does it leave the service.
        val flags = listOf(true, false)
        for (e in flags) for (l in flags) for (s in flags) for (c in flags) for (k in flags) {
            val m = ConnectionService.move(e, l, s, c, k)
            assertEquals("$e $l $s $c $k", e && l && s && c && !k, m == ConnectionService.Move.LEAVE)
            if (m != ConnectionService.Move.LEAVE) {
                assertEquals("$e $l $s $c $k", e && l && ConnectionService.gate(s, c, k, atRestart = false), m == ConnectionService.Move.START)
            }
        }
    }

    @Test fun aRestartKeptOfflineIsLeftByMattyOpenedBeforeThePersonIsKnown() {
        for ((mobilePush, keeps) in listOf("none" to true, "mention" to false)) {
            val alice = Live("alice", facts())
            Rig(alice, setting = true, front = false).run {
                // Android restarts the service in a new process, offline: activate's sync(true), then the restart's gate.
                onStartCommand(restart = true) { sync(true) }
                assertTrue("kept", running)
                // Matty is opened before /users/me answers (onForeground), then left.
                front = true; sync(true)
                front = false
                assertTrue("$mobilePush: still runs", running)
                assertEquals(emptyList<Boolean>(), words)
                // The server answers in the background: the watcher's first word decides.
                alice.mobilePush.value = mobilePush
                assertEquals(mobilePush, listOf(keeps), words)
                assertEquals(mobilePush, keeps, running)
            }
        }
    }

    @Test fun theSwitchTurnedOffStopsAtOnceWhateverThePersonIs() {
        val broken = facts(registration = null)
        for ((push, mobilePush) in listOf(facts() to null, facts() to "none", broken to null, broken to "mention")) {
            val alice = Live("alice", push).apply { this.mobilePush.value = mobilePush }
            // Running, as after a sticky restart or a start in front.
            Rig(alice, setting = true, front = true, running = true).run {
                assertTrue("$mobilePush: runs", running)
                setting.value = false; sync(false)
                assertFalse("$mobilePush: stopped", running)
            }
        }
    }

    @Test fun afterAStickyRestartTheFirstWordComesOnceThePersonIsKnown() {
        for ((mobilePush, keeps) in listOf("mention" to false, "none" to true, "all" to false)) {
            val alice = Live("alice", facts())
            // The restart kept the service, in the background.
            Rig(alice, setting = true, front = false, running = true).run {
                assertEquals("nothing while the person is not known", emptyList<Boolean>(), words)
                assertTrue(running)
                alice.mobilePush.value = mobilePush
                assertEquals(mobilePush, listOf(keeps), words)
                assertEquals(mobilePush, keeps, running)
            }
        }
    }

    @Test fun aColdStartInFrontWithPushWorkingStartsNothing() {
        for ((mobilePush, starts) in listOf("mention" to false, "none" to true)) {
            val alice = Live("alice", facts())
            Rig(alice, setting = true, front = true).run {
                // onForeground(true): no start and no stop while the person is not known.
                assertEquals(ConnectionService.Move.LEAVE, move(true))
                sync(true)
                assertFalse(running)
                assertEquals(emptyList<Boolean>(), words)
                alice.mobilePush.value = mobilePush
                assertEquals(listOf(starts), words)
                assertEquals(mobilePush, starts, running)
            }
        }
    }

    @Test fun theSettingTurnedOnThenPushWorkingStopsTheService() {
        val alice = Live("alice", facts(registration = null)).apply { mobilePush.value = "mention" }
        Rig(alice, setting = false, front = true).run {
            assertEquals(listOf(false), words)
            // The switch in Settings: the setting, then its own sync.
            setting.value = true; sync(true)
            assertTrue(running)
            // Push starts working while Matty is still in front, then Matty goes to the background.
            pushMoved(facts())
            front = false
            assertEquals(false, words.last())
            assertFalse("push works: the service stops", running)
            // Push stops working: the next time Matty is in front starts it again.
            pushMoved(facts(registration = null))
            assertFalse(running)
            front = true; sync(true)
            assertTrue(running)
            // Off, push working, on: still stopped by the next push change.
            setting.value = false; sync(false)
            pushMoved(facts())
            setting.value = true; sync(true)
            assertFalse(running)
            pushMoved(facts(registration = null)); sync(true)
            assertTrue(running)
            pushMoved(facts())
            assertFalse(running)
        }
    }

    @Test fun signingOutAndSwitchingServersFollowTheLiveSession() {
        val alice = Live("alice", facts()).apply { mobilePush.value = "none" }
        val bob = Live("bob", facts())
        val carol = Live("carol", facts())
        Rig(alice, setting = true, front = true).run {
            assertEquals(listOf(true), words)
            assertTrue(running)
            // Switching to a server whose person is not known: activate's sync leaves the service as it is.
            live.value = bob; sync(true)
            assertTrue("left running", running)
            assertEquals("nothing for Bob before he is known", listOf(true), words)
            bob.mobilePush.value = "none"
            assertEquals("Bob's first word comes, even the same as Alice's last", listOf(true, true), words)
            assertTrue(running)
            live.value = carol; sync(true)
            assertTrue("left running", running)
            carol.mobilePush.value = "mention"
            assertEquals(false, words.last())
            assertFalse("Carol's first word stops it", running)
            // Back to Alice: activate starts a new session, whose person is not known yet, so its sync
            // leaves the service stopped.
            val aliceAgain = Live("alice", facts())
            live.value = aliceAgain; sync(true)
            assertFalse("left stopped", running)
            assertEquals("nothing for Alice before she is known", false, words.last())
            aliceAgain.mobilePush.value = "none"
            assertEquals(true, words.last())
            assertTrue("Alice's first word starts it", running)
            assertEquals("alice", title)
            // Signing out: no live session says false.
            live.value = null
            assertEquals(false, words.last())
            assertFalse(running)
        }
    }

    @Test fun aServiceLeftRunningNamesTheLiveServer() {
        val alice = Live("alice", facts()).apply { mobilePush.value = "none" }
        val bob = Live("bob", facts())
        val carol = Live("carol", facts())
        Rig(alice, setting = true, front = true).run {
            assertTrue(running)
            assertEquals("alice", title)
            assertEquals(1, startsAsked)
            // In the background, Alice's session ends and Bob's starts, whose person is not known yet.
            front = false
            live.value = bob; sync(true)
            assertTrue("left running", running)
            assertEquals("its notification names Bob", "bob", title)
            assertEquals(listOf("bob"), reposted)
            assertEquals("posted again, not started again", 1, startsAsked)
            // Bob is pushed to: his first word stops it.
            bob.mobilePush.value = "mention"
            assertFalse(running)
            assertEquals(null, title)
            // A service left stopped gets nothing posted.
            live.value = carol; sync(true)
            assertFalse(running)
            assertEquals(null, title)
            assertEquals(listOf("bob"), reposted)
        }
        // The switch turned off, then on again before the person is known: nothing is posted.
        val dave = Live("dave", facts())
        Rig(dave, setting = true, front = true, running = true).run {
            setting.value = false; sync(false)
            setting.value = true; sync(true)
            assertFalse(running)
            assertEquals(null, title)
            assertEquals(emptyList<String>(), reposted)
        }
        // A sticky restart: activate's sync comes before the service runs in the new process, so
        // only the restart's own start names the server.
        val erin = Live("erin", facts())
        Rig(erin, setting = true, front = false).run {
            onStartCommand(restart = true) { sync(true) }
            assertTrue(running)
            assertEquals("erin", title)
            assertEquals(emptyList<String>(), reposted)
        }
    }

    @Test fun aRefusedStartNamesTheLiveServerOnARunningService() {
        val alice = Live("alice", facts()).apply { mobilePush.value = "none" }
        val bob = Live("bob", facts()).apply { mobilePush.value = "none" }
        Rig(alice, setting = true, front = true).run {
            assertTrue(running)
            assertEquals("alice", title)
            // In the background, Bob becomes live with his person known: sync starts, and Android refuses.
            front = false
            refusing = true
            live.value = bob
            assertEquals(listOf(true, true), words)
            assertEquals("a start was asked", 2, startsAsked)
            assertTrue("still running", running)
            assertEquals("its notification names Bob", "bob", title)
            assertEquals(listOf("bob"), reposted)
        }
        // A refused start with no service running posts nothing.
        val carol = Live("carol", facts()).apply { mobilePush.value = "none" }
        Rig(carol, setting = true, front = false).run {
            assertEquals(listOf(true), words)
            assertEquals(1, startsAsked)
            assertFalse(running)
            assertEquals(null, title)
            assertEquals(emptyList<String>(), reposted)
        }
    }

    @Test fun pushWorksOnlyWhereSettingsSaysWorkingThrough() {
        val working = facts()
        assertEquals("Working through ntfy (ntfy.example.com)", PushLine.of(working)!!.text)
        assertTrue(PushLine.works(working, mobilePush = "mention"))
        assertTrue("not known yet: Mattermost's own default pushes", PushLine.works(working, mobilePush = null))
        assertTrue(PushLine.works(working, mobilePush = "all"))
    }

    @Test fun everyWarningLineMeansPushDoesNotWork() {
        val warnings = mapOf(
            "push off" to facts(on = false),
            "distributor removed" to facts(installed = listOf("org.example.other")),
            "the only distributor removed" to facts(installed = emptyList()),
            "registration gone" to facts(stop = Stop.REMOVED, registration = null),
            "not set up" to facts(installed = emptyList(), chosenInstalled = true),
            "stopped" to facts(stop = Stop.STOPPED),
            "notifications off" to facts(permitted = false),
            "refusal" to facts(side = heard.copy(refusal = "This server only sends to ntfy.example.com.")),
            "owed PUT" to facts(side = heard.copy(state = "", owesPut = true)),
            "check message unheard" to facts(side = heard.copy(state = "pending", unheard = true)),
            "refused" to facts(side = heard.copy(state = "refused")),
            "failing" to facts(side = heard.copy(state = "failing", kind = "address")),
            "offer off" to facts(side = heard.copy(offer = PushSide.OFFER_OFF)),
            "no offer" to facts(side = heard.copy(offer = PushSide.OFFER_NONE)),
            "unavailable" to facts(registration = confirmed.copy(unavailable = true)),
            "waiting for the first push" to facts(side = heard.copy(state = "pending")),
            "no registration" to facts(registration = null),
        )
        for ((why, f) in warnings) {
            assertFalse(why, PushLine.works(f, mobilePush = "mention"))
            assertFalse(why, PushLine.of(f)?.working == true)
        }
    }

    @Test fun mobilePushOffInMattermostKeepsTheConnection() {
        assertFalse(PushLine.works(facts(), mobilePush = "none"))
    }

    @Test fun theSignedInPersonsMobilePushIsRead() {
        val me = MattermostJson.decodeFromString(User.serializer(), """{"id":"a1","username":"alice","notify_props":{"push":"none","email":"true","push_status":"away"}}""")
        assertEquals("none", me.notifyProps.push)
        // Somebody else's, sanitised, carries none.
        assertEquals("", MattermostJson.decodeFromString(User.serializer(), """{"id":"b1","username":"bob"}""").notifyProps.push)
    }

    @Test fun worksForIsWhatSettingsShows() {
        val center = source("push/PushCenter.kt")
        assertTrue("= PushLine.works(facts(serverId), mobilePush)" in expression(center, "fun worksFor("))
        assertTrue("= mobilePush != \"none\" && PushLine.of(f)?.working == true" in expression(source("push/PushLine.kt"), "fun works("))
    }

    @Test fun oneGateDecidesAndEveryStartGoesThroughIt() {
        val service = source("service/ConnectionService.kt")
        val wanted = body(service, "fun wanted(")
        inOrder(wanted, "c.sessions.current.value ?: return false",
            "gate(c.settings.value.backgroundConnection, pushCovers(c, repo), meKnown = repo.me.value != null, atRestart)")
        assertTrue("fun wanted(c: AppContainer, atRestart: Boolean = false): Boolean {" in service)
        assertTrue("c.push.worksFor(repo.server.id, repo.me.value?.notifyProps?.push)" in expression(service, "fun pushCovers("))
        val sync = body(service, "fun sync(context: Context, enabled: Boolean)")
        inOrder(
            sync, "val repo = c.sessions.current.value", "starts.sync(", "move(",
            "enabled, live = repo != null, setting = c.settings.value.backgroundConnection,",
            "covers = repo != null && pushCovers(c, repo), meKnown = repo?.me?.value != null,",
            "start = { context.startForegroundService(intent) },", "stop = { _running.value = false; context.stopService(intent) },",
            "relabel = { relabelOnMain(context) },",
        )
        assertFalse("the decision is move's alone", "wanted(" in sync)
        val starts = body(service, "class Starts {")
        inOrder(
            body(starts, "fun sync("), "Move.START -> {", "startPending = true", "runCatching(start).onFailure { startPending = false; relabel() }",
            "Move.STOP -> if (!startPending && !inOwnStart) stop()", "Move.LEAVE -> relabel()",
        )
        // A service left running is named again on the main thread, under its own id, as onStartCommand names it; nothing starts.
        assertTrue("if (running) post(name)" in body(service, "fun relabel("))
        val relabel = body(service, "private fun relabelOnMain(")
        inOrder(
            relabel, "val repo = c.sessions.current.value ?: return@Runnable", "relabel(_running.value, repo.siteName) { name ->",
            "?.notify(NOTIFICATION_ID, c.notifier.connectionNotification(name))",
            "if (Looper.myLooper() == Looper.getMainLooper()) post.run() else Handler(Looper.getMainLooper()).post(post)",
        )
        assertFalse("startForeground" in relabel || "startService" in relabel)
        assertTrue("c.notifier.connectionNotification(repo?.siteName.orEmpty())" in body(service, "override fun onStartCommand("))
        // Never a moment, seen from another thread, when neither holds a stop back.
        inOrder(body(starts, "fun <T> run("), "inOwnStart = true", "startPending = false", "return startApp()", "} finally {", "inOwnStart = false")
        // Every caller of sync: the gate is sync's own, so no caller works it out.
        val app = source("MattyApp.kt")
        val callers = Regex("ConnectionService\\.sync\\(([^\\n]*)\\)").findAll(app + source("ui/settings/SettingsScreen.kt")).map { it.groupValues[1] }.toList()
        assertTrue(callers.isNotEmpty())
        for (args in callers) assertFalse("a caller works out the gate: $args", "worksFor" in args || "wanted" in args)
    }

    @Test fun theServiceStartsForegroundBeforeItAsksTheGate() {
        val start = body(source("service/ConnectionService.kt"), "override fun onStartCommand(")
        inOrder(
            start, "starts.run { c.sessions.ensureActive() }", "val restart = intent == null",
            "if (restart && !wanted(c, atRestart = true)) {", "stopSelf()", "return START_NOT_STICKY",
            "ServiceCompat.startForeground(", "if (!started) {", "_running.value = false", "stopSelf()",
            "if (!wanted(c, atRestart = restart)) {", "_running.value = false",
            "ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)", "stopSelf()", "return START_NOT_STICKY",
            "_running.value = true", "return START_STICKY",
        )
        assertTrue("_running.value = false" in body(source("service/ConnectionService.kt"), "override fun onDestroy("))
    }

    @Test fun theFrontAndPushChangesSyncTheConnection() {
        val app = source("MattyApp.kt")
        assertTrue("if (fg) ConnectionService.sync(c.app, c.settings.value.backgroundConnection)" in body(app, "fun onForeground("))
        // Watched from the first start of the app in a process, never from a receiver or the Application.
        inOrder(body(app, "fun ensureActive("), "if (first) {", "watchPush()")
        val watch = body(app, "private fun watchPush(")
        // The pipeline the tests above drive, fed with every flow the gate reads.
        inOrder(
            watch, "ConnectionService.watch(", "c.push.changes, c.settings.state.map { it.backgroundConnection }, _current,",
            "mobilePush = { repo -> repo.me.map { it?.notifyProps?.push } },",
            "covers = { repo, push -> c.push.worksFor(repo.server.id, push) },", ").collect { ConnectionService.sync(c.app, it) }",
        )
        assertFalse("watchPush" in body(app, "override fun onCreate()"))
        // Settings looks again whenever it comes back on screen.
        val settings = source("ui/settings/SettingsScreen.kt")
        assertTrue("LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ConnectionService.sync(ctx, s.backgroundConnection); connectionShown = ConnectionService.notificationShown(ctx) }" in settings)
    }

    @Test fun settingsSaysWhatIsTrue() {
        val settings = source("ui/settings/SettingsScreen.kt")
        for (s in listOf(
            "\"Instant mentions and DMs on phones without push. Android shows a silent notification while it runs. Matty does not stay connected while push works for this server. While Matty stays connected, Mattermost shows you as Away instead of Offline.\"",
            "\"Push works for this server, so Matty is not staying connected in the background and shows no notification for it.\"",
            "\"Turn off Background connection there: Matty stays connected and the notification goes.\"",
            "\"Its notification is hidden. Matty stays connected.\"",
            "PillButton(\"Hide its notification\")",
            "AndroidSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS",
            ".putExtra(AndroidSettings.EXTRA_APP_PACKAGE, ctx.packageName).putExtra(AndroidSettings.EXTRA_CHANNEL_ID, Notifier.CH_CONNECTION)",
        )) assertTrue(s, s in settings)
        assertFalse("Matty switches nothing off for the person", "Switch it off" in settings)
        assertTrue("PushLine.works(push.facts, mobilePush)" in settings)
        // "not staying connected" only while it is not: sync leaves it running while the person is not known.
        assertTrue("if (s.backgroundConnection && pushCovers && !connected) {" in settings)
        assertTrue(
            "description = \"Shown while Matty stays connected in the background. You can turn it off: Matty stays connected.\"" in source("service/Notifier.kt"),
        )
    }
}
