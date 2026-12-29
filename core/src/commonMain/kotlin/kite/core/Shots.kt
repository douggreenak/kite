package kite.core

import kotlin.math.*

/** DJI Fly's automatic moves. The Mini 2 has no way for other apps to start its own, so Kite flies the same shapes. */
enum class QuickShot(val title: String, val note: String) {
    DRONIE("Dronie", "Flies backward and up, facing the subject"),
    ROCKET("Rocket", "Climbs straight up, looking down"),
    CIRCLE("Circle", "Flies once around the subject"),
    HELIX("Helix", "Spirals up and away around the subject"),
    BOOMERANG("Boomerang", "Flies an oval around the subject, up and back"),
}

enum class Panorama(val title: String, val note: String, val aims: List<Pair<Double, Double>>) {
    // Turn from where the drone was facing, and camera tilt, for each photo.
    VERTICAL("Vertical", "4 photos, from the horizon to the ground", listOf(-5.0, -30.0, -55.0, -80.0).map { 0.0 to it }),
    WIDE("Wide", "9 photos ahead", listOf(-10.0, -35.0, -60.0).flatMap { p -> listOf(-45.0, 0.0, 45.0).map { it to p } }),
    HALF("180°", "21 photos, side to side", listOf(-5.0, -30.0, -55.0).flatMap { p -> (-3..3).map { it * 30.0 to p } }),
    SPHERE("Sphere", "26 photos, all round and down", (0..7).map { it * 45.0 to 0.0 } + (0..7).map { it * 45.0 to -30.0 } + (0..7).map { it * 45.0 to -60.0 } + listOf(0.0 to -90.0, 90.0 to -90.0)),
}

/** Photos taken slowly and played back fast. The camera moves gently, or not at all. */
enum class Hyperlapse(val title: String, val note: String) {
    STILL("Still", "Hovers in one place while clouds, traffic or shadows move"),
    CIRCLE("Circle", "Drifts all the way round the subject"),
    FORWARD("Forward", "Drifts the way the drone is facing"),
    RISE("Rise", "Climbs slowly");
    companion object {
        /** Seconds between photos. The Mini 2 needs about two to save each one. */
        const val EVERY = 2.5
        /** Pictures in each second of the finished video. */
        const val RATE = 25
        val lengths = listOf(3, 5, 8)
    }
}

/** A move that Kite flies by itself: what it is, and everything needed to check that it fits. */
class ShotPlan internal constructor(val quick: QuickShot?, val panorama: Panorama?, val subject: GeoPoint?, val size: Double, val problem: String?, val space: String, internal val start: Vec2, internal val startHeight: Double, val hyper: Hyperlapse? = null, /** Photos in a hyperlapse. */ val frames: Int = 0) {
    val title: String get() = quick?.title ?: hyper?.let { it.title + " hyperlapse" } ?: (panorama!!.title + " panorama")

    companion object {
        /** The ground in the middle of the picture, or null when the camera points too close to the horizon. */
        fun subject(t: Telemetry): GeoPoint? {
            val at = t.position ?: return null
            if (t.gimbalPitch > -5) return null
            val d = t.height / tan(min(89.0, -t.gimbalPitch) * PI / 180)
            if (d > 80) return null
            return LocalFrame(at).toGeo(headingVector(t.heading) * d)
        }

        /** [size] is how far the move goes, in metres. [words] turns metres into the pilot's units. */
        fun quick(q: QuickShot, size: Double, t: Telemetry, limits: Limits, words: (Double) -> String): ShotPlan {
            val at = t.position; val subject = if (q == QuickShot.ROCKET) at else subject(t)
            if (at == null || subject == null) return ShotPlan(q, null, null, size, if (at == null) "Waiting for GPS." else "Tilt the camera down until your subject is in the middle of the picture.", "", Vec2(0.0, 0.0), t.height)
            var r = LocalFrame(subject).toLocal(at)
            val near = q != QuickShot.ROCKET && r.length < 5
            if (r.length < 0.1) r = headingVector(t.heading) * -0.1
            val p = ShotPath(q, r, t.height, size); val top = (0..60).maxOf { p.at(it / 60.0).second }
            // The aircraft's own limits are measured from home.
            val home = t.home?.let { LocalFrame(subject).toLocal(it) } ?: r
            val far = (0..60).maxOf { (p.at(it / 60.0).first - home).length }; val wide = (0..60).maxOf { p.at(it / 60.0).first.length }
            val problem = when {
                near -> "Too close to your subject. Move back to at least ${words(5.0)}."
                t.height < 3 -> "Climb to at least ${words(3.0)} first."
                top > limits.maxHeight -> "This would climb to ${words(top)}, above your ${words(limits.maxHeight)} limit."
                far > limits.maxDistance -> "This would go beyond your ${words(limits.maxDistance)} distance limit."
                else -> null
            }
            val space = when (q) {
                QuickShot.ROCKET -> "Needs clear sky up to ${words(top)}."
                QuickShot.DRONIE -> "Needs clear air ${words(size)} behind the drone, up to ${words(top)} high."
                QuickShot.CIRCLE -> "Needs clear air all round your subject, ${words(wide)} out."
                else -> "Needs clear air all round your subject, ${words(wide)} out and up to ${words(top)} high."
            }
            return ShotPlan(q, null, subject, size, problem, space, r, t.height)
        }

        /** [size] is how far it drifts in metres, and [seconds] how long the finished video is. */
        fun hyper(k: Hyperlapse, size: Double, seconds: Int, t: Telemetry, limits: Limits, words: (Double) -> String): ShotPlan {
            val at = t.position; val subject = if (k == Hyperlapse.CIRCLE) subject(t) else at; val n = seconds * Hyperlapse.RATE; val min = ceil(n * Hyperlapse.EVERY / 60).toInt()
            if (at == null || subject == null) return ShotPlan(null, null, null, size, if (at == null) "Waiting for GPS." else "Tilt the camera down until your subject is in the middle of the picture.", "", Vec2(0.0, 0.0), t.height, k, n)
            val r = LocalFrame(subject).toLocal(at); val p = HyperPath(k, r, t.height, size, t.heading); val home = t.home?.let { LocalFrame(subject).toLocal(it) } ?: r
            val top = p.at(1.0).second; val far = (0..60).maxOf { (p.at(it / 60.0).first - home).length }
            val problem = when {
                t.height < 2 -> "Climb above head height first."
                k == Hyperlapse.CIRCLE && r.length < 5 -> "Too close to your subject. Move back to at least ${words(5.0)}."
                top > limits.maxHeight -> "This would climb to ${words(top)}, above your ${words(limits.maxHeight)} limit."
                far > limits.maxDistance -> "This would go beyond your ${words(limits.maxDistance)} distance limit."
                // Leave enough to fly home afterwards.
                t.flightLeft in 1 until min * 60 + 240 -> "The battery will not last. This takes about $min minutes."
                t.photosLeft in 0 until n -> "The memory card has room for ${t.photosLeft} photos, and this takes $n."
                else -> null
            }
            val space = when (k) { Hyperlapse.STILL -> "The drone stays where it is."; Hyperlapse.CIRCLE -> "Needs clear air all round your subject, ${words(r.length)} out."; Hyperlapse.FORWARD -> "Needs clear air for ${words(size)} ahead."; Hyperlapse.RISE -> "Needs clear sky up to ${words(top)}." }
            return ShotPlan(null, null, subject, size, problem, "$space It takes about $min minutes and $n photos.", r, t.height, k, n)
        }

        fun panorama(p: Panorama, t: Telemetry): ShotPlan = ShotPlan(null, p, t.position, 0.0, when { t.position == null -> "Waiting for GPS."; t.height < 2 -> "Climb above head height first."; else -> null },
            "${p.note}. The drone stays in one place and turns. It takes about ${(p.aims.size * 4.5 / 60).let { if (it < 1.0) "a minute" else "${it.roundToInt()} minutes" }}.", Vec2(0.0, 0.0), t.height)
    }
}

/** The shape of each move around a subject at the origin. [at] takes 0 to 1 and gives a place and a height. */
internal class ShotPath(private val q: QuickShot, private val r0: Vec2, private val h0: Double, private val size: Double) {
    private val r = r0.length; private val from = atan2(r0.n, r0.e)
    fun at(s: Double): Pair<Vec2, Double> {
        val k = s.coerceIn(0.0, 1.0); val out = (1 - cos(2 * PI * k)) / 2
        fun ring(turn: Double, radius: Double) = Vec2(cos(from + turn) * radius, sin(from + turn) * radius)
        return when (q) {
            QuickShot.ROCKET -> r0 to h0 + size * k
            QuickShot.DRONIE -> r0 * ((r + size * k) / r) to h0 + size * 0.6 * k
            QuickShot.CIRCLE -> ring(2 * PI * k, r) to h0
            QuickShot.HELIX -> ring(2 * PI * k, r + size * k) to h0 + size * 0.5 * k
            QuickShot.BOOMERANG -> ring(2 * PI * k, r + size * out) to h0 + size * 0.4 * out
        }
    }
    val returns get() = q == QuickShot.DRONIE || q == QuickShot.ROCKET || q == QuickShot.HELIX
    val length: Double get() = (0 until 200).sumOf { val a = at(it / 200.0); val b = at((it + 1) / 200.0); hypot((b.first - a.first).length, b.second - a.second) }
}

/** The slow drift of a hyperlapse, around a subject at the origin. */
internal class HyperPath(private val k: Hyperlapse, private val r: Vec2, private val h: Double, private val size: Double, heading: Double) {
    private val ahead = headingVector(heading); private val from = atan2(r.n, r.e)
    fun at(s: Double): Pair<Vec2, Double> = when (k) { Hyperlapse.STILL -> r to h; Hyperlapse.FORWARD -> r + ahead * (size * s) to h; Hyperlapse.RISE -> r to h + size * s; Hyperlapse.CIRCLE -> Vec2(cos(from + 2 * PI * s), sin(from + 2 * PI * s)) * r.length to h }
}

/** Flies one [ShotPlan], ten times a second, with the same safety checks as a mission. It never carries on after being stopped. */
class ShotEngine(val plan: ShotPlan, private val limits: Limits) {
    enum class Stage { READY, SETTLING, MOVING, RETURNING, DONE }
    var stage = Stage.READY; private set
    var reason: String? = null; private set
    var photos = 0; private set
    val total: Int get() = plan.panorama?.aims?.size ?: plan.frames
    val running: Boolean get() = stage != Stage.READY && stage != Stage.DONE
    /** True from the moment recording is asked for until it is told to stop. */
    var filming = false; private set
    val fraction: Double get() = if (total > 0) photos.toDouble() / total else if (stage == Stage.RETURNING || stage == Stage.DONE) 1.0 else s

    private val frame = LocalFrame(plan.subject!!)
    private val path = plan.quick?.let { ShotPath(it, plan.start, plan.startHeight, plan.size) }
    private val length = path?.length ?: 1.0
    private var s = 0.0; private var speed = 0.0; private var last = 0L; private var since = 0L; private var behind = 0L
    private var north = 0.0; private var steady = 0L; private var aimedAt = 0L; private var shotAt = 0L; private var gimbalAt = 0L
    private var heading = 0.0
    private var slow: HyperPath? = null
    private var away = Vec2(0.0, 0.0); private var top = 0.0

    fun start(now: Long, t: Telemetry) { stage = Stage.SETTLING; last = now; since = now; behind = now; aimedAt = now; north = t.heading; heading = t.heading; slow = plan.hyper?.let { HyperPath(it, plan.start, plan.startHeight, plan.size, t.heading) } }
    fun stop(why: String): List<Effect> { if (stage == Stage.DONE) return emptyList(); stage = Stage.DONE; reason = why; val f = filming; filming = false; return listOf(Effect.ReleaseControl) + if (f) listOf(Effect.StopVideo) else emptyList() }

    fun tick(now: Long, t: Telemetry): Tick {
        if (!running) return Tick(null, emptyList())
        problem(now, t)?.let { return Tick(null, stop(it)) }
        val dt = ((now - last) / 1000.0).coerceIn(0.0, 0.5); last = now
        val fx = ArrayList<Effect>(); val pos = frame.toLocal(t.position!!)
        val c = if (path != null) move(path, now, t, pos, dt, fx) else if (slow != null) drift(slow!!, now, t, pos, dt, fx) else look(now, t, pos, fx)
        return Tick(if (running) c else null, fx)
    }

    private fun problem(now: Long, t: Telemetry): String? = when {
        !t.connected || now - t.updatedAt > 1500 -> "Lost contact with the aircraft."
        t.sticksMoved -> "You took control."
        t.automatic -> "The aircraft started landing or returning home."
        !t.flying -> "The aircraft is no longer flying."
        t.position == null || !t.gpsGood -> "GPS is too weak."
        t.battery <= 20 -> "Battery is at ${t.battery}%."
        t.height > limits.maxHeight + 5 -> "Above your height limit."
        (t.distanceHome ?: 0.0) > limits.maxDistance + 25 -> "Beyond your distance limit."
        t.windWarning -> "The aircraft reports strong wind."
        now - behind > 8000 -> "The aircraft is not keeping up. It may be too windy."
        else -> null
    }

    private fun move(p: ShotPath, now: Long, t: Telemetry, pos: Vec2, dt: Double, fx: MutableList<Effect>): StickCommand {
        // Face the subject. Straight above it there is no direction to face, so keep the last one.
        if (plan.quick != QuickShot.ROCKET && pos.length > 1) heading = (pos * -1.0).bearing()
        if (now - gimbalAt >= 500) { gimbalAt = now; fx += Effect.Gimbal(if (plan.quick == QuickShot.ROCKET) -90.0 else -atan2(t.height, max(0.5, pos.length)) * 180 / PI) }
        if (stage == Stage.SETTLING) {
            behind = now
            if (!filming) { filming = true; fx += Effect.StartVideo }
            if (now - since > 6000 && !t.recording) { fx += stop("Recording did not start."); return hold(p.at(0.0), pos, t) }
            if (now - since > 2500 && t.recording) stage = Stage.MOVING
            return hold(p.at(0.0), pos, t)
        }
        val back = stage == Stage.RETURNING
        val goal = if (back) away + (plan.start - away) * s to top + (plan.startHeight - top) * s else p.at(s)
        val whole = if (back) hypot((plan.start - away).length, plan.startHeight - top).coerceAtLeast(0.1) else length
        val off = hypot((goal.first - pos).length, goal.second - t.height)
        if (off < 5) behind = now
        val left = (1 - s) * whole
        // Wait for the aircraft when it falls behind, rather than letting it cut the corner.
        val want = if (off > 4) 0.0 else min(if (back) 6.0 else 4.0, sqrt(2 * left) + 0.2)
        speed = if (want > speed) min(want, speed + dt) else max(want, speed - 3 * dt)
        val next = (s + speed * dt / whole).coerceAtMost(1.0)
        val then = if (back) away + (plan.start - away) * next to top + (plan.startHeight - top) * next else p.at(next)
        val lead = if (dt > 0) (then.first - goal.first) * (1 / dt) to (then.second - goal.second) / dt else Vec2(0.0, 0.0) to 0.0
        s = next
        if (s >= 1.0 && off < 1.5) {
            if (!back && p.returns) { stage = Stage.RETURNING; filming = false; fx += Effect.StopVideo; away = pos; top = t.height; s = 0.0; speed = 0.0 }
            else fx += stop("${plan.title} done.")
        }
        return hold(then, pos, t, lead.first, lead.second)
    }

    private fun hold(goal: Pair<Vec2, Double>, pos: Vec2, t: Telemetry, lead: Vec2 = Vec2(0.0, 0.0), leadUp: Double = 0.0): StickCommand {
        val d = (goal.first - pos) * 0.6; val fix = if (d.length > 2) d * (2 / d.length) else d; val v = lead + fix
        return StickCommand(v.n, v.e, (leadUp + 0.8 * (goal.second - t.height)).coerceIn(-3.0, 4.0), heading)
    }

    /** Moves at one gentle speed, taking photos at even times. */
    private fun drift(p: HyperPath, now: Long, t: Telemetry, pos: Vec2, dt: Double, fx: MutableList<Effect>): StickCommand {
        if (plan.hyper == Hyperlapse.CIRCLE) { if (pos.length > 1) heading = (pos * -1.0).bearing(); if (now - gimbalAt >= 1000) { gimbalAt = now; fx += Effect.Gimbal(-atan2(t.height, max(0.5, pos.length)) * 180 / PI) } }
        val goal = p.at(s); val off = hypot((goal.first - pos).length, goal.second - t.height); if (off < 4) behind = now
        // Give the camera time to change mode, and the aircraft time to settle.
        if (stage == Stage.SETTLING) { if (now - since > 3000 && off < 1.5) stage = Stage.MOVING; return hold(goal, pos, t) }
        val every = Hyperlapse.EVERY * 1000; val next = if (off > 3) s else (s + dt * 1000 / (every * (total - 1))).coerceAtMost(1.0); val then = p.at(next)
        val lead = if (dt > 0) (then.first - goal.first) * (1 / dt) to (then.second - goal.second) / dt else Vec2(0.0, 0.0) to 0.0; s = next
        // Where it is decides, not the clock, so that a gust does not make the video jump.
        if (photos < total && s * (total - 1) >= photos - 1e-6 && now - shotAt >= every * 0.8) { fx += Effect.Photo; photos++; shotAt = now }
        if (photos == total && now - shotAt > 2500) fx += stop("${plan.title} done. $photos photos saved.")
        return hold(then, pos, t, lead.first, lead.second)
    }

    /** Turns to each aim in turn and takes a photo once everything is still. */
    private fun look(now: Long, t: Telemetry, pos: Vec2, fx: MutableList<Effect>): StickCommand {
        stage = Stage.MOVING
        if ((pos).length < 3) behind = now
        val here = Vec2(0.0, 0.0) to plan.startHeight
        val aims = plan.panorama!!.aims
        val (turn, pitch) = aims[min(photos, aims.size - 1)]
        heading = wrapDeg(north + turn)
        if (photos == aims.size) { if (now - shotAt > 2500) { fx += Effect.Gimbal(0.0); fx += stop("Panorama done. $photos photos saved.") }; return hold(here, pos, t) }
        if (now - shotAt < 2500 && photos > 0) { heading = wrapDeg(north + aims[photos - 1].first); return hold(here, pos, t) }
        if (gimbalAt < shotAt || gimbalAt == 0L) { gimbalAt = now; aimedAt = now; fx += Effect.Gimbal(pitch) }
        val still = abs(wrapDeg(heading - t.heading)) < 4 && abs(pitch - t.gimbalPitch) < 3 && t.groundSpeed < 0.6
        if (!still) steady = 0L else if (steady == 0L) steady = now
        if (steady != 0L && now - steady > 600) { fx += Effect.Photo; photos++; shotAt = now; steady = 0L }
        else if (now - aimedAt > 15_000) fx += stop("The aircraft could not hold still. It may be too windy.")
        return hold(here, pos, t)
    }
}
