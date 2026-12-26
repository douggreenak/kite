package kite.core

import kotlin.math.*
import kotlinx.serialization.Serializable

@Serializable
enum class MappingPreset(val title: String, val summary: String) {
    QUICK_MAP("Map", "A flat picture of the area from straight above, that you can measure on. One quick pass with the camera straight down."),
    TERRAIN_3D("3D terrain", "For hills and the shape of the ground. A straight-down grid, then an angled grid across it."),
    STRUCTURES_3D("3D structures", "For buildings and cliffs. A straight-down grid, then two steeper angled grids.");

    /** For a flat map, not a 3D model. */
    val flat get() = this == QUICK_MAP
}

/** What suits each goal. A map needs less overlap and less height detail than a 3D model, so it can be flown higher, faster and with fewer lines. */
private class Usual(val height: Double, val front: Double, val side: Double, val speed: Double)
private fun usual(p: MappingPreset) = if (p.flat) Usual(80.0, 0.75, 0.65, 10.0) else Usual(60.0, 0.8, 0.7, 6.0)

/** Settings that suit [goal]. */
fun mappingFor(goal: MappingPreset, area: List<GeoPoint> = emptyList()) = usual(goal).let { MappingSettings(area, goal, it.height, it.front, it.side, it.speed) }

/** Changes the goal. Height, overlap and speed change with it, except those the pilot has set. */
fun MappingSettings.withGoal(goal: MappingPreset): MappingSettings {
    val a = usual(preset); val b = usual(goal)
    return copy(preset = goal, heightAboveGround = if (heightAboveGround == a.height) b.height else heightAboveGround, frontOverlap = if (frontOverlap == a.front) b.front else frontOverlap,
        sideOverlap = if (sideOverlap == a.side) b.side else sideOverlap, maxSpeed = if (maxSpeed == a.speed) b.speed else maxSpeed)
}

/** Mini 2 camera in 4:3 photo mode, from published specs: 1/2.3" sensor, 24 mm equivalent, 4000 x 3000. */
object Mini2Camera {
    const val WIDTH_PX = 4000
    /** Ground width and depth seen per metre of height when looking straight down. */
    const val WIDTH_PER_M = 43.2666 * 0.8 / 24.0
    const val DEPTH_PER_M = 43.2666 * 0.6 / 24.0
    /** DJI lists 2 s for JPEG. The margin allows for shots that take longer to save. */
    const val MIN_PHOTO_INTERVAL_S = 2.5
    val halfFovAlong = atan(DEPTH_PER_M / 2)

    fun groundDetailCm(height: Double) = height * WIDTH_PER_M / WIDTH_PX * 100
    fun heightForDetail(cm: Double) = cm / 100 * WIDTH_PX / WIDTH_PER_M
}

data class MappingPlan(
    val mission: Mission?, val error: String?,
    val areaSquareMetres: Double = 0.0, val photoCount: Int = 0, val detailCm: Double = 0.0,
    val estimate: FlightEstimate = FlightEstimate(0.0, 0.0),
)

object MappingPlanner {
    private const val MAX_LINES = 400

    /** One straight run with photos. */
    private data class Run(val a: Vec2, val b: Vec2)

    fun plan(id: String, name: String, s: MappingSettings, takeoff: GeoPoint?, terrain: TerrainGrid?): MappingPlan {
        fun fail(m: String) = MappingPlan(null, m)
        if (s.area.size < 3) return fail("Draw an area first.")
        if (Areas.selfIntersects(s.area)) return fail("The outline crosses itself. Move a corner.")
        val sq = Areas.squareMetres(s.area)
        if (sq < 100) return fail("The area is too small to map.")
        if (s.heightAboveGround !in 15.0..120.0) return fail("Height must be 15 to 120 m.")
        if (s.frontOverlap !in 0.5..0.95 || s.sideOverlap !in 0.4..0.95) return fail("Overlap is out of range.")
        if (s.maxSpeed !in 1.0..10.0) return fail("Speed must be 1 to 10 m/s.")
        if (s.followTerrain && terrain == null) return fail("Download terrain data first, or turn off terrain following.")
        val base = takeoff ?: s.area[0]
        val groundAtTakeoff = if (s.followTerrain) terrain!!.elevation(base)
            ?: return fail("Takeoff point is outside the terrain data. Download it again.") else 0.0

        val frame = LocalFrame(s.area[0])
        val poly = s.area.map(frame::toLocal)
        val h = s.heightAboveGround
        val spacing = h * Mini2Camera.DEPTH_PER_M * (1 - s.frontOverlap)
        // Slow down so the camera keeps up. Blur at 1/500 s stays well under one pixel at these speeds.
        val speed = min(s.maxSpeed, spacing / Mini2Camera.MIN_PHOTO_INTERVAL_S)
        val side = h * Mini2Camera.WIDTH_PER_M * (1 - s.sideOverlap)
        val home = frame.toLocal(base)
        // A map's outer lines can sit a little inside the edge, where two lines still see it. That often saves a line.
        val inset = if (s.preset.flat) ((h * Mini2Camera.WIDTH_PER_M / 2 - side) / 2).coerceIn(0.0, side / 4) else null
        fun grid(brg: Double, lead: Double) = if (inset != null) lines(poly, brg, side, side / 2, spacing, inset)
            // Angled cameras look ahead of the aircraft, so those lines must run further past the edge.
            else lines(poly, brg, side, side / 2 + spacing, lead + spacing)
        val bearing = s.lineBearing ?: bestBearing(poly, speed, home) { grid(it, 0.0) }
        val passes = when (s.preset) {
            MappingPreset.QUICK_MAP -> listOf(bearing to -90.0)
            MappingPreset.TERRAIN_3D -> listOf(bearing to -90.0, bearing + 90 to -65.0)
            MappingPreset.STRUCTURES_3D -> listOf(bearing to -90.0, bearing + 90 to -50.0, bearing to -50.0)
        }

        val out = ArrayList<Waypoint>()
        var photos = 0
        var last = home
        for ((brg, pitch) in passes) {
            val lead = h * tan((90 + pitch) * PI / 180)
            val found = grid(brg, lead) ?: return fail("The area is too large for this height. Fly higher or split it up.")
            if (found.isEmpty()) return fail("The area is too small to map.")
            val runs = ways(found).minBy { way -> (way[0].a - last).length + if (pitch == passes.last().second) (way.last().b - home).length else 0.0 }
            for (r in runs) {
                val dir = r.b - r.a
                val hdg = if (pitch > -89) dir.bearing() else wrapDeg(brg)
                val stops = heights(r, frame, h, terrain.takeIf { s.followTerrain }, groundAtTakeoff)
                    ?: return fail("Terrain data has gaps in this area. Download it again.")
                stops.forEachIndexed { i, (p, z) ->
                    out += Waypoint(frame.toGeo(p), z, speed, hdg, pitch, if (i == 0) null else spacing)
                }
                photos += floor(dir.length / spacing + 1e-6).toInt() + 1
                last = r.b
            }
        }
        val m = Mission(id = id, name = name, kind = MissionKind.MAPPING, waypoints = out, mapping = s,
            plannedTakeoff = if (s.followTerrain) base else null)
        return MappingPlan(m, null, sq, photos, Mini2Camera.groundDetailCm(h), Estimator.estimate(m, base))
    }

    /** Back-and-forth lines covering the polygon. Null when there would be absurdly many. */
    private fun lines(poly: List<Vec2>, bearingDeg: Double, side: Double, margin: Double, overrun: Double, inset: Double? = null): List<Run>? {
        val b = bearingDeg * PI / 180
        val along = Vec2(sin(b), cos(b)); val across = Vec2(cos(b), -sin(b))
        val q = poly.map { Vec2(it dot along, it dot across) }
        val lo = q.minOf { it.n }; val hi = q.maxOf { it.n }
        // With an inset, the lines spread out evenly to fit, and there are always two so every spot is seen from two sides.
        val span = if (inset == null) 0.0 else max(0.0, hi - lo - 2 * inset)
        val count = if (inset == null) max(1, ceil((hi - lo) / side).toInt() + 1) else max(2, ceil(span / side - 1e-6).toInt() + 1)
        val step = if (inset == null) side else max(span / (count - 1), side / 2)
        if (count > MAX_LINES) return null
        val start = (lo + hi) / 2 - (count - 1) * step / 2
        val runs = ArrayList<Run>()
        for (k in 0 until count) {
            val y = start + k * step
            // Everything within half a line spacing must be covered by this line, so take the widest extent there.
            var a = Double.POSITIVE_INFINITY; var z = Double.NEGATIVE_INFINITY
            val y0 = y - side / 2 - 0.01; val y1 = y + side / 2 + 0.01
            for (i in q.indices) {
                val p = q[i]; val r = q[(i + 1) % q.size]
                if (p.n in y0..y1) { a = min(a, p.e); z = max(z, p.e) }
                for (c in doubleArrayOf(y0, y1)) if ((p.n - c) * (r.n - c) < 0) {
                    val x = p.e + (r.e - p.e) * (c - p.n) / (r.n - p.n); a = min(a, x); z = max(z, x)
                }
            }
            if (a > z) continue
            val ext = max(overrun, margin - side / 2)
            val p0 = along * (a - ext) + across * y; val p1 = along * (z + ext) + across * y
            runs += if (runs.size % 2 == 0) Run(p0, p1) else Run(p1, p0)
        }
        return runs
    }

    /** The same lines can be flown from any of their four corners. */
    private fun ways(r: List<Run>): List<List<Run>> { val back = r.asReversed().map { Run(it.b, it.a) }; return listOf(r, back, r.map { Run(it.b, it.a) }, back.map { Run(it.b, it.a) }) }

    /** The quickest direction is always along, or square to, one of the edges. Compares the time each would take, with the turns and the trips out and back. */
    private fun bestBearing(poly: List<Vec2>, speed: Double, home: Vec2, grid: (Double) -> List<Run>?): Double {
        val edges = poly.indices.map { (poly[(it + 1) % poly.size] - poly[it]).bearing() }
        return edges.flatMap { listOf(it, it + 90) }.map { (it % 180 + 180) % 180 }.minBy { b ->
            val r = grid(b)?.takeIf { it.isNotEmpty() } ?: return@minBy 1e12
            r.sumOf { Estimator.flySeconds((it.b - it.a).length, speed) + 1 } + r.zipWithNext { p, q -> Estimator.flySeconds((q.a - p.b).length, speed) + 1 }.sum() +
                ways(r).minOf { (it[0].a - home).length + (it.last().b - home).length } / Estimator.TRAVEL_SPEED
        }
    }

    /** How long the 3D model flight over the same area would take, to show what a map saves. */
    fun secondsFor3D(s: MappingSettings, takeoff: GeoPoint?, terrain: TerrainGrid?): Double? =
        if (!s.preset.flat) null else plan("", "", mappingFor(MappingPreset.TERRAIN_3D, s.area).copy(followTerrain = s.followTerrain), takeoff, terrain).let { p -> p.estimate.seconds.takeIf { p.mission != null } }

    /** Splits a run wherever the ground bends, keeping height above ground steady to about 2 m. */
    private fun heights(r: Run, f: LocalFrame, agl: Double, t: TerrainGrid?, ground0: Double): List<Pair<Vec2, Double>>? {
        if (t == null) return listOf(r.a to agl, r.b to agl)
        val n = max(1, ceil((r.b - r.a).length / 10).toInt())
        val pts = (0..n).map { i ->
            val p = r.a + (r.b - r.a) * (i.toDouble() / n)
            p to (t.elevation(f.toGeo(p)) ?: return null) - ground0 + agl
        }
        val keep = BooleanArray(n + 1); keep[0] = true; keep[n] = true
        fun split(i: Int, j: Int) {
            var worst = 2.0; var at = -1
            for (k in i + 1 until j) {
                val e = abs(pts[k].second - (pts[i].second + (pts[j].second - pts[i].second) * (k - i) / (j - i)))
                if (e > worst) { worst = e; at = k }
            }
            if (at > 0) { keep[at] = true; split(i, at); split(at, j) }
        }
        split(0, n)
        return pts.filterIndexed { i, _ -> keep[i] }
    }
}
