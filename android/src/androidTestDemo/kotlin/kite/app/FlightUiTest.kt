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
    private fun find(t: String, sec: Long = 10): UiObject2 = d.wait(Until.findObject(By.text(t)), sec * 1000) ?: (if (closeLauncherPopup()) d.wait(Until.findObject(By.text(t)), sec * 1000) else null) ?: run { shot("missing-${t.filter(Char::isLetterOrDigit)}"); throw AssertionError("Could not find \"$t\"") }
    private fun tap(t: String) { find(t).click(); Thread.sleep(400) }
    private fun starts(t: String, sec: Long) { if (d.wait(Until.findObject(By.textStartsWith(t)), sec * 1000) == null) { shot("missing-${t.filter(Char::isLetterOrDigit)}"); d.dumpWindowHierarchy(File(shots, "missing.xml")); throw AssertionError("Nothing starts with \"$t\"") } }

    @Before fun open() {
        d.executeShellCommand("settings put secure immersive_mode_confirmations confirmed") // Android's own one-time hint about full screen
        // Do not press Home first: Android can handle it after the launch and cover the app.
        val c = inst.targetContext
        c.startActivity(c.packageManager.getLaunchIntentForPackage(c.packageName)!!.addFlags(0x10008000)); find("Normal flying")
        if (mapping) { tap("Mapping and missions"); find("SIMULATOR") }
    }
    @get:Rule val name = TestName()
    private val mapping get() = !name.methodName.startsWith("a1_")
    private fun desc(t: String, sec: Long = 10): UiObject2 = d.wait(Until.findObject(By.desc(t)), sec * 1000) ?: run { shot("missing-${t.filter(Char::isLetterOrDigit)}"); throw AssertionError("Could not find \"$t\"") }
    private fun scrollTo(t: String) { for (i in 0..8) { if (d.findObject(By.text(t)) != null) return; val w = d.displayWidth; val h = d.displayHeight; d.swipe(w / 2, h * 80 / 100, w / 2, h * 45 / 100, 25); Thread.sleep(300) }; find(t, 2) }

    @Test fun a_manualFlight() {
        shot("1-fly"); tap("Take off"); shot("2-takeoff-question"); d.findObjects(By.text("Take off")).last().click()
        find("STOP", 15); d.wait(Until.findObject(By.text("Normal")), 10_000); shot("3-hovering")
        tap("Land"); d.findObjects(By.text("Land")).last().click(); find("Take off", 20)
        tap("Flights"); Thread.sleep(4500); shot("4-flights")
    }

    @Test fun b_mapAnArea() {
        tap("Plan"); shot("5-plan"); tap("Map an area"); find("Drag to draw a square"); Thread.sleep(6000)
        val w = d.displayWidth; val h = d.displayHeight
        d.swipe(w * 35 / 100, h * 18 / 100, w * 60 / 100, h * 30 / 100, 30); starts("About", 5); shot("6-area-drawn")
        d.findObjects(By.text("Fly")).minBy { it.visibleCenter.y }.click(); starts("Take off and start", 8); shot("7-launch")
        tap("Take off and start"); starts("Mission", 25); Thread.sleep(25_000); shot("8-mission")
        assertNotNull("progress shown", d.findObject(By.textContains("% done"))); tap("STOP"); find("Carry on"); shot("9-stopped")
        tap("Carry on"); assertTrue(d.wait(Until.gone(By.text("Carry on")), 8000))
        Thread.sleep(3000); tap("Fn"); find("Carry on"); shot("9b-stopped-by-fn")
    }

    @Test fun c_waypoints() {
        tap("Plan"); tap("Waypoint route"); Thread.sleep(3000)
        listOf(30 to 15, 60 to 20, 55 to 35).forEachIndexed { i, (x, y) -> d.click(d.displayWidth * x / 100, d.displayHeight * y / 100); find("Point ${i + 1} of ${i + 1}"); Thread.sleep(700) }
        find("Point 3 of 3"); shot("10-waypoints"); tap("Undo"); Thread.sleep(1000)
        // Setting this again drops UiAutomator's saved copy of the screen, which can be out of date.
        inst.uiAutomation.serviceInfo = inst.uiAutomation.serviceInfo; starts("2 points", 5)
    }

    @Test fun d_settings() { tap("Settings"); find("Maximum height"); shot("11-settings")
        d.findObject(By.scrollable(true)).scrollUntil(Direction.DOWN, Until.findObject(By.text("Take a photo"))); tap("Take a photo"); shot("12-fn-button")
        assertTrue("choice kept", inst.targetContext.getSharedPreferences("kite", 0).getInt("fn", 0) == 1); tap("Camera down or level")
    }

    /** Normal flying: photos, video, a QuickShot stopped by Fn, a panorama, settings, then the album. */
    @Test fun a1_normalFlying() {
        shot("20-home"); tap("Normal flying"); find("SIMULATOR"); shot("21-normal"); tap("Take off"); d.findObjects(By.text("Take off")).last().click(); find("Land", 15); d.wait(Until.findObject(By.text("Normal")), 10_000)
        assertNull("no STOP while flying by hand", d.findObject(By.text("STOP")))
        desc("Take photo").click(); find("Photo taken."); shot("22-photo")
        tap("Photo"); find("QuickShots"); shot("23-modes"); tap("Video"); d.pressBack(); desc("Record video").click(); Thread.sleep(3000); desc("Stop").click(); desc("Record video")
        tap("Video"); tap("Panorama"); starts("Start wide", 5); shot("24-panorama"); d.findObject(By.textStartsWith("Start wide")).click(); find("STOP", 15); d.wait(Until.findObject(By.textContains(" of 9")), 10_000); Thread.sleep(9000); shot("25-panorama-flying")
        tap("Fn"); assertTrue("stopped", d.wait(Until.gone(By.text("STOP")), 8000)); shot("26-stopped")
        tap("Panorama"); tap("QuickShots"); starts("Tilt the camera down", 5); shot("27-quickshot"); tap("Rocket"); find("Climb to at least 10 ft first."); d.pressBack()
        desc("Flight settings").click(); find("Maximum height"); shot("28-safety"); tap("Camera"); scrollTo("ISO"); shot("29-camera"); tap("Control"); scrollTo("Calibrate camera gimbal"); shot("30-control"); tap("Signal"); find("Live stream…"); tap("About"); find("Simulated Mini 2"); d.pressBack()
        tap("Land"); d.findObjects(By.text("Land")).last().click(); find("Take off", 20); tap("Album"); find("On the drone"); Thread.sleep(1500); shot("31-album"); assertNotNull("photo on the card", d.findObject(By.desc("DJI_0001.JPG")))
        d.pressBack(); find("Take off"); d.pressBack(); tap("Find my drone"); starts("Last seen", 5); Thread.sleep(3000); shot("32-find")
    }
}
