package kite.core
import kotlin.math.*
import kotlin.test.*

class ShotTest {
    private val words = { m: Double -> "${m.roundToInt()} m" }
    /** Hovering at [h] metres with the camera tilted down at something ahead. */
    private fun ready(h: Double = 20.0, tilt: Double = -45.0, limits: Limits = Limits()) = FlightTest.Rig().apply {
        s.applyLimits(limits); s.takeOff(); assertTrue(until(15.0) { !sim.telemetry.automatic && sim.telemetry.flying }); sim.pilotUp = 2.0
        assertTrue(until(120.0) { sim.telemetry.height >= h - 1 }); sim.pilotUp = 0.0; sim.setGimbal(tilt, 1.0); run(5.0)
    }

    @Test fun findsTheSubjectInThePicture() {
        val t = Telemetry(position = O, height = 20.0, gimbalPitch = -45.0, heading = 90.0); val p = LocalFrame(O).toLocal(ShotPlan.subject(t)!!)
        assertTrue(abs(p.e - 20) < 0.01 && abs(p.n) < 0.01); assertNull(ShotPlan.subject(t.copy(gimbalPitch = 0.0)))
    }

    @Test fun fliesEveryQuickShot() {
        for (wind in listOf(0.0, 6.0)) for (q in QuickShot.entries) {
            val r = ready(); r.sim.windEast = wind; r.run(3.0); val from = r.local(); val h = r.sim.telemetry.height
            val p = ShotPlan.quick(q, 30.0, r.sim.telemetry, r.s.limits, words); assertNull(p.problem, "$q: ${p.problem}"); assertNull(r.s.startShot(p))
            val subject = LocalFrame(O).toLocal(p.subject!!); var far = 0.0; var top = 0.0; var near = 1e9; var turned = 0.0; var was = (from - subject).bearing(); var aim = 0.0; var worstSpeed = 0.0; var filmed = 0
            assertTrue(r.until(240.0) { val t = r.sim.telemetry; val v = r.local() - subject; far = max(far, v.length); near = min(near, v.length); top = max(top, t.height); worstSpeed = max(worstSpeed, t.groundSpeed)
                if (q != QuickShot.ROCKET) { turned += wrapDeg(v.bearing() - was); was = v.bearing() }
                if (r.s.shot!!.stage == ShotEngine.Stage.MOVING && q != QuickShot.ROCKET) { aim = max(aim, abs(wrapDeg((v * -1.0).bearing() - t.heading))) }
                if (t.recording) filmed++; r.s.shot!!.stage == ShotEngine.Stage.DONE }, "$q never ended")
            val why = "$q wind $wind: ${r.s.shot!!.reason}, off ${(r.local() - from).length}, turned $turned, aim $aim, speed $worstSpeed"
            assertTrue("done" in r.s.shot!!.reason!!, why); assertTrue((r.local() - from).length < 2.5 && abs(r.sim.telemetry.height - h) < 2, why); r.run(4.0)
            assertTrue(aim < 12, why); assertTrue(worstSpeed < 9, why); assertTrue(filmed > 50, why); assertFalse(r.sim.telemetry.recording, why); assertFalse(r.s.automated, why)
            when (q) {
                QuickShot.ROCKET -> assertTrue(top > h + 27, why)
                QuickShot.DRONIE -> assertTrue(top > h + 15 && far > 45 && abs(turned) < 10, why)
                QuickShot.CIRCLE -> assertTrue(abs(abs(turned) - 360) < 10 && near > 17 && far < 24, why)
                QuickShot.HELIX -> assertTrue(abs(abs(turned) - 360) < 15 && far > 45, why)
                QuickShot.BOOMERANG -> assertTrue(abs(abs(turned) - 360) < 10 && far > 45, why)
            }
        }
    }

    @Test fun stopsAtOnceAndStopsFilming() {
        for (how in 0..3) {
            val r = ready(); assertNull(r.s.startShot(ShotPlan.quick(QuickShot.CIRCLE, 30.0, r.sim.telemetry, r.s.limits, words))); assertTrue(r.until(30.0) { r.sim.telemetry.groundSpeed > 3 })
            when (how) { 0 -> r.sim.buttons!!.pressed(RcButton.FUNCTION); 1 -> r.sim.sticksMoved = true; 2 -> r.s.stopNow(); 3 -> r.s.pauseMission() }
            val at = r.local(); r.run(4.0)
            assertTrue(r.sim.telemetry.groundSpeed < 0.3 && (r.local() - at).length < 6, "way $how: ${r.sim.telemetry.groundSpeed} ${(r.local() - at).length}"); assertFalse(r.sim.telemetry.recording, "way $how still filming"); assertFalse(r.s.missionActive)
        }
    }

    @Test fun stoppingBeforeItStartsMeansItNeverStarts() {
        val r = ready(); r.s.startShot(ShotPlan.quick(QuickShot.DRONIE, 30.0, r.sim.telemetry, r.s.limits, words)); r.s.stopNow(); r.run(8.0)
        assertTrue(r.sim.telemetry.groundSpeed < 0.3); assertFalse(r.sim.telemetry.recording); assertFalse(r.s.missionActive)
    }

    @Test fun refusesShotsThatDoNotFit() {
        val r = ready(); val t = r.sim.telemetry
        assertTrue("height" in ShotPlan.quick(QuickShot.ROCKET, 60.0, t, Limits(maxHeight = 60.0), words).problem!! || "limit" in ShotPlan.quick(QuickShot.ROCKET, 60.0, t, Limits(maxHeight = 60.0), words).problem!!)
        assertTrue("distance" in ShotPlan.quick(QuickShot.DRONIE, 60.0, t, Limits(maxDistance = 50.0), words).problem!!)
        assertTrue("Tilt" in ShotPlan.quick(QuickShot.CIRCLE, 30.0, t.copy(gimbalPitch = 0.0), Limits(), words).problem!!)
        assertTrue("close" in ShotPlan.quick(QuickShot.CIRCLE, 30.0, t.copy(gimbalPitch = -89.0), Limits(), words).problem!!)
        val p = ShotPlan.quick(QuickShot.CIRCLE, 30.0, t, r.s.limits, words); r.sim.pilot = Vec2(4.0, 0.0); r.run(3.0); r.sim.pilot = Vec2(0.0, 0.0); r.run(3.0); assertTrue("moved" in r.s.startShot(p)!!)
    }

    @Test fun landingDuringAShotLands() {
        val r = ready(); r.s.startShot(ShotPlan.quick(QuickShot.CIRCLE, 30.0, r.sim.telemetry, r.s.limits, words)); r.run(12.0); r.s.land()
        assertTrue(r.until(60.0) { !r.sim.telemetry.motorsOn }); assertFalse(r.s.missionActive)
    }

    @Test fun panoramasCoverEveryDirection() {
        for ((p, n) in listOf(Panorama.VERTICAL to 4, Panorama.WIDE to 9, Panorama.HALF to 21, Panorama.SPHERE to 26)) {
            val r = ready(); val from = r.local(); val had = r.sim.photos.size; assertNull(r.s.startShot(ShotPlan.panorama(p, r.sim.telemetry)))
            assertTrue(r.until(400.0) { r.s.shot!!.stage == ShotEngine.Stage.DONE }); assertTrue("done" in r.s.shot!!.reason!!, r.s.shot!!.reason); r.run(3.0)
            assertEquals(n, r.sim.photos.size - had); assertTrue((r.local() - from).length < 1); assertFalse(r.s.automated); assertTrue(abs(r.sim.telemetry.gimbalPitch) < 1)
            // Joining offers the newest photos, so it must stop offering once there is a newer one.
            assertEquals(n, r.s.panoramaPhotos); r.s.choose(Capture.PHOTO); r.s.shutter(); assertEquals(0, r.s.panoramaPhotos)
        }
    }

    @Test fun fliesEveryHyperlapse() {
        for (k in Hyperlapse.entries) {
            val r = ready(); r.sim.windEast = 3.0; r.run(4.0); val from = r.local(); val h = r.sim.telemetry.height; val had = r.sim.photos.size; val face = r.sim.telemetry.heading
            val p = ShotPlan.hyper(k, 40.0, 3, r.sim.telemetry, r.s.limits, words); assertNull(p.problem, "$k: ${p.problem}"); assertEquals(75, p.frames); assertNull(r.s.startShot(p)); val subject = LocalFrame(O).toLocal(p.subject!!); var fast = 0.0; var turned = 0.0; var was = (from - subject).bearing()
            assertTrue(r.until(320.0) { fast = max(fast, r.sim.telemetry.groundSpeed); if (k == Hyperlapse.CIRCLE) (r.local() - subject).bearing().let { turned += wrapDeg(it - was); was = it }; r.s.shot!!.stage == ShotEngine.Stage.DONE }, "$k never ended"); val moved = r.local() - from
            val why = "$k: ${r.s.shot!!.reason}, moved ${moved.length}, up ${r.sim.telemetry.height - h}, turned $turned, fastest $fast"; assertTrue("done" in r.s.shot!!.reason!!, why); assertEquals(75, r.sim.photos.size - had, why); assertEquals(75, r.s.lapsePhotos); assertEquals(0, r.s.panoramaPhotos); assertTrue(fast < 1.5, why)
            when (k) {
                Hyperlapse.STILL -> assertTrue(moved.length < 1.5, why)
                Hyperlapse.FORWARD -> assertTrue(abs(moved.length - 40) < 2 && abs(wrapDeg(moved.bearing() - face)) < 5, why)
                Hyperlapse.RISE -> assertTrue(abs(r.sim.telemetry.height - h - 40) < 2 && moved.length < 1.5, why)
                Hyperlapse.CIRCLE -> assertTrue(abs(abs(turned) - 360) < 8 && moved.length < 2.5, why)
            }
        }
    }

    @Test fun hyperlapsesAreCheckedAndStopAtOnce() {
        val r = ready(); val t = r.sim.telemetry; fun p(k: Hyperlapse, t: Telemetry, l: Limits = Limits(), n: Int = 3) = ShotPlan.hyper(k, 40.0, n, t, l, words).problem!!
        assertTrue("limit" in p(Hyperlapse.RISE, t, Limits(maxHeight = 40.0))); assertTrue("limit" in p(Hyperlapse.FORWARD, t, Limits(maxDistance = 30.0))); assertTrue("Tilt" in p(Hyperlapse.CIRCLE, t.copy(gimbalPitch = 0.0)))
        assertTrue("battery" in p(Hyperlapse.STILL, t.copy(flightLeft = 400), n = 8)); assertTrue("room" in p(Hyperlapse.STILL, t.copy(flightLeft = 0, photosLeft = 20)))
        assertNull(r.s.startShot(ShotPlan.hyper(Hyperlapse.FORWARD, 40.0, 3, t, r.s.limits, words))); r.run(60.0); r.sim.buttons!!.pressed(RcButton.FUNCTION); r.run(3.0); val n = r.sim.photos.size; val at = r.local(); assertTrue(n > 10); r.run(10.0); assertEquals(n, r.sim.photos.size); assertTrue((r.local() - at).length < .5); assertFalse(r.s.missionActive)
    }

    @Test fun everyModeBelongsToOneGroup() { assertEquals(Capture.entries.toList(), CaptureGroup.entries.flatMap { it.modes }); assertEquals(listOf(Capture.PHOTO, Capture.BRACKET, Capture.TIMED), CaptureGroup.PHOTO.modes) }

    @Test fun shutterDoesWhatEachModeSays() {
        val r = ready(); fun photos() = r.sim.photos.size
        r.s.choose(Capture.PHOTO); r.s.shutter(); assertEquals(1, photos()); r.s.choose(Capture.BRACKET); r.s.shutter(); assertEquals(4, photos())
        r.s.choose(Capture.TIMED); r.s.shutter(); r.run(7.0); assertTrue(r.sim.telemetry.shooting); r.s.choose(Capture.VIDEO); assertEquals(Capture.TIMED, r.s.capture); r.s.shutter(); r.run(0.2); val n = photos(); assertTrue(n in 7..9, "$n"); r.run(5.0); assertEquals(n, photos())
        r.s.choose(Capture.PHOTO); r.s.delay = 5; r.s.shutter(); r.run(3.0); assertEquals(n, photos()); assertEquals(2, r.s.countdown); r.run(3.0); assertEquals(n + 1, photos()); assertEquals(0, r.s.countdown)
        r.s.shutter(); r.run(1.0); r.s.shutter(); r.run(8.0); assertEquals(n + 1, photos())
        r.s.choose(Capture.VIDEO); r.s.shutter(); r.run(5.0); assertTrue(r.sim.telemetry.recording); r.s.shutter(); r.run(0.2); assertFalse(r.sim.telemetry.recording)
        var files = emptyList<CardFile>(); r.sim.gallery.open { f, _ -> files = f }; assertTrue(files[0].video && files[0].seconds in 4..6); assertEquals(n + 2, files.size)
    }

    @Test fun settingsChangeAndRiskyOnesWaitForLanding() {
        val r = ready(); r.s.change(Setting.ISO, "400"); assertEquals("400", r.sim.options.getValue(Setting.ISO).value)
        r.s.change(Setting.STICK_MODE, "STYLE_1"); assertEquals("STYLE_2", r.sim.options.getValue(Setting.STICK_MODE).value)
        r.s.land(); assertTrue(r.until(60.0) { !r.sim.telemetry.motorsOn }); r.s.change(Setting.STICK_MODE, "STYLE_1"); assertEquals("STYLE_1", r.sim.options.getValue(Setting.STICK_MODE).value)
        r.s.change(Setting.RESET_CAMERA, ""); assertEquals("100", r.sim.options.getValue(Setting.ISO).value); assertEquals("STYLE_1", r.sim.options.getValue(Setting.STICK_MODE).value)
    }

    @Test fun takesOffWithoutGpsOnlyWhenAsked() {
        val r = FlightTest.Rig(); r.sim.weakGps = true; r.run(0.5); r.s.takeOff(); r.run(5.0); assertFalse(r.sim.telemetry.flying); r.s.takeOffWithoutGps(); r.run(5.0); assertTrue(r.sim.telemetry.flying)
    }

    @Test fun climbButtonsWorkOnlyWhenFlyingByHand() {
        val r = FlightTest.Rig(); r.sim.nudge(5.0); r.run(2.0); assertEquals(0.0, r.sim.telemetry.height)
        r.s.takeOff(); assertTrue(r.until(15.0) { !r.sim.telemetry.automatic && r.sim.telemetry.flying }); r.run(2.0); val h = r.sim.telemetry.height
        r.sim.nudge(5.0); r.run(8.0); assertTrue(abs(r.sim.telemetry.height - h - 5) < 0.4, "${r.sim.telemetry.height} from $h")
        r.sim.nudge(-50.0); r.run(12.0); assertTrue(r.sim.telemetry.height in 1.2..2.0, "${r.sim.telemetry.height}")
        // A stop also stops a climb.
        r.sim.nudge(60.0); r.run(2.0); r.s.land(); r.run(1.0); r.s.stopNow(); r.run(3.0); val at = r.sim.telemetry.height; r.run(4.0); assertTrue(abs(r.sim.telemetry.height - at) < 0.3)
    }
}
