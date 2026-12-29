package com.pulseplayer.app

import android.content.Context
import android.graphics.Color
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import dev.jdtech.mpv.MPVLib
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log2

enum class TrackType { AUDIO, SUBTITLE }
data class Track(val type: TrackType, val id: String, val label: String, val selected: Boolean, val lang: String = "")

/** Size of the centred picture and of the screen, in pixels. */
data class Picture(val w: Float, val h: Float, val viewW: Float, val viewH: Float)

interface EngineListener {
    fun onPlayState()
    fun onTracks()
    fun onVideo(width: Float, height: Float, fps: Float)
    fun onEnded()
    fun onFail(message: String)
    /** The device's own decoder loses many pictures; [kind] names the sort of video. */
    fun onSlow(kind: String)
    /** The number under which the system knows this sound. */
    fun onSession(id: Int)
    /** The first picture is really on the screen (not only "ready"): only now the cover over the video may go. */
    fun onFirstPicture() {}
}

interface Engine {
    val surface: SurfaceView
    /** Set while the app itself draws the picture instead of the video hardware. */
    val texture: android.view.TextureView? get() = null
    /** The surface is exactly the picture; otherwise it fills the screen with the picture inside. */
    val surfaceIsPicture: Boolean
    /** The last seek has reached the screen, so the next one may be sent. */
    val settled: Boolean
    val position: Long
    val duration: Long
    val playing: Boolean      // the user wants it to play
    val buffering: Boolean
    val tracks: List<Track>
    val supportsAudioDelay: Boolean
    fun open(uri: String, startMs: Long, subtitles: List<File>)
    /** A subtitle file that arrives while the video plays: it is added without starting the video again. */
    fun addSubtitle(f: File)
    fun setPlaying(play: Boolean)
    /** [rough] jumps to the nearest key frame, which is much quicker. */
    fun seekTo(ms: Long, rough: Boolean = false)
    /** While on, every [seekTo] shows a frame; sound is off. */
    fun setScrubbing(on: Boolean)
    fun setSpeed(speed: Float)
    /** Background play: the picture is not decoded while nobody sees it (saves the battery); the sound goes on. */
    fun setVideoEnabled(on: Boolean)
    fun setBoost(percent: Int)           // 100 = normal, 200 = double
    fun setSubtitleDelay(ms: Long)
    fun setAudioDelay(ms: Long)
    fun select(type: TrackType, id: String?)
    fun applySubtitleStyle()
    /** The subtitle on the screen now, empty = none. */
    val subtitleText: String
    /** While on, the last line stays visible through pauses in the dialogue, so there is something to look at while moving it. */
    fun keepSubtitle(on: Boolean) {}
    /** Keeps subtitles at least this far (share of the height) from the bottom, so controls never cover them. */
    fun liftSubtitles(share: Float)
    /** Left / right in dB, done by the engine itself. False: it cannot, so the system's sound effects must do it. */
    fun setBalance(db: Float): Boolean = false
    fun place(p: Picture)
    /** Called before [open] when the film starts zoomed past the screen (a saved size): a TV gets ready to cut the picture. */
    fun expectZoom() {}
    fun release()
}

/** "eng" and "en" are the same language. */
private fun shortLanguage(code: String?): String = code?.takeIf { it.isNotBlank() && it != "und" }?.let { Locale.forLanguageTag(it).language }.orEmpty()

private fun languageName(code: String?): String? =
    code?.takeIf { it.isNotBlank() && it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage.ifBlank { it } }

// ---------------------------------------------------------------- ExoPlayer: the TV's own video chip

@OptIn(UnstableApi::class)
class ExoEngine(private val ctx: Context, private val host: FrameLayout, private val listener: EngineListener) : Engine {
    private val tv = isTv(ctx)
    override val surfaceIsPicture = true
    override val supportsAudioDelay = true

    @Volatile private var subDelayUs = 0L
    @Volatile private var audioDelayUs = 0L
    override val surface = SurfaceView(ctx)
    private val subs = SubtitleView(ctx)
    private var enhancer: LoudnessEnhancer? = null
    private var boost = 100
    private var failed = false
    private val player: ExoPlayer

    init {
        val match = FrameLayout.LayoutParams.MATCH_PARENT
        // Tiny until the size of the video is known: a full-size surface would show the first frames stretched
        host.addView(surface, FrameLayout.LayoutParams(2, 2, android.view.Gravity.CENTER))
        host.addView(subs, FrameLayout.LayoutParams(match, match))
        val renderers = object : DefaultRenderersFactory(ctx) {
            override fun buildTextRenderers(
                context: Context, output: TextOutput, outputLooper: Looper, extensionRendererMode: Int, out: ArrayList<Renderer>
            ) { out.add(DelayedText(TextRenderer(output, outputLooper)) { subDelayUs }) }
            override fun buildAudioRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector, enableDecoderFallback: Boolean,
                audioSink: androidx.media3.exoplayer.audio.AudioSink, eventHandler: android.os.Handler, eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener, out: ArrayList<Renderer>
            ) {
                super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out)
                for (i in out.indices) out[i] = DelayedSound(out[i]) { audioDelayUs }
            }
        }.setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(ctx, renderers)
            .setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true
            ).build()
        player.setVideoSurfaceView(surface)
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioTrackInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, c: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
                android.util.Log.i("PulseSound", "exo sound out: encoding " + c.encoding + (if (c.encoding == C.ENCODING_PCM_16BIT || c.encoding == C.ENCODING_PCM_FLOAT) " (decoded here)" else " (passed through)"))
            }
            // While the picture is cut, the player tells the size only once a frame reached the screen, and the screen waits for the size
            override fun onVideoInputFormatChanged(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, f: Format, d: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
                if (cutting && f.width > 0 && f.height > 0) listener.onVideo(f.width * (if (f.pixelWidthHeightRatio > 0) f.pixelWidthHeightRatio else 1f), f.height.toFloat(), f.frameRate.coerceAtLeast(0f))
            }
        })
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) switching = false
                if (failed) return
                listener.onPlayState()
                if (state == Player.STATE_ENDED) listener.onEnded()
            }
            override fun onRenderedFirstFrame() { if (texture != null) surface.visibility = android.view.View.GONE; listener.onFirstPicture() } // the new picture is there
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = listener.onPlayState()
            override fun onVideoSizeChanged(v: VideoSize) {
                if (v.width > 0 && !cutting) listener.onVideo(v.width * v.pixelWidthHeightRatio, v.height.toFloat(), player.videoFormat?.frameRate ?: 0f)
            }
            override fun onCues(g: CueGroup) {
                real = g.cues
                if (keep && g.cues.isEmpty()) return
                subs.setCues(g.cues)
                subtitleText = textOf(g.cues)
            }
            override fun onAudioSessionIdChanged(id: Int) { enhancer?.release(); enhancer = null; setBoost(boost); listener.onSession(id) }
            override fun onPlayerError(e: PlaybackException) = fail(e.errorCodeName)
            override fun onTracksChanged(t: Tracks) {
                // The chip cannot decode this picture or sound (for example DTS): hand over to mpv
                for (type in listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)) {
                    val groups = t.groups.filter { it.type == type }
                    if (groups.isNotEmpty() && groups.none { it.isSupported }) return fail("unsupported track")
                }
                // Only Automatic hands over; otherwise the tracks must still reach the menus (they never did with Power saving)
                if (Prefs.engine == 0 && Slow.has(kind())) return listener.onSlow(kind())
                listener.onTracks()
            }
        })
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            private var bad = 0
            override fun onDroppedVideoFrames(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, dropped: Int, ms: Long) {
                android.util.Log.i("PulsePlayer", "lost $dropped pictures in $ms ms, ${kind()}")
                // Told after every 50 lost pictures. Quickly again and again = this way of playing does not work here
                if (dropped < 40 || scrubbing || player.playbackParameters.speed > 1.3f || android.os.SystemClock.uptimeMillis() - movedAt < 4000) return
                bad = if (ms < 20_000) bad + (if (ms < 9_000) 2 else 1) else 0
                if (bad >= 2 && !failed) { failed = true; listener.onSlow(kind()) }
            }
        })
        applySubtitleStyle()
        listener.onSession(player.audioSessionId)
        subs.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) subs.post { applySubtitleStyle() } }
    }

    private fun fail(message: String) {
        if (failed) return
        failed = true
        listener.onFail(message)
    }

    override val position get() = player.currentPosition
    override val duration get() = player.duration.let { if (it == C.TIME_UNSET) 0 else it }
    override val playing get() = player.playWhenReady && player.playbackState != Player.STATE_ENDED
    override val buffering get() = player.playbackState == Player.STATE_BUFFERING && !switching
    @Volatile private var switching = false

    override val tracks: List<Track>
        get() {
            val out = ArrayList<Track>()
            player.currentTracks.groups.forEachIndexed { gi, g ->
                val type = when (g.type) {
                    C.TRACK_TYPE_AUDIO -> TrackType.AUDIO
                    C.TRACK_TYPE_TEXT -> TrackType.SUBTITLE
                    else -> return@forEachIndexed
                }
                for (i in 0 until g.length) if (g.isTrackSupported(i)) {
                    out += Track(type, "$gi:$i", label(g.getTrackFormat(i), out.count { it.type == type } + 1), g.isTrackSelected(i), shortLanguage(g.getTrackFormat(i).language))
                }
            }
            return out
        }

    private fun label(f: Format, n: Int): String {
        val channels = when (f.channelCount) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> null }
        val codec = f.sampleMimeType?.takeIf { MimeTypes.isAudio(it) }?.substringAfter('/')?.uppercase()
        return listOfNotNull(languageName(f.language), f.label, codec, channels).distinct().joinToString(" · ").ifBlank { "Track $n" }
    }

    private var configs = listOf<MediaItem.SubtitleConfiguration>()
    private var parsed: Uri = Uri.EMPTY
    private fun config(f: File): MediaItem.SubtitleConfiguration? {
        val mime = when (f.extension.lowercase()) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "vtt" -> MimeTypes.TEXT_VTT
            "ttml" -> MimeTypes.APPLICATION_TTML
            else -> return null
        }
        return MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(f)).setMimeType(mime).setLabel(f.name).build()
    }
    override fun open(uri: String, startMs: Long, subtitles: List<File>) {
        configs = subtitles.mapNotNull { config(it) }
        parsed = if (uri.startsWith("/")) Uri.fromFile(File(uri)) else Uri.parse(uri)
        player.setMediaItem(MediaItem.Builder().setUri(parsed).setSubtitleConfigurations(configs).build(), startMs)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build() // off until the player asks for one
        player.prepare()
        player.playWhenReady = true
    }


    /** Same player, same place, same play or pause: only the list of subtitle files changes. */
    override fun addSubtitle(f: File) {
        val c = config(f) ?: return
        configs = configs + c
        movedAt = android.os.SystemClock.uptimeMillis()
        player.setMediaItem(MediaItem.Builder().setUri(parsed).setSubtitleConfigurations(configs).build(), player.currentPosition)
        player.prepare()
    }

    private var movedAt = android.os.SystemClock.uptimeMillis()
    private var scrubbing = false
    private fun kind() = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.getTrackFormat(0)?.let { f -> "${f.sampleMimeType} ${if (f.width > 2600) "4K" else "HD"} ${f.codecs.orEmpty().split(".").take(2).joinToString(".")}" }.orEmpty()
    override fun setPlaying(play: Boolean) { movedAt = android.os.SystemClock.uptimeMillis(); player.playWhenReady = play }
    override fun seekTo(ms: Long, rough: Boolean) {
        movedAt = android.os.SystemClock.uptimeMillis()
        player.setSeekParameters(if (rough) androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC else androidx.media3.exoplayer.SeekParameters.EXACT)
        player.seekTo(ms)
    }
    override val settled get() = player.playbackState == Player.STATE_READY
    override fun setScrubbing(on: Boolean) { scrubbing = on; movedAt = android.os.SystemClock.uptimeMillis(); player.setScrubbingModeEnabled(on) }
    override fun setSpeed(speed: Float) = player.setPlaybackSpeed(speed)
    override fun setVideoEnabled(on: Boolean) { player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on).build() }

    override fun setBoost(percent: Int) {
        boost = percent
        if (percent <= 100 && enhancer == null) return
        runCatching {
            val e = enhancer ?: LoudnessEnhancer(player.audioSessionId).also { enhancer = it }
            e.setTargetGain((2000 * log2(percent / 100f) * 0.301f).toInt().coerceAtLeast(0)) // millibels
            e.enabled = percent > 100
        }
    }

    override fun setSubtitleDelay(ms: Long) {
        subDelayUs = ms * 1000
        player.seekTo(player.currentPosition) // redraw the current line with the new timing
    }
    /** The sound keeps its pace; the picture follows a clock that is moved by the delay. */
    override fun setAudioDelay(ms: Long) { audioDelayUs = ms * 1000; movedAt = android.os.SystemClock.uptimeMillis() } // pictures skipped to catch up are no sign of a slow device

    override fun select(type: TrackType, id: String?) {
        val c = if (type == TrackType.AUDIO) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        val b = player.trackSelectionParameters.buildUpon().clearOverridesOfType(c).setTrackTypeDisabled(c, id == null)
        if (id != null) {
            val (g, i) = id.split(":").map { it.toInt() }
            player.currentTracks.groups.getOrNull(g)?.let { b.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, i)) }
        }
        player.trackSelectionParameters = b.build()
    }

    private var lift = 0f
    override var subtitleText = ""; private set
    private fun textOf(cues: List<androidx.media3.common.text.Cue>) = cues.mapNotNull { it.text?.toString()?.trim() }.joinToString("\n")
    private var keep = false
    private var real: List<androidx.media3.common.text.Cue> = emptyList()
    override fun keepSubtitle(on: Boolean) { keep = on; if (!on) { subs.setCues(real); subtitleText = textOf(real) } }
    override fun applySubtitleStyle() { styleSubtitles(subs); liftSubtitles(lift) }
    override fun liftSubtitles(share: Float) { lift = share; subs.setBottomPaddingFraction(maxOf(share, Prefs.subPosition / 100f)) }

    override var texture: android.view.TextureView? = null; private set

    // TV zoom past the screen. The TCL video hardware squeezes a too-large SurfaceView back into the screen, and drawing through a
    // TextureView made the film lag (user, 0.9.1). So the graphics chip cuts the middle out of every frame (scale in -1..1 space) and the
    // SurfaceView stays within the screen: smooth, and the sound still goes to the receiver.
    @Volatile private var cutX = 1f
    @Volatile private var cutY = 1f
    private var cutting = false
    // Every frame comes out the size of the screen (else the player fits it back into its own shape), with the picture placed in it at
    // its size: a share of the screen, cut off beyond 1
    private val cut = object : androidx.media3.effect.MatrixTransformation {
        override fun configure(inputWidth: Int, inputHeight: Int): androidx.media3.common.util.Size {
            val (w, h) = cutSize()
            return androidx.media3.common.util.Size(w, h)
        }
        override fun getMatrix(presentationTimeUs: Long) = android.graphics.Matrix().apply { setScale(cutX, cutY) }
    }
    /** The frames are made as large as the panel itself (4K on a 4K TV, whose apps run at 1920 × 1080), so zoom stays sharp. */
    private fun cutSize(): Pair<Int, Int> {
        val m = ctx.resources.displayMetrics
        val w = host.width.takeIf { it > 1 } ?: m.widthPixels; val h = host.height.takeIf { it > 1 } ?: m.heightPixels
        val mode = runCatching { (ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.mode }.getOrNull()
        val pw = maxOf(mode?.physicalWidth ?: 0, mode?.physicalHeight ?: 0)
        val k = if (pw > maxOf(w, h)) pw.toFloat() / maxOf(w, h) else 1f
        return (w * k).toInt() / 2 * 2 to (h * k).toInt() / 2 * 2
    }
    private fun startCutting() {
        val (w, h) = cutSize()
        surface.holder.setFixedSize(w, h)
        cutting = true
        player.setVideoEffects(listOf<androidx.media3.common.Effect>(cut))
    }
    override fun expectZoom() { if (tv) startCutting() }
    private fun hdr() = player.videoFormat?.colorInfo?.colorTransfer.let { it == C.COLOR_TRANSFER_ST2084 || it == C.COLOR_TRANSFER_HLG }

    /**
     * Up to the size of the screen the display hardware does the scaling, which costs nothing.
     * A picture larger than the screen must have its edges cut off. The video hardware of TVs (seen on a TCL) ignores that and squeezes
     * the whole picture into the screen, so on TVs the app draws it itself from then on.
     */
    override fun place(p: Picture) {
        val w = p.w.toInt().coerceAtLeast(2)
        val h = p.h.toInt().coerceAtLeast(2)
        val past = w > p.viewW + 1 || h > p.viewH + 1
        if (tv && texture == null && (cutting || (past && !hdr()))) {
            cutX = p.w / p.viewW; cutY = p.h / p.viewH
            if (!cutting) {
                // The effects must be in place before the player is prepared: once per film, at the same place
                val at = player.currentPosition; val play = player.playWhenReady
                startCutting()
                switching = true // quiet: no loader for this restart
                player.stop(); player.prepare(); player.seekTo(at); player.playWhenReady = play
            }
            val sw = p.viewW.toInt().coerceAtLeast(2); val sh = p.viewH.toInt().coerceAtLeast(2)
            val lp = surface.layoutParams
            if (lp.width != sw || lp.height != sh) { lp.width = sw; lp.height = sh; surface.layoutParams = lp }
            return
        }
        if (tv && texture == null && past) { // HDR: the cutting cannot keep its colours, so the app draws it as before
            val t = android.view.TextureView(ctx)
            texture = t
            host.addView(t, host.indexOfChild(surface) + 1, FrameLayout.LayoutParams(w, h, android.view.Gravity.CENTER))
            player.setVideoTextureView(t)
            return
        }
        val view = texture ?: surface
        val lp = view.layoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w; lp.height = h
            view.layoutParams = lp
        }
    }

    override fun release() {
        enhancer?.release()
        player.release()
        (surface.parent as? FrameLayout)?.let { it.removeView(surface); it.removeView(subs); texture?.let { t -> it.removeView(t) } }
    }
}

/** The user's subtitle look, also used for the preview in the settings. */
@OptIn(UnstableApi::class)
fun styleSubtitles(subs: SubtitleView) {
    val bg = Color.argb(Prefs.subBackground * 255 / 100, 0, 0, 0)
    val edge = when (Prefs.subEdge) {
        1 -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
        2 -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
        else -> CaptionStyleCompat.EDGE_TYPE_NONE
    }
    subs.setApplyEmbeddedStyles(!Prefs.subOverride)
    subs.setApplyEmbeddedFontSizes(!Prefs.subOverride)
    subs.setStyle(CaptionStyleCompat(Prefs.subColor, bg, Color.TRANSPARENT, edge, Color.BLACK, Fonts.typeface(Prefs.subFont, Prefs.subBold)))
    val short = if (subs.height > 0) minOf(subs.width, subs.height).toFloat() / subs.height else 1f
    subs.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * Prefs.subSize / 100f * short)
    subs.setBottomPaddingFraction(Prefs.subPosition / 100f)
}

/**
 * Shows subtitles earlier or later by giving the text renderer a shifted clock.
 * Methods with a default body in the Java interface are not covered by Kotlin delegation, so they are forwarded by hand.
 */
@OptIn(UnstableApi::class)
private class DelayedText(private val inner: Renderer, private val delayUs: () -> Long) : Renderer by inner {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) = inner.render(positionUs - delayUs(), elapsedRealtimeUs)
    override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long) =
        inner.getDurationToProgressUs(positionUs - delayUs(), elapsedRealtimeUs)
    override fun supportsResetPositionWithoutKeyFrameReset(positionUs: Long) = inner.supportsResetPositionWithoutKeyFrameReset(positionUs)
    override fun setPlaybackSpeed(currentPlaybackSpeed: Float, targetPlaybackSpeed: Float) =
        inner.setPlaybackSpeed(currentPlaybackSpeed, targetPlaybackSpeed)
    override fun enableMayRenderStartOfStream() = inner.enableMayRenderStartOfStream()
    override fun release() = inner.release()
}

/**
 * Audio delay for ExoPlayer, which has none of its own: the audio renderer is the clock of the player, so its clock is moved.
 * A later clock shows later pictures, which makes the sound come later than the picture.
 */
@OptIn(UnstableApi::class)
private class DelayedSound(private val inner: Renderer, private val delayUs: () -> Long) : Renderer by inner {
    private val clock: androidx.media3.exoplayer.MediaClock? = inner.mediaClock?.let { c ->
        object : androidx.media3.exoplayer.MediaClock {
            override fun getPositionUs() = c.positionUs + delayUs()
            override fun hasSkippedSilenceSinceLastCall() = c.hasSkippedSilenceSinceLastCall()
            override fun setPlaybackParameters(p: androidx.media3.common.PlaybackParameters) = c.setPlaybackParameters(p)
            override fun getPlaybackParameters(): androidx.media3.common.PlaybackParameters = c.playbackParameters
        }
    }
    override fun getMediaClock() = clock
    override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long) = inner.getDurationToProgressUs(positionUs, elapsedRealtimeUs)
    override fun supportsResetPositionWithoutKeyFrameReset(positionUs: Long) = inner.supportsResetPositionWithoutKeyFrameReset(positionUs)
    override fun setPlaybackSpeed(currentPlaybackSpeed: Float, targetPlaybackSpeed: Float) = inner.setPlaybackSpeed(currentPlaybackSpeed, targetPlaybackSpeed)
    override fun enableMayRenderStartOfStream() = inner.enableMayRenderStartOfStream()
    override fun release() = inner.release()
}

/**
 * Without a settings file the font library behind mpv's subtitles looks at every font of the device on every start
 * (0.6 s on a TV, before the film even opens). With one it keeps what it found in a cache and reads only that next time.
 * The fonts of the device stay in use, so Tamil and other scripts still show.
 */
private fun fontCache(ctx: Context) = runCatching {
    val conf = File(ctx.filesDir, "fonts.conf")
    val cache = File(ctx.cacheDir, "fontconfig").apply { mkdirs() }
    val dirs = listOf("/system/fonts", "/product/fonts", "/system/product/fonts", "/system_ext/fonts").filter { File(it).isDirectory }
    // The names the subtitle settings use, each with the Android fonts it means (else the first font found would be taken)
    val families = listOf(
        "sans-serif" to "Roboto,Noto Sans,Droid Sans", "sans-serif-condensed" to "Roboto Condensed,Roboto", "serif" to "Noto Serif,Droid Serif",
        "monospace" to "Droid Sans Mono,Cutive Mono", "casual" to "Coming Soon,Roboto", "cursive" to "Dancing Script,Roboto"
    )
    val aliases = families.joinToString("") { (name, real) -> "  <alias><family>$name</family><prefer>" + real.split(",").joinToString("") { "<family>$it</family>" } + "</prefer></alias>\n" }
    val text = "<?xml version=\"1.0\"?>\n<!DOCTYPE fontconfig SYSTEM \"fonts.dtd\">\n<fontconfig>\n" +
        dirs.joinToString("") { "  <dir>$it</dir>\n" } + "  <cachedir>${cache.path}</cachedir>\n" + aliases + "</fontconfig>\n"
    if (!conf.exists() || conf.readText() != text) conf.writeText(text)
    android.system.Os.setenv("FONTCONFIG_FILE", conf.path, true)
}

/**
 * The sound formats the connected receiver or TV takes as they are (HDMI / ARC), in mpv's names. Empty: everything is decoded here.
 * mpv falls back to decoding by itself when a format is refused after all.
 */
@OptIn(UnstableApi::class)
fun passThrough(ctx: Context): String = runCatching {
    val caps = androidx.media3.exoplayer.audio.AudioCapabilities.getCapabilities(ctx, androidx.media3.common.AudioAttributes.DEFAULT, null)
    listOf(C.ENCODING_AC3 to "ac3", C.ENCODING_E_AC3 to "eac3", C.ENCODING_DTS to "dts", C.ENCODING_DTS_HD to "dts-hd", C.ENCODING_DOLBY_TRUEHD to "truehd")
        .filter { caps.supportsEncoding(it.first) }.joinToString(",") { it.second }
}.getOrDefault("")

// ---------------------------------------------------------------- mpv: everything the chip cannot open

class MpvEngine(private val ctx: Context, private val host: FrameLayout, private val listener: EngineListener) :
    Engine, MPVLib.EventObserver, SurfaceHolder.Callback {
    override val surfaceIsPicture = false
    override val supportsAudioDelay = true

    private val main = Handler(Looper.getMainLooper())
    override val surface = SurfaceView(ctx)
    private var scrubbing = false
    @Suppress("unused") private val fonts = fontCache(ctx) // before mpv starts: its subtitle fonts read this
    private val mpv: MPVLib = MPVLib.create(ctx) ?: throw IllegalStateException("mpv could not start")
    private var pending: (() -> Unit)? = null
    private var subtitleFiles: List<File> = emptyList()
    private var released = false
    private var loaded = false
    private var videoW = 0f
    private var videoH = 0f

    override var position = 0L; private set
    override var duration = 0L; private set
    override var playing = true; private set
    override var buffering = true; private set
    override var settled = true; private set
    override val subtitleText get() = (mpv.getPropertyString("sub-text") ?: "").trim()
    override var tracks: List<Track> = emptyList(); private set

    init {
        val options = mapOf(
            "config" to "no", "profile" to "fast", "vo" to "gpu", "gpu-context" to "android", "opengl-es" to "yes",
            "hwdec" to "mediacodec,mediacodec-copy", "hwdec-codecs" to "all", "ao" to "audiotrack,opensles",
            "keep-open" to "yes", "idle" to "yes", "sid" to "no", "force-window" to "no", "input-default-bindings" to "no", "osc" to "no",
            "osd-level" to "0", "save-position-on-quit" to "no", "sub-fonts-dir" to Fonts.dir.path, "volume-max" to "300",
            "audio-buffer" to "0.4", // with 0.2 the sound ran dry at the first picture on the TV and restarted (a stumble)
            "demuxer-max-bytes" to "48MiB", "demuxer-max-back-bytes" to "16MiB", // a 2 GB TV has little to spare
            "sub-use-margins" to "yes", "sub-ass-force-margins" to "yes"
            // No "audio-spdif" here: on the user's TCL with an AVR it stopped every film from playing (0.9.0). Pass-through comes from ExoPlayer
        )
        options.forEach { (k, v) -> mpv.setOptionString(k, v) }
        android.util.Log.i("PulseSound", "mpv decodes the sound; the receiver could take: " + passThrough(ctx).ifEmpty { "none" })
        mpv.init()
        mpv.addObserver(this)
        mpv.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("paused-for-cache", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("seeking", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("eof-reached", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("video-dec-params/dw", MPVLib.MpvFormat.MPV_FORMAT_INT64)
        mpv.observeProperty("video-dec-params/dh", MPVLib.MpvFormat.MPV_FORMAT_INT64)
        applySubtitleStyle()
        val match = FrameLayout.LayoutParams.MATCH_PARENT
        host.addView(surface, FrameLayout.LayoutParams(match, match))
        surface.holder.addCallback(this)
    }

    override fun surfaceCreated(h: SurfaceHolder) {
        if (released) return
        mpv.attachSurface(h.surface)
        mpv.setOptionString("force-window", "yes")
        val p = pending
        pending = null
        if (p != null) p() else mpv.setPropertyString("vo", "gpu")
    }
    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!released) mpv.setPropertyString("android-surface-size", "${width}x$height")
    }
    override fun surfaceDestroyed(h: SurfaceHolder) {
        if (released) return
        mpv.setPropertyString("vo", "null")
        mpv.setOptionString("force-window", "no")
        mpv.detachSurface()
    }

    override fun open(uri: String, startMs: Long, subtitles: List<File>) {
        subtitleFiles = subtitles
        position = startMs
        val source = if (uri.startsWith("content://"))
            ctx.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.detachFd()?.let { "fdclose://$it" } ?: uri
        else uri.removePrefix("file://").let { if (uri.startsWith("file://")) Uri.decode(it) else it }
        val load = {
            mpv.setPropertyString("start", if (startMs > 0) "${startMs / 1000.0}" else "none")
            // Resuming starts at the picture just before the place: exact would decode up to a second more first
            if (startMs > 0) mpv.setPropertyString("hr-seek", "no")
            mpv.command(arrayOf("loadfile", source))
        }
        if (surface.holder.surface?.isValid == true) load() else pending = load
    }

    private fun ui(block: () -> Unit) { main.post { if (!released) block() } }

    override fun addSubtitle(f: File) {
        subtitleFiles = subtitleFiles + f
        if (!loaded) return // added with the others when the file is loaded
        mpv.command(arrayOf("sub-add", f.path, "select", f.name))
        readTracks()
    }

    override fun event(eventId: Int) {
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART) ui { mpv.setPropertyString("hr-seek", "default"); listener.onFirstPicture() } // shown, and exact again for every seek after the start
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED) ui {
            loaded = true
            buffering = false
            mpv.setPropertyString("start", "none")
            subtitleFiles.forEach { f -> mpv.command(arrayOf("sub-add", f.path, "auto", f.name)) }
            readTracks()
            listener.onPlayState()
        }
    }
    override fun eventEndFile(reason: Int, error: Int) {
        if (reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR) ui { listener.onFail("mpv error $error") }
    }
    override fun eventProperty(property: String, value: Double) = ui {
        when (property) {
            "time-pos" -> position = (value * 1000).toLong()
            "duration" -> duration = (value * 1000).toLong()
        }
    }
    override fun eventProperty(property: String, value: Boolean) = ui {
        when (property) {
            "pause" -> if (!scrubbing) { playing = !value; listener.onPlayState() }
            "seeking" -> settled = !value
            "paused-for-cache" -> { buffering = value; listener.onPlayState() }
            "eof-reached" -> if (value && loaded && !scrubbing) listener.onEnded()
        }
    }
    override fun eventProperty(property: String, value: Long) = ui {
        when (property) {
            "video-dec-params/dw" -> videoW = value.toFloat()
            "video-dec-params/dh" -> videoH = value.toFloat()
        }
        if (videoW > 0 && videoH > 0) listener.onVideo(videoW, videoH, mpv.getPropertyDouble("container-fps")?.toFloat() ?: 0f)
    }

    private fun readTracks() {
        val n = mpv.getPropertyInt("track-list/count") ?: 0
        val out = ArrayList<Track>()
        for (i in 0 until n) {
            fun s(k: String) = mpv.getPropertyString("track-list/$i/$k")
            val type = when (s("type")) { "audio" -> TrackType.AUDIO; "sub" -> TrackType.SUBTITLE; else -> continue }
            val id = s("id") ?: continue
            val label = listOfNotNull(
                languageName(s("lang")), s("title"), s("codec")?.uppercase(),
                if (type == TrackType.AUDIO) s("demux-channel-count")?.let { "$it ch" } else null
            ).distinct().joinToString(" · ")
            out += Track(type, id, label.ifBlank { "Track $id" }, s("selected") == "yes", shortLanguage(s("lang")))
        }
        tracks = out
        listener.onTracks()
    }

    override fun setPlaying(play: Boolean) { playing = play; mpv.setPropertyBoolean("pause", !play); listener.onPlayState() }
    override fun seekTo(ms: Long, rough: Boolean) {
        position = ms
        settled = false
        mpv.command(arrayOf("seek", "${ms / 1000.0}", if (rough) "absolute+keyframes" else "absolute+exact"))
    }
    override fun setScrubbing(on: Boolean) {
        if (scrubbing == on) return
        val play = playing
        scrubbing = on
        mpv.setPropertyBoolean("pause", on || !play)
    }
    override fun setSpeed(speed: Float) = mpv.setPropertyDouble("speed", speed.toDouble())
    override fun setVideoEnabled(on: Boolean) = mpv.setPropertyString("vid", if (on) "auto" else "no")
    // mpv's volume is cubic, so convert a plain loudness factor
    override fun setBoost(percent: Int) = mpv.setPropertyDouble("volume", 100 * Math.cbrt(percent / 100.0))
    override fun setSubtitleDelay(ms: Long) = mpv.setPropertyDouble("sub-delay", ms / 1000.0)
    override fun setAudioDelay(ms: Long) = mpv.setPropertyDouble("audio-delay", ms / 1000.0)
    override fun select(type: TrackType, id: String?) {
        mpv.setPropertyString(if (type == TrackType.AUDIO) "aid" else "sid", id ?: "no")
        tracks = tracks.map { if (it.type == type) it.copy(selected = it.id == id) else it }
        listener.onTracks()
    }

    override fun applySubtitleStyle() {
        fun hex(c: Int) = "#%08X".format(c)
        val values = mapOf(
            "sub-font" to Fonts.mpvFamily(Prefs.subFont),
            "sub-font-size" to "${38 * Prefs.subSize / 100}",
            "sub-bold" to if (Prefs.subBold) "yes" else "no",
            "sub-color" to hex(Prefs.subColor),
            "sub-outline-size" to if (Prefs.subEdge == 1) "2.5" else "0",
            "sub-shadow-offset" to if (Prefs.subEdge == 2 || Prefs.subBackground > 0) "2" else "0",
            "sub-border-style" to if (Prefs.subBackground > 0) "background-box" else "outline-and-shadow",
            "sub-back-color" to hex(Color.argb(if (Prefs.subBackground > 0) Prefs.subBackground * 255 / 100 else 200, 0, 0, 0)),
            "sub-ass-override" to if (Prefs.subOverride) "force" else "scale"
        )
        values.forEach { (k, v) -> mpv.setPropertyString(k, v) }
        liftSubtitles(lift)
    }
    private var lift = 0f
    override fun liftSubtitles(share: Float) {
        lift = share
        mpv.setPropertyString("sub-pos", "${100 - maxOf(Prefs.subPosition, (share * 100).toInt()) + 4}")
    }

    // A sound number of its own made mpv's sound start hang on Android 16, so mpv does the balance in its own filter:
    // first down to two channels (with the centre), then the quieter side is turned down. Later changes need no restart of the sound.
    // Not possible: this libmpv's libavfilter has no stereotools (nor pan or volume), and adding the filter left the film silent
    override fun setBalance(db: Float): Boolean = false

    /** Same picture rectangle as ExoPlayer, expressed as mpv's aspect and log2 zoom. */
    // Set only what changes: a new aspect rebuilds the video output (a flick just after the first picture on the TV), the zoom does not
    private var lastAspect = ""
    private var lastZoom = Double.NaN
    override fun place(p: Picture) {
        val aspect = p.w / p.h
        val fitW = minOf(p.viewW, p.viewH * aspect)
        val own = if (videoW > 0 && videoH > 0) videoW / videoH else 0f
        val a = if (own > 0 && abs(aspect / own - 1) < 0.003f) "no" else "%.5f".format(Locale.US, aspect) // the film's own shape needs no override
        if (a != lastAspect) { if (!(lastAspect.isEmpty() && a == "no")) mpv.setPropertyString("video-aspect-override", a); lastAspect = a }
        val z = log2(p.w / fitW).toDouble()
        if (lastZoom.isNaN() || abs(z - lastZoom) > 1e-4) { if (!(lastZoom.isNaN() && abs(z) < 1e-4)) mpv.setPropertyDouble("video-zoom", z); lastZoom = z }
    }

    override fun release() {
        if (released) return
        surface.holder.removeCallback(this)
        released = true
        mpv.removeObserver(this)
        mpv.setPropertyString("vo", "null")
        mpv.detachSurface()
        mpv.destroy()
        host.removeView(surface)
    }
}
