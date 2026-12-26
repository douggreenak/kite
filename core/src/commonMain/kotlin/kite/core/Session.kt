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
    /** Control is being handed back. Until that is confirmed the aircraft is told to stand still. */
    private var halting = false; private var askedBack = 0L; private var toldBack = false
    /** Counts requests for control, so a late reply to an old one is not mistaken for a new one. */
    private var request = 0
    private var lastAutomatic = -10_000L; private var cancelUntil = 0L; private var cancelAt = 0L
    /** What Fn does in manual flight. */
    var fnAction = FnAction.CAMERA_TILT

    init { link.buttons = ButtonListener(::pressed) }

    val telemetry: Telemetry get() = link.telemetry
    /** True when telemetry has stopped arriving, so what is on screen is old. */
    val stale: Boolean get() = telemetry.connected && now - telemetry.updatedAt > 2000
    /** Something other than the pilot is flying, or was a moment ago. */
    val automated: Boolean get() = missionActive || halting || telemetry.automatic || now - lastAutomatic < 2000
    val missionActive: Boolean get() = launching || engine?.state == EngineState.FLYING || shot?.running == true
    /** The QuickShot or panorama being flown, or the last one. */
    var shot: ShotEngine? = null; private set
    var capture = Capture.PHOTO; private set
    /** Seconds to wait after the shutter is pressed. */
    var delay = 0
    private var shootAt = 0L
    /** Seconds left before the photo, or 0. */
    val countdown: Int get() = if (shootAt == 0L) 0 else ((shootAt - now + 999) / 1000).toInt().coerceAtLeast(0)
    /** How many of the newest photos on the card are the last panorama, or 0. Any later photo ends it, because then they are no longer the newest. */
    var panoramaPhotos = 0; private set
    val missionPaused: Boolean get() = engine?.state == EngineState.PAUSED
    val track: List<LogSample> get() = samples
    private var seen: MissionEngine? = null
    /** What to do with the photos, once a mapping flight has finished and landed. */
    val nextStep: String? get() { val e = engine ?: return null; if (e.state != EngineState.FINISHED || e.mission.mapping == null || telemetry.motorsOn || seen === e) return null
        val n = e.photos - photoFailures; val part = Regex("\\((\\d+) of (\\d+)\\)$").find(e.mission.name)?.groupValues; val more = part != null && part[1] != part[2]
        return "${e.mission.name} is done" + (if (n > 0) ", with $n photos on the drone's memory card." else ".") + if (more) " Change the battery, then open this plan again and choose the next flight." else " Put the card in your computer and open Splatter. It finds the photos and makes the map, 3D model and splat." }
    fun nextStepSeen() { seen = engine }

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
        if (p.isNotEmpty()) say(p[0]) else { automatic(); link.takeOff(report("Takeoff")) }
    }
    /** For indoors or under trees. The Mini 2 then holds still by looking at the ground, and cannot return home. */
    fun takeOffWithoutGps() {
        if (telemetry.flying) return
        if (!telemetry.connected || stale) { say("The aircraft is not connected."); return }
        automatic(); link.takeOff(report("Takeoff"))
    }
    fun land() { stopMission("Landing."); automatic(); link.land(report("Landing")) }
    fun goHome() { stopMission("Returning home."); automatic(); link.goHome(report("Return home")) }

    private fun automatic() { lastAutomatic = now; cancelUntil = 0 }

    /** A controller button went down. */
    private fun pressed(b: RcButton) {
        when {
            // The aircraft handles this button itself, including holding it to return home, so only the mission stops.
            b == RcButton.PAUSE -> { cancelUntil = 0; if (missionActive) pauseMission() }
            // Stopping always comes first, whatever Fn is set to. The two seconds after automatic flight count too,
            // so pressing twice in a hurry cannot set off something else.
            automated -> stopNow()
            else -> manual(fnAction)
        }
    }

    private fun manual(a: FnAction) {
        val t = telemetry
        if (!t.connected || stale) return
        when (a) {
            FnAction.CAMERA_TILT -> link.setGimbal(if (t.gimbalPitch < -45) 0.0 else -90.0, 1.0)
            FnAction.PHOTO -> {
                panoramaPhotos = 0; val take = { link.takePhoto { e -> say(if (e == null) "Photo taken." else "Photo failed: $e") } }
                if (t.recording) say("Stop recording before taking a photo.")
                else if (t.videoMode) link.setVideoMode(false) { e -> if (e == null) take() else say("Photo failed: $e") }
                else take()
            }
            FnAction.VIDEO -> if (t.recording) link.stopVideo(report("Stop recording")) else link.startVideo(report("Recording"))
            FnAction.NOTHING -> Unit
        }
    }

    /** Stops everything automatic and leaves the aircraft hovering under the pilot's sticks. */
    fun stopNow() {
        launching = false; shootAt = 0
        engine?.pause("Stopped.")
        endShot("Stopped.")
        release()
        if (telemetry.automatic || now - lastAutomatic < 2000) cancelUntil = now + 2000
        if (telemetry.automatic) cancel()
        saveProgress()
        say("Stopped. You have control.")
    }

    private fun cancel() {
        cancelAt = now
        link.cancelAutomatic { e -> if (e != null && telemetry.automatic) say("Stop failed: $e. Press the pause button on the controller.") }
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
        engine = MissionEngine(m, limits, resume ?: MissionProgress()); shot = null
        photoFailures = 0; panoramaPhotos = 0; launching = true; requested = false; stableSince = 0; cancelUntil = 0
        if (photos) link.setVideoMode(false, report("Photo mode"))
        if (!t.flying) link.takeOff { e -> if (e != null) { launching = false; engine = null; say("Takeoff failed: $e") } }
        say("Starting ${m.name}.")
        return null
    }

    /** Null when it is starting, otherwise what is wrong. */
    fun startShot(p: ShotPlan): String? {
        val t = telemetry
        p.problem?.let { return it }
        if (missionActive) return "The drone is already flying by itself."
        if (!t.connected || stale) return "The aircraft is not connected."
        if (!t.flying) return "Take off first."
        if (t.automatic) return "Wait for the aircraft to finish what it is doing."
        if (t.sticksMoved) return "Let go of the sticks first."
        if (!t.gpsGood) return "Waiting for GPS (${t.satellites} satellites)."
        if (t.battery <= 30) return "Battery is only ${t.battery}%."
        if (!t.cardReady) return "There is no usable memory card."
        if (t.recording || t.shooting) return "Stop recording first."
        val from = p.subject?.let { LocalFrame(it).toLocal(t.position!!) } ?: return "Waiting for GPS."
        if ((from - p.start).length > 3 && p.panorama == null) return "The drone has moved. Set it up again."
        if (engine?.state == EngineState.PAUSED) saveProgress()
        engine = null; shot = ShotEngine(p, limits); photoFailures = 0; panoramaPhotos = 0; launching = true; requested = false; stableSince = 0; cancelUntil = 0; shootAt = 0
        if (p.panorama != null) link.setPhotoMode(PhotoMode.SINGLE, report("Photo mode"))
        say("Starting ${p.title}. Press Fn or STOP to stop.")
        return null
    }

    private fun endShot(why: String) { shot?.let { x -> if (x.stage == ShotEngine.Stage.READY || x.running) x.stop(why).forEach { if (it == Effect.StopVideo) perform(it) } } }

    /** Chooses what the shutter button does, and puts the camera in the right mode. */
    fun choose(c: Capture) {
        val t = telemetry
        if (missionActive) return
        if (t.recording || t.shooting) { say("Stop recording first."); return }
        capture = c; shootAt = 0
        val r = report("Camera mode")
        when (c) {
            Capture.VIDEO -> link.setVideoMode(true, r)
            Capture.BRACKET -> link.setPhotoMode(PhotoMode.BRACKET, r)
            Capture.TIMED -> link.setPhotoMode(PhotoMode.TIMED, r)
            Capture.PHOTO, Capture.PANORAMA -> link.setPhotoMode(PhotoMode.SINGLE, r)
            Capture.QUICKSHOT -> Unit
        }
    }

    /** The round button. QuickShots and panoramas start from their own panel, after a look at the space they need. */
    fun shutter() {
        val t = telemetry
        if (!t.connected || stale || missionActive) return
        when {
            t.recording -> link.stopVideo(report("Stop recording"))
            t.shooting -> link.stopPhotos(report("Stop"))
            shootAt != 0L -> { shootAt = 0; say("Timer cancelled.") }
            capture == Capture.VIDEO -> link.startVideo(report("Recording"))
            delay > 0 -> shootAt = now + delay * 1000L
            else -> shoot()
        }
    }
    private fun shoot() { panoramaPhotos = 0; link.takePhoto { e -> say(if (e != null) "Photo failed: $e" else if (capture == Capture.TIMED) "Taking photos. Press again to stop." else if (capture == Capture.BRACKET) "Three photos taken." else "Photo taken.") } }

    fun change(s: Setting, value: String) {
        if (s.onGround && telemetry.motorsOn) { say("Land before changing this."); return }
        link.change(s, value) { e -> if (e != null) say("${s.title} failed: $e") else if (s.kind == OptionKind.ACTION) say("${s.title}: started.") }
    }

    fun pauseMission() {
        if (shot?.running == true) { stopNow(); return }
        if (launching) { stopNow(); return }
        engine?.pause("Paused."); release(); saveProgress(); say("Paused. You have control.")
    }

    fun resumeMission() {
        val e = engine ?: return
        if (e.state != EngineState.PAUSED) return
        val t = telemetry
        if (!t.connected || stale || !t.flying || t.automatic) { say("The aircraft must be hovering to carry on."); return }
        if (t.sticksMoved) { say("Let go of the sticks first."); return }
        launching = true; requested = false; stableSince = 0; cancelUntil = 0
    }

    private fun stopMission(why: String) {
        launching = false; endShot(why)
        val e = engine ?: run { release(); return }
        if (e.state == EngineState.FLYING || e.state == EngineState.PAUSED) { e.end(why); saveProgress() }
        release()
    }

    private fun release() {
        if (!controlling && !requested) return
        controlling = false; requested = false; request++
        halting = true; toldBack = false
        brake(); handBack()
        link.lockExposure(false) { }
    }

    /** Stand still. Sent at once, because the aircraft may act on its last command for a moment after control ends. */
    private fun brake() { if (!telemetry.automatic) link.send(StickCommand(0.0, 0.0, 0.0, telemetry.heading)) }

    private fun handBack() {
        askedBack = now
        link.setControl(false) { err ->
            if (err == null) halting = false
            else if (!toldBack && telemetry.connected && !stale) { toldBack = true; say("Could not hand back control: $err. Trying again. Press the pause button on the controller.") }
        }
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
        else if (!limitsSent) { 
            limitsSent = true; link.applyLimits(limits, report("Setting flight limits"))
            // If the app was restarted in the middle of a mission, make sure the controller's sticks work.
            if (!missionActive && !halting) link.setControl(false) { }
        }
        if (missionActive || t.automatic) lastAutomatic = now
        if (halting && t.connected) { brake(); if (now - askedBack >= 500) handBack() }
        // A stop pressed just as takeoff, landing or return home began may have come too early for the aircraft.
        if (now < cancelUntil && t.automatic && now - cancelAt >= 500) cancel()
        record(t)
        if (shootAt != 0L && now >= shootAt) { shootAt = 0; if (t.connected && !stale) shoot() }
        if (launching) launch(t)
        val x = shot
        if (x != null && x.running && controlling) {
            val r = x.tick(now, t)
            r.command?.let(link::send)
            r.effects.forEach(::perform)
            if (!x.running) { release(); x.reason?.let(::say); if (x.total > 0 && x.photos == x.total && photoFailures == 0) { panoramaPhotos = x.total; say("Panorama done. After you land, open Album to join its ${x.total} photos into one picture.") } }
        }
        val e = engine
        if (e != null && controlling) {
            val r = e.tick(now, t)
            r.command?.let(link::send)
            r.effects.forEach(::perform)
            if (e.state != EngineState.FLYING) { release(); saveProgress(); e.reason?.let(::say) }
        }
    }

    private fun launch(t: Telemetry) {
        if (requested || halting) return
        if (t.sticksMoved && t.flying) { launching = false; endShot("You took control."); engine?.pause("You took control."); say("You took control."); return }
        val steady = t.connected && !stale && t.flying && !t.automatic && t.height > 0.8
        if (!steady) { stableSince = 0; return }
        if (stableSince == 0L) stableSince = now
        if (now - stableSince < 1000) return
        requested = true
        val mine = ++request
        link.setControl(true) { err ->
            // The pilot may have pressed stop while this was in flight.
            if (mine != request || !launching) { if (err == null) { halting = true; brake(); handBack() }; return@setControl }
            launching = false
            if (err != null) { requested = false; engine?.end(err); endShot(err); say("Could not take control: $err") }
            else { controlling = true; shot?.start(now, telemetry) ?: engine?.start(now, telemetry) }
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
            Effect.ReleaseControl -> release()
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
