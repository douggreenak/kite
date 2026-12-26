package kite.core

import kotlin.math.*
import kotlinx.serialization.Serializable

/** A position in degrees, WGS84. */
@Serializable
data class GeoPoint(val lat: Double, val lon: Double)

/** Metres east and north of some origin. */
data class Vec2(val e: Double, val n: Double) {
    operator fun plus(o: Vec2) = Vec2(e + o.e, n + o.n)
    operator fun minus(o: Vec2) = Vec2(e - o.e, n - o.n)
    operator fun times(k: Double) = Vec2(e * k, n * k)
    infix fun dot(o: Vec2) = e * o.e + n * o.n
    val length: Double get() = hypot(e, n)
}

/** Flat local coordinates. Accurate to centimetres over the few kilometres a Mini 2 can cover. */
class LocalFrame(private val origin: GeoPoint) {
    private val s2 = sin(origin.lat * PI / 180).pow(2)
    private val w = 1 - 0.00669437999014 * s2
    private val mPerLat = 6378137.0 * (1 - 0.00669437999014) / w.pow(1.5) * PI / 180
    private val mPerLon = 6378137.0 / sqrt(w) * cos(origin.lat * PI / 180) * PI / 180
    fun toLocal(p: GeoPoint) = Vec2(wrapDeg(p.lon - origin.lon) * mPerLon, (p.lat - origin.lat) * mPerLat)
    fun toGeo(v: Vec2) = GeoPoint(origin.lat + v.n / mPerLat, wrapDeg(origin.lon + v.e / mPerLon))
}

/** Wraps an angle to -180 up to 180. */
fun wrapDeg(a: Double): Double {
    val r = ((a + 180) % 360 + 360) % 360 - 180
    return if (r == -180.0 && a > 0) 180.0 else r
}

/** Compass bearing of a direction: 0 is north, 90 is east. */
fun Vec2.bearing(): Double = wrapDeg(atan2(e, n) * 180 / PI)

/** One metre along a compass heading. */
fun headingVector(deg: Double) = Vec2(sin(deg * PI / 180), cos(deg * PI / 180))

fun distance(a: GeoPoint, b: GeoPoint): Double = LocalFrame(a).toLocal(b).length
fun bearing(a: GeoPoint, b: GeoPoint): Double = LocalFrame(a).toLocal(b).bearing()

object Areas {
    /** Rectangle with [a] and [b] as opposite corners, sides running along compass bearing [rotationDeg]. */
    fun rectangle(a: GeoPoint, b: GeoPoint, rotationDeg: Double): List<GeoPoint> {
        val f = LocalFrame(a)
        val d = f.toLocal(b)
        val r = rotationDeg * PI / 180
        val u = Vec2(cos(r), -sin(r))
        val v = Vec2(sin(r), cos(r))
        val du = u * (d dot u)
        val dv = v * (d dot v)
        return listOf(Vec2(0.0, 0.0), du, du + dv, dv).map(f::toGeo)
    }

    fun squareMetres(p: List<GeoPoint>): Double {
        if (p.size < 3) return 0.0
        val f = LocalFrame(p[0])
        val q = p.map(f::toLocal)
        return abs(q.indices.sumOf { i -> val j = (i + 1) % q.size; q[i].e * q[j].n - q[j].e * q[i].n }) / 2
    }

    /** True when two non-adjacent edges cross, which makes the inside ambiguous. */
    fun selfIntersects(p: List<GeoPoint>): Boolean {
        if (p.size < 4) return false
        val f = LocalFrame(p[0]); val q = p.map(f::toLocal); val n = q.size
        fun side(a: Vec2, b: Vec2, c: Vec2) = (b.e - a.e) * (c.n - a.n) - (b.n - a.n) * (c.e - a.e)
        for (i in 0 until n) for (j in i + 2 until n) {
            if (i == 0 && j == n - 1) continue
            val a = q[i]; val b = q[i + 1]; val c = q[j]; val d = q[(j + 1) % n]
            if (side(a, b, c) * side(a, b, d) < 0 && side(c, d, a) * side(c, d, b) < 0) return true
        }
        return false
    }
}
