package ceo.villa.matty.plugins.villanet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.FormatColorText
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DontMemoize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ceo.villa.matty.container
import ceo.villa.matty.plugins.PersonLook
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SavingSheet
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.nameColor
import ceo.villa.matty.ui.components.sheetVerticalScroll
import ceo.villa.matty.ui.home.accentButton
import ceo.villa.matty.ui.home.headerNameColor
import ceo.villa.matty.ui.home.isGuest
import ceo.villa.matty.ui.home.neutralOn
import ceo.villa.matty.ui.theme.LocalMattyColors
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.theme.Palette
import ceo.villa.matty.ui.theme.mattyColors
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.takeWhile
import kotlin.math.roundToInt

// ---- your look, on Your profile -------------------------------------------------------------------

/**
 * Your look on Your profile, while the server has profile looks on: your name as others see it, a
 * round button for each part of the look, filled with what is chosen now, and Reset, once there is
 * something to reset. The three colours open the editor; the picture opens the photo picker, or,
 * once there is one, a sheet to change or remove it.
 */
@Composable
internal fun VillaNetYourLook(plugin: VillaNetPlugin, host: PluginHost) {
    val access by plugin.access.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    if (outdated != null || snap?.looks == null || !looksOffered(access?.version)) return
    val repo = host.repo
    val me by repo.me.collectAsState()
    if (me?.takeIf { !it.isBot && !isGuest(it) } == null) return
    val c = Matty.colors
    val looks by plugin.looks.collectAsState()
    val busy by plugin.bannerBusy.collectAsState()
    val changing by plugin.changing.collectAsState()
    val trouble by plugin.lookTrouble.collectAsState()
    val editing by plugin.lookEditing.collectAsState()
    // Asked again now and then while the page is open and the look could not be read.
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(plugin, looks == null) {
        waiting = false
        plugin.peopleLookedAt()
        var gap = LOOKS_WAIT_MS
        while (plugin.looks.value == null) {
            delay(gap)
            waiting = true
            plugin.peopleLookedAt()
            gap = minOf(gap * 2, PEOPLE_RETRY_MOST_MS)
        }
    }
    val picturesOn = lookPicturesOffered(snap?.looks)
    val saved = looks?.people?.get(repo.myId)
    val picture = saved?.picture?.takeIf { it.v.isNotEmpty() }
    // Nothing is changed before what is saved has been read: a save names every colour, and would clear the rest.
    val ready = looks != null && !busy
    var pictureRows by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val cr = LocalContext.current.contentResolver
    val conf = LocalConfiguration.current
    val screenPixels = with(LocalDensity.current) { maxOf(conf.screenWidthDp, conf.screenHeightDp).dp.roundToPx() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), @DontMemoize { uri ->
        if (uri != null) plugin.pickedLookPicture(cr, uri, screenPixels)
    })
    fun pickPicture() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Your look", Modifier.weight(1f))
            if (saved != null) TextButton(enabled = ready, onClick = { confirm = true }) { Text("Reset", color = c.textSecondary, modifier = Modifier.alpha(waitingAlpha(ready))) }
        }
        MattyCard(Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
            val shown = remember(saved, picture != null) { previewLook(draftOf(saved), saved, picture != null) }
            LookPreview(plugin, shown, LookPart.Name)
            Spacer(Modifier.height(8.dp))
            val tiles = buildList<@Composable (Modifier) -> Unit> {
                LookPart.entries.forEach { p ->
                    val color = lookColor(draftOf(saved).get(p))
                    add { m -> LookTile(p.label, if (looks == null) "Not read yet" else color?.let { colorName(it) } ?: "None", ready, m, { plugin.editLook(p) }, fill = color, icon = p.icon) }
                }
                // Only while the server has pictures behind names on: otherwise nothing about them shows.
                if (picturesOn) add(LookPart.Background.ordinal + 1) { m ->
                    LookTile("Picture", if (looks == null) "Not read yet" else if (picture == null) "None" else "Chosen", ready, m, { if (picture == null) pickPicture() else pictureRows = true }, icon = Icons.Outlined.Image, busy = changing == OwnChange.Picture) {
                        val url = picture?.let { plugin.api?.lookPictureUrl(repo.myId, it.v) }
                        if (url != null) LookThumbnail(url, picture.type == "gif")
                    }
                }
            }
            TileRow(LookPart.entries.map { it.label } + "Picture", tiles)
            if (looks == null && waiting) Text("Your look couldn't be read yet. Trying again.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
            // In the editor's own sheet while that is open.
            if (editing == null) trouble?.let { LookTrouble(it, Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)) }
        }
    }
    if (pictureRows && picture != null) RowsSheet("Picture behind your name", "In the member list. A GIF moves while your name is on screen.", onDismiss = { pictureRows = false }) {
        ActionRow(Icons.Outlined.Image, "Choose another picture") {
            pictureRows = false
            pickPicture()
        }
        if (picture.type == "gif") ActionRow(Icons.Outlined.Crop, "Adjust", "Choose the part that shows") {
            pictureRows = false
            plugin.adjustLookPicture()
        }
        ActionRow(Icons.Outlined.Delete, "Remove picture", tint = c.destructive) {
            pictureRows = false
            plugin.removeLookPicture()
        }
    }
    if (confirm) ConfirmDialog(
        "Reset your look", if (picture == null) "Your colors go, and your name looks like everybody else's." else "Your colors and the picture behind your name go, and your name looks like everybody else's.",
        "Reset", icon = Icons.Outlined.RestartAlt, onDismiss = { confirm = false },
    ) {
        confirm = false
        plugin.resetMyLook()
    }
}

/** How long the page waits for the look before it says so and asks again; twice as long each time after that. */
private const val LOOKS_WAIT_MS = 5_000L

/** What can't be tapped for now ([ready] false) is drawn fainter. */
@Composable
private fun waitingAlpha(ready: Boolean): Float = animateFloatAsState(if (ready) 1f else 0.5f, label = "lookReady").value

private val LookPart.icon: ImageVector get() = when (this) {
    LookPart.Name -> Icons.Outlined.FormatColorText
    LookPart.Background -> Icons.Outlined.FormatColorFill
    LookPart.Accent -> Icons.Outlined.Palette
}

/** [tiles] in one row, or two and two where the longest of [labels] doesn't fit its share of the width. */
@Composable
private fun TileRow(labels: List<String>, tiles: List<@Composable (Modifier) -> Unit>) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    val density = LocalDensity.current
    val widest = remember(labels, style, density, measurer) { labels.maxOf { measurer.measure(it, style, maxLines = 1).size.width } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val across = if (constraints.maxWidth / tiles.size >= widest + with(density) { 4.dp.roundToPx() }) tiles.size else 2
        Column {
            tiles.chunked(across).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { it(Modifier.weight(1f)) }
                    repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * One part of the look: a circle in the colour chosen for it ([fill]) or holding [content] over
 * its [icon], and its [label]. [says]: what is chosen now, for a screen reader.
 */
@Composable
private fun LookTile(
    label: String, says: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit,
    icon: ImageVector, fill: Color? = null, busy: Boolean = false, content: @Composable () -> Unit = {},
) {
    val c = Matty.colors
    Column(
        modifier.clip(Matty.RowShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { stateDescription = says }.alpha(waitingAlpha(enabled || busy)).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(fill ?: c.pill).border(1.dp, c.rim, CircleShape), contentAlignment = Alignment.Center) {
            if (busy) LoadingIndicator(Modifier.size(32.dp), color = c.textSecondary)
            else {
                Icon(icon, null, tint = fill?.let { neutralOn(it) } ?: c.textSecondary, modifier = Modifier.size(22.dp))
                content()
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(label, color = c.text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The middle of the picture behind the reader's name, a GIF's first frame: small, so neither softened nor moving. */
@Composable
private fun LookThumbnail(url: String, gif: Boolean) {
    val ctx = LocalPlatformContext.current
    val side = with(LocalDensity.current) { 52.dp.roundToPx() }
    val request = remember(url, side) { namePictureRequest(ctx, url, gif, still = true, side, side) }
    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
}

@Composable
private fun LookTrouble(text: String, modifier: Modifier) =
    Text(text, color = Matty.colors.destructive, style = MaterialTheme.typography.bodySmall, modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite })

// ---- what others see ------------------------------------------------------------------------------

/**
 * The reader as others see them in [look], where the colour for [part] shows: their row in the
 * member list, and under it a message of theirs in the dark theme beside one in the light; for the
 * accent, the top of their profile in both.
 */
@Composable
private fun LookPreview(plugin: VillaNetPlugin, look: PersonLook?, part: LookPart) {
    val myId = plugin.repo?.myId ?: return
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Preview of how others see you" },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (part != LookPart.Accent) OwnRow(plugin, look) { m -> VillaNetNameBackdrop(plugin, myId, m, look?.background ?: Color.Black) }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (dark in listOf(true, false)) InTheme(dark) { if (part == LookPart.Accent) OwnProfile(plugin, look) else OwnMessage(plugin, look) }
        }
    }
}

/** Half the width, in the dark theme or the light one ([dark]) whatever the app's own. */
@Composable
private fun RowScope.InTheme(dark: Boolean, content: @Composable () -> Unit) {
    val accent = Matty.colors.accent
    val colors = remember(dark, accent) { mattyColors(if (dark) Palette.Oled else Palette.Light, accent) }
    CompositionLocalProvider(LocalMattyColors provides colors) {
        Box(Modifier.weight(1f).fillMaxHeight().clip(Matty.FieldShape).background(colors.background).border(1.dp, colors.rim, Matty.FieldShape)) { content() }
    }
}

/** A message of the reader's in chat. */
@Composable
private fun OwnMessage(plugin: VillaNetPlugin, look: PersonLook?) {
    val c = Matty.colors
    val repo = plugin.repo ?: return
    val me by repo.me.collectAsState()
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(repo.avatarUrl(repo.myId), repo.nameOf(me), 32.dp)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(repo.nameOf(me), color = headerNameColor(look, true, false, nameColor(repo.myId, c.isDark), c.title, c.background),
                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Hi!", color = c.text, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
    }
}

/** The top of the reader's profile, with the button others have there. */
@Composable
private fun OwnProfile(plugin: VillaNetPlugin, look: PersonLook?) {
    val c = Matty.colors
    val repo = plugin.repo ?: return
    val me by repo.me.collectAsState()
    val accent = look?.accent ?: nameColor(repo.myId, true)
    val (button, words) = accentButton(look, c.isDark) ?: (c.accent to c.onAccent)
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(34.dp).background(Brush.linearGradient(listOf(accent.copy(alpha = 0.85f), accent.copy(alpha = 0.35f), c.background))))
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.offset(y = (-10).dp).background(c.background, CircleShape).padding(3.dp)) { Avatar(repo.avatarUrl(repo.myId), repo.nameOf(me), 34.dp) }
            Spacer(Modifier.width(6.dp))
            Text(repo.nameOf(me), color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp).fillMaxWidth().heightIn(min = 28.dp).clip(CircleShape).background(button), contentAlignment = Alignment.Center) {
            Text("Message", color = words, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

// ---- the look editor ------------------------------------------------------------------------------

/**
 * The look editor, a sheet over Your profile: the reader as others will see them, which follows
 * every choice, the three colours to go between, and Save. What is chosen is held by the plugin
 * ([VillaNetPlugin.lookEditing]) until it is saved; closed without saving, nothing changes. The
 * server makes the colours readable, and the preview shows them so before they are saved.
 */
@Composable
internal fun LookEditor(plugin: VillaNetPlugin) {
    val editing by plugin.lookEditing.collectAsState()
    // The last choice, while the sheet slides away with it.
    var last by remember { mutableStateOf<LookDraft?>(null) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    LaunchedEffect(editing) {
        if (editing != null) {
            val leaving = last != null && sheet.targetValue == SheetValue.Hidden
            last = editing
            if (leaving) sheet.show()
        } else if (last != null) {
            // It goes even if something stops it on its way down: left here hidden, its window
            // would lie over the app and take every touch.
            try { sheet.hide() } finally { if (plugin.lookEditing.value == null) last = null }
        }
    }
    val draft = editing ?: last ?: return
    val busy by plugin.bannerBusy.collectAsState()
    SavingSheet(held = busy || editing == null, sheet, onDismiss = { plugin.closeLookEditor(); last = null }) { LookColors(plugin, draft) }
}

/** What the look editor's sheet holds. The preview stays in view over the colours where the screen is tall enough. */
@Composable
private fun LookColors(plugin: VillaNetPlugin, draft: LookDraft) {
    val c = Matty.colors
    val looks by plugin.looks.collectAsState()
    val busy by plugin.bannerBusy.collectAsState()
    val trouble by plugin.lookTrouble.collectAsState()
    val part by plugin.lookPart.collectAsState()
    val settings by LocalContext.current.container.settings.state.collectAsState()
    val repo = plugin.repo ?: return
    val saved = looks?.people?.get(repo.myId)
    val picture = saved?.picture?.v?.isNotEmpty() == true
    val shown = remember(draft, saved, picture) { previewLook(draft, saved, picture) }
    val custom = remember { LookPart.entries.associateWith { CustomColor(draft.get(it)) } }
    val top: @Composable () -> Unit = {
        Crossfade(part == LookPart.Accent, label = "lookPreview") { accent -> LookPreview(plugin, shown, if (accent) LookPart.Accent else LookPart.Name) }
        Spacer(Modifier.height(12.dp))
        SegmentedPill(LookPart.entries.map { it.label }, selected = part.ordinal, onSelect = { plugin.lookPart.value = LookPart.entries[it] }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
    }
    val conf = LocalConfiguration.current
    val pinned = conf.screenHeightDp >= 600 && conf.fontScale <= 1.3f
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
        if (pinned) Column(Modifier.padding(horizontal = 12.dp)) { top() }
        val scroll = rememberScrollState()
        Column(Modifier.weight(1f, fill = false).sheetVerticalScroll(scroll).padding(horizontal = 12.dp)) {
            if (!pinned) top()
            val blind = part == LookPart.Name && !settings.colorfulNames
            Text(part.where + if (blind) " You see names without colors while Colorful names is off in Settings." else "",
                color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp))
            Spacer(Modifier.height(8.dp))
            androidx.compose.runtime.key(part) {
                ColorChoice(part, draft.get(part), custom.getValue(part), scroll, onPick = { hex -> plugin.lookEditing.value = draft.with(part, hex) })
            }
        }
        trouble?.let { LookTrouble(it, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp)) }
        PillButton("Save", primary = true, enabled = draft != draftOf(saved), loading = busy, height = 52.dp,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp).fillMaxWidth()) { plugin.saveLook(draft) }
    }
}

/**
 * One colour of the look: None, one of the part's [swatches], or any other by the two sliders
 * ([custom]), which are folded away until they are wanted. [value] is the colour now (`#rrggbb`,
 * or null for none); [onPick] gets the next, a slider's with every step it moves. Unfolded by a
 * tap, the sliders, which stand last in what [scroll] scrolls, are brought into view.
 */
@Composable
private fun ColorChoice(part: LookPart, value: String?, custom: CustomColor, scroll: ScrollState, onPick: (String?) -> Unit) {
    val c = Matty.colors
    val swatches = remember(part) { part.swatches.map { it to lookHex(it) } }
    val chosen = value?.lowercase()
    val own = chosen != null && swatches.none { it.second == chosen }
    val sliders = remember { MutableTransitionState(own) }
    val open = sliders.targetState
    var unfolded by remember { mutableStateOf(false) }
    LaunchedEffect(unfolded) {
        if (!unfolded) return@LaunchedEffect
        // What scrolls grows with them as they unfold: its end stays in view.
        snapshotFlow { scroll.maxValue to sliders.isIdle }.takeWhile { (_, done) -> !done }.collect { (end, _) -> scroll.scrollTo(end) }
        scroll.animateScrollTo(scroll.maxValue)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Seven to a row, so None and the twenty fill three, or as many as leave each its 48 dp.
        val across = (maxWidth / 48.dp).toInt().coerceIn(1, 7)
        val width = with(LocalDensity.current) { (constraints.maxWidth / across).toDp() }
        FlowRow(Modifier.selectableGroup(), maxItemsInEachRow = across) {
            Swatch(null, "None", chosen == null, width) { onPick(null) }
            swatches.forEachIndexed { i, (color, hex) ->
                Swatch(color, swatchName(color, i + 1, swatches.size), hex == chosen, width) {
                    custom.follow(hex)
                    onPick(hex)
                }
            }
        }
    }
    val turn by animateFloatAsState(if (open) 180f else 0f, Matty.SettleSpring, label = "customOpen")
    Row(
        Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(role = Role.Button) { sliders.targetState = !open; unfolded = !open }
            .semantics { stateDescription = (if (own) "Chosen, " else "") + if (open) "open" else "closed" }
            .heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(RAINBOW_RING), contentAlignment = Alignment.Center) {
            if (own) Box(Modifier.size(24.dp).background(c.card, CircleShape).padding(2.dp).background(lookColor(value) ?: c.pill, CircleShape))
        }
        Spacer(Modifier.width(14.dp))
        Text("Custom color", color = c.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(Icons.Outlined.ExpandMore, null, tint = c.textSecondary, modifier = Modifier.rotate(turn))
    }
    AnimatedVisibility(sliders) {
        Column(Modifier.padding(horizontal = 8.dp).padding(top = 4.dp)) {
            val now = hueColor(custom.hue, custom.lightness)
            ColorSlider("Color", "${colorName(now)}, ${(custom.hue / 3.6f).roundToInt()} percent", custom.hue, 0f..360f, HUES, hueColor(custom.hue, 0.5f)) { onPick(custom.move(hue = it)) }
            val shades = remember(custom.hue) { SHADES.map { hueColor(custom.hue, it) } }
            ColorSlider("Brightness", "${(custom.lightness * 100).roundToInt()} percent", custom.lightness, CUSTOM_LIGHTNESS, shades, now) { onPick(custom.move(lightness = it)) }
        }
    }
}

private val HUES = (0..12).map { hueColor(it * 30f, 0.5f) }
private val SHADES = (0..6).map { CUSTOM_LIGHTNESS.start + it * (CUSTOM_LIGHTNESS.endInclusive - CUSTOM_LIGHTNESS.start) / 6 }
private val RAINBOW_RING = Brush.sweepGradient(HUES)

/** One swatch, a 36 dp dot in a target [width] wide and 48 dp high; none ([color] null) is an empty one. The one [chosen] has a ring and a tick. */
@Composable
private fun Swatch(color: Color?, name: String, chosen: Boolean, width: Dp, onClick: () -> Unit) {
    val c = Matty.colors
    val ring by animateFloatAsState(if (chosen) 1f else 0f, Matty.SettleSpring, label = "swatch")
    Box(
        Modifier.width(width).height(48.dp)
            .selectable(selected = chosen, interactionSource = null, indication = ripple(bounded = false, radius = 24.dp), role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(44.dp).alpha(ring.coerceIn(0f, 1f)).border(2.dp, c.title, CircleShape))
        Box(Modifier.size(36.dp).clip(CircleShape).background(color ?: c.pill).border(1.dp, c.rim, CircleShape), contentAlignment = Alignment.Center) {
            if (color == null) Icon(Icons.Outlined.Block, null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
            else if (chosen) Icon(Icons.Outlined.Check, null, tint = neutralOn(color), modifier = Modifier.size(20.dp))
        }
    }
}

/** A slider over [track]'s colours, its thumb filled with [thumb]. [name] and what it stands at ([says]) are for a screen reader. */
@Composable
private fun ColorSlider(name: String, says: String, value: Float, range: ClosedFloatingPointRange<Float>, track: List<Color>, thumb: Color, onChange: (Float) -> Unit) {
    val state = remember(range) { SliderState(value, trackRange = range) }
    state.value = value
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val brush = remember(track, rtl) { Brush.horizontalGradient(if (rtl) track.asReversed() else track) }
    Slider(
        state, onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = name; stateDescription = says },
        thumb = { Box(Modifier.size(28.dp).shadow(2.dp, CircleShape).background(Color.White, CircleShape).padding(3.dp).background(thumb, CircleShape)) },
        track = {
            // Past its ends by half a thumb, so the thumb never leaves the colours.
            Box(Modifier.fillMaxWidth().height(20.dp).drawBehind {
                val out = 14.dp.toPx()
                drawRoundRect(brush, Offset(-out, 0f), Size(size.width + 2 * out, size.height), CornerRadius(size.height / 2))
            })
        },
    )
}
