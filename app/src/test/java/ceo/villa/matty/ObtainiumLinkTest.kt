package ceo.villa.matty

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URLDecoder

/**
 * The README's link that adds Matty to Obtainium. Obtainium takes an app's description from
 * nowhere but such a link (or its user), so the link carries Matty's.
 */
class ObtainiumLinkTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "app/src/main").isDirectory }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    @Test
    fun itAddsMattyWithItsDescription() {
        assumeTrue("Matty's README isn't at hand", File(root, "README.md").isFile)
        val link = Regex("""href="https://apps\.obtainium\.imranr\.dev/redirect\?r=obtainium://app/([^"]+)"""")
            .findAll(File(root, "README.md").readText()).single().groupValues[1]
        val app = Json.parseToJsonElement(URLDecoder.decode(link, "UTF-8")).jsonObject
        assertEquals("ceo.villa.matty", app.text("id"))
        assertEquals("https://github.com/vvilla-01/matty", app.text("url"))
        assertEquals("Matty", app.text("name"))
        val summary = Regex("""<string name="app_summary">(.*)</string>""")
            .find(File(root, "app/src/main/res/values/strings.xml").readText())!!.groupValues[1]
        val settings = Json.parseToJsonElement(app.text("additionalSettings")).jsonObject
        assertEquals("$summary Needs Android 17.", settings.text("about"))
    }
}
