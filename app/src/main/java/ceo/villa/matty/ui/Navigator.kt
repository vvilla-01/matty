package ceo.villa.matty.ui

import ceo.villa.matty.data.net.toWebUrlOrNull
import ceo.villa.matty.ui.chat.asOpened
import ceo.villa.matty.ui.chat.PostFocus
import ceo.villa.matty.ui.chat.postFocus
import ceo.villa.matty.ui.chat.threadFocus
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import ceo.villa.matty.AppContainer
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.admin.PeopleSearchTerm
import ceo.villa.matty.ui.components.PictureSpots
import ceo.villa.matty.ui.home.PanelValue
import ceo.villa.matty.ui.home.inviteInLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One photo or video in the media viewer. [fileId] marks a Mattermost attachment. */
data class MediaItem(
    val url: String,
    val video: Boolean,
    val title: String,
    val fileId: String? = null,
    val mime: String = "",
    /** A still for a video that isn't the one on screen, or that has ended: anything the image loader shows. */
    val poster: Any? = null,
) {
    /** Its place among a message's pictures ([PictureSpots]). */
    val place: String get() = fileId ?: url
}

sealed interface Route {
    data class Thread(val rootId: String) : Route
    /** A search, in the conversation [channelId] when one is given. */
    data class Search(val initial: String = "", val channelId: String? = null) : Route
    data object Settings : Route
    data object Plugins : Route
    data object Licences : Route
    data class Plugin(val id: String, val args: Map<String, String> = emptyMap()) : Route
    /** Full-screen photos and videos: every one in the post, opened at [start], swiped through. */
    data class Media(val items: List<MediaItem>, val start: Int = 0) : Route
    data class ChannelInfo(val channelId: String) : Route
    data class Pinned(val channelId: String) : Route
    data object NewMessage : Route
    /** Changing a channel, putting people in it, and looking after the ones there. */
    data class ManageChannel(val channelId: String) : Route
    data class AddPeople(val channelId: String) : Route
    data class ChannelMembers(val channelId: String) : Route
    /** A team's categories in the channel list, one of them put in order, and conversations picked for one. */
    data class Categories(val teamId: String) : Route
    data class ArrangeCategory(val teamId: String, val categoryId: String) : Route
    data class AddToCategory(val teamId: String, val categoryId: String) : Route
    /** Joining another team; [link] is an invitation that was tapped. */
    data class Teams(val link: String = "") : Route
    data object EditProfile : Route
    data object AddServer : Route
    /** A system admin's page: the Matty Plugin card and People. */
    data object Admin : Route
    /** A system admin's page for somebody else's account. */
    data class ManageUser(val userId: String) : Route
}

/**
 * The tab pill's screens. Messages has no screen of its own: it is Home with the Direct Messages
 * space picked in the rail (see [Navigator.showDirectMessages]).
 */
enum class HomeTab { Home, Activity, You }

/**
 * The rail's two buttons below the teams, whose screens open in the main area, in the place of
 * the chat and the member panel: the side bar beside it stays as it was, and in use.
 */
enum class RailPage { Discover, Plugins }

/**
 * Which rail pages are open in the main area, the one shown last. Back goes to the page shown
 * before, then to the chat, whose team (or direct messages) stays selected underneath all along.
 */
@Stable
class RailPages {
    private val shown = mutableStateListOf<RailPage>()
    val current: RailPage? get() = shown.lastOrNull()

    fun open(page: RailPage) {
        if (current == page) return
        shown.remove(page)
        shown.add(page)
    }

    /** Back: true when there was a page to close. */
    fun back(): Boolean = if (shown.isEmpty()) false else { shown.removeAt(shown.lastIndex); true }

    fun clear() = shown.clear()

    /** The pages open, the one shown last at the end: [restore] puts them back. */
    val pages: List<RailPage> get() = shown.toList()

    /** Opens exactly [pages] (as [pages] gave them), and nothing else. */
    fun restore(pages: List<RailPage>) {
        shown.clear()
        pages.forEach(::open)
    }

    companion object {
        /** Kept with the activity's saved state, so a page comes back when the process does, as the chat does. */
        val Saver: Saver<RailPages, Any> = listSaver(
            save = { pages -> pages.shown.map { it.name } },
            restore = { names -> RailPages().apply { names.forEach { n -> RailPage.entries.firstOrNull { it.name == n }?.let(::open) } } },
        )
    }
}

/** The conversation the main area shows: none while Discover or Plugins has its place. */
fun channelInMain(channelId: String?, page: RailPage?): String? = if (page == null) channelId else null

/**
 * The rail button lit for [teamId] (null: direct messages) with [page] open in the main area:
 * the page's own button while one is open, else the team's.
 */
fun railSelection(teamId: String?, page: RailPage?): String = when (page) {
    RailPage.Discover -> RailDiscover
    RailPage.Plugins -> RailPlugins
    null -> teamId ?: RailDirect
}

const val RailDirect = "rail:dm"
const val RailDiscover = "rail:discover"
const val RailPlugins = "rail:plugins"

/**
 * Where the person was when something was shared into Matty: the tab, the full-screen views open,
 * the rail's pages, the phone's panel, and the profile open. Cancel on the share's banner puts it back.
 */
data class SharePlace(
    val tab: HomeTab,
    val stack: List<Route>,
    val railPages: List<RailPage>,
    val panel: PanelValue,
    val profileUserId: String?,
)

/** App navigation + every action a message can trigger. One per signed-in session. */
@Stable
class Navigator(
    private val context: Context,
    private val c: AppContainer,
    override val repo: ChatRepository,
    private val scope: CoroutineScope,
    /** Discover or Plugins, open in the main area in place of the chat and the members. */
    val railPages: RailPages = RailPages(),
) : ChatActions, PluginHost {
    val stack = mutableStateListOf<Route>()
    /** The Admin page's People search, kept while that page is on [stack]. */
    val peopleSearch = PeopleSearchTerm()
    /** What each Search page on [stack] found, kept while it is there. */
    var searchKept = ceo.villa.matty.ui.chat.SearchKept()
        private set
    /** What the pages on [stack] hold while another page lies over them. */
    var pagesKept = PagesKept()
        private set
    /** The buttons in the conversation's header that pages open out of. */
    var pageButtons = PageButtons()
        private set
    var tab by mutableStateOf(HomeTab.Home)
    /** The page of Activity that was asked for with [openActivity]; Activity takes it (back to null). */
    var activityAsked by mutableStateOf<Int?>(null)
    /**
     * The conversation selected: at first the one opened last. That is asked of the store, not of [repo]'s
     * own server, which is as old as the session: the session goes on while Matty is closed in the
     * background, and the navigator made when it is opened again would go back to where it began.
     */
    var channelId by mutableStateOf<String?>(c.sessionStore.lastChannel(repo.server.id))
    var profileUserId by mutableStateOf<String?>(null)
    /** Whether all of the server's system-wide notification is shown ([SystemWideSheet]). */
    var notificationOpen by mutableStateOf(false)
    /** Bumped by every page asked for ([push]), also one that is on top already: what lies over the pages steps aside for both. */
    var pageAsked by mutableIntStateOf(0)
        private set
    /** Bumped to ask the panels to slide the chat into view. */
    var showChatSignal by mutableStateOf(0)
    /** A panel the phone's home screen is asked to slide to; the home screen takes it (back to null). */
    var panelAsked by mutableStateOf<PanelValue?>(null)
    /** The panel the phone's home screen shows, or is sliding to (the home screen keeps it current). */
    var panelShown: PanelValue = PanelValue.Center
    /** Where the person was when the share now waiting arrived (see [shareArrived]). */
    private var sharePlace: SharePlace? = null
    /** The conversation in the main area, marked as open in the channel list: none under a rail page. */
    val openChannelId: String? get() = channelInMain(channelId, railPages.current)

    // An activity made again under the running app opens where the last one was.
    init { PlaceKept.take(repo)?.let(::goOnFrom) }

    /** Where the person is, for [PlaceKept]. */
    fun kept() = KeptPlace(repo, SharePlace(tab, stack.toList(), railPages.pages, panelShown, profileUserId), channelId, peopleSearch.text, searchKept, pagesKept, pageButtons.left())

    private fun goOnFrom(k: KeptPlace) {
        channelId = k.channelId
        tab = k.place.tab
        stack.addAll(k.place.stack)
        railPages.restore(k.place.railPages)
        profileUserId = k.place.profileUserId
        panelAsked = k.place.panel
        peopleSearch.text = k.peopleSearched
        searchKept = k.search
        pagesKept = k.pages
        pageButtons = k.buttons
    }

    /** A team (null: direct messages) picked in the rail: its list, and the chat back in the main area. */
    fun selectSpace(teamId: String?) {
        railPages.clear()
        repo.selectTeam(teamId)
    }

    /**
     * Discover or Plugins from the rail: shown in the main area, which on a phone slides into view
     * as the chat does when a channel is picked (pressed again while it shows, it just slides there).
     */
    fun openRailPage(page: RailPage) {
        tab = HomeTab.Home
        railPages.open(page)
        showChatSignal++
    }

    /** The Messages tab: the Direct Messages space (the home screen puts its list in view). */
    fun showDirectMessages() {
        tab = HomeTab.Home
        selectSpace(null)
    }

    /** Activity at one of its pages ([ceo.villa.matty.ui.activity.ActivityPage]), whichever was read there last. */
    fun openActivity(page: Int) {
        activityAsked = page
        tab = HomeTab.Activity
    }

    /** The Home tab: back to the first server in the rail (the home screen puts its list in view). */
    fun showHome() {
        tab = HomeTab.Home
        railPages.clear()
        repo.teams.value.firstOrNull()?.let { repo.selectTeam(it.id) }
    }

    val top: Route? get() = stack.lastOrNull()
    /** The page on top, or right under the pictures that are open over it. */
    val page: Route? get() = stack.lastOrNull { it !is Route.Media }

    /** The pictures opened last, and where they have their places in the message they came from. */
    private var opened: Pair<Route.Media, PictureSpots>? = null

    /** Where the pictures of [media] have their places, for them to grow out of; null for some that came from nowhere in sight (the small player). */
    fun placesOf(media: Route.Media): PictureSpots? = opened?.takeIf { it.first === media }?.second

    /** A second tap while a screen is opening doesn't stack another copy of it. */
    fun push(r: Route) { pageAsked++; if (stack.lastOrNull() != r) { peopleSearch.pushing(r, stack); pagesKept.keepOnly(stack); stack.add(r) } }
    fun pop(): Boolean = if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); searchKept.keepOnly(stack); pagesKept.keepOnly(stack); true } else false

    /** [page] as it is on the screen. */
    val openPage: OpenPage? get() = page?.let { pageButtons.with(it) }

    /** Opens [r] out of the [button] that was pressed for it. */
    fun pushFrom(button: PageButton, r: Route) { push(r); if (top === r) pageButtons.opened(r, button) }

    /** Closes [page] if it is the one on top. What closes a page by itself, or once the server answered, may be late: the reader has gone back already, and the page under it would close too. */
    fun close(page: Route): Boolean = if (top == page) pop() else false

    /** Closes the pages about [channelId], and the threads whose messages went with it. */
    fun closePagesOf(channelId: String) {
        stack.removeAll { r ->
            when (r) {
                is Route.ChannelInfo -> r.channelId == channelId
                is Route.Pinned -> r.channelId == channelId
                is Route.ManageChannel -> r.channelId == channelId
                is Route.AddPeople -> r.channelId == channelId
                is Route.ChannelMembers -> r.channelId == channelId
                is Route.Thread -> repo.posts.value[r.rootId].let { it == null || it.channelId == channelId }
                else -> false
            }
        }
        searchKept.keepOnly(stack)
    }

    /**
     * The reader left [channelId], or archived it: its pages close, and when it was the open
     * conversation the channel list comes up in its place. Anything else they went on to stays.
     */
    fun conversationGone(channelId: String) {
        closePagesOf(channelId)
        if (this.channelId != channelId) return
        this.channelId = null
        c.sessions.rememberLocation(repo.currentTeamId.value, null)
        panelAsked = PanelValue.Start
    }

    /** The reader is in another team, picked in the rail already: its channel list comes up, to choose where to go. */
    fun teamJoined() {
        tab = HomeTab.Home
        railPages.clear()
        panelAsked = PanelValue.Start
    }

    fun selectChannel(id: String, reveal: Boolean = true) {
        // Something shared from another app goes into the conversation picked next, even the open one.
        if (ShareInbox.pending) ShareInbox.target = id
        channelId = id
        val ch = repo.channels.value[id]
        if (ch != null && ch.teamId.isNotEmpty() && ch.teamId != repo.currentTeamId.value) repo.selectTeam(ch.teamId)
        c.sessions.rememberLocation(repo.currentTeamId.value, id)
        if (reveal) {
            tab = HomeTab.Home
            // Opened from Discover (a channel joined), a notification or a link: the main area
            // shows the conversation, not the page that had its place.
            railPages.clear()
            showChatSignal++
        }
    }

    /**
     * Something was shared into Matty: the channel list, to pick where it goes. With no share
     * waiting before it ([keepPlace]), where the person was is kept first, for Cancel; a share
     * that replaces a waiting one keeps the place kept for that. Then the full-screen views, the
     * profile sheet and what plugins float over the app close, and the list opens (a phone's
     * panels slide to it; the wide layout shows it already).
     */
    fun shareArrived(keepPlace: Boolean) {
        if (keepPlace) sharePlace = SharePlace(tab, stack.toList(), railPages.pages, panelShown, profileUserId)
        tab = HomeTab.Home
        stack.clear()
        clearTheWay()
        panelAsked = PanelValue.Start
    }

    /**
     * Something asked for from outside the app (a share, a tapped notification) is to be seen: the
     * profile sheet, the system-wide notification's and what plugins float over the app, which would
     * lie over it, close.
     */
    fun clearTheWay() {
        profileUserId = null
        notificationOpen = false
        c.plugins.active.value.forEach { it.closeOverlays() }
    }

    /** Cancel on the share's banner: nothing is shared, and the person is back where they were. */
    fun cancelShare() {
        ShareInbox.clear()
        val p = sharePlace ?: return
        sharePlace = null
        tab = p.tab
        stack.clear()
        stack.addAll(p.stack)
        railPages.restore(p.railPages)
        profileUserId = p.profileUserId
        panelAsked = p.panel
    }

    // ---- ChatActions ---------------------------------------------------------------------

    override fun openUser(userId: String) {
        repo.ensureUsers(listOf(userId))
        profileUserId = userId
    }

    override fun openUsername(username: String) {
        val known = repo.users.value.values.firstOrNull { it.username.equals(username, true) }
        if (known != null) { openUser(known.id); return }
        scope.launch {
            ceo.villa.matty.data.runCatchingCancellable { repo.client.userByUsername(username) }.onSuccess { u ->
                repo.users.value = repo.users.value + (u.id to u)
                profileUserId = u.id
            }.onFailure { repo.emitNotice("No one called @$username here") }
        }
    }

    override fun openChannel(channelId: String) {
        stack.clear()
        selectChannel(channelId)
    }

    override fun openChannelByName(name: String) {
        val team = repo.currentTeamId.value
        val ch = repo.channels.value.values.firstOrNull { it.name == name && (team == null || it.teamId == team) }
            ?: repo.channels.value.values.firstOrNull { it.name == name }
        if (ch != null) openChannel(ch.id) else repo.emitNotice("You're not in ~$name")
    }

    /**
     * To be asked again once an answer of the server is there: whether the reader is still in the conversation and on the
     * page of now, in the same tab and with the same one of the rail's pages open. It opens nothing over what they went
     * on to meanwhile.
     */
    private fun stillHere(): () -> Boolean {
        val channel = channelId
        val page = top
        val where = tab
        val rail = railPages.current
        return { channelId == channel && top == page && tab == where && railPages.current == rail }
    }

    override fun openThread(rootId: String) {
        if (ShareInbox.pending) ShareInbox.target = "thread:$rootId"
        push(Route.Thread(rootId))
    }

    /** A message asked for, waiting for its channel's or its thread's list to bring it into view. */
    var focus by mutableStateOf<PostFocus?>(null)
    private var focusAsked = 0

    /**
     * A message, opened where it is: its channel at the message, or its thread at the message
     * (see [postFocus]).
     */
    fun openPost(post: ceo.villa.matty.data.api.Post) =
        openFocus(postFocus(post, repo.collapsedThreads, repo.channels.value.containsKey(post.channelId), ++focusAsked))

    /** The thread of [rootId], at the message [postId]. */
    override fun openPostInThread(postId: String, channelId: String, rootId: String) =
        openFocus(threadFocus(postId, channelId, rootId, ++focusAsked))

    private fun openFocus(f: PostFocus) {
        focus = f
        if (f.inThread) openThread(f.rootId) else openChannel(f.channelId)
    }

    /** A link waiting for the person to say it may open: where it goes, and the host it really reaches. */
    var pendingLink by mutableStateOf<Pair<String, String>?>(null)

    /** A link held down: shown in full, to copy or open. */
    var heldLink by mutableStateOf<String?>(null)

    override fun confirmUrl(url: String, host: String) { pendingLink = url to host }

    /** With "Ask before opening links" on: a link that leaves Matty, waiting for the person's yes. */
    var outsideLink by mutableStateOf<OutsideLink?>(null)

    /** The link just said yes to (or shown in full with its own Open): it isn't asked about again. */
    private var agreed: String? = null

    /** Opens [link], which the person has seen where it goes and agreed to. */
    fun openAgreed(link: OutsideLink) {
        agreed = link.url
        try {
            when {
                link.app != null -> openIn(link.url, link.app)
                link.inApp -> openInApp(link.url)
                else -> openUrl(link.url)
            }
        } finally { agreed = null }
    }

    /** While a link opens as every other one, whatever app Settings has for it. */
    private var usualWay = false

    /** Opens [url] in [app], picked for this one link. */
    fun openIn(url: String, app: LinkApp) {
        if (asks(url, inApp = true, app)) return
        val link = videoLinkOf(url)
        if (app != LinkApp.Usual && link != null && app.open(context, link)) return
        agreed = url
        usualWay = true
        try { if (url.toWebUrlOrNull()?.isHttps == true) openInApp(url) else openUrl(url) } finally { agreed = null; usualWay = false }
    }

    /** Whether [url] went to the app that Settings has for such links. */
    private fun handedOn(url: String): Boolean = !usualWay && openInLinkApp(context, url)

    /** Whether [url] waits for a yes first; then the question is up. */
    private fun asks(url: String, inApp: Boolean, app: LinkApp? = null): Boolean {
        if (agreed != null || !asksBefore(url, c.settings.value.confirmLinks, repo.client::isSameOrigin)) return false
        outsideLink = OutsideLink(url, inApp, app)
        return true
    }

    override fun showLink(url: String) { heldLink = url }

    override fun openUrl(url: String) {
        // Server-relative links ("/team/pl/…", "/plug/…") are links into this server.
        val target = url.trim().let { if (it.startsWith("/") && !it.startsWith("//")) repo.client.baseUrl + it else it }
        // Links into this server open natively where we can (exact origin only).
        val site = repo.client.baseUrl
        if (repo.client.isSameOrigin(target)) c.plugins.resolveLink(target, site)?.let { (p, args) -> push(Route.Plugin(p.id, args)); return }
        if (repo.client.isSameOrigin(target)) {
            // An invitation to a team of this server: joined here, once the reader has seen what it is.
            if (inviteInLink(target, repo.client.origin) != null) { push(Route.Teams(target)); return }
            val path = target.toWebUrlOrNull()?.encodedPath?.removePrefix(repo.client.origin.encodedPath.trimEnd('/')).orEmpty()
            when (val place = serverPlaceOf(path)) {
                is ServerPlace.Message -> {
                    val here = stillHere()
                    scope.launch {
                        ceo.villa.matty.data.runCatchingCancellable { repo.client.post(place.id) }.onSuccess { p -> if (here()) openPost(p) }
                            .onFailure { repo.emitNotice(repo.failureText("Couldn't open the message", it)) }
                    }
                    return
                }
                is ServerPlace.InTeam -> {
                    val team = repo.teams.value.firstOrNull { it.name == place.team }
                    when {
                        place.team == ServerPlace.ANY_TEAM -> openChannelByName(place.name)
                        team == null -> repo.emitNotice("You're not in the team ${place.team}")
                        else -> channelLinked(team.id, place.name, repo.channels.value.values)?.let { openChannel(it.id) } ?: repo.emitNotice("You're not in ~${place.name}")
                    }
                    return
                }
                is ServerPlace.Person -> { openUsername(place.username); return }
                // One that isn't known here opens in the browser, as anything else of the server does.
                is ServerPlace.Group -> repo.channels.value.values.firstOrNull { it.isGroup && it.name == place.name }?.let { openChannel(it.id); return }
                null -> {}
            }
        }
        if (asks(target, inApp = false)) return
        if (handedOn(target)) return
        // One with no scheme is https: the same reading a link's words are checked against (LinkHosts.kt).
        val uri = runCatching { Uri.parse(asOpened(target)) }.getOrNull() ?: return
        // Message text, attachments and link previews are written by other people: only web
        // and mail links leave the app. intent:, file:, content:, javascript: and app schemes don't.
        when (uri.scheme?.lowercase()) {
            "https", "http" -> runCatching {
                CustomTabsIntent.Builder()
                    .setDefaultColorSchemeParams(CustomTabColorSchemeParams.Builder().setToolbarColor(0xFF000000.toInt()).build())
                    .setShowTitle(true).build()
                    .apply { intent.addCategory(Intent.CATEGORY_BROWSABLE); if (straysToLinkApp(context, uri, usualWay)) intent.toBrowser() }
                    .launchUrl(context, uri)
            }.onFailure { browse(uri) }
            "mailto", "tel" -> browse(uri)
            else -> repo.emitNotice("Matty doesn't open ${uri.scheme}: links")
        }
    }

    /**
     * A YouTube or Spotify card's own address (https, built by Matty from the link's checked id):
     * to the app that Settings has for YouTube, or to their own when it is installed, so it plays
     * there; in a Custom Tab otherwise.
     */
    override fun openInApp(url: String) {
        if (url.toWebUrlOrNull()?.isHttps != true || asks(url, inApp = true)) return
        if (handedOn(url)) return
        if (straysToLinkApp(context, Uri.parse(url), usualWay)) return openUrl(url)
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
        if (context !is android.app.Activity) view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(view) }
        catch (_: ActivityNotFoundException) { openUrl(url) }
        catch (_: SecurityException) { openUrl(url) }
    }

    private fun browse(uri: Uri) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { repo.emitNotice("No app can open that link") }
    }

    override fun openMedia(url: String, isVideo: Boolean, title: String) = push(Route.Media(listOf(MediaItem(url, isVideo, title))))

    override fun openPicture(url: String, title: String, from: PictureSpots) = comingFrom(from) { openMedia(url, title = title) }

    override fun openGallery(files: List<FileInfo>, index: Int, from: PictureSpots) = comingFrom(from) { openGallery(files, index) }

    /** [open] opens pictures out of their places [from], unless they are open already. */
    private inline fun comingFrom(from: PictureSpots, open: () -> Unit) {
        val before = top
        open()
        (top as? Route.Media)?.takeIf { it !== before }?.let { opened = it to from }
    }

    override fun openGallery(files: List<FileInfo>, index: Int) {
        val media = files.filter { it.isImage || it.isVideo }
        if (media.isEmpty()) return
        val at = media.indexOf(files.getOrNull(index)).coerceAtLeast(0)
        push(Route.Media(media.map { f ->
            MediaItem(
                repo.client.fileUrl(f.id), f.isVideo, f.name, fileId = f.id, mime = f.mimeType,
                poster = when {
                    !f.isVideo -> null
                    f.hasPreviewImage -> repo.client.filePreviewUrl(f.id)
                    else -> ceo.villa.matty.data.net.VideoStill(f.id, repo.client.fileUrl(f.id))
                },
            )
        }, at))
    }

    fun openAttachment(file: FileInfo) = openGallery(listOf(file), 0)

    /** A non-media file waiting for the user to confirm saving it to Downloads. */
    var pendingDownload by mutableStateOf<FileInfo?>(null)

    override fun openFile(file: FileInfo) {
        if (file.isImage || file.isVideo) openAttachment(file) else pendingDownload = file
    }

    /** Saves a Mattermost attachment to Downloads/Matty, on an explicit tap. */
    fun downloadAttachment(fileId: String, name: String, mime: String) {
        val safe = ceo.villa.matty.data.net.Downloader.safeName(name)
        repo.emitNotice("Downloading $safe…")
        scope.launch {
            ceo.villa.matty.data.runCatchingCancellable { c.downloader.saveAttachment(repo.client, fileId, name, mime) }
                .onSuccess { repo.emitNotice("Saved $safe to Downloads/Matty") }
                .onFailure { repo.emitNotice(repo.failureText("Couldn't download $safe", it)) }
        }
    }

    /** Saves a picture or GIF in a message that is no attachment, as it is shown from [address], to Downloads/Matty, on an explicit tap. */
    fun downloadPicture(address: String) {
        val what = if (ceo.villa.matty.ui.chat.looksGif(address)) "GIF" else "picture"
        repo.emitNotice("Downloading the $what…")
        scope.launch {
            ceo.villa.matty.data.runCatchingCancellable { c.downloader.savePicture(c.imageLoader, address) }
                .onSuccess { repo.emitNotice("Saved the $what to Downloads/Matty") }
                .onFailure { repo.emitNotice(pictureFailure(what, address, it)) }
        }
    }

    /** Why a picture wasn't saved. One loaded from another site says nothing of the server: that one can be reached. */
    private fun pictureFailure(what: String, address: String, e: Throwable): String {
        val failure = "Couldn't download the $what"
        return when {
            e is ceo.villa.matty.data.net.Downloader.NotSavable -> "Matty can't save this kind of picture"
            repo.client.isSameOrigin(address) -> repo.failureText(failure, e)
            ceo.villa.matty.data.net.NetErrors.isUnreachable(e) -> "$failure. Couldn't reach ${address.toWebUrlOrNull()?.host ?: "its site"}."
            else -> failure
        }
    }

    override fun search(terms: String) = push(Route.Search(terms))

    override fun openPlugin(pluginId: String, args: Map<String, String>) = push(Route.Plugin(pluginId, args))

    override fun messageUser(userId: String) {
        val here = stillHere()
        scope.launch {
            ceo.villa.matty.data.runCatchingCancellable { repo.openDirect(userId) }
                .onSuccess { ch -> if (here()) { profileUserId = null; repo.selectTeam(repo.currentTeamId.value); openChannel(ch.id) } }
                .onFailure { repo.emitNotice(repo.failureText("Couldn't open the conversation", it)) }
        }
    }

    // ---- PluginHost ----------------------------------------------------------------------

    override fun openPanel(pluginId: String, args: Map<String, String>) {
        // From a profile over that very panel nothing opens, which is what makes the profile step aside.
        if (top == Route.Plugin(pluginId, args)) profileUserId = null
        openPlugin(pluginId, args)
    }
}
