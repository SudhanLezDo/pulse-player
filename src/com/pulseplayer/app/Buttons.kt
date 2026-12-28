package com.pulseplayer.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Buttons of the phone player that can be placed freely. */
enum class Control(val label: String, val icon: Int) {
    QUEUE("Episodes", R.drawable.ic_view_list), SUBTITLES("Subtitles", R.drawable.ic_subtitles), SOUND("Sound", R.drawable.ic_audiotrack),
    SUB_STYLE("Subtitle style", R.drawable.ic_format_size), LOCK("Lock", R.drawable.ic_lock_open), ROTATE("Rotate", R.drawable.ic_screen_rotation), WINDOW("Mini player", R.drawable.ic_picture_in_picture_alt),
    SIZE("Picture size", R.drawable.ic_aspect_ratio), SPEED("Speed", R.drawable.ic_speed), SLEEP("Sleep timer", R.drawable.ic_bedtime), RESTART("Start over", R.drawable.ic_replay), INFO("Media details", R.drawable.ic_info), BALANCE("Sound balance", R.drawable.ic_balance),
    // The time of day: placed like a button (the user wanted it here, not as a setting); it is never in the menu
    CLOCK("Clock", R.drawable.ic_schedule),
    STATS("Statistics", R.drawable.ic_insights) // how often and how long this video was watched
}
/** TITLE: right after the title (the user wanted buttons there too); TOP: at the right before the ⋮. */
// The top row takes more than fit on a narrow screen: the player shows what fits and moves the rest into ⋮
enum class Zone(val most: Int) { TOP(6), LEFT(3), RIGHT(3), MENU(99), TITLE(3) }

/** Where each button is. Saved as "TOP:QUEUE,SOUND;LEFT:…"; buttons that are not mentioned are in the menu. */
object Layout {
    private const val NORMAL = "TOP:QUEUE,SUBTITLES,SOUND;LEFT:LOCK,ROTATE;RIGHT:WINDOW,SIZE"

    fun all(): Map<Zone, List<Control>> {
        val placed = Prefs.buttons.ifEmpty { NORMAL }.split(";").mapNotNull { part ->
            val zone = Zone.entries.firstOrNull { it.name == part.substringBefore(":") } ?: return@mapNotNull null
            zone to part.substringAfter(":").split(",").mapNotNull { n -> Control.entries.firstOrNull { it.name == n } }
        }.toMap()
        val used = placed.filterKeys { it != Zone.MENU }.values.flatten().toSet()
        val menu = placed[Zone.MENU].orEmpty().filter { it !in used }
        // Watch statistics off: no Statistics button anywhere, not even in the editor
        return Zone.entries.associateWith { z -> (if (z == Zone.MENU) menu + Control.entries.filter { it !in used && it !in menu } else placed[z].orEmpty().distinct()).filter { it != Control.STATS || Prefs.statsOn } }
    }
    fun of(zone: Zone) = all().getValue(zone)

    /** @return false when the place is full. */
    fun move(c: Control, to: Zone, at: Int): Boolean {
        val now = all()
        if (c !in now.getValue(to) && now.getValue(to).size >= to.most) return false
        val next = now.mapValues { (z, list) ->
            val rest = list - c
            if (z == to) rest.toMutableList().apply { add(at.coerceIn(0, rest.size), c) } else rest
        }
        Prefs.buttons = next.entries.joinToString(";") { (z, l) -> z.name + ":" + l.joinToString(",") { it.name } }
        return true
    }
    fun reset() { Prefs.buttons = "" }
}

/** A small model of the player. Buttons are dragged between the corners and the menu; the cross takes one out of the player, a tap in the menu puts one in. */
@Composable
fun ButtonEditor(modifier: Modifier = Modifier) {
    val touch = LocalHapticFeedback.current
    val zones = remember { mutableStateMapOf<Zone, Rect>() }
    val places = remember { HashMap<Control, Rect>() }
    var held by remember { mutableStateOf<Control?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var full by remember { mutableStateOf(false) }
    val now = Layout.all()

    // The place under the finger, and the position in its row
    fun target(): Pair<Zone, Int>? {
        val c = held ?: return null
        val zone = zones.minByOrNull { (_, r) ->
            val dx = maxOf(r.left - finger.x, 0f, finger.x - r.right); val dy = maxOf(r.top - finger.y, 0f, finger.y - r.bottom); dx * dx + dy * dy
        }?.key ?: return null
        val others = now.getValue(zone).filter { it != c }
        val at = others.count { o -> places[o]?.let { r -> if (finger.y > r.bottom) true else finger.y >= r.top && finger.x > r.center.x } ?: false }
        return zone to at
    }

    @Composable
    fun Piece(c: Control, inMenu: Boolean) {
        val size by animateFloatAsState(if (held == c) 0.8f else 1f, Motion.quick(), label = "piece")
        Box(Modifier.graphicsLayer { scaleX = size; scaleY = size }.alpha(if (held == c) 0.25f else 1f)) {
            Row(
                Modifier.onGloballyPositioned { places[c] = it.boundsInRoot() }.clip(CircleShape).background(Color(0x33FFFFFF))
                    .pointerInput(c, inMenu) {
                        // A tap adds a button from the menu. In the player a tap does nothing; only the cross takes a button away.
                        if (inMenu) detectTapGestures { full = listOf(Zone.RIGHT, Zone.LEFT, Zone.TOP).none { z -> Layout.move(c, z, 99) }; touch.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    }
                    .pointerInput(c) {
                        detectDragGestures(
                            onDragStart = { o -> held = c; full = false; finger = (places[c]?.topLeft ?: Offset.Zero) + o; touch.performHapticFeedback(HapticFeedbackType.LongPress) },
                            onDragEnd = { target()?.let { (z, at) -> full = !Layout.move(c, z, at) }; held = null; touch.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                            onDragCancel = { held = null }
                        ) { change, by -> change.consume(); finger += by }
                    }.padding(horizontal = if (inMenu) 14.dp else 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(painterResource(c.icon), c.label, Modifier.size(20.dp), tint = Color.White)
                if (inMenu) {
                    Text(c.label, Modifier.padding(start = 8.dp), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Icon(painterResource(R.drawable.ic_close), null, Modifier.padding(start = 8.dp).size(16.dp).graphicsLayer { rotationZ = 45f }, tint = Glow)
                }
            }
            // The touch area is larger than the mark, but leaves most of the button free for dragging
            if (!inMenu && held != c) Box(
                Modifier.align(Alignment.TopEnd).offset(9.dp, (-9).dp).size(28.dp).pointerInput(c) {
                    detectTapGestures { full = false; Layout.move(c, Zone.MENU, 0); touch.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                }, contentAlignment = Alignment.Center
            ) { Icon(painterResource(R.drawable.ic_close), "Remove " + c.label, Modifier.pop().size(18.dp).clip(CircleShape).background(Color.White).padding(3.dp), tint = Color.Black) }
        }
    }
    val goal = target()?.first
    fun Modifier.zone(z: Zone) = onGloballyPositioned { zones[z] = it.boundsInRoot() }
        .background(if (goal == z) Glow.copy(alpha = 0.25f) else Color.Transparent, RoundedCornerShape(24.dp))
        .border(1.dp, if (goal == z) Glow else if (held != null) Color(0x40FFFFFF) else Color.Transparent, RoundedCornerShape(24.dp)).padding(4.dp)

    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        Column {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color(0xFF20262B)).padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Icon(painterResource(R.drawable.ic_arrow_back), null, Modifier.padding(top = 14.dp).size(20.dp), tint = Color(0x80FFFFFF))
                    Text("Title", Modifier.padding(start = 10.dp, end = 6.dp, top = 12.dp), color = Color(0x80FFFFFF), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    FlowRow(Modifier.weight(1f, fill = false).zone(Zone.TITLE).widthIn(min = 48.dp).heightIn(min = 40.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(12.dp)) { now.getValue(Zone.TITLE).forEach { key(it) { Piece(it, false) } } }
                    Spacer(Modifier.width(8.dp))
                    FlowRow(Modifier.weight(1.6f).zone(Zone.TOP).heightIn(min = 40.dp), Arrangement.spacedBy(12.dp, Alignment.End), Arrangement.spacedBy(12.dp)) { now.getValue(Zone.TOP).forEach { key(it) { Piece(it, false) } } }
                    Icon(painterResource(R.drawable.ic_more_vert), null, Modifier.padding(start = 6.dp, top = 14.dp).size(20.dp), tint = Color(0x80FFFFFF))
                }
                Icon(painterResource(R.drawable.ic_play_arrow), null, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 26.dp).size(40.dp), tint = Color(0x80FFFFFF))
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Row(Modifier.zone(Zone.LEFT).widthIn(min = 56.dp).heightIn(min = 40.dp), Arrangement.spacedBy(10.dp)) { now.getValue(Zone.LEFT).forEach { key(it) { Piece(it, false) } } }
                    Row(Modifier.zone(Zone.RIGHT).widthIn(min = 56.dp).heightIn(min = 40.dp), Arrangement.spacedBy(10.dp, Alignment.End)) { now.getValue(Zone.RIGHT).forEach { key(it) { Piece(it, false) } } }
                }
                Box(Modifier.padding(top = 10.dp, bottom = 4.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(Color(0x40FFFFFF))) { Box(Modifier.fillMaxWidth(0.35f).fillMaxHeight().background(Glow)) }
            }
            Text(if (full) "That place is full. Move a button away first." else "In the ⋮ menu", Modifier.padding(6.dp, 18.dp, 6.dp, 8.dp), color = if (full) AccentText else Quiet, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            FlowRow(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(0xFF20262B)).zone(Zone.MENU).padding(8.dp).heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                now.getValue(Zone.MENU).forEach { key(it) { Piece(it, true) } }
            }
        }
        held?.let { c ->
            Box(Modifier.offset { IntOffset((finger.x - origin.x).roundToInt() - 28.dp.roundToPx(), (finger.y - origin.y).roundToInt() - 62.dp.roundToPx()) }.pop(from = 0.7f).size(56.dp).clip(CircleShape).background(Glow), contentAlignment = Alignment.Center) {
                Icon(painterResource(c.icon), null, Modifier.size(26.dp), tint = OnGlow)
            }
        }
    }
}
