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
