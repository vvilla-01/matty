package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnClip
import ceo.villa.matty.plugins.villanet.clipReportShown
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A clip reported to the admins from the clip viewer, held against a server answering in the plugin's shapes. */
class ClipReportTest {
    private val clipId = "0123456789abcdef"

    @Test
    fun theReportNamesTheClipInTheAddress() {
        FakePluginServer { FakePluginServer.Answer(200, """{"ok":true}""") }.use { server ->
            runBlocking { VillaNetApi(server.client()).reportClip(clipId) }
            val asked = server.asked.single()
            assertEquals("POST", asked.method)
            assertEquals("/plugins/ceo.villa.matty/api/v1/clips/report?id=$clipId", asked.target)
            assertEquals("the server refuses a write without it", "XMLHttpRequest", asked.header("X-Requested-With"))
        }
    }

    @Test
    fun aRefusalIsSaidInTheServersWords() {
        FakePluginServer { FakePluginServer.Answer(410, """{"error":"This clip has gone.","code":"clip_gone"}""") }.use { server ->
            val e = runCatching { runBlocking { VillaNetApi(server.client()).reportClip(clipId) } }.exceptionOrNull() as VillaNetException
            assertEquals(VillaNetApi.CLIP_GONE, e.code)
            assertEquals("This clip has gone.", e.serverMessage)
        }
    }

    @Test
    fun onlyALinkedReaderIsOfferedItAndOnlyWhereTheClipSaysSo() {
        val clip = VnClip(id = clipId, canReport = true)
        val linked = VnAccess(access = "linked", configured = true)
        assertTrue(clipReportShown(clip, linked))
        assertTrue("still there once reported, to say so", clipReportShown(clip.copy(reported = true), linked))
        assertFalse("their own clip", clipReportShown(clip.copy(canReport = false), linked))
        assertFalse("let in", clipReportShown(clip, VnAccess(access = "letIn", configured = true)))
        assertFalse(clipReportShown(clip, null))
        assertFalse(clipReportShown(null, linked))
    }
}
