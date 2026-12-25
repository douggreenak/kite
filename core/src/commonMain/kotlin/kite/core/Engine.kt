package kite.core

import kotlin.math.*
import kotlinx.serialization.Serializable

enum class EngineState { READY, FLYING, PAUSED, FINISHED, ENDED }

/** Where a mission got to, so it can carry on after a battery swap. */
@Serializable
data class MissionProgress(val leg: Int = 0, val along: Double = 0.0, val takeoff: GeoPoint? = null)

sealed class Effect {
    data object Photo : Effect()
    data object StartVideo : Effect()
    data object StopVideo : Effect()
    data object LockExposure : Effect()
    data class Gimbal(val pitch: Double) : Effect()
    data object ReleaseControl : Effect()
    data object ReturnHome : Effect()
}

data class Tick(val command: StickCommand?, val effects: List<Effect>)

/**
 * Flies a route by turning telemetry into stick commands, ten times a second.
 *
 * The Mini 2 cannot store a route, so this runs on the phone. It never talks to the drone directly:
 * the caller sends [Tick.command] and performs [Tick.effects]. When anything looks wrong it stops
 * commanding and gives control back, which leaves the aircraft hovering.
 */
class MissionEngine(val mission: Mission, private val limits: Limits, resumeAt: MissionProgress = MissionProgress()) {
    var state = EngineState.READY; private set
    var reason: String? = null; private set
    var photos = 0; private set

    private val frame = LocalFrame(mission.waypoints[0].position)
    private val pts = mission.waypoints.map { frame.toLocal(it.position) }
    private var leg = resumeAt.leg.coerceIn(0, max(0, pts.size - 2))
    private var along = max(0.0, resumeAt.along)
    private var transit = true
    private var travelHeight = 0.0
    private var speed = 0.0
    private var sincePhoto = Double.POSITIVE_INFINITY
    private var actionsDone = false
    private var hoverUntil = 0L
    private var alignUntil = 0L
    private var gimbal: Double? = null
    private var exposureLocked = false
    private var last = 0L
    private var wrongWaySince = 0L
    private var bestLeft = Double.POSITIVE_INFINITY
    private var bestAt = 0L

    val progress: MissionProgress get() = MissionProgress(leg, along)
    val fraction: Double get() {
        val total = mission.length
        if (total <= 0) return if (state == EngineState.FINISHED) 1.0 else 0.0
        if (state == EngineState.FINISHED) return 1.0
        val done = pts.take(leg + 1).zipWithNext { a, b -> (b - a).length }.sum() + along
        return (done / total).coerceIn(0.0, 1.0)
    }

    /** Starts, or carries on after a pause. The aircraft flies back to where it left the route first. */
    fun start(now: Long, t: Telemetry) {
        if (state != EngineState.READY && state != EngineState.PAUSED) return
        state = EngineState.FLYING; reason = null
        transit = true; speed = 0.0; last = now; gimbal = null; wrongWaySince = 0
        alignUntil = 0; bestLeft = Double.POSITIVE_INFINITY; bestAt = now
        travelHeight = max(t.height, resumePoint().second)
    }

    fun pause(why: String): List<Effect> {
        if (state != EngineState.FLYING) return emptyList()
        state = EngineState.PAUSED; reason = why; speed = 0.0
        return listOf(Effect.ReleaseControl)
    }

    fun end(why: String): List<Effect> {
        if (state == EngineState.FINISHED || state == EngineState.ENDED) return emptyList()
        state = EngineState.ENDED; reason = why
        return listOf(Effect.ReleaseControl)
    }

    private fun resumePoint(): Pair<Vec2, Double> {
        val a = pts[leg]; val b = pts.getOrElse(leg + 1) { a }
        val len = (b - a).length; val k = if (len > 0) (along / len).coerceIn(0.0, 1.0) else 0.0
        val ha = mission.waypoints[leg].height; val hb = mission.waypoints.getOrElse(leg + 1) { mission.waypoints[leg] }.height
        return a + (b - a) * k to ha + (hb - ha) * k
    }

    fun tick(now: Long, t: Telemetry): Tick {
        if (state != EngineState.FLYING) return Tick(null, emptyList())
        guard(now, t)?.let { return Tick(null, it) }
        val dt = ((now - last) / 1000.0).coerceIn(0.0, 0.5); last = now
        val fx = ArrayList<Effect>()
        val pos = frame.toLocal(t.position!!)
        val cmd = if (transit) transit(t, pos, dt, fx) else follow(now, t, pos, dt, fx)
        if (state != EngineState.FLYING) return Tick(null, fx)
        wrongWay(now, t, cmd)?.let { return Tick(null, fx + it) }
        return Tick(cmd, fx)
    }

    private fun guard(now: Long, t: Telemetry): List<Effect>? = when {
        !t.connected || now - t.updatedAt > 1500 -> pause("Lost contact with the aircraft.")
        t.sticksMoved -> pause("You took control.")
        t.automatic -> end("The aircraft started landing or returning home.")
        !t.flying -> end("The aircraft is no longer flying.")
        t.position == null || !t.gpsGood -> pause("GPS is too weak.")
        t.battery <= limits.missionReserve -> { val e = end("Battery is at ${t.battery}%. Returning home."); e + Effect.ReturnHome }
        t.height > limits.maxHeight + 5 -> pause("Above your height limit.")
        (t.distanceHome ?: 0.0) > limits.maxDistance + 25 -> pause("Beyond your distance limit.")
        t.windWarning -> pause("The aircraft reports strong wind.")
        else -> null
    }

    /** Catches a swapped axis, bad compass or overpowering wind. */
    private fun wrongWay(now: Long, t: Telemetry, c: StickCommand): List<Effect>? {
        val want = Vec2(c.east, c.north); val got = Vec2(t.east, t.north)
        val bad = want.length > 1.5 && got.length > 1.0 && (want dot got) < 0.35 * want.length * got.length
        if (!bad) { wrongWaySince = 0; return null }
        if (wrongWaySince == 0L) wrongWaySince = now
        return if (now - wrongWaySince > 2000) pause("The aircraft is not going where it was told. Land and check the compass.") else null
    }

    private fun stalled(now: Long, left: Double): Boolean {
        if (left < bestLeft - 0.5) { bestLeft = left; bestAt = now }
        return now - bestAt > 20_000
    }

    /** Climb, cross, then come down, so the aircraft never cuts through a hill or tree line on a slant. */
    private fun transit(t: Telemetry, pos: Vec2, dt: Double, fx: MutableList<Effect>): StickCommand {
        val (goal, h) = resumePoint()
        val d = goal - pos; val away = d.length
        val close = away < 1.5
        val targetH = if (close) h else travelHeight
        val climbing = !close && t.height < travelHeight - 1.5
        val want = if (climbing) 0.0 else min(6.0, 0.6 * away)
        speed = ramp(speed, want, dt)
        val wp = mission.waypoints.getOrElse(leg + 1) { mission.waypoints[leg] }
        setGimbal(wp.gimbalPitch, fx)
        if (close && abs(t.height - h) < 1.0) {
            transit = false; actionsDone = leg > 0 || along > 0; bestLeft = Double.POSITIVE_INFINITY; bestAt = last
            sincePhoto = Double.POSITIVE_INFINITY
        } else if (stalled(last, away + abs(t.height - targetH))) fx += pause("The aircraft is not making progress. It may be too windy.")
        val v = if (away > 0.05) d * (speed / away) else Vec2(0.0, 0.0)
        val hdg = if (away > 5) d.bearing() else legHeading(leg, t.heading)
        return StickCommand(v.n, v.e, climb(targetH - t.height), hdg)
    }

    private fun follow(now: Long, t: Telemetry, pos: Vec2, dt: Double, fx: MutableList<Effect>): StickCommand {
        // The first point's own actions happen before leaving it.
        if (!actionsDone) {
            actionsDone = true
            act(mission.waypoints[leg], now, fx)
        }
        val a = pts[leg]
        if (now < hoverUntil) return hold(a, mission.waypoints[leg].height, pos, t)
        if (leg + 1 >= pts.size) { finish(fx); return hold(a, t.height, pos, t) }
        val wa = mission.waypoints[leg]; val wb = mission.waypoints[leg + 1]; val b = pts[leg + 1]
        val len = (b - a).length
        val dir = if (len > 0.01) (b - a) * (1 / len) else Vec2(0.0, 0.0)
        val at = (pos - a) dot dir
        val hdg = legHeading(leg, t.heading)
        setGimbal(wb.gimbalPitch, fx)

        // Photo lines need the camera pointing the right way before they start.
        if (wb.photoSpacing != null && at < 1.0 && speed < 0.5) {
            if (alignUntil == 0L) alignUntil = now + 8000
            val ready = abs(wrapDeg(hdg - t.heading)) < 8 && abs(wb.gimbalPitch - t.gimbalPitch) < 3
            if (!ready && now < alignUntil) return hold(a, wa.height, pos, t).copy(heading = hdg)
        }
        val moved = max(along, at.coerceIn(0.0, len))
        if (wb.photoSpacing != null) {
            sincePhoto += moved - along
            if (sincePhoto >= wb.photoSpacing - 1e-6) {
                if (!exposureLocked) { exposureLocked = true; fx += Effect.LockExposure }
                fx += Effect.Photo; photos++
                sincePhoto = if (sincePhoto.isInfinite()) 0.0 else sincePhoto - wb.photoSpacing
            }
        }
        along = moved

        val left = len - at
        val k = if (len > 0.01) (at / len).coerceIn(0.0, 1.0) else 1.0
        val h = wa.height + (wb.height - wa.height) * k
        val dh = h - t.height
        val exit = exitSpeed(leg)
        if ((left < 1.0 || (exit > 1 && left < 0)) && abs(wb.height - t.height) < 1.5) {
            leg++; along = 0.0; alignUntil = 0; bestLeft = Double.POSITIVE_INFINITY; bestAt = now
            val next = mission.waypoints.getOrNull(leg + 1)
            if (wb.photoSpacing == null || next?.photoSpacing == null) sincePhoto = Double.POSITIVE_INFINITY
            act(wb, now, fx)
            if (leg + 1 >= pts.size && now >= hoverUntil) finish(fx)
            return hold(b, wb.height, pos, t, if (exit > 1) dir * speed else Vec2(0.0, 0.0))
        }
        if (stalled(now, abs(left) + abs(dh))) fx += pause("The aircraft is not making progress. It may be too windy.")

        val off = pos - a - dir * at
        var want = min(wb.speed, sqrt(exit * exit + 2 * ACCEL * max(0.0, left - 0.5)) + 0.3)
        // Slow right down when off the line or at the wrong height instead of flying a sloppy route.
        if (off.length > 4 || abs(dh) > 4) want = min(want, 1.0)
        speed = ramp(speed, if (left < 0) 0.0 else want, dt)
        val fix = off * -0.6
        val fixCapped = if (fix.length > 2) fix * (2 / fix.length) else fix
        val back = if (left < 0) dir * max(-1.5, left) else Vec2(0.0, 0.0)
        val v = dir * speed + fixCapped + back
        val slope = if (len > 0.01) (wb.height - wa.height) / len * speed else 0.0
        return StickCommand(v.n, v.e, climb(dh, slope), hdg)
    }

    private fun exitSpeed(i: Int): Double {
        val b = mission.waypoints[i + 1]; val c = mission.waypoints.getOrNull(i + 2) ?: return 0.0
        if (b.actions.isNotEmpty() || (b.photoSpacing == null) != (c.photoSpacing == null)) return 0.0
        val u = pts[i + 1] - pts[i]; val v = pts[i + 2] - pts[i + 1]
        if (u.length < 0.5 || v.length < 0.5) return 0.0
        val turn = acos(((u dot v) / (u.length * v.length)).coerceIn(-1.0, 1.0)) * 180 / PI
        return if (turn < 10) min(b.speed, c.speed) else if (turn < 45) min(1.5, min(b.speed, c.speed)) else 0.0
    }

    private fun legHeading(i: Int, now: Double): Double {
        val b = mission.waypoints.getOrNull(i + 1) ?: return mission.waypoints[i].heading ?: now
        b.heading?.let { return it }
        val d = pts[i + 1] - pts[i]
        return if (d.length > 0.5) d.bearing() else now
    }

    private fun act(w: Waypoint, now: Long, fx: MutableList<Effect>) {
        for (x in w.actions) when (x) {
            WaypointAction.TAKE_PHOTO -> { fx += Effect.Photo; photos++; hoverUntil = max(hoverUntil, now + 2000) }
            WaypointAction.START_VIDEO -> { fx += Effect.StartVideo; hoverUntil = max(hoverUntil, now + 1000) }
            WaypointAction.STOP_VIDEO -> fx += Effect.StopVideo
            WaypointAction.HOVER_5S -> hoverUntil = max(hoverUntil, now + 5000)
        }
    }

    private fun finish(fx: MutableList<Effect>) {
        state = EngineState.FINISHED; reason = "Mission complete."
        fx += Effect.ReleaseControl
        if (mission.finish == FinishAction.RETURN_HOME) fx += Effect.ReturnHome
    }

    private fun setGimbal(p: Double, fx: MutableList<Effect>) { if (gimbal != p) { gimbal = p; fx += Effect.Gimbal(p) } }

    private fun hold(at: Vec2, h: Double, pos: Vec2, t: Telemetry, carry: Vec2 = Vec2(0.0, 0.0)): StickCommand {
        if (carry.length == 0.0) speed = 0.0
        val d = (at - pos) * 0.6; val c = if (d.length > 1.5) d * (1.5 / d.length) else d
        val v = if (carry.length > 0) carry else c
        return StickCommand(v.n, v.e, climb(h - t.height), legHeading(leg, t.heading))
    }

    private fun ramp(v: Double, want: Double, dt: Double) = if (want > v) min(want, v + ACCEL * dt) else max(want, v - 2 * ACCEL * dt)
    private fun climb(dh: Double, feed: Double = 0.0) = (0.8 * dh + feed).coerceIn(-1.5, 2.0)

    private companion object { const val ACCEL = 1.5 }
}
