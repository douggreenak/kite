import androidx.compose.ui.*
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
        shot(out, "4-plans") { App.open = null; App.screen = "Plan" }; shot(out, "5-planner") { App.editing = m }; shot(out, "6-settings") { App.screen = "Settings" }
        for (z in listOf(9.0, 10.0, 11.0, 13.0)) draw(out, "7-alaska-zoom-${z.toInt()}") { MapView(MapState(GeoPoint(64.8378, -147.7164), z), Modifier) }
    }
    private fun shot(out: File, name: String, set: () -> Unit) {
        set(); if (name == "3-results") App.open = App.library.list().first()
        draw(out, name) { Root() }
    }
    private fun draw(out: File, name: String, what: @androidx.compose.runtime.Composable () -> Unit) {
        ImageComposeScene(1240, 820, Density(1f)) { what() }.use { s -> var t = 0L; repeat(60) { s.render(t); t += 50_000_000; Thread.sleep(50) }
            File(out, "$name.png").writeBytes(s.render(t).encodeToData()!!.bytes) }
    }
}
