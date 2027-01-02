package ceo.villa.matty.plugins.villanet

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import ceo.villa.matty.BuildConfig
import ceo.villa.matty.data.net.LocalNetwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoDecoder
import org.webrtc.VideoDecoderFactory
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** How live streams play: like a video, not like a phone call. */
val MEDIA_AUDIO: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
    .build()

/**
 * Shared WebRTC plumbing: the library set up once per process, and the streams' factory and EGL
 * context (one for the whole process). Voice channels have a factory of their own ([VoiceRtc]).
 */
object Rtc {
    @Volatile private var factory: PeerConnectionFactory? = null
    @Volatile private var initialized = false
    val egl: EglBase by lazy { EglBase.create() }

    /**
     * Sets the library up, once per process. Both factories call it: setting it up again would
     * reset what it holds for the whole process under a factory already running.
     */
    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions()
            )
            initialized = true
        }
    }

    fun factory(context: Context): PeerConnectionFactory = factory ?: synchronized(this) {
        factory ?: run {
            ensureInitialized(context)
            val adm = JavaAudioDeviceModule.builder(context.applicationContext)
                .setUseStereoOutput(true)
                // WebRTC plays as a voice call by default (USAGE_VOICE_COMMUNICATION), which
                // Android routes to the earpiece. A stream is media: speaker, headphones or Bluetooth.
                .setAudioAttributes(MEDIA_AUDIO)
                // Receive-only: no microphone processing, nothing that switches to call mode.
                .setUseHardwareAcousticEchoCanceler(false)
                .setUseHardwareNoiseSuppressor(false)
                // A thread that wakes up every half minute to write the phone's volume in the log.
                .setEnableVolumeLogger(false)
                .createAudioDeviceModule()
            // No encoders: a stream is only ever received.
            PeerConnectionFactory.builder()
                .setAudioDeviceModule(adm)
                .setVideoDecoderFactory(StreamDecoders(DefaultVideoDecoderFactory(egl.eglBaseContext)))
                .createPeerConnectionFactory()
                .also { factory = it }
        }
    }
}

/**
 * The pictures a stream can be had in: what the phone decodes, less H.265, which Jitsi's build of
 * WebRTC has no code to receive. Looked up once: WebRTC asks at every offer.
 */
internal class StreamDecoders(private val phone: VideoDecoderFactory) : VideoDecoderFactory {
    private val known by lazy { phone.supportedCodecs.filterNot { it.name.equals("H265", ignoreCase = true) }.toTypedArray() }
    override fun getSupportedCodecs(): Array<VideoCodecInfo> = known
    override fun createDecoder(codec: VideoCodecInfo): VideoDecoder? = phone.createDecoder(codec)
}

enum class WhepState { Idle, Connecting, Playing, Failed }

/** What VillaNET says of a stream whose player has had nothing from it for a while: see [WhepPlayer]. */
enum class OnAir { Live, Paused, Gone, Unknown }

/**
 * Receive-only WHEP session, matching VillaNET's web player: audio then video recvonly
 * transceivers, no ICE servers, an ICE-restart offer with stereo Opus, and the offer POSTed
 * straight away (Broadcast Box finds the peer itself). Stopping is just closing the peer.
 *
 * Always both, the sound and the picture, in one session: a picture nobody is looking at
 * ([pictureWanted]) is switched off on this side only. The offer always carries both an audio and
 * a video section, as the web player's does.
 */
class WhepPlayer(
    private val context: Context,
    private val api: VillaNetApi,
    /** Told when the stream had to be muted, because Android didn't give it the phone's sound: see [StreamSound]. */
    private val soundRefused: () -> Unit = {},
    /** Whether the server's answer names addresses Android keeps Matty from: see [LocalNetwork.inTheWayOfMedia]. */
    private val blocked: (sdp: String) -> Boolean = { false },
    /** Whether "Even out volume" is on, and each time it is switched: that is heard at once. */
    private val evenVolume: Flow<Boolean>,
    /**
     * What VillaNET says of the stream [handle] right now, asked afresh of the server (on the
     * main thread) once nothing has arrived from it for a while: still listed, paused ("Back
     * soon"), gone, or [OnAir.Unknown] when the server couldn't be asked.
     */
    private val onAir: suspend (handle: String) -> OnAir = { OnAir.Live },
) {
    companion object {
        /** The error when another app took the audio: the panel offers Resume rather than Try again. */
        const val PAUSED_FOR_AUDIO = "Paused because other audio started playing."
        private const val SILENCE_CHECK_MS = 5_000L
        /** This many checks with nothing received (25 s), and VillaNET is asked about the stream; and again every so many. */
        private const val SILENCE_CHECKS = 5
        /**
         * This many (six minutes) with nothing received while VillaNET still lists the stream as
         * on the air, and it is taken for dead. Long on purpose: VillaNET itself only learns that
         * a streamer paused when it next asks Broadcast Box, which an admin can set to as seldom
         * as every five minutes, and a pause must never be taken for an ending.
         */
        private const val DEAD_CHECKS = 72
        /**
         * A picture nobody can see (Matty minimised, the screen off) is still received for this
         * long: a glance at another app and back changes nothing. After it, only the sound is.
         */
        private const val PICTURE_OFF_AFTER_MS = 10_000L
        /** This many checks with a picture arriving and no frame coming of it (20 s), and it is said that there is none to see. */
        private const val PICTURE_CHECKS = 4
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var silenceWatch: kotlinx.coroutines.Job? = null
    /** The connection being made. Stopped with it: a closed one is never touched again. */
    private var setup: kotlinx.coroutines.Job? = null
    private val audioManager = context.getSystemService(AudioManager::class.java)

    // Like any video player: hold audio focus while the stream can be heard.
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(MEDIA_AUDIO)
        .setOnAudioFocusChangeListener { change ->
            scope.launch {
                when (change) {
                    // Music or a clip took over for good: stop, and say so with a way back.
                    AudioManager.AUDIOFOCUS_LOSS -> if (!muted && _state.value != WhepState.Idle) {
                        stop()
                        _error.value = PAUSED_FOR_AUDIO
                        _state.value = WhepState.Failed
                    }
                    // A live stream can't pause: go quiet while a call, alarm or voice note plays.
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> setGain(0.0)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> setGain(0.2)
                    AudioManager.AUDIOFOCUS_GAIN -> setGain(1.0)
                }
            }
        }
        .build()

    /** The volume the audio focus allows: 1 normally, 0 or a duck while something else talks. */
    private var gain = 1.0
    private fun setGain(g: Double) { gain = g; setVolume() }
    /** What goes to the speaker: nothing of a muted stream, whatever WebRTC plays of it. */
    private fun setVolume() { tone.volume = if (muted) 0.0 else gain }

    /** "Even out volume" is on. Read by WebRTC's playing thread. */
    @Volatile private var evenOut = false
    /** This session's sound on its way to the speaker: evened out, and as loud as the audio focus allows. */
    private var tone = StreamTone { evenOut }

    init { scope.launch { evenVolume.collect { evenOut = it } } }

    // Headphones unplugged or Bluetooth dropped: don't let the stream jump to the loudspeaker.
    private var noisyRegistered = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) muted = true
        }
    }

    private fun listenForNoisy(on: Boolean) {
        if (on && !noisyRegistered) {
            context.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED)
            noisyRegistered = true
        } else if (!on && noisyRegistered) {
            runCatching { context.unregisterReceiver(noisy) }
            noisyRegistered = false
        }
    }

    private var pc: PeerConnection? = null
    /** Every view showing the stream (the panel's and full screen's can overlap as layouts change). */
    private val sinks = java.util.concurrent.CopyOnWriteArraySet<VideoSink>()
    private var videoTrack: VideoTrack? = null
    private var audioTrack: AudioTrack? = null
    private var generation = 0
    /** The server's answer to this session's offer. */
    private var answer: String? = null
    /** This session has played: only one that never did may be blocked. */
    private var everPlayed = false
    /** Whose stream this session is. */
    private var playing: String? = null
    /** The picture's half of the connection. Goes with it, and with the first look at the connection's `transceivers`. */
    private var pictureSection: RtpTransceiver? = null

    /** When the picture stopped being wanted; null while it is wanted. */
    private var unwantedSince: Long? = null
    /** Whether the picture is being received, and so decoded: only [receivePicture] changes it. */
    private var receiving = true

    private val _state = MutableStateFlow(WhepState.Idle)
    val state: StateFlow<WhepState> = _state

    /** Goes up with every play(): a view starts afresh (blank, poster up) for each session. */
    private val _session = MutableStateFlow(0)
    val session: StateFlow<Int> = _session
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val sound = StreamSound(
        ask = {
            (audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED).also { if (it) setGain(1.0) }
        },
        letGo = { audioManager.abandonAudioFocusRequest(focus) },
        refused = { soundRefused() },
    )
    /** Observable, so the mute button follows changes made here (e.g. headphones unplugged). */
    val mutedState: StateFlow<Boolean> = sound.muted

    /** Unmuting it may be refused, as during a phone call: it stays muted then, and that is said. See [StreamSound]. */
    var muted: Boolean
        get() = sound.muted.value
        set(value) { heard { sound.mute(value) } }

    /** Goes quiet for another of Matty's own sounds, and comes back after it, or doesn't: see [StreamSound]. */
    internal fun makeRoom() = heard { sound.makeRoom() }
    internal fun comeBack() = heard { sound.comeBack() }
    internal fun stayQuiet() = sound.stayQuiet()

    /** After [change], the stream is heard or not as [sound] now has it. */
    private fun heard(change: () -> Unit) {
        change()
        audioTrack?.setEnabled(!muted)
        setVolume()
    }

    private val _picture = MutableStateFlow(true)
    /**
     * False from the moment the picture stops being received until the first frame after it is
     * received again: meanwhile a view has nothing new to draw, and shows what it last drew (or
     * the stream's still).
     */
    val picture: StateFlow<Boolean> = _picture

    private val _pictureFails = MutableStateFlow(false)
    /** The stream sends a picture in a form Matty can't show, and plays for its sound: see [PictureWatch]. */
    val pictureFails: StateFlow<Boolean> = _pictureFails

    /**
     * Whether anybody can see the picture: false while Matty is minimised or the screen is off,
     * when a stream plays on for its sound. A picture left unwanted is, after a short while, no
     * longer received at all, which is what spares decoding every frame of it for nobody (the
     * watch decides when: see [StreamWatch]). Wanted again, it is received again at once; it
     * shows from the stream's next key frame, which is asked for.
     *
     * This side only: Broadcast Box goes on sending the picture, and it is still downloaded.
     */
    var pictureWanted: Boolean
        get() = unwantedSince == null
        set(value) {
            if (value == pictureWanted) return
            unwantedSince = if (value) null else SystemClock.elapsedRealtime()
            if (value) receivePicture(true)
        }

    private val awaitingFrame = AtomicBoolean(false)
    private var awaitedSince = 0L
    /**
     * Told of the first frame after the picture is received again. Called on the decoder's
     * thread, for each frame until it's taken off the track: only the first is passed on.
     */
    private val firstFrameBack: VideoSink = VideoSink {
        if (awaitingFrame.compareAndSet(true, false)) scope.launch {
            if (receiving) {
                _picture.value = true
                if (BuildConfig.DEBUG) Log.d("Matty", "stream picture: its first frame, ${SystemClock.elapsedRealtime() - awaitedSince} ms after it was received again")
            }
            videoTrack?.let { t -> runCatching { t.removeSink(firstFrameBack) } }
        }
    }

    /** Changes the connection to what [receivePicture] last asked for; it ends once it has. */
    private var switching: kotlinx.coroutines.Job? = null
    /** What the connection receives, as [switching] left it. */
    private var received = true
    /** A stream whose connection wouldn't have its picture switched: it keeps it from then on. */
    private var unswitchable: String? = null

    /**
     * Starts or stops receiving the picture. Stopped, its packets are dropped as they arrive:
     * nothing is put together or decoded, and nothing of it is counted as received. Started
     * again, the decoder begins afresh and waits for a key frame (asking for one).
     */
    private fun receivePicture(on: Boolean) {
        val track = videoTrack ?: return
        if (on == receiving || (!on && unswitchable == playing)) return
        receiving = on
        if (on) {
            awaitedSince = SystemClock.elapsedRealtime()
            awaitingFrame.set(true)
            runCatching { track.addSink(firstFrameBack) }
        } else {
            awaitingFrame.set(false)
            runCatching { track.removeSink(firstFrameBack) }
            _picture.value = false
        }
        if (switching?.isActive == true) return
        val gen = generation
        switching = scope.launch {
            // Asked for the other way round while this was going on: then that is next.
            while (gen == generation && received != receiving) {
                val to = receiving
                val began = SystemClock.elapsedRealtime()
                try {
                    switchPicture(to)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (gen != generation) return@launch
                    Log.w("Matty", "Couldn't switch the stream's picture", e)
                    // What the connection receives now isn't known. A new one has its picture from the start, and keeps it.
                    unswitchable = playing
                    playing?.let { play(it) }
                    return@launch
                }
                received = to
                if (BuildConfig.DEBUG) Log.d("Matty", "stream picture: ${if (to) "received again" else "no longer received (sound only)"}, switched in ${SystemClock.elapsedRealtime() - began} ms")
            }
        }
    }

    /**
     * Tells this side's end of the connection whether there is a picture to receive, by going
     * through the offer and the answer once more. Nothing is sent: the server goes on as it
     * was, and its one answer is taken again, with the picture switched off in it or not.
     */
    private suspend fun switchPicture(on: Boolean) {
        val peer = pc ?: return
        val answer = answer ?: return
        val section = pictureSection ?: return
        fun receive(direction: RtpTransceiver.RtpTransceiverDirection) = check(section.setDirection(direction)) { "WebRTC keeps the picture as it is" }
        suspend fun agree(answer: String) {
            peer.awaitSetLocal(peer.awaitOffer(MediaConstraints()).inStereo())
            peer.awaitSetRemote(SessionDescription(SessionDescription.Type.ANSWER, answer))
        }
        if (on) {
            receive(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
            agree(answer)
        } else {
            // First as if the server sent another picture, so that WebRTC lets go of all it keeps of this one. It
            // knows the packets by numbers that begin again after 65,536, and would take an H.264 picture's for old
            // ones once half of those have gone by. So each time it begins afresh.
            val another = withAnotherPicture(answer)
            if (another != answer) agree(another)
            receive(RtpTransceiver.RtpTransceiverDirection.INACTIVE)
            agree(withoutPicture(another))
        }
    }

    fun attachSink(s: VideoSink) { if (sinks.add(s)) videoTrack?.addSink(s) }

    fun detachSink(s: VideoSink) { if (sinks.remove(s)) videoTrack?.let { t -> runCatching { t.removeSink(s) } } }

    fun play(handle: String) {
        stop()
        _session.value++
        val gen = ++generation
        answer = null
        everPlayed = false
        playing = handle
        _state.value = WhepState.Connecting
        _error.value = null
        tone = StreamTone { evenOut }
        gain = 1.0
        sound.begin()
        setVolume()
        StreamSpeaker.play(tone)
        listenForNoisy(true)
        setup = scope.launch {
            // Stopped, or another stream chosen, before this had its turn: a connection made now would be nobody's to close.
            if (gen != generation) return@launch
            try {
                val factory = Rtc.factory(context)
                val config = PeerConnection.RTCConfiguration(emptyList()).apply {
                    sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                }
                val peer = factory.createPeerConnection(config, observer(gen, handle)) ?: error("WebRTC unavailable")
                pc = peer
                val recv = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
                peer.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, recv)
                pictureSection = peer.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, recv)
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
                }
                val offer = peer.awaitOffer(constraints)
                if (gen != generation) return@launch
                val munged = offer.inStereo()
                peer.awaitSetLocal(munged)
                if (gen != generation) return@launch
                val answered = withFewAddresses(api.whep(handle, munged.description))
                if (gen != generation) return@launch
                answer = answered
                peer.awaitSetRemote(SessionDescription(SessionDescription.Type.ANSWER, answered))
            } catch (t: Throwable) {
                if (gen != generation) return@launch
                Log.w("Matty", "WHEP failed", t)
                _error.value = playTroubleWords(t)
                _state.value = WhepState.Failed
                closePeer()
                sound.end()
                listenForNoisy(false)
            }
        }
    }

    /**
     * Watches the stream while it plays, a look every few seconds: lets go of one that has
     * stopped arriving (a paused one is waited for), and stops receiving a picture nobody is
     * looking at. What is decided, and why, is [StreamWatch]'s; this does the looking and the
     * doing.
     */
    private fun watchForSilence(gen: Int, handle: String) {
        // One watcher per session: a connection that drops and recovers reports CONNECTED again.
        silenceWatch?.cancel()
        silenceWatch = scope.launch {
            val watch = StreamWatch(SILENCE_CHECKS, DEAD_CHECKS, PICTURE_OFF_AFTER_MS)
            val pictures = PictureWatch(PICTURE_CHECKS)
            while (gen == generation && _state.value == WhepState.Playing) {
                delay(SILENCE_CHECK_MS)
                val peer = pc ?: return@launch
                if (gen != generation || _state.value != WhepState.Playing) return@launch
                val got = runCatching { peer.received() }.getOrNull() ?: continue
                if (gen != generation || _state.value != WhepState.Playing) return@launch
                val look = watch.look(got.audio, got.video, unwantedSince?.let { SystemClock.elapsedRealtime() - it })
                receivePicture(look.picture)
                _pictureFails.value = pictures.cantBeShown(got.video, got.frames)
                if (BuildConfig.DEBUG) Log.d("Matty", "stream watch: sound ${got.audio} B, picture ${got.video} B, ${got.frames} frames decoded; picture ${if (receiving) "received" else "not received"}${if (look.ask) "; nothing arriving, asking VillaNET" else ""}")
                if (!look.ask) continue
                if (!watch.answered(onAir(handle))) continue
                if (gen != generation || _state.value != WhepState.Playing) return@launch
                _error.value = "This stream has stopped."
                _state.value = WhepState.Failed
                closePeer()
                sound.end()
                listenForNoisy(false)
                return@launch
            }
        }
    }

    fun stop() {
        generation++
        silenceWatch?.cancel()
        silenceWatch = null
        setup?.cancel()
        setup = null
        closePeer()
        sound.end()
        listenForNoisy(false)
        _state.value = WhepState.Idle
    }

    /**
     * For a stream that is stopped or has failed and is about to be played again by itself: headphones
     * unplugged meanwhile still mute it, so that it doesn't come back on the loudspeaker.
     */
    fun aboutToPlayAgain() = listenForNoisy(true)

    fun release() {
        stop()
        scope.cancel()
    }

    private fun closePeer() {
        switching?.cancel()
        switching = null
        received = true
        pictureSection = null
        videoTrack?.let { t ->
            sinks.forEach { runCatching { t.removeSink(it) } }
            runCatching { t.removeSink(firstFrameBack) }
        }
        // The next session's picture is received from the start, whatever this one's was.
        awaitingFrame.set(false)
        receiving = true
        _picture.value = true
        _pictureFails.value = false
        videoTrack = null
        audioTrack = null
        pc?.let { runCatching { it.close(); it.dispose() } }
        pc = null
        // After the connection: until that is closed it plays on, and is to be no louder than it was.
        StreamSpeaker.stop(tone)
    }

    private fun observer(gen: Int, handle: String) = object : PeerConnection.Observer {
        /**
         * A session that failed is closed at once, but what it said before that may only be handled now,
         * if the main thread was busy: a late "connected" must not show a stream that is gone as playing.
         */
        private val closed get() = pc == null

        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidate(candidate: IceCandidate?) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            scope.launch {
                if (gen != generation || closed) return@launch
                when (newState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> { everPlayed = true; _state.value = WhepState.Playing; watchForSilence(gen, handle) }
                    // 'disconnected' recovers on its own most of the time; only 'failed' is final.
                    PeerConnection.PeerConnectionState.FAILED -> {
                        _error.value = if (!everPlayed && answer?.let(blocked) == true) LocalNetwork.STREAM_NEEDS else "Lost the connection to this stream."
                        _state.value = WhepState.Failed
                        closePeer()
                        sound.end()
                        listenForNoisy(false)
                    }
                    else -> {}
                }
            }
        }

        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
            val track = receiver?.track() ?: return
            scope.launch {
                if (gen != generation || closed) return@launch
                when (track) {
                    // Received again, it is told of again, and is the same one: what shows it is still on it.
                    // The receiver is the connection's own, which lets go of each of them when it is closed.
                    is VideoTrack -> if (videoTrack == null) { videoTrack = track; sinks.forEach { track.addSink(it) } }
                    is AudioTrack -> if (audioTrack == null) { audioTrack = track; track.setEnabled(!muted) }
                }
            }
        }
    }
}

/** The offer, asking for the sound in both channels. */
private fun SessionDescription.inStereo() = SessionDescription(type, description.replace("useinbandfec=1", "useinbandfec=1;stereo=1"))

private suspend fun PeerConnection.received(): Received = suspendCancellableCoroutine { cont ->
    getStats { report ->
        var audio = 0L
        var video = 0L
        var frames = 0L
        for (stats in report.statsMap.values) {
            if (stats.type != "inbound-rtp") continue
            val bytes = (stats.members["bytesReceived"] as? Number)?.toLong() ?: 0L
            if (stats.members["kind"] == "audio") audio += bytes
            else {
                video += bytes
                frames += (stats.members["framesDecoded"] as? Number)?.toLong() ?: 0L
            }
        }
        if (cont.isActive) cont.resume(Received(audio, video, frames))
    }
}

internal suspend fun PeerConnection.awaitOffer(c: MediaConstraints): SessionDescription = suspendCancellableCoroutine { cont ->
    createOffer(object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) { cont.resume(sdp) }
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) { cont.resumeWithException(IllegalStateException(error ?: "offer failed")) }
        override fun onSetFailure(error: String?) {}
    }, c)
}

internal suspend fun PeerConnection.awaitSetLocal(sdp: SessionDescription): Unit = suspendCancellableCoroutine { cont ->
    setLocalDescription(object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) {}
        override fun onSetSuccess() { cont.resume(Unit) }
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) { cont.resumeWithException(IllegalStateException(error ?: "local sdp failed")) }
    }, sdp)
}

internal suspend fun PeerConnection.awaitSetRemote(sdp: SessionDescription): Unit = suspendCancellableCoroutine { cont ->
    setRemoteDescription(object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) {}
        override fun onSetSuccess() { cont.resume(Unit) }
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) { cont.resumeWithException(IllegalStateException(error ?: "remote sdp failed")) }
    }, sdp)
}
