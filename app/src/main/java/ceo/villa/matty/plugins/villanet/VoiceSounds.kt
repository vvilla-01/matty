package ceo.villa.matty.plugins.villanet

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import ceo.villa.matty.R

/**
 * Voice's four short sounds (res/raw, made by tools/sounds/make-voice-sounds.py): you join
 * ([Joined], also on your own move to another channel), you leave or voice ends for you
 * ([Left]), and somebody comes into or leaves your channel ([OtherJoined], [OtherLeft]).
 */
enum class VoiceSound { Joined, Left, OtherJoined, OtherLeft }

/** The longest sound, and a little more: the call's audio is released only after the leaving sound has played. */
internal const val LEAVE_SOUND_MS = 450L

/**
 * Who else is in this phone's voice channel, for the sounds of others coming and going. People
 * are compared, not sessions: by their Mattermost account when they have one, else by their name
 * on the voice server, so a connection that comes back with a new session is nobody new. This
 * phone's own session and every session of its account are never counted.
 *
 * Nobody already there sounds: the first roster seen once in the call is a baseline, taken again
 * silently whenever this phone's channel changes, the plugin's link to its voice server comes or
 * goes ([VnVoice.connected]), the snapshot goes, or the call is not up ([next]'s `inCall` false:
 * connecting, reconnecting, the link down).
 */
internal class VoiceOthers {
    private var base: Set<String>? = null
    private var channel: Int? = null
    private var connected = false

    /** What [voice] says now, with this phone at [seat]: a sound for somebody who came or went, or null. */
    fun next(voice: VnVoice?, seat: VoiceSeat?, inCall: Boolean): VoiceSound? {
        if (voice == null || seat == null || !inCall || !voice.connected) {
            base = null
            connected = voice?.connected == true
            return null
        }
        if (!connected || channel != seat.channel) base = null
        connected = true
        channel = seat.channel
        val now = voice.people.asSequence()
            .filter { it.channel == seat.channel && it.session != seat.session }
            .filter { seat.userId.isEmpty() || it.userId != seat.userId }
            .map { if (it.userId.isNotEmpty()) "u:${it.userId}" else "n:${it.name}" }
            .toSet()
        val before = base
        base = now
        if (before == null) return null
        return when {
            (now - before).isNotEmpty() -> VoiceSound.OtherJoined
            (before - now).isNotEmpty() -> VoiceSound.OtherLeft
            else -> null
        }
    }
}

/** At most one sound every [gapMs]: a crowd arriving at once is one sound. */
internal class VoiceSoundGate(private val gapMs: Long = 300L) {
    private var last: Long? = null

    /** Whether a sound may play at [nowMs]; when it may, that is the last one from now on. */
    fun allows(nowMs: Long): Boolean {
        val l = last
        if (l != null && nowMs - l < gapMs) return false
        last = nowMs
        return true
    }
}

/**
 * Plays the sounds on the call's own audio path (voice communication), so they come out where
 * the call does: the earpiece, the speaker, a headset or Bluetooth. Loaded when a call begins.
 * Main thread only.
 */
internal class VoiceSoundPlayer(private val context: Context) {
    private var pool: SoundPool? = null
    private val ids = HashMap<VoiceSound, Int>()
    private val loaded = HashSet<Int>()

    fun load() {
        if (pool != null) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val p = runCatching { SoundPool.Builder().setMaxStreams(2).setAudioAttributes(attrs).build() }.getOrNull() ?: return
        p.setOnLoadCompleteListener { _, id, status -> if (status == 0) loaded += id }
        pool = p
        for (s in VoiceSound.entries) runCatching { p.load(context, resOf(s), 1) }.getOrNull()?.let { ids[s] = it }
    }

    /** Plays [kind]; false when it could not (not loaded yet). */
    fun play(kind: VoiceSound): Boolean {
        val p = pool ?: return false
        val id = ids[kind]?.takeIf { it in loaded } ?: return false
        return p.play(id, 1f, 1f, 1, 0, 1f) != 0
    }

    private fun resOf(s: VoiceSound): Int = when (s) {
        VoiceSound.Joined -> R.raw.voice_join
        VoiceSound.Left -> R.raw.voice_leave
        VoiceSound.OtherJoined -> R.raw.voice_other_join
        VoiceSound.OtherLeft -> R.raw.voice_other_leave
    }
}
