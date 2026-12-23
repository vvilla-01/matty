package ceo.villa.matty.plugins.villanet

import android.graphics.drawable.Animatable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DontMemoize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import ceo.villa.matty.container
import ceo.villa.matty.plugins.NAME_PICTURE_BLUR_DP
import ceo.villa.matty.plugins.NAME_SCRIM_OPACITY
import ceo.villa.matty.plugins.PersonLook
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.components.nameColor
import ceo.villa.matty.ui.home.LevelChip
import ceo.villa.matty.ui.home.headerNameColor
import ceo.villa.matty.ui.home.isGuest
import ceo.villa.matty.ui.home.memberRowColors
import ceo.villa.matty.ui.theme.LocalMattyColors
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.theme.Palette
import ceo.villa.matty.ui.theme.mattyColors
import coil3.asDrawable
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Scale
import kotlin.math.roundToInt

// ---- the profile's cards -------------------------------------------------------------------------

/**
 * On a profile sheet and your own You page: the rank card while levels are on (for anybody but a
 * bot or a guest), and while profile looks are on, on your own the way to choose your look, and
 * for a system admin on somebody else's who has one, the way to take it away.
 */
@Composable
internal fun VillaNetProfileCards(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val access by plugin.access.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    val levels by plugin.levels.collectAsState()
    val looks by plugin.looks.collectAsState()
    if (outdated != null) return
    val repo = host.repo
    val users by repo.users.collectAsState()
    val me by repo.me.collectAsState()
    val u = users[userId]
    val mine = userId == repo.myId
    val levelsOn = snap?.levels != null && levelsOffered(access?.version)
    val looksOn = snap?.looks != null && looksOffered(access?.version)
    if (!levelsOn && !looksOn) return
    // Something that shows the levels and looks has opened: what is behind is read.
    LaunchedEffect(plugin, userId) { plugin.peopleLookedAt() }
    val person = u?.takeIf { !it.isBot && !isGuest(it) }
    val theirLook = looks?.people?.get(userId)
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (levelsOn && person != null) RankCard(plugin, userId, levels?.people?.get(userId) ?: 0, levels?.version.orEmpty(), personLookOf(theirLook ?: VnLook()))
        if (looksOn && mine && person != null) MattyCard(Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
            ActionRow(Icons.Outlined.Palette, "Your look", "Name color, background and a picture behind your name") { plugin.editLook() }
        }
        if (looksOn && !mine && me?.isSystemAdmin == true && theirLook != null) MattyCard(Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
            ActionRow(Icons.Outlined.Delete, "Remove look", tint = Matty.colors.destructive) { confirm = true }
        }
    }
    if (confirm) {
        val c = Matty.colors
        MattyDialog("Remove look", onDismiss = { confirm = false }, icon = Icons.Outlined.Delete, actions = {
            TextButton(onClick = { confirm = false }) { Text("Cancel") }
            TextButton(onClick = {
                confirm = false
                plugin.removeLook(userId)
            }) { Text("Remove", color = c.destructive) }
        }) {
            Text("Take ${repo.nameOf(u)}'s colors and picture off their name? They can choose again.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
    }
}

/**
 * The rank card: their level, a bar to the next, and their rank and counted messages, as the
 * server works them out (`GET /levels/person`), asked as the card opens and whenever the levels
 * change while it is open. Until it answers, the level from the list ([listed]). On their profile
 * the bar is in their accent, when they chose one.
 */
@Composable
private fun RankCard(plugin: VillaNetPlugin, userId: String, listed: Int, version: String, look: PersonLook?) {
    val c = Matty.colors
    var person by remember(userId) { mutableStateOf<VnLevelPerson?>(null) }
    LaunchedEffect(plugin, userId, version) { plugin.levelPerson(userId)?.let { person = it } }
    val words = rankWords(listed, person)
    val bar = (if (c.isDark) look?.accentOnDark else look?.accentOnLight) ?: c.accent
    MattyCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        // The standing goes under the level when large text leaves no room beside it.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Text(words.title, color = c.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 12.dp))
            if (words.standing.isNotEmpty()) Text(words.standing, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(
            progress = { words.progress }, color = bar, trackColor = c.selected,
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
        )
        words.toNext?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ---- the picture behind a name -------------------------------------------------------------------

/**
 * The picture behind [userId]'s name in the member list, filling [modifier]: blurred by
 * [NAME_PICTURE_BLUR_DP], under a scrim of their background colour (black with none) at
 * [NAME_SCRIM_OPACITY]; in the look editor, of the background of the look being edited ([draft]).
 * A GIF moves as [namePicturePlays] says; with Hold member list pictures still, only its first
 * frame is ever decoded.
 */
@Composable
internal fun VillaNetNameBackdrop(plugin: VillaNetPlugin, userId: String, modifier: Modifier, draft: LookDraft? = null) {
    val looks by plugin.looks.collectAsState()
    val look = looks?.people?.get(userId) ?: return
    val picture = look.picture?.takeIf { it.v.isNotEmpty() } ?: return
    val url = plugin.api?.lookPictureUrl(userId, picture.v) ?: return
    val settings by LocalContext.current.container.settings.state.collectAsState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // Composed in the list's window: on screen, give or take a row the list composes ahead.
    val plays = namePicturePlays(onScreen = true, inFront = lifecycle.isAtLeast(Lifecycle.State.STARTED), holdStill = settings.holdNamePictures)
    Box(modifier) {
        NamePicture(url, picture.type == "gif", bannerCropOf(picture.crop), plays, still = settings.holdNamePictures, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(nameScrimColor(look, draft).copy(alpha = NAME_SCRIM_OPACITY)))
    }
}

/** The picture at [url], the part [crop] (or its middle) covering the box, blurred; a GIF started and stopped as [plays] says, or decoded as a [still]. */
@Composable
private fun NamePicture(url: String, gif: Boolean, crop: CropRect?, plays: Boolean, still: Boolean, modifier: Modifier) {
    val res = LocalContext.current.resources
    var motion by remember(url) { mutableStateOf<Animatable?>(null) }
    LaunchedEffect(motion, plays) { motion?.let { if (plays) it.start() else it.stop() } }
    val onShown = { s: AsyncImagePainter.State.Success -> motion = s.result.image.asDrawable(res) as? Animatable }
    BoxWithConstraints(modifier.clip(RoundedCornerShape(0.dp))) {
        val ctx = LocalPlatformContext.current
        val w = constraints.maxWidth.coerceAtLeast(1)
        val h = constraints.maxHeight.coerceAtLeast(1)
        val part = crop ?: CropRect(0.0, 0.0, 1.0, 1.0)
        val request = remember(url, crop, w, h, still) {
            // Blurred, so half the row's pixels are plenty.
            namePictureRequest(ctx, url, gif, still, maxOf(1, kotlin.math.ceil(w / part.w / 2).toInt()), maxOf(1, kotlin.math.ceil(h / part.h / 2).toInt()))
        }
        val scale = remember(crop) { CropFill(part) }
        val align = remember(crop) { CropAlign(part) }
        AsyncImage(
            model = request, contentDescription = null, contentScale = scale, alignment = align,
            modifier = Modifier.fillMaxSize().blur(NAME_PICTURE_BLUR_DP.dp, BlurredEdgeTreatment.Rectangle), onSuccess = onShown,
        )
    }
}

/**
 * The request for the picture behind a name at [url], [width] by [height] pixels. A GIF held
 * [still] is decoded as its first frame and kept in the memory cache under a key of its own, so a
 * GIF that may move again is never served that still frame in its place; a moving one shows the
 * still frame, when there is one, until it has been read.
 */
internal fun namePictureRequest(ctx: coil3.PlatformContext, url: String, gif: Boolean, still: Boolean, width: Int, height: Int): ImageRequest {
    val b = ImageRequest.Builder(ctx).data(url).size(width, height).scale(Scale.FILL).crossfade(false)
    if (gif) {
        val stillKey = "name-still:$url"
        if (still) b.decoderFactory(coil3.decode.BitmapFactoryDecoder.Factory()).memoryCacheKey(stillKey) else b.placeholderMemoryCacheKey(stillKey)
    }
    return b.build()
}

/** [painter] (a picture [width] by [height]) with [crop] covering the box, blurred and under the scrim of [scrim]: the crop screen's preview. */
@Composable
private fun PainterBackdrop(painter: Painter, width: Int, height: Int, crop: CropRect, scrim: Color, modifier: Modifier) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().blur(NAME_PICTURE_BLUR_DP.dp, BlurredEdgeTreatment.Rectangle)) {
            val s = cropScale(width.toDouble(), height.toDouble(), size.width.toDouble(), size.height.toDouble(), crop)
            val dw = width * s
            val dh = height * s
            val (x, y) = cropOffset(dw, dh, size.width.toDouble(), size.height.toDouble(), crop)
            clipRect {
                translate(x.toFloat(), y.toFloat()) { with(painter) { draw(Size(dw.toFloat(), dh.toFloat())) } }
            }
        }
        Box(Modifier.fillMaxSize().background(scrim.copy(alpha = NAME_SCRIM_OPACITY)))
    }
}

// ---- previews of a row ----------------------------------------------------------------------------

/**
 * A member row and a post header of the reader's own, as [look] draws them, in the dark theme or
 * the light one ([dark]), whatever the app's own: [backdrop] behind the row when it has a picture.
 */
@Composable
private fun LookPreview(plugin: VillaNetPlugin, look: PersonLook?, dark: Boolean, backdrop: @Composable (Modifier) -> Unit) {
    val base = Matty.colors
    val repo = plugin.repo ?: return
    val me by repo.me.collectAsState()
    val settings by LocalContext.current.container.settings.state.collectAsState()
    val levels by plugin.levels.collectAsState()
    val level = if (plugin.levelsOn()) levels?.people?.get(repo.myId) ?: 0 else null
    val colors = remember(dark, base.accent) { mattyColors(if (dark) Palette.Oled else Palette.Light, base.accent) }
    val name = repo.nameOf(me)
    CompositionLocalProvider(LocalMattyColors provides colors) {
        val c = Matty.colors
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.card).border(1.dp, c.rim, RoundedCornerShape(16.dp)).padding(8.dp)) {
            val row = memberRowColors(look, settings.colorfulNames, nameColor(repo.myId, c.isDark), c.title, c.textSecondary, c.card)
            Box(Modifier.fillMaxWidth().clip(Matty.RowShape)) {
                look?.background?.let { Box(Modifier.matchParentSize().background(it)) }
                if (look?.picture == true) backdrop(Modifier.matchParentSize())
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(repo.avatarUrl(repo.myId), name, 32.dp, ringColor = look?.background ?: c.card)
                    Spacer(Modifier.width(10.dp))
                    Text(name, color = row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    level?.let { LevelChip(it, row.words ?: c.textSecondary) }
                }
            }
            Row(Modifier.fillMaxWidth().background(c.background).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, color = headerNameColor(look, settings.colorfulNames, false, nameColor(repo.myId, c.isDark), c.title, c.background),
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                level?.let { LevelChip(it, c.textSecondary) }
            }
        }
    }
}

/** The two previews, dark and light, side by side where there is room and one over the other where there isn't. */
@Composable
private fun LookPreviews(plugin: VillaNetPlugin, look: PersonLook?, backdrop: @Composable (Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LookPreview(plugin, look, dark = true, backdrop)
        LookPreview(plugin, look, dark = false, backdrop)
    }
}

/** How high the two previews are taken to stand on the crop screen, until they have been measured there. */
internal val ROW_CROP_PREVIEW_HEIGHT = 216.dp

/**
 * The crop screen's preview for the picture behind the reader's name: their row in both themes,
 * the part showing now blurred under the scrim, as the member list draws it with this picture: the
 * look being edited while the editor is open (once it is saved), or else the saved one
 * ([rowCropLook]).
 */
@Composable
internal fun RowCropPreview(plugin: VillaNetPlugin, session: BannerCropSession, painter: Painter, shown: CropRect) {
    val looks by plugin.looks.collectAsState()
    val editing by plugin.lookEditing.collectAsState()
    val saved = looks?.people?.get(session.userId)
    val look = rowCropLook(saved, editing)
    Box(Modifier.padding(horizontal = 8.dp).fillMaxWidth()) {
        LookPreviews(plugin, look) { m ->
            PainterBackdrop(painter, session.width, session.height, shown, look?.background ?: Color.Black, m)
        }
    }
}

// ---- the look editor ------------------------------------------------------------------------------

/**
 * The look editor, for the reader's own look: a live preview of their row and a post header in
 * both themes, the three colours (swatches, and any colour by hue and lightness), the picture
 * behind their name (chosen and cut on the crop screen, in the row's shape), and Save. The server
 * makes the colours readable, or refuses them with its sentence, which shows here.
 */
@Composable
internal fun LookEditor(plugin: VillaNetPlugin, draft: LookDraft) {
    val c = Matty.colors
    val looks by plugin.looks.collectAsState()
    val busy by plugin.bannerBusy.collectAsState()
    val trouble by plugin.lookTrouble.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val repo = plugin.repo ?: return
    val picturesOn = lookPicturesOffered(snap?.looks)
    val saved = looks?.people?.get(repo.myId)
    val picture = saved?.picture?.takeIf { it.v.isNotEmpty() }
    var part by remember { mutableStateOf(LookPart.Name) }
    val cr = LocalContext.current.contentResolver
    val conf = LocalConfiguration.current
    val screenPixels = with(LocalDensity.current) { maxOf(conf.screenWidthDp, conf.screenHeightDp).dp.roundToPx() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), @DontMemoize { uri ->
        if (uri != null) plugin.pickedLookPicture(cr, uri, screenPixels)
    })
    val edit = { d: LookDraft -> plugin.lookEditing.value = d }
    MattyDialog("Your look", onDismiss = { if (!busy) plugin.closeLookEditor() }, icon = Icons.Outlined.Palette, actions = {
        if (saved != null && (saved.name != null || saved.background != null || saved.accent != null)) {
            TextButton(enabled = !busy, onClick = { plugin.clearMyLook() }) { Text("Remove", color = c.destructive) }
            Spacer(Modifier.weight(1f))
        }
        TextButton(enabled = !busy, onClick = { plugin.closeLookEditor() }) { Text("Cancel") }
        TextButton(enabled = !busy, onClick = { plugin.saveLook(draft) }) { Text("Save") }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val shown = remember(draft, saved, picture != null) { previewLook(draft, saved, picture != null) }
            val refusal = remember(draft, saved, picture != null) { previewRefusal(draft, saved, picture != null) }
            LookPreviews(plugin, shown) { m -> VillaNetNameBackdrop(plugin, repo.myId, m, draft) }
            // What the server would answer on Save, said before it; Save stays, and the server decides.
            refusal?.let { Text(it, color = c.destructive, style = MaterialTheme.typography.bodySmall) }
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LookPart.entries.forEach { p ->
                    ChipPill(p.label, selected = part == p, role = Role.RadioButton, leading = {
                        val v = lookColor(draft.get(p))
                        Box(Modifier.size(14.dp).clip(CircleShape).background(v ?: Color.Transparent).border(1.dp, c.rim, CircleShape))
                    }) { part = p }
                }
            }
            ColorChoice(draft.get(part), lookSwatches(part, picture != null), onPick = { hex -> edit(draft.with(part, hex)) })
            // Only while the server has pictures behind names on: otherwise nothing about them shows.
            if (picturesOn) {
                Text("Picture behind your name", color = c.text, style = MaterialTheme.typography.bodyLarge)
                Column {
                    ActionRow(Icons.Outlined.Image, "Choose a picture", "Blurred behind your name. A GIF moves while your name is on screen.", enabled = !busy) {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    if (picture?.type == "gif") ActionRow(Icons.Outlined.Crop, "Adjust", "Choose the part that shows", enabled = !busy) { plugin.adjustLookPicture() }
                    if (picture != null) ActionRow(Icons.Outlined.Delete, "Remove picture", tint = c.destructive, enabled = !busy) { plugin.removeLookPicture() }
                }
            }
            trouble?.let { Text(it, color = c.destructive, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/**
 * One colour of the look: None, one of [swatches], or any colour by hue and lightness. [value] is
 * the colour now (`#rrggbb`, or null for none); [onPick] gets the next.
 */
@Composable
private fun ColorChoice(value: String?, swatches: List<Color>, onPick: (String?) -> Unit) {
    val c = Matty.colors
    val now = lookColor(value)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Each swatch is a 28 dp dot in a 48 dp touch target, so the targets themselves leave the gaps.
        FlowRow(Modifier.selectableGroup(), itemVerticalAlignment = Alignment.CenterVertically) {
            ChipPill("None", selected = now == null, role = Role.RadioButton) { onPick(null) }
            swatches.forEachIndexed { i, swatch ->
                val hex = lookHex(swatch)
                val name = swatchName(swatch, i + 1, swatches.size)
                Box(
                    Modifier.minimumInteractiveComponentSize().size(28.dp).clip(CircleShape).background(swatch)
                        .border(if (hex == value) 3.dp else 1.dp, if (hex == value) c.title else c.rim, CircleShape)
                        .selectable(selected = hex == value, role = Role.RadioButton) { onPick(hex) }
                        .semantics { contentDescription = name },
                )
            }
        }
        // Any colour: the hue and lightness of the one chosen, moved.
        var hue by remember(value) { mutableStateOf(now?.let { hueOf(it) } ?: 210f) }
        var light by remember(value) { mutableStateOf(now?.let { lightnessOf(it) } ?: 0.5f) }
        Text("Hue", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        Slider(
            value = hue, onValueChange = { hue = it }, valueRange = 0f..360f, onValueChangeFinished = { onPick(lookHex(hueColor(hue, light))) },
            modifier = Modifier.semantics { contentDescription = "Hue"; stateDescription = "${hue.roundToInt()} degrees" },
        )
        Text("Lightness", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        Slider(
            value = light, onValueChange = { light = it }, valueRange = 0.05f..0.95f, onValueChangeFinished = { onPick(lookHex(hueColor(hue, light))) },
            modifier = Modifier.semantics { contentDescription = "Lightness"; stateDescription = "${(light * 100).roundToInt()} percent" },
        )
    }
}
