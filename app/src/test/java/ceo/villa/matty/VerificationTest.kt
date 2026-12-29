package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.ReleaseVerdict
import ceo.villa.matty.plugins.villanet.VnAppWord
import ceo.villa.matty.plugins.villanet.appCheck
import ceo.villa.matty.plugins.villanet.appCheckWords
import ceo.villa.matty.plugins.villanet.releaseCheck
import ceo.villa.matty.plugins.villanet.releaseWords
import ceo.villa.matty.verify.MattyCertificates
import ceo.villa.matty.verify.SelfVerdict
import ceo.villa.matty.verify.SigningKey
import ceo.villa.matty.verify.SigningRecord
import ceo.villa.matty.verify.fingerprintLines
import ceo.villa.matty.verify.selfTitle
import ceo.villa.matty.verify.selfWords
import ceo.villa.matty.verify.signingKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Settings, Verification: the seal, the rows and the certificates say what was found, and green only what holds. */
class VerificationTest {
    private val rsa = MattyCertificates.RSA_SHA256
    private val ml = MattyCertificates.MLDSA_SHA256
    private val other = "70:89:65:94:E5:82:2D:14:7B:54:3E:D6:DD:7B:C5:D6:31:5D:8E:2F:C8:57:BC:37:B7:D8:53:D7:70:5E:6E:B6"

    @Test fun onlyTheOfficialBuildIsCalledOfficial() {
        assertEquals("Official build", selfTitle(SelfVerdict.Official))
        assertEquals("Android says this copy of Matty is signed with Matty's RSA and ML-DSA keys.", selfWords(SelfVerdict.Official))
        val rest = listOf(SelfVerdict.NotOfficial, SelfVerdict.Development, SelfVerdict.Unreadable, null)
        assertEquals(listOf("Not the official build", "Development build", "Couldn't be checked", "Checking…"), rest.map { selfTitle(it) })
        rest.forEach { assertFalse(selfWords(it), selfWords(it).contains("with Matty's")) }
    }

    @Test fun theCertificatesAreTheOnesAndroidNames() {
        val official = SigningRecord(listOf(ml), listOf(rsa, ml), multipleSigners = false, currentIsMlDsa = true)
        assertEquals(listOf(SigningKey("RSA 4096", rsa), SigningKey("ML-DSA-87", ml)), signingKeys(official, debug = false))
        // An altered copy's are its own, and said to be nobody's Matty knows.
        assertEquals(listOf(SigningKey("Not Matty's key", other)), signingKeys(SigningRecord(listOf(other), listOf(other), false, false), debug = false))
        assertEquals(listOf(SigningKey("Development key", other)), signingKeys(SigningRecord(listOf(other), listOf(other), false, false), debug = true))
        // Signed by several at once there is no history: each signer then.
        assertEquals(listOf("RSA 4096", "Not Matty's key"), signingKeys(SigningRecord(listOf(rsa, other), emptyList(), true, false), debug = false).map { it.name })
        // Never read: nothing to show, and nothing made up.
        assertEquals(emptyList<SigningKey>(), signingKeys(null, debug = false))
    }

    @Test fun aFingerprintIsWholeInFourShortLines() {
        val lines = fingerprintLines(rsa).split('\n')
        assertEquals("E5:52:50:BE:A6:69:00:39", lines[0])
        assertEquals(4, lines.size)
        assertTrue(lines.all { it.length == 23 })
        assertEquals(rsa, lines.joinToString(":"))
    }

    @Test fun aReleasePassesOnlyWhenItIsSigned() {
        val signed = releaseCheck(ReleaseVerdict.Signed("4.12.0", "AA"))
        assertEquals("Matty Plugin 4.12.0" to "Signed release (RSA + ML-DSA)", signed.title to signed.detail)
        assertTrue(signed.passed && !signed.warning)
        // Alone, on the Plugins screen and in the panel's menu, it is still one line.
        assertEquals("Matty Plugin 4.12.0 · signed release (RSA + ML-DSA)", signed.text)
        for (v in listOf(ReleaseVerdict.Unsigned("4.12.0"), ReleaseVerdict.NotVerified("4.12.0", "the server sent no signatures"))) {
            val check = releaseCheck(v)
            assertTrue(v.toString(), check.warning && !check.passed)
            assertEquals(releaseWords(v), check.text)
        }
        assertEquals("Release not verified: the server sent no signatures", releaseCheck(ReleaseVerdict.NotVerified("4.12.0", "the server sent no signatures")).detail)
    }

    @Test fun theAppCheckPassesOnlyOnTheServersWord() {
        val verified = appCheck(VnAppWord("report", "verified"), null, false)!!
        assertTrue(verified.passed && !verified.warning)
        assertEquals("App check" to "This phone's Matty is verified by this server", verified.title to verified.detail)
        // Off: no row at all.
        assertNull(appCheck(VnAppWord("off", "verified"), null, false))
        assertNull(appCheck(null, null, false))
        // On its way, not checked yet, and refused: none is drawn as passed, though not all are warnings.
        for (word in listOf(VnAppWord("report", "none"), VnAppWord("require", "none"), VnAppWord("report", "none", "The rules changed."), VnAppWord("report", "unverified", "No."), VnAppWord("require", "unverified"), VnAppWord("report", "")))
            for (proving in listOf(true, false)) for (local in listOf(null, "No key.")) {
                val check = appCheck(word, local, proving)!!
                assertFalse("$word $proving $local", check.passed)
                assertEquals(appCheckWords(word, local, proving), check.text to check.warning)
            }
    }

    /** Read from the source, as a composable can't run here: the green mark hangs on `passed`, and the seal's on the verdict. */
    @Test fun greenIsOnlyForWhatHolds() {
        val source = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/ui/settings/Verification.kt") }.first { it.isFile }.readLines()
        val green = source.filter { it.contains("c.online") || it.contains("c.join") }.map { it.trim() }
        assertEquals(2, green.size)
        assertTrue(green[0], green[0].startsWith("SelfVerdict.Official ->"))
        assertTrue(green[1], green[1].startsWith("check.passed ->"))
    }
}
