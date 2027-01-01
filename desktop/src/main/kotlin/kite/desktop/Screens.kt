package kite.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import java.io.File
import java.net.URI
import java.net.http.*
import java.text.DateFormat
import java.time.Duration
import java.util.*
import kite.core.*
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlinx.coroutines.*

@Composable private fun Title(t: String, vararg b: @Composable () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Text(t, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium); b.forEach { it() } }
@Composable private fun Quiet(t: String) = Text(t, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Blue is always DJI and amber is always other photos, everywhere in the app. */
private val Mode.color get() = if (this == Mode.DJI) Color(0xFF5BC8FF) else Color(0xFFFFC857)
@Composable internal fun Badge(m: Mode) = Text(m.short, Modifier.background(m.color, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 4.dp), color = Color(0xFF10202B), fontWeight = FontWeight.Bold, fontSize = 12.sp)

/** One of the two kinds of project. DJI comes first and is larger. */
@Composable
private fun Start(m: Mode, title: String, text: String, modifier: Modifier, go: () -> Unit) = Card(go, modifier, border = BorderStroke(if (m == Mode.DJI) 3.dp else 1.dp, m.color)) { Column(Modifier.padding(18.dp), Arrangement.spacedBy(8.dp)) {
    Badge(m); Text(title, style = if (m == Mode.DJI) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge); Quiet(text) } }

/** Watches for a memory card being plugged in. */
@Composable
private fun cards(): List<File> { var c by remember { mutableStateOf(emptyList<File>()) }; LaunchedEffect(Unit) { while (true) { c = withContext(Dispatchers.IO) { Pick.cards() }; delay(3000) } }; return c }
private fun cardName(c: File) = c.parentFile.name.ifBlank { c.parent }

@Composable
private fun ProjectMenu(dir: File, name: String) {
    var menu by remember { mutableStateOf(false) }; var rename by remember { mutableStateOf(false) }; var drop by remember { mutableStateOf(false) }; val busy = App.builds[dir]?.running == true || App.imports[dir]?.running == true
    Box { TextButton({ menu = true }) { Text("More") }; DropdownMenu(menu, { menu = false }) {
        DropdownMenuItem({ Text("Rename") }, { menu = false; rename = true }); DropdownMenuItem({ Text("Open folder") }, { menu = false; openOutside(dir.path) }); DropdownMenuItem({ Text("Delete") }, { menu = false; drop = true }, enabled = !busy) } }
    if (rename) { var n by remember { mutableStateOf(name) }; AlertDialog({ rename = false }, { Button({ App.rename(dir, n); rename = false }, enabled = n.isNotBlank()) { Text("Rename") } }, dismissButton = { TextButton({ rename = false }) { Text("Cancel") } }, title = { Text("Rename project") }, text = { OutlinedTextField(n, { n = it.take(60) }, label = { Text("Name") }, singleLine = true) }) }
    if (drop) AlertDialog({ drop = false }, { Button({ drop = false; App.delete(dir, name) }) { Text("Delete") } }, dismissButton = { TextButton({ drop = false }) { Text("Cancel") } }, title = { Text("Delete $name?") }, text = { Text("Its copied photos and results go to the recycle bin. Your original photos are not touched.") })
}

@Composable
fun ProjectList() = Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(14.dp)) {
    val all = remember(App.changed) { App.library.list().mapNotNull { d -> App.library.load(d)?.let { d to it } } }
    Title("What are your photos from?")
    cards().forEach { c -> Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer)) { Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("Memory card found: ${cardName(c)}", style = MaterialTheme.typography.titleMedium); Text("Copies its photos into a new project. Nothing on the card is changed.") }; Button({ App.begin(listOf(c)) }) { Text("Import photos") } } } }
    Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(14.dp)) {
        Start(Mode.DJI, "DJI drone", "Makes a map, a 3D model you can measure and a Gaussian splat. Photos from any DJI flight work.", Modifier.weight(1.7f).fillMaxHeight()) { App.begin(emptyList(), Mode.DJI) }
        Start(Mode.OTHER, "Phone or camera", "Makes a Gaussian splat. No map.", Modifier.weight(1f).fillMaxHeight()) { App.begin(emptyList(), Mode.OTHER) }
    }
    Quiet("Or drop photos or a folder anywhere in this window. Splatter works out which kind they are.")
    if (all.isNotEmpty()) Text("Your projects", style = MaterialTheme.typography.titleLarge)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(all, { it.first.path }) { (d, p) -> Card({ App.open = d }, Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        val b = App.builds[d]; val made = listOfNotNull(if (p.built) Results(File(d, "results")).let { if (it.model == null && it.obj == null) "map" else "map, 3D model" } else null, if (SplatResult(File(d, "splat")).exists) "splat" else null)
        if (p.photos.isNotEmpty()) Thumb(File(d, "photos/${p.photos[p.photos.size / 2].name}"), 160, Modifier.size(84.dp, 63.dp), true) else Box(Modifier.size(84.dp, 63.dp).background(MaterialTheme.colorScheme.surface))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { Text(p.name, style = MaterialTheme.typography.titleMedium); Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Badge(p.mode); Quiet("${p.photos.size} photos, ${DateFormat.getDateInstance().format(Date(p.created))}") } }
        Text(when { App.imports[d]?.running == true -> "Adding photos"; b?.running == true -> "Building" + (b.part?.let { " ${(it * 100).roundToInt()}%" } ?: ""); b != null -> "Needs attention"; made.isNotEmpty() -> (if (App.fresh[d] == true) "New: " else "Ready: ") + made.joinToString(", "); p.photos.isEmpty() -> "Add photos next"; else -> "Ready to build" }, color = MaterialTheme.colorScheme.secondary)
        ProjectMenu(d, p.name)
    } } } }
}

@Composable
fun ProjectScreen(dir: File) {
    val p = remember(App.changed) { App.library.load(dir) } ?: run { Text("This project could not be read.", Modifier.padding(28.dp)); return }
    val b = App.builds[dir]; val made = remember(App.changed) { p.built || SplatResult(File(dir, "splat")).exists }
    var tab by remember { mutableIntStateOf(if (b != null) 1 else if (made) 2 else 0) }
    var ask by remember { mutableStateOf<Make?>(null) }
    val r = remember(p.photos, p.area, p.mode) { review(p.photos, p.area, p.mode) }
    // Goes to the results by itself when a build finishes.
    var was by remember { mutableStateOf(b?.running == true) }; LaunchedEffect(b?.running) { if (was && b == null && made) tab = 2; was = b?.running == true }
    LaunchedEffect(b == null) { App.fresh.remove(dir) }
    Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(12.dp)) {
        val other = if (p.mode == Mode.DJI) Mode.OTHER else Mode.DJI; val busy = b?.running == true || App.imports[dir]?.running == true
        fun switch() = App.change(dir) { it.copy(mode = other) }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { TextButton({ App.close() }) { Text("‹ All projects") }; Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis); ProjectMenu(dir, p.name) }
        Row(Modifier.fillMaxWidth().background(p.mode.color.copy(alpha = .14f), RoundedCornerShape(10.dp)).padding(12.dp, 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Badge(p.mode); Text(if (p.mode == Mode.DJI) "Map, 3D model and splat" else "Splat only, no map", Modifier.weight(1f)); TextButton(::switch, enabled = !busy) { Text("Switch to ${other.title}") } }
        betterMode(p.photos, p.mode)?.let { Text(if (it == Mode.OTHER) "Most of these photos are not from a DJI drone. Other photos mode suits them better." else "These are DJI drone photos. Switch to DJI drone to get the map and 3D model too.", color = MaterialTheme.colorScheme.secondary) }
        val open = listOf(true, p.photos.size >= 3 || b != null, made)
        PrimaryTabRow(tab, containerColor = Color.Transparent) { listOf("1. Photos", "2. Build", "3. Results").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, enabled = open[i], text = { Text(t, color = if (open[i]) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .45f)) }) } }
        when (tab) { 0 -> Photos(dir, p, r) { tab = 1 }; 1 -> BuildTab(dir, p, r, ask) { tab = 2 }; else -> ResultsTab(dir, p) { ask = it; tab = 1 } }
    }
}

@Composable
private fun Photos(dir: File, p: Project, r: Review, next: () -> Unit) {
    val i = App.imports[dir]; val busy = i?.running == true || App.builds[dir]?.running == true; val map = remember { MapState() }; var picked by remember { mutableStateOf<Photo?>(null) }; val cards = cards()
    LaunchedEffect(p.photos.size) { val pts = p.photos.mapNotNull { it.point }; delay(150); map.show(pts + p.area) }
    fun bring(vararg from: File) { Import(dir, from.toList(), false) }
    val folder = { Pick.folder("Choose the folder with your photos")?.let { bring(it) }; Unit }; val some = { Pick.photos("Choose photos").takeIf { it.isNotEmpty() }?.let { bring(*it.toTypedArray()) }; Unit }
    @Composable fun working() { if (i?.running == true) { Text(i.step, style = MaterialTheme.typography.titleMedium); val f = i.part; if (f == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ f }, Modifier.fillMaxWidth()) } else i?.said?.takeIf { it.isNotBlank() }?.let { Text(it) } }
    if (p.photos.isEmpty()) {
        Column(Modifier.fillMaxWidth().border(2.dp, p.mode.color.copy(alpha = .6f), RoundedCornerShape(14.dp)).padding(36.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            Text("Drop photos or a folder here", style = MaterialTheme.typography.headlineSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { cards.forEach { c -> Button({ bring(c) }, enabled = !busy) { Text("Import from ${cardName(c)}") } }; if (cards.isEmpty()) Button(folder, enabled = !busy) { Text("Choose a folder") } else FilledTonalButton(folder, enabled = !busy) { Text("Choose a folder") }; FilledTonalButton(some, enabled = !busy) { Text("Choose photos") } }
            Quiet(if (p.mode == Mode.DJI && cards.isEmpty()) "Or plug in the drone's memory card and it appears here. Photos are copied, never moved." else "Photos are copied, never moved.")
        }
        working()
        Text("For a good result", style = MaterialTheme.typography.titleMedium)
        (if (p.mode == Mode.DJI) listOf("Photos from a Kite map or 3D model flight work best. Each spot should be in several photos.", "For a map, straight-down photos are best. For a 3D model or splat, slanted photos show walls and sides.")
            else listOf("Walk slowly around the subject and take 40 or more sharp photos.", "Each photo should show at least two thirds of the last one. Go around again higher or lower.", "Avoid moving things, mirrors and glass.")).forEach { Quiet("•  $it") }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (p.mode == Mode.DJI) cards.forEach { c -> FilledTonalButton({ bring(c) }, enabled = !busy) { Text("Import from ${cardName(c)}") } }
        FilledTonalButton(folder, enabled = !busy) { Text("Add a folder") }; FilledTonalButton(some, enabled = !busy) { Text("Add photos") }
        if (p.mode == Mode.DJI) { val ms = remember(App.changed) { App.library.missionFiles().map { it.second }.filter { (it.mapping?.area?.size ?: 0) > 2 } }; var menu by remember { mutableStateOf(false) }
            if (ms.isNotEmpty()) Box { TextButton({ menu = true }) { Text(if (p.area.isEmpty()) "Compare with a plan" else "Change plan") }; DropdownMenu(menu, { menu = false }) { ms.forEach { m -> DropdownMenuItem({ Text(m.name) }, { menu = false; App.change(dir) { it.copy(area = m.mapping!!.area) } }) } } } }
    }
    working()
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
            if (p.mode == Mode.DJI && p.photos.any { it.point != null }) MapView(map, Modifier.weight(1.4f).fillMaxHeight(), p.area, pins = p.photos.mapNotNull { q -> q.point?.let { Pin(it, if (q.name in r.blurry || q.name in r.dark || q.name in r.bright) Color(0xFFD7263D) else Color(0xFF0E5A8A)) } }, coverage = r.coverage)
            Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                Text("${p.photos.size} photos", style = MaterialTheme.typography.titleLarge)
                for ((s, t) in listOf(r.blurry to "may be blurry", r.dark to "very dark", r.bright to "very bright", r.unplaced to if (r.unplaced.size == 1) "has no location" else "have no location")) if (s.isNotEmpty()) Text("${s.size} $t", color = MaterialTheme.colorScheme.secondary)
                if (r.problems == 0) Text("No problems found.")
                if (p.mode == Mode.DJI) r.coverage?.let { c -> Text("${(c.good * 100).roundToInt()}% of the area is well covered."); Quiet("Green is good, orange is thin, red was missed. Hills make this approximate.")
                    c.gaps()?.let { g -> FilledTonalButton({ App.editing = Mission(id = UUID.randomUUID().toString(), name = "${p.name} gaps", kind = MissionKind.MAPPING, waypoints = emptyList(), mapping = mappingFor(if (forMap(p.photos)) MappingPreset.QUICK_MAP else MappingPreset.TERRAIN_3D, g)); App.screen = "Plan"; App.open = null }) { Text("Plan a flight to fill the gaps") } } }
                LazyVerticalGrid(GridCells.Adaptive(110.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { items(p.photos, { it.name }) { q ->
                    val bad = q.name in r.blurry || q.name in r.dark || q.name in r.bright
                    Column(Modifier.clickable { picked = q }) { Thumb(File(dir, "photos/${q.name}"), 220, Modifier.fillMaxWidth().aspectRatio(4 / 3f).then(if (bad) Modifier.border(3.dp, MaterialTheme.colorScheme.secondary) else Modifier)); Text(q.name, fontSize = 11.sp, maxLines = 1) } } }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp, Alignment.End), Alignment.CenterVertically) {
            if (p.photos.size < 3) Text("Add at least 3 photos to go on.", color = MaterialTheme.colorScheme.secondary)
            Button(next, Modifier.height(48.dp), enabled = p.photos.size >= 3 && i?.running != true) { Text("Next: build") } }
    }
    picked?.let { q -> AlertDialog({ picked = null }, { TextButton({ picked = null }) { Text("Close") } }, title = { Text(q.name) }, text = { Column { Thumb(File(dir, "photos/${q.name}"), 1000, Modifier.fillMaxWidth().aspectRatio(4 / 3f)); Text(listOfNotNull(q.camera, q.height?.let { "Height ${Fmt.height(it)}" }, q.pitch?.let { "Camera tilt ${it.roundToInt()}°" }).joinToString(", ")) } }) }
}

@Composable
private fun Thumb(f: File, w: Int, m: Modifier, fill: Boolean = false) {
    val i by produceState<ImageBitmap?>(null, f) { value = withContext(Dispatchers.IO) { try { PhotoImport.small(f, w)?.toComposeImageBitmap() } catch (e: Exception) { null } } }
    Box(m.background(MaterialTheme.colorScheme.surfaceVariant)) { i?.let { Image(it, f.name, Modifier.fillMaxSize(), contentScale = if (fill) ContentScale.Crop else ContentScale.Fit) } }
}

/** True when nearly every photo looks straight down, as on a map flight. */
internal fun forMap(p: List<Photo>): Boolean { val t = p.mapNotNull { it.pitch }; return t.size >= 3 && t.size >= p.size * 0.8 && t.count { it < -80 } >= t.size * 0.95 }

/** What a build makes. Only the splat is offered for photos that are not from a drone. */
private enum class Make(val title: String, val about: String, val button: String) {
    MAP("Map", "A flat aerial map from straight above, with height maps. No 3D model, so it is much quicker.", "Make the map"),
    ALL("Everything", "The map, the 3D model and the splat, one after the other.", "Make everything"),
    MODEL("Map and 3D model", "An aerial map, height maps and a 3D model you can measure.", "Make the map and 3D model"),
    SPLAT("Gaussian splat", "Looks like the real place from every side. Best for looking around and sharing.", "Make the splat") }

@Composable private fun Pick1(on: Boolean, title: String, about: String, m: Modifier = Modifier, go: () -> Unit) = Card(go, m, colors = CardDefaults.cardColors(if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant), border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else Color.Transparent)) {
    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(on, go); Column { Text(title, fontWeight = FontWeight.Bold); Text(about, color = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant) } } }

@Composable
private fun BuildTab(dir: File, p: Project, r: Review, ask: Make?, results: () -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
    val b = App.builds[dir]; val hasSplat = remember(App.changed) { SplatResult(File(dir, "splat")).exists }; var skip by remember { mutableStateOf(false) }; var log by remember { mutableStateOf(false) }; var stop by remember { mutableStateOf(false) }
    // Starts on whatever is still missing.
    val placed = p.photos.count { it.point != null } >= 3
    var want by remember { mutableStateOf(ask ?: if (placed && !p.built && !hasSplat && forMap(p.photos)) Make.MAP else if (p.built && !hasSplat) Make.SPLAT else if (hasSplat && !p.built) Make.MODEL else Make.ALL) }; val make = if (p.mode == Mode.OTHER) Make.SPLAT else want
    var level by remember { mutableIntStateOf(1) }; val sq = SplatQuality.entries[level]; val q = Quality.entries[level]
    if (b != null && b.running) {
        if (p.next != null) Text("Part 1 of 2: the map and 3D model", color = MaterialTheme.colorScheme.secondary) else if (b.both) Text("Part 2 of 2: the splat. The map and 3D model are ready.", color = MaterialTheme.colorScheme.secondary)
        Text(b.step, style = MaterialTheme.typography.titleLarge); val f = b.part; if (f == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ f }, Modifier.fillMaxWidth())
        Quiet(if (b.splat || b.local) "This can take a while. You can use the computer for other things and Splatter will tell you when it is ready. Keep Splatter open. It stops the computer from going to sleep. If you close it, it carries on from the last finished step next time." else "You can close Splatter. The engine keeps working once the photos are sent, and Splatter picks it up again when reopened.")
        Fleet.ticks.intValue; Fleet.ready?.let { h -> if (b.splat || b.local) Row(verticalAlignment = Alignment.CenterVertically) { Text("Sharing the work with ${h.helpers} other computer${if (h.helpers == 1) "" else "s"}.", color = MaterialTheme.colorScheme.primary); TextButton({ App.show("Fleet") }) { Text("See the fleet") } } }
        if (b.slow) Text("This computer's graphics are slow for this. Cancel and choose a lower quality, or let it run overnight.", color = MaterialTheme.colorScheme.secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlinedButton({ stop = true }) { Text("Cancel") }; if (p.built || hasSplat) TextButton(results) { Text("See the results so far") } }
        if (stop) AlertDialog({ stop = false }, { Button({ stop = false; b.cancel() }) { Text("Stop building") } }, dismissButton = { TextButton({ stop = false }) { Text("Keep going") } }, title = { Text("Stop building?") }, text = { Text("The unfinished work is lost. Your photos and any finished results are kept.") })
    } else {
        b?.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (p.mode == Mode.DJI) { Text("What to make", style = MaterialTheme.typography.titleMedium); Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { Make.entries.filter { it != Make.MAP || placed }.forEach { m -> Pick1(want == m, m.title, m.about, Modifier.weight(1f).fillMaxHeight()) { want = m } } }
            if (forMap(p.photos)) Quiet("These photos all look straight down, which is right for a map. A 3D model or splat from them will be poor on walls and sides.") else if (want == Make.MAP) Quiet("Slanted photos are used too, but only where they look down steeply enough.") }
        else Quiet(Make.SPLAT.about)
        Text("How much detail", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (i in 0..2) { val (t, a) = if (make == Make.MAP) Quality.entries[i].let { (if (i == 1) "Standard" else it.title) to aboutMap(it) } else if (make == Make.MODEL) Quality.entries[i].let { it.title to it.about } else SplatQuality.entries[i].let { it.title to it.about }; Pick1(level == i, t, a, Modifier.weight(1f).fillMaxHeight()) { level = i } } }
        if (r.blurry.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(skip, { skip = it }); Text("Leave out the ${r.blurry.size} photos that may be blurry") }
        val drone = fromTheDrone(p.photos, p.mode); val use = drone.filter { !skip || it.name !in r.blurry }; val odd = p.photos.size - drone.size; val need = if (make == Make.SPLAT) 2 + use.size * 0.02 else memoryNeeded(use.size, q, make == Make.MAP)
        if (odd > 0) Quiet(if (odd == 1) "1 picture is not from the drone, so it is left out." else "$odd pictures are not from the drone, so they are left out.")
        if (use.size in 1..19) Text("Only ${use.size} photos. This may work, but ${if (make == Make.MODEL || make == Make.MAP) "20" else "40"} or more usually look much better.", color = MaterialTheme.colorScheme.secondary)
        if (App.address.isBlank()) {
            if (!Here.installed) Text("The engine is missing from this copy of Splatter. Install it again.", color = MaterialTheme.colorScheme.error)
            else if (need > Here.memory) Text("This may need about ${need.roundToInt()} GB of memory. This computer has ${Here.memory.roundToInt()} GB, so it may fail. A lower level of detail needs less.", color = MaterialTheme.colorScheme.secondary)
        } else Quiet("Photos will be sent to ${App.address}.")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Button({ val names = use.map { it.name }; val files = names.map { File(dir, "photos/$it") }; when (make) { Make.SPLAT -> Build(dir).startSplat(sq, names); Make.MODEL -> Build(dir).start(q, files); Make.MAP -> Build(dir).start(q, files, true); Make.ALL -> Build(dir).startBoth(q, sq, files) } }, Modifier.height(48.dp), enabled = use.size >= 3 && App.imports[dir]?.running != true && (App.address.isNotBlank() || Here.installed)) { Text(make.button) }
            if (p.built || hasSplat) TextButton(results) { Text("See the current results") }
        }
        if (make != Make.SPLAT && p.built || (make == Make.SPLAT || make == Make.ALL) && hasSplat) Quiet("Building again keeps the current results as a backup.")
    }
    if (b != null && b.log.isNotEmpty()) { TextButton({ log = !log }) { Text(if (log) "Hide details" else "Show details") }; if (log) SelectionContainer { Text(b.log.takeLast(60).joinToString("\n"), Modifier.fillMaxWidth().background(Color.Black).padding(10.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp) } }
}

@Composable
private fun SaveCopy(dir: File, n: String, f: File) = TextButton({ Pick.save("Save $n", "${App.library.load(dir)?.name ?: dir.name}.${f.extension}")?.let { to -> thread { App.message = try { f.copyTo(to, true); "Saved ${to.name}" } catch (e: Exception) { "Could not save: ${e.message}" } } } }) { Text("$n, ${"%.1f".format(f.length() / 1e6)} MB") }

@Composable
private fun ResultsTab(dir: File, p: Project, build: (Make) -> Unit) = Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
    val r = remember(App.changed) { Results(File(dir, "results")) }; val s = remember(App.changed) { SplatResult(File(dir, "splat")) }; val busy = App.builds[dir]?.running == true
    if (!s.exists && (r.isEmpty || p.mode == Mode.OTHER)) { Quiet("Nothing here yet. Build first."); return@Column }
    @Composable fun big(title: String, about: String, m: Modifier, body: @Composable RowScope.() -> Unit) = Card(m) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) { Text(title, style = MaterialTheme.typography.titleLarge); Quiet(about); Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = body) } }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) { val m = Modifier.weight(1f).fillMaxHeight()
        if (s.exists) big("Gaussian splat", "Look around as if you were there." + (try { File(s.dir, "about.txt").readText().split(" of ").let { (a, b) -> if (a == b) " All $a photos fit together." else " $a of $b photos fit together." } } catch (e: Exception) { "" }), m) { Button({ App.look(Sight.Splat("${p.name}: splat", s)) }) { Text("Open the splat") }; SaveCopy(dir, "Save a copy (PLY)", s.file) }
        else big("Gaussian splat", "Not made yet. It looks like the real place from every side.", m) { FilledTonalButton({ build(Make.SPLAT) }, enabled = !busy) { Text("Make the splat too") } }
        if (p.mode == Mode.DJI) { if (!r.isEmpty && r.model == null && r.obj == null) big("3D model", "Not made yet. Only the map was made from these photos.", m) { FilledTonalButton({ build(Make.MODEL) }, enabled = !busy) { Text("Make the 3D model too") } }
            else if (!r.isEmpty) big("3D model", "Turn it, and measure distances and areas.", m) { r.model?.let { x -> Button({ App.look(Sight.Model("${p.name}: 3D model", x)) }) { Text("Open the 3D model") } }; r.report?.let { TextButton({ openOutside(it.path) }) { Text("Quality report") } } }
            else big("Map and 3D model", "Not made yet. An aerial map and a model you can measure.", m) { FilledTonalButton({ build(if (forMap(p.photos)) Make.MAP else Make.MODEL) }, enabled = !busy) { Text("Make the map too") } } }
    }
    if (p.mode == Mode.DJI && !r.isEmpty) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp)) {
        r.picture?.let { x -> Column(Modifier.weight(1.6f).fillMaxHeight(), Arrangement.spacedBy(6.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Text("Aerial map", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); Button({ openOutside(x.path) }) { Text("Open the map") } }; Thumb(x, 1400, Modifier.weight(1f).fillMaxWidth().clickable { openOutside(x.path) }) } }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) { Text("Save a copy", style = MaterialTheme.typography.titleMedium)
            r.exports.forEach { (n, f) -> SaveCopy(dir, n, f) } }
    }
}

@Composable
fun PlanList() = Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(14.dp)) {
    val all = remember(App.changed) { App.library.missionFiles() }; var drop by remember { mutableStateOf<Pair<File, Mission>?>(null) }
    fun fresh(goal: MappingPreset, area: List<GeoPoint> = emptyList()) { App.editing = Mission(id = UUID.randomUUID().toString(), name = "${if (goal.flat) "Map" else "3D model"} ${all.count { it.second.mapping?.preset?.flat == goal.flat } + 1}", kind = MissionKind.MAPPING, waypoints = emptyList(), mapping = mappingFor(goal, area)) }
    Title("Plans", { FilledTonalButton({ Pick.file("Open a plan or KML outline")?.let { f -> try { val t = f.readText()
        if ("<kml" in t) { val k = KmlImport.points(t); if (k.size < 3) App.message = "That KML file has no outline in it." else fresh(MappingPreset.QUICK_MAP, k) } else App.save(Mission.fromJson(t)) } catch (e: Exception) { App.message = "That file could not be opened." } } }) { Text("Import") } }, { Button({ fresh(MappingPreset.QUICK_MAP) }) { Text("Plan a map") } }, { Button({ fresh(MappingPreset.TERRAIN_3D) }) { Text("Plan a 3D model") } })
    if (all.isEmpty()) { Quiet("Plan on the big screen, then fly it from your phone:"); listOf("1.  Choose a map or a 3D model, and draw the area.", "2.  Choose Save for phone, and send that file to your phone.", "3.  In Kite, open Mapping and missions, then Plan, choose Import and pick the file.").forEach { Quiet(it) } }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(all) { (f, m) -> Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(m.name, style = MaterialTheme.typography.titleMedium); Quiet("${if (m.kind == MissionKind.MAPPING) m.mapping?.preset?.title ?: "Map" else "Waypoint route"}, ${Fmt.far(m.length)}") }
        if (m.mapping != null) TextButton({ App.editing = m }) { Text("Edit") }; TextButton({ export(m) }) { Text("Save for phone") }; TextButton({ drop = f to m }) { Text("Delete") } } } } }
    drop?.let { (f, m) -> AlertDialog({ drop = null }, { Button({ f.delete(); App.changed++; drop = null }) { Text("Delete") } }, dismissButton = { TextButton({ drop = null }) { Text("Cancel") } }, title = { Text("Delete ${m.name}?") }, text = { Text("This cannot be undone.") }) }
}

private fun export(m: Mission) { Pick.save("Save the plan for your phone", Library.clean(m.name) + ".kite.json")?.let { f -> App.message = try { f.writeText(m.toJson()); "Saved. Send it to your phone, then use Import on Kite's Plan screen." } catch (e: Exception) { "Could not save: ${e.message}" } } }

@Composable
fun Planner(start: Mission) = Row(Modifier.fillMaxSize()) {
    var name by remember { mutableStateOf(start.name) }; var s by remember { mutableStateOf(start.mapping!!) }; var mode by remember { mutableStateOf(if (s.area.isEmpty()) "square" else "") }
    var ground by remember { mutableStateOf<TerrainGrid?>(null) }; var note by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var more by remember { mutableStateOf(false) }
    val map = remember { MapState() }; LaunchedEffect(Unit) { delay(150); map.show(s.area) }
    // Changing the area makes the downloaded heights wrong for it.
    fun area(a: List<GeoPoint>) { s = s.copy(area = a); ground = null; note = null }
    val plan = remember(s, name, ground) { if (s.area.size < 3) null else MappingPlanner.plan(start.id, name.ifBlank { "Map" }, s, start.plannedTakeoff, ground) }
    var air by remember { mutableStateOf<Airspace?>(null) }; var showAir by remember { mutableStateOf(true) }; var airBusy by remember { mutableStateOf(false) }
    LaunchedEffect(s.area) { if (s.area.isEmpty() || !Airspace.covered(s.area[0]) || air?.fits(s.area, System.currentTimeMillis()) == true) return@LaunchedEffect; delay(1000); airBusy = true; try { val a = withContext(Dispatchers.IO) { airspace(s.area) }; if (a.complete || air?.near(s.area) != true) air = a } finally { airBusy = false } }
    MapView(map, Modifier.weight(1f).fillMaxHeight(), s.area, plan?.mission?.waypoints?.map { it.position } ?: emptyList(), air = if (showAir) air?.zones ?: emptyList() else emptyList(),
        onDraw = if (mode == "square") { a, b, c -> area(if (c >= 0) s.area.toMutableList().also { it[c] = b } else Areas.rectangle(a, b, 0.0)) } else null, onTap = if (mode == "trace") { p -> area(s.area + p) } else null)
    // Fetches ground heights once the area has stopped changing.
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(s.area, s.followTerrain, again) { if (!s.followTerrain || s.area.size < 3 || ground != null) return@LaunchedEffect; delay(1200); busy = true; note = null
        try { val g = withContext(Dispatchers.IO) { try { terrain(s.area) } catch (e: Exception) { null } }; ground = g; note = if (g == null) "Ground heights could not be downloaded." else "Ground heights included." } finally { busy = false } }
    Column(Modifier.width(350.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface)) { Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(18.dp), Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(mode == "square", { mode = if (mode == "square") "" else "square" }, { Text(if (mode == "square") "Done drawing" else "Draw a square") })
            FilterChip(mode == "trace", { if (mode == "trace") mode = "" else { mode = "trace"; area(emptyList()) } }, { Text(if (mode == "trace") "Done tracing" else "Trace a shape") }) }
        Quiet(when (mode) { "square" -> if (s.area.isEmpty()) "Drag on the map to draw a square." else "Drag a corner to adjust it, or drag elsewhere to redraw."; "trace" -> "Click each corner of the area."; else -> "Drag to move the map. Scroll to zoom." })
        val solid = if (s.preset.flat) MappingPreset.TERRAIN_3D else s.preset
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) { SegmentedButton(s.preset.flat, { s = s.withGoal(MappingPreset.QUICK_MAP) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Map") }; SegmentedButton(!s.preset.flat, { s = s.withGoal(solid) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("3D model") } }
        if (s.preset.flat) Quiet(s.preset.summary) else MappingPreset.entries.filter { !it.flat }.forEach { p -> Row(Modifier.fillMaxWidth().clickable { s = s.withGoal(p) }, verticalAlignment = Alignment.CenterVertically) { RadioButton(s.preset == p, { s = s.withGoal(p) }); Column { Text(p.title); Text(p.summary, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
        val ready = plan?.mission
        if (ready != null) Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { Text("${Fmt.area(plan.areaSquareMetres)}, ${plan.photoCount} photos", fontWeight = FontWeight.Bold); Text("About ${(plan.estimate.seconds / 60).roundToInt()} minutes, ${plan.estimate.batteries} ${if (plan.estimate.batteries == 1) "battery" else "batteries"}"); Text("Detail: ${"%.1f".format(plan.detailCm)} cm per pixel"); val more3D = remember(s, ground) { MappingPlanner.secondsFor3D(s, start.plannedTakeoff, ground) }; if (more3D != null && more3D > plan.estimate.seconds) Quiet("As a 3D model: ${(more3D / 60).roundToInt()} minutes") } } else plan?.error?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
        if (ready != null) { val way = ready.waypoints.map { it.position }; val top = ready.waypoints.maxOf { it.height }; val a = air
            val notes = when { !Airspace.covered(way[0]) -> listOf(AirNote(ZoneKind.CAUTION, "Splatter only has airspace data for the United States. Check the drone rules there.")); a?.near(way) == true -> a.notes(way, top, Fmt::height); airBusy -> null; else -> listOf(AirNote(ZoneKind.CAUTION, "Airspace has not been checked. Connect to the internet, or check with the FAA's B4UFLY.")) }
            if (notes == null) Quiet("Checking airspace…") else if (notes.isEmpty()) Quiet("No airspace restrictions found here today. Kite checks again before you fly.") else notes.forEach { Text(it.text, color = when (it.kind) { ZoneKind.NO_FLY -> MaterialTheme.colorScheme.error; ZoneKind.CONTROLLED -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.secondary }) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(showAir, { showAir = it }); Text("Show airspace on the map") } }
        Slide("Height above ground", s.heightAboveGround, 15.0, 120.0, Fmt::height) { s = s.copy(heightAboveGround = it) }
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(s.followTerrain, { s = s.copy(followTerrain = it) }); Text("Follow the ground up and down hills") }
        if (s.followTerrain) { if (busy) Quiet("Getting ground heights from USGS…") else note?.let { Text(it) }; if (!busy && ground == null && note != null) TextButton({ again++ }) { Text("Try again") }
            if (ground != null) Quiet("Heights depend on where you take off, so the phone checks them again at the site.") }
        TextButton({ more = !more }) { Text(if (more) "Hide advanced settings" else "Advanced settings") }
        if (more) {
            Slide("Front overlap", s.frontOverlap * 100, 60.0, 90.0, { "${it.roundToInt()}%" }) { s = s.copy(frontOverlap = it / 100) }
            Slide("Side overlap", s.sideOverlap * 100, 50.0, 90.0, { "${it.roundToInt()}%" }) { s = s.copy(sideOverlap = it / 100) }
            Slide("Top speed", s.maxSpeed, 2.0, 10.0, Fmt::speed) { s = s.copy(maxSpeed = it) }
        }
        }
        HorizontalDivider()
        val done = plan?.mission
        Column(Modifier.padding(18.dp, 12.dp), Arrangement.spacedBy(4.dp)) { if (done == null) Quiet("Draw an area on the map to go on.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ App.save(done!!); export(done) }, enabled = done != null) { Text("Save for phone") }; FilledTonalButton({ App.save(done!!); App.editing = null }, enabled = done != null) { Text("Save") }; TextButton({ App.editing = null }) { Text("Close") } } }
    }
}

@Composable
private fun Slide(label: String, v: Double, lo: Double, hi: Double, show: (Double) -> String, set: (Double) -> Unit) = Column { Row { Text(label, Modifier.weight(1f)); Text(show(v), fontWeight = FontWeight.Bold) }; Slider(v.toFloat(), { set(it.roundToInt().toDouble().coerceIn(lo, hi)) }, valueRange = lo.toFloat()..hi.toFloat()) }

/** Asks the FAA about the airspace around [area], all its lists at once. */
private fun airspace(area: List<GeoPoint>): Airspace { val r = AirspaceRequest(area); val h = HttpClient.newHttpClient()
    (0 until r.parts).map { i -> i to h.sendAsync(HttpRequest.newBuilder(URI(r.url(i))).timeout(Duration.ofSeconds(25)).build(), HttpResponse.BodyHandlers.ofString()) }.forEach { (i, f) -> try { r.accept(i, f.get().body()) } catch (e: Exception) { } }
    return r.result(System.currentTimeMillis()) }

private fun terrain(area: List<GeoPoint>): TerrainGrid? {
    val r = TerrainRequest(area); val h = HttpClient.newHttpClient()
    for (b in 0 until r.batches) if ((1..3).none { r.accept(b, h.send(HttpRequest.newBuilder(URI(r.url)).timeout(Duration.ofSeconds(40)).header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(r.body(b))).build(), HttpResponse.BodyHandlers.ofString()).body()) }) return null
    return r.result()
}

@Composable
fun SettingsScreen() = Column(Modifier.verticalScroll(rememberScrollState()).padding(28.dp).widthIn(max = 640.dp), Arrangement.spacedBy(14.dp)) {
    var a by remember { mutableStateOf(App.address) }; var said by remember { mutableStateOf<String?>(null) }
    Title("Settings"); Row(verticalAlignment = Alignment.CenterVertically) { Switch(App.metric, { App.metric = it }); Spacer(Modifier.width(12.dp)); Text("Use metric units") }
    Text("Files", style = MaterialTheme.typography.titleMedium); Quiet("Everything is kept in ${App.library.root.path}"); OutlinedButton({ openOutside(App.library.root.path) }) { Text("Open folder") }
    UpdateSettings()
    var more by remember { mutableStateOf(App.address.isNotBlank()) }; TextButton({ more = !more }) { Text(if (more) "Hide advanced settings" else "Advanced settings") }; if (!more) return@Column
    Text("Build on another computer", style = MaterialTheme.typography.titleMedium); Quiet("Splatter builds everything on this computer. Leave this blank unless you want a faster computer to do it. That computer needs NodeODM.")
    OutlinedTextField(a, { a = it }, Modifier.fillMaxWidth(), label = { Text("NodeODM address, such as 192.168.1.20:3000") }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Button({ val t = a.trim(); App.address = t; said = if (t.isBlank()) "Using this computer." else "Checking…"; if (t.isNotBlank()) thread(isDaemon = true) { said = try { Node(t).info(); "Connected." } catch (e: Exception) { "Saved, but it is not answering." } } }) { Text("Save") } }
    said?.let { Text(it) }
}
