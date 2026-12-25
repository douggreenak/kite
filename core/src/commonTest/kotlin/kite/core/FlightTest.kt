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
