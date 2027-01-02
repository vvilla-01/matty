package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.plugins.VoiceState
import ceo.villa.matty.plugins.villanet.LinkedAccount
import ceo.villa.matty.plugins.villanet.PlayingGroup
import ceo.villa.matty.plugins.villanet.SignInService
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VnAccounts
import ceo.villa.matty.plugins.villanet.VnHytaleService
import ceo.villa.matty.plugins.villanet.VnHytaleStatus
import ceo.villa.matty.plugins.villanet.VnPersonAccounts
import ceo.villa.matty.plugins.villanet.VnPersonFacts
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.VnSteamService
import ceo.villa.matty.plugins.villanet.VnSteamStatus
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnStream
import ceo.villa.matty.plugins.villanet.VnTwitchChannel
import ceo.villa.matty.plugins.villanet.VnTwitchService
import ceo.villa.matty.plugins.villanet.VnVoice
import ceo.villa.matty.plugins.villanet.VnVoiceChannel
import ceo.villa.matty.plugins.villanet.VnVoicePerson
import ceo.villa.matty.plugins.villanet.VnWatcher
import ceo.villa.matty.plugins.villanet.alsoTwitchUrl
import ceo.villa.matty.plugins.villanet.cardPictureUrl
import ceo.villa.matty.plugins.villanet.inGameNow
import ceo.villa.matty.plugins.villanet.lastedShort
import ceo.villa.matty.plugins.villanet.lastedWords
import ceo.villa.matty.plugins.villanet.linkedAccounts
import ceo.villa.matty.plugins.villanet.linkedSaid
import ceo.villa.matty.plugins.villanet.liveForWords
import ceo.villa.matty.plugins.villanet.liveSince
import ceo.villa.matty.plugins.villanet.othersWords
import ceo.villa.matty.plugins.villanet.playingGroups
import ceo.villa.matty.plugins.villanet.profileLiveLine
import ceo.villa.matty.plugins.villanet.steamProfileUrl
import ceo.villa.matty.plugins.villanet.streamDescription
import ceo.villa.matty.plugins.villanet.partsThatFit
import ceo.villa.matty.plugins.villanet.uptimeOf
import ceo.villa.matty.plugins.villanet.voiceDetail
import ceo.villa.matty.plugins.villanet.voiceHere
import ceo.villa.matty.plugins.villanet.voiceWords
import ceo.villa.matty.plugins.villanet.watchersShown
import ceo.villa.matty.plugins.villanet.playTroubleWords
import ceo.villa.matty.plugins.villanet.watchingCount
import ceo.villa.matty.plugins.villanet.watchingWords
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** What is said of a stream and of the people around it: words, and what is left unsaid. */
class StreamFactsTest {
    private val start = "2026-10-06T18:00:00Z"
    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()

    // ---- how long ----

    @Test
    fun howLongItHasBeenLive() {
        val s = VnStream(handle = "a", streamStart = start)
        assertEquals("0m", uptimeOf(s, at(start)))
        assertEquals("7m", uptimeOf(s, at("2026-10-06T18:07:59Z")))
        assertEquals("1h 20m", uptimeOf(s, at("2026-10-06T19:20:00Z")))
        assertEquals("2d 3h", uptimeOf(s, at("2026-10-08T21:30:00Z")))
        assertEquals("a phone whose clock is behind", "0m", uptimeOf(s, at("2026-10-06T17:00:00Z")))
        assertEquals("the server may send its own offset and fractions", at(start), liveSince(s.copy(streamStart = "2026-10-06T20:00:00.000+02:00")))
        assertEquals("Live for 1 hour 20 minutes", liveForWords(s, at("2026-10-06T19:20:00Z")))
    }

    @Test
    fun nothingIsSaidWhereItIsNotKnown() {
        val s = VnStream(handle = "a", streamStart = start)
        assertNull("always on is not a length", uptimeOf(s.copy(alwaysOn = true), at(start)))
        for (bad in listOf("", " ", "yesterday", "0001-01-01T00:00:00Z")) {
            assertNull(bad, uptimeOf(s.copy(streamStart = bad), at(start)))
            assertNull(bad, liveForWords(s.copy(streamStart = bad), at(start)))
        }
    }

    @Test
    fun lengthsInWholeWords() {
        val m = 60_000L
        assertEquals("1 minute", lastedWords(m))
        assertEquals("0 minutes", lastedWords(-5))
        assertEquals("1 hour", lastedWords(60 * m))
        assertEquals("2 hours 1 minute", lastedWords(121 * m))
        assertEquals("1 day 1 hour", lastedWords(25 * 60 * m))
        assertEquals("1d 1h", lastedShort(25 * 60 * m))
    }

    // ---- who watches, and Twitch ----

    @Test
    fun theSameStreamOnTwitchIsOnlyEverAnAddressOfTwitchs() {
        val s = VnStream(handle = "a", alsoTwitch = "dave_plays")
        assertEquals("https://www.twitch.tv/dave_plays", alsoTwitchUrl(s))
        assertNull(alsoTwitchUrl(s.copy(alsoTwitch = "")))
        assertNull(alsoTwitchUrl(s.copy(alsoTwitch = "../evil?x=1")))
        assertNull("a Twitch card is that stream", alsoTwitchUrl(s.copy(source = "twitch", twitchLogin = "dave_plays")))
    }

    @Test
    fun whoIsWatchingIsOnlyWhatTheServerSays() {
        val bob = VnWatcher("u-bob", "Bob")
        val s = VnStream(handle = "a", viewers = 4, watchers = listOf(bob), others = 3)
        assertEquals(listOf(bob), watchersShown(s))
        assertEquals("and 3 more people", othersWords(s))
        assertEquals("and 1 more person", othersWords(s.copy(others = 1)))
        assertEquals("2 people", othersWords(s.copy(watchers = emptyList(), others = 2)))
        assertNull(othersWords(s.copy(others = 0)))
        // The admin keeps it to themselves: neither the names nor how many of them there are without one.
        assertNull(watchersShown(s.copy(watchers = null)))
        assertNull(othersWords(s.copy(watchers = null)))
        assertNull("Twitch's viewers are Twitch's", watchersShown(s.copy(source = "twitch", twitchLogin = "bob")))
        assertEquals("4 watching", watchingWords(s))
        assertEquals("4 watching on Twitch", watchingWords(s.copy(source = "twitch", twitchLogin = "bob")))
        assertNull(watchingWords(s.copy(viewers = 0)))
    }

    @Test
    fun oneNumberIsSaidOfWhoeverIsWatching() {
        // Somebody with the panel open twice: two players to the server, one person in the list.
        val s = VnStream(handle = "a", title = "Dave", viewers = 2, watchers = listOf(VnWatcher("u-bob", "Bob")))
        assertEquals(1, watchingCount(s))
        assertEquals("1 watching", watchingWords(s))
        assertTrue(streamDescription(s), streamDescription(s).startsWith("Dave, live, 1 watching."))
        assertEquals("somebody nobody can be named for", 2, watchingCount(s.copy(others = 1)))
        assertEquals("the server names nobody", 2, watchingCount(s.copy(watchers = null)))
        assertEquals(2, watchingCount(s.copy(watchers = emptyList())))
        assertEquals("Twitch's own count", 9, watchingCount(s.copy(source = "twitch", viewers = 9)))
    }

    @Test
    fun aStreamThatDoesNotStartSaysWhyInWordsForPeople() {
        assertEquals("That stream is not live right now.", playTroubleWords(VillaNetException("not_live", "That stream is not live right now.", 404)))
        assertEquals("Couldn't reach the server. Check your connection, then try again.", playTroubleWords(java.net.UnknownHostException("Unable to resolve host \"chat.example.com\"")))
        assertEquals("Couldn't play this stream.", playTroubleWords(IllegalStateException("Failed to set remote answer sdp: called in wrong state")))
    }

    @Test
    fun aCardIsHeardWithAllOfItAndANotificationAsBefore() {
        val s = VnStream(handle = "a", title = "Dave", username = "Dave", streamStart = start, viewers = 2, alsoTwitch = "dave")
        val said = streamDescription(s, at("2026-10-06T18:07:00Z"), voiceHere(voice("muted"), "u-dave"))
        assertTrue(said, said.endsWith(". Live for 7 minutes. In voice, muted. Also on Twitch"))
        assertFalse(streamDescription(s).contains("Twitch"))
        assertEquals("Live for 7m · 2 watching", profileLiveLine(s, at("2026-10-06T18:07:00Z")))
        assertEquals("the title it is listed under, with nothing better to say", "Dave", profileLiveLine(VnStream(handle = "a", title = "Dave"), 0))
    }

    // ---- voice ----

    private fun voice(state: String, vararg seats: VnVoicePerson = arrayOf(VnVoicePerson("Dave", "u-dave", channel = 2, muted = state == "muted")), connected: Boolean = true) = VnSnapshot(
        voice = VnVoice(connected, listOf(VnVoiceChannel(1, "Root"), VnVoiceChannel(2, " Lounge ")), seats.toList()),
        people = mapOf("u-dave" to VnPersonFacts(voice = state)),
    )

    @Test
    fun whoIsInVoiceAndWhere() {
        val open = voiceHere(voice("open"), "u-dave")!!
        assertEquals(VoiceState.Open, open.state)
        assertEquals("Lounge", open.channelName)
        assertEquals(2, open.channel)
        assertEquals("In voice", voiceWords(open))
        assertEquals("Lounge · Playing Factorio", voiceDetail(open, "Factorio"))
        assertEquals("Lounge · In a game", voiceDetail(open, ""))
        assertEquals("Lounge", voiceDetail(open, null))
        assertEquals("In voice, muted", voiceWords(voiceHere(voice("muted"), "u-dave")!!))
        val deaf = voiceHere(voice("muted", VnVoicePerson("Dave", "u-dave", channel = 2, muted = true, deaf = true)), "u-dave")!!
        assertEquals("In voice, deafened", voiceWords(deaf))
        // Twice in voice: where they can be heard.
        val twice = voiceHere(voice("open", VnVoicePerson("Dave", "u-dave", channel = 1, muted = true), VnVoicePerson("Dave", "u-dave", channel = 2)), "u-dave")!!
        assertEquals(2, twice.channel)
        assertEquals(VoiceState.Open, twice.state)
    }

    @Test
    fun nobodyIsInVoiceOnAServerThatIsNotConnectedOrOlder() {
        assertNull(voiceHere(voice("open", connected = false), "u-dave"))
        assertNull(voiceHere(voice(""), "u-dave"))
        assertNull(voiceHere(voice("open"), "u-bob"))
        assertNull(voiceHere(voice("open"), ""))
        assertNull(voiceHere(null, "u-dave"))
        // Before channels were sent: in voice, with no channel to name or open.
        val old = voiceHere(VnSnapshot(voice = VnVoice(true, emptyList(), listOf(VnVoicePerson("Dave", "u-dave"))), people = mapOf("u-dave" to VnPersonFacts(voice = "open"))), "u-dave")!!
        assertEquals("", old.channelName)
        assertNull(old.channel)
        assertEquals("", voiceDetail(old, null))
    }

    // ---- what is being played ----

    private fun steam(game: String? = null, inGame: Boolean = game != null, name: String = "S", state: String = "", url: String = "") =
        VnPersonAccounts(steam = VnSteamStatus(name, url, state, inGame, game))

    private fun accounts(vararg people: Pair<String, VnPersonAccounts>, on: Boolean = true) =
        VnAccounts(steam = VnSteamService(on = on, fresh = true), hytale = VnHytaleService(true), people = people.toMap())

    @Test
    fun gamesAreGroupedMostPlayedFirst() {
        val a = accounts(
            "1" to steam("Factorio"), "2" to steam("factorio "), "3" to steam("Factorio"), "4" to steam("FACTORIO"), "5" to steam("factorio"),
            "6" to steam("Arma 3"), "7" to steam("ELDEN RING"), "8" to steam("", inGame = true), "9" to steam(null, inGame = false),
        )
        val names = mapOf("1" to "Zoe", "2" to "alice", "3" to "Bob", "4" to "Carol", "5" to "Dave", "6" to "Erin", "7" to "Frank", "8" to "Gina")
        val g = playingGroups(inGameNow(a)) { names[it] }
        assertEquals(listOf("Factorio", "Arma 3", "ELDEN RING", "In a game"), g.map(PlayingGroup::title))
        assertEquals("alice, Bob, Carol +2", g[0].names)
        assertEquals("Factorio, alice, Bob, Carol, Dave and Zoe", g[0].said)
        assertEquals("In a game, Gina", g[3].said)
        // Somebody the app hasn't met yet, and nobody at all.
        assertEquals("Someone", playingGroups(mapOf("x" to "Arma 3")) { null }.single().names)
        assertEquals(emptyList<PlayingGroup>(), playingGroups(inGameNow(null)) { it })
        assertEquals("Steam is off on the server", emptyMap<String, String>(), inGameNow(accounts("1" to steam("Factorio"), on = false)))
    }

    @Test
    fun aGameIsWrittenAsMostOfItsPlayersHaveIt() {
        assertEquals("Factorio", playingGroups(mapOf("1" to "factorio", "2" to "Factorio")) { it }.single().title)
        assertEquals("factorio", playingGroups(mapOf("1" to "factorio", "2" to "Factorio", "3" to "factorio")) { it }.single().title)
    }

    // ---- accounts on a profile ----

    private val page = "https://steamcommunity.com/profiles/76561197960287930"

    @Test
    fun anAccountHasItsNameAPageAndHowTheyAreOnSteam() {
        val row = linkedAccounts(accounts("d" to steam(name = "Dave", state = "away", url = page)), "d").single()
        assertEquals(LinkedAccount(SignInService.Steam, "Dave", "Away on Steam", page), row)
        for (quiet in listOf("offline", "", "something new")) {
            assertEquals(quiet, "Steam profile", linkedAccounts(accounts("d" to steam(name = "Dave", state = quiet, url = page)), "d").single().line)
        }
        assertEquals("the game itself has a line of its own", "In a game on Steam", linkedAccounts(accounts("d" to steam("Arma 3", name = "Dave")), "d").single().line)
        assertEquals("a profile without a name", "Steam", linkedAccounts(accounts("d" to steam(name = " ", url = page)), "d").single().name)
        // Switched off on the server, nothing to call it by, nobody connected, nothing read yet.
        assertEquals(emptyList<LinkedAccount>(), linkedAccounts(accounts("d" to steam(name = "Dave", state = "online"), on = false), "d"))
        assertEquals(emptyList<LinkedAccount>(), linkedAccounts(accounts("d" to steam(name = " ")), "d"))
        assertEquals(emptyList<LinkedAccount>(), linkedAccounts(accounts(), "d"))
        assertEquals(emptyList<LinkedAccount>(), linkedAccounts(null, "d"))
    }

    @Test
    fun theThreeServicesStandInOneOrderEachWhileTheServerHasItOn() {
        val all = VnPersonAccounts(VnSteamStatus("Dave", page, "online"), VnHytaleStatus("Dave_H"), VnTwitchChannel("dave_tv", "Dave_TV"))
        val a = accounts("d" to all).copy(hytale = VnHytaleService(true), twitch = VnTwitchService(true))
        val rows = linkedAccounts(a, "d")
        assertEquals(listOf(SignInService.Steam, SignInService.Twitch, SignInService.Hytale), rows.map { it.service })
        assertEquals(listOf("Dave", "Dave_TV", "Dave_H"), rows.map { it.name })
        // Hytale has no page: its name is copied.
        assertEquals(listOf(page, "https://www.twitch.tv/dave_tv", null), rows.map { it.url })
        assertEquals("Connected: Steam, Twitch and Hytale", linkedSaid(rows))
        assertEquals("Connected: Twitch", linkedSaid(rows.filter { it.service == SignInService.Twitch }))
        assertEquals(listOf(SignInService.Steam, SignInService.Hytale), linkedAccounts(a.copy(twitch = VnTwitchService(false)), "d").map { it.service })
        assertEquals(listOf(SignInService.Steam, SignInService.Twitch), linkedAccounts(a.copy(hytale = VnHytaleService(false)), "d").map { it.service })
        assertEquals(emptyList<LinkedAccount>(), linkedAccounts(a, "nobody"))
        // Only a login Twitch could have given is made an address, and it names a channel without a name.
        fun channel(login: String, name: String) = linkedAccounts(a.copy(people = mapOf("d" to VnPersonAccounts(twitch = VnTwitchChannel(login, name)))), "d")
        assertEquals("dave_tv", channel("dave_tv", " ").single().name)
        for (bad in listOf("", "dave/../x", "dave tv", "dave?x=1")) assertEquals(bad, emptyList<LinkedAccount>(), channel(bad, "Dave"))
    }

    @Test
    fun aStreamsPictureIsItsCoverOrThePreviewAdminsAllow() {
        val api = VillaNetApi(MattermostClient("https://chat.example.test", "token", OkHttpClient()))
        val live = VnStream("h", stillVersion = "s1", previewVersion = "p1", thumbnailVersion = "t1")
        assertTrue(cardPictureUrl(api, live, true)!!.endsWith("/stills?handle=h&v=s1"))
        assertTrue(cardPictureUrl(api, live.copy(source = "twitch"), true)!!.endsWith("/twitch/preview?handle=h&v=p1"))
        for (on in listOf(true, false)) assertTrue(cardPictureUrl(api, live.copy(alwaysOn = true), on)!!.endsWith("/channel/thumbnail?handle=h&v=t1"))
        assertNull(cardPictureUrl(api, live, false))
        assertNull(cardPictureUrl(api, live.copy(source = "twitch"), false))
        for (none in listOf(VnStream("h"), VnStream("h", source = "twitch"), VnStream("h", alwaysOn = true))) assertNull(cardPictureUrl(api, none, true))
    }

    /** A card's next still has an address of its own: the last one lies beneath it until it is in, and never another stream's. */
    @Test
    fun aCardKeepsItsPictureUntilTheNextOneIsIn() {
        val thumb = panelSource().substringAfter("private fun StreamThumb(").substringBefore("\n}\n")
        assertTrue("begun afresh for each stream", thumb.contains("var last by remember(s.handle) { mutableStateOf<MemoryCache.Key?>(null) }"))
        assertTrue(thumb.contains("val request = remember(img) { ImageRequest.Builder(context).data(img).placeholderMemoryCacheKey(last).build() }"))
        assertTrue(thumb.contains("model = request,"))
        assertTrue(thumb.contains("onSuccess = { last = it.result.memoryCacheKey },"))
    }

    @Test
    fun onlyASteamProfileIsOpened() {
        assertEquals(page, steamProfileUrl(page))
        for (bad in listOf("", "http://steamcommunity.com/profiles/76561197960287930", "https://steamcommunity.com/profiles/x", "$page?next=evil", "https://steamcommunity.com.evil.org/profiles/76561197960287930", "https://steamcommunity.com/id/dave")) {
            assertNull(bad, steamProfileUrl(bad))
        }
    }

    @Test fun aNarrowLineLeavesOutWholeParts() {
        // "LIVE", " · 3 watching", " · 12m"
        val wide = listOf(40, 110, 50)
        assertEquals(3, partsThatFit(wide, 200))
        assertEquals(2, partsThatFit(wide, 199))
        assertEquals("nothing is put in place of what doesn't fit", 1, partsThatFit(wide, 100))
        assertEquals("the first always stands", 1, partsThatFit(wide, 10))
        assertEquals(0, partsThatFit(emptyList(), 10))
    }
}
