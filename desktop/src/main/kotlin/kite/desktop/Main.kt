package kite.desktop

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import java.awt.FileDialog
import java.io.File
import java.nio.file.Files
import java.util.prefs.Preferences
import javax.swing.JFileChooser
import kite.core.*
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlinx.coroutines.*

object App {
    private val prefs = Preferences.userRoot().node("com/bethelfairbanks/kite")
    var library = Library()
    var screen by mutableStateOf("Projects")
    var open by mutableStateOf<File?>(null)
    var editing by mutableStateOf<Mission?>(null)
    /** Goes up when files change, so lists read the disk again. */
    var changed by mutableIntStateOf(0)
    var message by mutableStateOf<String?>(null)
    var pano by mutableStateOf<Pano?>(null)
    /** Models and splats that are open, each in its own window. */
    val sights = mutableStateListOf<Sight>()
    fun look(s: Sight) { if (s !in sights) sights += s }
    fun show(s: String) { close(); screen = s; editing = null }
    private var metricNow by mutableStateOf(prefs.getBoolean("metric", false))
    var metric: Boolean get() = metricNow; set(v) { metricNow = v; prefs.putBoolean("metric", v) }
    private var addressNow by mutableStateOf(prefs.get("node", ""))
    /** Another computer's NodeODM, or blank to use the engine inside this app. */
    var address: String get() = addressNow; set(v) { addressNow = v; prefs.put("node", v) }
    val builds = mutableStateMapOf<File, Build>()
    val imports = mutableStateMapOf<File, Import>()
    /** Projects that finished while something else was on screen. */
    val fresh = mutableStateMapOf<File, Boolean>()

    /** Starts a project from photos alone. The kind and the name are worked out from the photos. */
    fun begin(from: List<File>, mode: Mode? = null) { val d = library.create(if (mode == Mode.OTHER) "New splat" else "New project", mode ?: Mode.DJI); changed++; editing = null; screen = "Projects"; open = d; if (from.isNotEmpty()) Import(d, from, mode == null) }
    /** Leaves the open project. A new one that never got any photos is not worth keeping. */
    fun close() { val d = open; open = null; val p = d?.let { library.load(it) } ?: return
        // Only ever removes empty folders, so nothing of anyone's can be lost.
        if (p.photos.isEmpty() && p.name.startsWith("New ") && imports[d]?.running != true && File(d, "photos").list().isNullOrEmpty() && d.list()?.toSet() == setOf("photos", "project.json")) { File(d, "photos").delete(); File(d, "project.json").delete(); d.delete(); changed++ } }
    fun rename(dir: File, name: String) { library.rename(dir, name); changed++ }
    fun delete(dir: File, name: String) { if (open == dir) open = null; thread(isDaemon = true) { message = if (library.delete(dir)) { imports.remove(dir); builds.remove(dir); "$name was moved to the recycle bin." } else "$name could not be moved to the recycle bin. Open its folder to delete it yourself."; changed++ } }
    /** Photos dropped anywhere on the window go to the open project, or start a new one. */
    fun drop(files: List<File>) { if (screen == "Panorama") { if (pano?.running == true) message = "Splatter is still joining the last panorama." else pano = Pano(files); return }
        val o = open.takeIf { screen == "Projects" }
        if (o == null) begin(files) else if (imports[o]?.running != true && builds[o]?.running != true) Import(o, files, false) else message = "Splatter is busy with this project. Try again when it finishes." }

    fun node(j: Job) = Node(j.node)
    /** Reads, changes and saves together so two tasks cannot undo each other's changes. */
    @Synchronized fun change(dir: File, f: (Project) -> Project) { val p = library.load(dir) ?: return; library.save(dir, f(p)); changed++ }
    fun save(m: Mission) { library.save(m); changed++ }

    /** Picks up jobs that were still running when the app was last closed. */
    fun resume() = library.list().forEach { d -> library.load(d)?.let { p -> if (p.job != null) Build(d).follow(p.job) else if (p.splat != null) Build(d).followSplat() else if (p.next != null) Build(d).carryOn() } }
}

/** Photos being copied into a project. It keeps going if another screen is opened. */
class Import(dir: File, from: List<File>, private val decide: Boolean) {
    var dir = dir; private set
    var step by mutableStateOf("Looking for photos…"); private set
    var part by mutableStateOf<Float?>(null); private set
    var running by mutableStateOf(true); private set
    var said by mutableStateOf(""); private set
    init { App.imports[dir] = this; thread(isDaemon = true) { said = try { bring(from) } catch (e: Exception) { "The photos could not be added: ${e.message}" }; running = false } }

    private fun bring(from: List<File>): String {
        val all = from.flatMap { PhotoImport.findAny(it) }; val into = File(dir, "photos"); val tmp = File(dir, ".convert")
        if (all.isEmpty()) return "There are no photos there."
        try {
            val f = all.mapIndexedNotNull { i, x -> part = i.toFloat() / all.size; step = "Opening ${i + 1} of ${all.size}"; PhotoImport.toJpeg(x, tmp) }
            val unread = all.size - f.size; val sorry = if (unread > 0) " $unread could not be opened. iPhone HEIC photos may need saving as JPEG first." else ""
            if (f.isEmpty()) return sorry.trim()
            val c = PhotoImport.copy(f, into) { part = it.toFloat() / f.size; step = "Copying and checking $it of ${f.size}" }
            val here = PhotoImport.find(into); val read = PhotoImport.readAll(here, (App.library.load(dir)?.photos ?: emptyList()).associateBy { it.name }) { part = it.toFloat() / here.size; step = "Reading $it of ${here.size}" }
            App.change(dir) { q -> val mode = if (decide) betterMode(read, q.mode) ?: q.mode else q.mode
                q.copy(photos = read, mode = mode, name = if (q.photos.isEmpty() && q.name.startsWith("New ")) suggestName(from, read, mode) else q.name, area = q.area.ifEmpty { matchMission(read, App.library.missionFiles().map { it.second })?.mapping?.area ?: emptyList() }) }
            if (App.library.load(dir)?.name?.startsWith("New ") == false && dir.name.startsWith("New ")) { tmp.deleteRecursively(); val to = App.library.settle(dir); if (to != dir) { val old = dir; dir = to
                androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { App.imports[to] = this; App.imports.remove(old); if (App.open == old) App.open = to; App.changed++ } } }
            return "${c.added} photos added." + (if (c.already > 0) " ${c.already} were already here." else "") + (if (c.failed.isNotEmpty()) " ${c.failed.size} could not be copied: ${c.failed.first()}" else " Your originals were not changed.") + sorry
        } finally { tmp.deleteRecursively() }
    }
}

/** One model being built. */
class Build(val dir: File) {
    var step by mutableStateOf("Getting ready…"); var part by mutableStateOf<Float?>(null); var error by mutableStateOf<String?>(null)
    var log by mutableStateOf(listOf<String>()); var running by mutableStateOf(true)
    var splat by mutableStateOf(false); private set
    /** Makes the map and model first, then the splat. */
    var both by mutableStateOf(false); private set
    /** The graphics card will take many hours. */
    var slow by mutableStateOf(false); private set
    @Volatile private var stop = false
    init { App.builds[dir] = this }

    private fun work(f: () -> Unit) = thread(isDaemon = true) {
        try { f(); thenSplat() } catch (e: Exception) { error = if (stop) null else e.message ?: "Something went wrong." }
        if (stop || error != null) App.change(dir) { it.copy(next = null) }
        running = false; if (error == null) App.builds.remove(dir)
        val name = App.library.load(dir)?.name ?: dir.name
        if (!stop) { App.fresh[dir] = true; tell(if (error == null) "$name is ready" else "$name needs attention", if (error == null) "Open Splatter to see it." else error!!) }
    }
    /** Picks up between the model and the splat, if Splatter was closed just then. */
    fun carryOn() = work { }
    private fun thenSplat() { val n = App.library.load(dir)?.next ?: return; if (stop) return; both = true; App.change(dir) { it.copy(next = null, splat = n) }; splatNow() }

    /** Makes the map and model, then the splat. */
    fun startBoth(q: Quality, sq: SplatQuality, photos: List<File>) { both = true; App.change(dir) { it.copy(next = SplatJob(sq, photos.map { f -> f.name })) }; start(q, photos) }

    /** [flat] makes only the aerial map, without the 3D model. */
    fun start(q: Quality, photos: List<File>, flat: Boolean = false) = work {
        if (App.address.isBlank()) { val names = photos.map { it.name }; App.change(dir) { it.copy(job = Job(Here.NODE, "", q, names, flat)) }; here(q, names, flat); return@work }
        val at = App.address
        step = "Sending photos…"; part = 0f
        val id = Node(at).start(dir.name, photos, q, { part = it.toFloat() / photos.size; step = "Sending photos: $it of ${photos.size}" }, flat) { stop }
        val j = Job(at, id, q, flat = flat); App.change(dir) { it.copy(job = j) }; watch(j)
    }
    fun follow(j: Job) = work {
        if (j.node == Here.NODE) here(j.quality, j.photos, j.flat) else watch(j)
    }
    /** True while this app does the work itself, so it must stay open. */
    var local by mutableStateOf(false); private set

    /** Builds the map, and the model unless it is [flat], inside this app. */
    private fun here(q: Quality, names: List<String>, flat: Boolean) { local = true; val work = File(dir, "model-work")
        val (find, detail) = when (q) { Quality.PREVIEW -> "low" to "low"; Quality.TERRAIN -> "medium" to "medium"; Quality.HIGH -> "high" to "high" }
        try {
            val out = engine(work, names, if (flat) "map" else "model", find, detail) { f, t -> part = f; step = "Building: $t" }
            step = "Saving the results…"; part = null; App.library.load(dir)?.next?.let { if (it.photos.sorted() == names.sorted()) handOver(out, it) }; Results.keep(out, File(dir, "results")); App.change(dir) { it.copy(built = true) }; Here.wipe(work)
        } finally { App.change(dir) { it.copy(job = null) }; if (stop) Here.wipe(work) }
    }
    /** The model has already found where each photo was taken, at the same level of detail, so the splat starts from that. */
    private fun handOver(out: File, n: SplatJob) { val w = File(dir, "splat-work").apply { mkdirs() }; val key = File(w, "cameras.txt"); key.delete()
        File(out, CAMERAS).copyTo(File(w, "cameras.json"), true); val c = File(w, "cloud.ply"); c.delete(); File(out, CLOUD).takeIf { it.exists() }?.copyTo(c); key.writeText(sameKey(n)) }
    /** Changes when the camera positions would. */
    private fun sameKey(s: SplatJob) = s.photos.sorted().joinToString("\n") + (if (s.quality == SplatQuality.PREVIEW) "\nquick" else "\nfull")
    private fun engine(work: File, names: List<String>, task: String, find: String, detail: String, say: (Float, String) -> Unit): File {
        val p = App.library.load(dir) ?: throw EngineError("The project could not be read."); val use = p.photos.filter { it.name in names }.ifEmpty { names.map { Photo(it) } }; val t0 = System.nanoTime()
        return Here.run(work, use, File(dir, "photos"), p.mode, task, find, detail, { stop }, Fleet.ready, p.name) { f, t, l -> log = l; val min = ((System.nanoTime() - t0) / 60e9).toInt(); say(f, t + if (min > 0) " ($min min so far)" else "") }
    }
    private fun watch(j: Job) = watch(j, { App.change(dir) { it.copy(job = null) } }) { n ->
        step = "Saving the results…"; part = null; n.fetch(j.id, File(dir, "results")); App.change(dir) { it.copy(job = null, built = true) }
    }

    /** Waits for the engine. Returns false if the pilot cancelled. [forget] drops the job from the project. */
    private fun watch(j: Job, forget: () -> Unit, save: (Node) -> Unit): Boolean {
        val n = App.node(j); var missed = 0; var shown = 0.0
        while (true) {
            if (stop) { try { n.cancel(j.id); n.remove(j.id) } catch (e: EngineError) { }; forget(); return false }
            val s = try { n.status(j.id).also { missed = 0 } } catch (e: EngineError) { if (++missed > 40) throw e; Thread.sleep(3000); null } ?: continue
            try { log = n.log(j.id) } catch (e: EngineError) { }
            if (s.finished) {
                if (!s.ok) { forget(); throw EngineError(explain(s, log)) }
                save(n); try { n.remove(j.id) } catch (e: EngineError) { }
                return true
            }
            shown = maxOf(shown, s.progress)
            step = (if (s.code == 10) "Waiting for the engine…" else if (splat) "Step 1 of 3: finding where each photo was taken" else "Building: ${stage(log)}") + if (s.millis > 60000) " (${s.millis / 60000} min so far)" else ""
            part = if (s.code == 10 || splat) null else (shown / 100).toFloat(); Thread.sleep(2000)
        }
    }

    /** Makes a Gaussian splat. Works for DJI photos and any others. */
    fun startSplat(q: SplatQuality, photos: List<String>) { App.change(dir) { it.copy(splat = SplatJob(q, photos)) }; followSplat() }

    fun followSplat() { splat = true; work { splatNow() } }
    private fun splatNow() { splat = true; try { makeSplat() } finally { if (stop || failed) App.change(dir) { it.copy(splat = null) } } }
    @Volatile private var failed = false

    private fun makeSplat() { failed = true
        val p = App.library.load(dir) ?: return; val s = p.splat ?: return; val q = s.quality
        val work = File(dir, "splat-work").apply { mkdirs() }; val found = File(work, "cameras.json"); val cloud = File(work, "cloud.ply"); val key = File(work, "cameras.txt")
        Brush.ready { step = it }
        // Positions stay right for the same photos, so trying another quality skips the first step.
        val same = sameKey(s)
        if (!(found.exists() && key.exists() && key.readText() == same)) {
            var j = s.job
            val here = App.address
            if (j == null && here.isBlank()) { key.delete(); val area = File(work, "engine")
                val out = engine(area, s.photos, "splat", if (q == SplatQuality.PREVIEW) "low" else "medium", if (q == SplatQuality.PREVIEW) "low" else "medium") { f, t -> part = f; step = "Step 1 of 3: $t" }
                keepCameras(out, found, cloud); Here.wipe(area); key.writeText(same)
            } else { if (j == null) {
                step = "Sending photos…"; part = 0f
                val id = Node(here).startCameras(dir.name, s.photos.map { File(dir, "photos/$it") }, q, { part = it.toFloat() / s.photos.size; step = "Sending photos: $it of ${s.photos.size}" }) { stop }
                j = Job(here, id, Quality.PREVIEW); App.change(dir) { it.copy(splat = s.copy(job = j)) }
            }
            key.delete()
            if (!watch(j, { App.change(dir) { it.copy(splat = s.copy(job = null)) } }) { n -> n.cameras(j.id, found, cloud) }) return
            key.writeText(same); App.change(dir) { it.copy(splat = s.copy(job = null)) } }
        }
        step = "Step 2 of 3: preparing the photos"; part = 0f
        val c = Cameras(found.readText(), cloud); val data = File(work, "data")
        c.write({ File(dir, "photos/$it") }, data, q.pixels, { stop }) { part = it.toFloat() / c.shots.size }
        if (stop) return
        step = "Step 3 of 3: making the splat"; part = null
        val hub = Fleet.ready; val where = hub?.let { h -> Fleet.splatsOn.ifEmpty { h.bestForSplats() }.takeIf { it != Hub.HERE } }
        val made = if (where != null) File(work, "splat-made.ply").also { f -> f.delete()
            // One splat cannot be split up, so it goes to the computer with the best graphics card.
            val files = data.walkTopDown().filter { it.isFile }.associate { "data/" + it.relativeTo(data).invariantSeparatorsPath to it.relativeTo(work).invariantSeparatorsPath }
            val piece = Piece("splat", "splat", "Making a splat", q.steps.toDouble(), files, mapOf("splat.ply" to f.name), kotlinx.serialization.json.JsonObject(mapOf("quality" to kotlinx.serialization.json.JsonPrimitive(q.name))))
            hub.run(work, listOf(piece), p.name, { stop }, where, { k, _ -> part = k.toFloat(); step = "Step 3 of 3: making the splat on ${hub.name(where)}, ${(k * 100).toInt()}%" }) { _, desk, end, tell -> doPiece("splat", piece.spec, desk, end, tell) }
        } else Brush.train(data, q, { stop }) { n, sec ->
            part = n.toFloat() / q.steps; val left = sec / n * (q.steps - n)
            step = "Step 3 of 3: making the splat, about ${if (left < 90) "a minute" else if (left < 5400) "${(left / 60).roundToInt()} minutes" else "${(left / 3600).roundToInt()} hours"} left"
            slow = sec / n * q.steps > 4 * 3600
        }
        // Finish the new one beside the old one, and keep one older version.
        val to = File(dir, "splat"); val fresh = File(work, "new").apply { deleteRecursively(); mkdirs() }; val old = File(dir, "splat (previous)")
        Files.move(made.toPath(), File(fresh, "splat.ply").toPath()); File(fresh, "view.json").writeText(c.view(p.mode)); File(fresh, "about.txt").writeText("${c.shots.size} of ${s.photos.size}")
        if (to.exists()) { old.deleteRecursively(); Files.move(to.toPath(), old.toPath()) }
        Files.move(fresh.toPath(), to.toPath()); File(work, "steps").deleteRecursively(); data.deleteRecursively()
        failed = false; App.change(dir) { it.copy(splat = null) }
    }
    fun cancel() { stop = true; step = "Stopping…" }

    companion object {
        private val stages = listOf("odm_report" to "writing the report", "odm_orthophoto" to "making the aerial map", "odm_dem" to "making height maps", "odm_georeferencing" to "placing it on the map", "mvs_texturing" to "adding colour", "odm_meshing" to "making the surface", "odm_filterpoints" to "cleaning up points", "openmvs" to "measuring depth", "opensfm" to "matching photos", "dataset" to "reading photos")
        fun stage(log: List<String>): String { val l = log.lastOrNull { "running" in it.lowercase() && "stage" in it.lowercase() }?.lowercase() ?: return "working"; return stages.firstOrNull { it.first in l }?.second ?: "working" }
        fun explain(s: Status, log: List<String>): String {
            val t = log.joinToString("\n").lowercase()
            return when {
                "not enough overlap" in t || "could not process this dataset" in t || "reconstruction" in t && "no " in t -> "The photos could not be matched. This usually means too little overlap, blur, or snow and water with nothing to match."
                "out of memory" in t || "strange values" in t || "137" in (s.error ?: "") || "killed" in t -> "The computer ran out of memory. Try Quick preview."
                else -> "Processing failed. ${s.error ?: ""} Open the details for the engine's log."
            }
        }
    }
}

object Fmt {
    fun height(m: Double) = if (App.metric) "%.0f m".format(m) else "%.0f ft".format(m * 3.28084)
    fun far(m: Double) = if (App.metric) "%.2f km".format(m / 1000) else "%.2f mi".format(m / 1609.344)
    fun area(a: Double) = if (App.metric) "%.2f ha".format(a / 10_000) else "%.2f acres".format(a / 4046.856)
    fun speed(v: Double) = if (App.metric) "%.1f m/s".format(v) else "%.0f mph".format(v * 2.23694)
}

/** A note from the computer itself, for when Splatter is behind other windows. */
fun tell(title: String, text: String) { try {
    if ("linux" in System.getProperty("os.name").lowercase()) ProcessBuilder("notify-send", "-a", "Splatter", title, text).start()
    else if (java.awt.SystemTray.isSupported()) java.awt.EventQueue.invokeLater { try {
        val i = java.awt.TrayIcon(App::class.java.getResourceAsStream("/splatter.png")!!.use { javax.imageio.ImageIO.read(it) }, "Splatter").apply { isImageAutoSize = true }
        java.awt.SystemTray.getSystemTray().add(i); i.displayMessage(title, text, java.awt.TrayIcon.MessageType.NONE)
        thread(isDaemon = true) { Thread.sleep(15_000); java.awt.EventQueue.invokeLater { java.awt.SystemTray.getSystemTray().remove(i) } }
    } catch (e: Exception) { } }
} catch (e: Exception) { } }

object Pick {
    fun folder(title: String): File? {
        if ("mac" in System.getProperty("os.name").lowercase()) {
            System.setProperty("apple.awt.fileDialogForDirectories", "true")
            try { return FileDialog(null as java.awt.Frame?, title).apply { isVisible = true }.let { d -> d.file?.let { File(d.directory, it) } } } finally { System.setProperty("apple.awt.fileDialogForDirectories", "false") }
        }
        return JFileChooser().apply { dialogTitle = title; fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }.let { if (it.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) it.selectedFile else null }
    }
    fun photos(title: String) = FileDialog(null as java.awt.Frame?, title).apply { isMultipleMode = true; isVisible = true }.files.toList()
    fun file(title: String) = FileDialog(null as java.awt.Frame?, title).apply { isVisible = true }.let { d -> d.file?.let { File(d.directory, it) } }
    fun save(title: String, name: String) = FileDialog(null as java.awt.Frame?, title, FileDialog.SAVE).apply { file = name; isVisible = true }.let { d -> d.file?.let { File(d.directory, it) } }

    /** Memory cards that hold camera photos. */
    fun cards(): List<File> {
        val user = System.getProperty("user.name")
        val roots = listOf("/Volumes", "/media/$user", "/run/media/$user").flatMap { File(it).listFiles()?.toList() ?: emptyList() } + (if (File.separatorChar == '\\') File.listRoots().toList() else emptyList())
        return roots.map { File(it, "DCIM") }.filter { it.isDirectory }
    }
}

/** Lets photos be dropped anywhere on the window. */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Modifier.takesFiles(): Modifier {
    val target = remember { object : androidx.compose.ui.draganddrop.DragAndDropTarget { override fun onDrop(event: androidx.compose.ui.draganddrop.DragAndDropEvent): Boolean {
        val f = (event.dragData() as? androidx.compose.ui.draganddrop.DragData.FilesList)?.readFiles()?.mapNotNull { try { File(java.net.URI(it)) } catch (e: Exception) { null } }.orEmpty(); if (f.isNotEmpty()) App.drop(f); return f.isNotEmpty() } } }
    return dragAndDropTarget({ it.dragData() is androidx.compose.ui.draganddrop.DragData.FilesList }, target)
}

private val colors = darkColorScheme(primary = Color(0xFF5BC8FF), onPrimary = Color(0xFF00344D), secondary = Color(0xFFFFC857), background = Color(0xFF0F1720), surface = Color(0xFF17212B), surfaceVariant = Color(0xFF233341), secondaryContainer = Color(0xFF24506B), onSecondaryContainer = Color.White, error = Color(0xFFFF8A80),
    surfaceContainer = Color(0xFF1D2933), surfaceContainerHigh = Color(0xFF1D2933), surfaceContainerHighest = Color(0xFF233341), surfaceContainerLow = Color(0xFF17212B))

@Composable
fun Root() = MaterialTheme(colors) { Surface(Modifier.fillMaxSize().then(if (Fleet.helper == null) Modifier.takesFiles() else Modifier), color = MaterialTheme.colorScheme.background) { val helping = Fleet.helper; if (helping != null) HelperScreen(helping) else Row {
    NavigationRail(Modifier.width(112.dp), containerColor = MaterialTheme.colorScheme.surface) {
        Text("Splatter", Modifier.padding(vertical = 20.dp), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.secondary)
        for (s in listOf("Projects", "Panorama", "Plan", "Fleet", "Settings")) NavigationRailItem(App.screen == s, { App.show(s) }, { Text(when (s) { "Projects" -> "▦"; "Panorama" -> "◎"; "Plan" -> "✎"; "Fleet" -> "⛭"; else -> "⚙" }, fontSize = 22.sp) }, label = { Text(s) })
        // Stays here after "Later", so the update is never far.
        if (Updates.found != null) NavigationRailItem(false, { Updates.asking = true }, { Text("⬆", fontSize = 22.sp, color = MaterialTheme.colorScheme.secondary) }, label = { Text("Update") })
    }
    Box(Modifier.fillMaxSize()) {
        val o = App.open; val e = App.editing
        when (App.screen) { "Projects" -> if (o != null) key(o) { ProjectScreen(o) } else ProjectList(); "Panorama" -> PanoramaScreen(); "Plan" -> if (e != null) key(e.id) { Planner(e) } else PlanList(); "Fleet" -> FleetScreen(); else -> SettingsScreen() }
        App.message?.let { Snackbar(Modifier.align(Alignment.BottomCenter).padding(20.dp), action = { TextButton({ App.message = null }) { Text("OK") } }) { Text(it) } }
    }
}; UpdateDialog() } }

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--check") kotlin.system.exitProcess(if (selfCheck(args.drop(1))) 0 else 1)
    if (args.firstOrNull() == "--update") kotlin.system.exitProcess(Updates.now())
    Tiles.folder = File(App.library.root, ".map-cache")
    if (args.firstOrNull() == "--helper") { Fleet.startHelper(args[1], args[2], keep = false); while (true) { Thread.sleep(5000); val h = Fleet.helper!!; println("${h.state}; ${h.doing?.let { "${it.title} ${(it.part * 100).toInt()}%" } ?: "free"}; ${h.done} done${h.trouble?.let { "; $it" } ?: ""}") } }
    Fleet.restore(); if (Fleet.helper == null) App.resume()
    Updates.tidy()
    val icon = App::class.java.getResourceAsStream("/splatter.png")!!.use { androidx.compose.ui.graphics.painter.BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap()) }
    // On a Mac the menus go to the top of the screen, where Mac apps have them.
    val mac = "mac" in System.getProperty("os.name").lowercase(); if (mac) System.setProperty("apple.laf.useScreenMenuBar", "true")
    fun chord(k: Key) = KeyShortcut(k, meta = mac, ctrl = !mac)
    application {
        // Work goes on while nobody is at the keyboard, so the computer must not go to sleep.
        LaunchedEffect(Unit) { while (true) { if (Updates.automatic) Updates.check(false); delay(24 * 60 * 60 * 1000L) } }
        LaunchedEffect(Unit) { while (true) { val on = App.builds.values.any { it.running } || Fleet.helper?.doing != null; withContext(Dispatchers.IO) { Awake.keep(on) }; delay(5000) } }
        Window(::exitApplication, rememberWindowState(size = DpSize(1240.dp, 820.dp)), title = "Splatter", icon = icon) { window.minimumSize = java.awt.Dimension(900, 600)
            if (Fleet.helper == null) MenuBar { val k = Key
                Menu("File", 'F') { Item("New project", shortcut = chord(k.N)) { App.begin(emptyList()) }; Item("Close project", enabled = App.open != null, shortcut = chord(k.W)) { App.close() }; if (!mac) { Separator(); Item("Exit", onClick = ::exitApplication) } }
                Menu("Go", 'G') { listOf("Projects" to k.One, "Panorama" to k.Two, "Plan" to k.Three, "Fleet" to k.Four, "Settings" to k.Five).forEach { (n, s) -> Item(n, shortcut = chord(s)) { App.show(n) } } }
                Menu("Help", 'H') { Item("User guide") { openOutside("https://github.com/douggreenak/kite/blob/main/docs/user-guide.md") }; Item("Check for updates") { App.show("Settings"); Updates.check(true) } } }
            Root() }
        if (Fleet.helper == null) App.sights.forEach { s -> key(s) { Window({ App.sights -= s }, rememberWindowState(size = DpSize(1180.dp, 780.dp)), title = s.name, icon = icon, onPreviewKeyEvent = { if (it.key == Key.Escape) { App.sights -= s; true } else false }) { window.minimumSize = java.awt.Dimension(640, 420); LookScreen(s) } } }
    }
}
