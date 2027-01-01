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

    /** Writes a panorama as a DJI drone would, then joins the files. */
    @Test fun joinsPanoramaFiles() {
        val l = Panorama.WIDE.aims.mapIndexed { i, (y, q) -> val p = SimScene.photo(1000, 750, 20 + y, q, Vec2(0.0, 0.0), 40.0); val b = BufferedImage(1000, 750, BufferedImage.TYPE_INT_RGB); b.setRGB(0, 0, 1000, 750, p.argb, 0, 1000)
            File(tmp, "DJI_00${10 + i}.JPG").also { f -> Cameras.jpeg(b, f); f.writeBytes(PhotoTags.aimed(f.readBytes(), wrapDeg(20 + y), q)) } }
        val r = Pano.files(l, 3000) {}; assertNull(r.problem); val to = File(tmp, "out/joined.jpg").apply { parentFile.mkdirs() }; Pano.save(r, to); val i = ImageIO.read(to); assertTrue(i.width > 1200 && i.width > i.height, "${i.width} x ${i.height}")
        assertNotNull(Pano.files(listOf(photo(File(tmp, "a.jpg"), 1), photo(File(tmp, "b.jpg"), 2)), 3000) {}.problem)
    }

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
    @Test fun readsTheEnginesPointCloud() {
        val n = 5000; val b = java.nio.ByteBuffer.allocate(n * 16).order(java.nio.ByteOrder.LITTLE_ENDIAN); repeat(n) { b.putFloat(it.toFloat()); b.putFloat(2f); b.putFloat(-3f); b.put(200.toByte()); b.put(10); b.put(150.toByte()); b.put(4) }
        val f = File(tmp, "c.ply"); f.writeBytes("ply\nformat binary_little_endian 1.0\nelement vertex $n\nproperty float x\nproperty float y\nproperty float z\nproperty uchar red\nproperty uchar blue\nproperty uchar green\nproperty uchar views\nend_header\n".toByteArray() + b.array())
        val p = Cameras.readCloud(f, 1000); assertEquals(1000, p.size); assertEquals(listOf(2.0, -3.0, 200.0, 150.0, 10.0), p[7].drop(1)); assertEquals(2500.0, p.map { it[0] }.average(), 200.0); assertEquals(n, Cameras.readCloud(f, 100_000).size); assertEquals(0, Cameras.readCloud(f.apply { writeText("ply\nnonsense") }, 10).size)
    }
    @Test fun keepsProjectsFromWhenItWasCalledKite() {
        assertEquals("Splatter", homeFolder(tmp).name)
        File(tmp, "Kite/Projects").mkdirs(); assertEquals("Kite", homeFolder(tmp).name)
        File(tmp, "Splatter").mkdirs(); assertEquals("Splatter", homeFolder(tmp).name)
    }
    /** iPhone photos. Only a Mac can make one to test with. */
    @Test fun opensHeicPhotosOnAMac() {
        if ("mac" !in System.getProperty("os.name").lowercase()) return
        val from = File(tmp, "phone").apply { mkdirs() }; val j = File(tmp, "a.jpg"); photo(j, 3)
        assertEquals(0, ProcessBuilder("sips", "-s", "format", "heic", j.path, "--out", File(from, "IMG_1.HEIC").path).redirectErrorStream(true).start().run { inputStream.readBytes(); waitFor() })
        val found = PhotoImport.findAny(from); assertEquals(1, found.size)
        val made = assertNotNull(PhotoImport.toJpeg(found[0], File(tmp, "t"))); assertEquals(javax.imageio.ImageIO.read(j).width, javax.imageio.ImageIO.read(made).width)
    }
    @Test fun leavesOutPicturesNotFromTheDrone() {
        val d = (1..18).map { Photo("DJI_$it.JPG", camera = "FC7303") }; val map = Photo("map.jpg")
        assertEquals(d, fromTheDrone(d + map, Mode.DJI)); assertEquals(19, fromTheDrone(d + map, Mode.OTHER).size); assertEquals(6, fromTheDrone(d.take(3) + List(3) { map }, Mode.DJI).size)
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

    @Test fun namesProjectsFromTheirPhotos() {
        val f = File(tmp, "Old barn").apply { mkdirs() }; val c = File(tmp, "100MEDIA").apply { mkdirs() }; val day = Photo("a.jpg", time = java.text.SimpleDateFormat("yyyy-MM-dd HH").parse("2026-07-04 12").time)
        assertEquals("Old barn", suggestName(listOf(f), listOf(day), Mode.OTHER)); assertEquals("Flight Jul 4 2026", suggestName(listOf(c), listOf(day), Mode.DJI)); assertEquals("Photos Jul 4 2026", suggestName(listOf(f, c), listOf(day), Mode.OTHER))
    }
    @Test fun droppedPhotosBecomeAProject() {
        App.library = Library(File(tmp, "lib")); val from = File(tmp, "Garden"); for (i in 1..4) photo(File(from, "$i.jpg"), i)
        App.open = null; App.screen = "Plan"; App.drop(listOf(from)); val i = App.imports[App.open!!]!!; for (n in 1..200) if (i.running) Thread.sleep(50); val d = App.open!!; assertEquals("Garden", d.name); assertEquals(i, App.imports[d]); assertEquals(listOf(d), App.library.list())
        val p = App.library.load(d)!!; assertEquals("Garden", p.name); assertEquals(Mode.OTHER, p.mode); assertEquals(4, p.photos.size); assertEquals("Projects", App.screen); App.close(); assertTrue(d.exists())
        App.rename(d, "Back/garden"); assertEquals("Back_garden", App.library.load(d)!!.name)
        App.begin(emptyList(), Mode.DJI); val e = App.open!!; assertTrue(e.exists()); App.close(); assertFalse(e.exists(), "An empty new project was kept.")
        App.begin(emptyList(), Mode.DJI); val k = App.open!!; File(k, "notes.txt").writeText("mine"); App.close(); assertTrue(File(k, "notes.txt").exists())
    }
    /** The whole way through as a person would: drop a folder, then make everything. Set KITE_ALL_PHOTOS and KITE_ALL_OUT. Needs SPLATTER_ENGINE. */
    @Test fun dropPhotosAndMakeEverything() {
        val from = File(System.getenv("KITE_ALL_PHOTOS") ?: return); App.library = Library(File(System.getenv("KITE_ALL_OUT"))); App.address = ""; App.open = null; App.drop(listOf(from))
        val i = App.imports[App.open!!]!!; while (i.running) Thread.sleep(200); val d = App.open!!; val p = App.library.load(d)!!; println("${p.name}, ${p.mode}, ${i.said}"); assertEquals(Mode.DJI, p.mode)
        val b = Build(d); b.startBoth(Quality.PREVIEW, SplatQuality.PREVIEW, fromTheDrone(p.photos, p.mode).map { File(d, "photos/${it.name}") }); assertTrue(b.both); var last = ""; var twice = false; val t = System.nanoTime()
        while (b.running) { val at = b.step.substringBefore(" ("); if (at.startsWith("Step 1")) twice = true; if (at != last && "left" !in at) { last = at; println("${(System.nanoTime() - t) / 1_000_000_000}s $at") }; Thread.sleep(300) }
        assertNull(b.error); assertFalse(twice, "The camera positions were found twice."); val q = App.library.load(d)!!; assertTrue(q.built); assertNull(q.next); assertNull(q.splat); assertNull(q.job); assertNotNull(Results(File(d, "results")).model); assertTrue(SplatResult(File(d, "splat")).exists); println("Everything made: ${File(d, "splat/about.txt").readText()} photos")
    }

    /** Makes a real splat the way the app does. Set KITE_SPLAT_PHOTOS to a folder of photos. Needs the engine and a graphics card. */
    @Test fun makesARealSplat() {
        val from = File(System.getenv("KITE_SPLAT_PHOTOS") ?: return); val lib = Library(File(System.getenv("KITE_SPLAT_OUT"))); App.library = lib; System.getenv("KITE_NODE")?.let { App.address = it }
        val mode = Mode.valueOf(System.getenv("KITE_SPLAT_MODE") ?: "OTHER"); val d = lib.create("Splat test", mode); PhotoImport.copy(PhotoImport.findAny(from), File(d, "photos")) {}; val all = fromTheDrone(PhotoImport.readAll(PhotoImport.find(File(d, "photos")), emptyMap()) {}, mode); App.change(d) { it.copy(photos = all) }; val names = all.map { it.name }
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

    /** Builds a map and model with the engine inside the app. Needs SPLATTER_ENGINE and KITE_HERE_PHOTOS. */
    @Test fun buildsWithNothingElseInstalled() {
        val from = File(System.getenv("KITE_HERE_PHOTOS") ?: return); val lib = Library(File(System.getenv("KITE_HERE_OUT"))); App.library = lib; App.address = ""; println(Here.check())
        val d = lib.create("Model test"); PhotoImport.copy(PhotoImport.find(from), File(d, "photos")) {}; val p = fromTheDrone(PhotoImport.readAll(PhotoImport.find(File(d, "photos")), emptyMap()) {}, Mode.DJI); App.change(d) { it.copy(photos = p) }
        // Another copy starts the job and is closed after the first long step. This one opens afterwards and carries on.
        val other = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"), "CloseHalfway", lib.root.path, d.path).redirectErrorStream(true).start()
        println(other.inputStream.bufferedReader().readText()); assertEquals(7, other.waitFor()); assertNotNull(lib.load(d)!!.job); assertFalse(File(d, "results").exists())
        App.resume(); val b = App.builds[d]!!; var last = ""; var carried = false
        while (b.running) { if (b.step != last) { last = b.step; println(last) }; if (b.log.any { "carrying on" in it }) carried = true; Thread.sleep(200) }
        assertNull(b.error); assertTrue(carried, "It started again from the beginning."); val r = Results(File(d, "results")); println(r.exports.map { "${it.first} ${it.second.length() / 1000}kB" }); for (x in listOf(r.model, r.points, r.ortho, r.picture, r.surface)) assertNotNull(x); assertTrue(lib.load(d)!!.built); assertFalse(File(d, "model-work").exists())
        val c = Build(d); c.start(Quality.PREVIEW, p.map { File(d, "photos/${it.name}") }); Thread.sleep(8000); assertTrue(c.running); c.cancel(); repeat(100) { if (c.running) Thread.sleep(200) }
        assertFalse(c.running); assertNull(c.error); assertNull(lib.load(d)!!.job); assertFalse(File(d, "model-work").exists()); assertNotNull(Results(File(d, "results")).model)
    }

    /**
     * Plain things such as bed sheets give very little to match, so the engine looks closer. Washed-out copies of drone photos
     * stand in for them. Runs alone and through the fleet, which compares photos in its own way. Needs SPLATTER_ENGINE and KITE_HERE_PHOTOS.
     */
    @Test fun matchesPhotosWithLittleDetail() {
        val from = File(System.getenv("KITE_HERE_PHOTOS") ?: return); val root = File(System.getenv("KITE_HERE_OUT"), "faint"); val dim = File(root, "photos").apply { mkdirs() }
        val photos = PhotoImport.find(File(from, "images").takeIf { it.isDirectory } ?: from).map { f ->
            val i = ImageIO.read(f); java.awt.image.RescaleOp(0.15f, 95f, null).filter(i.raster, i.raster); Cameras.jpeg(i, File(dim, f.name)); Photo(f.name) }
        fun place(name: String, hub: Hub?) {
            val work = File(root, name); val out = Here.run(work, photos, dim, Mode.OTHER, "splat", "low", "low", { false }, hub) { _, _, _ -> }
            assertTrue("Little detail" in File(work, "log.txt").readText(), "It did not look closer.")
            val placed = Cameras(File(out, CAMERAS).readText(), File(out, CLOUD)).shots.size; println("$name: placed $placed of ${photos.size} washed-out photos"); assertTrue(placed >= photos.size - 3, "Only $placed of ${photos.size}")
        }
        place("alone", null); Hub("faint", File(root, "hub").apply { mkdirs() }, 0).use { place("fleet", it) }
    }

    /** The same job shared between two copies of Splatter, as if they were two computers. Needs KITE_HERE_FLEET as well. */
    @Test fun aFleetBuildsAModel() {
        val from = File(System.getenv("KITE_HERE_PHOTOS") ?: return); System.getenv("KITE_HERE_FLEET") ?: return; val lib = Library(File(System.getenv("KITE_HERE_OUT"), "fleet")); App.library = lib; App.address = ""
        val d = lib.create("Shared test"); PhotoImport.copy(PhotoImport.find(from), File(d, "photos")) {}; val p = fromTheDrone(PhotoImport.readAll(PhotoImport.find(File(d, "photos")), emptyMap()) {}, Mode.DJI); App.change(d) { it.copy(photos = p) }
        Fleet.startHub(); val h = Fleet.hub!!; val b = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"), "kite.desktop.MainKt", "--helper", h.code, "127.0.0.1:${h.port}").redirectErrorStream(true).apply { environment()["KITE_HOME"] = File(lib.root, "helper-home").path }.start()
        kotlin.concurrent.thread(isDaemon = true) { b.inputStream.bufferedReader().forEachLine { println("helper: $it") } }
        try {
            repeat(150) { if (h.helpers == 0) Thread.sleep(200) }; assertEquals(1, h.helpers); val c = Build(d); val t = System.nanoTime(); c.start(Quality.PREVIEW, p.map { File(d, "photos/${it.name}") }); var last = ""; val did = HashSet<String>()
            while (c.running) { if (c.step != last) { last = c.step; println(last) }; h.view().members.filter { !it.here }.forEach { m -> m.doing?.let { did += it.title } }; Thread.sleep(200) }
            val help = h.view().members.single { !it.here }; println("The helper did ${help.done} pieces: $did. It took ${(System.nanoTime() - t) / 1_000_000_000} s."); assertNull(c.error); assertNull(help.trouble); assertTrue(help.done >= 3); assertTrue(did.size >= 2, "$did"); val r = Results(File(d, "results")); for (x in listOf(r.model, r.points, r.ortho)) assertNotNull(x); assertTrue(Mesh.read(r.model!!).triangles > 10_000)
        } finally { b.destroy(); Fleet.stopHub() }
    }

    @Test fun offersOnlyANewerVersionOfTheRightFile() {
        assertTrue(Updates.newer("1.10.0", "1.9.9")); assertTrue(Updates.newer("v1.3", "1.2.9")); assertFalse(Updates.newer("1.2.1", "1.2.1")); assertFalse(Updates.newer("1.2", "1.2.0"))
        assertEquals("Splatter-Windows.msi", Updates.fileFor("Windows 11", "amd64")); assertEquals("Splatter-Mac-Apple-Silicon.dmg", Updates.fileFor("Mac OS X", "aarch64")); assertEquals("Splatter-Mac-Intel.dmg", Updates.fileFor("Mac OS X", "x86_64")); assertEquals("Splatter-Linux.deb", Updates.fileFor("Linux", "amd64")); assertNull(Updates.fileFor("Linux", "aarch64"))
        fun answer(url: String, digest: String) = """{"tag_name":"v9.1.0","body":"**New in 9.1**\n\n- [More](https://x) things\n\n**New in 9.0**\n- Old","assets":[{"name":"Splatter-Linux.deb","browser_download_url":"$url","size":3$digest}]}"""
        val ours = "https://github.com/douggreenak/kite/releases/download/v9.1.0/Splatter-Linux.deb"; val sum = ""","digest":"sha256:abc""""
        val r = assertNotNull(Updates.read(answer(ours, sum), "Splatter-Linux.deb")); assertEquals("9.1.0", r.version); assertEquals("abc", r.sha); assertEquals("New in 9.1\n\n• More things", r.notes)
        assertNull(Updates.read(answer(ours, ""), "Splatter-Linux.deb"), "It took a file with nothing to check it against.")
        assertNull(Updates.read(answer("https://example.com/Splatter-Linux.deb", sum), "Splatter-Linux.deb"), "It took a file from somewhere else.")
        assertNull(Updates.read(answer(ours, sum), "Splatter-Windows.msi"))
    }

    @Test fun aDownloadThatIsNotTheReleasedFileIsRefused() {
        val s = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0); s.createContext("/") { x -> x.sendResponseHeaders(200, 3); x.responseBody.use { it.write("abc".toByteArray()) } }; s.start()
        val t = kotlin.io.path.createTempDirectory().toFile()
        try {
            val r = Updates.Release("9", "", "a.deb", "http://127.0.0.1:${s.address.port}/a.deb", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3)
            assertEquals("abc", Updates.download(r, t).readText())
            File(t, "a.deb").delete(); assertFails { Updates.download(r.copy(sha = "0".repeat(64)), t) }; assertEquals(emptyList(), t.list()!!.toList())
        } finally { s.stop(0); t.deleteRecursively() }
    }

    @Test fun aNewMapKeepsTheOldModel() {
        val t = kotlin.io.path.createTempDirectory().toFile(); fun put(p: String, s: String) = File(t, p).apply { parentFile.mkdirs() }.writeText(s)
        put("results/odm_texturing/odm_textured_model_geo.glb", "model"); put("results/odm_orthophoto/odm_orthophoto.tif", "old"); put("new/odm_orthophoto/odm_orthophoto.tif", "newer"); Results.keep(File(t, "new"), File(t, "results"))
        val r = Results(File(t, "results")); assertEquals("model", r.model!!.readText()); assertEquals("newer", r.ortho!!.readText()); assertTrue(File(t, "results (previous)").exists())
        assertTrue("skip-3dmodel" in options(Quality.TERRAIN, true)); assertFalse("skip-3dmodel" in options(Quality.TERRAIN, false)); t.deleteRecursively()
        val down = (1..20).map { Photo("$it.jpg", pitch = -90.0) }; assertTrue(forMap(down)); assertFalse(forMap(down + down.map { it.copy(pitch = -65.0) })); assertFalse(forMap(listOf(Photo("a.jpg"))))
    }

    /** Makes only a map, with the engine inside the app. */
    @Test fun buildsAMapAlone() {
        val from = File(System.getenv("KITE_MAP_PHOTOS") ?: return); val lib = Library(File(System.getenv("KITE_MAP_OUT"))); App.library = lib; App.address = ""
        val d = lib.create("Map test"); PhotoImport.copy(PhotoImport.find(from), File(d, "photos")) {}; val p = fromTheDrone(PhotoImport.readAll(PhotoImport.find(File(d, "photos")), emptyMap()) {}, Mode.DJI); App.change(d) { it.copy(photos = p) }; val t0 = System.nanoTime()
        val b = Build(d); b.start(Quality.valueOf(System.getenv("KITE_QUALITY") ?: "TERRAIN"), p.map { File(d, "photos/${it.name}") }, true); var last = ""; while (b.running) { if (b.step != last) { last = b.step; println(last) }; Thread.sleep(200) }
        assertNull(b.error); val r = Results(File(d, "results")); println("${(System.nanoTime() - t0) / 1_000_000_000} s, " + r.exports.map { "${it.first} ${it.second.length() / 1000}kB" }); for (x in listOf(r.ortho, r.picture, r.surface, r.ground, r.points)) assertNotNull(x); assertNull(r.model); assertTrue(lib.load(d)!!.built)
    }

    /** Builds a real model from real drone photos on a computer that runs NodeODM. */
    @Test fun buildsARealModel() {
        val from = System.getenv("KITE_PHOTOS") ?: return; val dir = File(System.getenv("KITE_OUT")); val into = File(dir, "photos"); val files = PhotoImport.find(File(from))
        assertEquals(emptyList(), PhotoImport.copy(files, into) {}.failed); val p = PhotoImport.readAll(PhotoImport.find(into), emptyMap()) {}; println("placed ${p.count { it.point != null }} of ${p.size}; ${p[0]}; blurry ${review(p, emptyList()).blurry}")
        val n = Node(System.getenv("KITE_NODE") ?: return); val id = n.start("test", PhotoImport.find(into), Quality.valueOf(System.getenv("KITE_QUALITY") ?: "PREVIEW"), {}); var last = ""
        while (true) { val s = n.status(id); val g = Build.stage(n.log(id)); if (g != last) { last = g; println("${s.millis / 1000}s ${s.progress}% $g") }; if (s.finished) { if (!s.ok) println(n.log(id).takeLast(40).joinToString("\n")); assertTrue(s.ok, s.error); break }; Thread.sleep(2000) }
        n.fetch(id, File(dir, "results")); n.remove(id); val r = Results(File(dir, "results")); println(r.exports.map { "${it.first} ${it.second.length() / 1000}kB" }); assertNotNull(r.model); assertNotNull(r.ortho); assertNotNull(r.points)
    }
}

/** Stands in for someone closing Splatter while it is building. */
object CloseHalfway {
    @JvmStatic fun main(a: Array<String>) {
        App.library = Library(File(a[0])); App.address = ""; val d = File(a[1]); val p = App.library.load(d)!!.photos; val b = Build(d)
        b.start(Quality.valueOf(System.getenv("KITE_QUALITY") ?: "PREVIEW"), p.map { File(d, "photos/${it.name}") })
        while (b.running && !File(d, "model-work/cameras.done").exists()) Thread.sleep(200)
        println("Closing during: ${b.step} ${b.error ?: ""}"); kotlin.system.exitProcess(if (b.running) 7 else 1)
    }
}
