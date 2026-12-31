package ceo.villa.matty

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import ceo.villa.matty.data.net.DrawingLimit
import ceo.villa.matty.data.net.LimitedCanvas
import ceo.villa.matty.data.net.SvgPictures
import ceo.villa.matty.data.net.TooMuchToDraw
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.Buffer
import okio.FileSystem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.Attributes
import org.xml.sax.ext.DefaultHandler2
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.lang.reflect.Proxy
import java.nio.charset.Charset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** An SVG is drawn within limits, and one that reaches them is a picture that can't be shown. No other picture waits for it. */
class SvgPicturesTest {
    private val loader = Proxy.newProxyInstance(ImageLoader::class.java.classLoader, arrayOf(ImageLoader::class.java)) { _, _, _ -> null } as ImageLoader
    private val finished = CountDownLatch(1)

    @After fun finish() = finished.countDown()

    private fun picture(bytes: ByteArray = SVG.toByteArray()) = SourceFetchResult(ImageSource(Buffer().write(bytes), FileSystem.SYSTEM), "image/svg+xml", DataSource.NETWORK)
    private suspend fun SvgPictures.draw(bytes: ByteArray = SVG.toByteArray()): DecodeResult? =
        withContext(Dispatchers.IO) { create(picture(bytes), Options(ContextWrapper(null)), loader)!!.decode() }

    private fun given(block: () -> Unit): String? = runCatching(block).exceptionOrNull().let { (it as? TooMuchToDraw)?.message }

    // ---- one drawing ----

    @Test fun `a drawing has a limit of steps`() {
        val limit = DrawingLimit(steps = 400)
        repeat(400) { limit.step() }
        assertTrue(given { limit.step() }!!.endsWith("there is too much in it"))
    }

    @Test fun `a drawing has a limit of time, also where it only goes through things`() {
        var now = Long.MAX_VALUE - 5
        val limit = DrawingLimit(nanos = 10, clock = { now })
        now += 10
        limit.look()
        limit.step()
        now += 1
        assertTrue(given { limit.look() }!!.endsWith("it takes too long"))
        assertTrue(given { limit.step() }!!.endsWith("it takes too long"))
    }

    @Test fun `a drawing ends once its thread is told that nobody waits for it`() {
        val limit = DrawingLimit()
        limit.look()
        Thread.currentThread().interrupt()
        try {
            assertTrue(given { limit.look() }!!.endsWith("nobody waits for it"))
        } finally {
            Thread.interrupted()
        }
    }

    @Test fun `only so many layers are open at once`() {
        val limit = DrawingLimit()
        // One after another there may be any number.
        repeat(100) { limit.layer(saved = 1); limit.restored(saved = 1) }
        for (i in 1..DrawingLimit.LAYERS) limit.layer(saved = i)
        assertTrue(given { limit.layer(saved = DrawingLimit.LAYERS + 1) }!!.endsWith("too many layers"))
        // Two closed, with what was saved inside them: room for two.
        limit.restored(saved = DrawingLimit.LAYERS - 1)
        repeat(2) { limit.layer(saved = DrawingLimit.LAYERS - 1 + it) }
        assertTrue(given { limit.layer(saved = DrawingLimit.LAYERS + 1) } != null)
    }

    @Test fun `whatever is drawn or saved on the canvas is a step`() {
        val bitmap = Bitmap::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val canvas = LimitedCanvas(bitmap, DrawingLimit(steps = 0))
        val paint = Paint()
        @Suppress("DEPRECATION")
        for ((what, draw) in listOf<Pair<String, () -> Unit>>(
            "save" to { canvas.save() },
            "saveLayer" to { canvas.saveLayer(null, paint, 31) },
            "saveLayerAlpha" to { canvas.saveLayerAlpha(null, 128, 31) },
            "drawPath" to { canvas.drawPath(Path(), paint) },
            "drawText" to { canvas.drawText("a", 0f, 0f, paint) },
            "drawTextOnPath" to { canvas.drawTextOnPath("a", Path(), 0f, 0f, paint) },
            "drawBitmap" to { canvas.drawBitmap(bitmap, 0f, 0f, paint) },
        )) assertTrue(what, given(draw) != null)
    }

    // ---- its text ----

    private fun text(of: String, most: Long = 1_000) = SvgPictures.svgText(Buffer().writeUtf8(of), most).readUtf8()
    private fun zipped(of: ByteArray) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(of) } }.toByteArray()

    @Test fun `an SVG's text has a limit, zipped or not`() {
        val long = SVG + " ".repeat(1_000 - SVG.length)
        assertEquals(long, text(long))
        assertTrue(given { text("$long ") }!!.endsWith("its text is too long"))
        assertEquals(long, SvgPictures.svgText(Buffer().write(zipped(long.toByteArray())), 1_000).readUtf8())
        assertTrue(given { SvgPictures.svgText(Buffer().write(zipped("$long ".toByteArray())), 1_000) } != null)
        assertTrue("zipped twice it is none", runCatching { SvgPictures.svgText(Buffer().write(zipped(zipped(long.toByteArray()))), 1_000) }.exceptionOrNull() is IOException)
        // And so in the app's own loader.
        val failed = runBlocking { runCatching { SvgPictures().draw((SVG + " ".repeat(SvgPictures.MOST_TEXT.toInt())).toByteArray()) } }.exceptionOrNull()
        assertTrue("$failed", failed is TooMuchToDraw && failed.message!!.endsWith("its text is too long"))
    }

    @Test fun `an SVG's own entities are filled in, within the same limit`() {
        val head = """<!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN" "svg11.dtd" [ <!ENTITY ns_svg "http://www.w3.org/2000/svg"> <!ENTITY b 'x-y'> ]>"""
        assertEquals("""$head<svg xmlns="http://www.w3.org/2000/svg" a="x-yx-y">&amp;&c;</svg>""", text("""$head<svg xmlns="&ns_svg;" a="&b;&b;">&amp;&c;</svg>"""))
        val letters = "<!ENTITY a \"\u00e5\"><svg>\u4e16&a;</svg>"
        assertEquals("in its own bytes", letters.replace("&a;", "\u00e5"), text(letters))
        val value = "a".repeat(100)
        fun used(times: Int) = "<!ENTITY a \"$value\"><svg>${"&a;".repeat(times)}</svg>"
        assertTrue(value.repeat(8) in text(used(8)))
        assertTrue(given { text(used(9)) }!!.endsWith("its text is too long"))
        // One made of others stays as it is written.
        val nested = "<!ENTITY a \"b\"><!ENTITY c \"&a;&a;\"><svg>&c;</svg>"
        assertTrue(text(nested).endsWith("<svg>&c;</svg>"))
    }

    private class Part(val kind: Int, val text: String = "", val attributes: Int = 0)

    /** Reads a text as Android's parser does, which a test hasn't got: Java's own one takes it apart, all at once. */
    private fun parser(): XmlPullParser {
        val parts = ArrayDeque<Part>()
        val reader = object : DefaultHandler2() {
            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) { parts += Part(XmlPullParser.START_TAG, qName, attributes.length) }
            override fun endElement(uri: String, localName: String, qName: String) { parts += Part(XmlPullParser.END_TAG, qName) }
            override fun characters(ch: CharArray, start: Int, length: Int) { parts += Part(XmlPullParser.TEXT, String(ch, start, length)) }
            override fun endDocument() { parts += Part(XmlPullParser.END_DOCUMENT) }
        }
        lateinit var part: Part
        return Proxy.newProxyInstance(XmlPullParser::class.java.classLoader, arrayOf(XmlPullParser::class.java)) { _, method, given ->
            when (method.name) {
                "setFeature" -> null
                "setInput" -> SAXParserFactory.newInstance().newSAXParser().run {
                    setProperty("http://www.oracle.com/xml/jaxp/properties/elementAttributeLimit", "0")
                    parse(given[0] as InputStream, reader)
                }
                "nextToken" -> { part = parts.removeFirst(); part.kind }
                "getName", "getText" -> part.text
                "getAttributeCount" -> part.attributes
                else -> error(method.name)
            }
        } as XmlPullParser
    }

    @Test fun `an SVG's style sheets have a limit of rules, together`() {
        fun rules(of: String, written: Charset = Charsets.UTF_8) = SvgPictures.rulesIn(Buffer().writeString(of, written), parser())
        assertEquals(0, rules("<svg><path d=\"M1,2 3,4\"/><text>a, b, {c}</text></svg>"))
        assertEquals(3, rules("<svg><style type=\"text/css\">.a, .b { fill: red }\n.c{}</style><path d=\"M1,2 3,4\"/></svg>"))
        assertEquals(3, rules("<s:svg><s:style>a{}</s:style><s:g/><style\n><![CDATA[ g > a{} b{} ]]></style ></s:svg>"))
        assertEquals("one that is empty has none", 1, rules("<svg><style /><style/><path d=\"M1,2 3,4\"/><style>a{}</style></svg>"))
        assertEquals("but takes in the text after it", 2, rules("<svg><style/><text>a,b{}</text><style/></svg>"))
        assertEquals("one in a comment is none", 1, rules("<svg><!-- <style> a,b{} --><path d=\"M1,2 3,4\"/><style>a{}</style></svg>"))
        for (aside in listOf("<!-- </style> -->", "<![CDATA[ /* </style> */ ]]>", "<?a </style> ?>")) assertEquals(aside, 3, rules("<svg><style>a{} $aside b,c{}</style></svg>"))
        assertEquals("whatever stands in its tag", 2, rules("<svg><style title=\"/>\">a,b{}</style></svg>"))
        assertEquals("whatever it is written in", 2, rules("<svg><style>a,b{}</style></svg>", Charsets.UTF_16))
        fun drawn(many: Int) = runCatching { SvgPictures.limited(Buffer().writeUtf8("<svg xmlns=\"http://www.w3.org/2000/svg\"><style>${"a{}".repeat(many)}</style></svg>"), ::parser) }.exceptionOrNull()
        val failed = drawn(SvgPictures.MOST_RULES + 1)
        assertTrue("$failed", failed is TooMuchToDraw && failed.message!!.endsWith("there are too many rules in it"))
        assertFalse("as many as there may be", drawn(SvgPictures.MOST_RULES) is TooMuchToDraw)
    }

    @Test fun `an element of an SVG has a limit of attributes`() {
        fun rules(attributes: Int) = SvgPictures.rulesIn(Buffer().writeUtf8("<svg><g${(1..attributes).joinToString("") { " a$it=\"\"" }}/></svg>"), parser())
        assertEquals(0, rules(SvgPictures.MOST_ATTRIBUTES))
        assertTrue(given { rules(SvgPictures.MOST_ATTRIBUTES + 1) }!!.endsWith("an element has too many attributes"))
    }

    // ---- all of it ----

    /** Draws by [block] whatever it is given. */
    private fun drawnBy(block: () -> DecodeResult?) = Decoder.Factory { _, _, _ -> Decoder { runInterruptible { block() } } }

    @Test fun `what is drawn is the picture, and what fails says why`() = runBlocking {
        val image = Proxy.newProxyInstance(coil3.Image::class.java.classLoader, arrayOf(coil3.Image::class.java)) { _, _, _ -> null } as coil3.Image
        assertSame(image, SvgPictures(drawnBy { DecodeResult(image, isSampled = true) }).draw()?.image)
        val failed = runCatching { SvgPictures(drawnBy { throw StackOverflowError() }).draw() }.exceptionOrNull()
        assertTrue("$failed", failed is StackOverflowError)
        assertNull("no SVG, no decoder", SvgPictures().create(SourceFetchResult(ImageSource(Buffer().writeUtf8("GIF89a"), FileSystem.SYSTEM), "image/gif", DataSource.NETWORK), Options(ContextWrapper(null)), loader))
    }

    @Test fun `work that doesn't end is given up, and the picture has failed`() = runBlocking {
        // It hears nothing, like a library that never looks up from its work.
        val busy = SvgPictures(Decoder.Factory { _, _, _ -> Decoder {
            while (finished.count > 0) try { finished.await() } catch (_: InterruptedException) { }
            null
        } }, waits = 50.milliseconds)
        withTimeout(60_000) {
            // More than there are threads: those that never get one fail as well.
            val all = List(SvgPictures.AT_ONCE * 3) { async { runCatching { busy.draw() }.exceptionOrNull() } }.awaitAll()
            for (failed in all) assertTrue("$failed", failed is TooMuchToDraw && failed.message!!.endsWith("it isn't done in time"))
        }
    }

    @Test fun `a drawing nobody waits for any more is told so`() = runBlocking {
        val begun = CountDownLatch(1)
        val told = CountDownLatch(1)
        val pictures = SvgPictures(drawnBy { begun.countDown(); try { finished.await() } catch (e: InterruptedException) { told.countDown(); throw e }; null }, waits = 10.minutes)
        val shown = async(Dispatchers.IO) { pictures.draw() }
        assertTrue(withContext(Dispatchers.IO) { begun.await(60, TimeUnit.SECONDS) })
        shown.cancelAndJoin()
        assertTrue(withContext(Dispatchers.IO) { told.await(60, TimeUnit.SECONDS) })
    }

    @Test fun `the app's one loader draws them so`() {
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText().substringAfter("val imageLoader: ImageLoader by lazy {").substringBefore("\n    }\n")
        assertTrue("add(ceo.villa.matty.data.net.SvgPictures())" in app)
        assertFalse("SvgDecoder" in app)
        val drawn = File("src/main/java/ceo/villa/matty/data/net/SvgPictures.kt").readText()
        assertTrue("the library draws only what is watched, on the canvas that counts", "drawing.draw(LimitedCanvas(bitmap, limit))" in drawn && "WatchedSvg(drawing, limit::look)" in drawn)
        assertTrue("each text by way of its limits", "SvgDecoder.Factory(parser = { limited(it) })" in drawn)
        assertTrue("and fills in nothing by itself", drawn.indexOf("WatchedSvg.leaveEntities()") in 1..<drawn.indexOf("Svg.Parser.DEFAULT.parse("))
    }

    private companion object {
        const val SVG = """<svg xmlns="http://www.w3.org/2000/svg" width="9" height="9"><rect width="9" height="9"/></svg>"""
    }
}
