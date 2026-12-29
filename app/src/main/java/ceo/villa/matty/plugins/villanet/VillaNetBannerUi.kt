package ceo.villa.matty.plugins.villanet

import android.graphics.drawable.Animatable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.DontMemoize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.profile.BANNER_LINGER_MS
import ceo.villa.matty.ui.profile.bannerDrawn
import ceo.villa.matty.ui.profile.bannerPlays
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.theme.Matty
import coil3.asDrawable
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Scale
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * The person's banner across the top of their profile, over the coloured band (which shows while
 * it loads, and if it can't), and on your own the small button that changes it, or, for a system
 * admin on the profile of somebody with a banner or a look, the one that takes either away. Nothing at all while this server's VillaNET has no banners. The
 * banners count as looked at (read, and followed while they stay) only while it is [inView]; what
 * is drawn follows [bannerDrawn], and an animated one moves as [bannerPlays] says.
 */
@Composable
internal fun VillaNetProfileBanner(plugin: VillaNetPlugin, userId: String, host: PluginHost, modifier: Modifier, inView: Boolean) {
    val access by plugin.access.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    if (outdated != null || !bannersOffered(access?.version)) return
    val repo = host.repo
    val c = Matty.colors
    val held by plugin.banners.collectAsState()
    val busy by plugin.bannerBusy.collectAsState()
    val changing = plugin.changing.collectAsState().value == OwnChange.Banner
    val me by repo.me.collectAsState()
    if (inView) LaunchedEffect(plugin, userId) { plugin.bannersProfileOpen() }
    val banner = held?.people?.get(userId)?.takeIf { it.v.isNotEmpty() }
    val mine = userId == repo.myId
    // A GIF's shown part is kept by VillaNET (3.8.0), so it can be adjusted; a still's other parts never left the phone.
    val adjustable = banner?.type == "image/gif" && bannerCropOffered(access?.version)
    val looks by plugin.looks.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val hasLook = snap?.looks != null && looksOffered(access?.version) && looks?.people?.get(userId) != null
    val entries = bannerEntries(mine, banner != null, me?.isSystemAdmin == true, me?.roles?.split(' ')?.contains("system_guest") == true, adjustable, hasLook)
    // A banner stays drawn under a full-screen view coming in or going, so nothing changes while
    // it does; an animated one moves only while it can be seen, and for a moment after, and then
    // holds still under the view. Minimised, nothing is drawn at all.
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var recentlyInView by remember { mutableStateOf(inView) }
    LaunchedEffect(inView) {
        if (inView) recentlyInView = true
        else {
            delay(BANNER_LINGER_MS)
            recentlyInView = false
        }
    }
    var menu by remember { mutableStateOf(false) }
    // What an admin asked to take away, and hasn't confirmed yet.
    var confirm by remember { mutableStateOf<BannerEntry?>(null) }
    val cr = LocalContext.current.contentResolver
    val res = LocalContext.current.resources
    // The picture shown for choosing its part is decoded for the screen's longer side.
    val conf = LocalConfiguration.current
    val screenPixels = with(LocalDensity.current) { maxOf(conf.screenWidthDp, conf.screenHeightDp).dp.roundToPx() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), @DontMemoize { uri ->
        if (uri != null) plugin.pickedBanner(cr, uri, screenPixels)
    })
    Box(modifier) {
        val url = banner?.let { plugin.api?.bannerUrl(userId, it.v) }
        // Through the app's image loader, cached by its address (a new picture is a new "v"),
        // with the session token and no X-Requested-With: it is loaded as a picture.
        val drawn = bannerDrawn(lifecycle.isAtLeast(Lifecycle.State.STARTED))
        val plays = bannerPlays(inView, recentlyInView)
        if (url != null && drawn) {
            // The picture's own animation, from each success of its request: Coil starts it as it
            // shows it, so it is started or stopped here as plays says, one that arrives while the
            // page is covered too.
            var motion by remember(url) { mutableStateOf<BannerMotion?>(null) }
            LaunchedEffect(motion, plays) { motion?.let { if (plays) it.animation.start() else it.animation.stop() } }
            val onShown = { s: AsyncImagePainter.State.Success -> motion = (s.result.image.asDrawable(res) as? Animatable)?.let { BannerMotion(it) } }
            val crop = bannerCropOf(banner?.crop)
            if (crop == null) {
                AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), onSuccess = onShown)
            } else {
                // The part chosen fills the banner; decoded at the size that part needs to be sharp there.
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val ctx = LocalPlatformContext.current
                    val w = constraints.maxWidth
                    val h = constraints.maxHeight
                    val request = remember(url, crop, w, h) {
                        ImageRequest.Builder(ctx).data(url)
                            .size(maxOf(1, kotlin.math.ceil(w / crop.w).toInt()), maxOf(1, kotlin.math.ceil(h / crop.h).toInt()))
                            .scale(Scale.FILL)
                            // No crossfade: Coil's crossfade fits its pictures into the size drawn
                            // with the content scale again, and a crop's scale applied twice
                            // magnifies the picture by the crop's own factor once more.
                            .crossfade(false).build()
                    }
                    val scale = remember(crop) { CropFill(crop) }
                    val align = remember(crop) { CropAlign(crop) }
                    AsyncImage(model = request, contentDescription = null, contentScale = scale, alignment = align, modifier = Modifier.fillMaxSize(), onSuccess = onShown)
                }
            }
        }
        if (entries.isNotEmpty()) {
            val label = if (mine) "Change banner" else "Remove " + entries.joinToString(" or ") { removeWords(it) }
            Box(
                Modifier.align(Alignment.TopEnd).padding(10.dp).size(36.dp).clip(CircleShape).background(c.card.copy(alpha = 0.7f))
                    .clickable(enabled = !busy, onClickLabel = label) { menu = true }
                    .semantics { contentDescription = if (changing) "Changing the banner" else label },
                contentAlignment = Alignment.Center,
            ) {
                if (changing) LoadingIndicator(Modifier.size(24.dp), color = c.textSecondary)
                else Icon(if (mine) Icons.Outlined.Edit else Icons.Outlined.MoreHoriz, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
            }
        }
    }
    // A state of its own, so one back closes it (see ReactionsWhoSheet).
    if (menu) ModalBottomSheet(onDismissRequest = { menu = false }, sheetState = rememberModalBottomSheetState(), containerColor = c.card, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            entries.forEach { entry ->
                when (entry) {
                    // Android's photo picker: no storage permission, and GIFs among the pictures.
                    BannerEntry.Choose -> ActionRow(Icons.Outlined.Image, "Choose a picture", "A GIF plays as it is") {
                        menu = false
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    BannerEntry.Adjust -> ActionRow(Icons.Outlined.Crop, "Adjust", "Choose the part that shows") {
                        menu = false
                        plugin.adjustBanner()
                    }
                    BannerEntry.RemoveMine -> ActionRow(Icons.Outlined.Delete, "Remove banner", tint = c.destructive) {
                        menu = false
                        plugin.removeMyBanner()
                    }
                    BannerEntry.RemoveTheirs, BannerEntry.RemoveTheirLook -> ActionRow(Icons.Outlined.Delete, "Remove ${removeWords(entry)}", tint = c.destructive) {
                        menu = false
                        confirm = entry
                    }
                }
            }
        }
    }
    confirm?.let { what ->
        val name = repo.nameOf(userId)
        val look = what == BannerEntry.RemoveTheirLook
        MattyDialog("Remove ${removeWords(what)}", onDismiss = { confirm = null }, icon = Icons.Outlined.Delete, actions = {
            TextButton(onClick = { confirm = null }) { Text("Cancel") }
            TextButton(onClick = {
                confirm = null
                if (look) plugin.removeLook(userId) else plugin.removeBanner(userId)
            }) { Text("Remove", color = c.destructive) }
        }) {
            Text(if (look) "Take $name's colors and picture off their name? They can choose again." else "Take $name's banner off their profile? They can set another.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
    }
}

/** What of somebody else's an admin takes away with [entry]. */
private fun removeWords(entry: BannerEntry): String = if (entry == BannerEntry.RemoveTheirLook) "look" else "banner"

/**
 * What lasts as long as the profile [userId] is open (its sheet, or your own on the You page or
 * Your profile), composed outside any sheet: the crop screen for one's own banner, your look's
 * editor, and what the profile's opening and closing do to them and to a failure said there. Not
 * in the sheet: Material builds the sheet's window afresh when the screen's density changes, and
 * everything composed in it went with the old one, the part being chosen with it. Your own sheet closed over the You page while a picked
 * picture is still being read leaves no pick behind: the You page holds your profile open, and
 * the crop screen opens from it when the reading ends, over whatever is shown then.
 */
@Composable
internal fun VillaNetProfileOver(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val access by plugin.access.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    if (outdated != null || !bannersOffered(access?.version)) return
    val busy by plugin.bannerBusy.collectAsState()
    val cropping by plugin.bannerCropping.collectAsState()
    // A crop screen a pick left after the profile closed, as found on opening it (cancelled below).
    val left = remember(plugin, userId) { plugin.bannerCropping.value?.takeIf { it.leftByPick(userId, plugin.bannerBusy.value) } }
    // A failure said on this profile is said once: gone with the sheet, and not found on opening
    // it again (unless the change it is about is still on its way).
    DisposableEffect(plugin, userId) {
        fun forget() { if (plugin.bannerTrouble.value?.first == userId) plugin.bannerTrouble.value = null }
        if (!plugin.bannerBusy.value) forget()
        // A pick that finished reading after the profile closed left a crop screen nobody asked
        // for this time: it goes. A failed Use stays to be tried again, a Use on its way is left alone.
        left?.let { plugin.cancelBannerCrop(it) }
        onDispose {
            forget()
            // The crop screen goes with the profile, unless what it sent is still on its way:
            // a failure then finds the picture there to try again. So does the look editor.
            if (!plugin.bannerBusy.value) plugin.bannerCropping.value?.takeIf { it.userId == userId }?.let { plugin.cancelBannerCrop(it) }
            if (!plugin.bannerBusy.value && userId == host.repo.myId) plugin.closeLookEditor()
        }
    }
    // The look editor, a sheet over Your profile, which keeps it here for as long as it is open.
    if (userId == host.repo.myId) LookEditor(plugin)
    cropping?.takeIf { it.showsOn(userId, userId == host.repo.myId, left) }?.let { s ->
        // The picture behind a name is cut six by one, with its row shown as it will be drawn.
        val row = s.shape === ROW_SHAPE
        val preview: (@Composable (androidx.compose.ui.graphics.painter.Painter, CropRect) -> Unit)? =
            if (row) { p, shown -> RowCropPreview(plugin, s, p, shown) } else null
        BannerCropScreen(
            s, busy, onCancel = { plugin.cancelBannerCrop(s) }, onUse = { plugin.useBannerCrop(s) },
            previewHeight = if (row) ROW_CROP_PREVIEW_HEIGHT else 0.dp, preview = preview,
        )
    }
}

/**
 * Why the last change to this profile's banner failed, in a quiet line: the sheet covers the
 * notice. The You page and Your profile say it too, beside your name, so the line is where the
 * banner is.
 */
@Composable
internal fun BannerTrouble(plugin: VillaNetPlugin, userId: String, modifier: Modifier = Modifier) {
    val trouble by plugin.bannerTrouble.collectAsState()
    val text = trouble?.takeIf { it.first == userId }?.second ?: return
    Text(text, color = Matty.colors.destructive, style = MaterialTheme.typography.bodySmall, modifier = modifier)
}

/** [BannerTrouble] beside your name on the You page and Your profile, with its own space above it. */
@Composable
internal fun VillaNetProfileBannerNote(plugin: VillaNetPlugin, userId: String) =
    BannerTrouble(plugin, userId, Modifier.padding(top = 8.dp))

/** A banner's own animation, as one success of its request gave it: a new one for each success, so each is held to what plays says. */
private class BannerMotion(val animation: Animatable)

/** Scales a banner's picture so that its [crop] covers the box (see [cropScale]). */
internal class CropFill(private val crop: CropRect) : ContentScale {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size): ScaleFactor {
        val s = cropScale(srcSize.width.toDouble(), srcSize.height.toDouble(), dstSize.width.toDouble(), dstSize.height.toDouble(), crop).toFloat()
        return ScaleFactor(s, s)
    }
}

/** Places a banner's picture, as [CropFill] scaled it, with the middle of its [crop] in the middle of the box (see [cropOffset]). */
internal class CropAlign(private val crop: CropRect) : Alignment {
    override fun align(size: IntSize, space: IntSize, layoutDirection: LayoutDirection): IntOffset {
        val (x, y) = cropOffset(size.width.toDouble(), size.height.toDouble(), space.width.toDouble(), space.height.toDouble(), crop)
        return IntOffset(x.roundToInt(), y.roundToInt())
    }
}
