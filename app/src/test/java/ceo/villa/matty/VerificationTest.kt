package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.ReleaseVerdict
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnAppWord
import ceo.villa.matty.plugins.villanet.VnReleaseWord
import ceo.villa.matty.plugins.villanet.appCheck
import ceo.villa.matty.plugins.villanet.appCheckWords
import ceo.villa.matty.plugins.villanet.releaseCheck
import ceo.villa.matty.plugins.villanet.releaseWords
import ceo.villa.matty.ui.settings.miniWords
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
        val now = VnAccess(version = "4.12.0", release = VnReleaseWord("signed", "4.12.0"))
        val verdict = ReleaseVerdict.Signed("4.12.0", "AA")
        val signed = releaseCheck(verdict, now)!!
        assertEquals("Plugin release" to "Matty Plugin 4.12.0 · signed release (RSA + ML-DSA)", signed.title to signed.text)
        assertTrue(signed.passed && !signed.warning)
        for (v in listOf(ReleaseVerdict.Unsigned("4.12.0"), ReleaseVerdict.NotVerified("4.12.0", "the server sent no signatures"))) {
            val check = releaseCheck(v, now)!!
            assertTrue(v.toString(), check.warning && !check.passed)
            assertEquals(releaseWords(v), check.text)
        }
        // Another version there since, or files no longer as signed, and the new release not read yet: no word of the old one.
        for (since in listOf(now.copy(version = "4.13.0"), now.copy(release = VnReleaseWord("altered", "4.12.0")), now.copy(release = VnReleaseWord("unsigned", "4.12.0")), now.copy(release = null), null))
            assertNull(since.toString(), releaseCheck(verdict, since))
    }

    @Test fun theAppCheckPassesOnlyOnTheServersWord() {
        val verified = appCheck(VnAppWord("report", "verified", versionCode = 45), null, false, 45)!!
        assertTrue(verified.passed && !verified.warning)
        assertEquals("App check" to "This phone's Matty is verified by this server", verified.title to verified.text)
        // Off: no row at all.
        assertNull(appCheck(VnAppWord("off", "verified", versionCode = 45), null, false, 45))
        assertNull(appCheck(null, null, false, 45))
        // On its way, not checked yet, and refused: none is drawn as passed, though not all are warnings.
        for (word in listOf(VnAppWord("report", "none"), VnAppWord("require", "none"), VnAppWord("report", "none", "The rules changed."), VnAppWord("report", "unverified", "No."), VnAppWord("require", "unverified"), VnAppWord("report", "")))
            for (proving in listOf(true, false)) for (local in listOf(null, "No key.")) {
                val check = appCheck(word, local, proving, 45)!!
                assertFalse("$word $proving $local", check.passed)
                assertEquals(appCheckWords(word, local, proving), check.text to check.warning)
            }
    }

    /** Matty was updated: the server still holds the pass of the version before, which is not this one's. */
    @Test fun aPassOfAnotherVersionIsNotThisOnes() {
        for (check in listOf("report", "require")) for (code in listOf(44L, 0L)) {
            val held = VnAppWord(check, "verified", versionCode = code)
            val waiting = appCheck(held, null, false, 45)!!
            assertEquals("This phone's Matty has not been checked by this server yet", waiting.text)
            assertFalse("the server still takes it", waiting.passed || waiting.warning)
            assertEquals("This phone's Matty is being checked by this server", appCheck(held, null, true, 45)!!.text)
            // Why this phone could not prove the new one is said, where the old pass used to hide it.
            assertEquals("Not checked by this server yet. No key.", appCheck(held, "No key.", false, 45)!!.text)
        }
    }

    /** Read from the source, as a composable can't run here. */
    private val source = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/ui/settings/Verification.kt") }.first { it.isFile }.readLines()

    /** The green mark hangs on `passed`, and the seal's on the verdict, in the card and in the small one. */
    @Test fun greenIsOnlyForWhatHolds() {
        val green = source.filter { it.contains("c.online") || it.contains("c.join") }.map { it.trim() }
        assertEquals(2, green.size)
        assertTrue(green[0], green[0].startsWith("SelfVerdict.Official ->"))
        assertTrue(green[1], green[1].startsWith("check.passed ->"))
    }

    /** The plugin menu's small card: the same seal and marks, and in words what hasn't passed, a warning or not. */
    @Test fun theSmallCardDrawsTheSameVerdicts() {
        val mini = source.joinToString("\n").substringAfter("fun MiniVerification(").substringBefore("\n}\n")
        for (part in listOf("SelfCheck.verdict", "sealOf(self, c)", "selfTitle(self)", "markOf(check, c)", "checks.filter { !it.passed }", "contentDescription = miniWords("))
            assertTrue(part, mini.contains(part))
    }

    /** Its marks can't be heard, so read out it says what each check found. */
    @Test fun theSmallCardReadOutSaysWhatWasFound() {
        val checks = listOf(
            releaseCheck(ReleaseVerdict.Signed("4.13.0", "AA"), VnAccess(version = "4.13.0", release = VnReleaseWord("signed", "4.13.0")))!!,
            appCheck(VnAppWord("report", "unverified", "This phone's bootloader is unlocked."), null, false, 46)!!,
        )
        assertEquals(
            "Official build, Matty 0.1.45, Plugin release: Matty Plugin 4.13.0 · signed release (RSA + ML-DSA), " +
                "App check: Not verified by this server. This phone's bootloader is unlocked",
            miniWords(SelfVerdict.Official, "0.1.45", checks),
        )
        assertEquals("Checking…, Matty 0.1.45", miniWords(null, "0.1.45", emptyList()))
    }
}
