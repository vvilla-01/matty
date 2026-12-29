package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Base64
import kotlin.math.PI
import kotlin.math.sin

/**
 * The bytes a sound is sent as, held to the server's own rules: [ServerRules] is its parser and its
 * checks of a packet's first byte, written out again from its sounds_check.go.
 */
class SoundPackingTest {
    private object ServerRules {
        const val MAX_SECTION = 40_000
        const val MIN_PACKETS = 13
        const val MAX_PACKETS = 6_000 / 20 + 1
        const val MAX_PACKET = 255
        const val MEAN_PACKET = 128
        val twentyMs = setOf(1, 5, 9, 13, 15, 19, 23, 27, 31)

        fun parse(section: ByteArray): List<ByteArray>? {
            if (section.size < 2 || section.size > MAX_SECTION) return null
            val b = ByteBuffer.wrap(section)
            val count = b.getShort().toInt() and 0xffff
            if (count < MIN_PACKETS || count > MAX_PACKETS) return null
            val packets = ArrayList<ByteArray>()
            repeat(count) {
                if (b.remaining() < 2) return null
                val length = b.getShort().toInt() and 0xffff
                if (length < 1 || length > MAX_PACKET || length > b.remaining()) return null
                packets += ByteArray(length).also(b::get)
            }
            return if (b.hasRemaining()) null else packets
        }

        fun tocOk(packet: ByteArray): Boolean {
            val toc = packet[0].toInt() and 0xff
            return toc and 3 == 0 && toc and 4 == 0 && toc shr 3 in twentyMs
        }

        fun takes(section: ByteArray): Boolean = parse(section)?.let { p -> p.all(::tocOk) && p.sumOf { it.size } <= MEAN_PACKET * p.size } == true
    }

    private val real: Map<String, List<ByteArray>> by lazy {
        val text = javaClass.classLoader!!.getResource("sounds/packets.json")!!.readText()
        Json.parseToJsonElement(text).jsonObject.getValue("fixtures").jsonObject.mapValues { (_, list) ->
            list.jsonArray.map { Base64.getDecoder().decode(it.jsonPrimitive.content) }
        }
    }

    @Test
    fun realPacketsAreWrittenAsTheServerReadsThem() {
        assertEquals(setOf("tone1s", "noise2s", "blip", "full6s", "loud", "quiet"), real.keys)
        for ((name, packets) in real) {
            assertNull(name, packetTrouble(packets))
            val section = packetSection(packets)
            assertTrue(name, ServerRules.takes(section))
            val back = readSection(section)
            assertNotNull(name, back)
            assertEquals(packets.size, back!!.size)
            packets.forEachIndexed { i, p -> assertArrayEquals("$name $i", p, back[i]) }
        }
        assertEquals("a sound of exactly six seconds has one more packet, for the encoder's delay", 301, real.getValue("full6s").size)
        assertEquals("a quarter of a second", 13, real.getValue("blip").size)
    }

    @Test
    fun aSectionIsACountThenEachLengthAndItsBytes() {
        val packets = List(13) { byteArrayOf(0x48, it.toByte()) }
        val section = packetSection(packets)
        assertEquals(2 + 13 * 4, section.size)
        assertArrayEquals(byteArrayOf(0, 13, 0, 2, 0x48, 0, 0, 2, 0x48, 1), section.copyOf(10))
        val long = packetSection(List(300) { ByteArray(1) })
        assertArrayEquals("the greater byte first", byteArrayOf(1, 44), long.copyOf(2))
    }

    @Test
    fun whatIsReadBackIsWhatTheServerWouldTake() {
        val ok = packetSection(real.getValue("tone1s"))
        val spoiled = listOf(
            ByteArray(0), byteArrayOf(0), ok.copyOf(ok.size - 1), ok + 0,
            ok.copyOf().also { it[1] = 50 }, ok.copyOf().also { it[1] = 52 }, ok.copyOf().also { it[0] = 9 },
            ok.copyOf().also { it[2] = 1 }, ok.copyOf().also { it[2] = 0; it[3] = 0 },
            packetSection(real.getValue("tone1s").take(12)), packetSection(List(302) { ByteArray(100) { 0x78 } }),
            packetSection(List(13) { ByteArray(1_276) { 0x78 } }), packetSection(List(301) { ByteArray(200) { 0x78 } }),
        )
        assertNotNull(readSection(ok))
        spoiled.forEachIndexed { i, s ->
            assertNull("$i, as the server", ServerRules.parse(s))
            assertNull("$i", readSection(s))
        }
        assertNotNull("a later server may take longer ones, and they can be played", readSection(packetSection(List(13) { ByteArray(1_275) { 0x78 } })))
    }

    /** A sound as Chromium encodes it at a variable 36 kbit/s, from the server's own tests: its sharpest moment takes more than 128 bytes. */
    @Test
    fun aVariableBitRateIsForAServerThatTakesIt() {
        val packets = Json.parseToJsonElement(javaClass.classLoader!!.getResource("sounds/variable.json")!!.readText()).jsonObject
            .getValue("packets").jsonArray.map { Base64.getDecoder().decode(it.jsonPrimitive.content) }
        assertTrue(packets.maxOf { it.size } in 129..255)
        assertNull(packetTrouble(packets, packetBytes = 255))
        assertEquals("4.12.0 and older", SoundTrouble.Size, packetTrouble(packets))
        assertTrue(ServerRules.takes(packetSection(packets)))
        assertEquals(packets.size, storedPackets(packetSection(packets))?.size)
        assertEquals("the smaller way first, then the one that always fits", listOf(false, true), SOUND_RATES.map { it.constant })
    }

    @Test
    fun everyFirstByteIsJudgedAsTheServerJudgesIt() {
        for (toc in 0..255) assertEquals("0x%02x".format(toc), ServerRules.tocOk(byteArrayOf(toc.toByte(), 1)), oneMonoFrame(byteArrayOf(toc.toByte(), 1)))
        assertTrue("fullband CELT, 20 ms, mono: what 40 kbit/s gives", oneMonoFrame(byteArrayOf(0xf8.toByte())))
        assertEquals(false, oneMonoFrame(ByteArray(0)))
    }

    /** A frame as an encoder pads it at a constant bit rate: "any number of frames", one of them, so much padding. */
    private fun padded(frame: ByteArray, padding: Int): ByteArray {
        val counts = ArrayList<Byte>()
        var left = padding
        while (left >= 255) { counts += 255.toByte(); left -= 254 }
        counts += left.toByte()
        return byteArrayOf((frame[0].toInt() or 3).toByte(), 0x41) + counts.toByteArray() + frame.copyOfRange(1, frame.size) + ByteArray(padding)
    }

    @Test
    fun aPaddedFrameLosesItsPaddingAndNothingElse() {
        val frame = real.getValue("tone1s")[5]
        assertArrayEquals("a plain one is left alone", frame, plainFrame(frame))
        for (n in listOf(0, 1, 40, 254, 255, 600)) assertArrayEquals("$n bytes", frame, plainFrame(padded(frame, n)))
        val unpadded = byteArrayOf((frame[0].toInt() or 3).toByte(), 1) + frame.copyOfRange(1, frame.size)
        assertArrayEquals("counted, not padded", frame, plainFrame(unpadded))
        // What isn't one mono frame of 20 ms can't be made into one.
        assertNull("two frames", plainFrame(byteArrayOf((frame[0].toInt() or 1).toByte()) + ByteArray(20)))
        assertNull("three frames", plainFrame(byteArrayOf((frame[0].toInt() or 3).toByte(), 3) + ByteArray(30)))
        assertNull("stereo", plainFrame(byteArrayOf((frame[0].toInt() or 4).toByte()) + ByteArray(20)))
        assertNull("more padding than there is", plainFrame(byteArrayOf((frame[0].toInt() or 3).toByte(), 0x41, 200.toByte()) + ByteArray(20)))
        assertNull("cut off in the count", plainFrame(byteArrayOf((frame[0].toInt() or 3).toByte(), 0x41, 255.toByte())))
        assertNull(plainFrame(ByteArray(0)))
    }

    @Test
    fun whatTheServerWouldRefuseIsKnownBeforeItIsSent() {
        val good = real.getValue("tone1s")
        assertEquals(SoundTrouble.Count, packetTrouble(good.take(12)))
        assertEquals(SoundTrouble.Count, packetTrouble(List(302) { good[0] }))
        assertEquals("165 bytes, as at a variable bit rate", SoundTrouble.Size, packetTrouble(good.drop(1) + ByteArray(165) { good[0][0] }))
        assertEquals(SoundTrouble.Size, packetTrouble(good + ByteArray(0)))
        assertEquals("all of them together", SoundTrouble.Size, packetTrouble(List(301) { ByteArray(128) { 0xf8.toByte() } } + good.take(20), maxMs = 7_000))
        fun some(vararg sizes: Pair<Int, Int>) = sizes.flatMap { (n, bytes) -> List(n) { ByteArray(bytes) { 0xf8.toByte() } } }
        assertNull("255, and 128 on average", packetTrouble(some(10 to 255, 10 to 1), packetBytes = 255))
        assertEquals("over it on average", SoundTrouble.Size, packetTrouble(some(11 to 255, 10 to 1), packetBytes = 255))
        assertEquals(SoundTrouble.Size, packetTrouble(some(1 to 256, 19 to 1), packetBytes = 255))
        assertEquals("10 ms", SoundTrouble.Shape, packetTrouble(good.map { p -> p.copyOf().also { it[0] = 0xf0.toByte() } }))
        assertNull(packetTrouble(List(301) { good[0] }))
        assertEquals("128 bytes each still fit", null, packetTrouble(List(301) { ByteArray(128) { 0xf8.toByte() } }))
    }

    @Test
    fun aLengthBecomesAsManyPacketsAsTheEncoderNeeds() {
        assertEquals("six seconds", 301, packetsFor(6 * SOUND_RATE))
        assertEquals("a quarter of a second", 13, packetsFor(SOUND_RATE / 4))
        assertEquals("shorter ones are padded to it", 13, packetsFor(1))
        assertEquals("a second", 51, packetsFor(SOUND_RATE))
        assertEquals(301, mostPackets(6_000))
        assertEquals("a server that says nothing", SOUND_MAX_MS, longestSound(0))
        assertEquals("a shorter board", 3_000, longestSound(3_000))
        // Longer than what fits in the 40,000 bytes at 100 to a packet can't be sent, whatever is allowed.
        val longest = longestSound(60_000)
        assertTrue("$longest", longest in 7_000..7_840)
        assertTrue(2 + mostPackets(60_000) * 102 <= 40_000)
        assertTrue(packetsFor((longest * SOUND_RATE / 1000).toInt()) <= mostPackets(60_000))
    }

    private fun tone(seconds: Double, amplitude: Double, hz: Double = 997.0) = FloatArray((seconds * SOUND_RATE).toInt()) { (amplitude * sin(2 * PI * hz * it / SOUND_RATE)).toFloat() }

    /** The server's ceiling, on samples whose level is known: a sine of amplitude a reads -3.01 + 20 log a. */
    @Test
    fun theCeilingIsTheServers() {
        assertNull(ceilingTrouble(tone(1.0, 0.1414)))
        assertEquals(SoundTrouble.Silent, ceilingTrouble(FloatArray(SOUND_RATE)))
        assertEquals("under -50 in its loudest moment", SoundTrouble.Silent, ceilingTrouble(tone(1.0, 0.004)))
        assertNull("just over it", ceilingTrouble(tone(1.0, 0.0048)))
        assertEquals("over -14 as a whole", SoundTrouble.TooLoud, ceilingTrouble(tone(1.0, 0.3)))
        assertNull("just under it", ceilingTrouble(tone(1.0, 0.27)))
        // Quiet as a whole, with one moment of half a second over -5.
        assertEquals(SoundTrouble.TooLoud, ceilingTrouble(FloatArray(5 * SOUND_RATE).also { tone(0.5, 0.95).copyInto(it, SOUND_RATE) }))
        // A quarter of a second is measured in a window it doesn't fill.
        val (whole, window) = soundLevels(tone(0.25, 0.1414))
        assertEquals(-20.0, whole, 0.3)
        assertEquals(whole - 2.04, window, 0.05)
        assertEquals(Double.NEGATIVE_INFINITY, soundLevels(FloatArray(0)).first, 0.0)
    }

    @Test
    fun anOpusStreamsHeaderIsAsItsStandardSays() {
        assertArrayEquals(
            byteArrayOf(79, 112, 117, 115, 72, 101, 97, 100, 1, 1, 0, 0, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0),
            opusHead(),
        )
    }
}
