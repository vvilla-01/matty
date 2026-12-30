package ceo.villa.matty.plugins.villanet

import android.os.SystemClock
import ceo.villa.matty.data.repo.ChatRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What Broadcast Box holds of the reader's stream: [held] is the last answer that had it, [trouble]
 * why the last one hadn't. Nothing at all until it is first read.
 */
internal data class StreamInfo(
    val held: VnStreamProfile? = null, val trouble: String? = null, val reading: Boolean = false, val saving: Boolean = false,
) {
    /** Broadcast Box has the stream hidden, so nobody here sees it go live. */
    val hidden: Boolean get() = held?.isPublic == false
}

/** The changes to the clip switches that are on their way or not yet read back: what each switch is to show meanwhile. */
internal data class ClipChanges(val allow: Boolean? = null, val downloads: Boolean? = null, val busy: Boolean = false)

/** When clips were switched here, and which way: the stream itself says so a little later. */
private data class ClipsSwitched(val on: Boolean, val at: Long)

/** What came of asking for the reader's bearer token: the token, for whoever asked and nobody else, or what to say. */
internal sealed interface TokenAnswer {
    /** [replaced]: it is another one than they were last shown, as the server says only here once it has answered. */
    class Here(val token: String, val replaced: Boolean = false) : TokenAnswer
    data class Refused(val words: String) : TokenAnswer
}

/** The reader's own stream (its title, clips of it, its bearer token) and their connected accounts. */
internal class MyStreamFeature(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private val _info = MutableStateFlow(StreamInfo())
    val info: StateFlow<StreamInfo> = _info

    private val _changes = MutableStateFlow(ClipChanges())
    val changes: StateFlow<ClipChanges> = _changes

    /** The name the reader's stream was last on the air under: its end is held under the same one once it has stopped. */
    private val _handle = MutableStateFlow<String?>(null)
    val handle: StateFlow<String?> = _handle

    /** The accounts being disconnected, or whose notice is being put away. */
    private val _accountsBusy = MutableStateFlow<Set<SignInService>>(emptySet())
    val accountsBusy: StateFlow<Set<SignInService>> = _accountsBusy

    /** The server is making the reader a bearer token. It takes a while, and goes on whoever has left the page. */
    private val _settingUp = MutableStateFlow(false)
    val settingUp: StateFlow<Boolean> = _settingUp
    private val setUps = SeenThrough<String?>()

    /**
     * Streaming has been set up, and the place where the token is shown is still to be opened for it:
     * by whatever of the plugin's is on screen, else by the next that is. See [takeToToken].
     */
    private val _toToken = MutableStateFlow(false)
    val toToken: StateFlow<Boolean> = _toToken

    /** Whether the place where the token is shown is to be opened now, which is asked by whoever then does so. */
    fun takeToToken(): Boolean = _toToken.compareAndSet(expect = true, update = false)

    /** The server is making a new token in the old one's place, which goes on whoever has left the page. */
    private val _renewing = MutableStateFlow(false)
    val renewing: StateFlow<Boolean> = _renewing
    private val renewals = SeenThrough<TokenAnswer>()

    /**
     * What to say of a new token the reader hasn't seen, though the server has answered with it and
     * counts it as seen from then on: Matty may have left the front meanwhile, or the page been
     * closed. Null once it was read or copied here ([tokenSeen]). See [tokenNews].
     */
    private val _unseen = MutableStateFlow<String?>(null)
    val unseen: StateFlow<String?> = _unseen

    /** The token could be read, or was copied. */
    fun tokenSeen() { _unseen.value = null }

    /** Counts the streams linked: an answer about the one before is dropped. */
    private var linkNumber = 0
    /** Counts what is known of [info]: a read that set out before a save is dropped. */
    private var infoNumber = 0
    private var infoAskedAt: Long? = null
    private var switched: ClipsSwitched? = null
    /** The clip switch and the stream didn't agree, and `/me` was read again for it. */
    private var disagreed: String? = null
    /** What [changes] shows was changed, and stands until the reader's document is read again. */
    private var untilRead = false

    override fun forget() {
        streamForgotten()
        _accountsBusy.value = emptySet()
        _settingUp.value = false
        setUps.forget()
        _renewing.value = false
        renewals.forget()
    }

    /** Another stream is linked now, or none: nothing known of the one before holds. */
    private fun streamForgotten() {
        linkNumber++
        infoNumber++
        infoAskedAt = null
        switched = null
        disagreed = null
        untilRead = false
        _info.value = StreamInfo()
        _changes.value = ClipChanges()
        _handle.value = null
        _toToken.value = false
        _unseen.value = null
    }

    override fun accessShown(access: VnAccess) {
        // An answer that couldn't tell ("unknown") says nothing about the link.
        if (access.access == "letIn" || access.access == "locked") streamForgotten()
    }

    /**
     * Links the stream [token] belongs to, maybe another one than before: null when it was linked,
     * else what to say. On the session's scope: the server may well link it after the form it was
     * asked from has been closed, and nothing known of the stream before holds then either.
     */
    suspend fun link(token: String): String? {
        val r = repo ?: return VillaNetApi.notAnswering(plugin.shownName)
        return r.scope.async { plugin.link(token).also { if (it == null) relinked() } }.await()
    }

    /**
     * Has the server make the reader a bearer token and link its stream, as [link] links one they have:
     * null once it is linked, else what to say. On the session's scope, as the server finishes it in any
     * case. Pressed again meanwhile, it is asked once, and both presses are answered with what came of
     * it. If whoever asked has gone by then, that is a notice.
     */
    suspend fun setUp(): String? {
        val r = repo ?: return VillaNetApi.notAnswering(plugin.shownName)
        return setUps.ask(r.scope, alone = { trouble ->
            if (trouble != null) r.emitNotice(trouble)
            // A page of the plugin's that is on screen has gone to the token instead.
            else if (_toToken.subscriptionCount.value == 0) r.emitNotice(SET_UP_DONE)
        }) {
            _settingUp.value = true
            try {
                // Another server on screen by now is told nothing of it.
                plugin.setUpStreaming().also { if (it == null && repo === r) { relinked(); _toToken.value = true } }
            } finally {
                if (repo === r) _settingUp.value = false
            }
        }
    }

    /**
     * The bearer token of the reader's stream, made here, or with [renew] a new one in its place: only
     * for a press that asks for it. On the session's scope, as the server's answer may be the only one
     * that says that the token was replaced ([unseen]), and with a new one the old one stops working,
     * whoever is there to see it. If whoever asked for a new one has gone by then, a notice says so,
     * and never what the token is.
     */
    suspend fun token(renew: Boolean): TokenAnswer {
        val r = repo ?: return TokenAnswer.Refused(VillaNetApi.notAnswering(plugin.shownName))
        if (!renew) return r.scope.async { askToken(renew = false) }.await()
        return renewals.ask(r.scope, alone = { r.emitNotice(if (it is TokenAnswer.Refused) it.words else NEW_TOKEN_READY) }) {
            _renewing.value = true
            try {
                askToken(renew = true)
            } finally {
                if (repo === r) _renewing.value = false
            }
        }
    }

    /** Nothing here holds the token, and nothing of a failure is written down, which could have it in its words. */
    private suspend fun askToken(renew: Boolean): TokenAnswer {
        val a = asking ?: return TokenAnswer.Refused(VillaNetApi.notAnswering(plugin.shownName))
        // Said here from now on: should the page close meanwhile, the server answers all the same.
        val before = _unseen.value
        val known = tokenReplaced(plugin.access.value)
        if (known) _unseen.value = TOKEN_REPLACED
        return try {
            val answer = if (renew) a.newBearerToken() else a.bearerToken()
            if (asking === a) {
                if (renew) _unseen.value = NEW_TOKEN_MADE else if (answer.replaced) _unseen.value = TOKEN_REPLACED
                plugin.tokenAnswered()
                // The server says by its event that the new token was seen. In case that never comes:
                if (known) plugin.resync()
            }
            TokenAnswer.Here(answer.token, replaced = answer.replaced && !renew)
        } catch (e: CancellationException) {
            throw e
        } catch (e: VillaNetException) {
            // Refused, so there was nothing to see, and the server goes on saying what it said.
            if (asking === a) _unseen.value = before
            if (offerOver(e.code)) plugin.resync()
            TokenAnswer.Refused(VillaNetApi.lockCopy(e.serverMessage, plugin.shownName))
        } catch (e: Exception) {
            // The server makes a new one to the end though its answer is lost, and says nothing of it later.
            if (renew && asking === a && maybeAsked(e)) _unseen.value = _unseen.value ?: NEW_TOKEN_UNSURE
            TokenAnswer.Refused(VillaNetApi.lockCopy(null, plugin.shownName))
        }
    }

    private fun relinked() {
        streamForgotten()
        readMe()
    }

    private fun readMe() {
        val r = repo ?: return
        r.scope.launch { plugin.refreshMe() }
    }

    override fun meShown(me: VnMe) {
        if (!untilRead || _changes.value.busy) return
        untilRead = false
        _changes.value = ClipChanges()
    }

    override fun snapshotShown(snapshot: VnSnapshot) {
        val r = repo ?: return
        val own = ownStream(snapshot, r.myId)
        if (own != null) _handle.value = own.handle
        // Switched on another device: what this app holds of the switch is behind when the stream
        // itself says otherwise. Asked about once.
        if (own == null || snapshot.clips?.enabled != true || _changes.value.busy || lately(switched)) return
        val about = clipsDisagree(own, plugin.me.value?.clipsStreamer?.allowed)
        if (about == disagreed) return
        disagreed = about
        if (about != null) readMe()
    }

    private fun lately(s: ClipsSwitched?): Boolean = s != null && SystemClock.elapsedRealtime() - s.at < JUST_ALLOWED_MS

    /** Clips were switched on here so lately that the stream may still say they are off. */
    fun justAllowed(): Boolean = switched?.on == true && lately(switched)

    /** Asks Broadcast Box about the stream afresh, through the server; one read at a time. */
    fun readInfo() {
        val r = repo ?: return
        val a = asking ?: return
        if (plugin.access.value?.linked != true || _info.value.reading || _info.value.saving) return
        val at = ++infoNumber
        infoAskedAt = SystemClock.elapsedRealtime()
        _info.update { it.copy(reading = true) }
        r.scope.launch {
            var trouble: String? = null
            val read = try {
                a.streamProfile().let { if (it.available) it else { trouble = it.message.ifBlank { NO_INFO }; null } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                trouble = r.failureText(NO_INFO, e)
                null
            }
            if (infoNumber == at) _info.update { StreamInfo(held = read ?: it.held, trouble = trouble) }
        }
    }

    /**
     * For the live feed, which only says when the stream is hidden: read as the feed opens, while
     * it isn't known to be listed, and never twice within a minute, since every read is one of
     * Broadcast Box's.
     */
    fun readInfoOnce() {
        val now = _info.value
        if (now.held?.isPublic == true || infoAskedAt?.let { SystemClock.elapsedRealtime() - it < INFO_AGAIN_MS } == true) return
        readInfo()
    }

    /**
     * Saves the title ("" clears it), and lists a hidden stream with it: null when it was saved,
     * else what to say. On the session's scope: if whoever asked has gone by then, a failure is a notice.
     */
    suspend fun saveTitle(title: String): String? {
        val r = repo ?: return VillaNetApi.notAnswering(plugin.shownName)
        val saving = r.scope.async { save("Couldn't save the title") { it.saveStreamTitle(title) } }
        return try {
            saving.await()
        } catch (e: CancellationException) {
            r.scope.launch { saving.await()?.let { r.emitNotice(it) } }
            throw e
        }
    }

    /**
     * Lists the stream again with the title it has. The title is read first: saving is the only way
     * to list it, and would otherwise put back one that was changed elsewhere since.
     */
    fun listAgain() {
        val r = repo ?: return
        if (_info.value.saving) return
        r.scope.launch {
            var unread: String? = null
            val said = save("Couldn't list your stream again") { a ->
                val now = a.streamProfile()
                if (now.available) a.saveStreamTitle(now.motd) else { unread = now.message.ifBlank { NO_INFO }; null }
            }
            r.emitNotice(said ?: unread ?: "Your stream is listed again.")
        }
    }

    /** One save at a time. What a read that set out before it answers was true before it, and is dropped. */
    private suspend fun save(failure: String, work: suspend (VillaNetApi) -> VnStreamProfile?): String? {
        if (_info.value.saving) return "The last change is still being saved."
        val at = ++infoNumber
        _info.update { it.copy(saving = true, reading = false) }
        var saved: VnStreamProfile? = null
        try {
            return plugin.trying(failure) { saved = work(it) }
        } finally {
            if (infoNumber == at) _info.update { if (saved != null) StreamInfo(held = saved) else it.copy(saving = false) }
        }
    }

    fun allowClips(on: Boolean) = change({ it.copy(allow = on) }) { a, r, before ->
        val now = a.allowClipsOfMyStream(on).allowed ?: on
        switched = ClipsSwitched(now, SystemClock.elapsedRealtime())
        r.emitNotice(clipsAllowedDone(now))
        before.copy(allow = now)
    }

    fun allowDownloads(on: Boolean) = change({ it.copy(downloads = on) }) { a, r, before ->
        val now = a.allowDownloadsOfMyClips(on).downloads ?: on
        r.emitNotice(downloadsAllowedDone(now))
        before.copy(downloads = now)
    }

    fun wipe(handle: String) = change({ it }) { a, r, before ->
        a.wipeHeldStream(handle)
        r.emitNotice(WIPED)
        before
    }

    /**
     * A change to what is kept of the stream, one at a time. A switch shows what was asked for at
     * once ([asked]), goes back if that was refused, and else stands as the server answered
     * (what [work] gives back) until the reader's document has been read again.
     */
    private fun change(asked: (ClipChanges) -> ClipChanges, work: suspend (VillaNetApi, ChatRepository, ClipChanges) -> ClipChanges) {
        val before = _changes.value
        if (before.busy) return
        val of = linkNumber
        var after = before
        _changes.value = asked(before).copy(busy = true)
        launchChange("Couldn't change that", done = { if (linkNumber == of) _changes.value = after }) { a, r ->
            after = work(a, r, before)
            untilRead = true
            if (plugin.refreshMe()) { untilRead = false; after = ClipChanges() }
        }
    }

    /** Disconnects the reader's account at [service], and says so ([said]). Its row goes once their document has been read again. */
    fun disconnect(service: SignInService, said: String) = account(service, "Couldn't disconnect ${service.title}") { a, r ->
        a.disconnectAccount(service)
        r.emitNotice(said)
    }

    /** The reader has read that somebody else connected their account at [service]. */
    fun dismiss(service: SignInService) = account(service, "Couldn't put the notice away") { a, _ -> a.dismissAccountNotice(service) }

    private fun account(service: SignInService, failure: String, work: suspend (VillaNetApi, ChatRepository) -> Unit) {
        if (service in _accountsBusy.value) return
        _accountsBusy.update { it + service }
        launchChange(failure, done = { _accountsBusy.update { it - service } }) { a, r ->
            work(a, r)
            plugin.refreshMe()
            plugin.resync()
        }
    }

    /** [work] on the session's scope, so leaving the page can't cut it short; [done] always runs after it, and a failure is a notice. */
    private fun launchChange(failure: String, done: () -> Unit, work: suspend (VillaNetApi, ChatRepository) -> Unit) {
        val r = repo
        val a = asking
        if (r == null || a == null) {
            done()
            r?.emitNotice(VillaNetApi.notAnswering(plugin.shownName))
            return
        }
        r.launchAction(failure) { try { work(a, r) } finally { done() } }
    }

    private companion object {
        const val NO_INFO = "Your stream's title can't be read right now"
        const val INFO_AGAIN_MS = 60_000L
    }
}
