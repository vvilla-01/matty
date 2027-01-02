package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import ceo.villa.matty.plugins.villanet.CAN_JOIN
import ceo.villa.matty.plugins.villanet.CAN_VOTE
import ceo.villa.matty.plugins.villanet.CropRect
import ceo.villa.matty.plugins.villanet.DRAFT_LIVE
import ceo.villa.matty.plugins.villanet.DRAFT_PUBLISHED
import ceo.villa.matty.plugins.villanet.DRAFT_READY
import ceo.villa.matty.plugins.villanet.RankWords
import ceo.villa.matty.plugins.villanet.VOICE_BYE
import ceo.villa.matty.plugins.villanet.BoardPhase
import ceo.villa.matty.plugins.villanet.VnSoundBoard
import ceo.villa.matty.plugins.villanet.VnSoundEmoji
import ceo.villa.matty.plugins.villanet.VnSoundLimits
import ceo.villa.matty.plugins.villanet.VnStreamChat
import ceo.villa.matty.plugins.villanet.Waits
import ceo.villa.matty.plugins.villanet.addTrouble
import ceo.villa.matty.plugins.villanet.boardPhase
import ceo.villa.matty.plugins.villanet.VnAppConnect
import ceo.villa.matty.plugins.villanet.VnAppFinish
import ceo.villa.matty.plugins.villanet.VnAwardsMine
import ceo.villa.matty.plugins.villanet.VnDraft
import ceo.villa.matty.plugins.villanet.VnDrafts
import ceo.villa.matty.plugins.villanet.VnDaysOff
import ceo.villa.matty.plugins.villanet.VnFreeTimes
import ceo.villa.matty.plugins.villanet.VnHours
import ceo.villa.matty.plugins.villanet.VnShift
import ceo.villa.matty.plugins.villanet.chatNews
import ceo.villa.matty.plugins.villanet.hoursBody
import ceo.villa.matty.plugins.villanet.VnLevelPerson
import ceo.villa.matty.plugins.villanet.VnMe
import ceo.villa.matty.plugins.villanet.meOffered
import ceo.villa.matty.plugins.villanet.VnLevels
import ceo.villa.matty.plugins.villanet.VnLook
import ceo.villa.matty.plugins.villanet.VnLooks
import ceo.villa.matty.plugins.villanet.VnLooksRef
import ceo.villa.matty.plugins.villanet.accessLine
import ceo.villa.matty.plugins.villanet.bannerCropOf
import ceo.villa.matty.plugins.villanet.chatBoardFoot
import ceo.villa.matty.plugins.villanet.linkOffered
import ceo.villa.matty.plugins.villanet.LookDraft
import ceo.villa.matty.plugins.villanet.draftOf
import ceo.villa.matty.plugins.villanet.previewLook
import ceo.villa.matty.plugins.villanet.lookColor
import ceo.villa.matty.plugins.villanet.lookPicturesOffered
import ceo.villa.matty.plugins.villanet.mayDo
import ceo.villa.matty.plugins.villanet.personLookOf
import ceo.villa.matty.plugins.villanet.personLooksOf
import ceo.villa.matty.plugins.villanet.linkedAccounts
import ceo.villa.matty.plugins.villanet.rankWords
import ceo.villa.matty.plugins.villanet.voiceByeOffered
import ceo.villa.matty.plugins.villanet.voiceTcpOn
import ceo.villa.matty.plugins.villanet.whipShown
import ceo.villa.matty.ui.home.RowColors
import ceo.villa.matty.ui.home.memberRowColors
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.session.AppNeed
import ceo.villa.matty.data.session.AppNeedKeeper
import ceo.villa.matty.data.session.minimumInRefusal
import ceo.villa.matty.plugins.PersonFacts
import ceo.villa.matty.plugins.UserActivity
import ceo.villa.matty.plugins.VoiceState
import ceo.villa.matty.plugins.villanet.BADGE_BIRTHDAY
import ceo.villa.matty.plugins.villanet.BADGE_LIVE
import ceo.villa.matty.plugins.villanet.BoardTab
import ceo.villa.matty.plugins.villanet.boardTabs
import ceo.villa.matty.plugins.villanet.CAN_AWARDS
import ceo.villa.matty.plugins.villanet.cardAwards
import ceo.villa.matty.plugins.villanet.VOICE_MUTED
import ceo.villa.matty.plugins.villanet.VOICE_OPEN
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetAwardLogic
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnAccounts
import ceo.villa.matty.plugins.villanet.VnBearerToken
import ceo.villa.matty.plugins.villanet.VnPublishKeyWord
import ceo.villa.matty.plugins.villanet.VnPublishKeys
import ceo.villa.matty.plugins.villanet.setUpOffered
import ceo.villa.matty.plugins.villanet.tokenMadeHere
import ceo.villa.matty.plugins.villanet.tokenReplaced
import ceo.villa.matty.plugins.villanet.VnAppChallenge
import ceo.villa.matty.plugins.villanet.VnAppWord
import ceo.villa.matty.plugins.villanet.VnAttestAnswer
import ceo.villa.matty.plugins.villanet.VnRelease
import ceo.villa.matty.plugins.villanet.VnBanners
import ceo.villa.matty.plugins.villanet.VnBoards
import ceo.villa.matty.plugins.villanet.VnCards
import ceo.villa.matty.plugins.villanet.VnClip
import ceo.villa.matty.plugins.villanet.VnClipCard
import ceo.villa.matty.plugins.villanet.cardExpired
import ceo.villa.matty.plugins.villanet.ladder
import ceo.villa.matty.plugins.villanet.topBadgeWords
import ceo.villa.matty.plugins.villanet.VnError
import ceo.villa.matty.plugins.villanet.VnPersonFacts
import ceo.villa.matty.plugins.villanet.VnPicturesWord
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.VnStream
import ceo.villa.matty.plugins.villanet.VnTakenStreams
import ceo.villa.matty.plugins.villanet.VnSeen
import ceo.villa.matty.plugins.villanet.VnTwitchWatch
import ceo.villa.matty.plugins.villanet.VnClipTicket
import ceo.villa.matty.plugins.villanet.lastSeenAnswer
import ceo.villa.matty.plugins.villanet.lastSeenOffered
import ceo.villa.matty.plugins.villanet.MedalRow
import ceo.villa.matty.plugins.villanet.medalRows
import ceo.villa.matty.plugins.villanet.ticketValue
import ceo.villa.matty.plugins.villanet.twitchPlayerAddress
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import ceo.villa.matty.plugins.villanet.VnVoiceSignal
import ceo.villa.matty.plugins.villanet.VILLANET_ID
import ceo.villa.matty.plugins.villanet.VoiceMessage
import ceo.villa.matty.plugins.villanet.pluginReleasePageOf
import ceo.villa.matty.plugins.villanet.VnUpdateStatus
import ceo.villa.matty.plugins.villanet.updateCardLines
import ceo.villa.matty.plugins.villanet.pluginUpdateOf
import ceo.villa.matty.plugins.villanet.voiceMessageOf
import ceo.villa.matty.plugins.villanet.voiceRoomsOf
import ceo.villa.matty.plugins.villanet.PRODUCT_NAME
import ceo.villa.matty.plugins.villanet.PUSH_SINCE
import ceo.villa.matty.plugins.villanet.VnPushState
import ceo.villa.matty.plugins.villanet.pushOffered
import ceo.villa.matty.plugins.villanet.webpPhotosTaken
import ceo.villa.matty.plugins.villanet.webpTaken
import ceo.villa.matty.push.Arrival
import ceo.villa.matty.push.PushPayload
import ceo.villa.matty.push.UnifiedPush
import ceo.villa.matty.plugins.villanet.nameOf
import ceo.villa.matty.plugins.villanet.olderThan
import ceo.villa.matty.plugins.villanet.personsOf
import ceo.villa.matty.plugins.villanet.steamGameOf
import ceo.villa.matty.plugins.villanet.stepName
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The Matty plugin's client contract, from the server's own mouth. The files under
 * src/test/resources/villanet are what the plugin really answers: its tests write them (its
 * contract/fixtures) from the handlers and structs that serve a real client, and
 * tools/sync-villanet-contract.sh copies them here. These tests decode them with the models the
 * app uses, so a field renamed, retyped or dropped on either side fails a test instead of a
 * screen; and, with the plugin's checkout beside Matty's, fail while the two copies differ.
 *
 * (me-linked.json, me-locked.json and me-whip.json are the plugin's `/me` as its web panel reads it. The app
 * reads only what [VnMe] names of it, and asks for it without the stream key.)
 */
class VillaNetContractTest {
    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/villanet/$name")) { "no fixture $name: run tools/sync-villanet-contract.sh" }.bufferedReader().use { it.readText() }

    @Test
    fun theCopiesAreInStepWithThePluginsOwn() {
        // The plugin's checkout: VILLANET_REPO, as tools/sync-villanet-contract.sh takes it, or else
        // the one beside Matty's.
        val named = System.getenv("VILLANET_REPO")?.takeIf { it.isNotBlank() }?.let { File(it, "contract") }
        val theirs = named?.takeIf { File(it, "fixtures").isDirectory } ?: generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "../Broadcast Box Plugin/contract").normalize() }.firstOrNull { File(it, "fixtures").isDirectory }
        assertTrue("VILLANET_REPO names no plugin checkout with contract fixtures", named == null || theirs == named)
        // Only where the plugin's checkout is named or beside Matty's (a developer's machine).
        assumeTrue("the plugin's checkout isn't beside Matty's", theirs != null)
        val files = File(theirs!!, "fixtures").listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name } + File(theirs, "contract.json")
        assertTrue("the plugin has no fixtures", files.size > 1)
        for (f in files) {
            assertEquals("${f.name} differs from the plugin's: run tools/sync-villanet-contract.sh, then make the tests pass", f.readText(), fixture(f.name))
        }
        val mine = File(javaClass.getResource("/villanet/contract.json")!!.toURI()).parentFile.list { _, n -> n.endsWith(".json") }!!.toSet()
        assertEquals("a file here that the plugin no longer writes", files.map { it.name }.toSet(), mine)
    }

    @Test
    fun thisAppIsWrittenForTheContractThePluginSpeaks() {
        val record = Json.parseToJsonElement(fixture("contract.json")).jsonObject
        assertEquals(VnAccess.CONTRACT, record.getValue("revision").jsonPrimitive.int)
        assertEquals("the plugin a reader out of step is asked for", VnAccess.SINCE, record.getValue("since").jsonPrimitive.content)
    }

    @Test
    fun accessSaysWhoYouAreToThePluginAndWhichPluginItIs() {
        val access = decoded("access.json", VnAccess.serializer())
        assertEquals("letIn", access.access)
        assertTrue(access.configured && access.canWatch)
        assertFalse(access.linked)
        assertEquals(VnAccess.CONTRACT, access.contract)
        assertTrue(access.version.isNotEmpty())
        // And what this server calls it: a server nobody named calls it Matty, and says so.
        assertEquals("Matty", access.name)
        assertEquals("Matty", nameOf(access))
    }

    @Test
    fun theNameIsTheServersAndMattyOnlyWhenItSaysNone() {
        assertEquals("Acme TV", nameOf(VnAccess(name = "Acme TV")))
        assertEquals("trimmed, as the server trims it", "Acme TV", nameOf(VnAccess(name = "  Acme TV ")))
        // Before the server has said, and when it says nothing (a link's answer doesn't): Matty.
        assertEquals(PRODUCT_NAME, nameOf(null))
        assertEquals(PRODUCT_NAME, nameOf(VnAccess()))
        assertEquals(PRODUCT_NAME, nameOf(VnAccess(name = "   ")))
        assertEquals("Matty", PRODUCT_NAME)
        // The model holds only what was sent: an answer without a name holds none.
        assertEquals("", decoded("unlink.json", VnAccess.serializer()).name)
    }

    @Test
    fun anUnlinkAnswersWithTheAccessLeft() {
        val left = decoded("unlink.json", VnAccess.serializer())
        assertEquals("letIn", left.access)
        assertTrue(left.configured)
        // Which plugin it is, and its name, aren't said again: the app keeps what /access told it.
        assertEquals(0, left.contract)
    }

    @Test
    fun accessSaysWhetherTheReleaseIsSignedAndWhatTheAppCheckFound() {
        val access = decoded("access.json", VnAccess.serializer())
        // What the plugin found of its own folder: the app looks for itself (GET /release).
        assertEquals("unsigned", access.release?.state)
        assertEquals(access.version, access.release?.version)
        // The check is on by default and has found nothing for this session yet.
        assertEquals(VnAppWord(check = "report", state = "none"), access.app)
        val verified = decoded("access-app-verified.json", VnAccess.serializer())
        assertEquals(VnAppWord(check = "require", state = "verified", versionCode = 28), verified.app)
    }

    @Test
    fun theReleaseAndTheAppCheckAnswerAsTheAppReadsThem() {
        val release = decoded("release-unsigned.json", VnRelease.serializer())
        assertEquals("unsigned", release.state)
        assertTrue("nothing to verify in an unsigned release", release.manifest.isEmpty() && release.rsa.isEmpty() && release.mldsa87.isEmpty())

        val challenge = decoded("app-challenge.json", VnAppChallenge.serializer())
        assertEquals("32 bytes, in base64", 32, java.util.Base64.getDecoder().decode(challenge.challenge).size)
        assertTrue(challenge.expires > 0)

        val yes = decoded("app-attest-verified.json", VnAttestAnswer.serializer())
        assertEquals("verified", yes.state)
        assertTrue(yes.versionCode > 0 && yes.expires > 0)
        val no = decoded("app-attest-unverified.json", VnAttestAnswer.serializer())
        assertEquals("unverified", no.state)
        assertTrue("the server says why, in its words", no.reason.isNotBlank())

        val refused = decoded("refusal-app-unverified.json", VnError.serializer())
        assertEquals(VillaNetApi.APP_UNVERIFIED, refused.code)
        assertTrue(refused.error.isNotBlank())
    }

    @Test
    fun accessSaysWhatThereIsToOfferAboutABearerToken() {
        val can = decoded("access-can-set-up.json", VnAccess.serializer())
        assertEquals("locked", can.access)
        assertEquals(VnPublishKeyWord(canMake = true), can.publishKey)
        assertTrue(setUpOffered(can))
        val made = decoded("access-set-up.json", VnAccess.serializer())
        assertEquals(VnPublishKeyWord(made = true), made.publishKey)
        assertTrue(tokenMadeHere(made) && !tokenReplaced(made))
        val replaced = decoded("access-token-replaced.json", VnAccess.serializer())
        assertEquals(VnPublishKeyWord(made = true, replaced = true), replaced.publishKey)
        assertTrue(tokenMadeHere(replaced) && tokenReplaced(replaced))
        // A server that makes none says nothing of it, and neither does the app.
        for (none in listOf("access.json", "access-everybody.json", "access-whip.json")) assertNull(none, decoded(none, VnAccess.serializer()).publishKey)
    }

    @Test
    fun settingUpStreamingAnswersAsALinkDoesAndTheTokenOnlyWhenAsked() {
        val set = decoded("publish-key-set-up.json", VnAccess.serializer())
        assertTrue(set.linked && set.configured)
        assertFalse("nor its stream key", set.toString().contains("dan-x4k2m"))
        assertTrue(decoded("publish-key-shown.json", VnBearerToken.serializer()).token.isNotBlank())
        val guest = decoded("refusal-publish-key-guest.json", VnError.serializer())
        assertEquals("guest", guest.code)
        assertEquals("Guests can’t set up streaming here.", guest.error)
    }

    @Test
    fun everybodysStreamsSayWhatCanBeDoneAboutThem() {
        val keys = decoded("admin-publish-keys.json", VnPublishKeys.serializer())
        assertTrue(keys.on)
        assertEquals("erin", keys.blocked.single().username)
        assertEquals(listOf("tv-gone", "tv-boss-two", "tv-allday", "tv-dan", "tv-dave"), keys.people.map { it.streamKey })
        assertEquals(listOf(true, true, false, true, false), keys.people.map { it.canTake })
        assertEquals("not with everybody's, as another one ends with it", listOf("bob", "dan"), keys.people.filter { it.takenWithAll }.map { it.username })
        assertEquals("tv-boss", keys.people[1].ends)
        assertEquals(listOf("dave"), keys.people.filter { it.canReset }.map { it.username })
        assertTrue(keys.people[2].why.startsWith("It is one of the 24/7 stream keys"))
        val taken = decoded("admin-publish-keys-taken.json", VnTakenStreams.serializer())
        assertEquals(1, taken.taken)
        assertEquals("bob", taken.failed.single().username)
        assertEquals("not_made", decoded("refusal-publish-key-reset.json", VnError.serializer()).code)
    }

    @Test
    fun theReadersOwnDocumentIsReadWithoutTheirStreamKey() {
        val linked = MattermostJson.decodeFromString(VnMe.serializer(), fixture("me-linked.json"))
        assertEquals(false, linked.alsoLetIn)
        assertTrue(linked.linkedLive)
        assertEquals(true, linked.clipsStreamer?.allowed)
        assertNull("no downloads switch while the server allows no downloads", linked.clipsStreamer?.downloads)
        assertFalse(linked.media!!.movies)
        // The fixture is the web panel's, key and all: nothing the app holds of it says the key.
        assertTrue(fixture("me-linked.json").contains("videokey-dave"))
        assertFalse(linked.toString().contains("videokey-dave"))
        assertNull(MattermostJson.decodeFromString(VnMe.serializer(), fixture("me-locked.json")).clipsStreamer)
        // Asked for without it, and only from a plugin that leaves it out.
        assertFalse(meOffered(null))
        assertFalse(meOffered(""))
        assertFalse(meOffered("4.10.9"))
        assertTrue(meOffered("4.11.0"))
        assertTrue(meOffered("5.0.0"))
    }

    @Test
    fun theDocumentWithoutTheKeySaysTheRestAllTheSame() {
        assertFalse(fixture("me-linked-no-key.json").contains("treamKey"))
        assertEquals(
            MattermostJson.decodeFromString(VnMe.serializer(), fixture("me-linked.json")),
            MattermostJson.decodeFromString(VnMe.serializer(), fixture("me-linked-no-key.json")),
        )
    }

    @Test
    fun connectingTwitchStartsAndEndsAsForTheOtherServices() {
        val start = decoded("twitch-app-connect.json", VnAppConnect.serializer())
        assertTrue(start.url.startsWith("https://id.twitch.tv/"))
        assertTrue(start.finishAt.endsWith("/api/v1/twitch/callback"))
        assertEquals(600, start.expiresIn)
        val done = MattermostJson.decodeFromString(VnAppFinish.serializer(), fixture("twitch-app-finish.json"))
        assertTrue(done.ok)
        assertEquals("Dave_TV", done.account?.shown)
    }

    @Test
    fun aDraftOfAClipIsReadWhole() {
        val draft = decoded("clip-draft.json", VnDraft.serializer())
        assertEquals(DRAFT_READY, draft.state)
        assertEquals(DRAFT_LIVE, draft.source)
        assertTrue(draft.expiresAt > draft.createdAt && draft.durationMs > 0)
        val drafts = decoded("clip-drafts.json", VnDrafts.serializer()).drafts
        assertEquals(listOf(DRAFT_READY, DRAFT_PUBLISHED), drafts.map { it.state })
        assertEquals("the clip made of a draft keeps its id", drafts[1].id, drafts[1].clipId)
        assertEquals("warming_up", decoded("refusal-clip-warming-up.json", VnError.serializer()).code)
        assertEquals("recording_failed", decoded("refusal-clip-recording-failed.json", VnError.serializer()).code)
    }

    @Test
    fun theSoundboardIsReadInVoiceAndOutOfIt() {
        val board = decoded("sounds.json", VnSoundBoard.serializer())
        assertEquals(listOf("Doorbell", "Sad trombone"), board.sounds?.map { it.name })
        assertEquals(listOf(true, false), board.sounds?.map { it.mine })
        assertEquals(VnSoundEmoji("custom", "trombone", id = "tromboneemoji0000000000000"), board.sounds?.get(1)?.emoji)
        assertEquals(BoardPhase.Ready, boardPhase(board, Waits(), 1))
        assertNull("they may add one", addTrouble(board, "Matty"))
        // What the app assumes until the server says is what the server says.
        assertEquals(VnSoundLimits(total = 120, left = 15), board.limits)
        assertEquals("the server's clock", 1_790_000_000_000, board.now)
        val out = decoded("sounds-not-in-voice.json", VnSoundBoard.serializer())
        assertNull("no list for somebody who isn't there", out.sounds)
        assertNull(out.limits)
        assertEquals(BoardPhase.Off("not_in_voice"), boardPhase(out, Waits(), 1))
        assertEquals("Join a voice channel to add sounds.", addTrouble(out, "Matty"))
    }

    @Test
    fun theReadersAwardsAndTheirChoiceAreRead() {
        val mine = decoded("awards-mine.json", VnAwardsMine.serializer())
        assertEquals(listOf("past", "alltime"), mine.show)
        assertTrue(mine.held.isNotEmpty() && mine.held.all { it.label.isNotBlank() && it.short.isNotBlank() })
        assertTrue("what is shown is held", mine.held.map { it.id }.containsAll(mine.show!!))
        assertNull("Automatic", decoded("awards-mine-automatic.json", VnAwardsMine.serializer()).show)
    }

    @Test
    fun aRefusedSettingsChangeSaysWhatToConfirm() {
        val refusal = decoded("refusal-settings-confirm.json", VnError.serializer())
        assertEquals("confirm", refusal.code)
        assertTrue(refusal.warnings.isNotEmpty() && refusal.warnings.all { it.isNotBlank() })
    }

    @Test
    fun aRefusalIsASentenceAndACode() {
        val refusal = decoded("refusal-locked.json", VnError.serializer())
        assertEquals("locked", refusal.code)
        assertTrue(refusal.error.isNotBlank())
        assertEquals("not about time: no wait is said", 0, refusal.retryAfterMs)
    }

    @Test
    fun everyRefusalIsThatOneBody() {
        // From three different routes (the gate, playback, a clip), and one that is about time.
        // The sentence is the server's, which is the only wording there is: the app shows it.
        val notLive = decoded("refusal-not-live.json", VnError.serializer())
        assertEquals("not_live", notLive.code)
        assertTrue(notLive.error.isNotBlank())

        val gone = decoded("refusal-clip-gone.json", VnError.serializer())
        assertEquals(VillaNetApi.CLIP_GONE, gone.code)
        assertTrue(gone.error.isNotBlank())

        val wait = decoded("refusal-rate-limited.json", VnError.serializer())
        assertEquals("rate_limited", wait.code)
        assertTrue("how long until asking again can work", wait.retryAfterMs > 0)
        // The sentence a refused link shows is this one, as sent: the app keeps no copy of it.
        assertEquals(wait.error, VillaNetApi.lockCopy(wait.error, "Acme TV"))
        assertEquals("only for no sentence at all", VillaNetApi.notAnswering("Acme TV"), VillaNetApi.lockCopy(null, "Acme TV"))
        assertEquals(VillaNetApi.notAnswering("Acme TV"), VillaNetApi.lockCopy("  ", "Acme TV"))
        assertEquals("Acme TV is not answering. Try again in a moment.", VillaNetApi.notAnswering("Acme TV"))
    }

    @Test
    fun aPlanSaysWhetherThereIsRoom() {
        val plan = decoded("snapshot.json", VnSnapshot.serializer()).schedule.single()
        assertEquals("Arma co-op", plan.title)
        assertEquals(listOf("u-bob"), plan.joined.orEmpty().map { it.userId })
        // Said by the server, which counts the places taken; the app never counts the names.
        assertFalse(plan.full)
    }

    @Test
    fun theReadersHoursAreReadAndSentBackWhole() {
        val hours = decoded("hours.json", VnHours.serializer())
        assertTrue(hours.set)
        assertEquals("America/Chicago", hours.zone)
        assertEquals(listOf(VnShift(listOf(1, 2, 3, 4, 5), "09:00", "17:00"), VnShift(listOf(6), "22:00", "06:00")), hours.shifts)
        assertEquals(listOf(VnDaysOff("2026-10-12", "2026-10-14"), VnDaysOff("2026-12-24", "2027-01-02", away = true), VnDaysOff("2027-02-12", "2027-02-21", zone = "Asia/Tokyo")), hours.off)
        // A save is the same document without what only the server says.
        val sent = Json.parseToJsonElement(fixture("hours.json")).jsonObject.filterKeys { it != "set" && it != "savedAt" }
        assertEquals(JsonObject(sent), hoursBody(hours))

        val none = decoded("hours-none.json", VnHours.serializer())
        assertFalse("not the same as free all day", none.set)
        assertTrue(none.zone.isEmpty() && none.shifts.isEmpty() && none.off.isEmpty())

        // The app says as much before the server has to, in the contract's own words for a client ([NEEDS_DAYS]).
        assertEquals("Choose at least one day of the week for each of your times.", decoded("refusal-hours-days.json", VnError.serializer()).error)
    }

    @Test
    fun theFreeTimesAreReadWhole() {
        // A server that has them says so in every snapshot, also before anybody added any.
        listOf("snapshot.json", "snapshot-quiet.json", "snapshot-levels.json").forEach { assertTrue(it, decoded(it, VnSnapshot.serializer()).freeTimes?.version.orEmpty().isNotEmpty()) }
        val free = decoded("free-times.json", VnFreeTimes.serializer())
        assertEquals(listOf("Bob", "Carol", "Dave"), free.people.map { it.who })
        assertEquals("two weeks", 14, free.days.size)
        assertTrue("the pick is one of the days that have a time", free.days.any { it.date == free.pick && it.best != null })
        val asked = checkNotNull(free.asked)
        assertEquals(listOf("uid-bob", "uid-carol"), asked.out)
        assertTrue("a better one suits more people", checkNotNull(asked.better).out.size < asked.out.size)
        // Who is away is always among those who are out.
        free.days.mapNotNull { it.best }.forEach { assertTrue(it.out.containsAll(it.holiday)) }
        assertEquals(listOf("uid-carol"), free.days.last().best?.holiday)
    }

    @Test
    fun theChatOfAStreamAndWhatIsToldOfIt() {
        val chat = decoded("stream-chat.json", VnStreamChat.serializer())
        assertEquals(listOf("Erin", "Dave"), chat.posts.map { it.who })
        assertEquals("as any message is drawn", listOf("tada"), chat.posts.first().post.metadata.reactions.orEmpty().map { it.emojiName })
        assertFalse(chat.moderate)
        val event = Json.parseToJsonElement(fixture("event-stream-chat.json")).jsonObject
        assertEquals(setOf("handle", "room", "post"), event.keys)
        val news = checkNotNull(chatNews(event))
        assertEquals(listOf(chat.handle, chat.room), listOf(news.handle, news.room))
        assertEquals("the same message, told and read", chat.posts.first(), news.post)

        // A 24/7 channel's whose messages go one by one says how long each stays.
        assertEquals(0L to 86_400_000L, chat.lasts to decoded("stream-chat-lasts.json", VnStreamChat.serializer()).lasts)

        // Said by the stream, and to its streamer by their own document: only where the server has chats.
        assertTrue(decoded("snapshot.json", VnSnapshot.serializer()).streams.any { it.chat })
        assertFalse(decoded("snapshot-quiet.json", VnSnapshot.serializer()).streams.any { it.chat })
        assertEquals(true, MattermostJson.decodeFromString(VnMe.serializer(), fixture("me-stream-chat.json")).streamChat?.on)
        assertNull(MattermostJson.decodeFromString(VnMe.serializer(), fixture("me-linked.json")).streamChat)
        assertEquals("not_watching", decoded("refusal-not-watching.json", VnError.serializer()).code)
    }

    @Test
    fun aClipAndItsCard() {
        val clip = decoded("clip.json", VnClip.serializer())
        assertEquals("00000000000000a1", clip.id)
        assertTrue(clip.expiresAt > clip.createdAt)
        assertTrue(clip.canVote && clip.canShare && clip.voted)

        val cards = decoded("clip-cards.json", VnCards.serializer()).cards
        val card = cards.getValue(clip.id)!!
        assertEquals(clip.title, card.title)
        assertEquals("when it goes, as the clip itself says", clip.expiresAt, card.expiresAt)
        assertEquals(clip.upvotes, card.upvotes)
        // A clip that has gone is there, as nothing: asked about, and answered.
        assertTrue(cards.containsKey("00000000000000b2"))
        assertEquals(null, cards["00000000000000b2"])
    }

    /** From 4.7.0, with Keep the 3 most upvoted clips on: a kept clip says its place and never goes by age. */
    @Test
    fun aClipKeptAmongTheTopThreeAndItsCard() {
        val clip = decoded("clip-top.json", VnClip.serializer())
        assertEquals(1, clip.top)
        assertEquals("a kept clip does not go by age", 0L, clip.expiresAt)
        assertEquals("Top 1", topBadgeWords(clip.top))
        assertFalse(cardExpired(VnClipCard(id = clip.id, expiresAt = clip.expiresAt), Long.MAX_VALUE))

        val card = decoded("clip-top-cards.json", VnCards.serializer()).cards.getValue(clip.id)!!
        assertEquals("its card carries the same place", clip.top, card.top)
        assertEquals(0L, card.expiresAt)
        assertFalse("never expired by the clock", cardExpired(card, Long.MAX_VALUE))

        // Written with the setting off, a clip carries no place and a time to go.
        val plain = decoded("clip.json", VnClip.serializer())
        assertEquals(0, plain.top)
        assertNull(topBadgeWords(plain.top))
        assertEquals(0, decoded("clip-cards.json", VnCards.serializer()).cards.getValue(plain.id)!!.top)
    }

    @Test
    fun theSnapshotCarriesItsPeople() {
        val s = decoded("snapshot.json", VnSnapshot.serializer())
        assertTrue(s.configured)
        assertTrue(s.streams.isNotEmpty())
        assertTrue("when to read the boards again, and nothing of the boards themselves", s.boards?.version.orEmpty().isNotEmpty())
        assertEquals(true, s.voice?.connected)

        // The index, as sent: Dave on the air, in voice on two devices (one open: open), wearing the live badge;
        // Bob muted in voice, wearing the birthday cake, and not live (the card is paused).
        val dave = s.people.getValue("u-dave")
        assertEquals(VnPersonFacts(live = dave.live, voice = VOICE_OPEN, badge = BADGE_LIVE, awards = dave.awards), dave)
        assertTrue("the handle is a card in the snapshot", s.streams.any { it.handle == dave.live && it.userId == "u-dave" })
        val bob = s.people.getValue("u-bob")
        assertEquals(VnPersonFacts(voice = VOICE_MUTED, badge = BADGE_BIRTHDAY, awards = bob.awards), bob)
        // The awards beside his name, at most four, each said in words of the server's.
        assertEquals(listOf("alltime" to 2, "month" to 1, "snooper" to 0, "clipper" to 0), bob.awards.map { it.kind to it.rank })
        assertTrue(bob.awards.all { it.id.isNotEmpty() && it.label.isNotBlank() })

        // And what the rest of the app is told about them. The cake is Bob's to show; only the
        // live badge is "not their own words".
        val persons = personsOf(s, null, canWatch = false)
        assertEquals(PersonFacts(live = true, voice = VoiceState.Open, holdsStatus = true, awards = VillaNetAwardLogic.beside(dave.awards)), persons["u-dave"])
        // Bob is deafened in the voice roster: the index still says "muted", the roster says more.
        assertEquals(PersonFacts(voice = VoiceState.Deafened, awards = VillaNetAwardLogic.beside(bob.awards)), persons["u-bob"])
        // The awards are for everybody to see (nobody may watch here): each one sent has a picture, and the server's order and words.
        assertEquals(bob.awards.map { it.label }, persons.getValue("u-bob").awards.map { it.says })
        assertEquals(dave.awards.map { it.label }, persons.getValue("u-dave").awards.map { it.says })
        // And on a card, a stream nobody is linked to included.
        assertTrue(s.streams.filter { it.awards.isNotEmpty() }.let { cards -> cards.any { it.userId.isEmpty() } && cards.all { cardAwards(it).size == it.awards.size } })
        assertEquals("everybody in the index, and nobody else", s.people.keys, persons.keys)
    }

    @Test
    fun whoIsLiveIsOnlyEverWhatTheServerSays() {
        // Cards and a voice roster with no index beside them say nothing about anybody: the rule
        // for who is live is the server's alone, and the app holds no second copy of it to drift.
        val cardsOnly = VnSnapshot(streams = listOf(VnStream(handle = "h", userId = "u-dave")))
        assertTrue(personsOf(cardsOnly, null, canWatch = true).isEmpty())
        assertTrue(personsOf(null, null, canWatch = true).isEmpty())
    }

    @Test
    fun theStreamsEventIsTheSnapshotAndItsTag() {
        val event = Json.parseToJsonElement(fixture("event-streams.json")).jsonObject
        assertEquals(setOf("payload", "tag"), event.keys)
        val payload = event.getValue("payload").jsonPrimitive.content
        val pushed = MattermostJson.decodeFromString(VnSnapshot.serializer(), payload)
        assertEquals("h1", pushed.streams.single().handle)
        assertEquals(VnPersonFacts(live = "h1"), pushed.people["u-dave"])
        // Bare here; GET /streams sends the same tag quoted, as its ETag.
        assertTrue(Regex("^[0-9a-f]{16}$").matches(event.getValue("tag").jsonPrimitive.content))
        holdsNoSurprises("event-streams.json", Json.parseToJsonElement(payload), pushed, VnSnapshot.serializer())
    }

    @Test
    fun aQuietServerSaysLittleAndTheAppAssumesNothing() {
        // Every optional feature off: whatever the server leaves out, the app must take to be
        // off, empty or nobody (checked field by field in holdsNoSurprises).
        val s = decoded("snapshot-quiet.json", VnSnapshot.serializer())
        assertFalse(s.livePreviews || s.twitchOn || s.twitchEmbed)
        assertTrue(s.voice == null)
        assertEquals("one person on the air, and it is said", 1, s.people.count { it.value.live.isNotEmpty() })

        // And the boards of the same server: the airtime boards are all there is.
        val b = decoded("boards-quiet.json", VnBoards.serializer())
        assertFalse(b.fansOn)
        assertTrue(b.fans.isEmpty())
        assertTrue(b.allTime.isNotEmpty())
        assertNull(VillaNetAwardLogic.biggestFan(b, "u-dave"))
    }

    @Test
    fun theBoardsCarryEverybodysRecordDecided() {
        val s = decoded("snapshot.json", VnSnapshot.serializer())
        val b = decoded("boards.json", VnBoards.serializer())
        // Published together: a snapshot's word for the boards is the version of those boards.
        assertEquals(s.boards?.version, b.version)
        assertTrue(b.allTime.isNotEmpty() && b.month.isNotEmpty() && b.monthLabel.isNotEmpty())

        // Bob holds one of everything a profile can show. The rows, their order and their titles
        // are the server's; the app gives each a tile with its figures and nothing more.
        val tiles = VillaNetAwardLogic.tilesFor(b, "u-bob")
        assertEquals(
            listOf("Runner-up", "Champion", "Top Snooper", "Best Clipper", "Biggest fan of Dave", "On the podium 1 month", "Added free times", "Connected Steam", "Connected Twitch", "Official Matty for Android", "Monthly champion", "Monthly runner-up"),
            tiles.map { it.title },
        )
        assertEquals(
            listOf("All time · 1h", "${b.monthLabel} · 10m", "All time · 25h watching others", "All time · 12 upvotes on 3 clips", "25 hours watching", "Achievement", "Achievement", "Achievement", "Achievement", "Achievement"),
            tiles.take(10).map { it.detail },
        )
        assertEquals(List(12) { 1 }, tiles.map { it.count })
        // And who is whose biggest fan, the other way round, from the list.
        assertEquals("Bob Turner", VillaNetAwardLogic.biggestFan(b, "u-dave")?.fan)
        assertTrue(VillaNetAwardLogic.tilesFor(b, "u-nobody").isEmpty())
    }

    @Test
    fun theBannersSayWhoHasOneAndWhichPicture() {
        val s = decoded("snapshot.json", VnSnapshot.serializer())
        val b = decoded("banners.json", VnBanners.serializer())
        // Published together: the snapshot's word for the banners is the version of that list.
        assertEquals(s.banners?.version, b.version)
        assertEquals(3, b.people.size)
        for ((id, banner) in b.people) {
            assertTrue("$id: a picture's version is a fingerprint", Regex("^[0-9a-f]{12,16}$").matches(banner.v))
            assertTrue("$id: ${banner.type}", banner.type in setOf("image/jpeg", "image/png", "image/webp", "image/gif"))
        }
        // VillaNET 3.8.0: Alice's banner shows the middle third of its square picture, across
        // its whole width; Bob's and Dave's have no crop, and show their middle.
        assertEquals(ceo.villa.matty.plugins.villanet.CropRect(0.0, 0.3333, 1.0, 0.3333), ceo.villa.matty.plugins.villanet.bannerCropOf(b.people.getValue("alicebanner000000000000000").crop))
        assertNull(ceo.villa.matty.plugins.villanet.bannerCropOf(b.people.getValue("bobbanner00000000000000000").crop))
        assertNull(ceo.villa.matty.plugins.villanet.bannerCropOf(b.people.getValue("davebanner0000000000000000").crop))
        // A quiet server still says the word (of nobody's banners), and so does every push.
        assertTrue(decoded("snapshot-quiet.json", VnSnapshot.serializer()).banners?.version.orEmpty().isNotEmpty())
        val payload = Json.parseToJsonElement(fixture("event-streams.json")).jsonObject.getValue("payload").jsonPrimitive.content
        assertTrue(MattermostJson.decodeFromString(VnSnapshot.serializer(), payload).banners?.version.orEmpty().isNotEmpty())
    }

    @Test
    fun theSnapshotSaysWhatPicturesTheServerTakesAndWhetherItTriesAvif() {
        val s = decoded("snapshot.json", VnSnapshot.serializer())
        assertEquals(listOf("image/webp"), s.pictures!!.types)
        assertEquals(listOf("image/webp"), s.pictures.photos)
        assertTrue(s.pictures.avif)
        assertTrue(webpTaken(s))
        assertTrue(webpPhotosTaken(s))
        // While the admin's test is off it says nothing of AVIF; what it takes it says always, pushed too.
        for (name in listOf("snapshot-quiet.json", "snapshot-levels.json")) {
            val quiet = decoded(name, VnSnapshot.serializer())
            assertTrue(name, webpTaken(quiet))
            assertFalse(name, quiet.pictures!!.avif)
            assertFalse("$name: it can't put previews right", webpPhotosTaken(quiet))
        }
        val payload = Json.parseToJsonElement(fixture("event-streams.json")).jsonObject.getValue("payload").jsonPrimitive.content
        assertTrue(webpTaken(MattermostJson.decodeFromString(VnSnapshot.serializer(), payload)))
    }

    @Test
    fun accountsSayWhoIsPlayingWhat() {
        val a = decoded("accounts.json", VnAccounts.serializer())
        assertTrue(a.steam.on && a.steam.fresh)
        assertEquals("ELDEN RING", steamGameOf(a, "acdave00000000000000000000"))
        // A private profile reads as offline, with no game.
        assertEquals(null, steamGameOf(a, "acerin00000000000000000000"))
        assertEquals("offline", a.people.getValue("acerin00000000000000000000").steam?.state)

        // Who connected what, for the icons beside their @username: Bob nothing but Twitch.
        assertEquals(listOf("Dave", "Dave_TV", "Steve_Hytale"), linkedAccounts(a, "acdave00000000000000000000").map { it.name })
        assertEquals("https://www.twitch.tv/bob_tv", linkedAccounts(a, "acbobk00000000000000000000").single().url)

        // What each is doing is the server's line, printed: Dave's stream is of the very game
        // Steam has him in, Boss is in a game with nothing on the air, and Bob, connected to
        // Twitch alone, is there for what their own stream says. Erin, in no game, is live with a movie
        // tagged in What's on?: that is what she is streaming (the server's line since 3.6.1), and
        // it comes from the panel, by whatever name this server gives it.
        fun doing(kind: UserActivity.Kind, title: String, source: String) = PersonFacts(activity = UserActivity(kind, title, source))
        assertEquals(
            mapOf(
                "acdave00000000000000000000" to doing(UserActivity.Kind.Streaming, "ELDEN RING", "Steam"),
                "acboss00000000000000000000" to doing(UserActivity.Kind.Playing, "Factorio", "Steam"),
                "acbobk00000000000000000000" to doing(UserActivity.Kind.Streaming, "Hades", "Twitch"),
                "acerin00000000000000000000" to doing(UserActivity.Kind.Streaming, "Quantum of Solace", "Acme TV"),
            ),
            personsOf(null, a, canWatch = true, name = "Acme TV"),
        )
        // Only for a reader who may watch: a locked one is shown nothing of what anybody is doing.
        assertTrue(personsOf(null, a, canWatch = false).isEmpty())
    }

    @Test
    fun accessSaysWhetherThisServerTakesPushRegistrations() {
        // Off: a sentence to show, and no key.
        val off = decoded("access.json", VnAccess.serializer()).push!!
        assertFalse(off.on)
        assertEquals("off", off.state)
        assertTrue(off.reason.isNotBlank())
        assertEquals("", off.key)
        assertFalse(decoded("access-app-verified.json", VnAccess.serializer()).push!!.on)
        // On: the key the distributor is given as `vapid`, and the server as `key`.
        val on = decoded("access-push-on.json", VnAccess.serializer()).push!!
        assertTrue(on.on)
        assertTrue("an uncompressed P-256 point, as REGISTER carries it", UnifiedPush.isVapid(on.key))
        assertEquals("", on.reason)
        // A plugin before 4.1.0 says nothing, and nothing is assumed.
        assertNull(decoded("unlink.json", VnAccess.serializer()).push)
        assertTrue(pushOffered("4.1.0") && pushOffered("4.2.0") && pushOffered("5.0.0"))
        assertFalse(pushOffered(VnAccess.SINCE))
        assertFalse(pushOffered(""))
        assertFalse(pushOffered(null))
        assertEquals("4.1.0", PUSH_SINCE)
    }

    @Test
    fun theMePushRoutesAnswerWithHowTheRegistrationStands() {
        val pending = decoded("push-pending.json", VnPushState.serializer())
        assertEquals("pending", pending.state)
        assertEquals("push.example.net", pending.host)
        assertTrue(pending.since > 0)
        assertEquals("confirmed", decoded("push-confirmed.json", VnPushState.serializer()).state)
        assertEquals("a test is asked of a confirmed registration", "confirmed", decoded("push-test.json", VnPushState.serializer()).state)
        assertEquals("confirmed", decoded("push-state-confirmed.json", VnPushState.serializer()).state)
        assertEquals(VnPushState(state = "none"), decoded("push-state-none.json", VnPushState.serializer()))
        assertEquals(VnPushState(state = "refresh"), decoded("push-state-refresh.json", VnPushState.serializer()))
        val refused = decoded("push-state-refused.json", VnPushState.serializer())
        assertEquals("refused" to 403, refused.state to refused.status)
        assertEquals("push.example.net", refused.host)
        val failing = decoded("push-state-failing.json", VnPushState.serializer())
        assertEquals("failing" to "unreachable", failing.state to failing.kind)

        // Each refusal is the one body, with the code the app acts on.
        val off = decoded("refusal-push-off.json", VnError.serializer())
        assertEquals(VillaNetApi.PUSH_UNAVAILABLE, off.code)
        assertEquals("the same sentence /access gives", decoded("access.json", VnAccess.serializer()).push!!.reason, off.error)
        assertEquals(VillaNetApi.PUSH_KEY, decoded("refusal-push-key.json", VnError.serializer()).code)
        assertEquals(VillaNetApi.PUSH_CONFLICT, decoded("refusal-push-conflict.json", VnError.serializer()).code)
    }

    @Test
    fun everyPushPlaintextIsReadAsTheAppReadsIt() {
        fun parsed(name: String) = checkNotNull(PushPayload.parse(fixture(name).toByteArray())) { "$name does not parse" }
        val message = parsed("push-payload-message.json") as PushPayload.Message
        assertEquals(
            PushPayload.Message(
                user = "uid-dave", post = "post-1", channel = "chan-1", root = "root-1", team = "team-1", sender = "uid-bob",
                senderName = "bob", channelName = "Town Square", channelType = "O", text = "bob: lunch?", crt = true,
                idLoaded = false, fromWebhook = false, at = 1791230401000,
            ),
            message,
        )
        // Mattermost's own lead comes off the text when the sender is named beside it.
        val note = ceo.villa.matty.service.PushNotes.note("s1", "https://chat.example.test", "uid-dave", message, silent = false)
        assertEquals("lunch?", note.text)
        assertEquals("a reply in a collapsed thread is the thread's", "root-1", note.conversation)

        val idLoaded = parsed("push-payload-message-id-loaded.json") as PushPayload.Message
        assertTrue(idLoaded.idLoaded)
        assertEquals("in id-loaded mode the sender is not named", "", idLoaded.sender)

        assertEquals(PushPayload.Clear("uid-dave", "chan-1", "root-1", true, 1791230401000), parsed("push-payload-clear.json"))
        val hello = parsed("push-payload-hello.json") as PushPayload.Hello
        assertEquals("AAAAAAAAAAAAAAAAAAAAAA", hello.nonce)
        assertEquals(PushPayload.Test("uid-dave", 1791230401000), parsed("push-payload-test.json"))
        assertEquals(PushPayload.Ended("uid-dave", 1791230401000), parsed("push-payload-ended.json"))

        // `at` is Unix milliseconds: a second later, every one of them is fresh.
        val now = 1791230402000
        assertEquals(Arrival.Show(message, silent = false), Arrival.of(message, "uid-dave", now))
        assertEquals(Arrival.Confirm(hello.nonce), Arrival.of(hello, "uid-dave", now))
        assertEquals(Arrival.Tested, Arrival.of(parsed("push-payload-test.json"), "uid-dave", now))
        assertEquals(Arrival.Ended, Arrival.of(parsed("push-payload-ended.json"), "uid-dave", now))
        assertEquals("another account's push", Arrival.Drop, Arrival.of(message, "uid-bob", now))
    }

    @Test
    fun anOlderPluginIsToldFromThisOne() {
        assertTrue(olderThan("3.4.0", VnAccess.SINCE))
        // The pair before this one: contract 3, when the plugin was VillaNET under another id.
        assertTrue(olderThan("3.8.0", VnAccess.SINCE))
        assertTrue(olderThan("3.2.1", VnAccess.SINCE))
        assertFalse(olderThan(VnAccess.SINCE, VnAccess.SINCE))
        assertFalse(olderThan("3.10.0", "3.5.0"))
        assertFalse(olderThan("4.0", "3.5.0"))
        assertFalse(olderThan("3.5.0-rc1", "3.5.0"))
        // A version that can't be read isn't vouched for.
        assertTrue(olderThan("", VnAccess.SINCE))
        assertTrue(olderThan("latest", VnAccess.SINCE))
    }

    @Test
    fun accessSaysTheOldestMattyTheServerTakes() {
        val a = decoded("access-app-minimum.json", VnAccess.serializer())
        assertEquals("0.1.32", a.app?.minimum)
        // An older Matty is closed by it, with the minimum it names; this one is not.
        val older = AppNeedKeeper(null, "0.1.31")
        older.answered(older.asking(), a.app?.minimum, VILLANET_ID)
        assertEquals(AppNeed("0.1.32", "0.1.31", VILLANET_ID), older.need.value)
        val same = AppNeedKeeper(null, "0.1.32")
        same.answered(same.asking(), a.app?.minimum, VILLANET_ID)
        assertNull(same.need.value)
        // Without a minimum set, the key is not there.
        assertEquals("", decoded("access.json", VnAccess.serializer()).app?.minimum)
    }

    @Test
    fun aMattyOlderThanTheMinimumIsRefusedWithTheMinimumInTheSentence() {
        val refused = decoded("refusal-app-outdated.json", VnError.serializer())
        assertEquals(VillaNetApi.APP_OUTDATED, refused.code)
        // The app reads the minimum from the sentence: "needs Matty <minimum> or newer".
        assertEquals("0.1.32", minimumInRefusal(refused.error))
        val k = AppNeedKeeper(null, "0.1.31")
        k.refused(refused.error, VILLANET_ID)
        assertEquals(AppNeed("0.1.32", "0.1.31", VILLANET_ID), k.need.value)
    }

    @Test
    fun accessTellsASystemAdminOfANewerPluginAndWhetherItCanBeInstalled() {
        val a = decoded("access-update.json", VnAccess.serializer())
        val update = a.update!!
        assertEquals("4.99.0", update.version)
        assertEquals(pluginReleasePageOf("4.99.0"), update.url)
        assertTrue(update.install)
        // Install needs a signed release of the plugin.
        assertEquals("signed", a.release?.state)
        // The line the app draws for it: the page the app builds, and Install.
        val offer = pluginUpdateOf(update, "4.9.0", admin = true)!!
        assertEquals("4.99.0", offer.version)
        assertEquals(pluginReleasePageOf("4.99.0"), offer.link)
        assertTrue(offer.install)
        assertNull("nothing for a person who is not a system admin", pluginUpdateOf(update, "4.9.0", admin = false))
        assertNull("nor on an answer without it", decoded("access.json", VnAccess.serializer()).update)
    }

    /** The plugin's settings and how it stands, for system admins (from 4.10.0, 4.1.0 and 4.3.0). */
    @Test
    fun aSystemAdminsPagesAreReadWhole() {
        val form = checkNotNull(ceo.villa.matty.plugins.villanet.settingsReadOf(decoded("admin-settings-form.json", ceo.villa.matty.plugins.villanet.VnSettingsForm.serializer())))
        assertEquals("nothing the server describes is left out", 9, form.sections.sumOf { it.fields.size })
        assertTrue(form.field("BasicAuthPassword")!!.saved)
        val tested = decoded("admin-ntfy-test.json", ceo.villa.matty.plugins.villanet.VnSettingsTested.serializer())
        assertTrue(tested.done.isNotBlank() && tested.failed.isNotBlank())
        val push = decoded("admin-push.json", ceo.villa.matty.plugins.villanet.VnAdminPush.serializer())
        assertEquals("1 phone of 1 person: 1 working", ceo.villa.matty.plugins.villanet.pushHead(push))
        val voice = decoded("admin-voice.json", ceo.villa.matty.plugins.villanet.VnAdminVoice.serializer())
        assertTrue(voice.on && voice.open && voice.connected)
        assertEquals("mumble.example.com", voice.certificate?.name)
        assertEquals("Phones reach this server on UDP port 8445, at 203.0.113.7.", ceo.villa.matty.plugins.villanet.voiceLines(voice, voice.refusedAt).first().text)
    }

    /** `GET /admin/update`, which the Admin page's Matty Plugin card reads as the System Console's card does. */
    @Test
    fun theUpdateStatusIsReadAsTheAdminPageShowsIt() {
        val v = decoded("admin-update.json", VnUpdateStatus.serializer())
        assertTrue(v.enabled)
        assertEquals("4.9.0", v.running)
        assertEquals("4.99.0", v.latest)
        assertTrue(v.newer)
        assertEquals(pluginReleasePageOf("4.99.0"), v.url)
        assertEquals(true, v.install?.ready)
        assertEquals(2, v.inVoice)
        val lines = updateCardLines(v) { "then" }
        assertEquals("This server runs Matty Plugin 4.9.0.", lines.first().text)
        assertEquals(pluginReleasePageOf("4.99.0"), lines[1].link)
        assertEquals("then: GitHub could not be reached for the bundle.", lines.last().text)
    }

    @Test
    fun accessSaysWhenTheServerAnswersWhenSomebodyWasLastOn() {
        val on = decoded("access-last-seen.json", VnAccess.serializer())
        assertTrue(on.lastSeen)
        assertTrue("asked of a 4.6.0 plugin saying so", lastSeenOffered(on.copy(version = "4.6.0")))
        assertFalse("never of an older one, whatever it says", lastSeenOffered(on.copy(version = "4.5.0")))
        // While the setting is off the field is not sent at all: nothing is asked.
        val off = decoded("access.json", VnAccess.serializer())
        assertFalse(off.lastSeen)
        assertFalse(lastSeenOffered(off.copy(version = "4.6.0")))
    }

    @Test
    fun accessSaysWhetherTheServerKeepsCopiesOfPictures() {
        val on = decoded("access-pictures.json", VnAccess.serializer())
        assertEquals(VnPicturesWord(listOf("giphy.com")), on.pictures)
        // While the setting is off, and before 4.12.0, the word is not sent at all: no copy is asked for.
        assertNull(decoded("access.json", VnAccess.serializer()).pictures)
    }

    @Test
    fun accessSaysWhetherTheServerAsksGiphy() {
        assertTrue(decoded("access-gif-search.json", VnAccess.serializer()).gifSearch)
        // Switched off, and before 4.14.0, it says nothing of it: the picker asks Giphy from here.
        assertFalse(decoded("access.json", VnAccess.serializer()).gifSearch)
        assertEquals("rate_limited", decoded("refusal-gifs-limited.json", VnError.serializer()).code)
        assertEquals("unreachable", decoded("refusal-gifs-unreachable.json", VnError.serializer()).code)
    }

    @Test
    fun peopleSeenAnswersWithTheIdAndATime() = runBlocking {
        val seen = decoded("people-seen.json", VnSeen.serializer())
        assertEquals("seenalice00000000000000001", seen.id)
        assertEquals("in ms, to the minute", 0L, seen.seen % 60_000)
        assertTrue(seen.seen > 0)
        val access = decoded("access-last-seen.json", VnAccess.serializer()).copy(version = "4.6.0")
        // The profile takes the time only when the answer is about the person it asked about.
        assertEquals(seen.seen, lastSeenAnswer(access, seen.id) { seen })
        assertNull(lastSeenAnswer(access, "seenbob0000000000000000002") { seen })
    }

    @Test
    fun twitchWatchAnswersWithThePlayersPathAndItsParent() {
        val answer = decoded("twitch-watch.json", VnTwitchWatch.serializer())
        assertTrue("a path from the plugin root", answer.url.startsWith("/plugins/$VILLANET_ID/api/v1/twitch/player?t="))
        assertEquals("chat.example.com", answer.parent)
        // Appended to the app's own plugin base, a subpath kept, with only the ticket taken from it.
        val base = "https://chat.example.com/team/plugins/$VILLANET_ID".toHttpUrl()
        val page = twitchPlayerAddress(base, answer)!!
        assertEquals("/team/plugins/$VILLANET_ID/api/v1/twitch/player", page.encodedPath)
        assertEquals(answer.url.substringAfter("?t="), page.queryParameter("t"))
        assertEquals(listOf("t"), page.queryParameterNames.toList())
        // Twitch plays only on the host the page names: anywhere else it opens outside.
        assertNull(twitchPlayerAddress("https://other.example.com/plugins/$VILLANET_ID".toHttpUrl(), answer))
    }

    @Test
    fun aClipDownloadTicketIsAPathWhoseTicketAloneIsTaken() {
        val ticket = decoded("clip-download-ticket.json", VnClipTicket.serializer())
        assertTrue("a path from the plugin root", ticket.url.startsWith("/plugins/$VILLANET_ID/api/v1/clips/download?t="))
        assertEquals(ticket.url.substringAfter("?t="), ticketValue(ticket.url))
    }

    @Test
    fun theVoiceServersOwnWordOnTheSessionIsReadAsSent() {
        val signal = decoded("voice-signal-self.json", VnVoiceSignal.serializer())
        assertTrue(signal.self!!.selfMuted)
        assertEquals(
            VoiceMessage.Self(channel = 2, muted = false, suppressed = false, selfMuted = true, selfDeafened = false),
            voiceMessageOf(fixture("voice-signal-self.json")),
        )
    }

    @Test
    fun aTreeOfTheChannelsShownStartsWhereTheShownChannelsStart() {
        val s = decoded("voice-shown.json", VnSnapshot.serializer())
        // Gaming and Lobby are shown, the root is not: both have no parent and depth 0.
        val rooms = voiceRoomsOf(s.voice, { null })
        assertEquals(listOf(Triple("Gaming", 0, 2), Triple("Duo", 1, 4), Triple("Lobby", 0, 1)), rooms.map { Triple(it.name, it.depth, it.id) })
        assertEquals(listOf(listOf(12L), listOf(5L), listOf(3L)), rooms.map { r -> r.people.map { it.session } })
        assertEquals(2, rooms[1].max)
        assertTrue(rooms[0].people.single().phone)
    }

    @Test
    fun aMemberLetInBecauseEverybodyIsMayVoteAndJoinAndTheAppIgnoresWordsItHasNoUseFor() {
        val member = decoded("access-everybody.json", VnAccess.serializer())
        assertEquals("still let in, so an older app keeps working", "letIn", member.access)
        assertTrue(member.everybody)
        assertEquals(listOf(CAN_VOTE, CAN_JOIN, CAN_AWARDS), member.can)
        assertTrue(mayDo(member, CAN_VOTE) && mayDo(member, CAN_JOIN) && mayDo(member, CAN_AWARDS))
        assertEquals("Member", accessLine(member, null))
        assertTrue(linkOffered(member))
        val watcher = decoded("access.json", VnAccess.serializer())
        assertFalse(watcher.everybody)
        assertTrue(watcher.can.isEmpty())
        assertFalse(mayDo(watcher, CAN_VOTE) || mayDo(watcher, CAN_JOIN) || mayDo(watcher, CAN_AWARDS))
        assertEquals("Watch only", accessLine(watcher, null))
    }

    @Test
    fun theWhipAddressIsShownAsTheServerSendsIt() {
        assertEquals("https://tv.example.com/api/whip", whipShown(decoded("access-whip.json", VnAccess.serializer())))
        assertNull("nothing while the server sends none", whipShown(decoded("access.json", VnAccess.serializer())))
    }

    @Test
    fun voiceOverTcpIsTakenOnlyWhileTheServerSaysSo() {
        val tcp = decoded("access-voice-tcp.json", VnAccess.serializer())
        assertTrue(tcp.voice!!.on && tcp.voice!!.tcp)
        assertTrue(voiceTcpOn(tcp.copy(version = "4.8.0")))
        assertFalse("not from a plugin older than the word", voiceTcpOn(tcp.copy(version = "4.7.0")))
        assertFalse(voiceTcpOn(decoded("access.json", VnAccess.serializer()).copy(version = "4.8.0")))
    }

    @Test
    fun thePhonesByeIsTheMessageThePluginHears() {
        assertEquals(Json.parseToJsonElement(fixture("voice-phone-bye.json")), Json.parseToJsonElement(VOICE_BYE))
        assertTrue(voiceByeOffered("4.8.0"))
        assertFalse(voiceByeOffered("4.7.0"))
    }

    @Test
    fun levelsAreReadAsTheServerWorksThemOut() {
        val levels = decoded("levels.json", VnLevels.serializer())
        assertTrue(levels.version.isNotEmpty())
        assertEquals(mapOf("lvalice0000000000000000001" to 1, "lvbob000000000000000000001" to 3, "lvdave00000000000000000001" to 0), levels.people)
        val words = rankWords(3, decoded("levels-person.json", VnLevelPerson.serializer()))
        assertEquals(RankWords("Level 3", 125f / 295f, "125 of 295 XP to level 4", "Rank 1 · 2 messages"), words)
        val off = decoded("refusal-levels-off.json", VnError.serializer())
        assertEquals("off", off.code)
        assertEquals("Levels are off on this server.", off.error)
    }

    @Test
    fun theSnapshotSaysWhetherLevelsAndLooksAreOnAndWhetherPicturesAre() {
        val levels = decoded("snapshot-levels.json", VnSnapshot.serializer())
        assertTrue(levels.levels!!.version.isNotEmpty())
        assertNull(levels.looks)
        val looks = decoded("snapshot.json", VnSnapshot.serializer())
        assertNull(looks.levels)
        assertTrue(looks.looks!!.version.isNotEmpty())
        assertTrue(lookPicturesOffered(looks.looks))
        assertFalse("absent while the server leaves it out", lookPicturesOffered(VnLooksRef(version = "v")))
    }

    @Test
    fun everyBoardTheWebPanelShowsIsRead() {
        val b = decoded("boards.json", VnBoards.serializer())
        assertEquals(3 to 3, b.monthTotal to b.allTimeTotal)
        // Who won the months that are over, each place a list of months.
        assertEquals(
            listOf(MedalRow("u-bob", "Bob Turner", listOf(listOf("2026-06"), listOf("2026-05"), emptyList())), MedalRow("u-dave", "Dave", listOf(listOf("2026-05"), listOf("2026-06"), emptyList()))),
            medalRows(b.monthMedals),
        )
        // The Snoopers' boards are the streamers' rows with hours of watching.
        assertTrue(b.watchBoards)
        assertEquals(listOf("Bob Turner" to 90_000L, "Dave" to 4_000L), b.watchAllTime.map { it.title to it.seconds })
        assertEquals(1 to 2, b.watchMonthTotal to b.watchAllTimeTotal)
        assertEquals(Triple("u-bob", 12, 3), b.bestClipper?.let { Triple(it.userId, it.upvotes, it.clips) })
        assertEquals("a clip by its id, asked for only by those who may watch it", "00000000000000a1", b.bestClipper?.bestClip?.id)
        // The achievements there are, with the server's name for every step, and who stands on which.
        assertEquals(listOf("streamed" to "hours", "podium" to "months", "freetimes" to "once", "steam" to "account", "twitch" to "account", "hytale" to "account", "android" to "app", "plasma" to "app"), b.achievementKinds.map { it.id to it.unit })
        b.achievementKinds.forEach { assertEquals("a name for every step of ${it.id}", it.tiers.size, it.names.size) }
        assertEquals(listOf("u-bob", "u-dave"), ladder(b.achievementKinds[1], b.achievements).last().people.map { it.userId })
        assertEquals("On the podium 1 month", stepName(b.achievementKinds[1], 1))
        val times = b.achievementKinds.single { it.id == "freetimes" }
        assertEquals("Free times" to "Added free times", times.name to stepName(times, 1))
        assertEquals("that they were added, and nothing of them", listOf("u-bob"), ladder(times, b.achievements).single().people.map { it.userId })
        val connected = b.achievementKinds.filter { it.unit == "account" }
        assertEquals(listOf("Connected Steam", "Connected Twitch", "Connected Hytale"), connected.map { stepName(it, 1) })
        assertEquals(listOf(listOf("u-bob", "u-dave"), listOf("u-bob"), listOf("u-dave")), connected.map { kind -> ladder(kind, b.achievements).single().people.map { it.userId } })
        assertEquals("Matty Plasma", b.achievementKinds.last().name)
        assertEquals(listOf("u-dave"), ladder(b.achievementKinds.last(), b.achievements).single().people.map { it.userId })
        assertEquals(listOf(BoardTab.Streamers, BoardTab.Snoopers, BoardTab.Clippers, BoardTab.Achievements), boardTabs(b, clipsOn = false, chatOn = false, own = false))
        // Switched off, a board is absent, and its tab with it.
        val quiet = decoded("boards-quiet.json", VnBoards.serializer())
        assertFalse(quiet.watchBoards)
        assertEquals(listOf(BoardTab.Streamers), boardTabs(quiet, clipsOn = false, chatOn = false, own = false))
    }

    @Test
    fun theChatBoardIsTheOtherBoardsRowWithXpAndALevel() {
        val b = decoded("boards-chat.json", VnBoards.serializer())
        assertEquals(listOf(Triple(1, 600L, 3), Triple(2, 120L, 1), Triple(3, 15L, 0)), b.chat.map { Triple(it.rank, it.xp, it.level) })
        assertEquals("u-erin", b.chat.last().userId)
        assertEquals(3, b.chatTotal)
        assertNull("everybody is on the board", chatBoardFoot(b.chat.size, b.chatTotal))
        assertTrue(decoded("boards.json", VnBoards.serializer()).chat.isEmpty())
    }

    @Test
    fun looksAreDrawnInTheColoursTheServerMadeReadable() {
        val looks = personLooksOf(decoded("looks.json", VnLooks.serializer()))!!
        val alice = looks.getValue("alicelook00000000000000000")
        assertFalse("a name colour and an accent only", alice.surfaced)
        val bob = looks.getValue("boblook0000000000000000000")
        assertEquals(lookColor("#1d2b4f"), bob.background)
        assertEquals(Color.White, bob.text)
        val rowOff = memberRowColors(bob, colorful = false, handedOut = Color.Red, title = Color.Gray, secondary = Color.Gray, surface = Color.Black)
        assertEquals("every word in the server's text colour", RowColors(Color.White, Color.White, Color.White, dimRow = false), rowOff)
        val rowOn = memberRowColors(bob, colorful = true, handedOut = Color.Red, title = Color.Gray, secondary = Color.Gray, surface = Color.White)
        assertEquals("the name for his dark background", lookColor("#f2c14e"), rowOn.name)
        val dave = looks.getValue("davelook000000000000000000")
        assertTrue(dave.picture && dave.surfaced)
        val raw = decoded("looks.json", VnLooks.serializer()).people.getValue("davelook000000000000000000").picture!!
        assertEquals("gif", raw.type)
        assertEquals(CropRect(0.0, 0.4167, 1.0, 0.1667), bannerCropOf(raw.crop))
        val saved = personLookOf(decoded("look-saved.json", VnLook.serializer()))!!
        assertEquals(bob, saved)
        // A background no text reads on over a picture: drawn in the shade the server moved it to,
        // which is the one the editor's preview works out for the choice, and chosen again as it was.
        val moved = decoded("look-moved.json", VnLook.serializer())
        assertEquals("#1b4a92", moved.chosenBackground)
        assertEquals(LookDraft(name = "#7a3fb0", background = "#1b4a92"), draftOf(moved))
        assertEquals(personLookOf(moved), previewLook(draftOf(moved), null, picture = true))
        assertEquals(lookColor("#163d79"), personLookOf(moved)!!.background)
    }

    // ---- decoding with no surprises -----------------------------------------------------------

    /** What the server sends that the app deliberately has no place for, and why. */
    private val NOT_READ: Map<String, Map<String, String>> = run {
        val names = "the app names people from their Mattermost account (userId), and by the row's title otherwise"
        val clip = mapOf(
            "startAt" to "when in the stream the clip begins: only the web panel's editor uses it",
            "codecs" to "the player finds out what the file holds from the file",
        )
        val boards = mapOf(
            "allTime[].displayName" to names, "allTime[].username" to names,
            "month[].displayName" to names, "month[].username" to names,
        )
        mapOf(
            "admin-ntfy-test.json" to mapOf("results" to "done and failed say the same in words"),
            "admin-publish-keys-taken.json" to mapOf("ok" to "always true: taken and failed say what became of it"),
            "boards-quiet.json" to boards,
            "boards.json" to boards + mapOf(
                "watchAllTime[].displayName" to names, "watchAllTime[].username" to names,
                "watchMonth[].displayName" to names, "watchMonth[].username" to names,
                "fans[].fanUsername" to names,
            ),
            "access.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-app-verified.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-push-on.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-app-minimum.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-last-seen.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-pictures.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-gif-search.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-update.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-everybody.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-voice-tcp.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-whip.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-can-set-up.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-set-up.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "access-token-replaced.json" to mapOf(
                "artwork" to "whether the server has an emblem and a No Signal ghost: the app draws neither (it shows the icon, which always exists)",
            ),
            "publish-key-set-up.json" to mapOf("streamKey" to "the reader's stream name: the app has no use for it, and a secret that isn't in memory can't leak"),
            "publish-key-shown.json" to mapOf("whip" to "the address /access gives, which stands beside the token already"),
            "boards-chat.json" to boards,
            "unlink.json" to mapOf("streamKey" to "the reader's stream name: the app has no use for it, and a secret that isn't in memory can't leak"),
            "clip.json" to clip,
            "clip-top.json" to clip,
            "clip-draft.json" to mapOf("codecs" to "the player finds out what the file holds from the file"),
            "clip-drafts.json" to mapOf("drafts[].codecs" to "the player finds out what the file holds from the file"),
            "awards-mine.json" to mapOf(
                "held[].wins" to "said in the label", "held[].months" to "said in the label",
                "held[].streamer" to "said in the label", "held[].hours" to "the web panel's hover text",
            ),
        )
    }

    /** [name] decoded as the app decodes it, and checked by [holdsNoSurprises]. */
    private fun <T> decoded(name: String, ser: KSerializer<T>): T {
        val text = fixture(name)
        val value = MattermostJson.decodeFromString(ser, text)
        holdsNoSurprises(name, Json.parseToJsonElement(text), value, ser)
        return value
    }

    private val withDefaults = Json { encodeDefaults = true }

    /**
     * What the app made of an answer, written back out and laid beside the answer itself:
     *
     *  - Everything the app holds that the server didn't send must be empty (false, 0, "",
     *    nothing). A default that isn't is the app assuming something the server never said.
     *    (That was a real bug: previews defaulted to on, and the server leaves the field out when
     *    they're off.)
     *  - Everything both carry must be equal. Lenient decoding would otherwise quietly turn a
     *    field that changed type into its default.
     *
     * What the server sends and the app doesn't read is the app's choice, and isn't checked.
     */
    private fun <T> holdsNoSurprises(name: String, sent: JsonElement, value: T, ser: KSerializer<T>) {
        val unread = sortedSetOf<String>()
        compare("", sent, withDefaults.encodeToJsonElement(ser, value), unread)
        // And what the server sends that the app has no place for is a decision somebody made,
        // written down in NOT_READ with its reason: a field the server adds fails here until
        // the app either reads it or says why not.
        val expected = NOT_READ[name].orEmpty().keys.toSortedSet()
        assertEquals("$name: sent by the server and not read by the app (read them, or list them in NOT_READ with a reason)", expected, unread)
    }

    /** [path] names a field by shape, not by instance: list items are `[]`, and ids used as keys are `*`. */
    private fun compare(path: String, sent: JsonElement?, held: JsonElement, unread: MutableSet<String>) {
        val there = sent?.takeIf { it !is JsonNull }
        fun at(key: String) = (if (path.isEmpty()) "" else "$path.") + if (ID.matches(key)) "*" else key
        when (held) {
            is JsonObject -> {
                if (there != null) assertTrue("$path: the server sends ${there::class.simpleName}, the app holds an object", there is JsonObject)
                for ((key, mine) in held) {
                    val theirs = (there as? JsonObject)?.get(key)
                    if (theirs == null) assertTrue("${at(key)}: the server didn't send it, and the app assumes $mine", isEmpty(mine))
                    else compare(at(key), theirs, mine, unread)
                }
                (there as? JsonObject)?.keys?.filter { it !in held }?.forEach { unread += at(it) }
            }
            is JsonArray -> {
                if (there != null) assertTrue("$path: the server sends ${there::class.simpleName}, the app holds a list", there is JsonArray)
                val theirs = (there as? JsonArray).orEmpty()
                assertEquals("$path: how many", theirs.size, held.size)
                held.forEachIndexed { i, mine -> compare("$path[]", theirs[i], mine, unread) }
            }
            is JsonNull -> assertTrue("$path: the server sends $there, the app holds nothing", there == null)
            is JsonPrimitive -> if (there != null) {
                assertTrue("$path: the server sends ${there::class.simpleName}, the app holds a plain value", there is JsonPrimitive)
                assertEquals(path, (there as JsonPrimitive).content, held.content)
            }
        }
    }

    /** Keys that are somebody's id (a user, a stream, a clip) rather than a field's name. */
    private val ID = Regex("^(u-[a-z]+|ac[a-z]+0{10,}|[a-z]+banner0{10,}|[0-9a-f]{26,32}|[0-9a-f]{16})$")

    private fun isEmpty(e: JsonElement): Boolean = when (e) {
        is JsonNull -> true
        is JsonObject -> e.values.all(::isEmpty)
        is JsonArray -> e.isEmpty()
        is JsonPrimitive -> e.content in setOf("", "0", "false", "0.0")
    }
}
