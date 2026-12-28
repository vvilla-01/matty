package ceo.villa.matty.plugins.villanet

import android.graphics.drawable.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.components.nameColor
import ceo.villa.matty.ui.home.LevelChip
import ceo.villa.matty.ui.home.isGuest
import ceo.villa.matty.ui.home.memberRowColors
import ceo.villa.matty.ui.theme.Matty
import coil3.asDrawable
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Scale

// ---- the profile's cards -------------------------------------------------------------------------

/**
 * On a profile sheet and your own You page: the rank card while levels are on (for anybody but a
 * bot or a guest), and while profile looks are on, for a system admin on the profile of somebody
 * else who has one, the way to take it away. One's own is chosen on Your profile ([VillaNetYourLook]).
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
    val ranked = levelsOn && person != null
    val removable = looksOn && !mine && me?.isSystemAdmin == true && theirLook != null
    if (ranked || removable) Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (ranked) RankCard(plugin, userId, levels?.people?.get(userId) ?: 0, levels?.version.orEmpty(), personLookOf(theirLook ?: VnLook()))
        if (removable) MattyCard(Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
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
 * The picture behind [userId]'s name in the member list, filling [modifier]: [softened], under a
 * scrim of their background colour (black with none) at [NAME_SCRIM_OPACITY]; in the look editor,
 * of the background its preview is drawn with ([scrim]).
 * A GIF moves as [namePicturePlays] says; with Hold member list pictures still, only its first
 * frame is ever decoded.
 */
@Composable
internal fun VillaNetNameBackdrop(plugin: VillaNetPlugin, userId: String, modifier: Modifier, scrim: Color? = null) {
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
        Box(Modifier.fillMaxSize().background((scrim ?: lookColor(look.background) ?: Color.Black).copy(alpha = NAME_SCRIM_OPACITY)))
    }
}

/**
 * Softened by [NAME_PICTURE_BLUR_DP], its edges kept full. Android makes a blur's standard
 * deviation out of its radius, 0.57735 of it and half a pixel more, so the radius is worked back
 * from the one wanted.
 */
@Composable
private fun Modifier.softened(): Modifier {
    val radius = with(LocalDensity.current) { ((NAME_PICTURE_BLUR_DP.dp.toPx() - 0.5f) / 0.57735f).coerceAtLeast(0f).toDp() }
    return blur(radius, BlurredEdgeTreatment.Rectangle)
}

/** The picture at [url], the part [crop] (or its middle) covering the box, softened; a GIF started and stopped as [plays] says, or decoded as a [still]. */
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
            namePictureRequest(ctx, url, gif, still, maxOf(1, kotlin.math.ceil(w / part.w).toInt()), maxOf(1, kotlin.math.ceil(h / part.h).toInt()))
        }
        val scale = remember(crop) { CropFill(part) }
        val align = remember(crop) { CropAlign(part) }
        AsyncImage(
            model = request, contentDescription = null, contentScale = scale, alignment = align,
            modifier = Modifier.fillMaxSize().softened(), onSuccess = onShown,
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

/** [painter] (a picture [width] by [height]) with [crop] covering the box, softened and under the scrim of [scrim]: the crop screen's preview. */
@Composable
private fun PainterBackdrop(painter: Painter, width: Int, height: Int, crop: CropRect, scrim: Color, modifier: Modifier) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().softened()) {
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

// ---- the reader's own name, as others see it --------------------------------------------------------

/**
 * The reader's own row of the member list as [look] draws it, for somebody with colorful names on
 * whatever the reader's own setting, with [backdrop] behind it when it has a picture.
 */
@Composable
internal fun OwnRow(plugin: VillaNetPlugin, look: PersonLook?, backdrop: @Composable (Modifier) -> Unit) {
    val c = Matty.colors
    val repo = plugin.repo ?: return
    val me by repo.me.collectAsState()
    val levels by plugin.levels.collectAsState()
    val level = if (plugin.levelsOn()) levels?.people?.get(repo.myId) ?: 0 else null
    val name = repo.nameOf(me)
    val colors = memberRowColors(look, true, nameColor(repo.myId, c.isDark), c.title, c.textSecondary, c.pill)
    Box(Modifier.fillMaxWidth().clip(Matty.RowShape).background(look?.background ?: c.pill)) {
        if (look?.picture == true) backdrop(Modifier.matchParentSize())
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(repo.avatarUrl(repo.myId), name, 40.dp)
            Spacer(Modifier.width(12.dp))
            Text(name, color = colors.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            level?.let { LevelChip(it, colors.words ?: c.textSecondary) }
        }
    }
}

/** How high the row is taken to stand on the crop screen, until it has been measured there. */
internal val ROW_CROP_PREVIEW_HEIGHT = 52.dp

/**
 * The crop screen's preview for the picture behind the reader's name: their row, with the part
 * showing now softened under the scrim, as the member list draws it with this picture (the same in
 * every theme; see [rowCropLook]).
 */
@Composable
internal fun RowCropPreview(plugin: VillaNetPlugin, session: BannerCropSession, painter: Painter, shown: CropRect) {
    val looks by plugin.looks.collectAsState()
    val look = rowCropLook(looks?.people?.get(session.userId))
    OwnRow(plugin, look) { m -> PainterBackdrop(painter, session.width, session.height, shown, look?.background ?: Color.Black, m) }
}
