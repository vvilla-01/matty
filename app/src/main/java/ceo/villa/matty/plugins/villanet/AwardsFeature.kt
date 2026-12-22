package ceo.villa.matty.plugins.villanet

import android.content.Context
import ceo.villa.matty.container
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.runCatchingCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/** How far along the reader is ([rows], null until the server has said), and why the last read of it failed. */
internal data class ProgressHeld(val rows: List<VnProgress>? = null, val trouble: String? = null)

/** The reader's awards: what they hold, what they chose to show, and the note for a new achievement. */
internal class AwardsFeature(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private val _held = MutableStateFlow(AwardsHeld())
    val held: StateFlow<AwardsHeld> = _held

    private val _progress = MutableStateFlow(ProgressHeld())
    val progress: StateFlow<ProgressHeld> = _progress

    /** New steps of the reader's still to be told of, the one being told first. */
    private val _news = MutableStateFlow<List<NewStep>>(emptyList())
    val news: StateFlow<List<NewStep>> = _news

    val notes = AwardNotes { plugin.app.getSharedPreferences(AwardNotes.FILE, Context.MODE_PRIVATE) }

    private var desk: AwardDesk? = null
    private var following: Job? = null
    private var asked: Job? = null
    private var access: VnAccess? = null

    /** How many places show the reader's awards just now, and the boards they were last asked for with. */
    private var showing = 0
    private var movedAt: String? = null

    /** Whether the reader is looking at their awards already. */
    val onScreen: Boolean get() = showing > 0

    override fun attached(repo: ChatRepository, api: VillaNetApi) {
        val who = { AwardNotes.who(repo.server.id, repo.myId) }
        desk = AwardDesk(
            scope = repo.scope, held = _held,
            load = { on().awardsMine() }, store = { ids -> on().showAwards(ids) },
            words = repo::failureText,
            seen = { notes.held(who()) }, note = { notes.keepHeld(who(), it) }, tell = repo::emitNotice,
            open = showing,
        )
        notes.keepOnly(plugin.app.container.sessionStore.servers.value.mapTo(HashSet()) { it.id } + repo.server.id)
        following?.cancel()
        following = repo.scope.launch { plugin.boards.collect { it.boards?.let(::heard) } }
    }

    private fun on(): VillaNetApi = asking ?: throw IOException(VillaNetApi.notAnswering(plugin.shownName))

    override fun forget() {
        desk?.clear()
        asked?.cancel()
        _progress.value = ProgressHeld()
        _news.value = emptyList()
        access = null
        movedAt = null
    }

    override fun accessShown(access: VnAccess) {
        this.access = access
        if (!mayDo(access, CAN_AWARDS)) {
            desk?.clear()
            asked?.cancel()
            _progress.value = ProgressHeld()
            _news.value = emptyList()
        } else {
            // Boards read before the reader's access was known are looked at now.
            plugin.boards.value.boards?.let(::heard)
            // And a page that is still showing, though what it showed was let go of, asks again.
            desk?.allowed()
            val far = _progress.value
            if (showing > 0 && far.rows == null && far.trouble == null && asked?.isActive != true) readProgress()
        }
    }

    override fun foreground(on: Boolean) { if (!on) desk?.leaving() }

    /** The reader's page of awards is on screen: what they hold and how far along they are are asked for afresh. */
    fun opened() {
        showing++
        movedAt = plugin.boards.value.boards?.version
        desk?.opened()
        readProgress()
    }

    fun left() {
        showing = (showing - 1).coerceAtLeast(0)
        desk?.closed()
    }

    fun reload() { desk?.reload() }
    fun choose(ids: List<String>?) { desk?.choose(ids) }
    fun saveAgain() { desk?.retry() }

    fun readProgress() {
        val r = repo ?: return
        asked?.cancel()
        _progress.update { it.copy(trouble = null) }
        asked = r.scope.launch {
            runCatchingCancellable { on().achievementsMine() }
                .onSuccess { _progress.value = ProgressHeld(it.progress) }
                .onFailure { e -> _progress.update { it.copy(trouble = r.failureText("Couldn't load how far along you are", e)) } }
        }
    }

    /** The boards as they were just read, or a copy of them kept from before: a new step of the reader's in them is said, once. */
    private fun heard(boards: VnBoards) {
        val who = access ?: return
        if (showing > 0 && mayDo(who, CAN_AWARDS) && boards.version != movedAt) {
            movedAt = boards.version
            desk?.boardsMoved()
            readProgress()
        }
        // Only those with awards of their own have achievements: noted for anybody else as holding
        // none, every old step would be new on the day they link. And boards with no achievements
        // switched on say nothing of what anybody holds, which isn't holding nothing.
        val r = repo ?: return
        if (!mayDo(who, CAN_AWARDS) || boards.achievementKinds.isEmpty() || r.myId.isEmpty()) return
        val reader = AwardNotes.who(r.server.id, r.myId)
        val seen = notes.steps(reader)
        val (keep, says) = stepsToSay(seen, boards.achievementKinds, boards.achievements.firstOrNull { it.userId == r.myId }?.have.orEmpty())
        if (keep != seen) notes.keepSteps(reader, keep)
        if (says.isNotEmpty()) _news.update { it + says }
    }

    /** [step] has been told of: the next one's turn. */
    fun told(step: NewStep) = _news.update { if (it.firstOrNull() == step) it.drop(1) else it }
}
