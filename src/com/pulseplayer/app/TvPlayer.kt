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
    LaunchedEffect(p.screen) {
        p.frost.run(p.screen == Screen.PANEL || p.screen == Screen.ZOOM, 0)
        p.liftSubtitles(when (p.screen) { Screen.CONTROLS -> 0.36f; Screen.ZOOM -> 0.2f; else -> 0f })
    }
    CompositionLocalProvider(LocalFrost provides p.frost) {
        Box(Modifier.fillMaxSize()) {
            if (longWait(p)) Waiting(Modifier.align(Alignment.Center), 60.dp)
            AnimatedVisibility(p.screen == Screen.CONTROLS, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.quickFade())) { TvControls(p) }
            AnimatedVisibility(p.screen == Screen.ZOOM, Modifier.align(Alignment.BottomCenter), enter = Motion.riseIn(), exit = Motion.sinkOut()) { TvZoom(p) }
            AnimatedVisibility(
                p.screen == Screen.PANEL, Modifier.align(Alignment.CenterEnd),
                enter = Motion.sideIn(), exit = Motion.sideOut()
            ) { TvPanel(p) }
            if (p.seekTarget != null && p.screen == Screen.HIDDEN) Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(56.dp, 40.dp, 56.dp, 36.dp)
            ) { SeekPreview(p, 170.dp); Track(p.seekTarget!!.toFloat() / p.duration.coerceAtLeast(1), true) }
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

@Composable
private fun TvControls(p: PlayerActivity) {
    val play = remember { FocusRequester() }
    LaunchedEffect(Unit) { play.requestFocusSafely() }
    var label by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize().background(Color(0x66000000))) {
        Column(Modifier.align(Alignment.BottomCenter).arrive().fillMaxWidth().padding(56.dp, 0.dp, 56.dp, 30.dp)) {
            if (p.seekTarget != null) SeekPreview(p, 170.dp)
            else {
                val n = remember(p.title) { VideoName.parse(p.title) }
                Text(n.title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val about = listOfNotNull(episodeText(n) ?: n.year?.toString(), if (p.list.size > 1) "${p.number} of ${p.list.size}" else null)
                val end = if (p.duration > 0) android.text.format.DateFormat.getTimeFormat(p).format(System.currentTimeMillis() + ((p.duration - p.position) / p.speed).toLong()) else null
                if (end != null) Text((about + "Ends at $end").joinToString("  ·  "), color = Color(0xB3FFFFFF), fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            TvSeekBar(p)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                val name: (String) -> Unit = { label = it }
                TvIcon(if (p.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (p.playing) "Pause" else "Play", name, Modifier.focusRequester(play)) { p.togglePlay() }
                if (p.hasPrevious) TvIcon(R.drawable.ic_skip_previous, "Previous video", name) { p.skip(-1) }
                if (p.hasNext) TvIcon(R.drawable.ic_skip_next, "Next video", name) { p.skip(1) }
                TvIcon(R.drawable.ic_replay, "Start over", name) { p.restart() }
                Text(label, Modifier.weight(1f).padding(start = 10.dp), color = Color(0xCCFFFFFF), fontSize = 14.sp)
                if (p.list.size > 1) TvIcon(R.drawable.ic_view_list, "Videos in this folder", name) { p.openPanel(Panel.QUEUE) }
                TvIcon(R.drawable.ic_subtitles, "Subtitles", name) { p.openPanel(Panel.SUBTITLES) }
                TvIcon(R.drawable.ic_audiotrack, "Sound", name) { p.openPanel(Panel.AUDIO) }
                TvIcon(R.drawable.ic_zoom_in, "Zoom ${p.zoom.percent.roundToInt()}%", name) { p.show(Screen.ZOOM) }
                TvIcon(R.drawable.ic_aspect_ratio, "Picture size", name) { p.openPanel(Panel.SHAPE) }
                TvIcon(R.drawable.ic_speed, "Speed ${speedText(p.speed)}", name) { p.openPanel(Panel.SPEED) }
                TvIcon(R.drawable.ic_bedtime, "Sleep timer and more", name) { p.openPanel(Panel.MORE) }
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
private fun TvSeekBar(p: PlayerActivity) {
    var focused by remember { mutableStateOf(false) }
    val at = p.seekTarget ?: p.position
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(formatTime(at), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(end = 12.dp))
        Box(
            Modifier.weight(1f).onFocusChanged { focused = it.isFocused }
                .onKeyEvent { e ->
                    if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) return@onKeyEvent false
                    if (e.type == KeyEventType.KeyDown) {
                        val s = p.seekStep(e.nativeKeyEvent.repeatCount)
                        p.seekBy(if (e.key == Key.DirectionLeft) -s else s)
                    }
                    true
                }.focusable()
        ) { Track(if (p.duration > 0) at.toFloat() / p.duration else 0f, focused || p.scrubbing) }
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
        Text(p.zoom.mode.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("▲▼ Zoom   ◀▶ Picture size   Menu Reset   OK Done", color = Color(0xB3FFFFFF), fontSize = 12.sp)
    }
}

// ---------------------------------------------------------------- side panel: rows, where left / right changes a value

private data class Line(val label: String, val value: String? = null, val selected: Boolean = false, val step: ((Int) -> Unit)? = null, val onClick: () -> Unit = {})

@Composable
private fun TvPanel(p: PlayerActivity) {
    // A new list starts at its own chosen row, with the focus there
    val list = p.panel to (p.panel == Panel.SUB_LANGUAGE && OnlineSubs.languages.isEmpty())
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
                OptionRow(r.label, r.value, r.selected, if (i == start) Modifier.focusRequester(focus) else Modifier, r.step, r.onClick)
            }
        }
    }
}

private fun lines(p: PlayerActivity): List<Line> = when (p.panel) {
    Panel.RESUME -> listOf(
        Line("Resume from ${formatTime(p.resumeAt)}") { p.answerResume(true) }, Line("Start from the beginning") { p.answerResume(false) }
    )
    Panel.SUBTITLES -> {
        val subs = p.tracks.filter { it.type == TrackType.SUBTITLE }
        listOf(Line("Off", selected = subs.none { it.selected }) { p.select(TrackType.SUBTITLE, null) }) +
            subs.map { t -> Line(t.label, selected = t.selected) { p.select(TrackType.SUBTITLE, t.id) } } + listOf(
                Line("Find subtitles online") { p.findSubtitles() }, Line("Size, font and colour") { p.openPanel(Panel.SUB_STYLE) },
                Line("Timing", delayText(p.subDelay), step = { p.changeSubDelay(p.subDelay + it * 100) }) { p.changeSubDelay(0) }
            )
    }
    Panel.SUB_SEARCH -> listOf(
        Line("Language", OnlineSubs.languageLabel(Prefs.subLanguage)) { p.chooseSubtitleLanguage() },
        Line("Search: ${OnlineSubs.words}") { p.editSubtitleWords() }
    ) + (if (OnlineSubs.status.isEmpty()) emptyList() else listOf(Line(OnlineSubs.status) { if (!OnlineSubs.busy) p.searchSubtitles(OnlineSubs.words) })) +
        OnlineSubs.results.map { s -> Line(s.release + "\n" + subtitleNotes(s)) { p.downloadSubtitle(s) } }
    Panel.SUB_LANGUAGE -> if (OnlineSubs.languages.isEmpty()) listOf(Line(OnlineSubs.status.ifEmpty { "Loading…" }) { p.chooseSubtitleLanguage() })
        else (listOf("all" to "All languages") + OnlineSubs.languages).map { (code, name) -> Line(name, selected = Prefs.subLanguage == code) { p.subtitleLanguage(code) } }
    Panel.QUEUE -> p.list.map { path ->
        val n = VideoName.parse(path.substringAfterLast('/').substringBeforeLast('.'))
        Line(n.episode?.let { "Episode $it" } ?: n.text, if (path != p.uri && Seen.finished(path)) "Watched" else null, selected = path == p.uri) { p.play(path) }
    }
    Panel.MORE -> listOf(0 to "Off", -1 to "After this video", 15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour").map { (m, name) -> Line("Sleep timer: $name", selected = p.sleep == m) { p.sleepIn(m) } } +
        Line("Picture or sound problem? Try another way to play") { p.switchEngine(); p.show(Screen.HIDDEN) }
    Panel.SUB_STYLE -> subtitleStyleLines { p.subtitleStyleChanged() }
    Panel.AUDIO -> p.tracks.filter { it.type == TrackType.AUDIO }.map { t -> Line(t.label, selected = t.selected) { p.select(TrackType.AUDIO, t.id) } } + listOfNotNull(
        Line("Volume boost", "${p.boost}%", step = { p.changeBoost(p.boost + it * 10) }) { p.changeBoost(100) },
        if (p.audioDelaySupported) Line("Timing", delayText(p.audioDelay), step = { p.changeAudioDelay(p.audioDelay + it * 50) }) { p.changeAudioDelay(0) } else null
    )
    Panel.SPEED -> listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).map { v -> Line(speedText(v), selected = abs(p.speed - v) < 0.01f) { p.changeSpeed(v) } } +
        Line("Fine tune", speedText(p.speed), step = { p.changeSpeed(p.speed + it * 0.05f) }) { p.changeSpeed(1f) }
    Panel.SHAPE -> AspectMode.entries.map { m -> Line(m.label, selected = p.zoom.mode == m) { p.changeZoom(Zoom(m)) } } + listOfNotNull(
        Line("Zoom", "${p.zoom.percent.roundToInt()}%", step = { p.changeZoom(p.zoom.copy(percent = p.zoom.percent + it)) }) { p.show(Screen.ZOOM) },
        if (p.isLocal) Line("Use for the whole folder") { p.zoomForFolder() } else null, Line("Reset") { p.changeZoom(Zoom()) }
    )
}

private fun subtitleStyleLines(changed: () -> Unit): List<Line> {
    fun row(label: String, value: String, change: (Int) -> Unit) = Line(label, value, step = { change(it); changed() }) { change(1); changed() }
    return listOf(
        row("Size", "${Prefs.subSize}%") { Prefs.subSize = (Prefs.subSize + it * 5).coerceIn(40, 300) },
        row("Font", Prefs.subFont) { Prefs.subFont = cycle(Fonts.names(), Prefs.subFont, it) },
        row("Bold", if (Prefs.subBold) "On" else "Off") { Prefs.subBold = !Prefs.subBold },
        row("Colour", subtitleColors.firstOrNull { it.second.toInt() == Prefs.subColor }?.first ?: "Custom") { Prefs.subColor = cycle(subtitleColors.map { c -> c.second.toInt() }, Prefs.subColor, it) },
        row("Edge", edgeNames[Prefs.subEdge]) { Prefs.subEdge = (Prefs.subEdge + it + 3) % 3 },
        row("Background", "${Prefs.subBackground}%") { Prefs.subBackground = (Prefs.subBackground + it * 10).coerceIn(0, 100) },
        row("Height from bottom", "${Prefs.subPosition}%") { Prefs.subPosition = (Prefs.subPosition + it).coerceIn(0, 90) },
        row("Use the video's own style", if (Prefs.subOverride) "Off" else "On") { Prefs.subOverride = !Prefs.subOverride }
    )
}
