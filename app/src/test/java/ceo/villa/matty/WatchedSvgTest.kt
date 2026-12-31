package ceo.villa.matty

import ceo.villa.matty.data.net.WatchedSvg
import coil3.Image
import coil3.svg.SvgImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.InvocationTargetException

/**
 * A drawing that is looked at while the library goes through it: before each element, and before each rule
 * of its style sheets. The drawings are the library's own, and are asked here as its renderer asks them.
 */
class WatchedSvgTest {
    private var looks = 0

    /** An element of the library's: [name], with [children] in it. */
    private fun element(name: String, vararg children: Any, href: String? = null): Any = made(name).also { e ->
        @Suppress("UNCHECKED_CAST") if (children.isNotEmpty()) (field(e, "children").get(e) as MutableList<Any>).addAll(children)
        if (href != null) field(e, "href").set(e, href)
    }
    private fun group(vararg children: Any) = element("SVG\$Group", *children)

    /** The library's drawing of [children] in its root, with the style sheet [css]. */
    private fun drawing(css: String, vararg children: Any): Any = made("SVG").also { svg ->
        field(svg, "rootElement").set(svg, element("SVG\$Svg", *children))
        val parser = made("CSSParser")
        val rules = parser.javaClass.getDeclaredMethod("parse", String::class.java).apply { isAccessible = true }.invoke(parser, css)
        field(svg, "cssRules").set(svg, rules)
    }
    private fun picture(svg: Any) = SvgImage::class.java.constructors.single { it.parameterCount == 4 }.newInstance(svg, null, 9, 9) as Image
    private fun watched(css: String, vararg children: Any, look: () -> Unit = { looks++ }) =
        drawing(css, *children).let { svg -> svg to WatchedSvg(picture(svg), look) }.also { looks = 0 }

    @Test fun `every element and every rule for it is looked at`() {
        val (plain) = watched("", element("SVG\$Rect"))
        repeat(3) { assertEquals(false, asked(plain, "hasCSSRules")) }
        assertEquals("an element is given its style once each time it is gone through", 3, looks)
        val (styled) = watched(".a{fill:red} .b{fill:blue} g{fill:lime}", element("SVG\$Rect"))
        looks = 0
        assertEquals(true, asked(styled, "hasCSSRules"))
        assertEquals(3, (asked(styled, "getCSSRules") as List<*>).map { it.toString() }.size)
        assertEquals(1 + 3, looks)
    }

    @Test fun `a look that throws ends it there`() {
        var left = Int.MAX_VALUE
        val (svg) = watched(".a{fill:red} .b{fill:blue}", element("SVG\$Rect")) { if (--left < 0) throw IllegalStateException("enough") }
        left = 10
        val ended = runCatching { repeat(100) { asked(svg, "hasCSSRules"); (asked(svg, "getCSSRules") as List<*>).forEach { } } }.exceptionOrNull()
        assertEquals("enough", ended?.message)
        // Also while its elements are counted.
        left = 1
        assertEquals("enough", runCatching { WatchedSvg(picture(drawing("", group(), group()))) { if (--left < 0) throw IllegalStateException("enough") } }.exceptionOrNull()?.message)
    }

    @Test fun `it says how deep its elements stand`() {
        fun depth(vararg children: Any) = watched("", *children).second.depth
        val rect = element("SVG\$Rect")
        assertEquals(1, depth())
        assertEquals(2, depth(rect, rect))
        assertEquals(4, depth(rect, group(group(rect), rect)))
        assertEquals(5_002, depth(generateSequence(group()) { group(it) }.elementAt(5_000)))
    }

    @Test fun `it says which pictures it holds itself, wherever they stand`() {
        val first = element("SVG\$Image", href = "data:a")
        val second = element("SVG\$Image", href = "data:b")
        val elsewhere = element("SVG\$Image", href = "https://example.com/c.png")
        assertEquals(setOf("data:a", "data:b"), watched("", first, elsewhere, group(element("SVG\$Image"), element("SVG\$Defs", second))).second.held.toSet())
    }

    @Test fun `it says how many elements one rule names`() {
        for ((css, names) in listOf(
            "" to 0, ".a{fill:red}" to 1, "a.b#c:first-child{fill:red}" to 1, "g path{fill:red}" to 2, "g > path + path{fill:red}" to 3,
            ".a{fill:red} svg g * path{fill:red} .b{fill:red}" to 4, "a, b, c, d{fill:red}" to 1,
            // Those that a rule leaves out are gone through all the same, and so is what stands beside a name nothing has.
            "g rect:not(svg g .a){fill:red}" to 4, "a[x=\" {\"] b c{fill:red}" to 4,
        )) assertEquals(css, names, watched(css).second.longestRule)
    }

    @Test fun `the library fills in no entities once it is told so`() {
        val told = library("SVG").getDeclaredMethod("isInternalEntitiesEnabled")
        WatchedSvg.leaveEntities()
        assertEquals(false, told.invoke(null))
    }

    @Test fun `a release keeps the names it is found by`() {
        val rules = File("proguard-rules.pro").readLines()
        assertTrue("-keepclassmembers class com.caverock.androidsvg.** { <fields>; }" in rules)
        assertTrue("-keepclassmembers class coil3.svg.SvgImage { <fields>; }" in rules)
    }

    private companion object {
        fun library(name: String): Class<*> = Class.forName("com.caverock.androidsvg.$name")
        fun made(name: String): Any = library(name).getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        fun field(of: Any, name: String) = generateSequence<Class<*>>(of.javaClass) { it.superclass }.firstNotNullOf { c -> c.declaredFields.firstOrNull { it.name == name } }.apply { isAccessible = true }

        /** What [svg] answers its renderer. */
        fun asked(svg: Any, name: String): Any? = try {
            svg.javaClass.getDeclaredMethod(name).apply { isAccessible = true }.invoke(svg)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }
}
