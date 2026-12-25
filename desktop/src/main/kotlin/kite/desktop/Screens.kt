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
@Composable private fun Badge(m: Mode) = Text(m.short, Modifier.background(m.color, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 4.dp), color = Color(0xFF10202B), fontWeight = FontWeight.Bold, fontSize = 12.sp)

@Composable
private fun Start(m: Mode, title: String, text: String, modifier: Modifier, go: () -> Unit) = Card(go, modifier, border = BorderStroke(if (m == Mode.DJI) 3.dp else 1.dp, m.color)) { Column(Modifier.padding(18.dp), Arrangement.spacedBy(8.dp)) {
    Badge(m); Text(title, style = if (m == Mode.DJI) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge); Quiet(text) } }

@Composable
fun ProjectList() = Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(14.dp)) {
    var naming by remember { mutableStateOf<Mode?>(null) }
    val all = remember(App.changed) { App.library.list().mapNotNull { d -> App.library.load(d)?.let { d to it } } }
    Title("Start a project")
    Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(14.dp)) {
        Start(Mode.DJI, "DJI drone photos", "Map, measurable 3D model and Gaussian splat, from any DJI flight.", Modifier.weight(1.7f).fillMaxHeight()) { naming = Mode.DJI }
        Start(Mode.OTHER, "Other photos", "A Gaussian splat from a phone or any camera. No map.", Modifier.weight(1f).fillMaxHeight()) { naming = Mode.OTHER }
    }
    if (all.isNotEmpty()) Text("Your projects", style = MaterialTheme.typography.titleLarge)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(all) { (d, p) -> Card({ App.open = d }, Modifier.fillMaxWidth()) { Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.width(170.dp)) { Badge(p.mode) }
        Column(Modifier.weight(1f)) { Text(p.name, style = MaterialTheme.typography.titleMedium); Quiet("${p.photos.size} photos, ${DateFormat.getDateInstance().format(Date(p.created))}") }
        Text(App.builds[d]?.let { if (it.running) "Building" else "Needs attention" } ?: listOfNotNull(if (p.built) "Model ready" else null, if (SplatResult(File(d, "splat")).exists) "Splat ready" else null).joinToString(", "), color = MaterialTheme.colorScheme.secondary)
    } } } }
    naming?.let { mode -> var n by remember { mutableStateOf("") }
        AlertDialog({ naming = null }, { Button({ App.open = App.library.create(n, mode); App.changed++; naming = null }) { Text("Create") } }, dismissButton = { TextButton({ naming = null }) { Text("Cancel") } }, title = { Text(if (mode == Mode.DJI) "New DJI project" else "New project from other photos") }, text = { OutlinedTextField(n, { n = it }, label = { Text("Name") }, singleLine = true) }) }
}

@Composable
fun ProjectScreen(dir: File) {
    val p = remember(App.changed) { App.library.load(dir) } ?: run { Text("This project could not be read.", Modifier.padding(28.dp)); return }
    var tab by remember { mutableIntStateOf(if (p.built || SplatResult(File(dir, "splat")).exists) 2 else 0) }
    val r = remember(p.photos, p.area, p.mode) { review(p.photos, p.area, p.mode) }
    Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(12.dp)) {
        val other = if (p.mode == Mode.DJI) Mode.OTHER else Mode.DJI; val busy = App.builds[dir]?.running == true
        fun switch() = App.change(dir) { it.copy(mode = other) }
        Row(Modifier.fillMaxWidth().background(p.mode.color.copy(alpha = .14f), RoundedCornerShape(10.dp)).padding(12.dp, 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Badge(p.mode); Text(if (p.mode == Mode.DJI) "Map, 3D model and splat" else "Splat only, no map", Modifier.weight(1f)); TextButton(::switch, enabled = !busy) { Text("Switch to ${other.title}") } }
        betterMode(p.photos, p.mode)?.let { Text(if (it == Mode.OTHER) "Most of these photos are not from a DJI drone. Other photos mode suits them better." else "These are DJI drone photos. Switch to DJI drone to get the map and 3D model too.", color = MaterialTheme.colorScheme.secondary) }
        Title(p.name, { TextButton({ openOutside(dir.path) }) { Text("Open folder") } }, { TextButton({ App.open = null }) { Text("All projects") } })
        PrimaryTabRow(tab, containerColor = Color.Transparent) { listOf("1. Photos", "2. Build", "3. Results").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) } }
        when (tab) { 0 -> Photos(dir, p, r); 1 -> BuildTab(dir, p, r) { tab = 2 }; else -> ResultsTab(dir, p) }
    }
}

@Composable
private fun Photos(dir: File, p: Project, r: Review) {
    var busy by remember { mutableStateOf<String?>(null) }; var part by remember { mutableFloatStateOf(0f) }; var done by remember { mutableStateOf<String?>(null) }
    var cards by remember { mutableStateOf(emptyList<File>()) }; val map = remember { MapState() }; var picked by remember { mutableStateOf<Photo?>(null) }
    LaunchedEffect(Unit) { while (true) { cards = withContext(Dispatchers.IO) { Pick.cards() }; delay(3000) } }
    LaunchedEffect(p.photos.size) { val pts = p.photos.mapNotNull { it.point }; delay(150); map.show(pts + p.area) }
    fun bring(vararg from: File) { if (busy == null) { busy = "Looking for photos…"; part = 0f; thread(isDaemon = true) { try {
        val all = from.flatMap { PhotoImport.findAny(it) }; val into = File(dir, "photos"); val tmp = File(dir, ".convert")
        val f = try { all.mapIndexedNotNull { i, x -> part = i.toFloat() / all.size; busy = "Opening ${i + 1} of ${all.size}"; PhotoImport.toJpeg(x, tmp) } } catch (e: Exception) { tmp.deleteRecursively(); throw e }
        val unread = all.size - f.size; val sorry = if (unread > 0) " $unread could not be opened. iPhone HEIC photos may need saving as JPEG first." else ""
        if (f.isEmpty()) done = if (all.isEmpty()) "There are no photos there." else sorry.trim() else {
            val c = PhotoImport.copy(f, into) { part = it.toFloat() / f.size; busy = "Copying and checking $it of ${f.size}" }
            val here = PhotoImport.find(into); val read = PhotoImport.readAll(here, (App.library.load(dir)?.photos ?: emptyList()).associateBy { it.name }) { part = it.toFloat() / here.size; busy = "Reading $it of ${here.size}" }
            App.change(dir) { q -> q.copy(photos = read, area = q.area.ifEmpty { matchMission(read, App.library.missionFiles().map { it.second })?.mapping?.area ?: emptyList() }) }
            done = "${c.added} photos added." + (if (c.already > 0) " ${c.already} were already here." else "") + (if (c.failed.isNotEmpty()) " ${c.failed.size} could not be copied: ${c.failed.first()}" else " Every copy was checked. The originals were not changed.") + sorry
        }; tmp.deleteRecursively()
    } catch (e: Exception) { done = "Import stopped: ${e.message}" }; busy = null } } }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (p.mode == Mode.DJI) cards.forEach { c -> Button({ bring(c) }, enabled = busy == null) { Text("Import from ${c.parentFile.name.ifBlank { c.parent }}") } }
        FilledTonalButton({ Pick.folder("Choose the folder with your photos")?.let { bring(it) } }, enabled = busy == null) { Text("Choose a folder") }
        FilledTonalButton({ Pick.photos("Choose photos").takeIf { it.isNotEmpty() }?.let { bring(*it.toTypedArray()) } }, enabled = busy == null) { Text("Choose photos") }
        if (p.mode == Mode.DJI && p.photos.isNotEmpty()) { val ms = remember(App.changed) { App.library.missionFiles().map { it.second }.filter { (it.mapping?.area?.size ?: 0) > 2 } }; var menu by remember { mutableStateOf(false) }
            if (ms.isNotEmpty()) Box { TextButton({ menu = true }) { Text(if (p.area.isEmpty()) "Compare with a plan" else "Change plan") }; DropdownMenu(menu, { menu = false }) { ms.forEach { m -> DropdownMenuItem({ Text(m.name) }, { menu = false; App.change(dir) { it.copy(area = m.mapping!!.area) } }) } } } }
    }
    busy?.let { Text(it); LinearProgressIndicator({ part }, Modifier.fillMaxWidth()) } ?: done?.let { Text(it) }
    if (p.photos.isEmpty()) {
        Quiet(if (p.mode == Mode.DJI) "Plug in the drone's memory card, or choose photos from any DJI flight. Photos are copied, never moved." else "Choose photos from a phone or any camera. Photos are copied, never moved.")
        if (p.mode == Mode.OTHER) Quiet("For a good splat, walk slowly around the subject and take 40 or more sharp photos. Each should show at least two thirds of the last one. Go around again higher or lower. Avoid moving things, mirrors and glass.")
        return
    }
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(14.dp)) {
        if (p.mode == Mode.DJI) MapView(map, Modifier.weight(1.4f).fillMaxHeight(), p.area, pins = p.photos.mapNotNull { q -> q.point?.let { Pin(it, if (q.name in r.blurry || q.name in r.dark || q.name in r.bright) Color(0xFFD7263D) else Color(0xFF0E5A8A)) } }, coverage = r.coverage)
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            Text("${p.photos.size} photos", style = MaterialTheme.typography.titleLarge)
            for ((s, t) in listOf(r.blurry to "may be blurry", r.dark to "very dark", r.bright to "very bright", r.unplaced to if (r.unplaced.size == 1) "has no location" else "have no location")) if (s.isNotEmpty()) Text("${s.size} $t", color = MaterialTheme.colorScheme.secondary)
            if (r.problems == 0) Text("No problems found.")
            if (p.mode == Mode.DJI) r.coverage?.let { c -> Text("${(c.good * 100).roundToInt()}% of the area is well covered."); Quiet("Green is good, orange is thin, red was missed. Hills make this approximate.")
                c.gaps()?.let { g -> FilledTonalButton({ App.editing = Mission(id = UUID.randomUUID().toString(), name = "${p.name} gaps", kind = MissionKind.MAPPING, waypoints = emptyList(), mapping = MappingSettings(g)); App.screen = "Plan"; App.open = null }) { Text("Plan a flight to fill the gaps") } } }
            LazyVerticalGrid(GridCells.Adaptive(110.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { items(p.photos, { it.name }) { q ->
                val bad = q.name in r.blurry || q.name in r.dark || q.name in r.bright
                Column(Modifier.clickable { picked = q }) { Thumb(File(dir, "photos/${q.name}"), 220, Modifier.fillMaxWidth().aspectRatio(4 / 3f).then(if (bad) Modifier.border(3.dp, MaterialTheme.colorScheme.secondary) else Modifier)); Text(q.name, fontSize = 11.sp, maxLines = 1) } } }
        }
    }
    picked?.let { q -> AlertDialog({ picked = null }, { TextButton({ picked = null }) { Text("Close") } }, title = { Text(q.name) }, text = { Column { Thumb(File(dir, "photos/${q.name}"), 1000, Modifier.fillMaxWidth().aspectRatio(4 / 3f)); Text(listOfNotNull(q.camera, q.height?.let { "Height ${Fmt.height(it)}" }, q.pitch?.let { "Camera tilt ${it.roundToInt()}°" }).joinToString(", ")) } }) }
}

@Composable
private fun Thumb(f: File, w: Int, m: Modifier) {
    val i by produceState<ImageBitmap?>(null, f) { value = withContext(Dispatchers.IO) { try { PhotoImport.small(f, w)?.toComposeImageBitmap() } catch (e: Exception) { null } } }
    Box(m.background(MaterialTheme.colorScheme.surfaceVariant)) { i?.let { Image(it, f.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } }
}

@Composable
private fun BuildTab(dir: File, p: Project, r: Review, results: () -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
    val b = App.builds[dir]; var q by remember { mutableStateOf(Quality.TERRAIN) }; var skip by remember { mutableStateOf(false) }; var log by remember { mutableStateOf(false) }
    var docker by remember { mutableStateOf<Docker.State?>(null) }; var gb by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(App.address) { while (App.address.isBlank() && docker != Docker.State.READY) { withContext(Dispatchers.IO) { docker = Docker.state(); if (docker == Docker.State.READY) gb = Docker.memory() }; delay(4000) } }
    // Drone photos can make either. Other photos have no map to make, so only the splat is offered.
    var wantSplat by remember { mutableStateOf(p.mode == Mode.OTHER || b?.splat == true) }; val splat = p.mode == Mode.OTHER || wantSplat; var sq by remember { mutableStateOf(SplatQuality.STANDARD) }
    if (p.mode == Mode.DJI && b?.running != true) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { FilterChip(!wantSplat, { wantSplat = false }, { Text("Map and 3D model") }); FilterChip(wantSplat, { wantSplat = true }, { Text("Gaussian splat") }) }
    if (b?.running != true) Quiet(if (splat) "A splat looks like the real place from every side." + (if (p.mode == Mode.DJI) " Use the 3D model to measure. Photos from mapping flights work, but slanted photos from the 3D patterns show walls and sides better." else "") else "An aerial map, height maps and a 3D model you can measure.")
    if (b != null && b.running) {
        Text(b.step, style = MaterialTheme.typography.titleMedium); val f = b.part; if (f == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ f }, Modifier.fillMaxWidth())
        Quiet(if (b.splat) "Keep Splatter open and the computer awake. If you close it, this step starts again next time." else "You can close Splatter. The engine keeps working once the photos are sent, and Splatter picks it up again when reopened.")
        if (b.slow) Text("This computer's graphics are slow for this. Cancel and choose a lower quality, or let it run overnight.", color = MaterialTheme.colorScheme.secondary)
        OutlinedButton({ b.cancel() }) { Text("Cancel") }
    } else {
        b?.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (splat) for (o in SplatQuality.entries) Row(Modifier.fillMaxWidth().clickable { sq = o }, verticalAlignment = Alignment.CenterVertically) { RadioButton(sq == o, { sq = o }); Column { Text(o.title, fontWeight = FontWeight.Bold); Quiet(o.about) } }
        else for (o in Quality.entries) Row(Modifier.fillMaxWidth().clickable { q = o }, verticalAlignment = Alignment.CenterVertically) { RadioButton(q == o, { q = o }); Column { Text(o.title, fontWeight = FontWeight.Bold); Quiet(o.about) } }
        if (r.blurry.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(skip, { skip = it }); Text("Leave out the ${r.blurry.size} photos that may be blurry") }
        val use = p.photos.filter { !skip || it.name !in r.blurry }; val need = if (splat) 2 + use.size * 0.02 else memoryNeeded(use.size, q)
        if (use.size in 1..19) Text("A good ${if (splat) "splat" else "model"} usually needs at least ${if (splat) "40" else "20"} photos.", color = MaterialTheme.colorScheme.secondary)
        if (App.address.isBlank()) { when (docker) {
            Docker.State.MISSING -> { Text("This needs Docker on this computer, which is a free download for personal use.", color = MaterialTheme.colorScheme.secondary); OutlinedButton({ openOutside("https://www.docker.com/products/docker-desktop/") }) { Text("Get Docker Desktop") }; Quiet("Or use another computer that runs NodeODM. Set it up in Settings.") }
            Docker.State.STOPPED -> Text("Docker is installed but not running. Open Docker Desktop and wait for it to start.", color = MaterialTheme.colorScheme.secondary)
            else -> gb?.let { g -> if (need > g) Text("This may need about ${need.roundToInt()} GB of memory. Docker has ${g.roundToInt()} GB, so it may fail.", color = MaterialTheme.colorScheme.secondary) }
        } } else Quiet("Photos will be sent to ${App.address}.")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ if (splat) Build(dir).startSplat(sq, use.map { it.name }) else Build(dir).start(q, use.map { File(dir, "photos/${it.name}") }) }, enabled = use.size >= 3 && (App.address.isNotBlank() || docker == Docker.State.READY)) { Text(if (splat) "Make the splat" else "Build the map and 3D model") }
            if (if (splat) SplatResult(File(dir, "splat")).exists else p.built) TextButton(results) { Text("See the current results") }
        }
        if (if (splat) SplatResult(File(dir, "splat")).exists else p.built) Quiet("Building again keeps the current results as a backup.")
    }
    if (b != null && b.log.isNotEmpty()) { TextButton({ log = !log }) { Text(if (log) "Hide details" else "Show details") }; if (log) SelectionContainer { Text(b.log.takeLast(60).joinToString("\n"), Modifier.fillMaxWidth().background(Color.Black).padding(10.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp) } }
}

@Composable
private fun SaveCopy(dir: File, n: String, f: File) = TextButton({ Pick.save("Save $n", "${dir.name}.${f.extension}")?.let { to -> thread { App.message = try { f.copyTo(to, true); "Saved ${to.name}" } catch (e: Exception) { "Could not save: ${e.message}" } } } }) { Text("$n, ${"%.1f".format(f.length() / 1e6)} MB") }

@Composable
private fun ResultsTab(dir: File, p: Project) = Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
    val r = remember(App.changed) { Results(File(dir, "results")) }; val s = remember(App.changed) { SplatResult(File(dir, "splat")) }
    if (s.exists) { Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("Gaussian splat", style = MaterialTheme.typography.titleLarge); Quiet("Opens in your web browser and stays on this computer." + (try { File(s.dir, "about.txt").readText().split(" of ").let { (a, b) -> if (a == b) " All $a photos fit together." else " $a of $b photos fit together." } } catch (e: Exception) { "" })) }
        SaveCopy(dir, "Save a copy (PLY)", s.file); Button({ openOutside(Viewer.address(s)) }) { Text("Open the splat") } } } }
    if (p.mode == Mode.OTHER) { if (!s.exists) Quiet("Nothing here yet. Add photos, then make the splat."); return@Column }
    if (r.isEmpty) { Quiet(if (s.exists) "The map and 3D model have not been built yet." else "Nothing here yet. Add photos, then build the map, 3D model or splat."); return@Column }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { r.model?.let { m -> Button({ openOutside(Viewer.address(m)) }) { Text("Open the 3D model") } }; r.report?.let { FilledTonalButton({ openOutside(it.path) }) { Text("Quality report") } } }
    Quiet("The model opens in your web browser, where you can turn it and measure distances and areas. It stays on this computer.")
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp)) {
        r.picture?.let { Thumb(it, 1400, Modifier.weight(1.6f).fillMaxHeight()) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) { Text("Save a copy", style = MaterialTheme.typography.titleMedium)
            r.exports.forEach { (n, f) -> SaveCopy(dir, n, f) } }
    }
}

@Composable
fun PlanList() = Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(14.dp)) {
    val all = remember(App.changed) { App.library.missionFiles() }; var drop by remember { mutableStateOf<Pair<File, Mission>?>(null) }
    fun fresh(area: List<GeoPoint> = emptyList()) { App.editing = Mission(id = UUID.randomUUID().toString(), name = "Map ${all.size + 1}", kind = MissionKind.MAPPING, waypoints = emptyList(), mapping = MappingSettings(area)) }
    Title("Plans", { FilledTonalButton({ Pick.file("Open a plan or KML outline")?.let { f -> try { val t = f.readText()
        if ("<kml" in t) { val k = KmlImport.points(t); if (k.size < 3) App.message = "That KML file has no outline in it." else fresh(k) } else App.save(Mission.fromJson(t)) } catch (e: Exception) { App.message = "That file could not be opened." } } }) { Text("Import") } }, { Button({ fresh() }) { Text("Map an area") } })
    if (all.isEmpty()) Quiet("Plan on the big screen, then send the plan to your phone to fly it.")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(all) { (f, m) -> Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(m.name, style = MaterialTheme.typography.titleMedium); Quiet("${if (m.kind == MissionKind.MAPPING) "Map" else "Waypoint route"}, ${Fmt.far(m.length)}") }
        if (m.mapping != null) TextButton({ App.editing = m }) { Text("Edit") }; TextButton({ export(m) }) { Text("Save for phone") }; TextButton({ drop = f to m }) { Text("Delete") } } } } }
    drop?.let { (f, m) -> AlertDialog({ drop = null }, { Button({ f.delete(); App.changed++; drop = null }) { Text("Delete") } }, dismissButton = { TextButton({ drop = null }) { Text("Cancel") } }, title = { Text("Delete ${m.name}?") }, text = { Text("This cannot be undone.") }) }
}

private fun export(m: Mission) { Pick.save("Save the plan for your phone", Library.clean(m.name) + ".kite.json")?.let { f -> App.message = try { f.writeText(m.toJson()); "Saved. Send it to your phone, then use Import on Kite's Plan screen." } catch (e: Exception) { "Could not save: ${e.message}" } } }

@Composable
fun Planner(start: Mission) = Row(Modifier.fillMaxSize()) {
    var name by remember { mutableStateOf(start.name) }; var s by remember { mutableStateOf(start.mapping!!) }; var mode by remember { mutableStateOf(if (s.area.isEmpty()) "square" else "") }
    var ground by remember { mutableStateOf<TerrainGrid?>(null) }; var note by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    val map = remember { MapState() }; LaunchedEffect(Unit) { delay(150); map.show(s.area) }
    // Changing the area makes the downloaded heights wrong for it.
    fun area(a: List<GeoPoint>) { s = s.copy(area = a); ground = null; note = null }
    val plan = remember(s, name, ground) { if (s.area.size < 3) null else MappingPlanner.plan(start.id, name.ifBlank { "Map" }, s, start.plannedTakeoff, ground) }
    MapView(map, Modifier.weight(1f).fillMaxHeight(), s.area, plan?.mission?.waypoints?.map { it.position } ?: emptyList(),
        onDraw = if (mode == "square") { a, b, c -> area(if (c >= 0) s.area.toMutableList().also { it[c] = b } else Areas.rectangle(a, b, 0.0)) } else null, onTap = if (mode == "trace") { p -> area(s.area + p) } else null)
    Column(Modifier.width(350.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState()).padding(18.dp), Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(mode == "square", { mode = if (mode == "square") "" else "square" }, { Text(if (mode == "square") "Done drawing" else "Draw a square") })
            FilterChip(mode == "trace", { if (mode == "trace") mode = "" else { mode = "trace"; area(emptyList()) } }, { Text(if (mode == "trace") "Done tracing" else "Trace a shape") }) }
        Quiet(when (mode) { "square" -> if (s.area.isEmpty()) "Drag on the map to draw a square." else "Drag a corner to adjust it, or drag elsewhere to redraw."; "trace" -> "Click each corner of the area."; else -> "Drag to move the map. Scroll to zoom." })
        MappingPreset.entries.forEach { p -> Row(Modifier.fillMaxWidth().clickable { s = s.copy(preset = p) }, verticalAlignment = Alignment.CenterVertically) { RadioButton(s.preset == p, { s = s.copy(preset = p) }); Column { Text(p.title); Text(p.summary, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
        val ready = plan?.mission
        if (ready != null) Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { Text("${Fmt.area(plan.areaSquareMetres)}, ${plan.photoCount} photos", fontWeight = FontWeight.Bold); Text("About ${(plan.estimate.seconds / 60).roundToInt()} minutes, ${plan.estimate.batteries} ${if (plan.estimate.batteries == 1) "battery" else "batteries"}"); Text("Detail: ${"%.1f".format(plan.detailCm)} cm per pixel") } } else plan?.error?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
        Slide("Height above ground", s.heightAboveGround, 15.0, 120.0, Fmt::height) { s = s.copy(heightAboveGround = it) }
        Slide("Front overlap", s.frontOverlap * 100, 60.0, 90.0, { "${it.roundToInt()}%" }) { s = s.copy(frontOverlap = it / 100) }
        Slide("Side overlap", s.sideOverlap * 100, 50.0, 90.0, { "${it.roundToInt()}%" }) { s = s.copy(sideOverlap = it / 100) }
        Slide("Top speed", s.maxSpeed, 2.0, 10.0, Fmt::speed) { s = s.copy(maxSpeed = it) }
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(s.followTerrain, { s = s.copy(followTerrain = it) }); Text("Follow the ground up and down hills") }
        if (s.followTerrain) { OutlinedButton({ busy = true; val a = s.area; thread(isDaemon = true) { val g = try { terrain(a) } catch (e: Exception) { null }; if (s.area == a) { ground = g; note = if (g == null) "Ground heights could not be downloaded." else "Ground heights loaded." }; busy = false } }, enabled = !busy && s.area.size > 2) { Text(if (busy) "Downloading…" else "Preview with ground heights (USGS)") }; Quiet("Heights depend on where you take off, so download ground heights again on the phone at the site.") }
        note?.let { Text(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ App.save(ready!!); App.editing = null }, enabled = ready != null) { Text("Save") }; FilledTonalButton({ App.save(ready!!); export(ready) }, enabled = ready != null) { Text("Save for phone") }; TextButton({ App.editing = null }) { Text("Close") } }
    }
}

@Composable
private fun Slide(label: String, v: Double, lo: Double, hi: Double, show: (Double) -> String, set: (Double) -> Unit) = Column { Row { Text(label, Modifier.weight(1f)); Text(show(v), fontWeight = FontWeight.Bold) }; Slider(v.toFloat(), { set(it.roundToInt().toDouble().coerceIn(lo, hi)) }, valueRange = lo.toFloat()..hi.toFloat()) }

private fun terrain(area: List<GeoPoint>): TerrainGrid? {
    val r = TerrainRequest(area); val h = HttpClient.newHttpClient()
    for (b in 0 until r.batches) if ((1..3).none { r.accept(b, h.send(HttpRequest.newBuilder(URI(r.url)).timeout(Duration.ofSeconds(40)).header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(r.body(b))).build(), HttpResponse.BodyHandlers.ofString()).body()) }) return null
    return r.result()
}

@Composable
fun SettingsScreen() = Column(Modifier.padding(28.dp).widthIn(max = 640.dp), Arrangement.spacedBy(14.dp)) {
    var a by remember { mutableStateOf(App.address) }; var said by remember { mutableStateOf<String?>(null) }
    Title("Settings"); Row(verticalAlignment = Alignment.CenterVertically) { Switch(App.metric, { App.metric = it }); Spacer(Modifier.width(12.dp)); Text("Use metric units") }
    Text("Where models are built", style = MaterialTheme.typography.titleMedium); Quiet("Leave this blank to use Docker on this computer. To use a faster computer, run NodeODM there and enter its address.")
    OutlinedTextField(a, { a = it }, Modifier.fillMaxWidth(), label = { Text("NodeODM address, such as 192.168.1.20:3000") }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Button({ val t = a.trim(); App.address = t; said = if (t.isBlank()) "Using this computer." else "Checking…"; if (t.isNotBlank()) thread(isDaemon = true) { said = try { Node(t).info(); "Connected." } catch (e: Exception) { "Saved, but it is not answering." } } }) { Text("Save") }
        OutlinedButton({ said = "Stopping…"; thread(isDaemon = true) { Docker.stop(); said = "The engine on this computer is stopped. It starts again when needed." } }, enabled = App.builds.values.none { it.running }) { Text("Stop the engine here") } }
    said?.let { Text(it) }
    Text("Files", style = MaterialTheme.typography.titleMedium); Quiet("Everything is kept in ${App.library.root.path}"); OutlinedButton({ openOutside(App.library.root.path) }) { Text("Open folder") }
}
