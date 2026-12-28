package com.pulseplayer.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** "Skip intro", in the accent colour. Held on the phone: the intro really ends here (kept for the season). */
@Composable
fun SkipIntro(p: PlayerActivity, tv: Boolean = false) =
    Row(Modifier.press(CircleShape, "Skip intro", onHold = if (tv) null else ({ p.introEndsHere() })) { p.skipIntro() }.background(Fill)
        .padding(horizontal = if (tv) 26.dp else 20.dp, vertical = if (tv) 14.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Skip intro", color = OnFill, fontSize = if (tv) 18.sp else 15.sp, fontWeight = FontWeight.Bold)
        Icon(painterResource(R.drawable.ic_skip_next), null, Modifier.padding(start = 6.dp).size(if (tv) 24.dp else 20.dp), tint = OnFill)
    }

/**
 * The next episode, from the end credits on: its picture, its name, and "Play in 10" filling up while it counts down
 * (playing time, so a pause holds it). Without automatic next episodes it waits for a tap. The cross stays on this one.
 */
@Composable
fun NextCard(p: PlayerActivity, tv: Boolean = false) {
    val next = p.nextEpisode ?: return
    val n = remember(next) { VideoName.parse(File(next).nameWithoutExtension) }
    val film = rememberFilm(n.title, n.year, true)
    val episodeName = film?.episodes?.get("${n.season ?: 1}:${n.episode}")
    val auto = Prefs.autoNext
    val gone = ((p.position - p.nextAt) / 10_000f).coerceIn(0f, 1f)
    val fill by animateFloatAsState(if (auto) gone else 0f, tween(300, easing = LinearEasing), label = "countdown")
    val left = ((p.nextAt + 10_000 - p.position + 999) / 1000).coerceIn(0, 10)
    val big = if (tv) 1.25f else 1f
    Row(Modifier.width(320.dp * big).pane(RoundedCornerShape(22.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(104.dp * big, 58.dp * big).clip(RoundedCornerShape(14.dp)).press(RoundedCornerShape(14.dp), "Play the next episode") { p.playNext() }) {
            Thumb(next, Modifier.fillMaxSize())
            Icon(painterResource(R.drawable.ic_play_arrow), null, Modifier.align(Alignment.Center).size(26.dp * big), tint = Color.White)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text("Next episode", color = Color(0xB3FFFFFF), fontSize = 12.sp * big)
            Text(listOfNotNull(episodeText(n), episodeName).joinToString("  ·  "), color = Color.White, fontSize = 15.sp * big, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                val h: Dp = 34.dp * big
                Box(Modifier.height(h).weight(1f).press(CircleShape, "Play the next episode") { p.playNext() }.background(Color(0x33FFFFFF))
                    .drawBehind { drawRect(Color(0x59FFFFFF), size = Size(size.width * fill, size.height)) }, contentAlignment = Alignment.Center) {
                    Text(if (tv) "OK  ·  Play" + (if (auto && left > 0) " in $left" else "") else if (auto && left > 0) "Play in $left" else "Play now", color = Color.White, fontSize = 14.sp * big, fontWeight = FontWeight.SemiBold)
                }
                if (!tv) Box(Modifier.padding(start = 8.dp).size(h).press(CircleShape, "Cancel") { p.cancelNext() }.background(Color(0x33FFFFFF)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_close), null, Modifier.size(18.dp), tint = Color.White)
                }
            }
        }
    }
}
