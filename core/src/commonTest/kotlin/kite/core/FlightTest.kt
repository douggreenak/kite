package kite.core
import kotlin.math.*
import kotlin.test.*

class FlightTest {
    class Rig {
        val sim = SimDrone(O); var saved: MissionProgress? = null; var log: FlightLog? = null
        val s = KiteSession(sim, object : SessionStore {
            override fun saveLog(log: FlightLog) { this@Rig.log = log }
            override fun saveProgress(missionId: String, progress: MissionProgress?) { saved = progress }
        }, true)
        var now = 1_000_000L; var worst = 0.0
        init { run(1.0) }
        fun run(sec: Double, each: () -> Unit = {}) { repeat((sec * 10).toInt()) { now += 100; s.tick(now); each() } }
        fun until(max: Double, stop: () -> Boolean): Boolean { repeat((max * 10).toInt()) { if (stop()) return true; now += 100; s.tick(now) }; return stop() }
        fun local() = LocalFrame(O).toLocal(sim.telemetry.position!!)
        fun fly(m: Mission) { assertNull(s.startMission(m, null, null)); assertTrue(until(30.0) { s.engine?.state == EngineState.FLYING }) }
    }
    private fun m(vararg w: Waypoint, finish: FinishAction = FinishAction.RETURN_HOME) = Mission(id = "m", name = "Test", waypoints = w.toList(), finish = finish)
    private val route = m(Waypoint(at(0.0, 50.0), 20.0), Waypoint(at(100.0, 50.0), 30.0, 6.0), Waypoint(at(100.0, 150.0), 30.0, 6.0))

    /** Largest distance from the route while flying it. */
    private fun fly(r: Rig, m: Mission): Double {
        val f = LocalFrame(O); val p = m.waypoints.map { f.toLocal(it.position) }; var worst = 0.0; var joined = false
        r.fly(m)
        r.until(1500.0) {
            if (r.s.engine!!.state == EngineState.FLYING) {
                val x = r.local()
                val d = p.zipWithNext { a, b -> val u = b - a; val k = (((x - a) dot u) / (u dot u)).coerceIn(0.0, 1.0); (x - (a + u * k)).length }.min()
                if (d < 1.5) joined = true
                if (joined) worst = max(worst, d)
            }
            r.s.engine!!.state != EngineState.FLYING
        }
        assertEquals(EngineState.FINISHED, r.s.engine!!.state, r.s.engine!!.reason)
        return worst
    }

    @Test fun fliesRouteThenHome() {
        val r = Rig(); val off = fly(r, route)
        assertTrue(off < 2.0, "strayed $off m")
        assertTrue(r.until(120.0) { !r.sim.telemetry.motorsOn }); r.run(5.0)
        assertTrue(r.local().length < 2); assertNull(r.saved)
        assertTrue(r.log!!.topHeight in 29.0..41.0); assertTrue("<trkpt" in r.log!!.toGpx())
        assertEquals(r.log!!.samples.size, FlightLog.fromJson(r.log!!.toJson())!!.samples.size)
    }

    @Test fun saysWhatToDoWithThePhotos() {
        val map = MappingPlanner.plan("m", "Map 1", MappingSettings(square(60.0), MappingPreset.QUICK_MAP), O, null).mission!!
        fun after(m: Mission): Rig { val r = Rig(); r.fly(m); assertNull(r.s.nextStep); assertTrue(r.until(900.0) { r.s.engine!!.state == EngineState.FINISHED && !r.sim.telemetry.motorsOn }); return r }
        val r = after(map); assertTrue("photos on the drone" in r.s.nextStep!! && "Splatter" in r.s.nextStep!!, r.s.nextStep); r.s.nextStepSeen(); assertNull(r.s.nextStep)
        val part = after(map.copy(name = "Map 1 (1 of 2)")).s.nextStep!!; assertTrue("Change the battery" in part && "Splatter" !in part, part)
        assertTrue("Splatter" in after(map.copy(name = "Map 1 (2 of 2)")).s.nextStep!!); assertNull(after(route).s.nextStep)
    }

    @Test fun holdsLineInWind() {
        val r = Rig(); r.sim.windEast = 8.0; r.sim.windNorth = -5.0
        val off = fly(r, route); assertTrue(off < 3.0, "strayed $off m")
    }

    @Test fun mappingTakesPlannedPhotos() {
        for (preset in MappingPreset.entries) {
            val plan = MappingPlanner.plan("m", "Map", MappingSettings(square(120.0), preset), O, null)
            val r = Rig(); r.sim.batteryPerSecond = 0.0; r.s.applyLimits(Limits())
            // The structures preset needs more than one battery, so fly the parts in turn.
            var got = 0
            for (part in Estimator.split(plan.mission!!, O)) {
                val before = r.sim.photos.size
                fly(r, part.copy(finish = FinishAction.HOVER)); got += r.sim.photos.size - before
            }
            assertTrue(abs(got - plan.photoCount) <= plan.photoCount * 0.05 + 2, "$preset planned ${plan.photoCount}, took $got")
            assertEquals(0, r.s.photoFailures)
        }
    }

    private fun midway(): Rig { val r = Rig(); r.fly(route); assertTrue(r.until(60.0) { r.s.engine!!.progress.leg == 1 }); return r }
    private fun settles(r: Rig) { r.run(5.0); assertTrue(r.sim.telemetry.groundSpeed < 0.3 && r.sim.telemetry.height > 5, "should hover") }

    @Test fun sticksTakeOverAtOnce() {
        val r = midway(); r.sim.sticksMoved = true; r.run(0.1)
        assertEquals(EngineState.PAUSED, r.s.engine!!.state); assertEquals("Normal", r.sim.also { r.run(0.1) }.telemetry.mode)
        r.s.resumeMission(); r.run(3.0); assertEquals(EngineState.PAUSED, r.s.engine!!.state) // still holding sticks
        r.sim.sticksMoved = false; settles(r)
        r.s.resumeMission(); assertTrue(r.until(120.0) { r.s.engine!!.state == EngineState.FINISHED })
    }

    @Test fun lostLinkStopsCommands() {
        val r = midway(); r.sim.linkDown = true; r.run(2.0)
        assertEquals(EngineState.PAUSED, r.s.engine!!.state); r.run(5.0); r.sim.linkDown = false; settles(r)
        assertNotNull(r.saved)
    }

    @Test fun weakGpsStops() { val r = midway(); r.sim.weakGps = true; r.run(0.2); assertEquals(EngineState.PAUSED, r.s.engine!!.state); settles(r) }

    @Test fun swappedAxesAreCaughtQuickly() {
        val r = Rig(); r.sim.swappedAxes = true; r.fly(route)
        assertTrue(r.until(40.0) { r.s.engine!!.state == EngineState.PAUSED }); assertTrue("told" in r.s.engine!!.reason!!)
        assertTrue(r.local().length < 25, "went ${r.local().length} m")
    }

    @Test fun lowBatteryGoesHome() {
        val r = midway(); r.sim.battery = 29.0; r.run(0.5)
        assertEquals(EngineState.ENDED, r.s.engine!!.state); assertTrue(r.until(200.0) { !r.sim.telemetry.motorsOn }); assertTrue(r.local().length < 2)
        // Swap the battery and carry on from the same place.
        r.sim.battery = 100.0; r.run(5.0); val p = r.saved!!; assertEquals(1, p.leg)
        assertNull(r.s.startMission(route, p, null)); assertTrue(r.until(200.0) { r.s.engine!!.state == EngineState.FINISHED })
        assertTrue(r.sim.telemetry.position!!.let { distance(it, at(100.0, 150.0)) } < 3)
    }

    @Test fun stopButtonAlwaysWins() {
        val r = midway(); r.s.stopNow(); r.run(0.2); assertEquals("Normal", r.sim.telemetry.mode); settles(r)
        val q = Rig(); q.s.startMission(route, null, null); q.run(0.5); q.s.stopNow(); q.run(10.0) // during takeoff
        assertFalse(q.s.missionActive); assertTrue(q.sim.telemetry.height < 3)
        val h = midway(); h.s.goHome(); h.run(1.0); assertEquals("Returning home", h.sim.telemetry.mode); h.s.stopNow(); h.run(0.2); assertEquals("Normal", h.sim.telemetry.mode)
    }

    // ---- Flying by hand, and the Fn button ----

    /** Records what the app sends, and can be slow or refuse to hand back control, as DJI's library can. */
    class Wire(val sim: SimDrone) : DroneLink by sim {
        val sent = ArrayList<StickCommand>(); var refuse = 0; var silent = false; var sentAuto = 0
        override fun send(command: StickCommand) { sent += command; if (sim.telemetry.automatic) sentAuto++; sim.send(command) }
        override fun setControl(enabled: Boolean, done: Done) {
            if (!enabled && silent) return
            if (!enabled && refuse > 0) { refuse--; done.done("Busy"); return }
            sim.setControl(enabled, done)
        }
    }
    class Hands(fn: FnAction = FnAction.CAMERA_TILT) {
        val sim = SimDrone(O); val wire = Wire(sim); val s = KiteSession(wire, null, true).also { it.fnAction = fn }; var now = 1_000_000L
        init { run(1.0) }
        fun run(sec: Double) = repeat((sec * 10).toInt()) { now += 100; s.tick(now) }
        fun until(max: Double, stop: () -> Boolean): Boolean { repeat((max * 10).toInt()) { if (stop()) return true; run(0.1) }; return stop() }
        fun fn() = wire.buttons!!.pressed(RcButton.FUNCTION)
        fun hover() { s.takeOff(); assertTrue(until(10.0) { sim.telemetry.flying && !sim.telemetry.automatic }); run(3.0) }
        fun pos() = LocalFrame(O).toLocal(sim.telemetry.position!!)
        fun mission(m: Mission) { assertNull(s.startMission(m, null, null)); assertTrue(until(60.0) { s.engine!!.progress.leg == 1 && sim.telemetry.groundSpeed > 4 }) }
        /** How far it coasts after a stop, checking it then stays put. */
        fun coast(): Double { val a = pos(); run(5.0); val b = pos(); assertTrue(sim.telemetry.groundSpeed < 0.1, "still moving"); run(20.0); assertTrue((pos() - b).length < 0.3, "drifted"); return (b - a).length }
    }

    @Test fun flyingByHandIsLeftAlone() {
        val h = Hands(); h.hover(); val sent = h.wire.sent.size
        h.sim.pilot = Vec2(5.0, 0.0); h.sim.sticksMoved = true; h.run(10.0); assertTrue(h.pos().e > 40)
        h.sim.pilot = Vec2(0.0, -5.0); h.sim.pilotUp = 2.0; h.run(10.0); assertTrue(h.pos().n < -40 && h.sim.telemetry.height > 15)
        h.sim.pilot = Vec2(0.0, 0.0); h.sim.pilotUp = 0.0; h.sim.sticksMoved = false; assertTrue(h.coast() < 6)
        assertEquals(sent, h.wire.sent.size, "the app must send nothing while the pilot flies")
        h.s.goHome(); assertTrue(h.until(200.0) { !h.sim.telemetry.motorsOn }); assertTrue(h.pos().length < 2)
        h.hover(); h.s.land(); assertTrue(h.until(20.0) { !h.sim.telemetry.motorsOn })
    }

    @Test fun pilotFliesNormallyAfterTakingOver() {
        for (how in 0..2) {
            val h = Hands(); h.hover(); h.mission(route)
            when (how) { 0 -> h.sim.sticksMoved = true; 1 -> h.fn(); else -> h.wire.buttons!!.pressed(RcButton.PAUSE) }
            h.sim.pilot = Vec2(-6.0, 0.0); h.run(0.2); val from = h.pos(); val sent = h.wire.sent.size
            h.run(6.0); assertTrue(h.pos().e < from.e - 25, "way $how: the sticks should fly it"); assertEquals(sent, h.wire.sent.size)
            h.sim.pilot = Vec2(0.0, 0.0); h.sim.sticksMoved = false; h.run(3.0)
            h.s.resumeMission(); assertTrue(h.until(200.0) { h.s.engine!!.state == EngineState.FINISHED })
        }
    }

    @Test fun fnStopsAMissionBetweenUpdates() {
        val h = Hands(); h.hover(); h.mission(route); assertTrue(h.sim.telemetry.groundSpeed > 4)
        h.wire.sent.clear(); h.fn() // no tick in between: it must not wait for the next update
        assertEquals(StickCommand(0.0, 0.0, 0.0, h.sim.telemetry.heading), h.wire.sent.first()); assertEquals(EngineState.PAUSED, h.s.engine!!.state)
        assertTrue(h.coast() < 6); assertTrue(h.s.missionPaused); assertTrue(h.wire.sent.all { it.north == 0.0 && it.east == 0.0 && it.up == 0.0 })
    }

    @Test fun fnHoldsEvenIfControlIsNotHandedBack() {
        for (silent in listOf(false, true)) {
            val h = Hands(); h.hover(); h.mission(route); h.wire.refuse = 6; h.wire.silent = silent; h.wire.sent.clear(); h.fn()
            assertTrue(h.coast() < 6); assertTrue(h.wire.sent.all { it.north == 0.0 && it.east == 0.0 && it.up == 0.0 })
            h.wire.silent = false; h.run(5.0); assertEquals("Normal", h.sim.telemetry.mode, "it must keep asking")
            h.sim.pilot = Vec2(5.0, 0.0); val a = h.pos(); h.run(5.0); assertTrue(h.pos().e > a.e + 15)
        }
    }

    @Test fun fnStopsEveryKindOfAutomaticFlight() {
        for (press in listOf(0.0, 0.1, 0.5, 1.0)) { // from the very moment each one begins
            val t = Hands(); t.s.takeOff(); t.run(press); t.fn(); t.run(3.0); assertEquals("Normal", t.sim.telemetry.mode, "takeoff $press"); assertTrue(t.sim.telemetry.height < 2)
            val m = Hands(); m.s.startMission(route, null, null); m.run(press); m.fn(); m.run(10.0); assertFalse(m.s.missionActive); assertTrue(m.pos().length < 1 && m.sim.telemetry.height < 3)
            val r = Hands(); r.hover(); r.sim.pilot = Vec2(8.0, 0.0); r.sim.pilotUp = 2.0; r.run(12.0); r.sim.pilot = Vec2(0.0, 0.0); r.sim.pilotUp = 0.0; r.run(3.0)
            r.s.goHome(); r.run(press); r.fn(); r.run(2.0); assertEquals("Normal", r.sim.telemetry.mode, "home $press"); r.coast()
            r.s.land(); r.run(press); r.fn(); r.run(2.0); assertEquals("Normal", r.sim.telemetry.mode, "landing $press"); r.coast()
            assertEquals(0, r.wire.sentAuto)
            r.s.goHome(); assertTrue(r.until(200.0) { !r.sim.telemetry.motorsOn }, "return home must still work after a stop")
        }
    }

    @Test fun fnDoesThePilotsChoiceByHand() {
        val h = Hands(); h.hover()
        h.fn(); h.run(3.0); assertEquals(-90.0, h.sim.telemetry.gimbalPitch, 1.0); h.fn(); h.run(3.0); assertEquals(0.0, h.sim.telemetry.gimbalPitch, 1.0)
        h.s.fnAction = FnAction.VIDEO; h.fn(); h.run(1.0); assertTrue(h.sim.telemetry.recording); h.fn(); h.run(1.0); assertFalse(h.sim.telemetry.recording)
        h.s.fnAction = FnAction.PHOTO; h.fn(); h.run(1.0); assertEquals(1, h.sim.photos.size); assertFalse(h.sim.telemetry.videoMode)
        h.s.fnAction = FnAction.NOTHING; h.fn(); h.run(1.0); assertEquals(1, h.sim.photos.size); assertEquals("Normal", h.sim.telemetry.mode)
    }

    @Test fun fnNeverDoesTheOtherJobInAHurry() {
        for (a in FnAction.entries) { // whatever it is set to, and however often it is pressed
            val h = Hands(a); h.hover(); h.mission(route); val tilt = h.sim.telemetry.gimbalPitch
            repeat(4) { h.fn(); h.run(0.3) }
            assertEquals(EngineState.PAUSED, h.s.engine!!.state); assertEquals(0, h.sim.photos.size); assertFalse(h.sim.telemetry.recording); assertEquals(tilt, h.sim.telemetry.gimbalPitch, 0.5)
        }
    }

    @Test fun aRestartGivesTheSticksBack() {
        val h = Hands(); h.hover(); h.sim.setControl(true) { }; assertEquals("Mission", h.sim.also { h.now += 100; it.poll(h.now) }.telemetry.mode)
        val again = KiteSession(h.wire, null, true); repeat(3) { h.now += 100; again.tick(h.now) }; assertEquals("Normal", h.sim.telemetry.mode)
    }

    @Test fun refusesUnsafeStarts() {
        val r = Rig(); r.sim.weakGps = true; r.run(0.2); assertNotNull(r.s.startMission(route, null, null))
        r.sim.weakGps = false; r.sim.battery = 35.0; r.run(0.2); assertNotNull(r.s.startMission(route, null, null))
        r.sim.battery = 100.0; r.run(0.2)
        assertNotNull(r.s.startMission(m(Waypoint(at(0.0, 2000.0), 20.0)), null, null))
        assertNotNull(r.s.startMission(route, MissionProgress(1, 5.0, at(100.0, 0.0)), null))
        assertFalse(r.sim.telemetry.motorsOn)
    }

    @Test fun waypointActions() {
        val r = Rig()
        fly(r, m(Waypoint(at(0.0, 20.0), 10.0, actions = listOf(WaypointAction.TAKE_PHOTO)), Waypoint(at(30.0, 20.0), 10.0, actions = listOf(WaypointAction.START_VIDEO, WaypointAction.HOVER_5S)),
            Waypoint(at(30.0, 40.0), 15.0, actions = listOf(WaypointAction.STOP_VIDEO)), finish = FinishAction.HOVER))
        r.run(0.1) // telemetry shows a command's result on the next tick
        assertEquals(1, r.sim.photos.size); assertFalse(r.sim.telemetry.recording); assertTrue(r.sim.telemetry.videoMode)
        val one = Rig(); one.fly(m(Waypoint(at(0.0, 20.0), 10.0), finish = FinishAction.HOVER)); assertTrue(one.until(60.0) { one.s.engine!!.state == EngineState.FINISHED })
    }

    @Test fun climbsBeforeCrossing() {
        val r = Rig(); r.fly(m(Waypoint(at(200.0, 0.0), 60.0)))
        r.until(100.0) { r.sim.telemetry.height > 55 }; assertTrue(r.local().length < 5)
    }
}
