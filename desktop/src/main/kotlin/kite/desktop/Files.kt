package kite.desktop

import com.drew.imaging.ImageMetadataReader
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import com.drew.metadata.xmp.XmpDirectory
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.*
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kite.core.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

/** DJI is the main one: maps, 3D models and splats from drone photos. Other photos have no map, only a splat. */
@Serializable enum class Mode(val title: String, val short: String) { DJI("DJI drone", "DJI MODE"), OTHER("Other photos", "OTHER PHOTOS MODE") }

@Serializable
data class Photo(
    val name: String, val lat: Double? = null, val lon: Double? = null, val height: Double? = null,
    val heading: Double? = null, val pitch: Double? = null, val time: Long? = null, val camera: String? = null,
    /** Higher is sharper. Only comparable between photos of the same place. */
    val sharpness: Double = 0.0, val brightness: Double = 128.0,
    val dji: Boolean = false,
) { val fromDji: Boolean get() = dji || camera?.matches(Regex("FC\\d+.*")) == true
    val point: GeoPoint? get() = if (lat != null && lon != null) GeoPoint(lat, lon) else null }

/** [photos] is only kept for jobs this app does itself. */
@Serializable data class Job(val node: String, val id: String, val quality: Quality, val photos: List<String> = emptyList(), /** Only the aerial map, without a 3D model. */ val flat: Boolean = false)

/** A splat being made. [job] is set while the engine finds the camera positions. */
@Serializable data class SplatJob(val quality: SplatQuality, val photos: List<String>, val job: Job? = null)

@Serializable
data class Project(val name: String, val created: Long, val area: List<GeoPoint> = emptyList(), val photos: List<Photo> = emptyList(), val job: Job? = null, val built: Boolean = false,
    /** Projects from before there were modes were all made from drone photos. */
    val mode: Mode = Mode.DJI, val splat: SplatJob? = null,
    /** A splat to make as soon as the map and model are done. */
    val next: SplatJob? = null)

/** In DJI mode, leaves out the odd picture that is not from the drone, such as a saved map. It would leave marks in the result. */
fun fromTheDrone(p: List<Photo>, mode: Mode): List<Photo> { val d = p.filter { it.fromDji }; return if (mode == Mode.DJI && d.size >= 3 && d.size >= p.size * 0.8) d else p }

/** Projects live in the Splatter folder. People who used the app when it was called Kite keep their old folder, so nothing goes missing. */
fun homeFolder(user: File) = File(user, "Kite").takeIf { File(it, "Projects").isDirectory && !File(user, "Splatter").exists() } ?: File(user, "Splatter")

class Library(val root: File = System.getenv("KITE_HOME")?.let(::File) ?: homeFolder(File(System.getProperty("user.home")))) {
    val projects = File(root, "Projects").apply { mkdirs() }
    val missions = File(root, "Missions").apply { mkdirs() }

    fun list(): List<File> = projects.listFiles { f -> File(f, "project.json").exists() }?.sortedByDescending { File(it, "project.json").lastModified() } ?: emptyList()
    fun load(dir: File): Project? = try { json.decodeFromString(File(dir, "project.json").readText()) } catch (e: Exception) { null }
    fun save(dir: File, p: Project) = write(File(dir, "project.json"), json.encodeToString(p))
    fun create(name: String, mode: Mode = Mode.DJI): File {
        val base = clean(name).ifBlank { if (mode == Mode.DJI) "Map" else "Splat" }; var d = File(projects, base); var n = 2
        while (d.exists()) d = File(projects, "$base ${n++}")
        File(d, "photos").mkdirs(); save(d, Project(d.name, System.currentTimeMillis(), mode = mode)); return d
    }
    /** Gives a new project's folder the name it has just been given. Returns the old folder if it could not be moved. */
    fun settle(dir: File): File { val name = load(dir)?.name ?: return dir; if (name == dir.name) return dir; var d = File(projects, name); var n = 2; while (d.exists()) d = File(projects, "$name ${n++}")
        return try { Files.move(dir.toPath(), d.toPath()); d } catch (e: java.io.IOException) { dir } }
    /** Only the name shown. The folder keeps its name, so nothing that points to it breaks. */
    fun rename(dir: File, name: String) { val n = clean(name); if (n.isNotBlank()) load(dir)?.let { save(dir, it.copy(name = n)) } }
    /** Goes to the recycle bin where there is one. Returns false if it could not be moved. */
    fun delete(dir: File): Boolean { require(dir.parentFile == projects); return try { java.awt.Desktop.getDesktop().moveToTrash(dir) } catch (e: Exception) { false } }
    fun missionFiles(): List<Pair<File, Mission>> = (missions.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).sortedByDescending { it.lastModified() }
        .mapNotNull { f -> try { f to Mission.fromJson(f.readText()) } catch (e: Exception) { null } }
    fun save(m: Mission) = write(File(missions, clean(m.id) + ".json"), m.toJson())

    companion object {
        fun clean(s: String) = s.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().trim('.').take(60)
        /** Writes beside the old file and swaps, so a crash cannot leave half a file. */
        fun write(f: File, text: String) {
            val t = File(f.path + ".new"); t.writeText(text)
            Files.move(t.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

data class ImportResult(val added: Int, val already: Int, val failed: List<String>)

object PhotoImport {
    private val jpeg = setOf("jpg", "jpeg"); private val plain = setOf("png", "tif", "tiff", "bmp"); private val apple = setOf("heic", "heif")
    private fun all(from: File) = from.walkTopDown().onEnter { !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }.sortedBy { it.path }.toList()
    fun find(from: File): List<File> = all(from).filter { it.extension.lowercase() in jpeg }
    /** Every kind of photo that [toJpeg] can deal with. */
    fun findAny(from: File): List<File> = all(from).filter { it.extension.lowercase() in jpeg + plain + apple }

    /** Turns other kinds of picture into JPEG copies in [tmp]. JPEGs come back as they are. Null when this computer cannot read it. */
    fun toJpeg(f: File, tmp: File): File? {
        val e = f.extension.lowercase(); if (e in jpeg) return f
        val to = File(tmp, UUID.nameUUIDFromBytes(f.parent.orEmpty().toByteArray()).toString().take(8)).apply { mkdirs() }.let { File(it, "${f.nameWithoutExtension}.jpg") }
        if (e in apple) {
            val cmd = if ("mac" in System.getProperty("os.name").lowercase()) listOf("sips", "-s", "format", "jpeg", "-s", "formatOptions", "95", f.path, "--out", to.path) else listOf("heif-convert", "-q", "95", f.path, to.path)
            return try { val p = ProcessBuilder(cmd).redirectErrorStream(true).start(); p.inputStream.readBytes(); if (p.waitFor() == 0 && to.length() > 0) to else null } catch (x: java.io.IOException) { null }
        }
        val i = try { ImageIO.read(f) } catch (x: Exception) { null } ?: return null
        val flat = BufferedImage(i.width, i.height, BufferedImage.TYPE_INT_RGB); flat.createGraphics().apply { color = java.awt.Color.WHITE; fillRect(0, 0, i.width, i.height); drawImage(i, 0, 0, null); dispose() }
        Cameras.jpeg(flat, to); return to
    }

    private fun hash(f: File): String {
        val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 16)
        f.inputStream().use { i -> while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /** Copies photos in and reads each copy back to check it. Never changes or deletes anything in [files]. */
    fun copy(files: List<File>, into: File, progress: (Int) -> Unit): ImportResult {
        into.mkdirs(); var added = 0; var same = 0; val failed = ArrayList<String>()
        files.forEachIndexed { i, f ->
            try {
                val h = hash(f)
                // Cards reuse names such as DJI_0001.JPG in every folder, so a clash may be a different photo.
                var to = File(into, f.name); var n = 2
                while (to.exists() && hash(to) != h) to = File(into, "${f.nameWithoutExtension}_${n++}.${f.extension}")
                if (to.exists()) same++ else {
                    val part = File(into, ".${to.name}.part"); f.copyTo(part, true)
                    if (hash(part) != h) { part.delete(); throw java.io.IOException("the copy did not match") }
                    Files.move(part.toPath(), to.toPath()); to.setLastModified(f.lastModified()); added++
                }
            } catch (e: Exception) { failed += "${f.name}: ${e.message}" }
            progress(i + 1)
        }
        return ImportResult(added, same, failed)
    }

    fun read(f: File): Photo {
        var p = Photo(f.name)
        try {
            val m = ImageMetadataReader.readMetadata(f)
            m.getFirstDirectoryOfType(GpsDirectory::class.java)?.geoLocation?.let { if (!it.isZero) p = p.copy(lat = it.latitude, lon = it.longitude) }
            m.getFirstDirectoryOfType(ExifSubIFDDirectory::class.java)?.dateOriginal?.let { p = p.copy(time = it.time) }
            m.getFirstDirectoryOfType(com.drew.metadata.exif.ExifIFD0Directory::class.java)?.let { d -> d.getString(272)?.let { p = p.copy(camera = it.trim()) }; if (d.getString(271)?.contains("DJI", true) == true) p = p.copy(dji = true) }
            // DJI writes the camera angle and height above takeoff in its own fields.
            val x = m.getDirectoriesOfType(XmpDirectory::class.java).flatMap { it.xmpProperties.entries }.associate { it.key.substringAfter(':') to it.value }
            fun v(k: String) = x[k]?.replace("+", "")?.toDoubleOrNull()
            if ("GimbalPitchDegree" in x || "FlightYawDegree" in x) p = p.copy(dji = true)
            p = p.copy(height = v("RelativeAltitude"), heading = v("GimbalYawDegree") ?: v("FlightYawDegree"), pitch = v("GimbalPitchDegree"))
        } catch (e: Exception) { }
        try { small(f, 1000)?.let { val (s, b) = measure(it); p = p.copy(sharpness = s, brightness = b) } } catch (e: Exception) { }
        return p
    }

    fun readAll(files: List<File>, known: Map<String, Photo>, progress: (Int) -> Unit): List<Photo> {
        val pool = Executors.newFixedThreadPool((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)); val n = AtomicInteger()
        try { return files.map { f -> pool.submit<Photo> { (known[f.name] ?: read(f)).also { progress(n.incrementAndGet()) } } }.map { it.get() } } finally { pool.shutdown() }
    }

    /** Decodes a reduced copy without loading the full photo. */
    fun small(f: File, width: Int): BufferedImage? = ImageIO.createImageInputStream(f).use { s ->
        val r = ImageIO.getImageReaders(s).asSequence().firstOrNull() ?: return null
        try { r.input = s; val k = (r.getWidth(0) / width).coerceAtLeast(1); r.read(0, r.defaultReadParam.apply { setSourceSubsampling(k, k, 0, 0) }) } finally { r.dispose() }
    }

    private fun measure(i: BufferedImage): Pair<Double, Double> {
        val w = i.width; val h = i.height; val rgb = i.getRGB(0, 0, w, h, null, 0, w)
        val g = IntArray(w * h) { val c = rgb[it]; ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 }
        var sum = 0.0; var sq = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) { val k = y * w + x; val l = (4 * g[k] - g[k - 1] - g[k + 1] - g[k - w] - g[k + w]).toDouble(); sum += l; sq += l * l; n++ }
        return (sq / n - (sum / n) * (sum / n)) to g.average()
    }
}

data class Review(val blurry: Set<String>, val dark: Set<String>, val bright: Set<String>, val unplaced: Set<String>, val shots: List<Shot>, val coverage: Coverage?) {
    val problems: Int get() = (blurry + dark + bright + unplaced).size
}

fun review(photos: List<Photo>, area: List<GeoPoint>, mode: Mode = Mode.DJI): Review {
    val mid = photos.map { it.sharpness }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
    // Snow and water look soft to any test, so a photo is only suspect next to its neighbours.
    val blurry = photos.filter { it.sharpness < mid * 0.25 }.map { it.name }.toSet()
    val shots = photos.filter { it.name !in blurry }.mapNotNull { p -> val at = p.point; val h = p.height; if (at != null && h != null && h > 2) Shot(at, h, p.heading ?: 0.0, p.pitch ?: -90.0) else null }
    return Review(blurry, photos.filter { it.brightness < 35 }.map { it.name }.toSet(), photos.filter { it.brightness > 225 }.map { it.name }.toSet(), if (mode == Mode.DJI) photos.filter { it.point == null }.map { it.name }.toSet() else emptySet(),
        shots, if (area.size > 2 && shots.isNotEmpty()) Coverage(area, shots) else null)
}

/** The other mode, when most of the photos clearly belong there. */
fun betterMode(photos: List<Photo>, now: Mode): Mode? {
    if (photos.isEmpty()) return null
    val dji = photos.count { it.fromDji }.toDouble() / photos.size
    return if (now == Mode.DJI && dji < 0.5) Mode.OTHER else if (now == Mode.OTHER && dji > 0.5) Mode.DJI else null
}

/** The saved mission these photos most likely came from. */
fun matchMission(photos: List<Photo>, missions: List<Mission>): Mission? = missions.filter { (it.mapping?.area?.size ?: 0) > 2 }.map { m ->
    val a = m.mapping!!.area; val f = LocalFrame(a[0]); val l = a.map(f::toLocal); val pad = m.mapping!!.heightAboveGround * 1.5 + 20
    val pts = photos.mapNotNull { it.point }.map(f::toLocal)
    m to if (pts.isEmpty()) 0.0 else pts.count { p -> p.e > l.minOf { it.e } - pad && p.e < l.maxOf { it.e } + pad && p.n > l.minOf { it.n } - pad && p.n < l.maxOf { it.n } + pad }.toDouble() / pts.size
}.filter { it.second > 0.8 }.minByOrNull { Areas.squareMetres(it.first.mapping!!.area) }?.first

/** A name for a new project, so nobody has to think of one first. Camera folders such as DCIM or 100MEDIA say nothing useful. */
fun suggestName(from: List<File>, photos: List<Photo>, mode: Mode): String {
    val f = from.singleOrNull()?.takeIf { it.isDirectory }?.name?.trim().orEmpty()
    if (f.any(Char::isLetter) && Library.clean(f).isNotBlank() && !f.matches(Regex("(?i)dcim|\\d{3}[a-z_]{2,8}\\d*|photos?|pictures|images|downloads|desktop"))) return Library.clean(f)
    val day = photos.mapNotNull { it.time }.minOrNull() ?: System.currentTimeMillis()
    return (if (mode == Mode.DJI) "Flight " else "Photos ") + java.text.SimpleDateFormat("MMM d yyyy").format(java.util.Date(day))
}

/** Opens a web page, file or folder in whatever the computer normally uses. */
fun openOutside(target: String) {
    val f = File(target)
    try {
        val os = System.getProperty("os.name").lowercase()
        when {
            "linux" in os -> ProcessBuilder("xdg-open", target).start()
            f.exists() -> java.awt.Desktop.getDesktop().open(f)
            else -> java.awt.Desktop.getDesktop().browse(java.net.URI(target))
        }
    } catch (e: Exception) { }
}
