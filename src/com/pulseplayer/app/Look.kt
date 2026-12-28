package com.pulseplayer.app

import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.graphicsLayer
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.LruCache
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Test switch: adb shell am start -n com.pulseplayer.app/.MainActivity --ez tv true */
var forceTv = false

fun isTv(ctx: Context): Boolean = forceTv ||
    ctx.getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

/** Content runs behind fully transparent system bars; [dark] chooses light or dark clock and icons. */
fun ComponentActivity.edgeToEdge(dark: Boolean = true) {
    val clear = android.graphics.Color.TRANSPARENT
    val bars = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
    enableEdgeToEdge(bars, bars)
    if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
}

// ---------------------------------------------------------------- colours: plain black or plain white, one warm accent, no gradients

data class Palette(
    val dark: Boolean, val ink: Color, val raised: Color, val raisedMore: Color, val paper: Color, val quiet: Color, val accentText: Color, val chip: Color,
    val paneTint: Color, val panePlain: Color, val rim: Color, val barTint: Color, val container: Color, val onContainer: Color
)
private val Night = Palette(true, Color.Black, Color(0xFF171717), Color(0xFF262626), Color.White, Color(0xFFA8A8A8), Color(0xFFFFB877), Color(0x24FFFFFF), Color(0x94141414), Color(0xF21A1A1A), Color(0x26FFFFFF), Color(0x85262626), Color(0xFF55340F), Color(0xFFFFDCBD))
private val Day = Palette(false, Color.White, Color(0xFFF4F4F4), Color(0xFFE6E6E6), Color(0xFF111111), Color(0xFF636363), Color(0xFF8F4B00), Color(0x14000000), Color(0x94FFFFFF), Color(0xF7F4F4F4), Color(0x1A000000), Color(0x94ECECEC), Color(0xFFFFDCBD), Color(0xFF5C3000))
private val LocalPalette = staticCompositionLocalOf { Night }

val palette: Palette @Composable get() = LocalPalette.current
val Ink: Color @Composable get() = palette.ink
val Raised: Color @Composable get() = palette.raised
val RaisedMore: Color @Composable get() = palette.raisedMore
val Paper: Color @Composable get() = palette.paper
val Quiet: Color @Composable get() = palette.quiet
val AccentText: Color @Composable get() = palette.accentText
/** The colour the app is accented with. [bright] for dark pages and over video, [deep] for text on white; [box] / [soft] are the pair behind the chosen tab. */
class Accent(val name: String, val bright: Color, val onBright: Color, val deep: Color, val box: Color, val soft: Color, val swatch: Color? = null)
/**
 * A short list, like CricPulse (the user found 22 soft and vivid ones too many): medium colours, made in the same tones,
 * and Vibrancy makes any of them calmer or brighter. Saved choices are indexes: new ones only at the end.
 */
val accents: List<Accent> by lazy {
    listOf("Orange" to 0xFFF57C00, "Red" to 0xFFE53935, "Pink" to 0xFFD81B60, "Purple" to 0xFF8E24AA, "Blue" to 0xFF1E88E5,
        "Sky" to 0xFF039BE5, "Teal" to 0xFF00897B, "Green" to 0xFF43A047, "Lime" to 0xFF7CB342, "Gold" to 0xFFFFB300)
        .map { (name, argb) -> Tones.seeded(name, Color(argb.toInt())) } +
        // black on light pages, white on dark. Its light-page button grey is tone 89 like the other colours' (F1F1F1 vanished on white)
        Accent("Mono", Color(0xFFFFFFFF), Color(0xFF000000), Color(0xFF202124), Color(0xFF3C3C3C), Color(0xFFE0E0E0))
}
/** Accents before 0.7.6 (22 of them) mapped to the nearest of the short list. */
private val oldAccents = intArrayOf(0, 4, 6, 7, 9, 1, 2, 3, 1, 1, 0, 9, 9, 8, 7, 6, 5, 4, 4, 2, 2, 10)
fun migrateAccent() {
    if (Prefs.sp.getBoolean("accentShort", false)) return
    val old = Prefs.accent
    if (old >= 0) Prefs.accent = oldAccents.getOrElse(old) { 0 }
    Prefs.sp.edit().putBoolean("accentShort", true).apply()
}
/** Prefs.accent for "Your own colour": its hue is Prefs.ownHue. */
const val OWN_ACCENT = -1
/** Prefs.accent for the wallpaper's colours (Android 12 and later), like Material You. */
const val WALLPAPER_ACCENT = -2
val wallpaperPossible get() = android.os.Build.VERSION.SDK_INT >= 31
/** Set in App.onCreate: the wallpaper colours are read from the system. */
lateinit var appContext: android.content.Context
/** The wallpaper's accent in the tones the app uses (the system already makes them as Material tones). */
fun wallpaperAccent(): Accent {
    if (!wallpaperPossible) return accents[0]
    // The most vivid of the wallpaper's main colours (the user wanted the vivid one, not Android's calm Material You tone),
    // made into the same tones as the ready-made accents. Without wallpaper colours: the system accent.
    val fallback = Color(appContext.resources.getColor(android.R.color.system_accent1_500, null))
    val picked = runCatching {
        val w = android.app.WallpaperManager.getInstance(appContext).getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)
        listOfNotNull(w?.primaryColor, w?.secondaryColor, w?.tertiaryColor).map { Color(it.toArgb()) }
            .maxByOrNull { c -> c.convert(androidx.compose.ui.graphics.colorspace.ColorSpaces.Oklab).let { kotlin.math.hypot(it.green, it.blue) } }
    }.getOrNull()
    val seed = picked?.takeIf { c -> c.convert(androidx.compose.ui.graphics.colorspace.ColorSpaces.Oklab).let { kotlin.math.hypot(it.green, it.blue) } > 0.03f } ?: fallback
    return Tones.seeded("Wallpaper colours", seed, vivid = true)
}
/** What a slider shows while it is dragged, before it is saved (the whole app follows it live). */
object AccentLive { var vivid by mutableStateOf<Int?>(null); var hue by mutableStateOf<Int?>(null) }
private var madeKey: Triple<Int, Int, Int>? = null; private var made: Accent? = null
/** The chosen colour, made calmer or more vivid by Prefs.vivid (50 = as designed). */
val accent: Accent get() {
    // Dynamic colour on: the wallpaper's colours, whatever accent is chosen underneath (picking one turns it off)
    val i = if (Prefs.dynamic && wallpaperPossible) WALLPAPER_ACCENT else Prefs.accent; val v = AccentLive.vivid ?: Prefs.vivid; val h = AccentLive.hue ?: Prefs.ownHue
    val key = Triple(i, v, if (i == OWN_ACCENT) h else 0)
    made?.let { if (key == madeKey) return it }
    val base = if (i == OWN_ACCENT) Tones.own(h) else if (i == WALLPAPER_ACCENT) wallpaperAccent() else accents[i.coerceIn(accents.indices)]
    return (if (v == 50) base else Tones.vivid(base, v / 100f)).also { madeKey = key; made = it }
}
/** The accent chosen in the sheet (also while Dynamic colour hides it). */
val accentName: String get() = when (Prefs.accent) { OWN_ACCENT -> "Your own colour"; WALLPAPER_ACCENT -> "Wallpaper colours"; else -> accents[Prefs.accent.coerceIn(accents.indices)].name }

/** Colours by brightness and colourfulness (OKLab), so a calmer or a more vivid accent stays exactly as bright and as readable. */
object Tones {
    private fun ok(l: Float, a: Float, b: Float) = Color(l, a, b, 1f, androidx.compose.ui.graphics.colorspace.ColorSpaces.Oklab)
    private fun fits(l: Float, a: Float, b: Float): Boolean {
        val x = (l + 0.3963378f * a + 0.2158038f * b).let { it * it * it }; val y = (l - 0.1055613f * a - 0.0638542f * b).let { it * it * it }; val z = (l - 0.0894842f * a - 1.2914855f * b).let { it * it * it }
        return listOf(4.0767417f * x - 3.3077116f * y + 0.2309699f * z, -1.2684380f * x + 2.6097574f * y - 0.3413194f * z, -0.0041961f * x - 0.7034186f * y + 1.7076147f * z).all { it in -0.0015f..1.0015f }
    }
    private fun srgb(c: Color) = Color(c.convert(androidx.compose.ui.graphics.colorspace.ColorSpaces.Srgb).toArgb())
    /** Hue [h] (radians) at brightness tone [t] (0 black … 100 white), as colourful as [c] where the screen can show it. */
    fun tone(h: Float, c: Float, t: Int): Color {
        val want = if (t > 8) ((t + 16f) / 116f).let { it * it * it } else t / 903.3f
        var lo = 0f; var hi = 1f; var best = Color.Black
        repeat(18) {
            val l = (lo + hi) / 2; var got = 0f; var top = c
            if (fits(l, c * kotlin.math.cos(h), c * kotlin.math.sin(h))) got = c else repeat(9) { val m = (got + top) / 2; if (fits(l, m * kotlin.math.cos(h), m * kotlin.math.sin(h))) got = m else top = m }
            best = srgb(ok(l, got * kotlin.math.cos(h), got * kotlin.math.sin(h)))
            if (best.luminance() < want) lo = l else hi = l
        }
        return best
    }
    /** The same colour with its colourfulness times [k], brightness kept; never past what the screen shows. */
    fun scale(c: Color, k: Float): Color {
        val o = c.convert(androidx.compose.ui.graphics.colorspace.ColorSpaces.Oklab); val l = o.red; val a = o.green; val b = o.blue
        if (kotlin.math.hypot(a, b) < 0.01f) return c // white, black and grey stay
        var lo = 0f; var hi = k
        if (fits(l, a * k, b * k)) lo = k else repeat(12) { val m = (lo + hi) / 2; if (fits(l, a * m, b * m)) lo = m else hi = m }
        return srgb(ok(l, a * lo, b * lo))
    }
    /** [v] 0 calm … 0.5 as designed … 1 vivid. */
    fun vivid(a: Accent, v: Float): Accent {
        val k = 0.35f + v * 1.3f
        // A light tone can hardly get more colourful, so above the middle the bright face (Resume, seek bars, New, handles) also moves
        // towards the colour itself: at the top it is the full colour, with white on it when it gets dark enough
        val toward = ((v - 0.5f) * 2f).coerceIn(0f, 1f)
        val full = a.swatch ?: androidx.compose.ui.graphics.lerp(a.bright, a.deep, 0.5f)
        val bright = if (toward > 0f) androidx.compose.ui.graphics.lerp(scale(a.bright, k), scale(full, k), toward * 0.9f) else scale(a.bright, k)
        val on = if (toward > 0f && bright.luminance() < 0.36f) Color.White else a.onBright
        return Accent(a.name, bright, on, scale(a.deep, k), scale(a.box, k), scale(a.soft, k), a.swatch?.let { scale(it, k) })
    }
    /** The hue bar: 13 steps round the wheel, in the bright tone. */
    val rainbow by lazy { List(13) { hueColour(it * 30) } }
    fun hueColour(degrees: Int) = tone((degrees * Math.PI / 180).toFloat(), 0.16f, 72)
    /** A ready-made accent from one colour: its hue in the same tones as "Your own colour", a little more or less colourful as the colour is. */
    /** [vivid]: keep as much of the seed's colour as the screen can show (wallpaper colours), instead of the calmer ready-made range. */
    fun seeded(name: String, seed: Color, vivid: Boolean = false): Accent {
        val o = seed.convert(androidx.compose.ui.graphics.colorspace.ColorSpaces.Oklab); val h = kotlin.math.atan2(o.blue, o.green)
        val c = kotlin.math.hypot(o.green, o.blue).coerceIn(0.12f, if (vivid) 0.24f else 0.17f)
        return Accent(name, tone(h, c, 78), tone(h, c * 0.4f, 12), tone(h, c, 40), tone(h, c * 0.5f, 24), tone(h, c * 0.3f, 90), seed) // the swatch shows the colour itself
    }
    /** "Your own colour" at [degrees] round the colour wheel, in the same tones as the ready-made ones. */
    fun own(degrees: Int): Accent {
        val h = (degrees * Math.PI / 180).toFloat()
        return Accent("Your own colour", tone(h, 0.16f, 78), tone(h, 0.06f, 12), tone(h, 0.16f, 40), tone(h, 0.08f, 24), tone(h, 0.05f, 90))
    }
}

/**
 * A slider whose track is a colour bar. Like every slider here it moves only when its handle is grabbed
 * (grabHandle), and Android's back gesture is kept off it, so a drag at the edge does not close the sheet.
 */
@Composable
fun ColourSlider(value: Float, bar: androidx.compose.ui.graphics.Brush, knob: Color, name: String, modifier: Modifier = Modifier, move: (Float) -> Unit, done: () -> Unit) {
    var held by remember { mutableStateOf(false) }
    val grow by androidx.compose.animation.core.animateFloatAsState(if (held) 1.15f else 1f, Motion.quick(), label = "grab")
    BoxWithConstraints(modifier.fillMaxWidth().height(40.dp).systemGestureExclusion().semantics { contentDescription = name }
        .grabHandle(Unit, { value }, { held = it; if (!it) done() }, move), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(14.dp).background(bar, CircleShape))
        val x = (maxWidth - 28.dp) * value.coerceIn(0f, 1f)
        Box(Modifier.offset(x = x).size(28.dp).graphicsLayer { scaleX = grow; scaleY = grow }.background(Color.White, CircleShape).padding(4.dp).background(knob, CircleShape))
    }
}

val Glow: Color get() = accent.bright
val OnGlow: Color get() = accent.onBright
/** The time of day as the phone shows it (12 or 24 hours), new at every minute. */
@Composable
fun clockNow(): String {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun now() = android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date())
    val t by androidx.compose.runtime.produceState(now()) { while (true) { kotlinx.coroutines.delay(60_000 - System.currentTimeMillis() % 60_000 + 50); value = now() } }
    return t
}
/** Rating stars are always IMDb gold, whatever the accent (Mono and Dynamic colour included): the user's wish. */
val StarGold = Color(0xFFF5C518)
/** A filled button on the page itself. Mono on a light page is black with white on it (its bright face is white and vanished there). */
val Fill: Color @Composable get() = if (!palette.dark && accent.name == "Mono") Color(0xFF111111) else Glow
val OnFill: Color @Composable get() = if (!palette.dark && accent.name == "Mono") Color.White else OnGlow

val themeNames = listOf("System", "Light", "Dark")
/** TVs often report "light" although their own menus are dark, so there "System" means dark. */
@Composable
fun wantsDark(tv: Boolean): Boolean = when (Prefs.theme) { 1 -> false; 2 -> true; else -> tv || androidx.compose.foundation.isSystemInDarkTheme() }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val Figtree = androidx.compose.ui.text.font.FontFamily(listOf(400, 500, 600, 700, 800).map { w ->
    androidx.compose.ui.text.font.Font(R.font.figtree, FontWeight(w), variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)))
})

@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    val a = accent
    val p = remember(dark, a) { if (dark) Night.copy(accentText = a.bright, container = a.box, onContainer = a.soft) else Day.copy(accentText = a.deep, container = a.soft, onContainer = a.deep) }
    val base = if (dark) darkColorScheme() else androidx.compose.material3.lightColorScheme()
    CompositionLocalProvider(LocalPalette provides p) {
        androidx.compose.material3.MaterialExpressiveTheme(
            motionScheme = androidx.compose.material3.MotionScheme.expressive(),
            colorScheme = base.copy(
                primary = p.accentText, onPrimary = if (dark) OnGlow else Color.White, background = p.ink, surface = p.ink,
                surfaceContainer = p.raised, surfaceContainerHigh = p.raisedMore, surfaceContainerHighest = p.raisedMore, onSurface = p.paper, onSurfaceVariant = p.quiet
            )
        ) { androidx.compose.material3.ProvideTextStyle(androidx.compose.ui.text.TextStyle(fontFamily = Figtree), content) }
    }
}

// ---------------------------------------------------------------- frosted glass

/** Something that can paint the blurred picture behind a pane whose top left corner is at [at] on the screen. */
interface FrostSource {
    val overVideo: Boolean
    fun DrawScope.paint(at: Offset, blur: GraphicsLayer): Boolean
}

val LocalFrost = staticCompositionLocalOf<FrostSource?> { null }

/** A floating pane: frosted when the user wants it and there is something to blur, plain dark otherwise. */
fun Modifier.pane(shape: Shape, solid: Color? = null): Modifier = composed {
    val source = LocalFrost.current
    val colors = palette
    val plain = solid ?: colors.panePlain
    if (!Prefs.frosted || source == null) return@composed clip(shape).background(plain)
    var at by remember { mutableStateOf(Offset.Zero) }
    val blur = rememberGraphicsLayer()
    clip(shape).onGloballyPositioned { at = it.positionInRoot() }
        .drawBehind {
            val painted = with(source) { paint(at, blur) }
            drawRect(if (!painted) plain else if (source.overVideo) colors.paneTint else colors.barTint)
        }
        .border(0.7.dp, colors.rim, shape)
}

/** Blurs a Compose page behind floating bars (Android 12 and newer; older versions get the plain tint). */
class PageFrost(val page: GraphicsLayer, private val back: Color) : FrostSource {
    override val overVideo = false
    override fun DrawScope.paint(at: Offset, blur: GraphicsLayer): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        blur.renderEffect = remembered(24.dp.toPx())
        blur.record(size = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) {
            drawRect(back)
            translate(-at.x, -at.y) { drawLayer(page) }
        }
        drawLayer(blur)
        return true
    }
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null
    @androidx.annotation.RequiresApi(31)
    private fun remembered(r: Float) = effect ?: RenderEffect.createColorFilterEffect(
        ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.7f) }), RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
    ).asComposeRenderEffect().also { effect = it }
}

/**
 * The page melts away softly towards the top or bottom of the screen: the blur grows step by step, so there is no line
 * where it starts. Kept very light on purpose. Without frosted glass (or before Android 12) only the clock gets a plain strip.
 */
@Composable
fun SoftEdge(page: GraphicsLayer, top: Boolean, modifier: Modifier = Modifier) {
    val ink = Ink
    val inset = if (top) WindowInsets.statusBars else WindowInsets.navigationBars
    if (!Prefs.frosted || Build.VERSION.SDK_INT < 31) {
        if (top) Box(modifier.fillMaxWidth().windowInsetsTopHeight(inset).background(ink.copy(alpha = 0.9f)))
        return
    }
    val density = LocalDensity.current
    val edge = with(density) { (if (top) inset.getTop(density) else inset.getBottom(density)).toDp() }
    val blurred = listOf(rememberGraphicsLayer(), rememberGraphicsLayer(), rememberGraphicsLayer())
    val masked = listOf(rememberGraphicsLayer(), rememberGraphicsLayer(), rememberGraphicsLayer())
    val effects = remember(density) {
        listOf(2.dp, 5.dp, 11.dp).map { r -> with(density) { r.toPx() }.let { androidx.compose.ui.graphics.BlurEffect(it, it, androidx.compose.ui.graphics.TileMode.Clamp) } }
    }
    var at by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.fillMaxWidth().height(edge + if (top) 22.dp else 78.dp).onGloballyPositioned { at = it.positionInRoot() }.drawBehind {
        val area = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
        // Each step starts further out and blurs more; 0 = inner side, 1 = edge of the screen
        fun fade(from: Float, to: Float, most: Float): Brush {
            val clear = Color.Black.copy(alpha = 0f); val full = Color.Black.copy(alpha = most)
            return if (top) Brush.verticalGradient(0f to full, 1f - to to full, 1f - from to clear) else Brush.verticalGradient(from to clear, to to full, 1f to full)
        }
        for (i in 0..2) {
            blurred[i].renderEffect = effects[i]
            blurred[i].record(size = area) { drawRect(ink); translate(-at.x, -at.y) { drawLayer(page) } }
            masked[i].compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
            masked[i].record(size = area) {
                drawLayer(blurred[i])
                drawRect(fade(i * 0.22f, 0.45f + i * 0.22f, 1f), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
            }
            drawLayer(masked[i])
        }
        // A breath of the background colour keeps the clock readable
        val tint = if (top) 0.42f else 0.22f
        drawRect(if (top) Brush.verticalGradient(listOf(ink.copy(alpha = tint), ink.copy(alpha = 0f))) else Brush.verticalGradient(listOf(ink.copy(alpha = 0f), ink.copy(alpha = tint))))
    })
}

/** Marks the page that [PageFrost] blurs. */
fun Modifier.behindGlass(layer: GraphicsLayer): Modifier = drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
}

/**
 * The video is drawn by the display hardware, so Compose cannot blur it. A tiny copy of the picture (64 pixels wide) is
 * taken now and then while controls are visible; stretched, it is the frosted glass. Each copy melts slowly into the next:
 * following every frame would make the glass flicker.
 */
class VideoFrost : FrostSource {
    override val overVideo = true
    private var image by mutableStateOf<ImageBitmap?>(null)
    private var before: ImageBitmap? = null
    private var mix by mutableFloatStateOf(1f)
    private val melt = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = MELT; interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { mix = it.animatedValue as Float }
    }
    private fun show(next: ImageBitmap) {
        melt.cancel()
        before = image
        image = next
        if (before != null) { mix = 0f; melt.start() } else mix = 1f
    }
    companion object { private const val MELT = 800L; const val PACE = 900L }
    private var screen by mutableStateOf(Size.Zero)
    private var engine: Engine? = null
    private var every = 0L
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("frost").apply { start() }
    private val worker = Handler(thread.looper)
    private val saturate = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1.15f) })

    /** [keep] = the glass keeps its colours until the next video has a picture, so it does not flash. */
    fun follow(e: Engine?, keep: Boolean = false) { engine = e; if (!keep) { melt.cancel(); before = null; image = null } }

    /** [interval] 0 = one copy only, for TVs with little to spare. */
    fun run(visible: Boolean, interval: Long) {
        main.removeCallbacks(copy)
        every = interval
        if (visible && Prefs.frosted) main.post(copy)
    }

    /** On the worker. [size] of the picture, [around] = of the screen. */
    private fun finish(bmp: Bitmap, size: Size, around: Size) {
        // The whole screen in miniature: black, the video in the middle, then blurred, so the video's edge is soft too
        val mini = Bitmap.createBitmap(64, (64 * around.height / around.width).toInt().coerceIn(8, 150), Bitmap.Config.ARGB_8888)
        val k = 64 / around.width
        val w = size.width * k; val h = size.height * k
        android.graphics.Canvas(mini).apply {
            drawColor(android.graphics.Color.BLACK)
            val x = (mini.width - w) / 2; val y = (mini.height - h) / 2
            drawBitmap(bmp, null, android.graphics.RectF(x, y, x + w, y + h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        soften(mini)
        val done = mini.asImageBitmap()
        main.post { if (engine != null) { screen = around; show(done) } }
    }

    private val copy = object : Runnable {
        override fun run() {
            val drawn = engine?.texture
            if (drawn != null) {
                val host = drawn.parent as? android.view.View ?: return
                if (!drawn.isAvailable || drawn.width < 2) { main.postDelayed(this, 200); return }
                val size = Size(drawn.width.toFloat(), drawn.height.toFloat()); val around = Size(host.width.toFloat(), host.height.toFloat())
                val bmp = runCatching { drawn.getBitmap(64, (64 * drawn.height / drawn.width).coerceIn(8, 128)) }.getOrNull()
                if (bmp != null) worker.post { finish(bmp, size, around) }
                if (every > 0) main.postDelayed(this, every)
                return
            }
            val s = engine?.surface ?: return
            val host = s.parent as? android.view.View ?: return
            if (s.width < 2 || s.height < 2 || s.holder.surface?.isValid != true) { main.postDelayed(this, 200); return }
            val bmp = Bitmap.createBitmap(64, (64 * s.height / s.width).coerceIn(8, 128), Bitmap.Config.ARGB_8888)
            val size = Size(s.width.toFloat(), s.height.toFloat())
            val around = Size(host.width.toFloat(), host.height.toFloat())
            runCatching {
                PixelCopy.request(s, bmp, { result ->
                    if (result != PixelCopy.SUCCESS) return@request
                    finish(bmp, size, around)
                }, worker)
            }
            if (every > 0) main.postDelayed(this, every)
        }
    }

    /** Three passes of a box blur are close to a Gaussian one. */
    private fun soften(b: Bitmap) {
        val w = b.width; val h = b.height
        var a = IntArray(w * h); b.getPixels(a, 0, w, 0, 0, w, h)
        var o = IntArray(w * h)
        fun pass(n: Int, m: Int, index: (Int, Int) -> Int) {
            for (j in 0 until m) for (i in 0 until n) {
                var r = 0; var g = 0; var bl = 0
                for (k in -2..2) { val c = a[index((i + k).coerceIn(0, n - 1), j)]; r += c shr 16 and 255; g += c shr 8 and 255; bl += c and 255 }
                o[index(i, j)] = -0x1000000 or (r / 5 shl 16) or (g / 5 shl 8) or bl / 5
            }
            val t = a; a = o; o = t
        }
        repeat(3) { pass(w, h) { i, j -> j * w + i }; pass(h, w) { i, j -> i * w + j } }
        b.setPixels(a, 0, w, 0, 0, w, h)
    }

    override fun DrawScope.paint(at: Offset, blur: GraphicsLayer): Boolean {
        val img = image ?: return false
        val place = IntOffset(-at.x.toInt(), -at.y.toInt()); val area = IntSize(screen.width.toInt(), screen.height.toInt())
        val t = mix
        if (t < 1f) before?.let { drawImage(it, dstOffset = place, dstSize = area, filterQuality = FilterQuality.Medium, colorFilter = saturate) }
        drawImage(img, dstOffset = place, dstSize = area, alpha = t, filterQuality = FilterQuality.Medium, colorFilter = saturate)
        return true
    }

    fun stop() { melt.cancel(); main.removeCallbacks(copy); thread.quitSafely() }
}

// ---------------------------------------------------------------- pictures

/** Small frames for the seek preview. Only the newest wish is worked on. */
class Previews(private val ctx: Context) {
    var frame by mutableStateOf<ImageBitmap?>(null); private set
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("previews").apply { start() }
    private val worker = Handler(thread.looper)
    private val cache = LruCache<Long, ImageBitmap>(80)
    private var reader: MediaMetadataRetriever? = null // only touched on the worker
    @Volatile private var path = ""
    @Volatile private var wanted = -1L

    /** [found] is called on the main thread when the file has black bars of its own. */
    fun open(p: String, look: Boolean = true, found: (Bars) -> Unit) {
        path = p; wanted = -1; frame = null
        worker.post { cache.evictAll(); drop() }
        worker.post {
            val bars = BarStore.get(p) ?: if (look) measure(p)?.also { BarStore.save(p, it) } else null
            if (bars != null && bars != Bars()) main.post { if (path == p) found(bars) }
        }
    }

    /** Bars must be there in several bright frames; the smallest value wins, so no picture is ever cut off by mistake. */
    private fun measure(p: String): Bars? {
        val r = reader(p) ?: return null
        val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
        val seen = ArrayList<Bars>()
        for (part in listOf(0.35f, 0.2f, 0.5f, 0.65f, 0.8f, 0.1f)) {
            if (path != p) return null
            runCatching { r.frame((ms * part).toLong() * 1000) }.getOrNull()?.let { barsOf(it) }?.let { seen += it }
            if (seen.size == 3 || (seen.size == 1 && seen[0] == Bars())) break
        }
        if (seen.isEmpty() || (seen.size == 1 && seen[0] != Bars())) return null
        return Bars(seen.minOf { it.top }, seen.minOf { it.side })
    }

    private fun MediaMetadataRetriever.frame(us: Long): Bitmap? =
        if (Build.VERSION.SDK_INT >= 27) getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320)
        else getFrameAtTime(us)?.let { f -> Bitmap.createScaledBitmap(f, 320, 320 * f.height / f.width, true) }

    private fun reader(source: String): MediaMetadataRetriever? {
        if (source.startsWith("http")) return null
        if (opened != source) {
            drop(); opened = source
            val r = MediaMetadataRetriever()
            runCatching { if (source.startsWith("/")) r.setDataSource(source) else r.setDataSource(ctx, Uri.parse(source)) }.onSuccess { reader = r }.onFailure { r.release() }
        }
        return reader
    }
    private fun drop() { runCatching { reader?.release() }; reader = null; opened = "" }
    private var opened = ""

    fun want(ms: Long) {
        val slot = ms / 1000
        if (slot == wanted) return
        wanted = slot
        worker.post { load(slot) }
    }

    private fun load(slot: Long) {
        if (slot != wanted || path.startsWith("http")) return
        val source = path
        val image = cache.get(slot) ?: runCatching {
            val b = reader(source)?.frame(slot * 1_000_000)
            b?.asImageBitmap()?.also { cache.put(slot, it) }
        }.getOrNull()
        main.post { if (source == path && image != null) frame = image }
    }

    fun close() { worker.post { drop() }; thread.quitSafely() }
}

/** Bars inside one frame; null when the frame is too dark to tell. */
fun barsOf(b: Bitmap): Bars? {
    val w = b.width; val h = b.height
    if (w < 32 || h < 32) return Bars()
    val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
    fun dark(c: Int) = (c shr 16 and 255) < 26 && (c shr 8 and 255) < 26 && (c and 255) < 26
    var lit = 0; for (i in px.indices step 7) if (!dark(px[i])) lit++
    if (lit * 7 < px.size / 5) return null
    fun row(y: Int): Boolean { var n = 0; for (x in 0 until w step 3) if (!dark(px[y * w + x])) n++; return n * 3 <= w / 50 }
    fun col(x: Int): Boolean { var n = 0; for (y in 0 until h step 3) if (!dark(px[y * w + x])) n++; return n * 3 <= h / 50 }
    fun edges(size: Int, empty: (Int) -> Boolean): Float {
        var a = 0; while (a < size * 2 / 5 && empty(a)) a++
        var z = 0; while (z < size * 2 / 5 && empty(size - 1 - z)) z++
        // Real bars are the same on both sides; anything else is just a dark scene
        return if (a > size / 60 && kotlin.math.abs(a - z) <= size / 25) (minOf(a, z) + 2f) / size else 0f
    }
    return Bars(edges(h, ::row), edges(w, ::col))
}

object Thumbs {
    /** One at a time: a 2 GB TV must not decode several frames at once. */
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val memory = object : LruCache<String, Bitmap>(32 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024 }

    fun ready(path: String): Bitmap? = memory.get(path)
    /** Waits while [may] is false: the page behind a playing video must not use the drive and the video chip. */
    suspend fun get(ctx: Context, path: String, may: () -> Boolean = { true }): Bitmap? = memory.get(path) ?: withContext(worker) { while (!may()) delay(700); load(ctx, path) }?.also { memory.put(path, it) }

    /** Wide films often carry black bars inside the picture. Cut them off, so the film itself fills the card. */
    private fun trimBars(b: Bitmap): Bitmap {
        val bars = barsOf(b) ?: return b
        val top = (bars.top * b.height).toInt(); val side = (bars.side * b.width).toInt()
        return if (top == 0 && side == 0) b else Bitmap.createBitmap(b, side, top, b.width - 2 * side, b.height - 2 * top)
    }

    /** Pictures made by older versions. */
    fun clean(ctx: Context) { ctx.cacheDir.listFiles { f -> f.name.startsWith("thumb") && !f.name.startsWith("thumb3-") }?.forEach { it.delete() } }

    /** Contrast plus some brightness, measured on a tiny copy. */
    private fun liveliness(b: Bitmap): Float {
        val t = Bitmap.createScaledBitmap(b, 16, 9, true)
        val px = IntArray(144); t.getPixels(px, 0, 16, 0, 0, 16, 9)
        val light = px.map { ((it shr 16 and 255) * 3 + (it shr 8 and 255) * 6 + (it and 255)) / 10f }
        val mean = light.average().toFloat()
        val spread = kotlin.math.sqrt(light.map { (it - mean) * (it - mean) }.average()).toFloat()
        val black = light.count { it < 24 } / 144f // title cards and fades
        return spread + minOf(mean, 110f) * 0.35f - (if (mean > 225) 60 else 0) - (if (black > 0.55f) 60 else 0)
    }

    fun cacheFile(ctx: Context, path: String, size: Long) = File(ctx.cacheDir, "thumb3-${path.hashCode()}-$size.jpg")

    private fun load(ctx: Context, path: String): Bitmap? {
        if (!path.startsWith("/")) return null
        val src = File(path)
        val cache = cacheFile(ctx, path, src.length())
        // Kept on the graphics side, so showing it costs the page nothing. A TV card needs half the size, and twice as many fit in memory
        fun small() = BitmapFactory.decodeFile(cache.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE; if (isTv(ctx)) inSampleSize = 2 })
        if (cache.exists()) return if (cache.length() == 0L) null else small()
        val r = MediaMetadataRetriever()
        val bmp = runCatching {
            r.setDataSource(path)
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            // Episodes often share the same dark opening: look further in until a bright, detailed picture turns up
            var best: Bitmap? = null
            var bestScore = Float.NEGATIVE_INFINITY
            for (part in if (ms < 20_000) listOf(0.2f) else listOf(0.12f, 0.31f, 0.47f)) {
                val at = (ms * part).toLong() * 1000
                val f = (if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 960, 960) else r.getFrameAtTime(at))?.let { trimBars(it) } ?: continue
                val score = liveliness(f)
                if (score > bestScore) { best = f; bestScore = score }
                if (score > 60) break
            }
            best
        }.getOrNull()
        runCatching { r.release() }
        // An empty file remembers "no picture", so the failed attempt is not repeated
        runCatching { cache.outputStream().use { o -> bmp?.compress(Bitmap.CompressFormat.JPEG, 82, o) } }
        return if (bmp == null) null else small() ?: bmp
    }
}

@Composable
fun rememberThumb(path: String?): Bitmap? {
    val ctx = LocalContext.current
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    return produceState(path?.let { Thumbs.ready(it) }, path) {
        if (path == null) { value = null; return@produceState }
        value = Thumbs.ready(path) ?: run { delay(120); Thumbs.get(ctx, path) { life.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) } } // scrolling past quickly starts no work
    }.value
}

@Composable
fun Thumb(path: String, modifier: Modifier) {
    val bmp = rememberThumb(path)
    val seen = remember(path) { androidx.compose.animation.core.Animatable(if (bmp != null) 1f else 0f) }
    val spec = Motion.normal<Float>()
    LaunchedEffect(bmp != null) { if (bmp != null) seen.animateTo(1f, spec) }
    Box(modifier.background(RaisedMore), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer { alpha = seen.value.coerceIn(0f, 1f); val z = 1.08f - 0.08f * seen.value; scaleX = z; scaleY = z }, contentScale = ContentScale.Crop)
        else Icon(painterResource(R.drawable.ic_movie), null, Modifier.size(26.dp), tint = Quiet)
    }
}

// ---------------------------------------------------------------- small shared pieces

/** The app's icon and name, the same drawing as the launcher icon. */
@Composable
fun Brand(size: Dp, text: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    // The same picture as the launcher icon the user chose
    val ctx = androidx.compose.ui.platform.LocalContext.current
    AppIconPreview(AppIcon.current(ctx), size, isTv(ctx), Modifier.pop(from = 0.5f))
    Text("Pulse Player", Modifier.padding(start = size * 0.28f), color = Paper, fontSize = text, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em, maxLines = 1)
}

/** The item may not be laid out in the first frame, and requesting too early throws. */
suspend fun FocusRequester.requestFocusSafely() {
    repeat(10) {
        withFrameNanos { }
        if (runCatching { requestFocus() }.isSuccess) return
    }
}

/** Frame above the seek bar, with the time; it follows the finger and stays inside the screen. */
@Composable
fun SeekPreview(p: PlayerActivity, width: Dp, modifier: Modifier = Modifier) {
    val at = p.seekTarget ?: return
    val fraction = if (p.duration > 0) at.toFloat() / p.duration else 0f
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val x = (maxWidth * fraction - width / 2).coerceIn(0.dp, (maxWidth - width).coerceAtLeast(0.dp))
        Column(Modifier.offset(x = x).width(width).pop(from = 0.75f), horizontalAlignment = Alignment.CenterHorizontally) {
            p.previews.frame?.let {
                Image(it, null, Modifier.fillMaxWidth().heightIn(max = width).aspectRatio((it.width.toFloat() / it.height).coerceAtLeast(0.6f))
                    .clip(RoundedCornerShape(14.dp)).border(1.5.dp, Color(0xCCFFFFFF), RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
            }
            Text(formatTime(at), Modifier.padding(top = 6.dp), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * Expressive track: an upright handle with a gap around it. It thickens while it is used,
 * and with [wave] the played part moves gently for as long as the video runs.
 */
/** The looks of the player's seek bar, see [Track]. */
val seekStyles = listOf("Wave", "Straight", "Slim", "Bold")

@Composable
fun Track(fraction: Float, active: Boolean, modifier: Modifier = Modifier, mark: Float? = null, wave: Boolean = false, bold: Boolean = false, style: Int = 0) {
    if (style == 2 || style == 3) return PlainTrack(fraction, active, modifier, slim = style == 2)
    @Suppress("NAME_SHADOWING") val wave = wave && style == 0
    val colors = palette
    val thick by androidx.compose.animation.core.animateDpAsState(if (bold) (if (active) 18.dp else 14.dp) else if (active) 9.dp else 4.dp, Motion.quick(), label = "track")
    val grip by androidx.compose.animation.core.animateDpAsState(if (active) 3.dp else 4.dp, Motion.quick(), label = "grip")
    val tall by androidx.compose.animation.core.animateDpAsState(if (bold) 32.dp else if (active) 26.dp else 16.dp, Motion.quick(), label = "tall")
    val swing by androidx.compose.animation.core.animateFloatAsState(if (wave && !active) 1f else 0f, Motion.slow(), label = "wave")
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(wave) { if (wave) { var last = withFrameMillis { it }; while (true) withFrameMillis { now -> phase = (phase + (now - last) / 1400f) % 1f; last = now } } }
    val line = remember { androidx.compose.ui.graphics.Path() }
    Canvas(modifier.fillMaxWidth().height(34.dp)) {
        val y = center.y; val h = thick.toPx(); val g = grip.toPx(); val gap = 4.dp.toPx() + g / 2
        if (size.width < g * 2) return@Canvas // not laid out yet, or no room: nothing to draw (an empty range would crash)
        val x = (size.width * fraction.coerceIn(0f, 1f)).coerceIn(g / 2, size.width - g / 2)
        val small = CornerRadius(2.dp.toPx())
        fun bar(from: Float, to: Float, c: Color, left: CornerRadius, right: CornerRadius) {
            if (to - from < 1f) return
            line.rewind(); line.addRoundRect(androidx.compose.ui.geometry.RoundRect(from, y - h / 2, to, y + h / 2, left, right, right, left)); drawPath(line, c)
        }
        val round = CornerRadius(h / 2)
        bar(x + gap, size.width, colors.paper.copy(alpha = 0.26f), small, round)
        if (swing > 0.02f && x - gap > h) {
            val length = 26.dp.toPx(); val high = 2.6.dp.toPx() * swing
            line.rewind()
            var at = h / 2
            line.moveTo(at, y + high * kotlin.math.sin((at / length - phase) * 6.2832f))
            while (at < x - gap - h / 2) { at += 3f; line.lineTo(at, y + high * kotlin.math.sin((at / length - phase) * 6.2832f)) }
            drawPath(line, Glow, style = androidx.compose.ui.graphics.drawscope.Stroke(h, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        } else bar(0f, x - gap, Glow, round, small)
        if (mark != null) drawCircle(if (fraction > mark) OnGlow else colors.paper, 2.dp.toPx(), Offset(size.width * mark, y))
        val k = tall.toPx()
        drawRoundRect(if (colors.dark) Color.White else colors.accentText, Offset(x - g / 2, y - k / 2), Size(g, k), CornerRadius(g / 2))
    }
}

/** Slim: a hairline with a round handle. Bold: a full pill that fills up, with the handle inside it. */
@Composable
private fun PlainTrack(fraction: Float, active: Boolean, modifier: Modifier, slim: Boolean) {
    val colors = palette
    val thick by androidx.compose.animation.core.animateDpAsState(if (slim) (if (active) 5.dp else 3.dp) else if (active) 16.dp else 11.dp, Motion.quick(), label = "track")
    val knob by androidx.compose.animation.core.animateDpAsState(if (slim) (if (active) 20.dp else 13.dp) else if (active) 10.dp else 6.dp, Motion.quick(), label = "knob")
    Canvas(modifier.fillMaxWidth().height(34.dp)) {
        val y = center.y; val h = thick.toPx(); val k = knob.toPx()
        val x = size.width * fraction.coerceIn(0f, 1f)
        val round = CornerRadius(h / 2)
        drawRoundRect(colors.paper.copy(alpha = 0.26f), Offset(0f, y - h / 2), Size(size.width, h), round)
        if (slim) {
            drawRoundRect(Glow, Offset(0f, y - h / 2), Size(x.coerceAtLeast(h), h), round)
            drawCircle(if (colors.dark) Color.White else colors.accentText, k / 2, Offset(x.coerceIn(k / 2, maxOf(k / 2, size.width - k / 2)), y))
        } else {
            val end = x.coerceIn(h, size.width)
            drawRoundRect(Glow, Offset(0f, y - h / 2), Size(end, h), round)
            drawCircle(OnGlow, k / 2, Offset((end - h / 2).coerceAtLeast(h / 2), y))
        }
    }
}

/**
 * Reports a drag only when it begins on the handle, so a stray touch or a scroll never changes a value.
 * [at] is the handle's place from 0 to 1; [move] gets the new one, and the finger keeps its distance to the handle.
 */
@Composable
fun Modifier.grabHandle(key: Any?, at: () -> Float, held: (Boolean) -> Unit, move: (Float) -> Unit): Modifier {
    val place by rememberUpdatedState(at); val hold by rememberUpdatedState(held); val go by rememberUpdatedState(move)
    return pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val start = place(); val handle = start * size.width
            if (kotlin.math.abs(down.position.x - handle) > 30.dp.toPx()) return@awaitEachGesture
            // The handle has this touch: the screen's own swipe-to-seek must stay out. It only looks at whether the press was taken,
            // and both moved the film in turn on every frame, so the handle shook and the picture flicked
            down.consume()
            hold(true)
            try {
                var sure = false
                while (true) {
                    val e = awaitPointerEvent()
                    val c = e.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) break
                    val dx = c.position.x - down.position.x; val dy = c.position.y - down.position.y
                    if (!sure) {
                        if (c.isConsumed) break
                        if (kotlin.math.abs(dy) > viewConfiguration.touchSlop && kotlin.math.abs(dy) > kotlin.math.abs(dx)) break // scrolling
                        if (kotlin.math.abs(dx) > viewConfiguration.touchSlop / 2) sure = true
                    }
                    if (sure) { c.consume(); go((start + dx / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)) } // from where it was grabbed, never from a re-measured width
                }
            } finally { hold(false) }
        }
    }
}

/** Touch slider. [mark] shows a special value such as 100 %. */
@Composable
fun TouchSlider(value: Float, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier, mark: Float? = null, onChange: (Float) -> Unit) {
    var held by remember { mutableStateOf(false) }
    val span = range.endInclusive - range.start
    Box(modifier.height(44.dp).grabHandle(range, { ((value - range.start) / span).coerceIn(0f, 1f) }, { held = it }) { onChange(range.start + span * it) }, contentAlignment = Alignment.Center) {
        // Jumps (chips, reset) glide; a dragging finger is followed directly
        val glide by androidx.compose.animation.core.animateFloatAsState((value - range.start) / span, if (held) androidx.compose.animation.core.snap() else Motion.normal(), label = "slider")
        Track(glide, held, mark = mark?.let { (it - range.start) / span }, bold = true)
    }
}

val subtitleColors = listOf("White" to 0xFFFFFFFF, "Yellow" to 0xFFFFE94D, "Green" to 0xFF8CF58C, "Cyan" to 0xFF80E8FF, "Pink" to 0xFFFFB0C8, "Grey" to 0xFFBDBDBD)
val edgeNames = listOf("None", "Outline", "Shadow")
val decodingNames = listOf("Automatic", "Power saving", "Plays everything")

fun <T> cycle(all: List<T>, now: T, by: Int): T = all[((all.indexOf(now).coerceAtLeast(0)) + by + all.size) % all.size]
fun delayText(ms: Long) = if (ms == 0L) "None" else "%+.2f s".format(ms / 1000f)
fun speedText(v: Float) = (if (v * 100 % 10 < 0.5f) "%.1f" else "%.2f").format(v) + "×"
fun sizeText(b: Long) = if (b >= 1_000_000_000) "%.1f GB".format(b / 1e9) else if (b >= 10_000_000) "${b / 1_000_000} MB" else "%.1f MB".format(b / 1e6)
/** "Big.Buck.Bunny.2008.720p" reads better as "Big Buck Bunny 2008". */
fun niceName(raw: String): String = VideoName.parse(raw).text
fun folderName(path: String): String = Library.names[path.trimEnd('/')] ?: if (path.trimEnd('/') == "/storage/emulated/0") "Internal storage" else path.trimEnd('/').substringAfterLast('/')
/** "1 h 13 min" */
fun longTime(ms: Long): String { val m = ms / 60_000; return if (m >= 60) "${m / 60} h ${m % 60} min" else if (m > 0) "$m min" else "${(ms / 1000).coerceAtLeast(0)} s" }
fun episodeText(n: VideoName): String? = n.episode?.let { e -> if (n.season != null) "S${n.season} E$e" else "Episode $e" }
/** Folder names of downloads are as messy as file names; ordinary ones stay as they are. */
fun niceFolder(path: String): String = folderName(path).let { if (it.length > 24) niceName(it) else it }
/** The class of a picture, as 16:9 height. A wide film of 1920 x 800 is full HD, although it has only 800 lines. */
fun classHeight(w: Int, h: Int) = if (w <= 0 || h <= 0) 0 else maxOf(minOf(w, h), maxOf(w, h) * 9 / 16)
fun qualityText(h: Int) = when { h >= 2000 -> "4K"; h >= 1400 -> "1440p"; h >= 1000 -> "1080p"; h >= 700 -> "720p"; h > 0 -> "${h}p"; else -> null }

