package ceo.villa.matty.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import ceo.villa.matty.container
import ceo.villa.matty.data.api.AttachmentAction
import ceo.villa.matty.data.api.AttachmentField
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MessageAttachment
import ceo.villa.matty.data.api.OpenGraph
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostEmbed
import ceo.villa.matty.data.api.PostImage
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.net.Downloader
import ceo.villa.matty.data.net.PictureWay
import ceo.villa.matty.ui.LocalActions
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.components.MarkedImage
import ceo.villa.matty.ui.components.PictureCorner
import ceo.villa.matty.ui.components.PictureSpots
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PlaceWhileHere
import ceo.villa.matty.ui.components.PlayArrowSize
import ceo.villa.matty.ui.components.PlayDisc
import ceo.villa.matty.ui.components.PlayDiscSize
import ceo.villa.matty.ui.components.SmallWayMarkSize
import ceo.villa.matty.ui.components.WayMark
import ceo.villa.matty.ui.components.leftBar
import ceo.villa.matty.ui.components.menuChoiceName
import ceo.villa.matty.ui.components.pictureSpot
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---- emoji --------------------------------------------------------------------------------

@Composable
fun EmojiGlyph(name: String, size: Dp, modifier: Modifier = Modifier) {
    val repo = LocalRepo.current
    val uni = EmojiStore.unicode(name)
    if (uni != null) {
        Text(uni, fontSize = (size.value * 0.86f).sp, lineHeight = (size.value).sp, modifier = modifier)
    } else {
        val customs by repo.customEmojis.collectAsState()
        val em = customs[name]
        if (em != null) {
            AsyncImage(model = repo.client.customEmojiUrl(em.id), contentDescription = ":$name:", modifier = modifier.size(size))
        } else {
            Text(":$name:", fontSize = (size.value * 0.5f).sp, color = Matty.colors.textSecondary, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = modifier)
        }
    }
}

// ---- images & GIFs ------------------------------------------------------------------------

/** Whether the picture at [url] is a GIF by its address, also where the server's image proxy has that inside its own. */
internal fun looksGif(url: String): Boolean = url.contains(".gif", true) || url.contains("giphy.com", true)

/**
 * A message's picture from another site, or one its text shows; [images] are the sizes the server measured of the
 * message's pictures. One that stands in a [link] is a button mostly: a tap goes where the link does, and it is drawn
 * as wide as its writer says ([size]), in its own shape and on nothing; until it is there, its words are.
 */
@Composable
fun PostMediaImage(url: String, images: Map<String, PostImage>, alt: String = "", maxWidth: Dp = 300.dp, maxHeight: Dp = 320.dp, contentScale: ContentScale = ContentScale.Fit, link: String? = null, size: MdSize? = null) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val container = LocalContext.current.container
    val settings by container.settings.state.collectAsState()
    val waits = rememberPictureWaits(url)
    // Whether the picture is drawn, and whether it is long in coming: one kept in memory comes at once, with nothing flashing up before it.
    var there by remember(url) { mutableStateOf(false) }
    var late by remember(url) { mutableStateOf(false) }
    val tries = rememberPictureTries(url)
    // Which way it came, for the mark in its corner.
    var way by remember(url) { mutableStateOf<PictureWay?>(null) }
    if (link != null && !waits) LaunchedEffect(url) { delay(150); late = true }
    val words = link != null && !there && (waits || late || tries.failed)
    val haptics = LocalHapticFeedback.current
    val src = remember(url, waits) { if (waits) null else repo.client.proxiedImage(url, repo.imageProxyEnabled) }
    val meta = remember(url, images, repo) { measureOf(url, images, repo.client) }
    // One the server hasn't measured (a message on its way, a site that was slow to answer) takes the
    // shape of the picture itself once that is in, as a file's tile does, instead of standing between bars.
    val address = remember(url, repo) { repo.client.behindProxy(url).orEmpty().ifEmpty { url } }
    // Its own shape is known here from then on: an edited message can come without the sizes it had.
    var own by remember(address) { mutableStateOf(container.mediaShapes.shape(address)) }
    // Until then it is as its writer says, else like a screen.
    val shape = shapeOf(meta) ?: own ?: shapeOf(null, size)
    val ratio by animateFloatAsState(shape, tween(TILE_RESIZE_MS), label = "pictureShape")
    val isGif = meta?.format == "gif" || looksGif(url)
    val context = LocalContext.current
    // Read as large as its box can get, not as the box is at that moment: that may still take the picture's shape.
    val largest = with(LocalDensity.current) { coil3.size.Size(maxWidth.roundToPx(), maxHeight.roundToPx()) }
    // No request at all for an address that isn't loaded (src is null): only the placeholder.
    val model = remember(src, settings.autoplayGifs, largest) {
        val request = src?.let { if (isGif) gifRequest(context, it, settings.autoplayGifs) else ImageRequest.Builder(context).data(it).build() }
        if (contentScale == ContentScale.Fit) request?.newBuilder()?.size(largest)?.build() else request
    }
    // Full screen it opens out of this very place.
    val spots = remember { PictureSpots() }
    PlaceWhileHere(spots, url)
    val widest = if (link == null) maxWidth else min(maxWidth, linkedWidth(meta, size, shape))
    // One that isn't loaded, or can't be, has only its words to show, all of them.
    val bare = link != null && (waits || tries.failed)
    Box(
        (if (bare) Modifier.widthIn(max = maxWidth) else Modifier.widthIn(max = widest).heightIn(max = maxHeight).aspectRatio(ratio.coerceIn(0.5f, if (link == null) 3f else 6f), matchHeightConstraintsFirst = ratio < 1f))
            .pictureSpot(spots, url, cropped = contentScale == ContentScale.Crop)
            .clip(RoundedCornerShape(PictureCorner)).background(if (link == null || words) Matty.colors.pill else Color.Transparent)
            .then(
                // As the words of a link: a tap opens it, a long press says where it goes. A picture that waits needn't be there for that.
                if (link != null) Modifier.combinedClickable(
                    onClickLabel = "Open the link", role = Role.Button,
                    onClick = { actions.openShown(alt, link) },
                    onLongClickLabel = "Show the link",
                    onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); actions.showLink(link) },
                )
                else Modifier.combinedClickable(
                    onClickLabel = if (waits) "Load the picture" else null,
                    onClick = { if (waits) TappedPictures.add(url) else actions.openPicture(url, alt, spots) },
                    onLongClick = ceo.villa.matty.ui.LocalMessageLongPress.current,
                )
            ),
    ) {
        when {
            link != null -> if (words) Text(alt.ifBlank { link }, style = MaterialTheme.typography.titleSmall, color = Matty.colors.link, textAlign = TextAlign.Center,
                maxLines = if (bare) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(12.dp, if (bare) 14.dp else 0.dp))
            waits -> WaitingPicture(url, Modifier.align(Alignment.Center))
            else -> Icon(Icons.Outlined.Image, null, tint = Matty.colors.textTertiary, modifier = Modifier.align(Alignment.Center))
        }
        // Whole, inside its own shape (a 16:9 box until that is known); any bars are the tile's colour.
        if (model != null && !bare) key(tries.round) { AsyncImage(
            model = model, contentDescription = alt.ifBlank { null }, contentScale = contentScale, modifier = Modifier.fillMaxSize(),
            onSuccess = {
                spots.of(url).painter = it.painter
                there = true
                way = src?.let { from -> container.pictureWays.of(from, repo.client.origin) }
                val image = it.result.image
                // One that is cropped fills its box as it is, so it learns nothing.
                if (contentScale == ContentScale.Fit && image.width > 0 && image.height > 0) {
                    val seen = own ?: (image.width.toFloat() / image.height)
                    own = seen
                    // Kept for the next time it is drawn, and for the message that takes this one's place once it is sent.
                    if (shapeOf(meta) == null) container.mediaShapes.learn(address, seen)
                }
            },
            onError = { tries.failed(it.result.throwable); way = null },
        ) }
        if (model != null && !bare) WayMark(way, shape = if (contentScale == ContentScale.Fit) own ?: shape else null)
    }
}

/** How wide a picture is for its height: as the server measured it, else as its writer says, else like a screen. */
internal fun shapeOf(meta: PostImage?, size: MdSize?): Float = shapeOf(meta) ?: when {
    size != null && size.width > 0 && size.height > 0 -> size.width.toFloat() / size.height
    else -> 16f / 9f
}

/** How wide a picture in a link, of this [shape], is drawn at most: as its writer says, else in its own size; never too narrow to tap. */
internal fun linkedWidth(meta: PostImage?, size: MdSize?, shape: Float = shapeOf(meta, null)): Dp = when {
    size != null && size.width > 0 -> size.width.dp
    size != null && size.height > 0 -> (size.height * shape).dp
    meta != null && meta.width > 0 -> meta.width.dp
    else -> Dp.Infinity
}.coerceAtLeast(96.dp)

/**
 * A GIF, animated or (with autoplay off) as its first frame. An animation can't be kept in memory
 * the way a picture is, so scrolling back to one would show a blank tile while it's read again:
 * once it has played, its first frame is kept instead and shown at once in its place meanwhile.
 */
internal fun gifRequest(context: android.content.Context, data: Any, animate: Boolean): ImageRequest {
    if (!animate) return ImageRequest.Builder(context).data(data).decoderFactory(BitmapFactoryDecoder.Factory()).build()
    val poster = "gif-poster:$data"
    return ImageRequest.Builder(context).data(data)
        .placeholderMemoryCacheKey(poster)
        .listener(onSuccess = { _, _ ->
            val loader = coil3.SingletonImageLoader.get(context)
            // From the copy now on disk: no second download.
            if (loader.memoryCache?.get(coil3.memory.MemoryCache.Key(poster)) == null) loader.enqueue(
                ImageRequest.Builder(context).data(data).decoderFactory(BitmapFactoryDecoder.Factory()).memoryCacheKey(poster).size(640).build()
            )
        })
        .build()
}

/** The blurred thumbnail Mattermost sends along with a picture (a few hundred bytes), to show until the picture itself is in. */
@Composable
private fun rememberMiniPreview(f: FileInfo): androidx.compose.ui.graphics.ImageBitmap? = remember(f.id) {
    f.miniPreview?.takeIf { it.isNotBlank() }?.let { b64 ->
        runCatching {
            val raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size)?.asImageBitmap()
        }.getOrNull()
    }
}

// ---- file attachments ---------------------------------------------------------------------

@Composable
fun FileAttachments(files: List<FileInfo>) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val media = files.filter { it.isImage || it.isVideo }
    val others = files - media.toSet()
    // Full screen, each opens out of its own tile and goes back into it.
    val spots = remember { PictureSpots() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // A tile opens the post's photos and videos together, at that one, to swipe through.
        // Each at its own shape: the size it measured, a shape learned from the picture itself, a
        // video's still or header (the server doesn't measure videos), else a default. The shapes
        // learned are read as state: a tile drawn at a guess takes its real shape once, when it
        // arrives, in a short animation, and never changes again (the first shape learned for a
        // file is kept). Two in a row keep their guess until both are known (nothing more will be
        // learned about either: a size, a decoded picture, a video's still or none to be had),
        // then change once.
        // The list keeps its place: what is below a tile that grows doesn't move.
        val container = LocalContext.current.container
        val shapesLearned by container.mediaShapes.version.collectAsState()
        val stillsLearned by container.videoStills.version.collectAsState()
        if (media.size == 1) {
            val f = media.first()
            val shape = remember(f.id, shapesLearned, stillsLearned) { tileShapeOf(f, container.mediaShapes, container.videoStills::aspect) }
            val shown by animateFloatAsState(shape, tween(TILE_RESIZE_MS), label = "tileShape")
            MediaTile(f, Modifier.widthIn(max = 300.dp).heightIn(max = 380.dp).aspectRatio(shown, matchHeightConstraintsFirst = shown < 1f), spots) { actions.openGallery(media, 0, spots) }
        } else if (media.isNotEmpty()) {
            // Two to a row, filling the column (at most 300 dp), each row at one height.
            BoxWithConstraints {
                val width = min(300.dp, maxWidth)
                val boxes = remember(media.map { it.id }, width, shapesLearned, stillsLearned) {
                    mediaRows(rowTileShapes(media, container.mediaShapes, container.videoStills::aspect, container.videoStills::known), width.value)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    media.indices.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { i ->
                                val tileWidth by animateFloatAsState(boxes[i].width, tween(TILE_RESIZE_MS), label = "tileWidth")
                                val tileHeight by animateFloatAsState(boxes[i].height, tween(TILE_RESIZE_MS), label = "tileHeight")
                                MediaTile(media[i], Modifier.size(tileWidth.dp, tileHeight.dp), spots) { actions.openGallery(media, i, spots) }
                            }
                        }
                    }
                }
            }
        }
        others.forEach { f -> FileCard(f) { actions.openFile(f) } }
    }
    @Suppress("UNUSED_EXPRESSION") repo
}

/** How long a tile takes to change to its real shape when it arrives. */
private const val TILE_RESIZE_MS = 200

@Composable
private fun MediaTile(f: FileInfo, modifier: Modifier, spots: PictureSpots, onOpen: () -> Unit) {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val shapes = context.container.mediaShapes
    val stills = context.container.videoStills
    val autoplay = context.container.settings.state.collectAsState().value.autoplayGifs
    val model: Any = when {
        f.isGif || f.movingWebp && f.tileFromFile -> remember(f.id, autoplay) { gifRequest(context, repo.client.fileUrl(f.id), autoplay) }
        // Mattermost makes no preview for a video: a frame of it, taken by the app.
        f.isVideo && !f.hasPreviewImage -> ceo.villa.matty.data.net.VideoStill(f.id, repo.client.fileUrl(f.id))
        else -> repo.client.tilePictureUrl(f)
    }
    PlaceWhileHere(spots, f.id)
    Box(modifier.pictureSpot(spots, f.id).clip(RoundedCornerShape(PictureCorner)).background(Matty.colors.pill).combinedClickable(
        onLongClick = ceo.villa.matty.ui.LocalMessageLongPress.current,
        onClick = onOpen,
    )) {
        // Under the picture until it's in: the server's own blurred miniature of it, where it sent
        // one. Only until then: a picture with see-through parts (a PNG, a GIF) would otherwise
        // sit on a dark smear of itself. It goes once the picture has faded in over it (at once
        // when the picture was already in memory, which doesn't fade).
        val mini = rememberMiniPreview(f)
        var arrived by remember(f.id) { mutableStateOf(false) }
        var covered by remember(f.id) { mutableStateOf(false) }
        var shape by remember(f.id) { mutableStateOf<Float?>(null) }
        if (arrived && !covered) androidx.compose.runtime.LaunchedEffect(f.id) { kotlinx.coroutines.delay(250); covered = true }
        if (!covered) {
            if (mini != null) androidx.compose.foundation.Image(mini, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
            else if (!f.isVideo) Icon(Icons.Outlined.Image, null, tint = Matty.colors.textTertiary, modifier = Modifier.align(Alignment.Center))
        }
        // Whole: any bars are the tile's colour. A picture decoded at another shape than the file
        // says is learned, and its tile takes that shape; any decode is kept, so the picture's row
        // knows nothing more is coming for it. A video the server gave no size takes
        // its shape from the video's own memory: a still learns it there itself, a preview here.
        val tries = rememberPictureTries(f.id)
        key(tries.round) { AsyncImage(
            model = model, contentDescription = Downloader.safeName(f.name), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
            onSuccess = {
                spots.of(f.id).painter = it.painter
                if (it.result.dataSource == coil3.decode.DataSource.MEMORY_CACHE) covered = true else arrived = true
                val image = it.result.image
                if (image.width > 0 && image.height > 0) shape = image.width.toFloat() / image.height
                if (f.isVideo && (f.width <= 0 || f.height <= 0)) {
                    if (model !is ceo.villa.matty.data.net.VideoStill) stills.learn(f.id, image.width, image.height)
                } else {
                    shapes.decoded(f.id, shapeLearned(image.width, image.height, fileShape(f.width, f.height, f.isVideo)))
                }
            },
            onError = { tries.failed(it.result.throwable) },
        ) }
        if (f.isVideo) {
            Box(Modifier.align(Alignment.Center).size(PlayDiscSize).background(PlayDisc, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(PlayArrowSize))
            }
        }
        // A file on the server, and a video's still is taken from it.
        if (arrived || covered) WayMark(PictureWay.Server, shape = shape)
    }
}

@Composable
fun FileCard(f: FileInfo, onClick: () -> Unit) {
    val c = Matty.colors
    val icon = when {
        f.isAudio -> Icons.Outlined.Audiotrack
        f.extension.equals("pdf", true) -> Icons.Outlined.PictureAsPdf
        f.extension.lowercase() in setOf("zip", "gz", "tar", "7z", "rar") -> Icons.Outlined.FolderZip
        f.extension.lowercase() in setOf("txt", "md", "doc", "docx", "odt", "rtf") -> Icons.Outlined.Description
        else -> Icons.Outlined.InsertDriveFile
    }
    Row(
        Modifier.widthIn(max = 320.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.card)
            .border(1.dp, c.divider, RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(c.pill, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = c.accent)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // As it is saved: a name can't read one way here and another in Downloads.
            Text(Downloader.safeName(f.name), color = c.link, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(humanSize(f.size) + " · " + f.extension.uppercase(), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

fun humanSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024f)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024f * 1024))
    else -> "%.1f GB".format(bytes / (1024f * 1024 * 1024))
}

// ---- link previews ------------------------------------------------------------------------

/** One of a post's embeds; [card] is the post's YouTube or Spotify card ([mediaCardOf]), drawn for its own embed. */
@Composable
fun EmbedView(embed: PostEmbed, images: Map<String, PostImage>, card: MediaCard? = null) {
    when (embed.type) {
        "image" -> PostMediaImage(embed.url, images)
        "opengraph" -> {
            if (card != null && card.embed == embed) { MediaCardView(card); return }
            val og = remember(embed) {
                embed.data?.let { runCatching { MattermostJson.decodeFromJsonElement(OpenGraph.serializer(), it) }.getOrNull() }
            } ?: return
            if (og.title.isBlank() && og.description.isBlank()) return
            OpenGraphCard(og, embed.url, images)
        }
    }
}

@Composable
private fun OpenGraphCard(og: OpenGraph, url: String, images: Map<String, PostImage>) {
    val c = Matty.colors
    val actions = LocalActions.current
    val img = og.images?.firstOrNull()?.let { it.secureUrl.ifBlank { it.url } }
    Row(
        Modifier.widthIn(max = 360.dp).clip(RoundedCornerShape(14.dp)).background(c.card).leftBar(c.accent)
            .combinedClickable(onClickLabel = "Open the link", onClick = { actions.openUrl(og.url.ifBlank { url }) }, onLongClick = ceo.villa.matty.ui.LocalMessageLongPress.current),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (og.siteName.isNotBlank()) Text(og.siteName, style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
            if (og.title.isNotBlank()) Text(og.title, style = MaterialTheme.typography.titleSmall, color = c.link, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (og.description.isNotBlank()) Text(og.description, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (img != null) {
                Spacer(Modifier.height(4.dp))
                PostMediaImage(img, images, maxWidth = 320.dp, maxHeight = 200.dp, contentScale = ContentScale.Crop)
            }
        }
    }
}

// ---- Slack-style message attachments (integrations & plugins) -----------------------------

@Composable
fun MessageAttachments(post: Post) {
    val apart = rememberApart(post.metadata.images.orEmpty())
    remember(post.props, apart) { drawnAttachments(post.attachments, apart) }.forEach { AttachmentCard(post, it) }
}

private fun parseColor(s: String, fallback: Color): Color = when (s.lowercase()) {
    "good" -> Color(0xFF3DB887)
    "warning" -> Color(0xFFFFBC1F)
    "danger" -> Color(0xFFD24B4E)
    "" -> fallback
    else -> runCatching { Color(android.graphics.Color.parseColor(if (s.startsWith("#")) s else "#$s")) }.getOrDefault(fallback)
}

/** A card's fields as they are drawn, row by row: two short ones that follow each other share one, as in Mattermost. */
internal fun fieldRows(fields: List<AttachmentField>, pairs: Boolean): List<List<AttachmentField>> {
    val rows = ArrayList<List<AttachmentField>>()
    var i = 0
    while (i < fields.size) {
        val two = pairs && fields[i].short && fields.getOrNull(i + 1)?.short == true
        rows += fields.subList(i, if (two) i + 2 else i + 1)
        i += rows.last().size
    }
    return rows
}

@Composable
private fun AttachmentCard(post: Post, a: MessageAttachment) {
    val c = Matty.colors
    val actions = LocalActions.current
    val repo = LocalRepo.current
    val images = post.metadata.images.orEmpty()
    Column(Modifier.padding(top = 4.dp)) {
        if (a.pretext.isNotBlank()) MarkdownText(a.pretext, style = MaterialTheme.typography.bodyMedium, images = images)
        Row(Modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(14.dp)).background(c.card).leftBar(parseColor(a.color, c.selected))) {
            Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (a.authorName.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    if (a.authorIcon.isNotBlank()) {
                        AsyncImage(model = rememberSidePicture(a.authorIcon), contentDescription = null, modifier = Modifier.size(18.dp).clip(CircleShape))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(a.authorName, style = MaterialTheme.typography.labelLarge, color = c.title,
                        modifier = if (a.authorLink.isNotBlank()) Modifier.clickable { actions.openShown(a.authorName, a.authorLink) } else Modifier)
                }
                if (a.title.isNotBlank()) Text(
                    a.title, style = MaterialTheme.typography.titleSmall, color = if (a.titleLink.isNotBlank()) c.link else c.title,
                    modifier = if (a.titleLink.isNotBlank()) Modifier.clickable { actions.openShown(a.title, a.titleLink) } else Modifier,
                )
                if (a.text.isNotBlank()) MarkdownText(a.text, style = MaterialTheme.typography.bodyMedium, images = images)
                a.fields?.takeIf { it.isNotEmpty() }?.let { fields ->
                    // Side by side only while a column has room for its words: not with very large letters.
                    val pairs = LocalDensity.current.fontScale < 1.4f
                    fieldRows(fields, pairs).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { f ->
                                Column(Modifier.weight(1f)) {
                                    if (f.title.isNotBlank()) Text(f.title, style = MaterialTheme.typography.labelMedium, color = c.textSecondary, fontWeight = FontWeight.SemiBold)
                                    MarkdownText(f.valueText, style = MaterialTheme.typography.bodyMedium, images = images)
                                }
                            }
                        }
                    }
                }
                if (a.imageUrl.isNotBlank()) PostMediaImage(a.imageUrl, images, maxWidth = 360.dp)
                a.actions?.takeIf { it.isNotEmpty() }?.let { acts ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        acts.forEach { act -> AttachmentActionView(post, act) }
                    }
                }
                if (a.footer.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    if (a.footerIcon.isNotBlank()) {
                        AsyncImage(model = rememberSidePicture(a.footerIcon), contentDescription = null, modifier = Modifier.size(14.dp).clip(CircleShape))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(a.footer, style = MaterialTheme.typography.labelSmall, color = c.textTertiary)
                }
            }
            if (a.thumbUrl.isNotBlank()) rememberSidePicture(a.thumbUrl)?.let { thumb ->
                Box(Modifier.padding(12.dp).size(56.dp).clip(RoundedCornerShape(10.dp))) { MarkedImage(thumb, markSize = SmallWayMarkSize) }
            }
        }
    }
}

@Composable
private fun AttachmentActionView(post: Post, act: AttachmentAction) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun run(option: String?) {
        if (busy || post.id.contains(':')) return
        busy = true
        // The integration often answers by editing this very message, which removes the button
        // while the request is still out: the action must finish, and not be reported as failed.
        scope.launch {
            repo.runAction("That didn't go through") { repo.doPostAction(post.id, act.id, option) }
            busy = false
        }
    }
    if (act.type == "select") {
        var open by remember { mutableStateOf(false) }
        // A menu of people or channels has no options of its own: the server is searched for them.
        val source = ceo.villa.matty.ui.components.MenuSource.of(act.dataSource)
        var chosen by remember { mutableStateOf(if (source != null) repo.menuChoiceName(source, act.defaultOption) else act.options?.firstOrNull { it.value == act.defaultOption }?.text) }
        Box {
            PillButton(chosen ?: act.name.ifBlank { "Choose…" }, icon = Icons.Outlined.ArrowDropDown, height = 40.dp, loading = busy, enabled = !act.disabled) { open = true }
            if (source != null) {
                if (open) ceo.villa.matty.ui.components.MenuPickSheet(repo, source, repo.channels.value[post.channelId]?.teamId?.ifEmpty { null } ?: repo.currentTeamId.value,
                    act.name.ifBlank { if (source == ceo.villa.matty.ui.components.MenuSource.People) "Choose a person" else "Choose a channel" }, onDismiss = { open = false }) { id, name -> open = false; chosen = name; run(id) }
            } else DropdownMenu(open, onDismissRequest = { open = false }, shape = RoundedCornerShape(20.dp), containerColor = Matty.colors.pill) {
                val opts = act.options.orEmpty()
                if (opts.isEmpty()) DropdownMenuItem(text = { Text("No options") }, onClick = { open = false })
                opts.forEach { o ->
                    DropdownMenuItem(text = { Text(o.text) }, onClick = { open = false; chosen = o.text; run(o.value) })
                }
            }
        }
    } else {
        PillButton(act.name, primary = act.style == "primary" || act.style == "good", height = 40.dp, loading = busy, enabled = !act.disabled) { run(null) }
    }
}

// ---- reactions ----------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReactionsRow(post: Post, onAdd: () -> Unit, onShowWho: (String) -> Unit, toggle: ((emoji: String) -> Unit)? = null) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val reactions = post.metadata.reactions.orEmpty()
    if (reactions.isEmpty()) return
    val grouped = remember(reactions) {
        reactions.groupBy { it.emojiName }.entries.sortedBy { e -> e.value.minOf { it.createAt } }
    }
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        grouped.forEach { (emoji, list) ->
            val mine = list.any { it.userId == repo.myId }
            Row(
                Modifier.height(30.dp).clip(RoundedCornerShape(15.dp))
                    .background(if (mine) c.accent.copy(alpha = 0.18f) else c.pill)
                    .border(1.dp, if (mine) c.accent else Color.Transparent, RoundedCornerShape(15.dp))
                    .combinedClickable(onClick = { if (toggle != null) toggle(emoji) else repo.toggleReaction(post.id, emoji) }, onLongClickLabel = "See who reacted", onLongClick = { onShowWho(emoji) })
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EmojiGlyph(emoji, 18.dp)
                Spacer(Modifier.width(5.dp))
                Text(list.size.toString(), style = MaterialTheme.typography.labelMedium, color = if (mine) c.accent else c.textSecondary, fontWeight = FontWeight.SemiBold)
            }
        }
        Box(
            Modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).background(c.pill).clickable(onClick = onAdd).padding(horizontal = 9.dp),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.AddReaction, "Add reaction", tint = c.textSecondary, modifier = Modifier.size(18.dp)) }
    }
}
