package ceo.villa.matty.ui.picker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.Close
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.container
import ceo.villa.matty.data.api.GiphyGif
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.giphy.GifFeed
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.FieldHint
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

/**
 * Discord's expression picker: emoji (Mattermost's set plus the server's custom emoji) and
 * GIFs (Giphy, through the key the server hands out, exactly like the desktop app, and through the
 * server itself where its Matty plugin does that).
 */
@Composable
fun ExpressionPicker(
    startOnGif: Boolean,
    gifsEnabled: Boolean,
    onEmoji: (String) -> Unit,
    onGif: ((GiphyGif) -> Unit)?,
    /** Whether the server's own emoji are offered (not where the choice is for every server). */
    serverEmoji: Boolean = true,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val c = Matty.colors
    var gif by rememberSaveable { mutableStateOf(startOnGif && gifsEnabled && onGif != null) }
    // Opened from the GIF button: the search has the keyboard at once. A tab chosen by hand doesn't.
    var typeAtOnce by remember { mutableStateOf(gif) }
    // The GIF tab's box and results live as long as the sheet, so going to Emoji and back asks Giphy nothing.
    val repo = LocalRepo.current
    val giphy = LocalContext.current.container.giphy
    val scope = rememberCoroutineScope()
    val gifGrids = remember { HashMap<String, LazyStaggeredGridState>() }
    val gifFeed = remember { GifFeed(giphy, { repo.client }, { repo.giphyKey }, scope, onDrop = { gifGrids.remove(it) }) }
    LaunchedEffect(gifFeed) { repo.client.gifs.route.drop(1).collect { if (it != null) gifFeed.serverTookOver() else gifFeed.serverLeft() } }
    var gifText by remember { mutableStateOf("") }
    if (startOnGif) KeyboardBackOnClose()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = c.card, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.82f)) {
            if (gifsEnabled && onGif != null) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChipPill("Emoji", selected = !gif) { gif = false; typeAtOnce = false }
                    ChipPill("GIFs", selected = gif) { gif = true; typeAtOnce = false }
                }
                Spacer(Modifier.height(10.dp))
            }
            if (gif && onGif != null) {
                GifTab(gifFeed, gifText, { gifText = it }, gifGrids, onGif, if (typeAtOnce) sheet else null)
            } else {
                EmojiTab(serverEmoji, onEmoji)
            }
        }
    }
}

/**
 * The sheet is a window of its own, so its search takes the keyboard from the message box. If the
 * box had it when the picker opened, it has it again once the picker is gone: asked for a few
 * times, briefly, as the box's window only takes the keyboard back once it has the focus again.
 */
@Composable
private fun KeyboardBackOnClose() {
    val view = LocalView.current
    val keyboard = LocalSoftwareKeyboardController.current
    val had = remember { ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true }
    DisposableEffect(Unit) {
        onDispose { if (had) showKeyboardAgain(view, keyboard, tries = 15) }
    }
}

private fun showKeyboardAgain(view: android.view.View, keyboard: SoftwareKeyboardController?, tries: Int) {
    view.postDelayed({
        val up = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (up || tries <= 0 || !view.isAttachedToWindow) return@postDelayed
        keyboard?.show()
        showKeyboardAgain(view, keyboard, tries - 1)
    }, 100)
}

@Composable
private fun SearchField(
    value: String, placeholder: String, modifier: Modifier = Modifier.padding(horizontal = 16.dp),
    focus: FocusRequester? = null, onSearch: (() -> Unit)? = null, onChange: (String) -> Unit,
) {
    val c = Matty.colors
    Row(
        modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(22.dp)).background(c.pill).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            BasicTextField(value, onChange, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.text),
                cursorBrush = SolidColor(c.accent), modifier = if (focus != null) Modifier.fillMaxWidth().focusRequester(focus) else Modifier.fillMaxWidth(),
                keyboardOptions = if (onSearch != null) KeyboardOptions(imeAction = ImeAction.Search) else KeyboardOptions.Default,
                keyboardActions = if (onSearch != null) KeyboardActions(onSearch = { onSearch() }) else KeyboardActions.Default) { field ->
                // Inside the field, so a screen reader says what it is for.
                Box {
                    FieldHint(placeholder, value.isEmpty())
                    field()
                }
            }
        }
    }
}

@Composable
private fun EmojiTab(serverEmoji: Boolean, onEmoji: (String) -> Unit) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val settings by LocalContext.current.container.settings.state.collectAsState()
    val reactions = LocalContext.current.container.reactions
    val tone = reactions.state.collectAsState().value.tone
    val serversOwn by repo.customEmojis.collectAsState()
    val customs = if (serverEmoji) serversOwn else emptyMap()
    // Used last on any server: only what this one has too.
    val recents = remember(settings.recentEmojis, customs) { settings.recentEmojis.filter { EmojiStore.isKnown(it) || it in customs } }
    var query by remember { mutableStateOf("") }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val results = remember(query) { if (query.isBlank()) null else EmojiStore.search(query, 120) }
    val customResults = remember(query, customs) { if (query.isBlank()) customs.values.sortedBy { it.name } else customs.values.filter { it.name.contains(query.lowercase()) } }
    // Header index of each category, for the quick-jump chips.
    val sections = remember(customs.isEmpty()) {
        buildList {
            add("recent" to "Recent")
            if (customs.isNotEmpty()) add("custom" to "Custom")
            addAll(EmojiStore.categories)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { SearchField(query, "Find the perfect emoji") { query = it } }
        SkinToneButton(tone, Modifier.padding(end = 16.dp)) { reactions.setTone(it) }
    }
    Spacer(Modifier.height(8.dp))
    if (results == null) {
        val chips = androidx.compose.foundation.lazy.rememberLazyListState()
        val chipScroll = ceo.villa.matty.ui.components.rememberSheetScrolling(horizontal = true) { chips.canScrollForward || chips.canScrollBackward }
        LazyRow(
            Modifier.nestedScroll(chipScroll.connection), state = chips, overscrollEffect = chipScroll.overscroll,
            contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(sections) { (key, label) ->
                ChipPill(label) {
                    scope.launch {
                        var idx = 0
                        var found = -1
                        for ((k, _) in sections) {
                            if (k == key) { found = idx; break }
                            idx += 1 + when (k) {
                                "recent" -> recents.size
                                "custom" -> customs.size
                                else -> EmojiStore.pickable.count { it.category == k }
                            }
                        }
                        if (found >= 0) grid.animateScrollToItem(found)
                    }
                }
            }
        }
    }
    // Bounces at either end straight away, not after the sheet has had the fling (see rememberSheetScrolling).
    val sheetScroll = ceo.villa.matty.ui.components.rememberSheetScrolling { grid.canScrollForward || grid.canScrollBackward }
    LazyVerticalGrid(GridCells.Adaptive(46.dp), state = grid, contentPadding = PaddingValues(12.dp),
        modifier = Modifier.fillMaxSize().nestedScroll(sheetScroll.connection), overscrollEffect = sheetScroll.overscroll) {
        if (results != null) {
            items(customResults, key = { "c" + it.id }) { e -> CustomCell(repo.client.customEmojiUrl(e.id), e.name) { onEmoji(e.name) } }
            items(results, key = { "r" + it.unicode }) { e -> ToneCell(e, tone, onEmoji) }
            return@LazyVerticalGrid
        }
        header("Recent")
        items(recents, key = { "recent:$it" }) { name ->
            val uni = EmojiStore.unicode(name)
            val custom = customs[name]
            when {
                uni != null -> EmojiCell(uni) { onEmoji(name) }
                custom != null -> CustomCell(repo.client.customEmojiUrl(custom.id), name) { onEmoji(name) }
                else -> Box(Modifier.size(46.dp))
            }
        }
        if (customs.isNotEmpty()) {
            header("Custom · ${repo.siteName}")
            items(customResults, key = { "custom:" + it.id }) { e -> CustomCell(repo.client.customEmojiUrl(e.id), e.name) { onEmoji(e.name) } }
        }
        EmojiStore.categories.forEach { (key, label) ->
            header(label)
            items(EmojiStore.pickable.filter { it.category == key }, key = { "e:" + it.unicode + it.name }) { e -> ToneCell(e, tone, onEmoji) }
        }
    }
    @Suppress("UNUSED_EXPRESSION") c
}

/**
 * The server's custom emoji, floating just above the composer whether it is empty or not (the
 * keyboard already has the standard ones). Each one picked shows in the box itself; the popup stays
 * open for picking several. It has no search: typing `:` and a few letters in the box finds one.
 */
@Composable
fun CustomEmojiPopup(
    onEmoji: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    maxHeight: androidx.compose.ui.unit.Dp = 440.dp,
) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val customs by repo.customEmojis.collectAsState()
    val list = remember(customs) { customs.values.sortedBy { it.name } }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).heightIn(max = maxHeight)
            .shadow(16.dp, Matty.CardShape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(Matty.CardShape).background(c.card)
            // Floats over the conversation: touches on the card stay on the card.
            .pointerInput(Unit) {},
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${repo.siteName} emoji", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                color = c.textSecondary, modifier = Modifier.weight(1f))
            Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Close, "Close emoji", tint = c.icon, modifier = Modifier.size(20.dp))
            }
        }
        if (list.isEmpty()) {
            Text("${repo.siteName} has no custom emoji yet.",
                color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(20.dp))
        } else {
            // Shrinks first when room is short, so the header stays readable.
            LazyVerticalGrid(GridCells.Adaptive(50.dp), contentPadding = PaddingValues(8.dp), modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).weight(1f, fill = false)) {
                items(list, key = { "co:" + it.id }) { e -> CustomCell(repo.client.customEmojiUrl(e.id), e.name) { onEmoji(e.name) } }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.header(text: String) {
    item(span = { GridItemSpan(maxLineSpan) }, key = "h:$text") {
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            color = Matty.colors.textSecondary, modifier = Modifier.padding(start = 6.dp, top = 12.dp, bottom = 4.dp))
    }
}

/** A standard emoji in the chosen skin tone, where it comes in one. */
@Composable
private fun ToneCell(e: ceo.villa.matty.data.emoji.EmojiEntry, tone: ceo.villa.matty.data.emoji.SkinTone, onEmoji: (String) -> Unit) {
    val name = remember(e, tone) { tone.of(e.name) }
    EmojiCell(EmojiStore.unicode(name) ?: e.unicode) { onEmoji(name) }
}

@Composable
private fun EmojiCell(unicode: String, onClick: () -> Unit) {
    Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(unicode, fontSize = 28.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun CustomCell(url: String, name: String? = null, onClick: () -> Unit) {
    Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        AsyncImage(model = url, contentDescription = name?.let { ":$it:" }, modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun ColumnScope.GifTab(
    feed: GifFeed,
    text: String,
    onText: (String) -> Unit,
    /** A grid per search, so a new list never starts from another list's scroll. */
    grids: HashMap<String, LazyStaggeredGridState>,
    onGif: (GiphyGif) -> Unit,
    /** The sheet, when the search is to have the keyboard as soon as it's fully up. */
    typeOnceUp: SheetState? = null,
) {
    val c = Matty.colors
    val view by feed.view.collectAsState()
    LaunchedEffect(Unit) { feed.open(text) }
    val list = view.gifs
    val state = grids.getOrPut(view.query) { LazyStaggeredGridState() }
    // From the grid that shows this list, never another one.
    val nearEnd by remember(state, list) {
        derivedStateOf { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { list != null && it > list.size - 8 } == true }
    }
    LaunchedEffect(nearEnd, list?.size, view.query) { if (nearEnd) feed.more() }
    val gifScroll = ceo.villa.matty.ui.components.rememberSheetScrolling { state.canScrollForward || state.canScrollBackward }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    if (typeOnceUp != null) LaunchedEffect(Unit) {
        // Not while the sheet slides in: arriving then, the keyboard would shove it about mid-way.
        snapshotFlow { typeOnceUp.currentValue }.first { it == SheetValue.Expanded }
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    val searchNow: () -> Unit = { feed.search(text); keyboard?.hide() }
    SearchField(text, "Search Giphy", focus = focus, onSearch = searchNow) { onText(it); feed.type(it) }
    Spacer(Modifier.height(8.dp))
    when {
        list == null -> CenteredLoading()
        list.isEmpty() -> Column(Modifier.padding(24.dp)) {
            Text(view.error ?: if (view.query.isEmpty()) "No GIFs." else "No GIFs for “${view.query}”.",
                color = c.textSecondary, style = MaterialTheme.typography.bodyMedium)
            if (view.failed && !view.limited) {
                Spacer(Modifier.height(12.dp))
                PillButton("Try again", onClick = searchNow)
            }
        }
        else -> {
            LazyVerticalStaggeredGrid(
                StaggeredGridCells.Fixed(2), state = state, contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalItemSpacing = 8.dp,
                // Bounces at either end straight away, not after the sheet has had the fling.
                modifier = Modifier.weight(1f).nestedScroll(gifScroll.connection), overscrollEffect = gifScroll.overscroll,
            ) {
                items(list, key = { it.id }) { g ->
                    val w = g.preview.width.toFloatOrNull() ?: 1f
                    val h = g.preview.height.toFloatOrNull() ?: 1f
                    AsyncImage(
                        model = g.preview.address, contentDescription = g.title, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio((w / h).coerceIn(0.5f, 2.5f)).clip(RoundedCornerShape(14.dp))
                            .background(c.pill).clickable { onGif(g) },
                    )
                }
            }
            view.error?.let {
                Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp))
            }
        }
    }
    Text("Powered by GIPHY", style = MaterialTheme.typography.labelSmall, color = c.textTertiary,
        modifier = Modifier.fillMaxWidth().padding(4.dp), textAlign = TextAlign.Center)
    @Suppress("UNUSED_EXPRESSION") CircleShape
}
