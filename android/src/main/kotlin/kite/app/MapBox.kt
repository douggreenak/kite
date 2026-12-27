package kite.app

import android.graphics.PointF
import android.os.Bundle
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kite.core.*
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.*
import org.maplibre.android.style.expressions.Expression.*
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.*

/** What the map draws besides the drone. */
data class MapContent(
    val route: List<Waypoint> = emptyList(), val area: List<GeoPoint> = emptyList(),
    val air: List<Zone> = emptyList(), val selected: Int = -1, val numbered: Boolean = false, val track: List<GeoPoint> = emptyList(),
    /** A moment of an old flight, shown in place of the live drone. */
    val then: LogSample? = null,
)

// USGS has no satellite pictures of Alaska at levels 9 to 11, so a stretched level 8 sits underneath.
private const val IMAGERY = """{"version":8,"sources":{"wide":{"type":"raster","tiles":["https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}"],"tileSize":256,"maxzoom":8},"usgs":{"type":"raster","tiles":["https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}"],"tileSize":256,"maxzoom":16,"attribution":"USGS The National Map"}},"layers":[{"id":"bg","type":"background","paint":{"background-color":"#22303a"}},{"id":"wide","type":"raster","source":"wide"},{"id":"usgs","type":"raster","source":"usgs"}]}"""
private const val STREETS = "https://tiles.openfreemap.org/styles/liberty"

class MapHandle { var map: MapLibreMap? = null; fun center(p: GeoPoint, zoom: Double? = null) { map?.animateCamera(if (zoom != null) CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), zoom) else CameraUpdateFactory.newLatLng(LatLng(p.lat, p.lon))) } }
@Composable fun rememberMapHandle() = remember { MapHandle() }

private fun pt(p: GeoPoint) = Point.fromLngLat(p.lon, p.lat)

/**
 * The map. [onTap] gets taps with the closest route point if one was hit.
 * While [onDraw] is set, dragging draws instead of moving the map; it gets the start point, the current point and the corner grabbed, or -1.
 */
@Composable
fun MapBox(modifier: Modifier, handle: MapHandle, content: MapContent, onTap: ((GeoPoint, Int) -> Unit)? = null, onDraw: ((GeoPoint, GeoPoint, Int) -> Unit)? = null) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply { onCreate(Bundle()) } }
    var style by remember { mutableStateOf<Style?>(null) }
    var moved by remember { mutableIntStateOf(0) }
    val ink = androidx.compose.ui.text.rememberTextMeasurer()
    val tap by rememberUpdatedState(onTap); val now by rememberUpdatedState(content); val draw by rememberUpdatedState(onDraw)

    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> when (e) { Lifecycle.Event.ON_START -> view.onStart(); Lifecycle.Event.ON_RESUME -> view.onResume(); Lifecycle.Event.ON_PAUSE -> view.onPause(); Lifecycle.Event.ON_STOP -> view.onStop(); else -> Unit } }
        owner.lifecycle.addObserver(o)
        view.getMapAsync { m ->
            handle.map = m
            m.uiSettings.isRotateGesturesEnabled = false; m.uiSettings.isTiltGesturesEnabled = false
            // Placing points quickly must not count as a double tap, which would zoom and lose a point.
            if (tap != null) m.uiSettings.isDoubleTapGesturesEnabled = false
            val p = Model.session?.telemetry?.position ?: GeoPoint(64.8378, -147.7164)
            m.cameraPosition = CameraPosition.Builder().target(LatLng(p.lat, p.lon)).zoom(15.5).build()
            m.addOnCameraMoveListener { moved++ }; m.addOnCameraIdleListener { moved++ }
            m.addOnMapClickListener { at ->
                val s = m.projection.toScreenLocation(at); val reach = 24 * context.resources.displayMetrics.density
                val hit = if (now.numbered) now.route.indices.minByOrNull { i -> dist(m, now.route[i].position, s) }?.takeIf { dist(m, now.route[it].position, s) < reach } ?: -1 else -1
                tap?.invoke(GeoPoint(at.latitude, at.longitude), hit); tap != null
            }
        }
        onDispose { owner.lifecycle.removeObserver(o); handle.map = null; view.onPause(); view.onStop(); view.onDestroy() }
    }
    LaunchedEffect(Model.satellite, handle.map == null) {
        style = null
        view.getMapAsync { m -> m.setStyle(if (Model.satellite) Style.Builder().fromJson(IMAGERY) else Style.Builder().fromUri(STREETS)) { s -> addLayers(s); style = s } }
    }
    LaunchedEffect(style, content) { style?.takeIf { it.isFullyLoaded }?.let { drawContent(it, content) } }
    val spots = live { val t = Model.session?.telemetry; val w = now.then
        if (w != null) Spots(GeoPoint(w.lat, w.lon), null, w.heading.toInt(), null) else Spots(t?.position, t?.home, t?.heading?.toInt() ?: 0, Here.place) }
    LaunchedEffect(style, spots) { style?.let { while (!it.isFullyLoaded) kotlinx.coroutines.delay(100); drawDrone(it, spots) } }

    Box(modifier) {
        AndroidView({ view }, Modifier.fillMaxSize())
        // Drawn here because MapLibre did not show symbol layers on the test phone. This also works without signal.
        if (content.numbered) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            moved; val m = handle.map ?: return@Canvas
            content.route.forEachIndexed { i, w ->
                val q = m.projection.toScreenLocation(LatLng(w.position.lat, w.position.lon)); val c = Offset(q.x, q.y)
                drawCircle(Color.White, 15.dp.toPx(), c); drawCircle(if (i == content.selected) Color(0xFFB45309) else Color(0xFF0E5A8A), 13.dp.toPx(), c)
                val t = ink.measure("${i + 1}", androidx.compose.ui.text.TextStyle(Color.White, 13.sp, androidx.compose.ui.text.font.FontWeight.Bold))
                drawText(t, topLeft = c - Offset(t.size.width / 2f, t.size.height / 2f))
            }
        }
        // The FAA's limit in each box, where there is room for it.
        if (content.air.isNotEmpty()) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            moved; val m = handle.map ?: return@Canvas; if (m.cameraPosition.zoom < 11.5 || size.width < 300.dp.toPx()) return@Canvas
            val style = androidx.compose.ui.text.TextStyle(Color.White, 12.sp, androidx.compose.ui.text.font.FontWeight.Bold, background = Color(0x8810304F)); var left = 40
            for (z in content.air) { val c = z.ceiling ?: continue; val q = m.projection.toScreenLocation(LatLng(z.middle.lat, z.middle.lon)); if (q.x < 0 || q.y < 0 || q.x > size.width - 60 || q.y > size.height - 20 || left-- <= 0) continue; drawText(ink, Fmt.height(c), Offset(q.x - 16.dp.toPx(), q.y - 8.dp.toPx()), style) }
        }
        if (onDraw != null) Box(Modifier.fillMaxSize().pointerInput(Unit) {
            var from: GeoPoint? = null; var corner = -1
            fun geo(o: Offset) = handle.map?.projection?.fromScreenLocation(PointF(o.x, o.y))?.let { GeoPoint(it.latitude, it.longitude) }
            detectDragGestures(onDragStart = { o ->
                from = geo(o); val m = handle.map
                corner = if (m == null) -1 else now.area.indices.minByOrNull { dist(m, now.area[it], PointF(o.x, o.y)) }?.takeIf { dist(m, now.area[it], PointF(o.x, o.y)) < 32.dp.toPx() } ?: -1
            }) { change, _ -> change.consume(); val a = from; val b = geo(change.position); if (a != null && b != null) draw?.invoke(a, b, corner) }
        })
    }
}

private val Int.dp get() = androidx.compose.ui.unit.Dp(this.toFloat())
private fun dist(m: MapLibreMap, p: GeoPoint, s: PointF): Float { val q = m.projection.toScreenLocation(LatLng(p.lat, p.lon)); return kotlin.math.hypot(q.x - s.x, q.y - s.y) }

private fun addLayers(s: Style) {
    for (id in listOf("air-caution", "air-controlled", "air-no", "area", "corners", "route", "track", "home", "me", "drone", "nose")) s.addSource(GeoJsonSource("k-$id"))
    for ((id, c, o) in listOf(Triple("caution", "#FFC857", .10f), Triple("controlled", "#4A9BFF", .13f), Triple("no", "#FF3B3B", .26f))) {
        s.addLayer(FillLayer("k-air-$id", "k-air-$id").withProperties(fillColor(c), fillOpacity(o))); s.addLayer(LineLayer("k-air-$id-line", "k-air-$id").withProperties(lineColor(c), lineWidth(1.3f), lineOpacity(.8f))) }
    s.addLayer(FillLayer("k-area", "k-area").withProperties(fillColor("#FFC857"), fillOpacity(0.22f)))
    s.addLayer(LineLayer("k-area-line", "k-area").withProperties(lineColor("#FFC857"), lineWidth(3f)))
    s.addLayer(LineLayer("k-track", "k-track").withProperties(lineColor("#FF8A5B"), lineWidth(2.5f)))
    s.addLayer(LineLayer("k-route-back", "k-route").withProperties(lineColor("#06324D"), lineWidth(5f)))
    s.addLayer(LineLayer("k-route", "k-route").withProperties(lineColor("#5BC8FF"), lineWidth(2.5f)))
    s.addLayer(CircleLayer("k-corners", "k-corners").withProperties(circleRadius(9f), circleColor("#FFC857"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(2f)))
    s.addLayer(CircleLayer("k-home", "k-home").withProperties(circleRadius(9f), circleColor("#2E9E5B"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(2f)))
    s.addLayer(CircleLayer("k-me", "k-me").withProperties(circleRadius(6f), circleColor("#5BC8FF"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(2f)))
    s.addLayer(LineLayer("k-nose", "k-nose").withProperties(lineColor("#FFFFFF"), lineWidth(4f), lineCap(Property.LINE_CAP_ROUND)))
    s.addLayer(CircleLayer("k-drone", "k-drone").withProperties(circleRadius(8f), circleColor("#E5383B"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(2.5f)))
}

private fun Style.put(id: String, g: Geometry?) { getSourceAs<GeoJsonSource>("k-$id")?.setGeoJson(FeatureCollection.fromFeatures(if (g == null) emptyList() else listOf(Feature.fromGeometry(g)))) }
private fun line(p: List<GeoPoint>) = if (p.size > 1) LineString.fromLngLats(p.map(::pt)) else null

private fun drawContent(s: Style, c: MapContent) {
    for ((id, k) in listOf("caution" to ZoneKind.CAUTION, "controlled" to ZoneKind.CONTROLLED, "no" to ZoneKind.NO_FLY)) s.put("air-$id", c.air.filter { it.kind == k }.takeIf { it.isNotEmpty() }?.let { l -> MultiPolygon.fromPolygons(l.map { z -> Polygon.fromLngLats(z.rings.map { r -> (r + r[0]).map(::pt) }) }) })
    s.put("area", if (c.area.size > 2) Polygon.fromLngLats(listOf((c.area + c.area[0]).map(::pt))) else line(c.area))
    s.put("corners", if (c.area.isEmpty()) null else MultiPoint.fromLngLats(c.area.map(::pt)))
    s.put("route", line(c.route.map { it.position })); s.put("track", line(c.track))
}

/** What moves on the map. It is drawn again only when one of these changes. */
private data class Spots(val drone: GeoPoint?, val home: GeoPoint?, val heading: Int, val pilot: GeoPoint?)
private fun drawDrone(s: Style, t: Spots) {
    s.put("home", t.home?.let(::pt)); s.put("me", t.pilot?.let(::pt)); s.put("drone", t.drone?.let(::pt))
    s.put("nose", t.drone?.let { p -> val a = t.heading * Math.PI / 180; line(listOf(p, LocalFrame(p).toGeo(Vec2(Math.sin(a) * 25, Math.cos(a) * 25)))) })
}
