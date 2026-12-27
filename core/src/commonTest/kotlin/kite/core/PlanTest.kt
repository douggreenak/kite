package kite.core
import kotlin.math.*
import kotlin.test.*

val O = GeoPoint(64.84, -147.72)
fun at(e: Double, n: Double) = LocalFrame(O).toGeo(Vec2(e, n))
fun square(s: Double) = listOf(at(0.0, 0.0), at(s, 0.0), at(s, s), at(0.0, s))
fun hill(): TerrainGrid { // rises 1 m for every 5 m east
    val sw = at(-600.0, -600.0); val ne = at(-580.0, -580.0)
    return TerrainGrid(sw.lat, sw.lon, ne.lat - sw.lat, ne.lon - sw.lon, 61, 61, List(61 * 61) { 100 + (it % 61) * 20 * 0.2 })
}

class PlanTest {
    @Test fun geometry() {
        assertEquals(111_500.0, distance(GeoPoint(64.0, 0.0), GeoPoint(65.0, 0.0)), 300.0)
        assertEquals(90.0, bearing(O, at(100.0, 0.0)), 0.1)
        assertEquals(0.0, bearing(O, at(0.0, 100.0)), 0.1)
        assertEquals(-170.0, wrapDeg(190.0)); assertEquals(180.0, wrapDeg(180.0))
        assertEquals(10_000.0, Areas.squareMetres(square(100.0)), 5.0)
        val r = Areas.rectangle(O, at(100.0, 50.0), 0.0)
        assertEquals(5000.0, Areas.squareMetres(r), 5.0)
        assertEquals(Areas.squareMetres(Areas.rectangle(O, at(80.0, 80.0), 45.0)), 0.0, 5.0) // diagonal lies on one side
        assertTrue(Areas.selfIntersects(listOf(at(0.0, 0.0), at(10.0, 10.0), at(10.0, 0.0), at(0.0, 10.0))))
        assertFalse(Areas.selfIntersects(square(10.0)))
    }

    @Test fun cameraNumbersMatchSpec() {
        assertEquals(2.16, Mini2Camera.groundDetailCm(60.0), 0.05)
        assertEquals(60.0, Mini2Camera.heightForDetail(Mini2Camera.groundDetailCm(60.0)), 0.01)
    }

    /** Fires a virtual camera along the plan and counts how many photos see each spot. */
    private fun views(m: Mission, spot: Vec2, pitch: Double): Int {
        val f = LocalFrame(O); var n = 0
        val w = m.waypoints
        for (i in 1 until w.size) {
            val sp = w[i].photoSpacing ?: continue
            if (w[i].gimbalPitch != pitch) continue
            val a = f.toLocal(w[i - 1].position); val b = f.toLocal(w[i].position); val d = b - a
            val u = d * (1 / d.length)
            val hd = w[i].heading!! * PI / 180; val fwd = Vec2(sin(hd), cos(hd)); val right = Vec2(cos(hd), -sin(hd))
            var s = 0.0
            while (s <= d.length + 1e-6) {
                val r = spot - (a + u * s)
                val h = w[i].height
                // Rotate the ground point into the camera and test both image edges.
                val p = -pitch * PI / 180
                val x = r dot right; val y = r dot fwd
                val depth = y * cos(p) + h * sin(p); val v = y * sin(p) - h * cos(p)
                if (depth > 0 && abs(x / depth) <= Mini2Camera.WIDTH_PER_M / 2 && abs(v / depth) <= Mini2Camera.DEPTH_PER_M / 2) n++
                s += sp
            }
        }
        return n
    }

    @Test fun everySpotIsPhotographedEnough() {
        val shapes = listOf(square(200.0), listOf(at(0.0, 0.0), at(250.0, 0.0), at(250.0, 80.0), at(90.0, 80.0), at(90.0, 220.0), at(0.0, 220.0)))
        for (area in shapes) for (preset in MappingPreset.entries) for (brg in listOf(null, 33.0)) {
            val r = MappingPlanner.plan("a", "A", MappingSettings(area, preset, lineBearing = brg), null, null)
            assertNull(r.error); val m = r.mission!!
            for (pitch in m.waypoints.map { it.gimbalPitch }.distinct()) for (e in 0..8) for (n in 0..8) {
                val s = Vec2(e * 10.0 + 2, n * 10.0 + if (area.size == 4) 60 else 0)
                assertTrue(views(m, s, pitch) >= 6, "$preset $brg pitch $pitch at $s: ${views(m, s, pitch)}")
            }
            for (c in area) assertTrue(views(m, LocalFrame(O).toLocal(c), -90.0) >= 4, "corner of $preset")
        }
    }

    @Test fun aMapIsQuickerButCoversEverything() {
        val shapes = listOf(square(200.0), square(400.0), Areas.rectangle(O, at(150.0, 420.0), 25.0), listOf(at(0.0, 0.0), at(300.0, 0.0), at(300.0, 300.0)), Areas.rectangle(O, at(12.0, 300.0), 0.0))
        for (area in shapes) for (brg in listOf(null, 33.0)) {
            val s = mappingFor(MappingPreset.QUICK_MAP, area).copy(lineBearing = brg); val r = MappingPlanner.plan("a", "A", s, area[0], null); assertNull(r.error); val m = r.mission!!
            assertTrue(m.waypoints.all { it.gimbalPitch == -90.0 }, "the camera looks straight down")
            val f = LocalFrame(O); val c = area.map(f::toLocal); val mid = c.reduce { a, b -> a + b } * (1.0 / c.size)
            // The corners, the middle of each edge, and places inside.
            for (i in c.indices) for (p in listOf(c[i], (c[i] + c[(i + 1) % c.size]) * 0.5, (c[i] + mid) * 0.5, mid)) assertTrue(views(m, p, -90.0) >= if (p in c) 4 else 5, "$brg at $p: ${views(m, p, -90.0)}")
            val model = MappingPlanner.secondsFor3D(s, area[0], null)!!
            println("map ${r.estimate.seconds.toInt()} s, ${r.photoCount} photos; 3D ${model.toInt()} s")
            if (brg == null && r.areaSquareMetres > 30_000) assertTrue(r.estimate.seconds < model * 0.6, "${r.estimate.seconds} against $model")
        }
    }

    @Test fun theChosenDirectionIsTheQuickest() {
        for (area in listOf(Areas.rectangle(O, at(150.0, 420.0), 25.0), listOf(at(0.0, 0.0), at(300.0, 0.0), at(300.0, 300.0)))) {
            fun time(b: Double?) = MappingPlanner.plan("a", "A", mappingFor(MappingPreset.QUICK_MAP, area).copy(lineBearing = b), O, null).estimate.seconds
            val best = (0..179 step 5).minOf { time(it.toDouble()) }; assertTrue(time(null) <= best * 1.05, "${time(null)} against $best")
        }
    }

    @Test fun changingTheGoalKeepsWhatThePilotSet() {
        val s = mappingFor(MappingPreset.TERRAIN_3D, square(100.0)).copy(heightAboveGround = 45.0); val m = s.withGoal(MappingPreset.QUICK_MAP)
        assertEquals(45.0, m.heightAboveGround); assertEquals(0.75, m.frontOverlap); assertEquals(10.0, m.maxSpeed); assertEquals(s, m.withGoal(MappingPreset.TERRAIN_3D))
        assertEquals(MappingSettings(square(100.0)), mappingFor(MappingPreset.TERRAIN_3D, square(100.0)))
    }

    @Test fun linesRunAlongTheArea() {
        val turned = Areas.rectangle(O, at(100.0, 170.0), 20.0)
        for ((area, edge) in listOf(square(100.0) to 0.0, turned to 20.0)) {
            val w = MappingPlanner.plan("a", "A", MappingSettings(area, MappingPreset.QUICK_MAP), null, null).mission!!.waypoints
            val off = ((bearing(w[0].position, w[1].position) - edge) % 90 + 90) % 90
            assertTrue(off < 0.5 || off > 89.5, "lines are $off degrees off the edges")
        }
    }

    @Test fun speedLeavesTimeForThePhoto() {
        for (h in listOf(20.0, 60.0, 120.0)) MappingPlanner.plan("a", "A", MappingSettings(square(200.0), heightAboveGround = h), null, null).mission!!.waypoints
            .filter { it.photoSpacing != null }.forEach { assertTrue(it.photoSpacing!! / it.speed >= Mini2Camera.MIN_PHOTO_INTERVAL_S - 1e-9) }
    }

    @Test fun followsTheGround() {
        val t = hill()
        val m = MappingPlanner.plan("a", "A", MappingSettings(square(200.0), followTerrain = true), O, t).mission!!
        val g0 = t.elevation(O)!!
        m.waypoints.forEach { assertEquals(60.0, it.height - (t.elevation(it.position)!! - g0), 0.5) }
        assertTrue(m.waypoints.maxOf { it.height } > 95)
        val c = MissionChecks.check(m, at(100.0, 0.0), t, Limits(maxHeight = 200.0))
        assertTrue(c.errors.any { "Plan it again" in it })
    }

    @Test fun rejectsBadPlans() {
        fun err(s: MappingSettings, t: TerrainGrid? = null) = MappingPlanner.plan("a", "A", s, O, t).error
        assertNotNull(err(MappingSettings(emptyList())))
        assertNotNull(err(MappingSettings(square(5.0))))
        assertNotNull(err(MappingSettings(square(100.0), heightAboveGround = 5.0)))
        assertNotNull(err(MappingSettings(square(100.0), followTerrain = true)))
        assertNotNull(err(MappingSettings(square(100.0), sideOverlap = 1.0)))
        assertNotNull(err(MappingSettings(square(100_000.0))))
    }

    @Test fun checksCatchDanger() {
        fun c(w: List<Waypoint>, t: TerrainGrid? = null) = MissionChecks.check(Mission(id = "a", name = "A", waypoints = w), O, t, Limits())
        assertTrue(c(listOf(Waypoint(at(50.0, 0.0), 30.0))).ok)
        assertFalse(c(listOf(Waypoint(at(50.0, 0.0), 130.0))).ok)
        assertFalse(c(listOf(Waypoint(at(900.0, 0.0), 30.0))).ok)
        assertFalse(c(listOf(Waypoint(at(50.0, 0.0), 1.0))).ok)
        assertFalse(c(listOf(Waypoint(at(50.0, 0.0), 30.0), Waypoint(at(300.0, 0.0), 30.0)), hill()).ok) // flies into the hill
        assertTrue(c(listOf(Waypoint(at(50.0, 0.0), 30.0), Waypoint(at(-300.0, 0.0), 30.0)), hill()).ok)
    }

    @Test fun splitsAcrossBatteries() {
        val m = MappingPlanner.plan("a", "A", MappingSettings(square(400.0)), O, null).mission!!
        val parts = Estimator.split(m, O)
        assertTrue(parts.size > 1)
        parts.forEach { assertTrue(Estimator.estimate(it, O).seconds <= Estimator.USABLE_SECONDS) }
        assertEquals(m.waypoints.last(), parts.last().waypoints.last())
        parts.zipWithNext { a, b -> assertEquals(a.waypoints.last().position, b.waypoints[0].position) }
        assertEquals(m.length, parts.sumOf { it.length }, 0.01)
    }

    @Test fun filesRoundTrip() {
        val m = MappingPlanner.plan("a", "A & B", MappingSettings(square(100.0)), O, null).mission!!
        assertEquals(m, Mission.fromJson(m.toJson()))
        assertTrue("A &amp; B" in m.toKml())
        assertEquals(m.waypoints.size, KmlImport.points(m.toKml()).size)
        for (bad in listOf("", "{}", "[]", "hello", """{"formatVersion":99}""", """{"formatVersion":1}""", """{"formatVersion":"x"}"""))
            assertFailsWith<IllegalArgumentException>(bad) { Mission.fromJson(bad) }
    }

    @Test fun terrainServiceReply() {
        val r = TerrainRequest(square(50.0), 20.0)
        assertTrue(r.body(0).startsWith("geometry=%7B"))
        assertNull(r.result())
        assertFalse(r.accept(0, "<html>"))
        val n = Regex("%5B-").findAll(r.body(0)).count()
        assertTrue(r.accept(0, """{"samples":[${(0 until n).joinToString(",") { """{"locationId":$it,"value":"${100 + it}"}""" }}]}"""))
        assertNotNull(r.result()!!.elevation(at(25.0, 25.0)))
        assertNull(r.result()!!.elevation(at(5000.0, 0.0)))
    }
}
