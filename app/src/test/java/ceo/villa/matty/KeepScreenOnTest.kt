package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What keeps the screen on while it plays or records. While one page takes the place of another both
 * are there for a moment, in one window: Compose's own modifier counts them, so the page that leaves
 * doesn't let the screen go dark under the one that came.
 */
class KeepScreenOnTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    @Test
    fun onlyTheModifierKeepsTheScreenOn() {
        val sources = main.walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        assertEquals("one that turns the window's own flag off does so for the others too",
            emptyList<String>(), sources.filterValues { Regex("keepScreenOn\\s*=|FLAG_KEEP_SCREEN_ON").containsMatchIn(it) }.keys.toList())
        fun holds(file: String, whileThis: String) =
            assertTrue(file, sources.getValue(file).contains(".then(if ($whileThis) Modifier.keepScreenOn() else Modifier)"))
        holds("VillaNetUi.kt", "holdScreen")
        holds("TwitchScreen.kt", "playing")
        holds("ClipMakingUi.kt", "awake")
        holds("SoundMakingUi.kt", "d.recording")
    }
}
