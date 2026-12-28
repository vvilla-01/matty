package ceo.villa.matty.plugins.villanet

import android.content.SharedPreferences
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.plugins.PluginHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Where the clip in the editor has got to. */
internal enum class ClipStep {
    /** The server is cutting the draft. */
    Cutting,
    /** It wasn't cut; [ClipEditing.trouble] says why. */
    Failed,
    /** The draft is there to trim, name and publish. */
    Ready,
    Publishing,
    /** It is a clip: [ClipEditing.clip]. */
    Published,
    /** The draft has gone (its time was up, or its streamer wiped it). */
    Gone,
}

/** What can be done about what went wrong, beside reading it. */
internal enum class ClipOffer { None, Again, Drafts, YourClips, Clips }

/** What went wrong, in a sentence, and what to offer beside it. */
internal data class ClipTrouble(val words: String, val offer: ClipOffer = ClipOffer.None)

/**
 * One clip being made, from the press of the scissors to the clip: what the editor draws. Held
 * by [ClipMaker], not by the screen, so turning the phone, leaving Matty for a while or closing
 * the editor for later loses neither the name typed nor the part chosen.
 */
@Stable
internal class ClipEditing(
    val handle: String,
    /** [DRAFT_LIVE] or [DRAFT_TAIL]. */
    val source: String,
    /** Whose stream, as a sentence says it: "Dave's stream". */
    val whose: String,
    val lengthSeconds: Long,
) {
    var step by mutableStateOf(ClipStep.Cutting)
    var draft by mutableStateOf<VnDraft?>(null)
    var title by mutableStateOf("")
    var trim by mutableStateOf(Trim.of(0))
    var trouble by mutableStateOf<ClipTrouble?>(null)
    var clip by mutableStateOf<VnClip?>(null)
    /** Publishing has taken a while, and the editor says that is all right. */
    var slow by mutableStateOf(false)

    /** Where the preview is, and whether it means to play: carried over when the screen is drawn afresh. */
    var positionMs = 0L
    var playing = true

    companion object {
        /** The editor of a draft made before, opened again. */
        fun of(d: VnDraft, lengthSeconds: Long): ClipEditing =
            ClipEditing(d.handle, d.source, streamOf(d.streamer.userId, d.streamer.name), lengthSeconds).apply { took(d) }
    }

    fun took(d: VnDraft) {
        draft = d
        trim = Trim.of(d.durationMs)
        positionMs = 0
        step = ClipStep.Ready
    }
}

/** What [ClipMaker] asks for: the server's routes, and the few things of the app it touches. */
internal interface ClipDesk {
    suspend fun make(handle: String, source: String): VnDraft
    suspend fun drafts(): List<VnDraft>
    suspend fun discard(id: String)
    /** Sends the clip's picture to a server that waits for one. Never fails: a clip without one is still a clip. */
    suspend fun picture(draft: VnDraft, trim: Trim)
    suspend fun publish(id: String, title: String, trim: Trim): VnClip
    suspend fun clip(id: String): VnClip
    /** Starts [handle] afresh if it is the stream playing, and waits for it: true once it plays again. */
    suspend fun tuneInAgain(handle: String): Boolean
    /** The server's clock (ms). */
    fun now(): Long
    /** [failure] with the server's reason. */
    fun words(failure: String, e: Throwable): String
    fun notice(text: String)
}

/**
 * Makes clips: cuts a draft, keeps the reader's drafts, publishes one, throws one away. The work
 * runs on the session's [scope], so closing the editor never cuts it short; what came of it is
 * then a notice.
 *
 * An answer that got lost is never taken for a no, and never simply asked for again: the server
 * may well have done it, and doing it twice would make two drafts or be refused as the same
 * moment. It is asked what it has instead ([lostDraft], [lostClip]).
 *
 * Everything happens on [scope]'s one thread. [pause] waits; the tests' does not.
 */
internal class ClipMaker(
    private val scope: CoroutineScope,
    private val desk: ClipDesk,
    /** A clip was published: the clips' own news (see [ClipMaking]). */
    private val onPublished: (VnClip) -> Unit = {},
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val _editing = MutableStateFlow<ClipEditing?>(null)
    /** What the editor shows; null while it is closed. */
    val editing: StateFlow<ClipEditing?> = _editing

    private val _cutting = MutableStateFlow<ClipEditing?>(null)
    /** The one being cut now, whether or not the editor shows it: one at a time. */
    val cutting: StateFlow<ClipEditing?> = _cutting

    private val _drafts = MutableStateFlow<List<VnDraft>?>(null)
    /** The reader's drafts, newest first, as last heard; null until the server has said. */
    val drafts: StateFlow<List<VnDraft>?> = _drafts

    private val _discarding = MutableStateFlow<Set<String>>(emptySet())
    /** The drafts on their way out, by id. */
    val discarding: StateFlow<Set<String>> = _discarding

    /** What was typed and chosen for each draft, by its id, for when it is opened again. */
    private val held = HashMap<String, ClipEditing>()
    private val jobs = HashSet<Job>()
    private var reading: Job? = null
    private var expiry: Job? = null

    private fun work(block: suspend CoroutineScope.() -> Unit): Job {
        val job = scope.launch(block = block)
        jobs += job
        job.invokeOnCompletion { jobs -= job }
        return job
    }

    /** Whether the editor shows [e]: only then is what happens to it seen there. */
    private fun shown(e: ClipEditing) = _editing.value === e

    // ---- cutting ----

    /** The scissors were pressed on [handle]. While another is being cut, that one is shown. */
    fun cut(handle: String, source: String, whose: String, lengthSeconds: Long) {
        _cutting.value?.let { show(it); return }
        val e = ClipEditing(handle, source, whose, lengthSeconds)
        show(e)
        cut(e)
    }

    /** Try again, on one that wasn't cut. */
    fun cutAgain(e: ClipEditing) {
        if (e.step != ClipStep.Failed || _cutting.value != null) return
        e.trouble = null
        e.step = ClipStep.Cutting
        cut(e)
    }

    private fun cut(e: ClipEditing) {
        _cutting.value = e
        work {
            val pressedAt = desk.now()
            val before = _drafts.value.orEmpty().mapTo(HashSet()) { it.id }
            try {
                val draft = try {
                    desk.make(e.handle, e.source)
                } catch (x: Exception) {
                    currentCoroutineContext().ensureActive()
                    when {
                        // The server knows who watches from the stream's start, and forgets it when it
                        // restarts: a stream plainly playing here is tuned in to once more, then asked again.
                        code(x) == "not_watching" && e.source == DRAFT_LIVE && desk.tuneInAgain(e.handle) -> desk.make(e.handle, e.source)
                        lost(x) -> lostDraft(e, before, pressedAt) ?: throw x
                        else -> throw x
                    }
                }
                took(e, draft)
            } catch (x: Exception) {
                currentCoroutineContext().ensureActive()
                e.trouble = troubleOf(CUT_FAILED, x)
                e.step = ClipStep.Failed
                if (!shown(e)) desk.notice(desk.words(CUT_FAILED, x))
            } finally {
                if (_cutting.value === e) _cutting.value = null
            }
        }
    }

    private fun took(e: ClipEditing, draft: VnDraft) {
        held[draft.id] = e
        e.took(draft)
        _drafts.update { list -> listOf(draft) + list.orEmpty().filter { it.id != draft.id } }
        if (shown(e)) watchExpiry(e) else desk.notice("Your clip from ${e.whose} is ready to trim. It's kept in Clips for now.")
    }

    /** The draft made by a press whose answer never came: a new one of the same stream, made since. */
    private suspend fun lostDraft(e: ClipEditing, before: Set<String>, pressedAt: Long): VnDraft? {
        repeat(LOST_DRAFT_LOOKS) {
            pause(LOST_DRAFT_EVERY_MS)
            val now = runCatchingCancellable { desk.drafts() }.getOrNull() ?: return@repeat
            now.firstOrNull { it.handle == e.handle && it.source == e.source && it.id !in before && it.createdAt >= pressedAt - CLOCK_SLACK_MS }
                ?.let { return it }
        }
        return null
    }

    // ---- the drafts ----

    /** Asks for the reader's drafts. What was held of one that has gone goes with it. */
    fun refresh(): Job {
        reading?.takeIf { it.isActive }?.let { return it }
        // Only what was there before the question was asked can be missing from its answer.
        val known = held.keys.toSet()
        return work {
            val answer = runCatchingCancellable { desk.drafts() }.getOrNull() ?: return@work
            // One being published from here is that already, though the server may not have been told yet.
            val now = answer.map { d -> if (d.state == DRAFT_READY && held[d.id]?.step == ClipStep.Publishing) d.copy(state = DRAFT_PUBLISHING) else d }
            // One cut while the question was out is not in the answer, and stays.
            _drafts.update { had -> had.orEmpty().filter { d -> d.id !in known && now.none { it.id == d.id } && held[d.id]?.step == ClipStep.Ready } + now }
            for (id in known) {
                val e = held[id] ?: continue
                val heard = now.firstOrNull { it.id == id }
                if (e.step == ClipStep.Ready) when (heard?.state) {
                    null -> gone(e, DRAFT_EXPIRED)
                    // Published from another device of theirs.
                    DRAFT_PUBLISHED, DRAFT_PUBLISHING -> follow(e)
                }
            }
        }.also { reading = it }
    }

    /** A draft of the list, to go on with where it was left. */
    fun open(draft: VnDraft, lengthSeconds: Long) {
        val e = held.getOrPut(draft.id) { ClipEditing.of(draft, lengthSeconds) }
        e.trouble = null
        show(e)
        if (e.step == ClipStep.Ready && draft.state == DRAFT_PUBLISHING) follow(e)
    }

    /** The one being cut, on screen again after the editor was closed. */
    fun showCutting() { _cutting.value?.let(::show) }

    private fun show(e: ClipEditing) {
        _editing.value = e
        watchExpiry(e)
    }

    /** The editor closes. A draft stays for later, and whatever is on its way goes on. */
    fun close() {
        val e = _editing.value ?: return
        _editing.value = null
        expiry?.cancel()
        expiry = null
        e.draft?.id?.takeIf { e.step == ClipStep.Gone || e.step == ClipStep.Published }?.let { held -= it }
    }

    /** The draft in the editor goes at a time the server said: looked at then, not found out when Publish is pressed. */
    private fun watchExpiry(e: ClipEditing) {
        expiry?.cancel()
        expiry = null
        val at = e.draft?.expiresAt?.takeIf { it > 0 && e.step == ClipStep.Ready } ?: return
        expiry = work {
            pause((at - desk.now()).coerceAtLeast(0) + 1_000)
            if (shown(e) && e.step == ClipStep.Ready) gone(e, DRAFT_EXPIRED)
        }
    }

    /** Matty is in front again: a wait may have slept through it. */
    fun lookedAt() {
        val e = _editing.value
        if (e != null) watchExpiry(e)
        if (e?.step == ClipStep.Ready || _drafts.value?.isNotEmpty() == true) refresh()
    }

    private fun gone(e: ClipEditing, words: String) {
        e.draft?.id?.let { id -> held -= id; dropDraft(id) }
        e.trouble = ClipTrouble(words)
        e.step = ClipStep.Gone
    }

    private fun dropDraft(id: String) = _drafts.update { list -> list?.filter { it.id != id } }

    /** What the list says of draft [id] goes by what is done with it here: one being published can't be discarded. */
    private fun markDraft(id: String?, state: String) = _drafts.update { list -> list?.map { if (it.id == id) it.copy(state = state) else it } }

    /** Throws [draft] away, and closes the editor if it shows it. */
    fun discard(draft: VnDraft) {
        if (draft.id in _discarding.value) return
        val e = held[draft.id]
        if (e?.step == ClipStep.Publishing) return
        _discarding.update { it + draft.id }
        if (e != null && shown(e)) close()
        work {
            try {
                try {
                    desk.discard(draft.id)
                } catch (x: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (!draftGone(x)) throw x
                }
                held -= draft.id
                dropDraft(draft.id)
            } catch (x: Exception) {
                currentCoroutineContext().ensureActive()
                desk.notice(desk.words("Couldn't discard the draft", x))
            } finally {
                _discarding.update { it - draft.id }
            }
        }
    }

    // ---- publishing ----

    fun publish(e: ClipEditing) {
        val draft = e.draft ?: return
        if (e.step != ClipStep.Ready || draft.id in _discarding.value) return
        val trim = e.trim
        val title = e.title.trim()
        publishing(e) {
            desk.picture(draft, trim)
            try {
                desk.publish(draft.id, title, trim)
            } catch (x: Exception) {
                currentCoroutineContext().ensureActive()
                if (lost(x) || code(x) == "publishing") lostClip(draft.id) ?: throw x else throw x
            }
        }
    }

    /** A draft that is being published already, by a press whose answer isn't here. */
    private fun follow(e: ClipEditing) {
        val id = e.draft?.id ?: return
        publishing(e) { lostClip(id) ?: throw VillaNetException("", NOT_IN_CLIPS_YET, 0, NOT_IN_CLIPS_YET) }
    }

    private fun publishing(e: ClipEditing, ask: suspend () -> VnClip) {
        e.trouble = null
        e.slow = false
        e.step = ClipStep.Publishing
        markDraft(e.draft?.id, DRAFT_PUBLISHING)
        work {
            try {
                val clip = coroutineScope {
                    val slow = launch { pause(SLOW_AFTER_MS); e.slow = true }
                    try { ask() } finally { slow.cancel() }
                }
                published(e, clip)
            } catch (x: Exception) {
                currentCoroutineContext().ensureActive()
                if (draftGone(x) || code(x) == VillaNetApi.CLIP_GONE) {
                    gone(e, said(PUBLISH_FAILED, x))
                } else {
                    e.trouble = troubleOf(PUBLISH_FAILED, x)
                    e.step = ClipStep.Ready
                    markDraft(e.draft?.id, DRAFT_READY)
                    if (shown(e)) watchExpiry(e)
                }
                if (!shown(e)) desk.notice(desk.words(PUBLISH_FAILED, x))
            }
        }
    }

    private fun published(e: ClipEditing, clip: VnClip) {
        e.clip = clip
        e.step = ClipStep.Published
        e.draft?.id?.let { held -= it; dropDraft(it) }
        onPublished(clip)
        if (!shown(e)) desk.notice(publishedWords(clip, null))
    }

    /**
     * The clip of draft [id] after a publish whose answer never came: it has the draft's id. Asked
     * for until it is there, for as long as making one may take; null as soon as the server says
     * the draft is still waiting (or has gone), when publishing again is safe.
     */
    private suspend fun lostClip(id: String): VnClip? {
        var idle = 0
        repeat(LOST_CLIP_LOOKS) {
            pause(LOST_CLIP_EVERY_MS)
            val clip = runCatchingCancellable { desk.clip(id) }.getOrNull()
            if (clip != null) {
                // Where the server shared it was in the answer that was lost, and is still on its draft.
                // Good to know, and not worth a long wait.
                val draft = withTimeoutOrNull(LOST_SHARE_WAIT_MS) { runCatchingCancellable { desk.drafts() }.getOrNull() }?.firstOrNull { it.id == id }
                return clip.copy(sharedTo = draft?.sharedTo, notShared = draft?.notShared == true)
            }
            val drafts = runCatchingCancellable { desk.drafts() }.getOrNull() ?: return@repeat
            val state = drafts.firstOrNull { it.id == id }?.state
            // Twice, as the publish may still have been on its way to the server the first time.
            if (state == DRAFT_PUBLISHING || state == DRAFT_PUBLISHED) idle = 0 else if (++idle >= 2) return null
        }
        return null
    }

    // ---- what went wrong ----

    private fun code(x: Throwable): String = (x as? VillaNetException)?.code.orEmpty()

    /** Whether [x] leaves open what the server did: no answer, or a proxy's page in place of one. */
    private fun lost(x: Throwable): Boolean = x !is VillaNetException || (x.code.isEmpty() && x.serverMessage == null && x.status >= 500)

    private fun draftGone(x: Throwable): Boolean = code(x) == "draft_gone" || code(x) == "draft_wiped"

    /** The server's own sentence, or the app's when it sent none. */
    private fun said(failure: String, x: Throwable): String = (x as? ServerError)?.serverMessage ?: desk.words(failure, x)

    private fun troubleOf(failure: String, x: Throwable): ClipTrouble = ClipTrouble(said(failure, x), clipOffer(code(x), lost(x)))

    /** The reader may not clip any more (their stream was unlinked, or the plugin is locked): nothing of theirs stays on screen. */
    fun shut() {
        val open = _editing.value?.takeIf { it.step == ClipStep.Ready || it.step == ClipStep.Publishing || it.step == ClipStep.Cutting }
        clear()
        if (open != null) desk.notice("Your stream is no longer linked, so the clip editor closed. Link it again to go on with your draft.")
    }

    /** Nothing of the server just left, or of this reader, stays. */
    fun clear() {
        jobs.toList().forEach { it.cancel() }
        _editing.value = null
        _cutting.value = null
        _drafts.value = null
        _discarding.value = emptySet()
        held.clear()
        reading = null
        expiry = null
    }

    companion object {
        const val CUT_FAILED = "Couldn't clip that stream"
        const val PUBLISH_FAILED = "Couldn't publish the clip"
        const val DRAFT_EXPIRED = "This draft has gone. A draft is kept for 2 hours."
        /** Followed for as long as one may take, or the server took it back: either way this is true. */
        const val NOT_IN_CLIPS_YET = "This clip isn't in Clips yet. If it doesn't show up there in a moment, publish it again."

        /** Publishing for longer than this is said to be all right. */
        const val SLOW_AFTER_MS = 10_000L
        private const val LOST_DRAFT_EVERY_MS = 3_000L
        private const val LOST_DRAFT_LOOKS = 10
        private const val LOST_CLIP_EVERY_MS = 2_000L
        private const val LOST_CLIP_LOOKS = 30
        private const val LOST_SHARE_WAIT_MS = 5_000L
        /** The phone knows the server's clock to the second or so. */
        private const val CLOCK_SLACK_MS = 10_000L
    }
}

/**
 * What to offer beside a refusal coded [code]; [lost] when nothing was heard at all. Trying again
 * only where it can work a moment later.
 */
internal fun clipOffer(code: String, lost: Boolean): ClipOffer = when (code) {
    "draft_cap" -> ClipOffer.Drafts
    "clip_cap", "user_storage_full" -> ClipOffer.YourClips
    "duplicate" -> ClipOffer.Clips
    "warming_up", "busy", "recording_failed", "store", "rate_limited", "publishing" -> ClipOffer.Again
    else -> if (lost) ClipOffer.Again else ClipOffer.None
}

/**
 * Whether nothing but the reader's own clip, made at [own], is newer than the newest they have
 * [seen]. The server may have told of that clip before it answered the publish: [newest] is then
 * the clip itself, and what counts is the newest [before] it.
 */
internal fun onlyOwnIsNew(own: Long, newest: Long?, before: Long?, seen: Long?): Boolean =
    seen != null && ((if (newest == own) before else newest) ?: 0) <= seen

/**
 * Whether the stream stays quiet when the preview stops for [reason] while Android holds its sound
 * back for [suppression] (both [Player]'s). Headphones that came out, another app's sound, or a
 * call: the stream would start up in their place, and be heard over the call.
 */
internal fun streamStaysQuiet(reason: Int, suppression: Int): Boolean =
    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ||
        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
        suppression == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS

/** Which clips the panel is asked to show, from outside its Clips tab. */
internal enum class ClipsAsked { All, Yours }

/** The newest clip the reader has seen on each server, on this phone only: what the mark for new clips goes by. */
internal class ClipsSeen(private val prefs: SharedPreferences, private val serverId: String) {
    /** 0 when they have never looked. */
    fun read(): Long = prefs.getLong(serverId, 0)
    fun write(newest: Long) = prefs.edit().putLong(serverId, newest).apply()

    companion object {
        const val PREFS = "matty_clips_seen"

        /** What is kept for servers no longer signed in to goes. */
        fun keepOnly(prefs: SharedPreferences, servers: Set<String>) {
            prefs.edit().apply { prefs.all.keys.filter { it !in servers }.forEach { remove(it) } }.apply()
        }
    }
}

/** Making clips: the reader's drafts, trimming, publishing; and which clips are new to them. */
internal class ClipMaking(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private val _maker = MutableStateFlow<ClipMaker?>(null)
    /** What makes the clips on this server; null while there is none in hand. */
    val maker: StateFlow<ClipMaker?> = _maker

    private val _seen = MutableStateFlow<Long?>(null)
    /** When the newest clip the reader has seen here was made; 0 when they have never looked, null while no server is in hand. */
    val seen: StateFlow<Long?> = _seen

    /** Set to have the panel show its Clips tab, which takes it back. See [showClips]. */
    val clipsAsked = MutableStateFlow<ClipsAsked?>(null)

    /** How many of the plugin's panels are on screen to hear it. */
    var panels = 0

    private var store: ClipsSeen? = null

    /** When the newest clip here was made, and what that was before it changed; null until the server has said. */
    private var newest: Long? = null
    private var newestBefore: Long? = null

    /** The server's clock: what a stream's recording and a draft's end are told in. */
    fun now(): Long = System.currentTimeMillis() + (repo?.client?.clockOffsetMs ?: 0)

    override fun attached(repo: ChatRepository, api: VillaNetApi) {
        store = plugin.clipsSeen(repo.server.id).also { _seen.value = it.read() }
        _maker.value = ClipMaker(repo.scope, Desk(repo, api), onPublished = ::published)
    }

    override fun forget() {
        _maker.value?.clear()
        clipsAsked.value = null
        staySilent()
        newest = null
        newestBefore = null
        // Left for good, not merely out of step with this app: the server attached next brings its own.
        if (plugin.api == null) {
            _maker.value = null
            store = null
            _seen.value = null
        }
    }

    override fun accessShown(access: VnAccess) {
        when (access.access) {
            "linked" -> readDraftsOnce()
            // What the server couldn't tell just now says nothing about the reader.
            "unknown" -> {}
            else -> _maker.value?.let { if (it.drafts.value != null || it.editing.value != null || it.cutting.value != null) it.shut() }
        }
    }

    override fun snapshotShown(snapshot: VnSnapshot) {
        val now = snapshot.clips?.newest
        if (now != null && now != newest) { newestBefore = newest; newest = now }
        readDraftsOnce()
    }

    /** The drafts are asked for once the reader is known to have linked their stream, on a server that has clips. */
    private fun readDraftsOnce() {
        val m = _maker.value ?: return
        if (m.drafts.value != null || asking == null || plugin.access.value?.linked != true || plugin.snapshot.value?.clips == null) return
        m.refresh()
    }

    override fun foreground(on: Boolean) {
        if (on && asking != null && plugin.access.value?.linked == true) _maker.value?.lookedAt()
    }

    /** The Clips tab opened: the drafts it lists are asked for afresh. */
    fun clipsOpened() {
        if (asking != null && plugin.access.value?.linked == true) _maker.value?.refresh()
    }

    // ---- what is new ----

    /** The Clips tab shows the list, the newest of it made at [newest]: from now on that is not news. */
    fun sawClips(newest: Long) {
        val before = _seen.value ?: return
        if (newest <= before) return
        _seen.value = newest
        store?.write(newest)
    }

    /** Sends the reader to the clips: in the panel they are in, or in one opened for it. */
    fun showClips(host: PluginHost, which: ClipsAsked) {
        clipsAsked.value = which
        if (panels == 0) host.openPanel(VILLANET_ID)
    }

    /** The reader's own clip is no news to them, unless others they haven't seen came before it. */
    private fun published(clip: VnClip) {
        if (onlyOwnIsNew(clip.createdAt, newest, newestBefore, _seen.value)) sawClips(clip.createdAt)
    }

    // ---- the preview's sound ----

    /**
     * The preview is about to be heard. The stream it came from goes quiet first: two sounds at
     * once are no use, and Android would tell the stream to stop for the other's, which would
     * also end the reader's watching of it.
     */
    fun quietStream() {
        if (plugin.playingHandle.value != null) plugin.player?.makeRoom()
    }

    /** The preview is silent again: the stream is heard as it was, unless it was muted meanwhile. */
    fun soundBack() { plugin.player?.comeBack() }

    /** The preview stopped because the headphones came out, or for another app's sound or a call: the stream doesn't start up in its place. */
    fun staySilent() { plugin.player?.stayQuiet() }

    private inner class Desk(private val repo: ChatRepository, private val api: VillaNetApi) : ClipDesk {
        /** The client, while it may be asked and is still the one in hand. */
        private fun open(): VillaNetApi = asking?.takeIf { it === api } ?: throw VillaNetException("", VillaNetApi.notAnswering(plugin.shownName), 0, VillaNetApi.notAnswering(plugin.shownName))

        override suspend fun make(handle: String, source: String) = open().makeDraft(handle, source)
        override suspend fun drafts() = open().drafts()
        override suspend fun discard(id: String) = open().discardDraft(id)
        override suspend fun publish(id: String, title: String, trim: Trim) = open().publishDraft(id, title, trim.inMs, trim.outMs)
        override suspend fun clip(id: String) = open().clip(id)

        override suspend fun picture(draft: VnDraft, trim: Trim) {
            if (draft.hasThumb || !clipPictureOwed(plugin.access.value?.version)) return
            // The picture is worth a few seconds, never the clip.
            runCatchingCancellable {
                withTimeoutOrNull(PICTURE_MS) {
                    val jpeg = clipPicture(plugin.stills, api.draftVideoUrl(draft.id), pictureTimes(trim.inMs, trim.outMs))
                    if (jpeg != null) open().setDraftPicture(draft.id, jpeg)
                }
            }
        }

        override suspend fun tuneInAgain(handle: String): Boolean {
            val player = plugin.player ?: return false
            if (plugin.playingHandle.value != handle || player.state.value != WhepState.Playing) return false
            player.play(handle)
            return withTimeoutOrNull(TUNE_IN_MS) { player.state.first { it == WhepState.Playing || it == WhepState.Failed } } == WhepState.Playing
        }

        override fun now(): Long = this@ClipMaking.now()
        override fun words(failure: String, e: Throwable): String = repo.failureText(failure, e)
        override fun notice(text: String) = repo.emitNotice(text)
    }

    private companion object {
        const val PICTURE_MS = 15_000L
        const val TUNE_IN_MS = 12_000L
    }
}
