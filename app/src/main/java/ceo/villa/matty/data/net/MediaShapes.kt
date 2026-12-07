package ceo.villa.matty.data.net

/**
 * The true shapes of pictures whose stored size is not the shape they show at (an upload whose
 * size ignores its turn), learned when one is decoded, by file id, so their tiles take it the next
 * time they are drawn. In memory only, the latest [MAX_KEPT], and wiped with the session's data.
 */
class MediaShapes {
    private val shapes = LinkedHashMap<String, Float>()

    fun shape(fileId: String): Float? = synchronized(shapes) { shapes[fileId] }

    fun learn(fileId: String, shape: Float) {
        synchronized(shapes) {
            // Back in at the end, as the latest; the eldest go once there are too many.
            shapes.remove(fileId)
            shapes[fileId] = shape
            val eldest = shapes.keys.iterator()
            while (shapes.size > MAX_KEPT) { eldest.next(); eldest.remove() }
        }
    }

    fun forget() = synchronized(shapes) { shapes.clear() }

    private companion object {
        const val MAX_KEPT = 400
    }
}
