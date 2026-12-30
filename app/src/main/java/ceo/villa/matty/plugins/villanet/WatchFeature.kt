package ceo.villa.matty.plugins.villanet

import android.os.SystemClock
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.lock.AppLock
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Watching a stream, past what gets in its way: the stream dropping ([StreamHold]), the panel's
 * own lock closing or having to be opened first ([AskedStream]), and the app's lock taking the
 * panel off the screen ([PanelPlace]). Everything is in memory only, and goes with the server.
 * Called on the main thread only.
 */
internal class WatchFeature(plugin: VillaNetPlugin, private val clock: () -> Long = SystemClock::elapsedRealtime) : VillaNetFeature(plugin) {

    // ---- a stream that drops -----------------------------------------------------------------------

    private val hold = StreamHold()

    private val _held = MutableStateFlow<HeldStream?>(null)
    /** The stream being waited for since it dropped; null while it plays, or nothing does. */
    val held: StateFlow<HeldStream?> = _held

    private val _ended = MutableStateFlow<VnStream?>(null)
    /** The stream that has just ended for good, for the few seconds that is said. */
    val ended: StateFlow<VnStream?> = _ended

    /** The chosen stream as the server last listed it. */
    private var last: VnStream? = null
    private var ticks: Job? = null
    private var asks: Job? = null

    /** Follows the player [p] for as long as it is the plugin's: how it does decides what [look] finds. */
    suspend fun follow(p: WhepPlayer) { p.state.collect { if (plugin.player === p) look() } }

    /** [handle] is about to play, chosen by the reader. */
    fun started(handle: String) {
        letGo()
        _ended.value = null
        // Whatever waited for the lock, this is what they want to see now.
        _asked.value = null
        last = plugin.snapshot.value?.streams?.firstOrNull { it.handle == handle }
    }

    /** Nothing plays any more, whoever stopped it. */
    fun stopped() {
        letGo()
        last = null
    }

    fun closeEnded() { _ended.value = null }

    private fun letGo() {
        hold.reset()
        _held.value = null
        ticks?.cancel()
        ticks = null
        asks?.cancel()
        asks = null
    }

    override fun snapshotShown(snapshot: VnSnapshot) = look()

    /** Compares the chosen stream with the server's list and with how its player does, and does what [StreamHold] says. */
    fun look() {
        val handle = plugin.playingHandle.value ?: return
        val player = plugin.player ?: return
        val streams = plugin.snapshot.value?.streams ?: return
        val listed = streams.firstOrNull { it.handle == handle }
        if (listed != null) last = listed
        val s = last?.takeIf { it.handle == handle }
        // Never on the list since it was chosen: there is nothing to say of it, or to wait for.
            ?: return plugin.stop()
        val state = player.state.value
        val silenced = state == WhepState.Failed && player.error.value == WhepPlayer.PAUSED_FOR_AUDIO
        val gone = listed == null
        when (hold.look(!gone, state, silenced, clock())) {
            HoldMove.None -> _held.value = null
            HoldMove.Wait -> {
                // Said before the player rests, so that whatever follows both (the notification) finds one of them.
                _held.value = HeldStream(s, gone)
                if (gone) {
                    player.stop()
                    // A call beside it has the sound to itself meanwhile.
                    plugin.voice.streamStopped()
                } else askAgain()
                player.aboutToPlayAgain()
                tick()
            }
            HoldMove.Waiting -> {
                _held.value = HeldStream(s, gone)
                if (state == WhepState.Failed) player.aboutToPlayAgain()
            }
            HoldMove.PlayAgain -> {
                _held.value = HeldStream(s, gone = false)
                // The microphone of a call beside it is left as the person has it.
                player.play(handle)
                if (!StreamService.running && plugin.repo?.appInForeground == true) StreamService.start(plugin.app)
            }
            HoldMove.Back, HoldMove.GiveUp -> _held.value = null
            HoldMove.Ended -> {
                plugin.stop()
                sayEnded(s)
            }
        }
    }

    private fun sayEnded(s: VnStream) {
        _ended.value = s
        val r = repo ?: return
        r.scope.launch {
            delay(ENDED_SAID_MS)
            if (_ended.value === s) _ended.value = null
        }
    }

    /** While a stream is waited for, the time is looked at each second, and the server asked now and then: a push may have been missed. */
    private fun tick() {
        if (ticks?.isActive == true) return
        val r = repo ?: return
        ticks = r.scope.launch {
            var n = 0
            while (hold.ticking) {
                delay(TICK_MS)
                look()
                if (hold.waiting && ++n % ASK_EVERY == 0) askAgain()
            }
        }
    }

    private fun askAgain() {
        if (asks?.isActive == true) return
        asks = repo?.scope?.launch { plugin.refreshStreams() }
    }

    // ---- the panel's lock --------------------------------------------------------------------------

    private val _cause = MutableStateFlow<LockCause?>(null)
    /** Why the lock closed, while it is closed and the app saw it close. */
    val cause: StateFlow<LockCause?> = _cause

    private val _asked = MutableStateFlow<AskedStream?>(null)
    /** The stream that waits for the lock to open. Read it through [wanted], which lets an old one lapse. */
    val asked: StateFlow<AskedStream?> = _asked

    private var ownUnlinkAt: Long? = null

    /** The reader's own Unlink is on its way ([on]), or came to nothing: it is what explains a lock that follows it. */
    fun unlinking(on: Boolean) { ownUnlinkAt = if (on) clock() else null }

    /** The reader's access changed from [before] to [now], told before a stream they may no longer watch is stopped. */
    fun accessMoved(before: VnAccess?, now: VnAccess) {
        if (now.canWatch) { _cause.value = null; return }
        if (now.access != "locked" || before?.canWatch != true) return
        val at = clock()
        _cause.value = lockCauseOf(before, ownUnlinkAt?.let { within(it, at, OWN_UNLINK_MS) } == true)
        ownUnlinkAt = null
        last?.takeIf { it.handle == plugin.playingHandle.value }?.let { _asked.value = AskedStream(it.handle, it.name, at, goOn = true) }
    }

    /** What [asked] still stands for now. */
    fun wanted(): AskedStream? = _asked.value.stillWanted(clock())

    /** [s] is to be watched, once the lock that is in the way is open. */
    fun ask(s: VnStream) { _asked.value = AskedStream(s.handle, s.name, clock(), goOn = false) }

    /**
     * Watch, tapped on a profile or in the sheet about [s]: it plays on the panel's Live tab, which
     * opens unless this was tapped [inPanel]. A reader who has to unlock first gets the lock, which
     * says what for, and the stream after it; Twitch, which has no such lock, opens there for them.
     */
    fun watchFrom(host: PluginHost, s: VnStream, inPanel: Boolean) {
        if (s.isTwitch) plugin.openTwitch(host, s) else plugin.plans.watch(host, s.handle, planId = null, inPanel = inPanel)
    }

    /** The panel was opened by itself, for itself: a stream asked for before isn't what is wanted. One that was being watched still is. */
    fun openedPlainly() { _asked.update { it?.takeIf(AskedStream::goOn) } }

    /**
     * The panel is open and the lock with it: what waited for that plays now. True when it does,
     * so that the panel turns to it.
     */
    fun goOn(host: PluginHost): Boolean {
        if (plugin.access.value?.canWatch != true) return false
        val snap = plugin.snapshot.value ?: return false
        val a = wanted()
        _asked.value = null
        if (a == null || plugin.playingHandle.value != null) return false
        val s = snap.streams.firstOrNull { it.handle == a.handle }
        if (s == null) {
            repo?.emitNotice(if (a.name.isBlank()) "That stream has ended" else "${a.name}'s stream has ended")
            return false
        }
        openStream(plugin, host, s)
        return true
    }

    // ---- the app's lock ----------------------------------------------------------------------------

    private var place: PanelPlace? = null

    /**
     * The panel is leaving the screen, from [p]. When it is the app's own lock that takes it away
     * (nothing of a server is on screen while it is locked), the place is kept for the unlock, and
     * so it is for coming back from the reader's hours, which open from the Plans tab. A panel of
     * [of], a server that was just switched away from, leaves nothing for the next one.
     */
    fun leftFrom(of: ChatRepository, p: PanelPlace) {
        val r = repo?.takeIf { it === of } ?: return
        if (plugin.freeTimes.hoursOver || (r.policy.value.asksUnlock && AppLock.book.isLocked(r.server.id, AppLock.now()))) place = p
    }

    /** Where the panel opened with [args] was before the app's lock, or the reader's hours, once. */
    fun placeBefore(args: Map<String, String>): PanelPlace? = place?.takeIf { it.args == args }.also { place = null }

    // ---- the sheet about a stream ------------------------------------------------------------------

    private val _about = MutableStateFlow<AboutStream?>(null)
    /** What the open sheet is about. */
    val about: StateFlow<AboutStream?> = _about

    fun show(s: VnStream, inPanel: Boolean) { _about.value = AboutStream(s, inPanel) }
    fun closeAbout() { _about.value = null }

    override fun forget() {
        stopped()
        _ended.value = null
        _cause.value = null
        _asked.value = null
        ownUnlinkAt = null
        place = null
        _about.value = null
    }

    private companion object {
        const val TICK_MS = 1_000L
        /** Ticks between two questions to the server while a stream is waited for. */
        const val ASK_EVERY = 8
        const val ENDED_SAID_MS = 4_000L
    }
}

/** A sheet about [stream], as it was when it was opened, and whether that was [inPanel]. */
internal class AboutStream(val stream: VnStream, val inPanel: Boolean)

/** Where the panel was: what it was opened with, its tab, the clip open over it, and whether the stream was full screen by its button. */
internal class PanelPlace(val args: Map<String, String>, val tab: Int, val clip: String?, val fullScreen: Boolean)

/** On the panel's opening: the stream that is to play in it once the lock is open. */
internal const val WATCH_ARG = "watch"
