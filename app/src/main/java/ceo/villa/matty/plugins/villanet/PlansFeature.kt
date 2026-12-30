package ceo.villa.matty.plugins.villanet

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.PluginHost
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.ZoneId

/**
 * What a stream is about, while it is being said: the kind of thing, the words, and the title
 * they are linked to, if one was picked. Both dialogs that ask (a plan, and what is on now) hold
 * one of these, so that what was typed outlives a rotation.
 */
@Stable
internal abstract class TitleDraft(private val wasTitle: String, private val wasCategory: String, media: VnMedia?) {
    private val wasRef = media?.ref.orEmpty()

    var title by mutableStateOf(wasTitle)
        private set
    var category by mutableStateOf(wasCategory)
        private set

    /** The title the plugin looked up; null while the words are the reader's own. */
    var picked by mutableStateOf(media?.takeIf { it.ref.isNotEmpty() }?.let { VnTitle(it.ref, it.kind, it.title, it.year) })
        private set

    /** The words are kept as they are: nothing is offered for them until they change. */
    var ownWords by mutableStateOf(wasTitle.isNotBlank())
        private set
    var busy by mutableStateOf(false)
    var trouble by mutableStateOf<String?>(null)

    fun type(text: String) {
        val next = cutTitle(text)
        if (next == title) return
        title = next
        ownWords = false
        trouble = null
    }

    fun keepWords() { ownWords = true }

    /** The words as they stand are looked up after all. */
    fun lookUp() { ownWords = false }

    fun pick(t: VnTitle) {
        picked = t
        title = cutTitle(t.title)
        trouble = null
    }

    /** The words stay, without the title they were linked to. */
    fun unlink() {
        picked = null
        ownWords = true
        trouble = null
    }

    /** [kind], or neither when it is chosen already. A title that isn't of that kind is let go. */
    fun choose(kind: String) {
        category = if (category == kind) "" else kind
        picked = picked?.takeIf { titleFits(it.kind, category) }
        trouble = null
    }

    /** Whether anything differs from what it opened with. */
    open val changed: Boolean get() = title.trim() != wasTitle.trim() || category != wasCategory || picked?.ref.orEmpty() != wasRef
}

/** The plan editor: a new plan, or [plan] being changed. */
@Stable
internal class PlanDraft(val plan: VnPlan?, start: Long) : TitleDraft(plan?.title.orEmpty(), plan?.category.orEmpty(), plan?.media) {
    private val opened = start
    var startsAt by mutableLongStateOf(start)
        private set

    /** The new plan as it was saved: the editor then offers to share it. */
    var saved by mutableStateOf<VnPlan?>(null)

    fun startAt(at: Long) {
        startsAt = at
        trouble = null
    }

    override val changed: Boolean get() = super.changed || startsAt != opened

    /** What stops it being saved at [now], or null. */
    fun missing(now: Long): String? =
        if (title.isBlank()) "Say what you are streaming first." else startTrouble(startsAt, plan?.startsAt, now)
}

/** What is on the reader's stream, being said: from [was], what they had said before. */
@Stable
internal class OnNowDraft(val was: VnNowPlaying?) : TitleDraft(was?.title.orEmpty(), was?.category.orEmpty(), was?.media) {
    /** The kind is needed here: it is what makes "Watching" or "Playing" of the words. */
    fun missing(): String? = when {
        category.isEmpty() -> "Choose what kind it is first."
        title.isBlank() -> "Say what is on first."
        else -> null
    }
}

/**
 * What was being written when something from outside the app took the screen (a share, a tapped
 * notification): the next time the same thing is asked for, it opens as it was left.
 */
internal class DraftsAside {
    private var plan: PlanDraft? = null
    private var onNow: OnNowDraft? = null

    fun put(draft: PlanDraft) { if (draft.saved == null && (draft.changed || draft.busy)) plan = draft }
    fun put(draft: OnNowDraft) { if (draft.changed || draft.busy) onNow = draft }

    /** The change left of the plan [of], or the new plan left (null); it is the caller's from then on. */
    fun plan(of: VnPlan?): PlanDraft? = plan?.takeIf { it.plan?.id == of?.id }?.also { plan = null }

    /** What was left while [was] was what the reader had said. */
    fun onNow(was: VnNowPlaying?): OnNowDraft? = onNow?.takeIf { it.was == was }?.also { onNow = null }

    /** [draft] was still being saved when it was put here, and is saved: nothing is left of it. */
    fun saved(draft: TitleDraft) {
        if (plan === draft) plan = null
        if (onNow === draft) onNow = null
    }

    fun clear() { plan = null; onNow = null }
}

/** What the details sheet is about. */
internal sealed interface TitleShown {
    /** A plan, followed in the snapshot; [last] is how it was when it was opened, and [inPanel] whether that was in the panel. */
    data class OfPlan(val last: VnPlan, val inPanel: Boolean) : TitleShown

    /** What is on the stream [handle] of [who]; [last] as it was when it was opened. */
    data class OnStream(val handle: String, val who: String, val last: VnNowPlaying) : TitleShown
}

/** What the reader said is on their stream, as the plugin last answered. */
internal data class OnNowRead(val known: Boolean = false, val said: VnNowPlaying? = null, val trouble: String? = null)

/** What to say in the sheet of the plan [planId], where a notice under it would not be seen. */
internal data class PlanWord(val planId: String, val words: String)

/** Planning streams, saying what is on, and looking titles up. */
internal class PlansFeature(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private val _editing = MutableStateFlow<PlanDraft?>(null)
    /** The plan editor, while it is open. */
    val editing: StateFlow<PlanDraft?> = _editing

    private val _saying = MutableStateFlow<OnNowDraft?>(null)
    /** The dialog that says what is on, while it is open. */
    val saying: StateFlow<OnNowDraft?> = _saying

    private val _shown = MutableStateFlow<TitleShown?>(null)
    /** What the details sheet shows, while it is open. */
    val shown: StateFlow<TitleShown?> = _shown

    private val _cancelling = MutableStateFlow<VnPlan?>(null)
    /** The plan whose cancelling is being asked about. */
    val cancelling: StateFlow<VnPlan?> = _cancelling

    private val _sharing = MutableStateFlow<VnPlan?>(null)
    /** The plan a conversation is being picked for. */
    val sharing: StateFlow<VnPlan?> = _sharing

    private val _word = MutableStateFlow<PlanWord?>(null)
    val word: StateFlow<PlanWord?> = _word

    private val _onNow = MutableStateFlow(OnNowRead())
    /** The reader's own word on what is on: their card carries it only while they are live. */
    val onNow: StateFlow<OnNowRead> = _onNow

    private val aside = DraftsAside()

    /** Moves whenever [onNow] is known better than by a read still on its way. */
    private var onNowTurn = 0

    /** Said when a stream has been started from a plan or a profile: a panel that is open turns to its Live tab. */
    private val _toLive = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val toLive: SharedFlow<Unit> = _toLive

    /** One for the session, so that a search made a moment ago isn't made again. */
    val titles = TitleSearch(
        ask = { kind, query -> (asking ?: throw java.io.IOException(VillaNetApi.notAnswering(plugin.shownName))).searchTitles(kind, query) },
        words = { e -> repo?.failureText(SEARCH_FAILED, e) ?: SEARCH_FAILED },
        clock = SystemClock::elapsedRealtime,
    )

    override fun forget() {
        _editing.value = null
        _saying.value = null
        aside.clear()
        closeSheets()
        onNowTurn++
        _onNow.value = OnNowRead()
        titles.clear()
    }

    override fun accessShown(access: VnAccess) {
        // Nothing the reader said stands once they are no longer linked: their card doesn't carry it.
        if (!access.linked) _onNow.value = OnNowRead()
    }

    // ---- what is open ----------------------------------------------------------------------------

    /** The editor for a new plan, or the one that was left; at [start] when a time was chosen already. */
    fun planNew(start: Long? = null) {
        _editing.value = (aside.plan(null) ?: PlanDraft(null, start ?: defaultStart(System.currentTimeMillis(), ZoneId.systemDefault())))
            .also { if (start != null) it.startAt(start) }
    }
    fun change(p: VnPlan) { _editing.value = aside.plan(p) ?: PlanDraft(p, p.startsAt) }
    fun closeEditor() { _editing.value = null }

    fun say() { _saying.value = _onNow.value.said.let { aside.onNow(it) ?: OnNowDraft(it) } }
    fun closeSaying() { _saying.value = null }

    fun show(p: VnPlan, inPanel: Boolean) { _word.value = null; _shown.value = TitleShown.OfPlan(p, inPanel) }
    fun show(s: VnStream) { s.nowPlaying?.let { _word.value = null; _shown.value = TitleShown.OnStream(s.handle, s.name, it) } }
    fun closeShown() { _shown.value = null; _word.value = null }

    fun askCancel(p: VnPlan) { _cancelling.value = p }
    fun keepPlan() { _cancelling.value = null }

    fun askShare(p: VnPlan) { _word.value = null; _sharing.value = p }
    fun closeShare() { _sharing.value = null }

    private fun closeSheets() {
        closeShown()
        _cancelling.value = null
        _sharing.value = null
    }

    /** Something else is to be seen: all of it goes. What was typed is there when it is asked for again. */
    fun closeOverlays() {
        closeSheets()
        _editing.value?.let(aside::put)
        _saying.value?.let(aside::put)
        _editing.value = null
        _saying.value = null
    }

    /** The app's UI went with these open. What was typed is kept for when it is back; the rest isn't. */
    fun uiGone() {
        closeSheets()
        _editing.value?.let { if (it.saved != null || (!it.changed && !it.busy)) _editing.value = null }
        _saying.value?.let { if (!it.changed && !it.busy) _saying.value = null }
    }

    // ---- asking the plugin -----------------------------------------------------------------------

    /** Saves [draft]: a new plan, after which the editor offers to share it, or a change to one, after which it closes. */
    fun save(draft: PlanDraft) {
        if (draft.busy || draft.saved != null) return
        draft.missing(System.currentTimeMillis())?.let { draft.trouble = it; return }
        val r = repo ?: return
        draft.busy = true
        draft.trouble = null
        val title = draft.title.trim()
        val startsAt = draft.startsAt
        val category = draft.category
        val picked = draft.picked
        val was = draft.plan
        r.launchSafe {
            var id = was?.id.orEmpty()
            try {
                draft.trouble = plugin.trying(if (was == null) "Couldn't plan the stream" else "Couldn't change the plan") { api ->
                    if (was == null) id = api.planStream(title, startsAt, category, picked?.ref)
                    else api.changePlan(was.id, title, startsAt, category, picked?.ref)
                }
            } finally {
                draft.busy = false
            }
            if (draft.trouble != null) return@launchSafe
            aside.saved(draft)
            if (_editing.value === draft) {
                // An answer without an id leaves nothing to share it by.
                if (was == null && isPlanId(id)) draft.saved = VnPlan(id = id, title = title, startsAt = startsAt, category = category)
                else _editing.value = null
            }
            follow { s -> s.schedule.any { it.id == id && it.title == title && it.startsAt == startsAt && it.category == category && it.media?.ref.orEmpty() == picked?.ref.orEmpty() } }
        }
    }

    /** Cancels [p]: the words to show when it couldn't be, null when it was. Closing the question can't cut it short. */
    suspend fun cancel(p: VnPlan): String? = finished { r ->
        val trouble = plugin.trying("Couldn't cancel the plan") { it.cancelPlan(p.id) }
        if (trouble == null) {
            if (_cancelling.value?.id == p.id) _cancelling.value = null
            if (sheetOf(p.id)) closeShown()
            r.emitNotice("Plan cancelled")
            r.launchSafe { follow { s -> s.schedule.none { it.id == p.id } } }
        }
        trouble
    }

    /** [work] on the session's scope, waited for: it is finished whatever becomes of the screen that asked. */
    private suspend fun finished(work: suspend (ChatRepository) -> String?): String? {
        val r = repo ?: return VillaNetApi.notAnswering(plugin.shownName)
        return r.scope.async { work(r) }.await()
    }

    /** Posts [p] into the conversation [channelId], called [channel]. */
    fun share(p: VnPlan, channelId: String, channel: String) {
        _sharing.value = null
        val r = repo ?: return
        if (sheetOf(p.id)) _word.value = PlanWord(p.id, "Sharing…")
        r.launchSafe {
            var said = ""
            val trouble = plugin.trying("Couldn't share the plan") { api ->
                val shared = api.sharePlan(p.id, channelId)
                said = planSharedWords(channel, shared.repeat, !shared.repeat || (shared.postId.isNotEmpty() && r.postStillThere(shared.postId)))
            }
            tell(r, p.id, trouble ?: said)
        }
    }

    /**
     * Joins [p], or leaves it. What went wrong is said in its sheet while that is open, else in a
     * notice; [quiet] leaves that to the caller, who gets the words (null when it was done).
     */
    suspend fun join(p: VnPlan, join: Boolean, quiet: Boolean = false): String? = finished { r ->
        val trouble = plugin.trying(if (join) "Couldn't join the plan" else "Couldn't leave the plan") { it.joinPlan(p.id, join) }
        if (trouble != null) {
            if (!quiet) tell(r, p.id, trouble)
        } else {
            if (_word.value?.planId == p.id) _word.value = null
            // The change is pushed; this only asks whether it has landed (nearly always
            // "unchanged"), for the day the socket is down.
            val me = r.myId
            follow { s -> s.schedule.firstOrNull { it.id == p.id }?.let { now -> now.joined.orEmpty().any { it.userId == me } == join } ?: true }
        }
        trouble
    }

    /** [words] in [planId]'s sheet while that is what is open (a notice would be behind it), else as a notice. */
    private fun tell(r: ChatRepository, planId: String, words: String) {
        if (sheetOf(planId)) _word.value = PlanWord(planId, words) else r.emitNotice(words)
    }

    /** Whether the sheet of [planId] is what is open. */
    private fun sheetOf(planId: String) = (_shown.value as? TitleShown.OfPlan)?.last?.id == planId

    /** Reads what the reader said is on. Only a linked reader is answered. */
    suspend fun readOnNow() {
        if (plugin.access.value?.linked != true) return
        val turn = onNowTurn
        var said: VnNowPlaying? = null
        val trouble = plugin.trying("Couldn't read what's on") { said = it.onNow() }
        // Something was said, or the server left, while this was out: it is of the past.
        if (turn != onNowTurn) return
        _onNow.value = if (trouble == null) OnNowRead(known = true, said = said) else _onNow.value.copy(trouble = trouble)
    }

    /** Says what [draft] holds is on the reader's stream, or takes down what they had said. */
    private fun sayNow(draft: OnNowDraft, takeDown: Boolean) {
        if (draft.busy) return
        if (!takeDown) draft.missing()?.let { draft.trouble = it; return }
        val r = repo ?: return
        draft.busy = true
        draft.trouble = null
        val title = draft.title.trim()
        val category = draft.category
        val ref = draft.picked?.ref
        r.launchSafe {
            var said: VnNowPlaying? = null
            try {
                draft.trouble = plugin.trying(if (takeDown) "Couldn't take it down" else "Couldn't say what's on") { api ->
                    if (takeDown) api.takeOnNowDown() else said = api.sayOnNow(category, title, ref)
                }
            } finally {
                draft.busy = false
            }
            if (draft.trouble != null) return@launchSafe
            onNowTurn++
            _onNow.value = OnNowRead(known = true, said = said)
            aside.saved(draft)
            if (_saying.value === draft) _saying.value = null
            val mine = r.myId
            // Only a card of theirs that is on the air shows it: with none there is nothing to wait for.
            if (plugin.snapshot.value?.streams.orEmpty().any { it.userId == mine && !it.alwaysOn }) {
                // Taken down, a plan of theirs may speak for the stream instead: anything but the old words will do.
                val words = said?.title
                follow { s ->
                    s.streams.filter { it.userId == mine && !it.alwaysOn }.map { it.nowPlaying?.title }.all { if (words == null) it != draft.was?.title else it == words }
                }
            }
        }
    }

    fun saveOnNow(draft: OnNowDraft) = sayNow(draft, takeDown = false)
    fun takeDown(draft: OnNowDraft) = sayNow(draft, takeDown = true)

    /**
     * A change is pushed as soon as the plugin has read its list again, a moment after it answered.
     * This asks for it, a few times, until it [landed]: for the day the socket is down, and so that
     * an old list is never left standing.
     */
    private suspend fun follow(landed: (VnSnapshot) -> Boolean) {
        for (wait in FOLLOW_MS) {
            if (plugin.snapshot.value?.let(landed) == true) return
            delay(wait)
            if (plugin.snapshot.value?.let(landed) == true) return
            plugin.refreshStreams()
        }
    }

    // ---- watching --------------------------------------------------------------------------------

    /**
     * Opens the stream [handle] that plan [planId] leads to (null: a profile did). In the panel ([inPanel]) it turns to
     * its Live tab; from anywhere else the panel opens on it. A reader who still has to unlock gets
     * the lock screen, which says what for, and the stream after it (or the plan, if that has ended).
     */
    fun watch(host: PluginHost, handle: String, planId: String?, inPanel: Boolean) {
        val s = plugin.snapshot.value?.streams?.firstOrNull { it.handle == handle }
        closeShown()
        when {
            plugin.access.value?.canWatch != true -> {
                s?.let { plugin.watching.ask(it) }
                host.openPanel(VILLANET_ID, if (planId != null) mapOf("plan" to planId) else mapOf(WATCH_ARG to handle))
            }
            s == null -> repo?.emitNotice("That stream has just ended")
            s.isTwitch -> plugin.openTwitch(host, s)
            else -> {
                plugin.play(s.handle)
                // Heard only by a panel that is open, which may be the one a profile lies over.
                _toLive.tryEmit(Unit)
                if (!inPanel) host.openPanel(VILLANET_ID)
            }
        }
    }

    companion object {
        private val FOLLOW_MS = longArrayOf(400, 1_500, 4_000)
        private const val SEARCH_FAILED = "Couldn't look that up"
    }
}
