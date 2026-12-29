package kite.core

import kotlinx.serialization.Serializable

@Serializable enum class LinkLossAction { HOVER, RETURN_HOME, LAND }

@Serializable
data class Limits(
    val maxHeight: Double = 120.0,
    val maxDistance: Double = 500.0,
    val returnHeight: Double = 40.0,
    val linkLoss: LinkLossAction = LinkLossAction.RETURN_HOME,
    /** A mission turns for home at this battery percentage. */
    val missionReserve: Int = 30,
)

/** Everything the aircraft reports. Times are milliseconds from the same clock as [KiteSession.tick]. */
data class Telemetry(
    val connected: Boolean = false,
    val updatedAt: Long = 0,
    val model: String = "",
    val position: GeoPoint? = null,
    val home: GeoPoint? = null,
    val height: Double = 0.0,
    val north: Double = 0.0, val east: Double = 0.0, val up: Double = 0.0,
    val heading: Double = 0.0,
    val gimbalPitch: Double = 0.0,
    val satellites: Int = 0,
    val gpsGood: Boolean = false,
    val motorsOn: Boolean = false,
    val flying: Boolean = false,
    /** Taking off, landing or returning home under the aircraft's own control. */
    val automatic: Boolean = false,
    val landingNeedsConfirm: Boolean = false,
    val mode: String = "",
    val windWarning: Boolean = false,
    val battery: Int = 0,
    val batteryTemp: Double = 0.0,
    val signal: Int = 0,
    /** The pilot has a control stick away from centre. */
    val sticksMoved: Boolean = false,
    val recording: Boolean = false,
    val recordSeconds: Int = 0,
    val videoMode: Boolean = false,
    val photosLeft: Int = 0,
    val cardReady: Boolean = false,
    val warnings: List<String> = emptyList(),
    /** A timed series of photos is under way. */
    val shooting: Boolean = false,
    /** Seconds of video that still fit on the card. */
    val videoLeft: Int = 0,
    /** What the aircraft thinks is left in the battery, in seconds of flight. 0 when it does not say. */
    val flightLeft: Int = 0,
    /** Signal from the controller up to the aircraft. [signal] is the picture coming down. */
    val uplink: Int = 0,
    val volts: Double = 0.0,
    /** How far the aircraft leans, in degrees: right side down, and nose up. */
    val roll: Double = 0.0, val pitch: Double = 0.0,
    /** Returning home by itself. */
    val returning: Boolean = false,
    /** Seconds until the aircraft turns for home because of its battery, or 0. The pilot can still say no. */
    val returnCountdown: Int = 0,
    /** Battery percentage the aircraft thinks it needs to get home, or 0. */
    val returnBattery: Int = 0,
    /** How many times the battery has been used up. */
    val cycles: Int = 0,
    /** What is wrong with the compass and motion sensors, or empty. */
    val sensorProblem: String = "",
) {
    val groundSpeed: Double get() = Vec2(east, north).length
    val distanceHome: Double? get() = if (home != null && position != null) distance(home, position) else null
}

/** Metres per second over the ground, plus the compass heading to hold. */
data class StickCommand(val north: Double, val east: Double, val up: Double, val heading: Double)

/** Reports the end of a command. [error] is null when it worked. */
fun interface Done { fun done(error: String?) }

/** Buttons on the controller. FUNCTION is "Fn" on the Mini 2's controller. PAUSE is also its return-home button. */
enum class RcButton { FUNCTION, PAUSE }
fun interface ButtonListener { fun pressed(button: RcButton) }

/** What the Fn button does while the pilot is flying by hand. During automatic flight it always stops the aircraft. Saved by number, so add new ones at the end. */
enum class FnAction(val title: String) {
    CAMERA_TILT("Camera down or level"), PHOTO("Take a photo"), VIDEO("Start or stop video"), NOTHING("Nothing"),
    SWAP_MAP("Swap map and picture"), LOCK_EXPOSURE("Lock brightness"), ZOOM("Zoom"), LIGHTS("Drone lights on or off"),
}

/** One aircraft: a real Mini 2 through DJI's SDK, or the simulated one. Call from the main thread only. */
interface DroneLink {
    val telemetry: Telemetry
    /** Called on the main thread the moment a button goes down, so a quick press is never missed. */
    var buttons: ButtonListener?
    fun poll(now: Long)
    fun takeOff(done: Done)
    fun land(done: Done)
    fun confirmLanding(done: Done)
    fun goHome(done: Done)
    fun cancelAutomatic(done: Done)
    fun setHomeHere(done: Done)
    /** Moves the home point, for a pilot who has walked. The aircraft refuses a place far from it and from the phone. */
    fun setHome(place: GeoPoint, done: Done)
    /** Answers the aircraft when it wants to go home because of its battery. */
    fun answerReturn(yes: Boolean, done: Done)
    fun applyLimits(limits: Limits, done: Done)
    /** Takes or gives back stick control. */
    fun setControl(enabled: Boolean, done: Done)
    fun send(command: StickCommand)
    fun setGimbal(pitch: Double, seconds: Double)
    fun setVideoMode(video: Boolean, done: Done)
    fun takePhoto(done: Done)
    fun startVideo(done: Done)
    fun stopVideo(done: Done)
    fun lockExposure(locked: Boolean, done: Done)

    /** Settings the connected aircraft has, with their values. */
    val options: Map<Setting, SettingState>
    /** Names, versions and serial numbers for the About page. */
    val info: List<Info>
    /** Asks the aircraft for its settings again. [options] fills in as answers arrive. */
    fun readOptions()
    /** Changes a setting, or runs it if it is an action ([value] is then ignored). */
    fun change(setting: Setting, value: String, done: Done)
    fun setPhotoMode(mode: PhotoMode, done: Done)
    fun stopPhotos(done: Done)
    /** Sets the brightness from one spot in the picture. Both go from 0 to 1, from the top left. */
    fun meterAt(x: Double, y: Double, done: Done)
    val gallery: Gallery
}
