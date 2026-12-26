import androidx.compose.ui.*
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import java.io.File
import kite.core.*
import kite.desktop.*
import kotlin.test.Test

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
