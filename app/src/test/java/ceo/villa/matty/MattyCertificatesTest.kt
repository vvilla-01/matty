package ceo.villa.matty

import ceo.villa.matty.verify.MattyCertificates
import ceo.villa.matty.verify.sha256Colons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** The two certificates the app pins are the ones published as Matty's. */
class MattyCertificatesTest {
    @Test
    fun theyAreThePublishedOnes() {
        assertEquals("E5:52:50:BE:A6:69:00:39:B7:84:9E:33:B0:49:08:8E:CB:B9:98:D9:F2:0A:AA:8C:7E:B2:DC:5A:43:63:27:3C", MattyCertificates.RSA_SHA256)
        assertEquals("75:78:CB:63:B4:3E:CC:6F:B1:27:64:51:54:F5:22:FB:15:D1:3A:26:08:E4:59:BC:F4:2A:7C:D1:41:86:A9:49", MattyCertificates.MLDSA_SHA256)
        assertEquals(MattyCertificates.RSA_SHA256, sha256Colons(MattyCertificates.rsaDer))
        assertEquals(MattyCertificates.MLDSA_SHA256, sha256Colons(MattyCertificates.mldsaDer))
    }

    /**
     * docs/INSTALL.md gives the text for AppVerifier BG: the package, then both certificates and
     * nothing else, because it takes a hash too few or too many for a mismatch.
     */
    @Test
    fun theDocsPublishTheSame() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "app/src/main").isDirectory }
        assumeTrue("Matty's docs aren't at hand", File(root, "docs/INSTALL.md").isFile)
        val block = "```\nceo.villa.matty\n${MattyCertificates.RSA_SHA256}\n${MattyCertificates.MLDSA_SHA256}\n```\n"
        val text = File(root, "docs/INSTALL.md").readText()
        assertTrue("docs/INSTALL.md doesn't name AppVerifier BG", "AppVerifier BG" in text)
        assertTrue("docs/INSTALL.md doesn't give the text for AppVerifier BG", block in text)
    }
}
