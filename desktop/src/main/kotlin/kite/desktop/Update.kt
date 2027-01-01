package kite.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.io.File
import java.net.URI
import java.net.http.*
import java.nio.file.*
import java.security.MessageDigest
import java.time.Duration
import java.util.prefs.Preferences
import kotlin.concurrent.thread
import kotlinx.serialization.json.*

/** Splatter looks on GitHub for a newer version, and downloads and installs it itself. */
object Updates {
    data class Release(val version: String, val notes: String, val file: String, val url: String, val sha: String, val size: Long)

    private const val OURS = "https://github.com/douggreenak/kite/"
    private const val HERE = "http://127.0.0.1:"
    /** Tests point this at a server on the same computer. Nowhere else is accepted. */
    private val feed = System.getenv("SPLATTER_UPDATES")?.takeIf { it.startsWith(HERE) } ?: "https://api.github.com/repos/douggreenak/kite/releases/latest"
    private val prefs = Preferences.userRoot().node("com/bethelfairbanks/kite")
    private val http by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(15)).build() }
    private val os = System.getProperty("os.name").lowercase()

    /** Null when run from the source code, which does not update itself. */
    var current: String? = System.getProperty("jpackage.app-version"); internal set
    private val program: String? = System.getProperty("jpackage.app-path")
    private val folder get() = File(App.library.root, ".updates")

    var found by mutableStateOf<Release?>(null); internal set
    var asking by mutableStateOf(false)
    /** What the update is doing, once it has begun. */
    var step by mutableStateOf<String?>(null); private set
    var part by mutableStateOf<Float?>(null); private set
    /** The answer to "Check now", or what went wrong. */
    var said by mutableStateOf<String?>(null); private set
    @Volatile private var stop = false

    private var automaticNow by mutableStateOf(prefs.getBoolean("checkForUpdates", true))
    var automatic: Boolean get() = automaticNow; set(v) { automaticNow = v; prefs.putBoolean("checkForUpdates", v) }

    /** Updating closes Splatter, so it waits for the work to finish. */
    val busy get() = App.builds.values.any { it.running } || App.imports.values.any { it.running } || App.pano?.running == true || Fleet.helper?.doing != null

    /** The installer for this kind of computer, by its name on the releases page. */
    fun fileFor(os: String, arch: String): String? { val o = os.lowercase(); val arm = arch in setOf("aarch64", "arm64")
        return when { "mac" in o -> "Splatter-Mac-${if (arm) "Apple-Silicon" else "Intel"}.dmg"; "windows" in o -> "Splatter-Windows.msi"; "linux" in o && !arm -> "Splatter-Linux.deb"; else -> null } }

    fun newer(a: String, than: String): Boolean {
        fun n(v: String) = v.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val x = n(a); val y = n(than)
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
        return false
    }

    /** The newest part of the release notes, without the marks meant for a web page. */
    fun whatsNew(notes: String): String {
        var headings = 0
        return notes.lines().takeWhile { if (it.startsWith("**New in")) headings++; headings < 2 }.joinToString("\n")
            .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1").replace("**", "").replace(Regex("(?m)^> ?"), "").replace(Regex("(?m)^- "), "• ").trim().take(3000)
    }

    /** Reads GitHub's answer. Null unless it offers [want] from our own releases, with a checksum to check it against. */
    fun read(answer: String, want: String, from: String = feed): Release? {
        val j = Json.parseToJsonElement(answer).jsonObject
        fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        val version = j.text("tag_name")?.removePrefix("v") ?: return null
        val a = j["assets"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { it.text("name") == want } ?: return null
        val url = a.text("browser_download_url") ?: return null
        if (!url.startsWith(OURS) && !(from.startsWith(HERE) && url.startsWith(HERE))) return null
        val sha = a.text("digest")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:") ?: return null
        return Release(version, whatsNew(j.text("body") ?: ""), want, url, sha, a.text("size")?.toLongOrNull() ?: 0)
    }

    private fun ask(url: String) = HttpRequest.newBuilder(URI(url)).header("User-Agent", "Splatter")

    /** The newer version there is, if any. */
    fun look(): Release? {
        val have = current ?: return null; val want = fileFor(os, System.getProperty("os.arch")) ?: return null
        val a = http.send(ask(feed).header("Accept", "application/vnd.github+json").timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofString())
        if (a.statusCode() != 200) throw java.io.IOException("GitHub answered ${a.statusCode()}.")
        return read(a.body(), want)?.takeIf { newer(it.version, have) }
    }

    /** Downloads the installer, and keeps it only if it is exactly the file that was released. */
    fun download(r: Release, into: File, stopped: () -> Boolean = { false }, progress: (Long) -> Unit = {}): File {
        into.mkdirs(); val half = File(into, "${r.file}.part"); val to = File(into, r.file)
        try {
            val a = http.send(ask(r.url).timeout(Duration.ofSeconds(60)).build(), HttpResponse.BodyHandlers.ofInputStream())
            if (a.statusCode() != 200) throw java.io.IOException("The download answered ${a.statusCode()}.")
            val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 16); var got = 0L
            a.body().use { i -> half.outputStream().use { o -> while (true) { if (stopped()) throw java.io.IOException("Cancelled."); val n = i.read(b); if (n < 0) break; o.write(b, 0, n); d.update(b, 0, n); got += n; progress(got) } } }
            if (d.digest().joinToString("") { "%02x".format(it) } != r.sha) throw java.io.IOException("The download did not arrive correctly. Try again.")
            Files.move(half.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING); return to
        } finally { half.delete() }
    }

    /**
     * Starts a small script that waits for Splatter to close, runs the installer and opens Splatter again,
     * the old copy if installing did not work. The caller closes Splatter straight afterwards.
     * [then] is "check" to have the new copy test itself instead of opening a window.
     */
    fun install(installer: File, then: String? = null) {
        val program = program ?: throw java.io.IOException("This copy of Splatter was not installed, so it cannot update itself.")
        val dir = installer.parentFile; val log = File(dir, "update.log")
        fun script(n: String) = File(dir, n).apply { writeText(Updates::class.java.getResourceAsStream("/update/$n")!!.use { it.readBytes().decodeToString() }.replace("\r\n", "\n")) }.path
        // Some systems start Splatter through a second copy of itself, which has to close too.
        val me = ProcessHandle.current(); val outer = me.parent().orElse(null)?.takeIf { it.info().command().orElse("") == program }?.pid() ?: 0L
        val wait = listOf("${me.pid()}", "$outer")
        val run = when {
            "windows" in os -> listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", script("windows.ps1")) + wait + installer.path + program
            "mac" in os -> {
                script("mac-swap.sh")
                // A copy opened straight from the download cannot be written over, so the new one goes to Applications.
                val app = File(program).parentFile.parentFile.parentFile.path.takeUnless { "/AppTranslocation/" in it || it.startsWith("/Volumes/") } ?: "/Applications/Splatter.app"
                listOf("/bin/bash", script("mac.sh")) + wait + installer.path + app
            }
            else -> listOf("/bin/bash", script("linux.sh")) + wait + installer.path + program
        } + listOfNotNull(then)
        ProcessBuilder(run).directory(dir).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log)).start()
    }

    fun check(asked: Boolean) { thread(isDaemon = true) {
        if (asked) said = "Checking…"
        try { val r = look(); found = r; if (r != null) { said = null; asking = true } else if (asked) said = "You have the newest version." }
        catch (e: Exception) { if (asked) said = "Splatter could not check. Check your internet connection." }
    } }

    fun update() {
        val r = found ?: return; if (step != null || busy) return
        stop = false; said = null; step = "Downloading…"; part = 0f
        thread(isDaemon = true) {
            try {
                val f = download(r, folder, { stop }) { if (r.size > 0) { part = it.toFloat() / r.size; step = "Downloading: ${it / 1_000_000} of ${r.size / 1_000_000} MB" } }
                step = "Installing. Splatter will close and open again."; part = null
                prefs.put("updatingTo", r.version); install(f); Thread.sleep(1500); kotlin.system.exitProcess(0)
            } catch (e: Exception) { step = null; part = null; prefs.remove("updatingTo"); if (!stop) said = "The update did not work. ${e.message ?: ""}" }
        }
    }
    fun cancel() { stop = true }

    /** Run once when the window opens: says if the last update did not take, and clears away its installer. */
    fun tidy() {
        val wanted = prefs.get("updatingTo", ""); val have = current ?: return
        if (wanted.isNotEmpty()) { prefs.remove("updatingTo"); if (newer(wanted, have)) { App.message = "The update to Splatter $wanted was not installed. You still have $have."; return } }
        folder.listFiles()?.filter { it.name != "update.log" }?.forEach { it.delete() }
    }

    /** `Splatter --update` updates without a window. */
    fun now(): Int = try {
        val r = look()
        if (r == null) println("There is no newer version of Splatter.") else { println("Installing Splatter ${r.version}"); install(download(r, folder), "check") }
        0
    } catch (e: Exception) { println("The update did not work: $e"); 1 }
}

/** Offers a newer version, and shows the update happening. */
@Composable
fun UpdateDialog() {
    val r = Updates.found ?: return; if (!Updates.asking) return
    val doing = Updates.step; val busy = Updates.busy
    AlertDialog(
        { if (doing == null) Updates.asking = false },
        confirmButton = { if (doing == null) Button({ Updates.update() }, enabled = !busy) { Text("Update now") } },
        dismissButton = { if (doing == null) TextButton({ Updates.asking = false }) { Text("Later") } else if (Updates.part != null) TextButton({ Updates.cancel() }) { Text("Cancel") } },
        title = { Text("Splatter ${r.version} is ready") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (doing != null) { Text(doing); val p = Updates.part; if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) }
            else {
                Text("You have ${Updates.current}. Splatter downloads the update${if (r.size > 0) " (${r.size / 1_000_000} MB)" else ""}, installs it and opens again. Your projects are not changed.")
                if (busy) Text("Splatter is busy. Update when it has finished.", color = MaterialTheme.colorScheme.secondary)
                Updates.said?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (r.notes.isNotBlank()) { Text("What's new", fontWeight = FontWeight.Bold); Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) { Text(r.notes) } }
            }
        } })
}

@Composable
fun UpdateSettings() {
    Text("Updates", style = MaterialTheme.typography.titleMedium)
    val have = Updates.current
    if (have == null) { Text("This copy was not installed, so it does not update itself.", color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    Text("You have Splatter $have.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = Alignment.CenterVertically) { Switch(Updates.automatic, { Updates.automatic = it }); Spacer(Modifier.width(12.dp)); Text("Check for new versions by itself") }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { OutlinedButton({ Updates.check(true) }) { Text("Check now") }; Updates.said?.let { Text(it) } }
}
