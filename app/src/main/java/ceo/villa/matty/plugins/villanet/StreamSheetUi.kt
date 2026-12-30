package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.HeadsetOff
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.plugins.VoiceState
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.rememberLinkWays
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.twitchWords

// ---- a title, with what is in it ------------------------------------------------------------------

/**
 * A stream's title with its links, #hashtags and @names working, as they do in a chat: a link
 * opens, a hashtag is searched for, a name opens that person. Somebody the app doesn't know is
 * asked for once; until there is such a person, and when there is none, the name is only words.
 * [onLeave] is called before a tap goes elsewhere in Matty (a sheet closes itself first).
 */
@Composable
internal fun StreamTitle(
    host: PluginHost, s: VnStream, style: TextStyle, color: Color, modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE, link: Color = Matty.colors.link, name: Color = Matty.colors.accent,
    /** Over a picture, where a colour alone may not tell a link from the words. */
    underlined: Boolean = false,
    onCut: (Boolean) -> Unit = {}, onLeave: () -> Unit = {},
) {
    val repo = host.repo
    val config by repo.config.collectAsState()
    val people by repo.mentionLabels.collectAsState()
    val parts = remember(s.motd, s.isTwitch, config) { titleParts(s.motd, hashtagLeast(config), withNames = !s.isTwitch) }
    LaunchedEffect(parts) { if (parts.any { it is TitlePart.Name }) repo.ensureMentioned(listOf(Post(id = "", message = s.motd))) }
    val leave by rememberUpdatedState(onLeave)
    val words = remember(parts, people, link, name, underlined) {
        titleText(parts, people, link, name, underlined) { part ->
            when (part) {
                is TitlePart.Link -> {
                    // A link into this server opens in Matty; any other leaves what is on screen where it was.
                    if (repo.client.isSameOrigin(part.url)) leave()
                    host.openUrl(part.url)
                }
                is TitlePart.Tag -> { leave(); host.search("#${part.tag}") }
                is TitlePart.Name -> repo.users.value.values.firstOrNull { it.username.equals(part.username, true) }?.let { leave(); host.openUser(it.id) }
                is TitlePart.Words -> {}
            }
        }
    }
    Text(words, modifier, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, onTextLayout = { onCut(it.hasVisualOverflow) })
}

/** [parts] as text to draw: a name only somebody in [people] has is written as a chat writes them, any other as it was typed. */
internal fun titleText(parts: List<TitlePart>, people: Map<String, String>, link: Color, name: Color, underlined: Boolean = false, onTap: (TitlePart) -> Unit): AnnotatedString = buildAnnotatedString {
    val line = if (underlined) TextDecoration.Underline else null
    val linked = TextLinkStyles(SpanStyle(color = link, textDecoration = line))
    val named = TextLinkStyles(SpanStyle(color = name, fontWeight = FontWeight.Medium, textDecoration = line))
    for (p in parts) {
        val who = (p as? TitlePart.Name)?.let { people[it.username] }
        when {
            p is TitlePart.Words || (p is TitlePart.Name && who == null) -> append(p.text)
            p is TitlePart.Name -> withLink(LinkAnnotation.Clickable("mention", named) { onTap(p) }) { append("@$who") }
            else -> withLink(LinkAnnotation.Clickable(if (p is TitlePart.Tag) "tag" else "url", linked) { onTap(p) }) { append(p.text) }
        }
    }
}

/** Under the player and on a profile: the stream's title, two lines of it until it is tapped, then all of it (in a bounded space of its own). */
@Composable
internal fun FoldedTitle(host: PluginHost, s: VnStream, modifier: Modifier = Modifier) {
    if (s.motd.isBlank()) return
    // Which stream's is unfolded, not only that one is: kept while the tab is away, it could meet another stream.
    var unfolded by rememberSaveable { mutableStateOf<String?>(null) }
    val open = unfolded == s.handle
    var cut by remember(s.motd) { mutableStateOf(false) }
    val folds = open || cut
    Box(
        modifier.fillMaxWidth().clip(Matty.RowShape)
            .then(if (folds) Modifier.clickable(onClickLabel = if (open) "Show less" else "Show the whole title") { unfolded = if (open) null else s.handle } else Modifier)
            .padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        StreamTitle(
            host, s, MaterialTheme.typography.bodyMedium, Matty.colors.text,
            if (open) Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()) else Modifier,
            maxLines = if (open) Int.MAX_VALUE else 2, onCut = { if (!open) cut = it },
        )
    }
}

// ---- small facts ------------------------------------------------------------------------------------

/** Headphones beside the name of somebody in voice (a crossed microphone when muted, crossed headphones when deafened). */
@Composable
internal fun VoiceMark(plugin: VillaNetPlugin, userId: String, modifier: Modifier = Modifier, tint: Color = Matty.colors.textSecondary) {
    val snap by plugin.snapshot.collectAsState()
    val v = voiceHere(snap, userId) ?: return
    Icon(voiceIcon(v.state), voiceWords(v), tint = tint, modifier = modifier.size(15.dp))
}

internal fun voiceIcon(state: VoiceState): ImageVector = when (state) {
    VoiceState.Open -> Icons.Outlined.Headphones
    VoiceState.Muted -> Icons.Outlined.MicOff
    VoiceState.Deafened -> Icons.Filled.HeadsetOff
}

/** Something about the stream being watched that a tap says more of. */
@Composable
private fun FactPill(text: String, label: String, icon: ImageVector? = null, faces: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.minimumInteractiveComponentSize().clip(CircleShape).background(c.pill).clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .heightIn(min = 34.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (faces != null) { faces(); Spacer(Modifier.width(8.dp)) }
        if (icon != null) { Icon(icon, null, tint = c.icon, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, color = c.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
    }
}

/** Under the player, in a row that scrolls sideways: who is watching, the streamer in voice, and the same stream on Twitch. Nothing where nothing of it is known. */
@Composable
internal fun WatchedFacts(plugin: VillaNetPlugin, host: PluginHost, s: VnStream, gutter: Dp) {
    val context = LocalContext.current
    val snap by plugin.snapshot.collectAsState()
    val watchers = watchersShown(s)?.takeIf { it.isNotEmpty() }
    val voice = voiceHere(snap, s.userId)
    val twitch = alsoTwitchUrl(s)
    if (watchers == null && voice == null && twitch == null) return
    Row(Modifier.bleed(gutter).fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (watchers != null) FactPill(watchingWords(s).orEmpty(), "Who is watching", faces = { Faces(host, watchers.take(3), 20.dp) }) { plugin.watching.show(s, inPanel = true) }
        if (voice != null) FactPill(voiceWords(voice), "Voice channel", voiceIcon(voice.state)) {
            // Before the voice server's channels were sent there is no channel to open.
            if (voice.channel != null) openVoiceChannel(plugin, host, voice.channel) else plugin.watching.show(s, inPanel = true)
        }
        if (twitch != null) FactPill(ALSO_ON_TWITCH, twitchWords(twitch), Icons.AutoMirrored.Outlined.OpenInNew) { openOutside(context, twitch) }
    }
}

/** A few of [people]'s pictures, overlapping. Says nothing by itself: what it stands beside does. */
@Composable
internal fun Faces(host: PluginHost, people: List<VnWatcher>, size: Dp, ring: Color = Matty.colors.pill) {
    Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
        people.forEach { w -> Avatar(if (w.userId.isNotEmpty()) host.repo.avatarUrl(w.userId) else null, w.who, size, ringColor = ring) }
    }
}

// ---- while it is waited for ---------------------------------------------------------------------------

/** Over the picture while a stream that dropped is waited for: calm, and nothing to do but watch it come back (or stop). */
@Composable
internal fun WaitingOverlay(h: HeldStream) {
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 300.dp).padding(16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LoadingIndicator(Modifier.size(36.dp), color = Color.White)
            Spacer(Modifier.height(10.dp))
            Text(waitingWords(h), color = Color.White, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(waitingHint(h), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
    }
}

// ---- the sheet about a stream -----------------------------------------------------------------------------

/** The sheet about a stream, over whatever it was opened from (a card, the player, a profile). */
@Composable
internal fun StreamOverlay(plugin: VillaNetPlugin, host: PluginHost) {
    val about by plugin.watching.about.collectAsState()
    about?.let { StreamSheet(plugin, host, it.stream, it.inPanel) }
    // Gone with the screen it was opened over.
    DisposableEffect(Unit) { onDispose { plugin.watching.closeAbout() } }
}

/**
 * Everything the server says of a stream: how long it has been live, its whole title, whether its
 * streamer is in voice or on Twitch too, and who is watching. Followed while it is open; [opened]
 * is how it was at first, which stays once it ends.
 */
@Composable
private fun StreamSheet(plugin: VillaNetPlugin, host: PluginHost, opened: VnStream, inPanel: Boolean) {
    val c = Matty.colors
    val context = LocalContext.current
    val snap by plugin.snapshot.collectAsState()
    val playing by plugin.playingHandle.collectAsState()
    val now = rememberNow()
    val listed = snap?.streams?.firstOrNull { it.handle == opened.handle }
    val s = listed ?: opened
    val close = { plugin.watching.closeAbout() }
    val facts = if (listed == null) "This stream has ended" else listOfNotNull(
        when { s.paused -> "Paused"; s.alwaysOn -> "24/7 channel"; else -> liveForWords(s, now) ?: "Live" },
        watchingWords(s),
    ).joinToString(" · ")
    RowsSheet(s.name, facts, onDismiss = close) {
        if (s.motd.isNotBlank()) {
            StreamTitle(host, s, MaterialTheme.typography.bodyLarge, c.text, Modifier.padding(horizontal = 8.dp), onLeave = close)
            Spacer(Modifier.height(12.dp))
        }
        if (listed != null && playing != s.handle) {
            val outside = s.isTwitch && !plugin.twitchHereNow()
            PillButton(
                if (outside) twitchWords(twitchChannelUrl(s.twitchLogin)) else "Watch", Modifier.padding(horizontal = 8.dp).fillMaxWidth(), primary = true,
                icon = if (outside) Icons.AutoMirrored.Outlined.OpenInNew else Icons.Outlined.PlayArrow,
            ) { close(); plugin.watching.watchFrom(host, s, inPanel) }
            Spacer(Modifier.height(8.dp))
        }
        if (s.userId.isNotEmpty()) ActionRow(Icons.Outlined.Person, "Profile") { close(); host.openUser(s.userId) }
        voiceHere(snap, s.userId)?.let { v ->
            val accounts by plugin.accounts.collectAsState()
            ActionRow(voiceIcon(v.state), voiceWords(v), voiceDetail(v, steamGameOf(accounts, s.userId)).ifEmpty { null }, enabled = v.channel != null) {
                v.channel?.let { close(); openVoiceChannel(plugin, host, it) }
            }
        }
        if (listed != null) alsoTwitchUrl(s)?.let { page ->
            ActionRow(Icons.AutoMirrored.Outlined.OpenInNew, ALSO_ON_TWITCH, "Opens ${s.alsoTwitch}'s channel ${rememberLinkWays(page).app?.let { "in ${it.label}" } ?: "there"}") { openOutside(context, page) }
        }
        val watchers = watchersShown(s)
        if (listed != null && watchers != null && watchers.size + s.others > 0) {
            Row(Modifier.padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Visibility, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Watching", style = MaterialTheme.typography.titleSmall, color = c.title, modifier = Modifier.semantics { heading() })
            }
            watchers.forEach { w -> WatcherRow(host, w.userId, w.who) { close(); host.openUser(w.userId) } }
            othersWords(s)?.let { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) }
        }
    }
}

/** Somebody in a list of people, whom a tap opens (when the server says which account is theirs). */
@Composable
internal fun WatcherRow(host: PluginHost, userId: String, name: String, onOpen: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(enabled = userId.isNotEmpty(), onClickLabel = "Profile", role = Role.Button, onClick = onOpen)
            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(if (userId.isNotEmpty()) host.repo.avatarUrl(userId) else null, name, 36.dp, ringColor = c.card)
        Spacer(Modifier.width(12.dp))
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
