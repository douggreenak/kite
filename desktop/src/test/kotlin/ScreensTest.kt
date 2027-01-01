import androidx.compose.ui.*
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import java.io.File
import kite.core.*
import kite.desktop.*
import kotlin.test.Test
import kotlin.test.assertTrue

/** Draws every screen to a picture. Set KITE_SHOTS to a folder and KITE_OUT to a project with photos and results. */
@OptIn(ExperimentalComposeUiApi::class)
class ScreensTest {
    @Test fun draw() {
        val out = File(System.getenv("KITE_SHOTS") ?: return).apply { mkdirs() }; val from = File(System.getenv("KITE_OUT") ?: return)
        val lib = Library(File(out, "library").apply { deleteRecursively() }); App.library = lib; Tiles.folder = File(out, "tiles")
        val d = lib.create("Brighton Beach"); File(from, "photos").copyRecursively(File(d, "photos"), true); File(from, "results").takeIf { it.exists() }?.copyRecursively(File(d, "results"), true)
        val p = PhotoImport.readAll(PhotoImport.find(File(d, "photos")), emptyMap()) {}
        val at = p.mapNotNull { it.point }; val area = Areas.rectangle(GeoPoint(at.minOf { it.lat }, at.minOf { it.lon }), GeoPoint(at.maxOf { it.lat }, at.maxOf { it.lon }), 0.0)
        App.change(d) { it.copy(photos = p, area = area, built = File(d, "results").exists()) }
        val m = MappingPlanner.plan("m", "Beach map", MappingSettings(area), null, null).mission!!; App.save(m)
        shot(out, "1-projects") {}; shot(out, "2-photos") { App.change(d) { it.copy(built = false) }; App.open = d }
        shot(out, "3-results") { App.change(d) { it.copy(built = true) }; App.open = null }
        val sp = File(d, "splat").apply { mkdirs() }; File(sp, "splat.ply").writeBytes(ByteArray(24_000_000)); File(sp, "view.json").writeText("{}"); File(sp, "about.txt").writeText("19 of 19")
        shot(out, "3b-results-with-splat") { App.changed++; App.open = d }
        val o = lib.create("Old castle", Mode.OTHER); System.getenv("KITE_OTHER")?.let { File(it).copyRecursively(File(o, "photos"), true) }; val op = PhotoImport.readAll(PhotoImport.find(File(o, "photos")), emptyMap()) {}
        shot(out, "3c-other-empty") { App.open = o }
        shot(out, "3d-other-photos") { App.change(o) { it.copy(photos = op) } }
        draw(out, "3e-other-build", "2. Build") { Root() }; App.open = null; App.open = d; File(d, "results").renameTo(File(d, "r")); sp.renameTo(File(d, "s")); App.change(d) { it.copy(built = false) }
        draw(out, "3f-dji-build", "2. Build", "Gaussian splat") { Root() }; App.change(o) { it.copy(mode = Mode.DJI) }; App.open = o; draw(out, "3g-wrong-mode") { Root() }; App.change(o) { it.copy(mode = Mode.OTHER) }
        File(d, "s").renameTo(sp); File(d, "r").renameTo(File(d, "results")); App.change(d) { it.copy(built = true) }; App.open = null; draw(out, "1b-projects-both") { Root() }; App.begin(emptyList(), Mode.DJI); draw(out, "1c-new-dji") { Root() }; App.close()
        shot(out, "4-plans") { App.open = null; App.screen = "Plan" }; shot(out, "5-planner") { App.editing = m }; shot(out, "6-settings") { App.screen = "Settings" }
        for (z in listOf(9.0, 10.0, 11.0, 13.0)) draw(out, "7-alaska-zoom-${z.toInt()}") { MapView(MapState(GeoPoint(64.8378, -147.7164), z), Modifier) }
    }
    /** The screens that need no sample project. */
    @Test fun drawPanoramaAndAirspace() {
        val out = File(System.getenv("KITE_SHOTS") ?: return).apply { mkdirs() }; App.library = Library(File(out, "library2").apply { deleteRecursively() }); Tiles.folder = File(out, "tiles")
        val pan = Panorama.HALF.aims.mapIndexed { i, (y, q) -> val v = SimScene.photo(1600, 1200, 20 + y, q, Vec2(0.0, 0.0), 40.0); val b = java.awt.image.BufferedImage(1600, 1200, 1); b.setRGB(0, 0, 1600, 1200, v.argb, 0, 1600); File(out, "pano/DJI_${1000 + i}.JPG").also { f -> f.parentFile.mkdirs(); Cameras.jpeg(b, f); f.writeBytes(PhotoTags.aimed(f.readBytes(), wrapDeg(20 + y), q)) } }
        shot(out, "8-panorama-start") { App.open = null; App.screen = "Panorama" }; shot(out, "8b-panorama") { App.pano = Pano(pan); while (App.pano!!.running) Thread.sleep(100) }
        val at = GeoPoint(64.8378, -147.7164); val m = MappingPlanner.plan("a", "Riverside", MappingSettings(Areas.rectangle(at, LocalFrame(at).toGeo(Vec2(260.0, 200.0)), 0.0)), null, null).mission!!
        shot(out, "9-airspace") { App.screen = "Plan"; App.editing = m }; App.editing = null
        AirspaceRequest(listOf(at)).let { r -> for (i in 0 until r.parts) try { r.accept(i, java.net.URI(r.url(i)).toURL().readText()) } catch (e: Exception) { }; val z = r.result(System.currentTimeMillis()).zones; draw(out, "9b-airspace-wide") { MapView(MapState(at, 12.5), Modifier, air = z) } }
    }
    /** The fleet, seen from the main computer and from a helper, with a pretend job going on. */
    @Test fun drawFleet() {
        val out = File(System.getenv("KITE_SHOTS") ?: return).apply { mkdirs() }; App.library = Library(File(out, "library4").apply { deleteRecursively() }); App.open = null; App.editing = null
        fun machine(n: String, os: String, c: String, k: Int, m: Double, g: String, v: Double) = Machine(n, os, c, k, m, g, v, Meter.version)
        shot(out, "13-fleet-start") { Fleet.stopHub(); App.screen = "Fleet" }
        Fleet.startHub(); val h = Fleet.hub!!; val slow = { _: String, _: kotlinx.serialization.json.JsonObject, _: File, stop: () -> Boolean, say: (Double, String) -> Unit -> var i = 0; while (i++ < 400 && !stop()) { say(i / 400.0, "Photo ${i / 8 + 1} of 50"); Thread.sleep(100) } }
        val one = Helper(h.code, "127.0.0.1:${h.port}", File(out, "help1"), "helper-one", machine("studio-pc", "Windows 11", "AMD Ryzen 9 7950X", 32, 64.0, "NVIDIA GeForce RTX 4080", 16.0), {}, slow); val two = Helper(h.code, "127.0.0.1:${h.port}", File(out, "help2"), "helper-two", machine("old-laptop", "Ubuntu 24.04", "Intel Core i5-8250U", 8, 16.0, "", 0.0), {}, slow)
        var end = false; val w = File(out, "work").apply { mkdirs() }; File(w, "x").writeText("x"); val job = kotlin.concurrent.thread { try { h.run(w, (1..9).map { Piece("p$it", "look", "Finding details in 50 photos", 1.0, mapOf("x" to "x"), emptyMap()) }, "Riverside map", { end }, null, { _, _ -> }) { _, _, stop, say -> var i = 0; while (i++ < 400 && !stop()) { say(i / 400.0, "Photo ${i / 8 + 1} of 50"); Thread.sleep(100) } } } catch (e: Exception) { } }
        Thread.sleep(12_000); draw(out, "13b-fleet") { Root() }; draw(out, "14-helper") { androidx.compose.material3.MaterialTheme(androidx.compose.material3.darkColorScheme()) { androidx.compose.material3.Surface { HelperScreen(one) } } }
        end = true; one.close(); two.close(); Fleet.stopHub(); App.screen = "Projects"; job.join(5000)
    }
    /** Opens a real model and splat. Set KITE_LOOK to a folder with m.glb, splat.ply and view.json. */
    @Test fun drawModels() {
        val out = File(System.getenv("KITE_SHOTS") ?: return).apply { mkdirs() }; val from = File(System.getenv("KITE_LOOK") ?: return)
        fun big(n: String, s: Scene, e: Eye) { val p = IntArray(1240 * 820); for (fine in listOf(false, false, true, true)) { val k = if (fine) 1 else 2; val t = System.nanoTime(); s.draw(e, 1240 / k, 820 / k, fine, p); println("$n ${if (fine) "best" else "moving"}: ${(System.nanoTime() - t) / 1_000_000} ms") }; val b = java.awt.image.BufferedImage(1240, 820, 1); b.setRGB(0, 0, 1240, 820, p, 0, 1240); javax.imageio.ImageIO.write(b, "png", File(out, "$n.png")) }
        val m = Mesh.read(File(from, "m.glb")); val e = over(m); big("15-model", m, e); big("15b-model-near", m, e.copy(away = e.away * .25, tilt = .5)); val s = Splats.read(File(from, "splat.ply")); big("16-splat", s, Eye.from(s.middle + V3(0.0, -.75, .65) * s.span, s.middle, .87, V3(0.0, 0.0, 1.0)))
        draw(out, "15c-model-window") { LookScreen(Sight.Model("Riverside: 3D model", File(from, "m.glb"))) }; draw(out, "16b-splat-window") { LookScreen(Sight.Splat("Riverside: splat", SplatResult(from))) }
    }
    /** Planning a map, building only a map, and its results. */
    @Test fun drawMapMode() {
        val out = File(System.getenv("KITE_SHOTS") ?: return).apply { mkdirs() }; val lib = Library(File(out, "library3").apply { deleteRecursively() }); App.library = lib; Tiles.folder = File(out, "tiles")
        val at = GeoPoint(64.8455, -147.75); val area = Areas.rectangle(at, LocalFrame(at).toGeo(Vec2(260.0, 200.0)), 0.0); fun plan(g: MappingPreset, n: String) = MappingPlanner.plan(n, n, mappingFor(g, area), at, null).mission!!
        val map = plan(MappingPreset.QUICK_MAP, "Map 1"); val solid = plan(MappingPreset.TERRAIN_3D, "3D model 1"); App.open = null; App.screen = "Plan"; shot(out, "10-plans-empty") {}; App.save(solid); App.save(map); shot(out, "10-plans") {}
        shot(out, "10b-plan-map") { App.editing = map }; App.editing = null; shot(out, "10c-plan-model") { App.editing = solid }; App.editing = null
        val d = lib.create("Riverside map"); val photos = (0 until 24).map { i -> val e = (i % 6) * 40.0; val n = i / 6 * 55.0; val v = SimScene.photo(800, 600, 0.0, -90.0, Vec2(e, n), 80.0); val b = java.awt.image.BufferedImage(800, 600, 1); b.setRGB(0, 0, 800, 600, v.argb, 0, 800); val f = "DJI_%04d.JPG".format(i + 1); Cameras.jpeg(b, File(d, "photos/$f"))
            LocalFrame(at).toGeo(Vec2(e, n)).let { Photo(f, it.lat, it.lon, 80.0, 0.0, -90.0, camera = "FC7303", sharpness = 9.0) } }
        assertTrue(forMap(photos)); App.change(d) { it.copy(photos = photos, area = area) }; App.screen = "Projects"; App.open = d; draw(out, "11-map-build", "2. Build") { Root() }
        val r = File(d, "results/odm_orthophoto").apply { mkdirs() }; System.getenv("KITE_MAP")?.let { File(it).copyTo(File(r, "odm_orthophoto.png")) } ?: File(d, "photos/DJI_0001.JPG").copyTo(File(r, "odm_orthophoto.png")); File(r, "odm_orthophoto.tif").writeBytes(ByteArray(5_000_000)); File(d, "results/odm_dem").mkdirs(); File(d, "results/odm_dem/dsm.tif").writeBytes(ByteArray(900_000))
        App.change(d) { it.copy(built = true) }; App.open = null; App.changed++; App.open = d; draw(out, "12-map-results") { Root() }; App.open = null; App.screen = "Projects"; draw(out, "12b-projects") { Root() }
    }
    /** The offer of a new version, and its settings. Set KITE_UPDATE_SHOTS to a folder. */
    @Test fun drawUpdate() {
        val out = File(System.getenv("KITE_UPDATE_SHOTS") ?: return).apply { mkdirs() }; App.library = Library(File(out, "library5").apply { deleteRecursively() }); App.open = null; App.screen = "Projects"
        val have = Updates.current; Updates.current = "1.2.1"
        try {
            Updates.found = Updates.Release("1.3.0", Updates.whatsNew("**New in 1.3.0**\n\n- **Splatter updates itself.** It tells you when there is a new version and installs it\n- Splats can now be made from photos of plain things, such as a bed sheet"), "Splatter-Linux.deb", "", "", 227_000_000)
            Updates.asking = true; draw(out, "17-update") { Root() }; Updates.asking = false; App.screen = "Settings"; draw(out, "17b-update-settings") { Root() }
        } finally { Updates.found = null; Updates.asking = false; Updates.current = have; App.screen = "Projects" }
    }
    private fun shot(out: File, name: String, set: () -> Unit) {
        set(); if (name == "3-results") App.open = App.library.list().first()
        draw(out, name) { Root() }
    }
    private fun draw(out: File, name: String, vararg press: String, what: @androidx.compose.runtime.Composable () -> Unit) {
        ImageComposeScene(1240, 820, Density(1f)) { what() }.use { s -> var t = 0L; repeat(60) { s.render(t); t += 50_000_000; Thread.sleep(50) }
            for (label in press) { val at = s.semanticsOwners.flatMap { o -> val l = ArrayList<androidx.compose.ui.semantics.SemanticsNode>(); fun go(n: androidx.compose.ui.semantics.SemanticsNode) { l += n; n.children.forEach(::go) }; go(o.rootSemanticsNode); l }.first { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { it.text == label } == true }.boundsInRoot.center
                s.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at); s.render(t); s.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at); repeat(30) { s.render(t); t += 50_000_000; Thread.sleep(20) } }
            File(out, "$name.png").writeBytes(s.render(t).encodeToData()!!.bytes) }
    }
}
