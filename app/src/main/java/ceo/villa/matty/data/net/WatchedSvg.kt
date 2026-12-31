package ceo.villa.matty.data.net

import coil3.Image
import coil3.svg.SvgImage
import java.lang.reflect.Field

/**
 * The drawing in [svg], which calls [look] before each of its elements, and each rule of its style sheets for
 * that element, is gone through. The library that draws (androidsvg) also goes through what draws nothing by
 * itself (the shapes of a clip path, a rule for another element), so [look] can end a drawing there too, by
 * throwing.
 *
 * The library comes with Coil and shows the app none of this. Its fields are found by their names, which
 * proguard-rules.pro keeps in a release.
 */
internal class WatchedSvg(svg: Image, look: () -> Unit) {
    /** How many elements stand around the innermost one, itself counted. */
    val depth: Int

    /** The addresses in it that hold what they stand for (data:), such as a picture. */
    val held: List<String>

    /** The most elements that one rule names, one inside or beside the other. */
    val longestRule: Int

    init {
        val drawing = svg.must("svg")
        val sheets = drawing.must("cssRules")
        val rules = (sheets.its("rules") as List<*>?).orEmpty()
        longestRule = rules.maxOfOrNull { rule -> rule.toString().substringBeforeLast(" {").split(' ').count { it.isNotEmpty() && it[0] !in ">+[" } } ?: 0

        var deepest = 0
        val data = ArrayList<String>()
        val next = ArrayDeque<Pair<Any, Int>>()
        next += drawing.must("rootElement") to 1
        while (next.isNotEmpty()) {
            val (element, at) = next.removeLast()
            look()
            deepest = maxOf(deepest, at)
            (element.its("href") as? String)?.let { if (it.startsWith("data:")) data += it }
            (element.its("children") as? List<*>)?.forEach { if (it != null) next += it to at + 1 }
        }
        depth = deepest
        held = data

        // For every element the library asks whether there are rules, then for each of them.
        sheets.field("rules")!!.set(sheets, object : AbstractList<Any?>() {
            override val size get() = rules.size
            override fun isEmpty(): Boolean { look(); return rules.isEmpty() }
            override fun get(index: Int): Any? { look(); return rules[index] }
        })
    }

    companion object {
        private val found = java.util.concurrent.ConcurrentHashMap<Pair<Class<*>, String>, List<Field>>()

        private fun Class<*>.field(name: String): Field? = found.getOrPut(this to name) {
            generateSequence<Class<*>>(this) { it.superclass }.flatMap { it.declaredFields.asSequence() }.filter { it.name == name }.take(1).onEach { it.isAccessible = true }.toList()
        }.firstOrNull()

        private fun Any.field(name: String): Field? = javaClass.field(name)
        private fun Any.its(name: String): Any? = field(name)?.get(this)
        private fun Any.must(name: String): Any = its(name) ?: throw NoSuchFieldException(name)

        /** The library fills in no entities of a text from now on. */
        fun leaveEntities() = SvgImage::class.java.field("svg")!!.type.field("enableInternalEntities")!!.setBoolean(null, false)
    }
}
