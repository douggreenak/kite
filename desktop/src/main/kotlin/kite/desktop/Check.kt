package kite.desktop

import java.io.File
import java.net.URI
import java.net.http.*
import java.util.prefs.Preferences
import kite.core.*

/**
 * `Splatter --check [photo] [model.glb]` tries each part of the installed app without opening a window.
 * Installers carry a trimmed Java, so something can work in tests and still be missing here.
 */
fun selfCheck(args: List<String>): Boolean {
    var ok = true; val out = StringBuilder()
    fun part(n: String, f: () -> Any?) { val r = try { "ok    $n: ${f()}" } catch (e: Throwable) { ok = false; "FAIL  $n: $e" }; println(r); out.appendLine(r) }
    val http = HttpClient.newHttpClient()
    part("settings") { Preferences.userRoot().node("com/bethelfairbanks/kite").getBoolean("metric", false) }
    part("map pictures over https") { val b = http.send(HttpRequest.newBuilder(URI("https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/8/66/22")).build(), HttpResponse.BodyHandlers.ofByteArray()).body(); org.jetbrains.skia.Image.makeFromEncoded(b).let { "${it.width}x${it.height}" } }
    part("flight planning") { val o = GeoPoint(64.84, -147.72); val p = MappingPlanner.plan("c", "Check", MappingSettings(Areas.rectangle(o, LocalFrame(o).toGeo(Vec2(150.0, 150.0)), 0.0)), null, null); Mission.fromJson(p.mission!!.toJson()); "${p.photoCount} photos" }
    part("projects") { val l = Library(File(App.library.root, ".check")); val d = l.create("Check"); val n = l.load(d)!!.name; l.root.deleteRecursively(); n }
    args.getOrNull(0)?.let { f -> part("reading a photo") { val p = PhotoImport.read(File(f)); check(p.sharpness > 0 && p.height != null) { "no picture or height" }; "height ${p.height} at ${p.lat}" } }
    args.getOrNull(1)?.let { f -> part("model viewer") { val u = Viewer.address(File(f)); check("Measure" in URI(u).toURL().readText()); val n = URI(u.replace("index.html?model=", "model/")).toURL().readBytes().size; check(n.toLong() == File(f).length()); "$n bytes" } }
    part("splat viewer") { listOf("splat.html", "spark.module.min.js", "Pass.js").sumOf { Viewer::class.java.getResourceAsStream("/viewer/$it")!!.use { s -> s.readBytes().size } } }
    part("splat tool") { if (Brush.installed || System.getenv("KITE_CHECK_SPLAT") != null) { val f = Brush.ready {}; val p = ProcessBuilder(f.path, "--version").redirectErrorStream(true).start(); val t = p.inputStream.bufferedReader().readText().trim(); check(p.waitFor() == 0) { t }; t } else "not downloaded yet" }
    part("built-in engine") { if (Here.installed || System.getenv("KITE_CHECK_ENGINE") != null) Here.check() else "not in this copy" }
    val at = App.address.ifBlank { System.getenv("KITE_NODE") ?: "" }
    if (at.isNotBlank()) part("engine at $at") { Node(at).info()["version"] }
    File(App.library.root, "check.txt").writeText(out.toString()); return ok
}
