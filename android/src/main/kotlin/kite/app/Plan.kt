package kite.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kite.core.*
import kotlin.math.roundToInt

@Composable
fun PlanScreen(wide: Boolean, editing: Mission?, edit: (Mission?) -> Unit, fly: (Mission) -> Unit) {
    if (editing == null) MissionList(edit) else Editor(wide, editing, { edit(null) }, fly)
}

/** A map or 3D model when there is a [goal], otherwise a waypoint route. */
private fun blank(goal: MappingPreset?) = Mission(id = "m${Clock.now()}", name = (if (goal == null) "Route " else if (goal.flat) "Map " else "3D model ") + (Model.missions.count { it.mapping?.preset?.flat == goal?.flat } + 1),
    kind = if (goal != null) MissionKind.MAPPING else MissionKind.WAYPOINTS, waypoints = emptyList(), mapping = goal?.let { mappingFor(it) })

@Composable
private fun MissionList(open: (Mission) -> Unit) {
    var remove by remember { mutableStateOf<Mission?>(null) }; var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val import = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) error = try {
            val text = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            if ("<kml" in text) { val p = KmlImport.points(text); if (p.size < 3) "That KML file has no outline in it." else { open(blank(MappingPreset.QUICK_MAP).let { it.copy(mapping = it.mapping!!.copy(area = p)) }); null } }
            else { val m = Mission.fromJson(text); Model.save(m); null }
        } catch (e: Exception) { e.message ?: "Could not read that file." }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Plan", style = MaterialTheme.typography.headlineMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ open(blank(MappingPreset.QUICK_MAP)) }) { Text("Make a map") }
            Button({ open(blank(MappingPreset.TERRAIN_3D)) }) { Text("Make a 3D model") }
            FilledTonalButton({ open(blank(null)) }) { Text("Waypoint route") }
            TextButton({ import.launch("*/*") }) { Text("Import") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (Model.missions.isEmpty()) { Text("A map or a 3D model?", fontWeight = FontWeight.Bold); listOf("A map is a flat picture from straight above. It is much quicker to fly.", "A 3D model shows hills, buildings and trees from every side.", "1.  Choose one and draw a square around the area.", "2.  Look over the plan, then tap Fly. The drone takes the photos and comes home.", "3.  Put its memory card in your computer and open Splatter.").forEach { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Text("Or choose Waypoint route to fly from point to point, for video or inspections.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Model.missions.forEach { m -> Card(Modifier.fillMaxWidth().clickable { open(m) }) { Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(m.name, fontWeight = FontWeight.Bold)
                Text((if (m.kind == MissionKind.MAPPING) m.mapping?.preset?.title ?: "Map" else "${m.waypoints.size} waypoints") + ", " + Fmt.far(m.length), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            TextButton({ Model.share(context, "${m.name}.kite.json", m.toJson(), "application/json") }) { Text("Share") }
            TextButton({ remove = m }) { Text("Delete") }
        } } }
    }
    remove?.let { m -> AlertDialog({ remove = null }, { Button({ Model.delete(m); remove = null }) { Text("Delete") } }, dismissButton = { TextButton({ remove = null }) { Text("Cancel") } }, title = { Text("Delete ${m.name}?") }, text = { Text("This cannot be undone.") }) }
}

@Composable
private fun Editor(wide: Boolean, start: Mission, close: () -> Unit, fly: (Mission) -> Unit) {
    var m by remember { mutableStateOf(start) }
    var undo by remember { mutableStateOf(listOf<Mission>()) }
    var picked by remember { mutableIntStateOf(-1) }
    var drawing by remember { mutableStateOf(start.mapping?.area?.isEmpty() == true) }
    var outline by remember { mutableStateOf(false) }
    val handle = rememberMapHandle()
    val mapping = m.mapping
    fun change(n: Mission) { undo = (undo + m).takeLast(40); m = n }
    val home = Model.session?.telemetry?.let { it.home ?: it.position }
    val plan = remember(mapping, m.name, Model.terrain, home == null) { mapping?.let { MappingPlanner.plan(m.id, m.name, it, home, Model.terrain) } }
    val ready = if (mapping != null) plan?.mission?.copy(finish = m.finish) else m.takeIf { it.waypoints.isNotEmpty() }
    LaunchedEffect(Unit) { (start.mapping?.area?.firstOrNull() ?: start.waypoints.firstOrNull()?.position)?.let { kotlinx.coroutines.delay(400); handle.center(it, 16.0) } }

    // Fetches ground heights once the drawing has stopped changing, so hills are checked before every flight.
    var note by remember { mutableStateOf<String?>(null) }; var again by remember { mutableIntStateOf(0) }; val spots = mapping?.area ?: m.waypoints.map { it.position }
    LaunchedEffect(spots, again) {
        if (spots.size < (if (mapping != null) 3 else 1)) { note = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(1200); while (Model.terrainBusy) kotlinx.coroutines.delay(300)
        val need = spots + listOfNotNull(home?.takeIf { distance(it, spots[0]) < 5000 }); if (Model.terrain?.covers(need) == true) { note = null; return@LaunchedEffect }
        note = "Checking ground heights…"; Model.fetchTerrain(need) { note = it }
    }

    val route = ready?.waypoints?.map { it.position } ?: spots
    LaunchedEffect(spots, Model.airBusy) { kotlinx.coroutines.delay(1000); Model.fetchAirspace(route.ifEmpty { listOfNotNull(home) }) }

    val map: @Composable (Modifier) -> Unit = { mod -> Box(mod) {
        MapBox(Modifier.fillMaxSize(), handle, MapContent(ready?.waypoints ?: emptyList(), mapping?.area ?: emptyList(), if (Model.air) Model.airspace?.zones ?: emptyList() else emptyList(), picked, mapping == null),
            onTap = { p, hit ->
                if (mapping == null) { if (hit >= 0) picked = hit else { val last = m.waypoints.lastOrNull(); change(m.copy(waypoints = m.waypoints + (last?.copy(position = p, actions = emptyList()) ?: Waypoint(p, 30.0)))); picked = m.waypoints.size - 1 } }
                else if (outline) change(m.copy(mapping = mapping.copy(area = mapping.area + p)))
            },
            onDraw = if (mapping != null && drawing) { a, b, corner -> m = m.copy(mapping = m.mapping!!.let { s -> s.copy(area = if (corner >= 0) s.area.toMutableList().also { it[corner] = b } else Areas.rectangle(a, b, 0.0)) }) } else null)
        if (drawing || outline) Surface(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(10.dp), shape = MaterialTheme.shapes.medium) { Text(if (outline) "Tap each corner of the area" else if (mapping?.area.isNullOrEmpty()) "Drag to draw a square" else "Drag a corner to adjust it, or drag elsewhere to redraw", Modifier.padding(10.dp)) }
        SmallFloatingActionButton({ Model.satellite = !Model.satellite }, Modifier.align(Alignment.BottomEnd).padding(12.dp).padding(bottom = 20.dp)) { Text(if (Model.satellite) "Streets" else "Satellite", Modifier.padding(horizontal = 10.dp)) }
    } }
    val panel: @Composable (Modifier) -> Unit = { mod -> Column(mod.background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton(close) { Text("Close") }
            TextButton({ undo.lastOrNull()?.let { m = it; undo = undo.dropLast(1); picked = -1 } }, enabled = undo.isNotEmpty()) { Text("Undo") }
            FilledTonalButton({ ready?.let { Model.save(it); close() } }, enabled = ready != null) { Text("Save") }
            Button({ ready?.let { Model.save(it); fly(it) } }, enabled = ready != null) { Text("Fly") }
        }
        HorizontalDivider()
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(m.name, { m = m.copy(name = it.take(60)) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
        if (mapping != null) MappingPanel(m, mapping, plan, drawing, outline, { drawing = it; outline = false }, { outline = it; drawing = false; if (it) change(m.copy(mapping = mapping.copy(area = emptyList()))) }) { change(m.copy(mapping = it)) }
        else WaypointPanel(m, picked, { picked = it }) { change(it) }
        if (ready != null) AirNotes(route, ready.waypoints.maxOf { it.height })
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(Model.air, { Model.showAir(it) }); Spacer(Modifier.width(10.dp)); Text("Show airspace on the map") }
        note?.let { Text(it, color = MaterialTheme.colorScheme.secondary); if (!Model.terrainBusy) TextButton({ again++ }) { Text("Try again") } }
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(m.finish == FinishAction.RETURN_HOME, { change(m.copy(finish = if (it) FinishAction.RETURN_HOME else FinishAction.HOVER)) }); Spacer(Modifier.width(10.dp)); Text("Return home when finished") }
    } } }
    if (wide) Row(Modifier.fillMaxSize()) { map(Modifier.weight(1f).fillMaxHeight()); panel(Modifier.width(360.dp).fillMaxHeight()) }
    else Column(Modifier.fillMaxSize()) { map(Modifier.weight(1f).fillMaxWidth()); panel(Modifier.fillMaxWidth().weight(1f)) }
}

@Composable
fun Slide(label: String, value: Double, range: ClosedFloatingPointRange<Double>, step: Double, show: (Double) -> String, set: (Double) -> Unit) {
    // Keep the drag local and commit once, so one drag is one undo step.
    var live by remember(value) { mutableDoubleStateOf(value) }
    Column { Row { Text(label, Modifier.weight(1f)); Text(show(live), fontWeight = FontWeight.Bold) }
        Slider(live.toFloat(), { live = ((it / step).roundToInt() * step).coerceIn(range) }, valueRange = range.start.toFloat()..range.endInclusive.toFloat(), onValueChangeFinished = { set(live) }) }
}

@Composable
private fun MappingPanel(m: Mission, s: MappingSettings, plan: MappingPlan?, drawing: Boolean, outline: Boolean, draw: (Boolean) -> Unit, trace: (Boolean) -> Unit, set: (MappingSettings) -> Unit) {
    var more by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(drawing, { draw(!drawing) }, { Text(if (drawing) "Done drawing" else "Draw a square") })
        FilterChip(outline, { trace(!outline) }, { Text(if (outline) "Done tracing" else "Trace a shape") })
    }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(s.preset.flat, { set(s.withGoal(MappingPreset.QUICK_MAP)) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Map") }
        SegmentedButton(!s.preset.flat, { if (s.preset.flat) set(s.withGoal(MappingPreset.TERRAIN_3D)) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("3D model") }
    }
    if (!s.preset.flat) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MappingPreset.entries.filter { !it.flat }.forEach { p -> FilterChip(s.preset == p, { set(s.withGoal(p)) }, { Text(p.title) }) } }
    Text(s.preset.summary, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (plan?.mission != null) Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
        Text("${Fmt.area(plan.areaSquareMetres)}, ${plan.photoCount} photos", fontWeight = FontWeight.Bold)
        Text("About ${(plan.estimate.seconds / 60).roundToInt()} minutes, ${plan.estimate.batteries} ${if (plan.estimate.batteries == 1) "battery" else "batteries"}")
        Text("Detail: ${"%.1f".format(plan.detailCm)} cm per pixel")
        val solid = remember(s, Model.terrain) { MappingPlanner.secondsFor3D(s, null, Model.terrain) }
        if (solid != null && solid > plan.estimate.seconds) Text("A 3D model of this area would take about ${(solid / 60).roundToInt()} minutes.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    } } else plan?.error?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
    Slide("Height above ground", s.heightAboveGround, 15.0..120.0, 1.0, Fmt::height) { set(s.copy(heightAboveGround = it)) }
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(s.followTerrain, { set(s.copy(followTerrain = it)) }); Text("Follow the ground up and down hills") }
    TextButton({ more = !more }) { Text(if (more) "Hide advanced settings" else "Advanced settings") }
    if (!more) return
    Slide("Front overlap", s.frontOverlap, 0.6..0.9, 0.01, { "${(it * 100).roundToInt()}%" }) { set(s.copy(frontOverlap = it)) }
    Slide("Side overlap", s.sideOverlap, 0.5..0.9, 0.01, { "${(it * 100).roundToInt()}%" }) { set(s.copy(sideOverlap = it)) }
    Slide("Top speed", s.maxSpeed, 2.0..10.0, 0.5, Fmt::speed) { set(s.copy(maxSpeed = it)) }
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(s.lineBearing == null, { set(s.copy(lineBearing = if (it) null else 0.0)) }); Text("Choose the quickest line direction") }
    s.lineBearing?.let { b -> Slide("Line direction", b, 0.0..179.0, 1.0, { "${it.roundToInt()}°" }) { set(s.copy(lineBearing = it)) } }
}

@Composable
private fun WaypointPanel(m: Mission, i: Int, pick: (Int) -> Unit, set: (Mission) -> Unit) {
    val w = m.waypoints.getOrNull(i)
    if (w == null) { Text(if (m.waypoints.isEmpty()) "Tap the map to place the first point." else "${m.waypoints.size} points, ${Fmt.far(m.length)}. Tap the map to add another, or tap a point to change it."); return }
    fun put(n: Waypoint) = set(m.copy(waypoints = m.waypoints.toMutableList().also { it[i] = n }))
    Row(verticalAlignment = Alignment.CenterVertically) { Text("Point ${i + 1} of ${m.waypoints.size}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
        TextButton({ pick(-1) }) { Text("Done") } }
    Slide("Height above takeoff", w.height, 3.0..120.0, 1.0, Fmt::height) { put(w.copy(height = it)) }
    if (i > 0) Slide("Speed to this point", w.speed, 1.0..10.0, 0.5, Fmt::speed) { put(w.copy(speed = it)) }
    Slide("Camera tilt", w.gimbalPitch, -90.0..20.0, 5.0, { "${it.roundToInt()}°" }) { put(w.copy(gimbalPitch = it)) }
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(w.heading == null, { put(w.copy(heading = if (it) null else 0.0)) }); Text("Face the way it is flying") }
    w.heading?.let { h -> Slide("Facing", (h + 360) % 360, 0.0..359.0, 5.0, { "${it.roundToInt()}°" }) { put(w.copy(heading = wrapDeg(it))) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { WaypointAction.entries.forEach { a -> val on = a in w.actions
        FilterChip(on, { put(w.copy(actions = if (on) w.actions - a else (w.actions + a).sorted())) }, { Text(when (a) { WaypointAction.TAKE_PHOTO -> "Photo"; WaypointAction.START_VIDEO -> "Start video"; WaypointAction.STOP_VIDEO -> "Stop video"; WaypointAction.HOVER_5S -> "Wait 5 s" }) }) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ set(m.copy(waypoints = m.waypoints.toMutableList().apply { add(i - 1, removeAt(i)) })); pick(i - 1) }, enabled = i > 0) { Text("Earlier") }
        TextButton({ set(m.copy(waypoints = m.waypoints.toMutableList().apply { add(i + 1, removeAt(i)) })); pick(i + 1) }, enabled = i < m.waypoints.size - 1) { Text("Later") }
        TextButton({ set(m.copy(waypoints = m.waypoints.filterIndexed { k, _ -> k != i })); pick(-1) }) { Text("Delete point") }
    }
}

/** What the FAA says about flying here. Red needs special permission, and blue needs an authorization. */
@Composable
internal fun AirNotes(route: List<GeoPoint>, height: Double) {
    if (Model.airBusy && Model.airspace?.near(route) != true) { Text("Checking airspace…", color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    val l = remember(route, height, Model.airspace, Model.airBusy, Model.metric) { Model.airNotes(route, height) }
    if (l.isEmpty()) Text("No airspace restrictions found here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    l.forEach { n -> Text(n.text, color = when (n.kind) { ZoneKind.NO_FLY -> MaterialTheme.colorScheme.error; ZoneKind.CONTROLLED -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.secondary }) }
}
