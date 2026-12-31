package ceo.villa.matty.plugins.villanet

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What a join carries: the channel, how it starts, and whether the microphone records from the start. */
internal data class VoiceJoin(val channel: Int, val muted: Boolean, val deafened: Boolean, val record: Boolean)

/** The state of a WebRTC connection, as the core needs it. */
internal enum class VoiceLink { Connecting, Connected, Disconnected, Failed }

/**
 * This phone's own place in voice, from the join's answer and the server's word since: its
 * session on the voice server, its name there, its channel, and the Mattermost account that joined.
 */
data class VoiceSeat(val session: Long, val name: String, val channel: Int, val userId: String)

/**
 * What [VoiceCore] asks of the world: WebRTC, the server, the audio and the clock. Every call is
 * made on one thread (the main one), and every answer must come back on it.
 */
internal interface VoicePort {
    /** Milliseconds on a clock that never jumps. */
    fun now(): Long
    /** Wall-clock milliseconds, for "since when". */
    fun wall(): Long
    /** Runs [what] in [ms]; the function given back cancels it. */
    fun later(ms: Long, what: () -> Unit): () -> Unit
    /** Brings up what a call needs (the voice factory, call audio, the service), once per session. */
    fun begin()
    /** Opens a connection and joins; answers [VoiceCore.answered] or [VoiceCore.refused] with [attempt]. */
    fun connect(attempt: Int, join: VoiceJoin)
    /** Closes the connection, keeping what [begin] brought up. */
    fun disconnect()
    /**
     * Takes everything down; [tell] says the server is told (POST /voice/leave). [wasUp]: the
     * session had connected (the leaving sound plays, before the call's audio is released); false
     * for a refusal before the first connection and for giving up ([VoiceCore.GIVE_UP_MS]), which
     * make no sound.
     */
    fun end(tell: Boolean, wasUp: Boolean)
    /** Plays [kind] (see [VoiceSound]): the joining sound, on the first connection and on a move of this phone's own. */
    fun sound(kind: VoiceSound)
    /** Whether the microphone records (false lets go of it). */
    fun recording(on: Boolean)
    /** Whether what others say is silenced. */
    fun speakerMuted(on: Boolean)
    /**
     * Tells the server whether this phone is muted or deafened, on the connection of [attempt];
     * answers [VoiceCore.stateSent] or [VoiceCore.stateUnsent] with it.
     */
    fun sendState(attempt: Int, muted: Boolean, deafened: Boolean)
    /** Asks the server to move this session; answers [VoiceCore.moved] or [VoiceCore.moveRefused] with [attempt]. */
    fun sendMove(attempt: Int, channel: Int)
    /** Whether there is a network to try on. */
    fun online(): Boolean
    /** The microphone permission was just granted: the service may now use the microphone. */
    fun micGranted()
    /** Keeps whether the microphone is refused for good, over a restart of Matty ([VoiceCore]'s start reads it). */
    fun rememberRefusal(forGood: Boolean)
    /** A sentence for the person, shown as the app shows its notices. */
    fun notice(text: String)
    /** What the person calls the server voice is on, for a sentence about it. */
    fun serverName(): String
    /** Why the voice port isn't reached, as far as this phone knows. */
    fun unreachableWords(): String = unreachableSentence(serverName())
}

/**
 * Voice channels' state machine: joining, the connection coming and going, trying again, mute
 * and deafen, the server's word on the data channel, and leaving. Pure: everything it does to the
 * world goes through [port], so the tests run it with a fake one and a fake clock.
 *
 * Mute and deafen: [selfMuted] and [selfDeafened] are the person's choices; [muted] and
 * [deafened] are what holds, which a phone call (a transient loss of audio focus) and a missing
 * microphone permission add to. Deafened is always muted too. The microphone records only while
 * not muted, and while the server neither mutes nor suppresses this session.
 *
 * What is shown ([shownMuted], [shownDeafened]) is what holds, or the voice server's own word when
 * that says muted (or deafened) and [SERVER_WORD_MS] have passed since what holds last changed, the
 * person last tapped, or the join was answered (see [voiceShown]): a tap shows at once, and the
 * screen never claims for long what the voice server doesn't allow. A tap acts on what is shown,
 * and while what is shown is the server's word it is sent even when it asks for what was asked
 * already. [seenMuted] adds the voice server's own hold (muted or suppressed by its admins): the
 * own tile and the microphone's icon show that, and this phone's own session is left out of
 * [talking] while it holds.
 *
 * A join the server refused for a while with its own sentence keeps that sentence in [waitWords]
 * while the wait lasts; the retries are as for any other refusal to wait out.
 *
 * Timers: an attempt has [CONNECT_MS] to connect from the moment its join is answered (the server
 * may take a while over the join itself, and the HTTP join has its own limit); [JOIN_MS] bounds
 * the time until that answer, should nothing else end it.
 *
 * A port that can't be reached: two attempts in a row whose join was answered and whose link never
 * connected put [VoicePort.unreachableWords] in [waitWords] (save while a refusal's own sentence is
 * waited out), and the tries go on; after about two minutes of them voice fails with that
 * sentence instead (see [unreachedOver]). A connection, a join, a leave, another
 * default network and the local network allowed ([mayReach]) start the count again; a refusal, no answer and a loss of every network
 * neither count nor end it.
 *
 * No connection: once [GIVE_UP_MS] have passed in a row without one, whatever kept it away, voice
 * fails with [VOICE_GAVE_UP] and the server is told. The time runs from the loss of a connection, or
 * of a join's first try, through every try and every wait after it, until voice connects.
 *
 * The network: with none at all the connection is lost at once, and another default network in
 * place of the one before makes the connection again at once (see [network]). A link that is
 * disconnected is shown as reconnecting, with nobody talking, while [DROP_MS] runs ([linkDown]).
 *
 * [refusedForGood]: the microphone was refused for good before this start of Matty, and is not
 * granted now.
 *
 * Sounds: the joining sound on the first connection of a join and on a move of this phone's own
 * to another channel, never on a reconnect; the leaving sound when the person leaves, or voice
 * ends for them, once the session had connected ([VoicePort.end]'s `wasUp`), but not when it is
 * given up: that may be in the middle of the night, long after anybody was heard.
 */
internal class VoiceCore(private val port: VoicePort, refusedForGood: Boolean = false) {
    private val _status = MutableStateFlow<VoiceStatus>(VoiceStatus.Idle)
    val status: StateFlow<VoiceStatus> = _status

    /** The channel joined, or being joined or moved to; null while not in voice. */
    private val _channel = MutableStateFlow<Int?>(null)
    val channel: StateFlow<Int?> = _channel

    /** The channel of the session that ended last by a failure, to join again; null after a join or a leave. */
    private val _lastChannel = MutableStateFlow<Int?>(null)
    val lastChannel: StateFlow<Int?> = _lastChannel

    /** A move asked for and not answered yet. */
    private val _moving = MutableStateFlow<Int?>(null)
    val moving: StateFlow<Int?> = _moving
    /**
     * The channel a move of yours was asked from, until it is answered, refused or given up. The
     * data channel's `self` with the new channel usually lands before the move's answer, so the
     * answer is compared with this, not with the channel shown by then.
     */
    private var moveFrom: Int? = null

    private val _seat = MutableStateFlow<VoiceSeat?>(null)
    val seat: StateFlow<VoiceSeat?> = _seat

    private val _selfMuted = MutableStateFlow(false)
    val selfMuted: StateFlow<Boolean> = _selfMuted
    private val _selfDeafened = MutableStateFlow(false)
    val selfDeafened: StateFlow<Boolean> = _selfDeafened
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted
    private val _deafened = MutableStateFlow(false)
    val deafened: StateFlow<Boolean> = _deafened
    /** Held by a phone call (a transient loss of audio focus): deafened and muted until it ends. */
    private val _held = MutableStateFlow(false)
    val held: StateFlow<Boolean> = _held

    private val _serverMuted = MutableStateFlow(false)
    val serverMuted: StateFlow<Boolean> = _serverMuted
    private val _suppressed = MutableStateFlow(false)
    val suppressed: StateFlow<Boolean> = _suppressed

    private val _shownMuted = MutableStateFlow(false)
    val shownMuted: StateFlow<Boolean> = _shownMuted
    private val _shownDeafened = MutableStateFlow(false)
    val shownDeafened: StateFlow<Boolean> = _shownDeafened

    /**
     * Muted as the others in the channel hear it: shown muted ([shownMuted]), or held muted by the
     * voice server ([serverMuted], [suppressed]). The own tile and the microphone's icon show this;
     * a tap still acts on [shownMuted], the person's own mute.
     */
    private val _seenMuted = MutableStateFlow(false)
    val seenMuted: StateFlow<Boolean> = _seenMuted

    /**
     * The server's own sentence while a join it refused (429, or 503 with a sentence) is waited
     * out; otherwise [VoicePort.unreachableWords] while the voice port can't be reached (see above), or
     * null. The server's goes when the join is tried again; both go when voice connects and on leaving.
     */
    private val _waitWords = MutableStateFlow<String?>(null)
    val waitWords: StateFlow<String?> = _waitWords

    /**
     * The link is disconnected and [DROP_MS] runs: what is shown only. The screens say
     * "Reconnecting…" for a connected session while it holds (see [voiceShownStatus]), and
     * [talking] is empty, to show again who the server last named once the link is back; the
     * status and the timers are as they are without it.
     */
    private val _linkDown = MutableStateFlow(false)
    val linkDown: StateFlow<Boolean> = _linkDown

    /** The sessions being heard, as the server said; [talking] is this, less this phone's own while it is seen muted. */
    private var heard: Set<Long> = emptySet()
    private val _talking = MutableStateFlow<Set<Long>>(emptySet())
    val talking: StateFlow<Set<Long>> = _talking

    private val _mic = MutableStateFlow(if (refusedForGood) MicPermission.Refused else MicPermission.NotAsked)
    val mic: StateFlow<MicPermission> = _mic
    /** The person asked to talk without the permission: a composable asks for it, and answers [micAnswered]. */
    private val _micWanted = MutableStateFlow(false)
    val micWanted: StateFlow<Boolean> = _micWanted

    /** Wall-clock milliseconds since when this session has been in voice (the first connection); 0 while not. */
    private val _since = MutableStateFlow(0L)
    val since: StateFlow<Long> = _since

    /** Whether the microphone records now. */
    val recordingNow: Boolean get() = !_muted.value && !_serverMuted.value && !_suppressed.value

    private var attempt = 0
    private var answered = false
    private var linked = false
    private var retries = 0
    private var waitingForNetwork = false
    /** The default network the watch last named ([network]); null until it names one in this session. */
    private var networkId: Long? = null
    /** A move asked for while the join was being answered: sent once connected. */
    private var pendingMove: Int? = null
    private var userId = ""
    /** What the server was last told (or the join carried). */
    private var told: Pair<Boolean, Boolean>? = null
    private var retryTimer: (() -> Unit)? = null
    /** The wait [retryTimer] runs for is one the server asked for. */
    private var serverWait = false
    /** A state the server didn't take, sent again on the retry steps. */
    private var stateTimer: (() -> Unit)? = null
    private var stateRetries = 0
    private var connectTimer: (() -> Unit)? = null
    private var dropTimer: (() -> Unit)? = null
    /** Gives voice up ([GIVE_UP_MS]): set by the first loss, and left alone by the tries after it. */
    private var giveUpTimer: (() -> Unit)? = null
    /** Attempts in a row whose join was answered and whose link never connected. */
    private var unreached = 0
    /** When ([VoicePort.now]) the first of them was answered. */
    private var unreachedSince = 0L
    /** When ([VoicePort.now]) the join in hand was answered. */
    private var answeredAt = 0L
    /** The voice server's own word on this session's self mute and self deafen (the data channel's `self`). */
    private var serverSaysMuted = false
    private var serverSaysDeafened = false
    /** When ([VoicePort.now]) what holds last changed, the person last tapped, or the join was answered. */
    private var changedAt = 0L
    /** Shows the server's word once [SERVER_WORD_MS] have passed. */
    private var showTimer: (() -> Unit)? = null

    /** Whether a session is under way (not idle, not failed). */
    val active: Boolean get() = _status.value.let { it == VoiceStatus.Connecting || it == VoiceStatus.Connected || it == VoiceStatus.Reconnecting }

    /** Whether [a] is the attempt in hand: answers to any other are stale. */
    fun current(a: Int): Boolean = a == attempt && active

    // ---- what the person does --------------------------------------------------------------------

    /**
     * Joins [channel] as [userId], muted or not. Already in that channel: nothing. In another:
     * a move there. Unmuted without the permission: joined muted, and the permission asked for.
     */
    fun join(channel: Int, muted: Boolean, userId: String) {
        if (active) {
            if (channel != _channel.value) move(channel)
            return
        }
        this.userId = userId
        _lastChannel.value = null
        _selfMuted.value = muted
        _selfDeafened.value = false
        _held.value = false
        _serverMuted.value = false
        _suppressed.value = false
        serverSaysMuted = false
        serverSaysDeafened = false
        hear(emptySet())
        _seat.value = null
        moveFrom = null
        _moving.value = null
        _since.value = 0
        _channel.value = channel
        retries = 0
        unreached = 0
        waitingForNetwork = false
        // The watch starts with this session ([VoicePort.begin]): the first network it names is no change.
        networkId = null
        if (!muted && _mic.value != MicPermission.Granted) _micWanted.value = true
        _status.value = VoiceStatus.Connecting
        derive()
        show()
        port.begin()
        applyAudio()
        connectNow()
    }

    /** Moves to [channel]; before the connection is up, the next join carries it. */
    fun move(channel: Int) {
        if (!active) return
        if (_status.value != VoiceStatus.Connected || !answered) {
            // The join on its way carries the channel it was sent with: the move follows it.
            if (answered) pendingMove = channel else _channel.value = channel
            return
        }
        if (channel == _channel.value && _moving.value == null) return
        // A move asked while another is on its way keeps where the first was asked from.
        if (moveFrom == null) moveFrom = _seat.value?.channel
        _moving.value = channel
        port.sendMove(attempt, channel)
    }

    /**
     * Mutes or unmutes (a tap, which asks for the opposite of what is shown). Unmuting undeafens
     * too, and without the permission asks for it. Sent even when it was asked for already, while
     * what was shown was the voice server's word (see [changed]).
     */
    fun setMuted(on: Boolean) {
        if (!on) {
            _selfDeafened.value = false
            if (_mic.value != MicPermission.Granted) _micWanted.value = true
        }
        _selfMuted.value = on
        changed(tapped = true)
    }

    /** Deafens (which mutes too) or undeafens (back to the mute chosen before), as [setMuted] does. */
    fun setDeafened(on: Boolean) {
        _selfDeafened.value = on
        changed(tapped = true)
    }

    /** Leaves voice: the server is told, and everything is taken down. From Failed, only forgotten. */
    fun leave() {
        val was = _status.value
        if (was == VoiceStatus.Idle) return
        stopTimers()
        attempt++
        val wasUp = _since.value != 0L
        reset()
        _lastChannel.value = null
        _status.value = VoiceStatus.Idle
        if (was !is VoiceStatus.Failed) port.end(tell = true, wasUp = wasUp)
    }

    /**
     * What the permission request answered, and whether a refusal is [forGood] (Android won't ask
     * again). Refused, the person stays in, muted.
     */
    fun micAnswered(granted: Boolean, forGood: Boolean) {
        _micWanted.value = false
        val before = _mic.value
        _mic.value = when {
            granted -> MicPermission.Granted
            forGood -> MicPermission.Refused
            else -> MicPermission.Declined
        }
        if (granted && before != MicPermission.Granted) port.rememberRefusal(false)
        if (!granted && forGood && before != MicPermission.Refused) port.rememberRefusal(true)
        if (granted && before != MicPermission.Granted && active) port.micGranted()
        if (!granted) _selfMuted.value = true
        changed()
    }

    /** What Android says of the permission now (it may have been granted or taken away in Settings). */
    fun micChecked(granted: Boolean) {
        val before = _mic.value
        when {
            granted -> {
                _mic.value = MicPermission.Granted
                if (before != MicPermission.Granted) port.rememberRefusal(false)
                if (before != MicPermission.Granted && active) port.micGranted()
            }
            before == MicPermission.Granted -> _mic.value = MicPermission.NotAsked
            else -> return
        }
        changed()
    }

    /**
     * Makes the connection again at once, keeping the session on the voice server (the server
     * takes it over): the microphone was allowed after the connection's audio was made without
     * it, and that audio can never record. While trying again already, the next try is a new
     * connection anyway, and keeps its wait.
     */
    fun renew() {
        val was = _status.value
        if (was != VoiceStatus.Connecting && was != VoiceStatus.Connected) return
        stopTimers()
        hear(emptySet())
        // The new join carries the channel a move was on its way to.
        (pendingMove ?: _moving.value)?.let { _channel.value = it }
        pendingMove = null
        moveFrom = null
        _moving.value = null
        port.disconnect()
        if (was == VoiceStatus.Connected) _status.value = VoiceStatus.Reconnecting
        connectNow()
    }

    /** A phone call took the audio for a while ([on]), or gave it back. */
    fun held(on: Boolean) {
        if (_held.value == on) return
        _held.value = on
        changed()
    }

    /**
     * A stream starts playing beside the call: unless it is heard on a headset or Bluetooth
     * ([privateOutput]), the microphone is muted, since the echo canceller can't hear the stream.
     */
    fun streamStarted(privateOutput: Boolean) {
        if (active && !privateOutput && !_selfMuted.value) setMuted(true)
    }

    // ---- what the world answers ----------------------------------------------------------------

    /** The server took the join of [a]. */
    fun answered(a: Int, joined: VnVoiceJoined) {
        if (!current(a)) return
        answered = true
        answeredAt = port.now()
        // From the answer on, the link has [CONNECT_MS] to come up.
        connectTimer?.invoke(); connectTimer = null
        if (!linked) connectTimer = port.later(CONNECT_MS) { connectTimer = null; if (current(a) && !linked) lost(0) }
        _seat.value = VoiceSeat(joined.session, joined.name, joined.channel, userId)
        val wanted = _channel.value
        _channel.value = joined.channel
        changedAt = port.now()
        show()
        // A change made while the join was on its way.
        if (told != (_muted.value to _deafened.value)) tell()
        if (wanted != null && wanted != joined.channel) pendingMove = wanted
        if (linked) up()
    }

    /** The server refused the join of [a], or nothing answered. */
    fun refused(a: Int, r: VoiceRefusal) {
        if (!current(a)) return
        when (r.retry) {
            VoiceRetry.Stop -> fail(r.sentence)
            VoiceRetry.Wait -> {
                lost(r.waitMs)
                // What is shown only: the wait is as for any other refusal.
                if (r.serverSaid) _waitWords.value = r.sentence
            }
        }
    }

    /** The connection of [a] changed. */
    fun link(a: Int, state: VoiceLink) {
        if (!current(a)) return
        when (state) {
            VoiceLink.Connecting -> {}
            VoiceLink.Connected -> {
                stopDrop()
                publishTalking()
                linked = true
                if (answered) up()
            }
            // Disconnected often comes back by itself: only 5 s of it is a loss. Meanwhile
            // nothing is heard, so nobody is shown talking, and the screens say so. Who was
            // talking is kept: the server names them again only when that changes.
            VoiceLink.Disconnected -> if (dropTimer == null) {
                dropTimer = port.later(DROP_MS) { dropTimer = null; _linkDown.value = false; if (current(a)) lost(0) }
                _linkDown.value = true
                publishTalking()
            }
            VoiceLink.Failed -> lost(0)
        }
    }

    /** The data channel of [a] closed. Without an `end` first, that is a lost connection. */
    fun dataClosed(a: Int) {
        if (current(a)) lost(0)
    }

    /** The server said [m] on the data channel of [a]. */
    fun message(a: Int, m: VoiceMessage) {
        if (!current(a)) return
        when (m) {
            is VoiceMessage.Talking -> hear(m.sessions)
            is VoiceMessage.Self -> {
                _channel.value = m.channel
                _seat.value = _seat.value?.copy(channel = m.channel)
                _serverMuted.value = m.muted
                _suppressed.value = m.suppressed
                serverSaysMuted = m.selfMuted
                serverSaysDeafened = m.selfDeafened
                show()
                applyAudio()
            }
            is VoiceMessage.End -> if (m.code == END_MUMBLE) lost(0) else fail(endSentence(m.code, m.reason))
        }
    }

    /** The server took the state sent on the connection of [a]. */
    fun stateSent(a: Int) {
        if (current(a)) stateRetries = 0
    }

    /**
     * The server didn't take the state sent on the connection of [a]. Refusals that are about
     * time (and no answer at all) send the newest state again on the retry steps, never sooner
     * than the server asked; any other is left to the rejoin, which carries the state.
     */
    fun stateUnsent(a: Int, r: VoiceRefusal) {
        if (!current(a) || !answered || r.retry != VoiceRetry.Wait) return
        stateTimer?.invoke()
        val wait = maxOf(voiceRetryDelay(stateRetries), r.waitMs)
        stateRetries++
        stateTimer = port.later(wait) { stateTimer = null; if (current(a) && answered) tell() }
    }

    /** The move of [a] was answered: in [channel] now, with the joining sound when that is not where it was asked from. */
    fun moved(a: Int, channel: Int) {
        if (!current(a)) return
        val from = moveFrom
        moveFrom = null
        _moving.value = null
        _channel.value = channel
        _seat.value = _seat.value?.copy(channel = channel)
        if (from != null && from != channel) port.sound(VoiceSound.Joined)
    }

    /** The move of [a] was refused: the person is told why, and stays where they are. */
    fun moveRefused(a: Int, sentence: String) {
        if (!current(a)) return
        moveFrom = null
        _moving.value = null
        _seat.value?.let { _channel.value = it.channel }
        port.notice(sentence)
    }

    /**
     * The default network came ([up]), named by [id] when known, or went. Gone with no other
     * network there ([VoicePort.online] false), a connected or connecting session, or one whose
     * join again is on its way, is lost at once, and joins again once a network comes. Another network in place of the one before while
     * connected: the old path is dead, so the connection is made again at once ([renew]). The
     * first network named in a session, and the same one named again, are no change; while
     * joining or trying again, a new one is only noted.
     */
    fun network(up: Boolean, id: Long? = null) {
        val s = _status.value
        if (!up) {
            // A connection, or an attempt at one that is on its way (a first join, or a join
            // again that is neither waiting for its turn nor for a network).
            val inHand = s == VoiceStatus.Connected || s == VoiceStatus.Connecting ||
                (s == VoiceStatus.Reconnecting && retryTimer == null && !waitingForNetwork)
            if (inHand && !port.online()) lost(0, counts = false)
            return
        }
        val before = networkId
        if (id != null) networkId = id
        // Another network may well reach the voice port: the count starts again, and its sentence goes.
        if (id != null && before != null && id != before && unreached > 0) startCountAgain()
        if (waitingForNetwork && s == VoiceStatus.Reconnecting) {
            waitingForNetwork = false
            connectNow()
        } else if (s == VoiceStatus.Connected && id != null && before != null && id != before) {
            renew()
        }
    }

    /**
     * What kept this phone from the voice port is gone (the person allowed the local network): the
     * tries before say nothing any more, and the next one, if it only waits for its turn, goes now.
     */
    fun mayReach() {
        if (!active || unreached == 0) return
        // Not when it waits because the server asked for that.
        val waits = retryTimer != null && !waitingForNetwork && !serverWait && unreachedWords != null && _waitWords.value == unreachedWords
        startCountAgain()
        if (waits && _status.value == VoiceStatus.Reconnecting) connectNow()
    }

    // ---- inside ----------------------------------------------------------------------------------

    private fun connectNow() {
        retryTimer?.invoke(); retryTimer = null
        connectTimer?.invoke(); connectTimer = null
        stopDrop()
        sayUnreached()
        attempt++
        answered = false
        linked = false
        stateRetries = 0
        // The server's word was about the connection before: only this one's counts from now.
        serverSaysMuted = false
        serverSaysDeafened = false
        show()
        val a = attempt
        val join = VoiceJoin(_channel.value ?: 0, _muted.value, _deafened.value, recordingNow)
        told = join.muted to join.deafened
        // Until the answer (see [answered]); the HTTP join's own limit ends it well before this.
        connectTimer = port.later(JOIN_MS) { connectTimer = null; if (current(a) && !answered) lost(0) }
        port.connect(a, join)
    }

    private fun up() {
        connectTimer?.invoke(); connectTimer = null
        giveUpTimer?.invoke(); giveUpTimer = null
        retries = 0
        unreached = 0
        _waitWords.value = null
        // The first connection of this join, not a reconnect: the joining sound.
        val first = _since.value == 0L
        if (first) _since.value = port.wall()
        _status.value = VoiceStatus.Connected
        if (first) port.sound(VoiceSound.Joined)
        pendingMove?.let { pendingMove = null; move(it) }
    }

    /**
     * The connection is gone (or the server asked to wait [waitMs]): try again on the schedule.
     * [counts]: an attempt answered and never connected counts towards [unreached] (not when every
     * network went).
     */
    private fun lost(waitMs: Long, counts: Boolean = true) {
        if (counts && answered && !linked) {
            if (unreached == 0) unreachedSince = answeredAt
            unreached++
        }
        stopTimers()
        attempt++
        answered = false
        linked = false
        hear(emptySet())
        show()
        // The next join carries the channel a move was on its way to.
        (pendingMove ?: _moving.value)?.let { _channel.value = it }
        pendingMove = null
        moveFrom = null
        _moving.value = null
        port.disconnect()
        _status.value = VoiceStatus.Reconnecting
        if (giveUpTimer == null) giveUpTimer = port.later(GIVE_UP_MS) { giveUpTimer = null; fail(VOICE_GAVE_UP, tell = true, silent = true) }
        sayUnreached()
        serverWait = waitMs > 0
        val wait = maxOf(voiceRetryDelay(retries), waitMs)
        retries++
        val a = attempt
        retryTimer = port.later(wait) {
            retryTimer = null
            if (a == attempt) sayUnreached()
            if (a != attempt || _status.value != VoiceStatus.Reconnecting) return@later
            // The server may still hold this phone's session in the channel: it is told it left.
            if (unreachedOver()) return@later fail(port.unreachableWords(), tell = true)
            if (!port.online()) waitingForNetwork = true else connectNow()
        }
    }

    /** What [waitWords] says between refusals: the port can't be reached, once two attempts in a row say so. */
    private fun sayUnreached() {
        unreachedWords = if (unreached >= UNREACHED_SHOWN) port.unreachableWords() else null
        _waitWords.value = unreachedWords
    }

    /** What [sayUnreached] said last: why the port isn't reached may be another reason by the time it is taken back. */
    private var unreachedWords: String? = null

    /** The attempts so far say nothing of the next: their count goes, and what was said of them. */
    private fun startCountAgain() {
        if (unreached >= UNREACHED_SHOWN && _waitWords.value == unreachedWords) _waitWords.value = null
        unreached = 0
    }

    /**
     * A try now, answered at once, would still have its [CONNECT_MS] running [UNREACHABLE_MS] after
     * the answer to the first attempt that never connected: voice fails instead. The time a try
     * takes to be answered is not counted, so voice fails after about two minutes: sooner or later
     * than that, by up to a try's length, when answers are slow.
     */
    private fun unreachedOver(): Boolean = unreached >= UNREACHED_SHOWN && port.now() + CONNECT_MS - unreachedSince > UNREACHABLE_MS

    /**
     * Voice fails with [sentence]; [tell] says the server is told (POST /voice/leave), as when the
     * person leaves, and [silent] that the leaving sound doesn't play.
     */
    private fun fail(sentence: String, tell: Boolean = false, silent: Boolean = false) {
        stopTimers()
        attempt++
        val last = _channel.value
        // Voice ending for somebody who was in sounds; a join refused before it ever connected does not.
        val wasUp = _since.value != 0L
        reset()
        _lastChannel.value = last
        _status.value = VoiceStatus.Failed(sentence)
        port.end(tell = tell, wasUp = wasUp && !silent)
    }

    private fun reset() {
        giveUpTimer?.invoke(); giveUpTimer = null
        pendingMove = null
        unreached = 0
        answered = false
        linked = false
        waitingForNetwork = false
        told = null
        serverSaysMuted = false
        serverSaysDeafened = false
        heard = emptySet()
        _seat.value = null
        moveFrom = null
        _moving.value = null
        _since.value = 0
        _micWanted.value = false
        _held.value = false
        _serverMuted.value = false
        _suppressed.value = false
        _channel.value = null
        _waitWords.value = null
        show()
    }

    private fun stopTimers() {
        retryTimer?.invoke(); retryTimer = null
        connectTimer?.invoke(); connectTimer = null
        stopDrop()
        stateTimer?.invoke(); stateTimer = null
        showTimer?.invoke(); showTimer = null
        stateRetries = 0
    }

    /** The wait of a disconnected link ends (it is back, or the connection goes): [linkDown] goes with it. */
    private fun stopDrop() {
        dropTimer?.invoke(); dropTimer = null
        _linkDown.value = false
    }

    private fun derive() {
        val deaf = _selfDeafened.value || _held.value
        _deafened.value = deaf
        _muted.value = deaf || _selfMuted.value || _mic.value != MicPermission.Granted
    }

    private fun applyAudio() {
        if (!active) return
        port.recording(recordingNow)
        port.speakerMuted(_deafened.value)
    }

    /**
     * What is shown, from what holds and the server's word (see [voiceShown]); while the server's
     * word is not shown yet only for want of time, it is looked at again when that time is up.
     * [talking] follows.
     */
    private fun show() {
        showTimer?.invoke(); showTimer = null
        // Only the word heard on this connection counts (it is forgotten as each one is made),
        // and only once its join is answered.
        val says = answered
        val since = port.now() - changedAt
        val deaf = voiceShown(_deafened.value, says && serverSaysDeafened, since)
        _shownDeafened.value = deaf
        _shownMuted.value = deaf || voiceShown(_muted.value, says && serverSaysMuted, since)
        _seenMuted.value = _shownMuted.value || _serverMuted.value || _suppressed.value
        val waiting = (serverSaysMuted && !_muted.value) || (serverSaysDeafened && !_deafened.value)
        if (says && waiting && since < SERVER_WORD_MS) {
            showTimer = port.later(SERVER_WORD_MS - since) { showTimer = null; show() }
        }
        publishTalking()
    }

    /** The sessions the server says are heard now. */
    private fun hear(sessions: Set<Long>) {
        heard = sessions
        publishTalking()
    }

    private fun publishTalking() {
        val own = _seat.value?.session
        _talking.value = when {
            _linkDown.value -> emptySet()
            own != null && _seenMuted.value && own in heard -> heard - own
            else -> heard
        }
    }

    private fun tell() {
        stateTimer?.invoke(); stateTimer = null
        told = _muted.value to _deafened.value
        port.sendState(attempt, _muted.value, _deafened.value)
    }

    /**
     * A choice or a hold changed: what holds now, applied, shown, and told to the server once it
     * has the session. A tap ([tapped]) made while what was shown was the server's word, not what
     * holds, is told even when it changes nothing that holds: the server is asked again. Any
     * other tap that changes nothing that holds asks the server for nothing.
     */
    private fun changed(tapped: Boolean = false) {
        val before = _muted.value to _deafened.value
        val stale = _shownMuted.value != _muted.value || _shownDeafened.value != _deafened.value
        derive()
        if (tapped || before != (_muted.value to _deafened.value)) changedAt = port.now()
        show()
        if (!active) return
        applyAudio()
        if (answered && ((tapped && stale) || told != (_muted.value to _deafened.value))) tell()
    }

    companion object {
        /** A connection disconnected this long is taken for lost. */
        const val DROP_MS = 5_000L
        /** A join answered and not connected in this long after its answer is tried again. */
        const val CONNECT_MS = 25_000L
        /** A join not answered in this long is tried again (the HTTP join gives up sooner: [VOICE_JOIN_CALL_MS]). */
        const val JOIN_MS = 40_000L
        /** Attempts in a row, answered and never connected, after which the port is said to be unreachable. */
        const val UNREACHED_SHOWN = 2
        /** About how long the port may stay unreachable, from the answer to the first of those attempts, before voice fails (see [unreachedOver]). */
        const val UNREACHABLE_MS = 120_000L
        /** How long voice may be without a connection, in a row, before it is given up. */
        const val GIVE_UP_MS = 30 * 60_000L
        /** How long a change of mute or deafen, or a join, shows as asked before the voice server's word is shown instead. */
        const val SERVER_WORD_MS = 2_000L
    }
}

/**
 * Whether this phone is shown muted (or deafened): when the person wants it ([wanted]), or when the
 * voice server says so ([serverSays]) and [sinceChangeMs] (since what is wanted last changed, the
 * person last tapped, or the join was answered) is [VoiceCore.SERVER_WORD_MS] or more.
 */
internal fun voiceShown(wanted: Boolean, serverSays: Boolean, sinceChangeMs: Long): Boolean =
    wanted || (serverSays && sinceChangeMs >= VoiceCore.SERVER_WORD_MS)

/**
 * Tells the server the newest mute and deafen state, one request at a time, so that two quick
 * taps never reach it the wrong way round. [post] sends one and gives back its refusal (null when
 * taken); [done] hears how the newest went, with the connection it was sent on. A request that
 * comes back after a newer state, or the same state on a newer connection, was asked for says
 * nothing: the newest goes next, and is the one heard.
 */
internal class VoiceStateSender(
    private val scope: CoroutineScope,
    private val post: suspend (muted: Boolean, deafened: Boolean) -> VoiceRefusal?,
    private val done: (attempt: Int, refusal: VoiceRefusal?) -> Unit,
) {
    private var wanted: Pair<Boolean, Boolean>? = null
    /** Counts the sends: the same state sent again while a request is out goes again after it. */
    private var sends = 0L
    private var attempt = 0
    private var job: Job? = null

    /** Sends [muted] and [deafened] on the connection of [attempt], after the request out now, if any. */
    fun send(attempt: Int, muted: Boolean, deafened: Boolean) {
        wanted = muted to deafened
        sends++
        this.attempt = attempt
        if (job?.isActive == true) return
        job = scope.launch {
            while (true) {
                val w = wanted ?: break
                val n = sends
                val on = this@VoiceStateSender.attempt
                val refusal = post(w.first, w.second)
                if (sends != n || this@VoiceStateSender.attempt != on) continue
                done(on, refusal)
                break
            }
        }
    }

    /**
     * Before a new join: forgets what was wanted (the join carries the newest), and waits for the
     * request out now, if any, to be answered, so that it reaches the server before the join
     * does. Nothing of it is heard. A request still not answered after [limitMs] is given up: its
     * coroutine is cancelled, which cancels it on the wire (over HTTP/2 that ends the request, not
     * the connection), the join goes, and the new connection's states never wait behind it. One already on its way may still reach the server
     * after the join, and the voice server's word then shows it.
     */
    suspend fun settle(limitMs: Long = SETTLE_MS) {
        wanted = null
        sends++
        val out = job ?: return
        if (withTimeoutOrNull(limitMs) { out.join() } == null) {
            out.cancel()
            if (job === out) job = null
        }
    }

    companion object {
        /** The longest a join waits for a state request of an earlier connection (one answers in moments). */
        const val SETTLE_MS = 2_000L
    }

    /** Forgets what was wanted, and stops the request out now. */
    fun stop() {
        job?.cancel()
        job = null
        wanted = null
    }
}

/** The waits before each new try of a leave the server did not take: 1, 2 and 4 seconds. */
internal val VOICE_LEAVE_RETRY_MS = listOf(1_000L, 2_000L, 4_000L)

/**
 * Tells the server this phone left (POST /voice/leave). [post] sends it once and gives back its
 * refusal (null when taken). One that nothing answered, or that was refused for a while (see
 * [voiceRefusalOf]), is sent again after each of [VOICE_LEAVE_RETRY_MS] in turn ([wait] waits);
 * any other refusal ends it, since a try again would change nothing. Gives back how many were sent.
 */
internal suspend fun voiceLeaveTries(post: suspend () -> VoiceRefusal?, wait: suspend (Long) -> Unit): Int {
    var sent = 0
    for (pause in listOf(0L) + VOICE_LEAVE_RETRY_MS) {
        if (pause > 0) wait(pause)
        sent++
        val refusal = post() ?: return sent
        if (refusal.retry != VoiceRetry.Wait) return sent
    }
    return sent
}
