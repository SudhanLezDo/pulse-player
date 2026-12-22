@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.pulseplayer.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/*
 * One motion language for the whole app: Material 3 Expressive.
 * Spatial springs (place, size, shape) may overshoot a little; effects springs (colour, alpha) never do.
 * Use these helpers instead of fixed durations.
 */
object Motion {
    @Composable fun <T> quick(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.fastSpatialSpec()
    @Composable fun <T> normal(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.defaultSpatialSpec()
    @Composable fun <T> slow(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.slowSpatialSpec()
    @Composable fun <T> fade(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.defaultEffectsSpec()
    @Composable fun <T> quickFade(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.fastEffectsSpec()

    // Arriving and leaving
    @Composable fun popIn(from: Float = 0.7f): EnterTransition = scaleIn(quick(), from) + fadeIn(quickFade())
    @Composable fun popOut(to: Float = 0.8f): ExitTransition = scaleOut(quick(), to) + fadeOut(quickFade())
    /** The player's controls: a short fade with a glide of a few dp, from above for the top, from below for the bottom. Subtle on purpose. */
    @Composable fun controlsIn(from: Dp): EnterTransition { val px = with(androidx.compose.ui.platform.LocalDensity.current) { from.roundToPx() }; return fadeIn(tween(220)) + slideInVertically(normal()) { px } }
    @Composable fun controlsOut(to: Dp): ExitTransition { val px = with(androidx.compose.ui.platform.LocalDensity.current) { to.roundToPx() }; return fadeOut(tween(160)) + slideOutVertically(tween(200)) { px } }
    @Composable fun riseIn(): EnterTransition = slideInVertically(normal()) { it / 2 } + fadeIn(fade())
    @Composable fun sinkOut(): ExitTransition = slideOutVertically(quick()) { it / 2 } + fadeOut(quickFade())
    @Composable fun sideIn(): EnterTransition = slideInHorizontally(normal()) { it / 2 } + fadeIn(fade())
    @Composable fun sideOut(): ExitTransition = slideOutHorizontally(quick()) { it / 2 } + fadeOut(quickFade())
    /** Large sheets travel their whole way in and out; they only fade at the edge, never in the middle of the screen. */
    @Composable fun sheetIn(wide: Boolean): EnterTransition = (if (wide) slideInHorizontally(normal()) { it } else slideInVertically(normal()) { it }) + fadeIn(fade())
    @Composable fun sheetOut(wide: Boolean): ExitTransition = (if (wide) slideOutHorizontally(leave()) { it } else slideOutVertically(leave()) { it }) + fadeOut(androidx.compose.animation.core.tween(120, 180))
    private fun leave() = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(300, easing = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.7f, 1f))
    @Composable fun dropIn(): EnterTransition = slideInVertically(quick()) { -it } + scaleIn(quick(), 0.7f) + fadeIn(quickFade())
    @Composable fun liftOut(): ExitTransition = slideOutVertically(quick()) { -it } + fadeOut(quickFade())

    /** Pages slide a short way in the direction of travel. */
    @Composable
    fun <S> pages(forward: AnimatedContentTransitionScope<S>.() -> Boolean): AnimatedContentTransitionScope<S>.() -> ContentTransform {
        val place = normal<androidx.compose.ui.unit.IntOffset>(); val light = fade<Float>(); val out = quickFade<Float>()
        return {
            val way = if (forward()) 1 else -1
            (slideInHorizontally(place) { way * it / 5 } + fadeIn(light)) togetherWith (slideOutHorizontally(place) { -way * it / 8 } + fadeOut(out)) using SizeTransform(clip = false)
        }
    }
}

/** [base] while [t] is 0; at 1 a pill has become a soft square, and a card has become rounder. */
class Morph(private val base: CornerBasedShape, private val t: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val least = minOf(size.width, size.height)
        val r0 = base.topStart.toPx(size, density).coerceAtMost(least / 2)
        val r1 = if (r0 > least * 0.42f) least * 0.26f else minOf(r0 * 1.6f, least / 2)
        val r = (r0 + (r1 - r0) * t).coerceIn(0f, least / 2)
        return Outline.Rounded(RoundRect(size.toRect(), CornerRadius(r)))
    }
}

/** Every touchable thing: it gives way under the finger and its corners change shape. [trim] = false for cards with text below a picture: the round corner would cut into the text. */
@Composable
fun Modifier.press(shape: CornerBasedShape = RoundedCornerShape(0.dp), name: String? = null, depth: Float = 0.96f, morph: Float = 0f, trim: Boolean = true, onHold: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val size by animateFloatAsState(if (down) depth else 1f, Motion.quick(), label = "press")
    val t by animateFloatAsState(if (down) 1f else morph, Motion.quick(), label = "shape")
    // Size and shape are read while drawing only: nothing is composed or laid out again during the movement
    return graphicsLayer { scaleX = size; scaleY = size; if (trim) { this.shape = Morph(shape, t); clip = true } }.combinedClickable(source, null, onClickLabel = name, onLongClickLabel = if (onHold != null) "More" else null, onLongClick = onHold, onClick = onClick)
}

/** Comes up into place once, one after another by [order]. It does not repeat when the list is scrolled back. */
@Composable
fun Modifier.arrive(order: Int = 0): Modifier {
    var done by rememberSaveable { mutableStateOf(false) }
    val place = remember { Animatable(if (done) 1f else 0f) }
    val spec = Motion.slow<Float>()
    LaunchedEffect(Unit) { if (!done) { delay(order.coerceAtMost(8) * 45L); done = true; place.animateTo(1f, spec) } }
    return graphicsLayer { translationY = (1 - place.value) * 36.dp.toPx(); alpha = place.value.coerceIn(0f, 1f); val s = 0.94f + 0.06f * place.value; scaleX = s; scaleY = s }
}

/** Grows into place every time it is shown (dialogs, centre buttons). */
@Composable
fun Modifier.pop(order: Int = 0, from: Float = 0.6f): Modifier {
    val place = remember { Animatable(0f) }
    val spec = Motion.quick<Float>()
    LaunchedEffect(Unit) { delay(order * 35L); place.animateTo(1f, spec) }
    return graphicsLayer { val s = from + (1 - from) * place.value; scaleX = s; scaleY = s; alpha = place.value.coerceIn(0f, 1f) }
}

/** An icon that springs over to the next one. */
@Composable
fun SwapIcon(icon: Int, name: String?, size: Dp, tint: Color, modifier: Modifier = Modifier) {
    val enter = Motion.popIn(0.3f); val exit = Motion.popOut(0.3f)
    AnimatedContent(icon, modifier, { enter togetherWith exit }, label = "icon") { Icon(painterResource(it), name, Modifier.size(size), tint = tint) }
}

/** Only the characters that change roll, up for more and down for less. */
@Composable
fun Rolling(text: String, value: Float, color: Color, size: TextUnit, weight: FontWeight = FontWeight.Bold, modifier: Modifier = Modifier) {
    val before = remember { floatArrayOf(value) }
    val up = value >= before[0]
    before[0] = value
    val place = Motion.quick<androidx.compose.ui.unit.IntOffset>(); val light = Motion.quickFade<Float>()
    Row(modifier) {
        text.forEachIndexed { i, c ->
            androidx.compose.runtime.key(text.length - i) {
                AnimatedContent(c, transitionSpec = {
                    (slideInVertically(place) { if (up) it else -it } + fadeIn(light)) togetherWith (slideOutVertically(place) { if (up) -it else it } + fadeOut(light)) using SizeTransform(clip = false)
                }, label = "digit") { Text("$it", color = color, fontSize = size, fontWeight = weight) }
            }
        }
    }
}

/** The Expressive loading sign: a shape that keeps turning into the next one. */
@Composable
fun Waiting(modifier: Modifier = Modifier, size: Dp = 64.dp) = LoadingIndicator(modifier.size(size), color = Glow)

/** While a video is being opened: a strip of film that is pulled on picture by picture, as in a projector. */
@Composable
fun FilmLoader(modifier: Modifier = Modifier, width: Dp = 104.dp) {
    val run = androidx.compose.animation.core.rememberInfiniteTransition(label = "film")
    val t = run.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.keyframes {
        durationMillis = 900
        0f at 0 using androidx.compose.animation.core.CubicBezierEasing(0.35f, 0f, 0.1f, 1f)
        1f at 560 // the picture stands still for a moment before the next one comes
        1f at 900
    }), label = "pull")
    val tint = Glow; val ink = OnGlow
    androidx.compose.foundation.Canvas(modifier.size(width, width * 0.66f)) {
        val w = size.width; val h = size.height
        val shape = androidx.compose.ui.graphics.Path().apply { addRoundRect(RoundRect(size.toRect(), CornerRadius(h * 0.22f))) }
        drawContext.canvas.save(); drawContext.canvas.clipPath(shape)
        drawRect(Color(0xCC121212))
        val shift = -t.value * w
        val hole = Size(w * 0.085f, h * 0.085f); val step = w / 6
        for (i in 0..12) { val x = shift + i * step + (step - hole.width) / 2
            for (y in listOf(h * 0.07f, h * 0.845f)) drawRoundRect(Color(0x8CFFFFFF), androidx.compose.ui.geometry.Offset(x, y), hole, CornerRadius(hole.height * 0.35f)) }
        for (i in 0..1) {
            val x = shift + i * w; val pic = Size(w * 0.86f, h * 0.56f); val left = x + (w - pic.width) / 2; val top = (h - pic.height) / 2
            drawRoundRect(tint, androidx.compose.ui.geometry.Offset(left, top), pic, CornerRadius(h * 0.1f)) // the full accent, like the Resume button: a dimmed accent looked brown
            val s = h * 0.15f; val cx = x + w / 2 - s * 0.12f; val cy = h / 2
            val play = androidx.compose.ui.graphics.Path().apply { moveTo(cx - s * 0.7f, cy - s); lineTo(cx + s, cy); lineTo(cx - s * 0.7f, cy + s); close() }
            drawPath(play, ink); drawPath(play, ink, style = androidx.compose.ui.graphics.drawscope.Stroke(s * 0.45f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
        drawContext.canvas.restore()
    }
}

/** A value that fills up from zero the first time it is seen. */
@Composable
fun filled(target: Float): Float {
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val v by animateFloatAsState(if (shown) target else 0f, Motion.slow(), label = "fill")
    return v.coerceIn(0f, 1f)
}
