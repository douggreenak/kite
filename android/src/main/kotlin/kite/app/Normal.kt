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
        Text(if (Model.simulated) "Using the simulated drone" else Drone.status, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BoxWithConstraints {
            val big: @Composable (Modifier, String, String, Color, Place) -> Unit = { m, name, note, c, p ->
                Card({ go(p) }, m, colors = CardDefaults.cardColors(c, Color.White)) { Column(Modifier.padding(22.dp).heightIn(min = 90.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(name, fontSize = 24.sp, fontWeight = FontWeight.Bold); Text(note) } } }
            val fly = "Camera, QuickShots, panoramas and every flight control"; val map = "Draw an area or a route and the drone flies it"
            if (maxWidth > 560.dp) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { big(Modifier.weight(1f), "Normal flying", fly, Color(0xFF0E5A8A), Place.NORMAL); big(Modifier.weight(1f), "Mapping and missions", map, Color(0xFF2C5B3B), Place.MAPPING) }
            else Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { big(Modifier.fillMaxWidth(), "Normal flying", fly, Color(0xFF0E5A8A), Place.NORMAL); big(Modifier.fillMaxWidth(), "Mapping and missions", map, Color(0xFF2C5B3B), Place.MAPPING) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton({ go(Place.ALBUM) }) { Text("Album") }; FilledTonalButton({ go(Place.FIND) }) { Text("Find my drone") }
            FilledTonalButton({ go(Place.FLIGHTS) }) { Text("Flight records") }; FilledTonalButton({ go(Place.SETTINGS) }) { Text("App settings") }
        }
        Text("New drone, or a firmware update waiting? Use DJI Fly or DJI Assistant 2 for that once. DJI does not let other apps do it.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

/** Flying by hand with the whole screen for the picture, laid out the way DJI pilots know. */
@Composable
fun NormalScreen(back: () -> Unit, album: () -> Unit) {
    val s = Model.session ?: return
    Model.frame
    val t = s.telemetry; val o = s.link.options; val busy = s.missionActive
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
    var menu by rememberSaveable { mutableStateOf(false) }; var modes by remember { mutableStateOf(false) }; var pro by rememberSaveable { mutableStateOf(false) }; var picking by remember { mutableStateOf<Setting?>(null) }
    var spot by remember { mutableStateOf<Offset?>(null) }
    val handle = rememberMapHandle(); val home = t.home
    val content = MapContent(track = remember(s.track.size / 5, s.track.size == 0) { s.track.map { GeoPoint(it.lat, it.lon) } }, air = if (Model.air) Model.airspace?.zones ?: emptyList() else emptyList())
    LaunchedEffect(t.position == null, Model.airBusy) { t.position?.let { Model.fetchAirspace(listOf(it)) } }
    LiveCopy(t)
    fun fail(what: String) = Done { e -> if (e != null) s.say("$what failed: $e") }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val small = Modifier.align(Alignment.BottomStart).displayCutoutPadding().navigationBarsPadding().padding(start = 12.dp, bottom = 12.dp).size(150.dp, 96.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, Color.White.copy(.5f), RoundedCornerShape(10.dp))
        if (!mapBig) {
            Camera(Modifier.fillMaxSize(), t, grid = false)
            val zoom = o[Setting.ZOOM]
            Box(Modifier.fillMaxSize()
                .pointerInput(busy) { if (!busy) detectTapGestures(onTap = { p -> spot = p; s.link.meterAt(p.x.toDouble() / size.width, p.y.toDouble() / size.height, fail("Setting brightness")) }, onLongPress = { spot = null; s.link.lockExposure(false, fail("Brightness lock")) }) }
                // Drag up or down to tilt the camera.
                .pointerInput(busy) { if (!busy) { var want = 0.0; var sent = 0L; detectVerticalDragGestures(onDragStart = { want = s.telemetry.gimbalPitch }) { c, dy -> c.consume(); want = (want - dy / size.height * 70).coerceIn(-90.0, if (s.link.options[Setting.GIMBAL_UP]?.on == true) 20.0 else 0.0)
                    if (Clock.now() - sent > 100) { sent = Clock.now(); s.link.setGimbal(want, .2) } } } }
                .semantics { contentDescription = "Camera picture. Tap to set brightness, drag to tilt." }) {
                if (Model.grid) Canvas(Modifier.fillMaxSize()) { val c = Color.White.copy(.35f); for (i in 1..2) { drawLine(c, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height)); drawLine(c, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3)) } }
                if (Model.centre) Canvas(Modifier.fillMaxSize()) { val r = 12.dp.toPx(); drawLine(Color.White, center - Offset(r, 0f), center + Offset(r, 0f), 2f); drawLine(Color.White, center - Offset(0f, r), center + Offset(0f, r), 2f) }
                spot?.let { p -> Canvas(Modifier.fillMaxSize()) { val r = 26.dp.toPx(); drawRect(Color(0xFFFFC857), p - Offset(r, r), androidx.compose.ui.geometry.Size(2 * r, 2 * r), style = androidx.compose.ui.graphics.drawscope.Stroke(3f)) }
                    LaunchedEffect(p) { kotlinx.coroutines.delay(2500); spot = null } }
            }
            if (zoom != null && zoom.choices.isNotEmpty()) TextButton({ val i = zoom.choices.indexOfFirst { it.id == zoom.value }; s.change(Setting.ZOOM, zoom.choices[(i + 1) % zoom.choices.size].id) }, Modifier.align(Alignment.CenterEnd).displayCutoutPadding().padding(end = 96.dp).background(Shade, CircleShape), enabled = !busy) { Text(zoom.title, color = Color.White, fontWeight = FontWeight.Bold) }
        }
        if (Model.glare && !mapBig) Glare(t)
        if (Model.bars && !mapBig) Bars(t, Modifier.align(Alignment.TopEnd).displayCutoutPadding().padding(top = 60.dp, end = 110.dp))
        MapBox(if (mapBig) Modifier.fillMaxSize() else small, handle, content)
        if (mapBig) Camera(small, t, grid = false)
        Box(small.clickable(onClickLabel = "Swap map and camera") { mapBig = !mapBig })

        // Top: status.
        Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().background(Shade).statusBarsPadding().displayCutoutPadding().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                if (!t.connected) Text(if (Model.simulated) "Starting simulator…" else Drone.status, Modifier.weight(1f), color = Color.White)
                else {
                    if (Model.simulated) Text("SIMULATOR", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                    Text(if (s.launching) "Starting" else s.shot?.takeIf { it.running }?.plan?.title ?: t.mode, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, maxLines = 1)
                    Drone.streaming?.let { Text(it.uppercase(), color = Red, fontWeight = FontWeight.Black) }
                    Read("Battery", "${t.battery}%", t.battery <= 25); if (t.flightLeft > 0) Read("Time left", Fmt.time(t.flightLeft.toDouble()), t.flightLeft < 180)
                    Read("Signal", "${if (t.uplink > 0) min(t.signal, t.uplink) else t.signal}%", t.signal < 40); Read("GPS", "${t.satellites}", !t.gpsGood)
                }
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Flight settings", tint = Color.White) }
            }
            warning(s, t)?.let { Note(it, MaterialTheme.colorScheme.error, Color.Black) }
            s.message?.takeIf { Clock.now() - s.messageAt < 6000 }?.let { Note(it, Color(0xCC0F1720), Color.White) }
        }

        if (t.connected) {
            // Left: takeoff, landing, home and stop.
            Column(Modifier.align(Alignment.CenterStart).displayCutoutPadding().padding(start = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!t.motorsOn) Button({ val p = s.problemsBeforeTakeoff(); val noGps = !t.gpsGood
                    ask = if (noGps) Ask("Take off without GPS?", "The drone will not know where home is and cannot return by itself. Outdoors, wait for GPS. Indoors, keep the light on and stay low.", "Take off") { s.takeOffWithoutGps() }
                    else Ask("Take off?", (Model.airNotes(listOfNotNull(t.position), s.limits.maxHeight).map { it.text } + p + "The drone will rise about 4 feet and hover. Keep people and objects well clear.").joinToString("\n\n"), "Take off") { s.takeOff() } }) { Text("Take off") }
                else {
                    if (t.landingNeedsConfirm) Button({ s.link.confirmLanding(fail("Landing")) }) { Text("Ground is clear, land") } else SmallButton("Land") { ask = Ask("Land here?", "The drone will come straight down.", "Land") { s.land() } }
                    if (home != null) SmallButton("Home") { ask = Ask("Return home?", "The drone will climb to ${Fmt.height(s.limits.returnHeight)} if it is lower, fly straight back and land. It cannot avoid obstacles.", "Return home") { s.goHome() } }
                    // The simulator has no sticks, and QuickShots need some height.
                    if (Model.simulated && !s.automated) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { SmallButton("Up") { Model.climb(5.0) }; SmallButton("Down") { Model.climb(-5.0) } }
                    if (s.automated) Button({ s.stopNow() }, Modifier.height(52.dp), colors = ButtonDefaults.buttonColors(Red, Color.White)) { Text("STOP", fontSize = 18.sp, fontWeight = FontWeight.Black) }
                }
            }
            // Bottom, beside the map: where the drone is.
            Column(Modifier.align(Alignment.BottomStart).displayCutoutPadding().navigationBarsPadding().padding(start = 174.dp, bottom = 12.dp).background(Shade, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text("H ${Fmt.height(t.height)}   D ${t.distanceHome?.let(Fmt::far) ?: "–"}", Modifier.semantics { contentDescription = "Height ${Fmt.height(t.height)}, distance ${t.distanceHome?.let(Fmt::far) ?: "unknown"}" }, color = Color.White, fontWeight = FontWeight.Bold)
                Text("${Fmt.speed(t.groundSpeed)}   ↕ ${Fmt.speed(abs(t.up))}   camera ${t.gimbalPitch.roundToInt()}°", color = Color(0xFFD5DEE5), fontSize = 12.sp)
            }
            // Right: camera.
            Column(Modifier.align(Alignment.CenterEnd).displayCutoutPadding().padding(top = 48.dp, end = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!t.recording && !t.shooting) SmallButton(s.capture.title, !busy) { modes = true }
                val filming = s.capture == Capture.VIDEO || t.recording; val going = t.recording || t.shooting; val x = s.shot?.takeIf { it.running }
                val name = if (going) "Stop" else if (filming) "Record video" else if (s.capture == Capture.QUICKSHOT || s.capture == Capture.PANORAMA) "Set up" else "Take photo"
                Box(Modifier.size(66.dp).clip(CircleShape).background(Color.White.copy(if (busy) .4f else 1f)).clickable(enabled = !busy, onClickLabel = name) { if (!going && (s.capture == Capture.QUICKSHOT || s.capture == Capture.PANORAMA)) modes = true else s.shutter() }.semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
                    if (s.countdown > 0) Text("${s.countdown}", color = Color.Black, fontSize = 28.sp, fontWeight = FontWeight.Black)
                    else Box(Modifier.size(if (going) 26.dp else 52.dp).background(if (filming || going) Red else Color(0xFFD7DEE4), if (going) RoundedCornerShape(5.dp) else CircleShape))
                }
                val count = if (t.recording) Fmt.time(t.recordSeconds.toDouble()) else if (x != null && x.total > 0) "${x.photos} of ${x.total}" else null
                if (count != null) Text(count, Modifier.background(Shade, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp), color = Color.White, fontWeight = FontWeight.Bold)
                SmallButton("Album", !t.motorsOn && !busy, album)
                if (Model.simulated) SmallButton("Fn") { Model.pressFn() }
            }
            // Bottom right: exposure.
            Row(Modifier.align(Alignment.BottomEnd).displayCutoutPadding().navigationBarsPadding().padding(end = 100.dp, bottom = 12.dp).background(Shade, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val shown = if (pro) listOf(Setting.EXPOSURE_MODE, Setting.WHITE_BALANCE) + (if (o[Setting.EXPOSURE_MODE]?.value == "MANUAL") listOf(Setting.ISO, Setting.SHUTTER) else listOf(Setting.EXPOSURE_VALUE)) + (if (filming(s)) Setting.VIDEO_SIZE else Setting.PHOTO_FORMAT) else listOf(Setting.EXPOSURE_VALUE, if (filming(s)) Setting.VIDEO_SIZE else Setting.PHOTO_FORMAT)
                shown.forEach { k -> o[k]?.let { v -> TextButton({ picking = k }, enabled = !busy && !t.recording, contentPadding = PaddingValues(horizontal = 8.dp)) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(SHORT[k] ?: k.title, fontSize = 10.sp, color = Color(0xFFB5C4D0)); Text(v.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) } } } }
                if (!filming(s)) Text("${t.photosLeft} left", Modifier.padding(horizontal = 6.dp), color = if (t.cardReady) Color.White else Red, fontSize = 12.sp) else if (t.videoLeft > 0) Text("${Fmt.time(t.videoLeft.toDouble())} left", Modifier.padding(horizontal = 6.dp), color = Color.White, fontSize = 12.sp)
                TextButton({ pro = !pro }) { Text(if (pro) "PRO" else "AUTO", fontWeight = FontWeight.Black) }
            }
        }
    }

    if (modes) ModePanel(s) { modes = false }
    if (menu) FlightMenu(s) { menu = false }
    picking?.let { k -> o[k]?.let { v -> AlertDialog({ picking = null }, {}, title = { Text(k.title) }, text = { Choices(v) { s.change(k, it); picking = null } }) } }
    ask?.let { a -> AskBox(a) { ask = null } }
}

private fun filming(s: KiteSession) = s.capture == Capture.VIDEO || s.capture == Capture.QUICKSHOT || s.telemetry.recording
private val SHORT = mapOf(Setting.EXPOSURE_VALUE to "EV", Setting.WHITE_BALANCE to "WB", Setting.VIDEO_SIZE to "Quality", Setting.PHOTO_FORMAT to "Format")

internal fun warning(s: KiteSession, t: Telemetry): String? = when {
    !t.connected -> null; s.stale -> "Signal lost. These numbers are old."; t.warnings.isNotEmpty() -> t.warnings[0]; t.windWarning -> "Strong wind."
    t.battery in 1..20 -> "Battery low. Land now."
    t.flying && s.limits.maxHeight - t.height < 3 -> "At your height limit."
    t.flying && (t.distanceHome ?: 0.0) > s.limits.maxDistance - 15 -> "At your distance limit."
    else -> null
}

@Composable private fun Read(n: String, v: String, bad: Boolean = false) = Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) { Text(n, color = Color(0xFFB5C4D0), fontSize = 10.sp, lineHeight = 12.sp); Text(v, color = if (bad) MaterialTheme.colorScheme.error else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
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
    Model.frame
    LaunchedEffect(Unit) { s.link.readOptions() }
    var page by rememberSaveable { mutableStateOf(Page.SAFETY) }; var ask by remember { mutableStateOf<Ask?>(null) }; var live by remember { mutableStateOf(false) }
    val t = s.telemetry; val o = s.link.options
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true)) {
        PrimaryScrollableTabRow(page.ordinal, edgePadding = 8.dp, containerColor = Color.Transparent) { Page.entries.forEach { p -> Tab(page == p, { page = p }, text = { Text(p.title) }) } }
        // Every page starts at its top.
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).verticalScroll(remember(page) { ScrollState(0) }).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (page == Page.SAFETY) {
                Text("Airspace here", fontWeight = FontWeight.Bold); if (t.position != null) AirNotes(listOf(t.position!!), s.limits.maxHeight) else Text("Waiting for GPS."); Toggle("Show airspace on the map", Model.air) { Model.showAir(it) }
                LimitSettings(s, 500.0, 8000.0)
                FilledTonalButton({ s.link.setHomeHere { e -> s.say(if (e == null) "Home is now where the drone is." else "Setting home failed: $e") } }, enabled = t.gpsGood) { Text("Set home to where the drone is") }
            }
            if (page == Page.CAMERA) { Toggle("Grid lines", Model.grid) { Model.showGrid(it) }; Toggle("Centre mark", Model.centre) { Model.showCentre(it) }; Toggle("Histogram", Model.bars) { Model.showBars(it) }; Toggle("Overexposure warning", Model.glare) { Model.showGlare(it) }; Toggle("Save the live picture while recording", Model.keepLive) { Model.keepLive(it) }
                Text("Keeps a small copy of each video on this phone, ready to share before you copy the full one from the drone.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            if (page == Page.CONTROL) { FnSettings(); FilledTonalButton({ s.link.setGimbal(if (t.gimbalPitch < -45) 0.0 else -90.0, 1.0) }) { Text("Camera down or level") } }
            Setting.entries.filter { it.page == page }.forEach { k -> o[k]?.let { v ->
                val can = !(k.onGround && t.motorsOn) && !s.missionActive && !(t.recording && k.page == Page.CAMERA)
                fun put(x: String) { if (k.needsAsking) ask = Ask(k.title + "?", k.ask!!, if (k.kind == OptionKind.ACTION) "Start" else "Change") { s.change(k, x) } else s.change(k, x) }
                when (k.kind) {
                    OptionKind.SWITCH -> Toggle(k.title, v.on, can) { put(if (it) "on" else "off") }
                    OptionKind.ACTION -> FilledTonalButton({ put("") }, enabled = can) { Text(k.title) }
                    OptionKind.CHOICE -> { var open by remember { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(k.title, Modifier.weight(1f)); Box { OutlinedButton({ open = true }, enabled = can) { Text(v.title) }; DropdownMenu(open, { open = false }) { v.choices.forEach { c -> DropdownMenuItem({ Text(c.title, fontWeight = if (c.id == v.value) FontWeight.Bold else null) }, { open = false; put(c.id) }) } } } } }
                }
                k.note?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                if (k.onGround && t.motorsOn) Text("Land to change this.", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
            } }
            if (page == Page.TRANSMISSION) {
                Text("Picture signal ${t.signal}%" + if (t.uplink > 0) ", control signal ${t.uplink}%" else "")
                if (Drone.streaming == null) FilledTonalButton({ live = true }, enabled = t.connected) { Text("Live stream…") } else FilledTonalButton({ Drone.stopStream() }) { Text("Stop live stream") }
            }
            if (page == Page.ABOUT) {
                s.link.info.forEach { Row { Text(it.name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(it.value) } }
                Text("Battery ${t.battery}%, ${"%.1f".format(t.volts)} V, ${t.batteryTemp.roundToInt()} °C")
                Text("Use DJI Fly to update firmware or activate a new drone. DJI does not let other apps do it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            s.message?.takeIf { Clock.now() - s.messageAt < 6000 }?.let { Text(it, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold) }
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
            }
        }
    }
}

/** Red stripes where the picture is too bright to hold any detail. */
@Composable
private fun Glare(t: Telemetry) {
    var h by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(Unit) { while (true) { livePicture(Model.session?.telemetry ?: t, 240)?.let { b -> val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); h = android.graphics.Bitmap.createBitmap(glare(p, b.width), b.width, b.height, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }; kotlinx.coroutines.delay(300) } }
    h?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = if (Model.simulated) androidx.compose.ui.layout.ContentScale.Crop else androidx.compose.ui.layout.ContentScale.FillBounds) }
}

/** How bright the picture is. Bars piled up at either end mean lost detail in the shadows or the sky. */
@Composable
private fun Bars(t: Telemetry, m: Modifier) {
    var h by remember { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(Unit) { while (true) { livePicture(Model.session?.telemetry ?: t, 96)?.let { b -> val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); h = histogram(p) }; kotlinx.coroutines.delay(400) } }
    h?.let { v -> Canvas(m.size(120.dp, 52.dp).background(Shade, RoundedCornerShape(6.dp)).padding(6.dp).semantics { contentDescription = "Histogram" }) { val w = size.width / v.size; v.forEachIndexed { i, x -> drawRect(if (i == 0 || i == v.size - 1) Color(0xFFFFC857) else Color.White, Offset(i * w, size.height * (1 - x)), androidx.compose.ui.geometry.Size(w, size.height * x)) } } }
}

/** What the camera sees now, about [width] across, or null if there is no picture. */
internal suspend fun livePicture(t: Telemetry, width: Int): android.graphics.Bitmap? = if (!Model.simulated) Drone.picture(width) else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { val p = simPicture(t, width); android.graphics.Bitmap.createBitmap(p.argb, p.width, p.height, android.graphics.Bitmap.Config.ARGB_8888) }

/** Saves a small copy of the live picture to the phone for as long as the drone is recording. */
@Composable
private fun LiveCopy(t: Telemetry) {
    val c = LocalContext.current.applicationContext
    LaunchedEffect(t.recording && Model.keepLive) { if (!t.recording || !Model.keepLive) return@LaunchedEffect
        val f = java.io.File(c.cacheDir, "LIVE_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())}.mp4"); val r = try { VideoWriter(f, 960, 540) } catch (e: Exception) { Model.session?.say("The live picture could not be saved."); return@LaunchedEffect }
        try { while (true) { livePicture(Model.session?.telemetry ?: t, if (Model.simulated) 320 else 960)?.let { b -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { r.add(b) } }; kotlinx.coroutines.delay(60) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
        finally { kotlin.concurrent.thread { if (r.finish()) Phone.keep(c, f) else f.delete() } }
    }
}
