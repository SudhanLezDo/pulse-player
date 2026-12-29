package com.pulseplayer.app

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

enum class Screen { HIDDEN, CONTROLS, ZOOM, PANEL }
enum class Gauge { VOLUME, BRIGHTNESS }
enum class Panel(val title: String) { SUBTITLES("Subtitles"), SUB_STYLE("Subtitle style"), SUB_SEARCH("Find subtitles"), AUDIO("Audio"), SHAPE("Picture size"), RESUME("Resume?"), MORE("More"), QUEUE("In this folder"), INFO("Media details"), STATS("Statistics"), BALANCE("Sound balance"), SERIES_SUBS("Other episodes too?");

    /** Order of the subtitle tabs, so they slide the right way. */
    val deep get() = when (this) { SUB_SEARCH -> 2; SUB_STYLE -> 1; else -> 0 }
}

class PlayerActivity : ComponentActivity(), EngineListener {
    private lateinit var root: FrameLayout
    private lateinit var videoHost: FrameLayout
    /** Black over the video until it is ready, then faded away: the first picture comes in softly instead of popping in. */
    private lateinit var cover: View
    private var covered = false
    private lateinit var compose: ComposeView
    private var engine: Engine? = null

    // ---- state shown by the interface
    var screen by mutableStateOf(Screen.HIDDEN)
    var panel by mutableStateOf(Panel.SUBTITLES)
    var zoom by mutableStateOf(Zoom()); private set
    var inFront by mutableStateOf(true); private set
    var lockShown by mutableStateOf(false); private set
    var locked by mutableStateOf(false)          // phone: touches do nothing until unlocked
    var gauge by mutableStateOf<Pair<Gauge, Int>?>(null); private set
    var pinching by mutableStateOf(false)
    var picture by mutableStateOf<Picture?>(null); private set
    var scrubbing by mutableStateOf(false); private set
    var title by mutableStateOf("")
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    var playing by mutableStateOf(true)
    var buffering by mutableStateOf(true)
    var tracks by mutableStateOf<List<Track>>(emptyList())
    var audioDelaySupported by mutableStateOf(false)
    var speed by mutableStateOf(1f); private set
    var boost by mutableIntStateOf(100); private set
    /** The film plays in mpv (Plays everything, or handed over): no sound balance there. */
    var onMpv by mutableStateOf(false); private set
    var subDelay by mutableLongStateOf(0L); private set
    var audioDelay by mutableLongStateOf(0L); private set
    var message by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var seekTarget by mutableStateOf<Long?>(null) // shown while the remote is held
    var hasNext by mutableStateOf(false)
    var hasPrevious by mutableStateOf(false)
    var resumeAt by mutableLongStateOf(0L)

    val isTv by lazy { isTv(this) }
    val frost = VideoFrost()
    val previews by lazy { Previews(this) }
    var uri = ""; private set
    private var choseTracks = false
    private var newSubtitle: File? = null // just downloaded: switch it on
    var list by mutableStateOf<List<String>>(emptyList()); private set
    val number get() = list.indexOf(uri) + 1
    /** Minutes until the player stops, 0 = off. */
    var sleep by mutableIntStateOf(0); private set
    var holding by mutableStateOf(false); private set
    var small by mutableStateOf(false); private set // picture in picture
    private var videoW = 0f
    private var videoH = 0f
    private var startedOnMpv = false
    private var resumeOnReturn = false
    private var okLongPress = false
    private val ownedKeys = HashSet<Int>()

    private val tick = object : Runnable {
        private var n = 0
        private var last = 0L
        override fun run() {
            engine?.let { position = it.position; duration = it.duration }
            // Watching time for the statistics: only while the picture really moves
            val now = android.os.SystemClock.uptimeMillis()
            if (last > 0 && engine?.playing == true && !buffering && !scrubbing && inFront) Stats.add(uri, (now - last).coerceAtMost(1000))
            last = now
            if (++n % 20 == 0) { saveProgress(); Stats.save() }
            // The countdown of the next episode card ran out (it counts in playing time, so a pause holds it)
            if (nextShown && Prefs.autoNext && position >= nextAt + 10_000 && engine?.playing == true) playNext()
            if (inBackground && n % 8 == 0) { tellSession(); PlaybackService.update(this@PlayerActivity) } // the time in the notification moves on
            root.postDelayed(this, 250)
        }
    }
    // ---- skip intro and the next episode
    /** Intro and credits of this episode, once found (on the phone, from the sound). */
    var marks by mutableStateOf<Marks?>(null); private set
    /** The next episode of the same show, or null (a film, the last episode). */
    var nextEpisode by mutableStateOf<String?>(null); private set
    var nextCancelled by mutableStateOf(false); private set
    /** null: no episode; false: still looking; true: done (marks may still be empty). */
    var marksDone by mutableStateOf<Boolean?>(null); private set
    private var nextFired = false
    private var doneUri: String? = null
    val introNow: Boolean get() = marks?.let { it.hasIntro && position >= it.introStart && position < it.introEnd - 1500 } == true
    /** When the next episode card comes: at the end credits, else 15 s before the end. */
    val nextAt: Long get() = if (nextEpisode == null || duration < 5 * 60_000 || sleep < 0) -1 else marks?.credits?.takeIf { it > 0 && it < duration - 5_000 } ?: (duration - 15_000)
    val nextShown: Boolean get() = nextAt > 0 && position >= nextAt && !nextCancelled && !locked
    fun skipIntro() { marks?.let { engine?.seekTo(it.introEnd); position = it.introEnd } }
    fun introEndsHere() { Intro.endsHere(uri, position); marks = Intro.saved(uri); toast("Intro end saved for this season") }
    fun playNext() { if (nextFired) return; nextFired = true; doneUri = uri; Stats.finished(uri); skip(1) }
    fun cancelNext() { nextCancelled = true }
    private fun findMarks(path: String, siblings: List<String>) {
        marks = null; nextCancelled = false; nextFired = false; marksDone = null
        val me = VideoName.parse(File(path).nameWithoutExtension)
        nextEpisode = siblings.getOrNull(siblings.indexOf(path) + 1)?.takeIf { me.episode != null && VideoName.parse(File(it).nameWithoutExtension).let { n -> n.episode != null && n.title.equals(me.title, true) } }
        if (me.episode == null || !path.startsWith("/")) return
        marksDone = false
        lifecycleScope.launch {
            val m = withContext(Intro.worker) { runCatching { Intro.scan(path, siblings) }.getOrNull() }
            if (uri == path) { marks = m; marksDone = true }
            nextEpisode?.let { Intro.lookAhead(listOf(it), siblings) } // ready when it starts
        }
    }

    private val hide = Runnable { if (screen == Screen.CONTROLS && playing) screen = Screen.HIDDEN }
    private val clearMessage = Runnable { message = null }
    private val clearGauge = Runnable { gauge = null }
    private val commitSeek = Runnable { endScrub() }

    /** Sends the newest wanted position as soon as the previous frame is on screen, so the picture follows the finger. */
    private var sentSeek = -1L
    private var sentAt = 0L
    private var sentRough = false
    private val liveSeek = object : Runnable {
        override fun run() {
            val e = engine ?: return
            val target = seekTarget ?: return
            val now = android.os.SystemClock.uptimeMillis()
            val moved = target != sentSeek
            if ((moved || sentRough) && (e.settled || now - sentAt > 600)) {
                sentRough = moved && sentSeek >= 0 && abs(target - sentSeek) > 1500
                sentSeek = target; sentAt = now
                e.seekTo(target, sentRough)
            }
            root.postDelayed(this, 30)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppIcon.showInRecents(this) // Recents shows the chosen icon while a film plays too
        edgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // Phones: the player opens as the list is held, and right after the opening the screen turns with Android's rotate animation
        // (the user wants to see it turn). A video known to be tall (its thumbnail) stays upright.
        // The turn is a cross-fade, not the screen spinning: the list melts into the landscape player
        // Phones: Android's own rotate animation (the user's wish); TVs do not turn
        window.attributes = window.attributes.apply { rotationAnimation = if (isTv(this@PlayerActivity)) WindowManager.LayoutParams.ROTATION_ANIMATION_CROSSFADE else WindowManager.LayoutParams.ROTATION_ANIMATION_ROTATE }
        // Turning follows the phone (the user's wish after the app's own turns gave double rotations): with auto-rotate on the app asks for
        // nothing and the screen turns when the phone does; with it off, a wide film opens in landscape (Android turns once as it opens)
        if (!isTv) intent.data?.let { u ->
            val path = if (u.scheme == "file") u.path.orEmpty() else u.toString()
            fitTo(!(path in TallVideos.paths || Thumbs.ready(path)?.let { it.height > it.width } == true))
        }
        root = FrameLayout(this)
        videoHost = FrameLayout(this)
        compose = ComposeView(this).apply { setContent { AppTheme { if (isTv) TvPlayer(this@PlayerActivity) else PhonePlayer(this@PlayerActivity) } } }
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        root.addView(videoHost, match, match)
        cover = View(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        root.addView(cover, match, match)
        root.addView(compose, match, match)
        setContentView(root)
        fullscreen()
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) root.post { place() } }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
        start(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The notification of background play only brings the film forward: no address, nothing to load (it used to close the player)
        if (intent.data == null) return
        setIntent(intent)
        start(intent)
    }

    private fun fullscreen() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else @Suppress("DEPRECATION") {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    private fun start(i: Intent) {
        val data = i.data ?: return finish()
        // The same file can be named in several ways; progress belongs to one of them
        val path = if (data.scheme == "file") data.path!!.replaceFirst(Regex("^/(sdcard|mnt/sdcard)/"), "/storage/emulated/0/") else data.toString()
        // A folder is no video: it must never land in Continue watching, where Delete would take the whole folder
        if (path.startsWith("/") && File(path).isDirectory) return finish()
        load(path)
    }

    private fun load(path: String) {
        saveProgress()
        if (path != uri && !inBackground) background = false // per film; the next episode that starts by itself in the background goes on in it
        uri = path
        ShowStore.enter(path)
        ShowStore.speed(path)?.let { speed = it }
        val local = path.startsWith("/")
        title = if (local) File(path).nameWithoutExtension else displayName(Uri.parse(path))
        list = if (local) Library.siblings(path) else emptyList()
        val at = list.indexOf(path)
        findMarks(path, list)
        hasPrevious = at > 0
        hasNext = at >= 0 && at < list.lastIndex
        zoom = ZoomStore.get(path)
        newSubtitle = null; editing = false
        OnlineSubs.reset(path, title)
        subDelay = ShowStore.delay(path, "sub"); audioDelay = ShowStore.delay(path, "audio"); error = null; startedOnMpv = false
        videoW = 0f; videoH = 0f; picture = null
        bars = Bars(); cancelScrub(); previews.open(path, look = !isTv) { bars = it; place() } // a TV has one video chip, and it is needed for the start
        resumeAt = Resume.get(path)?.pos ?: 0
        Seen.open(path)
        if (resumeAt > 0 && Prefs.askResume) {
            closeEngine()
            panel = Panel.RESUME; screen = Screen.PANEL
        } else {
            if (resumeAt > 0) toast("Resumed at ${formatTime(resumeAt)}")
            afterEntering { open(Prefs.engine == 2, resumeAt) }
        }
    }

    // ---- the opening zoom first, then the film: starting the video while the window still zooms in made the TV's graphics chip drop pictures
    private var entered = false
    private var waiting: (() -> Unit)? = null
    private val enterFallback = Runnable { onEnterAnimationComplete() } // the TV never reports the end: start right after the zoom (240 ms) anyway
    private fun afterEntering(go: () -> Unit) {
        // Measured on the TV: mpv's first picture comes after the 240 ms zoom anyway, so waiting only cost time (1.15 s instead of under 1)
        go(); return
        waiting = go
        root.removeCallbacks(enterFallback); root.postDelayed(enterFallback, 280)
    }
    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        entered = true
        root.removeCallbacks(enterFallback)
        waiting?.let { waiting = null; it() }
    }

    fun answerResume(resume: Boolean) {
        screen = Screen.HIDDEN
        if (!resume) { Resume.forget(uri); resumeAt = 0 }
        open(Prefs.engine == 2, resumeAt)
    }

    private fun displayName(u: Uri): String = runCatching {
        contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: u.lastPathSegment ?: u.toString()

    private fun open(mpv: Boolean, at: Long) {
        closeEngine()
        startedOnMpv = mpv; choseTracks = false
        tracks = emptyList(); buffering = true; playing = true; position = at; duration = 0; error = null
        val e = try {
            if (mpv) MpvEngine(this, videoHost, this) else ExoEngine(this, videoHost, this)
        } catch (t: Throwable) {
            error = "The player could not start: ${t.message}"
            return
        }
        engine = e
        cover.animate().cancel(); cover.alpha = 1f; covered = true
        if (inBackground) e.setVideoEnabled(false)
        // mpv here has no balance filter (its sound library is a small build): asking for one silenced the film (headphones with a saved
        // balance on Plays everything). So mpv never gets one, and Sound balance is hidden while it plays
        onMpv = mpv
        if (mpv) balance?.own = { false }
        frost.follow(e, keep = turn != null)
        audioDelaySupported = e.supportsAudioDelay
        if (zoom.percent > 100f || zoom.mode !in setOf(AspectMode.AUTO, AspectMode.FIT)) e.expectZoom()
        e.open(uri, at, Library.subtitlesFor(this, uri).sortedByDescending { it == newSubtitle })
        if (speed != 1f) e.setSpeed(speed)
        if (boost != 100) e.setBoost(boost)
        if (subDelay != 0L) e.setSubtitleDelay(subDelay)
        if (audioDelay != 0L) e.setAudioDelay(audioDelay)
        root.removeCallbacks(tick)
        root.postDelayed(tick, 250)
        keepScreenOn()
    }

    private fun closeEngine() { cancelScrub(); frost.follow(null, keep = turn != null); engine?.release(); engine = null }

    fun switchEngine() = open(!startedOnMpv, position)

    private fun saveProgress() {
        val e = engine ?: return
        if (uri.isNotEmpty() && uri == doneUri) Resume.save(uri, title, e.duration, e.duration) // left at the credits for the next episode: watched
        else if (uri.isNotEmpty() && !e.buffering) Resume.save(uri, title, e.position, e.duration)
    }

    // ---- engine events
    override fun onPlayState() {
        engine?.let { playing = it.playing; buffering = it.buffering }
        keepScreenOn()
        if (inBackground) { tellSession(); PlaybackService.update(this) } // pause / play from the notification shows at once
        if (covered && engine?.buffering == false) { root.removeCallbacks(uncover); root.postDelayed(uncover, 1500) }
    }
    /** The picture is really there: the black cover melts away. ("Ready" came about 0.3 s earlier on the TV: the fade went over an empty screen and the picture then popped in.) */
    private val uncover = Runnable { onFirstPicture() } // a file that never reports a picture (sound only) still loses the cover
    override fun onFirstPicture() {
        root.removeCallbacks(uncover)
        if (!covered) return
        covered = false
        cover.animate().alpha(0f).setDuration(320).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }
    /** Paused or failed: the phone may switch its screen off as usual. */
    private fun keepScreenOn() {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (engine?.playing == true && error == null) window.addFlags(flag) else window.clearFlags(flag)
    }
    override fun onTracks() {
        val e = engine ?: return
        tracks = e.tracks
        if (tracks.isEmpty()) return
        // Once per video: what was chosen for it, or for another episode of the same series
        if (!choseTracks) {
            choseTracks = true
            (ShowStore.wanted(uri, TrackType.AUDIO, tracks) ?: ShowStore.preferredSound(tracks))?.let { if (!it.selected) e.select(TrackType.AUDIO, it.id) }
            if (newSubtitle == null) ShowStore.wanted(uri, TrackType.SUBTITLE, tracks)?.let { if (!it.selected) e.select(TrackType.SUBTITLE, it.id) }
        }
        val wanted = newSubtitle ?: return
        val t = tracks.firstOrNull { it.type == TrackType.SUBTITLE && it.label.contains(wanted.name) } ?: return
        newSubtitle = null
        select(TrackType.SUBTITLE, t.id)
    }
    override fun onVideo(width: Float, height: Float, fps: Float) {
        val first = videoW == 0f
        videoW = width; videoH = height
        if (first && !isTv) fitTo(width >= height) // the rotate button changes it
        place()
        if (Prefs.matchRefresh) matchRefresh(fps)
    }
    override fun onEnded() {
        Resume.save(uri, title, duration, duration)
        Stats.finished(uri)
        if (sleep < 0 || nextCancelled) { finish(); return } // Cancel on the next episode card: no next episode at the end either
        if (Prefs.autoNext && hasNext) root.post { skip(1) } else finish()
    }
    /** Automatic: go on in the other way, at the same place, and begin like that next time. */
    override fun onSession(id: Int) { balance?.attach(id) }
    override fun onSlow(kind: String) {
        if (Prefs.engine != 0) return
        Slow.add(kind)
        root.post { if (!startedOnMpv && !isFinishing) open(true, engine?.position?.takeIf { it > 0 } ?: resumeAt) }
    }
    override fun onFail(message: String) {
        // Posted, because the engine must not be released inside its own callback
        root.post {
            if (!startedOnMpv && Prefs.engine != 1) {
                open(true, if (position > 0) position else resumeAt)
            } else {
                closeEngine()
                keepScreenOn()
                buffering = false
                android.util.Log.w("PulsePlayer", "playback failed: $message")
                error = if (Prefs.engine == 1) "This device can't play this video by itself. Set Video decoding to Automatic in the settings." else "This video can't be played. The file may be damaged."
            }
        }
    }

    /** Choose a screen mode of the same size whose refresh rate is a multiple of the video's. */
    private fun matchRefresh(fps: Float) {
        if (fps < 10) return
        @Suppress("DEPRECATION") val display = windowManager.defaultDisplay
        val now = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .filter { val r = it.refreshRate / fps; r > 0.99f && abs(r - Math.round(r)) < 0.005f * r }
            .minByOrNull { it.refreshRate } ?: return
        if (best.modeId != window.attributes.preferredDisplayModeId)
            window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    // ---- picture
    private var bars = Bars()
    /** The size in use, also when it was not chosen by hand. */
    var shape by mutableStateOf(AspectMode.FIT); private set
    private fun base(): Pair<Float, Float>? {
        val vw = root.width.toFloat(); val vh = root.height.toFloat()
        if (videoW <= 0 || videoH <= 0 || vw <= 0 || vh <= 0) return null
        fun fit(aspect: Float) = if (vw / vh > aspect) vh * aspect to vh else vw to vw / aspect
        // Sizes are worked out for the film itself; bars inside the file end up outside the screen
        val sx = 1 - 2 * bars.side; val sy = 1 - 2 * bars.top
        val a = (videoW * sx) / (videoH * sy)
        fun whole(film: Pair<Float, Float>) = film.first / sx to film.second / sy
        fun cover() = if (vw / vh > a) vw to vw / a else vh * a to vh
        val mode = if (zoom.mode == AspectMode.AUTO) AspectMode.FIT else zoom.mode
        shape = mode
        return when (mode) {
            AspectMode.CROP -> whole(cover())
            AspectMode.STRETCH -> whole(vw to vh)
            AspectMode.ORIGINAL -> videoW to videoH
            AspectMode.R16_9 -> fit(16f / 9)
            AspectMode.R4_3 -> fit(4f / 3)
            AspectMode.R21_9 -> fit(64f / 27)
            else -> whole(fit(a))
        }
    }

    private fun place() {
        val (bw, bh) = base() ?: return
        val vw = root.width.toFloat(); val vh = root.height.toFloat()
        val w = bw * zoom.percent / 100; val h = bh * zoom.percent / 100
        picture = Picture(w, h, vw, vh).also { engine?.place(it) }
    }

    fun changeZoom(z: Zoom, save: Boolean = true) {
        if (z.percent == 100f && zoom.percent != 100f) buzz()
        zoom = z.copy(percent = z.percent.coerceIn(Zoom.MIN, Zoom.MAX))
        place()
        if (save) saveZoom()
    }
    fun saveZoom() = ZoomStore.save(uri, zoom)
    fun zoomForFolder() { ZoomStore.saveForFolder(uri, zoom); toast("Saved for every video in this folder") }
    val isLocal get() = uri.startsWith("/")

    // ---- the subtitle can be held, then moved and resized with the fingers
    var editing by mutableStateOf(false); private set
    private var subText by mutableStateOf("")
    /** Takes over the line on the screen. In a pause of the dialogue the last one counts. */
    fun readSubtitle(): Boolean { val t = engine?.subtitleText.orEmpty(); if (t.isNotBlank()) subText = t; return t.isNotBlank() }
    /** Where the subtitle is, in pixels of the screen: measured like the player draws it, so long lines that wrap count too. */
    fun subtitleArea(): android.graphics.RectF {
        val w = root.width.toFloat(); val h = root.height.toFloat()
        val ink = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        ink.textSize = minOf(w, h) * 0.0533f * Prefs.subSize / 100f
        ink.typeface = Fonts.typeface(Prefs.subFont, Prefs.subBold)
        val text = android.text.StaticLayout.Builder.obtain(subText, 0, subText.length, ink, (w - ink.textSize * 0.25f).toInt().coerceAtLeast(1)).build()
        val wide = (0 until text.lineCount).maxOfOrNull { text.getLineWidth(it) } ?: 0f
        val side = ink.textSize * 0.6f; val air = ink.textSize * 0.3f
        val half = (wide / 2 + side).coerceIn(minOf(w, h) * 0.12f, w / 2)
        val low = h * (1 - Prefs.subPosition / 100f)
        return android.graphics.RectF(w / 2 - half, low - text.height - air, w / 2 + half, low + air)
    }
    fun onSubtitle(x: Float, y: Float): Boolean {
        val there = readSubtitle()
        if (!editing && (!there || screen != Screen.HIDDEN)) return false
        val room = 22 * resources.displayMetrics.density // easier to hit than to see
        return subtitleArea().apply { inset(-room, -room) }.contains(x, y)
    }
    fun editSubtitle(on: Boolean) { if (editing == on) return; editing = on; engine?.keepSubtitle(on); if (on) { screen = Screen.HIDDEN; buzz() } }
    fun moveSubtitle(percent: Int) { val v = percent.coerceIn(0, 90); if (v != Prefs.subPosition) { Prefs.subPosition = v; subtitleStyleChanged() } }
    fun resizeSubtitle(percent: Int) { val v = percent.coerceIn(SUB_SMALLEST, SUB_LARGEST); if (v != Prefs.subSize) { if ((v > 100) != (Prefs.subSize > 100)) buzz(); Prefs.subSize = v; subtitleStyleChanged() } }

    // ---- extras
    private val sleepNow = Runnable { engine?.setPlaying(false); saveProgress(); finish() }
    /** [minutes] 0 = off, -1 = after this video. */
    fun sleepIn(minutes: Int) {
        sleep = minutes
        root.removeCallbacks(sleepNow)
        if (minutes > 0) root.postDelayed(sleepNow, minutes * 60_000L)
        toast(when { minutes == 0 -> "Sleep timer off"; minutes < 0 -> "Stops after this video"; else -> "Stops in $minutes minutes" })
    }
    /** Double tap at a side: the seconds add up while you keep tapping. */
    var burst by mutableStateOf<Pair<Int, Int>?>(null); private set
    private val clearBurst = Runnable { burst = null }
    fun jump(way: Int) {
        burst = way to (burst?.takeIf { it.first == way }?.second ?: 0) + Prefs.seekStep
        root.removeCallbacks(clearBurst); root.postDelayed(clearBurst, 750)
        buzz()
        seekBy(way * seekStep(0))
    }
    fun hold(on: Boolean) {
        if (holding == on || (on && !playing)) return
        holding = on
        engine?.setSpeed(if (on) 2f else speed)
        if (on) buzz()
    }
    fun buzz() { compose.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
    fun play(path: String) { if (path != uri) load(path); show(Screen.HIDDEN) }
    fun liftSubtitles(share: Float) { engine?.liftSubtitles(share) }

    val canShrink get() = !isTv && packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
    fun shrink() {
        screen = Screen.HIDDEN
        val w = videoW.coerceAtLeast(1f); val h = videoH.coerceAtLeast(1f)
        val ratio = if (w / h > 2.35f) android.util.Rational(235, 100) else if (w / h < 0.43f) android.util.Rational(43, 100) else android.util.Rational(w.toInt(), h.toInt())
        // Android zooms the window from this rectangle into the corner, like YouTube, when it knows where the picture is
        val p = picture
        val hint = if (p != null) android.graphics.Rect(((p.viewW - p.w) / 2).toInt().coerceAtLeast(0), ((p.viewH - p.h) / 2).toInt().coerceAtLeast(0), ((p.viewW + p.w) / 2).toInt().coerceAtMost(root.width), ((p.viewH + p.h) / 2).toInt().coerceAtMost(root.height)) else null
        val b = android.app.PictureInPictureParams.Builder().setAspectRatio(ratio)
        if (hint != null && !hint.isEmpty) b.setSourceRectHint(hint)
        if (android.os.Build.VERSION.SDK_INT >= 31) b.setSeamlessResizeEnabled(true)
        runCatching { enterPictureInPictureMode(b.build()) }
    }
    override fun onPictureInPictureModeChanged(inPip: Boolean, config: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(inPip, config)
        small = inPip
        if (inPip) screen = Screen.HIDDEN
        else {
            // Full screen again: in the film's own shape, and the picture placed for the new size
            if (videoW > 0) fitTo(videoW >= videoH)
            root.post { place() }
        }
    }

    // ---- actions
    fun togglePlay() { engine?.let { it.setPlaying(!it.playing) }; wake() }
    /** Going to another video looks like turning a page. [way] 1 = next, -1 = previous; [from] = the last picture, [w] x [h] on the screen (0 = whole page). */
    class Turn(val way: Int, val from: android.graphics.Bitmap?, val w: Float, val h: Float, val path: String)
    var turn by mutableStateOf<Turn?>(null); private set
    private var turning = false
    val hasPicture get() = videoW > 0f
    fun turned(t: Turn) { if (turn === t) turn = null }

    fun skip(by: Int) {
        if (turning) return
        val to = list.getOrNull(list.indexOf(uri) + by)
        if (to == null) { toast(if (by > 0) "This is the last video" else "This is the first video"); return }
        if (isTv || small) { load(to); return }
        fun go(from: android.graphics.Bitmap?, w: Float, h: Float) {
            turning = false
            if (isDestroyed || isFinishing) return
            turn = Turn(by, from, w, h, to)
            load(to)
            if (screen == Screen.HIDDEN && resumeAt == 0L) toast(VideoName.parse(title).text)
        }
        // A copy of the picture on the screen is what slides away
        val e = engine; val s = e?.surface; val at = picture
        if (s == null || at == null || buffering || s.width < 16 || s.height < 16 || s.holder.surface?.isValid != true) { go(Thumbs.ready(uri), 0f, 0f); return }
        turning = true
        val small = minOf(1f, 1280f / maxOf(s.width, s.height))
        val copy = android.graphics.Bitmap.createBitmap((s.width * small).toInt().coerceAtLeast(2), (s.height * small).toInt().coerceAtLeast(2), android.graphics.Bitmap.Config.ARGB_8888)
        runCatching {
            android.view.PixelCopy.request(s, copy, { r -> if (r == android.view.PixelCopy.SUCCESS) (if (e.surfaceIsPicture) go(copy, at.w, at.h) else go(copy, s.width.toFloat(), s.height.toFloat())) else go(Thumbs.ready(uri), 0f, 0f) }, android.os.Handler(android.os.Looper.getMainLooper()))
        }.onFailure { go(Thumbs.ready(uri), 0f, 0f) }
    }
    fun restart() { Resume.forget(uri); engine?.seekTo(0); engine?.setPlaying(true); position = 0 }
    fun changeSpeed(v: Float) { speed = v.coerceIn(0.25f, 4f); ShowStore.speedChanged(uri, speed); engine?.setSpeed(speed) }
    fun changeBoost(v: Int) { boost = v.coerceIn(100, loudest); engine?.setBoost(boost) }

    /** One scale: up to 100 is the device's own volume, 100 to 200 makes the sound louder than that. */
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    /** Left / right for headphones. Never on a TV. */
    val balance: Balance? by lazy { if (!isTv && Balance.possible) Balance(this) else null }
    /** Up to the limit chosen in the settings (at most 500 %): everything above 100 % is this player's own booster. */
    val loudest get() = Prefs.boostLimit.coerceIn(100, LOUDEST)
    val volume: Int
        get() = when {
            boost > 100 -> boost
            else -> audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        }
    fun changeVolume(v: Int) {
        val level = v.coerceIn(0, loudest)
        if ((level > 100) != (volume > 100)) buzz()
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val step = Math.round(minOf(level, 100) * max / 100f)
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != step) runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }
        val b = maxOf(level, 100)
        if (b != boost) changeBoost(b)
        showGauge(Gauge.VOLUME, level)
    }
    /** Phones: the volume keys move this player's own scale. Held, they stop at 100 %; a new press goes on to the boost. */
    private fun volumeKey(up: Boolean, repeat: Int) {
        val now = volume
        when {
            up && now >= 100 -> changeVolume(if (now == 100 && repeat > 0) 100 else now + 20)
            !up && now > 100 -> changeVolume(maxOf(100, now - 20))
            else -> {
                // Below 100 % exactly one of the phone's own steps: going through percent rounded back to the same step on phones with many steps
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val step = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                val want = (step + if (up) 1 else -1).coerceIn(0, max)
                runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, want, 0) }
                val got = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                // Headphones: Android keeps an app below the safe level until the user agrees in its own question
                if (up && got < want) runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
                val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC).let { if (it >= max) 100 else it * 100 / max }
                if (boost != 100) changeBoost(100)
                showGauge(Gauge.VOLUME, level)
            }
        }
    }
    val brightness: Int get() = window.attributes.screenBrightness.let { if (it < 0) 50 else (it * 100).toInt() }
    fun changeBrightness(v: Int) {
        val level = v.coerceIn(1, 100)
        window.attributes = window.attributes.apply { screenBrightness = level / 100f }
        showGauge(Gauge.BRIGHTNESS, level)
    }
    private fun showGauge(g: Gauge, v: Int) { gauge = g to v; root.removeCallbacks(clearGauge); root.postDelayed(clearGauge, 900) }

    /** Auto-rotate on: follow the phone, never turn by ourselves. Off: the shape of the video. Asks only when it changes something. */
    private fun fitTo(wide: Boolean) {
        if (isTv) return
        val auto = android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        val want = if (auto) ActivityInfo.SCREEN_ORIENTATION_FULL_USER else if (wide) ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        if (requestedOrientation != want) requestedOrientation = want
    }
    fun rotate() {
        val wide = root.width > root.height
        requestedOrientation = if (wide) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
    private val hideLock = Runnable { lockShown = false }
    fun showLock() { lockShown = true; root.removeCallbacks(hideLock); root.postDelayed(hideLock, 2000) }
    fun lock(on: Boolean) { locked = on; if (on) showLock() else lockShown = false; show(if (on) Screen.HIDDEN else Screen.CONTROLS) }
    fun changeSubDelay(v: Long) { subDelay = v.coerceIn(-SUB_DELAY, SUB_DELAY); ShowStore.delayChanged(uri, "sub", subDelay); engine?.setSubtitleDelay(subDelay) }
    fun changeAudioDelay(v: Long) { audioDelay = v.coerceIn(-AUDIO_DELAY, AUDIO_DELAY); ShowStore.delayChanged(uri, "audio", audioDelay); engine?.setAudioDelay(audioDelay) }
    fun select(type: TrackType, id: String?) { ShowStore.chose(uri, type, tracks.firstOrNull { it.type == type && it.id == id }); engine?.select(type, id) }
    fun subtitleStyleChanged() { ShowStore.lookChanged(); engine?.applySubtitleStyle() }

    // ---- subtitles for a whole series
    /** Episodes of this series in this folder that have no subtitle yet, offered once a subtitle was chosen for one of them. */
    var seriesOffer by mutableStateOf<List<String>>(emptyList()); private set
    private var seriesSub: Pair<TitleMatch, String>? = null
    private fun offerSeries(video: String, sub: OnlineSub) {
        val m = OnlineSubs.match?.takeIf { it.series } ?: return
        val show = ShowStore.of(video) ?: return
        val others = list.filter { it != video && ShowStore.of(it) == show && Library.subtitlesFor(this, it).isEmpty() }
        if (others.isEmpty()) return
        seriesOffer = others; seriesSub = m to sub.language
        root.postDelayed({ openPanel(Panel.SERIES_SUBS) }, 2600) // after the toast about this one
    }
    fun answerSeries(yes: Boolean) {
        val paths = seriesOffer; val (m, language) = seriesSub ?: return
        seriesOffer = emptyList(); seriesSub = null
        show(Screen.HIDDEN)
        if (!yes) return
        val app = applicationContext
        lifecycleScope.launch {
            val n = OnlineSubs.fetchSeries(app, m, language, paths) { done -> toast("Subtitles for other episodes: $done of ${paths.size}") }
            toast(if (n == 0) "No subtitles found for the other episodes" else "Subtitles ready for $n more episode${if (n == 1) "" else "s"}")
        }
    }

    // ---- online subtitles
    fun findSubtitles() {
        openPanel(Panel.SUB_SEARCH)
        if (OnlineSubs.found.isEmpty()) searchSubtitles(OnlineSubs.words)
    }
    fun searchSubtitles(words: String) { lifecycleScope.launch { OnlineSubs.search(uri, words) } }
    fun chooseTitle(m: TitleMatch) { lifecycleScope.launch { OnlineSubs.choose(uri, m) } }
    fun downloadSubtitle(sub: OnlineSub) {
        val video = uri
        lifecycleScope.launch {
            val (file, beside) = OnlineSubs.download(this@PlayerActivity, sub, video) ?: return@launch
            if (video != uri) return@launch // another video has started meanwhile
            newSubtitle = file
            subDelay = 0; ShowStore.delayChanged(video, "sub", 0); engine?.setSubtitleDelay(0)
            // The video goes on where it is; only the new subtitle is added and switched on
            choseTracks = false // the chosen sound track is set again if the player forgot it
            engine?.addSubtitle(file) ?: open(startedOnMpv, position)
            show(Screen.HIDDEN)
            toast(if (beside) "Subtitle saved next to the video" else "This folder can't be written to, so the subtitle is saved in the app")
            offerSeries(video, sub)
        }
    }
    /** The system dialog brings up the TV's own keyboard. */
    fun editSubtitleWords() {
        val field = android.widget.EditText(this).apply { setText(OnlineSubs.words); setSingleLine(); selectAll() }
        android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("Movie or show name").setView(field)
            .setPositiveButton("Search") { _, _ -> searchSubtitles(field.text.toString()) }
            .setNegativeButton("Cancel", null).show()
        field.requestFocus()
    }
    fun retry() { error = null; open(false, resumeAt) }

    // ---- seeking: the picture follows live
    fun scrubTo(ms: Long) {
        val e = engine ?: return
        if (duration <= 0) return
        if (!scrubbing) {
            scrubbing = true
            sentSeek = -1; sentRough = false
            e.setScrubbing(true)
        }
        val started = seekTarget == null
        seekTarget = ms.coerceIn(0, (duration - 1000).coerceAtLeast(0))
        previews.want(seekTarget!!)
        if (started) root.post(liveSeek)
        wake()
    }
    fun endScrub() {
        root.removeCallbacks(commitSeek)
        root.removeCallbacks(liveSeek)
        val target = seekTarget
        val e = engine
        if (scrubbing && e != null) {
            e.setScrubbing(false)
            if (target != null) { e.seekTo(target); position = target }
        }
        scrubbing = false
        seekTarget = null
        wake()
    }
    private fun cancelScrub() {
        if (!scrubbing) return
        root.removeCallbacks(commitSeek); root.removeCallbacks(liveSeek)
        engine?.setScrubbing(false)
        scrubbing = false; seekTarget = null
    }
    /** Skips from a button, double tap or the remote; held keys add up. */
    fun seekBy(ms: Long) {
        scrubTo((seekTarget ?: position) + ms)
        root.removeCallbacks(commitSeek)
        root.postDelayed(commitSeek, 450)
    }
    fun seekStep(repeat: Int): Long = Prefs.seekStep * 1000L * when { repeat < 8 -> 1; repeat < 20 -> 3; else -> 6 }

    fun show(s: Screen) { screen = s; wake() }
    /** On top of the player: the video waits, and Back returns to it. */
    fun openSettings() { screen = Screen.HIDDEN; startActivity(Intent(this, MainActivity::class.java).putExtra("settings", true)) }
    /** Read once per video, for the TV panel. */
    var info by mutableStateOf<List<Facet>?>(null); private set
    private var infoOf = ""
    fun openInfo() {
        openPanel(Panel.INFO)
        val path = uri
        if (infoOf == path) return
        infoOf = path; info = null
        lifecycleScope.launch { val d = Details.read(this@PlayerActivity, path); if (uri == path) info = d }
    }
    fun openPanel(p: Panel) { panel = p; show(Screen.PANEL) }
    fun wake() { root.removeCallbacks(hide); root.postDelayed(hide, if (isTv) 4000 else 2500) }
    fun toast(text: String) { message = text; root.removeCallbacks(clearMessage); root.postDelayed(clearMessage, 2500) }

    fun back() {
        when {
            locked -> showLock()
            isTv && screen == Screen.HIDDEN && nextShown -> cancelNext()
            editing -> editSubtitle(false)
            isTv && screen == Screen.PANEL && (panel == Panel.SUB_STYLE || panel == Panel.SUB_SEARCH) -> openPanel(Panel.SUBTITLES)
            isTv && screen == Screen.PANEL && panel == Panel.INFO -> openPanel(Panel.MORE)
            screen == Screen.PANEL && panel == Panel.RESUME -> finish()
            screen == Screen.PANEL -> show(Screen.CONTROLS)
            screen != Screen.HIDDEN -> screen = Screen.HIDDEN
            background && engine?.playing == true -> leaveToApp()
            else -> finish()
        }
    }

    /** Closing: a cross-fade back to the list on phones and tablets alike (a tablet spun round here); opening keeps the rotate animation. */
    override fun finish() {
        window.attributes = window.attributes.apply { rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_CROSSFADE }
        super.finish()
    }

    // ---- background play (phones and tablets, per film)
    /** Switched on in the menu for this film: leaving the player keeps the sound going, with a notification like a music player. */
    var background by mutableStateOf(false); private set
    private var inBackground = false
    private val session by lazy {
        android.media.session.MediaSession(this, "PulsePlayer").apply {
            setCallback(object : android.media.session.MediaSession.Callback() {
                override fun onPlay() { engine?.setPlaying(true) }
                override fun onPause() { engine?.setPlaying(false) }
                override fun onSkipToNext() { skip(1) }
                override fun onSkipToPrevious() { skip(-1) }
                override fun onFastForward() { seekBy(seekStep(0)) }
                override fun onRewind() { seekBy(-seekStep(0)) }
                override fun onSeekTo(pos: Long) { engine?.seekTo(pos); position = pos }
            })
        }
    }
    private val controls = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getStringExtra("do")) { "toggle" -> togglePlay(); "back" -> seekBy(-10_000); "forward" -> seekBy(10_000) }
        }
    }
    fun toggleBackground() {
        background = !background
        if (background && android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 3)
        toast(if (background) "Plays on when you leave the player" else "Background play off")
    }
    /** Back with background play: the app's pages come forward and the player stays behind them, playing. */
    private fun leaveToApp() {
        val home = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        if (runCatching { startActivity(home) }.isFailure) moveTaskToBack(true)
    }
    /** What the notification and the lock screen show. */
    private fun tellSession() {
        val playing = engine?.playing == true
        session.setMetadata(android.media.MediaMetadata.Builder()
            .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, VideoName.parse(title).title.ifBlank { title })
            .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, duration).build())
        session.setPlaybackState(android.media.session.PlaybackState.Builder()
            .setActions(android.media.session.PlaybackState.ACTION_PLAY_PAUSE or android.media.session.PlaybackState.ACTION_PLAY or android.media.session.PlaybackState.ACTION_PAUSE or android.media.session.PlaybackState.ACTION_SEEK_TO or android.media.session.PlaybackState.ACTION_FAST_FORWARD or android.media.session.PlaybackState.ACTION_REWIND or android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT)
            .setState(if (playing) android.media.session.PlaybackState.STATE_PLAYING else android.media.session.PlaybackState.STATE_PAUSED, position, if (playing) speed else 0f).build())
        PlaybackService.title = VideoName.parse(title).title.ifBlank { title }
        PlaybackService.detail = listOfNotNull(episodeText(VideoName.parse(title)), if (duration > 0) "${formatTime(position)} of ${formatTime(duration)}" else null).joinToString("  ·  ")
        PlaybackService.picture = Thumbs.ready(uri)
        PlaybackService.playing = playing
        PlaybackService.session = session.sessionToken
    }
    private fun goBackground() {
        inBackground = true
        engine?.setVideoEnabled(false)
        session.isActive = true
        tellSession()
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(controls, android.content.IntentFilter(PlaybackService.CONTROL), RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(controls, android.content.IntentFilter(PlaybackService.CONTROL))
        PlaybackService.start(this)
    }
    private fun comeBack() {
        if (!inBackground) return
        inBackground = false
        runCatching { unregisterReceiver(controls) }
        PlaybackService.stop(this)
        session.isActive = false
        engine?.setVideoEnabled(true)
    }

    // ---- remote control
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (!isTv && (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (e.action == KeyEvent.ACTION_DOWN) volumeKey(code == KeyEvent.KEYCODE_VOLUME_UP, e.repeatCount)
            return true
        }
        if (e.action == KeyEvent.ACTION_UP) {
            if (!ownedKeys.remove(code)) return super.dispatchKeyEvent(e)
            if (isOk(code) && screen == Screen.HIDDEN && !okLongPress) show(Screen.CONTROLS) // first OK: only the controls; the next one pauses (on the bar)
            return true
        }
        if (e.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(e)
        wake()
        val wasZoom = screen == Screen.ZOOM
        val handled = mediaKey(e) || when (screen) {
            Screen.HIDDEN -> error == null && hiddenKey(e)
            Screen.ZOOM -> zoomKey(e)
            else -> false
        }
        if (handled) { ownedKeys.add(code); if (isOk(code) && screen == Screen.HIDDEN && wasZoom) okLongPress = true; return true }
        return super.dispatchKeyEvent(e)
    }

    private fun isOk(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun mediaKey(e: KeyEvent): Boolean {
        val first = e.repeatCount == 0
        when (e.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> if (first) togglePlay()
            KeyEvent.KEYCODE_MEDIA_PLAY -> engine?.setPlaying(true)
            KeyEvent.KEYCODE_MEDIA_PAUSE -> engine?.setPlaying(false)
            KeyEvent.KEYCODE_MEDIA_STOP -> finish()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> seekBy(seekStep(e.repeatCount))
            KeyEvent.KEYCODE_MEDIA_REWIND -> seekBy(-seekStep(e.repeatCount))
            KeyEvent.KEYCODE_MEDIA_NEXT -> if (first) skip(1)
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (first) skip(-1)
            KeyEvent.KEYCODE_CAPTIONS -> if (first) openPanel(Panel.SUBTITLES)
            KeyEvent.KEYCODE_TV_ZOOM_MODE, KeyEvent.KEYCODE_MENU -> if (screen == Screen.ZOOM) return false else if (first) show(Screen.ZOOM) // in Zoom: Reset (zoomKey)
            else -> return false
        }
        return true
    }

    private fun hiddenKey(e: KeyEvent): Boolean {
        when {
            isOk(e.keyCode) && e.repeatCount == 0 && (introNow || nextShown) -> { if (introNow) skipIntro() else playNext(); okLongPress = true }
            isOk(e.keyCode) -> {
                if (e.repeatCount == 0) okLongPress = false
                else if (!okLongPress && e.eventTime - e.downTime > 500) { okLongPress = true; show(Screen.ZOOM) }
            }
            e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> seekBy(-seekStep(e.repeatCount))
            e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> seekBy(seekStep(e.repeatCount))
            e.keyCode == KeyEvent.KEYCODE_DPAD_UP || e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> if (e.repeatCount == 0) show(Screen.CONTROLS)
            else -> return false
        }
        return true
    }

    private fun zoomKey(e: KeyEvent): Boolean {
        val r = e.repeatCount
        val step = when { r < 6 -> 1f; r < 20 -> 2f; else -> 4f }
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> changeZoom(zoom.copy(percent = zoom.percent + step))
            KeyEvent.KEYCODE_DPAD_DOWN -> changeZoom(zoom.copy(percent = zoom.percent - step))
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val d = if (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                if (r == 0) {
                    changeZoom(zoom.copy(mode = cycle(AspectMode.choices, shape, d)))
                }
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_TV_ZOOM_MODE -> if (r == 0) changeZoom(Zoom())
            else -> if (isOk(e.keyCode)) { if (r == 0 && !ownedKeys.contains(e.keyCode)) screen = Screen.HIDDEN } else return false
        }
        return true
    }

    // ---- lifecycle
    override fun onStart() {
        super.onStart()
        comeBack()
        inFront = true
        ShowStore.enter(uri)
        engine?.applySubtitleStyle()
        if (engine != null) { root.removeCallbacks(tick); root.post(tick) }
        if (resumeOnReturn) engine?.setPlaying(true)
        resumeOnReturn = false
    }
    override fun onStop() {
        super.onStop()
        saveProgress(); Stats.save(); Stats.endSession() // leaving the player ends this sitting: coming back is the next watch
        // Background play: the sound goes on, only the picture stops (also when the mini player is closed)
        if (background && !isTv && !isChangingConfigurations && engine?.playing == true) {
            inFront = false
            goBackground()
            return
        }
        resumeOnReturn = engine?.playing == true
        engine?.setPlaying(false)
        inFront = false
        ShowStore.leave()
        hold(false)
        root.removeCallbacks(tick)
    }
    override fun onDestroy() {
        comeBack()
        runCatching { session.release() }
        root.removeCallbacks(tick)
        root.removeCallbacks(sleepNow)
        closeEngine()
        previews.close()
        balance?.close()
        frost.stop()
        super.onDestroy()
    }

    companion object {
        const val SUB_DELAY = 30_000L
        const val LOUDEST = 500
        const val SUB_SMALLEST = 20
        const val SUB_LARGEST = 400
        const val AUDIO_DELAY = 5_000L
        /** [from] = where the tapped picture is on the screen: the player grows out of it. */
        fun open(ctx: Context, path: String, view: View? = null, from: android.graphics.Rect? = null) {
            val i = Intent(ctx, PlayerActivity::class.java).setData(if (path.startsWith("/")) Uri.fromFile(File(path)) else Uri.parse(path))
            // A soft fade: a card growing in portrait and then turning to landscape looked like two movements
            // Also on TVs: their video layer does not follow a growing window, so the picture flicked in at the end
            // Phones: a zoom in with a fade (the screen no longer turns by itself, so the opening needs its own movement); TVs a shorter one
            val grow = android.app.ActivityOptions.makeCustomAnimation(ctx, if (isTv(ctx)) R.anim.player_in else R.anim.player_grow, R.anim.hold).toBundle()
            ctx.startActivity(i, grow)
        }
    }
}
