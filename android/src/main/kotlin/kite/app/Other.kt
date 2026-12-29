package kite.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kite.core.*
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
fun FlightsScreen(back: (() -> Unit)? = null) {
    if (back != null) BackHandler { back() }
    var open by remember { mutableStateOf<Pair<File, FlightLog>?>(null) }
    var remove by remember { mutableStateOf<File?>(null) }
    val context = LocalContext.current
    open?.let { (f, l) ->
        val handle = rememberMapHandle(); val track = remember(l) { l.samples.map { GeoPoint(it.lat, it.lon) } }
        LaunchedEffect(l) { kotlinx.coroutines.delay(400); track.firstOrNull()?.let { handle.center(it, 16.0) } }
        Column(Modifier.fillMaxSize()) {
            var i by remember(l) { mutableIntStateOf(0) }; val x = l.samples.getOrNull(i); val content = remember(track) { MapContent(track = track) }
            MapBox(Modifier.weight(1f).fillMaxWidth(), handle, content.copy(then = x))
            if (x != null && l.samples.size > 1) Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp)) {
                Text("${Fmt.time((x.time - l.samples[0].time) / 1000.0)}   ${Fmt.height(x.height)} high   ${Fmt.speed(x.speed)}   battery ${x.battery}%   ${x.satellites} satellites")
                Slider(i.toFloat(), { i = it.toInt().coerceIn(l.samples.indices) }, Modifier.semantics { contentDescription = "Moment of the flight" }, valueRange = 0f..(l.samples.size - 1).toFloat())
            }
            Column(Modifier.padding(16.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(DateFormat.getDateTimeInstance().format(Date(l.start)) + if (l.simulated) " (simulator)" else "", fontWeight = FontWeight.Bold)
                Text("${Fmt.time(l.seconds.toDouble())} minutes, ${Fmt.far(l.metres)}, top height ${Fmt.height(l.topHeight)}, ${l.photos.size} photos")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ open = null }) { Text("Back") }
                    TextButton({ Model.share(context, "${l.id}.csv", l.toCsv(), "text/csv") }) { Text("Share CSV") }
                    TextButton({ Model.share(context, "${l.id}.gpx", l.toGpx(), "application/gpx+xml") }) { Text("Share GPX") }
                    TextButton({ remove = f }) { Text("Delete") }
                }
                l.events.forEach { Text("• $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    } ?: Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (back != null) TextButton(back) { Text("‹ Back") }
        Text(if (back != null) "Flight records" else "Flights", style = MaterialTheme.typography.headlineMedium)
        if (Model.logs.isNotEmpty()) Text(Model.totals, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (Model.logs.isEmpty()) Text("Each flight is saved here after landing. Nothing is uploaded.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Model.logs.forEach { f -> Card(Modifier.fillMaxWidth().clickable { FlightLog.fromJson(f.readText())?.let { open = f to it } }) {
            Column(Modifier.padding(16.dp)) { Text(f.name.filter(Char::isDigit).toLongOrNull()?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: f.name, fontWeight = FontWeight.Bold); Model.about[f.name]?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) } } } }
    }
    remove?.let { f -> AlertDialog({ remove = null }, { Button({ Model.deleteLog(f); remove = null; open = null }) { Text("Delete") } }, dismissButton = { TextButton({ remove = null }) { Text("Cancel") } }, title = { Text("Delete this flight?") }, text = { Text("This cannot be undone.") }) }
}

@Composable
fun SettingsScreen(back: (() -> Unit)? = null) {
    if (back != null) BackHandler { back() }
    val s = Model.session ?: return
    val inAir = s.telemetry.motorsOn.also { Model.frame }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (back != null) TextButton(back) { Text("‹ Back") }
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Text("Drone", fontWeight = FontWeight.Bold); Text(Drone.status)
        if (Drone.REAL) Row(verticalAlignment = Alignment.CenterVertically) { Switch(Model.simulated, { Model.use(it) }, enabled = !inAir); Spacer(Modifier.width(10.dp)); Text("Use the simulator instead of a real drone") }
        if (Drone.REAL && !Model.simulated && !inAir) { var change by remember { mutableStateOf(false) }; if (change || Drone.needsKey) KeyCard() else TextButton({ change = true }) { Text("Change the DJI key") } }
        HorizontalDivider()
        LimitSettings(s, 500.0, 8000.0)
        HorizontalDivider()
        FnSettings()
        HorizontalDivider()
        Toggle("Metric units", Model.metric) { Model.chooseMetric(it) }; Toggle("Spoken alerts while flying", Model.voice) { Model.speak(it) }
        HorizontalDivider()
        Text("Kite ${BuildConfig.VERSION_NAME}. Not affiliated with DJI. Maps and ground height come from USGS and OpenFreeMap, which see the area you look at.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Shared by both ways of flying. */
@Composable
internal fun LimitSettings(s: KiteSession, top: Double, far: Double) {
    var l by remember(s) { mutableStateOf(s.limits) }
    fun set(n: Limits) { l = n; Model.setLimits(n) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Flight limits", fontWeight = FontWeight.Bold)
        Slide("Maximum height", l.maxHeight, 20.0..top, 5.0, Fmt::height) { set(l.copy(maxHeight = it)) }
        if (l.maxHeight > 121) Text("Most countries, including the United States, only allow 400 ft (120 m) above the ground without permission. Missions stay below that.", color = MaterialTheme.colorScheme.secondary)
        Slide("Maximum distance", l.maxDistance, 50.0..far, 50.0, Fmt::far) { set(l.copy(maxDistance = it)) }
        Slide("Return home height", l.returnHeight, 20.0..minOf(top, 300.0), 5.0, Fmt::height) { set(l.copy(returnHeight = it)) }
        Text("Set this higher than every tree and building nearby. The Mini 2 cannot see obstacles.", color = MaterialTheme.colorScheme.secondary)
        Slide("Missions turn back at", l.missionReserve.toDouble(), 20.0..60.0, 5.0, { "${it.roundToInt()}% battery" }) { set(l.copy(missionReserve = it.roundToInt())) }
        Text("If the signal is lost")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { LinkLossAction.entries.forEach { a -> FilterChip(l.linkLoss == a, { set(l.copy(linkLoss = a)) }, { Text(when (a) { LinkLossAction.HOVER -> "Hover"; LinkLossAction.RETURN_HOME -> "Return home"; LinkLossAction.LAND -> "Land" }) }) } }
    }
}

@Composable
internal fun FnSettings() = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("Fn button on the controller", fontWeight = FontWeight.Bold)
    Text("Always stops the drone during a mission, takeoff, landing or return home. One press is enough.")
    Text("When you fly by hand, one press does this:")
    FnChoice(Model.fnAction, false) { Model.chooseFn(it) }
    Text("Two quick presses do this:")
    FnChoice(Model.fnTwice, true) { Model.chooseFnTwice(it) }
    if (Model.fnTwice != FnAction.NOTHING) Text("A single press then waits a third of a second, to see if there is a second one. Stopping never waits.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}
@Composable private fun FnChoice(now: FnAction, second: Boolean, pick: (FnAction) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FnAction.entries.sortedBy { it == FnAction.NOTHING }.forEach { a -> FilterChip(now == a, { pick(a) }, { Text(a.title) }, Modifier.semantics { if (second) contentDescription = "Two presses: ${a.title}" }) } }

/** A short course for a new pilot. */
@Composable
fun GuideScreen(back: () -> Unit) {
    BackHandler { back() }; var open by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(back) { Text("‹ Back") }; Text("How to fly", style = MaterialTheme.typography.headlineMedium)
        Guide.lessons.forEachIndexed { i, l -> Card({ open = if (open == i) -1 else i }, Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${i + 1}. ${l.title}", fontWeight = FontWeight.Bold)
            if (open == i) l.steps.forEach { Row { Text("•  "); Text(it) } } } } }
        Text("Try all of it with the simulated drone first. Choose it in App settings.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
