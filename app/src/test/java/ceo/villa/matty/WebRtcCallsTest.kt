package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The two calls of WebRTC's to Android that the build hands to Matty's own code (WebRtcCall in
 * app/build.gradle.kts) are where it looks for them. A new WebRTC may have them elsewhere, and the
 * build alone wouldn't notice: streams would play without "Even out volume".
 */
class WebRtcCallsTest {
    /** The names and types that a class of the library uses, out of its file. */
    private fun words(name: String): String =
        checkNotNull(javaClass.classLoader!!.getResourceAsStream(name.replace('.', '/') + ".class")) { "WebRTC has no $name" }.use { String(it.readBytes(), Charsets.ISO_8859_1) }

    private fun String.names(vararg all: String) = all.forEach { assertTrue(it, it in this) }

    private val build = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/build.gradle.kts") }.first { it.isFile }.readText()

    @Test fun `WebRTC writes its sound where the build looks for it`() {
        words("org.webrtc.audio.WebRtcAudioTrack\$AudioTrackThread").names("android/media/AudioTrack", "write", "(Ljava/nio/ByteBuffer;II)I")
        build.names("WebRtcAudioTrack\\\$AudioTrackThread", "\"android/media/AudioTrack\", \"write\", \"Ljava/nio/ByteBuffer;II\"")
        val write = Class.forName("ceo.villa.matty.plugins.villanet.StreamSpeaker").methods.single { it.name == "write" }
        assertEquals("ceo.villa.matty.plugins.villanet.StreamSpeaker", write.declaringClass.name)
        assertTrue(java.lang.reflect.Modifier.isStatic(write.modifiers))
        assertEquals("[class android.media.AudioTrack, class java.nio.ByteBuffer, int, int] int", "${write.parameterTypes.toList()} ${write.returnType}")
    }

    @Test fun `and reads the microphone where debug builds look for it`() {
        words("org.webrtc.audio.WebRtcAudioRecord\$AudioRecordThread").names("android/media/AudioRecord", "read", "(Ljava/nio/ByteBuffer;I)I")
        build.names("WebRtcAudioRecord\\\$AudioRecordThread", "\"android/media/AudioRecord\", \"read\", \"Ljava/nio/ByteBuffer;I\"", "if (it.buildType == \"debug\")")
        val read = Class.forName("ceo.villa.matty.plugins.villanet.VoiceTestSignal").methods.single { it.name == "read" }
        assertTrue(java.lang.reflect.Modifier.isStatic(read.modifiers))
        assertEquals("[class android.media.AudioRecord, class java.nio.ByteBuffer, int] int", "${read.parameterTypes.toList()} ${read.returnType}")
    }
}
