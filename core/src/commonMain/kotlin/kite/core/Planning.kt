package kite.core

import kotlin.math.*

data class FlightEstimate(val seconds: Double, val metres: Double) {
    val batteries: Int get() = ceil(seconds / Estimator.USABLE_SECONDS - 1e-9).toInt().coerceAtLeast(1)
}

object Estimator {
    /** DJI claims 31 minutes in still air. Planning on 18 leaves room for wind, cold and a reserve. */
    const val USABLE_SECONDS = 18 * 60.0
    private const val ACCEL = 1.5
    internal const val TRAVEL_SPEED = 8.0
    private const val CLIMB = 2.0
    private const val DESCENT = 1.5

    /** From a stop to a stop. */
    internal fun flySeconds(d: Double, v: Double) = if (d >= v * v / ACCEL) d / v + v / ACCEL else 2 * sqrt(d / ACCEL)

    fun legSeconds(a: Waypoint, b: Waypoint): Double {
        val d = distance(a.position, b.position); val v = b.speed.coerceAtLeast(0.5)
        val fly = flySeconds(d, v)
        val dz = b.height - a.height
        return max(fly, abs(dz) / (if (dz > 0) CLIMB else DESCENT)) + 1 + b.actions.sumOf { if (it == WaypointAction.HOVER_5S) 5.0 else 1.0 }
    }

    fun homeSeconds(from: Waypoint, home: GeoPoint) = distance(from.position, home) / TRAVEL_SPEED + abs(from.height) / DESCENT + 10

    fun estimate(m: Mission, home: GeoPoint?): FlightEstimate {
        val w = m.waypoints
        if (w.isEmpty()) return FlightEstimate(0.0, 0.0)
        var t = w.zipWithNext(::legSeconds).sum(); var d = m.length
        if (home != null) {
            val out = distance(home, w[0].position)
            t += out / TRAVEL_SPEED + abs(w[0].height) / CLIMB + 10 + homeSeconds(w.last(), home)
            d += out + distance(w.last().position, home)
        }
        return FlightEstimate(t, d)
    }

    /** Splits a mission into flights that each fit one battery, counting the trips out and back. */
    fun split(m: Mission, home: GeoPoint, limit: Double = USABLE_SECONDS): List<Mission> {
        val out = ArrayList<Mission>(); var part = ArrayList<Waypoint>()
        fun close() { if (part.size > 1 || (out.isEmpty() && part.isNotEmpty())) out += m.copy(id = "${m.id}-${out.size + 1}", waypoints = part) }
        for (w in m.waypoints) {
            val trial = m.copy(waypoints = part + w)
            if (part.size >= 2 && estimate(trial, home).seconds > limit) {
                val join = part.last()
                close()
                part = arrayListOf(join.copy(photoSpacing = null, actions = emptyList()))
            }
            part.add(w)
        }
        close()
        return if (out.size <= 1) listOf(m) else out.mapIndexed { i, p -> p.copy(name = "${m.name} (${i + 1} of ${out.size})") }
    }
}

data class CheckResult(val errors: List<String>, val warnings: List<String>) { val ok: Boolean get() = errors.isEmpty() }

/** Missions never go above the usual legal height, even if the limit for flying by hand is raised. */
private const val MISSION_CEILING = 121.0

object MissionChecks {
    const val MAX_WAYPOINTS = 5000

    fun check(m: Mission, home: GeoPoint?, terrain: TerrainGrid?, limits: Limits): CheckResult {
        val err = ArrayList<String>(); val warn = ArrayList<String>()
        val w = m.waypoints
        if (w.isEmpty()) return CheckResult(listOf("The mission has no points."), warn)
        if (w.size > MAX_WAYPOINTS) err += "The mission has too many points."
        val top = w.maxOf { it.height }; val low = w.minOf { it.height }
        if (top > MISSION_CEILING && limits.maxHeight > MISSION_CEILING) err += "The route climbs to ${top.roundToInt()} m. Missions stay below ${MISSION_CEILING.roundToInt()} m (400 ft)."
        if (top > limits.maxHeight) err += "The route climbs to ${top.roundToInt()} m, above your ${limits.maxHeight.roundToInt()} m limit."
        if (m.plannedTakeoff == null && low < 3) err += "The route drops to ${low.roundToInt()} m. Keep every point at 3 m or higher."
        if (w.any { it.speed !in 0.5..10.0 }) err += "Speeds must be 0.5 to 10 m/s."
        if (w.any { it.gimbalPitch !in -90.0..20.0 }) err += "Camera tilt must be -90 to 20 degrees."
        if (home != null) {
            val far = w.maxOf { distance(home, it.position) }
            if (far > limits.maxDistance) err += "The route goes ${far.roundToInt()} m from home, beyond your ${limits.maxDistance.roundToInt()} m limit."
            m.plannedTakeoff?.let {
                val moved = distance(it, home)
                if (moved > 30) err += "This route was planned for takeoff ${moved.roundToInt()} m away. Plan it again from here so terrain heights are right."
            }
            val e = Estimator.estimate(m, home)
            if (e.seconds > Estimator.USABLE_SECONDS) err += "This needs about ${ceil(e.seconds / 60).toInt()} minutes, more than one battery. Split it into flights."
        }
        if (terrain == null) warn += "Ground height has not been checked. Look for hills along the route."
        else {
            val base = m.plannedTakeoff ?: home ?: w[0].position
            val g0 = terrain.elevation(base)
            var least = Double.POSITIVE_INFINITY; var gap = g0 == null
            if (g0 != null) {
                val start = home?.let { listOf(w[0].copy(position = it)) } ?: emptyList()
                (start + w + start).zipWithNext().forEach { (a, b) ->
                    val n = max(1, ceil(distance(a.position, b.position) / 10).toInt())
                    for (i in 0..n) {
                        val k = i.toDouble() / n
                        val p = GeoPoint(a.position.lat + (b.position.lat - a.position.lat) * k, a.position.lon + (b.position.lon - a.position.lon) * k)
                        val g = terrain.elevation(p)
                        if (g == null) gap = true else least = min(least, a.height + (b.height - a.height) * k - (g - g0))
                    }
                }
            }
            if (gap) warn += "Terrain data does not cover the whole route."
            if (least < 10) err += "The route passes ${least.roundToInt()} m above the ground. Keep at least 10 m."
        }
        warn += "The Mini 2 cannot see obstacles. Check for trees, wires and buildings."
        return CheckResult(err, warn)
    }
}
