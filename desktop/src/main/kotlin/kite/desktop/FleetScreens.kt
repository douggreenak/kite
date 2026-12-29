package kite.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt
import kotlinx.coroutines.*

private val Good = Color(0xFF63D297); private val Warm = Color(0xFFFFC857); private val Hot = Color(0xFFFF8A80); private val Track = Color(0xFF2C3D4C)
private fun shade(v: Double) = if (v > .9) Hot else if (v > .7) Warm else Color(0xFF5BC8FF)
@Composable private fun Soft(t: String, m: Modifier = Modifier) = Text(t, m, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
private fun gb(v: Double) = if (v >= 1000) "%.1f TB".format(v / 1024) else if (v >= 10) "%.0f GB".format(v) else "%.1f GB".format(v)

/** A name, a bar and the number itself, so nothing is told by colour alone. */
@Composable private fun Gauge(n: String, v: Double?, say: String, m: Modifier = Modifier) = Column(m.semantics(mergeDescendants = true) {}) {
    Row { Soft(n, Modifier.weight(1f)); Text(say, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(7.dp).clip(CircleShape).background(Track)) { if (v != null) Box(Modifier.fillMaxWidth(v.coerceIn(0.0, 1.0).toFloat()).fillMaxHeight().background(shade(v), CircleShape)) }
}
/** One thin bar for each core. */
@Composable private fun Cores(c: List<Double>, m: Modifier) = Canvas(m.semantics { contentDescription = "${c.count { it > .5 }} of ${c.size} cores busy" }) { val w = size.width / c.size.coerceAtLeast(1); c.forEachIndexed { i, v -> val h = (size.height * v).toFloat().coerceAtLeast(2f); drawRect(Track, Offset(i * w + 1, 0f), Size((w - 2).coerceAtLeast(1f), size.height)); drawRect(shade(v), Offset(i * w + 1, size.height - h), Size((w - 2).coerceAtLeast(1f), h)) } }
/** The last few minutes, newest at the right. */
@Composable private fun Trace(v: List<Double>, c: Color, m: Modifier) = Canvas(m) { drawLine(Track, Offset(0f, size.height), Offset(size.width, size.height)); if (v.size > 1) { val p = Path(); val x0 = 90 - v.size; v.forEachIndexed { i, y -> val x = size.width * (x0 + i) / 89f; val h = size.height * (1 - y.coerceIn(0.0, 1.0)).toFloat(); if (i == 0) p.moveTo(x, h) else p.lineTo(x, h) }; drawPath(p, c, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())) } }

private fun state(m: Member) = when { !m.online -> "Offline" to Hot; m.trouble != null && m.paused -> "Stopped after errors" to Hot; m.paused -> "Paused" to Warm; m.doing != null -> "Working" to Good; else -> "Ready" to Color(0xFF9DB2C1) }

/** Everything about one computer. */
@Composable private fun Computer(m: Member, modifier: Modifier = Modifier, big: Boolean = false, buttons: @Composable RowScope.() -> Unit = {}) = Card(modifier, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer)) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
    val v = m.vitals; val past = Fleet.past[m.id] ?: emptyList(); val (what, colour) = state(m)
    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(m.machine.name, fontWeight = FontWeight.Bold, fontSize = if (big) 22.sp else 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); Soft((if (m.here) "This computer, " else "") + m.machine.os) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Box(Modifier.size(10.dp).background(colour, CircleShape)); Text(what, color = colour, fontWeight = FontWeight.Bold) } }
    if (m.online) {
        val d = m.doing
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(10.dp), Arrangement.spacedBy(6.dp)) {
            Text(if (d == null) "Waiting for work" else d.title + if (d.project.isNotEmpty()) " for ${d.project}" else "", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); if (d != null) { if (d.part > 0) LinearProgressIndicator({ d.part.toFloat() }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()); if (d.step.isNotEmpty()) Soft(d.step) }
        }
        Gauge("Processor", v.cpu, "${(v.cpu * 100).roundToInt()}%" + (v.heat?.let { ", ${it.roundToInt()} °C" } ?: "")); if (v.cores.isNotEmpty()) Cores(v.cores, Modifier.fillMaxWidth().height(if (big) 40.dp else 22.dp))
        Gauge("Memory", if (v.memoryAll > 0) v.memory / v.memoryAll else null, "${gb(v.memory)} of ${gb(v.memoryAll)}")
        if (m.machine.gpu.isNotEmpty()) Gauge("Graphics", v.gpu, v.gpu?.let { "${(it * 100).roundToInt()}%" + (v.gpuMemory?.let { g -> ", ${gb(g)} of ${gb(m.machine.gpuMemory)}" } ?: "") } ?: "Load not reported")
        Gauge("Disk", if (v.diskAll > 0) v.disk / v.diskAll else null, "${gb(v.diskAll - v.disk)} free")
        Row { Soft("Network", Modifier.weight(1f)); Text("↓ %.1f   ↑ %.1f MB/s".format(v.down, v.up), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        if (big) { Soft("Processor over the last 3 minutes"); Trace(past.map { it.cpu }, Color(0xFF5BC8FF), Modifier.fillMaxWidth().height(90.dp)) } else Row(verticalAlignment = Alignment.CenterVertically) { Soft("Last 3 minutes", Modifier.width(110.dp)); Trace(past.map { it.cpu }, Color(0xFF5BC8FF), Modifier.weight(1f).height(26.dp)) }
    }
    m.trouble?.let { Text(it, color = Hot, fontSize = 13.sp) }
    Soft("${m.machine.cpu}, ${m.machine.cores} threads" + if (m.machine.gpu.isNotEmpty()) "\n${m.machine.gpu}" else ""); Soft("${m.done} pieces done" + if (m.busy > 90) ", ${(m.busy / 60).roundToInt()} minutes of work" else "")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = buttons)
} }

@Composable private fun Total(n: String, v: String, m: Modifier) = Column(m.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(10.dp)).padding(14.dp).semantics(mergeDescendants = true) {}) { Text(v, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1); Soft(n) }
@Composable private fun Totals(o: Overview) { val on = o.members.filter { it.online }; Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
    Total("computers online", "${on.size}", Modifier.weight(1f)); Total("working now", "${on.count { it.doing != null }}", Modifier.weight(1f)); Total("processor threads", "${on.sumOf { it.machine.cores }}", Modifier.weight(1f)); Total("memory in all", gb(on.sumOf { it.machine.memory }), Modifier.weight(1f)); Total("pieces waiting", "${o.waiting}", Modifier.weight(1f)); Total("pieces done", "${o.finished}", Modifier.weight(1f)) } }

/** The main computer's view: linking, totals and every computer. */
@Composable fun FleetScreen() { Fleet.ticks.intValue; val hub = Fleet.hub; if (hub == null) FleetStart() else Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(14.dp)) {
    val o = hub.view(); var more by remember { mutableStateOf(false) }; var ask by remember { mutableStateOf(false) }; val clip = @Suppress("DEPRECATION") androidx.compose.ui.platform.LocalClipboardManager.current
    Row(verticalAlignment = Alignment.CenterVertically) { Text("Fleet", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium); Box { TextButton({ more = true }) { Text("Options") }; DropdownMenu(more, { more = false }) { DropdownMenuItem({ Text("Make a new fleet code") }, { more = false; ask = true }); DropdownMenuItem({ Text("Stop using a fleet") }, { more = false; Fleet.stopHub() }) } } }
    Card(colors = CardDefaults.cardColors(Color(0xFF1B3A4D))) { Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
        Column { Soft("Fleet code"); androidx.compose.foundation.text.selection.SelectionContainer { Text(hub.code, fontFamily = FontFamily.Monospace, fontSize = 26.sp, fontWeight = FontWeight.Bold) } }; Column { Soft("Address"); androidx.compose.foundation.text.selection.SelectionContainer { Text(hub.addresses.joinToString("  or  ").ifEmpty { "Not on a network" }, fontFamily = FontFamily.Monospace, fontSize = 16.sp) } }
        OutlinedButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(hub.code)) }) { Text("Copy code") }
        Text("To add a computer, install Splatter on it, open Fleet, choose Help another computer and enter this code.", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    Totals(o)
    val on = o.members.filter { it.online }; if (on.size > 1) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Soft("Make splats on"); var pick by remember { mutableStateOf(false) }; val now = Fleet.splatsOn; Box { OutlinedButton({ pick = true }) { Text(on.firstOrNull { it.id == now }?.machine?.name ?: "The best graphics card (${if (hub.bestForSplats() == Hub.HERE) "this computer" else hub.name(hub.bestForSplats())})") }; DropdownMenu(pick, { pick = false }) { DropdownMenuItem({ Text("The best graphics card") }, { pick = false; Fleet.splatsOn = "" }); on.forEach { m -> DropdownMenuItem({ Text("${m.machine.name}: ${m.machine.gpu.ifEmpty { "no graphics card found" }}") }, { pick = false; Fleet.splatsOn = m.id }) } } } }
    LazyVerticalGrid(GridCells.Adaptive(330.dp), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { items(o.members, { it.id }) { m -> Computer(m) {
        if (m.online) OutlinedButton({ hub.pause(m.id, !m.paused) }) { Text(if (m.paused) "Carry on" else "Pause") }; if (!m.here) TextButton({ hub.remove(m.id) }) { Text(if (m.online) "Disconnect" else "Remove") } } } }
    if (ask) AlertDialog({ ask = false }, { Button({ ask = false; Fleet.newCode() }) { Text("Make a new code") } }, dismissButton = { TextButton({ ask = false }) { Text("Cancel") } }, title = { Text("Make a new fleet code?") }, text = { Text("Every helper is disconnected until you enter the new code on it. Do this if somebody has the code who should not.") })
} }

@Composable private fun FleetStart() = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp), Arrangement.spacedBy(16.dp)) {
    Text("Fleet", style = MaterialTheme.typography.headlineMedium); Text("Use several computers on one project. They share out looking at the photos, comparing them and measuring depth, which are the slowest steps of a map or model. Splats are made on whichever has the best graphics card.", Modifier.widthIn(max = 760.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Card(Modifier.weight(1f)) { Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) { Text("This is my main computer", style = MaterialTheme.typography.titleLarge); Text("Your projects stay here. You get a code to enter on the others."); val busy = App.builds.values.any { it.running }; Button({ Fleet.startHub() }, enabled = !busy) { Text("Start a fleet") }; if (busy) Soft("Wait until the project being made is finished.") } }
        Card(Modifier.weight(1f)) { Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) { Text("Help another computer", style = MaterialTheme.typography.titleLarge); Text("This computer only does work for the main one. The usual tools are hidden until you stop.")
            var code by remember { mutableStateOf(Fleet.lastCode) }; var at by remember { mutableStateOf("") }; var found by remember { mutableStateOf<List<Pair<String, String>>?>(null) }; var again by remember { mutableIntStateOf(0) }
            LaunchedEffect(again) { found = null; val f = withContext(Dispatchers.IO) { Helper.find() }; found = f; if (at.isBlank()) at = f.firstOrNull()?.first ?: Fleet.lastAddress }
            OutlinedTextField(code, { code = it.uppercase().take(16) }, Modifier.fillMaxWidth(), label = { Text("Fleet code") }, singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 20.sp, color = Color.White))
            val f = found; if (f == null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Soft("Looking for the main computer…") } else { f.forEach { (a, n) -> FilterChip(at == a, { at = a }, { Text("$n  ($a)") }) }; if (f.isEmpty()) Soft("No main computer was found by itself. Start the fleet there first, or type its address."); TextButton({ again++ }) { Text("Look again") } }
            OutlinedTextField(at, { at = it.trim().take(100) }, Modifier.fillMaxWidth(), label = { Text("Address of the main computer") }, singleLine = true)
            val busy = App.builds.values.any { it.running }; Button({ Fleet.startHelper(code, at) }, enabled = Code.whole(code) && at.isNotBlank() && !busy) { Text("Start helping") }; if (busy) Soft("Wait until the project being made is finished.") } }
    }
    Soft("All of them need the same version of Splatter and the same network. Everything sent between them is encrypted with the fleet code.")
}

/** All that a helper shows: what it is doing, how hard it is working, and the rest of the fleet. */
@Composable fun HelperScreen(h: Helper) { Fleet.ticks.intValue; var ask by remember { mutableStateOf(false) }; Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(14.dp)) {
    val me = h.fleet.members.firstOrNull { it.here }; val mine = Member("me", Meter.machine, h.vitals, h.doing, h.done, me?.busy ?: 0.0, h.paused, true, true, h.trouble)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text("Splatter helper", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.secondary); Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { val c = if (h.linked) Good else Hot; Box(Modifier.size(12.dp).background(c, CircleShape)); Text(h.state, color = c, fontWeight = FontWeight.Bold) }; OutlinedButton({ ask = true }) { Text("Stop helping") } }
    if (h.linked) Totals(h.fleet)
    Row(Modifier.weight(1f), Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1.3f).verticalScroll(rememberScrollState())) { if (me != null) Fleet.past["me"] = Fleet.past[me.id] ?: emptyList(); Computer(mine, Modifier.fillMaxWidth(), true) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { Text("The rest of the fleet", style = MaterialTheme.typography.titleMedium); h.fleet.members.filter { !it.here }.forEach { m -> val (what, c) = state(m)
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(10.dp)).padding(12.dp), Arrangement.spacedBy(6.dp)) { Row { Text(m.machine.name, Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(what, color = c, fontWeight = FontWeight.Bold) }; if (m.online) { m.doing?.let { Soft(it.title + if (it.step.isNotEmpty()) ": ${it.step}" else "") }; Gauge("Processor", m.vitals.cpu, "${(m.vitals.cpu * 100).roundToInt()}%"); Gauge("Memory", if (m.vitals.memoryAll > 0) m.vitals.memory / m.vitals.memoryAll else null, "${gb(m.vitals.memory)} of ${gb(m.vitals.memoryAll)}") } } } }
    }
    Soft("Leave this window open. Close it, or choose Stop helping, and the main computer gives this one's work to another.")
    if (ask) AlertDialog({ ask = false }, { Button({ ask = false; Fleet.stopHelper() }) { Text("Stop helping") } }, dismissButton = { TextButton({ ask = false }) { Text("Cancel") } }, title = { Text("Stop helping?") }, text = { Text("The main computer carries on without this one, and the usual tools come back here.") })
} }
