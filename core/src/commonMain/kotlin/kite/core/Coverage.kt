package kite.core

import kotlin.math.*

/** Where a photo was taken and which way the camera pointed. Height is above the ground below it. */
data class Shot(val position: GeoPoint, val height: Double, val heading: Double, val pitch: Double)

/** How many photos see each patch of ground. The ground is treated as flat, so hills make this approximate. */
class Coverage(val area: List<GeoPoint>, shots: List<Shot>, cellsAcross: Int = 40) {
    private val frame = LocalFrame(area[0])
    private val poly = area.map(frame::toLocal)
    private val west = poly.minOf { it.e }; private val south = poly.minOf { it.n }
    val step = max(1.0, max(poly.maxOf { it.e } - west, poly.maxOf { it.n } - south) / cellsAcross)
    val cols = ceil((poly.maxOf { it.e } - west) / step).toInt().coerceAtLeast(1)
    val rows = ceil((poly.maxOf { it.n } - south) / step).toInt().coerceAtLeast(1)
    /** Photos seeing each cell, row by row from the south-west, or -1 outside the area. */
    val counts = IntArray(rows * cols)

    init {
        val at = shots.map { frame.toLocal(it.position) }
        for (i in counts.indices) {
            val p = centre(i)
            counts[i] = if (!inside(p)) -1 else shots.indices.count { sees(shots[it], p - at[it]) }
        }
    }

    private fun centre(i: Int) = Vec2(west + (i % cols + 0.5) * step, south + (i / cols + 0.5) * step)
    private fun inside(p: Vec2): Boolean {
        var c = false
        for (i in poly.indices) { val a = poly[i]; val b = poly[(i + 1) % poly.size]
            if ((a.n > p.n) != (b.n > p.n) && p.e < (b.e - a.e) * (p.n - a.n) / (b.n - a.n) + a.e) c = !c }
        return c
    }
    private fun sees(s: Shot, r: Vec2): Boolean {
        val hd = s.heading * PI / 180; val x = r dot Vec2(cos(hd), -sin(hd)); val y = r dot Vec2(sin(hd), cos(hd))
        val p = -s.pitch * PI / 180; val depth = y * cos(p) + s.height * sin(p); val v = y * sin(p) - s.height * cos(p)
        return depth > 0.1 && abs(x / depth) <= Mini2Camera.WIDTH_PER_M / 2 && abs(v / depth) <= Mini2Camera.DEPTH_PER_M / 2
    }

    fun corners(i: Int): List<GeoPoint> { val c = centre(i); val h = step / 2; return listOf(Vec2(-h, -h), Vec2(h, -h), Vec2(h, h), Vec2(-h, h)).map { frame.toGeo(c + it) } }

    /** Share of the area seen by at least [GOOD] photos. */
    val good: Double get() { val i = counts.count { it >= 0 }; return if (i == 0) 0.0 else counts.count { it >= GOOD }.toDouble() / i }

    /** A box around everything seen too few times, ready to fly again. Null when nothing is weak. */
    fun gaps(): List<GeoPoint>? {
        val weak = counts.indices.filter { counts[it] in 0 until GOOD }.map(::centre)
        if (weak.isEmpty()) return null
        val h = step / 2
        val e0 = weak.minOf { it.e } - h; val e1 = weak.maxOf { it.e } + h; val n0 = weak.minOf { it.n } - h; val n1 = weak.maxOf { it.n } + h
        return listOf(Vec2(e0, n0), Vec2(e1, n0), Vec2(e1, n1), Vec2(e0, n1)).map(frame::toGeo)
    }

    companion object { const val GOOD = 5 }
}
