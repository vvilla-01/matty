package ceo.villa.matty.plugins.villanet

import android.content.Context
import ceo.villa.matty.data.api.SocketState
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.ui.chat.Drafts
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The chat of the stream being watched ([desk], the server's in hand, which goes with it), whether it is folded away, and the reader's own switch for their streams. */
internal class StreamChatFeature(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private val _desk = MutableStateFlow<StreamChatDesk?>(null)
    val desk: StateFlow<StreamChatDesk?> = _desk
    private val following = mutableListOf<Job>()

    private val prefs by lazy { plugin.app.getSharedPreferences("matty_device", Context.MODE_PRIVATE) }
    private val _folded = MutableStateFlow<Boolean?>(null)
    /** Whether the reader folded the chat away, on this phone and for every stream; null before [readFolded]. */
    val folded: StateFlow<Boolean?> = _folded

    /** Which way the reader's own switch is going while the server is being told; null while it isn't. */
    private val _switching = MutableStateFlow<Boolean?>(null)
    val switching: StateFlow<Boolean?> = _switching

    override fun attached(repo: ChatRepository, api: VillaNetApi) {
        letGo()
        val desk = StreamChatDesk(repo.scope, Port(repo, api))
        _desk.value = desk
        desk.foreground(repo.appInForeground)
        following += repo.scope.launch { repo.socket.state.collect { if (it == SocketState.Connected) desk.back() } }
        // Also when there was more news than the phone could take in.
        following += repo.scope.launch { repo.socket.reconnected.collect { desk.back() } }
        // Another stream is watched now, or none: nothing of this one's is kept, what was being written included.
        following += repo.scope.launch {
            plugin.playingHandle.collect { playing ->
                if (desk.handle.isEmpty() || playing == desk.handle) return@collect
                Drafts.forget(chatDraft(desk.handle))
                desk.begin()
            }
        }
    }

    override fun forget() {
        letGo()
        _switching.value = null
    }

    private fun letGo() {
        following.forEach { it.cancel() }
        following.clear()
        _desk.value?.let { Drafts.forget(chatDraft(it.handle)); it.close() }
        _desk.value = null
    }

    override fun snapshotShown(snapshot: VnSnapshot) {
        // Switched off by its streamer or an admin: nothing of it is kept, and it is read anew if it comes back.
        val desk = _desk.value ?: return
        val s = snapshot.streams.firstOrNull { it.handle == desk.handle } ?: return
        if (!s.chat && desk.talk.value.loaded) desk.begin(s.handle)
    }

    override fun foreground(on: Boolean) { _desk.value?.foreground(on) }

    override fun event(name: String, event: WsEvent) {
        if (name == CHAT_EVENT) chatNews(event.data)?.let { _desk.value?.heard(it) }
    }

    /** Read as the Live tab opens. */
    fun readFolded(): Boolean = _folded.value ?: prefs.getBoolean(FOLDED, false).also { _folded.value = it }

    fun fold(on: Boolean) {
        _folded.value = on
        prefs.edit().putBoolean(FOLDED, on).apply()
    }

    /** Whether the reader's streams have a chat: this one, and later ones. */
    fun allow(on: Boolean) {
        val r = repo ?: return
        if (_switching.value != null) return
        _switching.value = on
        r.scope.launch {
            val trouble = plugin.trying(if (on) "Couldn't turn the chat on" else "Couldn't turn the chat off") { it.streamChatOn(on) }
            if (trouble != null) r.emitNotice(trouble)
            plugin.refreshMe()
            if (repo === r) _switching.value = null
        }
    }

    private class Port(private val repo: ChatRepository, private val api: VillaNetApi) : StreamChatDesk.Port {
        override val myId: String get() = repo.myId
        override suspend fun read(handle: String, tag: String?) = api.streamChat(handle, tag)
        override suspend fun say(handle: String, message: String, key: String) = api.sayInStreamChat(handle, message, key)
        override suspend fun edit(handle: String, id: String, message: String) = api.editInStreamChat(handle, id, message)
        override suspend fun delete(handle: String, id: String) = api.deleteInStreamChat(handle, id)
        override suspend fun react(handle: String, id: String, emoji: String, on: Boolean) = api.reactInStreamChat(handle, id, emoji, on)
        override fun words(failure: String, e: Throwable) = sentenceOf(e) ?: repo.failureText(failure, e)
        override fun notice(words: String) = repo.emitNotice(words)
        override fun now() = System.currentTimeMillis()
        override fun meet(posts: List<VnChatPost>) {
            repo.ensureUsers(posts.flatMap { p -> listOf(p.userId) + p.metadata.reactions.orEmpty().map { it.userId } }.distinct())
            repo.ensureMentioned(posts.map { it.post })
        }
    }

    private companion object {
        const val CHAT_EVENT = "stream_chat"
        const val FOLDED = "stream_chat_folded"
    }
}

/** What stands for a channel's id where the words being written to the chat of [stream] are kept. */
internal fun chatDraft(stream: String): String = "stream:$stream"
