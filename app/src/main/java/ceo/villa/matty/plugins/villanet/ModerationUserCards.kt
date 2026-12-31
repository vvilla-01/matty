package ceo.villa.matty.plugins.villanet

import android.os.SystemClock
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MilitaryTech
import androidx.compose.material.icons.outlined.MusicOff
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What was read about somebody is read again once it is this old. */
private const val PERSON_FOR_MS = 60_000L

/**
 * What the plugin knows of one person that a system admin can change, picked out of the lists it
 * keeps for everybody. Each part is read by itself, so that one that can't be read hides no other.
 */
@Stable
internal class PersonAbout(val userId: String, val work: PageWork, private val changes: () -> Int) {
    val letIn = PageRead<PersonLetIn>()
    val setUp = PageRead<PersonSetUp>()
    val points = PageRead<PersonPoints>()
    val clipping = PageRead<PersonClipping>()
    val sharing = PageRead<PersonSharing>()
    val sounds = PageRead<PersonSounds>()
    val accounts: Map<SignInService, PageRead<PersonAccount>> = SignInService.entries.associateWith { PageRead() }

    private var readChange = -1
    private var readAt = 0L

    /** Whether it is time to read it (again): something was done since, here or on another page, it is old, or the points were left out while it wasn't known that there are [levels]. */
    fun due(now: Long, levels: Boolean): Boolean =
        readChange != changes() || now - readAt >= PERSON_FOR_MS || (levels && points.value == null && points.failed == null)

    suspend fun read(plugin: VillaNetPlugin, repo: ChatRepository, levels: Boolean) {
        val api = plugin.asking
        val change = changes()
        suspend fun <T : Any> PageRead<T>.of(failure: String, load: suspend (VillaNetApi) -> T) =
            read({ refusalOf(repo, failure, it) }) { load(api ?: throw NotAnswering(plugin.shownName)) }
        coroutineScope {
            launch { letIn.of("Couldn't read who is let in") { personLetIn(it.letInList(), userId) } }
            launch { setUp.of("Couldn't read who can't set up streaming") { personSetUp(it.publishKeys(), userId) } }
            launch { clipping.of("Couldn't read the clips") { personClipping(it.clipsAdmin(), userId) } }
            launch { sharing.of("Couldn't read the preview pictures") { personSharing(it.stillsAdmin(), userId) } }
            launch { sounds.of("Couldn't read the sounds") { personSounds(it.adminSounds(), userId) } }
            if (levels) launch {
                points.of("Couldn't read their XP") {
                    val all = it.levelsAdmin()
                    // Said only while levels are on, and only to somebody who may watch. Neither is a reason to hide what can be done.
                    val now = if (all.enabled) runCatchingCancellable { it.levelPerson(userId) }.getOrNull() else null
                    personPoints(all, now, userId)
                }
            }
            accounts.forEach { (service, read) -> launch { read.of("Couldn't read the ${service.title} accounts") { personAccount(it.connections(service), userId) } } }
        }
        readChange = change
        readAt = SystemClock.elapsedRealtime()
    }
}

/** On the let-in list, as [entry] says, or not (null). [readOnly]: the list can't be changed just now. */
internal data class PersonLetIn(val entry: VnLetInPerson?, val readOnly: Boolean)
internal fun personLetIn(d: VnLetInList, userId: String) = PersonLetIn(d.people.firstOrNull { it.userId == userId }, d.readOnly)

/** [makes]: this server makes people's bearer tokens. [kept]: an admin unlinked this person, who can't set up streaming again until one allows it. [stream]: the one they have. */
internal data class PersonSetUp(val makes: Boolean, val kept: VnLetInPerson?, val stream: VnStreamPerson? = null)
internal fun personSetUp(d: VnPublishKeys, userId: String) =
    PersonSetUp(d.on, d.blocked.firstOrNull { it.userId == userId }, d.people.firstOrNull { it.userId == userId })

/** [xp] is null when the server didn't say; [line] is all it did. */
internal data class PersonPoints(val on: Boolean, val xp: Long?, val line: String)
internal fun personPoints(all: VnLevelsAdmin, now: VnLevelPerson?, userId: String): PersonPoints {
    val row = all.top.firstOrNull { it.userId == userId }
    return when {
        now != null -> PersonPoints(all.enabled, now.xp, pointsLine(now))
        row != null -> PersonPoints(all.enabled, row.xp, "Level ${row.level} · ${thousands(row.xp)} XP")
        else -> PersonPoints(all.enabled, null, if (all.enabled) "Their level follows from it" else "Levels are off, and the XP is kept")
    }
}

internal data class PersonClipping(val stopped: Boolean, val clips: Int, val upvotes: Int)
internal fun personClipping(d: VnClipsAdmin, userId: String): PersonClipping {
    val row = d.people.firstOrNull { it.userId == userId }
    return PersonClipping(d.blocked.any { it.userId == userId }, row?.clips ?: 0, row?.upvotes ?: 0)
}

internal data class PersonSharing(val stopped: Boolean)
internal fun personSharing(d: VnStillsAdmin, userId: String) = PersonSharing(d.blocked.any { it.userId == userId })

internal data class PersonSounds(val stopped: Boolean)
internal fun personSounds(d: VnAdminSounds, userId: String) = PersonSounds(d.blocked.any { it.userId == userId })

/** The account they connected ([entry]), if any, and whether they may not. */
internal data class PersonAccount(val entry: VnConnectedPerson?, val stopped: Boolean)
internal fun personAccount(d: VnConnections, userId: String) = PersonAccount(d.people.firstOrNull { it.userId == userId }, d.blocked.any { it.userId == userId })

internal fun personAccountLine(service: SignInService, a: PersonAccount): String = when {
    a.entry != null -> connectedLine(service, a.entry).ifEmpty { "Connected" }
    a.stopped -> "Can't connect"
    else -> "Not connected"
}

/** Holds what was read about the person whose page is open, so that scrolling their card away and back asks nothing anew. */
internal class PersonDesk(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private var held: Pair<ChatRepository, PersonAbout>? = null

    /** Moves when anything was changed about anybody, from any of an admin's pages: what is held may be wrong by it. */
    var changes by mutableIntStateOf(0)
        private set

    fun changed() { changes++ }

    override fun forget() { held = null }

    fun about(userId: String, repo: ChatRepository): PersonAbout {
        held?.let { (r, p) -> if (r === repo && p.userId == userId) return p }
        return PersonAbout(userId, PageWork(plugin, repo)) { changes }.also { held = repo to it }
    }
}

/** On Manage user: everything of the plugin's that a system admin can change about one person. */
@Composable
internal fun PersonAdminCards(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val api = plugin.api ?: return
    val repo = host.repo
    val about = remember(api, repo, userId) { plugin.personDesk.about(userId, repo) }
    val work = about.work
    val access by plugin.access.collectAsState()
    val people by repo.users.collectAsState()
    val levels = ModerationTopic.Levels.offered(access?.version)
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(about, plugin.personDesk.changes, levels, tries) {
        if (tries > 0 || about.due(SystemClock.elapsedRealtime(), levels)) about.read(plugin, repo, levels)
    }

    // The questions name them: somebody only found by the search is not known here yet.
    LaunchedEffect(repo, userId) { repo.ensureUsers(listOf(userId)) }
    val who = people[userId]?.let { repo.nameOf(it) } ?: "This person"
    val free = !work.busy
    var asking by remember { mutableStateOf<Asking?>(null) }
    var setting by remember { mutableStateOf(false) }
    var account by remember { mutableStateOf<SignInService?>(null) }

    MattyCard(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) {
        Text(plugin.displayName(), style = MaterialTheme.typography.titleSmall, color = Matty.colors.title, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp).semantics { heading() })

        Part(about.letIn, Icons.Outlined.LockOpen, "Who may watch") { d ->
            val locked = "The list can't be changed just now."
            val entry = d.entry
            if (entry == null) ActionRow(Icons.Outlined.PersonAdd, "Let them in", if (d.readOnly) locked else "They can watch without a stream of their own", enabled = free && !d.readOnly) {
                work.run("in", "Couldn't let them in") { a -> usernameOf(repo, userId).let { letInDone(it, a.letIn(it)) } }
            } else ActionRow(Icons.Outlined.PersonRemove, "Take off the list of who may watch", if (d.readOnly) locked else letInSince(entry), tint = Matty.colors.destructive, enabled = free && !d.readOnly) {
                asking = Asking(takeOffWords(who, null)) { work.run("off", "Couldn't take them off the list") { it.takeOffLetIn(userId); takenOffWords(who) } }
            }
        }
        about.setUp.value?.stream?.let { p ->
            StreamRows(p, plugin.shownName, enabled = free, onTake = { asking = Asking(takeOverWords(who, plugin.shownName, p.ends)) { takeOver(work, userId, who, plugin.shownName, p.ends) } }) {
                asking = Asking(resetTokenWords(who)) { resetToken(work, userId, who, plugin.shownName) }
            }
        }
        ActionRow(Icons.Outlined.LinkOff, "Unlink their stream", "It stops counting as theirs", tint = Matty.colors.destructive, enabled = free) {
            asking = Asking(unlinkWords(who, makes = about.setUp.value?.makes == true)) { work.run("unlink", "Couldn't unlink their stream") { a -> unlinkedWords(who, a.unlinkPerson(usernameOf(repo, userId)), plugin.shownName) } }
        }
        // Only while there is something to give back: nearly nobody is kept from it, and an older plugin knows nothing of it.
        about.setUp.value?.kept?.let { ActionRow(Icons.Outlined.LockOpen, "Let them set up streaming again", keptFromSetUpLine(it.copy(name = "")), enabled = free) { allowSetUp(work, userId, who) } }

        if (levels) Part(about.points, Icons.Outlined.MilitaryTech, "XP") { d ->
            ActionRow(Icons.Outlined.Edit, "Set their XP", d.line, enabled = free) { setting = true }
            if (d.xp != 0L) ActionRow(Icons.Outlined.RemoveCircleOutline, "Take all their XP away", tint = Matty.colors.destructive, enabled = free) {
                asking = Asking(resetXpWords(who, d.xp)) { work.run("xp", "Couldn't take their XP away") { a -> a.resetXp(usernameOf(repo, userId)).message.ifBlank { "Their XP is gone." } } }
            }
        }

        about.accounts.forEach { (service, read) ->
            Part(read, Icons.Outlined.Link, service.title) { d ->
                ActionRow(if (d.stopped) Icons.Outlined.Block else Icons.Outlined.Link, service.title, personAccountLine(service, d), enabled = free) { account = service }
            }
        }

        Part(about.clipping, Icons.Outlined.Block, "Clips") { d ->
            ClippingRow(d.stopped, enabled = free) { if (d.stopped) letClip(work, userId, who) else asking = Asking(blockClippingWords(who)) { stopClipping(work, userId, who) } }
            if (d.upvotes > 0) ActionRow(Icons.Outlined.RestartAlt, "Reset their score", "Their ${counted(d.upvotes.toLong(), "upvote")} so far stop counting for Best Clipper", tint = Matty.colors.destructive, enabled = free) {
                asking = Asking(resetScoreWords(who, d.upvotes)) { resetScore(work, userId, who) }
            }
        }
        Part(about.sharing, Icons.Outlined.HideImage, "Preview pictures") { d ->
            SharingRow(d.stopped, enabled = free) { if (d.stopped) letShare(work, userId, who) else asking = Asking(blockStillsWords(who)) { stopSharing(work, userId, who) } }
        }
        Part(about.sounds, Icons.Outlined.MusicOff, "Soundboard") { d ->
            SoundsRow(d.stopped, enabled = free) { if (d.stopped) letPlaySounds(work, repo, userId, who) else asking = Asking(blockSoundsWords(who)) { stopSounds(work, repo, userId, who) } }
        }

        val unread = listOf(about.letIn, about.setUp, about.clipping, about.sharing, about.sounds) + about.accounts.values + listOfNotNull(about.points.takeIf { levels })
        if (unread.any { it.failed != null }) ActionRow(Icons.Outlined.ErrorOutline, "Try again", "Not everything could be read") { tries++ }
    }

    AskFirst(asking) { asking = null }
    if (setting) XpDialog(who, about.points.value?.xp, onDismiss = { setting = false }) { xp ->
        work.run("xp", "Couldn't change their XP") { a -> a.setXp(usernameOf(repo, userId), xp).message.ifBlank { "Saved." } }
    }
    account?.let { service ->
        val d = about.accounts[service]?.value
        val done = { account = null }
        when {
            d == null -> {}
            d.entry != null -> AccountSheet(host, work, service, who, d.entry, profile = false, onAsk = { asking = it }, onDismiss = done)
            d.stopped -> StoppedSheet(work, service, who, userId, done)
            else -> NotConnectedSheet(work, service, who, userId, { asking = it }, done)
        }
    }
}

/** Stops somebody using the soundboard, or lets them again. */
@Composable
private fun SoundsRow(stopped: Boolean, enabled: Boolean, onClick: () -> Unit) =
    if (stopped) ActionRow(Icons.Outlined.LockOpen, "Let them use the soundboard again", "They can't play or add sounds now", enabled = enabled, onClick = onClick)
    else ActionRow(Icons.Outlined.MusicOff, "Stop them from using the soundboard", "The sounds they added stay", tint = Matty.colors.destructive, enabled = enabled, onClick = onClick)

private fun stopSounds(work: PageWork, repo: ChatRepository, userId: String, who: String) =
    work.run("sounds:$userId", "Couldn't stop them") { it.blockFromSounds(usernameOf(repo, userId), true); "$who can't use the soundboard now." }
private fun letPlaySounds(work: PageWork, repo: ChatRepository, userId: String, who: String) =
    work.run("sounds:$userId", "Couldn't let them use it again") { it.blockFromSounds(usernameOf(repo, userId), false); "$who can use the soundboard again." }

/** One part of what is known: [content] once it is read, and until then (or while it can't be) a row that says so. */
@Composable
private fun <T : Any> Part(read: PageRead<T>, icon: ImageVector, label: String, content: @Composable (T) -> Unit) {
    val now = read.value
    if (now != null) content(now)
    else ActionRow(icon, label, read.failed ?: "Reading…", enabled = false) {}
}
