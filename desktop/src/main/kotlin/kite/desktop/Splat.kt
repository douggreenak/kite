package kite.desktop

import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.net.http.*
import java.nio.file.*
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.*
import kotlin.math.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
enum class SplatQuality(val title: String, val about: String, val steps: Int, val pixels: Int) {
    PREVIEW("Quick look", "Soft, but shows whether the photos work. Minutes on most computers.", 2500, 640),
    STANDARD("Standard", "Good detail for sharing and looking around.", 7000, 1000),
    HIGH("High detail", "Sharpest. Takes hours without a powerful graphics card.", 30000, 1600),
}

/**
 * The engine finds the camera positions and a rough cloud of points, then stops, because the splat does the rest.
 * Starting from the full cloud instead of a few thousand points gives far more detail for a minute or two of extra work.
 */
fun cameraOptions(q: SplatQuality) = mapOf("end-with" to JsonPrimitive("odm_filterpoints"), "pc-quality" to JsonPrimitive("lowest"), "feature-quality" to JsonPrimitive(if (q == SplatQuality.PREVIEW) "medium" else "high"))
const val CAMERAS = "opensfm/reconstruction.json"; const val CLOUD = "odm_filterpoints/point_cloud.ply"

/** A lens as OpenSfM describes it. Its units are fractions of the photo's longer side. */
class Lens(private val j: JsonObject) {
    val kind = j["projection_type"]!!.jsonPrimitive.content
    val width = j["width"]!!.jsonPrimitive.int; val height = j["height"]!!.jsonPrimitive.int
    private fun n(vararg k: String) = k.firstNotNullOfOrNull { j[it]?.jsonPrimitive?.doubleOrNull } ?: 0.0
    val fx = n("focal_x", "focal"); val fy = n("focal_y", "focal").let { if (it == 0.0) fx else it }
    private val cx = n("c_x"); private val cy = n("c_y"); private val k1 = n("k1"); private val k2 = n("k2"); private val k3 = n("k3"); private val k4 = n("k4"); private val p1 = n("p1"); private val p2 = n("p2")
    init { if (kind !in setOf("perspective", "brown", "fisheye", "fisheye_opencv")) throw EngineError("Photos from this kind of camera ($kind) cannot be used for a splat. Use ordinary photos, not 360° ones.") }

    /** Where a straight-line ray lands in the real, slightly bent photo. */
    fun bend(x: Double, y: Double, out: DoubleArray) {
        val r2 = x * x + y * y
        if (kind.startsWith("fisheye")) {
            val r = sqrt(r2); val t = atan(r); val t2 = t * t
            val d = if (r < 1e-9) 1.0 else t * (1 + t2 * (k1 + t2 * (k2 + t2 * (k3 + t2 * k4)))) / r
            out[0] = fx * x * d + cx; out[1] = fy * y * d + cy
        } else {
            val d = 1 + r2 * (k1 + r2 * (k2 + r2 * k3))
            out[0] = fx * (x * d + 2 * p1 * x * y + p2 * (r2 + 2 * x * x)) + cx
            out[1] = fy * (y * d + 2 * p2 * x * y + p1 * (r2 + 2 * y * y)) + cy
        }
    }

    /** The widest straight view with no empty corners. Fisheye lenses lose their edges. */
    val straight: Double by lazy {
        val big = max(width, height).toDouble(); val hx = width / big / 2; val hy = height / big / 2; val o = DoubleArray(2); var f = min(fx, fy) * 0.9
        while (f < 5 * fx) {
            var ok = true
            for (i in 0..40) { val u = -1 + i / 20.0
                for ((x, y) in listOf(u * hx to -hy, u * hx to hy, -hx to u * hy, hx to u * hy)) { bend(x / f, y / f, o); if (abs(o[0]) > hx || abs(o[1]) > hy) ok = false } }
            if (ok) break; f *= 1.01
        }
        f
    }
}

class Shot3(val name: String, val lens: Lens, val turn: DoubleArray, val move: DoubleArray) {
    /** World to camera, row by row. */
    val m: DoubleArray = run {
        val t = sqrt(turn.sumOf { it * it }); if (t < 1e-12) return@run doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        val (x, y, z) = turn.map { it / t }; val c = cos(t); val s = sin(t); val d = 1 - c
        doubleArrayOf(c + x * x * d, x * y * d - z * s, x * z * d + y * s, y * x * d + z * s, c + y * y * d, y * z * d - x * s, z * x * d - y * s, z * y * d + x * s, c + z * z * d)
    }
    val at = DoubleArray(3) { i -> -(m[i] * move[0] + m[3 + i] * move[1] + m[6 + i] * move[2]) }
    val ahead = doubleArrayOf(m[6], m[7], m[8])
    val quaternion: DoubleArray = run { val t = sqrt(turn.sumOf { it * it }); val k = if (t < 1e-12) 0.5 else sin(t / 2) / t; doubleArrayOf(cos(t / 2), turn[0] * k, turn[1] * k, turn[2] * k) }
}

/** Where each photo was taken, and some points they agree on. */
class Cameras(text: String, cloud: File? = null) {
    val shots: List<Shot3>
    /** Position, then red, green and blue. */
    val points: List<DoubleArray>
    init {
        // Photos that do not connect make separate groups. Only the largest can be used.
        val g = Json.parseToJsonElement(text).jsonArray.map { it.jsonObject }.maxByOrNull { it["shots"]!!.jsonObject.size } ?: throw EngineError("The photos could not be matched.")
        val lens = g["cameras"]!!.jsonObject.mapValues { Lens(it.value.jsonObject) }
        fun v(j: JsonElement) = j.jsonArray.map { it.jsonPrimitive.double }.toDoubleArray()
        shots = g["shots"]!!.jsonObject.map { (n, s) -> val o = s.jsonObject; Shot3(n, lens[o["camera"]!!.jsonPrimitive.content]!!, v(o["rotation"]!!), v(o["translation"]!!)) }.sortedBy { it.name }
        val few = (g["points"] as? JsonObject)?.values?.map { val o = it.jsonObject; v(o["coordinates"]!!) + v(o["color"]!!) } ?: emptyList()
        points = cloud?.takeIf { it.exists() }?.let { readCloud(it, START) }?.takeIf { it.size > few.size } ?: few
        if (shots.size < 3 || points.size < 50) throw EngineError("Too few photos fit together. Take more, with each one overlapping the last by at least two thirds.")
    }

    /**
     * Which way is up. Drone photos with GPS already have height on the third axis. For anything else the engine guesses as if
     * the photos looked down from the air, so use the cameras: people hold them level, which keeps their sideways axis flat.
     */
    fun up(mode: Mode): DoubleArray {
        if (mode == Mode.DJI) return doubleArrayOf(0.0, 0.0, 1.0)
        val a = DoubleArray(9)
        for (s in shots) for (i in 0..2) for (j in 0..2) a[i * 3 + j] += (s.m[i] * s.m[j] - 0.1 * s.m[3 + i] * s.m[3 + j]) / shots.size
        // The smallest eigenvector, by repeatedly multiplying with the flipped matrix.
        val mean = DoubleArray(3) { i -> -shots.sumOf { it.m[3 + i] } }; var v = mean.copyOf()
        repeat(500) { val w = DoubleArray(3) { i -> 1.2 * v[i] - (0..2).sumOf { a[i * 3 + it] * v[it] } }; val l = sqrt(w.sumOf { it * it }); if (l < 1e-9) return doubleArrayOf(0.0, 0.0, 1.0); v = DoubleArray(3) { w[it] / l } }
        return if ((0..2).sumOf { v[it] * mean[it] } < 0) DoubleArray(3) { -v[it] } else v
    }

    /** Where the browser should start looking from. */
    fun view(mode: Mode): String {
        val mid = DoubleArray(3) { i -> points.map { it[i] }.sorted()[points.size / 2] }
        val far = points.map { p -> sqrt((0..2).sumOf { (p[it] - mid[it]).pow(2) }) }.sorted()[(points.size * 0.8).toInt()]
        fun a(v: DoubleArray) = JsonArray(v.map { JsonPrimitive(it) })
        return buildJsonObject { put("mode", mode.name); put("middle", a(mid)); put("reach", far); put("up", a(up(mode)))
            // Looking wider than the photos did shows ragged edges.
            shots[shots.size / 2].lens.let { put("fov", Math.toDegrees(2 * atan(it.height / 2.0 / max(it.width, it.height) / it.straight))) }
            putJsonArray("cameras") { shots.forEach { s -> addJsonObject { put("at", a(s.at)); put("ahead", a(s.ahead)) } } } }.toString()
    }

    /** Straightens and shrinks the photos, and writes them with their positions in COLMAP's layout, which splat trainers read. */
    fun write(photos: (String) -> File, to: File, pixels: Int, stopped: () -> Boolean, progress: (Int) -> Unit) {
        to.deleteRecursively(); val im = File(to, "images").apply { mkdirs() }; val sp = File(to, "sparse/0").apply { mkdirs() }
        // Each full photo takes up to 200 MB while open, so only two at once.
        val pool = Executors.newFixedThreadPool(2); val n = AtomicInteger()
        try {
            val lines = shots.mapIndexed { i, s -> pool.submit<Pair<String, String>> {
                if (stopped()) throw EngineError("Cancelled.")
                val id = i + 1; val name = "%05d.jpg".format(id); val b = straighten(photos(s.name), s.lens, pixels); jpeg(b, File(im, name))
                val f = s.lens.straight * max(b.width, b.height); progress(n.incrementAndGet())
                "$id PINHOLE ${b.width} ${b.height} $f $f ${b.width / 2.0} ${b.height / 2.0}" to "$id ${s.quaternion.joinToString(" ")} ${s.move.joinToString(" ")} $id $name\n"
            } }.map { try { it.get() } catch (e: ExecutionException) { throw e.cause ?: e } }
            File(sp, "cameras.txt").writeText(lines.joinToString("\n") { it.first } + "\n"); File(sp, "images.txt").writeText(lines.joinToString("\n") { it.second } + "\n")
            File(sp, "points3D.txt").bufferedWriter().use { w -> points.forEachIndexed { i, p -> w.write("${i + 1} ${p[0]} ${p[1]} ${p[2]} ${p[3].toInt()} ${p[4].toInt()} ${p[5].toInt()} 1.0\n") } }
        } finally { pool.shutdownNow() }
    }

    companion object {
        /** How many points to start from. More is slower to train. */
        const val START = 100_000

        /** Reads up to [most] evenly spread points from the engine's cloud. */
        fun readCloud(f: File, most: Int): List<DoubleArray> = java.io.DataInputStream(f.inputStream().buffered(1 shl 20)).use { i ->
            val head = StringBuilder(); while (!head.endsWith("end_header\n")) { val c = i.read(); if (c < 0 || head.length > 20_000) return emptyList(); head.append(c.toChar()) }
            val lines = head.lines().map { it.trim() }; if ("format binary_little_endian 1.0" !in lines) return emptyList()
            val count = lines.first { it.startsWith("element vertex ") }.substringAfterLast(' ').toInt(); val at = HashMap<String, Int>(); var size = 0
            // Columns are found by name: the engine writes colours as red, blue, green.
            for (l in lines.filter { it.startsWith("property ") }) { val (_, type, name) = l.split(' '); at[name] = size; size += when (type) { "float", "int", "uint", "float32" -> 4; "double" -> 8; "uchar", "char", "uint8" -> 1; "short", "ushort" -> 2; else -> return emptyList() } }
            val p = listOf("x", "y", "z").map { at[it] ?: return emptyList() }; val c = listOf("red", "green", "blue").map { at[it] ?: return emptyList() }
            val row = ByteArray(size); val b = java.nio.ByteBuffer.wrap(row).order(java.nio.ByteOrder.LITTLE_ENDIAN); val out = ArrayList<DoubleArray>(min(count, most)); val r = java.util.Random(1)
            for (k in 0 until count) { i.readFully(row); if (r.nextInt(count - k) < most - out.size) out += DoubleArray(6) { if (it < 3) b.getFloat(p[it]).toDouble() else (row[c[it - 3]].toInt() and 255).toDouble() } }
            out
        }

        fun straighten(f: File, lens: Lens, pixels: Int): BufferedImage {
            var src = ImageIO.read(f) ?: throw EngineError("${f.name} could not be opened.")
            // The engine may have turned a sideways photo upright.
            if ((src.width > src.height) != (lens.width > lens.height) && lens.width != lens.height) src = upright(src, f)
            val k = min(1.0, pixels / max(src.width, src.height).toDouble()); val w = (src.width * k).roundToInt(); val h = (src.height * k).roundToInt()
            var sw = src.width; var sh = src.height; var px = src.getRGB(0, 0, sw, sh, null, 0, sw)
            // Halve first so fine detail is averaged instead of skipped.
            while (sw >= 2 * w && sh >= 2 * h) { val a = sw / 2; val b = sh / 2; val o = IntArray(a * b)
                for (y in 0 until b) for (x in 0 until a) { val i = y * 2 * sw + x * 2; val c1 = px[i]; val c2 = px[i + 1]; val c3 = px[i + sw]; val c4 = px[i + sw + 1]
                    fun c(s: Int) = ((c1 shr s and 255) + (c2 shr s and 255) + (c3 shr s and 255) + (c4 shr s and 255) + 2) / 4
                    o[y * a + x] = c(16) shl 16 or (c(8) shl 8) or c(0) }
                px = o; sw = a; sh = b }
            val big = max(w, h).toDouble(); val sbig = max(sw, sh).toDouble(); val fl = lens.straight; val o = DoubleArray(2); val out = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                lens.bend((x + 0.5 - w / 2.0) / big / fl, (y + 0.5 - h / 2.0) / big / fl, o)
                val u = (o[0] * sbig + sw / 2.0 - 0.5).coerceIn(0.0, sw - 1.001); val v = (o[1] * sbig + sh / 2.0 - 0.5).coerceIn(0.0, sh - 1.001)
                val i = v.toInt() * sw + u.toInt(); val a = u - floor(u); val b = v - floor(v); val c1 = px[i]; val c2 = px[i + 1]; val c3 = px[i + sw]; val c4 = px[i + sw + 1]
                fun c(s: Int) = (((c1 shr s and 255) * (1 - a) + (c2 shr s and 255) * a) * (1 - b) + ((c3 shr s and 255) * (1 - a) + (c4 shr s and 255) * a) * b + 0.5).toInt()
                out[y * w + x] = c(16) shl 16 or (c(8) shl 8) or c(0)
            }
            return BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply { setRGB(0, 0, w, h, out, 0, w) }
        }
        private fun upright(i: BufferedImage, f: File): BufferedImage {
            val way = try { com.drew.imaging.ImageMetadataReader.readMetadata(f).getFirstDirectoryOfType(com.drew.metadata.exif.ExifIFD0Directory::class.java)?.getInteger(274) } catch (e: Exception) { null }
            val w = i.width; val h = i.height; val o = BufferedImage(h, w, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until h) for (x in 0 until w) if (way == 8) o.setRGB(y, w - 1 - x, i.getRGB(x, y)) else o.setRGB(h - 1 - y, x, i.getRGB(x, y))
            return o
        }
        fun jpeg(i: BufferedImage, to: File) {
            val w = ImageIO.getImageWritersByFormatName("jpg").next()
            try { ImageIO.createImageOutputStream(to).use { s -> w.output = s; w.write(null, IIOImage(i, null, null), w.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.94f }) } } finally { w.dispose() }
        }
    }
}

/** Brush, a free program that trains splats on almost any graphics card. It comes with Splatter. A copy without it downloads it once. */
object Brush {
    private const val VERSION = "0.3.0"; private const val FROM = "https://github.com/ArthurBrussee/brush/releases/download/v$VERSION"
    private val os = System.getProperty("os.name").lowercase(); private val arm = System.getProperty("os.arch") in setOf("aarch64", "arm64")
    private class Pack(val url: String, val sha: String)
    /** The checksums are fixed here, so a changed download is refused. */
    private val pack: Pack? = when {
        "win" in os -> Pack("$FROM/brush-app-x86_64-pc-windows-msvc.zip", "b68e3e9cf052d51bf3ee30776fa5a364de7f2ba13b58443128ff797bb7bcfcd6")
        "mac" in os && arm -> Pack("$FROM/brush-app-aarch64-apple-darwin.tar.xz", "65b2631398c839be3c1d4d7160fe2326389dec87830aac0710985e6690a1048c")
        "mac" in os -> Pack("https://github.com/douggreenak/kite/releases/download/brush-$VERSION/brush-app-x86_64-apple-darwin.tar.xz", "0d042ca51be999740895804454d5e1b319db474529951be7f990324d103c034a")
        !arm -> Pack("$FROM/brush-app-x86_64-unknown-linux-gnu.tar.xz", "4f0f9a8785d1951c62df26aae247c02c5bba32b00f40b06df4e1c9b867399e20")
        else -> null
    }
    private val home get() = File(App.library.root, ".tools/brush-$VERSION")
    private fun program() = Here.folder?.let { File(it, "brush") }?.listFiles()?.firstOrNull { it.name in setOf("brush_app", "brush_app.exe") } ?: home.walkTopDown().firstOrNull { it.isFile && it.name in setOf("brush_app", "brush_app.exe") }
    val installed get() = program() != null

    @Synchronized fun ready(say: (String) -> Unit): File {
        program()?.let { return it }
        val p = pack ?: throw EngineError("Splats cannot be made on this kind of computer yet.")
        say("Downloading the splat tool (once only)…"); val tmp = File(home.parentFile, "brush.new").apply { deleteRecursively(); mkdirs() }; val f = File(tmp, p.url.substringAfterLast('/'))
        try {
            val a = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(15)).build().send(HttpRequest.newBuilder(URI(p.url)).timeout(Duration.ofMinutes(60)).build(), HttpResponse.BodyHandlers.ofInputStream())
            if (a.statusCode() != 200) throw EngineError("The splat tool could not be downloaded (${a.statusCode()}).")
            val d = MessageDigest.getInstance("SHA-256"); val all = a.headers().firstValueAsLong("Content-Length").orElse(0); var got = 0L; val b = ByteArray(1 shl 16)
            a.body().use { i -> f.outputStream().use { o -> while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); d.update(b, 0, n); got += n; if (all > 0) say("Downloading the splat tool: ${got * 100 / all}% of ${all / 1_000_000} MB (once only)") } } }
            if (d.digest().joinToString("") { "%02x".format(it) } != p.sha) throw EngineError("The splat tool did not download correctly. Try again.")
            if (f.name.endsWith(".zip")) Node.unzip(f, tmp) else { val t = ProcessBuilder("tar", "xf", f.path, "-C", tmp.path).redirectErrorStream(true).start(); val said = t.inputStream.bufferedReader().readText(); if (t.waitFor() != 0) throw EngineError("The splat tool could not be unpacked. ${said.take(200)}") }
            f.delete(); home.deleteRecursively(); Files.move(tmp.toPath(), home.toPath())
        } catch (e: java.io.IOException) { throw EngineError("The splat tool could not be downloaded. Check your internet connection.") } finally { tmp.deleteRecursively() }
        return program()?.apply { setExecutable(true) } ?: throw EngineError("The splat tool could not be unpacked.")
    }

    @Volatile private var closing = false

    /** Trains until done. [progress] gets steps finished and seconds taken. Returns the finished splat. */
    fun train(data: File, q: SplatQuality, stopped: () -> Boolean, progress: (Int, Double) -> Unit): File {
        val exe = ready {}; val out = File(data.parentFile, "steps").apply { deleteRecursively(); mkdirs() }; val said = File(data.parentFile, "splat.log")
        val every = q.steps / 50
        // It reports nothing when run by another program, so its regular saves show how far it is.
        val p = ProcessBuilder(exe.path, data.path, "--total-steps", "${q.steps}", "--max-resolution", "${q.pixels}", "--export-every", "$every", "--eval-every", "10000000", "--export-path", out.path, "--export-name", "{iter}.ply")
            .directory(home.apply { mkdirs() }) // it keeps speed settings for this graphics card where it runs
           .redirectErrorStream(true).redirectOutput(said).start()
        val end = Thread { closing = true; p.destroyForcibly() }; Runtime.getRuntime().addShutdownHook(end); val t0 = System.nanoTime(); var last = 0
        fun saves() = (out.listFiles() ?: emptyArray()).mapNotNull { f -> f.nameWithoutExtension.toIntOrNull()?.let { it to f } }.sortedBy { it.first }
        try {
            while (!p.waitFor(700, TimeUnit.MILLISECONDS)) {
                if (stopped()) throw EngineError("Cancelled.")
                val s = saves(); s.lastOrNull()?.let { (n, _) -> if (n > last) { last = n; progress(n, (System.nanoTime() - t0) / 1e9) } }
                // The newest may be half written, so keep the one before it too.
                s.dropLast(2).forEach { it.second.delete() }
            }
            // Splatter is closing. Leave the project as it is, so the splat starts again next time.
            if (closing) Thread.sleep(60_000)
            val f = saves().lastOrNull { it.first >= q.steps }?.second
            if (p.exitValue() != 0 || f == null || f.length() < 1000) { val t = said.readText().takeLast(1500)
                throw EngineError(if (listOf("adapter", "OutOfMemory", "out of memory", "device lost", "DeviceLost").any { it in t }) "The graphics card could not do this. Update its driver, or try Quick look." else "Making the splat failed. ${t.trim().lines().lastOrNull { it.isNotBlank() }?.take(200) ?: ""}") }
            return f
        } finally { p.destroyForcibly(); p.waitFor(10, TimeUnit.SECONDS); try { Runtime.getRuntime().removeShutdownHook(end) } catch (e: IllegalStateException) { } }
    }
}

class SplatResult(val dir: File) {
    val file = File(dir, "splat.ply"); val view = File(dir, "view.json")
    val exists get() = file.length() > 0 && view.length() > 0
}
