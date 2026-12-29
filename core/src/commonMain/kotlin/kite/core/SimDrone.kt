package kite.core

import kotlin.math.*

/** A pretend Mini 2 for trying the app and testing missions. Faults can be switched on. */
class SimDrone(start: GeoPoint) : DroneLink {
    var windNorth = 0.0; var windEast = 0.0
    var linkDown = false
    var weakGps = false
    /** Faults real Mini 2s have shown: the camera never answers, answers late, or refuses; the card lists one empty file; no return when already near home. */
    var cameraSilent = false; var cameraFault: String? = null; var cardSilent = false; var cardGhost = false; var refusesNearHome = false
    private val held = ArrayList<Done>(); fun answerLate() { held.toList().also { held.clear() }.forEach { it.done(null) } }
    var swappedAxes = false
    var sticksMoved = false
    /** Speeds the pilot asks for with the real sticks: east, north and up. Ignored while the app has control, as on the Mini 2. */
    var pilot = Vec2(0.0, 0.0); var pilotUp = 0.0
    override var buttons: ButtonListener? = null
    /** For the demo, which has no controller: the pilot pushes the stick until the drone is this much higher or lower. */
    fun nudge(metres: Double) { if (phase == Phase.HOVER && !control) climbTo = ((climbTo ?: h) + metres).coerceIn(1.5, limits.maxHeight) }
    private var climbTo: Double? = null
    var battery = 100.0
    var batteryPerSecond = 100.0 / (25 * 60)

    private val frame = LocalFrame(start)
    private var pos = Vec2(0.0, 0.0); private var h = 0.0
    private var vel = Vec2(0.0, 0.0); private var up = 0.0
    private var heading = 0.0; private var gimbal = 0.0; private var gimbalGoal = 0.0
    private var home = Vec2(0.0, 0.0)
    private var phase = Phase.GROUND
    private var control = false
    private var cmd: StickCommand? = null; private var cmdAt = 0L
    private var now = 0L
    private var video = false; private var recording = false; private var recordStart = 0L
    private var limits = Limits()
    val photos = ArrayList<GeoPoint>()
    /** What is on the pretend memory card, newest first. */
    private val card = ArrayList<CardFile>()
    private var photoMode = PhotoMode.SINGLE; private var shooting = false; private var nextShot = 0L

    private var askedReturn = false; private var returnAt = 0L; private var vel0 = Vec2(0.0, 0.0); private var lean = Vec2(0.0, 0.0)
    /** Battery needed to climb, fly back and come down, with some to spare. */
    private val needed: Double get() = if (phase == Phase.GROUND) 0.0 else 8 + ((home - pos).length / 8 + max(h, limits.returnHeight)) * batteryPerSecond

    private enum class Phase { GROUND, TAKEOFF, HOVER, HOME, LAND }

    override var telemetry = Telemetry(); private set

    override fun poll(now: Long) {
        if (this.now == 0L) this.now = now
        var left = (now - this.now).coerceIn(0, 2000); this.now = now
        if (shooting && now >= nextShot) { nextShot = now + (options.getValue(Setting.INTERVAL).value.toIntOrNull() ?: 2) * 1000L; snap() }
        while (left > 0) { val s = min(left, 50); step(s / 1000.0); left -= s }
        // Like the real one, it offers to go home once per flight.
        if (phase == Phase.HOVER && !control && !askedReturn && h > 2 && battery <= needed && options.getValue(Setting.SMART_RETURN).on) { askedReturn = true; returnAt = now + 10_000 }
        if (phase != Phase.HOVER || control) returnAt = 0
        if (returnAt != 0L && now >= returnAt) { returnAt = 0; phase = Phase.HOME }
        if (linkDown) return
        val a = heading * PI / 180
        telemetry = Telemetry(
            connected = true, updatedAt = now, model = "Simulated Mini 2", position = frame.toGeo(pos), home = frame.toGeo(home),
            height = h, north = vel.n, east = vel.e, up = up, heading = wrapDeg(heading), gimbalPitch = gimbal,
            satellites = if (weakGps) 4 else 16, gpsGood = !weakGps, motorsOn = phase != Phase.GROUND, flying = phase != Phase.GROUND && h > 0.2,
            automatic = phase == Phase.TAKEOFF || phase == Phase.HOME || phase == Phase.LAND,
            mode = when (phase) { Phase.GROUND -> "Ready"; Phase.TAKEOFF -> "Taking off"; Phase.HOVER -> if (control) "Mission" else "Normal"; Phase.HOME -> "Returning home"; Phase.LAND -> "Landing" },
            battery = battery.roundToInt(), batteryTemp = 25.0, signal = 95, sticksMoved = sticksMoved, recording = recording,
            recordSeconds = if (recording) ((now - recordStart) / 1000).toInt() else 0, videoMode = video,
            photosLeft = 3000 - photos.size, cardReady = true, shooting = shooting, videoLeft = 5400, flightLeft = (max(0.0, battery - 5) / batteryPerSecond.coerceAtLeast(1e-6)).coerceAtMost(3600.0).toInt(), uplink = 97, volts = 7.0 + battery / 60,
            roll = (lean.e * cos(a) - lean.n * sin(a)) * 4, pitch = -(lean.e * sin(a) + lean.n * cos(a)) * 4, returning = phase == Phase.HOME,
            returnCountdown = if (returnAt == 0L) 0 else ((returnAt - now + 999) / 1000).toInt(), returnBattery = ceil(needed).toInt(), cycles = 12,
        )
    }

    private fun step(dt: Double) {
        if (phase != Phase.HOVER || control) climbTo = null
        if (phase == Phase.GROUND) return
        battery = max(0.0, battery - batteryPerSecond * dt)
        var want = Vec2(0.0, 0.0); var wantUp = 0.0; var face = heading
        when (phase) {
            Phase.TAKEOFF -> { wantUp = 1.0; if (h >= 1.2) phase = Phase.HOVER }
            Phase.LAND -> { wantUp = -1.0; if (h <= 0.05) { h = 0.0; phase = Phase.GROUND; vel = Vec2(0.0, 0.0); up = 0.0; control = false; recording = false; return } }
            Phase.HOME -> {
                val d = home - pos
                if (d.length < 1) phase = Phase.LAND
                else if (h < limits.returnHeight - 0.5 && d.length > 20) wantUp = 2.0
                else { want = d * (min(8.0, 0.8 * d.length + 0.3) / d.length); face = d.bearing() }
            }
            Phase.HOVER -> if (!control) { want = pilot; wantUp = climbTo?.let { (it - h).coerceIn(-3.0, 3.0) } ?: pilotUp; if (climbTo?.let { kotlin.math.abs(it - h) < 0.1 } == true) climbTo = null } else if (now - cmdAt < 500) cmd?.let { want = Vec2(it.east, it.north); wantUp = it.up; face = it.heading }
            Phase.GROUND -> Unit
        }
        if (swappedAxes) want = Vec2(want.n, want.e)
        want += Vec2(windEast, windNorth) * 0.08 // GPS hold cancels most of the wind
        val k = 1 - exp(-dt / 0.6)
        vel += (want - vel) * k; up += (wantUp - up) * (1 - exp(-dt / 0.3))
        lean = (vel - vel0) * (1 / dt); vel0 = vel
        pos += vel * dt; h = max(0.0, h + up * dt)
        val turn = wrapDeg(face - heading); heading += turn.coerceIn(-90 * dt, 90 * dt)
        gimbal += (gimbalGoal - gimbal).coerceIn(-60 * dt, 60 * dt)
    }

    private fun ok(d: Done, allowed: Boolean, why: String, act: () -> Unit) {
        if (linkDown) d.done("Not connected.") else if (!allowed) d.done(why) else { act(); d.done(null) }
    }
    override fun takeOff(done: Done) = ok(done, phase == Phase.GROUND, "Already flying.") { phase = Phase.TAKEOFF; home = pos; askedReturn = false }
    override fun land(done: Done) = ok(done, phase != Phase.GROUND, "Not flying.") { phase = Phase.LAND }
    override fun confirmLanding(done: Done) = done.done(null)
    override fun goHome(done: Done) = if (refusesNearHome && (pos - home).length < 20) done.done("Execution of this process has timed out") else ok(done, phase != Phase.GROUND, "Not flying.") { phase = Phase.HOME }
    override fun cancelAutomatic(done: Done) = ok(done, phase != Phase.GROUND, "Not flying.") { phase = Phase.HOVER }
    override fun setHomeHere(done: Done) = ok(done, true, "") { home = pos }
    override fun setHome(place: GeoPoint, done: Done) { val p = frame.toLocal(place); ok(done, (p - pos).length < 1000, "That place is too far from the drone.") { home = p } }
    override fun answerReturn(yes: Boolean, done: Done) = ok(done, returnAt != 0L, "The drone is not asking any more.") { returnAt = 0; if (yes) phase = Phase.HOME }
    override fun applyLimits(limits: Limits, done: Done) = ok(done, true, "") { this.limits = limits }
    override fun setControl(enabled: Boolean, done: Done) = ok(done, phase == Phase.HOVER || !enabled, "Not hovering.") { control = enabled; cmd = null }
    override fun send(command: StickCommand) { if (!linkDown && control) { cmd = command; cmdAt = now } }
    override fun setGimbal(pitch: Double, seconds: Double) { if (!linkDown) gimbalGoal = pitch.coerceIn(-90.0, 20.0) }
    override fun setVideoMode(video: Boolean, done: Done) = ok(done, !recording, "Stop recording first.") { this.video = video; shooting = false; if (!video) photoMode = PhotoMode.SINGLE }
    override fun takePhoto(done: Done) = if (cameraSilent) { held += done; Unit } else if (cameraFault != null) done.done(cameraFault) else ok(done, !recording, "Stop recording first.") {
        when (photoMode) { PhotoMode.SINGLE -> snap(); PhotoMode.BRACKET -> repeat(3) { snap() }; PhotoMode.TIMED -> { shooting = true; nextShot = now } }
    }
    private class View(val at: Vec2, val height: Double, val heading: Double, val pitch: Double)
    private val views = HashMap<String, View>()
    /** The phone puts this here to turn a picture into a JPEG file. It returns what went wrong, or null. */
    var writer: ((Pixels, Double, Double, String) -> String?)? = null
    private fun snap() { photos += frame.toGeo(pos); add(false, 0); views[card[0].id] = View(pos, h, heading, gimbal) }
    /** Draws the pretend landscape as this photo saw it. */
    private fun draw(file: CardFile, path: String, width: Int, done: Done) { val v = views[file.id]; val w = writer
        done.done(if (v == null || w == null) "The simulator has no real videos." else w(SimScene.photo(width, width * 3 / 4, v.heading, v.pitch, v.at, v.height), wrapDeg(v.heading), v.pitch, path)) }
    private var made = 0
    private fun add(video: Boolean, sec: Int) { val n = (++made).toString().padStart(4, '0'); card.add(0, CardFile(n, if (video) "DJI_$n.MP4" else "DJI_$n.JPG", "", if (video) sec * 12_000_000L else 5_400_000L, video, sec)) }
    override fun startVideo(done: Done) = ok(done, !recording, "Already recording.") { video = true; recording = true; recordStart = now }
    override fun stopVideo(done: Done) = ok(done, recording, "Not recording.") { recording = false; add(true, ((now - recordStart) / 1000).toInt()) }
    override fun lockExposure(locked: Boolean, done: Done) = ok(done, true, "") {}

    private fun list(vararg v: Pair<String, String>) = v.map { Choice(it.first, it.second) }
    override var options: Map<Setting, SettingState> = mapOf(
        Setting.EXPOSURE_MODE to SettingState("AUTO", list("AUTO" to "Auto", "MANUAL" to "Manual")),
        Setting.EXPOSURE_VALUE to SettingState("0", (-6..6).map { val t = it / 2.0; Choice("$it", if (it > 0) "+$t" else "$t") }),
        Setting.ISO to SettingState("100", listOf("100", "200", "400", "800", "1600", "3200").map { Choice(it, it) }),
        Setting.SHUTTER to SettingState("500", listOf("2000", "1000", "500", "250", "120", "60", "30").map { Choice(it, "1/$it") }),
        Setting.WHITE_BALANCE to SettingState("AUTO", list("AUTO" to "Auto", "SUNNY" to "Sunny", "CLOUDY" to "Cloudy", "56" to "5600 K")),
        Setting.ZOOM to SettingState("1", list("1" to "1×", "2" to "2×", "4" to "4×")),
        Setting.VIDEO_SIZE to SettingState("4K30", list("4K30" to "4K 30 fps", "4K24" to "4K 24 fps", "2.7K60" to "2.7K 60 fps", "1080P60" to "1080p 60 fps")),
        Setting.PHOTO_FORMAT to SettingState("JPEG", list("JPEG" to "JPEG", "RAW_AND_JPEG" to "JPEG + RAW")),
        Setting.PHOTO_SHAPE to SettingState("RATIO_4_3", list("RATIO_4_3" to "4:3", "RATIO_16_9" to "16:9")),
        Setting.INTERVAL to SettingState("2", listOf("2", "3", "5", "7", "10", "15", "20", "30", "60").map { Choice(it, "$it s") }),
        Setting.SUBTITLES to SettingState("off"), Setting.ANTI_FLICKER to SettingState("AUTO", list("AUTO" to "Auto", "60" to "60 Hz", "50" to "50 Hz")),
        Setting.FORMAT_CARD to SettingState(""), Setting.RESET_CAMERA to SettingState(""), Setting.LOW_BATTERY to SettingState("20", listOf("15", "20", "25", "30", "40", "50").map { Choice(it, "$it%") }),
        Setting.SMART_RETURN to SettingState("on"), Setting.FRONT_LIGHT to SettingState("on"), Setting.PROP_GUARD to SettingState("off"), Setting.LANDING_CHECK to SettingState("on"), Setting.BEEP to SettingState("off"), Setting.COMPASS to SettingState(""), Setting.IMU to SettingState(""),
        Setting.GIMBAL_MODE to SettingState("FOLLOW", list("FOLLOW" to "Follow", "FPV" to "FPV")), Setting.GIMBAL_UP to SettingState("off"), Setting.GIMBAL_SPEED to SettingState("30", listOf("10", "20", "30", "50", "80").map { Choice(it, it) }), Setting.GIMBAL_CALIBRATE to SettingState(""),
        Setting.STICK_MODE to SettingState("STYLE_2", list("STYLE_1" to "Mode 1", "STYLE_2" to "Mode 2", "STYLE_3" to "Mode 3")), Setting.PAIR to SettingState(""),
        Setting.BAND to SettingState("DUAL", list("DUAL" to "Automatic", "2.4" to "2.4 GHz", "5.8" to "5.8 GHz")), Setting.CHANNEL_MODE to SettingState("AUTO", list("AUTO" to "Automatic", "MANUAL" to "Manual")),
    ); private set
    private val original = options
    override val info = listOf(Info("Aircraft", "Simulated Mini 2"), Info("Firmware", "Simulator"))
    override fun readOptions() = Unit
    override fun change(setting: Setting, value: String, done: Done) = ok(done, setting in options, "Not available.") {
        when (setting) {
            Setting.FORMAT_CARD -> card.clear()
            Setting.RESET_CAMERA -> options = options + original.filterKeys { it.page == Page.CAMERA }
            else -> if (setting.kind != OptionKind.ACTION) options = options + (setting to options.getValue(setting).copy(value = value))
        }
    }
    override fun setPhotoMode(mode: PhotoMode, done: Done) = ok(done, !recording, "Stop recording first.") { video = false; photoMode = mode; shooting = false }
    override fun stopPhotos(done: Done) = ok(done, true, "") { shooting = false }
    override fun meterAt(x: Double, y: Double, done: Done) = ok(done, true, "") {}
    override val gallery = object : Gallery {
        override fun open(reply: FilesReply) = if (cardSilent) Unit else if (cardGhost) reply.reply(listOf(CardFile("0", "DJI_0000.jpg", "", 0, false, 0)), null) else reply.reply(card.toList(), if (linkDown) "Not connected." else null)
        override fun thumbnail(file: CardFile, path: String, done: Done) = draw(file, path, 160, done)
        override fun preview(file: CardFile, path: String, done: Done) = draw(file, path, 800, done)
        override fun download(file: CardFile, path: String, progress: PartDone, done: Done) = draw(file, path, 1200, done)
        override fun play(file: CardFile, done: Done) = done.done("The simulator has no real videos.")
        override fun stopPlaying(done: Done) = done.done(null)
        override fun cancelDownload() = Unit
        override fun delete(files: List<CardFile>, done: Done) { card.removeAll(files.toSet()); done.done(null) }
        override fun close(done: Done) = done.done(null)
    }
}
