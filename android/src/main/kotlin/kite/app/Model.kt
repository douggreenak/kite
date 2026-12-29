package kite.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.core.content.FileProvider
import kite.core.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class KiteApp : Application() {
    override fun attachBaseContext(c: Context) { super.attachBaseContext(c); Loader.load(this) }
    override fun onCreate() { super.onCreate(); org.maplibre.android.MapLibre.getInstance(this); Model.init(this) }
}

/** Wall-clock time that never jumps while the app is running, so a clock update cannot upset a flight. */
object Clock {
    private val base = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    fun now() = base + SystemClock.elapsedRealtime()
}

object Model : SessionStore {
    private lateinit var app: Application
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { app.getSharedPreferences("kite", 0) }
    private val sim by lazy { SimDrone(GeoPoint(64.8378, -147.7164)) }

    /** Goes up on every tick. Reading it makes a screen redraw with fresh flight data. */
    var frame by mutableIntStateOf(0); private set
    var simulated by mutableStateOf(true); private set
    var session by mutableStateOf<KiteSession?>(null); private set
    val missions = mutableStateListOf<Mission>()
    val logs = mutableStateListOf<File>()
    var terrain by mutableStateOf<TerrainGrid?>(null)
    var terrainBusy by mutableStateOf(false); private set
    var metric by mutableStateOf(false); private set
    var satellite by mutableStateOf(true)

    fun init(a: Application) {
        app = a
        metric = prefs.getBoolean("metric", false); grid = prefs.getBoolean("grid", true); centre = prefs.getBoolean("centre", false); bars = prefs.getBoolean("bars", false); glare = prefs.getBoolean("glare", false); keepLive = prefs.getBoolean("keepLive", false); pro = prefs.getBoolean("pro", false); air = prefs.getBoolean("air", true); voice = prefs.getBoolean("voice", true); corner = prefs.getInt("corner", 0); fnTwice = FnAction.entries.getOrElse(prefs.getInt("fnTwice", 3)) { FnAction.NOTHING }
        sim.writer = ::writePicture
        lastSeen = prefs.getString("seen", null)?.split(';')?.let { x -> try { GeoPoint(x[0].toDouble(), x[1].toDouble()) to x[2].toLong() } catch (e: Exception) { null } }
        fnAction = FnAction.entries.getOrElse(prefs.getInt("fn", 0)) { FnAction.CAMERA_TILT }
        dir("missions").listFiles()?.sortedByDescending { it.lastModified() }?.forEach { f -> try { missions += Mission.fromJson(f.readText()) } catch (e: Exception) { } }
        refreshLogs()
        use(!Drone.REAL || prefs.getBoolean("simulated", false))
        main.post(object : Runnable { override fun run() { session?.tick(Clock.now()); remember(); frame++; main.postDelayed(this, 100) } })
    }

    private fun dir(n: String) = File(app.filesDir, n).apply { mkdirs() }
    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    fun use(simulator: Boolean) {
        if (session?.telemetry?.motorsOn == true) return
        session?.finishLog()
        prefs.edit().putBoolean("simulated", simulator).apply()
        val real = if (simulator) null else Drone.real(); simulated = real == null
        session = KiteSession(real ?: sim, this, simulated).also { it.applyLimits(savedLimits()); it.fnAction = fnAction; it.fnTwice = fnTwice }
    }

    var grid by mutableStateOf(true); private set
    var centre by mutableStateOf(false); private set
    var bars by mutableStateOf(false); private set
    var glare by mutableStateOf(false); private set
    fun showGlare(on: Boolean) { glare = on; prefs.edit().putBoolean("glare", on).apply() }
    /** Read important things out loud while flying. */
    var voice by mutableStateOf(true); private set
    fun speak(on: Boolean) { voice = on; prefs.edit().putBoolean("voice", on).apply() }
    /** What the corner of the flying screen shows: 0 the map, 1 the dial, 2 nothing. */
    var corner by mutableIntStateOf(0); private set
    /** Whether the camera bar shows every setting or only the everyday ones. */
    var pro by mutableStateOf(false); private set
    fun usePro(on: Boolean) { pro = on; prefs.edit().putBoolean("pro", on).apply() }
    fun showCorner(n: Int) { corner = n; prefs.edit().putInt("corner", n).apply() }
    /** Files already copied to this phone, so the album can offer only the new ones. */
    fun copied(): Set<String> = prefs.getStringSet("copied", emptySet())!!
    fun rememberCopied(f: CardFile) { prefs.edit().putStringSet("copied", copied() + copyKey(f)).apply() }
    fun copyKey(f: CardFile) = "${f.name};${f.bytes};${f.date}"
    fun resetSettings() {
        val s = session ?: return; if (s.telemetry.motorsOn) { s.say("Land before changing this."); return }
        s.resetSettings(); setLimits(s.limits); chooseFn(s.fnAction); chooseFnTwice(s.fnTwice)
        showGrid(true); showCentre(false); showBars(false); showGlare(false); keepLive(false); showAir(true); speak(true); showCorner(0)
    }
    var keepLive by mutableStateOf(false); private set
    var air by mutableStateOf(true); private set
    fun showBars(on: Boolean) { bars = on; prefs.edit().putBoolean("bars", on).apply() }
    fun keepLive(on: Boolean) { keepLive = on; prefs.edit().putBoolean("keepLive", on).apply() }
    fun showAir(on: Boolean) { air = on; prefs.edit().putBoolean("air", on).apply() }
    fun showGrid(on: Boolean) { grid = on; prefs.edit().putBoolean("grid", on).apply() }
    fun showCentre(on: Boolean) { centre = on; prefs.edit().putBoolean("centre", on).apply() }

    /** Where the drone was last heard from, and when. Saved every few seconds so it survives the phone dying. */
    var lastSeen by mutableStateOf<Pair<GeoPoint, Long>?>(null); private set
    private var savedAt = 0L
    private fun remember() {
        val t = session?.telemetry ?: return; val p = t.position ?: return; val now = Clock.now()
        if (!t.connected || !t.gpsGood || now - savedAt < 3000 || now - t.updatedAt > 2000) return
        savedAt = now; lastSeen = p to System.currentTimeMillis(); prefs.edit().putString("seen", "${p.lat};${p.lon};${System.currentTimeMillis()}").apply()
    }

    /** All flights together. Worked out in the background, because each one has to be read. */
    var totals by mutableStateOf(""); private set
    /** A line about each flight, by file name. */
    val about = mutableStateMapOf<String, String>()
    private val summaries by lazy { app.getSharedPreferences("flights", 0) }
    private fun addUp() { val l = logs.toList(); thread { val known = summaries.all; val new = summaries.edit()
        // A finished flight never changes, so each is read once and only its summary after that.
        val all = l.mapNotNull { x -> val s = (known[x.name] as? String)?.let(FlightSummary::from) ?: try { FlightLog.fromJson(x.readText())?.let(FlightSummary::of)?.also { new.putString(x.name, it.text) } } catch (e: Exception) { null }; s?.let { x.name to it } }
        known.keys.filter { k -> l.none { it.name == k } }.forEach { new.remove(it) }; new.apply()
        main.post { all.forEach { (n, g) -> about[n] = "${Fmt.time(g.seconds.toDouble())} minutes, ${Fmt.far(g.metres)}, ${g.photos} photos" + if (g.simulated) ", simulator" else "" } }
        val f = all.map { it.second }.filter { !it.simulated || simulated }
        val sec = f.sumOf { it.seconds }; val m = f.sumOf { it.metres }; main.post { totals = "${f.size} flights, ${sec / 3600} h ${sec / 60 % 60} min, ${Fmt.far(m)}" } } }

    var fnAction by mutableStateOf(FnAction.CAMERA_TILT); private set
    fun chooseFn(a: FnAction) { fnAction = a; prefs.edit().putInt("fn", a.ordinal).apply(); session?.fnAction = a }
    var fnTwice by mutableStateOf(FnAction.NOTHING); private set
    fun chooseFnTwice(a: FnAction) { fnTwice = a; prefs.edit().putInt("fnTwice", a.ordinal).apply(); session?.fnTwice = a }
    /** The simulated controller has no buttons, so the screen stands in for them. */
    fun climb(metres: Double) { if (simulated) sim.nudge(metres) }
    fun pressFn() { if (simulated) sim.buttons?.pressed(RcButton.FUNCTION) }

    private fun savedLimits() = Limits(prefs.getInt("maxHeight", 120).toDouble(), prefs.getInt("maxDistance", 500).toDouble(), prefs.getInt("returnHeight", 40).toDouble(),
        LinkLossAction.entries[prefs.getInt("linkLoss", LinkLossAction.RETURN_HOME.ordinal).coerceIn(0, 2)], prefs.getInt("reserve", 30))
    fun setLimits(l: Limits) {
        prefs.edit().putInt("maxHeight", l.maxHeight.toInt()).putInt("maxDistance", l.maxDistance.toInt()).putInt("returnHeight", l.returnHeight.toInt())
            .putInt("linkLoss", l.linkLoss.ordinal).putInt("reserve", l.missionReserve).apply()
        session?.applyLimits(l)
    }
    fun chooseMetric(on: Boolean) { metric = on; prefs.edit().putBoolean("metric", on).apply() }

    fun save(m: Mission) {
        File(dir("missions"), "${safe(m.id)}.json").writeText(m.toJson())
        missions.removeAll { it.id == m.id }; missions.add(0, m); saveProgress(m.id, null)
    }
    fun delete(m: Mission) { File(dir("missions"), "${safe(m.id)}.json").delete(); missions.remove(m); saveProgress(m.id, null) }

    override fun saveProgress(missionId: String, progress: MissionProgress?) {
        val e = prefs.edit(); val k = "progress-$missionId"
        if (progress == null) e.remove(k) else e.putString(k, "${progress.leg};${progress.along};${progress.takeoff?.lat ?: ""};${progress.takeoff?.lon ?: ""}")
        e.apply()
    }
    fun progress(id: String): MissionProgress? = prefs.getString("progress-$id", null)?.split(';')?.let { p ->
        val lat = p.getOrNull(2)?.toDoubleOrNull(); val lon = p.getOrNull(3)?.toDoubleOrNull()
        MissionProgress(p[0].toIntOrNull() ?: return null, p.getOrNull(1)?.toDoubleOrNull() ?: 0.0, if (lat != null && lon != null) GeoPoint(lat, lon) else null)
    }

    override fun saveLog(log: FlightLog) { val f = File(dir("flights"), "${log.id}.json"); thread { f.writeText(log.toJson()); main.post { refreshLogs() } } }
    private fun refreshLogs() { logs.clear(); logs += dir("flights").listFiles()?.sortedByDescending { it.name } ?: emptyList(); addUp() }
    fun deleteLog(f: File) { f.delete(); refreshLogs() }

    fun share(c: Context, name: String, text: String, type: String) {
        val f = File(File(app.cacheDir, "shared").apply { mkdirs() }, name.replace(Regex("[^A-Za-z0-9._ -]"), "_")); f.writeText(text)
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", f)
        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"))
    }

    /** Downloads ground height around [points] from the US Geological Survey. */
    fun fetchTerrain(points: List<GeoPoint>, done: (String?) -> Unit) {
        if (terrainBusy || points.isEmpty()) return
        terrainBusy = true
        thread {
            var error: String? = null; val r = TerrainRequest(points)
            try {
                for (b in 0 until r.batches) {
                    val c = URL(r.url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15_000; c.readTimeout = 40_000; c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(r.body(b).toByteArray()) }
                    if (!r.accept(b, c.inputStream.bufferedReader().readText())) { error = "No ground data here. It only covers the United States."; break }
                }
            } catch (e: Exception) { error = "Could not download ground data. Check your internet connection." }
            val t = if (error == null) r.result() else null
            main.post { terrainBusy = false; if (t != null) terrain = t; done(error ?: if (t == null) "No ground data here." else null) }
        }
    }

    /** Airspace around the last place that was asked about. */
    var airspace by mutableStateOf<Airspace?>(null); private set
    var airBusy by mutableStateOf(false); private set
    private var airTried = 0L
    /** Downloads airspace from the FAA, unless what is here already covers [points]. Waits a minute before trying again after a failure. */
    fun fetchAirspace(points: List<GeoPoint>, again: Boolean = false) {
        if (airBusy || points.isEmpty() || !Airspace.covered(points[0]) || airspace?.fits(points, Clock.now()) == true || (!again && Clock.now() - airTried < 60_000 && airspace?.near(points) != false)) return
        airBusy = true; airTried = Clock.now()
        thread {
            val r = AirspaceRequest(points); val left = (0 until r.parts).toMutableSet()
            // Whatever arrives is shown after the first try. The FAA's servers are sometimes slow, or fail once and then answer, so the rest is asked for again.
            for ((wait, patience) in listOf(0L to 8_000, 1000L to 20_000, 3000L to 20_000)) { if (left.isEmpty()) break
                Thread.sleep(wait); val had = left.size
                left.toList().map { i -> thread { try { val c = URL(r.url(i)).openConnection() as HttpURLConnection; c.connectTimeout = 8_000; c.readTimeout = patience; val s = c.inputStream.bufferedReader().readText(); synchronized(r) { if (r.accept(i, s)) left.remove(i) } } catch (e: Exception) { } } }.forEach { it.join() }
                // Never swap a full answer for a partial one.
                if (left.size < had) { val a = r.result(Clock.now()); main.post { if (a.complete || airspace?.near(points) != true || airspace?.complete == false) airspace = a } }
            }
            main.post { airBusy = false }
        }
    }
    /** What to tell the pilot about flying through [points] up to [height]. */
    fun airNotes(points: List<GeoPoint>, height: Double): List<AirNote> = when {
        points.isEmpty() -> emptyList()
        !Airspace.covered(points[0]) -> listOf(AirNote(ZoneKind.CAUTION, "Kite only has airspace data for the United States. Check the drone rules where you are."))
        airspace?.near(points) == true -> airspace!!.notes(points, height, Fmt::height)
        airBusy -> emptyList()
        else -> listOf(AirNote(ZoneKind.CAUTION, "Airspace has not been checked. Connect to the internet, or check with the FAA's B4UFLY."))
    }

    /** A flight cannot be supervised from the background, so hand the drone back to the pilot. */
    fun background() { session?.let { if (it.missionActive) it.pauseMission() } }
}

object Fmt {
    fun height(m: Double) = if (Model.metric) "%.0f m".format(m) else "%.0f ft".format(m * 3.28084)
    fun far(m: Double) = if (Model.metric) (if (m < 1000) "%.0f m".format(m) else "%.2f km".format(m / 1000)) else (if (m < 304.8) "%.0f ft".format(m * 3.28084) else "%.2f mi".format(m / 1609.344))
    fun speed(v: Double) = if (Model.metric) "%.1f m/s".format(v) else "%.0f mph".format(v * 2.23694)
    fun area(a: Double) = if (Model.metric) "%.2f ha".format(a / 10_000) else "%.2f acres".format(a / 4046.856)
    fun time(s: Double) = "%d:%02d".format(s.toInt() / 60, s.toInt() % 60)
}

/** Turns a picture from the simulator into a JPEG that says where the camera pointed, as DJI's do. */
private fun writePicture(p: Pixels, yaw: Double, pitch: Double, path: String): String? = try {
    val o = java.io.ByteArrayOutputStream(); android.graphics.Bitmap.createBitmap(p.argb, p.width, p.height, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, o)
    File(path).writeBytes(PhotoTags.aimed(o.toByteArray(), yaw, pitch)); null
} catch (e: Exception) { "Could not save it: ${e.message}" }

/** The pretend camera's picture. */
fun simPicture(t: Telemetry, width: Int): Pixels { val at = LocalFrame(GeoPoint(64.8378, -147.7164)).toLocal(t.position ?: GeoPoint(64.8378, -147.7164)); return SimScene.photo(width, width * 9 / 16, t.heading, t.gimbalPitch, at, t.height + 0.3) }
