package kite.core

import kotlin.math.*

/** Speaks to the pilot, so that they can keep their eyes on the drone. Each phone supplies its own voice. */
fun interface Voice { fun say(text: String) }

/** Decides what is worth saying out loud, and says each thing once. */
internal class Announcer {
    private var last: Telemetry? = null
    private var battery = 100; private var homeAt: GeoPoint? = null
    private var lost = false; private var weakSince = 0L; private var weakSaid = false
    private var high = false; private var far = false; private var windy = false

    fun tick(now: Long, t: Telemetry, stale: Boolean, limits: Limits, say: (String) -> Unit) {
        val was = last; last = t
        if (!t.connected) { if (was?.connected == true && was.motorsOn) say("The drone is disconnected."); if (was?.connected == true) reset(); return }
        if (was == null || !was.connected) { battery = t.battery; return }
        if (t.battery > battery + 5) battery = t.battery // a fresh battery, or the first real reading

        if (stale != lost) { lost = stale; if (t.motorsOn) say(if (stale) "Signal lost." else "Signal is back.") }
        if (stale) return
        val h = t.home; val old = homeAt
        if (h != null && t.gpsGood && (old == null || distance(h, old) > 5)) { homeAt = h; say(if (old == null) "Home point recorded." else "Home point updated. Check it on the map.") }
        if (t.flying && !was.flying) say("Taking off.")
        if (!t.motorsOn && was.motorsOn) say("Landed.")
        if (t.returnCountdown > 0 && was.returnCountdown == 0) say("The battery is only just enough to get home. Returning in ${t.returnCountdown} seconds.")
        if (t.returning && !was.returning) say("Returning home.")
        if (t.landingNeedsConfirm && !was.landingNeedsConfirm) say("Check that the ground is clear, then confirm landing.")
        if (!t.motorsOn) { high = false; far = false; weakSince = 0; weakSaid = false; return }

        // Only the lowest level that was passed, so that a sudden drop is not read out three times.
        val words = when { t.battery !in 1..100 -> null; t.battery <= 10 && battery > 10 -> "Battery almost empty. Land now."; t.battery <= 20 && battery > 20 -> "Battery low. Return home now."; t.battery <= 30 && battery > 30 -> "Battery 30 percent."; else -> null }
        if (words != null) say(words); if (t.battery in 1 until battery) battery = t.battery
        val signal = if (t.uplink > 0) min(t.signal, t.uplink) else t.signal
        if (signal in 1..29) { if (weakSince == 0L) weakSince = now; if (!weakSaid && now - weakSince > 3000) { weakSaid = true; say("Weak signal. Turn the controller towards the drone.") } } else { weakSince = 0; if (signal > 45) weakSaid = false }
        val up = limits.maxHeight - t.height < 3; if (up && !high) say("Maximum height reached."); if (up || limits.maxHeight - t.height > 8) high = up
        val away = limits.maxDistance - (t.distanceHome ?: 0.0); if (away < 15 && !far) say("Maximum distance reached."); if (away < 15 || away > 30) far = away < 15
        if (t.windWarning && !windy) say("Strong wind. Fly lower and closer."); windy = t.windWarning
    }
    private fun reset() { homeAt = null; lost = false; high = false; far = false; windy = false; weakSince = 0; weakSaid = false }
}

/** One line of the status panel. */
data class Check(val name: String, val value: String, val bad: Boolean = false)

/**
 * The round direction dial. The middle is the pilot, or the home point when the phone's own place is not known.
 * Places go from -1 to 1, to the right and up. Up is the way the phone faces, or north when that is not known.
 */
class Dial(val drone: Vec2?, val home: Vec2?, val aroundPilot: Boolean, /** Clockwise from up. */ val nose: Double, val north: Double, /** What the edge of the dial stands for. */ val metres: Double) {
    companion object {
        private val SCALES = listOf(25.0, 50.0, 100.0, 250.0, 500.0, 1000.0, 2500.0, 5000.0, 10_000.0)
        fun of(t: Telemetry, pilot: GeoPoint?, facing: Double?): Dial {
            val up = facing ?: 0.0
            // A phone that is miles from the drone has a wrong position, or this is the simulator.
            val me = pilot?.takeIf { p -> (t.position ?: t.home)?.let { distance(it, p) < 20_000 } == true }
            val middle = me ?: t.home ?: t.position
            fun place(p: GeoPoint?): Vec2? { if (p == null || middle == null) return null; val v = LocalFrame(middle).toLocal(p); val a = up * PI / 180; return Vec2(v.e * cos(a) - v.n * sin(a), v.e * sin(a) + v.n * cos(a)) }
            val d = place(t.position); val h = if (me != null) place(t.home) else null
            val need = max(d?.length ?: 0.0, h?.length ?: 0.0) * 1.15; val scale = SCALES.firstOrNull { it >= need } ?: need
            return Dial(d?.let { it * (1 / scale) }, h?.let { it * (1 / scale) }, me != null, wrapDeg(t.heading - up), wrapDeg(-up), scale)
        }

        /**
         * The way a phone faces, from its rotation to east, north and up (nine numbers, row by row).
         * [screenUpX] and [screenUpY] say which way along the phone is the top of the picture. It works flat, upright and in between.
         */
        fun facing(r: List<Double>, screenUpX: Double, screenUpY: Double): Double {
            fun along(row: Int) = r[row * 3] * screenUpX + r[row * 3 + 1] * screenUpY - r[row * 3 + 2]
            return wrapDeg(atan2(along(0), along(1)) * 180 / PI)
        }
    }
}

/** What the list of flights says about one, so that the whole recording need not be read each time. */
data class FlightSummary(val seconds: Int, val metres: Double, val photos: Int, val simulated: Boolean) {
    val text: String get() = "$seconds;$metres;$photos;$simulated"
    companion object {
        fun of(l: FlightLog) = FlightSummary(l.seconds, l.metres, l.photos.size, l.simulated)
        fun from(s: String): FlightSummary? = s.split(';').let { p -> if (p.size != 4) null else FlightSummary(p[0].toIntOrNull() ?: return null, p[1].toDoubleOrNull() ?: return null, p[2].toIntOrNull() ?: return null, p[3] == "true") }
    }
}

class Lesson(val title: String, val steps: List<String>)

/** A short course for a new pilot. */
object Guide {
    val lessons = listOf(
        Lesson("Before you go", listOf("Charge the drone, the controller and the phone.", "Check the propellers for chips and make sure they are tight.", "Put a memory card in the drone and take off the camera cover.", "Look at the airspace in Kite and in B4UFLY.", "Do not fly in rain, snow or fog, or in wind over about 20 mph (9 m/s).")),
        Lesson("Take off", listOf("Put the drone on flat, open ground and stand a few steps back.", "Turn on the controller, then the drone, and connect the phone.", "Wait for \"Home point recorded\". That is where the drone returns to.", "Set the return height above every tree and building nearby. The Mini 2 cannot see obstacles.", "Tap Take off. The drone rises about 4 feet and hovers.")),
        Lesson("The sticks", listOf("Left stick, up and down: climb and descend.", "Left stick, sideways: turn.", "Right stick, up and down: fly forward and back.", "Right stick, sideways: fly left and right.", "Let go of both sticks and the drone stops and hovers.", "This is Mode 2, the usual layout. Change it in Control, under Stick layout.", "The wheel behind the left shoulder tilts the camera.")),
        Lesson("Your first flight", listOf("Turn on Beginner mode in Safety. It keeps the drone slow and close.", "Climb to head height, then practise a square, always facing away from you.", "Turn the drone to face you. Left and right now feel swapped. Practise this high up and far from people.", "Keep the drone in sight the whole time.")),
        Lesson("The dial", listOf("The dial in the bottom corner shows the drone around you.", "The arrow is the drone and points the way it is facing. H is the home point.", "Turn yourself until the arrow is at the top, and you are facing the drone.", "To fly back by hand, turn the drone until its arrow points at the middle, then fly forward.", "The dark half behind it tips as the drone leans.")),
        Lesson("Stop and come home", listOf("Let go of the sticks to stop.", "Press Fn or tap STOP to stop anything the drone is doing by itself.", "Tap Home, or hold the return button on the controller, to bring it back.", "Start back with at least 30% battery, or earlier in wind.", "If the signal is lost the drone returns by itself, unless you changed that in Safety.")),
        Lesson("Speed switch", listOf("The switch on the controller has three speeds.", "Cine is slow and smooth, for filming.", "Normal is for everyday flying. QuickShots, panoramas and missions need it.", "Sport is fast. The drone needs 100 ft (30 m) to stop, so stay clear of everything.")),
        Lesson("Better pictures", listOf("Tap something in the picture to set the brightness for it.", "Hold your finger there to lock the brightness.", "Tap AUTO to set ISO, shutter speed and white balance yourself.", "Turn on the overexposure warning to see where detail is lost.", "Early morning and evening light shows the most shape.")),
    )
}
