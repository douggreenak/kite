package kite.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kite.core.Mission

class MainActivity : ComponentActivity() {
    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { asked = true; Drone.start(this) }
    private var asked = false
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Drone.permissions().isEmpty()) Drone.start(this) else ask.launch(Drone.permissions())
        intent?.let { Drone.plugged(this, it) }
        setContent { MaterialTheme(colorScheme = Colors) { App() } }
    }
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); Drone.plugged(this, intent) }
    // Tries again after a start without internet.
    override fun onResume() { super.onResume(); if (asked) Drone.start(this) }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) Model.background() }
}

val Colors = darkColorScheme(primary = Color(0xFF5BC8FF), onPrimary = Color(0xFF00344D), secondary = Color(0xFFFFC857), background = Color(0xFF0F1720), surface = Color(0xFF16212C),
    surfaceContainer = Color(0xFF1B2834), surfaceVariant = Color(0xFF243442), surfaceContainerLow = Color(0xFF1B2834), surfaceContainerHigh = Color(0xFF213040), surfaceContainerHighest = Color(0xFF233443),
    primaryContainer = Color(0xFF0E5A8A), onPrimaryContainer = Color.White, secondaryContainer = Color(0xFF24506B), onSecondaryContainer = Color.White, outline = Color(0xFF7D919F), outlineVariant = Color(0xFF3A4D5B), onSurface = Color(0xFFE8F0F6), onBackground = Color(0xFFE8F0F6), onSurfaceVariant = Color(0xFFB5C4D0), error = Color(0xFFFF7A70))

private val tabs = listOf("Home" to Icons.Default.Home, "Fly" to Icons.Default.PlayArrow, "Plan" to Icons.Default.Edit, "Flights" to Icons.Default.Menu, "Settings" to Icons.Default.Settings)

/** HOME is the start. NORMAL is flying by hand. MAPPING has its own tabs. */
enum class Place { HOME, NORMAL, MAPPING, ALBUM, FIND, FLIGHTS, SETTINGS, GUIDE }

@Composable
fun App() {
    var place by rememberSaveable { mutableStateOf(Place.HOME) }; var from by rememberSaveable { mutableStateOf(Place.HOME) }
    val go = { p: Place -> from = place; place = p }; val home = { place = Place.HOME }
    Surface(Modifier.fillMaxSize()) { when (place) {
        Place.HOME -> HomeScreen(go)
        Place.NORMAL -> NormalScreen(home) { go(Place.ALBUM) }
        Place.MAPPING -> { androidx.activity.compose.BackHandler { home() }; MappingApp(home) }
        Place.ALBUM -> AlbumScreen { place = if (from == Place.NORMAL) from else Place.HOME }
        Place.FIND -> FindScreen(home)
        Place.FLIGHTS -> FlightsScreen(home)
        Place.SETTINGS -> SettingsScreen(home)
        Place.GUIDE -> GuideScreen(home)
    } }
}

/** Waypoints and mapping: planning, watching the mission, records and settings. */
@Composable
private fun MappingApp(home: () -> Unit) {
    // Mapping starts with a plan, unless the drone is already up.
    var tab by rememberSaveable { mutableIntStateOf(if (Model.session?.telemetry?.motorsOn == true) 1 else 2) }
    val pick = { i: Int -> if (i == 0) home() else tab = i }
    var launch by remember { mutableStateOf<Mission?>(null) }
    var editing by remember { mutableStateOf<Mission?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight
        val screen: @Composable (Modifier) -> Unit = { m -> Surface(m) { when (tab) {
            1 -> FlyScreen(wide, launch) { launch = null }
            2 -> PlanScreen(wide, editing, { editing = it }) { launch = it; tab = 1 }
            3 -> FlightsScreen()
            else -> SettingsScreen()
        } } }
        if (wide) Row {
            NavigationRail(containerColor = MaterialTheme.colorScheme.surface) { Spacer(Modifier.weight(1f)); tabs.forEachIndexed { i, (n, ic) -> NavigationRailItem(tab == i, { pick(i) }, { Icon(ic, null) }, label = { Text(n) }) }; Spacer(Modifier.weight(1f)) }
            screen(Modifier.weight(1f).fillMaxHeight())
        } else Column {
            screen(Modifier.weight(1f).fillMaxWidth())
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) { tabs.forEachIndexed { i, (n, ic) -> NavigationBarItem(tab == i, { pick(i) }, { Icon(ic, null) }, label = { Text(n) }) } }
        }
    }
}
