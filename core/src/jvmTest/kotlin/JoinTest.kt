import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kite.core.*
import kotlin.math.*
import kotlin.random.Random
import kotlin.test.*

class JoinTest {
    private fun save(p: Pixels, name: String) { val d = System.getenv("KITE_JOIN_OUT")?.let(::File) ?: return; d.mkdirs(); val b = BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_RGB); b.setRGB(0, 0, p.width, p.height, p.argb, 0, p.width); ImageIO.write(b, "png", File(d, "$name.png")) }
    private fun shots(p: Panorama, wrong: Double, seed: Int): Pair<List<PanoPhoto>, List<Pixels>> { val r = Random(seed); fun e() = (r.nextDouble() * 2 - 1) * wrong
        val l = p.aims.map { (y, q) -> Triple(30 + y, q, 1 + e() / 12) }
        return l.map { (y, q, _) -> PanoPhoto(wrapDeg(y + e()), q + e() / 2, 0.0, 800, 600, 24.0) } to l.map { (y, q, b) -> SimScene.photo(800, 600, y, q, Vec2(0.0, 0.0), 40.0, b) } }
    private fun join(s: Pair<List<PanoPhoto>, List<Pixels>>, width: Int) = PanoramaJoin(s.first, { i, w -> val p = s.second[i]; if (w >= p.width) p else { val h = w * p.height / p.width; Pixels(w, h, IntArray(w * h) { k -> p.argb[(k / w * p.height / h) * p.width + k % w * p.width / w] }) } }, {}).run(width)

    /** How far the result is from the truth, in brightness, after allowing for the whole picture being turned slightly. */
    private fun off(a: Pixels, b: Pixels): Double = (-12..12).minOf { d -> (-6..6 step 2).minOf { v -> var s = 0.0; var n = 0
        for (y in a.height / 5 until a.height * 4 / 5 step 7) for (x in 20 until a.width - 20 step 7) { val p = a.argb[y * a.width + x]; val q = b.argb[(y + v).coerceIn(0, b.height - 1) * b.width + (x + d + b.width) % b.width]; for (c in listOf(0, 8, 16)) { s += abs((p shr c and 255) - (q shr c and 255)); n++ } }; s / n } }

    @Test fun joinsASphere() {
        val r = join(shots(Panorama.SPHERE, 2.5, 5), 2048); assertNull(r.problem); assertTrue(r.sphere); val p = r.picture!!; assertEquals(2, p.width / p.height); save(p, "sphere")
        val want = SimScene.around(p.width, p.height, 30.0, 360.0, 90.0, -90.0, Vec2(0.0, 0.0), 40.0); save(want, "sphere-true")
        val e = off(p, want); println("sphere is off by $e"); assertTrue(e < 12, "off by $e")
    }
    @Test fun joinsWideAndHalfPanoramas() {
        for (k in listOf(Panorama.WIDE, Panorama.HALF)) { val r = join(shots(k, 2.0, 9), 4096); assertNull(r.problem, "$k"); assertFalse(r.sphere); val p = r.picture!!; save(p, k.name.lowercase()); println("$k ${p.width} x ${p.height}")
            assertTrue(p.argb.all { it ushr 24 == 255 }, "$k has holes"); assertTrue(p.width > p.height) }
    }
    @Test fun joinsAVerticalPanorama() { val r = join(shots(Panorama.VERTICAL, 1.5, 4), 4096); assertNull(r.problem); assertFalse(r.sphere); val p = r.picture!!; save(p, "vertical"); println("vertical ${p.width} x ${p.height}"); assertTrue(p.height > p.width); assertTrue(p.argb.all { it ushr 24 == 255 }, "it has holes") }
    @Test fun refusesPhotosThatDoNotBelongTogether() {
        val s = shots(Panorama.WIDE, 0.0, 1)
        val mixed = s.first to s.second.mapIndexed { i, _ -> val r = Random(i); Pixels(800, 600, IntArray(480_000).also { a -> var v = 0; for (k in a.indices) { if (k % 9 == 0) v = r.nextInt(256); a[k] = v * 0x10101 } }) }
        assertNotNull(join(mixed, 2048).problem); assertNotNull(join(s.first.take(1) to s.second.take(1), 2048).problem)
    }
    @Test fun readsWhereAPhotoPointed() {
        val b = BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB); val o = java.io.ByteArrayOutputStream(); ImageIO.write(b, "jpg", o)
        assertNull(PhotoTags.read(o.toByteArray())); val t = PhotoTags.read(PhotoTags.aimed(o.toByteArray(), -123.4, -30.5))!!
        assertEquals(-123.4, t.yaw); assertEquals(-30.5, t.pitch); assertEquals(400, t.width); assertEquals(300, t.height)
        assertEquals(400, ImageIO.read(PhotoTags.asSphere(o.toByteArray(), 400, 200).inputStream()).width)
    }
    @Test fun marksLostHighlights() { val m = glare(IntArray(64) { if (it < 32) -1 else 0xFFFAF9FA.toInt() }, 8); assertEquals(16, m.count { it != 0 }); assertTrue((32 until 64).all { m[it] == 0 }) }
    @Test fun countsBrightness() { val h = histogram(IntArray(100) { if (it < 75) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }); assertEquals(1f, h.first()); assertEquals(1f / 3, h.last(), .01f) }
}
