package kite.desktop

import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.*
import java.net.http.HttpRequest.BodyPublishers
import java.nio.file.*
import java.time.Duration
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
enum class Quality(val title: String, val about: String) {
    PREVIEW("Quick preview", "Rough model to check the flight worked. Fastest."),
    TERRAIN("Terrain", "Good ground detail, plus bare-ground and surface height maps."),
    HIGH("High detail", "Sharpest result. Several times slower and needs much more memory."),
}

/** What each level means for a map alone. */
fun aboutMap(q: Quality) = when (q) { Quality.PREVIEW -> "Rough map to check the flight worked. Fastest."; Quality.TERRAIN -> "As sharp as the photos, with height maps. Right for most."; Quality.HIGH -> "Finer height maps. Several times slower, and needs more memory." }

fun options(q: Quality, flat: Boolean): Map<String, JsonPrimitive> = if (!flat) options(q) else (options(q) - "gltf" - "mesh-size" - "mesh-octree-depth") + ("skip-3dmodel" to JsonPrimitive(true)) + (if (q == Quality.PREVIEW) mapOf("fast-orthophoto" to JsonPrimitive(true)) else emptyMap())

fun options(q: Quality): Map<String, JsonPrimitive> {
    val both = mapOf("auto-boundary" to JsonPrimitive(true), "gltf" to JsonPrimitive(true), "orthophoto-png" to JsonPrimitive(true), "dsm" to JsonPrimitive(true))
    return both + when (q) {
        Quality.PREVIEW -> mapOf("feature-quality" to JsonPrimitive("medium"), "pc-quality" to JsonPrimitive("lowest"), "mesh-size" to JsonPrimitive(60000), "orthophoto-resolution" to JsonPrimitive(10), "dem-resolution" to JsonPrimitive(20))
        Quality.TERRAIN -> mapOf("feature-quality" to JsonPrimitive("high"), "pc-quality" to JsonPrimitive("medium"), "mesh-size" to JsonPrimitive(300000), "mesh-octree-depth" to JsonPrimitive(11), "dtm" to JsonPrimitive(true), "orthophoto-resolution" to JsonPrimitive(3), "dem-resolution" to JsonPrimitive(5))
        Quality.HIGH -> mapOf("feature-quality" to JsonPrimitive("ultra"), "pc-quality" to JsonPrimitive("high"), "mesh-size" to JsonPrimitive(600000), "mesh-octree-depth" to JsonPrimitive(12), "dtm" to JsonPrimitive(true), "orthophoto-resolution" to JsonPrimitive(2), "dem-resolution" to JsonPrimitive(3))
    }
}

/** Rough memory need in GB. OpenDroneMap's own guide suggests 16 GB for about 250 photos. */
fun memoryNeeded(photos: Int, q: Quality, flat: Boolean = false) = 2 + (if (flat) 0.4 else 1.0) * photos * when (q) { Quality.PREVIEW -> 0.025; Quality.TERRAIN -> 0.056; Quality.HIGH -> 0.12 }

data class Status(val code: Int, val progress: Double, val error: String?, val millis: Long) {
    val finished get() = code >= 30
    val ok get() = code == 40
}

class EngineError(m: String) : Exception(m)

/** Talks to NodeODM, the web service around OpenDroneMap, on this computer or another. */
class Node(address: String, private val token: String = "") {
    private val base = address.trim().trimEnd('/').let { if ("://" in it) it else "http://$it" }
    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build()
    private fun uri(p: String) = URI(base + p + if (token.isBlank()) "" else (if ('?' in p) "&" else "?") + "token=" + URLEncoder.encode(token, "UTF-8"))

    private fun call(r: HttpRequest.Builder, seconds: Long = 30): JsonElement {
        val a = try { http.send(r.timeout(Duration.ofSeconds(seconds)).build(), HttpResponse.BodyHandlers.ofString()) } catch (e: java.io.IOException) { throw EngineError("The processing engine is not answering.") }
        val j = try { Json.parseToJsonElement(a.body()) } catch (e: Exception) { throw EngineError("The processing engine gave an unexpected answer (${a.statusCode()}).") }
        (j as? JsonObject)?.get("error")?.jsonPrimitive?.contentOrNull?.let { throw EngineError(it) }
        return j
    }
    private fun form(path: String, build: (String) -> List<HttpRequest.BodyPublisher>, seconds: Long = 60): JsonObject {
        val b = "kite" + UUID.randomUUID().toString().replace("-", "")
        val parts = build(b) + BodyPublishers.ofString("--$b--\r\n")
        return call(HttpRequest.newBuilder(uri(path)).header("Content-Type", "multipart/form-data; boundary=$b").POST(BodyPublishers.concat(*parts.toTypedArray())), seconds).jsonObject
    }
    private fun field(b: String, n: String, v: String) = BodyPublishers.ofString("--$b\r\nContent-Disposition: form-data; name=\"$n\"\r\n\r\n$v\r\n")

    fun info(): JsonObject = call(HttpRequest.newBuilder(uri("/info")), 5).jsonObject

    /** Sends the photos and starts the job. Returns its id. */
    fun start(name: String, photos: List<File>, q: Quality, progress: (Int) -> Unit, flat: Boolean = false, stopped: () -> Boolean = { false }) = begin(name, photos, options(q, flat), emptyList(), progress, stopped)

    /** Only works out where each photo was taken, for a splat. */
    fun startCameras(name: String, photos: List<File>, q: SplatQuality, progress: (Int) -> Unit, stopped: () -> Boolean = { false }) = begin(name, photos, cameraOptions(q), listOf(CAMERAS, CLOUD), progress, stopped)

    /** [outputs] names the files to send back. Empty means the usual results. */
    private fun begin(name: String, photos: List<File>, options: Map<String, JsonPrimitive>, outputs: List<String>, progress: (Int) -> Unit, stopped: () -> Boolean): String {
        val opts = buildJsonArray { options.forEach { (k, v) -> addJsonObject { put("name", k); put("value", v) } } }.toString()
        val id = form("/task/new/init", { b -> listOfNotNull(field(b, "name", name), field(b, "options", opts), if (outputs.isEmpty()) null else field(b, "outputs", JsonArray(outputs.map { JsonPrimitive(it) }).toString())) })["uuid"]!!.jsonPrimitive.content
        try {
            photos.forEachIndexed { i, f ->
                if (stopped()) throw EngineError("Cancelled.")
                val send = { form("/task/new/upload/$id", { b -> listOf(BodyPublishers.ofString("--$b\r\nContent-Disposition: form-data; name=\"images\"; filename=\"${f.name.replace("\"", "_")}\"\r\nContent-Type: image/jpeg\r\n\r\n"), BodyPublishers.ofFile(f.toPath()), BodyPublishers.ofString("\r\n")) }, 300) }
                try { send() } catch (e: EngineError) { Thread.sleep(1500); send() }
                progress(i + 1)
            }
            call(HttpRequest.newBuilder(uri("/task/new/commit/$id")).POST(BodyPublishers.noBody()), 120)
        } catch (e: Exception) { try { remove(id) } catch (x: Exception) { }; throw e }
        return id
    }
    fun status(id: String): Status {
        val j = call(HttpRequest.newBuilder(uri("/task/$id/info"))).jsonObject; val s = j["status"]!!.jsonObject
        return Status(s["code"]!!.jsonPrimitive.int, j["progress"]?.jsonPrimitive?.doubleOrNull ?: 0.0, s["errorMessage"]?.jsonPrimitive?.contentOrNull, j["processingTime"]?.jsonPrimitive?.longOrNull ?: 0)
    }
    fun log(id: String): List<String> = (call(HttpRequest.newBuilder(uri("/task/$id/output?line=-200"))) as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()
    private fun act(what: String, id: String) { call(HttpRequest.newBuilder(uri("/task/$what")).header("Content-Type", "application/json").POST(BodyPublishers.ofString(buildJsonObject { put("uuid", id) }.toString()))) }
    fun cancel(id: String) = act("cancel", id)
    fun remove(id: String) = act("remove", id)

    fun cameras(id: String, into: File, cloud: File) {
        val zip = File(into.parentFile, ".cameras.zip"); val tmp = File(into.parentFile, ".cameras.new")
        try {
            val a = http.send(HttpRequest.newBuilder(uri("/task/$id/download/all.zip")).timeout(Duration.ofMinutes(30)).build(), HttpResponse.BodyHandlers.ofFile(zip.toPath()))
            if (a.statusCode() != 200) throw EngineError("The camera positions could not be downloaded (${a.statusCode()}).")
            tmp.deleteRecursively(); unzip(zip, tmp); val f = File(tmp, CAMERAS)
            if (!f.exists()) throw EngineError("The photos could not be matched. This usually means too little overlap or blur.")
            keepCameras(tmp, into, cloud)
        } catch (e: java.io.IOException) { throw EngineError("The camera positions could not be saved: ${e.message}") } finally { zip.delete(); tmp.deleteRecursively() }
    }

    /** Downloads the results and swaps them in only once they are complete. */
    fun fetch(id: String, into: File) {
        val zip = File(into.parentFile, ".results.zip"); val tmp = File(into.parentFile, ".results.new")
        try {
            val a = http.send(HttpRequest.newBuilder(uri("/task/$id/download/all.zip")).timeout(Duration.ofHours(2)).build(), HttpResponse.BodyHandlers.ofFile(zip.toPath()))
            if (a.statusCode() != 200) throw EngineError("The results could not be downloaded (${a.statusCode()}).")
            tmp.deleteRecursively(); unzip(zip, tmp); Results.keep(tmp, into)
        } catch (e: java.io.IOException) { throw EngineError("The results could not be saved: ${e.message}") } finally { zip.delete(); tmp.deleteRecursively() }
    }
    companion object {
        fun unzip(zip: File, to: File) {
            val root = to.canonicalFile; root.mkdirs()
            ZipFile(zip).use { z -> for (e in z.entries()) {
                val f = File(root, e.name).canonicalFile
                if (!f.path.startsWith(root.path + File.separator) && f != root) throw EngineError("The results contain an unsafe file name.")
                if (e.isDirectory) f.mkdirs() else { f.parentFile.mkdirs(); z.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it) } } }
            } }
        }
    }
}

/** They only belong together: another run puts the cameras in slightly different places. */
fun keepCameras(from: File, into: File, cloud: File) {
    cloud.delete(); File(from, CLOUD).takeIf { it.exists() }?.let { Files.move(it.toPath(), cloud.toPath()) }
    Files.move(File(from, CAMERAS).toPath(), into.toPath(), StandardCopyOption.REPLACE_EXISTING)
}

class Results(val dir: File) {
    companion object {
        /** Swaps finished results in, keeping one older version rather than throwing work away. */
        fun keep(new: File, into: File) {
            if (Results(new).isEmpty) throw EngineError("Processing finished but produced nothing usable.")
            val old = File(into.parentFile, "results (previous)")
            // A new map does not take away a 3D model made before.
            if (Results(new).let { it.model == null && it.obj == null }) File(into, "odm_texturing").takeIf { it.isDirectory }?.copyRecursively(File(new, "odm_texturing"), true)
            if (into.exists()) { old.deleteRecursively(); Files.move(into.toPath(), old.toPath()) }
            Files.move(new.toPath(), into.toPath())
        }
    }
    private fun f(vararg p: String) = p.map { File(dir, it) }.firstOrNull { it.length() > 0 }
    val model = f("odm_texturing/odm_textured_model_geo.glb")
    val obj = f("odm_texturing/odm_textured_model_geo.obj")
    val picture = f("odm_orthophoto/odm_orthophoto.png")
    val ortho = f("odm_orthophoto/odm_orthophoto.tif")
    val surface = f("odm_dem/dsm.tif")
    val ground = f("odm_dem/dtm.tif")
    val points = f("odm_georeferencing/odm_georeferenced_model.laz", "odm_georeferencing/odm_georeferenced_model.las")
    val report = f("odm_report/report.pdf")
    val isEmpty get() = listOfNotNull(model, obj, ortho, points).isEmpty()
    val exports get() = listOf("3D model (GLB)" to model, "Aerial map (GeoTIFF)" to ortho, "Aerial map (PNG)" to picture, "Surface heights (GeoTIFF)" to surface, "Bare ground heights (GeoTIFF)" to ground, "Point cloud (${points?.extension?.uppercase()})" to points, "Quality report (PDF)" to report).mapNotNull { (n, f) -> f?.let { n to it } }
}

/**
 * The engine inside Splatter. It needs nothing else installed and no internet.
 * COLMAP finds where the photos were taken and OpenMVS makes the points, 3D model and maps, both run by `engine.py`.
 */
object Here {
    /** The address of jobs done by this app itself. */
    const val NODE = "here"
    private val windows = "win" in System.getProperty("os.name").lowercase()
    /** Installers put everything here. While developing, set SPLATTER_ENGINE to a folder made by get-engine.sh. */
    val folder: File? by lazy { (System.getenv("SPLATTER_ENGINE")?.let(::File) ?: System.getProperty("compose.application.resources.dir")?.let { File(it, "engine") })?.absoluteFile?.takeIf { File(it, "engine.py").exists() } }
    val installed get() = folder != null
    private fun python(d: File) = if (windows) File(d, "python/python.exe") else File(d, "python/bin/python3")
    /** The computer's memory in GB. */
    val memory: Double by lazy { (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize / 1073741824.0 }

    private fun command(d: File, vararg a: String, at: File) = ProcessBuilder(listOf(python(d).path, "-I", "-B") + a).directory(at).redirectErrorStream(true).apply {
        environment().keys.filter { it.startsWith("PYTHON") }.forEach { environment().remove(it) }; environment()["SPLATTER_TOOLS"] = File(d, "tools").path; environment()["PYTHONIOENCODING"] = "utf-8" }

    /** Runs each part once, to show that they start on this computer. */
    fun check(): String { val d = folder ?: throw EngineError("The engine is missing from this copy of Splatter."); val p = command(d, File(d, "engine.py").path, "--check", at = d).start(); val t = p.inputStream.bufferedReader().readText().trim(); if (p.waitFor() != 0) throw EngineError(t.takeLast(600)); return t.lines().last() }

    @Volatile var closing = false; private set

    /** Deletes a work folder. On Windows a file can stay locked for a moment, such as by a virus scanner. */
    fun wipe(f: File): Boolean { repeat(20) { f.deleteRecursively(); if (!f.exists()) return true; Thread.sleep(250) }; return false }

    /**
     * Works in [work], which keeps finished steps, so the same job carries on after Splatter was closed.
     * [say] gets how far it is (0 to 1), what it is doing and the last lines of the log. Returns the folder of results.
     */
    fun run(work: File, photos: List<Photo>, from: File, mode: Mode, task: String, quality: String, detail: String, stopped: () -> Boolean, fleet: Hub? = null, project: String = "", say: (Float, String, List<String>) -> Unit): File {
        val d = folder ?: throw EngineError("The engine is missing from this copy of Splatter. Install it again.")
        val job = buildJsonObject {
            put("mode", mode.name); put("task", task); put("quality", quality); put("detail", detail)
            // Plain numbered copies, because the tools cannot open every kind of file name.
            putJsonArray("photos") { photos.forEachIndexed { i, p -> addJsonObject { put("name", "%05d.jpg".format(i + 1)); put("real", p.name); put("size", File(from, p.name).length()); if (p.lat != null && p.lon != null) { put("lat", p.lat); put("lon", p.lon); p.height?.let { put("alt", it) } } } } }
        }.toString()
        val note = File(work, "job.json"); if (!(note.exists() && note.readText() == job)) { work.deleteRecursively(); File(work, "images").mkdirs() }
        photos.forEachIndexed { i, p -> if (stopped()) throw EngineError("Cancelled."); val to = File(work, "images/%05d.jpg".format(i + 1)); val f = File(from, p.name)
            if (to.length() != f.length()) { to.delete(); try { Files.createLink(to.toPath(), f.toPath()) } catch (e: Exception) { f.copyTo(to, true) } } }
        note.writeText(job); File(work, "out").deleteRecursively()
        launch(d, work, emptyList(), stopped, say, fleet != null) { list, now ->
            val pieces = Json { ignoreUnknownKeys = true }.decodeFromString<List<Piece>>(File(work, list).readText()); val (from, to) = when { "look" in list -> 0f to .15f; "match" in list -> .15f to .3f; else -> .66f to .75f }
            fleet!!.run(work, pieces, project, stopped, null, { k, t -> now(from + (to - from) * k.toFloat(), t) }) { p, desk, stop, tell -> File(desk, "unit.json").writeText(buildJsonObject { put("kind", p.kind); put("spec", p.spec) }.toString()); unit(desk, stop, tell) } }
        return File(work, "out")
    }

    /** Does one piece of a job, in a folder that already holds its files. */
    fun unit(desk: File, stopped: () -> Boolean, say: (Double, String) -> Unit) = launch(folder ?: throw EngineError("The engine is missing from this copy of Splatter. Install it again."), desk, listOf("--unit"), stopped, { f, t, l -> say(f.toDouble(), if (t == "getting ready") "" else t); lastLog = l }, false, null)
    @Volatile var lastLog = listOf<String>(); private set

    private fun launch(d: File, work: File, args: List<String>, stopped: () -> Boolean, say: (Float, String, List<String>) -> Unit, shares: Boolean, share: ((String, (Float, String) -> Unit) -> Unit)?) {
        val c = command(d, File(d, "engine.py").path, *args.toTypedArray(), at = work); c.environment()["SPLATTER_MEMORY"] = "%.1f".format(java.util.Locale.ROOT, memory); if (shares) c.environment()["SPLATTER_FLEET"] = "1"
        val p = c.start(); val asks = LinkedBlockingQueue<String>(); if (!shares) p.outputStream.close(); val log = ArrayDeque<String>(); var part = 0f; var what = "getting ready"; var wrong: String? = null
        fun end(): List<ProcessHandle> { val tools = p.descendants().toList(); p.destroyForcibly(); tools.forEach { it.destroyForcibly() }; return tools }
        val bye = Thread { closing = true; end() }; Runtime.getRuntime().addShutdownHook(bye)
        val reader = Thread { File(work, "log.txt").bufferedWriter().use { w -> try { p.inputStream.bufferedReader().forEachLine { l ->
            w.appendLine(l); w.flush()
            if (shares && l.startsWith(">")) asks += l.drop(1).trim() else if (l.startsWith("@")) { part = l.drop(1).substringBefore(' ').toFloatOrNull() ?: part; what = l.substringAfter(' ') } else if (l.startsWith("!")) wrong = l.drop(1)
            if (l.isNotBlank()) synchronized(log) { log += l.take(300); while (log.size > 200) log.removeFirst() }
        } } catch (e: java.io.IOException) { } } }.apply { isDaemon = true; start() }
        try {
            while (!p.waitFor(500, TimeUnit.MILLISECONDS)) { if (stopped()) throw EngineError("Cancelled."); say(part, what, synchronized(log) { log.toList() })
                asks.poll()?.let { a -> share!!(a) { f, t -> part = f; what = t; say(part, what, synchronized(log) { log.toList() }) }; p.outputStream.write("ok\n".toByteArray()); p.outputStream.flush() } }
            if (closing) Thread.sleep(60_000) // leave the project as it is, so this carries on next time
            reader.join(5000); say(part, what, synchronized(log) { log.toList() })
            if (p.exitValue() != 0) throw EngineError(wrong ?: if (p.exitValue() in setOf(137, 9, -9)) "The computer ran out of memory. Try a lower quality." else "The engine stopped unexpectedly. The details are in ${File(work, "log.txt").path}")
        } finally {
            // Wait for the tools and the log too. Windows cannot delete the work files while any of them is open.
            val tools = end(); p.waitFor(10, TimeUnit.SECONDS); tools.forEach { try { it.onExit().get(10, TimeUnit.SECONDS) } catch (e: java.util.concurrent.TimeoutException) { } }; reader.join(5000)
            try { Runtime.getRuntime().removeShutdownHook(bye) } catch (e: IllegalStateException) { } }
    }
}
