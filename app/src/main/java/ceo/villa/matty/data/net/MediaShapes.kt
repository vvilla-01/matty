package ceo.villa.matty.data.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The true shapes of pictures whose stored size is not the shape they show at (an upload whose
 * size ignores its turn), learned when one is decoded or measured before it is sent, by file id;
 * and those of other sites' pictures the server hasn't measured, by the picture's own address.
 * The first shape learned for a file is kept: a tile takes it once, and a later decode at another
 * scale never moves it again. Which pictures have been decoded is kept too, so a picture whose
 * shape is just what its tile guessed counts as [known]. [version] moves each time a file is first
 * known, so a tile on screen takes it at once. In memory only, the latest [MAX_KEPT] shapes and
 * [MAX_DECODED] decodes, and wiped with the session's data.
 */
class MediaShapes {
    private val shapes = LinkedHashMap<String, Float>()
    private val decodes = LinkedHashSet<String>()
    private val learned = MutableStateFlow(0)

    /** Moves each time a file is first [known] (and when the memory is wiped). */
    val version: StateFlow<Int> = learned.asStateFlow()

    fun shape(fileId: String): Float? = synchronized(shapes) { shapes[fileId] }

    /** Whether nothing more is to be learned about [fileId]'s shape: a shape is kept for it, or its picture was decoded. */
    fun known(fileId: String): Boolean = shape(fileId) != null || synchronized(shapes) { fileId in decodes }

    /**
     * Keeps that [fileId]'s picture was decoded, and learns the [shape] the decode found when it
     * differs from the file's own (null when it doesn't; see [learn]).
     */
    fun decoded(fileId: String, shape: Float?) {
        if (shape != null) learn(fileId, shape)
        val new = synchronized(shapes) {
            val first = !decodes.remove(fileId)
            decodes += fileId
            val eldest = decodes.iterator()
            while (decodes.size > MAX_DECODED) { eldest.next(); eldest.remove() }
            first && fileId !in shapes
        }
        if (new) learned.update { it + 1 }
    }

    /**
     * Learns [shape] (width over height) for [fileId], unless a shape is already kept for it: the
     * first one wins. Whether it was new.
     */
    fun learn(fileId: String, shape: Float): Boolean {
        if (!shape.isFinite() || shape <= 0f) return false
        val new = synchronized(shapes) {
            // Back in at the end, as the latest, with the shape it had; the eldest go once there are too many.
            val kept = shapes.remove(fileId)
            shapes[fileId] = kept ?: shape
            val eldest = shapes.keys.iterator()
            while (shapes.size > MAX_KEPT) { eldest.next(); eldest.remove() }
            kept == null
        }
        if (new) learned.update { it + 1 }
        return new
    }

    fun forget() {
        synchronized(shapes) { shapes.clear(); decodes.clear() }
        learned.update { it + 1 }
    }

    private companion object {
        const val MAX_KEPT = 400
        /** Every picture seen is decoded, so more of these are kept: an id is short. */
        const val MAX_DECODED = 2000
    }
}
