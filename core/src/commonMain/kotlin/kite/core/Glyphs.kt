package kite.core
import kotlin.math.*

/** Small line drawings for the camera modes, so both phones show the same ones. Each is a set of lines on a square of 24 by 24, with y downwards. */
object Glyphs {
    private fun line(vararg v: Double) = (v.indices step 2).map { Vec2(v[it], v[it + 1]) }
    private fun arc(x: Double, y: Double, rx: Double, ry: Double = rx, from: Double = 0.0, to: Double = 360.0) = (0..28).map { val a = (from + (to - from) * it / 28) * PI / 180; Vec2(x + rx * cos(a), y + ry * sin(a)) }
    private fun box(l: Double, t: Double, r: Double, b: Double) = line(l, t, r, t, r, b, l, b, l, t)
    /** A line from a to b with a head at b. */
    private fun arrow(ax: Double, ay: Double, bx: Double, by: Double, s: Double = 3.5): List<List<Vec2>> { val a = atan2(by - ay, bx - ax); return listOf(line(ax, ay, bx, by), line(bx + s * cos(a + 2.5), by + s * sin(a + 2.5), bx, by, bx + s * cos(a - 2.5), by + s * sin(a - 2.5))) }
    private val camera = listOf(line(3.0, 7.0, 7.5, 7.0, 9.0, 4.5, 15.0, 4.5, 16.5, 7.0, 21.0, 7.0, 21.0, 19.0, 3.0, 19.0, 3.0, 7.0), arc(12.0, 13.0, 3.8))
    private val person = listOf(arc(12.0, 18.5, 1.6))

    fun of(g: CaptureGroup) = of(when (g) { CaptureGroup.PHOTO -> Capture.PHOTO; CaptureGroup.VIDEO -> Capture.VIDEO; CaptureGroup.QUICKSHOT -> Capture.QUICKSHOT; CaptureGroup.HYPERLAPSE -> Capture.HYPERLAPSE; CaptureGroup.PANORAMA -> Capture.PANORAMA })
    fun of(c: Capture): List<List<Vec2>> = when (c) {
        Capture.PHOTO -> camera
        Capture.BRACKET -> listOf(box(3.0, 9.0, 15.0, 20.0), line(6.0, 9.0, 6.0, 6.5, 18.0, 6.5, 18.0, 17.0, 15.0, 17.0), line(9.0, 6.5, 9.0, 4.0, 21.0, 4.0, 21.0, 14.0, 18.0, 14.0))
        Capture.TIMED -> listOf(arc(12.0, 13.0, 8.0), line(12.0, 8.5, 12.0, 13.0, 15.5, 15.0), line(9.5, 2.5, 14.5, 2.5))
        Capture.VIDEO -> listOf(box(2.5, 6.5, 15.5, 17.5), line(15.5, 11.0, 21.5, 7.5, 21.5, 16.5, 15.5, 13.0))
        Capture.QUICKSHOT -> listOf(line(13.5, 2.5, 5.0, 13.5, 11.0, 13.5, 10.0, 21.5, 19.0, 10.0, 13.0, 10.0, 13.5, 2.5))
        Capture.HYPERLAPSE -> listOf(arc(12.0, 12.0, 9.0, from = -60.0, to = 240.0), line(12.0, 7.0, 12.0, 12.0, 15.5, 14.0)) + listOf(line(16.0, 1.5, 16.5, 4.2, 13.8, 5.2))
        Capture.PANORAMA -> of(Panorama.WIDE)
    }
    fun of(q: QuickShot): List<List<Vec2>> = when (q) {
        QuickShot.DRONIE -> person + arrow(13.5, 15.5, 20.0, 5.0) + listOf(line(4.0, 21.0, 20.0, 21.0))
        QuickShot.ROCKET -> person + arrow(12.0, 14.5, 12.0, 3.0) + listOf(line(4.0, 21.0, 20.0, 21.0))
        QuickShot.CIRCLE -> listOf(arc(12.0, 13.0, 1.6), arc(12.0, 13.0, 9.0, 5.0, -50.0, 270.0), line(9.0, 5.5, 12.0, 8.0, 9.0, 10.5))
        QuickShot.HELIX -> listOf(arc(12.0, 20.0, 1.4), (0..56).map { val s = it / 56.0; val a = -PI / 2 + s * 4 * PI; Vec2(12 + (2.5 + 7 * s) * cos(a), 16.5 - 11 * s + (1 + 1.6 * s) * sin(a)) })
        QuickShot.BOOMERANG -> listOf(arc(12.0, 9.0, 1.6), arc(12.0, 11.0, 7.0, 9.0, 60.0, 385.0), line(15.0, 16.0, 18.6, 14.6, 20.6, 18.0))
    }
    fun of(h: Hyperlapse): List<List<Vec2>> = when (h) {
        Hyperlapse.STILL -> listOf(arc(12.0, 12.0, 8.5), line(12.0, 6.5, 12.0, 12.0, 16.0, 14.0))
        Hyperlapse.CIRCLE -> of(QuickShot.CIRCLE)
        Hyperlapse.FORWARD -> arrow(12.0, 20.0, 12.0, 4.0, 5.0) + listOf(line(4.0, 21.0, 8.0, 9.0), line(20.0, 21.0, 16.0, 9.0))
        Hyperlapse.RISE -> arrow(12.0, 18.0, 12.0, 3.5, 5.0) + listOf(line(4.0, 21.0, 20.0, 21.0))
    }
    fun of(p: Panorama): List<List<Vec2>> = when (p) {
        Panorama.VERTICAL -> listOf(box(8.0, 2.5, 16.0, 21.5), line(8.0, 8.8, 16.0, 8.8), line(8.0, 15.2, 16.0, 15.2))
        Panorama.WIDE -> listOf(box(3.0, 4.5, 21.0, 19.5), line(9.0, 4.5, 9.0, 19.5), line(15.0, 4.5, 15.0, 19.5), line(3.0, 9.5, 21.0, 9.5), line(3.0, 14.5, 21.0, 14.5))
        Panorama.HALF -> listOf(arc(12.0, 18.0, 10.0, 12.0, 180.0, 360.0) + arc(12.0, 18.0, 4.5, 5.5, 360.0, 180.0) + line(2.0, 18.0), line(12.0, 6.0, 12.0, 12.5), line(5.0, 9.5, 8.8, 14.1), line(19.0, 9.5, 15.2, 14.1))
        Panorama.SPHERE -> listOf(arc(12.0, 12.0, 9.5), arc(12.0, 12.0, 4.2, 9.5), arc(12.0, 12.0, 9.5, 3.5))
    }
}
