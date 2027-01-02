package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.ui.ServerPlace
import ceo.villa.matty.ui.channelLinked
import ceo.villa.matty.ui.serverPlaceOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A link into the server that Matty opens itself: what it leads to, and the one conversation that is. */
class ServerLinksTest {
    private val id = "abcdefghijklmnopqrstuvwxyz"

    @Test
    fun whatAnAddressLeadsTo() {
        assertEquals(ServerPlace.Message(id), serverPlaceOf("/crew/pl/$id"))
        assertEquals("as the plugin writes one, for whatever team", ServerPlace.Message(id), serverPlaceOf("/_redirect/pl/$id"))
        assertEquals(ServerPlace.InTeam("crew-two", "town-square"), serverPlaceOf("/crew-two/channels/town-square"))
        assertEquals(ServerPlace.InTeam("crew", id), serverPlaceOf("/crew/channels/$id"))
        assertEquals("as /msg answers", ServerPlace.InTeam("crew", "${id}__$id"), serverPlaceOf("/crew/channels/${id}__$id"))
        assertEquals(ServerPlace.Person("anna.smith"), serverPlaceOf("/crew/messages/@anna.smith"))
        assertEquals(ServerPlace.Group("0123456789abcdef0123456789abcdef01234567"), serverPlaceOf("/crew/messages/0123456789abcdef0123456789abcdef01234567"))
        for (other in listOf("", "/", "/crew", "/crew/channels/", "/crew/pl/short", "/api/v4/channels/$id", "/crew/threads", "/crew/messages/")) assertNull(other, serverPlaceOf(other))
    }

    @Test
    fun aChannelIsLookedForInItsOwnTeam() {
        val channels = listOf(
            Channel(id = "one", teamId = "t1", name = "town-square"), Channel(id = "two", teamId = "t2", name = "town-square"), Channel(id = "plans", teamId = "t1", name = "plans"),
            Channel(id = "dm", name = "u1__u2", type = "D"), Channel(id = id, teamId = "t2", name = "raids"),
        )
        assertEquals("one", channelLinked("t1", "town-square", channels)?.id)
        assertEquals("two", channelLinked("t2", "town-square", channels)?.id)
        assertNull("the same name elsewhere is another channel", channelLinked("t2", "plans", channels))
        assertEquals("dm", channelLinked("t2", "u1__u2", channels)?.id)
        assertEquals("by its id", id, channelLinked("t2", id, channels)?.id)
        assertNull(channelLinked("t1", id, channels))
    }

    // ---- the code, as it must stay: the navigator needs the whole app ------------------------------

    private val navigator = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/ui/Navigator.kt") }.first { it.isFile }.readText()

    private fun function(signature: String) = navigator.substringAfter(signature).substringBefore("\n    }\n")

    @Test
    fun aLinkThatCantBeFollowedSaysSo() {
        val open = function("override fun openUrl(url: String) {")
        assertTrue("repo.failureText(\"Couldn't open the message\", it)" in open)
        assertTrue("repo.emitNotice(\"You're not in the team \${place.team}\")" in open)
        assertTrue("channelLinked(team.id, place.name, repo.channels.value.values)" in open)
        assertTrue("place.team == ServerPlace.ANY_TEAM -> openChannelByName(place.name)" in open)
    }

    @Test
    fun anAnswerThatComesLateOpensNothingOverWhatWasPickedMeanwhile() {
        assertTrue("return { channelId == channel && top == page && tab == where && railPages.current == rail }" in function("private fun stillHere(): () -> Boolean {"))
        // Asked before the request is sent, and again once its answer is there.
        for (signature in listOf("override fun openUrl(url: String) {", "override fun messageUser(userId: String) {")) {
            val body = function(signature)
            val before = body.indexOf("val here = stillHere()")
            assertTrue(signature, before >= 0 && before < body.indexOf("scope.launch {") && body.indexOf("if (here())") > body.indexOf("scope.launch {"))
        }
    }
}
