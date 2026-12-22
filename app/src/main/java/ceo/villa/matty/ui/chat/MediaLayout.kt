package ceo.villa.matty.ui.chat

import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.net.MediaShapes
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * The sizes of a message's picture and video tiles, from the shapes known so far: a tile drawn at
 * a guess changes size once, when its file's real shape is learned, and never again (the first
 * shape learned for a file is kept). Each picture is drawn whole (fitted) inside its tile; a tile
 * only differs from its picture's shape where a limit bites.
 */

/** The narrowest and the widest shape (width over height) a tile takes. */
private const val SHAPE_MIN = 0.4f
private const val SHAPE_MAX = 3f
private const val GAP = 4f
private const val ROW_MIN = 90f
private const val ROW_MAX = 260f
private const val LONE_MAX = 260f
private const val NARROWEST = 80f

/** A tile's size, in dp. */
data class TileBox(val width: Float, val height: Float)

private fun Float.usable(): Float? = takeIf { it.isFinite() && it > 0f }

private fun clamped(shape: Float): Float = (shape.usable() ?: 1f).coerceIn(SHAPE_MIN, SHAPE_MAX)

/** A file's own shape, before any limit: its measured size, else 16:9 for a video and 4:3 for a picture. */
fun fileShape(width: Int, height: Int, isVideo: Boolean): Float = when {
    width > 0 && height > 0 -> width.toFloat() / height
    isVideo -> 16f / 9f
    else -> 4f / 3f
}

/**
 * The shape a file's tile is drawn at: the shape [learned] from the picture itself, else its
 * measured size, else (a video) the shape of its [still], else the default; within the limits.
 */
fun tileShape(width: Int, height: Int, isVideo: Boolean, still: Float?, learned: Float?): Float {
    val shape = learned?.usable()
        ?: if (width > 0 && height > 0) width.toFloat() / height
        else if (isVideo) still?.usable() ?: (16f / 9f)
        else 4f / 3f
    return clamped(shape)
}

/**
 * The shape [f]'s tile is drawn at, from what is known of it now: the shape [learned] from its
 * picture, else its measured size, else (a video) the shape of its still from [still], else the
 * default; within the limits.
 */
fun tileShapeOf(f: FileInfo, learned: MediaShapes, still: (fileId: String) -> Float?): Float =
    tileShape(f.width, f.height, f.isVideo, if (f.isVideo) still(f.id) else null, learned.shape(f.id))

/**
 * The shapes a post's tiles are drawn at by [mediaRows], two to a row. A file is known once
 * nothing more will be learned about its shape: it has a stored size, or a shape kept in [learned],
 * or its picture was decoded ([MediaShapes.known]); a video, the shape of its [still], or
 * [videoKnown] (a still learned or given up on). A row whose files are all known takes their
 * shapes ([tileShapeOf]); a row with a file not yet known keeps both files at their guess (the
 * stored size, else the default). So a row changes size at most once, when its last file becomes
 * known (not even then when every shape is its guess). An odd last file takes its own shape as
 * soon as it is known.
 */
fun rowTileShapes(
    files: List<FileInfo>,
    learned: MediaShapes,
    still: (fileId: String) -> Float?,
    videoKnown: (fileId: String) -> Boolean,
): List<Float> {
    fun known(f: FileInfo) = (f.width > 0 && f.height > 0) || learned.known(f.id) ||
        (f.isVideo && (still(f.id) != null || videoKnown(f.id)))
    fun guess(f: FileInfo) = tileShape(f.width, f.height, f.isVideo, null, null)
    return files.chunked(2).flatMap { row ->
        if (row.size == 1 || row.all(::known)) row.map { tileShapeOf(it, learned, still) } else row.map(::guess)
    }
}

/**
 * The shape of a decoded picture, when it differs by more than 10 % from the file's [own] shape
 * (an upload whose stored size ignores its turn); null when it is the same shape.
 */
fun shapeLearned(decodedWidth: Int, decodedHeight: Int, own: Float): Float? {
    if (decodedWidth <= 0 || decodedHeight <= 0 || own.usable() == null) return null
    val decoded = decodedWidth.toFloat() / decodedHeight
    return decoded.takeIf { abs(it / own - 1f) > 0.1f }
}

/**
 * Tiles for several files in a column [width] dp wide, two to a row: each row one height (90 to
 * 260 dp), filling the width with 4 dp between, each tile as wide as its shape asks but never
 * under 80 dp; an odd last file alone at its own shape, at most [width] wide and 260 high.
 */
fun mediaRows(shapes: List<Float>, width: Float): List<TileBox> {
    val out = ArrayList<TileBox>(shapes.size)
    var i = 0
    while (i < shapes.size) {
        if (i + 1 < shapes.size) {
            val a = clamped(shapes[i])
            val b = clamped(shapes[i + 1])
            val room = max(width - GAP, 0f)
            val height = (room / (a + b)).coerceIn(ROW_MIN, ROW_MAX)
            val first = if (room >= 2 * NARROWEST) (room * a / (a + b)).coerceIn(NARROWEST, room - NARROWEST) else room / 2
            out += TileBox(first, height)
            out += TileBox(room - first, height)
            i += 2
        } else {
            val s = clamped(shapes[i])
            val w = min(width, LONE_MAX * s)
            out += TileBox(max(w, min(NARROWEST, width)), max(w / s, NARROWEST))
            i++
        }
    }
    return out
}
