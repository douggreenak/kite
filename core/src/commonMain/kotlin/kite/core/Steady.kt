package kite.core
import kotlin.math.*

/**
 * Takes the shake out of a hyperlapse. Give it every picture in turn as [W] by [H] grey levels, then ask how far to move each one.
 * The pictures are drawn [ZOOM] times as large, so that moving them never shows an edge.
 */
class Steady {
    private val x = mutableListOf<Double>(); private val y = mutableListOf<Double>(); private var last: ByteArray? = null
    val count: Int get() = x.size

    fun add(grey: ByteArray) {
        val a = last; last = grey
        if (a == null) { x += 0.0; y += 0.0; return }
        var best = Double.MAX_VALUE; var bx = 0; var by = 0
        for (dy in -REACH..REACH) for (dx in -REACH..REACH) { val e = off(a, grey, dx, dy) + (dx * dx + dy * dy) * .001; if (e < best) { best = e; bx = dx; by = dy } }
        // Better than a whole pixel: the lowest point of a curve through the three nearest.
        fun fine(l: Double, r: Double): Double { val c = l + r - 2 * best; return if (c < 1e-9) 0.0 else ((l - r) / (2 * c)).coerceIn(-.5, .5) }
        val fx = if (abs(bx) == REACH) 0.0 else fine(off(a, grey, bx - 1, by), off(a, grey, bx + 1, by)); val fy = if (abs(by) == REACH) 0.0 else fine(off(a, grey, bx, by - 1), off(a, grey, bx, by + 1))
        x += x.last() + (bx + fx) / W; y += y.last() + (by + fy) / H
    }
    /** How different the two are when what was in [a] has moved by this much in [b]. */
    private fun off(a: ByteArray, b: ByteArray, dx: Int, dy: Int): Double { var s = 0.0; var n = 0
        for (r in REACH until H - REACH step 2) for (c in REACH until W - REACH step 2) { val d = (a[r * W + c].toInt() and 255) - (b[(r + dy) * W + c + dx].toInt() and 255); s += min(d * d, 1600); n++ }
        return s / n }

    /** How far to move picture [i], as parts of its width and height. */
    fun move(i: Int): Vec2 = Vec2(smooth(x, i) - x[i], smooth(y, i) - y[i]).let { Vec2(it.e.coerceIn(-EDGE, EDGE), it.n.coerceIn(-EDGE, EDGE)) }
    // The same reach on both sides, so that a steady drift is left alone right up to the ends.
    private fun smooth(l: List<Double>, i: Int): Double { val r = min(20, min(i, l.lastIndex - i)); var s = 0.0; var w = 0.0; for (k in -r..r) { val g = exp(-k * k / 128.0); s += l[i + k] * g; w += g }; return s / w }

    companion object { const val W = 160; const val H = 90; const val REACH = 8; const val EDGE = .04; const val ZOOM = 1 / (1 - 2 * EDGE) }
}
