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
    /** What a quick second press does. With NOTHING here, a single press acts at once instead of waiting to see. */
    var fnTwice = FnAction.NOTHING
    private var fnWaiting = 0L
    /** Goes up each time Fn asks to swap the map and the picture. */
    var swaps = 0; private set
    var exposureLocked = false; private set
    /** Says important things out loud, if the pilot wants it. */
    var voice: Voice? = null
        set(v) { if (field == null || v == null) announcer = Announcer(); field = v }
    private var announcer = Announcer()
    private var wasVideo: Boolean? = null
    private var pathFrom = 0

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
    /** What each mode that flies was last set to. */
    var quick = QuickShot.DRONIE; var hyper = Hyperlapse.STILL; var pano = Panorama.WIDE
    /** How far a QuickShot goes, how far a hyperlapse drifts, and how many seconds of video it makes. */
    var shotSize = 40.0; var driftSize = 40.0; var lapseSeconds = 5
    /** The shot that is set up now, or null when the shutter button just takes a picture. */
    fun setUp(words: (Double) -> String): ShotPlan? = when (capture) { Capture.QUICKSHOT -> ShotPlan.quick(quick, shotSize, telemetry, limits, words); Capture.HYPERLAPSE -> ShotPlan.hyper(hyper, driftSize, lapseSeconds, telemetry, limits, words); Capture.PANORAMA -> ShotPlan.panorama(pano, telemetry); else -> null }
    /** Seconds to wait after the shutter is pressed. */
    var delay = 0
    private var shootAt = 0L
    /** Seconds left before the photo, or 0. */
    val countdown: Int get() = if (shootAt == 0L) 0 else ((shootAt - now + 999) / 1000).toInt().coerceAtLeast(0)
    /** How many of the newest photos on the card are the last panorama, or 0. Any later photo ends it, because then they are no longer the newest. */
    var panoramaPhotos = 0; private set
    /** The same for the last hyperlapse. */
    var lapsePhotos = 0; private set
    val missionPaused: Boolean get() = engine?.state == EngineState.PAUSED
    val track: List<LogSample> get() = samples
    /** The line on the map. The pilot can clear it without losing the flight record. */
    val path: List<LogSample> get() = if (pathFrom == 0) samples else samples.subList(pathFrom.coerceAtMost(samples.size), samples.size)
    /** True once the drone has moved since the line was cleared, so there is a line to see. */
    var hasPath = false; private set
    fun clearPath() { pathFrom = samples.size; hasPath = false }

    /** The most urgent thing wrong right now. */
    val warning: String? get() { val t = telemetry; return when {
        !t.connected -> null
        stale -> "Signal lost. These numbers are old."
        t.battery in 1..10 -> "Battery almost empty. Land now."
        t.flying && t.returnBattery > 0 && t.battery < t.returnBattery && !t.returning -> "The battery may not last to the home point. Land somewhere safe nearby."
        t.battery in 1..20 -> "Battery low. Land now."
        t.warnings.isNotEmpty() -> t.warnings[0]
        t.sensorProblem.isNotEmpty() -> t.sensorProblem
        t.windWarning -> "Strong wind."
        t.flying && t.returnBattery > 0 && t.battery < t.returnBattery + 5 && !t.returning -> "Time to go home. The battery is nearly down to what the trip needs."
        t.flying && t.uplink > 30 && t.signal == 0 -> "No picture from the drone. Tap Home if you cannot see it."
        t.flying && limits.maxHeight - t.height < 3 -> "At your height limit."
        t.flying && (t.distanceHome ?: 0.0) > limits.maxDistance - 15 -> "At your distance limit."
        else -> null
    } }

    /** Changes whenever something the screens show has changed enough to see. The iPhone redraws only then. */
    fun look(): Int { val t = telemetry; fun k(v: Double, by: Double) = (v * by).roundToInt()
        return listOf(t.connected, stale, t.mode, k(t.height, 4.0), k(t.groundSpeed, 10.0), k(t.up, 10.0), k(t.gimbalPitch, 1.0), k(t.heading, .5), k(t.roll, 1.0), k(t.pitch, 1.0), t.position?.let { k(it.lat, 1e6) }, t.position?.let { k(it.lon, 1e6) }, t.home,
            t.battery, t.flightLeft, t.signal, t.uplink, t.satellites, t.gpsGood, t.motorsOn, t.flying, t.recording, t.recordSeconds, t.shooting, t.photosLeft, t.videoLeft, t.videoMode, t.cardReady, t.landingNeedsConfirm, t.returnCountdown, t.windWarning, t.sensorProblem, t.warnings,
            capture, automated, missionActive, launching, countdown, exposureLocked, swaps, delay, messageAt, message != null && now - messageAt < 6000, message != null && now - messageAt < 8000, engine?.state, engine?.fraction, engine?.photos, shot?.photos, shot?.running, photoFailures, nextStep, path.size / 5, hasPath, link.options).hashCode() }

    /** Everything about the aircraft's health, for the panel behind the status bar. */
    fun checks(): List<Check> = buildList {
        val t = telemetry
        if (!t.connected) { add(Check("Drone", "Not connected", true)); return@buildList }
        add(Check("Drone", if (stale) "Signal lost" else t.mode.ifEmpty { "Connected" }, stale))
        t.warnings.forEach { add(Check("Warning", it, true)) }
        add(Check("Battery", "${t.battery}%" + (if (t.volts > 0) ", ${(t.volts * 10).roundToInt() / 10.0} V" else "") + (if (t.batteryTemp != 0.0) ", ${t.batteryTemp.roundToInt()} °C" else ""), t.battery <= 25))
        if (t.returnBattery > 0 && t.flying) add(Check("Needed to get home", "${t.returnBattery}%", t.battery < t.returnBattery + 5))
        if (t.cycles > 0) add(Check("Battery charges used", "${t.cycles}", t.cycles > 200))
        add(Check("GPS", "${t.satellites} satellites" + if (t.gpsGood) "" else ", still searching", !t.gpsGood))
        add(Check("Home point", if (t.home != null) "Recorded" else "Not recorded yet", t.home == null))
        add(Check("Compass and motion sensors", t.sensorProblem.ifEmpty { "Normal" }, t.sensorProblem.isNotEmpty()))
        add(Check("Picture signal", "${t.signal}%", t.signal < 40)); if (t.uplink > 0) add(Check("Control signal", "${t.uplink}%", t.uplink < 40))
        add(Check("Wind", if (t.windWarning) "Strong" else "Normal", t.windWarning))
        add(Check("Memory card", if (!t.cardReady) "Missing, full or not usable" else "Room for ${t.photosLeft} photos" + if (t.videoLeft >= 60) " or ${t.videoLeft / 60} minutes of video" else "", !t.cardReady))
    }.sortedBy { !it.bad } // problems first, so none hides below the edge of a small screen

    fun lockExposure(on: Boolean) { if (missionActive) return; link.lockExposure(on) { e -> if (e == null) { exposureLocked = on; say(if (on) "Brightness locked." else "Brightness is automatic again.") } else say("Brightness lock failed: $e") } }
    /** Sets the brightness for one spot, and holds it there if [lock] is set. */
    fun meter(x: Double, y: Double, lock: Boolean) {
        if (missionActive) return
        val set = { link.meterAt(x, y) { e -> if (e != null) say("Setting brightness failed: $e") else if (lock) lockExposure(true) } }
        // The camera ignores a new spot while it is locked.
        if (exposureLocked) link.lockExposure(false) { e -> if (e == null) exposureLocked = false; set() } else set()
    }
    /** The aircraft wants to go home because of its battery. It will unless told not to. */
    fun answerReturn(yes: Boolean) { if (yes) stopMission("Returning home."); link.answerReturn(yes) { e -> say(if (e != null) "That did not reach the drone: $e" else if (yes) "Returning home." else "Not returning. Watch the battery and land soon.") } }
    fun setHome(place: GeoPoint) { link.setHome(place) { e -> say(if (e == null) "Home is now where you are." else "Setting home failed: $e") } }
    /** Puts back everything that is safe to change without asking about each one. */
    fun resetSettings() {
        applyLimits(Limits()); fnAction = FnAction.CAMERA_TILT; fnTwice = FnAction.NOTHING
        for ((s, v) in link.options.toList()) when (s) { Setting.RESET_CAMERA -> change(s, ""); Setting.GIMBAL_UP, Setting.BEGINNER, Setting.BEEP -> if (v.on) change(s, "off"); Setting.SMART_RETURN, Setting.LANDING_CHECK -> if (!v.on) change(s, "on"); else -> Unit }
        say("Settings are back to how they came.")
    }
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
    fun goHome() { stopMission("Returning home."); automatic(); sendHome() }
    /** The Mini 2 refuses to return when it is already within about 20 metres of home. It hovers, and DJI reports only a timeout. */
    private fun sendHome() = link.goHome { e -> if (e != null) say(if ((telemetry.distanceHome ?: 99.0) < 25) "Already close to home, so the drone is hovering. Land it yourself." else "Return home failed: $e. Fly it back with the sticks.") }

    private class Asked(val at: Long, val mark: PhotoMark?)
    private val asked = ArrayList<Asked>(); private var missedInRow = 0
    /** DJI's kit sometimes never answers about a photo, so silence counts as a miss. A late answer puts it right. */
    private fun photograph(mark: PhotoMark?) {
        val a = Asked(now, mark); asked += a
        link.takePhoto { e ->
            val waiting = asked.remove(a)
            if (e == null) { if (!waiting) photoFailures = maxOf(0, photoFailures - 1); missedInRow = 0; mark?.let { marks += it } }
            else if (waiting) missed(e)
        }
    }
    private fun missed(why: String) {
        photoFailures++; missedInRow++; say("Missed a photo: $why")
        // Flying on without a camera wastes the battery and leaves a hole in the map.
        if (missedInRow >= 4 && missionActive) { missedInRow = 0; val m = "Stopped: the camera missed 4 photos in a row. Check the memory card."; engine?.pause(m); endShot(m); release(); saveProgress(); say(m) }
    }
    private fun checkPhotos() { while (true) { val a = asked.firstOrNull() ?: return; if (now - a.at < PHOTO_WAIT) return; asked.remove(a); missed("the camera did not answer.") } }

    private var cardReply: FilesReply? = null; private var cardAt = 0L; private var cardTry = 0
    /** Lists the memory card. DJI's kit can stay silent with a Mini 2, or list one empty file that is not there, so both are caught here. */
    fun openCard(reply: FilesReply) { cardReply = reply; askCard(true) }
    private fun askCard(again: Boolean) {
        cardAt = now; val mine = ++cardTry
        link.gallery.open { f, e ->
            val r = cardReply
            if (mine == cardTry && r != null) {
                val real = f.filter { it.bytes > 0 }
                if (e == null && f.isNotEmpty() && real.isEmpty() && again) askCard(false)
                else { cardReply = null; r.reply(real, e ?: if (f.isNotEmpty() && real.isEmpty()) CARD_HELP else null) }
            }
        }
    }
    private fun checkCard() { val r = cardReply ?: return; if (now - cardAt > 25_000) { cardReply = null; cardTry++; r.reply(emptyList(), CARD_HELP) } }

    private fun automatic() { lastAutomatic = now; cancelUntil = 0 }

    /** A controller button went down. */
    private fun pressed(b: RcButton) {
        when {
            // The aircraft handles this button itself, including holding it to return home, so only the mission stops.
            b == RcButton.PAUSE -> { cancelUntil = 0; if (missionActive) pauseMission() }
            // Stopping always comes first, whatever Fn is set to. The two seconds after automatic flight count too,
            // so pressing twice in a hurry cannot set off something else.
            automated -> stopNow()
            fnTwice == FnAction.NOTHING -> manual(fnAction)
            fnWaiting != 0L -> { fnWaiting = 0; manual(fnTwice) }
            else -> fnWaiting = now
        }
    }

    private fun manual(a: FnAction) {
        val t = telemetry
        if (!t.connected || stale) return
        when (a) {
            FnAction.CAMERA_TILT -> link.setGimbal(if (t.gimbalPitch < -45) 0.0 else -90.0, 1.0)
            FnAction.PHOTO -> {
                panoramaPhotos = 0; lapsePhotos = 0; val take = { link.takePhoto { e -> say(if (e == null) "Photo taken." else "Photo failed: $e") } }
                if (t.recording) say("Stop recording before taking a photo.")
                else if (t.videoMode) link.setVideoMode(false) { e -> if (e == null) take() else say("Photo failed: $e") }
                else take()
            }
            FnAction.VIDEO -> if (t.recording) link.stopVideo(report("Stop recording")) else link.startVideo(report("Recording"))
            FnAction.NOTHING -> Unit
            FnAction.SWAP_MAP -> swaps++
            FnAction.LOCK_EXPOSURE -> lockExposure(!exposureLocked)
            FnAction.ZOOM -> zoom()
            FnAction.LIGHTS -> link.options[Setting.FRONT_LIGHT]?.let { change(Setting.FRONT_LIGHT, if (it.on) "off" else "on") } ?: say("This drone's lights cannot be changed.")
        }
    }

    /** The next zoom step, then back to the start. A step the video size does not allow goes back to the start too. */
    fun zoom() {
        val z = link.options[Setting.ZOOM] ?: return; if (z.choices.isEmpty()) return
        val next = z.choices[(z.choices.indexOfFirst { it.id == z.value } + 1) % z.choices.size].id
        link.change(Setting.ZOOM, next) { e -> if (e != null) { if (z.value != z.choices[0].id) link.change(Setting.ZOOM, z.choices[0].id, report("Zoom")) else say("Zoom failed: $e") } }
    }

    /** Stops everything automatic and leaves the aircraft hovering under the pilot's sticks. */
    fun stopNow() {
        launching = false; shootAt = 0; fnWaiting = 0
        engine?.pause("Stopped.")
        endShot("Stopped.")
        release()
        if (telemetry.automatic || now - lastAutomatic < 2000) cancelUntil = now + 2000
        if (telemetry.automatic) cancel()
        saveProgress()
        say("Stopped. You have control."); voice?.say("Stopped. You have control.")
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
        photoFailures = 0; asked.clear(); missedInRow = 0; panoramaPhotos = 0; lapsePhotos = 0; launching = true; requested = false; stableSince = 0; cancelUntil = 0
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
        engine = null; shot = ShotEngine(p, limits); photoFailures = 0; asked.clear(); missedInRow = 0; panoramaPhotos = 0; launching = true; requested = false; stableSince = 0; cancelUntil = 0; shootAt = 0
        lapsePhotos = 0; if (p.quick == null) link.setPhotoMode(PhotoMode.SINGLE, report("Photo mode"))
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
            Capture.PHOTO, Capture.PANORAMA, Capture.HYPERLAPSE -> link.setPhotoMode(PhotoMode.SINGLE, r)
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
    private fun shoot() { panoramaPhotos = 0; lapsePhotos = 0; link.takePhoto { e -> say(if (e != null) "Photo failed: $e" else if (capture == Capture.TIMED) "Taking photos. Press again to stop." else if (capture == Capture.BRACKET) "Three photos taken." else "Photo taken.") } }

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
        link.lockExposure(false) { }; exposureLocked = false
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
        checkPhotos(); checkCard()
        val t = telemetry
        if (!t.connected) { limitsSent = false; wasVideo = null; exposureLocked = false }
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
        voice?.let { v -> announcer.tick(now, t, stale, limits, v::say) }
        if (t.connected && !stale) {
            // The controller has its own photo and video button. Follow it.
            if (wasVideo != t.videoMode && !missionActive) { if (t.videoMode) { if (capture != Capture.VIDEO && (wasVideo != null || capture == Capture.PHOTO)) capture = Capture.VIDEO } else if (capture == Capture.VIDEO) capture = Capture.PHOTO }
            wasVideo = t.videoMode
        }
        if (fnWaiting != 0L && now - fnWaiting >= 350) { fnWaiting = 0; if (!automated) manual(fnAction) }
        if (shootAt != 0L && now >= shootAt) { shootAt = 0; if (t.connected && !stale) shoot() }
        if (launching) launch(t)
        val x = shot
        if (x != null && x.running && controlling) {
            val r = x.tick(now, t)
            r.command?.let(link::send)
            r.effects.forEach(::perform)
            if (!x.running) { release(); x.reason?.let(::say); if (x.plan.hyper != null && x.photos > 25) { lapsePhotos = x.photos - photoFailures; say("${x.reason} After you land, open Album to make the video.") } else if (x.plan.panorama != null && x.photos == x.total && photoFailures == 0) { panoramaPhotos = x.total; say("Panorama done. After you land, open Album to join its ${x.total} photos into one picture.") } }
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
                photograph(mark)
            }
            Effect.StartVideo -> link.startVideo(report("Recording"))
            Effect.StopVideo -> link.stopVideo(report("Stop recording"))
            Effect.LockExposure -> link.lockExposure(true, report("Exposure lock"))
            is Effect.Gimbal -> link.setGimbal(x.pitch, 1.0)
            Effect.ReleaseControl -> release()
            Effect.ReturnHome -> sendHome()
        }
    }

    private fun record(t: Telemetry) {
        val p = t.position
        if (t.connected && t.motorsOn && p != null) {
            groundSince = 0
            if (now - lastSample >= 1000) {
                lastSample = now
                if (!hasPath) path.firstOrNull()?.let { if (distance(GeoPoint(it.lat, it.lon), p) > 2) hasPath = true }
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
        pathFrom = 0; hasPath = false; samples = ArrayList(); marks = ArrayList(); events = ArrayList()
    }
}

private const val PHOTO_WAIT = 12_000L
internal const val CARD_HELP = "The drone did not list its files. DJI's software sometimes does this with a Mini 2. Your photos are safe. Turn the drone off and on and try again, or put the memory card in a computer."
