package kite.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.*
import java.io.File
import java.net.URI
import java.net.http.*
import java.time.Duration
import java.util.concurrent.Executors
import kite.core.*
import kotlin.math.*

/** Map pictures from the US Geological Survey, kept on disk so seen places work offline. */
object Tiles {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()
    private val pool = Executors.newFixedThreadPool(6) { Thread(it).apply { isDaemon = true } }
    private val have = mutableStateMapOf<String, ImageBitmap>()
    private val asked = HashMap<String, Long>()
    private val order = ArrayDeque<String>()
    var folder: File? = null
    const val DEEPEST = 16

    /** Call from the screen thread only. */
    fun get(layer: String, z: Int, x: Int, y: Int): ImageBitmap? {
        val k = "$layer/$z/$y/$x"; have[k]?.let { return it }
        val now = System.currentTimeMillis(); if (now - (asked[k] ?: 0) < 20_000) return null
        asked[k] = now; order.addLast(k)
        // Keep memory bounded. Anything dropped comes back from disk.
        while (order.size > 500) order.removeFirst().let { have.remove(it); asked.remove(it) }
        pool.execute { try {
            val f = folder?.let { File(it, "$k.jpg") }
            val b = if (f != null && f.length() > 0) f.readBytes() else {
                val a = http.send(HttpRequest.newBuilder(URI("https://basemap.nationalmap.gov/arcgis/rest/services/$layer/MapServer/tile/$z/$y/$x")).timeout(Duration.ofSeconds(20)).header("User-Agent", "Splatter").build(), HttpResponse.BodyHandlers.ofByteArray())
                if (a.statusCode() != 200) return@execute
                a.body().also { if (f != null) { f.parentFile.mkdirs(); val t = File(f.path + Thread.currentThread().id); t.writeBytes(it); t.renameTo(f) } }
            }
            have[k] = org.jetbrains.skia.Image.makeFromEncoded(b).toComposeImageBitmap()
        } catch (e: Exception) { } }
        return null
    }
}

class MapState(start: GeoPoint = GeoPoint(64.8378, -147.7164), zoom: Double = 14.0) {
    var x by mutableDoubleStateOf(wx(start.lon)); var y by mutableDoubleStateOf(wy(start.lat)); var zoom by mutableDoubleStateOf(zoom)
    var size by mutableStateOf(Size.Zero)
    val scale get() = 256 * 2.0.pow(zoom)
    fun toScreen(p: GeoPoint) = Offset(((wx(p.lon) - x) * scale + size.width / 2).toFloat(), ((wy(p.lat) - y) * scale + size.height / 2).toFloat())
    fun toGeo(o: Offset): GeoPoint { val u = x + (o.x - size.width / 2) / scale; val v = y + (o.y - size.height / 2) / scale; return GeoPoint(atan(sinh(PI * (1 - 2 * v))) * 180 / PI, u * 360 - 180) }
    fun pan(d: Offset) { x = (x - d.x / scale).coerceIn(0.0, 1.0); y = (y - d.y / scale).coerceIn(0.0, 1.0) }
    fun zoomAt(o: Offset, by: Double) {
        val before = scale; zoom = (zoom + by).coerceIn(3.0, 20.0); val k = 1 / before - 1 / scale
        x = (x + (o.x - size.width / 2) * k).coerceIn(0.0, 1.0); y = (y + (o.y - size.height / 2) * k).coerceIn(0.0, 1.0)
    }
    fun show(p: List<GeoPoint>) {
        if (p.isEmpty()) return
        val xs = p.map { wx(it.lon) }; val ys = p.map { wy(it.lat) }; x = (xs.min() + xs.max()) / 2; y = (ys.min() + ys.max()) / 2
        val w = if (size.width > 0) size.width else 700f; val h = if (size.height > 0) size.height else 600f
        zoom = min(log2(w * 0.7 / 256 / max(1e-9, xs.max() - xs.min())), log2(h * 0.7 / 256 / max(1e-9, ys.max() - ys.min()))).coerceIn(3.0, 18.5)
    }
    companion object { fun wx(lon: Double) = (lon + 180) / 360; fun wy(lat: Double) = (1 - asinh(tan(lat * PI / 180)) / PI) / 2 }
}

data class Pin(val at: GeoPoint, val color: Color)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MapView(m: MapState, modifier: Modifier, area: List<GeoPoint> = emptyList(), route: List<GeoPoint> = emptyList(), pins: List<Pin> = emptyList(), coverage: Coverage? = null, air: List<Zone> = emptyList(),
    onDraw: ((GeoPoint, GeoPoint, Int) -> Unit)? = null, onTap: ((GeoPoint) -> Unit)? = null) {
    var streets by remember { mutableStateOf(false) }; val ink = androidx.compose.ui.text.rememberTextMeasurer()
    val draw by rememberUpdatedState(onDraw); val tap by rememberUpdatedState(onTap); val corners by rememberUpdatedState(area)
    Box(modifier.clipToBounds()) {
        Canvas(Modifier.fillMaxSize().background(Color(0xFF22303A)).semantics { contentDescription = "Map" }
            .onPointerEvent(PointerEventType.Scroll) { e -> val c = e.changes.first(); m.zoomAt(c.position, (-c.scrollDelta.y * 0.25).toDouble().coerceIn(-1.0, 1.0)) }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (tap == null) m.zoomAt(it, 1.0) }) { tap?.invoke(m.toGeo(it)) } }
            .pointerInput(Unit) {
                var from: GeoPoint? = null; var corner = -1
                detectDragGestures(onDragStart = { o -> from = if (draw != null) m.toGeo(o) else null
                    corner = corners.indices.minByOrNull { (m.toScreen(corners[it]) - o).getDistance() }?.takeIf { (m.toScreen(corners[it]) - o).getDistance() < 18.dp.toPx() } ?: -1
                }) { c, d -> c.consume(); val a = from; if (a != null) draw?.invoke(a, m.toGeo(c.position), corner) else m.pan(d) }
            }) {
            if (m.size != size) m.size = size
            val layer = if (streets) "USGSTopo" else "USGSImageryOnly"
            val z = m.zoom.roundToInt().coerceIn(3, Tiles.DEEPEST); val n = 1 shl z; val px = m.scale / n
            val left = m.x * n - size.width / 2 / px; val top = m.y * n - size.height / 2 / px
            for (ty in floor(top).toInt()..floor(top + size.height / px).toInt()) for (tx in floor(left).toInt()..floor(left + size.width / px).toInt()) {
                if (tx !in 0 until n || ty !in 0 until n) continue
                val x0 = ((tx - left) * px).roundToInt(); val y0 = ((ty - top) * px).roundToInt(); val to = IntSize(((tx + 1 - left) * px).roundToInt() - x0, ((ty + 1 - top) * px).roundToInt() - y0)
                val t = Tiles.get(layer, z, tx, ty)
                if (t != null) drawImage(t, dstOffset = IntOffset(x0, y0), dstSize = to)
                else if (z > 5) {
                    // USGS has no satellite pictures of Alaska at levels 9 to 11, so stretch level 8 there.
                    val b = if (z - 2 in 7..11 && z > 8) 8 else z - 2; val k = 1 shl (z - b)
                    Tiles.get(layer, b, tx / k, ty / k)?.let { p -> val w = p.width / k; val h = p.height / k; drawImage(p, IntOffset(tx % k * w, ty % k * h), IntSize(w, h), IntOffset(x0, y0), to) }
                }
            }
            // Red needs special permission, blue needs an authorization, and yellow needs care. The numbers are the FAA's limits.
            for (z in air) { val c = when (z.kind) { ZoneKind.NO_FLY -> Color(0xFFFF3B3B); ZoneKind.CONTROLLED -> Color(0xFF4A9BFF); else -> Color(0xFFFFC857) }
                val p = Path().apply { fillType = PathFillType.EvenOdd; z.rings.forEach { r -> r.forEachIndexed { i, g -> val o = m.toScreen(g); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }; close() } }
                drawPath(p, c.copy(alpha = if (z.kind == ZoneKind.NO_FLY) .26f else .12f)); drawPath(p, c.copy(alpha = .8f), style = Stroke(1.2.dp.toPx())) }
            if (m.zoom > 11.5) { val style = androidx.compose.ui.text.TextStyle(Color.White, 12.sp, androidx.compose.ui.text.font.FontWeight.Bold, background = Color(0x8810304F))
                for (z in air) { val h = z.ceiling ?: continue; val o = m.toScreen(z.middle); if (o.x in 0f..size.width - 60 && o.y in 0f..size.height - 20) drawText(ink, Fmt.height(h), Offset(o.x - 16.dp.toPx(), o.y - 8.dp.toPx()), style) } }
            coverage?.let { c -> c.counts.forEachIndexed { i, k -> if (k >= 0) { val q = c.corners(i).map(m::toScreen)
                drawRect(when { k == 0 -> Color(0xFFD7263D); k < Coverage.GOOD -> Color(0xFFF29F05); else -> Color(0xFF1FA35B) }.copy(alpha = 0.5f), Offset(floor(q[3].x), floor(q[3].y)), Size(floor(q[1].x) - floor(q[3].x), floor(q[1].y) - floor(q[3].y))) } } }
            fun path(p: List<GeoPoint>, close: Boolean) = Path().apply { p.forEachIndexed { i, g -> val o = m.toScreen(g); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }; if (close) close() }
            if (area.size > 1) { val p = path(area, area.size > 2); if (coverage == null) drawPath(p, Color(0x33FFC857)); drawPath(p, Color(0xFFFFC857), style = Stroke(2.5.dp.toPx())) }
            if (route.size > 1) { val p = path(route, false); drawPath(p, Color(0xFF06324D), style = Stroke(4.dp.toPx())); drawPath(p, Color(0xFF5BC8FF), style = Stroke(2.dp.toPx())) }
            pins.forEach { p -> val o = m.toScreen(p.at); drawCircle(Color.White, 5.dp.toPx(), o); drawCircle(p.color, 3.5.dp.toPx(), o) }
            if (onDraw != null || onTap != null) area.forEach { val o = m.toScreen(it); drawCircle(Color.White, 8.dp.toPx(), o); drawCircle(Color(0xFFD97706), 6.dp.toPx(), o) }
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(12.dp), Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ m.zoomAt(Offset(m.size.width / 2, m.size.height / 2), 1.0) }) { Text("Zoom in") }
            FilledTonalButton({ m.zoomAt(Offset(m.size.width / 2, m.size.height / 2), -1.0) }) { Text("Zoom out") }
            FilledTonalButton({ streets = !streets }) { Text(if (streets) "Satellite" else "Map") }
        }
        Text("USGS The National Map", Modifier.align(Alignment.BottomStart).background(Color(0xAA0F1720)).padding(6.dp, 2.dp), fontSize = 11.sp, color = Color.White)
    }
}
