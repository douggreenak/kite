package kite.desktop

import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.*
import java.net.http.HttpRequest.BodyPublishers
import java.nio.file.*
import java.time.Duration
import java.util.UUID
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

fun options(q: Quality): Map<String, JsonPrimitive> {
    val both = mapOf("auto-boundary" to JsonPrimitive(true), "gltf" to JsonPrimitive(true), "orthophoto-png" to JsonPrimitive(true), "dsm" to JsonPrimitive(true))
    return both + when (q) {
        Quality.PREVIEW -> mapOf("feature-quality" to JsonPrimitive("medium"), "pc-quality" to JsonPrimitive("lowest"), "mesh-size" to JsonPrimitive(60000), "orthophoto-resolution" to JsonPrimitive(10), "dem-resolution" to JsonPrimitive(20))
        Quality.TERRAIN -> mapOf("feature-quality" to JsonPrimitive("high"), "pc-quality" to JsonPrimitive("medium"), "mesh-size" to JsonPrimitive(300000), "mesh-octree-depth" to JsonPrimitive(11), "dtm" to JsonPrimitive(true), "orthophoto-resolution" to JsonPrimitive(3), "dem-resolution" to JsonPrimitive(5))
        Quality.HIGH -> mapOf("feature-quality" to JsonPrimitive("ultra"), "pc-quality" to JsonPrimitive("high"), "mesh-size" to JsonPrimitive(600000), "mesh-octree-depth" to JsonPrimitive(12), "dtm" to JsonPrimitive(true), "orthophoto-resolution" to JsonPrimitive(2), "dem-resolution" to JsonPrimitive(3))
    }
}

/** Rough memory need in GB. OpenDroneMap's own guide suggests 16 GB for about 250 photos. */
fun memoryNeeded(photos: Int, q: Quality) = 2 + photos * when (q) { Quality.PREVIEW -> 0.025; Quality.TERRAIN -> 0.056; Quality.HIGH -> 0.12 }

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
    fun start(name: String, photos: List<File>, q: Quality, progress: (Int) -> Unit, stopped: () -> Boolean = { false }) = begin(name, photos, options(q), emptyList(), progress, stopped)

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
            // They only belong together: another run puts the cameras in slightly different places.
            cloud.delete(); File(tmp, CLOUD).takeIf { it.exists() }?.let { Files.move(it.toPath(), cloud.toPath()) }
            Files.move(f.toPath(), into.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: java.io.IOException) { throw EngineError("The camera positions could not be saved: ${e.message}") } finally { zip.delete(); tmp.deleteRecursively() }
    }

    /** Downloads the results and swaps them in only once they are complete. */
    fun fetch(id: String, into: File) {
        val zip = File(into.parentFile, ".results.zip"); val tmp = File(into.parentFile, ".results.new")
        try {
            val a = http.send(HttpRequest.newBuilder(uri("/task/$id/download/all.zip")).timeout(Duration.ofHours(2)).build(), HttpResponse.BodyHandlers.ofFile(zip.toPath()))
            if (a.statusCode() != 200) throw EngineError("The results could not be downloaded (${a.statusCode()}).")
            tmp.deleteRecursively(); unzip(zip, tmp)
            if (Results(tmp).isEmpty) throw EngineError("Processing finished but produced nothing usable.")
            // Keep one older version rather than throwing work away.
            val old = File(into.parentFile, "results (previous)")
            if (into.exists()) { old.deleteRecursively(); Files.move(into.toPath(), old.toPath()) }
            Files.move(tmp.toPath(), into.toPath())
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

class Results(val dir: File) {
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
    val exports get() = listOf("3D model (GLB)" to model, "Aerial map (GeoTIFF)" to ortho, "Aerial map (PNG)" to picture, "Surface heights (GeoTIFF)" to surface, "Bare ground heights (GeoTIFF)" to ground, "Point cloud (LAZ)" to points, "Quality report (PDF)" to report).mapNotNull { (n, f) -> f?.let { n to it } }
}

/** Runs the engine on this computer inside Docker. */
object Docker {
    const val IMAGE = "opendronemap/nodeodm:3.6.2"; const val NAME = "kite-engine"; const val PORT = 3737
    const val ADDRESS = "http://127.0.0.1:$PORT"

    // Apps opened from the Mac dock do not get the terminal's search path.
    private val exe: String? by lazy {
        val dirs = (System.getenv("PATH") ?: "").split(File.pathSeparator) + listOf("/usr/local/bin", "/opt/homebrew/bin", "/Applications/Docker.app/Contents/Resources/bin", "C:\\Program Files\\Docker\\Docker\\resources\\bin", System.getProperty("user.home") + "/.docker/bin")
        dirs.flatMap { listOf(File(it, "docker"), File(it, "docker.exe")) }.firstOrNull { it.isFile && it.canExecute() }?.path
    }
    private fun run(vararg a: String, seconds: Long = 20, line: ((String) -> Unit)? = null): Pair<Int, String> {
        val p = ProcessBuilder(listOf(exe ?: return 127 to "") + a).redirectErrorStream(true).start(); val out = StringBuilder()
        val t = Thread { p.inputStream.bufferedReader().forEachLine { out.appendLine(it); line?.invoke(it) } }.apply { isDaemon = true; start() }
        if (!p.waitFor(seconds, TimeUnit.SECONDS)) { p.destroyForcibly(); return 124 to "Timed out." }
        t.join(2000); return p.exitValue() to out.toString().trim()
    }
    enum class State { MISSING, STOPPED, READY }
    fun state() = if (exe == null) State.MISSING else if (run("version", "--format", "{{.Server.Version}}").first == 0) State.READY else State.STOPPED
    /** Memory Docker may use, in GB. On Mac and Windows this is less than the computer has. */
    fun memory(): Double? = run("info", "--format", "{{.MemTotal}}").second.lines().last().toLongOrNull()?.let { it / 1073741824.0 }

    fun start(say: (String) -> Unit) {
        if (run("image", "inspect", IMAGE).first != 0) {
            say("Downloading the processing engine (about 800 MB, once only)…")
            val r = run("pull", IMAGE, seconds = 3600) { l -> if (l.contains("Pull complete") || l.startsWith("Status")) say("Downloading the processing engine… ${l.take(60)}") }
            if (r.first != 0) throw EngineError("The engine could not be downloaded. ${r.second.lines().last()}")
        }
        say("Starting the processing engine…")
        val made = run("container", "inspect", NAME).first == 0
        // Only this computer can reach it.
        val r = if (made) run("start", NAME) else run("run", "-d", "--name", NAME, "-p", "127.0.0.1:$PORT:3000", "-v", "kite-engine-data:/var/www/data", IMAGE, seconds = 60)
        if (r.first != 0) throw EngineError("The engine did not start. ${r.second.lines().last()}")
        repeat(60) { try { Node(ADDRESS).info(); return } catch (e: EngineError) { Thread.sleep(1000) } }
        throw EngineError("The engine started but is not answering.")
    }
    fun stop() { run("stop", NAME, seconds = 40) }
}
