package ceo.villa.matty.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import ceo.villa.matty.container
import ceo.villa.matty.data.net.PictureWay
import ceo.villa.matty.data.net.VideoStill
import ceo.villa.matty.ui.LocalRepo
import coil3.compose.AsyncImage
import kotlin.math.roundToInt

/** The mark's side on a picture, and on one as small as a card's corner. */
val WayMarkSize = 18.dp
val SmallWayMarkSize = 14.dp

/** A picture with a side shorter than this has no room for a mark. */
private val SmallestMarked = 36.dp

/**
 * The small mark in the corner of every picture in the chat and the GIF picker that says which
 * [way] it came: a faint shield for one the server handed out, a warning triangle, less faint, for
 * one straight from another site. Nothing while that isn't known, and none on a picture that it
 * would cover. It is drawn over the picture and never in it, so a picture that is opened, copied
 * or saved has none. Browsers draw the same (the Matty plugin's pictureWay.ts).
 *
 * [shape] is the picture's width for its height where it is drawn whole inside this box, which can
 * leave bars; null for one that fills it.
 */
@Composable
fun BoxScope.WayMark(way: PictureWay?, size: Dp = WayMarkSize, shape: Float? = null) {
    if (way == null) return
    val site = way == PictureWay.Site
    Layout(
        content = {
            Box(
                Modifier.alpha(if (site) 0.95f else 0.62f).background(Color.Black.copy(alpha = if (site) 0.62f else 0.42f), RoundedCornerShape(27)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (site) Danger else Shield, if (site) "Straight from another site, not through your server" else null,
                    tint = if (site) Color(0xFFFFC233) else Color.White, modifier = Modifier.fillMaxSize(0.72f),
                )
            }
        },
        modifier = Modifier.matchParentSize(),
    ) { plates, room ->
        val gap = (if (size < WayMarkSize) 3.dp else 5.dp).roundToPx()
        val at = markPlace(IntSize(room.maxWidth, room.maxHeight), shape, size.roundToPx(), gap, SmallestMarked.toPx())
        val plate = plates.takeIf { at != null }?.first()?.measure(Constraints.fixed(size.roundToPx(), size.roundToPx()))
        layout(room.maxWidth, room.maxHeight) { if (at != null) plate?.place(at) }
    }
}

/**
 * Where a mark of [mark] pixels goes: [gap] into the bottom left corner of a picture of [shape],
 * drawn whole in the middle of [box] or, without a shape, filling it. Null when a side of the
 * picture is under [least].
 */
internal fun markPlace(box: IntSize, shape: Float?, mark: Int, gap: Int, least: Float): IntOffset? {
    val width = if (shape == null) box.width.toFloat() else minOf(box.width.toFloat(), box.height * shape)
    val height = if (shape == null) box.height.toFloat() else minOf(box.height.toFloat(), box.width / shape)
    if (width < least || height < least) return null
    return IntOffset(((box.width - width) / 2).roundToInt() + gap, ((box.height + height) / 2).roundToInt() - gap - mark)
}

/** The picture that [model] loads, filling its box, with its [WayMark] once it is there. */
@Composable
fun BoxScope.MarkedImage(
    model: Any?, contentDescription: String? = null, contentScale: ContentScale = ContentScale.Crop,
    markSize: Dp = WayMarkSize, onError: () -> Unit = {},
) {
    val ways = LocalContext.current.container.pictureWays
    val server = LocalRepo.current.client.origin
    var way by remember(model, server) { mutableStateOf<PictureWay?>(null) }
    AsyncImage(
        model = model, contentDescription = contentDescription, contentScale = contentScale, modifier = Modifier.fillMaxSize(),
        onSuccess = { way = ways.of(if (model is VideoStill) model.url else model.toString(), server) },
        onError = { way = null; onError() },
    )
    WayMark(way, markSize)
}

private val Shield = glyph("WayShield", "M12 3.2 5 5.9v5.3c0 4.4 2.9 8.2 7 9.6 4.1-1.4 7-5.2 7-9.6V5.9L12 3.2z")
private val Danger = glyph("WayDanger", "M12 4 2.8 19.6h18.4L12 4z", "M12 10.2v4", "M12 16.9h.01")

/** An outline of [paths], as the browsers' mark has it. */
private fun glyph(name: String, vararg paths: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
    for (path in paths) addPath(
        addPathNodes(path), stroke = SolidColor(Color.White), strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    )
}.build()
