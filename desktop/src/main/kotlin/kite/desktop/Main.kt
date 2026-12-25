package kite.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import java.awt.FileDialog
import java.io.File
import java.util.prefs.Preferences
import javax.swing.JFileChooser
import kite.core.*
import kotlin.concurrent.thread

object App {
    private val prefs = Preferences.userRoot().node("com/bethelfairbanks/kite")
    var library = Library()
    var screen by mutableStateOf("Projects")
    var open by mutableStateOf<File?>(null)
    var editing by mutableStateOf<Mission?>(null)
    /** Goes up when files change, so lists read the disk again. */
    var changed by mutableIntStateOf(0)
    var message by mutableStateOf<String?>(null)
    private var metricNow by mutableStateOf(prefs.getBoolean("metric", false))
    var metric: Boolean get() = metricNow; set(v) { metricNow = v; prefs.putBoolean("metric", v) }
    private var addressNow by mutableStateOf(prefs.get("node", ""))
    /** Another computer's NodeODM, or blank to use Docker here. */
    var address: String get() = addressNow; set(v) { addressNow = v; prefs.put("node", v) }
    val builds = mutableStateMapOf<File, Build>()

    fun node(j: Job? = null) = Node(j?.node ?: address.ifBlank { Docker.ADDRESS })
    /** Reads, changes and saves together so two tasks cannot undo each other's changes. */
    @Synchronized fun change(dir: File, f: (Project) -> Project) { val p = library.load(dir) ?: return; library.save(dir, f(p)); changed++ }
    fun save(m: Mission) { library.save(m); changed++ }

    /** Picks up jobs that were still running when the app was last closed. */
    fun resume() = library.list().forEach { d -> library.load(d)?.job?.let { Build(d).follow(it) } }
}

/** One model being built. */
class Build(val dir: File) {
    var step by mutableStateOf("Getting ready…"); var part by mutableStateOf<Float?>(null); var error by mutableStateOf<String?>(null)
    var log by mutableStateOf(listOf<String>()); var running by mutableStateOf(true)
    @Volatile private var stop = false
    init { App.builds[dir] = this }

    private fun work(f: () -> Unit) = thread(isDaemon = true) {
        try { f() } catch (e: Exception) { error = if (stop) null else e.message ?: "Something went wrong." }
        running = false; if (error == null) App.builds.remove(dir)
    }
    fun start(q: Quality, photos: List<File>) = work {
        if (App.address.isBlank()) Docker.start { step = it }
        val at = App.address.ifBlank { Docker.ADDRESS }
        step = "Sending photos…"; part = 0f
        val id = Node(at).start(dir.name, photos, q, { part = it.toFloat() / photos.size; step = "Sending photos: $it of ${photos.size}" }) { stop }
        val j = Job(at, id, q); App.change(dir) { it.copy(job = j) }; watch(j)
    }
    fun follow(j: Job) = work {
        // After a restart the engine may be asleep. Its data survives.
        if (j.node == Docker.ADDRESS) Docker.start { step = it }
        watch(j)
    }
    private fun watch(j: Job) {
        val n = App.node(j); var missed = 0; var shown = 0.0
        while (true) {
            if (stop) { try { n.cancel(j.id); n.remove(j.id) } catch (e: EngineError) { }; App.change(dir) { it.copy(job = null) }; return }
            val s = try { n.status(j.id).also { missed = 0 } } catch (e: EngineError) { if (++missed > 40) throw e; Thread.sleep(3000); null } ?: continue
            try { log = n.log(j.id) } catch (e: EngineError) { }
            if (s.finished) {
                if (!s.ok) { App.change(dir) { it.copy(job = null) }; throw EngineError(explain(s, log)) }
                step = "Saving the results…"; part = null; n.fetch(j.id, File(dir, "results"))
                App.change(dir) { it.copy(job = null, built = true) }; try { n.remove(j.id) } catch (e: EngineError) { }
                return
            }
            shown = maxOf(shown, s.progress)
            step = (if (s.code == 10) "Waiting for the engine…" else "Building: ${stage(log)}") + if (s.millis > 60000) " (${s.millis / 60000} min so far)" else ""
            part = if (s.code == 10) null else (shown / 100).toFloat(); Thread.sleep(2000)
        }
    }
    fun cancel() { stop = true; step = "Stopping…" }

    companion object {
        private val stages = listOf("odm_report" to "writing the report", "odm_orthophoto" to "making the aerial map", "odm_dem" to "making height maps", "odm_georeferencing" to "placing it on the map", "mvs_texturing" to "adding colour", "odm_meshing" to "making the surface", "odm_filterpoints" to "cleaning up points", "openmvs" to "measuring depth", "opensfm" to "matching photos", "dataset" to "reading photos")
        fun stage(log: List<String>): String { val l = log.lastOrNull { "running" in it.lowercase() && "stage" in it.lowercase() }?.lowercase() ?: return "working"; return stages.firstOrNull { it.first in l }?.second ?: "working" }
        fun explain(s: Status, log: List<String>): String {
            val t = log.joinToString("\n").lowercase()
            return when {
                "not enough overlap" in t || "could not process this dataset" in t || "reconstruction" in t && "no " in t -> "The photos could not be matched. This usually means too little overlap, blur, or snow and water with nothing to match."
                "out of memory" in t || "strange values" in t || "137" in (s.error ?: "") || "killed" in t -> "The computer ran out of memory. Try Quick preview, or give Docker more memory."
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

object Pick {
    fun folder(title: String): File? {
        if ("mac" in System.getProperty("os.name").lowercase()) {
            System.setProperty("apple.awt.fileDialogForDirectories", "true")
            try { return FileDialog(null as java.awt.Frame?, title).apply { isVisible = true }.let { d -> d.file?.let { File(d.directory, it) } } } finally { System.setProperty("apple.awt.fileDialogForDirectories", "false") }
        }
        return JFileChooser().apply { dialogTitle = title; fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }.let { if (it.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) it.selectedFile else null }
    }
    fun file(title: String) = FileDialog(null as java.awt.Frame?, title).apply { isVisible = true }.let { d -> d.file?.let { File(d.directory, it) } }
    fun save(title: String, name: String) = FileDialog(null as java.awt.Frame?, title, FileDialog.SAVE).apply { file = name; isVisible = true }.let { d -> d.file?.let { File(d.directory, it) } }

    /** Memory cards that hold camera photos. */
    fun cards(): List<File> {
        val user = System.getProperty("user.name")
        val roots = listOf("/Volumes", "/media/$user", "/run/media/$user").flatMap { File(it).listFiles()?.toList() ?: emptyList() } + (if (File.separatorChar == '\\') File.listRoots().toList() else emptyList())
        return roots.map { File(it, "DCIM") }.filter { it.isDirectory }
    }
}

private val colors = darkColorScheme(primary = Color(0xFF5BC8FF), onPrimary = Color(0xFF00344D), secondary = Color(0xFFFFC857), background = Color(0xFF0F1720), surface = Color(0xFF17212B), surfaceVariant = Color(0xFF233341), secondaryContainer = Color(0xFF24506B), onSecondaryContainer = Color.White, error = Color(0xFFFF8A80),
    surfaceContainer = Color(0xFF1D2933), surfaceContainerHigh = Color(0xFF1D2933), surfaceContainerHighest = Color(0xFF233341), surfaceContainerLow = Color(0xFF17212B))

@Composable
fun Root() = MaterialTheme(colors) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Row {
    NavigationRail(Modifier.width(112.dp), containerColor = MaterialTheme.colorScheme.surface) {
        Text("Kite", Modifier.padding(vertical = 20.dp), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.secondary)
        for (s in listOf("Projects", "Plan", "Settings")) NavigationRailItem(App.screen == s, { App.screen = s; App.open = null; App.editing = null }, { Text(when (s) { "Projects" -> "▦"; "Plan" -> "✎"; else -> "⚙" }, fontSize = 22.sp) }, label = { Text(s) })
    }
    Box(Modifier.fillMaxSize()) {
        val o = App.open; val e = App.editing
        when (App.screen) { "Projects" -> if (o != null) key(o) { ProjectScreen(o) } else ProjectList(); "Plan" -> if (e != null) key(e.id) { Planner(e) } else PlanList(); else -> SettingsScreen() }
        App.message?.let { Snackbar(Modifier.align(Alignment.BottomCenter).padding(20.dp), action = { TextButton({ App.message = null }) { Text("OK") } }) { Text(it) } }
    }
} } }

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--check") kotlin.system.exitProcess(if (selfCheck(args.drop(1))) 0 else 1)
    Tiles.folder = File(App.library.root, ".map-cache"); App.resume()
    val icon = App::class.java.getResourceAsStream("/kite.png")!!.use { androidx.compose.ui.graphics.painter.BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap()) }
    application { Window(::exitApplication, rememberWindowState(size = DpSize(1240.dp, 820.dp)), title = "Kite", icon = icon) { window.minimumSize = java.awt.Dimension(900, 600); Root() } }
}
