package com.pulseplayer.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/** The player for fingers: gestures first, and one small glass console. */
@Composable
fun PhonePlayer(p: PlayerActivity) {
    val glassVisible = p.screen != Screen.HIDDEN || p.gauge != null || p.message != null || p.locked
    LaunchedEffect(glassVisible, Prefs.frosted) { p.frost.run(glassVisible, 120) }
    CompositionLocalProvider(LocalFrost provides p.frost) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            Box(Modifier.fillMaxSize().then(if (p.locked) Modifier.pointerInput(Unit) { detectTapGestures { p.toast("Tap the lock to unlock") } } else Modifier.playerGestures(p)))

            if (longWait(p)) CircularProgressIndicator(Modifier.align(Alignment.Center).size(64.dp), color = Glow, strokeWidth = 2.5.dp)
            val shown = p.screen == Screen.CONTROLS && !p.locked
            AnimatedVisibility(shown && !p.scrubbing, enter = fadeIn(), exit = fadeOut()) { TopAndMiddle(p) }
            AnimatedVisibility(
                (shown || p.scrubbing) && p.error == null, Modifier.align(Alignment.BottomCenter),
                enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 }
            ) { Console(p, full = shown && !p.scrubbing, wide) }

            AnimatedVisibility(p.locked, Modifier.align(Alignment.CenterStart).safeArea().padding(16.dp), enter = fadeIn() + scaleIn(), exit = fadeOut()) {
                Box(Modifier.pane(CircleShape).clickable { p.lock(false) }.padding(14.dp)) { Icon(painterResource(R.drawable.ic_lock), "Unlock", Modifier.size(20.dp), tint = Color.White) }
            }
            p.gauge?.let { (kind, v) -> GaugeBar(kind, v, Modifier.align(if (kind == Gauge.VOLUME) Alignment.CenterEnd else Alignment.CenterStart).safeArea().padding(22.dp)) }
            if (p.pinching) Text("${p.zoom.percent.roundToInt()}%", Modifier.align(Alignment.Center).pane(CircleShape).padding(horizontal = 24.dp, vertical = 10.dp), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            p.message?.let { Box(Modifier.align(Alignment.TopCenter).safeArea().padding(top = 18.dp)) { Notice(it) } }

            // A tap beside the sheet closes it
            val sheet = p.screen == Screen.PANEL || p.screen == Screen.ZOOM
            if (sheet) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { if (p.panel == Panel.RESUME) p.back() else p.show(Screen.HIDDEN) } })
            AnimatedVisibility(
                sheet, Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter),
                enter = fadeIn() + if (wide) slideInHorizontally { it / 2 } else slideInVertically { it / 2 },
                exit = fadeOut() + if (wide) slideOutHorizontally { it / 2 } else slideOutVertically { it / 2 }
            ) {
                Column(
                    (if (wide) Modifier.fillMaxHeight().width(350.dp) else Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.62f))
                        .safeArea().padding(10.dp).pane(RoundedCornerShape(30.dp)).pointerInput(Unit) { detectTapGestures { } }.padding(18.dp)
                ) { Sheet(p, if (p.screen == Screen.ZOOM) Panel.SHAPE else p.panel) }
            }
            p.error?.let { text ->
                Column(Modifier.align(Alignment.Center).widthIn(max = 340.dp).padding(20.dp).pane(RoundedCornerShape(28.dp)).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text, color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                    Row(Modifier.padding(top = 18.dp), Arrangement.spacedBy(10.dp)) { Chip("Back", false) { p.finish() }; Chip("Try again", true) { p.retry() } }
                }
            }
        }
    }
}

@Composable private fun Modifier.safeArea() = windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.systemBarsIgnoringVisibilityCompat()))
/** The bars are hidden while a video plays, but a swipe shows them: keep clear of the gesture strip only. */
@Composable private fun WindowInsets.Companion.systemBarsIgnoringVisibilityCompat(): WindowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 8.dp)

@Composable
private fun Tap(icon: Int, name: String, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = Color.White, onClick: () -> Unit) =
    Box(modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = name) { onClick() }, contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), name, Modifier.size(size), tint = tint)
    }

@Composable
private fun TopAndMiddle(p: PlayerActivity) = Box(
    Modifier.fillMaxSize().background(Color(0x4D000000))
) {
    Row(Modifier.fillMaxWidth().safeArea().padding(8.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Tap(R.drawable.ic_arrow_back, "Back") { p.finish() }
        Text(niceName(p.title), Modifier.weight(1f).padding(horizontal = 6.dp), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Tap(R.drawable.ic_subtitles, "Subtitles") { p.openPanel(Panel.SUBTITLES) }
        Tap(R.drawable.ic_audiotrack, "Sound") { p.openPanel(Panel.AUDIO) }
    }
    if (!p.buffering) Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(34.dp), Alignment.CenterVertically) {
        Tap(R.drawable.ic_fast_rewind, "Back ${Prefs.seekStep} seconds", size = 28.dp) { p.seekBy(-p.seekStep(0)) }
        Box(Modifier.pane(CircleShape, Color(0x8C000000)).clickable { p.togglePlay() }.size(60.dp), contentAlignment = Alignment.Center) {
            AnimatedContent(p.playing, label = "play") { on -> Icon(painterResource(if (on) R.drawable.ic_pause else R.drawable.ic_play_arrow), if (on) "Pause" else "Play", Modifier.size(30.dp), tint = Color.White) }
        }
        Tap(R.drawable.ic_fast_forward, "Forward ${Prefs.seekStep} seconds", size = 28.dp) { p.seekBy(p.seekStep(0)) }
    }
}

@Composable
private fun Console(p: PlayerActivity, full: Boolean, wide: Boolean) {
    val at = p.seekTarget ?: p.position
    Column(Modifier.safeArea().padding(horizontal = if (wide) 26.dp else 12.dp, vertical = 10.dp).widthIn(max = 760.dp)) {
        if (p.scrubbing) SeekPreview(p, if (wide) 190.dp else 150.dp, Modifier.padding(horizontal = 14.dp).padding(bottom = 8.dp))
        Column(Modifier.fillMaxWidth().pane(RoundedCornerShape(24.dp)).padding(horizontal = 14.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Time(formatTime(at))
                Box(Modifier.weight(1f).padding(horizontal = 10.dp).height(36.dp).pointerInput(Unit) {
                    awaitEachGesture {
                        var x = awaitFirstDown().also { it.consume() }.position.x
                        do {
                            p.scrubTo((p.duration * (x / size.width).coerceIn(0f, 1f)).toLong())
                            val e = awaitPointerEvent()
                            e.changes.forEach { it.consume() }
                            x = e.changes.first().position.x
                        } while (e.changes.any { it.pressed })
                        p.endScrub()
                    }
                }, contentAlignment = Alignment.Center) { Track(if (p.duration > 0) at.toFloat() / p.duration else 0f, p.scrubbing) }
                Time(formatTime(p.duration))
            }
            if (full) Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Tap(R.drawable.ic_lock_open, "Lock the screen", size = 20.dp) { p.lock(true) }
                Tap(R.drawable.ic_screen_rotation, "Rotate", size = 20.dp) { p.rotate() }
                if (p.hasPrevious) Tap(R.drawable.ic_skip_previous, "Previous video") { p.skip(-1) }
                if (p.hasNext) Tap(R.drawable.ic_skip_next, "Next video") { p.skip(1) }
                Label("${p.zoom.percent.roundToInt()}%", "Zoom", p.zoom.percent != 100f || p.zoom.mode != AspectMode.FIT) { p.openPanel(Panel.SHAPE) }
                Label(speedText(p.speed), "Speed", p.speed != 1f) { p.openPanel(Panel.SPEED) }
            }
        }
    }
}

@Composable private fun Time(t: String) = Text(t, color = Color(0xE6FFFFFF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
@Composable private fun Label(text: String, name: String, changed: Boolean, onClick: () -> Unit) =
    Box(Modifier.heightIn(min = 44.dp).widthIn(min = 52.dp).clip(CircleShape).clickable(onClickLabel = name, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, color = if (changed) Glow else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }

/** Slim column that fills up; past 100 % the extra loudness is drawn in the accent colour. */
@Composable
private fun GaugeBar(kind: Gauge, v: Int, modifier: Modifier) {
    val top = if (kind == Gauge.VOLUME) 200 else 100
    Column(modifier.pane(CircleShape).padding(horizontal = 10.dp, vertical = 14.dp).width(34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$v", color = if (v > 100) Glow else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.padding(vertical = 10.dp).size(5.dp, 120.dp).clip(CircleShape).background(Color(0x40FFFFFF))) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(v / top.toFloat()).background(if (v > 100) Glow else Color.White))
            if (kind == Gauge.VOLUME) Box(Modifier.align(Alignment.Center).fillMaxWidth().height(2.dp).background(Color.Black))
        }
        Icon(painterResource(if (kind == Gauge.VOLUME) R.drawable.ic_volume_up else R.drawable.ic_light_mode), null, Modifier.size(18.dp), tint = Color.White)
    }
}

// ---------------------------------------------------------------- sheets

@Composable
fun Chip(text: String, selected: Boolean, font: FontFamily? = null, onClick: () -> Unit) = Text(
    text, Modifier.clip(CircleShape).background(if (selected) Glow else palette.chip).clickable(onClick = onClick).padding(horizontal = 15.dp, vertical = 9.dp),
    color = if (selected) OnGlow else Paper, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = font, maxLines = 1
)

@Composable
fun ChipRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), Arrangement.spacedBy(8.dp), content = content)

@Composable
fun SliderLine(name: String, value: String, v: Float, range: ClosedFloatingPointRange<Float>, mark: Float? = null, onChange: (Float) -> Unit) = Column(Modifier.padding(top = 8.dp)) {
    Row { Text(name, Modifier.weight(1f), color = if (palette.dark) Color(0xD9FFFFFF) else Quiet, fontSize = 13.sp); Text(value, color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    TouchSlider(v, range, Modifier.fillMaxWidth(), mark, onChange)
}

@Composable
private fun Choice(text: String, selected: Boolean, note: String? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (selected) Color(0x26FFB877) else Color.Transparent).clickable(onClick = onClick).padding(12.dp, 11.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Column(Modifier.weight(1f)) {
        Text(text, color = if (selected) Glow else Color.White, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (note != null) Text(note, color = Color(0xCCFFFFFF), fontSize = 12.sp)
    }
    if (selected) Icon(painterResource(R.drawable.ic_check), "Selected", Modifier.size(18.dp), tint = Glow)
}

@Composable
private fun ColumnScope.Sheet(p: PlayerActivity, panel: Panel) {
    val inner = panel in setOf(Panel.SUB_STYLE, Panel.SUB_SEARCH, Panel.SUB_LANGUAGE)
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (inner) Tap(R.drawable.ic_arrow_back, "Back") { p.back() }
        Text(if (panel == Panel.SHAPE) "Zoom and size" else panel.title, Modifier.weight(1f).padding(start = 4.dp), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        if (panel != Panel.RESUME) Tap(R.drawable.ic_close, "Close", size = 20.dp) { p.show(Screen.HIDDEN) }
    }
    LazyColumn(Modifier.weight(1f, fill = false)) {
        when (panel) {
            Panel.RESUME -> item {
                Choice("Resume from ${formatTime(p.resumeAt)}", true) { p.answerResume(true) }
                Choice("Start from the beginning", false) { p.answerResume(false) }
            }
            Panel.SHAPE -> item {
                SliderLine("Zoom, always centred", "${p.zoom.percent.roundToInt()}%", p.zoom.percent, 25f..400f, 100f) { v ->
                    p.changeZoom(p.zoom.copy(percent = if (abs(v - 100) < 4) 100f else v.roundToInt().toFloat())) // easy to find 100 again
                }
                ChipRow {
                    Chip("− 1", false) { p.changeZoom(p.zoom.copy(percent = p.zoom.percent - 1)) }; Chip("+ 1", false) { p.changeZoom(p.zoom.copy(percent = p.zoom.percent + 1)) }
                    Chip("Reset", false) { p.changeZoom(Zoom()) }
                    if (p.isLocal) Chip("Use for whole folder", false) { p.zoomForFolder() }
                }
                Text("Picture size", Modifier.padding(top = 10.dp), color = Quiet, fontSize = 13.sp)
                ChipRow { AspectMode.entries.forEach { m -> Chip(m.label, p.zoom.mode == m) { p.changeZoom(Zoom(m)) } } }
            }
            Panel.SPEED -> item {
                SliderLine("Speed", speedText(p.speed), p.speed, 0.25f..3f, 1f) { v -> p.changeSpeed((v * 20).roundToInt() / 20f) }
                ChipRow { listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { v -> Chip(speedText(v), abs(v - p.speed) < 0.01f) { p.changeSpeed(v) } } }
            }
            Panel.AUDIO -> {
                items(p.tracks.filter { it.type == TrackType.AUDIO }) { t -> Choice(t.label, t.selected) { p.select(TrackType.AUDIO, t.id) } }
                item {
                    var v by remember { mutableIntStateOf(p.volume) }
                    SliderLine("Volume, up to 200%", "$v%", v.toFloat(), 0f..200f, 100f) { x -> v = x.roundToInt(); p.changeVolume(v) }
                    if (p.audioDelaySupported) SliderLine("Timing", delayText(p.audioDelay), p.audioDelay.toFloat(), -2000f..2000f, 0f) { x -> p.changeAudioDelay((x / 50).roundToInt() * 50L) }
                    Choice("Picture or sound problem?", false, "Try another way to play this video") { p.switchEngine(); p.show(Screen.HIDDEN) }
                }
            }
            Panel.SUBTITLES -> {
                val subs = p.tracks.filter { it.type == TrackType.SUBTITLE }
                item { Choice("Off", subs.none { it.selected }) { p.select(TrackType.SUBTITLE, null) } }
                items(subs) { t -> Choice(t.label, t.selected) { p.select(TrackType.SUBTITLE, t.id) } }
                item {
                    ChipRow { Chip("Find online", true) { p.findSubtitles() }; Chip("Size, font and colour", false) { p.openPanel(Panel.SUB_STYLE) } }
                    SliderLine("Timing", delayText(p.subDelay), p.subDelay.toFloat(), -5000f..5000f, 0f) { x -> ((x / 100).roundToInt() * 100L).let { if (it != p.subDelay) p.changeSubDelay(it) } }
                }
            }
            Panel.SUB_STYLE -> item { SubtitleStyle { p.subtitleStyleChanged() } }
            Panel.SUB_SEARCH -> {
                item {
                    ChipRow { Chip(OnlineSubs.languageLabel(Prefs.subLanguage), true) { p.chooseSubtitleLanguage() }; Chip("“${OnlineSubs.words}”", false) { p.editSubtitleWords() } }
                    if (OnlineSubs.status.isNotEmpty()) Text(OnlineSubs.status, Modifier.padding(12.dp), color = Quiet, fontSize = 14.sp)
                }
                items(OnlineSubs.results) { s -> Choice(s.release, false, subtitleNotes(s)) { p.downloadSubtitle(s) } }
            }
            Panel.SUB_LANGUAGE -> {
                if (OnlineSubs.languages.isEmpty()) item { Choice(OnlineSubs.status.ifEmpty { "Loading…" }, false) { p.chooseSubtitleLanguage() } }
                else items(listOf("all" to "All languages") + OnlineSubs.languages) { (code, name) -> Choice(name, Prefs.subLanguage == code) { p.subtitleLanguage(code) } }
            }
        }
    }
}

/** Used in the player and in the settings. */
@Composable
fun SubtitleStyle(changed: () -> Unit) = Column {
    fun set(block: () -> Unit) { block(); changed() }
    SliderLine("Size", "${Prefs.subSize}%", Prefs.subSize.toFloat(), 50f..250f, 100f) { v -> set { Prefs.subSize = (v / 5).roundToInt() * 5 } }
    ChipRow {
        Fonts.names().forEach { n ->
            val family = remember(n) { runCatching { FontFamily(Fonts.typeface(n, false)) }.getOrNull() }
            Chip(n, Prefs.subFont == n, family) { set { Prefs.subFont = n } }
        }
    }
    Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
        subtitleColors.forEach { (name, c) ->
            val on = Prefs.subColor == c.toInt()
            Box(Modifier.size(34.dp).border(2.dp, if (on) Glow else Color.Transparent, CircleShape).padding(5.dp).clip(CircleShape).background(Color(c)).clickable(onClickLabel = name) { set { Prefs.subColor = c.toInt() } })
        }
    }
    ChipRow {
        edgeNames.forEachIndexed { i, n -> Chip(if (i == 0) "No edge" else n, Prefs.subEdge == i) { set { Prefs.subEdge = i } } }
        Chip("Bold", Prefs.subBold) { set { Prefs.subBold = !Prefs.subBold } }
        Chip("Video's own style", !Prefs.subOverride) { set { Prefs.subOverride = !Prefs.subOverride } }
    }
    SliderLine("Background", "${Prefs.subBackground}%", Prefs.subBackground.toFloat(), 0f..100f) { v -> set { Prefs.subBackground = (v / 5).roundToInt() * 5 } }
    SliderLine("Height from bottom", "${Prefs.subPosition}%", Prefs.subPosition.toFloat(), 0f..60f) { v -> set { Prefs.subPosition = v.roundToInt() } }
}

// ---------------------------------------------------------------- gestures

/**
 * Tap: controls. Double tap: skip at the sides, pause in the middle. Two fingers: zoom, always from the centre.
 * One finger: sideways seeks with a live picture, up / down is brightness (left half) or volume (right half).
 */
private fun Modifier.playerGestures(p: PlayerActivity): Modifier = this
    .pointerInput(Unit) {
        detectTapGestures(
            onTap = { p.show(if (p.screen == Screen.HIDDEN) Screen.CONTROLS else Screen.HIDDEN) },
            onDoubleTap = { o ->
                when {
                    o.x < size.width / 3f -> p.seekBy(-p.seekStep(0))
                    o.x > size.width * 2 / 3f -> p.seekBy(p.seekStep(0))
                    else -> p.togglePlay()
                }
            }
        )
    }
    .pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // Swipes from the very edge belong to the system (back, status bar)
            val edge = 24.dp.toPx()
            val usable = down.position.x > edge && down.position.x < size.width - edge && down.position.y > edge
            var axis = 0 // 1 seek, 2 volume or brightness
            var raw = p.zoom.percent
            val from = p.position
            val right = down.position.x > size.width / 2f
            val level = if (right) p.volume else p.brightness
            try {
                while (true) {
                    val ev = awaitPointerEvent()
                    val fingers = ev.changes.filter { it.pressed }
                    if (fingers.isEmpty()) break
                    if (fingers.size >= 2 && axis == 0) {
                        p.pinching = true
                        raw = (raw * ev.calculateZoom()).coerceIn(Zoom.MIN, Zoom.MAX)
                        p.changeZoom(p.zoom.copy(percent = raw.roundToInt().toFloat()), save = false)
                        ev.changes.forEach { it.consume() }
                    } else if (!p.pinching && usable) {
                        val d = fingers[0].position - down.position
                        if (axis == 0 && d.getDistance() > viewConfiguration.touchSlop * 1.5f) axis = if (abs(d.x) > abs(d.y)) 1 else 2
                        if (axis == 1 && p.duration > 0) p.scrubTo(from + (d.x / size.width * minOf(90_000L, p.duration)).toLong()) // across the screen = 90 s
                        if (axis == 2) {
                            val by = -d.y / size.height
                            if (right) p.changeVolume(level + (by * 220).roundToInt()) else p.changeBrightness(level + (by * 130).roundToInt())
                        }
                        if (axis != 0) ev.changes.forEach { it.consume() }
                    }
                }
            } finally {
                if (axis == 1) p.endScrub()
                if (p.pinching) { p.pinching = false; p.saveZoom() }
            }
        }
    }
