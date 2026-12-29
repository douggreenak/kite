package kite.app

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kite.core.*
import kotlin.math.max

internal val Shade = Color(0x99101820)
private val Panel = Color(0xF20F1720)
private val Dim = Color(0xFFB5C4D0)

/** One of the small line drawings that both phones share. */
@Composable fun Glyph(lines: List<List<Vec2>>, m: Modifier = Modifier.size(26.dp), c: Color = Color.White) = Canvas(m) {
    val k = size.minDimension / 24; for (l in lines) drawPath(Path().apply { l.forEachIndexed { i, p -> if (i == 0) moveTo((p.e * k).toFloat(), (p.n * k).toFloat()) else lineTo((p.e * k).toFloat(), (p.n * k).toFloat()) } }, c, style = Stroke(1.6f * k, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The camera modes, down the right side as in DJI Fly. The picture stays in view beside it. */
@Composable fun BoxScope.ModePicker(s: KiteSession, close: () -> Unit) {
    Model.frame
    val c = s.capture; val t = s.telemetry; var error by remember(c) { mutableStateOf<String?>(null) }; var turn by remember { mutableIntStateOf(0) }.also { it.value }
    val plan = s.setUp(Fmt::height); val no = if (plan == null) null else if (!t.flying) "Take off first." else plan.problem; val me = MaterialTheme.colorScheme
    fun change(f: () -> Unit) { f(); error = null; turn++ }
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = close))
    Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight().background(Panel).clickable(remember { MutableInteractionSource() }, null) {}.displayCutoutPadding().navigationBarsPadding()) {
        Column(Modifier.width(330.dp).fillMaxHeight().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(c.group.title, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); IconButton(close) { Icon(Icons.Default.Close, "Close", tint = Color.White) } }
            Column(Modifier.weight(1f).verticalScroll(remember(c.group) { ScrollState(0) }), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (c) {
                    Capture.PHOTO, Capture.BRACKET, Capture.TIMED -> {
                        Tiles(CaptureGroup.PHOTO.modes, c, { it.title }, Glyphs::of) { change { s.choose(it) } }; Say(c.note + ".")
                        if (c == Capture.TIMED) Option(s, Setting.INTERVAL, "A photo every") else Values("Timer", listOf(0, 3, 5, 10), s.delay, { if (it == 0) "Off" else "$it s" }) { change { s.delay = it } }
                        Option(s, Setting.PHOTO_FORMAT); Option(s, Setting.PHOTO_SHAPE)
                    }
                    Capture.VIDEO -> { Say(c.note + "."); Option(s, Setting.VIDEO_SIZE) }
                    Capture.QUICKSHOT -> { Tiles(QuickShot.entries, s.quick, { it.title }, Glyphs::of) { change { s.quick = it } }; Say(s.quick.note + ".")
                        if (s.quick != QuickShot.CIRCLE) Values("Distance", listOf(20.0, 40.0, 60.0, 80.0), s.shotSize, Fmt::height) { change { s.shotSize = it } } }
                    Capture.HYPERLAPSE -> { Tiles(Hyperlapse.entries, s.hyper, { it.title }, Glyphs::of) { change { s.hyper = it } }; Say(s.hyper.note + ".")
                        Values("Length of the video", Hyperlapse.lengths, s.lapseSeconds, { "$it s" }) { change { s.lapseSeconds = it } }
                        if (s.hyper == Hyperlapse.FORWARD || s.hyper == Hyperlapse.RISE) Values("Distance", listOf(10.0, 20.0, 40.0, 80.0), s.driftSize, Fmt::height) { change { s.driftSize = it } } }
                    Capture.PANORAMA -> { Tiles(Panorama.entries, s.pano, { it.title }, Glyphs::of) { change { s.pano = it } }; Say("After you land, open Album to join them into one picture.") }
                }
                if (no == null && (c == Capture.QUICKSHOT && s.quick != QuickShot.ROCKET || c == Capture.HYPERLAPSE && s.hyper == Hyperlapse.CIRCLE)) plan?.subject?.let { p -> Say("Your subject is the spot in the middle of the picture, ${Fmt.far(distance(p, t.position ?: p))} away.") }
                if (plan != null) Say("Press Fn, move a stick or tap STOP to stop at once.")
            }
            // Outside the scrolling part, so the warning and the button are always in view.
            if (plan != null) { Text(error ?: no ?: "${plan.space} The drone cannot see obstacles.", Modifier.padding(top = 6.dp), color = if (error != null) me.error else if (no != null) me.secondary else Color.White, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)
                Button({ error = s.startShot(plan); if (error == null) close() }, Modifier.fillMaxWidth().padding(top = 6.dp), enabled = no == null && !s.missionActive) { Text("Start ${plan.title.lowercase()}") } }
        }
        Column(Modifier.width(92.dp).fillMaxHeight().background(Color(0x33000000)).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
            CaptureGroup.entries.forEach { g -> val on = g == c.group; val ink = if (on) me.primary else Color.White
                Column(Modifier.fillMaxWidth().heightIn(min = 62.dp).selectable(on) { if (!on) change { s.choose(g.modes.first()) } }.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { Glyph(Glyphs.of(g), c = ink); Text(g.title, color = ink, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else null) } }
        }
    }
}
private fun Modifier.selectable(on: Boolean, go: () -> Unit) = clickable(role = Role.Button, onClick = go).semantics { selected = on }

@Composable private fun Say(s: String) = Text(s, color = Dim, fontSize = 13.sp, lineHeight = 17.sp)

@Composable private fun <T> Tiles(all: List<T>, now: T, name: (T) -> String, art: (T) -> List<List<Vec2>>, pick: (T) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    all.forEach { x -> val on = x == now; val ink = if (on) Color.Black else Color.White
        Column(Modifier.size(94.dp, 62.dp).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primary else Color(0xFF243442)).selectable(on) { pick(x) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { Glyph(art(x), c = ink); Text(name(x), color = ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1) } }
}

@Composable private fun Option(s: KiteSession, k: Setting, name: String = k.title) { s.link.options[k]?.takeIf { it.choices.isNotEmpty() }?.let { v -> Values(name, v.choices.map { it.id }, v.value, { id -> v.choices.first { it.id == id }.title }) { s.change(k, it) } } }

/** A name with all its values under it in one line that slides, already showing the one in use. */
@Composable private fun <T> Values(name: String, all: List<T>, now: T, say: (T) -> String, pick: (T) -> Unit) = Column { Text(name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold); Strip(all, now, say, pick = pick) }

@Composable private fun <T> Strip(all: List<T>, now: T, say: (T) -> String, m: Modifier = Modifier, pick: (T) -> Unit) {
    val at = all.indexOf(now); val list = rememberLazyListState(max(0, at - 1)); LaunchedEffect(at) { if (at >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == at }) list.animateScrollToItem(max(0, at - 1)) }
    LazyRow(m, list, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { items(all) { x -> FilterChip(x == now, { pick(x) }, { Text(say(x)) }, colors = FilterChipDefaults.filterChipColors(labelColor = Color.White, selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = Color.Black)) } }
}

private val SHORT = mapOf(Setting.EXPOSURE_MODE to "Mode", Setting.EXPOSURE_VALUE to "EV", Setting.WHITE_BALANCE to "WB", Setting.VIDEO_SIZE to "Quality", Setting.PHOTO_FORMAT to "Format", Setting.PHOTO_SHAPE to "Shape")

/** Bottom right: every camera setting, as in DJI Fly. Tapping one shows its values above the bar, with the picture still in view to judge them by. */
@Composable internal fun CameraBar(s: KiteSession, filming: Boolean, busy: Boolean, recording: Boolean, m: Modifier) {
    val pro = Model.pro; val o = live { s.link.options }; var open by remember { mutableStateOf<Setting?>(null) }; val manual = o[Setting.EXPOSURE_MODE]?.value == "MANUAL"
    val shown = (if (pro) listOf(Setting.EXPOSURE_MODE) + (if (manual) listOf(Setting.ISO, Setting.SHUTTER) else listOf(Setting.EXPOSURE_VALUE)) + Setting.WHITE_BALANCE else listOf(Setting.EXPOSURE_VALUE)) + if (filming) listOf(Setting.VIDEO_SIZE) else if (pro) listOf(Setting.PHOTO_FORMAT, Setting.PHOTO_SHAPE) else listOf(Setting.PHOTO_FORMAT)
    // Brightness can be changed while filming. The rest cannot.
    fun can(k: Setting) = !busy && (!recording || k == Setting.EXPOSURE_VALUE || manual && (k == Setting.ISO || k == Setting.SHUTTER))
    Column(m, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val pick = open?.takeIf { it in shown && can(it) }; val (left, ready) = live { val t = s.telemetry; (if (!t.cardReady) "No card" else if (!filming) "${t.photosLeft} left" else if (t.videoLeft > 0) "${Fmt.time(t.videoLeft.toDouble())} left" else "") to t.cardReady }
        val room = @Composable { m: Modifier -> if (left.isNotEmpty()) Text(left, m.padding(horizontal = 6.dp), color = if (ready) Color.White else MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        if (pro && pick == null) room(Modifier.background(Shade, RoundedCornerShape(6.dp)))
        pick?.let { k -> o[k]?.let { v -> Row(Modifier.widthIn(max = 460.dp).background(Panel, RoundedCornerShape(10.dp)).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(k.title, Modifier.padding(end = 10.dp), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold); key(k) { Strip(v.choices.map { it.id }, v.value, { id -> v.choices.first { it.id == id }.title }, Modifier.weight(1f, false)) { s.change(k, it) } }
            IconButton({ open = null }) { Icon(Icons.Default.Close, "Close ${k.title}", tint = Color.White) } } } }
        Row(Modifier.background(Shade, RoundedCornerShape(8.dp)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f, false).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (!manual) { val on = live { s.exposureLocked }; Cell("AE", if (on) "Locked" else "Lock", !busy, on, if (on) "Unlock brightness" else "Lock brightness") { s.lockExposure(!on) } }
            shown.forEach { k -> o[k]?.let { v -> Cell(SHORT[k] ?: k.title, v.title, can(k), open == k, "${k.title}, ${v.title}") { open = if (open == k) null else k } } }
            }
            if (!pro) room(Modifier)
            TextButton({ open = null; Model.usePro(!pro) }, Modifier.semantics { contentDescription = if (pro) "PRO, change to automatic" else "AUTO, change to professional" }) { Text(if (pro) "PRO" else "AUTO", fontWeight = FontWeight.Black) }
        }
    }
}
@Composable private fun Cell(n: String, v: String, on: Boolean, lit: Boolean, about: String, go: () -> Unit) = TextButton(go, Modifier.semantics { contentDescription = about }, enabled = on, contentPadding = PaddingValues(horizontal = 5.dp)) { Column(Modifier.alpha(on), horizontalAlignment = Alignment.CenterHorizontally) { Text(n, fontSize = 10.sp, lineHeight = 12.sp, color = Dim); Text(v, color = if (lit) MaterialTheme.colorScheme.secondary else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) } }
private fun Modifier.alpha(on: Boolean) = if (on) this else graphicsLayer { alpha = .45f }
