package kite.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

/** A model or splat to show in its own window. */
sealed interface Sight { val name: String
    data class Model(override val name: String, val file: File) : Sight
    data class Splat(override val name: String, val result: SplatResult) : Sight
}

/** Where the photos were taken from, which is where a splat looks best. */
private class Stand(val at: V3, val ahead: V3)
private class Start(val scene: Scene, val eye: Eye, val stands: List<Stand>, val mode: Mode?, val reach: Double, val mid: V3)

private fun open(s: Sight, part: (Double) -> Unit): Start = when (s) {
    is Sight.Model -> Mesh.read(s.file).let { m -> Start(m, over(m), emptyList(), null, m.span, m.middle) }
    is Sight.Splat -> { val j = Json.parseToJsonElement(s.result.view.readText()).jsonObject; fun v(a: JsonElement) = a.jsonArray.map { it.jsonPrimitive.double }.let { V3(it[0], it[1], it[2]) }
        val x = Splats.read(s.result.file, part); val mid = v(j["middle"]!!); val reach = j["reach"]!!.jsonPrimitive.double.takeIf { it > 0 } ?: 1.0; val up = v(j["up"]!!).unit; val dji = j["mode"]?.jsonPrimitive?.content == "DJI"; val l = j["cameras"]!!.jsonArray.map { it.jsonObject }.map { Stand(v(it["at"]!!), v(it["ahead"]!!).unit) }
        // Looking wider than the photos did shows ragged edges.
        val fov = Math.toRadians(if (dji) 50.0 else ((j["fov"]?.jsonPrimitive?.double ?: 55.0) * .9).coerceIn(25.0, 65.0))
        val eye = if (dji || l.isEmpty()) Eye.from(mid + V3(0.0, -reach * 1.5, reach * 1.3), mid, fov, up) else stood(l[l.size / 2], mid, reach, fov, up); Start(x, eye, l, if (dji) Mode.DJI else Mode.OTHER, reach, mid) }
}
internal fun over(m: Mesh) = Eye.from(m.middle + (if (m.tall) V3(0.0, -.9, .7) else V3(0.0, .7, .9)) * m.span, m.middle, Math.toRadians(50.0), m.up)
private fun stood(s: Stand, mid: V3, reach: Double, fov: Double, up: V3) = Eye.from(s.at, s.at + s.ahead * max(reach * .2, (mid - s.at) dot s.ahead), fov, up)

internal fun lengthOf(m: Double) = if (m < 1000) "%.2f m (%.1f ft)".format(m, m * 3.28084) else "%.3f km (%.2f mi)".format(m / 1000, m / 1609.344)
/** What measuring says about the points chosen on a model. */
internal fun measured(p: List<V3>, area: Boolean, tall: Boolean): String? = if (area) { if (p.size < 3) null else { val a = { v: V3 -> v.x }; val b = { v: V3 -> if (tall) v.y else v.z }; val s = abs(p.indices.sumOf { val q = p[(it + 1) % p.size]; a(p[it]) * b(q) - a(q) * b(p[it]) }) / 2; "Flat area: %.1f m² (%.0f sq ft, %.3f acres)".format(s, s * 10.7639, s / 4046.856) } }
    else if (p.size < 2) null else { val a = p[p.size - 2]; val b = p.last(); val rise = if (tall) b.z - a.z else b.y - a.y; "Total: ${lengthOf(p.zipWithNext { x, y -> (y - x).length }.sum())}\nLast part: ${lengthOf((b - a).length)}\nHeight change: ${if (rise >= 0) "up" else "down"} ${lengthOf(abs(rise))}" }

private enum class Tool(val title: String, val help: String) { LOOK("Look around", "Drag to turn, scroll to zoom, right-drag to move."), LINE("Measure distance", "Click points on the model to measure between them."), AREA("Measure area", "Click around the edge of an area.") }

@OptIn(ExperimentalComposeUiApi::class) @Composable
fun LookScreen(s: Sight) = MaterialTheme(darkColorScheme(primary = Color(0xFF5BC8FF), onPrimary = Color(0xFF00344D), secondary = Color(0xFFFFC857), background = Color(0xFF0F1720))) { Surface(Modifier.fillMaxSize(), color = Color(0xFF0F1720)) {
    var part by remember { mutableDoubleStateOf(0.0) }; var wrong by remember { mutableStateOf<String?>(null) }; var got by remember { mutableStateOf<Start?>(null) }
    LaunchedEffect(s) { withContext(Dispatchers.IO) { try { got = open(s) { part = it } } catch (e: OutOfMemoryError) { wrong = "This is too large for the memory Splatter may use. Close other models and try again." } catch (e: Exception) { wrong = "This could not be opened. ${e.message ?: ""}" } } }
    val g = got; if (g == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) { if (wrong == null) { CircularProgressIndicator(); Text(if (part > 0) "Loading… ${(part * 100).toInt()}%" else "Loading…") } else Text(wrong!!) } }; return@Surface }

    var eye by remember { mutableStateOf(g.eye) }; var size by remember { mutableStateOf(IntSize.Zero) }; var picture by remember { mutableStateOf<ImageBitmap?>(null) }; var tool by remember { mutableStateOf(Tool.LOOK) }; var points by remember { mutableStateOf(listOf<V3>()) }; var stand by remember { mutableIntStateOf(if (g.mode == Mode.OTHER) g.stands.size / 2 else -1) }
    val scope = rememberCoroutineScope(); val focus = remember { FocusRequester() }; val mesh = g.scene as? Mesh
    LaunchedEffect(Unit) { focus.requestFocus() }
    // A quick, coarser picture while moving, then the best one as soon as the view is still.
    LaunchedEffect(g) { var coarse = 2; var buffer = IntArray(0)
        fun draw(e: Eye, z: IntSize, k: Double, fine: Boolean) { val w = max(1, (z.width / k).toInt()); val h = max(1, (z.height / k).toInt()); if (buffer.size != w * h) buffer = IntArray(w * h); g.scene.draw(e, w, h, fine, buffer); picture = bitmap(buffer, w, h) }
        snapshotFlow { eye to size }.filter { it.second.width > 0 }.collectLatest { (e, z) -> withContext(Dispatchers.Default) { val t = System.nanoTime(); draw(e, z, coarse.toDouble(), false); val ms = (System.nanoTime() - t) / 1e6; if (ms > 60 && coarse < 5) coarse++ else if (ms < 18 && coarse > 1) coarse-- }
            delay(120); withContext(Dispatchers.Default) { draw(e, z, max(1.0, sqrt(z.width.toDouble() * z.height / 3_000_000)), true) } } }

    Box(Modifier.fillMaxSize().onSizeChanged { size = it }.focusRequester(focus).focusable().onKeyEvent { k -> if (k.type != KeyEventType.KeyDown) false else when (k.key) { Key.DirectionLeft -> { eye = eye.turned(-.1, 0.0); true }; Key.DirectionRight -> { eye = eye.turned(.1, 0.0); true }; Key.DirectionUp -> { eye = eye.turned(0.0, .08); true }; Key.DirectionDown -> { eye = eye.turned(0.0, -.08); true }; Key.Equals, Key.Plus, Key.NumPadAdd -> { eye = eye.copy(away = eye.away * .85); true }; Key.Minus, Key.NumPadSubtract -> { eye = eye.copy(away = eye.away / .85); true }; else -> false } }
        .pointerInput(g) { awaitPointerEventScope { var last = Offset.Zero; var began = Offset.Zero; var moved = false; while (true) { val ev = awaitPointerEvent(); val c = ev.changes.first(); when (ev.type) {
            PointerEventType.Press -> { last = c.position; began = c.position; moved = false; focus.requestFocus() }
            PointerEventType.Move -> if (c.pressed) { val d = c.position - last; last = c.position; if ((c.position - began).getDistance() > 4) moved = true; if (moved) eye = if (ev.buttons.isSecondaryPressed || ev.buttons.isTertiaryPressed || ev.keyboardModifiers.isShiftPressed) eye.slide(d.x / size.height.toDouble(), d.y / size.height.toDouble()) else eye.turned(d.x * 5.0 / size.height, d.y * 3.5 / size.height) }
            PointerEventType.Scroll -> eye = eye.copy(away = (eye.away * 1.12.pow(c.scrollDelta.y.toDouble().coerceIn(-5.0, 5.0))).coerceIn(g.reach / 3000, g.reach * 30))
            PointerEventType.Release -> if (!moved && tool != Tool.LOOK && mesh != null) { val e = eye; val r = e.ray(c.position.x.toDouble(), c.position.y.toDouble(), size.width, size.height); scope.launch { withContext(Dispatchers.Default) { mesh.hit(e.at, r) }?.let { points = points + it } } } } } } }
        .semantics { contentDescription = "${s.name}. Drag, or use the arrow, plus and minus keys." }) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds) }
        if (points.isNotEmpty()) Canvas(Modifier.fillMaxSize()) { val l = points.map { p -> eye.place(p, size.width.toInt(), size.height.toInt())?.let { (x, y) -> Offset(x.toFloat(), y.toFloat()) } }; val pen = Color(0xFFFFC857); (l.zipWithNext() + if (tool == Tool.AREA && l.size > 2) listOf(l.last() to l.first()) else emptyList()).forEach { (a, b) -> if (a != null && b != null) drawLine(pen, a, b, 2.5.dp.toPx()) }; l.filterNotNull().forEach { drawCircle(Color.Black, 6.dp.toPx(), it); drawCircle(pen, 4.5.dp.toPx(), it) } }
    }
    fun go(i: Int) { stand = i.mod(g.stands.size); eye = stood(g.stands[stand], g.mid, g.reach, eye.fov, eye.up) }
    FlowRow(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        g.mode?.let { Box(Modifier.height(40.dp), Alignment.Center) { Badge(it) } }
        if (mesh != null) { Tool.entries.forEach { t -> LookButton(t.title, tool == t) { tool = t; points = emptyList() } }; if (points.isNotEmpty()) LookButton("Undo point") { points = points.dropLast(1) } }
        if (g.stands.isNotEmpty()) { LookButton("Previous photo") { go(if (stand < 0) g.stands.size / 2 else stand - 1) }; LookButton("Next photo") { go(if (stand < 0) g.stands.size / 2 else stand + 1) } }
        if (g.mode != Mode.OTHER) LookButton("View from above") { stand = -1; eye = Eye.from(g.mid + eye.up * (g.reach * if (mesh != null) 1.3 else 2.2) - (if (mesh?.tall == false) V3(0.0, 0.0, -1.0) else V3(0.0, 1.0, 0.0)) * (g.reach * .001), g.mid, eye.fov, eye.up) }
        // A quarter turn each time, for photos taken sideways.
        else LookButton("Turn upright") { eye = Eye.from(eye.at, eye.on, eye.fov, eye.right) }
        LookButton("Start again") { eye = g.eye; stand = if (g.mode == Mode.OTHER) g.stands.size / 2 else -1; points = emptyList() }
    }
    Box(Modifier.fillMaxSize().padding(14.dp), Alignment.BottomStart) { Text((if (stand >= 0) "Photo ${stand + 1} of ${g.stands.size}. " else "") + (measured(points, tool == Tool.AREA, mesh?.tall == true) ?: tool.help), Modifier.background(Color(0xCC0F1720), RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Color.White) }
} }
@Composable private fun LookButton(n: String, on: Boolean = false, go: () -> Unit) = Button(go, Modifier.semantics { selected = on }, colors = ButtonDefaults.buttonColors(if (on) Color(0xFF5BC8FF) else Color(0xFF24506B), if (on) Color(0xFF00344D) else Color.White), shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text(n, fontWeight = if (on) FontWeight.Bold else null) }

internal fun bitmap(p: IntArray, w: Int, h: Int): ImageBitmap { val b = java.nio.ByteBuffer.allocate(w * h * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN); b.asIntBuffer().put(p, 0, w * h); return org.jetbrains.skia.Image.makeRaster(org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE), b.array(), w * 4).toComposeImageBitmap() }
