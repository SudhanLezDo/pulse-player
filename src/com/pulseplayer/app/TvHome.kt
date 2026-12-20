package com.pulseplayer.app

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
    Box(modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clip(Morph(shape, t)).background(back).combinedClickable(source, null, onLongClick = onHold, onClick = onClick)) { content(focused) }
}

@Composable
fun PillButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Focusable(onClick, modifier, CircleShape, Glow, Paper) { focused ->
    Text(text, Modifier.padding(horizontal = 22.dp, vertical = 11.dp), color = if (focused) Ink else OnGlow, fontSize = 16.sp, fontWeight = FontWeight.Bold)
}

/** [step]: left and right change the value, as in a TV's own menus. */
@Composable
fun OptionRow(label: String, value: String?, selected: Boolean, modifier: Modifier = Modifier, step: ((Int) -> Unit)? = null, onClick: () -> Unit) {
    val keys = if (step == null) Modifier else Modifier.onPreviewKeyEvent { e ->
        val d = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> return@onPreviewKeyEvent false }
        if (e.type == KeyEventType.KeyDown) step(d)
        true
    }
    Focusable(onClick, modifier.fillMaxWidth().then(keys), RoundedCornerShape(14.dp), if (selected) Color(0x26FFB877) else Color.Transparent, Paper, 1f) { focused ->
        val ink = if (focused) Ink else Paper
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = ink, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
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
    data class Folder(val dir: File, val name: String) : Place
    data class Show(val title: String) : Place
}
private data class Spot(val title: String, val detail: String)

@Composable
fun TvHome(refresh: Int) {
    val stack = remember { mutableStateListOf<Place>(Place.Start) }
    BackHandler(stack.size > 1) { stack.removeAt(stack.lastIndex) }
    var spot by remember { mutableStateOf(Spot("", "")) }
    LaunchedEffect(refresh) { Update.check(force = false) }
    Box(Modifier.fillMaxSize().background(Ink)) {
        AnimatedContent(stack.last() to stack.size, transitionSpec = Motion.pages { targetState.second >= initialState.second }, label = "tv page") { (place, _) -> when (place) {
            Place.Start -> TvStart(refresh, spot, { spot = it }) { stack.add(it) }
            Place.Options -> TvOptions { stack.add(it) }
            Place.Hidden -> TvHidden(refresh)
            is Place.Folder -> TvFolder(place, refresh, { spot = it }) { stack.add(it) }
            is Place.Show -> TvShow(place.title, refresh)
        } }
    }
}

@Composable
private fun TvStart(refresh: Int, spot: Spot, light: (Spot) -> Unit, go: (Place) -> Unit) {
    val d = rememberHomeData(refresh) ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocusSafely() }
    var ask by remember { mutableStateOf<String?>(null) }
    ask?.let { HideDialog(it) { ask = null } }
    var done by remember { mutableStateOf<ResumeEntry?>(null) }
    done?.let { UnlistDialog(it) { done = null } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(48.dp, 26.dp, 48.dp, 0.dp).height(132.dp)) {
            Column(Modifier.weight(1f)) {
                Brand(24.dp, 15.sp, Modifier.padding(bottom = 8.dp))
                val turn = Motion.riseIn(); val leave = Motion.popOut(0.95f)
                AnimatedContent(spot, transitionSpec = { turn togetherWith leave }, label = "spot") { spot -> Column {
                Text(spot.title, color = Paper, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 36.sp)
                Text(spot.detail, Modifier.padding(top = 4.dp), color = Quiet, fontSize = 15.sp, maxLines = 1)
                } }
            }
            Update.available?.let { u -> PillButton(Update.status.ifEmpty { "Update to ${u.name}" }, Modifier.padding(end = 10.dp)) { scope.launch { Update.install(ctx) } } }
            Focusable({ go(Place.Options) }, Modifier, CircleShape, Raised) { f -> Icon(painterResource(R.drawable.ic_settings), "Settings", Modifier.padding(11.dp).size(20.dp), tint = if (f) Ink else Paper) }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
            if (d.recent.isNotEmpty()) shelf("Continue watching") {
                items(d.recent, key = { it.path }) { r ->
                    TvVideo(r.path, niceName(r.title), r.pos.toFloat() / r.dur.coerceAtLeast(1), if (r == d.recent.first()) Modifier.focusRequester(first) else Modifier, onHold = { done = r }) { light(Spot(niceName(r.title), "${formatTime(r.dur - r.pos)} left")) }
                }
            }
            if (d.series.isNotEmpty()) shelf("Series") {
                items(d.series, key = { it.title }) { s -> TvVideo(s.next.path, s.title, 0f, if (d.recent.isEmpty() && s == d.series.first()) Modifier.focusRequester(first) else Modifier, open = { go(Place.Show(s.title)) }) { light(Spot(s.title, "${s.episodes.size} episodes")) } }
            }
            if (d.movies.isNotEmpty()) shelf("Movies") {
                items(d.movies, key = { it.path }) { m -> TvVideo(m.path, m.name.title, 0f, if (d.recent.isEmpty() && d.series.isEmpty() && m == d.movies.first()) Modifier.focusRequester(first) else Modifier) { light(Spot(m.name.title, listOfNotNull(m.name.year?.toString(), longTime(m.duration), qualityText(m.height)).joinToString(" · "))) } }
            }
            if (d.videos.isNotEmpty()) shelf("New videos") {
                items(d.videos.take(30), key = { it.path }) { v ->
                    val m = if (d.recent.isEmpty() && d.series.isEmpty() && d.movies.isEmpty() && v == d.videos.first()) Modifier.focusRequester(first) else Modifier
                    TvVideo(v.path, v.title, 0f, m) { light(Spot(v.title, listOfNotNull(formatTime(v.duration), qualityText(v.height), sizeText(v.size)).joinToString(" · "))) }
                }
            }
            shelf("Folders and drives") {
                items(d.volumes) { v ->
                    val m = if (d.recent.isEmpty() && d.videos.isEmpty() && v == d.volumes.first()) Modifier.focusRequester(first) else Modifier
                    TvPlace(v.name, if (v.removable) R.drawable.ic_usb else R.drawable.ic_hard_drive, m, { light(Spot(v.name, "Browse all folders")) }) { go(Place.Folder(File(v.path), v.name)) }
                }
                items(d.folders) { (dir, videos) ->
                    val name = folderName(dir)
                    TvPlace(name, R.drawable.ic_folder, Modifier, { light(Spot(name, if (videos.size == 1) "1 video" else "${videos.size} videos · hold OK to hide")) }, { ask = dir }) { go(Place.Folder(File(dir), name)) }
                }
            }
        }
    }
}

private fun LazyListScope.shelf(name: String, content: LazyListScope.() -> Unit) = item {
    Text(name, Modifier.arrive().padding(48.dp, 14.dp, 48.dp, 0.dp), color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    LazyRow(Modifier.arrive(1), contentPadding = PaddingValues(horizontal = 48.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), content = content)
}

@Composable
private fun TvVideo(path: String, title: String, seen: Float, modifier: Modifier = Modifier, width: Modifier = Modifier.width(196.dp), open: (() -> Unit)? = null, onHold: (() -> Unit)? = null, focused: () -> Unit) {
    val ctx = LocalContext.current
    Focusable({ if (open != null) open() else PlayerActivity.open(ctx, path) }, modifier.then(width).onFocusChanged { if (it.hasFocus) focused() }, grow = 1.07f, onHold = onHold) { on ->
        Column(Modifier.padding(3.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(15.dp))) {
                Thumb(path, Modifier.fillMaxSize())
                if (seen > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(filled(seen)).height(4.dp).background(Glow))
            }
            Text(title, Modifier.padding(9.dp, 7.dp), color = if (on) Ink else Paper, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TvPlace(name: String, icon: Int, modifier: Modifier, focused: () -> Unit, onHold: (() -> Unit)? = null, onClick: () -> Unit) = Focusable(onClick, modifier.width(196.dp).onFocusChanged { if (it.hasFocus) focused() }, onHold = onHold) { on ->
    Row(Modifier.padding(16.dp, 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (on) Ink else AccentText)
        Text(name, Modifier.padding(start = 12.dp), color = if (on) Ink else Paper, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TvShow(title: String, refresh: Int) {
    val s = rememberHomeData(refresh)?.series?.firstOrNull { it.title == title } ?: return
    val first = remember { FocusRequester() }
    val next = remember(s, refresh) { s.next }
    val film = rememberFilm(s.title, remember(s) { s.year }, true)
    LaunchedEffect(Unit) { first.requestFocusSafely() }
    Column(Modifier.fillMaxSize()) {
        Text(s.title, Modifier.padding(48.dp, 30.dp, 48.dp, 0.dp), color = Paper, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(if (s.seasons > 1) "${s.seasons} seasons" else null, "${s.episodes.size} episodes", longTime(s.episodes.sumOf { it.duration })).joinToString(" · "), Modifier.padding(48.dp, 4.dp), color = Quiet, fontSize = 15.sp)
        film?.let { FilmFacts(it, Modifier.padding(48.dp, 8.dp).widthIn(max = 760.dp)) }
        LazyVerticalGrid(GridCells.Fixed(4), contentPadding = PaddingValues(48.dp, 14.dp, 48.dp, 30.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(s.episodes, key = { it.path }) { v ->
                val r = remember(refresh) { Resume.get(v.path) }
                TvVideo(v.path, listOfNotNull(film?.episodes?.get("${v.name.season ?: 1}:${v.name.episode}")?.let { "${v.name.episode}. $it" } ?: episodeText(v.name), longTime(v.duration), if (Seen.finished(v.path)) "Watched" else null).joinToString(" · "), r?.let { it.pos.toFloat() / it.dur } ?: 0f, if (v == next) Modifier.focusRequester(first) else Modifier, Modifier.fillMaxWidth()) {}
            }
        }
    }
}

@Composable
private fun TvFolder(place: Place.Folder, refresh: Int, light: (Spot) -> Unit, go: (Place) -> Unit) {
    val ctx = LocalContext.current
    val entries by produceState<List<Entry>?>(null, place, refresh) { value = withContext(Dispatchers.IO) { Library.list(place.dir, Library.videos(ctx).map { it.path }.toSet()) } }
    val list = entries ?: return
    val first = remember(place) { FocusRequester() }
    LaunchedEffect(place) { if (list.isNotEmpty()) first.requestFocusSafely() }
    Column(Modifier.fillMaxSize()) {
        Text(place.name, Modifier.padding(48.dp, 30.dp, 48.dp, 6.dp), color = Paper, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (list.isEmpty()) Text("No videos in this folder.", Modifier.padding(horizontal = 48.dp), color = Quiet, fontSize = 16.sp)
        LazyVerticalGrid(GridCells.Fixed(4), contentPadding = PaddingValues(48.dp, 14.dp, 48.dp, 30.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(list, key = { it.file.path }) { e ->
                val m = if (e == list.first()) Modifier.focusRequester(first) else Modifier
                if (e.isDir) TvPlace(e.file.name, R.drawable.ic_folder, m, { light(Spot(e.file.name, "")) }) { go(Place.Folder(e.file, e.file.name)) }
                else {
                    val r = remember(refresh) { Resume.get(e.file.path) }
                    TvVideo(e.file.path, niceName(e.file.nameWithoutExtension), r?.let { it.pos.toFloat() / it.dur } ?: 0f, m, Modifier.fillMaxWidth()) { light(Spot(niceName(e.file.nameWithoutExtension), "")) }
                }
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
private fun TvOptions(go: (Place) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusSafely() }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf(false) }
    if (link) LinkDialog { link = false }
    fun onOff(v: Boolean) = if (v) "On" else "Off"
    Column(Modifier.fillMaxHeight().width(520.dp).padding(48.dp, 30.dp, 0.dp, 20.dp), Arrangement.spacedBy(4.dp)) {
        Text("Settings", Modifier.padding(bottom = 10.dp), color = Paper, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
        OptionRow("Theme", themeNames[Prefs.theme], false, Modifier.focusRequester(focus), { Prefs.theme = (Prefs.theme + it + 3) % 3 }) { Prefs.theme = (Prefs.theme + 1) % 3 }
        OptionRow("Frosted glass effect", onOff(Prefs.frosted), false) { Prefs.frosted = !Prefs.frosted }
        OptionRow("Skip with left and right", "${Prefs.seekStep} s", false, step = { Prefs.seekStep = (Prefs.seekStep + it * 5).coerceIn(5, 60) }) { Prefs.seekStep = 10 }
        OptionRow("Ask before resuming", onOff(Prefs.askResume), false) { Prefs.askResume = !Prefs.askResume }
        OptionRow("Play the next video", onOff(Prefs.autoNext), false) { Prefs.autoNext = !Prefs.autoNext }
        OptionRow("Match the screen to the video's frame rate", onOff(Prefs.matchRefresh), false) { Prefs.matchRefresh = !Prefs.matchRefresh }
        OptionRow("Video decoding", decodingNames[Prefs.engine], false, step = { Prefs.engine = (Prefs.engine + it + 3) % 3 }) { Prefs.engine = (Prefs.engine + 1) % 3 }
        OptionRow("Open a video link", null, false) { link = true }
        OptionRow("Ratings and stories from IMDb", onOff(Prefs.filmInfo), false) { Prefs.filmInfo = !Prefs.filmInfo }
        OptionRow("Hidden folders", if (Prefs.hiddenFolders.isEmpty()) "None" else "${Prefs.hiddenFolders.size}", false) { go(Place.Hidden) }
        OptionRow(if (Update.available == null) "Check for updates" else "Install the update", Update.status.ifEmpty { "Version ${BuildConfig.VERSION_NAME}" }, false) {
            scope.launch { if (Update.available == null) Update.check(force = true) else Update.install(ctx) }
        }
    }
}
