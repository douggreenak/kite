package kite.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kite.core.*
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Panel = Color(0xCC0F1720)

@Composable
fun FlyScreen(wide: Boolean, launch: Mission?, onLaunchDone: () -> Unit) {
    val s = Model.session ?: return
    Model.frame // redraw with each tick
    Flying()
    val t = s.telemetry
    var mapBig by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    val handle = rememberMapHandle()
    val route = s.engine?.takeIf { s.missionActive || s.missionPaused }?.mission ?: launch
    val content = MapContent(route = route?.waypoints ?: emptyList(), numbered = route?.kind == MissionKind.WAYPOINTS, area = route?.mapping?.area ?: emptyList(),
        track = remember(s.path.size / 5, s.path.size == 0) { s.path.map { GeoPoint(it.lat, it.lon) } }, air = if (Model.air) Model.airspace?.zones ?: emptyList() else emptyList())
    LaunchedEffect(t.position == null, Model.airBusy) { t.position?.let { Model.fetchAirspace(listOf(it)) } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // The map stays in one place in the tree so swapping does not reload it.
        val small = Modifier.align(Alignment.BottomStart).padding(12.dp).then(if (wide) Modifier.size(200.dp, 130.dp) else Modifier.padding(bottom = 150.dp).size(150.dp, 120.dp)).clip(RoundedCornerShape(12.dp)).border(1.dp, Color.White.copy(alpha = .5f), RoundedCornerShape(12.dp))
        if (!mapBig) Camera(Modifier.fillMaxSize(), t)
        MapBox(if (mapBig) Modifier.fillMaxSize() else small, handle, content)
        if (mapBig) Camera(small, t)
        Box(small.clickable(onClickLabel = "Swap map and camera") { mapBig = !mapBig })

        Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(8.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusBar(s, t)
            val warn = s.warning
            if (warn != null) Note(warn, MaterialTheme.colorScheme.error, Color.Black)
            s.message?.takeIf { Clock.now() - s.messageAt < 8000 }?.let { Note(it, Panel, Color.White) }
        }
        Column(Modifier.align(Alignment.CenterEnd).padding(12.dp).padding(bottom = if (wide) 0.dp else 60.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) { CameraControls(s, t) }
        Box(Modifier.align(Alignment.BottomEnd).padding(12.dp)) { FlightControls(s, t, launch) { ask = it } }
    }

    if (launch != null && !s.missionActive) LaunchSheet(s, launch, onLaunchDone)
    ask?.let { a -> AskBox(a) { ask = null } }
}

@Composable internal fun AskBox(a: Ask, close: () -> Unit) = AlertDialog(onDismissRequest = close, title = { Text(a.title) }, text = { Text(a.text, Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = { Button({ a.go(); close() }) { Text(a.button) } }, dismissButton = { TextButton(close) { Text("Cancel") } })

internal class Ask(val title: String, val text: String, val button: String, val go: () -> Unit)

@Composable internal fun Note(text: String, back: Color, front: Color) = Text(text, Modifier.background(back, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = front, fontWeight = FontWeight.Medium)

@Composable
private fun StatusBar(s: KiteSession, t: Telemetry) {
    FlowRow(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!t.connected) { Text(if (Model.simulated) "Starting simulator…" else Drone.status, color = Color.White); return@FlowRow }
        if (Model.simulated) Text("SIMULATOR", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
        Text(if (s.launching) "Mission starting" else t.mode, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Stat("Height", Fmt.height(t.height)); Stat("Away", t.distanceHome?.let(Fmt::far) ?: "–"); Stat("Speed", Fmt.speed(t.groundSpeed))
        Stat("Battery", "${t.battery}%", t.battery <= 25); Stat("GPS", "${t.satellites}", !t.gpsGood); Stat("Signal", "${t.signal}%", t.signal < 40)
        if (t.recording) Text("● ${Fmt.time(t.recordSeconds.toDouble())}", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
    }
}
@Composable private fun Stat(n: String, v: String, bad: Boolean = false) = Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
    Text("$n ", color = Color(0xFFB5C4D0), fontSize = 13.sp); Text(v, color = if (bad) MaterialTheme.colorScheme.error else Color.White, fontWeight = FontWeight.Bold) }

@Composable
internal fun Camera(modifier: Modifier, t: Telemetry, grid: Boolean = true) {
    // Asked here, so the real picture appears as soon as the drone connects even if nothing around this is drawn again.
    if (!Model.simulated && live { Model.session?.telemetry?.connected == true }) { RealVideo(modifier); return }
    // A pretend landscape stands in for video. It is drawn small and in the background, so it never slows the flying.
    var b by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(Unit) { while (true) { val now = Model.session?.telemetry ?: t; b = withContext(Dispatchers.Default) { val p = simPicture(now, 320); android.graphics.Bitmap.createBitmap(p.argb, p.width, p.height, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }; kotlinx.coroutines.delay(120) } }
    Box(modifier.background(Color(0xFF17303F))) {
        b?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
        if (grid) Canvas(Modifier.fillMaxSize()) { for (i in 1..2) { drawLine(Color.White.copy(.25f), androidx.compose.ui.geometry.Offset(size.width * i / 3, 0f), androidx.compose.ui.geometry.Offset(size.width * i / 3, size.height)); drawLine(Color.White.copy(.25f), androidx.compose.ui.geometry.Offset(0f, size.height * i / 3), androidx.compose.ui.geometry.Offset(size.width, size.height * i / 3)) } }
    }
}

@Composable
private fun CameraControls(s: KiteSession, t: Telemetry) {
    if (!t.connected) return
    val busy = s.missionActive
    fun say(what: String) = Done { e -> if (e != null) s.say("$what failed: $e") }
    if (!t.recording) FilledTonalButton({ s.link.setVideoMode(!t.videoMode, say("Camera mode")) }, enabled = !busy) { Text(if (t.videoMode) "Video" else "Photo") }
    Box(Modifier.size(64.dp).clip(CircleShape).background(Color.White.copy(if (busy) .4f else 1f)).clickable(enabled = !busy, onClickLabel = if (t.videoMode) "Record" else "Take photo") {
        if (t.recording) s.link.stopVideo(say("Stop recording")) else if (t.videoMode) s.link.startVideo(say("Recording")) else s.link.takePhoto { e -> s.say(if (e == null) "Photo taken." else "Photo failed: $e") }
    }.semantics { contentDescription = if (t.recording) "Stop recording" else if (t.videoMode) "Record video" else "Take photo" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(if (t.recording) 26.dp else 50.dp).background(if (t.videoMode) Color(0xFFE5383B) else Color(0xFFD7DEE4), if (t.recording) RoundedCornerShape(5.dp) else CircleShape))
    }
    Column(Modifier.background(Panel, RoundedCornerShape(10.dp)), horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton({ s.link.setGimbal(0.0, 1.0) }, enabled = !busy) { Text("Level") }
        TextButton({ s.link.setGimbal(-45.0, 1.0) }, enabled = !busy) { Text("45°") }
        TextButton({ s.link.setGimbal(-90.0, 1.0) }, enabled = !busy) { Text("Down") }
    }
    if (Model.simulated) InstantButton("Fn", Color(0xFF243442), Modifier.height(40.dp)) { Model.pressFn() }
}

@Composable
private fun FlightControls(s: KiteSession, t: Telemetry, launch: Mission?, ask: (Ask) -> Unit) {
    if (!t.connected) return
    val e = s.engine
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (e != null && (s.missionActive || s.missionPaused)) Column(Modifier.width(220.dp).background(Panel, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(e.mission.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator({ e.fraction.toFloat() }, Modifier.fillMaxWidth())
            Text("${(e.fraction * 100).roundToInt()}% done" + (if (e.photos > 0) ", ${e.photos - s.photoFailures} photos" else "") + (if (s.photoFailures > 0) ", ${s.photoFailures} missed" else ""), color = Color.White)
            if (s.missionPaused) { e.reason?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }; Button({ s.resumeMission() }, Modifier.fillMaxWidth()) { Text("Carry on") } }
        }
        s.nextStep?.let { n -> Column(Modifier.widthIn(max = 300.dp).background(Color(0xF00F1720), RoundedCornerShape(12.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("Next step", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold); Text(n, color = Color.White); Button({ s.nextStepSeen() }, Modifier.fillMaxWidth()) { Text("Got it") } } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!t.flying && !t.motorsOn && launch == null) Button({ ask(Ask("Take off?", (s.problemsBeforeTakeoff() + "The drone will rise about 4 feet and hover. Keep people and objects well clear.").joinToString("\n\n"), "Take off") { s.takeOff() }) }) { Text("Take off") }
            if (t.motorsOn) {
                if (t.landingNeedsConfirm) Button({ s.link.confirmLanding { x -> if (x != null) s.say("Landing failed: $x") } }) { Text("Ground is clear, land") }
                else FilledTonalButton({ ask(Ask("Land here?", "The drone will come straight down.", "Land") { s.land() }) }) { Text("Land") }
                FilledTonalButton({ ask(Ask("Return home?", "The drone will climb to ${Fmt.height(s.limits.returnHeight)} if it is lower, fly straight back and land. It cannot avoid obstacles.", "Return home") { s.goHome() }) }) { Text("Home") }
                // Never needs confirming: stopping must take one tap.
                InstantButton("STOP", Color(0xFFE5383B), Modifier.height(56.dp)) { s.stopNow() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LaunchSheet(s: KiteSession, m: Mission, close: () -> Unit) {
    val t = s.telemetry; val from = if (t.flying) t.home ?: t.position else t.position
    val here = from ?: m.waypoints[0].position
    val parts = remember(m, from == null) { Estimator.split(m, here) }
    var part by remember(m) { mutableIntStateOf(0) }
    val chosen = parts[part.coerceIn(parts.indices)]
    val saved = remember(chosen) { Model.progress(chosen.id) }
    var carryOn by remember(chosen) { mutableStateOf(saved != null) }
    val check = remember(chosen, from == null, Model.terrain, s.limits) { MissionChecks.check(chosen, from, Model.terrain, s.limits) }
    var error by remember(chosen) { mutableStateOf<String?>(null) }
    val route = remember(chosen, from == null) { chosen.waypoints.map { it.position } + listOfNotNull(from?.takeIf { distance(it, chosen.waypoints[0].position) < 5000 }) }; val top = chosen.waypoints.maxOf { it.height }
    LaunchedEffect(route, Model.airBusy) { Model.fetchAirspace(route) }
    val barred = remember(route, Model.airspace, Model.airBusy) { Model.airNotes(route, top).any { it.kind == ZoneKind.NO_FLY } }; var allowed by remember(chosen) { mutableStateOf(false) }
    // The plan may have been opened and flown before its ground heights arrived.
    LaunchedEffect(m, from == null) { while (Model.terrainBusy) kotlinx.coroutines.delay(300); val need = m.waypoints.map { it.position } + listOfNotNull(from?.takeIf { distance(it, m.waypoints[0].position) < 5000 }); if (Model.terrain?.covers(need) != true) Model.fetchTerrain(need) { } }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(m.name, style = MaterialTheme.typography.titleLarge)
            if (parts.size > 1) { Text("This needs ${parts.size} batteries. Choose a flight:"); FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { parts.indices.forEach { i -> FilterChip(part == i, { part = i }, { Text("Flight ${i + 1}") }) } } }
            val est = Estimator.estimate(chosen, from)
            Text("About ${Fmt.time(est.seconds)} minutes and ${Fmt.far(est.metres)}, up to ${Fmt.height(chosen.waypoints.maxOf { it.height })} high.")
            Text(if (m.finish == FinishAction.RETURN_HOME) "It returns home when finished, at ${Fmt.height(s.limits.returnHeight)} or higher." else "It hovers when finished.")
            if (saved != null) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(carryOn, { carryOn = it }); Text("Carry on from where it stopped") }
            check.errors.forEach { Text("✕ $it", color = MaterialTheme.colorScheme.error) }
            if (Model.terrainBusy) Text("Checking ground heights…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            check.warnings.forEach { Text("! $it", color = MaterialTheme.colorScheme.secondary) }
            AirNotes(route, top)
            if (barred) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allowed, { allowed = it }); Text("I have permission to fly here") }
            Text("Keep the drone in sight and your hands on the controller. Press Fn, move a stick or tap STOP to take over.")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) }
            Button({ error = s.startMission(chosen, if (carryOn) saved else null, Model.terrain); if (error == null) close() }, Modifier.fillMaxWidth(), enabled = check.ok && t.connected && (!barred || allowed)) { Text(if (t.flying) "Start mission" else "Take off and start") }
        }
    }
}

/** A button that acts the moment it is touched. Ordinary ones wait for the finger to lift and lose the press if it slides, which is not good enough for stopping a drone. */
@Composable internal fun InstantButton(n: String, c: Color, m: Modifier = Modifier, act: () -> Unit) {
    val now by rememberUpdatedState(act)
    Box(m.clip(CircleShape).background(c).pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume(); now() } }
        .semantics(mergeDescendants = true) { role = Role.Button; onClick { now(); true } }.padding(horizontal = 24.dp), contentAlignment = Alignment.Center) { Text(n, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black) }
}
