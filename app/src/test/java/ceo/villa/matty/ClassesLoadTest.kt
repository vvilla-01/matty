package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.jar.JarFile

/**
 * Every class of the app is one a machine can load. The compiler has written ones that are not: a
 * `return@key` with a composable call behind it, in a composable, became a method named `<anonymous>`
 * (Kotlin 2.5.0), and the page it was on crashed as it opened. No other test here opens a page.
 */
class ClassesLoadTest {
    @Test
    fun everyClassOfTheAppCanBeLoaded() {
        val from = File(MattyApp::class.java.protectionDomain.codeSource.location.toURI())
        val files = if (from.isDirectory) from.walk().filter { it.isFile }.map { it.relativeTo(from).invariantSeparatorsPath }.toList()
        else JarFile(from).use { jar -> jar.entries().asSequence().map { it.name }.toList() }
        val names = files.filter { it.startsWith("ceo/villa/matty/") && it.endsWith(".class") }.map { it.removeSuffix(".class").replace('/', '.') }
        assertTrue("${names.size} classes in $from", names.size > 1000)
        val broken = names.mapNotNull { name ->
            try {
                Class.forName(name, false, javaClass.classLoader)
                null
            } catch (e: ClassFormatError) {
                e.message
            }
        }
        assertEquals(emptyList<String>(), broken)
    }
}
