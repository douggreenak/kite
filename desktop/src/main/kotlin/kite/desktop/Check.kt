package kite.desktop

import java.io.File
import java.net.URI
import java.net.http.*
import java.util.prefs.Preferences
import kite.core.*

/**
 * `Splatter --check [photo] [model.glb] [splat.ply]` tries each part of the installed app without opening a window.
 * Installers carry a trimmed Java, so something can work in tests and still be missing here.
 */
fun selfCheck(args: List<String>): Boolean {
    var ok = true; val out = StringBuilder()
    fun part(n: String, f: () -> Any?) { val r = try { "ok    $n: ${f()}" } catch (e: Throwable) { ok = false; "FAIL  $n: $e" }; println(r); out.appendLine(r) }
    val http = HttpClient.newHttpClient()
    part("version") { Updates.current ?: "not installed" }
    part("settings") { Preferences.userRoot().node("com/bethelfairbanks/kite").getBoolean("metric", false) }
    part("map pictures over https") { val b = http.send(HttpRequest.newBuilder(URI("https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/8/66/22")).build(), HttpResponse.BodyHandlers.ofByteArray()).body(); org.jetbrains.skia.Image.makeFromEncoded(b).let { "${it.width}x${it.height}" } }
    part("flight planning") { val o = GeoPoint(64.84, -147.72); val p = MappingPlanner.plan("c", "Check", MappingSettings(Areas.rectangle(o, LocalFrame(o).toGeo(Vec2(150.0, 150.0)), 0.0)), null, null); Mission.fromJson(p.mission!!.toJson()); "${p.photoCount} photos" }
    part("projects") { val l = Library(File(App.library.root, ".check")); val d = l.create("Check"); val n = l.load(d)!!.name; l.root.deleteRecursively(); n }
    args.getOrNull(0)?.let { f -> part("reading a photo") { val p = PhotoImport.read(File(f)); check(p.sharpness > 0 && p.height != null) { "no picture or height" }; "height ${p.height} at ${p.lat}" } }
    args.getOrNull(1)?.let { f -> part("model viewer") { val m = Mesh.read(File(f)); val p = IntArray(320 * 200); val t = System.nanoTime(); m.draw(over(m), 320, 200, true, p); val seen = p.distinct().size; check(seen > 50) { "it drew nothing" }; "${m.triangles} triangles, $seen colours, ${(System.nanoTime() - t) / 1_000_000} ms" } }
    args.getOrNull(2)?.let { f -> part("splat viewer") { val s = Splats.read(File(f)); val p = IntArray(320 * 200); val t = System.nanoTime(); s.draw(Eye.from(s.middle + V3(0.0, -.7, .6) * s.span, s.middle, .87, V3(0.0, 0.0, 1.0)), 320, 200, true, p); val seen = p.distinct().size; check(seen > 50) { "it drew nothing" }; "${s.count} splats, $seen colours, ${(System.nanoTime() - t) / 1_000_000} ms" } }
    part("this computer's gauges") { Meter.read(App.library.root); Thread.sleep(500); val v = Meter.read(App.library.root); check(v.memoryAll > 0 && v.cores.size == Meter.machine.cores); "${Meter.machine}, processor ${(v.cpu * 100).toInt()}%, ${"%.1f".format(v.memory)} of ${"%.1f".format(v.memoryAll)} GB" }
    part("fleet") { val c = Code.make(); val r = File(App.library.root, ".check-fleet"); try { Hub(c, File(r, "hub").apply { mkdirs() }, 0).use { h -> Helper(c, "127.0.0.1:${h.port}", File(r, "help"), "check-helper").use { x -> repeat(100) { if (!x.linked) Thread.sleep(100) }; check(x.linked) { x.state }; "linked" } } } finally { r.deleteRecursively() } }
    part("splat tool") { if (Brush.installed || System.getenv("KITE_CHECK_SPLAT") != null) { val f = Brush.ready {}; val p = ProcessBuilder(f.path, "--version").redirectErrorStream(true).start(); val t = p.inputStream.bufferedReader().readText().trim(); check(p.waitFor() == 0) { t }; t } else "not downloaded yet" }
    part("built-in engine") { if (Here.installed || System.getenv("KITE_CHECK_ENGINE") != null) Here.check() else "not in this copy" }
    val at = App.address.ifBlank { System.getenv("KITE_NODE") ?: "" }
    if (at.isNotBlank()) part("engine at $at") { Node(at).info()["version"] }
    File(App.library.root, "check.txt").writeText(out.toString()); return ok
}
