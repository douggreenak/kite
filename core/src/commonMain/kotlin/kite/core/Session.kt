package kite.core

import kotlin.math.roundToInt
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class LogSample(
    val time: Long, val lat: Double, val lon: Double, val height: Double, val speed: Double,
    val heading: Double, val gimbal: Double, val battery: Int, val satellites: Int, val mode: String,
)

@Serializable
data class PhotoMark(val time: Long, val lat: Double, val lon: Double, val height: Double, val heading: Double, val gimbal: Double)

@Serializable
data class FlightLog(
    val id: String, val start: Long, val simulated: Boolean, val samples: List<LogSample>, val photos: List<PhotoMark>, val events: List<String>,
) {
    val seconds: Int get() = if (samples.isEmpty()) 0 else ((samples.last().time - samples.first().time) / 1000).toInt()
    val metres: Double get() = samples.zipWithNext { a, b -> distance(GeoPoint(a.lat, a.lon), GeoPoint(b.lat, b.lon)) }.sum()
    val topHeight: Double get() = samples.maxOfOrNull { it.height } ?: 0.0
    fun toJson() = Json.encodeToString(this)
    fun toCsv() = buildString {
        append("time_ms,latitude,longitude,height_m,speed_mps,heading_deg,gimbal_deg,battery_pct,satellites,mode\n")
        for (s in samples) append("${s.time},${s.lat},${s.lon},${s.height},${s.speed},${s.heading},${s.gimbal},${s.battery},${s.satellites},\"${s.mode.replace("\"", "'")}\"\n")
    }
    @OptIn(ExperimentalTime::class)
    fun toGpx() = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Kite\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><trkseg>\n")
        // Heights are above takeoff, so they go in a comment field instead of GPX's sea-level elevation.
        for (s in samples) append("<trkpt lat=\"${s.lat}\" lon=\"${s.lon}\"><time>${Instant.fromEpochMilliseconds(s.time)}</time><cmt>${s.height} m above takeoff</cmt></trkpt>\n")
        append("</trkseg></trk></gpx>\n")
    }
    companion object {
        private val reader = Json { ignoreUnknownKeys = true }
        fun fromJson(s: String): FlightLog? = try { reader.decodeFromString<FlightLog>(s) } catch (e: Exception) { null }
    }
}

/** Saves finished flights and unfinished missions. Each phone supplies its own. */
interface SessionStore {
    fun saveLog(log: FlightLog)
    fun saveProgress(missionId: String, progress: MissionProgress?)
}

/**
 * The part of the app that is awake during a flight. Both phones call [tick] ten times a second
 * from the main thread and draw whatever the properties say.
 */
class KiteSession(val link: DroneLink, private val store: SessionStore?, private val simulated: Boolean) {
    var limits = Limits(); private set
    var engine: MissionEngine? = null; private set
    /** The latest thing the pilot should know, and when it was said. */
    var message: String? = null; private set
    var messageAt = 0L; private set
    /** Waiting for takeoff to finish before a mission begins. */
    var launching = false; private set
    var photoFailures = 0; private set

    private var now = 0L
    private var controlling = false
    private var requested = false
    private var stableSince = 0L
    private var samples = ArrayList<LogSample>(); private var marks = ArrayList<PhotoMark>(); private var events = ArrayList<String>()
    private var lastSample = 0L; private var groundSince = 0L
    private var limitsSent = false

    val telemetry: Telemetry get() = link.telemetry
    /** True when telemetry has stopped arriving, so what is on screen is old. */
    val stale: Boolean get() = telemetry.connected && now - telemetry.updatedAt > 2000
    val missionActive: Boolean get() = launching || engine?.state == EngineState.FLYING
    val missionPaused: Boolean get() = engine?.state == EngineState.PAUSED
    val track: List<LogSample> get() = samples

    fun say(text: String) { message = text; messageAt = now; if (samples.isNotEmpty()) events += text }
    private fun report(what: String) = Done { e -> if (e != null) say("$what failed: $e") }

    fun applyLimits(l: Limits) { limits = l; limitsSent = false }

    fun problemsBeforeTakeoff(): List<String> = buildList {
        val t = telemetry
        if (!t.connected || stale) { add("The aircraft is not connected."); return@buildList }
        if (!t.gpsGood) add("Waiting for GPS (${t.satellites} satellites).")
        if (t.battery < 25) add("Battery is only ${t.battery}%.")
        if (t.batteryTemp != 0.0 && t.batteryTemp < 5) add("The battery is cold (${t.batteryTemp.roundToInt()} °C). Warm it first.")
        if (!t.cardReady) add("There is no usable memory card.")
        addAll(t.warnings)
    }

    fun takeOff() {
        if (telemetry.flying) return
        val p = problemsBeforeTakeoff().filter { !it.contains("memory card") }
        if (p.isNotEmpty()) say(p[0]) else link.takeOff(report("Takeoff"))
    }
    fun land() { stopMission("Landing."); link.land(report("Landing")) }
    fun goHome() { stopMission("Returning home."); link.goHome(report("Return home")) }

    /** Stops everything automatic and leaves the aircraft hovering under the pilot's sticks. */
    fun stopNow() {
        launching = false
        engine?.pause("Stopped.")
        release()
        if (telemetry.automatic) link.cancelAutomatic(report("Stop"))
        saveProgress()
        say("Stopped. You have control.")
    }

    /** Null when the mission is starting, otherwise what is wrong. */
    fun startMission(m: Mission, resume: MissionProgress?, terrain: TerrainGrid?): String? {
        if (missionActive) return "A mission is already running."
        val t = telemetry
        if (!t.connected || stale) return "The aircraft is not connected."
        if (t.automatic) return "Wait for the aircraft to finish what it is doing."
        if (!t.gpsGood) return "Waiting for GPS (${t.satellites} satellites)."
        val from = if (t.flying) t.home ?: t.position else t.position
        resume?.takeoff?.let { old -> if (from != null && distance(old, from) > 30) return "Take off within 30 m of last time so heights stay right." }
        // A resumed mission already passed the one-battery check, and its remaining part is shorter.
        MissionChecks.check(m, from, terrain, limits).errors.firstOrNull()?.let { return it }
        if (t.battery <= limits.missionReserve + 10) return "Battery is only ${t.battery}%."
        val photos = m.kind == MissionKind.MAPPING || m.waypoints.any { WaypointAction.TAKE_PHOTO in it.actions }
        if (photos && !t.cardReady) return "There is no usable memory card."
        if (!t.flying) { val p = problemsBeforeTakeoff(); if (p.isNotEmpty()) return p[0] }
        engine = MissionEngine(m, limits, resume ?: MissionProgress())
        photoFailures = 0; launching = true; requested = false; stableSince = 0
        if (photos) link.setVideoMode(false, report("Photo mode"))
        if (!t.flying) link.takeOff { e -> if (e != null) { launching = false; engine = null; say("Takeoff failed: $e") } }
        say("Starting ${m.name}.")
        return null
    }

    fun pauseMission() {
        if (launching) { stopNow(); return }
        engine?.pause("Paused."); release(); saveProgress(); say("Paused. You have control.")
    }

    fun resumeMission() {
        val e = engine ?: return
        if (e.state != EngineState.PAUSED) return
        val t = telemetry
        if (!t.connected || stale || !t.flying || t.automatic) { say("The aircraft must be hovering to carry on."); return }
        if (t.sticksMoved) { say("Let go of the sticks first."); return }
        launching = true; requested = false; stableSince = 0
    }

    private fun stopMission(why: String) {
        launching = false
        val e = engine ?: return
        if (e.state == EngineState.FLYING || e.state == EngineState.PAUSED) { e.end(why); saveProgress() }
        release()
    }

    private fun release() {
        if (!controlling && !requested) return
        controlling = false; requested = false
        link.setControl(false) { err -> if (err != null) say("Could not hand back control: $err. Use the pause button on the controller.") }
    }

    private fun saveProgress() {
        val e = engine ?: return
        val done = e.state == EngineState.FINISHED
        store?.saveProgress(e.mission.id, if (done) null else e.progress.copy(takeoff = telemetry.home))
    }

    fun tick(now: Long) {
        this.now = now
        link.poll(now)
        val t = telemetry
        if (!t.connected) limitsSent = false
        else if (!limitsSent) { limitsSent = true; link.applyLimits(limits, report("Setting flight limits")) }
        record(t)
        if (launching) launch(t)
        val e = engine
        if (e != null && controlling) {
            val r = e.tick(now, t)
            r.command?.let(link::send)
            r.effects.forEach(::perform)
            if (e.state != EngineState.FLYING) { release(); saveProgress(); e.reason?.let(::say) }
        }
    }

    private fun launch(t: Telemetry) {
        if (requested) return
        if (t.sticksMoved && t.flying) { launching = false; engine?.pause("You took control."); say("You took control."); return }
        val steady = t.connected && !stale && t.flying && !t.automatic && t.height > 0.8
        if (!steady) { stableSince = 0; return }
        if (stableSince == 0L) stableSince = now
        if (now - stableSince < 1000) return
        requested = true
        link.setControl(true) { err ->
            // The pilot may have pressed stop while this was in flight.
            if (!launching) { link.setControl(false) { } ; return@setControl }
            launching = false
            if (err != null) { requested = false; engine?.end(err); say("Could not take control: $err") }
            else { controlling = true; engine?.start(now, telemetry) }
        }
    }

    private fun perform(x: Effect) {
        when (x) {
            Effect.Photo -> {
                val t = telemetry
                val mark = t.position?.let { PhotoMark(now, it.lat, it.lon, t.height, t.heading, t.gimbalPitch) }
                link.takePhoto { e -> if (e == null) mark?.let { marks += it } else { photoFailures++; say("Missed a photo: $e") } }
            }
            Effect.StartVideo -> link.startVideo(report("Recording"))
            Effect.StopVideo -> link.stopVideo(report("Stop recording"))
            Effect.LockExposure -> link.lockExposure(true, report("Exposure lock"))
            is Effect.Gimbal -> link.setGimbal(x.pitch, 1.0)
            Effect.ReleaseControl -> { link.lockExposure(false) { }; release() }
            Effect.ReturnHome -> link.goHome(report("Return home"))
        }
    }

    private fun record(t: Telemetry) {
        val p = t.position
        if (t.connected && t.motorsOn && p != null) {
            groundSince = 0
            if (now - lastSample >= 1000) {
                lastSample = now
                samples += LogSample(now, p.lat, p.lon, t.height, t.groundSpeed, t.heading, t.gimbalPitch, t.battery, t.satellites, t.mode)
            }
        } else if (samples.isNotEmpty()) {
            if (groundSince == 0L) groundSince = now
            // Wait out short dropouts so one flight stays one log.
            if (now - groundSince > (if (t.connected && !stale) 3000 else 60_000)) finishLog()
        }
    }

    fun finishLog() {
        if (samples.isEmpty()) return
        store?.saveLog(FlightLog("flight-${samples[0].time}", samples[0].time, simulated, samples, marks, events))
        samples = ArrayList(); marks = ArrayList(); events = ArrayList()
    }
}
