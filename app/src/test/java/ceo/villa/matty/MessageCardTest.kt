package ceo.villa.matty

import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.AttachmentField
import ceo.villa.matty.data.api.PostImage
import ceo.villa.matty.ui.chat.MdSize
import ceo.villa.matty.ui.chat.fieldRows
import ceo.villa.matty.ui.chat.linkedWidth
import ceo.villa.matty.ui.chat.shapeOf
import org.junit.Assert.assertEquals
import org.junit.Test

/** The card under a message: its fields side by side, and the pictures in it that are links. */
class MessageCardTest {
    private fun field(name: String, short: Boolean = true) = AttachmentField(title = name, short = short)
    private fun rows(vararg fields: AttachmentField, pairs: Boolean = true) = fieldRows(fields.toList(), pairs).map { row -> row.joinToString("+") { it.title } }

    @Test fun twoShortFieldsShareARow() {
        assertEquals(listOf("a+b"), rows(field("a"), field("b")))
        assertEquals(listOf("a+b", "c"), rows(field("a"), field("b"), field("c")))
        assertEquals("a long one has its own", listOf("a", "long", "b+c"), rows(field("a"), field("long", short = false), field("b"), field("c")))
        assertEquals("with very large letters each has", listOf("a", "b"), rows(field("a"), field("b"), pairs = false))
        assertEquals(emptyList<String>(), rows())
    }

    @Test fun aPictureInALinkIsAsLargeAsItsWriterSays() {
        val measured = PostImage(640, 176, "webp")
        assertEquals("as the server measured it", 640f / 176, shapeOf(measured, MdSize(100, 100)), 0.001f)
        assertEquals("not measured: as its writer says", 300f / 83, shapeOf(null, MdSize(300, 83)), 0.001f)
        assertEquals("measured in vain", 300f / 83, shapeOf(PostImage(), MdSize(300, 83)), 0.001f)
        assertEquals("half said is not said", 16f / 9, shapeOf(null, MdSize(300, 0)), 0.001f)

        assertEquals(300.dp, linkedWidth(measured, MdSize(300, 83)))
        assertEquals("by its height", (88f * 640 / 176).dp.value, linkedWidth(measured, MdSize(0, 88)).value, 0.01f)
        assertEquals("nothing said: its own", 640.dp, linkedWidth(measured, null))
        assertEquals("wide enough to tap", 96.dp, linkedWidth(measured, MdSize(1, 1)))
    }
}
