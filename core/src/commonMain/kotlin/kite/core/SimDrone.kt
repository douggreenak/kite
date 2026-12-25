package kite.core

import kotlin.math.*

/** A pretend Mini 2 for trying the app and testing missions. Faults can be switched on. */
class SimDrone(start: GeoPoint) : DroneLink {
    var windNorth = 0.0; var windEast = 0.0
    var linkDown = false
    var weakGps = false
    var swappedAxes = false
    var sticksMoved = false
    /** Speeds the pilot asks for with the real sticks: east, north and up. Ignored while the app has control, as on the Mini 2. */
    var pilot = Vec2(0.0, 0.0); var pilotUp = 0.0
    override var buttons: ButtonListener? = null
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

    private enum class Phase { GROUND, TAKEOFF, HOVER, HOME, LAND }

    override var telemetry = Telemetry(); private set

    override fun poll(now: Long) {
        if (this.now == 0L) this.now = now
        var left = (now - this.now).coerceIn(0, 2000); this.now = now
        while (left > 0) { val s = min(left, 50); step(s / 1000.0); left -= s }
        if (linkDown) return
        telemetry = Telemetry(
            connected = true, updatedAt = now, model = "Simulated Mini 2", position = frame.toGeo(pos), home = frame.toGeo(home),
            height = h, north = vel.n, east = vel.e, up = up, heading = wrapDeg(heading), gimbalPitch = gimbal,
            satellites = if (weakGps) 4 else 16, gpsGood = !weakGps, motorsOn = phase != Phase.GROUND, flying = phase != Phase.GROUND && h > 0.2,
            automatic = phase == Phase.TAKEOFF || phase == Phase.HOME || phase == Phase.LAND,
            mode = when (phase) { Phase.GROUND -> "Ready"; Phase.TAKEOFF -> "Taking off"; Phase.HOVER -> if (control) "Mission" else "Normal"; Phase.HOME -> "Returning home"; Phase.LAND -> "Landing" },
            battery = battery.roundToInt(), batteryTemp = 25.0, signal = 95, sticksMoved = sticksMoved, recording = recording,
            recordSeconds = if (recording) ((now - recordStart) / 1000).toInt() else 0, videoMode = video,
            photosLeft = 3000 - photos.size, cardReady = true,
        )
    }

    private fun step(dt: Double) {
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
            Phase.HOVER -> if (!control) { want = pilot; wantUp = pilotUp } else if (now - cmdAt < 500) cmd?.let { want = Vec2(it.east, it.north); wantUp = it.up; face = it.heading }
            Phase.GROUND -> Unit
        }
        if (swappedAxes) want = Vec2(want.n, want.e)
        want += Vec2(windEast, windNorth) * 0.08 // GPS hold cancels most of the wind
        val k = 1 - exp(-dt / 0.6)
        vel += (want - vel) * k; up += (wantUp - up) * (1 - exp(-dt / 0.3))
        pos += vel * dt; h = max(0.0, h + up * dt)
        val turn = wrapDeg(face - heading); heading += turn.coerceIn(-90 * dt, 90 * dt)
        gimbal += (gimbalGoal - gimbal).coerceIn(-60 * dt, 60 * dt)
    }

    private fun ok(d: Done, allowed: Boolean, why: String, act: () -> Unit) {
        if (linkDown) d.done("Not connected.") else if (!allowed) d.done(why) else { act(); d.done(null) }
    }
    override fun takeOff(done: Done) = ok(done, phase == Phase.GROUND, "Already flying.") { phase = Phase.TAKEOFF; home = pos }
    override fun land(done: Done) = ok(done, phase != Phase.GROUND, "Not flying.") { phase = Phase.LAND }
    override fun confirmLanding(done: Done) = done.done(null)
    override fun goHome(done: Done) = ok(done, phase != Phase.GROUND, "Not flying.") { phase = Phase.HOME }
    override fun cancelAutomatic(done: Done) = ok(done, phase != Phase.GROUND, "Not flying.") { phase = Phase.HOVER }
    override fun setHomeHere(done: Done) = ok(done, true, "") { home = pos }
    override fun applyLimits(limits: Limits, done: Done) = ok(done, true, "") { this.limits = limits }
    override fun setControl(enabled: Boolean, done: Done) = ok(done, phase == Phase.HOVER || !enabled, "Not hovering.") { control = enabled; cmd = null }
    override fun send(command: StickCommand) { if (!linkDown && control) { cmd = command; cmdAt = now } }
    override fun setGimbal(pitch: Double, seconds: Double) { if (!linkDown) gimbalGoal = pitch.coerceIn(-90.0, 20.0) }
    override fun setVideoMode(video: Boolean, done: Done) = ok(done, !recording, "Stop recording first.") { this.video = video }
    override fun takePhoto(done: Done) = ok(done, !recording, "Stop recording first.") { photos += frame.toGeo(pos) }
    override fun startVideo(done: Done) = ok(done, !recording, "Already recording.") { video = true; recording = true; recordStart = now }
    override fun stopVideo(done: Done) = ok(done, recording, "Not recording.") { recording = false }
    override fun lockExposure(locked: Boolean, done: Done) = ok(done, true, "") {}
}
