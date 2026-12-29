package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import ceo.villa.matty.data.session.SystemWideNotification
import ceo.villa.matty.ui.barColors
import ceo.villa.matty.ui.contrast
import ceo.villa.matty.ui.cssColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two colours of the system-wide notification, which are whatever the admin typed. */
class BarColorsTest {
    private val orange = Color(0xFFF2A93B)
    private val grey = Color(0xFF333333)

    @Test fun hexIsReadAsCssWritesIt() {
        assertEquals(orange, cssColor("#f2a93b"))
        assertEquals(orange, cssColor("  #F2A93B\n"))
        assertEquals(Color(0xFFFFAA00), cssColor("#fa0"))
        // The see-through part comes last, where Android itself would have it first.
        assertEquals(Color(0x80112233), cssColor("#11223380"))
        assertEquals(Color(0x88FFAA00), cssColor("#fa08"))
        for (no in listOf("#", "#f", "#ff", "#fffff", "#fffffff", "#fffffffff", "#ggg", "#12 456", "f2a93b", "#+12", "#-1-1-1")) assertNull(no, cssColor(no))
    }

    @Test fun namesAreReadAsCssHasThem() {
        assertEquals(Color(0xFFFF0000), cssColor("red"))
        assertEquals(Color(0xFFFF0000), cssColor(" Red "))
        assertEquals(Color(0xFF663399), cssColor("rebeccapurple"))
        assertEquals(cssColor("grey"), cssColor("gray"))
        assertEquals(Color(0xFFFAFAD2), cssColor("LightGoldenrodYellow"))
        // CSS's own green, which is not the full one.
        assertEquals(Color(0xFF008000), cssColor("green"))
        assertEquals(Color.Transparent, cssColor("transparent"))
        for (no in listOf("", "  ", "reddish", "red;", "inherit", "var(--button-bg)", "url(https://example.com/a.png)", "красный")) assertNull(no, cssColor(no))
    }

    @Test fun rgbIsReadInItsUsualForms() {
        assertEquals(Color(1, 2, 3), cssColor("rgb(1,2,3)"))
        assertEquals(Color(1, 2, 3), cssColor("RGB( 1 , 2 , 3 )"))
        assertEquals(Color(1, 2, 3), cssColor("rgb(1 2 3)"))
        assertEquals(Color(255, 0, 51), cssColor("rgb(100%, 0%, 20%)"))
        assertEquals(0.5f, cssColor("rgba(1,2,3,.5)")!!.alpha, 0.01f)
        assertEquals(0.5f, cssColor("rgb(1 2 3 / 50%)")!!.alpha, 0.01f)
        // Too much is as much as there is, as in a browser.
        assertEquals(Color(255, 0, 0), cssColor("rgb(999,-5,0)"))
        assertEquals(1f, cssColor("rgba(1,2,3,7)")!!.alpha, 0f)
        for (no in listOf("rgb", "rgb(", "rgb()", "rgb(1,2)", "rgb(1,2,3,4,5)", "rgb(a,b,c)", "rgb(1,2,3", "rgb(1,2,3)x", "rgb(NaN,1,2)", "rgb(1e3,1,2)", "rgb(.,1,2)", "rgb(١,٢,٣)")) {
            assertNull(no, cssColor(no))
        }
    }

    @Test fun noTextIsTooMuchForIt() {
        val nonsense = listOf("#" + "f".repeat(5_000_000), "rgb(" + "9".repeat(60) + ",1,2)", "rgb(" + "1 ".repeat(1_000_000), "\u0000", "\ud83c", "#\ud83c\ud83c", "İ", "\u202e#fff", "rgb(" + " ".repeat(50) + "1")
        for (t in nonsense) cssColor(t)
        assertNull(cssColor(nonsense[0]))
        for (t in nonsense) {
            val c = barColors(SystemWideNotification("x", t, t), Color.Black)
            assertEquals(1f, c.ground.alpha, 0f)
            assertTrue(contrast(c.ground, c.ink) >= 3)
        }
    }

    private fun drawn(color: String, textColor: String, page: Color = Color.Black) = barColors(SystemWideNotification("x", color, textColor), page)

    @Test fun theAdminsColoursAreUsedAndMattermostsWhereOneCantBeRead() {
        assertEquals(Color(0xFF000080) to Color(0xFFFFFFFF), drawn("navy", "#fff").let { it.ground to it.ink })
        assertEquals(orange to grey, drawn("", "").let { it.ground to it.ink })
        assertEquals("one that can be read stays", orange to Color(0xFF000000), drawn("nonsense", "black").let { it.ground to it.ink })
        assertEquals(Color(0xFFFFFFFF) to grey, drawn("white", "nonsense").let { it.ground to it.ink })
    }

    @Test fun whatIsSeeThroughLiesOnThePage() {
        // Half white: grey over a black page, white over a white one, and the bar itself lets nothing through.
        val dark = drawn("#ffffff80", "black", Color.Black).ground
        assertEquals(0x80 / 255f, dark.red, 0.01f)
        assertEquals(1f, dark.alpha, 0f)
        assertEquals(Color.White, drawn("#ffffff80", "black", Color.White).ground)
        assertEquals(Color(0xFF101418), drawn("transparent", "white", Color(0xFF101418)).ground)
        // See-through words lie on the bar's ground; ones that can't be seen at all get a colour.
        val words = drawn("white", "#00000080").ink
        assertEquals(1f, words.alpha, 0f)
        assertEquals(0.5f, words.red, 0.01f)
        assertEquals(Color.Black, drawn("white", "transparent").ink)
    }

    @Test fun wordsNobodyCouldReadAreBlackOrWhite() {
        assertEquals(Color.Black, drawn("yellow", "white").ink)
        assertEquals(Color.White, drawn("navy", "black").ink)
        assertEquals(Color.Black, drawn("#fff", "#fff").ink)
        assertEquals(Color.White, drawn("#000", "#000").ink)
        // Three to one is enough, and the admin's own words stay as they are.
        assertTrue(contrast(Color.White, Color(0xFF949494)) >= 3)
        assertEquals(Color(0xFF949494), drawn("white", "#949494").ink)
        assertEquals(Color.Black, drawn("white", "#969696").ink)
        // Every ground there is leaves words that can be read.
        for (r in 0..255 step 15) for (g in 0..255 step 15) for (b in 0..255 step 15) {
            val c = drawn("rgb($r,$g,$b)", "rgb($r,$g,$b)")
            assertTrue("rgb($r,$g,$b)", contrast(c.ground, c.ink) >= 4.5)
        }
    }

    @Test fun contrastIsWcags() {
        assertEquals(21.0, contrast(Color.Black, Color.White), 0.01)
        assertEquals(1.0, contrast(orange, orange), 0.0)
        assertEquals(contrast(orange, grey), contrast(grey, orange), 0.0)
        assertTrue("Mattermost's own two are kept", contrast(orange, grey) >= 3)
    }
}
