package ceo.villa.matty

import java.io.File

/** The panel's screens, whose source some tests read: one text, whichever of its files a screen is in. */
internal fun panelSource(): String {
    val dir = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }
    return PANEL_FILES.joinToString("\n") { File(dir, it).readText() }
}

private val PANEL_FILES = listOf(
    "VillaNetUi.kt", "VillaNetLiveUi.kt", "VillaNetPlansUi.kt", "VillaNetBoardsUi.kt", "VillaNetClipsUi.kt", "VillaNetProfileUi.kt",
)
