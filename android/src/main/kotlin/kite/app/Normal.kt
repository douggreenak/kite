package kite.app

import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kite.core.*
import kotlin.math.*

private val Shade = Color(0x99101820)
private val Red = Color(0xFFE5383B)

/** The first screen: fly normally, or map. */
@Composable
fun HomeScreen(go: (Place) -> Unit) {
    Model.frame
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Kite", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text(Loader.problem ?: if (Model.simulated) "Using the simulated drone" else Drone.status, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (Drone.needsKey && !Model.simulated) KeyCard()
        BoxWithConstraints {
            val big: @Composable (Modifier, String, String, Color, Place) -> Unit = { m, name, note, c, p ->
                Card({ go(p) }, m, colors = CardDefaults.cardColors(c, Color.White)) { Column(Modifier.padding(22.dp).heightIn(min = 90.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(name, fontSize = 24.sp, fontWeight = FontWeight.Bold); Text(note) } } }
            val fly = "Camera, QuickShots, panoramas and every flight control"; val map = "Draw an area or a route and the drone flies it"
            if (maxWidth > 560.dp) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { big(Modifier.weight(1f), "Normal flying", fly, Color(0xFF0E5A8A), Place.NORMAL); big(Modifier.weight(1f), "Mapping and missions", map, Color(0xFF2C5B3B), Place.MAPPING) }
            else Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { big(Modifier.fillMaxWidth(), "Normal flying", fly, Color(0xFF0E5A8A), Place.NORMAL); big(Modifier.fillMaxWidth(), "Mapping and missions", map, Color(0xFF2C5B3B), Place.MAPPING) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton({ go(Place.ALBUM) }) { Text("Album") }; FilledTonalButton({ go(Place.FIND) }) { Text("Find my drone") }
            FilledTonalButton({ go(Place.FLIGHTS) }) { Text("Flight records") }; FilledTonalButton({ go(Place.GUIDE) }) { Text("How to fly") }; FilledTonalButton({ go(Place.SETTINGS) }) { Text("App settings") }
        }
        Text("New drone, or a firmware update waiting? Use DJI Fly or DJI Assistant 2 for that once. DJI does not let other apps do it.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

/** Where the pilot adds their own DJI key, so the downloaded app can fly a real drone. */
@Composable
internal fun KeyCard() {
    val c = androidx.compose.ui.platform.LocalContext.current; var text by remember { mutableStateOf("") }; var wrong by remember { mutableStateOf<String?>(null) }
    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Add your DJI key", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("DJI gives these out free. You only do this once.")
        Text("1. Sign in at developer.dji.com and create an app.\n2. Choose Mobile SDK, then Android.\n3. For the package name, enter ${c.packageName}\n4. Open the email from DJI to activate it, then copy the App Key here.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton({ try { c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://developer.dji.com/user/apps"))) } catch (e: Exception) { wrong = "This phone has no web browser." } }) { Text("Open DJI's site") }
            FilledTonalButton({ c.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Package name", c.packageName)) }) { Text("Copy package name") }
        }
        OutlinedTextField(text, { text = it; wrong = null }, Modifier.fillMaxWidth(), label = { Text("App Key") }, singleLine = true, isError = wrong != null)
        wrong?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ wrong = Drone.useKey(c, text) }, enabled = text.isNotBlank()) { Text("Save key") }
            if (Drone.hasKey) TextButton({ Drone.start(c) }) { Text("Try the saved key again") }
            TextButton({ Model.use(true) }) { Text("Use the simulator for now") }
        }
    } }
}

/** What decides which buttons are there. It changes rarely, unlike the flight numbers. */
private data class Now(val connected: Boolean, val motors: Boolean, val confirm: Boolean, val home: Boolean, val automated: Boolean, val busy: Boolean, val recording: Boolean, val shooting: Boolean, val filming: Boolean, val capture: Capture, val gimbalUp: Boolean)

/** Flying by hand with the whole screen for the picture, laid out the way DJI pilots know. */
@Composable
fun NormalScreen(back: () -> Unit, album: () -> Unit) {
    val s = Model.session ?: return
    // Nothing here may read Model.frame directly, or the whole screen would be drawn again ten times a second.
    val n = live { val t = s.telemetry; Now(t.connected, t.motorsOn, t.landingNeedsConfirm, t.home != null, s.automated, s.missionActive, t.recording, t.shooting, filming(s), s.capture, s.link.options[Setting.GIMBAL_UP]?.on == true) }
    val busy = n.busy
    val activity = LocalActivity.current
    DisposableEffect(Unit) { val was = activity?.requestedOrientation; activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; onDispose { activity?.requestedOrientation = was ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
    // Give the picture the whole screen. A swipe from the edge brings the phone's own bars back for a moment.
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) {
        val bars = activity?.let { androidx.core.view.WindowCompat.getInsetsController(it.window, view) }; val kind = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        bars?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; bars?.hide(kind)
        onDispose { bars?.show(kind) }
    }
    BackHandler { back() }
    var mapBig by remember { mutableStateOf(false) }; var ask by remember { mutableStateOf<Ask?>(null) }
    var menu by rememberSaveable { mutableStateOf(false) }; var modes by remember { mutableStateOf(false) }; var picking by remember { mutableStateOf<Setting?>(null) }; var health by remember { mutableStateOf(false) }
    val swaps = live { s.swaps }; var swapped by remember { mutableIntStateOf(s.swaps) }; LaunchedEffect(swaps) { if (swaps != swapped) { swapped = swaps; mapBig = !mapBig } }
    val handle = rememberMapHandle(); val steps = live { s.path.size.let { if (it == 0) 0 else it / 5 + 1 } }
    val content = MapContent(track = remember(steps) { s.path.map { GeoPoint(it.lat, it.lon) } }, air = if (Model.air) Model.airspace?.zones ?: emptyList() else emptyList())
    val placed = live { s.telemetry.position != null }; LaunchedEffect(placed, Model.airBusy) { s.telemetry.position?.let { Model.fetchAirspace(listOf(it)) } }
    LiveCopy(n.recording); Flying()
    fun fail(what: String) = Done { e -> if (e != null) s.say("$what failed: $e") }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val corner = Modifier.align(Alignment.BottomStart).displayCutoutPadding().navigationBarsPadding().padding(start = 12.dp, bottom = 12.dp)
        val small = corner.size(150.dp, 96.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, Color.White.copy(.5f), RoundedCornerShape(10.dp))
        if (!mapBig) Picture(s, busy, n.gimbalUp)
        if (Model.glare && !mapBig) Glare()
        if (Model.bars && !mapBig) Bars(Modifier.align(Alignment.TopEnd).displayCutoutPadding().padding(top = 60.dp, end = 110.dp))
        // The map stays in one place in the tree so swapping does not reload it.
        if (mapBig || Model.corner == 0) MapBox(if (mapBig) Modifier.fillMaxSize() else small, handle, content)
        if (mapBig) { Camera(small, s.telemetry, grid = false); MapTools(s, handle, Modifier.align(Alignment.BottomEnd).displayCutoutPadding().navigationBarsPadding().padding(bottom = 72.dp, end = 100.dp)) }
        val swap = Modifier.clickable(onClickLabel = "Swap map and camera") { mapBig = !mapBig }; val named = Modifier.semantics { contentDescription = "Swap map and camera" }
        if (mapBig || Model.corner == 0) Box(small.then(swap).then(named)) else if (Model.corner == 1) DialView(corner.size(118.dp).then(swap))
        // Map, dial or nothing, as in DJI Fly.
        if (!mapBig) Text(listOf("Dial", "Hide", "Map")[Model.corner], (if (Model.corner == 2) corner else corner.padding(start = if (Model.corner == 1) 88.dp else 104.dp, bottom = if (Model.corner == 1) 88.dp else 66.dp)).clip(RoundedCornerShape(8.dp)).clickable { Model.showCorner((Model.corner + 1) % 3) }.background(Color(0xCC101820)).padding(horizontal = 9.dp, vertical = 6.dp).semantics { contentDescription = listOf("Show the dial", "Hide this", "Show the map")[Model.corner]; role = Role.Button }, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)

        // Top: status.
        Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Status(s, back, { health = true }) { menu = true }
            live { s.warning }?.let { Note(it, MaterialTheme.colorScheme.error, Color.Black) }
            ReturnQuestion(s)
            live { s.message?.takeIf { Clock.now() - s.messageAt < 6000 } }?.let { Note(it, Color(0xCC0F1720), Color.White) }
        }

        if (n.connected) {
            // Left: takeoff, landing, home and stop.
            Column(Modifier.align(Alignment.CenterStart).displayCutoutPadding().padding(start = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!n.motors) Button({ val t = s.telemetry; val p = s.problemsBeforeTakeoff(); val noGps = !t.gpsGood
                    ask = if (noGps) Ask("Take off without GPS?", "The drone will not know where home is and cannot return by itself. Outdoors, wait for GPS. Indoors, keep the light on and stay low.", "Take off") { s.takeOffWithoutGps() }
                    else Ask("Take off?", (Model.airNotes(listOfNotNull(t.position), s.limits.maxHeight).map { it.text } + p + "The drone will rise about 4 feet and hover. Keep people and objects well clear.").joinToString("\n\n"), "Take off") { s.takeOff() } }) { Text("Take off") }
                else {
                    if (n.confirm) Button({ s.link.confirmLanding(fail("Landing")) }) { Text("Ground is clear, land") } else SmallButton("Land") { ask = Ask("Land here?", "The drone will come straight down.", "Land") { s.land() } }
                    if (n.home) SmallButton("Home") { ask = Ask("Return home?", "The drone will climb to ${Fmt.height(s.limits.returnHeight)} if it is lower, fly straight back and land. It cannot avoid obstacles.", "Return home") { s.goHome() } }
                    // The simulator has no sticks, and QuickShots need some height.
                    if (Model.simulated && !n.automated) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { SmallButton("Up") { Model.climb(5.0) }; SmallButton("Down") { Model.climb(-5.0) } }
                    if (n.automated) InstantButton("STOP", Red, Modifier.height(52.dp)) { s.stopNow() }
                }
            }
            Numbers(s, Modifier.align(Alignment.BottomStart).displayCutoutPadding().navigationBarsPadding().padding(start = if (mapBig || Model.corner == 0) 174.dp else if (Model.corner == 1) 142.dp else 70.dp, bottom = 12.dp))
            // Right: camera.
            Column(Modifier.align(Alignment.CenterEnd).displayCutoutPadding().padding(top = 48.dp, end = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!n.recording && !n.shooting) SmallButton(n.capture.title, !busy) { modes = true }
                val filming = n.capture == Capture.VIDEO || n.recording; val going = n.recording || n.shooting; val own = n.capture == Capture.QUICKSHOT || n.capture == Capture.PANORAMA
                val name = if (going) "Stop" else if (filming) "Record video" else if (own) "Set up" else "Take photo"
                val wait = live { s.countdown }
                Box(Modifier.size(66.dp).clip(CircleShape).background(Color.White.copy(if (busy) .4f else 1f)).clickable(enabled = !busy, onClickLabel = name) { if (!going && own) modes = true else s.shutter() }.semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
                    if (wait > 0) Text("$wait", color = Color.Black, fontSize = 28.sp, fontWeight = FontWeight.Black)
                    else Box(Modifier.size(if (going) 26.dp else 52.dp).background(if (filming || going) Red else Color(0xFFD7DEE4), if (going) RoundedCornerShape(5.dp) else CircleShape))
                }
                live { val t = s.telemetry; val x = s.shot?.takeIf { it.running }; if (t.recording) Fmt.time(t.recordSeconds.toDouble()) else if (x != null && x.total > 0) "${x.photos} of ${x.total}" else null }
                    ?.let { Text(it, Modifier.background(Shade, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp), color = Color.White, fontWeight = FontWeight.Bold) }
                SmallButton("Album", !n.motors && !busy, album)
                if (Model.simulated) InstantButton("Fn", Shade, Modifier.height(40.dp)) { Model.pressFn() }
            }
            Exposure(s, n.filming, busy, n.recording, Modifier.align(Alignment.BottomEnd).displayCutoutPadding().navigationBarsPadding().padding(end = 100.dp, bottom = 12.dp)) { picking = it }
        }
    }

    if (modes) ModePanel(s) { modes = false }
    if (menu) FlightMenu(s) { menu = false }
    if (health) HealthPanel(s) { health = false }
    picking?.let { k -> val v = live { s.link.options[k] }; if (v != null) AlertDialog({ picking = null }, {}, title = { Text(k.title) }, text = { Choices(v) { s.change(k, it); picking = null } }) }
    ask?.let { a -> AskBox(a) { ask = null } }
}

/** The camera picture, with everything that can be done by touching it. */
@Composable private fun BoxScope.Picture(s: KiteSession, busy: Boolean, gimbalUp: Boolean) {
    var spot by remember { mutableStateOf<Offset?>(null) }
    Camera(Modifier.fillMaxSize(), s.telemetry, grid = false)
    Box(Modifier.fillMaxSize()
        .pointerInput(busy) { if (!busy) { fun set(p: Offset, lock: Boolean) { spot = p; s.meter(p.x.toDouble() / size.width, p.y.toDouble() / size.height, lock) }; detectTapGestures(onTap = { set(it, false) }, onLongPress = { set(it, true) }) } }
        // Drag up or down to tilt the camera.
        .pointerInput(busy, gimbalUp) { if (!busy) { var want = 0.0; var sent = 0L; detectVerticalDragGestures(onDragStart = { want = s.telemetry.gimbalPitch }) { c, dy -> c.consume(); want = (want - dy / size.height * 70).coerceIn(-90.0, if (gimbalUp) 20.0 else 0.0)
            if (Clock.now() - sent > 100) { sent = Clock.now(); s.link.setGimbal(want, .2) } } } }
        .semantics { contentDescription = "Camera picture. Tap to set brightness, hold to lock it, drag to tilt." }) {
        if (Model.grid) Canvas(Modifier.fillMaxSize()) { val c = Color.White.copy(.35f); for (i in 1..2) { drawLine(c, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height)); drawLine(c, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3)) } }
        if (Model.centre) Canvas(Modifier.fillMaxSize()) { val r = 12.dp.toPx(); drawLine(Color.White, center - Offset(r, 0f), center + Offset(r, 0f), 2f); drawLine(Color.White, center - Offset(0f, r), center + Offset(0f, r), 2f) }
        spot?.let { p -> Canvas(Modifier.fillMaxSize()) { val r = 26.dp.toPx(); drawRect(Color(0xFFFFC857), p - Offset(r, r), androidx.compose.ui.geometry.Size(2 * r, 2 * r), style = androidx.compose.ui.graphics.drawscope.Stroke(3f)) }
            LaunchedEffect(p) { kotlinx.coroutines.delay(2500); spot = null } }
    }
    live { s.link.options[Setting.ZOOM]?.takeIf { it.choices.isNotEmpty() }?.title }?.let { z -> TextButton({ s.zoom() }, Modifier.align(Alignment.CenterEnd).displayCutoutPadding().padding(end = 96.dp).background(Shade, CircleShape).semantics { contentDescription = "Zoom, now $z" }, enabled = !busy) { Text(z, color = Color.White, fontWeight = FontWeight.Bold) } }
}

/** The bar along the top. Tapping it opens the details. */
@Composable private fun Status(s: KiteSession, back: () -> Unit, more: () -> Unit, menu: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Shade).statusBarsPadding().displayCutoutPadding().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
        Row(Modifier.weight(1f).heightIn(min = 44.dp).clickable(onClickLabel = "Drone status", onClick = more).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!live { s.telemetry.connected }) Text(if (Model.simulated) "Starting simulator…" else Drone.status, Modifier.weight(1f), color = Color.White)
            else {
                if (Model.simulated) Text("SIMULATOR", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                Text(live { if (s.launching) "Starting" else s.shot?.takeIf { it.running }?.plan?.title ?: s.telemetry.mode }, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, maxLines = 1)
                Drone.streaming?.let { Text(it.uppercase(), color = Red, fontWeight = FontWeight.Black) }
                Read("Battery") { "${it.battery}%" to (it.battery <= 25) }; if (live { s.telemetry.flightLeft > 0 }) Read("Time left") { Fmt.time(it.flightLeft.toDouble()) to (it.flightLeft < 180) }
                Read("Signal") { val v = if (it.uplink > 0) min(it.signal, it.uplink) else it.signal; "$v%" to (v < 40) }; Read("GPS") { "${it.satellites}" to !it.gpsGood }
            }
        }
        IconButton(menu) { Icon(Icons.Default.MoreVert, "Flight settings", tint = Color.White) }
    }
}
@Composable private fun Read(n: String, f: (Telemetry) -> Pair<String, Boolean>) { val (v, bad) = live { Model.session?.telemetry?.let(f) ?: ("" to false) }
    Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) { Text(n, color = Color(0xFFB5C4D0), fontSize = 10.sp, lineHeight = 12.sp); Text(v, color = if (bad) MaterialTheme.colorScheme.error else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) } }

/** The drone has worked out that its battery is only just enough to get home, and goes by itself unless told not to. */
@Composable private fun ReturnQuestion(s: KiteSession) { val left = live { s.telemetry.returnCountdown }
    if (left > 0) Row(Modifier.background(Color(0xF00F1720), RoundedCornerShape(12.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("The battery is only just enough to get home.\nReturning in $left s", color = Color.White, fontWeight = FontWeight.Bold); Button({ s.answerReturn(true) }) { Text("Return now") }; OutlinedButton({ s.answerReturn(false) }) { Text("Stay here", color = Color.White) } } }

/** Beside the map: where the drone is and how fast it goes. */
@Composable private fun Numbers(s: KiteSession, m: Modifier) = Column(m.background(Shade, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 5.dp)) {
    val (h, d) = live { val t = s.telemetry; Fmt.height(t.height) to t.distanceHome?.let(Fmt::far) }
    Text("H $h   D ${d ?: "–"}", Modifier.semantics { contentDescription = "Height $h, distance ${d ?: "unknown"}" }, color = Color.White, fontWeight = FontWeight.Bold)
    Text(live { val t = s.telemetry; "${Fmt.speed(t.groundSpeed)}   ↕ ${Fmt.speed(abs(t.up))}   camera ${t.gimbalPitch.roundToInt()}°" }, color = Color(0xFFD5DEE5), fontSize = 12.sp)
}

/** Bottom right: brightness, quality and what is left on the card. */
@Composable private fun Exposure(s: KiteSession, filming: Boolean, busy: Boolean, recording: Boolean, m: Modifier, pick: (Setting) -> Unit) {
    var pro by rememberSaveable { mutableStateOf(false) }; val o = live { s.link.options }
    Row(m.background(Shade, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val size = if (filming) Setting.VIDEO_SIZE else Setting.PHOTO_FORMAT; val manual = o[Setting.EXPOSURE_MODE]?.value == "MANUAL"
        val shown = if (pro) listOf(Setting.EXPOSURE_MODE, Setting.WHITE_BALANCE) + (if (manual) listOf(Setting.ISO, Setting.SHUTTER) else listOf(Setting.EXPOSURE_VALUE)) + size else listOf(Setting.EXPOSURE_VALUE, size)
        if (!manual) { val on = live { s.exposureLocked }; TextButton({ s.lockExposure(!on) }, Modifier.semantics { contentDescription = if (on) "Unlock brightness" else "Lock brightness" }, enabled = !busy, contentPadding = PaddingValues(horizontal = 6.dp)) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("AE", fontSize = 10.sp, color = Color(0xFFB5C4D0)); Text(if (on) "Locked" else "Lock", color = if (on) MaterialTheme.colorScheme.secondary else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) } } }
        // EV can be changed while filming. The rest cannot.
        shown.forEach { k -> o[k]?.let { v -> TextButton({ pick(k) }, enabled = !busy && (!recording || k == Setting.EXPOSURE_VALUE), contentPadding = PaddingValues(horizontal = 8.dp)) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(SHORT[k] ?: k.title, fontSize = 10.sp, color = Color(0xFFB5C4D0)); Text(v.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) } } } }
        val (left, ready) = live { val t = s.telemetry; (if (!t.cardReady) "No card" else if (!filming) "${t.photosLeft} left" else if (t.videoLeft > 0) "${Fmt.time(t.videoLeft.toDouble())} left" else "") to t.cardReady }
        if (left.isNotEmpty()) Text(left, Modifier.padding(horizontal = 6.dp), color = if (ready) Color.White else MaterialTheme.colorScheme.error, fontSize = 12.sp)
        TextButton({ pro = !pro }) { Text(if (pro) "PRO" else "AUTO", fontWeight = FontWeight.Black) }
    }
}

/** What can be done with the map while it is large. */
@Composable private fun MapTools(s: KiteSession, handle: MapHandle, m: Modifier) = Row(m, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    SmallButton("Drone") { s.telemetry.position?.let { handle.center(it) } }
    if (live { Here.place != null }) SmallButton("Me") { Here.place?.let { handle.center(it) } }
    SmallButton(if (Model.satellite) "Street map" else "Satellite") { Model.satellite = !Model.satellite }
    if (live { s.hasPath }) SmallButton("Clear line") { s.clearPath() }
}

/** Everything about the drone's health in one place. */
@OptIn(ExperimentalMaterial3Api::class) @Composable private fun HealthPanel(s: KiteSession, close: () -> Unit) = ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true)) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Drone status", style = MaterialTheme.typography.titleLarge)
        live { s.checks() }.forEach { c -> Row(Modifier.semantics(mergeDescendants = true) {}) { Text(c.name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text((if (c.bad) "! " else "") + c.value, Modifier.weight(1.4f), color = if (c.bad) MaterialTheme.colorScheme.error else Color.Unspecified, fontWeight = FontWeight.Bold, textAlign = TextAlign.End) } }
    }
}

private fun filming(s: KiteSession) = s.capture == Capture.VIDEO || s.capture == Capture.QUICKSHOT || s.telemetry.recording
private val SHORT = mapOf(Setting.EXPOSURE_VALUE to "EV", Setting.WHITE_BALANCE to "WB", Setting.VIDEO_SIZE to "Quality", Setting.PHOTO_FORMAT to "Format")

@Composable private fun SmallButton(n: String, on: Boolean = true, go: () -> Unit) = Button(go, enabled = on, contentPadding = PaddingValues(horizontal = 14.dp), colors = ButtonDefaults.buttonColors(Shade, Color.White, Shade.copy(.3f), Color.White.copy(.4f))) { Text(n) }

@Composable private fun Choices(v: SettingState, pick: (String) -> Unit) = FlowRow(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { v.choices.forEach { c -> FilterChip(c.id == v.value, { pick(c.id) }, { Text(c.title) }) } }

/** Chooses what the shutter does, and sets up QuickShots and panoramas. */
@OptIn(ExperimentalMaterial3Api::class) @Composable
private fun ModePanel(s: KiteSession, close: () -> Unit) {
    Model.frame
    var quick by rememberSaveable { mutableStateOf(QuickShot.DRONIE) }; var size by rememberSaveable { mutableDoubleStateOf(40.0) }; var pano by rememberSaveable { mutableStateOf(Panorama.WIDE) }; var error by remember { mutableStateOf<String?>(null) }
    val isQuick = s.capture == Capture.QUICKSHOT; val own = isQuick || s.capture == Capture.PANORAMA
    val plan = if (isQuick) ShotPlan.quick(quick, size, s.telemetry, s.limits, Fmt::height) else ShotPlan.panorama(pano, s.telemetry)
    val no = if (!s.telemetry.flying) "Take off first." else plan.problem
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true)) {
        Column(Modifier.padding(horizontal = 20.dp).weight(1f, false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Capture.entries.forEach { c -> FilterChip(s.capture == c, { error = null; s.choose(c) }, { Text(c.title) }) } }
            Text(s.capture.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (s.capture) {
                Capture.PHOTO, Capture.BRACKET -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text("Timer"); listOf(0, 3, 5, 10).forEach { d -> FilterChip(s.delay == d, { s.delay = d }, { Text(if (d == 0) "Off" else "$d s") }) } }
                Capture.TIMED -> s.link.options[Setting.INTERVAL]?.let { v -> Text("A photo every"); Choices(v) { s.change(Setting.INTERVAL, it) } }
                Capture.VIDEO -> s.link.options[Setting.VIDEO_SIZE]?.let { v -> Choices(v) { s.change(Setting.VIDEO_SIZE, it) } }
                Capture.QUICKSHOT, Capture.PANORAMA -> {
                    if (isQuick) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { QuickShot.entries.forEach { q -> FilterChip(quick == q, { quick = q; error = null }, { Text(q.title) }) } }
                        if (quick != QuickShot.CIRCLE) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text("Distance"); listOf(20.0, 40.0, 60.0, 80.0).forEach { d -> FilterChip(size == d, { size = d }, { Text(Fmt.height(d)) }) } }
                        Text(quick.note + ".")
                    } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Panorama.entries.forEach { p -> FilterChip(pano == p, { pano = p; error = null }, { Text(p.title) }) } }
                    if (no == null) plan.subject?.takeIf { isQuick && quick != QuickShot.ROCKET }?.let { p -> Text("Your subject is the spot in the middle of the picture, ${Fmt.far(distance(p, s.telemetry.position ?: p))} away.") }
                    if (!isQuick) Text("After you land, open Album to join the photos into one picture.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Press Fn, move a stick or tap STOP to stop at once.")
                }
            }
        }
        // Outside the scrolling part, so the warning and the button are always in view on a sideways phone.
        if (own) Text(error ?: no ?: "${plan.space} The drone cannot see obstacles.", Modifier.padding(horizontal = 20.dp).padding(top = 8.dp), color = if (error != null) MaterialTheme.colorScheme.error else if (no != null) MaterialTheme.colorScheme.secondary else Color.Unspecified, fontWeight = FontWeight.Bold)
        if (own) Button({ error = s.startShot(plan); if (error == null) close() }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), enabled = no == null && !s.missionActive) { Text("Start ${plan.title.lowercase()}") }
    }
}

/** Every setting, in the same groups as DJI Fly. */
@OptIn(ExperimentalMaterial3Api::class) @Composable
private fun FlightMenu(s: KiteSession, close: () -> Unit) {
    LaunchedEffect(Unit) { s.link.readOptions() }
    var page by rememberSaveable { mutableStateOf(Page.SAFETY) }; var ask by remember { mutableStateOf<Ask?>(null) }; var live by remember { mutableStateOf(false) }
    // Redrawn only when a setting or one of these changes, so that scrolling stays smooth.
    val o = live { s.link.options }; val busy = live { s.missionActive }; val gps = live { s.telemetry.gpsGood }; val connected = live { s.telemetry.connected }; val motors = live { s.telemetry.motorsOn }; val recording = live { s.telemetry.recording }; val at = live { s.telemetry.position?.let { p -> GeoPoint((p.lat * 2000).roundToInt() / 2000.0, (p.lon * 2000).roundToInt() / 2000.0) } }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true)) {
        PrimaryScrollableTabRow(page.ordinal, edgePadding = 8.dp, containerColor = Color.Transparent) { Page.entries.forEach { p -> Tab(page == p, { page = p }, text = { Text(p.title) }) } }
        // Every page starts at its top.
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).verticalScroll(remember(page) { ScrollState(0) }).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (page == Page.SAFETY) {
                Text("Airspace here", fontWeight = FontWeight.Bold); if (at != null) AirNotes(listOf(at), s.limits.maxHeight) else Text("Waiting for GPS."); Toggle("Show airspace on the map", Model.air) { Model.showAir(it) }
                LimitSettings(s, 500.0, 8000.0)
                FilledTonalButton({ s.link.setHomeHere { e -> s.say(if (e == null) "Home is now where the drone is." else "Setting home failed: $e") } }, enabled = gps) { Text("Set home to where the drone is") }
                FilledTonalButton({ Here.good?.let(s::setHome) }, enabled = gps && live { Here.good != null }) { Text("Set home to where I am") }
                Text("Move it if you have walked, or are on a boat. It needs a good GPS fix on this phone.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Toggle("Spoken alerts", Model.voice) { Model.speak(it) }
                val sensors = live { s.telemetry.sensorProblem }; Row { Text("Compass and motion sensors", Modifier.weight(1f)); Text(sensors.ifEmpty { "Normal" }, color = if (sensors.isEmpty()) Color.Unspecified else MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) }
            }
            if (page == Page.CAMERA) { Toggle("Grid lines", Model.grid) { Model.showGrid(it) }; Toggle("Centre mark", Model.centre) { Model.showCentre(it) }; Toggle("Histogram", Model.bars) { Model.showBars(it) }; Toggle("Overexposure warning", Model.glare) { Model.showGlare(it) }; Toggle("Save the live picture while recording", Model.keepLive) { Model.keepLive(it) }
                Text("Keeps a small copy of each video on this phone, ready to share before you copy the full one from the drone.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            if (page == Page.CONTROL) { Toggle("Metric units", Model.metric) { Model.chooseMetric(it) }; FnSettings(); FilledTonalButton({ s.link.setGimbal(if (s.telemetry.gimbalPitch < -45) 0.0 else -90.0, 1.0) }) { Text("Camera down or level") } }
            Setting.entries.filter { it.page == page }.forEach { k -> o[k]?.let { v ->
                val can = !(k.onGround && motors) && !busy && !(recording && k.page == Page.CAMERA && k != Setting.EXPOSURE_VALUE)
                fun put(x: String) { if (k.needsAsking) ask = Ask(k.title + "?", k.ask!!, if (k.kind == OptionKind.ACTION) "Start" else "Change") { s.change(k, x) } else s.change(k, x) }
                when (k.kind) {
                    OptionKind.SWITCH -> Toggle(k.title, v.on, can) { put(if (it) "on" else "off") }
                    OptionKind.ACTION -> FilledTonalButton({ put("") }, enabled = can) { Text(k.title) }
                    OptionKind.CHOICE -> { var open by remember { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(k.title, Modifier.weight(1f)); Box { OutlinedButton({ open = true }, enabled = can) { Text(v.title) }; DropdownMenu(open, { open = false }) { v.choices.forEach { c -> DropdownMenuItem({ Text(c.title, fontWeight = if (c.id == v.value) FontWeight.Bold else null) }, { open = false; put(c.id) }) } } } } }
                }
                k.note?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                if (k.onGround && motors) Text("Land to change this.", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
            } }
            if (page == Page.TRANSMISSION) {
                Text(live { val t = s.telemetry; "Picture signal ${t.signal}%" + if (t.uplink > 0) ", control signal ${t.uplink}%" else "" })
                if (Drone.streaming == null) FilledTonalButton({ live = true }, enabled = connected) { Text("Live stream…") } else FilledTonalButton({ Drone.stopStream() }) { Text("Stop live stream") }
            }
            if (page == Page.ABOUT) {
                Row { Text("Kite", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(BuildConfig.VERSION_NAME) }
                live { s.link.info }.forEach { Row { Text(it.name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(it.value) } }
                Text(live { val t = s.telemetry; "Battery ${t.battery}%, ${"%.1f".format(t.volts)} V, ${t.batteryTemp.roundToInt()} °C" + if (t.cycles > 0) ", used up ${t.cycles} times" else "" })
                OutlinedButton({ ask = Ask("Reset all settings?", "Camera, limits, Fn button and screen options go back to how they came. Your photos, plans and flight records stay.", "Reset") { Model.resetSettings() } }, enabled = !motors) { Text("Reset all settings") }
                Text("Use DJI Fly to update firmware or activate a new drone. DJI does not let other apps do it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            live { s.message?.takeIf { Clock.now() - s.messageAt < 6000 } }?.let { Text(it, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold) }
        }
    }
    ask?.let { a -> AskBox(a) { ask = null } }
    if (live) { var url by remember { mutableStateOf("") }
        AlertDialog({ live = false }, { Button({ Drone.stream(url.trim()) { s.say(it) }; live = false }, enabled = url.trim().startsWith("rtmp")) { Text("Go live") } }, dismissButton = { TextButton({ live = false }) { Text("Cancel") } }, title = { Text("Live stream") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("Paste the server address with your stream key on the end, from YouTube, Facebook or another service. Anyone with it can stream as you, so Kite does not keep it."); OutlinedTextField(url, { url = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text("rtmp:// address") }) } }) }
}

@Composable internal fun Toggle(n: String, on: Boolean, can: Boolean = true, set: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) { Text(n, Modifier.weight(1f)); Switch(on, set, Modifier.semantics { contentDescription = n }, enabled = can) }

/** Where the drone was last heard from. It works with no signal and after Kite is closed. */
@Composable
fun FindScreen(back: () -> Unit) {
    Model.frame
    val s = Model.session ?: return; val t = s.telemetry; val here = LocalContext.current; val last = Model.lastSeen; val handle = rememberMapHandle()
    LaunchedEffect(last?.first) { kotlinx.coroutines.delay(500); last?.let { handle.center(it.first, 17.0) } }
    BackHandler { back() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.statusBarsPadding(), verticalAlignment = Alignment.CenterVertically) { IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }; Text("Find my drone", style = MaterialTheme.typography.titleLarge) }
        if (last == null) { Text("Kite has not seen a drone with GPS yet.", Modifier.padding(20.dp)); return }
        MapBox(Modifier.weight(1f).fillMaxWidth(), handle, MapContent(track = listOf(last.first, last.first)))
        Column(Modifier.padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Last seen ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(last.second))}", fontWeight = FontWeight.Bold)
            Text("%.6f, %.6f".format(last.first.lat, last.first.lon))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ try { here.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${last.first.lat},${last.first.lon}?q=${last.first.lat},${last.first.lon}(Drone)"))) } catch (e: Exception) { s.say("There is no maps app on this phone.") } }) { Text("Open in Maps") }
                if (t.connected && Setting.FRONT_LIGHT in s.link.options) FilledTonalButton({ s.change(Setting.FRONT_LIGHT, "on") }) { Text("Turn on its lights") }
                s.link.options[Setting.BEEP]?.takeIf { t.connected && !t.motorsOn }?.let { b -> FilledTonalButton({ s.change(Setting.BEEP, if (b.on) "off" else "on") }) { Text(if (b.on) "Stop beeping" else "Make it beep") } }
            }
        }
    }
}

/** Red stripes where the picture is too bright to hold any detail. */
@Composable
private fun Glare() {
    var h by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(Unit) { while (true) { livePicture(Model.session?.telemetry ?: Telemetry(), 240)?.let { b -> val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); h = android.graphics.Bitmap.createBitmap(glare(p, b.width), b.width, b.height, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }; kotlinx.coroutines.delay(300) } }
    h?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = if (Model.simulated) androidx.compose.ui.layout.ContentScale.Crop else androidx.compose.ui.layout.ContentScale.FillBounds) }
}

/** How bright the picture is. Bars piled up at either end mean lost detail in the shadows or the sky. */
@Composable
private fun Bars(m: Modifier) {
    var h by remember { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(Unit) { while (true) { livePicture(Model.session?.telemetry ?: Telemetry(), 96)?.let { b -> val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); h = histogram(p) }; kotlinx.coroutines.delay(400) } }
    h?.let { v -> Canvas(m.size(120.dp, 52.dp).background(Shade, RoundedCornerShape(6.dp)).padding(6.dp).semantics { contentDescription = "Histogram" }) { val w = size.width / v.size; v.forEachIndexed { i, x -> drawRect(if (i == 0 || i == v.size - 1) Color(0xFFFFC857) else Color.White, Offset(i * w, size.height * (1 - x)), androidx.compose.ui.geometry.Size(w, size.height * x)) } } }
}

/** What the camera sees now, about [width] across, or null if there is no picture. */
internal suspend fun livePicture(t: Telemetry, width: Int): android.graphics.Bitmap? = if (!Model.simulated) Drone.picture(width) else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { val p = simPicture(t, width); android.graphics.Bitmap.createBitmap(p.argb, p.width, p.height, android.graphics.Bitmap.Config.ARGB_8888) }

/** Saves a small copy of the live picture to the phone for as long as the drone is recording. */
@Composable
private fun LiveCopy(recording: Boolean) {
    val c = LocalContext.current.applicationContext
    LaunchedEffect(recording && Model.keepLive) { if (!recording || !Model.keepLive) return@LaunchedEffect
        val f = java.io.File(c.cacheDir, "LIVE_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())}.mp4"); val r = try { VideoWriter(f, 960, 540) } catch (e: Exception) { Model.session?.say("The live picture could not be saved."); return@LaunchedEffect }
        try { while (true) { livePicture(Model.session?.telemetry ?: Telemetry(), if (Model.simulated) 320 else 960)?.let { b -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { r.add(b) } }; kotlinx.coroutines.delay(60) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
        finally { kotlin.concurrent.thread { if (r.finish()) Phone.keep(c, f) else f.delete() } }
    }
}
