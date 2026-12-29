package kite.app

import android.content.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.core.content.FileProvider
import kite.core.*
import java.io.File
import kotlinx.coroutines.*

/** Pictures and videos already copied to the phone. They go in the phone's own gallery, in an album called Kite. */
internal class Saved(val uri: Uri, val name: String, val video: Boolean)
internal object Phone {
    private fun old(c: Context) = File(c.getExternalFilesDir(null), "album").apply { mkdirs() }
    private fun shelf(video: Boolean) = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private fun video(n: String) = n.substringAfterLast('.').lowercase() in setOf("mp4", "mov")
    private fun type(n: String) = when (n.substringAfterLast('.').lowercase()) { "mp4" -> "video/mp4"; "mov" -> "video/quicktime"; "dng" -> "image/x-adobe-dng"; else -> "image/jpeg" }

    fun list(c: Context): List<Saved> = try {
        if (Build.VERSION.SDK_INT < 29) old(c).listFiles()?.sortedByDescending { it.lastModified() }?.map { Saved(FileProvider.getUriForFile(c, "${c.packageName}.files", it), it.name, video(it.name)) } ?: emptyList()
        else listOf(false, true).flatMap { v -> val out = ArrayList<Pair<Long, Saved>>()
            c.contentResolver.query(shelf(v), arrayOf("_id", "_display_name", "date_added"), "relative_path LIKE ?", arrayOf("DCIM/Kite%"), null)?.use { q -> while (q.moveToNext()) out += q.getLong(2) to Saved(ContentUris.withAppendedId(shelf(v), q.getLong(0)), q.getString(1), v) }; out }.sortedByDescending { it.first }.map { it.second }
    } catch (e: Exception) { emptyList() }

    /** Moves a finished download into the phone's gallery. */
    fun keep(c: Context, f: File): String? = try {
        if (Build.VERSION.SDK_INT < 29) { f.copyTo(File(old(c), f.name), true); f.delete(); null } else {
            val r = c.contentResolver; val u = r.insert(shelf(video(f.name)), ContentValues().apply { put("_display_name", f.name); put("mime_type", type(f.name)); put("relative_path", "DCIM/Kite"); put("is_pending", 1) })
            if (u == null) "The phone would not save it." else try { r.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; r.update(u, ContentValues().apply { put("is_pending", 0) }, null, null); f.delete(); null } catch (e: Exception) { r.delete(u, null, null); throw e } }
    } catch (e: Exception) { "Could not save it: ${e.message}. Is the phone full?" }

    fun picture(c: Context, s: Saved): Bitmap? = try { if (Build.VERSION.SDK_INT >= 29) c.contentResolver.loadThumbnail(s.uri, Size(400, 400), null) else if (s.video) null else c.contentResolver.openInputStream(s.uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 }) } } catch (e: Exception) { null }
}

@OptIn(ExperimentalMaterial3Api::class) @Composable
fun AlbumScreen(back: () -> Unit) {
    val s = Model.session ?: return; val c = LocalContext.current; val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }; var files by remember { mutableStateOf<List<CardFile>?>(null) }; var problem by remember { mutableStateOf<String?>(null) }; var note by remember { mutableStateOf<String?>(null) }
    val picked = remember { mutableStateListOf<CardFile>() }; var open by remember { mutableStateOf<CardFile?>(null) }; var remove by remember { mutableStateOf(false) }
    var watch by remember { mutableStateOf<Saved?>(null) }; var playing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf<String?>(null) }; var part by remember { mutableDoubleStateOf(0.0) }; var saved by remember { mutableStateOf(listOf<Saved>()) }
    val dir = remember { File(c.cacheDir, "card").apply { mkdirs() } }
    val inAir = s.telemetry.motorsOn.also { Model.frame }; val connected = s.telemetry.connected
    fun phone() { scope.launch { saved = withContext(Dispatchers.IO) { Phone.list(c) } } }
    fun load() { problem = null; files = null; picked.clear(); s.openCard { f, e -> files = f; problem = e } }
    LaunchedEffect(connected, inAir) { phone(); if (inAir) problem = "Land first. The live picture stops while the album is open." else if (connected) load() else problem = "Connect the drone to see what is on its card." }
    // Whatever happens, the camera must go back to taking pictures.
    DisposableEffect(s) { onDispose { s.link.gallery.cancelDownload(); s.link.gallery.close { } } }
    fun stopPlaying() { if (playing) { playing = false; s.link.gallery.stopPlaying { } } }
    BackHandler { stopPlaying(); if (open != null) open = null else back() }

    /** One at a time: the drone sends files slowly and only copes with one. */
    fun download(l: List<CardFile>, all: Int = l.size) {
        if (l.isEmpty()) { saving = null; picked.clear(); note = "$all saved to the phone, in the Kite album."; phone(); return }
        val f = l[0]; val to = File(dir, f.name); saving = "Copying ${all - l.size + 1} of $all"; part = 0.0; note = null
        s.link.gallery.download(f, to.path, { part = it }) { e -> if (saving == null) return@download
            if (e != null) { saving = null; note = e } else scope.launch { val x = withContext(Dispatchers.IO) { Phone.keep(c, to) }; if (x != null) { saving = null; note = x } else { Model.rememberCopied(f); download(l.drop(1), all) } } }
    }

    /** Copies a panorama's photos, joins them, and keeps only the joined picture on the phone. */
    fun join(l: List<CardFile>) {
        val tmp = File(c.cacheDir, "join").apply { deleteRecursively(); mkdirs() }; note = null; part = 0.0; saving = "Copying 1 of ${l.size}"
        fun next(i: Int) {
            if (i < l.size) { saving = "Copying ${i + 1} of ${l.size}"; part = 0.0; s.link.gallery.download(l[i], File(tmp, "$i.jpg").path, { part = it }) { e -> if (saving == null) return@download; if (e != null) { saving = null; note = e } else next(i + 1) }; return }
            saving = "Joining"; part = 0.0
            scope.launch { val e = withContext(Dispatchers.Default) { try { joinPhotos(c, l.indices.map { File(tmp, "$it.jpg") }) { part = it } } catch (x: OutOfMemoryError) { "This phone does not have enough memory to join them. Splatter on a computer can." } catch (x: Exception) { "They could not be joined: ${x.message}" } finally { tmp.deleteRecursively() } }
                if (saving != null) { saving = null; picked.clear(); note = e ?: "Your panorama is saved to the phone, in the Kite album."; phone(); if (e == null) tab = 1 } }
        }
        next(0)
    }

    /** Makes the last hyperlapse into a video, from the drone's small copies or, for the best picture, the photos themselves. */
    fun lapse(l: List<CardFile>, best: Boolean) {
        val tmp = File(c.cacheDir, "lapse").apply { deleteRecursively(); mkdirs() }; note = null; part = 0.0; var bad = 0
        fun make() { saving = "Making the video"; part = 0.0; val to = File(c.cacheDir, "HYPER_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())}.mp4")
            scope.launch { val e = withContext(Dispatchers.Default) { try { lapseVideo(l.indices.map { File(tmp, "$it.jpg") }.filter { it.exists() }, to) { part = it.toDouble() } ?: if (saving == null) { to.delete(); null } else Phone.keep(c, to) } catch (x: Exception) { "The video could not be made: ${x.message}" } finally { tmp.deleteRecursively() } }
                if (saving != null) { saving = null; note = e ?: "Your hyperlapse is saved to the phone, in the Kite album."; phone(); if (e == null) tab = 1 } } }
        fun next(i: Int) { if (i == l.size) { make(); return }; saving = "Copying ${i + 1} of ${l.size}"; part = i / l.size.toDouble(); val to = File(tmp, "$i.jpg").path
            val r = Done { e -> if (saving == null) return@Done; if (e != null && ++bad > 5) { saving = null; note = e } else next(i + 1) }; if (best) s.link.gallery.download(l[i], to, { }, r) else s.link.gallery.preview(l[i], to, r) }
        saving = "Copying"; next(0)
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        watch?.let { w -> VideoScreen(w, saved.filter { it.video }) { said -> watch = null; if (said != null) { note = said; phone() } }; return@Column }
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton({ stopPlaying(); if (open != null) open = null else back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }; Text(open?.name ?: "Album", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (tab == 0 && open == null && !files.isNullOrEmpty()) TextButton({ if (picked.size == files!!.size) picked.clear() else { picked.clear(); picked += files!! } }) { Text(if (picked.size == files!!.size) "Select none" else "Select all") } }
        open?.let { f -> Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { if (playing) RealVideo(Modifier.fillMaxSize()) else Picture(s, f, dir, true) }
            if (f.video) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) { FilledTonalButton({ if (playing) stopPlaying() else { note = null; s.link.gallery.play(f) { e -> if (e == null) playing = true else note = "It could not be played from the drone: $e Save it to the phone to watch it." } } }) { Text(if (playing) "Stop" else "Play") }; Text("Save it to the phone to trim or share it.", Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } ?: run {
            PrimaryTabRow(tab, containerColor = Color.Transparent) { listOf("On the drone", "On this phone").forEachIndexed { i, n -> Tab(tab == i, { tab = i }, text = { Text(n) }) } }
            if (tab == 0) {
                problem?.let { Text(it, Modifier.padding(20.dp)) } ?: if (files == null) Text("Reading the card…", Modifier.padding(20.dp)) else if (files!!.isEmpty()) Text("There is nothing on the card.", Modifier.padding(20.dp)) else null
                val last = files.orEmpty().filter { !it.video }.take(s.panoramaPhotos)
                if (last.size > 1 && saving == null) Row(Modifier.fillMaxWidth().padding(12.dp).background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium).padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Text("Your last panorama, ${last.size} photos", Modifier.weight(1f), fontWeight = FontWeight.Bold); Button({ join(last) }) { Text("Join into one picture") } }
                val frames = files.orEmpty().filter { !it.video }.take(s.lapsePhotos).asReversed()
                if (frames.size > 25 && saving == null) Column(Modifier.fillMaxWidth().padding(12.dp).background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Text("Your last hyperlapse, ${frames.size} photos", fontWeight = FontWeight.Bold); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ lapse(frames, false) }) { Text("Make video") }; OutlinedButton({ lapse(frames, true) }) { Text("Best quality, slower") } } }
                LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.weight(1f)) { items(files ?: emptyList(), { it.id }) { f ->
                    Box(Modifier.padding(2.dp).aspectRatio(1f).clickable(onClickLabel = "Open") { open = f }.semantics { contentDescription = f.name }) { Picture(s, f, dir, false)
                        if (f.video) Text("▶ ${Fmt.time(f.seconds.toDouble())}", Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(4.dp), color = Color.White, fontSize = 12.sp)
                        Checkbox(f in picked, { if (it) picked += f else picked -= f }, Modifier.align(Alignment.TopEnd).semantics { contentDescription = "Select ${f.name}" }) } } }
            } else {
                if (saved.isEmpty()) Text("Photos and videos you save from the drone appear here and in the phone's gallery.", Modifier.padding(20.dp))
                LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.weight(1f)) { items(saved, { it.uri.toString() }) { f ->
                    var b by remember(f) { mutableStateOf<ImageBitmap?>(null) }; LaunchedEffect(f) { b = withContext(Dispatchers.IO) { Phone.picture(c, f)?.asImageBitmap() } }
                    Box(Modifier.padding(2.dp).aspectRatio(1f).background(Color(0xFF243442)).clickable(onClickLabel = "Open") { if (f.video) watch = f else try { c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(f.uri, if (f.video) "video/*" else "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (e: Exception) { note = "No app on this phone can open it." } }.semantics { contentDescription = f.name }) {
                        b?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }; if (f.video) Text("▶", Modifier.align(Alignment.Center), color = Color.White, fontSize = 28.sp) } } }
            }
        }
        note?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold) }
        val chosen = open?.let { listOf(it) } ?: picked.toList()
        if (saving != null) Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text(saving!!); LinearProgressIndicator({ part.toFloat() }, Modifier.weight(1f)); TextButton({ saving = null; s.link.gallery.cancelDownload() }) { Text("Cancel") } }
        else if (tab == 0 && chosen.isEmpty()) { val had = Model.copied(); val new = files.orEmpty().filter { Model.copyKey(it) !in had }
            if (new.isNotEmpty()) FilledTonalButton({ download(new) }, Modifier.padding(16.dp)) { Text("Save ${new.size} new to phone, ${new.sumOf { it.bytes } / 1_000_000} MB") } }
        else if (tab == 0 && chosen.isNotEmpty()) Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button({ download(chosen) }) { Text("Save to phone") }; OutlinedButton({ remove = true }) { Text("Delete") }; if (chosen.size > 1 && chosen.none { it.video }) OutlinedButton({ join(chosen.sortedBy { it.name }) }) { Text("Join panorama") }; Text("${chosen.size} selected, ${chosen.sumOf { it.bytes } / 1_000_000} MB") }
        if (remove) AlertDialog({ remove = false }, { Button({ remove = false; s.link.gallery.delete(chosen) { e -> note = e?.let { x -> "Delete failed: $x" } ?: "Deleted."; open = null; load() } }) { Text("Delete") } }, dismissButton = { TextButton({ remove = false }) { Text("Cancel") } }, title = { Text("Delete ${chosen.size} from the drone?") }, text = { Text("They are erased from the memory card. This cannot be undone.") })
    }
}

/** Asks the drone for one small picture at a time, because it answers slowly. */
private val line = kotlinx.coroutines.sync.Mutex()
@Composable
private fun Picture(s: KiteSession, f: CardFile, dir: File, large: Boolean) {
    var b by remember(f, large) { mutableStateOf<ImageBitmap?>(null) }; var done by remember(f, large) { mutableStateOf(false) }
    LaunchedEffect(f, large) {
        val p = File(dir, "${if (large) "big" else "small"}-${f.id.replace(Regex("[^A-Za-z0-9.-]"), "_")}-${f.bytes}.jpg")
        if (!p.exists()) { line.lock(); try { withTimeoutOrNull(12_000) { suspendCancellableCoroutine<Unit> { k -> val r = Done { if (k.isActive) k.resumeWith(Result.success(Unit)) }; if (large) s.link.gallery.preview(f, p.path, r) else s.link.gallery.thumbnail(f, p.path, r) } } } finally { line.unlock() } }
        b = withContext(Dispatchers.IO) { if (p.exists()) BitmapFactory.decodeFile(p.path)?.asImageBitmap() else null }; done = true
    }
    b?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = if (large) ContentScale.Fit else ContentScale.Crop) } ?: Box(Modifier.fillMaxSize().background(Color(0xFF243442)), Alignment.Center) { Text(if (done) f.name.removePrefix("DJI_") else "…", color = Color(0xFFB5C4D0), fontSize = if (large) 20.sp else 12.sp) }
}

/** Joins photos that were taken from one spot and saves the result to the phone. Returns what went wrong, or null. */
private fun joinPhotos(c: Context, l: List<File>, progress: (Double) -> Unit): String? {
    val about = l.map { f -> PhotoTags.read(f.inputStream().use { i -> val b = ByteArray(262_144); var n = 0; while (n < b.size) { val k = i.read(b, n, b.size - n); if (k < 0) break; n += k }; b.copyOf(n) }) ?: return "These photos do not say where the camera pointed, so Kite cannot join them." }
    val big = (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).largeMemoryClass >= 512
    val r = PanoramaJoin(about, { i, w -> val o = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((about[i].width / w).coerceAtLeast(1)) }
        BitmapFactory.decodeFile(l[i].path, o)?.let { b -> val h = (w.toLong() * about[i].height / about[i].width).toInt(); val s = Bitmap.createScaledBitmap(b, w, h, true); val p = IntArray(w * h); s.getPixels(p, 0, w, 0, 0, w, h); if (s !== b) s.recycle(); b.recycle(); Pixels(w, h, p) } }, { progress(it) }).run(if (big) 6000 else 4000)
    val p = r.picture ?: return r.problem
    val f = File(c.cacheDir, "PANO_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())}.jpg"); val b = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888); b.setPixels(p.argb, 0, p.width, 0, 0, p.width, p.height)
    val o = java.io.ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 92, o); b.recycle(); f.writeBytes(if (r.sphere) PhotoTags.asSphere(o.toByteArray(), p.width, p.height) else o.toByteArray()); return Phone.keep(c, f)
}
