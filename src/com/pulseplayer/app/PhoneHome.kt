package com.pulseplayer.app

import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.animation.animateColorAsState
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Velocity
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.scaleOut
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class HomeData(recent: List<ResumeEntry>, val volumes: List<Volume>, everything: List<VideoItem>) {
    /** Folders that can be shown or hidden, also the hidden ones. */
    val allFolders = (everything.map { it.path.substringBeforeLast('/') } + Prefs.hiddenFolders).distinct()
    val videos = everything.filter { !Prefs.isHidden(it.path) }
    val recent = recent.filter { !Prefs.isHidden(it.path) }
    /** Folder path to its videos, in the order of the newest video. */
    val folders = videos.groupBy { it.path.substringBeforeLast('/') }.toList()
    val series = Library.series(videos)
    private val inSeries = series.flatMap { s -> s.episodes.map { it.path } }.toSet()
    val movies = videos.filter { (it.duration > 50 * 60_000 || (it.duration == 0L && it.size > 700_000_000)) && it.name.episode == null && it.path !in inSeries }
    val byPath = videos.associateBy { it.path }
}

@Composable
fun rememberHomeData(refresh: Int): HomeData? {
    val ctx = LocalContext.current
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val data = produceState<HomeData?>(null, refresh, Prefs.hiddenFolders, Resume.edits) { value = withContext(Dispatchers.IO) { HomeData(Resume.recent(), Library.volumes(ctx), Library.videos(ctx)) } }.value
    // Missing lengths are read in the background, newest video first
    val missing = data?.videos?.count { it.height == 0 } ?: 0
    LaunchedEffect(missing > 0, data?.videos?.size) { if (missing > 0) data?.let { Facts.fill(it.videos) { life.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) } } }
    return data
}

/** The two kinds of posters on the Watch page; each also has a page with all of them. */
private enum class Shelf(val label: String) { SERIES("Series"), MOVIES("Movies") }
private enum class Tab(val label: String, val icon: Int) { WATCH("Watch", R.drawable.ic_play_circle), FOLDERS("Folders", R.drawable.ic_folder), SETTINGS("Settings", R.drawable.ic_tune) }

private data class PageSpot(val tab: Tab, val open: Any?, val style: Int, val steps: Int, val ready: Boolean) { val depth get() = tab.ordinal * 100 + steps + style }

@Composable
fun PhoneHome(refresh: Int) {
    val data = rememberHomeData(refresh)
    var tab by remember { mutableStateOf(Tab.WATCH) }
    val path = remember { mutableStateListOf<Any>() } // open folders (File) and shows (title)
    var style by remember { mutableStateOf(0) } // settings: 1 = subtitle style, 2 = folders, 3 = player buttons
    BackHandler(tab != Tab.WATCH || path.isNotEmpty()) {
        when { tab == Tab.SETTINGS && style > 0 -> style = 0; tab != Tab.SETTINGS && path.isNotEmpty() -> path.removeAt(path.lastIndex); else -> tab = Tab.WATCH }
    }
    LaunchedEffect(refresh) { Update.check(force = false) }
    // Updates: checked on every return to the app; a new version opens the popup once, the pill in the bar stays as a reminder
    val updateScope = rememberCoroutineScope()
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(life) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) updateScope.launch { Update.check(force = false) } }
        life.lifecycle.addObserver(o); onDispose { life.lifecycle.removeObserver(o) }
    }
    LaunchedEffect(Update.available) { val u = Update.available ?: return@LaunchedEffect; if (Prefs.updateAsked != u.name) { Prefs.updateAsked = u.name; UpdateAsk.open = true } }
    if (UpdateAsk.open) UpdateSheet { UpdateAsk.open = false }
    val places = rememberSaveableStateHolder() // each page keeps its scroll position
    val page = rememberGraphicsLayer()
    val ink = Ink
    val frost = remember(page, ink) { PageFrost(page, ink) }
    // Read only inside HeldVideo: opening the menu must not draw the whole home screen again
    val held = remember { mutableStateOf<VideoItem?>(null) }
    val hold = remember { { v: VideoItem -> held.value = v } }
    HeldVideo(held, data)
    SeriesHold.s?.let { s -> SeriesMenu(s) { SeriesHold.s = null } }
    CompositionLocalProvider(LocalFrost provides frost, LocalHold provides hold) {
        Box(Modifier.fillMaxSize().background(Ink)) {
            Box(Modifier.fillMaxSize().behindGlass(page).background(Ink)) {
                AnimatedContent(PageSpot(tab, path.lastOrNull(), style, path.size, data != null), transitionSpec = Motion.pages { targetState.depth >= initialState.depth }, label = "page") { at ->
                    val t = at.tab; val folder = at.open; val s = at.style
                    places.SaveableStateProvider("$at") { when {
                        data == null || !at.ready -> Box(Modifier.fillMaxSize())
                        t != Tab.SETTINGS && folder is File -> PhoneFolder(folder, data, refresh, { path.removeAt(path.lastIndex) }) { path.add(it) }
                        t != Tab.SETTINGS && folder is String -> ShowPage(data.series.firstOrNull { it.id == folder }, refresh) { path.removeAt(path.lastIndex) }
                        t != Tab.SETTINGS && folder is Shelf -> ShelfPage(folder, data, { path.removeAt(path.lastIndex) }) { path.add(it.id) }
                        t == Tab.WATCH -> Watch(data, refresh, { path.add(it) }) { path.add(it.id) }
                        t == Tab.FOLDERS -> Folders(data) { path.add(it) }
                        s == 1 -> StylePage { style = 0 }
                        s == 2 -> HiddenPage(data) { style = 0 }
                        s == 3 -> ButtonsPage { style = 0 }
                        else -> PhoneSettings(data, { style = 1 }, { style = 2 }, { style = 3 })
                    } }
                }
            }
            SoftEdge(page, top = true)
            SoftEdge(page, top = false, Modifier.align(Alignment.BottomCenter))
            // The navigation bar of the Pulse apps: 64dp floating pill, 56 x 32 indicator, label below
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = barGap()).width(288.dp).height(64.dp)
                    .pane(CircleShape).dragTabs(Tab.entries.size, tab.ordinal) { path.clear(); style = 0; tab = Tab.entries[it] }.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically
            ) { Tab.entries.forEach { t -> NavItem(t, t == tab, Modifier.weight(1f)) { path.clear(); style = 0; tab = t } } }
        }
    }
}

/** Clear of the gesture pill on every phone. Its area differs a lot, and some phones report hardly any. */
@Composable
private fun barGap(): androidx.compose.ui.unit.Dp = maxOf(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 6.dp, 22.dp)

/**
 * Sliding a finger along the bar chooses the tab under it as it goes, with a small tick at each (the user wanted the bar draggable).
 * Taps still go to the tabs themselves.
 */
@Composable
private fun Modifier.dragTabs(count: Int, selected: Int, choose: (Int) -> Unit): Modifier {
    val now by rememberUpdatedState(selected); val pick by rememberUpdatedState(choose)
    val touch = androidx.compose.ui.platform.LocalHapticFeedback.current
    return pointerInput(count) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var moving = false
            while (true) {
                val ev = awaitPointerEvent()
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                if (!moving && abs(c.position.x - down.position.x) > viewConfiguration.touchSlop) moving = true
                if (moving) {
                    c.consume()
                    val i = (c.position.x / size.width * count).toInt().coerceIn(0, count - 1)
                    if (i != now) { pick(i); touch.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick) }
                }
            }
        }
    }
}

@Composable
private fun NavItem(t: Tab, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.9f else 1f, Motion.quick(), label = "press")
    val spread by animateFloatAsState(if (on) 1f else 0.35f, if (on) Motion.quick() else snap(), label = "pill")
    val shade by animateFloatAsState(if (on) 1f else 0f, Motion.fade(), label = "shade")
    val bounce by animateFloatAsState(if (on) 1.08f else 1f, Motion.quick(), label = "icon")
    val c = palette
    val ink by animateColorAsState(if (on) c.onContainer else c.quiet, Motion.fade(), label = "ink")
    Column(
        modifier.fillMaxHeight().graphicsLayer { scaleX = press; scaleY = press }.selectable(on, source, null, role = Role.Tab, onClick = onClick),
        Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(56.dp, 32.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().graphicsLayer { scaleX = spread; alpha = shade }.background(c.container, CircleShape))
            Icon(painterResource(t.icon), null, Modifier.size(24.dp).graphicsLayer { scaleX = bounce; scaleY = bounce }, tint = ink)
        }
        Text(t.label, color = ink, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
/** [narrow]: pages of settings stay in the middle of a tablet instead of running from edge to edge. */
private fun Page(narrow: Boolean = false, content: LazyListScope.() -> Unit) {
    val side = if (narrow) ((androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp - 640.dp) / 2).coerceAtLeast(0.dp) else 0.dp
    LazyColumn(Modifier.fillMaxSize(), contentPadding = WindowInsets.systemBars.add(WindowInsets(side, 8.dp, side, 96.dp)).asPaddingValues(), content = content)
}
/** How many phones fit side by side: 1 on a phone, 2 or 3 on a tablet. Lists and grids get that many times their columns. */
@Composable private fun breadth() = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / 400).coerceIn(1, 4)

@Composable private fun Title(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = Paper, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.2).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
@Composable private fun Section(text: String) = Text(text, Modifier.padding(20.dp, 24.dp, 20.dp, 8.dp), color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)

// ---------------------------------------------------------------- touch feedback and opening

/** The player grows out of the picture that was tapped. */
@Composable
private fun rememberOpener(path: String): Pair<Modifier, () -> Unit> {
    val ctx = LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val rect = remember { android.graphics.Rect() }
    val spot = Modifier.onGloballyPositioned { c -> val b = c.boundsInRoot(); rect.set(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()) }
    return spot to { PlayerActivity.open(ctx, path, view, rect) }
}

@Composable
private fun Progress(path: String, refresh: Int, modifier: Modifier) {
    val r = remember(path, refresh) { Resume.get(path) } ?: return
    Box(modifier.fillMaxWidth().padding(8.dp).height(4.dp).clip(CircleShape).background(Color(0x80000000))) { Box(Modifier.fillMaxWidth(filled(r.pos.toFloat() / r.dur.coerceAtLeast(1))).fillMaxHeight().background(Glow)) }
}

@Composable private fun Tag(text: String, modifier: Modifier = Modifier, strong: Boolean = false) =
    Text(text, modifier.clip(CircleShape).background(if (strong) Glow else Color(0xB3000000)).padding(8.dp, 2.dp), color = if (strong) OnGlow else Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)

// ---------------------------------------------------------------- watch

@Composable
private fun Watch(d: HomeData, refresh: Int, all: (Shelf) -> Unit, show: (Series) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) PlayerActivity.open(ctx, uri.toString()) }
    // Back closes the search first instead of leaving the app
    BackHandler(searching) { searching = false; words = "" }
    val found = remember(d, words, Prefs.sortBy, Prefs.sortDown) {
        Library.sort(if (words.isBlank()) d.videos else d.videos.filter { it.title.contains(words.trim(), true) || it.folder.contains(words.trim(), true) })
    }
    if (link) LinkDialog { link = false }
    if (sorting) SortDialog { sorting = false }
    if (stats) StatsDialog { stats = false }
    val quiet = words.isBlank() && !searching
    // With series or films above it, the long list of every video is folded away until it is wanted
    val folds = quiet && (d.series.isNotEmpty() || d.movies.isNotEmpty())
    val open = !folds || AllVideos.open
    // An empty search shows nothing yet: only what matches the words is listed
    val waiting = searching && words.isBlank()
    val seriesCols = shelfColumns(Shelf.SERIES)
    val movieCols = shelfColumns(Shelf.MOVIES)
    val broad = breadth()
    Page {
        item {
            Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp, 8.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
                val swapIn = Motion.popIn(0.85f); val swapOut = Motion.popOut(0.9f)
                AnimatedContent(searching, Modifier.weight(1f), { swapIn togetherWith swapOut }, label = "search") { on -> if (on) {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocusSafely() }
                    Field(words, "Search your videos", Modifier.fillMaxWidth().focusRequester(focus)) { words = it }
                } else Brand(42.dp, 27.sp, Modifier.fillMaxWidth()) }
                // A new version: one small pill in the bar, as on the TV; while it downloads, an Expressive wave fills round
                // The bar makes room smoothly while it grows in (the buttons beside it jumped aside before), and closes up as it leaves
                androidx.compose.animation.AnimatedVisibility(Update.available != null && !searching,
                    enter = androidx.compose.animation.expandHorizontally(Motion.normal(), Alignment.Start) + Motion.popIn(0.6f),
                    exit = androidx.compose.animation.shrinkHorizontally(Motion.quick(), Alignment.Start) + Motion.popOut()) { UpdatePill { UpdateAsk.open = true } }
                RoundIcon(if (searching) R.drawable.ic_close else R.drawable.ic_search, if (searching) "Close search" else "Search") { searching = !searching; words = "" }
                Box {
                    RoundIcon(R.drawable.ic_more_vert, "More") { menu = true }
                    DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(22.dp), containerColor = RaisedMore) {
                        MenuLine("Open link", R.drawable.ic_link) { menu = false; link = true }
                        MenuLine("Open a file", R.drawable.ic_folder_open) { menu = false; runCatching { pick.launch(arrayOf("video/*")) } }
                        if (Prefs.statsOn) MenuLine("Statistics", R.drawable.ic_insights) { menu = false; stats = true }
                    }
                }
            }
        }
        if (quiet && d.recent.isNotEmpty()) item(key = "continue") {
            // Clear all: the cards slide away and fade, then everything below glides up into the space
            val gone by animateFloatAsState(if (Resume.clearing) 1f else 0f, Motion.normal(), label = "clear")
            Box(Modifier.animateItem(fadeInSpec = null, placementSpec = Motion.normal(), fadeOutSpec = null).arrive().graphicsLayer { alpha = 1f - gone; translationX = -gone * size.width * 0.35f; val s = 1f - gone * 0.06f; scaleX = s; scaleY = s }) { Continue(d.recent.take(8), d.byPath) }
        }
        if (quiet && d.series.isNotEmpty()) {
            item(key = "seriesHead") { ShelfHeader(Shelf.SERIES, d.series.size) { all(Shelf.SERIES) } }
            if (Prefs.seriesRows == 0) item { Swipe { itemsIndexed(d.series, key = { _, s -> s.id }) { i, s -> PosterSeries(s, Modifier.width(if (Prefs.seriesWide) 220.dp else 132.dp).arrive(i + 1), show) } } }
            else if (Prefs.seriesList) itemsIndexed(d.series.take(if (Prefs.seriesRows >= 9) d.series.size else Prefs.seriesRows), key = { _, s -> "ls" + s.id }) { i, s -> Box(Modifier.animateItem(placementSpec = Motion.normal()).arrive(i + 1)) { LineSeries(s, show) } }
            else posters("s", d.series, { it.id }, seriesCols, Prefs.seriesRows) { s, m -> PosterSeries(s, m, show) }
        }
        if (quiet && d.movies.isNotEmpty()) {
            item(key = "moviesHead") { ShelfHeader(Shelf.MOVIES, d.movies.size) { all(Shelf.MOVIES) } }
            if (Prefs.movieRows == 0) item { Swipe { itemsIndexed(d.movies, key = { _, v -> v.path }) { i, v -> PosterVideo(v, Modifier.width(if (Prefs.moviesWide) 220.dp else 132.dp).arrive(i + 2)) } } }
            else if (Prefs.moviesList) itemsIndexed(d.movies.take(if (Prefs.movieRows >= 9) d.movies.size else Prefs.movieRows), key = { _, v -> "lm" + v.path }) { i, v -> Box(Modifier.animateItem(placementSpec = Motion.normal()).arrive(i + 2)) { LineVideo(v) } }
            else posters("m", d.movies, { it.path }, movieCols, Prefs.movieRows) { v, m -> PosterVideo(v, m) }
        }
        if (!waiting) item {
            Row(Modifier.fillMaxWidth().padding(8.dp, 18.dp, 8.dp, 4.dp).heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!folds) Text(if (words.isNotBlank()) "${found.size} found" else "All videos", Modifier.weight(1f).padding(start = 12.dp), color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                else {
                    val turn by animateFloatAsState(if (open) 90f else 0f, Motion.quick(), label = "fold")
                    HeaderName("All videos", d.videos.size, turn, if (open) "Hide all videos" else "Show all videos") { AllVideos.open = !AllVideos.open }
                    Spacer(Modifier.weight(1f))
                }
                if (open) { ViewButton(Prefs.view) { Prefs.view = it }; RoundIcon(R.drawable.ic_sort, "Sort and view") { sorting = true } }
            }
        }
        if (open && !waiting && found.isEmpty()) item { Text(if (words.isBlank()) "No videos on this device yet." else "No video matches “$words”.", Modifier.padding(horizontal = 20.dp), color = Quiet, fontSize = 15.sp) }
        if (open && !waiting) videos(found, refresh, broad)
    }
}

private fun gridGap(columns: Int) = when (columns) { 2 -> 14.dp; 3 -> 10.dp; else -> 7.dp }
private fun gridSide(columns: Int) = if (columns == 2) 20.dp else 16.dp

/** The app's list of videos: rows, two in a line, or large cards. The keys differ, so the view change is animated. */
private fun LazyListScope.videos(list: List<VideoItem>, refresh: Int, broad: Int, folder: Boolean = true) {
    val small = Prefs.columns > 2
    val n = if (Prefs.view == 1) Prefs.columns * broad else broad
    items(list.chunked(n), key = { "${Prefs.view}-$n" + it.first().path }) { line ->
        val gap = if (Prefs.view == 1) gridGap(Prefs.columns) else if (Prefs.view == 2) 20.dp else 0.dp
        val side = when (Prefs.view) { 1 -> gridSide(Prefs.columns); 2 -> 20.dp; else -> 0.dp }
        Row(Modifier.animateItem(placementSpec = Motion.normal()).padding(side, gap / 2), Arrangement.spacedBy(gap)) {
            line.forEach { v -> when (Prefs.view) {
                1 -> Tile(v, refresh, Modifier.weight(1f), small = small)
                2 -> Tile(v, refresh, Modifier.weight(1f), large = true, folder)
                else -> Box(Modifier.weight(1f)) { VideoRow(v, refresh, folder) }
            } }
            repeat(n - line.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Continue(recent: List<ResumeEntry>, byPath: Map<String, VideoItem>) {
    val state = rememberPagerState { recent.size }
    var clearing by remember { mutableStateOf(false) }
    if (clearing) ClearRecentDialog { clearing = false }
    // Pulling past either end stretches the row like rubber and it springs back; a firm pull brings out "Clear all" on that side
    val scope = rememberCoroutineScope()
    val pull = remember(scope) { PullEffect(scope) }
    val far = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }
    LaunchedEffect(pull.offset) { if (pull.offset <= -far) pull.shown = 1 else if (pull.offset >= far) pull.shown = -1 }
    LaunchedEffect(state.currentPage) { if (state.currentPage != 0 && state.currentPage != recent.lastIndex) pull.shown = 0 }
    // A film just watched comes first: glide back to the start to show it (the pager kept the old first card in view, so the new one
    // was hidden on the left)
    val first = recent.firstOrNull()?.path
    LaunchedEffect(first) { if (state.currentPage != 0) state.animateScrollToPage(0) }
    Box {
    val hold = LocalHold.current
    val broad = breadth()
    // On a tablet several cards stand side by side instead of one that fills the screen
    val card = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 40).coerceAtMost(420).dp
    // Like the TV: the pill comes in at the edge and the cards spring aside to make room for it
    val room = with(androidx.compose.ui.platform.LocalDensity.current) { 132.dp.toPx() }
    val push by animateFloatAsState(when (pull.shown) { 1 -> -room; -1 -> room; else -> 0f }, androidx.compose.animation.core.spring(0.62f, 420f), label = "push")
    HorizontalPager(state, Modifier.graphicsLayer { translationX = pull.offset + push }, overscrollEffect = pull, contentPadding = PaddingValues(horizontal = 20.dp), pageSize = androidx.compose.foundation.pager.PageSize.Fixed(card), pageSpacing = 12.dp, key = { recent.getOrNull(it)?.path ?: it }) { i ->
        val r = recent.getOrNull(i) ?: return@HorizontalPager
        val (spot, open) = rememberOpener(r.path)
        val name = remember(r.title) { VideoName.parse(r.title) }
        val away = if (broad > 1) 0f else kotlin.math.abs(state.currentPage - i + state.currentPageOffsetFraction).coerceIn(0f, 1f)
        Column(Modifier.graphicsLayer { scaleY = 1f - away * 0.06f; alpha = 1f - away * 0.45f }.press(RoundedCornerShape(30.dp), trim = false, onHold = { hold(byPath[r.path] ?: VideoItem(r.path, name.text, r.dur, File(r.path).length(), 0, name = name)) }, onClick = open)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 10).then(spot).clip(RoundedCornerShape(30.dp))) {
                Thumb(r.path, Modifier.fillMaxSize())
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(14.dp).height(5.dp).clip(CircleShape).background(Color(0x99000000))) { Box(Modifier.fillMaxWidth(filled(r.pos.toFloat() / r.dur.coerceAtLeast(1))).fillMaxHeight().background(Glow)) }
            }
            Row(Modifier.padding(4.dp, 14.dp, 0.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(name.title, color = Paper, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(episodeText(name), "${longTime(r.dur - r.pos)} left").joinToString("  ·  "), Modifier.padding(top = 2.dp), color = Quiet, fontSize = 14.sp)
                }
                Row(Modifier.clip(CircleShape).background(Fill).padding(14.dp, 10.dp, 18.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_play_arrow), null, Modifier.size(22.dp), tint = OnFill)
                    Text("Resume", Modifier.padding(start = 4.dp), color = OnFill, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    // At the edge the cards made room at, beside the picture (not over it); a tap asks before clearing
    var side by remember { mutableIntStateOf(1) }
    if (pull.shown != 0) side = pull.shown
    Box(Modifier.fillMaxWidth().height(card * 10f / 16f)) {
    androidx.compose.animation.AnimatedVisibility(pull.shown != 0, Modifier.align(if (side > 0) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 14.dp),
        enter = slideInHorizontally(androidx.compose.animation.core.spring(0.62f, 420f)) { if (side > 0) it else -it } + fadeIn(),
        exit = slideOutHorizontally(Motion.quick()) { if (side > 0) it else -it } + fadeOut(Motion.quickFade())) {
        Row(Modifier.press(CircleShape, "Clear all") { clearing = true }.background(Raised.copy(alpha = 0.92f), CircleShape).border(1.dp, Paper.copy(alpha = 0.12f), CircleShape).padding(16.dp, 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(18.dp), tint = Paper)
            Text("Clear all", Modifier.padding(start = 8.dp), color = Paper, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    }
    }
}

/**
 * Rubber at the ends of a row: the part of a drag that cannot scroll moves the row by less and less,
 * and on letting go it springs back. [shown]: 1 = Clear all at the end, -1 = at the start.
 */
private class PullEffect(private val scope: kotlinx.coroutines.CoroutineScope) : androidx.compose.foundation.OverscrollEffect {
    var offset by mutableFloatStateOf(0f); private set
    var shown by mutableIntStateOf(0)
    private var back: kotlinx.coroutines.Job? = null
    override fun applyToScroll(delta: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
        back?.cancel()
        // Dragging back the other way folds the pill away again (and the cards spring back)
        if (shown != 0 && source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput && kotlin.math.sign(delta.x) == shown.toFloat()) shown = 0
        // Pulled out already and moving back: first undo the pull
        if (offset != 0f && kotlin.math.sign(delta.x) != kotlin.math.sign(offset)) {
            val take = if (kotlin.math.abs(delta.x) >= kotlin.math.abs(offset)) -offset else delta.x
            offset += take
            return Offset(take, 0f) + performScroll(Offset(delta.x - take, delta.y))
        }
        val used = performScroll(delta)
        val rest = delta.x - used.x
        if (rest == 0f || source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return used
        offset += rest * (0.5f / (1f + kotlin.math.abs(offset) / 300f)) // the further, the stiffer
        return Offset(delta.x, used.y)
    }
    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        performFling(velocity)
        relax()
    }
    private fun relax() {
        if (offset == 0f) return
        back = scope.launch { androidx.compose.animation.core.Animatable(offset).animateTo(0f, androidx.compose.animation.core.spring(0.55f, 380f)) { offset = value } }
    }
    override val isInProgress get() = offset != 0f
}

/** One short question; the places in the videos stay, only the list is emptied. Also used on TVs. */
@Composable
internal fun ClearRecentDialog(cleared: () -> Unit = {}, close: () -> Unit) = Sheet("Clear Continue watching?", close) { leave ->
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusSafely() }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
        Box(Modifier.focusRequester(focus)) { Chip("Cancel", false) { leave() } }
        Chip("Clear", true) { cleared(); Resume.clearAll(); leave() }
    }
}

/** The name of a part of the page, how many there are, and an arrow: everything in one touch area. */
@Composable
private fun HeaderName(name: String, count: Int, turn: Float, say: String, onClick: () -> Unit) = Row(Modifier.press(CircleShape, say, onClick = onClick).padding(12.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("$count", Modifier.padding(start = 9.dp), color = Quiet, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.padding(start = 3.dp).size(22.dp).graphicsLayer { rotationZ = turn }, tint = Quiet)
}

/** A tap on the name opens the page with all of them; the small icon chooses how many are shown here. */
@Composable
private fun ShelfHeader(kind: Shelf, count: Int, all: () -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val series = kind == Shelf.SERIES
    val rows = if (series) Prefs.seriesRows else Prefs.movieRows
    val wide = if (series) Prefs.seriesWide else Prefs.moviesWide
    val list = if (series) Prefs.seriesList else Prefs.moviesList
    fun setRows(n: Int) { if (series) Prefs.seriesRows = n else Prefs.movieRows = n }
    fun setCols(n: Int) { if (series) Prefs.seriesCols = n else Prefs.movieCols = n }
    fun setWide(w: Boolean) { if (series) Prefs.seriesWide = w else Prefs.moviesWide = w; setCols(0) } // the other shape starts with as many as fit
    if (choosing) Sheet(kind.label, { choosing = false }) { leave ->
        // In order: how they are laid out, then (for a grid) how many side by side and how many rows, the shape, what is on the pictures
        @Composable fun Part(name: String, chips: @Composable () -> Unit) {
            Text(name, Modifier.padding(top = 10.dp, bottom = 2.dp), color = Quiet, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { chips() }
        }
        fun setList(l: Boolean) { if (series) Prefs.seriesList = l else Prefs.moviesList = l }
        Part("Layout") {
            Chip("Swipe sideways", rows == 0) { setRows(0) }
            Chip("Grid", rows != 0 && !list) { setList(false); if (rows == 0) setRows(2) }
            Chip("List", rows != 0 && list) { setList(true); if (rows == 0) setRows(3) }
        }
        val show = Motion.normal<androidx.compose.ui.unit.IntSize>()
        // − and +: a phone takes at most 3 posters side by side (4 looked squeezed), a tablet as many as fit; rows go 1 to 5, then All
        AnimatedVisibility(rows != 0 && !list, enter = expandVertically(show) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.quickFade())) {
            val now = shelfColumns(kind)
            // An empty place as wide as All at its end, so its − and + stand right above those of Rows
            Stepper("Columns", "$now", now > 1, now < mostColumns(wide), { setCols(now - 1) }, { setCols(now + 1) }) {
                Box(Modifier.padding(start = 10.dp).alpha(0f).clearAndSetSemantics { }) { Chip("All", false) { } }
            }
        }
        AnimatedVisibility(rows != 0, enter = expandVertically(show) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.quickFade())) {
            // 1 to 5 with − and +, and All as its own button beside them (while All is on, the number is dimmed and − or + leave it)
            val all = rows >= 9
            Stepper("Rows", if (all) "5" else "$rows", all || rows > 1, all || rows < 5, { setRows(if (all) 4 else rows - 1) }, { setRows(if (all) 5 else rows + 1) }, dim = all) {
                Box(Modifier.padding(start = 10.dp)) { Chip("All", all) { setRows(if (all) 5 else 9) } }
            }
        }
        // The shape of the pictures: tall posters, or wide like Continue watching (a list always has small posters)
        AnimatedVisibility(!(rows != 0 && list), enter = expandVertically(show) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.quickFade())) {
            Column { Part("Picture") { Chip("Posters", !wide) { setWide(false) }; Chip("Wide", wide) { setWide(true) } } }
        }
        // What the pictures show: each can be turned off
        val pref = if (series) Prefs.seriesBadges else Prefs.moviesBadges
        fun flip(b: String) { val now = pref.split(",").filter { it.isNotEmpty() }.toMutableSet(); if (!now.add(b)) now.remove(b); val v = listOf("rating", "quality", "size", "watched").filter { it in now }.joinToString(","); if (series) Prefs.seriesBadges = v else Prefs.moviesBadges = v }
        Part("On the picture") { listOf("quality" to "Quality", "rating" to "Rating", "size" to "Size", "watched" to "Watched").forEach { (k, label) -> Chip(label, k in pref.split(",")) { flip(k) } } }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.End) { Chip("Done", true) { leave() } }
    }
    Row(Modifier.fillMaxWidth().padding(8.dp, 18.dp, 8.dp, 2.dp), verticalAlignment = Alignment.CenterVertically) {
        HeaderName(kind.label, count, 0f, "Show all " + kind.label.lowercase(), all)
        Spacer(Modifier.weight(1f))
        // The same plain white icon as the view and sort buttons of All videos; its picture is the layout it has now
        RoundIcon(when { rows == 0 -> R.drawable.ic_view_agenda; list -> R.drawable.ic_view_list; else -> R.drawable.ic_grid_view }, "Layout of " + kind.label.lowercase()) { choosing = true }
    }
}

/** Posters side by side in a shelf's grid: the user's choice, else as many as fit. */
@Composable private fun shelfColumns(kind: Shelf): Int {
    val chosen = if (kind == Shelf.SERIES) Prefs.seriesCols else Prefs.movieCols
    val wide = if (kind == Shelf.SERIES) Prefs.seriesWide else Prefs.moviesWide
    return if (chosen > 0) chosen.coerceAtMost(mostColumns(wide)) else if (wide) wideColumns() else posterColumns()
}
/** The most side by side: 3 posters on a phone, more on a tablet. */
@Composable private fun mostColumns(wide: Boolean) = if (wide) wideColumns() else posterColumns()

/** A name, then − value +. */
@Composable private fun Stepper(name: String, value: String, less: Boolean, more: Boolean, down: () -> Unit, up: () -> Unit, dim: Boolean = false, after: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), color = Quiet, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Box(Modifier.alpha(if (less) 1f else 0.35f)) { StepButton(R.drawable.ic_remove, "Fewer " + name.lowercase()) { if (less) down() } }
        Box(Modifier.widthIn(min = 52.dp).alpha(if (dim) 0.35f else 1f), contentAlignment = Alignment.Center) { Rolling(value, value.toFloatOrNull() ?: 99f, Paper, 17.sp) }
        Box(Modifier.alpha(if (more) 1f else 0.35f)) { StepButton(R.drawable.ic_add, "More " + name.lowercase()) { if (more) up() } }
        after()
    }

/** A shelf as a list: small poster, name, facts and how much is watched. */
@Composable
private fun ShelfLine(picture: String, art: ImageBitmap?, title: String, detail: String, rating: String?, share: Float, new: Boolean, spot: Modifier, onHold: () -> Unit, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().press(RoundedCornerShape(20.dp), onHold = onHold, onClick = onClick).padding(20.dp, 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(64.dp).aspectRatio(0.72f).then(spot).clip(RoundedCornerShape(14.dp))) {
            if (art != null) androidx.compose.foundation.Image(art, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else Thumb(picture, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, color = Paper, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, Modifier.padding(top = 3.dp), color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (rating != null) { Icon(painterResource(R.drawable.ic_star), null, Modifier.size(14.dp), tint = StarGold); Text(rating, Modifier.padding(start = 3.dp, end = 10.dp), color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                if (new) Text("New", color = AccentText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                else if (share > 0.005f) Text("${(share * 100).toInt().coerceIn(1, 100)}% watched", color = Quiet, fontSize = 13.sp)
            }
        }
    }

@Composable private fun LineSeries(s: Series, show: (Series) -> Unit) {
    val film = rememberFilm(s.title, s.year, true)
    ShelfLine(s.next.path, rememberPoster(s.title, s.year, true), s.title, listOfNotNull(s.count, qualityText(s.episodes.maxOf { it.height }), sizeText(s.episodes.sumOf { it.size })).joinToString("  ·  "),
        film?.rating?.takeIf { it.isNotEmpty() }, seriesShare(s), s.episodes.any { it.isNew }, Modifier, { SeriesHold.s = s }) { show(s) }
}
@Composable private fun LineVideo(v: VideoItem) {
    val (spot, open) = rememberOpener(v.path)
    val hold = LocalHold.current
    val film = rememberFilm(v.name.title, v.name.year, false, known = true)
    ShelfLine(v.path, rememberPoster(v.name.title, v.name.year, false, known = true), v.name.title, listOfNotNull(v.name.year?.toString(), longTime(v.duration), qualityText(v.height), if (v.size > 0) sizeText(v.size) else null).joinToString("  ·  "),
        film?.rating?.takeIf { it.isNotEmpty() }, watchedShare(v.path), v.isNew, spot, { hold(v) }, open)
}

/** Three posters side by side on a phone, more on a wide screen. */
@Composable private fun posterColumns() = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / 130).coerceIn(3, 8)

/** Posters below each other, at most [rows] rows. */
private fun <T : Any> LazyListScope.posters(id: String, all: List<T>, key: (T) -> String, columns: Int, rows: Int, poster: @Composable (T, Modifier) -> Unit) =
    itemsIndexed(all.take(if (rows >= 9) all.size else rows * columns).chunked(columns), key = { _, line -> "$id$columns" + key(line.first()) }) { i, line ->
        Row(Modifier.animateItem(placementSpec = Motion.normal()).arrive(i + 1).padding(20.dp, 6.dp), Arrangement.spacedBy(12.dp)) {
            line.forEach { poster(it, Modifier.weight(1f)) }
            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
        }
    }

/** All series, or all films. */
@Composable
private fun ShelfPage(kind: Shelf, d: HomeData, back: () -> Unit, show: (Series) -> Unit) {
    val columns = shelfColumns(kind)
    Page {
        item { BackTitle(kind.label, back) }
        if (kind == Shelf.SERIES && Prefs.seriesList) items(d.series, key = { "ls" + it.id }) { LineSeries(it, show) }
        else if (kind == Shelf.MOVIES && Prefs.moviesList) items(d.movies, key = { "lm" + it.path }) { LineVideo(it) }
        else if (kind == Shelf.SERIES) posters("s", d.series, { it.id }, columns, 9) { s, m -> PosterSeries(s, m, show) }
        else posters("m", d.movies, { it.path }, columns, 9) { v, m -> PosterVideo(v, m) }
    }
}

@Composable private fun PosterSeries(s: Series, modifier: Modifier, show: (Series) -> Unit) {
    val art = rememberPoster(s.title, s.year, true)
    val film = rememberFilm(s.title, s.year, true)
    val shown = Prefs.seriesBadges.split(",")
    val badges = Badges(film?.rating?.takeIf { it.isNotEmpty() && "rating" in shown }, qualityText(s.episodes.maxOf { it.height })?.takeIf { "quality" in shown },
        s.episodes.sumOf { it.size }.takeIf { it > 0 && "size" in shown }?.let { sizeText(it) }, "watched" in shown)
    Poster(modifier, s.next.path, s.title, if (s.episodes.any { it.isNew }) "New" else null, s.count, onHold = { SeriesHold.s = s }, share = seriesShare(s), wide = Prefs.seriesWide, art = art, badges = badges) { show(s) }
}

/** What a poster shows on top of its picture; null = not shown. */
class Badges(val rating: String?, val quality: String?, val size: String?, val watched: Boolean = true)
/** A small dark label on a poster; [star]: the rating, with a gold star. */
@Composable private fun Badge(text: String, modifier: Modifier, star: Boolean = false, behind: androidx.compose.ui.graphics.layer.GraphicsLayer? = null, strong: Boolean = false) {
    // Frosted: the picture under the label, blurred, with a dark tint (Android 12+); older phones get a plain dark label
    var at by remember { mutableStateOf(Offset.Zero) }
    val frost = androidx.compose.ui.graphics.rememberGraphicsLayer()
    val fill = Fill; val ink = if (strong) OnFill else Color.White
    Row(modifier.onGloballyPositioned { at = it.positionInParent() }.clip(RoundedCornerShape(8.dp)).drawBehind {
        if (strong) drawRect(fill) // "New": the accent colour, the same size as the others
        else if (behind != null && android.os.Build.VERSION.SDK_INT >= 31) {
            val r = 10.dp.toPx()
            frost.renderEffect = android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP).asComposeRenderEffect()
            frost.record(size = androidx.compose.ui.unit.IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) { translate(-at.x, -at.y) { drawLayer(behind) } }
            drawLayer(frost)
            drawRect(Color(0x73000000))
        } else drawRect(Color(0xD9000000))
    }.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    if (star) Icon(painterResource(R.drawable.ic_star), null, Modifier.padding(end = 2.dp).size(12.dp), tint = StarGold)
    Text(text, color = ink, fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** How much of a video is watched: 1 when finished, else its place. */
fun watchedShare(path: String): Float = if (Resume.saved >= 0 && Seen.finished(path)) 1f else Resume.get(path)?.let { if (it.dur > 0) it.pos.toFloat() / it.dur else 0f } ?: 0f
/** A series: its episodes together (5 of 10 watched, or 10 half watched, is half). */
fun seriesShare(s: Series): Float = if (s.episodes.isEmpty()) 0f else s.episodes.sumOf { watchedShare(it.path).toDouble() }.toFloat() / s.episodes.size
/** Wide pictures need fewer side by side. */
@Composable private fun wideColumns() = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / 190).coerceIn(2, 6)

/** The series whose menu is open (held on the phone, or OK held / Menu on the TV). */
internal object SeriesHold { var s by mutableStateOf<Series?>(null) }

private enum class SeriesStep { MENU, RENAME, DELETE }

/** Held series: go on, begin again, rename or delete all episodes. Like the menu of a single video. */
@Composable
internal fun SeriesMenu(s: Series, close: () -> Unit) = Sheet(null, close, low = true) { leave ->
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(SeriesStep.MENU) }
    var wrong by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val local = s.episodes.all { it.path.startsWith("/") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun change(to: SeriesStep) {
        if (VideoFiles.allowed(ctx)) { wrong = null; step = to }
        else if (android.os.Build.VERSION.SDK_INT >= 30) VideoFiles.askAccess(ctx) else ask.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(s.next.path, Modifier.size(62.dp, 86.dp).clip(RoundedCornerShape(14.dp)))
        Column(Modifier.padding(start = 14.dp)) {
            Text(s.title, color = Paper, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(s.count, sizeText(s.episodes.sumOf { it.size })).joinToString("  ·  "), Modifier.padding(top = 3.dp), color = Quiet, fontSize = 13.sp)
        }
    }
    // IMDb rating, genres and story, as in the menu of a film
    val about = rememberFilm(s.title, s.year, true)
    AnimatedVisibility(about != null && step == SeriesStep.MENU, enter = expandVertically(Motion.normal()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.normal()) + fadeOut(Motion.quickFade())) {
        about?.let { FilmFacts(it, Modifier.padding(bottom = 12.dp)) }
    }
    // The whole series at a glance (Watch statistics on)
    if (Prefs.statsOn) {
        val st = remember(s) { Stats.series(s.episodes.map { it.path }) }
        if (st.total > 0) Text(listOf("Watched " + watchTime(st.total), "${st.finished} of ${st.episodes} episodes finished").joinToString("  ·  "), Modifier.padding(bottom = 12.dp), color = Quiet, fontSize = 13.sp)
    }
    val fresh = fadeIn(Motion.fade()); val old = fadeOut(Motion.quickFade())
    AnimatedContent(step, transitionSpec = { fresh togetherWith old }, contentAlignment = Alignment.BottomCenter, label = "series step") { now ->
        Column(Modifier.fillMaxWidth()) {
            when (now) {
                SeriesStep.MENU -> {
                    val next = s.next
                    Choice("Play " + (episodeText(next.name) ?: "next episode"), R.drawable.ic_play_arrow) { leave(); PlayerActivity.open(ctx, next.path) }
                    Choice("Start from the first episode", R.drawable.ic_replay) { leave(); Resume.forget(s.episodes.first().path); PlayerActivity.open(ctx, s.episodes.first().path) }
                    if (local) Choice("Rename series", R.drawable.ic_edit) { change(SeriesStep.RENAME) }
                    if (local) Choice("Delete series", R.drawable.ic_delete, Color(if (palette.dark) 0xFFFF8A80 else 0xFFC62828)) { change(SeriesStep.DELETE) }
                }
                SeriesStep.RENAME -> {
                    var text by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(s.title, androidx.compose.ui.text.TextRange(s.title.length))) }
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocusSafely() }
                    fun save() { if (busy) return; busy = true; scope.launch { val (n, w) = VideoFiles.renameSeries(ctx, s.episodes, s.title, text.text); wrong = w; busy = false; if (w == null && n > 0) leave() } }
                    BasicTextField(
                        text, { text = it.copy(text = it.text.replace('\n', ' ')); wrong = null }, Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(20.dp)).background(RaisedMore).padding(18.dp, 14.dp),
                        maxLines = 3, textStyle = TextStyle(color = Paper, fontSize = 16.sp, lineHeight = 21.sp), cursorBrush = SolidColor(AccentText),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() })
                    )
                    wrong?.let { Text(it, Modifier.padding(6.dp, 10.dp, 6.dp, 0.dp), color = AccentText, fontSize = 13.sp) }
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp, Alignment.End)) { Chip("Cancel", false) { step = SeriesStep.MENU }; Chip("Rename", true) { save() } }
                }
                SeriesStep.DELETE -> {
                    Text(wrong ?: "Delete all ${s.episodes.size} episodes?", Modifier.padding(top = 2.dp, bottom = 14.dp), color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End)) {
                        Chip("Cancel", false) { step = SeriesStep.MENU }
                        Chip("Delete", true) { if (!busy) { busy = true; scope.launch { val left = VideoFiles.deleteSeries(ctx, s.episodes); busy = false; if (left == 0) leave() else wrong = "$left episodes could not be deleted." } } }
                    }
                }
            }
        }
    }
}

@Composable private fun Swipe(content: LazyListScope.() -> Unit) = LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), content = content)

@Composable
private fun Poster(modifier: Modifier, picture: String, title: String, tag: String?, detail: String, spot: Modifier = Modifier, onHold: (() -> Unit)? = null, share: Float = 0f, wide: Boolean = false, art: ImageBitmap? = null, badges: Badges? = null, onClick: () -> Unit) = Column(modifier.press(RoundedCornerShape(22.dp), trim = false, onHold = onHold, onClick = onClick)) {
    Box(Modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9f else 0.72f).then(spot).clip(RoundedCornerShape(22.dp))) {
        // The real poster when there is one (tall cards only), else the picture from the video. It is also kept in a layer,
        // so the badges can show it blurred behind them (frosted labels)
        val pic = androidx.compose.ui.graphics.rememberGraphicsLayer()
        Box(Modifier.fillMaxSize().drawWithContent { pic.record { this@drawWithContent.drawContent() }; drawLayer(pic) }) {
            if (art != null && !wide) androidx.compose.foundation.Image(art, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else Thumb(picture, Modifier.fillMaxSize())
        }
        // Badges in the user's order: quality top left, rating top right; size bottom left, and bottom right "New" or how much is
        // watched (a film by its place, a series by its episodes: 5 of 10 watched = 50 %). One of a pair alone moves to the left.
        val watched = if (share > 0.005f && badges?.watched != false) "${(share * 100).toInt().coerceIn(1, 100)}%" else null
        if (badges != null) {
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(8.dp), Arrangement.SpaceBetween) {
                badges.quality?.let { Badge(it, Modifier, behind = pic) }
                badges.rating?.let { Badge(it, Modifier, star = true, behind = pic) }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp), Arrangement.SpaceBetween) {
                badges.size?.let { Badge(it, Modifier, behind = pic) }
                when {
                    watched != null -> Badge(watched, Modifier, behind = pic)
                    tag != null -> Badge(tag, Modifier, strong = true)
                }
            }
        } else if (tag != null) Tag(tag, Modifier.padding(9.dp), strong = true)
    }
    Text(title, Modifier.padding(2.dp, 9.dp, 2.dp, 0.dp), color = Paper, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(detail, Modifier.padding(2.dp, 2.dp, 2.dp, 4.dp), color = Quiet, fontSize = 12.sp, maxLines = 1)
}

@Composable
private fun PosterVideo(v: VideoItem, modifier: Modifier) {
    val (spot, open) = rememberOpener(v.path)
    val hold = LocalHold.current
    val art = rememberPoster(v.name.title, v.name.year, false, known = true)
    val film = rememberFilm(v.name.title, v.name.year, false, known = true)
    val shown = Prefs.moviesBadges.split(",")
    val badges = Badges(film?.rating?.takeIf { it.isNotEmpty() && "rating" in shown }, qualityText(v.height)?.takeIf { "quality" in shown }, v.size.takeIf { it > 0 && "size" in shown }?.let { sizeText(it) }, "watched" in shown)
    Poster(modifier, v.path, v.name.title, if (v.isNew) "New" else null, listOfNotNull(v.name.year?.toString(), longTime(v.duration)).joinToString(" · "), spot, { hold(v) }, watchedShare(v.path), Prefs.moviesWide, art, badges, open)
}

@Composable
private fun VideoRow(v: VideoItem, refresh: Int, folder: Boolean = true) {
    val (spot, open) = rememberOpener(v.path)
    val hold = LocalHold.current
    Row(Modifier.fillMaxWidth().press(onHold = { hold(v) }, onClick = open).padding(20.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(136.dp, 80.dp).then(spot).clip(RoundedCornerShape(18.dp))) {
            Thumb(v.path, Modifier.fillMaxSize())
            if (v.duration > 0 && Resume.get(v.path) == null) Tag(formatTime(v.duration), Modifier.align(Alignment.BottomEnd).padding(7.dp))
            Progress(v.path, refresh, Modifier.align(Alignment.BottomCenter))
        }
        Column(Modifier.padding(start = 14.dp)) {
            Text(v.title, color = Paper, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (v.isNew) Text("New  ", color = AccentText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(qualityText(v.height), if (v.size > 0) sizeText(v.size) else null, if (folder) v.folder else null).joinToString("  ·  "), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Tile(v: VideoItem, refresh: Int, modifier: Modifier, large: Boolean = false, folder: Boolean = false, small: Boolean = false) {
    val (spot, open) = rememberOpener(v.path)
    val corner = RoundedCornerShape(if (large) 28.dp else if (small) 14.dp else 20.dp)
    val hold = LocalHold.current
    Column(modifier.press(corner, trim = false, onHold = { hold(v) }, onClick = open)) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (large) 16f / 9 else 16f / 10).then(spot).clip(corner)) {
            Thumb(v.path, Modifier.fillMaxSize())
            if (v.isNew) { if (small) Box(Modifier.padding(7.dp).size(9.dp).clip(CircleShape).background(Glow)) else Tag("New", Modifier.padding(if (large) 12.dp else 8.dp), strong = true) }
            if (v.duration > 0 && Resume.get(v.path) == null && !(small && Prefs.columns > 3)) Tag(formatTime(v.duration), Modifier.align(Alignment.BottomEnd).padding(if (large) 12.dp else if (small) 4.dp else 7.dp))
            Progress(v.path, refresh, Modifier.align(Alignment.BottomCenter))
        }
        Text(v.title, Modifier.padding(4.dp, if (large) 11.dp else 8.dp, 4.dp, if (large) 0.dp else 4.dp), color = Paper, fontSize = if (large) 18.sp else if (small) 12.sp else 14.sp, lineHeight = if (large) 22.sp else if (small) 14.sp else 17.sp, fontWeight = if (large) FontWeight.Bold else FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (large) Text(listOfNotNull(qualityText(v.height), if (v.size > 0) sizeText(v.size) else null, if (folder) v.folder else null).joinToString("  ·  "), Modifier.padding(4.dp, 2.dp, 4.dp, 4.dp), color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------- one show

@Composable
private fun ShowPage(s: Series?, refresh: Int, back: () -> Unit) {
    if (s == null) { LaunchedEffect(Unit) { back() }; return }
    val next = remember(s, refresh) { s.next }
    val film = rememberFilm(s.title, remember(s) { s.year }, true)
    LaunchedEffect(s.id) { val paths = s.episodes.map { it.path }; Intro.lookAhead(paths, paths) } // Skip intro ready before the first play
    val (spot, open) = rememberOpener(next.path)
    var choosing by remember { mutableStateOf(false) }
    if (choosing) Sheet("View", { choosing = false }) { leave ->
        ViewChoice(Prefs.episodeView, { Prefs.episodeView = it }, Prefs.episodeColumns) { Prefs.episodeColumns = it }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.End) { Chip("Done", true) { leave() } }
    }
    val broad = breadth()
    Page {
        item {
            Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().then(if (broad > 1) Modifier.height(340.dp) else Modifier.aspectRatio(16f / 11)).then(spot).clip(RoundedCornerShape(34.dp))) {
                // The show's real poster when one is known: sharp in front, the same picture blurred behind it; else the next episode's picture
                val art = rememberPoster(s.title, remember(s) { s.year }, true)
                if (art == null) Thumb(next.path, Modifier.fillMaxSize())
                else Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Image(art, null, Modifier.fillMaxSize().graphicsLayer {
                        if (android.os.Build.VERSION.SDK_INT >= 31) renderEffect = android.graphics.RenderEffect.createBlurEffect(60f, 60f, android.graphics.Shader.TileMode.CLAMP).asComposeRenderEffect()
                        alpha = 0.7f
                    }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    androidx.compose.foundation.Image(art, s.title, Modifier.padding(vertical = 18.dp).fillMaxHeight().aspectRatio(2f / 3).pop().clip(RoundedCornerShape(18.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                }
                Box(Modifier.padding(12.dp).size(44.dp).press(CircleShape, "Back", 0.9f, onClick = back).background(Color(0x99000000)), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_arrow_back), "Back", Modifier.size(22.dp), tint = Color.White) }
            }
        }
        item {
            Column(Modifier.padding(20.dp, 18.dp, 20.dp, 10.dp)) {
                Text(s.title, color = Paper, fontSize = 32.sp, lineHeight = 35.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp)
                Text(listOfNotNull(if (s.seasons > 1) "${s.seasons} seasons" else null, s.count, longTime(s.episodes.sumOf { it.duration }), sizeText(s.episodes.sumOf { it.size })).joinToString("  ·  "), Modifier.padding(top = 5.dp), color = Quiet, fontSize = 14.sp)
                AnimatedVisibility(film != null) { film?.let { FilmFacts(it, Modifier.padding(top = 12.dp).widthIn(max = 760.dp)) } }
                Row(Modifier.padding(top = 16.dp).widthIn(max = 420.dp).fillMaxWidth().press(CircleShape, onClick = open).background(Fill).padding(vertical = 14.dp), Arrangement.Center, Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_play_arrow), null, Modifier.size(24.dp), tint = OnFill)
                    Text((if (Resume.get(next.path) != null) "Resume " else "Play ") + (episodeText(next.name) ?: ""), Modifier.padding(start = 6.dp), color = OnFill, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(20.dp, 6.dp, 8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Episodes", Modifier.weight(1f), color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                ViewButton(Prefs.episodeView) { Prefs.episodeView = it }
                RoundIcon(R.drawable.ic_tune, "View and columns") { choosing = true }
            }
        }
        fun name(v: VideoItem) = film?.episodes?.get("${v.name.season ?: 1}:${v.name.episode}")
        fun rating(v: VideoItem) = film?.episodeRatings?.get("${v.name.season ?: 1}:${v.name.episode}")
        val n = if (Prefs.episodeView == 1) Prefs.episodeColumns * broad else broad
        val c = Prefs.episodeColumns
        when (Prefs.episodeView) {
            1 -> items(s.episodes.chunked(n), key = { "g$n" + it.first().path }) { line ->
                Row(Modifier.animateItem(placementSpec = Motion.normal()).padding(gridSide(c), gridGap(c) / 2), Arrangement.spacedBy(gridGap(c))) {
                    line.forEach { v -> EpisodeTile(v, refresh, v.path == next.path, name(v), Modifier.weight(1f), large = false, small = c > 2, rating = rating(v)) }
                    repeat(n - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            2 -> items(s.episodes.chunked(n), key = { "c$n" + it.first().path }) { line ->
                Row(Modifier.animateItem(placementSpec = Motion.normal()).padding(20.dp, 10.dp), Arrangement.spacedBy(20.dp)) {
                    line.forEach { v -> EpisodeTile(v, refresh, v.path == next.path, name(v), Modifier.weight(1f), large = true, small = false, rating = rating(v)) }
                    repeat(n - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            else -> itemsIndexed(s.episodes.chunked(n), key = { _, l -> "l$n" + l.first().path }) { i, line ->
                Row(Modifier.animateItem(placementSpec = Motion.normal()).arrive(i + 2)) {
                    line.forEach { v -> Box(Modifier.weight(1f)) { EpisodeRow(v, refresh, v.path == next.path, name(v), rating(v)) } }
                    repeat(n - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Rating, year, kind and story. A tap shows the whole story. */
@Composable
fun FilmFacts(f: Film, modifier: Modifier = Modifier) {
    var all by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().animateContentSize(Motion.normal())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (f.rating.isNotEmpty()) {
                Icon(painterResource(R.drawable.ic_star), null, Modifier.size(19.dp), tint = StarGold)
                Text(f.rating, Modifier.padding(start = 4.dp), color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("IMDb", Modifier.padding(start = 5.dp, end = 12.dp), color = Quiet, fontSize = 13.sp)
            }
            Text(listOf(f.year, f.genres).filter { it.isNotEmpty() }.joinToString("  ·  "), color = Quiet, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (f.about.isNotEmpty()) Text(f.about, Modifier.padding(top = 8.dp).clickable(remember { MutableInteractionSource() }, null) { all = !all }, color = Paper.copy(alpha = 0.86f), fontSize = 15.sp, lineHeight = 21.sp, maxLines = if (all) 30 else 4, overflow = TextOverflow.Ellipsis)
    }
}

/** Set by the home screen: opens the menu of a video that is held. */
private val LocalHold = staticCompositionLocalOf<(VideoItem) -> Unit> { {} }
@Composable private fun HeldVideo(held: MutableState<VideoItem?>, data: HomeData?) { held.value?.let { v -> key(v.path) { VideoMenu(v, data?.movies?.any { it.path == v.path } == true) { held.value = null } } } }
private enum class Step { MENU, RENAME, DELETE, DETAILS }

/**
 * After holding a video. The sheet stands on the bottom edge and grows upwards, so when the film's story arrives the lines under the finger stay where they are.
 */
@Composable
private fun VideoMenu(v: VideoItem, film: Boolean, close: () -> Unit) = Sheet(null, close, low = true) { leave ->
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(Step.MENU) }
    var wrong by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val place = remember { Resume.get(v.path) }
    val local = v.path.startsWith("/")
    val about = if (film) rememberFilm(v.name.title, v.name.year, false, known = true) else null
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun change(to: Step) {
        if (VideoFiles.allowed(ctx)) { wrong = null; step = to }
        else if (android.os.Build.VERSION.SDK_INT >= 30) VideoFiles.askAccess(ctx) else ask.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(v.path, Modifier.size(104.dp, 62.dp).clip(RoundedCornerShape(16.dp)))
        Column(Modifier.padding(start = 14.dp)) {
            Text(v.title, color = Paper, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(if (v.duration > 0) longTime(v.duration) else null, qualityText(v.height), if (v.size > 0) sizeText(v.size) else null).joinToString("  ·  "), Modifier.padding(top = 3.dp), color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    AnimatedVisibility(about != null && step == Step.MENU, enter = expandVertically(Motion.normal()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.normal()) + fadeOut(Motion.quickFade())) {
        about?.let { FilmFacts(it, Modifier.padding(bottom = 12.dp)) }
    }
    val fresh = fadeIn(Motion.fade()); val old = fadeOut(Motion.quickFade())
    AnimatedContent(step, transitionSpec = { fresh togetherWith old }, contentAlignment = Alignment.BottomCenter, label = "step") { now ->
        Column(Modifier.fillMaxWidth()) {
            when (now) {
                Step.MENU -> {
                    Choice(if (place != null) "Resume" else "Play", R.drawable.ic_play_arrow) { leave(); PlayerActivity.open(ctx, v.path) }
                    if (place != null) Choice("Start over", R.drawable.ic_replay) { leave(); Resume.forget(v.path); PlayerActivity.open(ctx, v.path) }
                    if (local) {
                        Choice("Rename", R.drawable.ic_edit) { change(Step.RENAME) }
                        Choice("Share", R.drawable.ic_share) { leave(); VideoFiles.share(ctx, v.path) }
                        Choice("Media details", R.drawable.ic_info) { step = Step.DETAILS }
                    }
                    if (place != null && place.time > 0) Choice("Remove from Continue watching", R.drawable.ic_history) { leave(); Resume.unlist(v.path) }
                    if (local) Choice("Delete", R.drawable.ic_delete, Color(if (palette.dark) 0xFFFF8A80 else 0xFFC62828)) { change(Step.DELETE) }
                }
                Step.DETAILS -> {
                    DetailsList(v.path, Paper, Quiet)
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.End) { Chip("Done", true) { leave() } }
                }
                Step.RENAME -> {
                    val name = remember { File(v.path).nameWithoutExtension }
                    var text by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(name, androidx.compose.ui.text.TextRange(name.length))) }
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocusSafely() }
                    fun save() { if (busy) return; busy = true; scope.launch { wrong = VideoFiles.rename(ctx, v.path, text.text); busy = false; if (wrong == null) leave() } }
                    BasicTextField(
                        text, { text = it.copy(text = it.text.replace('\n', ' ')); wrong = null }, Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(20.dp)).background(RaisedMore).padding(18.dp, 14.dp),
                        maxLines = 4, textStyle = TextStyle(color = Paper, fontSize = 16.sp, lineHeight = 21.sp), cursorBrush = SolidColor(AccentText),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() })
                    )
                    wrong?.let { Text(it, Modifier.padding(6.dp, 10.dp, 6.dp, 0.dp), color = AccentText, fontSize = 13.sp) }
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp, Alignment.End)) { Chip("Cancel", false) { step = Step.MENU }; Chip("Rename", true) { save() } }
                }
                Step.DELETE -> {
                    Text(wrong ?: "Delete this video?", Modifier.padding(top = 2.dp, bottom = 14.dp), color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End)) {
                        Chip("Cancel", false) { step = Step.MENU }
                        Chip("Delete", true) { if (!busy) { busy = true; scope.launch { if (VideoFiles.delete(ctx, v.path)) leave() else wrong = "This video cannot be deleted."; busy = false } } }
                    }
                }
            }
        }
    }
}
@Composable private fun Choice(text: String, icon: Int, tint: Color? = null, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().press(RoundedCornerShape(18.dp), onClick = onClick).padding(6.dp, 13.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(painterResource(icon), null, Modifier.size(23.dp), tint = tint ?: AccentText)
    Text(text, Modifier.padding(start = 18.dp), color = tint ?: Paper, fontSize = 16.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun EpisodeTile(v: VideoItem, refresh: Int, current: Boolean, name: String?, modifier: Modifier, large: Boolean, small: Boolean, rating: String? = null) {
    val (spot, open) = rememberOpener(v.path)
    val done = remember(refresh) { Seen.finished(v.path) }
    val corner = RoundedCornerShape(if (large) 28.dp else if (small) 14.dp else 20.dp)
    val hold = LocalHold.current
    Column(modifier.press(corner, trim = false, onHold = { hold(v) }, onClick = open)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).then(spot).clip(corner)) {
            Thumb(v.path, Modifier.fillMaxSize())
            Tag("${v.name.episode}", Modifier.padding(if (large) 12.dp else if (small) 5.dp else 8.dp), strong = current)
            if (done) Icon(painterResource(R.drawable.ic_check), "Watched", Modifier.align(Alignment.TopEnd).padding(if (small) 5.dp else 9.dp).clip(CircleShape).background(Color(0x99000000)).padding(3.dp).size(if (small) 12.dp else 16.dp), tint = Glow)
            Progress(v.path, refresh, Modifier.align(Alignment.BottomCenter))
        }
        Text(name ?: "Episode ${v.name.episode}", Modifier.padding(4.dp, if (large) 11.dp else 7.dp, 4.dp, 0.dp), color = if (current) AccentText else Paper, fontSize = if (large) 18.sp else if (small) 12.sp else 14.sp, lineHeight = if (large) 22.sp else if (small) 14.sp else 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!small) EpisodeFacts(v, rating, Modifier.padding(4.dp, 2.dp, 4.dp, 4.dp), if (large) 13.sp else 12.sp)
    }
}

/** Under an episode: its own IMDb rating (gold star), the season, the length and the size of its file. */
@Composable
private fun EpisodeFacts(v: VideoItem, rating: String?, modifier: Modifier, size: androidx.compose.ui.unit.TextUnit) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    if (rating != null) {
        Icon(painterResource(R.drawable.ic_star), null, Modifier.padding(end = 3.dp).size(13.dp), tint = StarGold)
        Text("$rating  ·  ", color = Paper, fontSize = size, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
    Text(listOfNotNull(v.name.season?.let { "Season $it" }, longTime(v.duration), if (v.size > 0) sizeText(v.size) else null).joinToString("  ·  "), color = Quiet, fontSize = size, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun EpisodeRow(v: VideoItem, refresh: Int, current: Boolean, name: String?, rating: String? = null) {
    val (spot, open) = rememberOpener(v.path)
    val done = remember(refresh) { Seen.finished(v.path) }
    val hold = LocalHold.current
    Row(Modifier.fillMaxWidth().press(onHold = { hold(v) }, onClick = open).padding(20.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(128.dp, 74.dp).then(spot).clip(RoundedCornerShape(17.dp))) { Thumb(v.path, Modifier.fillMaxSize()); Progress(v.path, refresh, Modifier.align(Alignment.BottomCenter)) }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(if (name != null) "${v.name.episode}. $name" else "Episode ${v.name.episode}", color = if (current) AccentText else Paper, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            EpisodeFacts(v, rating, Modifier, 13.sp)
        }
        if (done) Icon(painterResource(R.drawable.ic_check), "Watched", Modifier.pop().size(22.dp), tint = AccentText)
    }
}

// ---------------------------------------------------------------- small pieces and dialogs

@Composable private fun RoundIcon(icon: Int, name: String, onClick: () -> Unit) =
    Box(Modifier.size(46.dp).press(CircleShape, name, 0.86f, onClick = onClick), contentAlignment = Alignment.Center) { SwapIcon(icon, name, 24.dp, Paper) }
/** Shows the next view; each tap changes to it. */
@Composable private fun ViewButton(now: Int, change: (Int) -> Unit) { val next = (now + 1) % 3; RoundIcon(viewIcons[next], "Show as " + viewNames[next].lowercase()) { change(next) } }
private val viewNames = listOf("List", "Grid", "Large")
private val viewIcons = listOf(R.drawable.ic_view_list, R.drawable.ic_grid_view, R.drawable.ic_view_agenda)
@Composable private fun MenuLine(text: String, icon: Int, onClick: () -> Unit) =
    DropdownMenuItem({ Text(text, color = Paper, fontSize = 16.sp) }, onClick, leadingIcon = { Icon(painterResource(icon), null, Modifier.size(22.dp), tint = AccentText) }, contentPadding = PaddingValues(18.dp, 4.dp, 26.dp, 4.dp))

@Composable
private fun Field(value: String, hint: String, modifier: Modifier, go: () -> Unit = {}, back: Color = Raised, change: (String) -> Unit) = BasicTextField(
    value, change, modifier.clip(CircleShape).background(back).padding(18.dp, 13.dp), singleLine = true, textStyle = TextStyle(color = Paper, fontSize = 16.sp), cursorBrush = SolidColor(AccentText),
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go() }),
    decorationBox = { inner -> if (value.isEmpty()) Text(hint, color = Quiet, fontSize = 16.sp); inner() }
)

/**
 * Every question and menu. The window always covers the whole screen and never changes its size; only the card inside moves.
 * (A window that follows its content is laid out again by the system in every frame, which looked slow and made buttons flicker.)
 * [content] gets the function that closes the card with its animation. [low] = on the bottom edge, else in the middle.
 */
@Composable
internal fun Sheet(title: String?, close: () -> Unit, low: Boolean = false, content: @Composable ColumnScope.(() -> Unit) -> Unit) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    val leave = { state.targetState = false }
    LaunchedEffect(state.currentState, state.targetState) { if (!state.currentState && !state.targetState) close() }
    Dialog(leave, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (androidx.compose.ui.platform.LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f); window?.setWindowAnimations(0); @Suppress("DEPRECATION") window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
        val change = rememberTransition(state, "sheet")
        val light = Motion.fade<Float>()
        val dim = change.animateFloat({ light }, label = "dim") { if (it) 0.55f else 0f }
        // Frosted glass on: the screen behind the popup is blurred (Android 12 and later, where the device allows it), growing and going with the dim
        val frost = Prefs.frosted && android.os.Build.VERSION.SDK_INT >= 31 && window?.windowManager?.isCrossWindowBlurEnabled == true
        if (frost) LaunchedEffect(Unit) {
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            snapshotFlow { dim.value }.collect { d -> window?.attributes = window?.attributes?.apply { if (android.os.Build.VERSION.SDK_INT >= 31) blurBehindRadius = (d / 0.55f * 70).toInt().coerceIn(0, 70) } }
        }
        // On a TV the popup opens while OK is still held. That press belongs to the card, not to the first button in here.
        var fresh by remember { mutableStateOf(false) }
        Box(
            Modifier.onPreviewKeyEvent { e ->
                val ok = e.nativeKeyEvent.keyCode in setOf(android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)
                if (e.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN && e.nativeKeyEvent.repeatCount == 0) fresh = true
                ok && !fresh
            }.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = (if (frost) dim.value * 0.6f else dim.value).coerceIn(0f, 1f)) }.pointerInput(Unit) { detectTapGestures { leave() } }.safeDrawingPadding().padding(if (low) 10.dp else 24.dp),
            if (low) Alignment.BottomCenter else Alignment.Center
        ) {
            val place = Motion.normal<androidx.compose.ui.unit.IntOffset>(); val away = Motion.quick<androidx.compose.ui.unit.IntOffset>()
            change.AnimatedVisibility(
                { it }, enter = if (low) slideInVertically(place) { it } + fadeIn(Motion.fade()) else Motion.popIn(0.85f),
                exit = if (low) slideOutVertically(away) { it } + fadeOut(Motion.quickFade()) else Motion.popOut(0.9f)
            ) {
                Column(Modifier.widthIn(max = if (low) 560.dp else 440.dp).fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(if (frost) Raised.copy(alpha = 0.84f) else Raised).pointerInput(Unit) { detectTapGestures { } }.verticalScroll(rememberScrollState()).padding(22.dp)) {
                    if (title != null) Text(title, Modifier.padding(bottom = 14.dp), color = Paper, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    content(leave)
                }
            }
        }
    }
}

/** Plays a video from the internet. Also used on TVs, so every part can take the focus. */
@Composable
fun LinkDialog(close: () -> Unit) {
    val ctx = LocalContext.current
    val clip = remember { ctx.getSystemService(android.content.ClipboardManager::class.java) }
    var text by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    fun play(leave: () -> Unit) {
        val t = text.trim().let { if (it.isNotEmpty() && "://" !in it) "https://$it" else it }
        val u = android.net.Uri.parse(t)
        if (u.scheme?.lowercase() in setOf("http", "https", "rtsp", "rtmp") && !u.host.isNullOrEmpty()) { leave(); PlayerActivity.open(ctx, t) } else wrong = true
    }
    Sheet("Open link", close) { leave ->
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocusSafely() }
        Field(text, "Address of a video", Modifier.fillMaxWidth().focusRequester(focus), { play(leave) }, RaisedMore) { text = it; wrong = false }
        Text(if (wrong) "That is not a web address." else "Direct links to a video file or stream (MP4, MKV, M3U8).", Modifier.padding(6.dp, 10.dp, 6.dp, 14.dp), color = if (wrong) AccentText else Quiet, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End)) {
            Chip("Paste", false) { clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.let { text = it.toString().trim(); wrong = false } }
            Chip("Play", true) { play(leave) }
        }
    }
}

/** The official Expressive wave, with the real progress of the download. */
/** "All videos" on the Watch page: folded at every start of the app, open only until the app is closed (the user wants it folded by default). */
private object AllVideos { var open by mutableStateOf(false) }

/** Whether the update popup is open; the pill and the settings line open it too. */
private object UpdateAsk { var open by mutableStateOf(false) }

/** A new version: what it brings, and the download right here, with an Expressive wave that fills up. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpdateSheet(close: () -> Unit) = Sheet(null, close, low = true) { leave ->
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val u = Update.available ?: run { LaunchedEffect(Unit) { leave() }; return@Sheet }
    val p by animateFloatAsState(Update.progress, Motion.slow(), label = "download")
    // "Starting" right away: following the link to the download takes a few seconds before the first bytes come
    val loading = Update.progress > 0f || Update.starting
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIconPreview(AppIcon.current(ctx), 52.dp, false)
        Column(Modifier.padding(start = 14.dp)) {
            Text("New version", color = Quiet, fontSize = 13.sp)
            Text("Pulse Player ${u.name}", color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
    if (u.notes.isNotBlank()) Text(u.notes, Modifier.padding(top = 14.dp), color = Paper.copy(alpha = 0.85f), fontSize = 14.sp, lineHeight = 20.sp)
    AnimatedVisibility(loading, enter = expandVertically(Motion.normal()) + fadeIn(), exit = shrinkVertically(Motion.quick()) + fadeOut()) {
        Column(Modifier.padding(top = 18.dp)) {
            if (Update.progress > 0f) androidx.compose.material3.LinearWavyProgressIndicator({ p.coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = Glow, trackColor = Glow.copy(alpha = 0.2f))
            else androidx.compose.material3.LinearWavyProgressIndicator(Modifier.fillMaxWidth(), color = Glow, trackColor = Glow.copy(alpha = 0.2f))
            Text(if (Update.progress > 0f) "${(Update.progress * 100).toInt()} %" else "Starting download…", Modifier.padding(top = 8.dp), color = Quiet, fontSize = 13.sp)
        }
    }
    if (!loading && Update.status.startsWith("Allow") || Update.status.startsWith("Update failed")) Text(Update.status, Modifier.padding(top = 12.dp), color = AccentText, fontSize = 13.sp)
    Row(Modifier.fillMaxWidth().padding(top = 20.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
        Chip("Later", false) { leave() }
        Chip(if (loading) "Downloading…" else "Update", true) { if (!loading) scope.launch { Update.install(ctx) } }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpdatePill(onClick: () -> Unit) {
    val p by animateFloatAsState(Update.progress, Motion.slow(), label = "download")
    val loading = Update.progress > 0f
    // Only a small round button with the arrow: with a word in it, it squeezed the logo and name on narrow phones. The popup says the rest.
    Box(Modifier.padding(horizontal = 4.dp).size(38.dp).press(CircleShape, "Update to version ${Update.available?.name}", 0.86f, onClick = onClick).background(Fill, CircleShape), contentAlignment = Alignment.Center) {
        androidx.compose.animation.AnimatedContent(loading, label = "pill") { busy ->
            if (busy) androidx.compose.material3.CircularWavyProgressIndicator({ p.coerceIn(0f, 1f) }, Modifier.size(24.dp), color = OnFill, trackColor = OnFill.copy(alpha = 0.25f))
            else Icon(painterResource(R.drawable.ic_arrow_downward), null, Modifier.size(20.dp), tint = OnFill)
        }
    }
}

@Composable
private fun SortDialog(close: () -> Unit) = Sheet("Sort and view", close) { leave ->
    val ways = listOf("Name" to ("A to Z" to "Z to A"), "Date" to ("Oldest" to "Newest"), "Size" to ("Smallest" to "Largest"), "Length" to ("Shortest" to "Longest"))
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { ways.forEachIndexed { i, w -> Chip(w.first, Prefs.sortBy == i) { Prefs.sortBy = i; Prefs.sortDown = i != 0 } } }
    ChipRow { Chip(ways[Prefs.sortBy].second.second, Prefs.sortDown) { Prefs.sortDown = true }; Chip(ways[Prefs.sortBy].second.first, !Prefs.sortDown) { Prefs.sortDown = false } }
    ViewChoice(Prefs.view, { Prefs.view = it }, Prefs.columns) { Prefs.columns = it }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.End) { Chip("Done", true) { leave() } }
}

/** How much was watched: totals, the last seven days as bars, and what was watched most. */
@Composable
internal fun StatsDialog(close: () -> Unit) = Sheet("Statistics", close) { leave ->
    var s by remember { mutableStateOf(Stats.summary()) }
    var asking by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        listOf("Today" to s.today, "This week" to s.week, "30 days" to s.month).forEachIndexed { i, (name, ms) ->
            Column(Modifier.weight(1f).arrive(i).clip(RoundedCornerShape(20.dp)).background(RaisedMore).padding(12.dp, 12.dp)) {
                Text(name, color = Quiet, fontSize = 12.sp)
                Text(watchTime(ms), color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            }
        }
    }
    StatBars(s.days, if (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 600) 64.dp else 110.dp) // a TV is only 540 dp high
    Line2("All together", watchTime(s.total))
    Line2("Watched to the end", if (s.finished == 1) "1 video" else "${s.finished} videos")
    if (s.top.isNotEmpty()) {
        Text("Most watched", Modifier.padding(top = 16.dp, bottom = 4.dp), color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        s.top.forEach { (name, ms) -> Line2(name, watchTime(ms)) }
    }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
        if (s.total > 0) Chip(if (asking) "Clear all?" else "Clear", asking) { if (asking) { Stats.clear(); s = Stats.summary(); asking = false } else asking = true }
        Chip("Done", true) { leave() }
    }
}
@Composable private fun Line2(name: String, value: String) = Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f).padding(end = 12.dp), color = Paper, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(value, color = AccentText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}
/** Seven bars that grow in, today last. */
@Composable
internal fun StatBars(days: List<Pair<java.time.LocalDate, Long>>, tall: androidx.compose.ui.unit.Dp = 110.dp) {
    val most = days.maxOf { it.second }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp).height(tall + 22.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
        days.forEachIndexed { i, (day, ms) ->
            val grow = remember { androidx.compose.animation.core.Animatable(0f) }
            LaunchedEffect(ms) { kotlinx.coroutines.delay(i * 40L); grow.animateTo(ms.toFloat() / most, androidx.compose.animation.core.spring(0.6f, 300f)) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(tall), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(grow.value.coerceIn(0.03f, 1f)).clip(RoundedCornerShape(10.dp)).background(if (i == days.lastIndex) Glow else Glow.copy(alpha = 0.45f)))
                }
                Text(if (i == days.lastIndex) "Today" else day.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()), Modifier.padding(top = 6.dp), color = Quiet, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun FolderViewDialog(close: () -> Unit) = Sheet("View", close) { leave ->
    ViewChoice(Prefs.folderView, { Prefs.folderView = it }, Prefs.folderColumns) { Prefs.folderColumns = it }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.End) { Chip("Done", true) { leave() } }
}

/** List, grid or large cards, and how many columns the grid has. */
@Composable
private fun ColumnScope.ViewChoice(view: Int, setView: (Int) -> Unit, columns: Int, setColumns: (Int) -> Unit) {
    Text("View", Modifier.padding(top = 10.dp), color = Quiet, fontSize = 13.sp)
    ChipRow { viewNames.forEachIndexed { i, n -> Chip(n, view == i) { setView(i) } } }
    AnimatedVisibility(view == 1) {
        Column {
            Text("Columns", Modifier.padding(top = 10.dp), color = Quiet, fontSize = 13.sp)
            ChipRow { (2..5).forEach { n -> Chip("$n", columns == n) { setColumns(n) } } }
        }
    }
}

// ---------------------------------------------------------------- folders

@Composable
private fun Folders(d: HomeData, open: (File) -> Unit) {
    var ask by remember { mutableStateOf<String?>(null) }
    ask?.let { HideDialog(it) { ask = null } }
    var choosing by remember { mutableStateOf(false) }
    if (choosing) FolderViewDialog { choosing = false }
    val broad = breadth()
    val n = if (Prefs.folderView == 1) Prefs.folderColumns * broad else broad
    Page {
    item {
        Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp, 8.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Title("Folders", Modifier.weight(1f))
            ViewButton(Prefs.folderView) { Prefs.folderView = it }
            RoundIcon(R.drawable.ic_tune, "View and columns") { choosing = true }
        }
    }
    when (Prefs.folderView) {
        1 -> items(d.folders.chunked(n), key = { "g$n" + it.first().first }) { line ->
            Row(Modifier.animateItem(placementSpec = Motion.normal()).padding(gridSide(Prefs.folderColumns), gridGap(Prefs.folderColumns) / 2), Arrangement.spacedBy(gridGap(Prefs.folderColumns))) {
                line.forEach { (dir, videos) -> FolderTile(dir, videos, Modifier.weight(1f), false, { ask = dir }, Prefs.folderColumns > 2) { open(File(dir)) } }
                repeat(n - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        2 -> items(d.folders.chunked(n), key = { "c$n" + it.first().first }) { line ->
            Row(Modifier.animateItem(placementSpec = Motion.normal()).padding(20.dp, 10.dp), Arrangement.spacedBy(20.dp)) {
                line.forEach { (dir, videos) -> FolderTile(dir, videos, Modifier.weight(1f), true, { ask = dir }) { open(File(dir)) } }
                repeat(n - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        else -> itemsIndexed(d.folders.chunked(n), key = { _, l -> "l$n" + l.first().first }) { i, line -> Row(Modifier.animateItem(placementSpec = Motion.normal()).arrive(i)) { line.forEach { (dir, videos) ->
            Row(Modifier.weight(1f).press(onHold = { ask = dir }) { open(File(dir)) }.padding(20.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(96.dp, 70.dp)) { // a small stack of the newest pictures
                    if (videos.size > 1) Thumb(videos[1].path, Modifier.align(Alignment.TopCenter).size(80.dp, 52.dp).clip(RoundedCornerShape(14.dp)))
                    Thumb(videos[0].path, Modifier.align(Alignment.BottomCenter).size(96.dp, 60.dp).clip(RoundedCornerShape(16.dp)))
                }
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(niceFolder(dir), color = Paper, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(folderFacts(videos), Modifier.padding(top = 2.dp), color = Quiet, fontSize = 12.sp, maxLines = 1)
                }
                val fresh = videos.count { it.isNew }
                if (fresh > 0) Tag("$fresh new", strong = true)
            }
        }; repeat(n - line.size) { Spacer(Modifier.weight(1f)) } } }
    }
    item { Section("Browse storage") }
    items(d.volumes) { v -> FileRow(v.name, if (v.removable) R.drawable.ic_usb else R.drawable.ic_hard_drive) { open(File(v.path)) } }
    }
}

private fun folderFacts(videos: List<VideoItem>) = listOf(if (videos.size == 1) "1 video" else "${videos.size} videos", sizeText(videos.sumOf { it.size }), longTime(videos.sumOf { it.duration })).joinToString("  ·  ")

/** A folder as a card; the large one shows up to three of its videos. */
@Composable
private fun FolderTile(dir: String, videos: List<VideoItem>, modifier: Modifier, large: Boolean, hold: () -> Unit, small: Boolean = false, open: () -> Unit) {
    val corner = RoundedCornerShape(if (large) 28.dp else if (small) 14.dp else 20.dp)
    Column(modifier.press(corner, trim = false, onHold = hold, onClick = open)) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (large) 16f / 9 else 16f / 11).clip(corner)) {
            if (large && videos.size > 2) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(3.dp)) {
                Thumb(videos[0].path, Modifier.weight(2f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(3.dp)) { Thumb(videos[1].path, Modifier.weight(1f).fillMaxWidth()); Thumb(videos[2].path, Modifier.weight(1f).fillMaxWidth()) }
            } else Thumb(videos[0].path, Modifier.fillMaxSize())
            val fresh = videos.count { it.isNew }
            if (fresh > 0) Tag(if (small) "$fresh" else "$fresh new", Modifier.padding(if (large) 12.dp else if (small) 5.dp else 8.dp), strong = true)
        }
        Text(niceFolder(dir), Modifier.padding(4.dp, if (large) 11.dp else 8.dp, 4.dp, 0.dp), color = Paper, fontSize = if (large) 18.sp else if (small) 12.sp else 14.sp, lineHeight = if (large) 22.sp else if (small) 14.sp else 17.sp, fontWeight = if (large) FontWeight.Bold else FontWeight.SemiBold, maxLines = if (large || small) 2 else 1, overflow = TextOverflow.Ellipsis)
        Text(if (large) folderFacts(videos) else if (videos.size == 1) "1 video" else "${videos.size} videos", Modifier.padding(4.dp, 2.dp, 4.dp, 4.dp), color = Quiet, fontSize = if (large) 13.sp else if (small) 11.sp else 12.sp, maxLines = 1)
    }
}

/** After holding a video in "Continue watching". */
@Composable
fun UnlistDialog(r: ResumeEntry, close: () -> Unit) = Sheet("Remove from Continue watching?", close) { leave ->
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusSafely() }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End)) { Chip("Cancel", false) { leave() }; Box(Modifier.focusRequester(focus)) { Chip("Remove", true) { Resume.unlist(r.path); leave() } } }
}

/** After holding a folder. It can be shown again in the settings. */
@Composable
fun HideDialog(folder: String, close: () -> Unit) = Sheet("Hide this folder and its videos?", close) { leave ->
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusSafely() }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End)) { Chip("Cancel", false) { leave() }; Box(Modifier.focusRequester(focus)) { Chip("Hide", true) { Prefs.hide(folder, true); leave() } } }
}

/** Every folder with videos and a switch; switched off means hidden. */
@Composable
fun FolderSwitches(folders: List<String>, modifier: Modifier = Modifier) = Column(modifier.clip(RoundedCornerShape(26.dp)).background(Raised)) {
    folders.forEach { f -> SwitchLine(niceFolder(f), f !in Prefs.hiddenFolders) { Prefs.hide(f, !it) } }
}

@Composable
private fun FileRow(name: String, icon: Int, onHold: (() -> Unit)? = null, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().press(onHold = onHold, onClick = onClick).padding(20.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(RaisedMore), contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(22.dp), tint = AccentText) }
    Text(name, Modifier.padding(start = 16.dp), color = Paper, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun PhoneFolder(dir: File, d: HomeData, refresh: Int, back: () -> Unit, open: (File) -> Unit) {
    val entries by produceState<List<Entry>?>(null, dir, refresh, Resume.edits) { value = withContext(Dispatchers.IO) { Library.list(dir, d.byPath.keys) } }
    var sorting by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<String?>(null) }
    if (sorting) SortDialog { sorting = false }
    ask?.let { HideDialog(it) { ask = null } }
    val all = entries
    val videos = remember(all, Prefs.sortBy, Prefs.sortDown) {
        Library.sort(all.orEmpty().filter { !it.isDir }.map { e -> d.byPath[e.file.path] ?: VideoItem(e.file.path, niceName(e.file.nameWithoutExtension), 0, e.file.length(), 0, e.file.lastModified() / 1000) })
    }
    val broad = breadth()
    Page {
        item { Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { BackTitle(niceFolder(dir.path), back) }; ViewButton(Prefs.view) { Prefs.view = it }; RoundIcon(R.drawable.ic_sort, "Sort and view") { sorting = true }; Spacer(Modifier.width(8.dp)) } }
        if (all == null) return@Page
        if (all.isEmpty()) item { Text("No videos in this folder.", Modifier.padding(horizontal = 20.dp), color = Quiet, fontSize = 15.sp) }
        items(all.filter { it.isDir && !Prefs.isHidden(it.file.path) }, key = { it.file.path }) { e -> FileRow(niceFolder(e.file.path), R.drawable.ic_folder, { ask = e.file.path }) { open(e.file) } }
        videos(videos, refresh, broad, folder = false)
    }
}

/** The choices of one setting. A tap chooses and closes; the seek bar shows what it will look like. */
@Composable
private fun PickSheet(which: String, close: () -> Unit) = Sheet(which, close) { leave ->
    // A choice is seen before the sheet goes: the highlight and the tick move to it, then the sheet leaves
    val scope = rememberCoroutineScope()
    fun chosen() { scope.launch { kotlinx.coroutines.delay(260); leave() } }
    @Composable fun Row1(text: String, on: Boolean, choose: () -> Unit) {
        val back by animateColorAsState(if (on) Glow.copy(alpha = 0.15f) else Color.Transparent, Motion.fade(), label = "pick")
        Row(
            Modifier.fillMaxWidth().press(RoundedCornerShape(16.dp), depth = 0.97f) { if (!on) choose(); chosen() }.background(back, RoundedCornerShape(16.dp)).padding(14.dp, 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text, Modifier.weight(1f), color = if (on) AccentText else Paper, fontSize = 16.sp)
            AnimatedVisibility(on, enter = Motion.popIn(0.3f), exit = Motion.popOut(0.3f)) { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = AccentText) }
        }
    }
    when (which) {
        "Theme" -> themeNames.forEachIndexed { i, n -> Row1(n, Prefs.theme == i) { Prefs.theme = i } }
        "Accent colour" -> {
          val dark = palette.dark
          fun shown(a: Accent) = a.swatch ?: if (dark) a.bright else a.deep
          FlowRow(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(12.dp)) {
              accents.forEachIndexed { i, a ->
                  // Mono shows both its faces (black on light pages, white on dark), so it is never a plain dot that blends in
                  val fill = if (a.name == "Mono") androidx.compose.ui.graphics.Brush.linearGradient(0.5f to Color.Black, 0.5f to Color.White) else androidx.compose.ui.graphics.SolidColor(shown(a))
                  // A pick applies at once and the sheet stays open, so Vibrancy below can tune it; Done closes it
                  AccentSwatch(a.name, fill, !Prefs.dynamic && Prefs.accent == i, ring = a.name == "Mono") { Prefs.accent = i; Prefs.dynamic = false }
              }
              AccentSwatch("Your own colour", androidx.compose.ui.graphics.Brush.sweepGradient(Tones.rainbow), !Prefs.dynamic && Prefs.accent == OWN_ACCENT) { Prefs.accent = OWN_ACCENT; Prefs.dynamic = false }
          }
          // Mono has no colour to make calmer or brighter: no Vibrancy for it
          AnimatedVisibility(accent.name != "Mono", enter = expandVertically(Motion.normal()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.quickFade())) { Column {
          // How colourful, for every colour: the whole app follows the handle as it moves, and it is saved when let go
          val v = AccentLive.vivid ?: Prefs.vivid
          Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
              Text("Vibrancy", Modifier.weight(1f), color = Paper, fontSize = 16.sp)
              Text(vibrancyName(v), color = Quiet, fontSize = 14.sp)
          }
          val base = if (Prefs.accent == OWN_ACCENT) Tones.own(AccentLive.hue ?: Prefs.ownHue) else if (Prefs.accent == WALLPAPER_ACCENT) wallpaperAccent() else accents[Prefs.accent.coerceIn(accents.indices)]
          val ends = remember(base, dark) { listOf(shown(Tones.vivid(base, 0f)), shown(base), shown(Tones.vivid(base, 1f))) }
          // 18 dp more at the sides: the sheet is its own window, so only distance keeps Android's back gesture off the handle
          ColourSlider(v / 100f, androidx.compose.ui.graphics.Brush.horizontalGradient(ends), Glow, "Vibrancy", Modifier.padding(horizontal = 18.dp),
              move = { AccentLive.vivid = (it * 100).roundToInt() }, done = { AccentLive.vivid?.let { Prefs.vivid = it }; AccentLive.vivid = null })
          } }
          AnimatedVisibility(!Prefs.dynamic && Prefs.accent == OWN_ACCENT, enter = expandVertically(Motion.normal()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.quickFade())) {
              Column(Modifier.padding(top = 10.dp)) {
                  Text("Colour", color = Paper, fontSize = 16.sp)
                  val h = AccentLive.hue ?: Prefs.ownHue
                  ColourSlider(h / 359f, androidx.compose.ui.graphics.Brush.horizontalGradient(Tones.rainbow), Tones.hueColour(h), "Colour", Modifier.padding(horizontal = 18.dp),
                      move = { AccentLive.hue = (it * 359).roundToInt() }, done = { AccentLive.hue?.let { Prefs.ownHue = it }; AccentLive.hue = null })
              }
          }
        }
        "Preferred audio language" -> { Row1("Video's own", Prefs.soundLanguage.isEmpty()) { Prefs.soundLanguage = "" }; ShowStore.soundLanguages.keys.forEach { n -> Row1(n, Prefs.soundLanguage == n) { Prefs.soundLanguage = n } } }
        "Seek bar" -> seekStyles.forEachIndexed { i, n ->
            Column(Modifier.fillMaxWidth().press(RoundedCornerShape(16.dp), depth = 0.97f) { Prefs.seekStyle = i; chosen() }.background(if (Prefs.seekStyle == i) Glow.copy(alpha = 0.15f) else Color.Transparent, RoundedCornerShape(16.dp)).padding(14.dp, 10.dp)) {
                Text(n, color = if (Prefs.seekStyle == i) AccentText else Paper, fontSize = 16.sp)
                Track(0.42f, false, wave = true, style = i)
            }
        }
        "App icon" -> {
            val ctx = LocalContext.current
            var now by remember { mutableStateOf(AppIcon.current(ctx).key) }
            FlowRow(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Arrangement.spacedBy(14.dp)) {
                AppIcon.all.forEach { c ->
                    val on = now == c.key
                    val ring by androidx.compose.animation.core.animateDpAsState(if (on) 3.dp else 0.dp, Motion.quick(), label = "ring")
                    Column(Modifier.press(RoundedCornerShape(20.dp), c.name, 0.9f) { if (!on) { now = c.key; AppIcon.set(ctx, c.key) } }.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        AppIconPreview(c, 62.dp, false, Modifier.border(ring.coerceAtLeast(0.dp), Paper, RoundedCornerShape(19.dp)).padding(ring.coerceAtLeast(0.dp) + 2.dp))
                        Text(c.name, Modifier.padding(top = 6.dp), color = if (on) AccentText else Quiet, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
        "Volume boost" -> listOf(100, 200, 300, 400, 500).forEach { l -> Row1(if (l == 100) "Off" else "Up to $l%", Prefs.boostLimit == l) { Prefs.boostLimit = l } }
        "Double tap skips" -> listOf(5, 10, 15, 30).forEach { s -> Row1("$s seconds", Prefs.seekStep == s) { Prefs.seekStep = s } }
        "Video decoding" -> decodingNames.forEachIndexed { i, n -> Row1(n, Prefs.engine == i) { Prefs.engine = i } }
    }
    if (which == "Accent colour" || which == "App icon") Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.End) { Chip("Done", true) { leave() } }
}

@Composable
private fun BackTitle(text: String, back: () -> Unit) = Row(Modifier.padding(8.dp, 8.dp, 20.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(48.dp).press(CircleShape, "Back", 0.86f, onClick = back), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_arrow_back), "Back", Modifier.size(24.dp), tint = Paper) }
    Title(text)
}

// ---------------------------------------------------------------- settings

@Composable
private fun PhoneSettings(d: HomeData?, openStyle: () -> Unit, openFolders: () -> Unit, openButtons: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Each choice is one line with its value; the choices open in a sheet, so the page stays short
    var pick by remember { mutableStateOf<String?>(null) }
    pick?.let { which -> PickSheet(which) { pick = null } }
    // Settings to a file and back (to another phone or tablet)
    var backupNote by remember { mutableStateOf("") }
    val saveTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) backupNote = if (SettingsBackup.export(ctx, uri)) "Saved" else "Could not save" }
    val openFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { val wrong = SettingsBackup.import(ctx, uri); if (wrong == null) SettingsBackup.restart(ctx) else backupNote = wrong }
    }
    Page(narrow = true) {
        item { Title("Settings", Modifier.padding(20.dp, 8.dp, 20.dp, 4.dp)) }
        item {
            Group("Look") {
                LinkLine("Theme", themeNames[Prefs.theme]) { pick = "Theme" }
                // Dynamic colour is its own switch, as in other apps: on, it greys the accent out; picking an accent turns it off
                if (wallpaperPossible) SwitchLine("Dynamic colour", Prefs.dynamic) { Prefs.dynamic = it }
                LinkLine("Accent colour", accentName, dim = Prefs.dynamic && wallpaperPossible) { pick = "Accent colour" }
                LinkLine("App icon", remember(pick) { AppIcon.current(ctx).name }) { pick = "App icon" }
                SwitchLine("Frosted glass effect", Prefs.frosted) { Prefs.frosted = it }
                LinkLine("Subtitle style") { openStyle() }
                LinkLine("Player buttons") { openButtons() }
            }
        }
        item {
            Group("Playing") {
                SwitchLine("Play the next video", Prefs.autoNext) { Prefs.autoNext = it }
                SwitchLine("Ask before resuming", Prefs.askResume) { Prefs.askResume = it }
                LinkLine("Preferred audio language", Prefs.soundLanguage.ifEmpty { "Video's own" }) { pick = "Preferred audio language" }
                LinkLine("Seek bar", seekStyles[Prefs.seekStyle]) { pick = "Seek bar" }
                LinkLine("Double tap skips", "${Prefs.seekStep} s") { pick = "Double tap skips" }
                LinkLine("Volume boost", if (Prefs.boostLimit <= 100) "Off" else "${Prefs.boostLimit}%") { pick = "Volume boost" }
                LinkLine("Video decoding", decodingNames[Prefs.engine]) { pick = "Video decoding" }
            }
        }
        item {
            Group("Library") {
                SwitchLine("Ratings and stories from IMDb", Prefs.filmInfo) { Prefs.filmInfo = it }
                if (Prefs.filmInfo) SwitchLine("Posters from the internet", Prefs.realPosters) { Prefs.realPosters = it }
                SwitchLine("Watch statistics", Prefs.statsOn) { Prefs.statsOn = it }
                LinkLine("Hidden folders", if (Prefs.hiddenFolders.isEmpty()) "None" else "${Prefs.hiddenFolders.size}") { openFolders() }
                LinkLine("Export settings", backupNote) { runCatching { saveTo.launch("Pulse Player settings.json") } }
                LinkLine("Import settings") { runCatching { openFrom.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) } }
                LinkLine("Check for updates", if (Update.available != null) "Version ${Update.available?.name}" else Update.withVersion()) {
                    scope.launch { if (Update.available == null) Update.check(force = true); if (Update.available != null) UpdateAsk.open = true }
                }
            }
        }
    }
}

@Composable
private fun ButtonsPage(back: () -> Unit) = Page(narrow = true) {
    item { BackTitle("Player buttons", back) }
    item { Text("Hold and drag to move.", Modifier.padding(22.dp, 0.dp, 22.dp, 14.dp), color = Quiet, fontSize = 14.sp) }
    item { ButtonEditor(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) }
    item { Row(Modifier.fillMaxWidth().padding(20.dp, 18.dp), Arrangement.End) { Chip("Reset", false) { Layout.reset() } } }
}

@Composable
private fun HiddenPage(d: HomeData, back: () -> Unit) = Page(narrow = true) {
    item { BackTitle("Folders", back) }
    item { Text("Switch a folder off to hide it.", Modifier.padding(22.dp, 0.dp, 22.dp, 12.dp), color = Quiet, fontSize = 14.sp) }
    item { FolderSwitches(d.allFolders, Modifier.padding(horizontal = 16.dp).fillMaxWidth()) }
}

@Composable
private fun Group(name: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.arrive(1).padding(16.dp, 10.dp)) {
    Text(name, Modifier.padding(6.dp, 6.dp, 6.dp, 8.dp), color = AccentText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Raised).animateContentSize(Motion.normal()), content = content)
}

@Composable
private fun SwitchLine(name: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().press(RoundedCornerShape(20.dp), depth = 0.98f) { change(!on) }.heightIn(min = 60.dp).padding(18.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f).padding(end = 12.dp), color = Paper, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    androidx.compose.material3.Switch(on, change, thumbContent = { SwapIcon(if (on) R.drawable.ic_check else R.drawable.ic_close, null, 16.dp, if (on) AccentText else Raised) })
}
@Composable
private fun LinkLine(name: String, value: String = "", dim: Boolean = false, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().press(RoundedCornerShape(20.dp), depth = 0.98f, onClick = onClick).heightIn(min = 60.dp).alpha(if (dim) 0.45f else 1f).padding(18.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f), color = Paper, fontSize = 16.sp)
    Text(value, Modifier.padding(start = 12.dp), color = Quiet, fontSize = 14.sp, maxLines = 2)
    Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.padding(start = 4.dp).size(22.dp), tint = Quiet)
}
@Composable
private fun ChipsLine(name: String, chips: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().padding(18.dp, 13.dp)) {
    Text(name, Modifier.padding(bottom = 8.dp), color = Paper, fontSize = 16.sp)
    FlowRow(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { chips() }
}

@Composable
private fun StylePage(back: () -> Unit) {
    var changes by remember { mutableIntStateOf(0) }
    Page(narrow = true) {
        item { BackTitle("Subtitles", back) }
        item {
            Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(26.dp)).background(Color(0xFF3D4A52))) { SubtitleSample(changes) }
        }
        item { Box(Modifier.padding(20.dp, 10.dp)) { SubtitleStyle { changes++ } } }
    }
}

/** The real subtitle view of the player, so the preview cannot differ from the result. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun SubtitleSample(changes: Int) = AndroidView({ c ->
    androidx.media3.ui.SubtitleView(c).apply { setCues(listOf(androidx.media3.common.text.Cue.Builder().setText("This is how your\nsubtitles will look").build())) }
}, Modifier.fillMaxSize()) { v -> if (changes >= 0) styleSubtitles(v) }

/** A colour to choose: round, and a rounded square with a tick once chosen. */
@Composable
private fun AccentSwatch(name: String, fill: androidx.compose.ui.graphics.Brush, on: Boolean, ring: Boolean = false, pick: () -> Unit) {
    val corner by androidx.compose.animation.core.animateDpAsState(if (on) 14.dp else 24.dp, Motion.quick(), label = "corner")
    val shape = RoundedCornerShape(corner.coerceIn(4.dp, 24.dp))
    Box(Modifier.size(48.dp).press(shape, name, 0.85f, onClick = pick).clip(shape).background(fill).then(if (ring) Modifier.border(1.dp, Quiet, shape) else Modifier), contentAlignment = Alignment.Center) {
        AnimatedVisibility(on, enter = Motion.popIn(0.3f), exit = Motion.popOut(0.3f)) {
            Box(Modifier.size(26.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = Color.White) }
        }
    }
}
fun vibrancyName(v: Int) = if (v < 35) "Calm" else if (v > 65) "Vivid" else "Balanced"
