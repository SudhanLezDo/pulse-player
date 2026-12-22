package com.pulseplayer.app

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ---------------------------------------------------------------- pieces for the remote control

/** The focused item grows and turns bright, which can be seen from the sofa. */
@Composable
fun Focusable(
    onClick: () -> Unit, modifier: Modifier = Modifier, shape: CornerBasedShape = RoundedCornerShape(18.dp), color: Color = Raised, focusedColor: Color = Paper,
    grow: Float = 1.05f, onHold: (() -> Unit)? = null, content: @Composable BoxScope.(Boolean) -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) 0.96f else if (focused) grow else 1f, Motion.quick(), label = "focus")
    val t by animateFloatAsState(if (down) 1.2f else if (focused) 0.7f else 0f, Motion.quick(), label = "shape")
    val back by animateColorAsState(if (focused) focusedColor else color, Motion.quickFade(), label = "back")
    // Everything that moves is read while drawing, so a TV does not compose the row again for every frame
    Box(modifier.graphicsLayer { scaleX = scale; scaleY = scale; this.shape = Morph(shape, t); clip = true }.drawBehind { drawRect(back) }.combinedClickable(source, null, onLongClick = onHold, onClick = onClick)) { content(focused) }
}

@Composable
fun PillButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Focusable(onClick, modifier, CircleShape, Glow, Paper) { focused ->
    Text(text, Modifier.padding(horizontal = 22.dp, vertical = 11.dp), color = if (focused) Ink else OnGlow, fontSize = 16.sp, fontWeight = FontWeight.Bold)
}

/** [step]: left and right change the value, as in a TV's own menus. */
@Composable
fun OptionRow(label: String, value: String?, selected: Boolean, modifier: Modifier = Modifier, step: ((Int) -> Unit)? = null, dot: Color? = null, onClick: () -> Unit) {
    val keys = if (step == null) Modifier else Modifier.onPreviewKeyEvent { e ->
        val d = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> return@onPreviewKeyEvent false }
        if (e.type == KeyEventType.KeyDown) step(d)
        true
    }
    Focusable(onClick, modifier.fillMaxWidth().then(keys), RoundedCornerShape(14.dp), if (selected) Glow.copy(alpha = 0.15f) else Color.Transparent, Paper, 1f) { focused ->
        val ink = if (focused) Ink else Paper
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = ink, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (dot != null) Box(Modifier.padding(end = 10.dp).size(16.dp).clip(CircleShape).background(dot))
            if (value != null) Text(if (step != null && focused) "◀  $value  ▶" else value, color = if (focused) Ink else AccentText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (selected) Icon(painterResource(R.drawable.ic_check), "Selected", Modifier.padding(start = 8.dp).pop().size(18.dp), tint = if (focused) Ink else AccentText)
        }
    }
}

// ---------------------------------------------------------------- home: the screen takes the light of the focused film

private sealed interface Place {
    data object Start : Place
    data object Options : Place
    data object Hidden : Place
    data object Buttons : Place
    data class Folder(val dir: File) : Place
    data class Show(val title: String) : Place
    /** All series, all films or all videos. */
    data class All(val kind: Kind) : Place
}
private enum class Kind(val label: String) { SERIES("Series"), MOVIES("Movies"), VIDEOS("All videos") }
/** What the top of the page says about the card in focus. [film]: name, year and whether it is a series, to look it up. */
private data class Spot(val title: String, val detail: String, val film: Triple<String, Int?, Boolean>? = null)

/** What the cards of a page share: where the focus was (to return there), and what happens on it. */
private class Remote(val focus: FocusRequester, var last: String?, val menu: (VideoItem) -> Unit)

@Composable
fun TvHome(refresh: Int, settings: Boolean = false) {
    val stack = remember { mutableStateListOf(if (settings) Place.Options else Place.Start) }
    BackHandler(stack.size > 1) { stack.removeAt(stack.lastIndex) }
    LaunchedEffect(refresh) { Update.check(force = false) }
    val data = rememberHomeData(refresh)
    var held by remember { mutableStateOf<VideoItem?>(null) }
    val places = androidx.compose.runtime.saveable.rememberSaveableStateHolder() // scroll positions
    val spots = remember { HashMap<Place, String>() } // the card that had the focus
    Box(Modifier.fillMaxSize().background(Ink)) {
        AnimatedContent(stack.last() to stack.size, transitionSpec = Motion.pages { targetState.second >= initialState.second }, label = "tv page") { (place, _) ->
            if (data == null) return@AnimatedContent
            val remote = remember(place) { Remote(FocusRequester(), spots[place]) { held = it } }
            DisposableEffect(place) { onDispose { remote.last?.let { spots[place] = it } } }
            places.SaveableStateProvider("$place") { when (place) {
                Place.Start -> TvStart(data, remote) { stack.add(it) }
                Place.Options -> TvOptions { stack.add(it) }
                Place.Hidden -> TvHidden(refresh)
                Place.Buttons -> TvButtons()
                is Place.Folder -> TvFolder(place.dir, data, refresh, remote) { stack.add(it) }
                is Place.Show -> TvShow(data.series.firstOrNull { it.title == place.title }, refresh, remote) { stack.removeAt(stack.lastIndex) }
                is Place.All -> TvAll(place.kind, data, remote) { stack.add(it) }
            } }
        }
    }
    held?.let { v -> TvMenu(v, data?.movies?.any { it.path == v.path } == true) { held = null } }
    SeriesHold.s?.let { s -> TvSeriesMenu(s) { SeriesHold.s = null } }
}

private fun facts(v: VideoItem, folder: Boolean = false) = listOfNotNull(if (v.duration > 0) longTime(v.duration) else null, qualityText(v.height), if (v.size > 0) sizeText(v.size) else null, if (folder) v.folder else null).joinToString("  ·  ")
/** Below a card with the plain name: which episode or year, and the facts. */
private fun short(v: VideoItem) = listOfNotNull(episodeText(v.name) ?: v.name.year?.toString(), facts(v)).joinToString("  ·  ")
private fun plain(r: ResumeEntry, d: HomeData) = d.byPath[r.path] ?: VideoParts.item(r.path, r.dur)
private object VideoParts {
    fun item(path: String, dur: Long = 0): VideoItem {
        val f = File(path); val size = f.length(); val facts = Facts.get(path, size); val name = VideoName.parse(f.nameWithoutExtension, folderName(f.parent.orEmpty()))
        return VideoItem(path, name.text, facts?.first?.takeIf { it > 0 } ?: dur, size, facts?.second ?: 0, f.lastModified() / 1000, name)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TvStart(d: HomeData, remote: Remote, go: (Place) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var spot by remember { mutableStateOf(Spot("", "")) }
    var next by remember { mutableStateOf(spot) }
    val light = remember { { s: Spot -> next = s } }
    LaunchedEffect(next) { if (spot.title.isNotEmpty()) kotlinx.coroutines.delay(170); spot = next } // when the row has nearly come to rest, and not for every card on a long way
    var ask by remember { mutableStateOf<String?>(null) }
    ask?.let { HideDialog(it) { ask = null } }
    var clearing by remember { mutableStateOf(false) }
    if (clearing) ClearRecentDialog({ remote.last = null }) { clearing = false } // the focus then goes to the first row that is left
    // Left on the first card of Continue watching unfolds a "Clear all" before it; leaving it folds it away again
    var clearLeft by remember { mutableStateOf(false) }
    val clearLeftFocus = remember { FocusRequester() }
    // The same at the other end: Right on the last card unfolds it there
    var clearRight by remember { mutableStateOf(false) }
    val clearRightFocus = remember { FocusRequester() }
    // The first card there is; a card that had the focus before wins
    val start = remember(d.recent.isEmpty(), d.series.isEmpty(), d.movies.isEmpty(), d.videos.isEmpty()) {
        when { d.recent.isNotEmpty() -> "r" + d.recent.first().path; d.series.isNotEmpty() -> "s" + d.series.first().title; d.movies.isNotEmpty() -> "m" + d.movies.first().path; d.videos.isNotEmpty() -> "v" + d.videos.first().path; else -> "d" + d.volumes.firstOrNull()?.path }
    }
    val target = remember(start) { remote.last ?: start }
    LaunchedEffect(target) { remote.focus.requestFocusSafely() }
    // Ratings and stories of everything on this page, read before the focus gets there
    LaunchedEffect(d) {
        FilmInfo.warm(ctx, d.recent.mapNotNull { r -> plain(r, d).let { v -> if (v.name.episode != null || d.movies.any { it.path == v.path }) Triple(v.name.title, v.name.year, v.name.episode != null) else null } } +
            d.series.map { Triple(it.title, it.year, true) } + d.movies.map { Triple(it.name.title, it.name.year, false) })
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(48.dp, 26.dp, 48.dp, 0.dp).height(184.dp)) {
            Column(Modifier.weight(1f)) {
                Brand(24.dp, 15.sp, Modifier.padding(bottom = 8.dp))
                // Fade through: the old text leaves quickly, the new one follows and glides up a little. Never an empty moment,
                // and two cards with the same title keep it still and change only the line below
                AnimatedContent(spot, Modifier.fillMaxSize(), { EnterTransition.None togetherWith ExitTransition.None using null }, contentKey = { it.title }, label = "spot") { spot ->
                    val here = transition.targetState == EnterExitState.Visible
                    val shown = transition.animateFloat({ if (targetState == EnterExitState.Visible) tween(260, 50, FastOutSlowInEasing) else tween(110) }, label = "shown") { if (it == EnterExitState.Visible) 1f else 0f }
                    // ModulateAlpha: fading through an extra layer as wide as the screen costs a TV half of its time per picture
                    Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha; alpha = shown.value; if (here) translationY = (1 - shown.value) * 10.dp.toPx() }) {
                    // Asked only when the focus rests here, not for every card on the way
                    var rests by remember { mutableStateOf(false) }
                    // Title first, the block below it two pictures later (all still invisible then): together they were one late picture per step
                    var more by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { withFrameNanos { }; more = true; kotlinx.coroutines.delay(400); rests = true }
                    val known = spot.film?.let { FilmInfo.peek(it.first, it.second, it.third) } != null
                    val film = if ((rests || known) && spot.film != null) rememberFilm(spot.film.first, spot.film.second, spot.film.third) else null
                    Column(Modifier.fillMaxWidth()) {
                        Text(film?.name?.ifEmpty { null } ?: spot.title, color = Paper, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, lineHeight = 36.sp)
                        Text(spot.detail, Modifier.padding(top = 3.dp), color = Quiet, fontSize = 15.sp, maxLines = 1)
                        val atOnce = remember { known }
                        AnimatedVisibility(film != null && more, enter = if (atOnce) EnterTransition.None else fadeIn(Motion.fade()), exit = fadeOut(Motion.quickFade())) { film?.let { f -> Column(Modifier.widthIn(max = 720.dp)) {
                            Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (f.rating.isNotEmpty()) { Icon(painterResource(R.drawable.ic_star), null, Modifier.size(16.dp), tint = Glow); Text(f.rating + " IMDb", Modifier.padding(start = 4.dp, end = 12.dp), color = Paper, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                                Text(f.genres, color = Quiet, fontSize = 14.sp, maxLines = 1)
                            }
                            if (f.about.isNotEmpty()) Text(f.about, Modifier.padding(top = 3.dp), color = Paper.copy(alpha = 0.82f), fontSize = 14.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        } } }
                    }
                    }
                }
            }
            Update.available?.let { u -> PillButton(Update.status.ifEmpty { "Update to ${u.name}" }, Modifier.padding(end = 10.dp)) { scope.launch { Update.install(ctx) } } }
            TvRound(R.drawable.ic_settings, "Settings") { go(Place.Options) }
        }
        // The focused row always moves up to just below the spotlight: nothing of the row above it stays in view
        // The rows below and above are built before the focus moves there; building one on the step itself made a late picture
        val rows = rememberLazyListState(androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(ahead = 640.dp, behind = 320.dp))
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = (maxHeight - 236.dp).coerceAtLeast(40.dp) // so that the last row can come up too
        CompositionLocalProvider(LocalRows provides rows, androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides OnlyIfHidden) {
        LazyColumn(Modifier.fillMaxSize(), state = rows, contentPadding = PaddingValues(bottom = room)) {
            if (d.recent.isNotEmpty()) shelf("Continue watching", 0, null, Resume.clearing) {
                item(key = "clearLeft") {
                    androidx.compose.animation.AnimatedVisibility(visible = clearLeft, enter = expandHorizontally(Motion.normal(), Alignment.Start) + fadeIn(tween(200, 80)), exit = shrinkHorizontally(Motion.quick(), Alignment.Start) + fadeOut(tween(120))) {
                        // Folds away only after it really had the focus: the first report, before it gets it, is "not focused"
                        var had by remember { mutableStateOf(false) }
                        // Once unfolded, the row glides so the whole pill is in view (it was half outside on the right)
                        val seen = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                        LaunchedEffect(Unit) { kotlinx.coroutines.delay(300); runCatching { seen.bringIntoView() } }
                        Box(Modifier.bringIntoViewRequester(seen).focusRequester(clearLeftFocus).onFocusChanged { if (it.hasFocus) had = true else if (had) clearLeft = false }) { TvPill("Clear all", R.drawable.ic_delete) { clearing = true } }
                    }
                }
                items(d.recent, key = { it.path }) { r ->
                    val v = plain(r, d)
                    val lead = r == d.recent.first()
                    val tail = r == d.recent.last()
                    TvCard("r" + r.path, remote, target, r.path, v.name.title, listOfNotNull(episodeText(v.name), "${longTime(r.dur - r.pos)} left").joinToString("  ·  "), r.pos.toFloat() / r.dur.coerceAtLeast(1),
                        modifier = Modifier.width(212.dp).onPreviewKeyEvent { e ->
                            val left = e.key == Key.DirectionLeft && lead; val right = e.key == Key.DirectionRight && tail
                            if (!left && !right) return@onPreviewKeyEvent false
                            if (e.type == KeyEventType.KeyDown) scope.launch {
                                if (left) clearLeft = true else clearRight = true
                                withFrameNanos { }; withFrameNanos { }
                                runCatching { (if (left) clearLeftFocus else clearRightFocus).requestFocus() }
                            }
                            true
                        }, onHold = { remote.menu(v) }, onFocus = { light(Spot(v.name.title, listOfNotNull(episodeText(v.name), "${longTime(r.dur - r.pos)} left", qualityText(v.height), v.folder).joinToString("  ·  "), if (v.name.episode != null || d.movies.any { it.path == v.path }) Triple(v.name.title, v.name.year, v.name.episode != null) else null)) }) { PlayerActivity.open(ctx, r.path) }
                }
                item(key = "clearRight") {
                    // At the right end no widening: it appears at full size and the row glides to it in one movement (widening and then gliding looked laggy)
                    androidx.compose.animation.AnimatedVisibility(visible = clearRight, enter = fadeIn(tween(220)) + scaleIn(tween(260, easing = FastOutSlowInEasing), 0.85f), exit = shrinkHorizontally(Motion.quick(), Alignment.Start) + fadeOut(tween(120))) {
                        // Folds away only after it really had the focus: the first report, before it gets it, is "not focused"
                        var had by remember { mutableStateOf(false) }
                        // Once unfolded, the row glides so the whole pill is in view (it was half outside on the right)
                        val seen = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { seen.bringIntoView() } }
                        Box(Modifier.bringIntoViewRequester(seen).focusRequester(clearRightFocus).onFocusChanged { if (it.hasFocus) had = true else if (had) clearRight = false }) { TvPill("Clear all", R.drawable.ic_delete) { clearing = true } }
                    }
                }
            }
            if (d.series.isNotEmpty()) part("Series", d.series, { "s" + it.title }, Prefs.tvSeries, { go(Place.All(Kind.SERIES)) }) { s, m ->
                TvCard("s" + s.title, remote, target, s.next.path, s.title, s.count, modifier = m, onHold = { SeriesHold.s = s }, onFocus = { light(Spot(s.title, listOfNotNull(if (s.seasons > 1) "${s.seasons} seasons" else null, s.count, sizeText(s.episodes.sumOf { it.size })).joinToString("  ·  "), Triple(s.title, s.year, true))) }) { go(Place.Show(s.title)) }
            }
            if (d.movies.isNotEmpty()) part("Movies", d.movies, { "m" + it.path }, Prefs.tvMovies, { go(Place.All(Kind.MOVIES)) }) { v, m ->
                TvCard("m" + v.path, remote, target, v.path, v.name.title, listOfNotNull(v.name.year?.toString(), if (v.duration > 0) longTime(v.duration) else null).joinToString("  ·  "), seen(v.path), m, onHold = { remote.menu(v) }, onFocus = { light(Spot(v.name.title, listOfNotNull(v.name.year?.toString(), facts(v)).joinToString("  ·  "), Triple(v.name.title, v.name.year, false))) }) { PlayerActivity.open(ctx, v.path) }
            }
            if (d.videos.isNotEmpty()) part("All videos", d.videos, { "v" + it.path }, Prefs.tvVideos, { go(Place.All(Kind.VIDEOS)) }) { v, m ->
                TvCard("v" + v.path, remote, target, v.path, v.name.title, short(v), seen(v.path), m, onHold = { remote.menu(v) }, onFocus = { light(Spot(v.name.title, listOfNotNull(episodeText(v.name), facts(v, true)).joinToString("  ·  "), if (v.name.episode != null || d.movies.any { it.path == v.path }) Triple(v.name.title, v.name.year, v.name.episode != null) else null)) }) { PlayerActivity.open(ctx, v.path) }
            }
            if (d.folders.isNotEmpty()) shelf("Folders", 0, null) {
                items(d.folders, key = { it.first }) { (dir, videos) -> TvFolderCard("f" + dir, remote, target, dir, videos, { light(Spot(niceFolder(dir), folderLine(videos))) }, { ask = dir }) { go(Place.Folder(File(dir))) } }
            }
            shelf("Drives", 0, null) {
                items(d.volumes, key = { it.path }) { v -> TvDrive("d" + v.path, remote, target, v, { light(Spot(v.name, "")) }) { go(Place.Folder(File(v.path))) } }
            }
        }
        }
        }
    }
}
private fun seen(path: String) = Resume.get(path)?.let { it.pos.toFloat() / it.dur.coerceAtLeast(1) } ?: 0f
private fun folderLine(videos: List<VideoItem>) = listOfNotNull(if (videos.size == 1) "1 video" else "${videos.size} videos", sizeText(videos.sumOf { it.size })).joinToString("  ·  ")

/** A row of cards. With [all], the last card opens the page with every one of them. */
private val LocalRows = compositionLocalOf<androidx.compose.foundation.lazy.LazyListState?> { null }

/** When the focus enters this row, the row (by its [key] in the page) moves to the top of the page. */
@Composable
private fun Modifier.snapRow(key: String): Modifier {
    val rows = LocalRows.current ?: return this
    val scope = rememberCoroutineScope()
    return onFocusChanged { f ->
        if (!f.hasFocus) return@onFocusChanged
        val i = rows.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.index ?: return@onFocusChanged
        if (rows.firstVisibleItemIndex != i || rows.firstVisibleItemScrollOffset != 0) scope.launch { rows.animateScrollToItem(i) }
    }
}

/** The page itself moves only for something that is not fully in view; [snapRow] does the rest. A TV's default moves it on every step sideways. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private object OnlyIfHidden : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
        if (offset < 0f) offset else if (offset + size > containerSize) minOf(offset, offset + size - containerSize) else 0f
}

/**
 * Like Google TV: the focused card keeps its place at the start of the row and the row glides under it on every press,
 * instead of the focus walking to the edge and the row then jumping along.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun pivot(): androidx.compose.foundation.gestures.BringIntoViewSpec {
    val lead = with(androidx.compose.ui.platform.LocalDensity.current) { 44.dp.toPx() }
    return remember(lead) {
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            @Suppress("OVERRIDE_DEPRECATION")
            override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> = androidx.compose.animation.core.spring(stiffness = 500f, dampingRatio = 1f)
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - lead
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun LazyListScope.shelf(name: String, count: Int, all: (() -> Unit)?, leaving: Boolean = false, content: LazyListScope.() -> Unit) = item(key = "shelf$name") {
    // Leaving (Clear all): the row slides away and fades; the rows below then glide up
    val gone by animateFloatAsState(if (leaving) 1f else 0f, Motion.normal(), label = "leave")
    Column(Modifier.animateItem(fadeInSpec = null, placementSpec = Motion.normal(), fadeOutSpec = null).graphicsLayer { alpha = 1f - gone; translationX = -gone * size.width * 0.3f }) {
    TvHead(name, count)
    CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides pivot()) {
    // The cards next to the visible ones are ready before they glide in
    val row = rememberLazyListState(androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(ahead = 480.dp, behind = 480.dp))
    LazyRow(Modifier.arrive(1).snapRow("shelf$name"), row, contentPadding = PaddingValues(horizontal = 44.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
        if (all != null) item(key = "all") { TvShowAll(all) }
    }
    }
    }
}

/** Everything of one kind: in one long row, or below each other when the user wants to see all of it ([whole]). */
private fun <T : Any> LazyListScope.part(name: String, list: List<T>, key: (T) -> String, whole: Boolean, all: () -> Unit, card: @Composable (T, Modifier) -> Unit) {
    if (!whole) { shelf(name, list.size, all) { items(list, key = key) { card(it, Modifier.width(212.dp)) } }; return }
    item(key = "head$name") { Box(Modifier.animateItem(fadeInSpec = null, placementSpec = Motion.normal(), fadeOutSpec = null)) { TvHead(name, list.size) } }
    val n = Prefs.tvColumns
    items(list.chunked(n), key = { "$n" + key(it.first()) }) { line ->
        // The first line brings its heading along; the lines after it scroll as usual
        val first = line.first() == list.first()
        Row((if (first) Modifier.snapRow("head$name") else Modifier).animateItem(fadeInSpec = null, placementSpec = Motion.normal(), fadeOutSpec = null).padding(horizontal = 44.dp, vertical = 5.dp), Arrangement.spacedBy(8.dp)) {
            line.forEach { card(it, Modifier.weight(1f)) }
            repeat(n - line.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
@Composable
private fun TvHead(name: String, count: Int) = Row(Modifier.arrive().padding(48.dp, 14.dp, 48.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, color = Paper, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    if (count > 0) Text("$count", Modifier.padding(start = 8.dp), color = Quiet, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun TvRound(icon: Int, name: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Focusable(onClick, modifier, CircleShape, Raised) { f -> SwapIcon(icon, name, 20.dp, if (f) Ink else Paper, Modifier.padding(11.dp)) }

/**
 * The frame of every card: the picture keeps its shape and grows, and a bright line runs around it with a little air.
 * The corners of line and picture have the same centre, so nothing is cut off.
 */
private fun size2(whole: Float, line: Float) = whole - line
@Composable
private fun TvFrame(id: String, remote: Remote, target: String, modifier: Modifier, onHold: (() -> Unit)?, onFocus: () -> Unit, onClick: () -> Unit, text: @Composable ColumnScope.(Boolean) -> Unit, picture: @Composable BoxScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val on by source.collectIsFocusedAsState()
    val down by source.collectIsPressedAsState()
    val size by animateFloatAsState(if (down) 0.97f else if (on) 1.05f else 1f, Motion.quick(), label = "card")
    val line by animateFloatAsState(if (on) 1f else 0f, Motion.quickFade(), label = "line")
    val bright = Paper
    val m = if (id == target) modifier.focusRequester(remote.focus) else modifier
    Column(
        m.onFocusChanged { if (it.isFocused) { remote.last = id; onFocus() } }.graphicsLayer { scaleX = size; scaleY = size }
            .onPreviewKeyEvent { e -> if (e.key == Key.Menu && onHold != null) { if (e.type == KeyEventType.KeyUp) onHold(); true } else false }
            .combinedClickable(source, null, onLongClick = onHold, onClick = onClick)
    ) {
        Box(Modifier.fillMaxWidth().drawBehind {
            if (line > 0f) { val w = 2.5.dp.toPx(); drawRoundRect(bright, androidx.compose.ui.geometry.Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size2(this.size.width, w), size2(this.size.height, w)), androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()), androidx.compose.ui.graphics.drawscope.Stroke(w), line.coerceIn(0f, 1f)) }
        }.padding(5.dp).aspectRatio(16f / 9).clip(RoundedCornerShape(14.dp)).background(Raised), content = picture)
        Column(Modifier.padding(9.dp, 3.dp, 9.dp, 6.dp)) { text(on) }
    }
}

@Composable
private fun TvCard(id: String, remote: Remote, target: String, path: String, title: String, detail: String, seen: Float = 0f, modifier: Modifier = Modifier.width(212.dp), badge: String? = null, done: Boolean = false, lines: Int = 1, onHold: (() -> Unit)? = null, onFocus: () -> Unit = {}, onClick: () -> Unit) =
    TvFrame(id, remote, target, modifier, onHold, onFocus, onClick, { on ->
        Text(title, color = if (on) Paper else Paper.copy(alpha = 0.82f), fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = lines, overflow = TextOverflow.Ellipsis)
        Text(detail, Modifier.padding(top = 1.dp), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }) {
        Thumb(path, Modifier.fillMaxSize())
        if (badge != null) Text(badge, Modifier.padding(8.dp).clip(CircleShape).background(Color(0xB3000000)).padding(8.dp, 2.dp), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        if (done) Icon(painterResource(R.drawable.ic_check), "Watched", Modifier.align(Alignment.TopEnd).padding(8.dp).clip(CircleShape).background(Color(0xB3000000)).padding(3.dp).size(14.dp), tint = Glow)
        if (seen > 0) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(9.dp).height(4.dp).clip(CircleShape).background(Color(0x99000000))) { Box(Modifier.fillMaxWidth(filled(seen)).fillMaxHeight().background(Glow)) }
    }

@Composable
private fun TvFolderCard(id: String, remote: Remote, target: String, dir: String, videos: List<VideoItem>, onFocus: () -> Unit, onHold: (() -> Unit)?, modifier: Modifier = Modifier.width(212.dp), onClick: () -> Unit) =
    TvFrame(id, remote, target, modifier, onHold, onFocus, onClick, { on ->
        Text(niceFolder(dir), color = if (on) Paper else Paper.copy(alpha = 0.82f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(folderLine(videos), Modifier.padding(top = 1.dp), color = Quiet, fontSize = 12.sp, maxLines = 1)
    }) {
        if (videos.size > 2) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(3.dp)) {
            Thumb(videos[0].path, Modifier.weight(2f).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(3.dp)) { Thumb(videos[1].path, Modifier.weight(1f).fillMaxWidth()); Thumb(videos[2].path, Modifier.weight(1f).fillMaxWidth()) }
        } else if (videos.isNotEmpty()) Thumb(videos[0].path, Modifier.fillMaxSize())
        Icon(painterResource(R.drawable.ic_folder), null, Modifier.padding(8.dp).clip(CircleShape).background(Color(0xB3000000)).padding(5.dp).size(14.dp), tint = Glow)
    }

@Composable
private fun TvDrive(id: String, remote: Remote, target: String, v: Volume, onFocus: () -> Unit, onClick: () -> Unit) {
    val space = remember(v.path) { runCatching { android.os.StatFs(v.path).let { it.availableBytes to it.totalBytes } }.getOrNull() }
    Focusable(onClick, (if (id == target) Modifier.focusRequester(remote.focus) else Modifier).width(250.dp).onFocusChanged { if (it.hasFocus) { remote.last = id; onFocus() } }) { on ->
        Row(Modifier.padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(if (v.removable) R.drawable.ic_usb else R.drawable.ic_hard_drive), null, Modifier.size(24.dp), tint = if (on) Ink else AccentText)
            Column(Modifier.padding(start = 14.dp)) {
                Text(v.name, color = if (on) Ink else Paper, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (space != null) Text("${sizeText(space.first)} free of ${sizeText(space.second)}", color = if (on) Ink.copy(alpha = 0.7f) else Quiet, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun TvShowAll(onClick: () -> Unit) = TvPill("Show all", R.drawable.ic_chevron_right, onClick)
/** A pill at the end of a row, in the middle of the cards' height. */
@Composable
private fun TvPill(text: String, icon: Int, onClick: () -> Unit) = Box(Modifier.padding(5.dp).height(114.dp), contentAlignment = Alignment.Center) {
    Focusable(onClick, Modifier, CircleShape, Raised) { on -> Row(Modifier.padding(18.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) { Text(text, color = if (on) Ink else Paper, fontSize = 14.sp, fontWeight = FontWeight.SemiBold); Icon(painterResource(icon), null, Modifier.padding(start = 4.dp).size(18.dp), tint = if (on) Ink else Quiet) } }
}

// ---------------------------------------------------------------- pages with many cards

/** Name of the page, and the buttons for its look. */
@Composable
private fun TvTitle(name: String, detail: String, sort: Boolean) {
    var sorting by remember { mutableStateOf(false) }
    if (sorting) TvSort { sorting = false }
    Row(Modifier.fillMaxWidth().padding(5.dp, 24.dp, 5.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Paper, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, Modifier.padding(top = 2.dp), color = Quiet, fontSize = 14.sp, maxLines = 1)
        }
        TvRound(if (Prefs.tvView == 0) R.drawable.ic_grid_view else R.drawable.ic_view_list, if (Prefs.tvView == 0) "Show as cards" else "Show as list", Modifier.padding(end = 10.dp)) { Prefs.tvView = 1 - Prefs.tvView }
        if (sort) TvRound(R.drawable.ic_sort, "Sort and view") { sorting = true }
    }
}

@Composable
private fun TvSort(close: () -> Unit) = Sheet("Sort and view", close) { leave ->
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusSafely() }
    val names = listOf("Name", "Date", "Size", "Length")
    val ends = listOf("A to Z" to "Z to A", "Oldest first" to "Newest first", "Smallest first" to "Largest first", "Shortest first" to "Longest first")
    fun turn(by: Int) { Prefs.sortBy = (Prefs.sortBy + by + 4) % 4; Prefs.sortDown = Prefs.sortBy != 0 }
    OptionRow("Sort by", names[Prefs.sortBy], false, Modifier.focusRequester(focus), { turn(it) }) { turn(1) }
    OptionRow("Order", if (Prefs.sortDown) ends[Prefs.sortBy].second else ends[Prefs.sortBy].first, false, step = { Prefs.sortDown = !Prefs.sortDown }) { Prefs.sortDown = !Prefs.sortDown }
    OptionRow("View", if (Prefs.tvView == 0) "List" else "Cards", false, step = { Prefs.tvView = 1 - Prefs.tvView }) { Prefs.tvView = 1 - Prefs.tvView }
    if (Prefs.tvView == 1) OptionRow("Cards in a row", "${Prefs.tvColumns}", false, step = { Prefs.tvColumns = (Prefs.tvColumns + it).coerceIn(3, 6) }) { Prefs.tvColumns = if (Prefs.tvColumns >= 6) 3 else Prefs.tvColumns + 1 }
    OptionRow("Done", null, false) { leave() }
}

/** Cards or a list, with headings in between. */
@Composable
private fun TvGrid(top: androidx.compose.ui.unit.Dp = 0.dp, content: androidx.compose.foundation.lazy.grid.LazyGridScope.(Int) -> Unit) {
    val n = if (Prefs.tvView == 0) 1 else Prefs.tvColumns
    LazyVerticalGrid(GridCells.Fixed(n), Modifier.fillMaxSize(), contentPadding = PaddingValues(44.dp, top, 44.dp, 40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(if (n == 1) 4.dp else 8.dp)) { content(n) }
}
private fun androidx.compose.foundation.lazy.grid.LazyGridScope.wide(key: String, content: @Composable () -> Unit) = item(key = key, span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { content() }
@Composable private fun TvHeading(text: String) = Text(text, Modifier.padding(5.dp, 12.dp, 5.dp, 2.dp), color = Paper, fontSize = 17.sp, fontWeight = FontWeight.Bold)

/** One video, as a card or as a line with everything about it. */
@Composable
private fun TvVideo(v: VideoItem, title: String, detail: String, remote: Remote, target: String, list: Boolean, badge: String? = null, done: Boolean = false, seen: Float = seen(v.path)) {
    val ctx = LocalContext.current
    val open = { PlayerActivity.open(ctx, v.path) }
    if (!list) { TvCard("v" + v.path, remote, target, v.path, title, detail, seen, Modifier.fillMaxWidth(), badge, done, 2, { remote.menu(v) }, {}, open); return }
    val id = "v" + v.path
    Focusable(open, (if (id == target) Modifier.focusRequester(remote.focus) else Modifier).fillMaxWidth().onFocusChanged { if (it.hasFocus) remote.last = id }.onPreviewKeyEvent { e -> if (e.key == Key.Menu) { if (e.type == KeyEventType.KeyUp) remote.menu(v); true } else false }, RoundedCornerShape(18.dp), Color.Transparent, RaisedMore, 1f, { remote.menu(v) }) { on ->
        // A calm highlight: a white bar as wide as the screen flashes when the focus moves down a list
        Row((if (on) Modifier.border(2.5.dp, Paper, RoundedCornerShape(18.dp)) else Modifier).fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(124.dp, 70.dp).clip(RoundedCornerShape(11.dp))) {
                Thumb(v.path, Modifier.fillMaxSize())
                if (seen > 0) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(7.dp).height(3.dp).clip(CircleShape).background(Color(0x99000000))) { Box(Modifier.fillMaxWidth(filled(seen)).fillMaxHeight().background(Glow)) }
            }
            Column(Modifier.weight(1f).padding(horizontal = 18.dp)) {
                Text(title, color = Paper, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(detail, Modifier.padding(top = 3.dp), color = Quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (done) Icon(painterResource(R.drawable.ic_check), "Watched", Modifier.padding(end = 10.dp).size(20.dp), tint = AccentText)
        }
    }
}

@Composable
private fun TvAll(kind: Kind, d: HomeData, remote: Remote, go: (Place) -> Unit) {
    val videos = remember(d, kind, Prefs.sortBy, Prefs.sortDown) { Library.sort(if (kind == Kind.MOVIES) d.movies else d.videos) }
    val start = if (kind == Kind.SERIES) "s" + d.series.firstOrNull()?.title else "v" + videos.firstOrNull()?.path
    val target = remember { remote.last ?: start }
    LaunchedEffect(Unit) { remote.focus.requestFocusSafely() }
    TvGrid { n ->
        wide("title") { TvTitle(kind.label, if (kind == Kind.SERIES) "${d.series.size}" else folderLine(videos), kind != Kind.SERIES) }
        if (kind == Kind.SERIES) items(d.series, key = { it.title }, span = { androidx.compose.foundation.lazy.grid.GridItemSpan(1) }) { s ->
            if (n > 1) TvCard("s" + s.title, remote, target, s.next.path, s.title, s.count, modifier = Modifier.fillMaxWidth(), onHold = { SeriesHold.s = s }) { go(Place.Show(s.title)) }
            else OptionRow(s.title, s.count, false, if ("s" + s.title == target) Modifier.focusRequester(remote.focus) else Modifier) { go(Place.Show(s.title)) }
        } else items(videos, key = { it.path }) { v -> TvVideo(v, if (kind == Kind.MOVIES || n > 1) v.name.title else v.title, if (kind == Kind.MOVIES || n > 1) short(v) else facts(v, true), remote, target, n == 1) }
    }
}

@Composable
private fun TvShow(show: Series?, refresh: Int, remote: Remote, gone: () -> Unit) {
    if (show == null) { LaunchedEffect(Unit) { gone() }; return }
    val next = remember(show, refresh) { show.next }
    val film = rememberFilm(show.title, remember(show) { show.year }, true)
    val target = remember(show.title) { "v" + next.path } // always the episode that comes next
    LaunchedEffect(Unit) { remote.focus.requestFocusSafely() }
    // The name and the story stay in place; only the episodes below them move
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 44.dp)) {
            TvTitle(show.title, listOfNotNull(if (show.seasons > 1) "${show.seasons} seasons" else null, show.count, longTime(show.episodes.sumOf { it.duration }).takeIf { show.episodes.all { e -> e.duration > 0 } }, sizeText(show.episodes.sumOf { it.size })).joinToString("  ·  "), false)
            if (film != null) FilmFacts(film, Modifier.padding(5.dp, 0.dp, 5.dp, 4.dp).widthIn(max = 760.dp))
        }
        Box(Modifier.weight(1f)) {
            TvGrid(top = 12.dp) { n ->
                show.episodes.groupBy { it.name.season }.forEach { (season, list) ->
                    if (show.seasons > 1) wide("season$season") { TvHeading("Season ${season ?: 1}") }
                    items(list, key = { it.path }) { v ->
                        val name = film?.episodes?.get("${v.name.season ?: 1}:${v.name.episode}")
                        // "E3" says which episode it is; a bare number in a corner did not
                        val detail = (if (name != null) "E${v.name.episode}  ·  " else "") + facts(v)
                        TvVideo(v, name ?: "Episode ${v.name.episode}", detail, remote, target, n == 1, null, remember(refresh) { Seen.finished(v.path) }, remember(refresh) { seen(v.path) })
                    }
                }
            }
        }
    }
}

@Composable
private fun TvFolder(dir: File, d: HomeData, refresh: Int, remote: Remote, go: (Place) -> Unit) {
    val entries by produceState<List<Entry>?>(null, dir, refresh, Resume.edits) { value = withContext(Dispatchers.IO) { Library.list(dir, d.byPath.keys) } }
    val all = entries ?: return
    val folders = all.filter { it.isDir && !Prefs.isHidden(it.file.path) }
    val videos = remember(all, d, Prefs.sortBy, Prefs.sortDown) { Library.sort(all.filter { !it.isDir }.map { d.byPath[it.file.path] ?: VideoParts.item(it.file.path) }) }
    val target = remember(dir) { remote.last ?: videos.firstOrNull()?.let { "v" + it.path } ?: ("f" + folders.firstOrNull()?.file?.path) }
    LaunchedEffect(dir) { remote.focus.requestFocusSafely() }
    TvGrid { n ->
        wide("title") { TvTitle(niceFolder(dir.path), if (videos.isEmpty()) "" else folderLine(videos), true) }
        if (all.isEmpty()) wide("empty") { Text("No videos in this folder.", Modifier.padding(5.dp), color = Quiet, fontSize = 16.sp) }
        // The videos of this folder first: they are what it was opened for
        items(videos, key = { it.path }) { v -> TvVideo(v, if (n == 1) v.title else v.name.title, if (n == 1) facts(v) else short(v), remote, target, n == 1) }
        if (folders.isNotEmpty()) {
            if (videos.isNotEmpty()) wide("folders") { TvHeading("Folders") }
            items(folders, key = { "f" + it.file.path }) { e ->
                val inside = remember(d, e) { d.videos.filter { it.path.startsWith(e.file.path + "/") } }
                if (n > 1) TvFolderCard("f" + e.file.path, remote, target, e.file.path, inside, {}, null, Modifier.fillMaxWidth()) { go(Place.Folder(e.file)) }
                else OptionRow(niceFolder(e.file.path), folderLine(inside), false, if ("f" + e.file.path == target) Modifier.focusRequester(remote.focus) else Modifier) { go(Place.Folder(e.file)) }
            }
        }
    }
}

// ---------------------------------------------------------------- hold OK on a video

private enum class Ask { MENU, RENAME, DELETE, DETAILS }

@Composable
private fun TvSeriesMenu(s: Series, close: () -> Unit) = Sheet(null, close) { leave ->
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(Ask.MENU) }
    var wrong by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember(step) { FocusRequester() }
    LaunchedEffect(step) { focus.requestFocusSafely() }
    fun change(to: Ask) { if (VideoFiles.allowed(ctx)) { wrong = null; step = to } else wrong = "Allow file access for Pulse Player in the TV's settings first." }
    Text(s.title, color = Paper, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(listOfNotNull(s.count, sizeText(s.episodes.sumOf { it.size })).joinToString("  ·  "), Modifier.padding(top = 3.dp, bottom = 12.dp), color = Quiet, fontSize = 13.sp)
    rememberFilm(s.title, s.year, true)?.let { FilmFacts(it, Modifier.padding(bottom = 10.dp)) } // IMDb rating and story, as for a film
    wrong?.let { Text(it, Modifier.padding(bottom = 10.dp), color = AccentText, fontSize = 14.sp) }
    when (step) {
        Ask.RENAME -> {
            var text by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(s.title, androidx.compose.ui.text.TextRange(s.title.length))) }
            fun save() { if (busy) return; busy = true; scope.launch { val (n, w) = VideoFiles.renameSeries(ctx, s.episodes, s.title, text.text); wrong = w; busy = false; if (w == null && n > 0) leave() } }
            androidx.compose.foundation.text.BasicTextField(
                text, { text = it.copy(text = it.text.replace('\n', ' ')) }, Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(16.dp)).background(RaisedMore).padding(16.dp, 13.dp), maxLines = 3,
                textStyle = androidx.compose.ui.text.TextStyle(color = Paper, fontSize = 16.sp), cursorBrush = androidx.compose.ui.graphics.SolidColor(AccentText),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done), keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() })
            )
            OptionRow("Rename", null, false) { save() }
            OptionRow("Cancel", null, false) { step = Ask.MENU }
        }
        Ask.DELETE -> {
            Text("Delete all ${s.episodes.size} episodes?", Modifier.padding(bottom = 10.dp), color = Paper, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            OptionRow("Cancel", null, false, Modifier.focusRequester(focus)) { step = Ask.MENU }
            OptionRow("Delete", null, false) { if (!busy) { busy = true; scope.launch { val left = VideoFiles.deleteSeries(ctx, s.episodes); busy = false; if (left == 0) leave() else wrong = "$left episodes could not be deleted." } } }
        }
        else -> {
            val next = s.next
            OptionRow("Play " + (episodeText(next.name) ?: "next episode"), null, false, Modifier.focusRequester(focus)) { leave(); PlayerActivity.open(ctx, next.path) }
            OptionRow("Start from the first episode", null, false) { leave(); Resume.forget(s.episodes.first().path); PlayerActivity.open(ctx, s.episodes.first().path) }
            OptionRow("Rename series", null, false) { change(Ask.RENAME) }
            OptionRow("Delete series", null, false) { change(Ask.DELETE) }
        }
    }
}

@Composable
private fun TvMenu(v: VideoItem, isFilm: Boolean, close: () -> Unit) = Sheet(null, close) { leave ->
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(Ask.MENU) }
    var wrong by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val place = remember { Resume.get(v.path) }
    val focus = remember(step) { FocusRequester() }
    LaunchedEffect(step) { focus.requestFocusSafely() }
    fun change(to: Ask) { if (VideoFiles.allowed(ctx)) { wrong = null; step = to } else wrong = "Allow file access for Pulse Player in the TV's settings first." }
    Text(v.title, color = Paper, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(facts(v, true), Modifier.padding(top = 3.dp, bottom = 12.dp), color = Quiet, fontSize = 13.sp, maxLines = 2)
    (if (isFilm) rememberFilm(v.name.title, v.name.year, false) else null)?.let { FilmFacts(it, Modifier.padding(bottom = 10.dp)) }
    wrong?.let { Text(it, Modifier.padding(bottom = 10.dp), color = AccentText, fontSize = 14.sp) }
    when (step) {
        Ask.MENU -> {
            OptionRow(if (place != null) "Resume" else "Play", place?.let { formatTime(it.pos) }, false, Modifier.focusRequester(focus)) { leave(); PlayerActivity.open(ctx, v.path) }
            if (place != null) OptionRow("Start over", null, false) { leave(); Resume.forget(v.path); PlayerActivity.open(ctx, v.path) }
            if (place != null && place.time > 0) OptionRow("Remove from Continue watching", null, false) { leave(); Resume.unlist(v.path) }
            OptionRow("Media details", null, false) { step = Ask.DETAILS }
            OptionRow("Rename", null, false) { change(Ask.RENAME) }
            OptionRow("Delete", null, false) { change(Ask.DELETE) }
        }
        Ask.DETAILS -> {
            val all = rememberDetails(v.path)
            if (all == null) Text("Reading…", Modifier.padding(vertical = 12.dp), color = Quiet, fontSize = 14.sp)
            // Every line can take the focus, so the arrows scroll through all of it
            val top = remember { FocusRequester() }
            all?.forEachIndexed { n, f ->
                Text(f.title, Modifier.padding(14.dp, 10.dp, 0.dp, 2.dp), color = AccentText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                f.lines.forEachIndexed { i, (k, x) ->
                    val m = if (n == 0 && i == 0) Modifier.focusRequester(top) else Modifier
                    if (x.length > 30) OptionRow("$k: $x", null, false, m) {} else OptionRow(k, x, false, m) {}
                }
            }
            LaunchedEffect(all != null) { if (all != null) top.requestFocusSafely() }
            OptionRow("Done", null, false, Modifier.focusRequester(focus)) { leave() }
        }
        Ask.RENAME -> {
            val name = remember { File(v.path).nameWithoutExtension }
            var text by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(name, androidx.compose.ui.text.TextRange(name.length))) }
            fun save() { if (busy) return; busy = true; scope.launch { wrong = VideoFiles.rename(ctx, v.path, text.text); busy = false; if (wrong == null) leave() } }
            androidx.compose.foundation.text.BasicTextField(
                text, { text = it.copy(text = it.text.replace('\n', ' ')) }, Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(16.dp)).background(RaisedMore).padding(16.dp, 13.dp), maxLines = 4,
                textStyle = androidx.compose.ui.text.TextStyle(color = Paper, fontSize = 16.sp), cursorBrush = androidx.compose.ui.graphics.SolidColor(AccentText),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done), keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() })
            )
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp, Alignment.End)) { Chip("Cancel", false) { step = Ask.MENU }; Chip("Rename", true) { save() } }
        }
        Ask.DELETE -> {
            Text("Delete this video?", Modifier.padding(bottom = 12.dp), color = Paper, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End)) {
                Box(Modifier.focusRequester(focus)) { Chip("Cancel", false) { step = Ask.MENU } }
                Chip("Delete", true) { if (!busy) { busy = true; scope.launch { if (VideoFiles.delete(ctx, v.path)) leave() else wrong = "This video cannot be deleted."; busy = false } } }
            }
        }
    }
}

@Composable
private fun TvHidden(refresh: Int) {
    val folders = rememberHomeData(refresh)?.allFolders ?: return
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocusSafely() }
    LazyColumn(Modifier.fillMaxHeight().width(620.dp), contentPadding = PaddingValues(48.dp, 30.dp, 0.dp, 30.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { Text("Hidden folders", Modifier.padding(bottom = 10.dp), color = Paper, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold) }
        items(folders) { f -> val off = f in Prefs.hiddenFolders; OptionRow(niceFolder(f), if (off) "Hidden" else "Shown", false, if (f == folders.first()) Modifier.focusRequester(first) else Modifier) { Prefs.hide(f, !off) } }
    }
}

@Composable
private fun TvButtons() {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocusSafely() }
    Column(Modifier.fillMaxHeight().width(520.dp).padding(bottom = 26.dp).verticalScroll(rememberScrollState()).padding(48.dp, 30.dp, 0.dp, 10.dp), Arrangement.spacedBy(4.dp)) {
        Text("Player buttons", Modifier.padding(bottom = 10.dp), color = Paper, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
        TvButton.entries.forEachIndexed { i, b -> OptionRow(b.label, if (b.shown) "Shown" else "Hidden", false, if (i == 0) Modifier.focusRequester(first) else Modifier, step = { b.show(!b.shown) }) { b.show(!b.shown) } }
    }
}

/** The values of one setting for [TvChooser]; [dots] are colours, [seek] shows each seek bar style. */
private class TvChoice(val title: String, val names: List<String>, val now: Int, val dots: List<Color>? = null, val seek: Boolean = false, val pick: (Int) -> Unit)

@Composable
private fun TvChooser(c: TvChoice, close: () -> Unit) = Sheet(c.title, close) { leave ->
    val here = remember { FocusRequester() }
    LaunchedEffect(Unit) { here.requestFocusSafely() }
    // The tick moves to the new choice and is seen for a moment before the popup leaves
    var now by remember { mutableIntStateOf(c.now) }
    val scope = rememberCoroutineScope()
    c.names.forEachIndexed { i, n ->
        Column {
            OptionRow(n, null, i == now, if (i == c.now) Modifier.focusRequester(here) else Modifier, dot = c.dots?.getOrNull(i)) { if (i != now) { now = i; c.pick(i) }; scope.launch { kotlinx.coroutines.delay(300); leave() } }
            if (c.seek) Box(Modifier.padding(14.dp, 0.dp, 14.dp, 6.dp)) { Track(0.42f, false, wave = true, style = i) }
        }
    }
}

/** The settings page remembers its group while a sub-page (buttons, hidden folders) is open. */
private var settingsGroup by mutableIntStateOf(0)

/**
 * Two calm panes, like the TV's own settings: the groups on the left, the few choices of the focused group on the right.
 * Right goes into the choices, Left (on a line without left/right values) or Back goes back to the groups.
 */
@Composable
private fun TvOptions(go: (Place) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(false) }
    if (link) LinkDialog { link = false }
    if (stats) StatsDialog { stats = false }
    // OK on a line with several values: all of them in a popup, the current one ticked and focused
    var choose by remember { mutableStateOf<TvChoice?>(null) }
    choose?.let { c -> TvChooser(c) { choose = null } }
    fun onOff(v: Boolean) = if (v) "On" else "Off"
    // Only for TVs that can change their rate at all
    val rates = remember { @Suppress("DEPRECATION") (ctx.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.let { s -> val m = s.mode; s.supportedModes.filter { it.physicalWidth == m.physicalWidth && it.physicalHeight == m.physicalHeight }.map { Math.round(it.refreshRate) }.distinct().size } }
    val groups = listOf("Look" to R.drawable.ic_light_mode, "Home page" to R.drawable.ic_grid_view, "Playing" to R.drawable.ic_play_circle, "Library" to R.drawable.ic_folder, "About" to R.drawable.ic_info)
    val heads = remember { List(groups.size) { FocusRequester() } }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { heads[settingsGroup].requestFocusSafely() }
    Row(Modifier.fillMaxSize().padding(48.dp, 34.dp, 48.dp, 30.dp)) {
        Column(Modifier.width(280.dp).fillMaxHeight()) {
            Text("Settings", color = Paper, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            Text("Pulse Player ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 2.dp, bottom = 22.dp), color = Quiet, fontSize = 13.sp)
            groups.forEachIndexed { i, (name, icon) ->
                val chosen = settingsGroup == i
                Focusable({ runCatching { first.requestFocus() } }, Modifier.fillMaxWidth().padding(vertical = 3.dp).focusRequester(heads[i]).onFocusChanged { if (it.isFocused) settingsGroup = i }.focusProperties { right = first },
                    RoundedCornerShape(16.dp), if (chosen) Raised else Color.Transparent, Paper, 1.03f) { focused ->
                    Row(Modifier.padding(14.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (focused) Ink else if (chosen) AccentText else Quiet)
                        Text(name, Modifier.padding(start = 14.dp), color = if (focused) Ink else Paper, fontSize = 16.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
        // The pane of the focused group; it glides in from the side it comes from
        AnimatedContent(settingsGroup, Modifier.weight(1f).fillMaxHeight().padding(start = 30.dp), {
            val down = targetState > initialState
            (fadeIn(tween(220, 40)) + slideInVertically(tween(300, easing = FastOutSlowInEasing)) { if (down) it / 14 else -it / 14 }) togetherWith fadeOut(tween(120)) using null
        }, label = "pane") { g ->
            Column(
                Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(Raised)
                    .onPreviewKeyEvent { e -> if (e.key == Key.Back || e.key == Key.Escape) { if (e.type == KeyEventType.KeyUp) heads[g].requestFocus(); true } else false }
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Left) { cancelFocusChange(); heads[g].requestFocus() } } }
                    .verticalScroll(rememberScrollState()).padding(26.dp, 24.dp, 26.dp, 20.dp),
                Arrangement.spacedBy(4.dp)
            ) {
                Text(groups[g].first, Modifier.padding(start = 14.dp, bottom = 12.dp), color = Paper, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                val f = Modifier.focusRequester(first)
                when (g) {
                    0 -> {
                        OptionRow("Theme", themeNames[Prefs.theme], false, f, { Prefs.theme = (Prefs.theme + it + 3) % 3 }) { choose = TvChoice("Theme", themeNames, Prefs.theme) { Prefs.theme = it } }
                        fun tint(by: Int) { Prefs.accent = (Prefs.accent + by + accents.size) % accents.size }
                        val swatches = accents.map { if (palette.dark) it.bright else it.deep }
                        OptionRow("Accent colour", accent.name, false, step = { tint(it) }, dot = if (palette.dark) accent.bright else accent.deep) { choose = TvChoice("Accent colour", accents.map { it.name }, Prefs.accent, swatches) { Prefs.accent = it } }
                        val icon = remember(choose) { AppIcon.current(ctx) }
                        // No left/right here: every change makes the launcher redraw its icons, so it is chosen once in the popup
                        OptionRow("App icon", icon.name, false, dot = icon.colors[0]) {
                            choose = TvChoice("App icon", AppIcon.all.map { it.name }, AppIcon.all.indexOf(icon), AppIcon.all.map { it.colors[0] }) { AppIcon.set(ctx, AppIcon.all[it].key) }
                        }
                        OptionRow("Seek bar", seekStyles[Prefs.seekStyle], false, step = { Prefs.seekStyle = (Prefs.seekStyle + it + seekStyles.size) % seekStyles.size }) { choose = TvChoice("Seek bar", seekStyles, Prefs.seekStyle, seek = true) { Prefs.seekStyle = it } }
                        Box(Modifier.padding(14.dp, 2.dp, 14.dp, 8.dp).widthIn(max = 420.dp)) { Track(0.42f, false, wave = true, style = Prefs.seekStyle) }
                        OptionRow("Frosted glass effect", onOff(Prefs.frosted), false) { Prefs.frosted = !Prefs.frosted }
                    }
                    1 -> {
                        fun rows(v: Boolean) = if (v) "Show all" else "One row"
                        val both = listOf("One row", "Show all")
                        OptionRow("Series", rows(Prefs.tvSeries), false, f, { Prefs.tvSeries = !Prefs.tvSeries }) { choose = TvChoice("Series", both, if (Prefs.tvSeries) 1 else 0) { Prefs.tvSeries = it == 1 } }
                        OptionRow("Movies", rows(Prefs.tvMovies), false, step = { Prefs.tvMovies = !Prefs.tvMovies }) { choose = TvChoice("Movies", both, if (Prefs.tvMovies) 1 else 0) { Prefs.tvMovies = it == 1 } }
                        OptionRow("All videos", rows(Prefs.tvVideos), false, step = { Prefs.tvVideos = !Prefs.tvVideos }) { choose = TvChoice("All videos", both, if (Prefs.tvVideos) 1 else 0) { Prefs.tvVideos = it == 1 } }
                        OptionRow("Cards in a row", "${Prefs.tvColumns}", false, step = { Prefs.tvColumns = (Prefs.tvColumns + it).coerceIn(3, 6) }) { choose = TvChoice("Cards in a row", listOf("3", "4", "5", "6"), Prefs.tvColumns - 3) { Prefs.tvColumns = it + 3 } }
                        OptionRow("Ratings and stories from IMDb", onOff(Prefs.filmInfo), false) { Prefs.filmInfo = !Prefs.filmInfo }
                    }
                    2 -> {
                        val tongues = listOf("") + ShowStore.soundLanguages.keys
                        fun tongue(by: Int) { Prefs.soundLanguage = tongues[(tongues.indexOf(Prefs.soundLanguage).coerceAtLeast(0) + by + tongues.size) % tongues.size] }
                        OptionRow("Preferred audio language", Prefs.soundLanguage.ifEmpty { "Video's own" }, false, f, { tongue(it) }) { choose = TvChoice("Preferred audio language", tongues.map { it.ifEmpty { "Video's own" } }, tongues.indexOf(Prefs.soundLanguage).coerceAtLeast(0)) { Prefs.soundLanguage = tongues[it] } }
                        OptionRow("Skip with left and right", "${Prefs.seekStep} s", false, step = { Prefs.seekStep = (Prefs.seekStep + it * 5).coerceIn(5, 60) }) { val s = listOf(5, 10, 15, 20, 30, 45, 60); choose = TvChoice("Skip with left and right", s.map { "$it seconds" }, s.indexOf(Prefs.seekStep).coerceAtLeast(0)) { Prefs.seekStep = s[it] } }
                        OptionRow("Play the next video", onOff(Prefs.autoNext), false) { Prefs.autoNext = !Prefs.autoNext }
                        OptionRow("Ask before resuming", onOff(Prefs.askResume), false) { Prefs.askResume = !Prefs.askResume }
                        OptionRow("Video decoding", decodingNames[Prefs.engine], false, step = { Prefs.engine = (Prefs.engine + it + 3) % 3 }) { choose = TvChoice("Video decoding", decodingNames, Prefs.engine) { Prefs.engine = it } }
                        if (rates > 1) OptionRow("Match the video's frame rate", onOff(Prefs.matchRefresh), false) { Prefs.matchRefresh = !Prefs.matchRefresh }
                        OptionRow("Player buttons", TvButton.entries.count { !it.shown }.let { if (it == 0) "All shown" else "$it hidden" }, false) { go(Place.Buttons) }
                    }
                    3 -> {
                        OptionRow("Statistics", watchTime(remember { Stats.summary().total }), false, f) { stats = true }
                        OptionRow("Hidden folders", if (Prefs.hiddenFolders.isEmpty()) "None" else "${Prefs.hiddenFolders.size}", false) { go(Place.Hidden) }
                        OptionRow("Open a video link", null, false) { link = true }
                    }
                    else -> {
                        OptionRow(if (Update.available == null) "Check for updates" else "Install the update", Update.status.ifEmpty { "Version ${BuildConfig.VERSION_NAME}" }, false, f) {
                            scope.launch { if (Update.available == null) Update.check(force = true) else Update.install(ctx) }
                        }
                    }
                }
            }
        }
    }
}
