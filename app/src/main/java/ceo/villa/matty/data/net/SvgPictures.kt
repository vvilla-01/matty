package ceo.villa.matty.data.net

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Base64
import android.util.Xml
import androidx.core.graphics.createBitmap
import coil3.Image
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.svg.Svg
import coil3.svg.SvgDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import okio.Buffer
import okio.BufferedSource
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ForwardingSource
import okio.GzipSource
import okio.buffer
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Draws the SVG pictures: a server's logo, a plugin's icon, one that somebody posted.
 *
 * Each is drawn within limits ([DrawingLimit]), on [AT_ONCE] threads that no picture of another kind waits
 * for. One that reaches a limit is given up: it is a picture that can't be shown, like a broken one.
 *
 * [waits] is the limit for all of it, the wait for a thread too. It holds even for work that can't be
 * stopped half-way: the picture has failed then, and the thread comes back when that work is done.
 */
@OptIn(ExperimentalCoilApi::class)
internal class SvgPictures(
    private val drawing: Decoder.Factory = SvgDecoder.Factory(parser = { limited(it) }),
    private val waits: Duration = 10.seconds,
) : Decoder.Factory {
    private val threads = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(AT_ONCE))

    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        val svg = drawing.create(result, options, imageLoader) ?: return null
        return Decoder {
            val drawn = threads.async { svg.decode() }
            try {
                withTimeoutOrNull(waits) { drawn.await() } ?: throw TooMuchToDraw("it isn't done in time")
            } finally {
                drawn.cancel()
            }
        }
    }

    internal companion object {
        const val AT_ONCE = 2

        /** The longest text of an SVG, in bytes. */
        const val MOST_TEXT = 2L * 1024 * 1024

        /** How deep the elements may stand in each other, and how many of them one rule of a style sheet may name. */
        private const val DEEPEST = 100
        private const val LONGEST_RULE = 5

        /** The rules of an SVG's style sheets, together. */
        const val MOST_RULES = 10_000

        /** The attributes of one element. */
        const val MOST_ATTRIBUTES = 1_000

        /** The pixels of the pictures inside an SVG, together. */
        private const val MOST_PIXELS = 16_000_000L

        /** The drawing in [source], to be drawn within its limit. [xml] makes a parser like the one the library reads it with. */
        fun limited(source: BufferedSource, xml: () -> XmlPullParser = Xml::newPullParser): Svg {
            val limit = DrawingLimit()
            // They are filled in by [svgText], which knows how long that makes the text.
            WatchedSvg.leaveEntities()
            val whole = svgText(source)
            fun text() = object : ForwardingSource(whole.copy()) {
                override fun read(sink: Buffer, byteCount: Long): Long { limit.look(); return super.read(sink, byteCount) }
            }.buffer()
            if (rulesIn(text(), xml()) > MOST_RULES) throw TooMuchToDraw("there are too many rules in it")
            return LimitedSvg(Svg.Parser.DEFAULT.parse(text()), limit)
        }

        /** The text of the SVG in [source], unzipped (an .svgz) and with its own entities filled in. */
        fun svgText(source: BufferedSource, most: Long = MOST_TEXT): Buffer {
            val from = if (source.rangeEquals(0, ZIPPED)) GzipSource(source).buffer() else source
            if (from.request(most + 1)) throw TooMuchToDraw("its text is too long")
            val text = Buffer().apply { writeAll(from) }
            if (text.rangeEquals(0, ZIPPED)) throw IOException("Not an SVG")
            if (text.indexOf("<!ENTITY".encodeUtf8()) == -1L) return text
            // Byte by byte, whatever the text is written in: names and values keep the bytes they have.
            val words = text.readString(Charsets.ISO_8859_1)
            val entities = ENTITY.findAll(words).associate { it.groupValues[1] to it.groupValues[2] + it.groupValues[3] }
            if (words.length + USED.findAll(words).sumOf { entities[it.groupValues[1]].orEmpty().length.toLong() } > most) throw TooMuchToDraw("its text is too long")
            return Buffer().writeString(USED.replace(words) { entities[it.groupValues[1]] ?: it.value }, Charsets.ISO_8859_1)
        }

        /**
         * How many rules the style sheets in [text] have, a rule for several things counted for each of them.
         * [xml] is a parser like the library's own, so the count is of what the library takes for a style
         * sheet, however that is written. What follows the first one counts too: an empty one takes it in.
         */
        fun rulesIn(text: BufferedSource, xml: XmlPullParser): Int {
            xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            // Names stay as they are written, so the attributes are counted before any are compared.
            xml.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            xml.setInput(text.inputStream(), null)
            var rules = 0
            var begun = false
            while (true) when (xml.nextToken()) {
                XmlPullParser.START_TAG -> {
                    if (xml.attributeCount > MOST_ATTRIBUTES) throw TooMuchToDraw("an element has too many attributes")
                    if (xml.name.substringAfterLast(':') == "style") begun = true
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (begun) rules += xml.text.count { it == '{' || it == ',' }
                XmlPullParser.END_DOCUMENT -> return rules
            }
        }

        private val ZIPPED = "1f8b".decodeHex()
        /** `<!ENTITY name "value">`, as Illustrator writes them for its namespaces. One whose value has entities of its own is left as it is. */
        private val ENTITY = Regex("""<!ENTITY\s+([\w.-]+)\s+(?:"([^"&%]*)"|'([^'&%]*)')\s*>""")
        private val USED = Regex("""&([\w.-]+);""")

        /** The pixels of the picture that [address] holds ("data:image/png;base64,…"); 0 where it holds none. */
        private fun pixelsOf(address: String): Long {
            val picture = runCatching { Base64.decode(address.substringAfter(','), Base64.DEFAULT) }.getOrNull() ?: return 0
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
            return bounds.outWidth.coerceAtLeast(0).toLong() * bounds.outHeight.coerceAtLeast(0)
        }
    }

    private class LimitedSvg(private val svg: Svg, private val limit: DrawingLimit) : Svg by svg {
        override fun asImage(width: Int, height: Int): Image {
            val drawing = svg.asImage(width, height)
            val watched = WatchedSvg(drawing, limit::look)
            if (watched.depth > DEEPEST || watched.longestRule > LONGEST_RULE) throw TooMuchToDraw("its parts are too entangled")
            if (watched.held.sumOf(::pixelsOf) > MOST_PIXELS) throw TooMuchToDraw("the pictures in it are too large")
            val bitmap = createBitmap(width, height)
            drawing.draw(LimitedCanvas(bitmap, limit))
            return bitmap.asImage()
        }
    }
}

/** An SVG that is given up, and why. */
internal class TooMuchToDraw(why: String) : IOException("An SVG that isn't drawn: $why")

/**
 * What drawing one SVG may take: [steps], [nanos] of time from now on, and [LAYERS] open at once, each
 * of which can be as large as the picture. It ends as well once nobody waits for the picture any more,
 * which interrupts its thread.
 */
internal class DrawingLimit(private var steps: Int = 200_000, nanos: Long = 5_000_000_000, private val clock: () -> Long = System::nanoTime) {
    private val end = clock() + nanos
    private val layers = ArrayDeque<Int>()

    /** Between any two things: whether to go on at all. */
    fun look() {
        if (clock() - end > 0) throw TooMuchToDraw("it takes too long")
        if (Thread.currentThread().isInterrupted) throw TooMuchToDraw("nobody waits for it")
    }

    /** Before each thing that is drawn. */
    fun step() {
        if (--steps < 0) throw TooMuchToDraw("there is too much in it")
        look()
    }

    /** Before a layer is opened, with [saved] states saved on the canvas. */
    fun layer(saved: Int) {
        if (layers.size == LAYERS) throw TooMuchToDraw("too many layers")
        layers += saved
    }

    /** After the canvas went back to [saved] states. */
    fun restored(saved: Int) {
        while (layers.isNotEmpty() && layers.last() >= saved) layers.removeLast()
    }

    companion object {
        const val LAYERS = 16
    }
}

/**
 * Draws onto [bitmap] as far as [limit] goes. androidsvg saves the canvas before everything it draws, each
 * repeat of a pattern and each use of an element too, also where nothing comes of it.
 */
@Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
internal class LimitedCanvas(bitmap: Bitmap, private val limit: DrawingLimit) : Canvas(bitmap) {
    override fun save(): Int { limit.step(); return super.save() }
    override fun saveLayer(bounds: RectF?, paint: Paint?, saveFlags: Int): Int { limit.step(); limit.layer(saveCount); return super.saveLayer(bounds, paint, saveFlags) }
    override fun saveLayerAlpha(bounds: RectF?, alpha: Int, saveFlags: Int): Int { limit.step(); limit.layer(saveCount); return super.saveLayerAlpha(bounds, alpha, saveFlags) }
    override fun restore() { super.restore(); limit.restored(saveCount) }

    override fun drawPath(path: Path, paint: Paint) { limit.step(); super.drawPath(path, paint) }
    override fun drawText(text: String, x: Float, y: Float, paint: Paint) { limit.step(); super.drawText(text, x, y, paint) }
    override fun drawTextOnPath(text: String, path: Path, hOffset: Float, vOffset: Float, paint: Paint) { limit.step(); super.drawTextOnPath(text, path, hOffset, vOffset, paint) }
    override fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) { limit.step(); super.drawBitmap(bitmap, left, top, paint) }
}
