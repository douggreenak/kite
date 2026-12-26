package kite.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kite.core.*
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
fun FlightsScreen() {
    var open by remember { mutableStateOf<Pair<File, FlightLog>?>(null) }
    var remove by remember { mutableStateOf<File?>(null) }
    val context = LocalContext.current
    open?.let { (f, l) ->
        val handle = rememberMapHandle(); val track = remember(l) { l.samples.map { GeoPoint(it.lat, it.lon) } }
        LaunchedEffect(l) { kotlinx.coroutines.delay(400); track.firstOrNull()?.let { handle.center(it, 16.0) } }
        Column(Modifier.fillMaxSize()) {
            MapBox(Modifier.weight(1f).fillMaxWidth(), handle, MapContent(track = track))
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
        Text("Flights", style = MaterialTheme.typography.headlineMedium)
        if (Model.logs.isEmpty()) Text("Each flight is saved here after landing. Nothing is uploaded.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Model.logs.forEach { f -> Card(Modifier.fillMaxWidth().clickable { FlightLog.fromJson(f.readText())?.let { open = f to it } }) {
            Text(f.name.filter(Char::isDigit).toLongOrNull()?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: f.name, Modifier.padding(16.dp)) } }
    }
    remove?.let { f -> AlertDialog({ remove = null }, { Button({ Model.deleteLog(f); remove = null; open = null }) { Text("Delete") } }, dismissButton = { TextButton({ remove = null }) { Text("Cancel") } }, title = { Text("Delete this flight?") }, text = { Text("This cannot be undone.") }) }
}

@Composable
fun SettingsScreen() {
    val s = Model.session ?: return
    var l by remember(s) { mutableStateOf(s.limits) }
    fun set(n: Limits) { l = n; Model.setLimits(n) }
    val inAir = s.telemetry.motorsOn.also { Model.frame }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Text("Drone", fontWeight = FontWeight.Bold); Text(Drone.status)
        if (Drone.REAL) Row(verticalAlignment = Alignment.CenterVertically) { Switch(Model.simulated, { Model.use(it) }, enabled = !inAir); Spacer(Modifier.width(10.dp)); Text("Use the simulator instead of a real drone") }
        HorizontalDivider()
        Text("Flight limits", fontWeight = FontWeight.Bold)
        Slide("Maximum height", l.maxHeight, 20.0..120.0, 5.0, Fmt::height) { set(l.copy(maxHeight = it)) }
        Slide("Maximum distance", l.maxDistance, 50.0..2000.0, 50.0, Fmt::far) { set(l.copy(maxDistance = it)) }
        Slide("Return home height", l.returnHeight, 20.0..120.0, 5.0, Fmt::height) { set(l.copy(returnHeight = it)) }
        Text("Set this higher than every tree and building nearby. The Mini 2 cannot see obstacles.", color = MaterialTheme.colorScheme.secondary)
        Slide("Missions turn back at", l.missionReserve.toDouble(), 20.0..60.0, 5.0, { "${it.roundToInt()}% battery" }) { set(l.copy(missionReserve = it.roundToInt())) }
        Text("If the signal is lost")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { LinkLossAction.entries.forEach { a -> FilterChip(l.linkLoss == a, { set(l.copy(linkLoss = a)) }, { Text(when (a) { LinkLossAction.HOVER -> "Hover"; LinkLossAction.RETURN_HOME -> "Return home"; LinkLossAction.LAND -> "Land" }) }) } }
        HorizontalDivider()
        Text("Fn button on the controller", fontWeight = FontWeight.Bold)
        Text("Always stops the drone during a mission, takeoff, landing or return home. One press is enough.")
        Text("When you fly by hand it does this:")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FnAction.entries.forEach { a -> FilterChip(Model.fnAction == a, { Model.chooseFn(a) }, { Text(when (a) { FnAction.CAMERA_TILT -> "Camera down or level"; FnAction.PHOTO -> "Take a photo"; FnAction.VIDEO -> "Start or stop video"; FnAction.NOTHING -> "Nothing" }) }) } }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(Model.metric, { Model.chooseMetric(it) }); Spacer(Modifier.width(10.dp)); Text("Metric units") }
        HorizontalDivider()
        Text("Kite ${BuildConfig.VERSION_NAME}. Not affiliated with DJI. Maps and ground height come from USGS and OpenFreeMap, which see the area you look at.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
