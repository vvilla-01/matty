package ceo.villa.matty

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import ceo.villa.matty.data.session.ThemeMode
import ceo.villa.matty.ui.leaving
import ceo.villa.matty.ui.startTheme
import ceo.villa.matty.ui.theme.mattyColors
import ceo.villa.matty.ui.theme.paletteFor
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.min

/** The logo that spins while Matty starts, in Android's start window and then in Matty. */
class StartCoverTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main") }.first { it.isDirectory }
    private fun source(path: String) = File(main, "java/ceo/villa/matty/$path").readText()
    private fun xml(path: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(main, "res/$path")).documentElement
    private fun Element.all(tag: String) = getElementsByTagName(tag).let { l -> List(l.length) { l.item(it) as Element } }
    private fun Element.a(name: String) = getAttribute("android:$name")

    @Test fun theLogoIsTheLaunchersOwnAndTurnsAsPlasmasDoes() {
        val mark = xml("drawable/spinning_mark.xml")
        val bubble = xml("drawable/ic_launcher_foreground.xml").all("path").single().a("pathData")
        assertEquals("the disc, then the bubble on it", listOf("M18.4,54 a35.6,35.6 0 1,0 71.2,0 a35.6,35.6 0 1,0 -71.2,0 Z", bubble), mark.all("path").map { it.a("pathData") })
        // 72 units of the icon are the whole disc with its edge: 112 dp, in the middle of the 288 dp Android asks for.
        val canvas = mark.all("vector").single()
        assertEquals("288dp", canvas.a("width"))
        assertEquals(288f * 72 / 112, canvas.a("viewportWidth").toFloat(), 0.001f)
        val outer = mark.all("group").first { it.a("name").isEmpty() }
        assertEquals(canvas.a("viewportWidth").toFloat() / 2, outer.a("translateX").toFloat() + 54, 0.001f)
        assertEquals(outer.a("translateX"), outer.a("translateY"))
        // SpinningMark.qml: 1170 ms a turn, for ever, along .26,.12, .48,1.
        val turn = mark.all("objectAnimator").single()
        assertEquals(listOf("rotation", "0", "360", "1170", "infinite"), listOf("propertyName", "valueFrom", "valueTo", "duration", "repeatCount").map { turn.a(it) })
        val pace = mark.all("pathInterpolator").single()
        assertEquals(listOf("0.26", "0.12", "0.48", "1"), listOf("controlX1", "controlY1", "controlX2", "controlY2").map { pace.a(it) })
    }

    /** What a style of themes.xml says of [item], followed through its parents: by night, a style of values-night comes first. */
    private fun said(style: String, item: String, night: Boolean): String {
        val styles = (xml("values/themes.xml").all("style") + if (night) xml("values-night/themes.xml").all("style") else emptyList()).associateBy { it.getAttribute("name") }
        val value = generateSequence(styles[style]) { styles[it.getAttribute("parent")] }
            .firstNotNullOfOrNull { s -> s.all("item").firstOrNull { it.getAttribute("name") == "android:$item" }?.textContent }
        assertNotNull("$style $item", value)
        val color = value!!.removePrefix("@color/")
        return if (color == value) value else xml("values/start.xml").all("color").single { it.getAttribute("name") == color }.textContent
    }

    /** Android draws its window by itself, then Matty goes on in the same place: a ground of another colour would flash. */
    @Test fun theStartWindowHasTheGroundOfTheLookMattyOpensIn() {
        val names = R.style::class.java.fields.filter { it.name.startsWith("Theme_Matty_Start_") }.associate { it.getInt(null) to it.name.replace('_', '.') }
        assertEquals("each its own", 4, names.size)
        for (theme in ThemeMode.entries) for (dim in listOf(false, true)) for (night in listOf(false, true)) {
            val id = startTheme(theme, dim)
            val style = if (id == 0) "Theme.Matty" else names.getValue(id)
            val look = mattyColors(paletteFor(theme, night, dim), Color.Red)
            val case = "$theme dim=$dim night=$night: $style"
            assertEquals(case, look.background, Color(said(style, "windowSplashScreenBackground", night).removePrefix("#").toLong(16) or 0xFF000000))
            assertEquals("the clock can be read, $case", !look.isDark, said(style, "windowLightStatusBar", night).toBoolean())
            assertEquals(case, "@drawable/spinning_mark", said(style, "windowSplashScreenAnimatedIcon", night))
        }
        assertTrue("told anew whenever the theme changes", source("MainActivity.kt").contains("LaunchedEffect(settings.theme, settings.systemDim) { splashScreen.setSplashScreenTheme(startTheme(settings.theme, settings.systemDim)) }"))
    }

    @Test fun theCoverIsThereOnlyWhileThereIsNothingElseToSee() {
        val session = source("ui/MattyRoot.kt").substringAfter("private fun Session(").substringBefore("\n}\n")
        // Over everything of the session, and inside the lock: a locked server shows its lock, not the logo.
        assertTrue(session.endsWith("\n    StartCover(activity.startWindow, waiting = !ready && fatal == null)"))
        assertTrue(source("MainActivity.kt").contains("        splashScreen.setOnExitAnimationListener(startWindow::handOver)\n"))
    }

    /** How much is left of the cover after each frame that takes so many milliseconds. */
    private fun leavingWith(vararg frames: Int, pace: Float = 1f): List<Float> = runBlocking {
        val clock = object : MonotonicFrameClock {
            var now = 5_000_000_000L
            var frame = 0
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                now += frames[min(frame++, frames.size - 1)] * 1_000_000L
                return onFrame(now)
            }
        }
        val scale = object : MotionDurationScale { override val scaleFactor = pace }
        val seen = mutableListOf<Float>()
        withContext(clock + scale) { leaving { seen += it } }
        seen
    }

    @Test fun theCoverFadesHoweverLongTheFirstFramesOfTheChatsTake() {
        val smooth = leavingWith(10)
        assertEquals("270 ms", 27, smooth.size)
        assertEquals("half way, half gone", 0.5f, smooth[13], 0.05f)
        val slow = leavingWith(900, 700, 400, 300, 10)
        assertTrue("three slow frames don't swallow it: $slow", slow[2] > 0.6f)
        for (steps in listOf(smooth, slow, leavingWith(200))) {
            assertTrue("it only goes: $steps", steps.zipWithNext().all { (a, b) -> a >= b })
            assertEquals(0f, steps.last(), 0f)
            assertTrue(steps.first() > 0.9f)
        }
        assertEquals("Android's animations slowed down", 54, leavingWith(10, pace = 2f).size)
        assertEquals("and switched off", listOf(0f), leavingWith(10, pace = 0f))
    }
}
