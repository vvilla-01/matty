package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ceo.villa.matty.container
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.giphy.GiphyClient
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.chat.Composer
import ceo.villa.matty.ui.chat.DeleteMessageDialog
import ceo.villa.matty.ui.chat.FollowNewest
import ceo.villa.matty.ui.chat.MessageRow
import ceo.villa.matty.ui.chat.MessageRowInfo
import ceo.villa.matty.ui.chat.NewestPill
import ceo.villa.matty.ui.chat.PickerMode
import ceo.villa.matty.ui.chat.QuickReactionsRow
import ceo.villa.matty.ui.chat.ReactionsWhoSheet
import ceo.villa.matty.ui.chat.UnsentAction
import ceo.villa.matty.ui.chat.UnsentLine
import ceo.villa.matty.ui.chat.WordsOutlet
import ceo.villa.matty.ui.chat.buildRows
import ceo.villa.matty.ui.chat.gifsOffered
import ceo.villa.matty.ui.chat.glideToPresent
import ceo.villa.matty.ui.chat.newMessagesWords
import ceo.villa.matty.ui.chat.rememberNewReplies
import ceo.villa.matty.ui.chat.sameDay
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.MattySheet
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.sheetVerticalScroll
import ceo.villa.matty.ui.picker.ExpressionPicker
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/** What the Live tab has under the picture of a stream: its chat [open] or folded away, or ([off]) the word to its streamer that there is none. */
internal data class ChatPlace(val open: Boolean, val off: Boolean, val own: Boolean)

/**
 * Null where there is nothing to say of a chat: the server has none, or this stream hasn't. Its
 * streamer, whose own [mine] document says that there could be one, is told that it is off.
 */
internal fun chatPlace(s: VnStream, ended: Boolean, myId: String, mine: VnMeStreamChat?, switching: Boolean?, folded: Boolean): ChatPlace? {
    if (ended || s.isTwitch) return null
    val own = myId.isNotEmpty() && s.userId == myId && mine != null
    val on = if (own) switching ?: s.chat else s.chat
    if (!on && !own) return null
    return ChatPlace(open = on && s.chat && !folded, off = !on, own = own)
}

/** [chatPlace] of [s] as it is now; the reader's own document is asked for once where it says more than the stream does. */
@Composable
internal fun rememberChatPlace(plugin: VillaNetPlugin, host: PluginHost, s: VnStream, ended: Boolean): ChatPlace? {
    val chat = plugin.streamChat
    val me by plugin.me.collectAsState()
    val self by host.repo.me.collectAsState()
    val switching by chat.switching.collectAsState()
    val folded by chat.folded.collectAsState()
    val myId = self?.id.orEmpty()
    LaunchedEffect(myId.isNotEmpty() && s.userId == myId) { if (myId.isNotEmpty() && s.userId == myId && plugin.me.value == null) plugin.refreshMe() }
    return chatPlace(s, ended, myId, me?.streamChat, switching, folded ?: remember { chat.readFolded() })
}

/** The line over the chat, which a tap folds away and opens again, with the streamer's own switch. */
@Composable
internal fun StreamChatHead(plugin: VillaNetPlugin, place: ChatPlace, modifier: Modifier = Modifier) {
    val c = Matty.colors
    val chat = plugin.streamChat
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(Matty.RowShape)
                .then(if (place.off) Modifier else Modifier.clickable(onClickLabel = if (place.open) "Hide the chat" else "Show the chat", role = Role.Button) { chat.fold(place.open) }
                    .semantics { stateDescription = if (place.open) "Open" else "Hidden" })
                .padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Forum, null, tint = c.icon, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(16.dp))
            Text("Stream chat", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = c.title)
            if (place.own) Box(
                Modifier.clip(Matty.RowShape).toggleable(!place.off, role = Role.Switch, onValueChange = chat::allow)
                    .semantics { contentDescription = "Let people chat with my stream"; stateDescription = if (place.off) "Off" else "On" }.padding(horizontal = 4.dp),
            ) { Switch(checked = !place.off, onCheckedChange = null, modifier = Modifier.minimumInteractiveComponentSize()) }
            if (!place.off) Icon(if (place.open) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp, null, tint = c.icon, modifier = Modifier.padding(8.dp).size(24.dp))
        }
        if (place.off) Text(CHAT_OFF, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp))
    }
}

internal const val CHAT_OFF = "The chat of your streams is off. Nobody sees it until you turn it on."

/**
 * The chat of [s], drawn as any conversation in Matty is: the same messages, menus, reactions and
 * message box. [active] is off while it is there but covered (another tab, full screen): nothing is
 * asked of the server then.
 */
@Composable
internal fun StreamChat(plugin: VillaNetPlugin, host: PluginHost, s: VnStream, active: Boolean, modifier: Modifier = Modifier) {
    val c = Matty.colors
    val repo = host.repo
    val desk by plugin.streamChat.desk.collectAsState()
    // None once the server was left, a moment before the panel goes too.
    val chat = desk ?: return Box(modifier)
    val settings by LocalContext.current.container.settings.state.collectAsState()
    val known by repo.users.collectAsState()
    val held by chat.talk.collectAsState()
    val talk = if (held.handle == s.handle) held else StreamTalk(s.handle)
    val eye = remember { Any() }
    DisposableEffect(chat, s.handle, active) {
        if (active) chat.look(eye, s.handle)
        onDispose { chat.away(eye) }
    }

    // Somebody this phone hasn't met yet has the name that came with their message.
    val users = remember(known, talk.posts) {
        val strangers = talk.posts.filter { known[it.userId]?.username.isNullOrEmpty() }.associate { it.userId to User(id = it.userId, username = it.username, nickname = it.who) }
        if (strangers.isEmpty()) known else known + strangers
    }
    val today = rememberToday()
    val rows = remember(talk.posts, talk.waiting, today) { chatRows(talk, repo.myId) }
    val list = remember(s.handle) { LazyListState() }
    val news = rememberNewReplies(s.handle, list, rows, repo.myId, ::newMessagesWords, byPlace = true)
    FollowNewest(list, s.handle, rows, repo.myId) { newest, followed -> news.decided(newest, followed, rows.getOrNull(list.firstVisibleItemIndex)?.post?.id) }

    var menuFor by remember(s.handle) { mutableStateOf<String?>(null) }
    var reactTo by remember(s.handle) { mutableStateOf<String?>(null) }
    var whoFor by remember(s.handle) { mutableStateOf<Pair<String, String>?>(null) }
    var editing by remember(s.handle) { mutableStateOf<Pair<String, String>?>(null) }
    var picker by remember { mutableStateOf<Pair<PickerMode, (String) -> Unit>?>(null) }
    val scope = rememberCoroutineScope()
    val react: (Post, String) -> Unit = { p, emoji -> plugin.app.container.settings.noteEmojiUsed(emoji); chat.react(p.id, emoji) }

    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            val trouble = talk.trouble
            when {
                rows.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true, contentPadding = PaddingValues(vertical = 6.dp)) {
                    items(rows, key = { it.post.id }, contentType = { if (it.grouped) 1 else 0 }) { info ->
                        MessageRow(
                            info, users, settings,
                            onLongPress = { menuFor = it.id }, onReact = { reactTo = it.id }, onShowReactions = { p, emoji -> whoFor = p.id to emoji },
                            toggle = react,
                            unsent = { p -> NotSent(talk.waiting.firstOrNull { it.id == p.id }?.trouble, onAgain = { chat.sendAgain(p.id) }, onDelete = { chat.giveUp(p.id) }) },
                        )
                    }
                }
                trouble != null -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(trouble, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    PillButton("Try again", onClick = chat::ask)
                }
                talk.loaded -> Text(
                    chatHello(talk.lasts),
                    Modifier.align(Alignment.Center).widthIn(max = 320.dp).padding(horizontal = 24.dp, vertical = 8.dp),
                    color = c.textTertiary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                )
                else -> CenteredLoading(Modifier.align(Alignment.Center), size = 32.dp)
            }
            NewestPill(
                // A list that emptied itself doesn't count any more.
                rows.isNotEmpty() && news.count > 0, news.words, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 4.dp),
                actionLabel = "Jump to the newest message", role = Role.Button, announce = true,
            ) { scope.launch { list.glideToPresent() } }
        }
        val outlet = remember(chat) { WordsOutlet(::chatTooLong, chat::say, chat::edit) }
        Composer(
            channelId = chatDraft(s.handle), rootId = "", placeholder = "Chat with the stream",
            editing = editing, onCancelEdit = { editing = null },
            onOpenPicker = { mode, insert -> picker = mode to insert },
            modifier = Modifier.navigationBarsPadding(), active = active, outlet = outlet,
            editGone = talk.lost > 0 && editing?.let { chat.isGone(it.first) } == true,
        )
    }

    menuFor?.let { id ->
        val p = talk.posts.firstOrNull { it.id == id }
        // Deleted under the finger, or still on its way: there is nothing to do with it.
        if (p == null) LaunchedEffect(Unit) { menuFor = null }
        else ChatMessageMenu(
            p, repo.nameOf(users[p.userId]), mine = p.userId == repo.myId, moderate = talk.moderate,
            onDismiss = { menuFor = null }, onReact = { react(p.post, it) }, onMoreReactions = { reactTo = id },
            onEdit = { editing = id to p.typed }, onDelete = { chat.delete(id) },
        )
    }
    reactTo?.let { id ->
        ExpressionPicker(
            startOnGif = false, gifsEnabled = false, onEmoji = { emoji -> talk.posts.firstOrNull { it.id == id }?.let { react(it.post, emoji) }; reactTo = null },
            onGif = null, onDismiss = { reactTo = null },
        )
    }
    whoFor?.let { (id, emoji) ->
        val p = talk.posts.firstOrNull { it.id == id }
        if (p == null) LaunchedEffect(Unit) { whoFor = null } else ReactionsWhoSheet(p.post, emoji) { whoFor = null }
    }
    picker?.let { (mode, insert) ->
        val store = plugin.app.container.settings
        ExpressionPicker(
            startOnGif = mode == PickerMode.Gif, gifsEnabled = gifsOffered(repo),
            onEmoji = { name -> insert(":$name:"); store.noteEmojiUsed(name) },
            onGif = { g ->
                val md = GiphyClient.markdownFor(g)
                if (store.value.sendGifsImmediately) chat.say(md) else insert(md)
                picker = null
            },
            onDismiss = { picker = null },
        )
    }
}

/** The day it is. A chat may be open when the next one begins, or be looked at again on another day. */
@Composable
private fun rememberToday(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { today = LocalDate.now(); delay(30_000) }
        }
    }
    return today
}

/** [talk] as rows, newest first. A chat that is all of today ([now]) has no line saying so; any other says which day. */
internal fun chatRows(talk: StreamTalk, myId: String, now: Long = System.currentTimeMillis()): List<MessageRowInfo> {
    val rows = buildRows(talk.newestFirst(myId), lastViewedAt = 0, myId = myId, sendStates = talk.sending, inThread = true)
    return if (rows.all { it.post.createAt > now || sameDay(it.post.createAt, now) }) rows.map { if (it.dayHeader == null) it else it.copy(dayHeader = null) } else rows
}

/** Under a message the server didn't take: why ([trouble]), and what can be done about it. */
@Composable
private fun NotSent(trouble: String?, onAgain: () -> Unit, onDelete: () -> Unit) {
    val c = Matty.colors
    Column(Modifier.padding(top = 4.dp)) {
        UnsentLine(trouble.orEmpty(), waiting = false)
        FlowRow(Modifier.padding(start = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UnsentAction("Send again", c.link, onAgain)
            UnsentAction("Delete", c.textSecondary, onDelete)
        }
    }
}

/** A message's menu: what the one in a channel has, as far as it means something here. */
@Composable
private fun ChatMessageMenu(
    p: VnChatPost, name: String, mine: Boolean, moderate: Boolean,
    onDismiss: () -> Unit, onReact: (String) -> Unit, onMoreReactions: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var deleting by remember { mutableStateOf(false) }
    MattySheet(onDismiss, rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.sheetVerticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            QuickReactionsRow(onReact = { onReact(it); onDismiss() }, onMore = { onDismiss(); onMoreReactions() })
            Column(Modifier.padding(horizontal = 12.dp)) {
                ActionRow(Icons.Outlined.ContentCopy, "Copy text") { clipboard.setText(AnnotatedString(p.typed)); onDismiss() }
                if (mine) ActionRow(Icons.Outlined.Edit, "Edit") { onDismiss(); onEdit() }
                if (mine || moderate) ActionRow(Icons.Outlined.Delete, "Delete", tint = Matty.colors.destructive) { deleting = true }
            }
        }
    }
    if (deleting) DeleteMessageDialog(if (mine) null else name, onDismiss = { deleting = false }) { deleting = false; onDelete(); onDismiss() }
}
