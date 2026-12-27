package com.pulseplayer.app

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Liquid glass, for the bottom bar when Settings > Liquid glass is on (the user liked Telegram's). Written here for Android:
 * the page behind is drawn into the glass, a little blurred and more colourful, and near the rounded edge it is bent inwards,
 * the way a slab of glass with a curved rim shows what lies further inside. The chosen tab sits in a clear lens that is a
 * little taller than the bar and magnifies what is under it. Android 13 and newer bend the light (a runtime shader);
 * Android 12 gets the frosted part only; older versions a plain tint. Everything else (rim, lens, movement) is the same.
 */

/** Bends what is behind towards the inside near the rounded edge of a capsule of [size], with a hint of colour fringe. */
private const val BEND = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float band;
uniform float amount;

float edge(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 xy) {
    float2 c = size * 0.5;
    float2 p = xy - c;
    float d = edge(p, c, radius);
    float e = 1.0;
    float2 g = float2(edge(p + float2(e, 0.0), c, radius) - edge(p - float2(e, 0.0), c, radius),
                      edge(p + float2(0.0, e), c, radius) - edge(p - float2(0.0, e), c, radius));
    float2 n = g / max(length(g), 0.0001);
    float t = clamp(1.0 + d / band, 0.0, 1.0);
    float k = t * t * t;
    float2 s = xy - n * amount * k;
    float fringe = 1.2 * k;
    half4 base = content.eval(s);
    half r = content.eval(s - n * fringe).r;
    half b = content.eval(s + n * fringe).b;
    return half4(r, base.g, b, 1.0);
}
"""

private class Glass(private val bend: Boolean) {
    private var made: androidx.compose.ui.graphics.RenderEffect? = null
    private var madeFor = IntSize.Zero
    /** [blur] in px; [band] and [amount] in px: how far in from the edge the light bends, and how much. */
    fun effect(size: IntSize, radius: Float, blur: Float, band: Float, amount: Float, saturation: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (Build.VERSION.SDK_INT < 31) return null
        if (made != null && madeFor == size) return made
        val colour = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(saturation) }))
        val soft = if (blur > 0f) RenderEffect.createChainEffect(colour, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)) else colour
        val all = if (bend && Build.VERSION.SDK_INT >= 33) {
            val s = RuntimeShader(BEND)
            s.setFloatUniform("size", size.width.toFloat(), size.height.toFloat())
            s.setFloatUniform("radius", radius)
            s.setFloatUniform("band", band)
            s.setFloatUniform("amount", amount)
            RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(s, "content"), soft)
        } else soft
        madeFor = size
        return all.asComposeRenderEffect().also { made = it }
    }
}

/** Draws [page] (recorded behind the whole screen) into this capsule at [at], magnified [zoom] times about its centre. */
private fun DrawScope.glass(page: GraphicsLayer, layer: GraphicsLayer, back: Color, at: Offset, zoom: Float, effect: androidx.compose.ui.graphics.RenderEffect?): Boolean {
    if (Build.VERSION.SDK_INT < 31) return false
    val w = size.width.roundToInt().coerceAtLeast(1); val h = size.height.roundToInt().coerceAtLeast(1)
    layer.renderEffect = effect
    layer.record(size = IntSize(w, h)) {
        drawRect(back)
        translate(w / 2f, h / 2f) { scale(zoom, Offset.Zero) { translate(-(at.x + w / 2f), -(at.y + h / 2f)) { drawLayer(page) } } }
    }
    drawLayer(layer)
    return true
}

/** The light on a glass edge: bright along the top, faint along the bottom, as if lit from above. */
private fun DrawScope.rim(width: Float, strong: Float, dark: Boolean) {
    val r = CornerRadius(size.height / 2, size.height / 2)
    // On light pages a white rim alone vanishes: a faint dark outline outside it keeps the glass visible (as Telegram's does)
    if (!dark) drawRoundRect(Color.Black.copy(alpha = 0.10f), Offset.Zero, size, r, style = Stroke(0.8f * density))
    val top = Color.White.copy(alpha = strong)
    val low = Color.White.copy(alpha = strong * if (dark) 0.25f else 0.45f)
    drawRoundRect(Brush.verticalGradient(listOf(top, low, top.copy(alpha = strong * 0.5f))), Offset(width / 2, width / 2), Size(size.width - width, size.height - width), r, style = Stroke(width))
}

/**
 * The bottom bar in liquid glass. [count] tabs of equal width; [item] draws tab i (in the lens when [inLens]).
 * Tapping a tab or dragging the lens along the bar chooses; the lens glides over with a liquid stretch.
 */
@Composable
fun LiquidBar(page: GraphicsLayer, back: Color, count: Int, selected: Int, modifier: Modifier, onSelect: (Int) -> Unit, item: @Composable (Int, Boolean) -> Unit) {
    val dark = palette.dark
    val density = LocalDensity.current
    val barGlass = remember { Glass(bend = true) }
    val lensGlass = remember { Glass(bend = true) }
    val barLayer = rememberGraphicsLayer()
    val lensLayer = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    // The touch handler lives as long as the bar: it must always see the tab chosen now, not the one chosen when it started
    // (a tap on the tab that was first chosen moved the lens but never changed the page)
    val chosenNow by androidx.compose.runtime.rememberUpdatedState(selected)
    val choose by androidx.compose.runtime.rememberUpdatedState(onSelect)
    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterStart) {
        // The lens sits inside the bar with the same margin all round (the user found a lens bigger than the bar poorly done)
        val barH = maxHeight
        val inset = 4.dp
        val slot = maxWidth / count
        val lensW = slot - inset * 2
        val lensH = barH - inset * 2
        val slotPx = with(density) { slot.toPx() }
        // Where the lens is, in tabs (0 = first); follows a drag, then springs to the nearest tab
        val pos = remember { Animatable(selected.toFloat()) }
        var held by remember { mutableStateOf(false) }
        var lastPos by remember { mutableFloatStateOf(selected.toFloat()) }
        var stretch by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(selected) { if (!held) pos.animateTo(selected.toFloat(), spring(dampingRatio = 0.72f, stiffness = 420f)) }
        // The liquid part: the faster the lens moves, the wider and flatter it gets
        LaunchedEffect(Unit) {
            while (true) {
                androidx.compose.runtime.withFrameNanos { }
                val v = abs(pos.value - lastPos); lastPos = pos.value
                stretch += ((v * 3.2f).coerceAtMost(0.28f) - stretch) * 0.35f
            }
        }
        val grow by animateFloatAsState(if (held) 1.04f else 1f, Motion.quick(), label = "lens")
        // The bar itself
        Box(
            Modifier.fillMaxSize().onGloballyPositioned { at = it.positionInRoot() }
                .graphicsLayer { shadowElevation = 10.dp.toPx(); shape = CircleShape; clip = true; ambientShadowColor = Color.Black.copy(alpha = if (dark) 0.3f else 0.12f); spotShadowColor = Color.Black.copy(alpha = if (dark) 0.3f else 0.14f) }
                .drawBehind {
                    val px = IntSize(size.width.roundToInt(), size.height.roundToInt())
                    val e = barGlass.effect(px, size.height / 2, 7.dp.toPx(), 16.dp.toPx(), 9.dp.toPx(), 1.6f)
                    val painted = glass(page, barLayer, back, at, 1f, e)
                    drawRect(if (!painted) (if (dark) Color(0xEE1C1C1C) else Color(0xF2F4F4F4)) else if (dark) Color.Black.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.34f))
                    rim(1.dp.toPx(), if (dark) 0.42f else 0.85f, dark)
                }
                .pointerInput(count) {
                    // Tap a tab, or take the lens and drag it along the bar
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val from = (down.position.x / slotPx - 0.5f).coerceIn(0f, count - 1f)
                        var moved = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            if (!moved && abs(c.position.x - down.position.x) > viewConfiguration.touchSlop) { moved = true; held = true }
                            if (moved) { c.consume(); val to = (c.position.x / slotPx - 0.5f).coerceIn(0f, count - 1f); scope.launch { pos.snapTo(to) } }
                        }
                        val end = if (moved) pos.value.roundToInt() else from.roundToInt()
                        held = false
                        scope.launch { pos.animateTo(end.toFloat(), spring(dampingRatio = 0.72f, stiffness = 420f)) }
                        if (end != chosenNow) choose(end)
                    }
                }
        ) {
            Row(Modifier.fillMaxSize()) { repeat(count) { i -> Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { item(i, false) } } }
        }
        // The lens over the chosen tab: clear glass that magnifies, with the tab in the accent colour
        // Never past the ends of the bar
        val x = (with(density) { (slotPx * pos.value).toDp() } + inset).coerceIn(inset, maxWidth - lensW - inset)
        Box(
            Modifier.offset { IntOffset(x.roundToPx(), inset.roundToPx()) }.size(lensW, lensH)
                // Stretches while it moves but stays the bar's height; held, it swells only a little
                .graphicsLayer { scaleX = (1f + stretch * 0.6f) * grow; scaleY = (1f - stretch * 0.25f) * grow; shadowElevation = 3.dp.toPx(); shape = CircleShape; clip = true; ambientShadowColor = Color.Black.copy(alpha = 0.18f); spotShadowColor = Color.Black.copy(alpha = 0.2f) }
                .drawWithContent {
                    val lensAt = Offset(at.x + x.toPx(), at.y + inset.toPx())
                    val px = IntSize(size.width.roundToInt(), size.height.roundToInt())
                    val e = lensGlass.effect(px, size.height / 2, 3.dp.toPx(), 16.dp.toPx(), 10.dp.toPx(), 1.2f) // lightly frosted, so what is behind never drowns the label
                    val painted = glass(page, lensLayer, back, lensAt, 1.08f, e)
                    drawRect(if (!painted) (if (dark) Color(0xFF2A2A2A) else Color.White) else if (dark) Color(0xFF1E1E1E).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.6f))
                    drawContent()
                    rim(1.2.dp.toPx(), if (dark) 0.6f else 0.95f, dark)
                },
            contentAlignment = Alignment.Center
        ) {
            // Between two tabs the lens shows both, each as strong as the lens is near it, so nothing swaps at once
            val p = pos.value.coerceIn(0f, count - 1f); val a = p.toInt(); val b = (a + 1).coerceAtMost(count - 1); val f = p - a
            if (b != a && f > 0.01f) Box(Modifier.graphicsLayer { alpha = f }, contentAlignment = Alignment.Center) { item(b, true) }
            Box(Modifier.graphicsLayer { alpha = 1f - if (b != a) f else 0f }, contentAlignment = Alignment.Center) { item(a, true) }
        }
    }
}

/** The glass bar is as tall as the Material 3 Expressive one; the lens stays inside it. */
val LIQUID_BAR_HEIGHT: Dp = 64.dp
