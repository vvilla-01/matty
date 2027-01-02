package ceo.villa.matty.plugins.villanet

/** What a look at a playing stream says to do: see [StreamWatch.look]. */
internal data class Look(
    /** Whether the stream's picture is to be received from here on. */
    val picture: Boolean,
    /** Nothing has arrived for long enough that VillaNET is to be asked about the stream. */
    val ask: Boolean,
)

/**
 * What a playing stream is watched for, a look every few seconds at how much of it has arrived.
 *
 * **A stream that has stopped arriving.** The connection itself can outlive the broadcast (the
 * relay still answers, with nothing to relay), and with Matty minimised nobody is looking at the
 * panel to see it end, so this is what lets go of a dead stream. Silence alone doesn't say which:
 * a streamer who paused sends nothing either, says "Back soon", and comes back on this same
 * connection, so their viewers wait as they do on the web. So after [askAfter] looks with nothing
 * received VillaNET is asked (a push may have been missed while minimised), and again each time
 * that many more pass: a stream that has left the list is let go at once, a paused one is waited
 * for, and one still listed as on the air is only given up on after [deadAfter].
 *
 * **A picture nobody is looking at.** With Matty minimised only the sound is wanted, and
 * receiving the picture means decoding every frame of it. Once it has been unwanted for
 * [pictureOffAfterMs] (a glance at another app and back changes nothing) it is no longer
 * received, but only while the sound is seen arriving. A picture that isn't received counts no
 * bytes, so from then on the sound is all that says the stream is alive: a stream with no sound
 * keeps its picture, and the moment the sound stops the picture is received again before any
 * silence is counted. What isn't looked for is never taken for missing.
 *
 * Not thread-safe: one watch per connection, used from one thread.
 */
internal class StreamWatch(
    private val askAfter: Int,
    private val deadAfter: Int,
    private val pictureOffAfterMs: Long,
) {
    private var audio = -1L
    private var total = -1L
    private var quiet = 0

    /** The picture wasn't being received since the last look: nothing can be said of it. */
    private var blind = false

    /**
     * One look: the sound's and the picture's bytes received so far, and for how long the picture
     * has been unwanted (null while it is wanted).
     */
    fun look(audioBytes: Long, videoBytes: Long, unwantedMs: Long?): Look {
        // Heard between two looks, not just at some time: a stream whose sound has stopped
        // (or that never had any) is one whose picture is the only sign of life.
        val heard = audio >= 0 && audioBytes != audio && audioBytes > 0
        audio = audioBytes
        val picture = unwantedMs == null || unwantedMs < pictureOffAfterMs || !heard

        val sum = audioBytes + videoBytes
        val arrived = sum != total
        total = sum
        val couldSee = !blind
        blind = !picture
        if (arrived || !couldSee) {
            quiet = 0
            return Look(picture, ask = false)
        }
        return Look(picture, ask = ++quiet % askAfter == 0)
    }

    /** What VillaNET said of the stream when asked ([Look.ask]): true when it is to be let go. */
    fun answered(onAir: OnAir): Boolean = when (onAir) {
        OnAir.Gone -> true
        OnAir.Paused -> { quiet = 0; false }
        OnAir.Live, OnAir.Unknown -> quiet >= deadAfter
    }
}

/**
 * Looks at the same time whether a stream sends a picture that can't be shown: more of it arrives at [after]
 * looks and not one frame comes of it, as of one in H.265 (see [StreamDecoders]). Not said at once, because
 * the first frame waits for the stream's next key frame.
 */
internal class PictureWatch(private val after: Int) {
    private var bytes = 0L
    private var looks = 0

    fun cantBeShown(videoBytes: Long, frames: Long): Boolean {
        looks = when {
            videoBytes == 0L || frames > 0 -> 0
            videoBytes != bytes -> looks + 1
            else -> looks
        }
        bytes = videoBytes
        return looks >= after
    }
}

/** What has been received of a stream so far: the sound's bytes, the picture's, and the frames decoded. */
internal class Received(val audio: Long, val video: Long, val frames: Long)

/**
 * The server's [answer] with the first [most] of its addresses, which is more than any server has: WebRTC
 * tries each of them with each of the phone's own.
 */
internal fun withFewAddresses(answer: String, most: Int = 200): String {
    val address = Regex("(?m)^a=candidate:.*\\r?\\n?")
    var addresses = 0
    return if (address.findAll(answer).drop(most).none()) answer else address.replace(answer) { if (++addresses > most) "" else it.value }
}

/** The server's [answer] as it would be if it had no picture to send: that section says it is at rest. */
internal fun withoutPicture(answer: String): String = answer.split(Regex("(?m)^(?=m=)")).joinToString("") { part ->
    if (part.startsWith("m=video")) part.replace(Regex("(?m)^a=(sendonly|sendrecv)(?=\\r?$)"), "a=inactive") else part
}

/**
 * The server's [answer] as it would be if it sent another picture than the one it sends: WebRTC knows a
 * picture by its number (`a=ssrc`), and this has one that nothing in the answer has.
 */
internal fun withAnotherPicture(answer: String): String {
    // Not 1, which WebRTC calls itself by.
    val other = generateSequence(2L) { it + 1 }.first { "a=ssrc:$it " !in answer }
    return answer.split(Regex("(?m)^(?=m=)")).joinToString("") { part ->
        if (!part.startsWith("m=video")) part
        else part.replace(Regex("(?m)^a=ssrc-group:.*\\r?\\n"), "").replace(Regex("(?m)^a=ssrc:\\d+(?= )"), "a=ssrc:$other")
    }
}
