package ceo.villa.matty.plugins.villanet

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import ceo.villa.matty.AppContainer
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.api.str
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.api.SocketState
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.data.repo.KEEP_SOON_MS
import ceo.villa.matty.data.session.APP_CHECK_GAP_MS
import ceo.villa.matty.data.session.ReadPace
import ceo.villa.matty.plugins.MattyPlugin
import ceo.villa.matty.plugins.PersonFacts
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.plugins.PluginPanel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Native VillaNET: live Broadcast Box streams over WHEP, the token unlock, who's in voice,
 * upcoming plans, the leaderboard, clips, and native cards for shared clips and plans.
 */
class VillaNetPlugin(private val c: AppContainer) : MattyPlugin {
    override val id = VILLANET_ID
    /** The plugin itself, where plugins are listed. What this server calls it is [displayName]. */
    override val name = ADMIN_PRODUCT
    override val icon = ceo.villa.matty.R.drawable.vn_plugin
    /** Links posted before 4.0.0 name the plugin's earlier id, and stand for the same clips and plans. */
    override val formerIds = setOf(PREDECESSOR_ID)
    override val description = "Matty's companion on your server: live streams, clips, plans, voice channels and awards."
    override val postTypes = setOf(POST_CLIP, POST_PLAN)

    var api: VillaNetApi? = null; private set
    var repo: ChatRepository? = null; private set

    /** The plugin's client while anything may be asked of it: a server is attached, in step with this app, and not closed to its version. */
    internal val asking: VillaNetApi? get() = api?.takeIf { _outdated.value == null && !closed() }

    /** For the features, which keep small things of their own on the device. */
    internal val app: android.content.Context get() = c.app

    /** The reader's access, and which plugin answered (`GET /access`). Null until it has. */
    private val _access = MutableStateFlow<VnAccess?>(null)
    val access: StateFlow<VnAccess?> = _access

    /**
     * What this server calls the plugin, as it is just now: the name in `GET /access`, and
     * [PRODUCT_NAME] before the server has said or when it says nothing. For words made outside
     * composition; a screen reads [displayName], which follows it.
     */
    val shownName: String get() = nameOf(_access.value)

    /** [shownName] for a screen, everywhere but in the list of plugins, which has [name]. */
    @Composable
    fun displayName(): String {
        val a by access.collectAsState()
        return nameOf(a)
    }

    @Composable
    override fun panelTitle(): String = displayName()

    /**
     * Set while this server's VillaNET speaks an older contract than this app is written for, to
     * its version ("" when that couldn't be told). The plugin and the app are written to one
     * contract and released as a pair. Out of step, nothing is asked of the plugin and nothing is
     * guessed about what it would have said: the panel says which VillaNET the app needs.
     */
    private val _outdated = MutableStateFlow<String?>(null)
    val outdated: StateFlow<String?> = _outdated

    private val _snapshot = MutableStateFlow<VnSnapshot?>(null)
    val snapshot: StateFlow<VnSnapshot?> = _snapshot

    private val _triesAvif = MutableStateFlow(false)
    override val triesAvif: StateFlow<Boolean> = _triesAvif

    private val _takesWebpPhotos = MutableStateFlow(false)
    override val takesWebpPhotos: StateFlow<Boolean> = _takesWebpPhotos

    /** Everyone's connected Steam accounts (who's playing what); only while this reader may watch. */
    private val _accounts = MutableStateFlow<VnAccounts?>(null)
    val accounts: StateFlow<VnAccounts?> = _accounts
    private var accountsJob: Job? = null

    /**
     * What the plugin holds of the reader themself ([VnMe], never their stream key): read in each
     * round from a plugin that can leave the key out ([meOffered]). Null until then, and always
     * with an older plugin.
     */
    private val _me = MutableStateFlow<VnMe?>(null)
    internal val me: StateFlow<VnMe?> = _me

    /** Why the last read of [me] failed; null once one succeeds. */
    private val _meTrouble = MutableStateFlow<Throwable?>(null)
    internal val meTrouble: StateFlow<Throwable?> = _meTrouble

    /** Counts the reads of [me]: how many were asked for, and which of them is shown. */
    private var meAsked = 0
    private var meTaken = 0

    // The features that keep something of their own, each in its own file.
    internal val awards = AwardsFeature(this)
    internal val clipMaking = ClipMaking(this)
    internal val plans = PlansFeature(this)
    internal val freeTimes = FreeTimesFeature(this)
    internal val myStream = MyStreamFeature(this)
    internal val sounds = SoundsFeature(this)
    internal val watching = WatchFeature(this)
    internal val streamChat = StreamChatFeature(this)
    internal val settings = SettingsFeature(this)
    internal val attention = AdminNewsFeature(this)
    internal val announcing = AnnounceDesk(this)
    internal val personDesk = PersonDesk(this)
    private val features: List<VillaNetFeature> =
        listOf(awards, clipMaking, plans, freeTimes, myStream, sounds, watching, streamChat, settings, attention, announcing, personDesk)

    /**
     * What every avatar, member row and status line asks about a person, by user id: see
     * [personsOf]. Worked out once per change, and only replaced when somebody's facts really
     * differ, so a push about a viewer count or a new clip redraws nobody's row.
     */
    private val _persons = MutableStateFlow<Map<String, PersonFacts>>(emptyMap())

    /** The tag each copy in hand came under: sent back, the server says "unchanged" in a few bytes. */
    private var snapshotTag: String? = null
    private var accountsTag: String? = null

    /** The cards of clips shared into chats, by clip id: null for one the server says has gone. */
    private val _cards = MutableStateFlow<Map<String, VnClipCard?>>(emptyMap())
    val cards: StateFlow<Map<String, VnClipCard?>> = _cards

    /** The shared clips the server couldn't be asked about the last time. */
    private val _cardsUnchecked = MutableStateFlow<Set<String>>(emptySet())
    internal val cardsUnchecked: StateFlow<Set<String>> = _cardsUnchecked

    /** The Clips tab's list. */
    private val _clipList = MutableStateFlow(ClipList())
    internal val clipList: StateFlow<ClipList> = _clipList

    /**
     * The one copy of the clips behind both, and behind the viewer: what is in hand is good for
     * as long as the snapshot's clips version stands, and a vote shows in all three. See
     * [ClipShelf].
     */
    private var shelf: ClipShelf? = null

    /**
     * The boards and everybody's record, which are not in the snapshot: read when somebody looks
     * at a board or a profile, and kept from then on. See [BoardsShelf].
     */
    private val _boards = MutableStateFlow(BoardsHeld())
    internal val boards: StateFlow<BoardsHeld> = _boards
    private var boardShelf: BoardsShelf? = null

    /**
     * Who has a profile banner (VillaNET 3.7.0): read when a profile opens and the snapshot says
     * the copy is behind. See [BannerShelf]. Null while nothing has been read.
     */
    private val _banners = MutableStateFlow<VnBanners?>(null)
    internal val banners: StateFlow<VnBanners?> = _banners
    private var bannerShelf: BannerShelf? = null

    /** Where this server's boards and banners are kept on the device between sessions ([KeptPlugin]). */
    private var kept: ceo.villa.matty.data.repo.KeptFiles? = null
    /** What was kept of them, read once as the server is attached. */
    private var keptRead: kotlinx.coroutines.Deferred<KeptPlugin?>? = null
    /**
     * What was kept has gone on the shelves (or there was nothing), on the first answer of
     * `/access` that lets the reader read ([keptSeedAllowed]): from then on, what is on them is kept.
     */
    private var seeded = false
    private var seeding: Job? = null
    /** Load ahead's clip thumbnails on their way: going to the background stops them. */
    private var thumbsAhead: Job? = null
    private var keptWrite: Job? = null

    /** The reader's change to a banner is on its way: one at a time, whichever profile it was made from. */
    private val _bannerBusy = MutableStateFlow(false)
    internal val bannerBusy: StateFlow<Boolean> = _bannerBusy

    /** What the change on its way ([bannerBusy]) is to: that part shows it, the others only wait. Null with none. */
    private val _changing = MutableStateFlow<OwnChange?>(null)
    internal val changing: StateFlow<OwnChange?> = _changing

    /**
     * Why the last change to a banner failed, and whose banner it was: said on that profile too,
     * since the sheet covers the notice the failure also gives.
     */
    internal val bannerTrouble = MutableStateFlow<Pair<String, String>?>(null)

    /** The picture on the crop screen, between being picked (or Adjust) and being used or cancelled. See [BannerCropSession]. */
    internal val bannerCropping = MutableStateFlow<BannerCropSession?>(null)

    /**
     * Everybody's level (Matty Plugin 4.8.0, while levels are on): read when the snapshot's word
     * for them moves and when something that shows them opens. See [PeopleShelf]. Null while
     * nothing has been read, or levels are off.
     */
    private val _levels = MutableStateFlow<VnLevels?>(null)
    internal val levels: StateFlow<VnLevels?> = _levels
    private var levelShelf: PeopleShelf<VnLevels>? = null

    /** Everybody's look (Matty Plugin 4.8.0, while profile looks are on), read as the levels are. */
    private val _looks = MutableStateFlow<VnLooks?>(null)
    internal val looks: StateFlow<VnLooks?> = _looks
    private var lookShelf: PeopleShelf<VnLooks>? = null

    /** What somebody in no map is shown as: at level 0 while levels are on and read. See [unlistedFacts]. */
    private val _unlisted = MutableStateFlow<PersonFacts?>(null)

    /**
     * The look editor's choice while it is open, held here, not by the editor: it is a sheet,
     * whose window Material builds afresh when the screen's density changes.
     */
    internal val lookEditing = MutableStateFlow<LookDraft?>(null)

    /** Which of the look's colours the editor shows. */
    internal val lookPart = MutableStateFlow(LookPart.Name)

    /** Why the last change to the reader's look failed (the server's sentence), said in the editor while it is open and under Your look on Your profile otherwise. */
    internal val lookTrouble = MutableStateFlow<String?>(null)
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    /**
     * What the app found of the release this server's plugin presents (see [ReleaseVerdict]):
     * null until it has looked, and while the server says nothing of it.
     */
    private val _release = MutableStateFlow<ReleaseVerdict?>(null)
    internal val release: StateFlow<ReleaseVerdict?> = _release

    /** Verdicts already reached, by server, version and what it said: each is looked at once. */
    private val releaseVerdicts = HashMap<String, ReleaseVerdict>()
    /** When a read of `/release` last came to nothing, by the same key: asked again after a while. */
    private val releaseMissed = HashMap<String, Long>()
    private var releaseJob: Job? = null

    /**
     * The server's sentence while it refuses this Matty for not having passed the app check
     * (`app_unverified`, only while it requires the check); null otherwise.
     */
    private val _appRefused = MutableStateFlow<String?>(null)
    internal val appRefused: StateFlow<String?> = _appRefused

    /**
     * What the answers say of the app check, applied in the order they came. A refusal is news:
     * what the app held of its verdict is behind, so the panel shows why instead of what the
     * server refuses, and `GET /access` is read again at once (this app proves itself if that is
     * due). The first gated answer after it takes the refusal away.
     */
    private val appRefusal = AppRefusalHearing(_appRefused) {
        _access.update { held -> held?.copy(app = afterAppRefusal(held.app)) }
        refusedAgain?.request()
    }

    /** Stops [api] hearing the refusals of the pictures loaded from its plugin: see [VillaNetApi.hearMedia]. */
    private var mediaHearing: (() -> Unit)? = null

    /** When this app proves itself, per session and version: see [ProofPlan]. */
    private val proofPlan = ProofPlan(android.os.SystemClock::elapsedRealtime)
    /** The proof on its way, and for which session. */
    private val underWay = ProofUnderWay()
    private var proofJob: Job? = null
    /** Why this phone could not make the proof, if it could not. */
    private val _proofTrouble = MutableStateFlow<String?>(null)

    /** How many VillaNET surfaces are on screen; the safety poll only runs while one is. */
    private val visible = MutableStateFlow(0)
    private var jobs: List<Job> = emptyList()

    /** The clip popped out over the chat (tapped on a card there), if any. */
    val poppedClip = MutableStateFlow<String?>(null)

    /** One shared player so a stream keeps playing between the panel and the mini player. */
    var player: WhepPlayer? = null; private set
    val playingHandle = MutableStateFlow<String?>(null)

    /**
     * The app's one voice session (voice channels, from Matty Plugin 4.3.0): joined, left and
     * followed by the screens; it leaves by itself when this server is left. See [VoiceSession].
     */
    val voice: VoiceSession by lazy { VoiceSession(c, this) }

    /** The voice channel whose sheet is open (from the channel list or the panel), drawn by [Overlay]; null for none. */
    val voiceSheet = MutableStateFlow<Int?>(null)
    /**
     * Whether the voice sheet joins muted: the person's last choice, held here rather than by the
     * sheet, whose window Material builds afresh when the screen's density changes.
     */
    val voiceJoinMuted = MutableStateFlow(false)
    /** The channel list's "Voice channels" category, folded. */
    val voiceFolded = MutableStateFlow(false)

    // Everything below is touched on the main thread only (the repository's scope, the UI).

    /** Rounds of reads, one at a time and never two starting within [RESYNC_GAP_MS]: see [resync]. */
    private var rounds: SingleFlight? = null

    /** The socket was away at some point since the last round: pushes may have been missed. */
    private var missed = false

    /** The newest push that arrived while Matty was minimised with nothing playing, not yet decoded. */
    private var heldPush: HeldPush? = null
    private class HeldPush(val payload: String, val tag: String?, val place: Long)

    /** An accounts event arrived while Matty was minimised: read them on coming back. */
    private var accountsStale = false
    /** A read of the accounts failed without a refusal, and one more round was asked for it. */
    private var accountsRetryAsked = false
    private var newerNoted = false

    /** The order pushed and read snapshots are shown in: see [ArrivalOrder]. */
    private var order = ArrivalOrder()

    /** `GET /access` said "unknown": asked again in a moment, as the web panel does. */
    private var unknownAgain: OnceLater? = null

    /** A request refused `app_unverified`: `GET /access` read again, at once, never twice within [REFUSED_ACCESS_GAP_MS]. */
    private var refusedAgain: SingleFlight? = null

    /** A proof of this app due later ([ProofPlan.dueIn]): `GET /access` read again then, one at a time. */
    private var proofs: ProofScheduler? = null

    private fun derive() {
        val base = personsOf(_snapshot.value, _accounts.value, _access.value?.canWatch == true, shownName)
        val levels = _levels.value?.people?.takeIf { levelsOn() }
        _persons.value = withLevelsAndLooks(base, levels, personLooksOf(_looks.value?.takeIf { looksOn() }))
        _unlisted.value = unlistedFacts(levels != null)
    }

    /** Whether levels are shown: in step with this app, Matty Plugin 4.8.0 or newer, and on (the snapshot says). */
    internal fun levelsOn(): Boolean = _outdated.value == null && levelsOffered(_access.value?.version) && _snapshot.value?.levels != null

    /** Whether profile looks are shown, as [levelsOn] says of levels. */
    internal fun looksOn(): Boolean = _outdated.value == null && looksOffered(_access.value?.version) && _snapshot.value?.looks != null

    /** Whether a reader may choose a picture behind their name: looks are on, and pictures with them (the snapshot says). */
    internal fun lookPicturesOn(): Boolean = looksOn() && lookPicturesOffered(_snapshot.value?.looks)

    /** The snapshot's words for the levels and looks: followed while on, and what was held goes when one is off. */
    private fun followPeople(s: VnSnapshot?) {
        if (s?.levels == null) levelShelf?.clear() else levelShelf?.follow(s.levels.version)
        if (s?.looks == null) { lookShelf?.clear(); lookEditing.value = null } else lookShelf?.follow(s.looks.version)
    }

    /** Something that shows levels or looks has opened (a profile, the Boards tab): read what is behind. */
    fun peopleLookedAt() {
        if (closed()) return
        if (levelsOn()) levelShelf?.lookedAt()
        if (looksOn()) lookShelf?.lookedAt()
    }

    /** What [userId]'s profile says of their level, from the server; null when levels are off or it did not answer. */
    internal suspend fun levelPerson(userId: String): VnLevelPerson? {
        val a = api?.takeIf { levelsOn() && !closed() } ?: return null
        return runCatchingCancellable { a.levelPerson(userId) }.getOrNull()
    }

    private fun show(s: VnSnapshot?, tag: String?) {
        snapshotTag = if (s == null) null else tag
        _snapshot.value = s
        _takesWebpPhotos.value = webpPhotosTaken(s)
        // An AVIF is only ever made beside a WebP, and against its size.
        _triesAvif.value = s?.pictures?.avif == true && webpPhotosTaken(s)
        // What's in hand of the clips is good until this moves. (The count too: a server with
        // no version to give still says when a clip came or went.)
        s?.clips?.let { shelf?.follow("${it.version}|${it.count}", it.count, it.newest) }
        // And of the boards, if a copy is in hand, until the snapshot's word for them moves.
        boardShelf?.follow(s?.boards?.version)
        bannerShelf?.follow(s?.banners?.version)
        followPeople(s)
        derive()
        if (s != null) features.forEach { it.snapshotShown(s) }
    }

    private fun showAccounts(a: VnAccounts?, tag: String?) {
        accountsTag = if (a == null) null else tag
        _accounts.value = a
        derive()
    }

    /** Nothing of the server just left (or just found too old) stays behind to be shown. */
    private fun forget() {
        accountsJob?.cancel()
        unknownAgain?.cancel()
        proofs?.cancel()
        releaseJob?.cancel()
        _release.value = null
        _appRefused.value = null
        _proofTrouble.value = null
        proofJob?.cancel()
        proofJob = null
        underWay.drop()
        seeding?.cancel()
        seeding = null
        keptWrite?.cancel()
        keptWrite = null
        seeded = false
        shelf?.clear()
        boardShelf?.clear()
        bannerShelf?.clear()
        bannerTrouble.value = null
        bannerCropping.value = null
        levelShelf?.clear()
        lookShelf?.clear()
        lookEditing.value = null
        lookTrouble.value = null
        heldPush = null
        accountsStale = false
        accountsRetryAsked = false
        _access.value = null
        _me.value = null
        _meTrouble.value = null
        features.forEach { it.forget() }
        _cards.value = emptyMap()
        _clipList.value = ClipList()
        _error.value = null
        showAccounts(null, null)
        show(null, null)
    }

    override fun onAttach(repo: ChatRepository) {
        this.repo = repo
        if (installer?.repo !== repo) {
            installer = ServerInstall(repo, PluginInstaller(installPort(repo), repo.scope))
            // Let go with the server: nothing of it is held once it is left.
            repo.scope.coroutineContext[Job]?.invokeOnCompletion { if (installer?.repo === repo) installer = null }
        }
        // A refusal that says "locked" means what this app holds about the reader is behind: ask.
        // (Not while a round is already asking: its own reads are refused the same way.)
        val a = VillaNetApi(
            repo.client, name = { shownName },
            onAppCheck = { refused -> appCheckHeard(this, refused) },
            onOutdated = { sentence -> outdatedHeard(this, sentence) },
        ) {
            repo.scope.launch { if (rounds?.running != true) resync() }
        }
        api = a
        mediaHearing?.invoke()
        mediaHearing = a.hearMedia()
        player?.release()
        // A stream that has gone quiet: what the server says of it now, asked afresh (minimised,
        // a push may have been missed). A paused one ("Back soon") is waited for, as on the web.
        val p = WhepPlayer(c.app, a, soundRefused = { repo.emitNotice(STREAM_SOUND_REFUSED) }, blocked = c.localNetwork::inTheWayOfMedia, evenVolume = c.settings.state.map { it.evenVolume }.distinctUntilChanged()) { h ->
            val answered = refreshStreams()
            val stream = _snapshot.value?.streams?.firstOrNull { it.handle == h }
            when {
                !answered -> OnAir.Unknown
                stream == null -> OnAir.Gone
                stream.paused -> OnAir.Paused
                else -> OnAir.Live
            }
        }
        // Nobody sees a picture while Matty is minimised: see onForeground.
        p.pictureWanted = repo.appInForeground
        player = p
        shelf?.clear()
        shelf = ClipShelf(
            scope = repo.scope, clock = android.os.SystemClock::elapsedRealtime,
            fetchList = { a.clips() }, fetchCards = { ids -> a.clipCards(ids) },
            cards = _cards, list = _clipList, visible = { repo.appInForeground },
            unchecked = _cardsUnchecked,
        )
        boardShelf?.close()
        boardShelf = BoardsShelf(
            scope = repo.scope, clock = android.os.SystemClock::elapsedRealtime,
            fetch = { tag -> a.boards(tag) }, held = _boards, visible = { repo.appInForeground },
        )
        bannerShelf?.clear()
        bannerShelf = BannerShelf(scope = repo.scope, fetch = { tag -> a.banners(tag) }, held = _banners, allowed = { api === a && bannersOn() })
        levelShelf?.clear()
        levelShelf = PeopleShelf(
            scope = repo.scope, clock = android.os.SystemClock::elapsedRealtime, fetch = { tag -> a.levels(tag) }, held = _levels, versionOf = { it.version },
            allowed = { api === a && levelsOn() && !closed() }, visible = { repo.appInForeground },
        )
        lookShelf?.clear()
        lookShelf = PeopleShelf(
            scope = repo.scope, clock = android.os.SystemClock::elapsedRealtime, fetch = { tag -> a.looks(tag) }, held = _looks, versionOf = { it.version },
            allowed = { api === a && looksOn() && !closed() }, visible = { repo.appInForeground },
        )
        // What this server's last session kept of the boards and banners, read off the main thread
        // now and shown once `/access` lets the reader read (see seedKept).
        val store = c.keptFiles(repo.server.id)
        kept = store
        keptRead = store?.let { repo.scope.async(Dispatchers.IO) { runCatching { it.read(KEPT_VILLANET, KeptPlugin.serializer())?.forThisVersion() }.getOrNull() } }
        rounds?.cancel()
        rounds = SingleFlight(repo.scope, RESYNC_GAP_MS, android.os.SystemClock::elapsedRealtime) { missed = false; round() }
        unknownAgain?.cancel()
        unknownAgain = OnceLater(repo.scope, UNKNOWN_AGAIN_MS) { if (api === a) readAccess(a) }
        refusedAgain?.cancel()
        refusedAgain = SingleFlight(repo.scope, REFUSED_ACCESS_GAP_MS, android.os.SystemClock::elapsedRealtime) {
            if (api === a) readAccess(a)
            // Still refused, and no proof of this app on its way to change that: the stream stops,
            // as the server refuses to start it. If the server holds this Matty verified, the
            // refusal came before that verdict, and a gated read decides.
            if (api === a) when (afterRefusedAccess(_appRefused.value, underWay.run.value != null, _access.value?.app)) {
                RefusedNext.Stop -> stop()
                RefusedNext.AskGated -> refreshStreams()
                RefusedNext.Nothing -> {}
            }
        }
        proofs?.cancel()
        // A read that fails sets nothing more ([took] is where it is set): no loop on a server
        // that does not answer.
        proofs = ProofScheduler(proofPlan, Later(repo.scope) { if (api === a) readAccess(a) })
        order = ArrivalOrder()
        missed = false
        newerNoted = false
        _outdated.value = null
        forget()
        jobs.forEach { it.cancel() }
        jobs = listOf(
            repo.scope.launch {
                // A safety poll while VillaNET is on screen; the socket does the rest, and the
                // answer is nearly always "unchanged". It backs off (to ten minutes) while the
                // plugin isn't answering, so a server with VillaNET stopped doesn't get a steady
                // trickle of failed requests.
                var wait = POLL_MS
                while (isActive) {
                    delay(wait)
                    if (visible.value > 0 && repo.appInForeground && _outdated.value == null && !closed()) {
                        // Refused for the app check is an answer: the poll is how a change of the
                        // server's rules is heard while the panel shows the refusal.
                        wait = if (refreshStreams() || _appRefused.value != null) POLL_MS else (wait * 2).coerceAtMost(POLL_MAX_MS)
                    }
                }
            },
            // A fresh connection has replayed nothing: read everything again. One that only
            // dropped and resumed is noted, and made up for the next time VillaNET is looked at.
            repo.scope.launch { repo.socket.reconnected.collect { resync() } },
            repo.scope.launch { repo.socket.state.collect { if (it != SocketState.Connected) missed = true } },
            // The server's own list says which VillaNET it runs. When that changes under a
            // running app (an admin updated the plugin), whether the two are a pair is asked again.
            repo.scope.launch { repo.webappPlugins.map { listedVersion() }.distinctUntilChanged().drop(1).collect { resync() } },
            // Running again, whatever its version: put back over itself, it may be another
            // release (or the app check another) though the list reads the same. What was found
            // of its release is let go, so the release is verified again even when `/access`
            // says the same of it.
            repo.scope.launch {
                repo.pluginsEnabled.filter { it == VILLANET_ID }.collect {
                    api?.base?.let { b -> forgetReleases(releaseVerdicts, b); forgetReleases(releaseMissed, b) }
                    releaseJob?.cancel()
                    resync()
                }
            },
            // While a stream plays, on screen or minimised, access is asked again at least once
            // a minute: a lock or an unlink then stops it within the minute, even if the notice
            // was missed. See [askWhilePlaying].
            // This app is older than the server takes: the server closes behind the update page,
            // and nothing of it goes on meanwhile, voice or a stream. Open again, what was held
            // meanwhile is asked now, and what push owes this server is paid.
            repo.scope.launch {
                var wasClosed = false
                repo.appNeed.map { it != null }.distinctUntilChanged().collect { closed ->
                    if (closed) { voice.leave(); stop() }
                    else if (wasClosed) { resync(); c.push.payOwed(repo.server.id) }
                    wasClosed = closed
                }
            },
            // The boards and banners as they now are, kept a moment after they change.
            repo.scope.launch { combine(_boards, _banners) { b, n -> b.boards to n }.distinctUntilChanged().collect { keepPluginSoon() } },
            // Everybody's level and look, beside their names as soon as they are read.
            repo.scope.launch { combine(_levels, _looks) { l, k -> l to k }.distinctUntilChanged().drop(1).collect { derive() } },
            repo.scope.launch {
                // Playing, not merely chosen: a stream that has failed or ended asks nothing more.
                val playing = combine(playingHandle, p.state) { handle, state -> handle.takeIf { state == WhepState.Connecting || state == WhepState.Playing } }
                askWhilePlaying(playing.distinctUntilChanged(), ACCESS_CHECK_MS) { api?.let { readAccess(it) } }
            },
            // How the player does: a stream that drops is waited for. Never told in the middle of
            // what changed the player, so always in a turn of its own.
            repo.scope.launch(Dispatchers.Main) { watching.follow(p) },
        )
        features.forEach { it.attached(repo, a) }
        resync()
    }

    override fun onDetach() {
        // Voice first, while the plugin's client is still in hand to say so to the server.
        voice.detached()
        poppedClip.value = null
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        rounds?.cancel()
        rounds = null
        unknownAgain?.cancel()
        unknownAgain = null
        refusedAgain?.cancel()
        refusedAgain = null
        proofs?.cancel()
        proofs = null
        mediaHearing?.invoke()
        mediaHearing = null
        StreamService.stop()
        player?.release()
        player = null
        playingHandle.value = null
        api = null
        _outdated.value = null
        forget()
        shelf = null
        boardShelf?.close()
        boardShelf = null
        bannerShelf = null
        levelShelf = null
        lookShelf = null
        kept = null
        keptRead = null
        repo = null
    }

    /**
     * Catches up with the server in one round: the reader's access, then the snapshot and (for a
     * reader who may watch) everyone's accounts, each sent with the tag of the copy in hand, so
     * that "nothing has changed" is a few bytes back. One round at a time, and never two starting
     * within [RESYNC_GAP_MS]: see [SingleFlight].
     */
    fun resync() { rounds?.request() }

    /** [askAgain], and wait for the round: for a pull to refresh, which shows that it's working. */
    suspend fun resyncAndWait() {
        askAgain()
        rounds?.join()
    }

    /**
     * [resync] when there is a reason to think the copy in hand is behind: the socket dropped
     * since, or it's been a while. Coming back to Matty or opening the panel with the socket up
     * the whole time needs nothing read: every change was pushed.
     */
    private fun resyncIfBehind() {
        val last = rounds?.lastStart
        if (missed || _access.value == null || last == null || android.os.SystemClock.elapsedRealtime() - last > FRESH_MS) resync()
    }

    /** VillaNET's version as the server's own plugin list gives it; "" when it doesn't say. */
    private fun listedVersion(): String = repo?.webappPlugins?.value?.firstOrNull { it.id == VILLANET_ID }?.version.orEmpty()

    private suspend fun round() {
        val a = api ?: return
        // A VillaNET from before this app's contract is known by its version, before anything
        // is asked of it: it is never sent requests it would only refuse.
        val listed = listedVersion()
        if (pairState(listed, null) == PairState.TooOld) return fallBehind(listed)
        // Who is asking comes first: what else may be asked depends on the answer.
        readAccess(a)
        // Nor is a server that takes no Matty this old asked what it would only refuse.
        if (api !== a || _outdated.value != null || closed()) return
        coroutineScope {
            launch { refreshStreams() }
            launch { refreshAccounts(); accountsJob?.join() }
            launch { refreshMe() }
        }
        loadAhead(a)
    }

    /**
     * Reads [me] again: in each round, and after the reader changed something in it. Asked only of a
     * plugin that leaves the stream key out of it. False when it wasn't answered.
     */
    internal suspend fun refreshMe(): Boolean {
        val a = asking ?: return false
        if (!meOffered(_access.value?.version)) { _me.value = null; return false }
        val asked = ++meAsked
        return runCatchingCancellable { a.me() }
            .onSuccess { now ->
                // One that set out before the one already shown is behind it.
                if (api !== a || asked < meTaken) return@onSuccess
                meTaken = asked
                _meTrouble.value = null
                _me.value = now
                features.forEach { it.meShown(now) }
            }
            .onFailure { if (api === a) _meTrouble.value = it }
            .isSuccess
    }

    /**
     * Load ahead (Settings › Chat), in the round after `/access`: what the reader is likely to
     * look at next is read now, each only as often as its own rules allow. The boards (with
     * everybody's awards) if the copy is a minute old or was never read, the banners if the copy is
     * behind, and, for a reader who may watch, the clips list if it is behind, then its thumbnails
     * into the image cache, from the same round's pictures as the conversations' (the
     * repository's [ChatRepository.aheadBudget]). Only while Matty is in front with its screen shown
     * ([ChatRepository.aheadInFront]): asked again before each thumbnail, and going to the background
     * stops them.
     */
    private fun loadAhead(a: VillaNetApi) {
        val r = repo ?: return
        val now = _access.value ?: return
        if (!c.settings.value.loadAhead || !r.aheadInFront || api !== a) return
        if (!keptSeedAllowed(now, _outdated.value != null, closed())) return
        boardShelf?.lookedAt()
        if (bannersOn()) bannerShelf?.lookedAt()
        if (!now.canWatch) return
        val reading = shelf?.readAhead() ?: return
        thumbsAhead?.cancel()
        thumbsAhead = r.scope.launch {
            reading.join()
            if (api !== a || !r.aheadInFront) return@launch
            val thumbs = _clipList.value.clips.orEmpty().filter { it.thumb.isNotEmpty() }.map { a.clipThumbUrl(it.id, it.thumb) }
            if (thumbs.isNotEmpty()) c.preloads.load(thumbs, r.aheadBudget) { api === a && repo === r && r.aheadInFront && c.settings.value.loadAhead }
        }
    }

    /**
     * What the last session kept of the boards and banners goes on the shelves, once: on the
     * first answer of `/access` that lets the reader read. Through the shelves, with each copy's
     * tag and as never read, so the first look asks the server, and a copy behind the snapshot's
     * word is read again ([BoardsShelf.follow], [BannerShelf.follow]); a copy already read is newer
     * and stays.
     */
    private fun seedKept(now: VnAccess) {
        if (seeded || seeding?.isActive == true) return
        if (!keptSeedAllowed(now, _outdated.value != null, closed())) return
        val r = repo ?: return
        val a = api ?: return
        val read = keptRead
        seeding = r.scope.launch {
            val k = read?.await()
            if (api !== a) return@launch
            k?.boards?.let {
                boardShelf?.seed(it, k.boardsTag)
                boardShelf?.follow(_snapshot.value?.boards?.version)
            }
            if (bannersOn()) k?.banners?.let {
                bannerShelf?.seed(it, k.bannersTag)
                bannerShelf?.follow(_snapshot.value?.banners?.version)
            }
            seeded = true
            keepPluginSoon()
        }
    }

    /** Keeps the boards and banners as they now are, a moment later (once, however often asked), off the main thread. */
    private fun keepPluginSoon() {
        val r = repo ?: return
        val store = kept ?: return
        if (!seeded) return
        val a = api
        keptWrite?.cancel()
        keptWrite = r.scope.launch {
            delay(KEEP_SOON_MS)
            if (api !== a || !seeded) return@launch
            val boards = _boards.value.boards
            val banners = _banners.value
            if (boards == null && banners == null) return@launch
            val k = KeptPlugin(boards = boards, boardsTag = boardShelf?.heldTag, banners = banners, bannersTag = bannerShelf?.heldTag)
            withContext(Dispatchers.IO) { if (isActive) store.write(KEPT_VILLANET, KeptPlugin.serializer(), k) }
        }
    }

    /**
     * Asks who the reader is to VillaNET, and which VillaNET that is. Also the once-a-minute
     * check while a stream plays.
     */
    private suspend fun readAccess(a: VillaNetApi) {
        val needs = repo?.appNeeds
        val ticket = needs?.asking()
        try {
            val now = a.access()
            if (api !== a) return
            // The oldest Matty it takes, said to everybody (from 4.4.0; none before).
            if (needs != null && ticket != null) needs.answered(ticket, now.app?.minimum, VILLANET_ID)
            val pair = pairState(listedVersion(), now.contract)
            if (pair == PairState.TooOld) return fallBehind(now.version.ifEmpty { listedVersion() })
            _outdated.value = null
            if (pair == PairState.Newer && !newerNoted) {
                newerNoted = true
                repo?.emitNotice("This server runs Matty Plugin ${now.version}, which is newer than this app knows. Update Matty to get everything it offers.")
            }
            took(now)
        } catch (e: CancellationException) {
            throw e
        } catch (e: VillaNetException) {
            if (api !== a) return
            when (accessRefusal(e, listedVersion())) {
                AccessRefusal.SignedOut -> { stop(); repo?.client?.onUnauthorized?.invoke() }
                AccessRefusal.TooOld -> fallBehind("")
                AccessRefusal.Stands -> {}
            }
        } catch (e: Exception) {
            // Offline, or the plugin not answering: what was known stands.
        }
    }

    /** The reader's access as the server just gave it: a read, or the answer to a link or an unlink. */
    private fun took(now: VnAccess) {
        val before = _access.value
        // "unknown" means the server could not tell just now: what was known stands, and a
        // playing stream plays on until the next answer, which is asked for in a moment.
        if (now.access == "unknown" && before != null) { unknownAgain?.request(); return }
        unknownAgain?.cancel()
        val next = accessAfter(before, now)
        _access.value = next
        offerCopies(next)
        offerGifs(next)
        // A VillaNET from before banners (an admin rolled the plugin back) is asked nothing of them.
        if (!bannersOffered(next.version)) {
            bannerShelf?.clear()
            bannerCropping.value = null
        }
        // Nor of levels and looks before 4.8.0; from it, what the snapshot already said of them is read now.
        if (!levelsOffered(next.version)) levelShelf?.clear() else if (levelsOn()) levelShelf?.lookedAt()
        if (!looksOffered(next.version)) { lookShelf?.clear(); lookEditing.value = null } else if (looksOn()) lookShelf?.lookedAt()
        checkRelease(next)
        proveIfDue(next)
        // Locked out (or VillaNET switched off): the stream stops, as the web panel's does.
        watching.accessMoved(before, next)
        if (next.access == "locked" || !next.configured) stop()
        // A locked reader is shown nothing about anybody's Steam, so whatever was known goes
        // the moment access does. The clips too, which are for readers who may watch. (The
        // snapshot stays in hand, and what it said of the clips is still where they start.)
        if (!next.canWatch) { accountsJob?.cancel(); showAccounts(null, null); shelf?.clear(keepFollowing = true) } else derive()
        // And the boards, which say who has connected an account to whoever isn't locked.
        if (boardsTurned(before, next)) { if (closed()) boardShelf?.clear() else boardShelf?.startOver() }
        seedKept(next)
        features.forEach { it.accessShown(next) }
    }

    /** Pictures from other sites are asked for at the plugin first while it keeps copies ([CopiesFirst] does the asking). */
    private fun offerCopies(now: VnAccess) {
        val client = repo?.client ?: return
        val word = now.pictures
        if (word == null) client.copies.withdrawn() else client.copies.offered(pictureRoute(client), word.except)
    }

    /** The GIF picker asks the plugin while it asks Giphy itself ([ServerGifs][ceo.villa.matty.data.giphy.ServerGifs]), and Giphy otherwise. */
    private fun offerGifs(now: VnAccess) {
        val client = repo?.client ?: return
        if (now.gifSearch) client.gifs.offered(gifRoute(client)) else client.gifs.withdrawn()
    }

    /**
     * The release this server's plugin presents, verified by the app for itself: once per server,
     * version and what the server says of it, off the main thread. An unsigned release, or one
     * that does not verify, works all the same; the app only says so.
     */
    private fun checkRelease(now: VnAccess) {
        val r = repo ?: return
        val a = api ?: return
        val word = now.release
        if (word == null || now.version.isEmpty()) { _release.value = null; return }
        val version = now.version
        val key = releaseKey(a.base, version, word.state)
        releaseVerdicts[key]?.let { _release.value = it; return }
        if (releaseJob?.isActive == true) return
        val missedAt = releaseMissed[key]
        if (missedAt != null && android.os.SystemClock.elapsedRealtime() - missedAt < RELEASE_AGAIN_MS) return
        releaseJob = r.scope.launch {
            val answer = runCatchingCancellable { a.release() }.getOrNull()
            if (api !== a) return@launch
            if (answer == null) { releaseMissed[key] = android.os.SystemClock.elapsedRealtime(); return@launch }
            val verdict = withContext(Dispatchers.Default) { releaseVerdictOf(answer, version) { ceo.villa.matty.verify.ReleasePins.official() } }
            releaseVerdicts[key] = verdict
            if (api === a) _release.value = verdict
        }
    }

    /**
     * Proves this app to the server when its check is on and this session has no verdict for this
     * version ([ProofPlan]): in the background, never on the main thread, and quietly; the server's
     * verdict is taken as it comes, and with it the reader's access is asked again. A proof due
     * later (half a minute after the last, say, or a while after a try that came to nothing) has
     * `GET /access` read again then ([proofs]), which proves this app if it is still due.
     */
    private fun proveIfDue(now: VnAccess) {
        val r = repo ?: return
        val a = api ?: return
        val proofs = proofs ?: return
        val versionCode = ceo.villa.matty.BuildConfig.VERSION_CODE.toLong()
        val session = proofSession(a, r)
        if (!proofs.dueNow(session, versionCode, now.app, proving = underWay.run.value != null)) return
        val userId = r.myId
        if (userId.isEmpty()) return
        val run = underWay.begin(session) ?: return
        proofJob = r.scope.launch {
            // Recorded in the plan as it ends ([attempt]): a proof cancelled by a server switch is no try.
            val answered = try {
                proofPlan.attempt(session, versionCode, cannot = { if (api === a) _proofTrouble.value = it }) {
                    val origin = appCheckOrigin(r.client.origin)
                    val encoder = java.util.Base64.getEncoder()
                    val answer = proveOnce({ a.appChallenge().challenge }) { challenge ->
                        val chain = withContext(Dispatchers.IO) { ceo.villa.matty.verify.attestedChain(c.app, appCheckChallenge(origin, userId, challenge)) }
                        a.appAttest(VnAttestRequest(challenge, origin, chain.map { encoder.encodeToString(it) }, ownClaims(versionCode)))
                    }
                    if (api === a) {
                        _proofTrouble.value = null
                        _access.update { held ->
                            held?.copy(app = VnAppWord(held.app?.check.orEmpty(), answer.state, answer.reason, answer.development, answer.versionCode))
                        }
                        appRefusal.proved(answer.state)
                        // What push owes this server (refused for the check until now) goes now.
                        if (answer.state == APP_VERIFIED) c.push.payOwed(r.server.id)
                    }
                }
            } finally {
                underWay.end(run)
            }
            // What the server now holds for this session, and, if it requires the check, what it
            // refused until now. A try that came to nothing is made again in a while, by itself.
            if (api === a && proofs.ended(answered, session, versionCode, _access.value?.app)) resync()
        }
    }

    /**
     * The person's own "Try again" on the refusal of a server that requires the app check: what
     * was tried in this session is forgotten (a try that came to nothing, a verdict given before
     * the attestation was read, a phone that could not), so the round it starts proves this app
     * once more. So does an "unverified" verdict the server holds for this version (an admin may
     * have since accepted the certificate it failed on), once per tap; a verified one stands.
     */
    fun tryAppCheckAgain() {
        val r = repo
        val a = api
        if (r != null && a != null) proofPlan.forget(proofSession(a, r))
        resync()
    }

    /**
     * Refresh, and Try again: while the server refuses this Matty for the app check, or holds no
     * verdict for it while its check is on ([refreshProves]), [tryAppCheckAgain]; otherwise [resync].
     */
    fun askAgain() {
        if (refreshProves(_appRefused.value, _access.value?.app)) tryAppCheckAgain() else resync()
    }

    /** Settings' Check again: the release is verified afresh, and this app proved again where [askAgain] would. */
    override fun checkAgain() {
        api?.base?.let { b -> forgetReleases(releaseVerdicts, b); forgetReleases(releaseMissed, b) }
        releaseJob?.cancel()
        askAgain()
    }

    override fun ongoing(): ceo.villa.matty.plugins.Ongoing? {
        val inVoice = voice.state.value != VoiceStatus.Idle
        val watching = playingHandle.value != null
        return if (inVoice || watching) ceo.villa.matty.plugins.Ongoing(inVoice, watching) else null
    }

    /**
     * What an answer of [a]'s said of the app check, on whichever thread it came: [refused] is the
     * server's sentence for a request it refused `app_unverified`, null for an answer to a route the
     * check gates. Applied on the main thread, in the order heard: see [appRefusal].
     */
    private fun appCheckHeard(a: VillaNetApi, refused: String?) {
        val r = repo ?: return
        appRefusal.heard(refused) { apply -> r.scope.launch { if (api === a) apply() } }
    }

    /**
     * A request of [a]'s was refused for this app being older than the server takes, with the
     * server's [sentence]: the server closes behind the update page (see [ChatRepository.appNeeds]).
     */
    private fun outdatedHeard(a: VillaNetApi, sentence: String?) {
        val r = repo ?: return
        r.scope.launch { if (api === a) r.appNeeds.refused(sentence, VILLANET_ID) }
    }

    /**
     * The update page's own read of `GET /access` for [r] (as it appears, when Matty comes back to
     * the front, and Check again): its answer says whether this version is taken now. These reads
     * are at least [APP_CHECK_GAP_MS] apart. While the module is not attached to [r], the server's
     * plugin list is read again instead: the module attaches when it lists the plugin and reads
     * `/access` then, and a list without the plugin opens the server.
     */
    suspend fun checkAppVersion(r: ChatRepository) {
        delay(appCheckPace.claim())
        val a = api
        if (a == null || repo !== r) r.refreshPlugins() else readAccess(a)
    }

    private val appCheckPace = ReadPace(APP_CHECK_GAP_MS, android.os.SystemClock::elapsedRealtime)

    /** Whether a proof is on its way for this server. */
    @Composable
    internal fun proving(): Boolean = underWay.run.collectAsState().value != null

    /** This session at this server: the server's address and a digest of the session's token. */
    private fun proofSession(a: VillaNetApi, r: ChatRepository): String =
        a.base + "|" + ceo.villa.matty.verify.sha256Colons(r.client.token.orEmpty().toByteArray())

    /** What the app reads of itself, sent beside the proof as its own word (the server never decides by it). */
    private fun ownClaims(versionCode: Long): VnAppClaims {
        val record = ceo.villa.matty.verify.SelfCheck.record
        return VnAppClaims(
            packageName = c.app.packageName,
            versionCode = versionCode,
            currentSigner = record?.current?.singleOrNull().orEmpty(),
            history = record?.history.orEmpty(),
            hybrid = record != null && record.currentIsMlDsa && record.history.size >= 2,
        )
    }

    /** What the app found of the plugin's release and of itself here: in Settings, Verification, and as marks in the panel's menu. */
    @Composable
    override fun checks(): List<ceo.villa.matty.plugins.PluginCheck> {
        val found by release.collectAsState()
        val a by access.collectAsState()
        val proving = proving()
        val trouble by _proofTrouble.collectAsState()
        return listOfNotNull(
            found?.let { releaseCheck(it, a) },
            appCheck(a?.app, trouble, proving, ceo.villa.matty.BuildConfig.VERSION_CODE.toLong()),
        )
    }

    /**
     * Whether the server is closed to this version of the app (see [ChatRepository.appNeed]):
     * nothing its plugin would refuse is asked meanwhile.
     */
    private fun closed(): Boolean = repo?.appNeed?.value != null

    private fun fallBehind(version: String) {
        stop()
        forget()
        _outdated.value = version
    }

    /**
     * Who's playing what on Steam. Only for a reader who may watch: see [took]. With the tag of
     * the answer in hand, nearly always nothing has changed, and the server says just that.
     */
    fun refreshAccounts() {
        val r = repo ?: return
        val a = api ?: return
        // Not while the server is closed to this version: the round that opens it reads them.
        if (closed()) return
        if (_access.value?.canWatch != true) { accountsJob?.cancel(); showAccounts(null, null); return }
        // The newest read wins: a burst of events (or a refresh racing one) is one answer.
        accountsJob?.cancel()
        accountsStale = false
        // The one more try a failed read asked for: if this fails too, it asks for no other.
        val retry = accountsRetryAsked
        accountsRetryAsked = false
        accountsJob = r.scope.launch {
            val held = if (_accounts.value != null) accountsTag else null
            runCatchingCancellable { a.accounts(held) }
                .onSuccess { fresh -> if (api === a && fresh != null) showAccounts(fresh.value, fresh.tag) }
                .onFailure { e ->
                    if (api !== a) return@onFailure
                    // Refused (locked since): nothing to show.
                    if (!worthAnotherTry(e)) showAccounts(null, null)
                    // Offline or a hiccup: what was known stands, and it is asked once more, in
                    // the next round, so that one failed read doesn't leave a "Streaming" that
                    // has ended standing until some other event.
                    else if (!retry) { accountsRetryAsked = true; resync() }
                }
        }
    }

    /**
     * Reads the snapshot again, saying which one is in hand: after a reconnect, on the safety
     * poll, nothing has usually changed, and the server says so without sending it. False when
     * the plugin didn't answer.
     */
    suspend fun refreshStreams(): Boolean {
        val a = api ?: return false
        val held = if (_snapshot.value != null) snapshotTag else null
        val place = order.reading()
        return runCatchingCancellable { a.streams(held) }
            .onSuccess { fresh ->
                if (api !== a) return@onSuccess
                // Never backwards: a push of a later poll that landed while this was in flight is
                // newer, and so is one of the same poll that was shown after this started.
                val current = _snapshot.value?.fetchedAt ?: 0
                if (fresh != null && (fresh.value.fetchedAt > current || (fresh.value.fetchedAt == current && order.mayShowRead(place)))) {
                    order.showed(place)
                    show(fresh.value, fresh.tag)
                }
                _error.value = null
                _appRefused.value = null
                _snapshot.value?.let { stopIfEnded(it) }
            }
            .onFailure {
                if (api === a) {
                    _error.value = it.message
                    if (it is VillaNetException && it.code == VillaNetApi.APP_UNVERIFIED) _appRefused.value = it.serverMessage ?: it.message
                }
            }
            .isSuccess
    }

    override fun onEvent(name: String, event: WsEvent) {
        if (_outdated.value != null) return
        when (name) {
            "streams" -> event.data.str("payload")?.let { payload ->
                // The tag rides with the push, quoted as an entity tag is.
                val tag = event.data.str("tag")?.takeIf { it.isNotEmpty() }?.let { "\"$it\"" }
                val place = order.pushed()
                // Minimised with nothing playing and nobody in voice, nobody is looking and nothing
                // depends on it: the newest push is kept as it came and decoded when Matty is next
                // looked at. (In voice, the call's notification names the channel from it.)
                if (repo?.appInForeground == false && playingHandle.value == null && !voice.active) heldPush = HeldPush(payload, tag, place)
                else decode(payload, tag, place)
            }
            // What the server holds about the reader may have changed: their access, or one of
            // their connected accounts; or, sent to everybody, the server's name for the plugin.
            // What it carries is never what unlocks anybody: the answer is asked for.
            "me" -> resync()
            // Somebody's Steam changed (their game, their connection): read everyone's again,
            // now if anybody is looking, otherwise on coming back.
            "accounts" -> if (repo?.appInForeground == false) accountsStale = true else refreshAccounts()
            else -> features.forEach { it.event(name, event) }
        }
    }

    /**
     * A pushed snapshot: decoded off the main thread (it's the whole thing, every time), shown on
     * it, in the order the pushes arrived ([place]): never one after a push that came later.
     */
    private fun decode(payload: String, tag: String?, place: Long) {
        val a = api
        repo?.scope?.launch(Dispatchers.Default) {
            val pushed = runCatching { MattermostJson.decodeFromString(VnSnapshot.serializer(), payload) }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main.immediate) {
                if (api !== a || _outdated.value != null || !order.mayShowPush(place) || pushed.fetchedAt < (_snapshot.value?.fetchedAt ?: 0)) return@withContext
                order.showed(place)
                show(pushed, tag)
                stopIfEnded(pushed)
            }
        }
    }

    /**
     * The Plugins screen opened: `/access` is read in a round of reads ([resync], paced as every
     * round is), so that the update line says what the server says now. Whether Install can work
     * changes with settings the plugin sends no event about. The end of an install made before
     * (installed, or why it failed) is no longer said: it answered the tap that got it.
     */
    override fun onPluginsShown() {
        installer?.installer?.forgetEnd()
        resync()
    }

    override fun onForeground(foreground: Boolean) {
        // Minimised, a stream plays on for its sound: its picture, which nobody can see, is no
        // longer decoded after a moment, and is back when Matty is.
        player?.pictureWanted = foreground
        features.forEach { it.foreground(foreground) }
        // Nothing is fetched ahead in the background.
        if (!foreground) thumbsAhead?.cancel()
        if (foreground) {
            heldPush?.let { p -> heldPush = null; decode(p.payload, p.tag, p.place) }
            voice.foreground()
            if (accountsStale) refreshAccounts()
            if (!closed()) shelf?.lookedAt()
            // The boards changed while nobody was looking, and there is a copy to bring up to
            // date; a copy that is merely old waits for somebody to open a board or a profile.
            if (_outdated.value == null && !closed()) boardShelf?.cameBack()
            // Levels and looks whose word moved while Matty was away.
            levelShelf?.cameBack()
            lookShelf?.cameBack()
            resyncIfBehind()
        }
        // Minimised (or the screen off) with a stream on: it keeps playing, held up by
        // StreamService and its notification. Only if Android wouldn't let that start does
        // leaving the app stop the stream, as closing the panel does on the web.
        else if (playingHandle.value != null && !StreamService.running) stop()
        // And one that ended meanwhile is let go now, whatever was on screen.
        else _snapshot.value?.let { stopIfEnded(it) }
    }

    fun setVisible(on: Boolean) {
        visible.update { (it + if (on) 1 else -1).coerceAtLeast(0) }
        // The panel closing in the very frame its stream ended: nothing else would stop it now.
        if (on) resyncIfBehind() else if (visible.value == 0) _snapshot.value?.let { stopIfEnded(it) }
        // The panel has a Boards tab: by the time it is chosen, the boards are in hand.
        if (on) boardsLookedAt()
    }

    /**
     * A profile or the panel has opened: the boards are asked about again if the copy is a minute
     * old or was never read. Nothing while the server's VillaNET is too old for this app, which
     * is never asked anything, nor while the server is closed to this version.
     */
    fun boardsLookedAt() { if (_outdated.value == null && !closed()) boardShelf?.lookedAt() }

    /**
     * A profile is open: [boardsLookedAt], and while it stays open with nothing to show because
     * that read failed, asked again now and then. Returns only when cancelled (the profile closing).
     */
    suspend fun boardsProfileOpen() { boardShelf?.profileOpen { _outdated.value == null && !closed() } }

    /** The Boards tab is on screen, or has left it: while it is, the boards are read each minute. */
    fun boardsShown(on: Boolean) { boardShelf?.shown(on) }

    fun reloadBoards() { boardShelf?.reload() }

    /** Whether this server's VillaNET keeps banners: in step with this app, and 3.7.0 or newer. */
    internal fun bannersOn(): Boolean = _outdated.value == null && bannersOffered(_access.value?.version)

    /** A profile is open: who has a banner is read if the copy is behind. Returns only when cancelled. */
    suspend fun bannersProfileOpen() { bannerShelf?.profileOpen() }

    /** Whether the part of a GIF banner that shows can be kept: VillaNET 3.8.0 or newer. */
    internal fun bannerCropOn(): Boolean = bannersOn() && bannerCropOffered(_access.value?.version)

    /**
     * A picture picked for the reader's banner goes to the crop screen first: a still always (it
     * is cut on the phone, which needs nothing of the server), decoded for a screen whose longer
     * side is [screenPixels]; a GIF when VillaNET keeps its crop. A GIF otherwise (or one with no
     * part VillaNET would keep) is sent as it is, as before there was a choice.
     */
    internal fun pickedBanner(cr: android.content.ContentResolver, uri: android.net.Uri, screenPixels: Int) =
        bannerAction(BANNER_SET_FAILED, repo?.myId.orEmpty()) { a, r ->
            fun refused(text: String) {
                bannerTrouble.value = r.myId to text
                r.emitNotice(text)
            }
            when (val gif = withContext(Dispatchers.IO) { readBannerGif(cr, uri) }) {
                is PreparedBanner.Refused -> refused(gif.text)
                is PreparedBanner.Ready -> {
                    val size = gifScreenSize(gif.bytes)
                    if (size != null && bannerCropOn() && gifCropPossible(size.first, size.second)) {
                        if (api === a) bannerCropping.value = BannerCropSession(r.myId, null, null, gif.bytes, size.first, size.second)
                    } else {
                        val set = a.setBanner(gif.bytes, gif.type)
                        if (api === a) bannerShelf?.took(r.myId, set.takeIf { it.v.isNotEmpty() })
                    }
                }
                null -> {
                    val preview = withContext(Dispatchers.IO) { decodeBannerPreview(cr, uri, screenPixels) }
                    if (preview == null) refused(BANNER_UNREADABLE)
                    else if (api === a) bannerCropping.value = BannerCropSession(r.myId, uri, preview, null, preview.width, preview.height)
                }
            }
        }

    /**
     * Adjust: the reader's GIF banner as it is stored, on the crop screen from the part showing
     * now. Only the crop is sent back.
     */
    internal fun adjustBanner() = bannerAction(BANNER_ADJUST_FAILED, repo?.myId.orEmpty()) { a, r ->
        val mine = _banners.value?.people?.get(r.myId)?.takeIf { it.v.isNotEmpty() && it.type == "image/gif" } ?: return@bannerAction
        if (!bannerCropOn()) return@bannerAction
        val bytes = a.bannerBytes(r.myId, mine.v)
        val size = gifScreenSize(bytes)?.takeIf { (w, h) -> gifCropPossible(w, h) }
        if (size == null) {
            bannerTrouble.value = r.myId to BANNER_NOT_ADJUSTABLE
            r.emitNotice(BANNER_NOT_ADJUSTABLE)
            return@bannerAction
        }
        if (api === a) bannerCropping.value = BannerCropSession(r.myId, null, null, bytes, size.first, size.second, adjusting = true, start = bannerCropOf(mine.crop), v = mine.v)
    }

    /** Cancel or Back on the crop screen: nothing is sent, and nothing changes. */
    internal fun cancelBannerCrop(s: BannerCropSession) {
        if (bannerCropping.value === s) bannerCropping.value = null
    }

    /**
     * Use on the crop screen: a still is cut to the part chosen and sent; a GIF is sent as it is
     * with that part (or, adjusting, only the part). The screen stays until the server has
     * taken it, and on a failure says why with the picture still there; adjusting a banner that
     * has changed or gone since, it closes instead (see [bannerUseRefusalCloses]), the sentence
     * said on the profile, and the list is read again.
     */
    internal fun useBannerCrop(s: BannerCropSession) {
        if (s.shape === ROW_SHAPE) return useLookCrop(s)
        val chosen = s.rect
        // Adjusting and nothing moved: there is nothing to send.
        if (s.adjusting && chosen == null) return cancelBannerCrop(s)
        val cr = c.app.contentResolver
        val failed: (String, Exception) -> Unit = { text, e ->
            if (bannerUseRefusalCloses((e as? VillaNetException)?.code.orEmpty(), s.adjusting)) {
                cancelBannerCrop(s)
                bannerShelf?.behind()
            } else {
                s.trouble = text
            }
        }
        bannerAction(if (s.adjusting) BANNER_ADJUST_FAILED else BANNER_SET_FAILED, s.userId, onFailure = failed) { a, r ->
            s.trouble = null
            val crop = chosen?.let { wireCrop(it) }
            if (s.gif != null && crop != null && !cropAccepted(crop, s.width, s.height)) {
                s.trouble = BANNER_PART_REFUSED
                return@bannerAction
            }
            val set = when {
                s.gif == null -> when (val picture = withContext(Dispatchers.IO) { prepareBanner(cr, s.uri!!, chosen, webp = webpTaken(_snapshot.value)) }) {
                    is PreparedBanner.Refused -> {
                        s.trouble = picture.text
                        bannerTrouble.value = r.myId to picture.text
                        return@bannerAction
                    }
                    is PreparedBanner.Ready -> a.setBanner(picture.bytes, picture.type)
                }
                s.adjusting -> a.setBannerCrop(crop, s.v)
                // A VillaNET rolled back from under the screen keeps no crop: the GIF goes as before.
                else -> a.setBanner(s.gif, "image/gif", crop?.takeIf { bannerCropOn() })
            }
            cancelBannerCrop(s)
            if (api === a) bannerShelf?.took(r.myId, set.takeIf { it.v.isNotEmpty() })
        }
    }

    /** Takes the reader's own banner away. */
    internal fun removeMyBanner() = bannerAction(BANNER_REMOVE_FAILED, repo?.myId.orEmpty()) { a, r ->
        a.removeMyBanner()
        if (api === a) bannerShelf?.took(r.myId, null)
    }

    /** A system admin taking [userId]'s banner away. */
    internal fun removeBanner(userId: String) = bannerAction(BANNER_REMOVE_FAILED, userId) { a, _ ->
        a.removeBanner(userId)
        if (api === a) bannerShelf?.took(userId, null)
    }

    // ---- the reader's look ----------------------------------------------------------------------

    /** The look editor opens on [part] of the reader's look as saved (or nothing). */
    internal fun editLook(part: LookPart) {
        if (!looksOn()) return
        lookTrouble.value = null
        lookPart.value = part
        lookEditing.value = draftOf(_looks.value?.people?.get(repo?.myId.orEmpty()))
    }

    /** The editor closed: what was chosen and not saved goes. */
    internal fun closeLookEditor() {
        lookEditing.value = null
        lookTrouble.value = null
    }

    /**
     * Save in the editor: the colours chosen go to the server, which makes them readable. Taken,
     * the look shows at once and the editor closes; what goes wrong is said in the editor, which
     * stays open.
     */
    internal fun saveLook(draft: LookDraft) = lookAction(LOOK_SAVE_FAILED) { a, r ->
        val picture = _looks.value?.people?.get(r.myId)?.picture != null
        val saved = savedReadably(draft.background, picture) { a.setLook(lookBody(draft.copy(background = it))) }
        if (api !== a) return@lookAction
        lookShelf?.took { held -> lookTaken(held, r.myId, saved) }
        if (lookEditing.value == draft) lookEditing.value = null
    }

    /** Reset on Your profile: the reader's colours go, and then the picture behind their name, when there is one. */
    internal fun resetMyLook() = lookAction(LOOK_REMOVE_FAILED) { a, r ->
        a.clearLook()
        if (api !== a) return@lookAction
        val picture = _looks.value?.people?.get(r.myId)?.picture
        lookShelf?.took { held -> lookTaken(held, r.myId, picture?.let { VnLook(picture = it) }) }
        if (picture == null) return@lookAction
        a.removeLookPicture()
        if (api === a) lookShelf?.took { held -> lookTaken(held, r.myId, null) }
    }

    /** A system admin taking [userId]'s look and picture away. */
    internal fun removeLook(userId: String) = lookAction(LOOK_REMOVE_FAILED) { a, _ ->
        a.removeLook(userId)
        if (api === a) lookShelf?.took { held -> lookTaken(held, userId, null) }
    }

    /**
     * A picture picked to go behind the reader's name goes to the crop screen in the row's shape,
     * as a banner's does ([pickedBanner]): a still always, a GIF when it has a part the server keeps.
     */
    internal fun pickedLookPicture(cr: android.content.ContentResolver, uri: android.net.Uri, screenPixels: Int) = lookAction(LOOK_PICTURE_FAILED, OwnChange.Picture) { a, r ->
        if (!lookPicturesOn()) return@lookAction
        // A notice too: the page that says it may have been left while the picture was read.
        fun refused(text: String) {
            lookTrouble.value = text
            r.emitNotice(text)
        }
        when (val gif = withContext(Dispatchers.IO) { readBannerGif(cr, uri, ROW_SHAPE) }) {
            is PreparedBanner.Refused -> refused(gif.text)
            is PreparedBanner.Ready -> {
                val size = gifScreenSize(gif.bytes)
                if (size != null && gifCropPossible(size.first, size.second, ROW_SHAPE)) {
                    if (api === a) bannerCropping.value = BannerCropSession(r.myId, null, null, gif.bytes, size.first, size.second, shape = ROW_SHAPE)
                } else {
                    sendLookPicture(a, r, gif.bytes, gif.type)
                    if (api === a) lookShelf?.behind()
                }
            }
            null -> {
                val preview = withContext(Dispatchers.IO) { decodeBannerPreview(cr, uri, screenPixels, ROW_SHAPE) }
                if (preview == null) refused(BANNER_UNREADABLE)
                else if (api === a) bannerCropping.value = BannerCropSession(r.myId, uri, preview, null, preview.width, preview.height, shape = ROW_SHAPE)
            }
        }
    }

    /** Adjust: the reader's GIF behind their name as it is stored, on the crop screen from the part showing now. */
    internal fun adjustLookPicture() = lookAction(LOOK_PICTURE_FAILED, OwnChange.Picture) { a, r ->
        if (!lookPicturesOn()) return@lookAction
        val mine = _looks.value?.people?.get(r.myId)?.picture?.takeIf { it.v.isNotEmpty() && it.type == "gif" } ?: return@lookAction
        val bytes = a.lookPictureBytes(r.myId, mine.v)
        val size = gifScreenSize(bytes)?.takeIf { (w, h) -> gifCropPossible(w, h, ROW_SHAPE) }
        if (size == null) {
            lookTrouble.value = BANNER_NOT_ADJUSTABLE
            r.emitNotice(BANNER_NOT_ADJUSTABLE)
            return@lookAction
        }
        if (api === a) bannerCropping.value = BannerCropSession(
            r.myId, null, null, bytes, size.first, size.second, adjusting = true, start = bannerCropOf(mine.crop), v = mine.v, shape = ROW_SHAPE,
        )
    }

    /** Sends the picture behind the reader's name, past an older plugin's refusal of the background they have saved ([sentOverReadable]). */
    private suspend fun sendLookPicture(a: VillaNetApi, r: ChatRepository, bytes: ByteArray, type: String, crop: WireCrop? = null) = sentOverReadable(
        saved = { a.looks()?.value?.people?.get(r.myId)?.background },
        save = { a.setLook(lookBackgroundBody(it)) },
    ) { a.setLookPicture(bytes, type, crop) }

    /** Use on the crop screen for the picture behind the reader's name: as [useBannerCrop] does for a banner. */
    private fun useLookCrop(s: BannerCropSession) {
        val chosen = s.rect
        if (s.adjusting && chosen == null) return cancelBannerCrop(s)
        val cr = c.app.contentResolver
        val failed: (String, Exception) -> Unit = { text, e ->
            if (bannerUseRefusalCloses((e as? VillaNetException)?.code.orEmpty(), s.adjusting)) {
                cancelBannerCrop(s)
                lookShelf?.behind()
            } else {
                s.trouble = text
            }
        }
        lookAction(LOOK_PICTURE_FAILED, OwnChange.Picture, onFailure = failed) { a, r ->
            s.trouble = null
            val crop = chosen?.let { wireCrop(it) }
            if (s.gif != null && crop != null && !cropAccepted(crop, s.width, s.height, ROW_SHAPE)) {
                s.trouble = BANNER_PART_REFUSED
                return@lookAction
            }
            when {
                s.gif == null -> when (val picture = withContext(Dispatchers.IO) { prepareBanner(cr, s.uri!!, chosen, ROW_SHAPE, webp = webpTaken(_snapshot.value)) }) {
                    is PreparedBanner.Refused -> { s.trouble = picture.text; return@lookAction }
                    is PreparedBanner.Ready -> sendLookPicture(a, r, picture.bytes, picture.type)
                }
                s.adjusting -> a.setLookPictureCrop(crop, s.v)
                else -> sendLookPicture(a, r, s.gif, "image/gif", crop)
            }
            cancelBannerCrop(s)
            if (api === a) lookShelf?.behind()
        }
    }

    /** Takes the picture behind the reader's name away. */
    internal fun removeLookPicture() = lookAction(LOOK_PICTURE_REMOVE_FAILED, OwnChange.Picture) { a, r ->
        a.removeLookPicture()
        if (api === a) lookShelf?.took { held -> lookTaken(held, r.myId, held?.people?.get(r.myId)?.copy(picture = null)) }
    }

    /** [held] with [userId]'s look made [look] (taken away with null, or one with nothing in it). */
    private fun lookTaken(held: VnLooks?, userId: String, look: VnLook?): VnLooks {
        val copy = held ?: VnLooks()
        val keep = look?.takeIf { it != VnLook() }
        return copy.copy(people = if (keep == null) copy.people - userId else copy.people + (userId to keep))
    }

    /**
     * One change to the reader's look, as [bannerAction] makes one to a banner, and one at a time
     * with those (a picture on its way is a picture on its way): its failure is said where the look
     * is changed ([lookTrouble]). [what]: the part of it that is changed.
     */
    private fun lookAction(failure: String, what: OwnChange = OwnChange.Look, onFailure: (String, Exception) -> Unit = { _, _ -> }, work: suspend (VillaNetApi, ChatRepository) -> Unit) {
        val r = repo ?: return
        val a = api?.takeIf { looksOn() } ?: return
        if (_bannerBusy.value) return
        _bannerBusy.value = true
        _changing.value = what
        lookTrouble.value = null
        r.launchAction(failure) {
            try {
                work(a, r)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (api === a) r.failureText(failure, e).let { text ->
                    lookTrouble.value = text
                    onFailure(text, e)
                }
                throw e
            } finally {
                _bannerBusy.value = false
                _changing.value = null
            }
        }
    }

    /**
     * One change to a banner, through the session's scope ([ChatRepository.launchAction]), so
     * that closing the sheet doesn't cut it short and a failure is told with the server's sentence.
     */
    private fun bannerAction(failure: String, whose: String, onFailure: (String, Exception) -> Unit = { _, _ -> }, work: suspend (VillaNetApi, ChatRepository) -> Unit) {
        val r = repo ?: return
        val a = api?.takeIf { bannersOn() } ?: return
        if (_bannerBusy.value) return
        _bannerBusy.value = true
        _changing.value = OwnChange.Banner
        bannerTrouble.value = null
        r.launchAction(failure) {
            try {
                work(a, r)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (api === a) r.failureText(failure, e).let { text ->
                    bannerTrouble.value = whose to text
                    onFailure(text, e)
                }
                throw e
            } finally {
                _bannerBusy.value = false
                _changing.value = null
            }
        }
    }

    fun play(handle: String) {
        watching.started(handle)
        // Beside a call, heard on the speaker: the microphone is muted (the echo canceller can't hear the stream).
        voice.streamStarting()
        player?.play(handle)
        playingHandle.value = handle
        // So it can carry on with Matty minimised. (It takes itself down when the stream stops.)
        StreamService.start(c.app)
    }

    fun stop() {
        val was = playingHandle.value != null
        player?.stop()
        playingHandle.value = null
        watching.stopped()
        StreamService.stop()
        if (was) voice.streamStopped()
    }

    /** Null on success, otherwise what to tell the user (offline, server refused…). */
    suspend fun link(token: String): String? {
        val a = api ?: return VillaNetApi.notAnswering(shownName)
        val clean = VillaNetApi.cleanToken(token)
        if (clean.isEmpty()) return "Paste your bearer token first."
        return changeLink(a) { a.link(clean) }
    }

    /** The server has answered with the reader's bearer token, and counts it as seen from then on. */
    internal fun tokenAnswered() = _access.update { held -> held?.copy(publishKey = held.publishKey?.copy(replaced = false)) }

    /**
     * Has the server make the reader a bearer token and link its stream: null once it is linked, else
     * what to say. A refusal that means the offer no longer stands has the reader's access read again.
     */
    internal suspend fun setUpStreaming(): String? {
        val a = asking ?: return VillaNetApi.notAnswering(shownName)
        return changeLink(a) {
            try {
                a.setUpStreaming()
            } catch (e: VillaNetException) {
                if (api === a && offerOver(e.code)) resync()
                throw e
            }
        }
    }

    suspend fun unlink(): String? {
        val a = api ?: return VillaNetApi.notAnswering(shownName)
        watching.unlinking(true)
        // Somebody who is let in as well goes on watching: a stream only stops where the lock closes ([took]).
        return changeLink(a) { a.unlink() }.also { if (it != null) watching.unlinking(false) }
    }

    /**
     * A link or an unlink. The answer says what the reader's access is now, so the lock opens (or
     * closes) on the answer itself; the snapshot and the accounts follow from the round the
     * server's own event about the change starts, or this one if that never comes.
     */
    private suspend fun changeLink(a: VillaNetApi, write: suspend () -> VnAccess): String? = try {
        val answer = write()
        // Still the server it was asked of: an answer that arrives after a switch to another
        // server says nothing about the reader there.
        if (api === a) {
            took(answer)
            resync()
        }
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: VillaNetException) {
        // The server's own sentence: it words every refusal, and no copy of them is kept here.
        VillaNetApi.lockCopy(e.serverMessage, shownName)
    } catch (e: Exception) {
        VillaNetApi.lockCopy(null, shownName)
    }

    /**
     * A shared clip's card is on screen ([on]) or has left it. While it's there its clip is asked
     * about, in batches with the other cards, and again when the clips change: see [ClipShelf].
     * Only for a reader who may watch; nobody else is given cards.
     */
    fun cardShown(clipId: String, on: Boolean) {
        if (on) shelf?.show(clipId) else shelf?.hide(clipId)
    }

    /** The Clips tab is on screen ([on]) or has left it: its list is read when it's behind. */
    fun clipsShown(on: Boolean) { shelf?.showList(on) }

    /** Reads the list of clips again, whatever is in hand. */
    fun reloadClips() { shelf?.reloadList() }

    /**
     * One clip, read fresh for the viewer. What came of asking is told apart: found, gone (only
     * when the server says so), locked, or not answered, which says nothing about the clip.
     */
    internal suspend fun openClip(clipId: String): ClipOpen {
        // A VillaNET too old for this app is asked nothing (the panel says so instead).
        val a = api?.takeIf { _outdated.value == null } ?: return ClipOpen.Failed(VillaNetApi.notAnswering(shownName))
        // What the reader has done to the clips so far: a vote or a report from here on may not be in the answer.
        val asked = shelf?.deeds ?: 0
        return runCatchingCancellable { a.clip(clipId) }.fold(
            onSuccess = { clip -> ClipOpen.Found((if (api === a) shelf?.took(clip, asked) else null) ?: clip) },
            onFailure = { e -> clipOpenOf(e).also { if (it is ClipOpen.Gone && api === a) shelf?.gone(clipId) } },
        )
    }

    suspend fun vote(clipId: String, up: Boolean): VnVote {
        val v = (api?.takeIf { _outdated.value == null } ?: throw java.io.IOException("$shownName isn't available")).vote(clipId, up)
        // The same count in the list, the viewer and the card.
        shelf?.voted(clipId, v)
        return v
    }

    /** Reports a clip to the server's admins; a refusal throws with the server's sentence. */
    internal suspend fun reportClip(clipId: String) {
        val a = api?.takeIf { _outdated.value == null } ?: throw java.io.IOException("$shownName isn't available")
        a.reportClip(clipId)
        if (api === a) shelf?.reported(clipId)
    }

    /**
     * Deletes a clip for everybody, by whichever route takes this reader's word for it (see
     * [clipDeletedAsAdmin]); a refusal throws with the server's sentence. The list and the cards
     * of it in chats say so at once.
     */
    internal suspend fun deleteClip(clip: VnClip) {
        val a = asking ?: throw java.io.IOException("$shownName isn't available")
        val admin = repo?.me?.value?.isSystemAdmin == true
        if (clipDeletedAsAdmin(clip, _access.value, admin)) a.deleteClipAsAdmin(clip.id) else a.deleteClip(clip.id)
        if (api === a) shelf?.gone(clip.id)
    }

    /** The newest clip the reader has seen on [serverId], kept on this phone. */
    internal fun clipsSeen(serverId: String): ClipsSeen = c.clipsSeen(serverId)

    /** Takes frames out of videos, for a clip's picture. */
    internal val stills get() = c.videoStills

    /** The clips coming down now, by id, with how far each has got (0 to 100). */
    private val _clipDownloads = MutableStateFlow<Map<String, Int>>(emptyMap())
    internal val clipDownloads: StateFlow<Map<String, Int>> = _clipDownloads

    /** The download of each of them, to cancel it by. */
    private val clipDownloadJobs = HashMap<String, Job>()

    /**
     * Downloads [clip] to Movies/Matty, on the session's scope (closing the viewer does not stop
     * it; signing out and [cancelDownload] do), one download per clip at a time. "Saved to
     * Movies/Matty." at the end; a refusal is said with the server's sentence.
     */
    internal fun downloadClip(clip: VnClip) {
        val r = repo ?: return
        val a = api?.takeIf { _outdated.value == null && !closed() } ?: return
        if (!clipDownloadShown(clip, _access.value) || clip.id in _clipDownloads.value) return
        _clipDownloads.update { it + (clip.id to 0) }
        r.launchAction(CLIP_DOWNLOAD_FAILED) {
            val job = kotlinx.coroutines.currentCoroutineContext()[Job]!!
            clipDownloadJobs[clip.id] = job
            try {
                a.downloadClip(clip.id) { name, length, body ->
                    val saved = c.downloader.saveClip(name, length, body, { p -> if (job.isActive) _clipDownloads.update { m -> if (clip.id in m) m + (clip.id to p) else m } }) { job.isActive }
                    // Cancelled as the last of it was written: it goes all the same.
                    if (!job.isActive) runCatching { c.app.contentResolver.delete(saved, null, null) }
                }
                if (api === a) r.emitNotice(CLIP_SAVED)
            } catch (e: Exception) {
                // Cancelled on the way, whatever the broken-off read made of it: no failure to tell.
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                throw e
            } finally {
                // Cancelled and started again, the button counts the new one: it isn't this one's to clear.
                if (clipDownloadJobs[clip.id] === job) {
                    clipDownloadJobs -= clip.id
                    _clipDownloads.update { it - clip.id }
                }
            }
        }
    }

    /** Stops the download of clip [id], quietly: what had come of the file goes, and the button offers Download again. */
    internal fun cancelDownload(id: String) {
        val job = clipDownloadJobs.remove(id) ?: return
        _clipDownloads.update { it - id }
        job.cancel()
    }

    /** When this server's plugin last saw [userId] connected: see [lastSeenAnswer]. */
    override suspend fun lastSeen(userId: String): Long? {
        val a = api?.takeIf { _outdated.value == null && !closed() } ?: return null
        return lastSeenAnswer(_access.value, userId) { a.seen(it) }
    }

    /** Whether a tap on a Twitch live plays it inside Matty now, for this reader: see [twitchInAppFor]. */
    internal fun twitchHere(): Boolean = _outdated.value == null && twitchInAppFor(_snapshot.value, _access.value)

    /** [twitchHere], followed. */
    @Composable
    internal fun twitchHereNow(): Boolean {
        val snap by snapshot.collectAsState()
        val me by access.collectAsState()
        val theirs by outdated.collectAsState()
        return theirs == null && twitchInAppFor(snap, me)
    }

    /**
     * A tap on Twitch live [s] (the live list, a profile's card): its screen inside Matty when
     * [twitchHere], otherwise the channel outside, on Twitch or in OpenTubeX ([openOutside]).
     */
    internal fun openTwitch(host: PluginHost, s: VnStream) {
        val channel = twitchChannelUrl(s.twitchLogin) ?: return
        if (twitchHere()) host.openPanel(VILLANET_ID, mapOf(TWITCH_ARG to s.twitchLogin, TWITCH_NAME_ARG to s.name))
        else openOutside(c.app, channel)
    }

    /**
     * Asks for the page that plays [login] inside Matty: its address on this app's own server, or
     * null when the server names another host to Twitch (the player would refuse there), and
     * Twitch is to open outside instead. A refusal throws with the server's sentence.
     */
    internal suspend fun twitchPage(login: String): okhttp3.HttpUrl? {
        val a = api?.takeIf { _outdated.value == null && !closed() } ?: throw java.io.IOException(VillaNetApi.notAnswering(shownName))
        val answer = a.twitchWatch(login)
        return twitchPlayerAddress(a.base.toHttpUrl(), answer)
    }

    /** Matty's composer runs this: a bare Broadcast Box token about to be posted is stopped. */
    override fun checkOutgoing(text: String): String? =
        if (VillaNetApi.looksLikeToken(text)) "That looks like your bearer token. Paste it into the unlock bar in the $shownName panel instead." else null

    override fun panelArgsForLink(path: String): Map<String, String>? = panelArgsOf(path)


    override val panel = PluginPanel(PRODUCT_NAME, Icons.Outlined.LiveTv) { host, args, onClose ->
        // The voice screen is a page of the panel's route: the notification, the bar and the sheet open it.
        if (args[VOICE_ARG] != null) VillaNetColors { VoiceScreen(this, host, onClose) }
        // So is the Twitch screen: a Twitch live played inside Matty.
        else if (args[TWITCH_ARG] != null) VillaNetColors { TwitchScreen(this, host, args[TWITCH_ARG].orEmpty(), args[TWITCH_NAME_ARG].orEmpty(), onClose) }
        // And signing in to a Twitch, Steam or Hytale account to connect it.
        else if (SignInService.of(args[CONNECT_ARG]) != null) VillaNetColors { SignInService.of(args[CONNECT_ARG])?.let { ConnectScreen(this, host, it, onClose) } }
        // And the reader's own page: their stream, accounts, awards and sounds.
        else if (args[YOU_ARG] == YOU_ACCOUNTS) VillaNetColors { ConnectedAccountsScreen(this, host, onClose) }
        else if (args[YOU_ARG] != null) VillaNetColors { YouScreen(this, host, args, onClose) }
        // And when they are free, for when everybody is, in Plans.
        else if (args[HOURS_ARG] != null) VillaNetColors { HoursScreen(this, onClose) }
        // And a system admin's: the plugin's settings, how it stands, and the history cleanup.
        else if (args[PLUGIN_ADMIN_ARG] != null) PluginAdminScreen(this, host, args, onClose)
        // And those about people: who may watch, clips, levels, accounts and announcements.
        else if (args[MODERATION_ARG] != null) VillaNetColors { ModerationScreen(this, host, args, onClose) }
        else VillaNetPanel(this, host, args, onClose)
    }

    @Composable
    override fun sidebarSection(host: PluginHost, teamId: String): (androidx.compose.foundation.lazy.LazyListScope.() -> Unit)? =
        voiceSidebarSection(this, host)

    @Composable
    override fun PostContent(post: Post, host: PluginHost) {
        when (post.type) {
            POST_CLIP -> ClipPostCard(this, post, host)
            POST_PLAN -> PlanPostCard(this, post, host)
        }
    }

    @Composable
    override fun notice(): String? {
        val theirs by outdated.collectAsState()
        return theirs?.let { outOfStepWords(it) }
    }

    @Composable
    override fun update(): ceo.villa.matty.plugins.PluginUpdate? {
        val a by access.collectAsState()
        val r = repo ?: return null
        val self by r.me.collectAsState()
        val inst = installer?.takeIf { it.repo === r }
        val step by (inst?.installer?.state ?: noInstall).collectAsState()
        val offer = pluginUpdateOf(a?.update, a?.version.orEmpty(), self?.isSystemAdmin == true)
        return updateLineOf(offer, step, a?.version.orEmpty(), r.siteName, inst?.let { i -> { o: UpdateOffer -> i.installer.start(o) } })
    }

    @Composable
    override fun AdminCard(host: PluginHost) = PluginAdminCards(this, host)

    @Composable
    override fun adminNews(): ceo.villa.matty.plugins.AdminNews? {
        val a by access.collectAsState()
        // Only a system admin is told of either.
        return adminNewsOf(adminAlertsNow(this), pluginUpdateOf(a?.update, a?.version.orEmpty(), admin = true) != null)
    }

    @Composable
    override fun AdminUserCards(userId: String, host: PluginHost) = PersonAdminCards(this, userId, host)

    /**
     * A system admin's install of a newer release, for this server ([repo]): kept while the
     * plugin restarts under it (which detaches this module and attaches it again), and made anew
     * for another server.
     */
    private class ServerInstall(val repo: ChatRepository, val installer: PluginInstaller)
    private var installer: ServerInstall? = null
    private val noInstall = MutableStateFlow<InstallState>(InstallState.Idle)

    private fun installPort(r: ChatRepository) = object : InstallPort {
        override val dir = pluginUpdateDir(c.app.cacheDir)
        override val server get() = r.siteName
        // As when the server closes: the app's own voice session there ends first.
        override fun leaveVoice() { if (repo === r) voice.leave() }
        override suspend fun fetchBundle(read: (java.io.InputStream, Long, String?) -> Unit) {
            val a = api?.takeIf { repo === r } ?: throw java.io.IOException("Not attached")
            a.updateBundle(read)
        }
        override suspend fun mattermostVersion(): String? = runCatchingCancellable { r.client.clientConfig()["Version"] }.getOrNull()
        override suspend fun upload(file: java.io.File, name: String) = r.client.uploadPlugin(file, name)
        override suspend fun runningVersion(): String? {
            // Read as every read of `/access` is, so the line follows it; nothing while the plugin
            // is away (restarting), and nothing of another server.
            val a = api?.takeIf { repo === r } ?: return null
            readAccess(a)
            return _access.value?.version?.takeIf { api === a }
        }
        override suspend fun pause(ms: Long) = delay(ms)
        override fun now() = android.os.SystemClock.elapsedRealtime()
    }

    /** People live right now, as the Live now list counts them: no 24/7 channels, nothing paused. */
    @Composable
    override fun panelBadge(): Int {
        val s by snapshot.collectAsState()
        return s?.streams.orEmpty().count { !it.alwaysOn && !it.paused && it.coveredBy.isEmpty() }
    }

    /**
     * What's asked about a person, everywhere a person is shown. Each caller follows its own
     * entry of the map: a row is only drawn again when that person's facts change.
     */
    @Composable
    override fun person(userId: String): PersonFacts? =
        // Keyed by the person: a place that shows somebody else next (a DM's header, on switching
        // conversation) starts from that person's facts, never a frame of the last one's.
        androidx.compose.runtime.key(userId) {
            // Somebody in no map is at level 0 while levels are on.
            val theirs = androidx.compose.runtime.remember { combine(_persons, _unlisted) { m, none -> m[userId] ?: none }.distinctUntilChanged() }
            val facts by theirs.collectAsState(_persons.value[userId] ?: _unlisted.value)
            facts
        }

    @Composable
    override fun ProfileExtras(userId: String, host: PluginHost) = VillaNetProfileExtras(this, userId, host)

    @Composable
    override fun ProfileBesideName(userId: String, host: PluginHost, modifier: androidx.compose.ui.Modifier) = VillaNetProfileLevel(this, userId, host, modifier)

    @Composable
    override fun ProfileBesideHandle(userId: String, host: PluginHost, modifier: androidx.compose.ui.Modifier) = LinkedAccountIcons(this, userId, host, modifier)

    @Composable
    override fun YourProfile(host: PluginHost) = VillaNetYourLook(this, host)

    @Composable
    override fun YouRows(host: PluginHost) = ConnectedAccountsRow(this, host)

    @Composable
    override fun NameBackdrop(userId: String, modifier: androidx.compose.ui.Modifier) = VillaNetNameBackdrop(this, userId, modifier)

    @Composable
    override fun ProfileBanner(userId: String, host: PluginHost, modifier: androidx.compose.ui.Modifier, inView: Boolean) =
        VillaNetProfileBanner(this, userId, host, modifier, inView)

    @Composable
    override fun ProfileOver(userId: String, host: PluginHost) = VillaNetProfileOver(this, userId, host)

    @Composable
    override fun ProfileBannerNote(userId: String, host: PluginHost) = VillaNetProfileBannerNote(this, userId)

    @Composable
    override fun Overlay(host: PluginHost) {
        val clipId by poppedClip.collectAsState()
        val theirs by outdated.collectAsState()
        // Never over a VillaNET too old for this app, which is asked nothing.
        if (theirs == null) clipId?.let { id ->
            androidx.compose.runtime.key(id) {
                // Unlock is in the panel: it holds on to the clip, and opens it once the reader may watch.
                ClipViewer(this, host, id, onUnlock = { poppedClip.value = null; host.openPanel(VILLANET_ID, mapOf("clip" to id)) }) { poppedClip.value = null }
            }
        }
        // Voice channels: the microphone is asked for here, outside every sheet, and the voice
        // sheet is drawn after it (see VoiceSheetHost).
        VoiceMicAsk(voice)
        if (theirs == null) VillaNetColors {
            ClipMakingOverlay(this, host)
            PlansOverlay(this, host)
            StreamOverlay(this, host)
            NewAchievementNote(this, host)
        }
        if (theirs == null) VillaNetColors { VoiceSheetHost(this, host) }
        if (theirs == null) VillaNetColors { SoundsOverlay(this, host) }
        // Gone with the screen it was opened over (signing in to another server, the activity
        // closing): it mustn't pop back up, playing, when the app's UI comes back.
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { poppedClip.value = null; voiceSheet.value = null } }
    }

    override fun messageBox(): String? = streamChat.desk.value?.takeIf { it.inView }?.let { chatDraft(it.handle) + "|" }

    override fun closeOverlays() {
        poppedClip.value = null
        voiceSheet.value = null
        // For later: the draft stays, and so does what was chosen of it.
        clipMaking.maker.value?.close()
        plans.closeOverlays()
        watching.closeAbout()
        sounds.closeOverlays()
    }

    @Composable
    override fun hasMiniBar(): Boolean {
        val playing by playingHandle.collectAsState()
        val panels by visible.collectAsState()
        val snap by snapshot.collectAsState()
        val held by watching.held.collectAsState()
        val inVoice by voice.state.collectAsState()
        // Voice first, whatever is open (the bar never shows over the voice screen, a full-screen
        // view); else the stream, whose panel has its own controls. A Twitch live plays only on its own screen.
        return inVoice != VoiceStatus.Idle ||
            (panels == 0 && watchedStream(snap, playing, held) != null)
    }

    @Composable
    override fun MiniBar(host: PluginHost, modifier: androidx.compose.ui.Modifier) {
        val playing by playingHandle.collectAsState()
        val snap by snapshot.collectAsState()
        val inVoice by voice.state.collectAsState()
        val held by watching.held.collectAsState()
        val now = watchedStream(snap, playing, held)
        // Keeps drawing the last stream, or the last voice bar, while the bar slides away.
        val last = androidx.compose.runtime.remember { arrayOfNulls<VnStream>(1) }
        val wasVoice = androidx.compose.runtime.remember { booleanArrayOf(false) }
        if (now != null) last[0] = now
        if (inVoice != VoiceStatus.Idle) wasVoice[0] = true else if (now != null) wasVoice[0] = false
        val s = now ?: last[0]
        VillaNetColors {
            if (wasVoice[0] || s == null) VoiceBarPill(this, host, modifier)
            else MiniPlayerPill(this, host, s, openLabel = "Open ${displayName()}", onOpen = { host.openPanel(VILLANET_ID) }, modifier = modifier)
        }
    }

    /**
     * The stream playing may have gone from the list, on screen or not: it is waited for a while,
     * then stopped. See [WatchFeature.look], which an unchanged list has to be told to as well.
     */
    private fun stopIfEnded(s: VnSnapshot) {
        if (_snapshot.value === s) watching.look()
    }

    companion object {
        private const val POLL_MS = 30_000L
        private const val POLL_MAX_MS = 600_000L
        private const val ACCESS_CHECK_MS = 60_000L
        /** "unknown" from `GET /access` is asked about again this soon (the web panel's UNKNOWN_AGAIN_MS). */
        private const val UNKNOWN_AGAIN_MS = 5_000L
        /** The least time between two reads of `GET /access` that refusals for the app check ask for. */
        private const val REFUSED_ACCESS_GAP_MS = 5_000L
        /** A read of `/release` that came to nothing is tried again no sooner than this. */
        private const val RELEASE_AGAIN_MS = 5 * 60_000L
        /** Rounds of reads start no closer together than this. */
        private const val RESYNC_GAP_MS = 2_000L
        /** With the socket up throughout, a copy this recent needs no reading again. */
        private const val FRESH_MS = 60_000L
        private const val BANNER_SET_FAILED = "Couldn't change your banner"
        private const val BANNER_REMOVE_FAILED = "Couldn't remove the banner"
        private const val BANNER_ADJUST_FAILED = "Couldn't adjust your banner"
        private const val BANNER_NOT_ADJUSTABLE = "This GIF is too tall or too wide to adjust."
        private const val BANNER_PART_REFUSED = "That part can't be used. Try a larger part."
        private const val LOOK_SAVE_FAILED = "Couldn't save your look"
        private const val LOOK_REMOVE_FAILED = "Couldn't remove the look"
        private const val LOOK_PICTURE_FAILED = "Couldn't change the picture behind your name"
        private const val LOOK_PICTURE_REMOVE_FAILED = "Couldn't remove the picture behind your name"
        const val POST_CLIP = "custom_villanet_clip"
        const val POST_PLAN = "custom_villanet_plan"
    }
}

/**
 * What to say when the server's plugin ([theirs]; "" when unknown) is older than this app works
 * with. About the software, so it says "Matty Plugin" whatever the server calls it.
 */
internal fun outOfStepWords(theirs: String): String =
    (if (theirs.isBlank()) "This server runs a version of Matty Plugin older than this app works with." else "This server runs Matty Plugin $theirs.") +
        " This version of Matty works with Matty Plugin ${VnAccess.SINCE} or newer."

/** What [VillaNetPlugin.readAccess] does with a refusal of `GET /access`. */
internal enum class AccessRefusal { SignedOut, TooOld, Stands }

/** What a refusal [e] of `GET /access` means, with [listed] the version the server's plugin list gives ("" when none). */
internal fun accessRefusal(e: VillaNetException, listed: String): AccessRefusal = when {
    // Mattermost no longer vouches for this session (signed out elsewhere, deactivated,
    // expired). The reader may not watch, and no later answer will say so any better:
    // the stream stops now, and the session is checked (and ended here) the usual way.
    e.status == 401 -> AccessRefusal.SignedOut
    // Only when the server's plugin list didn't say which plugin this is (it normally does, and
    // an old one is then never asked: see round). A plugin from before this contract has no such
    // route, and says so in one of two ways: "unknown endpoint", or, to a reader it has locked,
    // the refusal every route it hasn't classified gets. One that has the route refuses it to
    // nobody signed in. With a version listed, the same refusals are a plugin restarting, and
    // what was known stands.
    (e.status == 404 || e.status == 403) && listed.isBlank() -> AccessRefusal.TooOld
    else -> AccessRefusal.Stands
}

/**
 * What a `/plug/<id>/<path>` link opens the panel with: `/clip/<id>` and `/plan/<id>`, and the
 * panel itself for anything else. The same under the plugin's earlier id ([PREDECESSOR_ID]).
 */
internal fun panelArgsOf(path: String): Map<String, String>? {
    val parts = path.trim('/').split('/')
    return when (parts.firstOrNull()) {
        // A link to an id that can't be a clip's opens the panel and asks about nothing.
        "clip" -> parts.getOrNull(1)?.let { if (isClipId(it)) mapOf("clip" to it) else emptyMap() }
        "plan" -> parts.getOrNull(1)?.let { mapOf("plan" to it) }
        else -> emptyMap()
    }
}

/** The game [userId] is in on Steam ("" when Steam doesn't say which), or null when they aren't in one. */
internal fun steamGameOf(a: VnAccounts?, userId: String): String? {
    if (a == null || !a.steam.on || userId.isEmpty()) return null
    val s = a.people[userId]?.steam ?: return null
    return if (s.inGame) s.game.orEmpty().trim() else null
}
