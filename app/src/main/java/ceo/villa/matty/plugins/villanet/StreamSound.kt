package ceo.villa.matty.plugins.villanet

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What is said when Android doesn't give the stream the phone's sound, as during a phone call. */
internal const val STREAM_SOUND_REFUSED = "The stream is muted, because a phone call or another app has the sound."

/**
 * Whether the stream being watched may be heard. It holds the phone's sound while it plays and
 * isn't muted: a silent picture shouldn't stop somebody's music. [ask] asks Android for it, and
 * says whether it was given; [letGo] gives it back.
 *
 * Android refuses it during a phone call, while the phone rings, and to an app nobody sees. The
 * stream is muted then, or it would be heard over the call, and [refused] says so. It stays muted
 * until somebody unmutes it.
 *
 * This decides; [WhepPlayer] does it. Main thread only.
 */
internal class StreamSound(private val ask: () -> Boolean, private val letGo: () -> Unit, private val refused: () -> Unit) {
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted
    private var playing = false
    /** Muted to let another of Matty's own sounds be heard ([makeRoom]), and to be heard again after it. */
    private var madeRoom = false

    /** The stream starts to play. */
    fun begin() {
        playing = true
        if (!_muted.value && !ask()) {
            _muted.value = true
            refused()
        }
    }

    /** It plays no longer, for whatever reason. Whether it is muted is kept for the next one. */
    fun end() {
        playing = false
        letGo()
    }

    /**
     * The reader mutes or unmutes it, or the headphones came out. That is the last word: a stream
     * that had made room for another sound isn't brought back by the end of it any more.
     */
    fun mute(on: Boolean) {
        madeRoom = false
        if (on) {
            _muted.value = true
            letGo()
        } else if (_muted.value) {
            // Asked before anything is heard.
            if (!playing || ask()) _muted.value = false else refused()
        }
    }

    /** Another of Matty's own sounds is about to be heard: the stream goes quiet for it. */
    fun makeRoom() {
        if (_muted.value) return
        mute(true)
        madeRoom = true
    }

    /** That sound is over: the stream is heard as it was, unless somebody muted it meanwhile. */
    fun comeBack() { if (madeRoom) mute(false) }

    /** That sound was cut off by a phone call, another app, or the headphones coming out: the stream doesn't start up in its place. */
    fun stayQuiet() { madeRoom = false }
}
