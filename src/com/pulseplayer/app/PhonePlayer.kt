package com.pulseplayer.app

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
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
    if (p.small) return // only the picture in the small window
    val glassVisible = p.screen != Screen.HIDDEN || p.gauge != null || p.message != null || p.lockShown
    val moving = p.playing || p.scrubbing
    // A still picture is copied once, and once more after a moment in case the frame was still on its way
    LaunchedEffect(glassVisible && p.inFront, Prefs.frosted, moving, if (moving) 0L else p.position, p.zoom, p.picture) {
        p.frost.run(glassVisible && p.inFront, if (moving) VideoFrost.PACE else 0)
        if (glassVisible && p.inFront && !moving) { kotlinx.coroutines.delay(400); p.frost.run(true, 0) }
    }
    CompositionLocalProvider(LocalFrost provides p.frost) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            PageTurn(p)
            Neighbours(p)
            // The subtitle keeps its place, also while the controls are shown
            Box(Modifier.fillMaxSize().then(if (p.locked) Modifier.pointerInput("locked") { detectTapGestures { p.showLock() } } else Modifier.playerGestures(p)))

            if (longWait(p) && p.turn == null) FilmLoader(Modifier.align(Alignment.Center), 104.dp)
            val sheet = p.screen == Screen.PANEL || p.screen == Screen.ZOOM
            // Closing a sheet: the buttons come back when it is out of their way, not through its glass
            var leaving by remember { mutableStateOf(false) }
            LaunchedEffect(sheet) { if (sheet) leaving = true else if (leaving) { kotlinx.coroutines.delay(230); leaving = false } }
            val shown = p.screen == Screen.CONTROLS && !p.locked && !leaving
            AnimatedVisibility(shown && !p.scrubbing, enter = Motion.controlsIn(-10.dp), exit = Motion.controlsOut(-6.dp)) { TopAndMiddle(p) }
            AnimatedVisibility(
                (shown || p.scrubbing) && p.error == null, Modifier.align(Alignment.BottomCenter),
                enter = Motion.controlsIn(14.dp), exit = Motion.controlsOut(10.dp)
            ) { Console(p, full = shown && !p.scrubbing, wide) }

            // Skip intro and the next episode: bottom right, lifted above the controls while they show
            val lift by animateDpAsState(if (shown) 112.dp else 26.dp, Motion.normal(), label = "offers")
            val free = !p.locked && !sheet && !p.scrubbing && p.error == null
            AnimatedVisibility(free && p.introNow && !p.nextShown, Modifier.align(Alignment.BottomEnd).safeArea().padding(end = if (wide) 30.dp else 16.dp, bottom = lift), enter = Motion.popIn(0.7f), exit = Motion.popOut()) { SkipIntro(p) }
            AnimatedVisibility(free && p.nextShown, Modifier.align(Alignment.BottomEnd).safeArea().padding(end = if (wide) 30.dp else 12.dp, bottom = lift), enter = Motion.riseIn(), exit = Motion.popOut()) { NextCard(p) }
            AnimatedVisibility(p.locked && p.lockShown, Modifier.align(Alignment.BottomCenter).safeArea().padding(bottom = 22.dp), enter = Motion.riseIn(), exit = Motion.popOut()) { SlideToUnlock({ p.showLock() }) { p.lock(false) } }
            AnimatedVisibility(p.holding, Modifier.align(Alignment.TopCenter).safeArea().padding(top = 18.dp), enter = Motion.dropIn(), exit = Motion.liftOut()) {
                Row(Modifier.pane(CircleShape).padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("2×", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold); Icon(painterResource(R.drawable.ic_fast_forward), null, Modifier.padding(start = 6.dp).size(18.dp), tint = Glow)
                }
            }
            Kept(p.gauge) { (kind, v), on ->
                AnimatedVisibility(on, Modifier.align(if (kind == Gauge.VOLUME) Alignment.CenterEnd else Alignment.CenterStart).safeArea().padding(22.dp), enter = Motion.popIn(0.6f), exit = Motion.popOut()) { GaugeBar(kind, v) }
            }
            AnimatedVisibility(p.editing, enter = Motion.popIn(0.92f), exit = fadeOut(Motion.quickFade())) {
                SubtitleFrame(p)
            }
            AnimatedVisibility(p.pinching, Modifier.align(Alignment.Center), enter = Motion.popIn(), exit = Motion.popOut()) {
                Box(Modifier.pane(CircleShape).padding(horizontal = 24.dp, vertical = 10.dp)) { Rolling("${p.zoom.percent.roundToInt()}%", p.zoom.percent, Color.White, 28.sp) }
            }
            Kept(p.burst) { (way, seconds), on ->
                AnimatedVisibility(on, Modifier.align(if (way < 0) Alignment.CenterStart else Alignment.CenterEnd).safeArea().padding(horizontal = 56.dp), enter = Motion.popIn(0.5f), exit = Motion.popOut()) {
                    Column(Modifier.pane(RoundedCornerShape(30.dp)).padding(22.dp, 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(painterResource(if (way < 0) R.drawable.ic_fast_rewind else R.drawable.ic_fast_forward), null, Modifier.size(28.dp), tint = Glow)
                        Rolling("$seconds s", seconds.toFloat(), Color.White, 15.sp)
                    }
                }
            }
            Kept(p.message) { text, on -> AnimatedVisibility(on, Modifier.align(Alignment.TopCenter).safeArea().padding(top = 18.dp), enter = Motion.dropIn(), exit = Motion.liftOut()) { Notice(text) } }

            // A tap beside the sheet closes it
            if (sheet) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { if (p.panel == Panel.RESUME) p.back() else p.show(Screen.HIDDEN) } })
            AnimatedVisibility(
                sheet, Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter),
                enter = Motion.sheetIn(wide), exit = Motion.sheetOut(wide)
            ) {
                Column(
                    (if (wide) Modifier.fillMaxHeight().width(380.dp) else Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.62f))
                        .safeArea().padding(10.dp).pane(RoundedCornerShape(30.dp)).pointerInput(Unit) { detectTapGestures { } }.animateContentSize(Motion.normal()).padding(18.dp)
                ) {
                    AnimatedContent(if (p.screen == Screen.ZOOM) Panel.SHAPE else p.panel, transitionSpec = Motion.pages { targetState.deep >= initialState.deep }, label = "sheet") { panel -> Column { Sheet(p, panel) } }
                }
            }
            p.error?.let { text ->
                Column(Modifier.align(Alignment.Center).pop().widthIn(max = 340.dp).padding(20.dp).pane(RoundedCornerShape(28.dp)).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text, color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                    Row(Modifier.padding(top = 18.dp), Arrangement.spacedBy(10.dp)) { Chip("Back", false) { p.finish() }; Chip("Try again", true) { p.retry() } }
                }
            }
        }
    }
}

/**
 * Clear of the camera only where it really is. In landscape a front camera sits in the middle of a side, while the controls are at the
 * top and bottom corners: keeping the whole side clear pushed the left controls inwards (the user asked why they were not at the edge
 * like the right ones). A side is kept clear only when its camera reaches into the top or bottom fifth, where the controls are.
 */
@Composable private fun Modifier.safeArea(): Modifier {
    val view = androidx.compose.ui.platform.LocalView.current
    val cut = WindowInsets.displayCutout
    val size = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize // read here, so a turn of the screen asks again
    val sides = run {
        val c = view.rootWindowInsets?.displayCutout ?: return@run WindowInsetsSides.Vertical
        val h = size.height.coerceAtLeast(1); val w = size.width
        fun near(r: android.graphics.Rect) = r.top < h / 5 || r.bottom > h - h / 5
        var keep = WindowInsetsSides.Vertical
        c.boundingRects.forEach { r -> if (near(r)) { if (r.left <= 0) keep += WindowInsetsSides.Left; if (r.right >= w) keep += WindowInsetsSides.Right } }
        keep
    }
    return windowInsetsPadding(cut.only(sides).union(WindowInsets.systemBarsIgnoringVisibilityCompat()))
}
/** The bars are hidden while a video plays, but a swipe shows them: keep clear of the gesture strip only. */
@Composable private fun WindowInsets.Companion.systemBarsIgnoringVisibilityCompat(): WindowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 8.dp)

@Composable
private fun Tap(icon: Int, name: String, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = Color.White, onClick: () -> Unit) =
    Box(modifier.size(44.dp).press(CircleShape, name, 0.84f, onClick = onClick), contentAlignment = Alignment.Center) { SwapIcon(icon, name, size, tint) }

/** The pictures of the next and the previous video are made a little after the start, so the page that slides in is not empty. */
@Composable
private fun Neighbours(p: PlayerActivity) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(p.uri, p.list) {
        kotlinx.coroutines.delay(1500)
        val at = p.list.indexOf(p.uri)
        if (at >= 0) listOf(at + 1, at - 1).mapNotNull { p.list.getOrNull(it) }.forEach { Thumbs.get(ctx, it) }
    }
}

/** Left / right for the headphones that are connected. The value is SoundPulse's own when that app is on. */
@androidx.annotation.RequiresApi(28)
@Composable
private fun BalanceSheet(b: Balance) {
    val s = b.state
    if (!s.headphone) { Text("Connect headphones to change the balance.", Modifier.padding(vertical = 14.dp), color = Color(0xCCFFFFFF), fontSize = 15.sp); return }
    Row(Modifier.padding(top = 2.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_balance), null, Modifier.size(19.dp), tint = Glow)
        Text(s.name, Modifier.weight(1f).padding(start = 10.dp), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    SliderLine("Balance", balanceText(s.db), s.db, -10f..10f, 0f) { b.change(it) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text("L", color = Color(0xB3FFFFFF), fontSize = 13.sp, fontWeight = FontWeight.Bold); Text("R", color = Color(0xB3FFFFFF), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    ChipRow { Chip("− 0.1", false) { b.change(b.state.db - 0.1f) }; Chip("Centre", abs(s.db) < 0.05f) { b.change(0f) }; Chip("+ 0.1", false) { b.change(b.state.db + 0.1f) } }
}

/** The last picture slides out, the next video's picture slides in beside it, then melts into the video as soon as that really plays. */
@Composable
private fun PageTurn(p: PlayerActivity) {
    val t = p.turn ?: return
    key(t) {
        val place = remember { Animatable(0f) }
        val cover = remember { Animatable(1f) }
        val next = rememberThumb(t.path)
        val light by animateFloatAsState(if (next != null) 1f else 0f, Motion.fade(), label = "next picture")
        LaunchedEffect(Unit) {
            place.animateTo(1f, androidx.compose.animation.core.tween(440, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0f, 0f, 1f)))
            var waited = 0
            while (p.error == null && (p.buffering || !p.hasPicture) && waited < 8000) { kotlinx.coroutines.delay(40); if (p.screen != Screen.PANEL) waited += 40 }
            kotlinx.coroutines.delay(100) // the first frame reaches the screen a moment later
            cover.animateTo(0f, androidx.compose.animation.core.tween(280))
            p.turned(t)
        }
        BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = cover.value }.background(Color.Black)) {
            val way = t.way * (constraints.maxWidth + with(androidx.compose.ui.platform.LocalDensity.current) { 20.dp.toPx() })
            t.from?.let { b ->
                val size = with(androidx.compose.ui.platform.LocalDensity.current) { if (t.w > 0) Modifier.requiredSize(t.w.toDp(), t.h.toDp()) else Modifier.fillMaxSize() }
                Image(remember(b) { b.asImageBitmap() }, null, Modifier.align(Alignment.Center).graphicsLayer { translationX = -way * place.value; alpha = 1f - 0.5f * place.value }.then(size), contentScale = if (t.w > 0) ContentScale.FillBounds else ContentScale.Fit)
            }
            if (next == null) { // no picture (yet): the name of the video is on the page
                val name = remember(t.path) { VideoName.parse(t.path.substringAfterLast('/').substringBeforeLast('.')) }
                Text(listOfNotNull(name.title, episodeText(name)).joinToString("\n"), Modifier.align(Alignment.Center).padding(bottom = 170.dp).graphicsLayer { translationX = way * (1f - place.value) }, color = Color(0xCCFFFFFF), fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
            next?.let { b -> Image(remember(b) { b.asImageBitmap() }, null, Modifier.fillMaxSize().graphicsLayer { translationX = way * (1f - place.value); alpha = light }, contentScale = ContentScale.Fit) }
        }
    }
}

/** Shows the last value while it animates away. */
@Composable
private fun <T : Any> Kept(value: T?, content: @Composable (T, Boolean) -> Unit) {
    var last by remember { mutableStateOf(value) }
    if (value != null) last = value
    last?.let { content(it, value != null) }
}

@Composable
private fun SlideToUnlock(touched: () -> Unit, open: () -> Unit) {
    val x = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val back = Motion.normal<Float>()
    var held by remember { mutableStateOf(false) }
    val t by animateFloatAsState(if (held) 1f else 0f, Motion.quick(), label = "knob")
    val room = with(androidx.compose.ui.platform.LocalDensity.current) { 172.dp.toPx() }
    Box(Modifier.size(228.dp, 56.dp).pane(CircleShape)) {
        Text("Slide to unlock", Modifier.align(Alignment.Center).padding(start = 40.dp).graphicsLayer { alpha = (1f - x.value / room).coerceIn(0f, 1f); translationX = x.value * 0.25f }, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Box(
            Modifier.offset { androidx.compose.ui.unit.IntOffset(x.value.roundToInt(), 0) }.padding(5.dp).size(46.dp).clip(Morph(CircleShape, t)).background(Glow).pointerInput(Unit) {
                var at = 0f // counted directly, so a quick swipe is complete when the finger lifts
                fun settle() { held = false; at = 0f; scope.launch { x.animateTo(0f, back) } }
                detectHorizontalDragGestures(onDragStart = { held = true; at = x.value }, onDragEnd = { if (at > room * 0.7f) open() else settle() }, onDragCancel = { settle() }) { c, by ->
                    c.consume(); touched()
                    at = (at + by).coerceIn(0f, room)
                    val to = at
                    scope.launch { x.snapTo(to) }
                }
            }, contentAlignment = Alignment.Center
        ) { SwapIcon(if (x.value > room * 0.7f) R.drawable.ic_lock_open else R.drawable.ic_lock, "Slide to unlock", 20.dp, OnGlow) }
    }
}

@Composable
private fun TopAndMiddle(p: PlayerActivity) = Box(Modifier.fillMaxSize().background(Color(0x59000000))) {
    val way = p.turn?.way ?: 1
    val place = Motion.normal<androidx.compose.ui.unit.IntOffset>(); val light = Motion.fade<Float>(); val out = Motion.quickFade<Float>()
    var whole by remember { mutableStateOf(false) } // the full title, shown after holding it
    LaunchedEffect(whole) { if (whole) { kotlinx.coroutines.delay(4000); whole = false } }
    Column(Modifier.fillMaxWidth().safeArea().padding(8.dp, 6.dp)) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // As many placed buttons as fit beside a readable piece of the title; the others wait in the ⋮ menu (there is no fixed limit any more)
        val titled = remember(Prefs.buttons, p.list.size, p.canShrink, p.balance, p.onMpv) { Layout.of(Zone.TITLE).filter { usable(p, it) } }
        val topped = remember(Prefs.buttons, p.list.size, p.canShrink, p.balance, p.onMpv) { Layout.of(Zone.TOP).filter { usable(p, it) } }
        var room = maxWidth - 44.dp * 2 - 140.dp
        var fit = 0
        for (c in titled + topped) { val w = if (c == Control.CLOCK) 70.dp else 44.dp; if (w > room) break; room -= w; fit++ }
        val shownTitle = titled.take(fit); val shownTop = topped.take((fit - titled.size).coerceAtLeast(0))
        val spill = (titled + topped).drop(fit)
        SideEffect { if (TopSpill.list != spill) TopSpill.list = spill }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The whole top row is plain (the user's choice); only the buttons at the bottom have the frosted round background
        Tap(R.drawable.ic_arrow_back, "Back") { p.finish() }
        // The title, then the buttons placed next to it (Zone.TITLE); the rest of the row pushes the top buttons to the right
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        AnimatedContent(p.title to p.number, Modifier.weight(1f, fill = false).padding(horizontal = 6.dp), {
            (slideInHorizontally(place) { way * it / 4 } + fadeIn(light)) togetherWith (slideOutHorizontally(place) { -way * it / 4 } + fadeOut(out))
        }, label = "title") { (title, number) ->
            val name = remember(title) { VideoName.parse(title) }
            // One line, all white: the title, then the season and episode. Too long: it ends in "…", and holding it shows it whole
            Row(Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { whole = true }) }, verticalAlignment = Alignment.CenterVertically) {
                Text(name.title, Modifier.weight(1f, fill = false), color = Color.White, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = androidx.compose.ui.text.TextStyle(platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false), lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both)))
                episodeText(name)?.let { Text("  ·  $it", color = Color.White, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = androidx.compose.ui.text.TextStyle(platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false), lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both))) }
            }
        }
        Row(Modifier.padding(end = 6.dp)) { shownTitle.forEach { ControlButton(p, it, round = false) } }
        }
        Row { shownTop.forEach { ControlButton(p, it, round = false) } }
        Tap(R.drawable.ic_more_vert, "More") { p.openPanel(Panel.MORE) }
    }
    }
    AnimatedVisibility(whole, enter = Motion.popIn(0.9f), exit = Motion.popOut()) {
        val name = remember(p.title) { VideoName.parse(p.title) }
        Text(listOfNotNull(name.title, episodeText(name)).joinToString("  ·  "), Modifier.padding(start = 50.dp, end = 50.dp, top = 4.dp).pane(RoundedCornerShape(18.dp)).clickable { whole = false }.padding(14.dp, 10.dp),
            color = Color.White, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
    }
    }
    if (!p.buffering || p.turn != null) Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(30.dp), Alignment.CenterVertically) {
        if (p.list.size > 1) Tap(R.drawable.ic_skip_previous, "Previous video", Modifier.pop(1).alpha(if (p.hasPrevious) 1f else 0.35f), 30.dp) { p.skip(-1) }
        else Tap(R.drawable.ic_fast_rewind, "Back ${Prefs.seekStep} seconds", Modifier.pop(1), 28.dp) { p.seekBy(-p.seekStep(0)) }
        // A circle while paused, a soft square while playing
        val source = remember { MutableInteractionSource() }
        val down by source.collectIsPressedAsState()
        val morph by animateFloatAsState(if (down) 1.25f else if (p.playing) 0.85f else 0f, Motion.quick(), label = "play shape")
        val size by animateFloatAsState(if (down) 0.88f else 1f, Motion.quick(), label = "play size")
        Box(Modifier.pop().graphicsLayer { scaleX = size; scaleY = size }.pane(Morph(CircleShape, morph), Color(0x8C000000)).clickable(source, null) { p.togglePlay() }.size(66.dp), contentAlignment = Alignment.Center) {
            SwapIcon(if (p.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (p.playing) "Pause" else "Play", 33.dp, Color.White)
        }
        if (p.list.size > 1) Tap(R.drawable.ic_skip_next, "Next video", Modifier.pop(1).alpha(if (p.hasNext) 1f else 0.35f), 30.dp) { p.skip(1) }
        else Tap(R.drawable.ic_fast_forward, "Forward ${Prefs.seekStep} seconds", Modifier.pop(1), 28.dp) { p.seekBy(p.seekStep(0)) }
    }
}

@Composable
private fun Console(p: PlayerActivity, full: Boolean, wide: Boolean) {
    val at = p.seekTarget ?: p.position
    val places = remember(Prefs.buttons) { Layout.all() }
    Column(Modifier.safeArea().padding(horizontal = if (wide) 30.dp else 14.dp, vertical = 8.dp).fillMaxWidth()) {
        if (p.scrubbing) SeekPreview(p, if (wide) 190.dp else 150.dp, Modifier.padding(horizontal = 44.dp).padding(bottom = 6.dp))
        AnimatedVisibility(full, enter = expandVertically(Motion.normal()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.quick()) + fadeOut(Motion.quickFade())) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                places.getValue(Zone.LEFT).forEach { ControlButton(p, it, round = true) }
                Spacer(Modifier.weight(1f))
                places.getValue(Zone.RIGHT).forEach { ControlButton(p, it, round = true) }
            }
        }
        // The seek bar stands alone at the bottom, without a panel around it
        Row(verticalAlignment = Alignment.CenterVertically) {
            Time(formatTime(at))
            Box(Modifier.weight(1f).padding(horizontal = 12.dp).height(40.dp).grabHandle("seek", { if (p.duration > 0) ((p.seekTarget ?: p.position).toFloat() / p.duration).coerceIn(0f, 1f) else 0f }, { if (!it && p.scrubbing) p.endScrub() }) {
                p.scrubTo((p.duration * it).toLong())
            }.pointerInput("rest") { detectTapGestures { p.wake() } }, contentAlignment = Alignment.Center) { Track(if (p.duration > 0) at.toFloat() / p.duration else 0f, p.scrubbing, wave = p.playing && !p.buffering, style = Prefs.seekStyle) }
            Box(Modifier.press(CircleShape, "Time left or length") { Prefs.showLeft = !Prefs.showLeft }.padding(4.dp, 8.dp)) { Time(if (p.duration <= 0) (if (p.buffering) "" else "Live") else if (Prefs.showLeft) "-" + formatTime(p.duration - at) else formatTime(p.duration)) }
        }
    }
}

/** Buttons that make no sense right now (no other episode, no small window) are left out. */
private fun usable(p: PlayerActivity, c: Control) = when (c) { Control.QUEUE -> p.list.size > 1; Control.WINDOW -> p.canShrink; Control.BALANCE -> p.balance != null && !p.onMpv; Control.STATS -> Prefs.statsOn; else -> true }
private fun act(p: PlayerActivity, c: Control) = when (c) {
    Control.STATS -> p.openPanel(Panel.STATS)
    Control.CLOCK -> Unit
    Control.QUEUE -> p.openPanel(Panel.QUEUE)
    Control.SUBTITLES -> p.openPanel(Panel.SUBTITLES)
    Control.SUB_STYLE -> p.openPanel(Panel.SUB_STYLE)
    Control.INFO -> p.openPanel(Panel.INFO)
    Control.BALANCE -> p.openPanel(Panel.BALANCE)
    Control.SOUND -> p.openPanel(Panel.AUDIO)
    Control.LOCK -> p.lock(true)
    Control.ROTATE -> p.rotate()
    Control.WINDOW -> p.shrink()
    Control.SIZE -> p.openPanel(Panel.SHAPE)
    Control.SPEED, Control.SLEEP -> p.openPanel(Panel.MORE)
    Control.RESTART -> { p.restart(); p.show(Screen.HIDDEN) }
}
@Composable
private fun ControlButton(p: PlayerActivity, c: Control, round: Boolean) {
    if (!usable(p, c)) return
    if (c == Control.CLOCK) {
        val t = @Composable { Text(clockNow(), Modifier.padding(horizontal = 14.dp, vertical = 11.dp).semantics { contentDescription = "Time" }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        if (round) Box(Modifier.pane(CircleShape)) { t() } else t()
        return
    }
    if (round) Round { Tap(c.icon, c.label, size = 19.dp) { act(p, c) } } else Tap(c.icon, c.label) { act(p, c) }
}

/** The frame around a held subtitle. It follows the line that is spoken, and says how big and how high the text is. */
@Composable
private fun SubtitleFrame(p: PlayerActivity) {
    LaunchedEffect(Unit) { while (true) { p.readSubtitle(); kotlinx.coroutines.delay(60) } }
    val r = p.subtitleArea()
    // Place follows the finger at once; only a change of text is animated
    val w by animateFloatAsState(r.width(), Motion.quick(), label = "width")
    val h by animateFloatAsState(r.height(), Motion.quick(), label = "height")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = androidx.compose.ui.platform.LocalDensity.current
        with(d) {
            val top = r.bottom - h
            val label = 34.dp.toPx(); val gap = 10.dp.toPx()
            Box(Modifier.offset((r.centerX() - w / 2).toDp(), top.toDp()).size(w.toDp(), h.toDp()).border(2.dp, Glow, RoundedCornerShape(16.dp)).background(Glow.copy(alpha = 0.12f), RoundedCornerShape(16.dp)))
            Row(Modifier.align(Alignment.TopCenter).offset(y = (if (top > label + gap * 2) top - label - gap else r.bottom + gap).toDp()), Arrangement.spacedBy(8.dp)) {
                Amount("Size", Prefs.subSize); Amount("Height", Prefs.subPosition)
            }
        }
    }
}
@Composable private fun Amount(name: String, v: Int) = Row(Modifier.height(34.dp).clip(CircleShape).background(Glow).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.padding(end = 6.dp), color = OnGlow, fontSize = 14.sp, fontWeight = FontWeight.Medium); Rolling("$v%", v.toFloat(), OnGlow, 14.sp)
}

/** Placed top buttons that did not fit beside the title: they are shown in the ⋮ menu instead. */
private object TopSpill { var list by mutableStateOf<List<Control>>(emptyList()) }

@Composable private fun Round(content: @Composable () -> Unit) = Box(Modifier.pane(CircleShape)) { content() }

// Digits of equal width and a fixed least width: a time that got wider or narrower while dragging resized the seek bar between them,
// so the handle shook under the finger and the picture flicked
@Composable private fun Time(t: String) = Text(t, Modifier.widthIn(min = 46.dp), color = Color(0xE6FFFFFF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
    textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
/** Slim column that fills up; past 100 % the extra loudness is drawn in the accent colour. */
@Composable
private fun GaugeBar(kind: Gauge, v: Int) {
    // Volume: the lower half is the phone's own 0 to 100 %, the upper half the booster up to 500 %
    val top = Prefs.boostLimit.coerceIn(100, PlayerActivity.LOUDEST)
    val share = if (kind != Gauge.VOLUME) v / 100f else if (top <= 100) v / 100f else if (v <= 100) v / 200f else 0.5f + (v - 100) / (2f * (top - 100))
    val fill by animateFloatAsState(share, Motion.quick(), label = "gauge")
    val ink by animateColorAsState(if (v > 100) Glow else Color.White, Motion.quickFade(), label = "ink")
    Column(Modifier.pane(CircleShape).padding(horizontal = 10.dp, vertical = 14.dp).width(34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Rolling("$v", v.toFloat(), ink, 13.sp)
        Box(Modifier.padding(vertical = 10.dp).size(5.dp, 120.dp).clip(CircleShape).background(Color(0x40FFFFFF))) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(fill.coerceIn(0f, 1f)).background(ink))
            if (kind == Gauge.VOLUME) Box(Modifier.align(Alignment.Center).fillMaxWidth().height(2.dp).background(Color.Black))
        }
        Icon(painterResource(if (kind == Gauge.VOLUME) R.drawable.ic_volume_up else R.drawable.ic_light_mode), null, Modifier.size(18.dp), tint = Color.White)
    }
}

// ---------------------------------------------------------------- sheets

/** A pill that turns into a soft square when it is chosen, with the colour following. */
@Composable
fun Chip(text: String, selected: Boolean, font: FontFamily? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val t by animateFloatAsState(if (down) 1.2f else if (selected) 0.8f else 0f, Motion.quick(), label = "shape")
    val size by animateFloatAsState(if (down) 0.93f else 1f, Motion.quick(), label = "size")
    val side by animateDpAsState(if (selected) 18.dp else 15.dp, Motion.quick(), label = "side")
    val back by animateColorAsState(if (selected) Fill else palette.chip, Motion.fade(), label = "back")
    val ink by animateColorAsState(if (selected) OnFill else Paper, Motion.fade(), label = "ink")
    val shape = Morph(CircleShape, t)
    Text(
        text, Modifier.graphicsLayer { scaleX = size; scaleY = size }.onFocusChanged { focused = it.isFocused }.border(2.5.dp, if (focused) Paper else Color.Transparent, shape)
            .clip(shape).background(back).clickable(source, null, onClick = onClick).padding(horizontal = side.coerceAtLeast(0.dp), vertical = 10.dp),
        color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = font, maxLines = 1
    )
}

@Composable
fun ChipRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), Arrangement.spacedBy(8.dp), content = content)

@Composable
fun SliderLine(name: String, value: String, v: Float, range: ClosedFloatingPointRange<Float>, mark: Float? = null, step: ((Int) -> Unit)? = null, onChange: (Float) -> Unit) = Column(Modifier.padding(top = 8.dp)) {
    Row { Text(name, Modifier.weight(1f), color = if (palette.dark) Color(0xD9FFFFFF) else Quiet, fontSize = 13.sp); Text(value, color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    if (step == null) TouchSlider(v.coerceIn(range), range, Modifier.fillMaxWidth(), mark, onChange)
    else Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton(R.drawable.ic_remove, "Less") { step(-1) }
        TouchSlider(v.coerceIn(range), range, Modifier.weight(1f).padding(horizontal = 8.dp), mark, onChange)
        StepButton(R.drawable.ic_add, "More") { step(1) }
    }
}
/** One small step, for values that must be exact. */
@Composable internal fun StepButton(icon: Int, name: String, onClick: () -> Unit) =
    Box(Modifier.size(38.dp).press(CircleShape, name, 0.84f, onClick = onClick).background(palette.chip, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = Paper)
    }

@Composable
private fun Choice(text: String, selected: Boolean, note: String? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().press(RoundedCornerShape(16.dp), depth = 0.97f, onClick = onClick).background(animateColorAsState(if (selected) Glow.copy(alpha = 0.15f) else Color.Transparent, Motion.fade(), label = "back").value).padding(12.dp, 11.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Column(Modifier.weight(1f)) {
        Text(text, color = if (selected) Glow else Color.White, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (note != null) Text(note, color = Color(0xCCFFFFFF), fontSize = 12.sp)
    }
    AnimatedVisibility(selected, enter = Motion.popIn(0.2f), exit = Motion.popOut(0.2f)) { Icon(painterResource(R.drawable.ic_check), "Selected", Modifier.size(18.dp), tint = Glow) }
}

@Composable
private fun ColumnScope.Sheet(p: PlayerActivity, panel: Panel) {
    val tabs = listOf(Panel.SUBTITLES to "Tracks", Panel.SUB_STYLE to "Style", Panel.SUB_SEARCH to "Online")
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (tabs.any { it.first == panel }) Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            tabs.forEach { (to, name) -> Chip(name, panel == to) { if (to == Panel.SUB_SEARCH) p.findSubtitles() else p.openPanel(to) } }
        } else Text(panel.title, Modifier.weight(1f).padding(start = 4.dp), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        if (panel != Panel.RESUME) Tap(R.drawable.ic_close, "Close", size = 20.dp) { p.show(Screen.HIDDEN) }
    }
    LazyColumn(Modifier.weight(1f, fill = false)) {
        when (panel) {
            Panel.RESUME -> item {
                Choice("Resume from ${formatTime(p.resumeAt)}", true) { p.answerResume(true) }
                Choice("Start from the beginning", false) { p.answerResume(false) }
            }
            Panel.SERIES_SUBS -> item {
                val n = p.seriesOffer.size
                Choice(if (n == 1) "Yes, for 1 more episode" else "Yes, for $n more episodes", true) { p.answerSeries(true) }
                Choice("No", false) { p.answerSeries(false) }
            }
            Panel.SHAPE -> item {
                androidx.compose.foundation.layout.FlowRow(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    AspectMode.choices.forEach { m -> Chip(m.label, p.shape == m) { p.changeZoom(Zoom(m)) } }
                }
                androidx.compose.foundation.layout.FlowRow(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    if (p.zoom.percent != 100f) Chip("Undo zoom (${p.zoom.percent.roundToInt()}%)", false) { p.changeZoom(p.zoom.copy(percent = 100f)) }
                    if (p.isLocal) Chip("Use for whole folder", false) { p.zoomForFolder() }
                }
            }
            Panel.AUDIO -> {
                items(p.tracks.filter { it.type == TrackType.AUDIO }) { t -> Choice(t.label, t.selected) { p.select(TrackType.AUDIO, t.id) } }
                item {
                    var v by remember { mutableIntStateOf(p.volume) }
                    SliderLine("Volume, up to ${p.loudest}%", "$v%", v.toFloat(), 0f..p.loudest.toFloat(), 100f) { x -> v = x.roundToInt(); p.changeVolume(v) }
                    if (p.audioDelaySupported) SliderLine("Sound timing", delayText(p.audioDelay), p.audioDelay.toFloat(), -2000f..2000f, 0f, step = { p.changeAudioDelay(p.audioDelay + it * 50) }) { x -> p.changeAudioDelay((x / 50).roundToInt() * 50L) }
                }
            }
            Panel.SUBTITLES -> {
                val subs = p.tracks.filter { it.type == TrackType.SUBTITLE }
                // Out of step with the voices: earlier or later right here, not only under Style
                if (subs.any { it.selected }) item { SliderLine("Timing", delayText(p.subDelay), p.subDelay.toFloat(), -5000f..5000f, 0f, step = { p.changeSubDelay(p.subDelay + it * 100) }) { x -> ((x / 100).roundToInt() * 100L).let { if (it != p.subDelay) p.changeSubDelay(it) } }; Spacer(Modifier.height(6.dp)) }
                item { Choice("Off", subs.none { it.selected }) { p.select(TrackType.SUBTITLE, null) } }
                items(subs) { t -> Choice(t.label, t.selected) { p.select(TrackType.SUBTITLE, t.id) } }
            }
            Panel.QUEUE -> items(p.list) { path ->
                val n = remember(path) { VideoName.parse(path.substringAfterLast('/').substringBeforeLast('.')) }
                val now = path == p.uri
                Row(Modifier.fillMaxWidth().press(RoundedCornerShape(18.dp), depth = 0.97f) { p.play(path) }.background(if (now) Glow.copy(alpha = 0.15f) else Color.Transparent).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(path, Modifier.size(96.dp, 56.dp).clip(RoundedCornerShape(13.dp)))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(n.episode?.let { "Episode $it" } ?: n.text, color = if (now) Glow else Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (now) "Playing" else Resume.get(path)?.let { "${longTime(it.dur - it.pos)} left" } ?: if (Seen.finished(path)) "Watched" else n.title, color = Color(0xB3FFFFFF), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Panel.BALANCE -> item { p.balance?.let { BalanceSheet(it) } }
            Panel.STATS -> item { VideoStats(p.uri, p.title, p.list) }
            Panel.INFO -> item {
                Column {
                    // IMDb rating, year, genres and story on top, when ratings are switched on (the user's wish)
                    val n = remember(p.title) { VideoName.parse(p.title) }
                    rememberFilm(n.title, n.year, n.episode != null)?.let { FilmFacts(it, Modifier.padding(bottom = 14.dp)) }
                    DetailsList(p.uri, Color.White, Color(0xB3FFFFFF))
                }
            }
            Panel.MORE -> item {
                // What Skip intro found in this episode, so it is clear whether it works
                p.marksDone?.let { done ->
                    val m = p.marks
                    val text = when {
                        !done -> "Looking for the intro…"
                        m == null || (!m.hasIntro && m.credits < 0) -> "No intro found in this episode"
                        else -> listOfNotNull(if (m.hasIntro) "Skip intro " + formatTime(m.introStart) + " – " + formatTime(m.introEnd) else "No intro", if (m.credits > 0) "Credits " + formatTime(m.credits) else null).joinToString("  ·  ")
                    }
                    Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_skip_next), null, Modifier.size(18.dp), tint = Color(0xB3FFFFFF))
                        Text(text, Modifier.padding(start = 8.dp), color = Color(0xB3FFFFFF), fontSize = 13.sp)
                    }
                }
                // Buttons that were moved out of the player; speed and sleep timer are below anyway
                val rest = (TopSpill.list + Layout.of(Zone.MENU)).distinct().filter { it != Control.SPEED && it != Control.SLEEP && it != Control.CLOCK && usable(p, it) }
                if (rest.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                    rest.forEach { c ->
                        Row(Modifier.press(CircleShape, c.label) { act(p, c) }.background(palette.chip).padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(c.icon), null, Modifier.size(19.dp), tint = Color.White); Text(c.label, Modifier.padding(start = 8.dp), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                SliderLine("Speed", speedText(p.speed), p.speed, 0.25f..3f, 1f) { v -> p.changeSpeed((v * 20).roundToInt() / 20f) }
                ChipRow { listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { v -> Chip(speedText(v), abs(v - p.speed) < 0.01f) { p.changeSpeed(v) } } }
                Spacer(Modifier.height(10.dp))
                Text("Sleep timer", color = Color(0xD9FFFFFF), fontSize = 13.sp)
                ChipRow {
                    Chip("Off", p.sleep == 0) { p.sleepIn(0) }; Chip("After this video", p.sleep < 0) { p.sleepIn(-1) }
                    listOf(15, 30, 45, 60).forEach { m -> Chip("$m min", p.sleep == m) { p.sleepIn(m) } }
                }
                Choice("Play the next video automatically", Prefs.autoNext) { Prefs.autoNext = !Prefs.autoNext }
                Choice("Background play", p.background) { p.toggleBackground() }
                // Rarely needed, so small: the other engine plays files the first one cannot
                Row(Modifier.padding(top = 6.dp).press(CircleShape, "Play another way") { p.switchEngine(); p.show(Screen.HIDDEN) }.padding(12.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_replay), null, Modifier.size(16.dp), tint = Color(0xB3FFFFFF)); Text("Play another way", Modifier.padding(start = 8.dp), color = Color(0xB3FFFFFF), fontSize = 13.sp)
                }
            }
            Panel.SUB_STYLE -> item {
                SliderLine("Timing", delayText(p.subDelay), p.subDelay.toFloat(), -5000f..5000f, 0f, step = { p.changeSubDelay(p.subDelay + it * 100) }) { x -> ((x / 100).roundToInt() * 100L).let { if (it != p.subDelay) p.changeSubDelay(it) } }
                SubtitleStyle { p.subtitleStyleChanged() }
            }
            Panel.SUB_SEARCH -> {
                item {
                    ChipRow {
                        OnlineSubs.matches.forEach { m -> Chip((m.name + " " + m.year).trim(), m == OnlineSubs.match) { p.chooseTitle(m) } }
                        if (!OnlineSubs.busy) Chip("Other name…", false) { p.editSubtitleWords() }
                    }
                    if (OnlineSubs.languages.isNotEmpty()) ChipRow { OnlineSubs.languages.forEach { l -> Chip(OnlineSubs.languageLabel(l), l == OnlineSubs.language) { Prefs.subLanguage = l } } }
                    if (OnlineSubs.busy) Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { Waiting(size = 48.dp) }
                    if (OnlineSubs.status.isNotEmpty()) Text(OnlineSubs.status, Modifier.fillMaxWidth().padding(12.dp), color = Color(0xD9FFFFFF), fontSize = 14.sp, textAlign = TextAlign.Center)
                }
                itemsIndexed(OnlineSubs.results, key = { _, s -> s.url }) { i, s -> Choice(s.release, false, if (i == 0 && s.score >= 6) "Best match for this file" else null) { p.downloadSubtitle(s) } }
            }
        }
    }
}

/** Used in the player and in the settings. */
@Composable
fun SubtitleStyle(changed: () -> Unit) = Column {
    fun set(block: () -> Unit) { block(); changed() }
    SliderLine("Size", "${Prefs.subSize}%", Prefs.subSize.toFloat(), PlayerActivity.SUB_SMALLEST.toFloat()..PlayerActivity.SUB_LARGEST.toFloat(), 100f, step = { set { Prefs.subSize = (Prefs.subSize + it * 5).coerceIn(PlayerActivity.SUB_SMALLEST, PlayerActivity.SUB_LARGEST) } }) { v -> set { Prefs.subSize = (v / 5).roundToInt() * 5 } }
    ChipRow {
        Fonts.names().forEach { n ->
            val family = remember(n) { runCatching { FontFamily(Fonts.typeface(n, false)) }.getOrNull() }
            Chip(n, Prefs.subFont == n, family) { set { Prefs.subFont = n } }
        }
    }
    Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
        subtitleColors.forEach { (name, c) ->
            val on = Prefs.subColor == c.toInt()
            // The chosen colour carries a small check (the accent ring around it did not look good)
            val mark by animateFloatAsState(if (on) 1f else 0f, Motion.quick(), label = "check")
            val light = Color(c).luminance() > 0.5f
            Box(Modifier.size(36.dp).press(CircleShape, name, 0.85f) { set { Prefs.subColor = c.toInt() } }.padding(3.dp).clip(CircleShape).background(Color(c)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp).graphicsLayer { scaleX = mark; scaleY = mark; alpha = mark }, tint = if (light) Color.Black else Color.White)
            }
        }
    }
    ChipRow {
        edgeNames.forEachIndexed { i, n -> Chip(if (i == 0) "No edge" else n, Prefs.subEdge == i) { set { Prefs.subEdge = i } } }
        Chip("Bold", Prefs.subBold) { set { Prefs.subBold = !Prefs.subBold } }
        Chip("Video's own style", !Prefs.subOverride) { set { Prefs.subOverride = !Prefs.subOverride } }
    }
    SliderLine("Background", "${Prefs.subBackground}%", Prefs.subBackground.toFloat(), 0f..100f) { v -> set { Prefs.subBackground = (v / 5).roundToInt() * 5 } }
    SliderLine("Height from bottom", "${Prefs.subPosition}%", Prefs.subPosition.toFloat(), 0f..90f, step = { set { Prefs.subPosition = (Prefs.subPosition + it).coerceIn(0, 90) } }) { v -> set { Prefs.subPosition = v.roundToInt() } }
}

// ---------------------------------------------------------------- gestures

/**
 * Tap: controls. Hold: double speed, or on a subtitle: select it, then drag moves and two fingers resize it. Double tap: skip at the sides, pause in the middle. Two fingers: zoom, always from the centre.
 * One finger: sideways seeks with a live picture (faster the further it goes), up / down is brightness (left half) or volume (right half).
 * Volume stops at 100 %; only a new swipe that starts there goes on to 200 %.
 */
private fun Modifier.playerGestures(p: PlayerActivity): Modifier = this
    .pointerInput("taps") {
        detectTapGestures(
            onTap = { o -> if (p.editing) { if (!p.onSubtitle(o.x, o.y)) p.editSubtitle(false) } else p.show(if (p.screen == Screen.HIDDEN) Screen.CONTROLS else Screen.HIDDEN) },
            onLongPress = { }, // only so that a long press is not taken for a tap; the hold itself is below
            onDoubleTap = { o ->
                if (p.editing) { if (!p.onSubtitle(o.x, o.y)) p.editSubtitle(false) } else when {
                    o.x < size.width / 3f -> p.jump(-1)
                    o.x > size.width * 2 / 3f -> p.jump(1)
                    else -> p.togglePlay()
                }
            }
        )
    }
    .pointerInput("moves") {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed) return@awaitEachGesture // a button or the seek bar has it
            // Swipes from the very edge belong to the system (back, status bar)
            val edge = 24.dp.toPx()
            val usable = down.position.x > edge && down.position.x < size.width - edge && down.position.y > edge
            var axis = 0 // 1 seek, 2 volume or brightness
            var tried = false // the hold is tried once per touch
            var low = Prefs.subPosition.toFloat(); var size2 = Prefs.subSize.toFloat()
            var raw = p.zoom.percent
            val from = p.position
            val right = down.position.x > size.width / 2f
            val level = if (right) p.volume else p.brightness
            var grip = down.position // where the swipe was recognised: it starts from zero there, without a jump
            val most = if (level >= 100) p.loudest else 100; var stopped = false
            val span = minOf(size.height.toFloat(), size.width * 1.3f)
            try {
                while (true) {
                    // Holding still starts double speed. Start and end live in this one place, so it can never get stuck.
                    val waiting = !tried && !p.editing && axis == 0 && !p.pinching && usable
                    val left = 450 - (android.os.SystemClock.uptimeMillis() - down.uptimeMillis)
                    val ev = if (!waiting) awaitPointerEvent() else if (left > 0) withTimeoutOrNull(left) { awaitPointerEvent() } else null
                    if (ev == null) { tried = true; if (p.onSubtitle(down.position.x, down.position.y)) p.editSubtitle(true) else if (p.screen != Screen.PANEL) p.hold(true); continue }
                    val fingers = ev.changes.filter { it.pressed }
                    if (fingers.isEmpty()) break
                    if (p.editing) { // the fingers belong to the subtitle, not to the video
                        if (fingers.size >= 2) { size2 *= ev.calculateZoom(); p.resizeSubtitle(size2.roundToInt()) }
                        else { low -= (fingers[0].position.y - fingers[0].previousPosition.y) / size.height * 100; if (kotlin.math.abs(fingers[0].position.y - down.position.y) > viewConfiguration.touchSlop) p.moveSubtitle(low.roundToInt()) }
                        ev.changes.forEach { if (it.position != it.previousPosition) it.consume() }
                        continue
                    }
                    if (fingers.size >= 2 && axis == 0) {
                        p.pinching = true
                        raw = (raw * ev.calculateZoom()).coerceIn(Zoom.MIN, Zoom.MAX)
                        p.changeZoom(p.zoom.copy(percent = raw.roundToInt().toFloat()), save = false)
                        ev.changes.forEach { it.consume() }
                    } else if (!p.pinching && !p.holding && usable) {
                        val d = fingers[0].position - down.position
                        if (axis == 0 && d.getDistance() > viewConfiguration.touchSlop * 1.5f) { axis = if (abs(d.x) > abs(d.y)) 1 else 2; grip = fingers[0].position }
                        if (axis == 1 && p.duration > 0) {
                            // Short swipes are exact, long ones go far: across the screen is 90 s plus up to a quarter of the video (15 min at most)
                            val f = (d.x / size.width).coerceIn(-1.5f, 1.5f)
                            val far = minOf(p.duration / 4, 15 * 60_000L)
                            p.scrubTo(from + (f * minOf(90_000L, p.duration) + f * abs(f) * far).toLong())
                        }
                        if (axis == 2) {
                            val by = (grip.y - fingers[0].position.y) / span
                            if (right) {
                                // The booster has four times the range, so it moves four times as fast
                                val v = level + (by * (if (level >= 100) 460 else 115)).roundToInt()
                                if (most == 100 && v >= 100 && !stopped) { stopped = true; p.buzz() } else if (v < 97) stopped = false
                                p.changeVolume(v.coerceAtMost(most))
                            } else p.changeBrightness(level + (by * 130).roundToInt())
                        }
                        if (axis != 0) ev.changes.forEach { it.consume() }
                    }
                }
            } finally {
                p.hold(false)
                if (axis == 1) p.endScrub()
                if (p.pinching) { p.pinching = false; p.saveZoom() }
            }
        }
    }

/** How often and how long this video was watched: the total, then each sitting (newest first). */
@Composable
private fun VideoStats(path: String, title: String, folder: List<String>) {
    val v = remember(path) { Stats.of(path) }
    // An episode: the whole series too, summed over its episodes in this folder
    val episode = remember(title) { VideoName.parse(title).episode != null }
    val all = remember(path, folder) { if (episode && folder.size > 1) Stats.series(folder) else null }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val day = remember { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM) }
    val time = remember { android.text.format.DateFormat.getTimeFormat(ctx) }
    @Composable fun Line(k: String, value: String) = Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(k, Modifier.weight(0.45f), color = Color(0xB3FFFFFF), fontSize = 14.sp)
        Text(value, Modifier.weight(0.55f), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
    Column(Modifier.fillMaxWidth()) {
        Line("Watched", when (v.sessions.size) { 0 -> "Not yet"; 1 -> "Once"; else -> "${v.sessions.size} times" })
        Line("Time watched", if (v.total > 0) watchTime(v.total) else "None")
        Line("Finished", when (v.finished) { 0 -> "Not yet"; 1 -> "Once"; else -> "${v.finished} times" })
        if (all != null) {
            Text("Whole series", Modifier.padding(top = 14.dp, bottom = 4.dp), color = Glow, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Line("Time watched", if (all.total > 0) watchTime(all.total) else "None")
            Line("Episodes watched", "${all.watches} " + if (all.watches == 1) "time" else "times")
            Line("Finished", "${all.finished} of ${all.episodes} episodes")
        }
        if (v.sessions.isNotEmpty()) {
            Text("Each time", Modifier.padding(top = 14.dp, bottom = 4.dp), color = Glow, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            v.sessions.take(12).forEach { (at, ms) -> val d = java.util.Date(at); Line(day.format(d) + ", " + time.format(d), watchTime(ms)) }
        }
    }
}
