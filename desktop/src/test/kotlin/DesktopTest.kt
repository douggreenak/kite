import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.util.zip.*
import javax.imageio.ImageIO
import kite.core.*
import kite.desktop.*
import kotlin.test.*

class DesktopTest {
    private val tmp = Files.createTempDirectory("kite").toFile()
    @AfterTest fun clean() { tmp.deleteRecursively() }
    private fun photo(f: File, seed: Int, blur: Boolean = false): File { f.parentFile.mkdirs(); val i = BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB); val r = java.util.Random(seed.toLong())
        for (y in 0 until 300) for (x in 0 until 400) i.setRGB(x, y, if (blur) Color(100 + x / 8, 100, 100).rgb else Color(r.nextInt(255), r.nextInt(255), r.nextInt(255)).rgb); ImageIO.write(i, "jpg", f); return f }

    @Test fun importKeepsPhotosWithTheSameName() {
        photo(File(tmp, "card/100/DJI_0001.JPG"), 1); photo(File(tmp, "card/101/DJI_0001.JPG"), 2); File(tmp, "card/100/._DJI_0001.JPG").writeText("x")
        val found = PhotoImport.find(File(tmp, "card")); assertEquals(2, found.size); val into = File(tmp, "p")
        assertEquals(ImportResult(2, 0, emptyList()), PhotoImport.copy(found, into) {}); assertEquals(2, into.listFiles()!!.size)
        assertEquals(ImportResult(0, 2, emptyList()), PhotoImport.copy(found, into) {}); assertEquals(2, PhotoImport.find(File(tmp, "card")).size)
    }
    @Test fun flagsBlur() { val p = (1..6).map { PhotoImport.read(photo(File(tmp, "$it.jpg"), it, it == 6)) }; assertEquals(setOf("6.jpg"), review(p, emptyList()).blurry) }
    @Test fun rejectsUnsafeZip() { val z = File(tmp, "a.zip"); ZipOutputStream(z.outputStream()).use { it.putNextEntry(ZipEntry("../../bad.txt")); it.write(1) }; assertFailsWith<EngineError> { Node.unzip(z, File(tmp, "out")) }; assertFalse(File(tmp.parentFile, "bad.txt").exists()) }
    @Test fun projectsSurviveAndDoNotCollide() { val l = Library(tmp); val a = l.create("Hill/1"); val b = l.create("Hill/1"); assertNotEquals(a, b); l.save(a, l.load(a)!!.copy(built = true)); assertTrue(l.load(a)!!.built); assertEquals(2, l.list().size) }
    @Test fun mapRoundTrip() { val m = MapState().apply { size = androidx.compose.ui.geometry.Size(800f, 600f) }; val p = GeoPoint(64.84, -147.72); val q = m.toGeo(m.toScreen(p)); assertTrue(distance(p, q) < 0.5); m.zoomAt(m.toScreen(p), 2.0); assertTrue(distance(p, m.toGeo(m.toScreen(p))) < 0.5) }
    @Test fun viewerNeedsTheSecret() { val f = File(tmp, "m.glb").apply { writeText("model") }; val u = Viewer.address(f); assertTrue("Measure" in URI(u).toURL().readText())
        assertEquals("model", URI(u.replace("index.html?model=", "model/")).toURL().readText()); assertFails { URI(u.replace(Regex("(:\\d+/)[^/]+"), "$1wrong")).toURL().readText() } }

    // ---- Splats and the two modes ----
    private fun lens(kind: String, vararg v: Pair<String, Double>, w: Int = 400, h: Int = 300) = Lens(kotlinx.serialization.json.buildJsonObject { put("projection_type", kotlinx.serialization.json.JsonPrimitive(kind)); put("width", kotlinx.serialization.json.JsonPrimitive(w)); put("height", kotlinx.serialization.json.JsonPrimitive(h)); v.forEach { put(it.first, kotlinx.serialization.json.JsonPrimitive(it.second)) } })

    @Test fun straighteningPutsPointsWhereTheLensSays() {
        for (l in listOf(lens("perspective", "focal" to 0.8, "k1" to -0.08, "k2" to 0.02), lens("brown", "focal_x" to 0.9, "focal_y" to 0.9, "c_x" to 0.01, "c_y" to -0.008, "k1" to -0.1, "k2" to 0.02, "p1" to 0.002, "p2" to -0.001), lens("fisheye", "focal" to 0.5, "k1" to 0.01))) {
            // Draw a dot where the bent photo would show a known ray, straighten, and look for it where a straight camera would.
            for ((x, y) in listOf(0.0 to 0.0, 0.2 to 0.1, -0.25 to 0.15, 0.1 to -0.2)) {
                val o = DoubleArray(2); l.bend(x, y, o); val i = BufferedImage(1600, 1200, BufferedImage.TYPE_INT_RGB); val g = i.createGraphics(); g.color = Color.WHITE
                g.fill(java.awt.geom.Ellipse2D.Double(o[0] * 1600 + 800 - 12, o[1] * 1600 + 600 - 12, 24.0, 24.0)); g.dispose(); val f = File(tmp, "dot.jpg"); Cameras.jpeg(i, f)
                val s = Cameras.straighten(f, l, 400); assertEquals(400, s.width); var sx = 0.0; var sy = 0.0; var n = 0.0
                for (b in 0 until s.height) for (a in 0 until s.width) { val c = (s.getRGB(a, b) and 255).let { if (it > 60) it.toDouble() else 0.0 }; sx += (a + .5) * c; sy += (b + .5) * c; n += c }
                assertEquals(x * l.straight * 400 + 200, sx / n, 0.5, "${l.kind} $x,$y"); assertEquals(y * l.straight * 400 + 150, sy / n, 0.5)
            }
            // No empty corners.
            val white = BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { color = Color.WHITE; fillRect(0, 0, 400, 300); dispose() } }; val f = File(tmp, "w.jpg"); Cameras.jpeg(white, f); val s = Cameras.straighten(f, l, 400)
            for ((a, b) in listOf(0 to 0, 399 to 0, 0 to 299, 399 to 299)) assertTrue((s.getRGB(a, b) and 255) > 240); assertTrue(l.straight < l.fx * 1.6, "${l.kind} lost too much: ${l.straight}")
        }
        assertFailsWith<EngineError> { lens("spherical") }
    }
    @Test fun cameraPositionsAgree() {
        val s = Shot3("a", lens("perspective", "focal" to 1.0), doubleArrayOf(0.3, -1.2, 0.7), doubleArrayOf(1.0, 2.0, 3.0)); val p = DoubleArray(3) { s.at[it] + 5 * s.ahead[it] }
        val c = DoubleArray(3) { r -> (0..2).sumOf { s.m[r * 3 + it] * p[it] } + s.move[r] }; assertEquals(0.0, c[0], 1e-9); assertEquals(0.0, c[1], 1e-9); assertEquals(5.0, c[2], 1e-9); assertEquals(1.0, s.quaternion.sumOf { it * it }, 1e-9)
    }
    @Test fun findsUpFromHandheldPhotos() {
        // Cameras walk around a subject, held level but tilted a little, in a world leaning over at an odd angle.
        val lean = Shot3("w", lens("perspective", "focal" to 1.0), doubleArrayOf(1.1, 0.4, -0.6), DoubleArray(3)).m; val truth = doubleArrayOf(lean[2], lean[5], lean[8])
        for (arc in listOf(360, 40)) {
            val shots = (0 until 12).joinToString(",") { i -> val t = Math.toRadians(arc * i / 12.0); val dip = Math.toRadians(-15.0 + i % 3 * 5)
                val ahead = doubleArrayOf(Math.cos(t) * Math.cos(dip), Math.sin(t) * Math.cos(dip), Math.sin(dip)); val right = doubleArrayOf(Math.sin(t), -Math.cos(t), 0.0)
                val down = doubleArrayOf(ahead[1] * right[2] - ahead[2] * right[1], ahead[2] * right[0] - ahead[0] * right[2], ahead[0] * right[1] - ahead[1] * right[0])
                val m = listOf(right, down, ahead).map { v -> DoubleArray(3) { r -> (0..2).sumOf { lean[r * 3 + it] * v[it] } } }
                val c = ((m[0][0] + m[1][1] + m[2][2] - 1) / 2).coerceIn(-1.0, 1.0); val a = Math.acos(c); val k = a / (2 * Math.sin(a)); val rot = listOf((m[2][1] - m[1][2]) * k, (m[0][2] - m[2][0]) * k, (m[1][0] - m[0][1]) * k)
                """"p$i":{"camera":"c","rotation":$rot,"translation":[0,0,0]}""" }
            val points = (0 until 60).joinToString(",") { """"$it":{"coordinates":[$it,0,1],"color":[1,2,3]}""" }
            val c = Cameras("""[{"cameras":{"c":{"projection_type":"perspective","width":4,"height":3,"focal":1.0}},"shots":{$shots},"points":{$points}}]"""); val up = c.up(Mode.OTHER)
            assertTrue((0..2).sumOf { up[it] * truth[it] } > Math.cos(Math.toRadians(if (arc == 360) 2.0 else 12.0)), "arc $arc: ${up.toList()} is not ${truth.toList()}"); assertTrue("DJI" in c.view(Mode.DJI)); assertEquals(listOf(0.0, 0.0, 1.0), c.up(Mode.DJI).toList())
        }
    }
    @Test fun splatKeepsItsRealSize() {
        // Points up to 60 m from a middle far from zero, seen by three cameras.
        val pts = (0 until 200).map { i -> listOf(500 + (i % 20 - 10) * 6.0, -300 + (i / 20 - 5) * 6.0, 40 + i % 3.0) }
        val shots = (1..3).joinToString(",") { n -> """"$n.jpg":{"camera":"c","rotation":[3.0,0.1,$n],"translation":[$n,2,90]}""" }
        val points = pts.withIndex().joinToString(",") { (n, p) -> """"$n":{"coordinates":$p,"color":[1,2,3]}""" }
        val c = Cameras("""[{"cameras":{"c":{"projection_type":"perspective","width":400,"height":300,"focal":0.9}},"shots":{$shots},"points":{$points}}]""")
        (1..3).forEach { photo(File(tmp, "$it.jpg"), it) }; val d = File(tmp, "data"); c.write({ File(tmp, it) }, d, 200, { false }) {}
        val small = File(d, "sparse/0/points3D.txt").readLines().map { l -> l.split(" ").drop(1).take(3).map { it.toDouble() } }; assertTrue(small.flatten().all { kotlin.math.abs(it) < 6 })
        // Each camera must see each shrunken point exactly where it saw the real one.
        val poses = File(d, "sparse/0/images.txt").readLines().filter { it.isNotBlank() }.map { l -> l.split(" ").subList(5, 8).map { it.toDouble() } }
        for ((k, shot) in c.shots.withIndex()) for (n in listOf(0, 77, 199)) {
            val see = { p: List<Double>, t: List<Double> -> List(3) { r -> t[r] + shot.m[r * 3] * p[0] + shot.m[r * 3 + 1] * p[1] + shot.m[r * 3 + 2] * p[2] } }
            val a = see(pts[n], shot.move.toList()); val b = see(small[n], poses[k])
            assertEquals(a[0] / a[2], b[0] / b[2], 1e-9); assertEquals(a[1] / a[2], b[1] / b[2], 1e-9)
        }
        val ply = File(tmp, "a.ply"); val b = java.nio.ByteBuffer.allocate(small.size * 20).order(java.nio.ByteOrder.LITTLE_ENDIAN); small.forEach { p -> b.putFloat(7f); b.putFloat(kotlin.math.ln(c.shrink).toFloat()); p.forEach { b.putFloat(it.toFloat()) } }
        ply.writeBytes("ply\nformat binary_little_endian 1.0\nelement vertex ${small.size}\nproperty float opacity\nproperty float scale_0\nproperty float x\nproperty float y\nproperty float z\nend_header\n".toByteArray() + b.array())
        val out = File(tmp, "b.ply"); c.restore(ply, out); assertEquals(ply.length(), out.length()); val r = java.nio.ByteBuffer.wrap(out.readBytes().takeLast(small.size * 20).toByteArray()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (p in pts) { assertEquals(7f, r.getFloat()); assertEquals(0f, r.getFloat(), 1e-4f); p.forEach { assertEquals(it, r.getFloat().toDouble(), 0.001) } }
    }
    @Test fun knowsDjiPhotosFromOthers() {
        val d = (1..5).map { Photo("d$it", camera = "FC7303") }; val o = (1..5).map { Photo("o$it", camera = "iPhone 15") }
        assertNull(betterMode(d, Mode.DJI)); assertEquals(Mode.DJI, betterMode(d, Mode.OTHER)); assertEquals(Mode.OTHER, betterMode(o, Mode.DJI)); assertNull(betterMode(o, Mode.OTHER)); assertNull(betterMode(emptyList(), Mode.OTHER))
        assertEquals(5, review(o, emptyList(), Mode.DJI).unplaced.size); assertEquals(0, review(o, emptyList(), Mode.OTHER).unplaced.size)
        val l = Library(tmp); val old = l.create("Old"); File(old, "project.json").writeText("""{"name":"Old","created":1,"photos":[],"built":true}"""); assertEquals(Mode.DJI, l.load(old)!!.mode); assertEquals(Mode.OTHER, l.load(l.create("", Mode.OTHER))!!.mode)
    }
    @Test fun importsOtherKindsOfPicture() {
        val i = BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB); File(tmp, "in").mkdirs(); ImageIO.write(i, "png", File(tmp, "in/a.png")); ImageIO.write(i, "png", File(tmp, "in/b.PNG")); photo(File(tmp, "in/c.jpg"), 1); File(tmp, "in/d.heic").writeText("not a picture"); File(tmp, "in/e.txt").writeText("x")
        val f = PhotoImport.findAny(File(tmp, "in")); assertEquals(4, f.size); val c = f.mapNotNull { PhotoImport.toJpeg(it, File(tmp, "conv")) }; assertEquals(3, c.size); assertEquals(3, PhotoImport.copy(c, File(tmp, "p")) {}.added)
        assertEquals(3, PhotoImport.copy(f.mapNotNull { PhotoImport.toJpeg(it, File(tmp, "conv2")) }, File(tmp, "p")) {}.already); assertEquals(1, PhotoImport.findAny(File(tmp, "in/a.png")).size)
    }
    @Test fun splatViewerGetsBothFiles() { val d = File(tmp, "splat").apply { mkdirs() }; File(d, "splat.ply").writeText("ply"); File(d, "view.json").writeText("{}"); val u = Viewer.address(SplatResult(d)); assertTrue("Loading the splat" in URI(u).toURL().readText())
        val b = u.substringBefore("splat.html"); assertEquals("ply", URI(b + "model/" + u.substringAfter("model=").substringBefore("&")).toURL().readText()); assertEquals("{}", URI(b + "model/" + u.substringAfter("view=")).toURL().readText()) }

    /** Makes a real splat the way the app does. Set KITE_SPLAT_PHOTOS to a folder of photos. Needs the engine and a graphics card. */
    @Test fun makesARealSplat() {
        val from = File(System.getenv("KITE_SPLAT_PHOTOS") ?: return); val lib = Library(File(System.getenv("KITE_SPLAT_OUT"))); App.library = lib; System.getenv("KITE_NODE")?.let { App.address = it }
        val mode = Mode.valueOf(System.getenv("KITE_SPLAT_MODE") ?: "OTHER"); val d = lib.create("Splat test", mode); PhotoImport.copy(PhotoImport.findAny(from), File(d, "photos")) {}; val names = PhotoImport.find(File(d, "photos")).map { it.name }
        val b = Build(d); b.startSplat(SplatQuality.valueOf(System.getenv("KITE_SPLAT_QUALITY") ?: "PREVIEW"), names); var last = ""
        while (b.running) { if (b.step != last) { last = b.step; println(last) }; Thread.sleep(500) }
        assertNull(b.error); val r = SplatResult(File(d, "splat")); assertTrue(r.exists); println("${r.file.length() / 1_000_000} MB, ${File(d, "splat/about.txt").readText()} photos"); assertNull(lib.load(d)!!.splat)
    }

    @Test fun cancelStopsTheEngine() {
        val n = Node(System.getenv("KITE_NODE") ?: return); val f = PhotoImport.find(File(System.getenv("KITE_PHOTOS") ?: return))
        val id = n.start("cancel", f, Quality.PREVIEW, {}); Thread.sleep(3000); n.cancel(id); var c = 0
        for (i in 1..30) { c = n.status(id).code; if (c == 50) break; Thread.sleep(1000) }
        assertEquals(50, c); n.remove(id); Thread.sleep(1000); assertFails { n.status(id) }
    }

    /** Builds a real model from real drone photos. Needs Docker. */
    @Test fun buildsARealModel() {
        val from = System.getenv("KITE_PHOTOS") ?: return; val dir = File(System.getenv("KITE_OUT")); val into = File(dir, "photos"); val files = PhotoImport.find(File(from))
        assertEquals(emptyList(), PhotoImport.copy(files, into) {}.failed); val p = PhotoImport.readAll(PhotoImport.find(into), emptyMap()) {}; println("placed ${p.count { it.point != null }} of ${p.size}; ${p[0]}; blurry ${review(p, emptyList()).blurry}")
        val at = System.getenv("KITE_NODE"); if (at == null) Docker.start(::println); val n = Node(at ?: Docker.ADDRESS); val id = n.start("test", PhotoImport.find(into), Quality.valueOf(System.getenv("KITE_QUALITY") ?: "PREVIEW"), {}); var last = ""
        while (true) { val s = n.status(id); val g = Build.stage(n.log(id)); if (g != last) { last = g; println("${s.millis / 1000}s ${s.progress}% $g") }; if (s.finished) { if (!s.ok) println(n.log(id).takeLast(40).joinToString("\n")); assertTrue(s.ok, s.error); break }; Thread.sleep(2000) }
        n.fetch(id, File(dir, "results")); n.remove(id); val r = Results(File(dir, "results")); println(r.exports.map { "${it.first} ${it.second.length() / 1000}kB" }); assertNotNull(r.model); assertNotNull(r.ortho); assertNotNull(r.points)
    }
}
