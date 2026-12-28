package com.pulseplayer.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/** The player for a remote control: everything in reach of the arrows, one line of small round buttons. */
@Composable
fun TvPlayer(p: PlayerActivity) {
    LaunchedEffect(p.screen, p.inFront) {
        p.frost.run(p.inFront && (p.screen == Screen.PANEL || p.screen == Screen.ZOOM), 0)
        // Going down only after the controls have left, so the line does not jump through them
        if (p.screen == Screen.HIDDEN) kotlinx.coroutines.delay(260)
        p.liftSubtitles(when (p.screen) { Screen.CONTROLS -> 0.36f; Screen.ZOOM -> 0.2f; else -> 0f })
    }
    CompositionLocalProvider(LocalFrost provides p.frost) {
        Box(Modifier.fillMaxSize()) {
            if (longWait(p)) FilmLoader(Modifier.align(Alignment.Center), 96.dp)
            // Leaving mirrors coming: a calm fade while everything sinks a little
            AnimatedVisibility(p.screen == Screen.CONTROLS, enter = fadeIn(Motion.fade()), exit = fadeOut(androidx.compose.animation.core.tween(260)) + androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.FastOutLinearInEasing)) { it / 36 }) { TvControls(p) }
            AnimatedVisibility(p.screen == Screen.ZOOM, Modifier.align(Alignment.BottomCenter), enter = Motion.riseIn(), exit = Motion.sinkOut()) { TvZoom(p) }
            AnimatedVisibility(
                p.screen == Screen.PANEL, Modifier.align(Alignment.CenterEnd),
                enter = Motion.sideIn(), exit = Motion.sideOut()
            ) { TvPanel(p) }
            if (p.seekTarget != null && p.screen == Screen.HIDDEN) Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(56.dp, 40.dp, 56.dp, 36.dp)
            ) { SeekPreview(p, 170.dp); Track(p.seekTarget!!.toFloat() / p.duration.coerceAtLeast(1), true, style = Prefs.seekStyle) }
            // Skip intro and the next episode: bottom right while the controls are away; OK takes it, Back turns the next episode down
            androidx.compose.animation.AnimatedVisibility(p.screen == Screen.HIDDEN && p.introNow && !p.nextShown && p.error == null, Modifier.align(Alignment.BottomEnd).padding(end = 56.dp, bottom = 48.dp), enter = Motion.popIn(0.7f), exit = Motion.popOut()) { SkipIntro(p, tv = true) }
            androidx.compose.animation.AnimatedVisibility(p.screen == Screen.HIDDEN && p.nextShown && p.error == null, Modifier.align(Alignment.BottomEnd).padding(end = 56.dp, bottom = 48.dp), enter = Motion.riseIn(), exit = Motion.popOut()) { NextCard(p, tv = true) }
            p.message?.let { Box(Modifier.align(Alignment.TopCenter).padding(top = 32.dp).pop()) { Notice(it) } }
            p.error?.let { TvError(p, it, Modifier.align(Alignment.Center)) }
        }
    }
}

/** The loading ring is only for real waits, not for the blink after every jump. */
@Composable
fun longWait(p: PlayerActivity): Boolean {
    val waiting = p.buffering && p.error == null && p.seekTarget == null
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) { long = false; if (waiting) { kotlinx.coroutines.delay(500); long = true } }
    return waiting && long
}

@Composable
fun Notice(text: String) = Text(text, Modifier.pane(CircleShape).padding(horizontal = 18.dp, vertical = 9.dp), color = Color.White, fontSize = 14.sp)

@Composable
private fun TvError(p: PlayerActivity, text: String, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusSafely() }
    Column(modifier.pop().widthIn(max = 420.dp).pane(RoundedCornerShape(28.dp)).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = Color.White, fontSize = 17.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(18.dp))
        PillButton("Try again", Modifier.focusRequester(focus)) { p.retry() }
    }
}

/** Buttons of the TV player that can be hidden in the settings. */
enum class TvButton(val label: String, val icon: Int) {
    SUBTITLES("Subtitles", R.drawable.ic_subtitles), STYLE("Subtitle style", R.drawable.ic_format_size), SOUND("Sound", R.drawable.ic_audiotrack), ZOOM("Zoom", R.drawable.ic_zoom_in),
    SIZE("Picture size", R.drawable.ic_aspect_ratio), QUEUE("Videos in this folder", R.drawable.ic_view_list), MORE("Speed, sleep timer and more", R.drawable.ic_more_vert),
    PREVIOUS("Previous video", R.drawable.ic_skip_previous), NEXT("Next video", R.drawable.ic_skip_next), RESTART("Start over", R.drawable.ic_replay),
    CLOCK("Clock", R.drawable.ic_schedule); // the time of day in the line under the title; off until switched on

    private val token get() = if (this == CLOCK) "CLOCK_ON" else name
    val shown get() = (token in Prefs.tvOff.split(",")) == (this == CLOCK)
    fun show(on: Boolean) { val add = if (this == CLOCK) on else !on; Prefs.tvOff = (Prefs.tvOff.split(",").filter { it.isNotEmpty() && it != token } + if (add) listOf(token) else emptyList()).joinToString(",") }
}

@Composable
private fun TvControls(p: PlayerActivity) {
    val play = remember { FocusRequester() }
    val bar = remember { FocusRequester() }
    LaunchedEffect(Unit) { bar.requestFocusSafely() }
    var label by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize().background(Color(0x66000000))) {
        Column(Modifier.align(Alignment.BottomCenter).arrive().fillMaxWidth().padding(56.dp, 0.dp, 56.dp, 30.dp)) {
            if (p.seekTarget != null) SeekPreview(p, 170.dp)
            else {
                val n = remember(p.title) { VideoName.parse(p.title) }
                Text(n.title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val about = listOfNotNull(episodeText(n), if (TvButton.CLOCK.shown) clockNow() else null)
                val end = if (p.duration > 0) android.text.format.DateFormat.getTimeFormat(p).format(System.currentTimeMillis() + ((p.duration - p.position) / p.speed).toLong()) else null
                if (end != null) Text((about + "Ends at $end").joinToString("  ·  "), color = Color(0xB3FFFFFF), fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            TvSeekBar(p, Modifier.focusRequester(bar).focusProperties { down = play }) { label = "" }
            Spacer(Modifier.height(8.dp))
            // Play, then what you set; on the right the other videos. The bar above has the focus first, so left and right always seek.
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                val name: (String) -> Unit = { label = it }
                @Composable fun button(b: TvButton, say: String = b.label, act: () -> Unit) { if (b.shown) TvIcon(b.icon, say, name, onClick = act) }
                // Play is the very first button, and always stays
                TvIcon(if (p.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (p.playing) "Pause" else "Play", name, Modifier.focusRequester(play)) { p.togglePlay() }
                button(TvButton.SUBTITLES) { p.openPanel(Panel.SUBTITLES) }
                button(TvButton.STYLE) { p.openPanel(Panel.SUB_STYLE) }
                button(TvButton.SOUND) { p.openPanel(Panel.AUDIO) }
                button(TvButton.ZOOM, "Zoom ${p.zoom.percent.roundToInt()}%") { p.show(Screen.ZOOM) }
                button(TvButton.SIZE) { p.openPanel(Panel.SHAPE) }
                if (p.list.size > 1) button(TvButton.QUEUE) { p.openPanel(Panel.QUEUE) }
                button(TvButton.MORE) { p.openPanel(Panel.MORE) }
                Text(label, Modifier.weight(1f).padding(horizontal = 12.dp), color = Color(0xCCFFFFFF), fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 1)
                if (p.hasPrevious) button(TvButton.PREVIOUS) { p.skip(-1) }
                if (p.hasNext) button(TvButton.NEXT) { p.skip(1) }
                button(TvButton.RESTART) { p.restart() }
            }
        }
    }
}

@Composable
private fun TvIcon(icon: Int, name: String, focusedName: (String) -> Unit, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var here by remember { mutableStateOf(false) }
    LaunchedEffect(here, name) { if (here) focusedName(name) }
    Focusable(onClick, modifier.onFocusChanged { here = it.hasFocus }, CircleShape, Color.Transparent, Color.White, 1.08f) { focused ->
        SwapIcon(icon, name, 20.dp, if (focused) Color.Black else Color.White, Modifier.padding(9.dp))
    }
}

@Composable
private fun TvSeekBar(p: PlayerActivity, modifier: Modifier, here: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val at = p.seekTarget ?: p.position
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(formatTime(at), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(end = 12.dp))
        Box(
            modifier.weight(1f).onFocusChanged { focused = it.isFocused; if (it.isFocused) here() }
                .onKeyEvent { e ->
                    val first = e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0
                    if (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter) { if (first) p.togglePlay(); return@onKeyEvent true }
                    if (e.key == Key.DirectionUp) { if (first) p.show(Screen.HIDDEN); return@onKeyEvent true }
                    if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) return@onKeyEvent false
                    if (e.type == KeyEventType.KeyDown) {
                        val s = p.seekStep(e.nativeKeyEvent.repeatCount)
                        p.seekBy(if (e.key == Key.DirectionLeft) -s else s)
                    }
                    true
                }.focusable()
        ) { Track(if (p.duration > 0) at.toFloat() / p.duration else 0f, focused || p.scrubbing, wave = p.playing && !p.buffering, style = Prefs.seekStyle) }
        Text(if (p.duration <= 0) (if (p.buffering) "" else "Live") else "-" + formatTime(p.duration - at), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp))
    }
}

/** The arrows are handled in PlayerActivity.zoomKey. */
@Composable
private fun TvZoom(p: PlayerActivity) = Row(
    Modifier.padding(bottom = 30.dp).pane(CircleShape).padding(horizontal = 26.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically
) {
    Rolling("${p.zoom.percent.roundToInt()}%", p.zoom.percent, Glow, 30.sp, modifier = Modifier.width(92.dp))
    Column {
        Text(p.shape.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("▲▼ Zoom   ◀▶ Picture size   Menu Reset   OK Done", color = Color(0xB3FFFFFF), fontSize = 12.sp)
    }
}

// ---------------------------------------------------------------- side panel: rows, where left / right changes a value

private data class Line(val label: String, val value: String? = null, val selected: Boolean = false, val step: ((Int) -> Unit)? = null, val onClick: () -> Unit = {})

@Composable
private fun TvPanel(p: PlayerActivity) {
    // A new list starts at its own chosen row, with the focus there
    val list = p.panel
    val focus = remember(list) { FocusRequester() }
    val rows = lines(p)
    val start = remember(list) { rows.indexOfFirst { it.selected }.coerceAtLeast(0) }
    LaunchedEffect(list) { focus.requestFocusSafely() }
    Column(Modifier.fillMaxHeight().width(340.dp).padding(14.dp).pane(RoundedCornerShape(28.dp)).padding(14.dp)) {
        Text(p.panel.title, Modifier.padding(12.dp, 6.dp, 12.dp, 12.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        val state = remember(list) { LazyListState((start - 2).coerceAtLeast(0)) }
        LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(rows.size) { i ->
                val r = rows[i]
                OptionRow(r.label, r.value, r.selected, if (i == start) Modifier.focusRequester(focus) else Modifier, r.step, onClick = r.onClick)
            }
        }
    }
}

private fun lines(p: PlayerActivity): List<Line> = when (p.panel) {
    Panel.SERIES_SUBS -> listOf(
        Line(if (p.seriesOffer.size == 1) "Yes, for 1 more episode" else "Yes, for ${p.seriesOffer.size} more episodes") { p.answerSeries(true) }, Line("No") { p.answerSeries(false) }
    )
    Panel.RESUME -> listOf(
        Line("Resume from ${formatTime(p.resumeAt)}") { p.answerResume(true) }, Line("Start from the beginning") { p.answerResume(false) }
    )
    Panel.SUBTITLES -> {
        val subs = p.tracks.filter { it.type == TrackType.SUBTITLE }
        listOf(
            Line("Find subtitles online") { p.findSubtitles() }, Line("Size, font and colour") { p.openPanel(Panel.SUB_STYLE) },
            Line("Timing", delayText(p.subDelay), step = { p.changeSubDelay(p.subDelay + it * 100) }) { p.changeSubDelay(0) },
            Line("Off", selected = subs.none { it.selected }) { p.select(TrackType.SUBTITLE, null) }
        ) + subs.map { t -> Line(t.label, selected = t.selected) { p.select(TrackType.SUBTITLE, t.id) } }
    }
    Panel.SUB_SEARCH -> listOfNotNull(
        Line(OnlineSubs.match?.let { (it.name + " " + it.year).trim() } ?: OnlineSubs.words, "Change") { p.editSubtitleWords() },
        if (OnlineSubs.matches.size > 1) Line("Another title with this name") { OnlineSubs.matches.let { m -> p.chooseTitle(cycle(m, OnlineSubs.match ?: m[0], 1)) } } else null,
        OnlineSubs.language?.let { l -> Line("Language", OnlineSubs.languageLabel(l), step = { Prefs.subLanguage = cycle(OnlineSubs.languages.sorted(), l, it) }) { Prefs.subLanguage = cycle(OnlineSubs.languages.sorted(), l, 1) } },
        if (OnlineSubs.status.isEmpty()) null else Line(OnlineSubs.status) { p.searchSubtitles(OnlineSubs.words) }
    ) + OnlineSubs.results.map { s -> Line(s.release) { p.downloadSubtitle(s) } }
    Panel.QUEUE -> p.list.map { path ->
        val n = VideoName.parse(path.substringAfterLast('/').substringBeforeLast('.'))
        Line(n.episode?.let { "Episode $it" } ?: n.text, if (path != p.uri && Seen.finished(path)) "Watched" else null, selected = path == p.uri) { p.play(path) }
    }
    Panel.MORE -> listOf(Line("Media details") { p.openInfo() }, *(if (Prefs.statsOn) arrayOf(Line("Statistics") { p.openPanel(Panel.STATS) }) else emptyArray()), Line("Settings") { p.openSettings() }, Line("Speed", speedText(p.speed), step = { p.changeSpeed(p.speed + it * 0.05f) }) { p.changeSpeed(1f) }) + listOf(0 to "Off", -1 to "After this video", 15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour").map { (m, name) -> Line("Sleep timer: $name", selected = p.sleep == m) { p.sleepIn(m) } } +
        Line("Play another way") { p.switchEngine(); p.show(Screen.HIDDEN) }
    Panel.BALANCE -> emptyList() // phones and tablets only
    Panel.STATS -> (if (VideoName.parse(p.title).episode != null && p.list.size > 1) Stats.series(p.list).let { a -> listOf(Line("Whole series: time", if (a.total > 0) watchTime(a.total) else "None"), Line("Whole series: finished", "${a.finished} of ${a.episodes} episodes")) } else emptyList()) + Stats.of(p.uri).let { v -> listOf(Line("Watched", when (v.sessions.size) { 0 -> "Not yet"; 1 -> "Once"; else -> "${v.sessions.size} times" }), Line("Time watched", if (v.total > 0) watchTime(v.total) else "None"), Line("Finished", when (v.finished) { 0 -> "Not yet"; 1 -> "Once"; else -> "${v.finished} times" })) +
        v.sessions.take(12).map { (at, ms) -> val d = java.util.Date(at); Line(java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(d) + ", " + android.text.format.DateFormat.getTimeFormat(p).format(d), watchTime(ms)) } }
    Panel.INFO -> VideoName.parse(p.title).let { n -> FilmInfo.peek(n.title, n.year, n.episode != null)?.takeIf { Prefs.filmInfo && it.rating.isNotEmpty() }?.let { listOf(Line("IMDb", it.rating)) } ?: emptyList() } + (p.info?.flatMap { f -> f.lines.map { (k, v) -> val name = if (k == "Codec" || (k == "Type" && f.title != "File")) f.title else k; if (v.length > 24) Line("$name: $v") else Line(name, v) } } ?: listOf(Line("Reading…")))
    Panel.SUB_STYLE -> subtitleStyleLines { p.subtitleStyleChanged() }
    Panel.AUDIO -> p.tracks.filter { it.type == TrackType.AUDIO }.map { t -> Line(t.label, selected = t.selected) { p.select(TrackType.AUDIO, t.id) } } + listOfNotNull(
        Line("Volume boost", "${p.boost}%", step = { p.changeBoost(p.boost + it * 25) }) { p.changeBoost(100) },
        if (p.audioDelaySupported) Line("Sound timing", delayText(p.audioDelay), step = { p.changeAudioDelay(p.audioDelay + it * 50) }) { p.changeAudioDelay(0) } else null
    )
    Panel.SHAPE -> AspectMode.choices.map { m -> Line(m.label, selected = p.shape == m) { p.changeZoom(Zoom(m)) } } + listOfNotNull(
        Line("Zoom", "${p.zoom.percent.roundToInt()}%", step = { p.changeZoom(p.zoom.copy(percent = p.zoom.percent + it)) }) { p.show(Screen.ZOOM) },
        if (p.isLocal) Line("Use for the whole folder") { p.zoomForFolder() } else null, Line("Reset") { p.changeZoom(Zoom()) }
    )
}

private fun subtitleStyleLines(changed: () -> Unit): List<Line> {
    fun row(label: String, value: String, change: (Int) -> Unit) = Line(label, value, step = { change(it); changed() }) { change(1); changed() }
    return listOf(
        row("Size", "${Prefs.subSize}%") { Prefs.subSize = (Prefs.subSize + it * 5).coerceIn(PlayerActivity.SUB_SMALLEST, PlayerActivity.SUB_LARGEST) },
        row("Height from bottom", "${Prefs.subPosition}%") { Prefs.subPosition = (Prefs.subPosition + it).coerceIn(0, 90) },
        row("Font", Prefs.subFont) { Prefs.subFont = cycle(Fonts.names(), Prefs.subFont, it) },
        row("Bold", if (Prefs.subBold) "On" else "Off") { Prefs.subBold = !Prefs.subBold },
        row("Colour", subtitleColors.firstOrNull { it.second.toInt() == Prefs.subColor }?.first ?: "Custom") { Prefs.subColor = cycle(subtitleColors.map { c -> c.second.toInt() }, Prefs.subColor, it) },
        row("Edge", edgeNames[Prefs.subEdge]) { Prefs.subEdge = (Prefs.subEdge + it + 3) % 3 },
        row("Background", "${Prefs.subBackground}%") { Prefs.subBackground = (Prefs.subBackground + it * 10).coerceIn(0, 100) },
        row("Use the video's own style", if (Prefs.subOverride) "Off" else "On") { Prefs.subOverride = !Prefs.subOverride }
    )
}
