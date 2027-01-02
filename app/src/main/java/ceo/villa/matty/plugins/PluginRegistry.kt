package ceo.villa.matty.plugins

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import ceo.villa.matty.AppContainer
import ceo.villa.matty.container
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.villanet.VillaNetPlugin
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What a plugin's UI gets to work with. */
interface PluginHost {
    val repo: ChatRepository
    fun openPanel(pluginId: String, args: Map<String, String> = emptyMap())
    fun openUrl(url: String)
    fun openChannel(channelId: String)
    /** Somebody's profile sheet, over whatever is on screen. */
    fun openUser(userId: String)
    /** The search page, with [terms] searched for ("#hashtag", for one). */
    fun search(terms: String)
}

/**
 * A full-screen surface a plugin contributes (the Matty plugin's panel, for one). [title] is what
 * it is called when the module has nothing better: see [MattyPlugin.panelTitle].
 */
class PluginPanel(
    val title: String,
    val icon: ImageVector,
    val content: @Composable (host: PluginHost, args: Map<String, String>, onClose: () -> Unit) -> Unit,
)

/** What [MattyPlugin.adminNews] has for a system admin: [says], what the mark stands for, and whether it is [trouble] or only news. */
data class AdminNews(val says: String, val trouble: Boolean)

/**
 * One line of [MattyPlugin.checks]: [text], what was found; [warning] when that is not as it should
 * be, [passed] only when what was checked holds (neither: not known yet). Settings draws it as a
 * row with a mark, under [title], which says what was checked.
 */
data class PluginCheck(val text: String, val warning: Boolean, val passed: Boolean = false, val title: String = "")

/**
 * [MattyPlugin.update]'s line: [text], the page a tap opens ([link]; null when it is only shown),
 * the install a button beside it offers ([install]; null for none), and why the last install
 * failed ([trouble]), said under it.
 */
data class PluginUpdate(val text: String, val link: String?, val install: PluginInstall? = null, val trouble: String? = null)

/** An install [PluginUpdate] offers: the question a tap asks first ([title], [text]), and what Install then starts. */
class PluginInstall(val title: String, val text: String, val start: () -> Unit)

/**
 * A native Matty integration for a Mattermost server plugin.
 *
 * Mattermost's own mobile app cannot run web plugins, so plugin features simply disappear on
 * phones. Matty's answer is native modules: each one declares the server plugin id it speaks
 * for, and is switched on automatically when that plugin is active on the server. Everything
 * here is optional — implement only what the plugin needs. See docs/PLUGINS.md.
 */
interface MattyPlugin {
    /** The Mattermost plugin id, e.g. "ceo.villa.matty". */
    val id: String
    /** What the plugin itself is called, whatever a server names it: the Plugins screen lists it so. */
    val name: String
    /** What it adds, in one short sentence: under the name there. */
    val description: String
    /** The plugin's own icon, a drawable in its own colours, beside the name there; null shows the [panel]'s. */
    val icon: Int? get() = null

    /**
     * Ids the server plugin had before, that links posted then name (`/plug/<id>/...`): they
     * open in this module as its own do.
     */
    val formerIds: Set<String> get() = emptySet()

    /**
     * What the panel's button in the channel header is called, which may change while it runs: the
     * Matty plugin says what the server calls it. [PluginPanel.title] when it can't change.
     */
    @Composable
    fun panelTitle(): String = panel?.title.orEmpty()

    /** Custom post types (post.type) this module draws natively. */
    val postTypes: Set<String> get() = emptySet()

    /** Native rendering for one of [postTypes]. */
    @Composable
    fun PostContent(post: Post, host: PluginHost) {}

    /** A panel shown from the channel header, the plugin hub and deep links. */
    val panel: PluginPanel? get() = null

    /**
     * The draft of the message box that the [panel] shows right now (the chat of a stream), which a
     * mention from a profile opened over the panel goes into. Null while it shows none.
     */
    fun messageBox(): String? = null

    /** A count shown in red on the panel's button in the channel header (0 shows none). */
    @Composable
    fun panelBadge(): Int = 0

    /**
     * A standing line about the module itself, for the Plugins screen: something the reader
     * should know before expecting it to work (VillaNET: the server's plugin is older than this
     * app works with). Null when all is well.
     */
    @Composable
    fun notice(): String? = null

    /**
     * What the module found when it checked the server's plugin, or the app against it, one line
     * each, for Settings, Verification (the Matty plugin: whether its release is signed, and
     * whether the server verified this app). Empty when there is nothing to say.
     */
    @Composable
    fun checks(): List<PluginCheck> = emptyList()

    /**
     * A newer release of the server's plugin, for the Plugins screen, said to the server's system
     * admins only (the Matty plugin: when the server looks for releases), and while an install of
     * it runs, where that stands. Null when there is none to tell.
     */
    @Composable
    fun update(): PluginUpdate? = null

    /** Called when the Plugins screen opens: a module reads again what its [update] line says. */
    fun onPluginsShown() {}

    /**
     * A card on the Admin page, which only system admins reach (the Matty plugin: how its updates
     * stand, Check now, and Install). Nothing by default.
     */
    @Composable
    fun AdminCard(host: PluginHost) {}

    /**
     * Whether something waits for a system admin on the Admin page (the Matty plugin: something on
     * the server needs attention, or a newer version is out), for the quiet mark beside the way
     * there. Null when nothing does, and for anybody who is no system admin.
     */
    @Composable
    fun adminNews(): AdminNews? = null

    /**
     * Cards on the Admin page's page for one person, which only system admins reach (the Matty
     * plugin: letting them in, their XP, their connections). Nothing by default.
     */
    @Composable
    fun AdminUserCards(userId: String, host: PluginHost) {}

    /** Called when a server with this plugin becomes active. */
    fun onAttach(repo: ChatRepository) {}
    fun onDetach() {}

    /** WebSocket events the plugin published, already filtered to `custom_<id>_*`. */
    fun onEvent(name: String, event: WsEvent) {}

    fun onForeground(foreground: Boolean) {}

    /**
     * What this module knows about a person right now, for everywhere a person is shown: on the
     * air, in voice, what they're doing, whether their custom status is the plugin's own. Null
     * when it has nothing to say. See [PersonFacts]; read it through [personOf].
     *
     * It is asked for every avatar and every member row, so a module should make it one lookup
     * that only changes when this person's facts do (VillaNET keeps a map by user id and
     * subscribes each caller to its one entry).
     */
    @Composable
    fun person(userId: String): PersonFacts? = null

    /**
     * Drawn over the coloured band across the top of a user's profile sheet, and of your own on
     * the You page and Your profile, filling [modifier]'s bounds, which are three wide by one high
     * on every screen (VillaNET: the person's banner, the part of it they chose, and on your own a
     * way to change it). The band shows wherever this draws nothing. [inView]: whether it can be
     * seen now. The sheet always can be while it is open; the You page can only while it is the tab
     * shown, with no full-screen view over it and the app in front, and Your profile likewise while
     * no other page is over it.
     */
    @Composable
    fun ProfileBanner(userId: String, host: PluginHost, modifier: Modifier, inView: Boolean) {}

    /**
     * What a module keeps for as long as a user's profile sheet is open, composed outside the
     * sheet, after it (VillaNET: the crop screen for one's banner, a window of its own over the
     * sheet). Not inside it: Material builds the sheet's window, and all composed in it, afresh
     * when the screen's density changes, and what was held there went. The You page keeps it for
     * your own for as long as the page is composed (under a full-screen view too), except while
     * your own profile sheet or Your profile, which keep it themselves, is open over it.
     */
    @Composable
    fun ProfileOver(userId: String, host: PluginHost) {}

    /**
     * A line about your banner ([ProfileBanner]), under your name on the You page and over it on
     * Your profile, or nothing (VillaNET: why the last change to it failed). It brings its own
     * space above it. The profile sheet says the same among its [ProfileExtras].
     */
    @Composable
    fun ProfileBannerNote(userId: String, host: PluginHost) {}

    /**
     * When this module's server plugin last saw [userId] connected to the server, in ms (0 when it
     * never has), or null when it has nothing to say: it does not note it, it refused, or it did
     * not answer. A profile asks only about somebody offline who is neither a bot nor the reader,
     * and says the newer of this and Mattermost's own time (see [lastSeenOf]).
     */
    suspend fun lastSeen(userId: String): Long? = null

    /** Extra rows on a user's profile sheet (e.g. "Live now — Watch"). */
    @Composable
    fun ProfileExtras(userId: String, host: PluginHost) {}

    /**
     * Something small at the end of the line somebody's name is on, on their profile sheet and on
     * your own You page (VillaNET: their level in a ring, while levels are on). The name wraps in
     * the room it leaves.
     */
    @Composable
    fun ProfileBesideName(userId: String, host: PluginHost, modifier: Modifier) {}

    /**
     * Right after somebody's @username on the same two pages, no taller than its text (VillaNET:
     * the icons of the services they connected).
     */
    @Composable
    fun ProfileBesideHandle(userId: String, host: PluginHost, modifier: Modifier) {}

    /**
     * What a module adds to Your profile, the page where you change your name, your picture and
     * the rest, under who you are (VillaNET: your look, as others see it, and the ways to change
     * it). It brings its own space above it. The page also draws your [ProfileBanner] and keeps
     * your [ProfileOver] while it is open.
     */
    @Composable
    fun YourProfile(host: PluginHost) {}

    /**
     * Rows of the plugin's own among those of the You tab, right under "Your profile": what a reader
     * looks for there and not in the panel. Use ActionRow. Draw nothing while there is nothing to open.
     */
    @Composable
    fun YouRows(host: PluginHost) {}

    /**
     * Drawn behind somebody's row in the member list, filling [modifier]'s bounds, when their
     * [PersonLook.picture] says they have a picture there (VillaNET: it slightly softened, under a
     * scrim of their background colour, or black). Nothing by default.
     */
    @Composable
    fun NameBackdrop(userId: String, modifier: Modifier) {}

    /**
     * Floating UI the module shows over whatever is on screen, without leaving it (VillaNET pops
     * a clip out over the chat it was shared in). Drawn above the app while a server with the
     * plugin is signed in.
     */
    @Composable
    fun Overlay(host: PluginHost) {}

    /** Closes what [Overlay] floats over the app (something shared is to be picked from the channel list). */
    fun closeOverlays() {}

    /**
     * Rows the module adds to a team's channel list, after its categories, where the list ends
     * (VillaNET: the voice channels and who is in them). Called in the list's
     * composition, so the module collects what it needs here; the returned rows are added to the
     * list as they are, their keys starting with the module's [id]. Null adds nothing.
     */
    @Composable
    fun sidebarSection(host: PluginHost, teamId: String): (androidx.compose.foundation.lazy.LazyListScope.() -> Unit)? = null

    /**
     * Whether the module has something going on you'd want to control from anywhere (VillaNET: a
     * stream playing with its panel closed). While it does, Matty floats [MiniBar] just above the
     * bottom pills of the home screen and of threads.
     */
    @Composable
    fun hasMiniBar(): Boolean = false

    /** That control: one pill about 56dp tall, as wide as [modifier] allows; it handles its own taps. */
    @Composable
    fun MiniBar(host: PluginHost, modifier: Modifier) {}

    /**
     * What goes on here now that switching to another server would end, asked at the moment of the
     * switch (the Matty plugin: a voice channel, a stream). Null when nothing does.
     */
    fun ongoing(): Ongoing? = null

    /**
     * Whether this server's admin is trying AVIF for pictures (the Matty plugin, while its setting
     * for that is on). Only then does Settings offer to send photos as AVIF, and only then does
     * that take effect ([ceo.villa.matty.data.media.AvifTest]).
     */
    val triesAvif: StateFlow<Boolean> get() = NOT_SAID

    /**
     * Whether a photo in a message may be a WebP on this server: Mattermost's own previews of one
     * are washed out, and here something puts them right (the Matty plugin, from 4.12.0 on, where
     * it can). Anywhere else photos go as JPEG ([ceo.villa.matty.data.media.photosDrawnAs]).
     */
    val takesWebpPhotos: StateFlow<Boolean> get() = NOT_SAID

    /** "Check again" under Verification in Settings: what [checks] says is found out anew, once a tap. */
    fun checkAgain() {}

    /** Return a reason to stop a message from being sent (e.g. a secret pasted by mistake). */
    fun checkOutgoing(text: String): String? = null

    /** Handle an in-app link such as `/plug/<id>/...`; return panel args to open, or null. */
    fun panelArgsForLink(path: String): Map<String, String>? = null
}

private val NOT_SAID = MutableStateFlow(false)

/** What a module has going on that ends with its server's session: see [MattyPlugin.ongoing]. */
data class Ongoing(val voice: Boolean, val watching: Boolean)

/** Someone in voice chat: talking freely, with their mic muted, or deafened (hearing nothing, and muted too). */
enum class VoiceState { Open, Muted, Deafened }

/**
 * What someone is doing right now, shown Discord-style under their name: "Playing ELDEN RING", or
 * "Streaming ELDEN RING" when their live stream is of that very game. [title] is empty when the
 * source knows they're in a game but not which; [source] is where it comes from ("Steam").
 */
data class UserActivity(val kind: Kind, val title: String, val source: String) {
    enum class Kind { Playing, Streaming }
}

/**
 * What plugins know about one person, for everywhere that person is shown.
 *
 * @property live On the air right now: a LIVE ring on their avatar everywhere.
 * @property voice In voice chat: a mic on their avatar (crossed headphones when deafened). Null when they aren't.
 * @property activity What they're doing, Discord-style under their name ("Playing ELDEN RING").
 * @property holdsStatus The custom status beside their name is the plugin's doing rather than
 *   their own words (VillaNET borrows it for its live badge while they broadcast). Lines that say
 *   what somebody is up to leave such a status out: it only repeats the LIVE ring.
 */
data class PersonFacts(
    val live: Boolean = false,
    val voice: VoiceState? = null,
    val activity: UserActivity? = null,
    val holdsStatus: Boolean = false,
    /** Their level (VillaNET's levels), shown as "Lv N" beside their name; null when there are none. */
    val level: Int? = null,
    /** How they chose their name and row to look; null when they chose nothing, or there is nothing to choose. */
    val look: PersonLook? = null,
    /** The awards they show beside their name (VillaNET's), in order; empty for most people. */
    val awards: List<PersonAward> = emptyList(),
) {
    /** Two modules' facts about one person, as one. */
    operator fun plus(o: PersonFacts) = PersonFacts(
        live || o.live, voice ?: o.voice, activity ?: o.activity, holdsStatus || o.holdsStatus, level ?: o.level, look ?: o.look,
        awards.ifEmpty { o.awards },
    )

    companion object {
        /** Nothing to say. */
        val None = PersonFacts()
    }
}

/**
 * One award beside somebody's name, already worked out by the module that knows of it: its picture
 * ([art], with [studs] gold studs along its lower rim), and [says], what a screen reader hears of it.
 */
data class PersonAward(@param:androidx.annotation.DrawableRes val art: Int, val studs: Int = 0, val says: String = "")

/**
 * How somebody chose to look, every colour made readable by the plugin's server: [name] as chosen
 * (null for none), drawn as [nameOnDark] on a dark surface and [nameOnLight] on a light one (see
 * [isDarkSurface]); [background] behind their row in the member list; [accent] for their
 * profile's band, and [accentOnDark] or [accentOnLight] where it carries words; [text] for every
 * word on a row with a background or a [picture], which the server picked to read on it.
 */
data class PersonLook(
    val name: androidx.compose.ui.graphics.Color? = null,
    val nameOnDark: androidx.compose.ui.graphics.Color? = null,
    val nameOnLight: androidx.compose.ui.graphics.Color? = null,
    val background: androidx.compose.ui.graphics.Color? = null,
    val accent: androidx.compose.ui.graphics.Color? = null,
    val accentOnDark: androidx.compose.ui.graphics.Color? = null,
    val accentOnLight: androidx.compose.ui.graphics.Color? = null,
    val text: androidx.compose.ui.graphics.Color? = null,
    val picture: Boolean = false,
) {
    /** Whether their row has a surface of its own (a background or a picture) that its words are drawn on. */
    val surfaced: Boolean get() = background != null || picture
}

/** The scrim over a picture behind a name: the person's background colour (black with none) at this opacity, over the picture softened by [NAME_PICTURE_BLUR_DP]. */
const val NAME_SCRIM_OPACITY = 0.7f

/**
 * How far the picture behind a name is softened: the standard deviation of a Gaussian blur, in dp.
 * Enough that a busy picture stays quiet behind the words, and so little that it can still be made
 * out. The words' contrast does not rest on it: the scrim alone holds it, whatever the picture.
 */
const val NAME_PICTURE_BLUR_DP = 1

/**
 * Whether a surface of [color] is dark by the looks' one rule: its relative luminance (WCAG) is
 * under 0.18. A name is drawn in its colour for dark surfaces there, and for light ones elsewhere.
 */
fun isDarkSurface(color: androidx.compose.ui.graphics.Color): Boolean = relativeLuminance(color) < 0.18

/** WCAG's relative luminance of [color] (its alpha left out). */
fun relativeLuminance(color: androidx.compose.ui.graphics.Color): Double {
    fun lin(c: Float): Double = if (c <= 0.04045f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    return 0.2126 * lin(color.red) + 0.7152 * lin(color.green) + 0.0722 * lin(color.blue)
}

/** What [plugins] draw behind [userId]'s row (see [MattyPlugin.NameBackdrop]). */
@Composable
fun NameBackdrops(userId: String, modifier: Modifier) {
    val plugins by androidx.compose.ui.platform.LocalContext.current.container.plugins.active.collectAsState()
    plugins.forEach { p -> androidx.compose.runtime.key(p.id) { p.NameBackdrop(userId, modifier) } }
}

/** What the active plugins say about [userId] right now ([PersonFacts.None] when nothing, or nobody). */
@Composable
fun personOf(userId: String?): PersonFacts {
    if (userId.isNullOrEmpty()) return PersonFacts.None
    val plugins by androidx.compose.ui.platform.LocalContext.current.container.plugins.active.collectAsState()
    var facts = PersonFacts.None
    // Every plugin asked, each under its own key, so the calls line up the same way every time.
    plugins.forEach { p -> androidx.compose.runtime.key(p.id) { p.person(userId)?.let { facts += it } } }
    return facts
}

/** Whether the server on screen tries AVIF ([MattyPlugin.triesAvif]), as it is now. */
@Composable
fun avifTried(): Boolean {
    val plugins by androidx.compose.ui.platform.LocalContext.current.container.plugins.active.collectAsState()
    return plugins.map { p -> androidx.compose.runtime.key(p.id) { p.triesAvif.collectAsState().value } }.any { it }
}

/** What [modules] say of when [userId] was last on: the newest answer, null when none says. See [MattyPlugin.lastSeen]. */
suspend fun lastSeenOf(modules: List<MattyPlugin>, userId: String): Long? = modules.mapNotNull { it.lastSeen(userId) }.maxOrNull()

class PluginRegistry(private val c: AppContainer) {
    /** Built-in native modules. Add new ones here. */
    val builtIn: List<MattyPlugin> = listOf(
        VillaNetPlugin(c),
    )

    private val _active = MutableStateFlow<List<MattyPlugin>>(emptyList())
    val active: StateFlow<List<MattyPlugin>> = _active

    private var jobs = listOf<Job>()

    fun attach(repo: ChatRepository) {
        jobs.forEach { it.cancel() }
        _active.value.forEach { it.onDetach() }
        _active.value = emptyList()
        jobs = listOf(
            repo.scope.launch {
                repo.webappPlugins.collect { server ->
                    val ids = server.map { it.id }.toSet()
                    val next = builtIn.filter { it.id in ids }
                    val prev = _active.value
                    (prev - next.toSet()).forEach { it.onDetach() }
                    (next - prev.toSet()).forEach { it.onAttach(repo) }
                    _active.value = next
                }
            },
            repo.scope.launch {
                repo.events.collect { e ->
                    if (!e.event.startsWith("custom_")) return@collect
                    for (p in _active.value) {
                        val prefix = "custom_${p.id}_"
                        if (e.event.startsWith(prefix)) p.onEvent(e.event.removePrefix(prefix), e)
                    }
                }
            },
        )
    }

    /** Signing out or switching servers: plugins drop their client, token and playback. */
    fun detachAll() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        _active.value.forEach { it.onDetach() }
        _active.value = emptyList()
    }

    /** Whether the server on screen tries AVIF ([MattyPlugin.triesAvif]), asked once. */
    fun triesAvif(): Boolean = _active.value.any { it.triesAvif.value }

    /** Whether photos may go as WebP to the server on screen ([MattyPlugin.takesWebpPhotos]), asked once. */
    fun takesWebpPhotos(): Boolean = _active.value.any { it.takesWebpPhotos.value }

    fun onForeground(fg: Boolean) = _active.value.forEach { it.onForeground(fg) }

    fun forPostType(type: String): MattyPlugin? = _active.value.firstOrNull { type in it.postTypes }

    /** The module for a plugin this server is running; null when it isn't (a module is nothing without its plugin). */
    fun byId(id: String): MattyPlugin? = _active.value.firstOrNull { it.id == id }

    fun checkOutgoing(text: String): String? = _active.value.firstNotNullOfOrNull { it.checkOutgoing(text) }

    /** Resolve `{site}/plug/<pluginId>/<rest>` links into a plugin panel. */
    fun resolveLink(url: String, siteUrl: String): Pair<MattyPlugin, Map<String, String>>? = linkTarget(_active.value, url, siteUrl)
}

/**
 * Which of [modules] a `{site}/plug/<pluginId>/<rest>` link opens, and with what: the module whose
 * plugin id the link names, now or before ([MattyPlugin.formerIds]). Null for any other link.
 */
internal fun linkTarget(modules: List<MattyPlugin>, url: String, siteUrl: String): Pair<MattyPlugin, Map<String, String>>? {
    val path = url.removePrefix(siteUrl.trimEnd('/')).takeIf { it != url || url.startsWith("/") } ?: return null
    if (!path.startsWith("/plug/")) return null
    val rest = path.removePrefix("/plug/")
    val pid = rest.substringBefore('/')
    val p = modules.firstOrNull { it.id == pid } ?: modules.firstOrNull { pid in it.formerIds } ?: return null
    val args = p.panelArgsForLink(rest.removePrefix(pid)) ?: return null
    return p to args
}
