package kite.core
import kotlin.math.*
import kotlin.test.*

/** Flying by hand: what the pilot is told, the dial, Fn and the battery's own return home. */
class PilotTest {
    private fun up(climb: Double = 15.0): FlightTest.Rig { val r = FlightTest.Rig(); r.s.takeOff(); assertTrue(r.until(20.0) { !r.s.automated }); if (climb > 0) { r.sim.nudge(climb); r.run(12.0) }; r.sim.pilot = Vec2(5.0, 0.0); r.run(10.0); r.sim.pilot = Vec2(0.0, 0.0); r.run(4.0); return r }
    private fun near(a: Double, b: Double, by: Double = .02) = assertTrue(abs(a - b) <= by, "$a is not $b")

    @Test fun saysEachThingOnce() {
        val r = FlightTest.Rig(); val said = ArrayList<String>(); r.s.voice = Voice { said += it }; r.run(1.0)
        assertEquals(listOf("Home point recorded."), said); r.s.takeOff(); r.run(5.0); r.sim.pilot = Vec2(5.0, 0.0); r.run(10.0); r.s.goHome(); assertTrue(r.until(120.0) { !r.sim.telemetry.motorsOn }); r.run(1.0)
        assertEquals(listOf("Home point recorded.", "Taking off.", "Returning home.", "Landed."), said)
    }
    @Test fun batteryIsSaidAtEachLevelAndASuddenDropOnce() {
        val r = up(); val said = ArrayList<String>(); r.s.voice = Voice { said += it }; r.sim.change(Setting.SMART_RETURN, "off") { }; r.sim.batteryPerSecond = 0.0
        for (b in listOf(35.0, 30.0, 29.0, 20.0, 19.0, 10.0, 9.0)) { r.sim.battery = b; r.run(1.0) }
        assertEquals(listOf("Battery 30 percent.", "Battery low. Return home now.", "Battery almost empty. Land now."), said.filter { "Battery" in it })
        said.clear(); r.sim.battery = 60.0; r.run(1.0); r.sim.battery = 12.0; r.run(1.0); assertEquals(listOf("Battery low. Return home now."), said.filter { "Battery" in it })
    }
    @Test fun lostSignalIsSaid() { val r = up(); val said = ArrayList<String>(); r.s.voice = Voice { said += it }; r.run(1.0); said.clear(); r.sim.linkDown = true; r.run(5.0); r.sim.linkDown = false; r.run(2.0); assertEquals(listOf("Signal lost.", "Signal is back."), said) }

    @Test fun offersToGoHomeWhenTheBatteryIsJustEnough() {
        val r = up(); r.sim.battery = 9.0; r.run(1.0); assertTrue(r.s.telemetry.returnCountdown in 8..10)
        r.s.answerReturn(false); r.run(15.0); assertFalse(r.s.telemetry.returning); assertEquals(0, r.s.telemetry.returnCountdown)
        val q = up(); q.sim.battery = 9.0; q.run(1.0); q.s.answerReturn(true); q.run(1.0); assertTrue(q.s.telemetry.returning)
        val w = up(); w.sim.battery = 9.0; w.run(12.0); assertTrue(w.s.telemetry.returning || !w.s.telemetry.flying, "it goes by itself")
        w.sim.buttons!!.pressed(RcButton.FUNCTION); w.run(1.0); assertFalse(w.s.telemetry.returning, "Fn still stops it")
    }

    @Test fun fnTwiceDoesTheSecondJobOnly() {
        val r = up(0.0); r.run(3.0); r.s.fnAction = FnAction.PHOTO; r.s.fnTwice = FnAction.SWAP_MAP; val b = r.sim.buttons!!
        b.pressed(RcButton.FUNCTION); r.run(0.2); b.pressed(RcButton.FUNCTION); r.run(1.0); assertEquals(0, r.sim.photos.size); assertEquals(1, r.s.swaps)
        b.pressed(RcButton.FUNCTION); assertEquals(0, r.sim.photos.size); r.run(0.6); assertEquals(1, r.sim.photos.size); assertEquals(1, r.s.swaps)
        r.s.fnTwice = FnAction.NOTHING; b.pressed(RcButton.FUNCTION); assertEquals(2, r.sim.photos.size, "at once when there is no second job")
    }
    @Test fun fnStillStopsAtOnceWithASecondJob() {
        val r = up(); r.s.fnTwice = FnAction.PHOTO; r.run(3.0); r.s.goHome(); r.run(0.2); assertTrue(r.s.telemetry.returning)
        r.sim.buttons!!.pressed(RcButton.FUNCTION); assertFalse(run { r.run(0.1); r.s.telemetry.returning }); r.sim.buttons!!.pressed(RcButton.FUNCTION); r.run(1.0); assertEquals(0, r.sim.photos.size)
        // A press just before something automatic begins must not go off in the middle of it.
        r.run(3.0); r.s.fnAction = FnAction.PHOTO; r.sim.buttons!!.pressed(RcButton.FUNCTION); r.s.goHome(); r.run(1.0); assertEquals(0, r.sim.photos.size)
    }
    @Test fun followsTheControllersPhotoAndVideoButton() {
        val r = up(0.0); assertEquals(Capture.PHOTO, r.s.capture); r.sim.setVideoMode(true) { }; r.run(0.3); assertEquals(Capture.VIDEO, r.s.capture)
        r.sim.setVideoMode(false) { }; r.run(0.3); assertEquals(Capture.PHOTO, r.s.capture)
        r.s.choose(Capture.BRACKET); r.run(0.5); assertEquals(Capture.BRACKET, r.s.capture); r.s.choose(Capture.VIDEO); r.run(0.5); r.s.choose(Capture.TIMED); r.run(0.5); assertEquals(Capture.TIMED, r.s.capture)
    }
    @Test fun brightnessLock() { val r = up(0.0); r.s.meter(.5, .5, true); assertTrue(r.s.exposureLocked); r.s.meter(.2, .5, false); assertFalse(r.s.exposureLocked) }
    @Test fun clearingTheLineKeepsTheRecord() { val r = up(0.0); r.sim.pilot = Vec2(5.0, 0.0); r.run(10.0); val n = r.s.track.size; assertTrue(r.s.hasPath); r.s.clearPath(); assertEquals(0, r.s.path.size); assertFalse(r.s.hasPath); r.run(5.0); assertTrue(r.s.path.size in 4..6); assertTrue(r.s.track.size >= n + 4); assertTrue(r.s.hasPath)
        r.sim.pilot = Vec2(0.0, 0.0); r.run(5.0); r.s.clearPath(); r.run(10.0); assertFalse(r.s.hasPath, "hovering draws no line") }
    @Test fun zoomGoesRound() { val r = up(0.0); val seen = List(4) { r.s.zoom(); r.sim.options[Setting.ZOOM]!!.value }; assertEquals(listOf("2", "4", "1", "2"), seen) }
    @Test fun resetPutsLimitsBack() { val r = up(0.0); r.s.applyLimits(Limits(maxHeight = 300.0)); r.s.fnTwice = FnAction.PHOTO; r.sim.change(Setting.GIMBAL_UP, "on") { }; r.sim.change(Setting.ISO, "800") { }; r.s.resetSettings(); assertEquals(120.0, r.s.limits.maxHeight); assertEquals(FnAction.NOTHING, r.s.fnTwice); assertFalse(r.sim.options[Setting.GIMBAL_UP]!!.on); assertEquals("100", r.sim.options[Setting.ISO]!!.value) }

    @Test fun dialShowsWhichWay() {
        val t = Telemetry(connected = true, position = at(0.0, 80.0), home = at(0.0, 0.0), heading = 90.0)
        val n = Dial.of(t, null, null); near(n.drone!!.e, 0.0); near(n.drone!!.n, .8); near(n.nose, 90.0); assertNull(n.home); assertEquals(100.0, n.metres)
        // Facing east, a drone to the north is on the left.
        val e = Dial.of(t, null, 90.0); near(e.drone!!.e, -.8); near(e.drone!!.n, 0.0); near(e.nose, 0.0); near(e.north, -90.0)
        // The pilot stands 30 m east of home.
        val p = Dial.of(t, at(30.0, 0.0), 0.0); assertTrue(p.aroundPilot); near(p.home!!.e, -.3); near(p.drone!!.e, -.3)
        assertFalse(Dial.of(t, GeoPoint(0.0, 0.0), 0.0).aroundPilot, "a phone on another continent is ignored")
    }
    @Test fun phoneFacing() {
        val flat = listOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0) // lying flat, its top to the north
        near(Dial.facing(flat, 0.0, 1.0), 0.0); near(Dial.facing(flat, 1.0, 0.0), 90.0)
        // Upright, its back to the north: right is east, its top is up, its screen looks south.
        near(Dial.facing(listOf(1.0, 0.0, 0.0, 0.0, 0.0, -1.0, 0.0, 1.0, 0.0), 0.0, 1.0), 0.0)
        // Upright on its side with its right edge up, back to the east.
        near(Dial.facing(listOf(0.0, 0.0, -1.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0), 1.0, 0.0), 90.0)
    }
    @Test fun checksAndWarnings() {
        val r = up(); assertTrue(r.s.checks().none { it.bad }, r.s.checks().filter { it.bad }.toString()); assertNull(r.s.warning)
        r.sim.weakGps = true; r.sim.battery = 18.0; r.run(0.5); assertEquals(setOf("Battery", "GPS"), r.s.checks().filter { it.bad }.map { it.name }.toSet()); assertEquals(listOf(true, true, false), r.s.checks().take(3).map { it.bad }, "problems come first"); assertEquals("Battery low. Land now.", r.s.warning)
        assertEquals("Not connected", KiteSession(SimDrone(O), null, true).checks()[0].value)
    }
    @Test fun leansTheWayItGoes() { val r = up(0.0); r.sim.pilot = Vec2(0.0, 8.0); r.run(0.3); assertTrue(r.s.telemetry.pitch < -3, "nose down to go forward: ${r.s.telemetry.pitch}"); r.run(6.0); near(r.s.telemetry.pitch, 0.0, 1.0) }
    @Test fun summaryIsKept() { val s = FlightSummary(75, 1234.5, 9, true); assertEquals(s, FlightSummary.from(s.text)); assertNull(FlightSummary.from("x")) }

    // Faults that other people have reported with a real Mini 2 and DJI's kit.
    private val line = Mission(id = "m", name = "Map", waypoints = listOf(Waypoint(at(0.0, 30.0), 20.0), Waypoint(at(0.0, 230.0), 20.0, 5.0, photoSpacing = 10.0)), finish = FinishAction.HOVER)
    @Test fun aMapFlightStopsWhenTheCameraKeepsFailing() {
        for (silent in listOf(true, false)) {
            val r = FlightTest.Rig(); r.fly(line); assertTrue(r.until(120.0) { r.sim.photos.size >= 3 })
            if (silent) r.sim.cameraSilent = true else r.sim.cameraFault = "Camera busy"
            assertTrue(r.until(60.0) { r.s.engine!!.state == EngineState.PAUSED }, "silent=$silent"); assertTrue("camera missed 4" in r.s.engine!!.reason!!); assertTrue(r.s.photoFailures >= 4)
            r.run(3.0); assertTrue(r.sim.telemetry.flying); assertTrue(r.sim.telemetry.groundSpeed < 0.3); assertNotNull(r.saved, "it can carry on later")
        }
    }
    @Test fun oneLateAnswerIsNotAMissedPhoto() {
        val r = FlightTest.Rig(); r.fly(line); assertTrue(r.until(120.0) { r.sim.photos.size >= 3 })
        r.sim.cameraSilent = true; r.run(2.5); r.sim.cameraSilent = false; r.run(13.0); assertTrue(r.s.photoFailures in 1..2); assertEquals(EngineState.FLYING, r.s.engine!!.state)
        r.sim.answerLate(); assertEquals(0, r.s.photoFailures)
    }
    @Test fun saysWhyItWillNotReturnFromCloseToHome() {
        val r = FlightTest.Rig(); r.sim.refusesNearHome = true; r.s.takeOff(); assertTrue(r.until(20.0) { !r.s.automated }); r.run(3.0); r.s.goHome(); r.run(0.5)
        assertTrue("close to home" in r.s.message!!, r.s.message); assertTrue(r.sim.telemetry.flying); r.run(3.0); r.s.land(); assertTrue(r.until(60.0) { !r.sim.telemetry.motorsOn })
    }
    @Test fun theCardAlwaysGetsAnAnswer() {
        val r = up(0.0); r.sim.takePhoto { }; r.run(0.5); var n = 0; var got = listOf<CardFile>(); var why: String? = ""
        fun ask() { n = 0; r.s.openCard { f, e -> n++; got = f; why = e } }
        ask(); assertEquals(1, n); assertEquals(1, got.size); assertNull(why)
        r.sim.cardGhost = true; ask(); assertEquals(1, n); assertEquals(0, got.size); assertEquals(CARD_HELP, why)
        r.sim.cardGhost = false; r.sim.cardSilent = true; ask(); r.run(20.0); assertEquals(0, n); r.run(10.0); assertEquals(1, n); assertEquals(CARD_HELP, why); r.run(60.0); assertEquals(1, n)
    }
}
