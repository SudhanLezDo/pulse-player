package com.pulseplayer.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class HomeData(val recent: List<ResumeEntry>, val volumes: List<Volume>, val videos: List<VideoItem>) {
    /** Folder path to its videos, in the order of the newest video. */
    val folders = videos.groupBy { it.path.substringBeforeLast('/') }.toList()
}

@Composable
fun rememberHomeData(refresh: Int): HomeData? {
    val ctx = LocalContext.current
    return produceState<HomeData?>(null, refresh) { value = withContext(Dispatchers.IO) { HomeData(Resume.recent(), Library.volumes(ctx), Library.videos(ctx)) } }.value
}

private enum class Tab(val label: String, val icon: Int) { WATCH("Watch", R.drawable.ic_play_circle), FOLDERS("Folders", R.drawable.ic_folder), SETTINGS("Settings", R.drawable.ic_tune) }

@Composable
fun PhoneHome(refresh: Int) {
    val data = rememberHomeData(refresh)
    var tab by remember { mutableStateOf(Tab.WATCH) }
    val path = remember { mutableStateListOf<File>() } // open folders
    var style by remember { mutableStateOf(false) }
    BackHandler(tab != Tab.WATCH || path.isNotEmpty()) {
        when { tab == Tab.SETTINGS && style -> style = false; tab == Tab.FOLDERS && path.isNotEmpty() -> path.removeAt(path.lastIndex); else -> tab = Tab.WATCH }
    }
    LaunchedEffect(refresh) { Update.check(force = false) }
    val page = rememberGraphicsLayer()
    val ink = Ink
    val frost = remember(page, ink) { PageFrost(page, ink) }
    CompositionLocalProvider(LocalFrost provides frost) {
        Box(Modifier.fillMaxSize().background(Ink)) {
            Box(Modifier.fillMaxSize().behindGlass(page).background(Ink)) {
                AnimatedContent(Triple(tab, path.lastOrNull(), style), transitionSpec = { fadeIn(tween(160, 60)) togetherWith fadeOut(tween(60)) }, label = "page") { (t, folder, s) ->
                    when {
                        data == null -> Box(Modifier.fillMaxSize())
                        t == Tab.WATCH -> Watch(data)
                        t == Tab.FOLDERS && folder != null -> PhoneFolder(folder, refresh, { path.removeAt(path.lastIndex) }) { path.add(it) }
                        t == Tab.FOLDERS -> Folders(data) { path.add(it) }
                        s -> StylePage { style = false }
                        else -> PhoneSettings { style = true }
                    }
                }
            }
            // Keeps the clock readable while the list scrolls under it
            Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Ink.copy(alpha = 0.9f)))
            // The navigation bar of the Pulse apps: 64dp floating pill, 56 x 32 indicator, label below
            Row(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp, 0.dp, 16.dp, 12.dp).widthIn(max = 420.dp).fillMaxWidth().height(64.dp)
                    .pane(CircleShape).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically
            ) { Tab.entries.forEach { t -> NavItem(t, t == tab, Modifier.weight(1f)) { if (t == tab) { path.clear(); style = false }; tab = t } } }
        }
    }
}

@Composable
private fun NavItem(t: Tab, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.92f else 1f, label = "press")
    val spread by animateFloatAsState(if (on) 1f else 0.35f, if (on) spring(0.6f, 800f) else snap(), label = "pill")
    val shade by animateFloatAsState(if (on) 1f else 0f, tween(200), label = "shade")
    val c = palette
    Column(
        modifier.fillMaxHeight().graphicsLayer { scaleX = press; scaleY = press }.selectable(on, source, null, role = Role.Tab, onClick = onClick),
        Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(56.dp, 32.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().graphicsLayer { scaleX = spread; alpha = shade }.background(c.container, CircleShape))
            Icon(painterResource(t.icon), null, Modifier.size(24.dp), tint = if (on) c.onContainer else c.quiet)
        }
        Text(t.label, color = if (on) c.onContainer else c.quiet, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
private fun Page(content: LazyListScope.() -> Unit) = LazyColumn(
    Modifier.fillMaxSize(), contentPadding = WindowInsets.systemBars.add(WindowInsets(0.dp, 8.dp, 0.dp, 96.dp)).asPaddingValues(), content = content
)

@Composable private fun Title(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = Paper, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
@Composable private fun Section(text: String) = Text(text, Modifier.padding(20.dp, 24.dp, 20.dp, 8.dp), color = Paper, fontSize = 18.sp, fontWeight = FontWeight.Bold)

// ---------------------------------------------------------------- watch

@Composable
private fun Watch(d: HomeData) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf("") }
    val found = remember(d, words) { if (words.isBlank()) d.videos else d.videos.filter { it.title.contains(words.trim(), true) || it.folder.contains(words.trim(), true) } }
    Box(Modifier.fillMaxSize()) {
        Page {
            item {
                Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp, 12.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (searching) {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocusSafely() }
                        BasicTextField(
                            words, { words = it }, Modifier.weight(1f).focusRequester(focus).clip(CircleShape).background(Raised).padding(18.dp, 13.dp), singleLine = true,
                            textStyle = TextStyle(color = Paper, fontSize = 16.sp), cursorBrush = SolidColor(AccentText),
                            decorationBox = { inner -> if (words.isEmpty()) Text("Search your videos", color = Quiet, fontSize = 16.sp); inner() }
                        )
                    } else Title("Watch", Modifier.weight(1f))
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable { searching = !searching; words = "" }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(if (searching) R.drawable.ic_close else R.drawable.ic_search), if (searching) "Close search" else "Search", Modifier.size(24.dp), tint = Paper)
                    }
                }
            }
            if (!searching) Update.available?.let { u ->
                item {
                    Row(Modifier.padding(20.dp, 0.dp, 20.dp, 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Glow).clickable { scope.launch { Update.install(ctx) } }.padding(18.dp, 14.dp)) {
                        Column { Text("Update to version ${u.name}", color = OnGlow, fontSize = 16.sp, fontWeight = FontWeight.Bold); Text(Update.status.ifEmpty { u.notes }, color = OnGlow, fontSize = 13.sp) }
                    }
                }
            }
            if (!searching && d.recent.isNotEmpty()) item {
                val state = rememberLazyListState()
                LazyRow(state = state, flingBehavior = rememberSnapFlingBehavior(state), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(d.recent.take(10), key = { it.path }) { r -> ContinueCard(r, Modifier.fillParentMaxWidth(if (d.recent.size == 1) 0.89f else 0.8f)) { PlayerActivity.open(ctx, r.path) } }
                }
            }
            item { Section(if (words.isNotBlank()) "${found.size} found" else "All videos") }
            if (found.isEmpty()) item { Text(if (words.isBlank()) "No videos on this device yet." else "No video matches “$words”.", Modifier.padding(horizontal = 20.dp), color = Quiet, fontSize = 15.sp) }
            items(found, key = { it.path }) { v -> VideoRow(v.path, v.title, listOfNotNull(qualityText(v.height), sizeText(v.size), v.folder).joinToString(" · "), v.duration) }
        }
    }
}

@Composable
private fun ContinueCard(r: ResumeEntry, modifier: Modifier, onClick: () -> Unit) = Column(modifier.clip(RoundedCornerShape(26.dp)).clickable(onClick = onClick)) {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(26.dp))) {
        Thumb(r.path, Modifier.fillMaxSize())
        Box(Modifier.align(Alignment.Center).size(52.dp).clip(CircleShape).background(Glow), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_play_arrow), "Resume", Modifier.size(28.dp), tint = OnGlow) }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(5.dp).background(Color(0x99000000))) { Box(Modifier.fillMaxWidth(r.pos.toFloat() / r.dur.coerceAtLeast(1)).fillMaxHeight().background(Glow)) }
    }
    Text(niceName(r.title), Modifier.padding(6.dp, 10.dp, 6.dp, 0.dp), color = Paper, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text("${formatTime(r.dur - r.pos)} left", Modifier.padding(6.dp, 1.dp, 6.dp, 6.dp), color = Quiet, fontSize = 13.sp)
}

@Composable
private fun VideoRow(path: String, title: String, detail: String, duration: Long) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable { PlayerActivity.open(ctx, path) }.padding(20.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(128.dp, 76.dp).clip(RoundedCornerShape(16.dp))) {
            Thumb(path, Modifier.fillMaxSize())
            if (duration > 0) Text(formatTime(duration), Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(7.dp)).background(Color(0xB3000000)).padding(6.dp, 2.dp), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.padding(start = 14.dp)) {
            Text(title, color = Paper, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, Modifier.padding(top = 3.dp), color = Quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------------------------------------------------------------- folders

@Composable
private fun Folders(d: HomeData, open: (File) -> Unit) = Page {
    item { Title("Folders", Modifier.padding(20.dp, 8.dp, 20.dp, 10.dp)) }
    items(d.folders, key = { it.first }) { (dir, videos) ->
        Row(Modifier.fillMaxWidth().clickable { open(File(dir)) }.padding(20.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(92.dp, 66.dp)) { // a small stack of the newest pictures
                if (videos.size > 1) Thumb(videos[1].path, Modifier.align(Alignment.TopCenter).size(76.dp, 50.dp).clip(RoundedCornerShape(12.dp)))
                Thumb(videos[0].path, Modifier.align(Alignment.BottomCenter).size(92.dp, 56.dp).clip(RoundedCornerShape(14.dp)))
            }
            Column(Modifier.padding(start = 16.dp)) {
                Text(folderName(dir), color = Paper, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (videos.size == 1) "1 video" else "${videos.size} videos", color = Quiet, fontSize = 13.sp)
            }
        }
    }
    item { Section("Browse storage") }
    items(d.volumes) { v -> FileRow(v.name, if (v.removable) R.drawable.ic_usb else R.drawable.ic_hard_drive) { open(File(v.path)) } }
}

@Composable
private fun FileRow(name: String, icon: Int, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(20.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(RaisedMore), contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(22.dp), tint = AccentText) }
    Text(name, Modifier.padding(start = 16.dp), color = Paper, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun PhoneFolder(dir: File, refresh: Int, back: () -> Unit, open: (File) -> Unit) {
    val entries by produceState<List<Entry>?>(null, dir, refresh) { value = withContext(Dispatchers.IO) { Library.list(dir) } }
    Page {
        item { BackTitle(folderName(dir.path), back) }
        val list = entries ?: return@Page
        if (list.isEmpty()) item { Text("No videos in this folder.", Modifier.padding(horizontal = 20.dp), color = Quiet, fontSize = 15.sp) }
        items(list, key = { it.file.path }) { e ->
            if (e.isDir) FileRow(e.file.name, R.drawable.ic_folder) { open(e.file) }
            else VideoRow(e.file.path, niceName(e.file.nameWithoutExtension), e.file.extension.uppercase(), 0)
        }
    }
}

@Composable
private fun BackTitle(text: String, back: () -> Unit) = Row(Modifier.padding(8.dp, 8.dp, 20.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = back), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_arrow_back), "Back", Modifier.size(24.dp), tint = Paper) }
    Title(text)
}

// ---------------------------------------------------------------- settings

@Composable
private fun PhoneSettings(openStyle: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Page {
        item { Title("Settings", Modifier.padding(20.dp, 8.dp, 20.dp, 4.dp)) }
        item { Group("Look") {
                ChipsLine("Theme") { themeNames.forEachIndexed { i, n -> Chip(n, Prefs.theme == i) { Prefs.theme = i } } }
                SwitchLine("Frosted glass effect", "Bars and panels blur what is behind them", Prefs.frosted) { Prefs.frosted = it }
            } }
        item {
            Group("Playing") {
                SwitchLine("Play the next video", "Goes on with the next one in the folder", Prefs.autoNext) { Prefs.autoNext = it }
                SwitchLine("Ask before resuming", "Otherwise videos carry on where you stopped", Prefs.askResume) { Prefs.askResume = it }
                ChipsLine("Double tap skips") { listOf(5, 10, 15, 30).forEach { s -> Chip("$s s", Prefs.seekStep == s) { Prefs.seekStep = s } } }
                ChipsLine("Video decoding", decodingHelp[Prefs.engine]) { decodingNames.forEachIndexed { i, n -> Chip(n, Prefs.engine == i) { Prefs.engine = i } } }
            }
        }
        item { Group("Subtitles") { LinkLine("Size, font and colour", "With a preview") { openStyle() } } }
        item {
            Group("About") {
                LinkLine(if (Update.available == null) "Check for updates" else "Install the update", Update.status.ifEmpty { "Version ${BuildConfig.VERSION_NAME}" }) {
                    scope.launch { if (Update.available == null) Update.check(force = true) else Update.install(ctx) }
                }
                Text(CREDITS, Modifier.padding(18.dp, 4.dp, 18.dp, 16.dp), color = Quiet, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Group(name: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(16.dp, 10.dp)) {
    Text(name, Modifier.padding(6.dp, 6.dp, 6.dp, 8.dp), color = AccentText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Raised), content = content)
}

@Composable
private fun SwitchLine(name: String, help: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { change(!on) }.padding(18.dp, 13.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(name, color = Paper, fontSize = 16.sp); Text(help, color = Quiet, fontSize = 13.sp) }
    androidx.compose.material3.Switch(on, change)
}
@Composable
private fun LinkLine(name: String, help: String, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(18.dp, 13.dp)) {
    Text(name, color = Paper, fontSize = 16.sp); Text(help, color = Quiet, fontSize = 13.sp)
}
@Composable
private fun ChipsLine(name: String, help: String? = null, chips: @Composable RowScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(18.dp, 13.dp)) {
    Text(name, color = Paper, fontSize = 16.sp); ChipRow(chips); if (help != null) Text(help, color = Quiet, fontSize = 13.sp)
}

@Composable
private fun StylePage(back: () -> Unit) {
    var changes by remember { mutableIntStateOf(0) }
    Page {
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
