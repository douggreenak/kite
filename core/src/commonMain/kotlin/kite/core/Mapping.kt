package kite.core

import kotlin.math.*
import kotlinx.serialization.Serializable

@Serializable
enum class MappingPreset(val title: String, val summary: String) {
    QUICK_MAP("Quick map", "For a flat map. One straight-down grid, the fastest."),
    TERRAIN_3D("3D terrain", "For hills and the shape of the ground. A straight-down grid, then an angled grid across it."),
    STRUCTURES_3D("3D structures", "For buildings and cliffs. A straight-down grid, then two steeper angled grids."),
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
        val bearing = s.lineBearing ?: bestBearing(poly, h * Mini2Camera.WIDTH_PER_M * (1 - s.sideOverlap))
        val passes = when (s.preset) {
            MappingPreset.QUICK_MAP -> listOf(bearing to -90.0)
            MappingPreset.TERRAIN_3D -> listOf(bearing to -90.0, bearing + 90 to -65.0)
            MappingPreset.STRUCTURES_3D -> listOf(bearing to -90.0, bearing + 90 to -50.0, bearing to -50.0)
        }
        val spacing = h * Mini2Camera.DEPTH_PER_M * (1 - s.frontOverlap)
        // Slow down so the camera keeps up. Blur at 1/500 s stays well under one pixel at these speeds.
        val speed = min(s.maxSpeed, spacing / Mini2Camera.MIN_PHOTO_INTERVAL_S)
        val side = h * Mini2Camera.WIDTH_PER_M * (1 - s.sideOverlap)

        val out = ArrayList<Waypoint>()
        var photos = 0
        var last = frame.toLocal(base)
        for ((brg, pitch) in passes) {
            // Angled cameras look ahead of the aircraft, so those lines must run further past the edge.
            val lead = h * tan((90 + pitch) * PI / 180)
            var runs = lines(poly, brg, side, margin = side / 2 + spacing, overrun = lead + spacing) ?: return fail("The area is too large for this height. Fly higher or split it up.")
            if (runs.isEmpty()) return fail("The area is too small to map.")
            val reversed = runs.asReversed().map { Run(it.b, it.a) }
            if ((reversed[0].a - last).length < (runs[0].a - last).length) runs = reversed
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
    private fun lines(poly: List<Vec2>, bearingDeg: Double, side: Double, margin: Double, overrun: Double): List<Run>? {
        val b = bearingDeg * PI / 180
        val along = Vec2(sin(b), cos(b)); val across = Vec2(cos(b), -sin(b))
        val q = poly.map { Vec2(it dot along, it dot across) }
        val lo = q.minOf { it.n }; val hi = q.maxOf { it.n }
        val count = max(1, ceil((hi - lo) / side).toInt() + 1)
        if (count > MAX_LINES) return null
        val start = (lo + hi) / 2 - (count - 1) * side / 2
        val runs = ArrayList<Run>()
        for (k in 0 until count) {
            val y = start + k * side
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

    /** The quickest direction is always along, or square to, one of the edges. */
    private fun bestBearing(poly: List<Vec2>, side: Double): Double {
        val edges = poly.indices.map { (poly[(it + 1) % poly.size] - poly[it]).bearing() }
        // Turning costs time, so each line counts as extra distance.
        return edges.flatMap { listOf(it, it + 90) }.map { (it % 180 + 180) % 180 }
            .minBy { b -> lines(poly, b, side, side / 2, side / 2)?.sumOf { (it.b - it.a).length + 40 } ?: 1e12 }
    }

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
