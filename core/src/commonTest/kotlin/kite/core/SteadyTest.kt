package kite.core
import kotlin.math.*
import kotlin.random.Random
import kotlin.test.*

class SteadyTest {
    private fun scene(x: Double, y: Double) = 128 + 50 * sin(x * .21 + sin(y * .13)) + 40 * sin(y * .27 + x * .07) + 25 * sin((x - y) * .43)
    @Test fun takesOutShakeAndKeepsTheDrift() {
        val r = Random(3); val s = Steady(); val n = 60; val at = (0 until n).map { Vec2(it * .6 + r.nextDouble(-2.0, 2.0), r.nextDouble(-1.5, 1.5)) }
        for (p in at) s.add(ByteArray(Steady.W * Steady.H) { i -> (scene(i % Steady.W - p.e, i / Steady.W - p.n) + r.nextDouble(-6.0, 6.0)).toInt().coerceIn(0, 255).toByte() })
        assertEquals(n, s.count); fun shake(l: List<Vec2>) = (1 until l.size - 1).map { (l[it + 1] - l[it] - (l[it] - l[it - 1])).length }.average()
        val after = at.mapIndexed { i, p -> val m = s.move(i); Vec2(p.e + m.e * Steady.W, p.n + m.n * Steady.H) }
        assertTrue(shake(after) < shake(at) / 5, "${shake(at)} became ${shake(after)}"); assertTrue(abs(after.last().e - after.first().e - .6 * n) < 5)
    }
    @Test fun leavesPlainPicturesAlone() { val s = Steady(); repeat(5) { s.add(ByteArray(Steady.W * Steady.H) { 90 }) }; for (i in 0..4) assertTrue(s.move(i).length <= .1) }
    @Test fun everyModeHasADrawing() { for (l in CaptureGroup.entries.map(Glyphs::of) + Capture.entries.map(Glyphs::of) + QuickShot.entries.map(Glyphs::of) + Hyperlapse.entries.map(Glyphs::of) + Panorama.entries.map(Glyphs::of)) { assertTrue(l.isNotEmpty()); assertTrue(l.flatten().all { it.e in 0.5..23.5 && it.n in 0.5..23.5 }, "$l") } }
}
