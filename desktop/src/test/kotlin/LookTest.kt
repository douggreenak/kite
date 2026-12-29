import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kite.desktop.*
import kotlin.math.*
import kotlin.test.*

class LookTest {
    private val tmp = kotlin.io.path.createTempDirectory("look").toFile()
    @AfterTest fun end() { tmp.deleteRecursively() }
    private fun bytes(n: Int, f: ByteBuffer.() -> Unit) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).apply(f).array()

    /** A flat square 10 m wide on the ground, with a picture that is red, green, blue and white in its corners. */
    private fun square(): File {
        val i = java.awt.image.BufferedImage(64, 64, 1); for (y in 0..63) for (x in 0..63) i.setRGB(x, y, if (y < 32) (if (x < 32) 0xFF0000 else 0x00FF00) else if (x < 32) 0x0000FF else 0xFFFFFF); val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(i, "png", it) }.toByteArray()
        val body = bytes(48 + 32 + 12) { listOf(0f, 10f, 0f, 10f, 10f, 0f, 10f, 0f, 0f, 0f, 0f, 0f).forEach(::putFloat); listOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f).forEach(::putFloat); listOf(0, 1, 2, 0, 2, 3).forEach { putShort(it.toShort()) } } + png
        val j = """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0,"translation":[100,0,0]}],"meshes":[{"primitives":[{"attributes":{"POSITION":0,"TEXCOORD_0":1},"indices":2,"material":0}]}],"materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],"textures":[{"source":0}],"images":[{"bufferView":3,"mimeType":"image/png"}],"accessors":[{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3"},{"bufferView":1,"componentType":5126,"count":4,"type":"VEC2"},{"bufferView":2,"componentType":5123,"count":6,"type":"SCALAR"}],"bufferViews":[{"byteLength":48},{"byteOffset":48,"byteLength":32},{"byteOffset":80,"byteLength":12},{"byteOffset":92,"byteLength":${png.size}}],"buffers":[{"byteLength":${body.size}}]}""".let { it + " ".repeat((4 - it.length % 4) % 4) }.toByteArray()
        return File(tmp, "m.glb").apply { writeBytes(bytes(20) { putInt(0x46546C67); putInt(2); putInt(28 + j.size + body.size); putInt(j.size); putInt(0x4E4F534A) } + j + bytes(8) { putInt(body.size); putInt(0x4E4942) } + body) }
    }

    @Test fun drawsAModelTheRightWayRound() { val m = Mesh.read(square()); assertEquals(2, m.triangles); assertEquals(105.0, m.middle.x, 1e-6); assertTrue(m.tall)
        for (fine in listOf(false, true)) { val p = IntArray(200 * 100); m.draw(Eye.from(m.middle + V3(0.0, -.01, 14.0), m.middle, .8, m.up), 200, 100, fine, p); fun at(x: Int, y: Int) = p[y * 200 + x] and 0xFFFFFF
            assertEquals(0xFF0000, at(85, 35)); assertEquals(0x00FF00, at(115, 35)); assertEquals(0x0000FF, at(85, 65)); assertEquals(0xFFFFFF, at(115, 65)); assertEquals(0x0F1720, at(5, 50)) } }

    @Test fun measuresWhatIsClicked() { val m = Mesh.read(square()); val e = Eye.from(m.middle + V3(3.0, -12.0, 9.0), m.middle, .8, m.up)
        val want = listOf(V3(101.0, 1.0, 0.0), V3(109.0, 1.0, 0.0), V3(109.0, 9.0, 0.0), V3(101.0, 9.0, 0.0)); val got = want.map { p -> val (x, y) = e.place(p, 800, 600)!!; m.hit(e.at, e.ray(x, y, 800, 600))!! }
        got.zip(want).forEach { (a, b) -> assertTrue((a - b).length < 1e-3, "$a not $b") }; assertTrue("64.0 m²" in measured(got, true, true)!!); assertTrue("Total: 24.00 m" in measured(got, false, true)!!); assertNull(m.hit(e.at, V3(0.0, 0.0, 1.0))); assertNull(measured(got.take(2), true, true)) }

    @Test fun turningAndMovingKeepTheirPlace() { val e = Eye.from(V3(4.0, -9.0, 6.0), V3(1.0, 2.0, 3.0), 1.0, V3(0.0, 0.0, 1.0)); assertTrue((e.at - V3(4.0, -9.0, 6.0)).length < 1e-9); val (x, y) = e.place(e.on, 640, 480)!!; assertEquals(320.0, x, 1e-6); assertEquals(240.0, y, 1e-6)
        val t = e.turned(.7, .2); assertEquals(e.away, (t.at - t.on).length, 1e-9); val s = e.slide(.1, 0.0).place(e.on, 640, 480)!!; assertEquals(320 + 48.0, s.first, .5); assertNull(e.place(e.at - e.ahead, 640, 480)) }

    private fun splats(vararg s: FloatArray): File { val names = listOf("x", "y", "z", "f_dc_0", "f_dc_1", "f_dc_2", "opacity", "scale_0", "scale_1", "scale_2", "rot_0", "rot_1", "rot_2", "rot_3")
        return File(tmp, "s.ply").apply { writeBytes("ply\nformat binary_little_endian 1.0\ncomment test\nelement vertex ${s.size}\n${names.joinToString("") { "property float $it\n" }}end_header\n".toByteArray() + bytes(s.size * 56) { s.forEach { it.forEach(::putFloat) } }) } }
    /** Its place, its colour as red, green and blue, and how long it is on each axis. */
    private fun blob(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, sx: Float, sy: Float, sz: Float) = floatArrayOf(x, y, z, (r - .5f) / .28209f, (g - .5f) / .28209f, (b - .5f) / .28209f, 8f, ln(sx), ln(sy), ln(sz), 1f, 0f, 0f, 0f)

    @Test fun nearSplatsHideFarOnesAndKeepTheirShape() { val s = Splats.read(splats(blob(0f, 5f, 0f, 1f, 0f, 0f, .5f, .5f, .5f), blob(0f, 0f, 0f, 0f, 1f, 0f, 2f, .1f, .2f))); assertEquals(2, s.count); val p = IntArray(200 * 100)
        fun look(y: Double): (Int, Int) -> Triple<Int, Int, Int> { s.draw(Eye.from(V3(0.0, y, 0.0), V3(0.0, 0.0, 0.0), .8, V3(0.0, 0.0, 1.0)), 200, 100, true, p); return { x, q -> val c = p[q * 200 + x]; Triple(c shr 16 and 255, c shr 8 and 255, c and 255) } }
        val a = look(-20.0); assertTrue(a(100, 50).let { it.second > 230 && it.first < 30 }, "${a(100, 50)}"); assertTrue(a(115, 50).second > 80, "it should be wide"); assertTrue(a(100, 62).second < 40, "it should not be tall: ${a(100, 62)}")
        val b = look(20.0); assertTrue(b(100, 50).let { it.first > 230 && it.second < 40 }, "from behind the red one is in front: ${b(100, 50)}") }

    @Test fun badFilesAreExplained() { val f = File(tmp, "x.ply").apply { writeText("hello\nthere\n") }; assertFailsWith<Exception> { Splats.read(f) }; val g = File(tmp, "x.glb").apply { writeBytes(ByteArray(40)) }; assertTrue("GLB" in assertFailsWith<Exception> { Mesh.read(g) }.message!!)
        val o = File(tmp, "m.obj").apply { writeText("mtllib ../../secret.mtl\nv 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n") }; assertFailsWith<Exception> { Mesh.read(o) }; o.writeText("v 0 0 0\nv 1 0 0\nv 0 1 0\nv 1 1 0\nf 1 2 4 3\n"); assertEquals(2, Mesh.read(o).triangles) }
}
