package kite.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import java.io.File
import org.junit.Assert.*
import org.junit.*
import org.junit.runner.RunWith
import org.junit.rules.TestName
import org.junit.runners.MethodSorters

/** Drives the real screens on an emulator, flying the simulated drone. */
@RunWith(AndroidJUnit4::class) @FixMethodOrder(MethodSorters.NAME_ASCENDING)
class FlightUiTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val d = UiDevice.getInstance(inst)
    private val shots = inst.targetContext.getExternalFilesDir("shots")!!
    private fun shot(n: String) { Thread.sleep(700); d.takeScreenshot(File(shots, "$n.png")) }
    /** On a slow emulator, a popup about Android's own home screen can cover the app. One about our app must still fail the test. */
    private fun closeLauncherPopup(): Boolean { if (d.findObject(By.text("Pixel Launcher isn't responding")) == null) return false; d.findObject(By.text("Close app"))?.click(); return d.wait(Until.gone(By.text("Pixel Launcher isn't responding")), 5000) }
    /** Setting this again drops UiAutomator's saved copy of the screen, which can be out of date. */
    private fun refresh() { inst.uiAutomation.serviceInfo = inst.uiAutomation.serviceInfo }
    private fun look(by: BySelector, what: String, sec: Long): UiObject2 {
        d.wait(Until.findObject(by), sec * 1000)?.let { return it }
        val popup = closeLauncherPopup(); refresh()
        return d.wait(Until.findObject(by), if (popup) sec * 1000 else 2000) ?: run { shot("missing-${what.filter(Char::isLetterOrDigit)}"); d.dumpWindowHierarchy(File(shots, "missing.xml")); throw AssertionError("Could not find \"$what\"") }
    }
    private fun gone(t: String, sec: Long) { if (d.wait(Until.gone(By.text(t)), sec * 1000)) return; refresh(); if (!d.wait(Until.gone(By.text(t)), 1000)) { shot("still-${t.filter(Char::isLetterOrDigit)}"); throw AssertionError("\"$t\" is still there") } }
    private fun find(t: String, sec: Long = 10) = look(By.text(t), t, sec)
    private fun desc(t: String, sec: Long = 10) = look(By.desc(t), t, sec)
    private fun starts(t: String, sec: Long) = look(By.textStartsWith(t), t, sec)
    /** The screen can redraw between finding a button and pressing it. The press has not happened then, so it is safe to look again. */
    private fun press(get: () -> UiObject2) { for (i in 0..4) try { get().click(); break } catch (e: StaleObjectException) { if (i == 4) throw e; Thread.sleep(400); refresh() }; Thread.sleep(400) }
    private fun tap(t: String) = press { find(t) }

    @Before fun open() {
        d.executeShellCommand("settings put secure immersive_mode_confirmations confirmed") // Android's own one-time hint about full screen
        // Do not press Home first: Android can handle it after the launch and cover the app.
        val c = inst.targetContext
        c.startActivity(c.packageManager.getLaunchIntentForPackage(c.packageName)!!.addFlags(0x10008000)); find("Normal flying")
        if (mapping) { tap("Mapping and missions"); find("Plan") }
    }
    @get:Rule val name = TestName()
    private val mapping get() = !Regex("a[0-9]_.*").matches(name.methodName)
    /** Down the list, then back up in case a slow emulator let a swipe run on past it. */
    private fun scrollTo(t: String) { for (i in 0..32) { if (d.findObject(By.text(t)) != null) return; val w = d.displayWidth; val h = d.displayHeight; val (a, b) = if (i < 17) 78 to 55 else 60 to 75; d.swipe(w / 2, h * a / 100, w / 2, h * b / 100, 60); Thread.sleep(400) }; find(t, 2) }

    @Test fun a_manualFlight() {
        tap("Fly"); find("SIMULATOR"); shot("1-fly"); tap("Take off"); shot("2-takeoff-question"); d.findObjects(By.text("Take off")).last().click()
        find("STOP", 15); d.wait(Until.findObject(By.text("Normal")), 10_000); shot("3-hovering")
        tap("Land"); d.findObjects(By.text("Land")).last().click(); find("Take off", 20)
        tap("Flights"); Thread.sleep(4500); shot("4-flights")
    }

    @Test fun b_mapAnArea() {
        tap("Plan"); shot("5-plan"); tap("Make a map"); find("Drag to draw a square"); Thread.sleep(6000)
        val w = d.displayWidth; val h = d.displayHeight
        d.swipe(w * 35 / 100, h * 18 / 100, w * 60 / 100, h * 30 / 100, 30); starts("About", 5); look(By.textContains("As a 3D model"), "3D time", 5); shot("6-map-drawn"); tap("3D model"); find("3D structures"); shot("6-area-drawn")
        d.findObjects(By.text("Fly")).minBy { it.visibleCenter.y }.click(); starts("Take off and start", 8); d.wait(Until.gone(By.text("Checking ground heights…")), 40_000) /* USGS can be slow, and flying does not depend on it */; shot("7-launch")
        tap("Take off and start"); starts("Mission", 25); Thread.sleep(25_000); shot("8-mission")
        assertNotNull("progress shown", d.findObject(By.textContains("% done"))); tap("STOP"); find("Carry on"); shot("9-stopped")
        tap("Carry on"); gone("Carry on", 8)
        Thread.sleep(3000); tap("Fn"); find("Carry on"); shot("9b-stopped-by-fn")
    }

    @Test fun c_waypoints() {
        tap("Plan"); tap("Waypoint route"); Thread.sleep(3000)
        listOf(30 to 15, 60 to 20, 55 to 35).forEachIndexed { i, (x, y) -> d.click(d.displayWidth * x / 100, d.displayHeight * y / 100); find("Point ${i + 1} of ${i + 1}"); Thread.sleep(700) }
        find("Point 3 of 3"); shot("10-waypoints"); tap("Undo"); Thread.sleep(1000)
        refresh(); starts("2 points", 5)
    }

    @Test fun d_settings() { tap("Settings"); find("Maximum height"); shot("11-settings")
        d.findObject(By.scrollable(true)).scrollUntil(Direction.DOWN, Until.findObject(By.text("Take a photo"))); tap("Take a photo"); shot("12-fn-button")
        assertTrue("choice kept", inst.targetContext.getSharedPreferences("kite", 0).getInt("fn", 0) == 1); tap("Camera down or level")
    }

    /** Normal flying: photos, video, a QuickShot stopped by Fn, a panorama, settings, then the album. */
    @Test fun a1_normalFlying() {
        shot("20-home"); tap("Normal flying"); find("SIMULATOR"); shot("21-normal"); tap("Take off"); d.findObjects(By.text("Take off")).last().click(); find("Land", 15); d.wait(Until.findObject(By.text("Normal")), 10_000)
        gone("STOP", 10) // it stays for two seconds after takeoff, then flying is by hand
        desc("Take photo").click(); find("Photo taken."); shot("22-photo")
        tap("Photo"); find("QuickShots"); shot("23-modes"); tap("Video"); d.pressBack(); desc("Record video").click(); Thread.sleep(3000); desc("Stop").click(); desc("Record video")
        tap("Up"); Thread.sleep(4500); tap("Video"); tap("Pano"); starts("Start wide", 5); shot("24-panorama"); starts("Start wide", 5).click(); find("STOP", 15); d.wait(Until.findObject(By.textContains(" of 9")), 10_000); Thread.sleep(9000); shot("25-panorama-flying")
        tap("Fn"); gone("STOP", 8); shot("26-stopped")
        tap("Pano"); tap("QuickShots"); starts("Needs clear air", 5); shot("27-quickshot"); tap("Rocket"); starts("Start rocket", 5).click(); find("STOP", 15); Thread.sleep(4000); shot("27b-rocket"); tap("Fn"); gone("STOP", 8); desc("Set up")
        desc("Flight settings").click(); find("Maximum height"); shot("28-safety"); tap("Camera"); scrollTo("ISO"); shot("29-camera"); tap("Control"); scrollTo("Calibrate camera gimbal"); shot("30-control"); tap("Signal"); scrollTo("Live stream…"); shot("30b-signal"); tap("About"); find("Simulated Mini 2"); shot("30c-about"); d.pressBack()
        tap("Land"); d.findObjects(By.text("Land")).last().click(); find("Take off", 60); tap("Album"); find("On the drone"); Thread.sleep(1500); shot("31-album"); desc("DJI_0001.JPG")
        d.pressBack(); find("Take off"); d.pressBack(); tap("Find my drone"); starts("Last seen", 5); Thread.sleep(3000); shot("32-find")
    }

    /** A whole panorama joined into one picture, then a video copied while recording, trimmed and saved. */
    @Test fun a2_panoramaAndVideo() {
        tap("Normal flying"); find("SIMULATOR"); desc("Flight settings").click(); find("Airspace here"); shot("33-airspace"); tap("Camera"); scrollTo("Histogram"); desc("Histogram").click(); scrollTo("Save the live picture while recording"); desc("Save the live picture while recording").click(); d.pressBack()
        tap("Take off"); d.findObjects(By.text("Take off")).last().click(); find("Land", 15); gone("STOP", 15); repeat(3) { tap("Up"); Thread.sleep(2500) }
        desc("Histogram"); shot("34-histogram")
        // The test before this one leaves it on QuickShots.
        (d.findObject(By.text("QuickShots")) ?: find("Photo")).click(); tap("Video"); d.pressBack(); desc("Record video").click(); Thread.sleep(9000); desc("Stop").click(); desc("Record video")
        tap("Video"); tap("Pano"); starts("Start wide", 5).click(); find("STOP", 15); gone("STOP", 180)
        tap("Land"); d.findObjects(By.text("Land")).last().click(); find("Take off", 60)
        tap("Album"); find("Your last panorama, 9 photos", 20); shot("35-album-panorama"); tap("Join into one picture"); starts("Your panorama is saved", 180); Thread.sleep(2500); shot("36-panorama-joined")
        refresh() // the new panorama has just moved the video along
        look(By.descStartsWith("LIVE_"), "live copy", 10).click(); find("Save as a new video"); Thread.sleep(2500); shot("37-video"); tap("Play"); Thread.sleep(1500)
        val r = desc("Part to keep").visibleBounds; d.swipe(r.left + 30, r.centerY(), r.centerX(), r.centerY(), 40); Thread.sleep(800); shot("38-video-trimmed"); tap("Save as a new video"); starts("Your new video is saved", 30); look(By.descStartsWith("EDIT_"), "trimmed video", 10); shot("39-phone-album")
    }

    /** Every mode's panel, the full camera bar, then a hyperlapse made into a video. */
    @Test fun a5_modesAndHyperlapse() {
        tap("Normal flying"); find("SIMULATOR"); tap("Take off"); d.findObjects(By.text("Take off")).last().click(); find("Land", 15); gone("STOP", 15); repeat(2) { tap("Up"); Thread.sleep(2500) }
        desc("AUTO, change to professional").click(); look(By.descStartsWith("White balance"), "white balance", 5).click(); find("White balance"); Thread.sleep(600); shot("50-white-balance"); desc("Close White balance").click()
        look(By.descStartsWith("Exposure"), "exposure", 5).click(); tap("Manual"); look(By.descStartsWith("ISO"), "ISO", 5).click(); tap("200"); Thread.sleep(500); shot("51-manual"); look(By.desc("ISO, 200"), "ISO 200", 5)
        look(By.descStartsWith("Exposure"), "exposure", 5).click(); tap("Auto"); desc("PRO, change to automatic").click()
        (d.findObject(By.text("QuickShots")) ?: d.findObject(By.text("Pano")) ?: d.findObject(By.text("Video")) ?: find("Photo")).click(); Thread.sleep(500); tap("Photo"); tap("AEB"); shot("52-photo-modes"); tap("Timed"); find("A photo every"); shot("53-timed")
        tap("Pano"); tap("Vertical"); starts("Start vertical", 5); shot("54-pano"); tap("QuickShots"); tap("Helix"); starts("Start helix", 5); shot("55-quickshots"); tap("Hyperlapse"); tap("Circle"); starts("Start circle", 5); shot("56-hyperlapse"); tap("Still"); tap("3 s"); press { starts("Start still", 5) }; find("STOP", 15)
        d.wait(Until.findObject(By.textContains(" of 75")), 15_000); shot("57-hyperlapse-flying"); gone("STOP", 260)
        land(); tap("Album"); find("Your last hyperlapse, 75 photos", 20); shot("58-album-hyperlapse"); tap("Make video"); starts("Your hyperlapse is saved", 180); refresh(); look(By.descStartsWith("HYPER_"), "hyperlapse video", 15).click(); find("Save as a new video"); Thread.sleep(2500); tap("Play"); Thread.sleep(1500); shot("59-hyperlapse-video")
    }

    /** How much work the flying screen makes for the phone while the drone hovers. Written down, not judged, because test machines differ. */
    @Test fun a3_effort() {
        tap("Normal flying"); find("SIMULATOR"); tap("Take off"); d.findObjects(By.text("Take off")).last().click(); find("Land", 15); gone("STOP", 15); Thread.sleep(3000)
        d.executeShellCommand("dumpsys gfxinfo ${inst.targetContext.packageName} reset"); val cpu = android.os.Process.getElapsedCpuTime(); val at = android.os.SystemClock.elapsedRealtime()
        var main = 0L; inst.runOnMainSync { main = android.os.SystemClock.currentThreadTimeMillis() }; Thread.sleep(20_000); inst.runOnMainSync { main = android.os.SystemClock.currentThreadTimeMillis() - main }
        val sec = (android.os.SystemClock.elapsedRealtime() - at) / 1000.0
        val frames = d.executeShellCommand("dumpsys gfxinfo ${inst.targetContext.packageName}").lines().filter { Regex("Total frames|Janky frames:|50th|90th|99th").containsMatchIn(it) && "gpu" !in it }.take(5).joinToString("; ") { it.trim() }
        File(shots, "effort.txt").writeText("All threads %.0f%% of one core, main thread %.0f%%. %s\n".format((android.os.Process.getElapsedCpuTime() - cpu) / sec / 10, main / sec / 10, frames))
        land()
    }
    private fun land() { tap("Land"); d.findObjects(By.text("Land")).last().click(); find("Take off", 90) }

    /** The dial, drone status, brightness lock, large map, Fn's second press, and the battery's own return home. */
    @Test fun a4_dialStatusAndReturn() {
        tap("How to fly"); find("1. Before you go"); tap("3. The sticks"); shot("40-guide"); d.pressBack()
        tap("Normal flying"); find("SIMULATOR"); tap("Take off"); d.findObjects(By.text("Take off")).last().click(); find("Land", 15); gone("STOP", 15); repeat(2) { tap("Up"); Thread.sleep(2500) }
        desc("Show the dial").click(); look(By.descStartsWith("Direction dial"), "dial", 5); val sim = Model.session!!.link as kite.core.SimDrone
        inst.runOnMainSync { sim.pilot = kite.core.Vec2(5.0, 5.0) }; Thread.sleep(6000); shot("41-dial"); inst.runOnMainSync { sim.pilot = kite.core.Vec2(0.0, 0.0) }
        desc("Hide this").click(); shot("42-hidden"); desc("Show the map").click()
        tap("SIMULATOR"); find("Drone status"); find("Compass and motion sensors"); Thread.sleep(800); shot("43-status"); d.pressBack()
        desc("Lock brightness").click(); desc("Unlock brightness").click(); desc("Lock brightness")
        d.swipe(d.displayWidth / 2, d.displayHeight / 2, d.displayWidth / 2, d.displayHeight / 2, 200); desc("Unlock brightness"); shot("44-held-to-lock"); desc("Unlock brightness").click()
        desc("Swap map and camera").click(); tap("Street map"); Thread.sleep(3000); shot("45-map"); tap("Satellite"); tap("Clear line"); gone("Clear line", 3)
        inst.runOnMainSync { Model.chooseFnTwice(kite.core.FnAction.SWAP_MAP); Model.chooseFn(kite.core.FnAction.NOTHING); Model.pressFn(); Model.pressFn() }; gone("Satellite", 5); gone("Street map", 5)
        inst.runOnMainSync { Model.chooseFnTwice(kite.core.FnAction.NOTHING); Model.chooseFn(kite.core.FnAction.CAMERA_TILT); sim.battery = 9.0 }
        find("Return now", 5); shot("46-return-question"); tap("Stay here"); gone("Return now", 3); inst.runOnMainSync { sim.battery = 100.0 }; land()
        d.pressBack(); tap("Flight records"); find("Flight records"); Thread.sleep(1500); look(By.textContains("photos, simulator"), "flight in the list", 15).click(); desc("Moment of the flight"); Thread.sleep(2500)
        val r = desc("Moment of the flight").visibleBounds; d.click(r.centerX(), r.centerY()); Thread.sleep(800); shot("47-replay")
    }
}
