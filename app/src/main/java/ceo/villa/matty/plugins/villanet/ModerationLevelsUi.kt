package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MilitaryTech
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.MenuPickSheet
import ceo.villa.matty.ui.components.MenuSource
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.WordsDialog
import ceo.villa.matty.ui.theme.Matty

/** Somebody whose points are open: their [xp] when it is known already. */
private data class PointsOf(val userId: String, val name: String, val xp: Long?)

/** The points people have from chatting: the first ten, and anybody's to change or take away. It works while levels are off too. */
@Composable
internal fun LevelsPage(plugin: VillaNetPlugin, host: PluginHost, onClose: () -> Unit) {
    val repo = host.repo
    val work = rememberWork(plugin, host)
    val read = rememberRead<VnLevelsAdmin>(plugin, "levels")
    val refreshes = remember { Refreshes() }
    KeepRead(plugin, repo, read, work, refreshes, "Couldn't read the levels") { it.levelsAdmin() }

    var finding by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<PointsOf?>(null) }
    var setting by remember { mutableStateOf<PointsOf?>(null) }
    var asking by remember { mutableStateOf<Asking?>(null) }

    ModerationPage(ModerationTopic.Levels.title, plugin.displayName(), Icons.Outlined.MilitaryTech, read, refreshes, onClose) { d ->
        if (!d.enabled) item(key = "off") { PageLine(LEVELS_OFF) }
        item(key = "find") {
            PillButton("Find somebody", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), icon = Icons.Outlined.Search, primary = true, enabled = !work.busy, loading = work.busy) { finding = true }
        }
        item(key = "head") { SectionLabel(levelsHead(d), Modifier.padding(start = 16.dp, top = 8.dp)) }
        if (d.top.isEmpty()) item(key = "none") { PageLine("The people with the most XP show here.") }
        items(d.top, key = { "top:" + it.userId }) { p ->
            val name = p.title.ifBlank { personCalled(p.displayName, p.username, p.userId) }
            PersonRow(host, p.userId, "${p.rank}. $name", "Level ${p.level} · ${thousands(p.xp)} XP", enabled = !work.busy) { chosen = PointsOf(p.userId, name, p.xp) }
        }
        if (d.top.isNotEmpty()) item(key = "all") { PageLine("Taking everybody's XP away at once is done in the System Console, where a copy can be saved first.") }
    }

    if (finding) MenuPickSheet(repo, MenuSource.People, null, "Whose XP?", onDismiss = { finding = false }) { id, name ->
        finding = false
        chosen = PointsOf(id, name, read.value?.top?.firstOrNull { it.userId == id }?.xp)
    }
    chosen?.let { p ->
        PointsSheet(plugin, p, on = read.value?.enabled == true, onDismiss = { chosen = null }, onProfile = { chosen = null; host.openUser(p.userId) },
            onSet = { xp -> chosen = null; setting = p.copy(xp = xp) },
            onReset = { xp ->
                chosen = null
                asking = Asking(resetXpWords(p.name, xp)) {
                    work.run("xp", "Couldn't take their XP away") { api -> api.resetXp(usernameOf(repo, p.userId)).let { read.took(it); it.message.ifBlank { "Their XP is gone." } } }
                }
            })
    }
    setting?.let { p ->
        XpDialog(p.name, p.xp, onDismiss = { setting = null }) { xp ->
            work.run("xp", "Couldn't change their XP") { api -> api.setXp(usernameOf(repo, p.userId), xp).let { read.took(it); it.message.ifBlank { "Saved." } } }
        }
    }
    AskFirst(asking, Icons.Outlined.MilitaryTech) { asking = null }
}

/** One person's points, read as it opens (the server says them only while levels are [on]), and what can be done about them. */
@Composable
private fun PointsSheet(plugin: VillaNetPlugin, p: PointsOf, on: Boolean, onDismiss: () -> Unit, onProfile: () -> Unit, onSet: (Long?) -> Unit, onReset: (Long?) -> Unit) {
    var now by remember(p.userId) { mutableStateOf<VnLevelPerson?>(null) }
    LaunchedEffect(p.userId, on) { if (on) runCatchingCancellable { plugin.asking?.levelPerson(p.userId) }.onSuccess { now = it } }
    val xp = now?.xp ?: p.xp
    RowsSheet(p.name, now?.let(::pointsLine) ?: p.xp?.let { "${thousands(it)} XP" }, onDismiss) {
        ActionRow(Icons.Outlined.Edit, "Set their XP", "Their level follows from it") { onSet(xp) }
        ActionRow(Icons.Outlined.RemoveCircleOutline, "Take all their XP away", tint = Matty.colors.destructive) { onReset(xp) }
        ActionRow(Icons.Outlined.Person, "Open their profile") { onProfile() }
    }
}

/** Asks how much XP [who] is to have. [had]: what they have now, to start from. */
@Composable
internal fun XpDialog(who: String, had: Long?, onDismiss: () -> Unit, onSet: (Long) -> Unit) = WordsDialog(
    "Set the XP of $who", "XP", "Set", initial = had?.toString().orEmpty(), icon = Icons.Outlined.MilitaryTech,
    hint = "This is all the XP they have from then on, whatever they had before.", max = XP_MOST.toString().length,
    length = { typed -> typed.count { it.isDigit() } }, problem = ::xpProblem, keyboard = KeyboardType.Number, onDismiss = onDismiss,
) { typed -> xpTyped(typed)?.let(onSet); null }
