package kite.core

/** The pages of the settings menu in normal flying. */
enum class Page(val title: String) { SAFETY("Safety"), CONTROL("Control"), CAMERA("Camera"), TRANSMISSION("Signal"), ABOUT("About") }

enum class OptionKind { CHOICE, SWITCH, ACTION }

/**
 * Settings that live in the aircraft, its camera or its controller. The screens are drawn from this list, so both phones match.
 * An aircraft that does not have one simply never reports it, and it is not shown.
 */
enum class Setting(val title: String, val page: Page, val kind: OptionKind, val note: String? = null, val ask: String? = null, val onGround: Boolean = false) {
    EXPOSURE_MODE("Exposure", Page.CAMERA, OptionKind.CHOICE),
    EXPOSURE_VALUE("Brightness (EV)", Page.CAMERA, OptionKind.CHOICE),
    ISO("ISO", Page.CAMERA, OptionKind.CHOICE),
    SHUTTER("Shutter", Page.CAMERA, OptionKind.CHOICE),
    WHITE_BALANCE("White balance", Page.CAMERA, OptionKind.CHOICE),
    ZOOM("Zoom", Page.CAMERA, OptionKind.CHOICE),
    VIDEO_SIZE("Video quality", Page.CAMERA, OptionKind.CHOICE),
    PHOTO_FORMAT("Photo format", Page.CAMERA, OptionKind.CHOICE),
    PHOTO_SHAPE("Photo shape", Page.CAMERA, OptionKind.CHOICE),
    INTERVAL("Timed shot every", Page.CAMERA, OptionKind.CHOICE),
    SUBTITLES("Save flight data with videos", Page.CAMERA, OptionKind.SWITCH, "Saves a subtitle file with height, position and camera settings."),
    ANTI_FLICKER("Anti-flicker", Page.CAMERA, OptionKind.CHOICE, "Stops lights from flickering in video. Use 60 Hz in North America."),
    FORMAT_CARD("Format memory card", Page.CAMERA, OptionKind.ACTION, ask = "This erases every photo and video on the card in the drone. It cannot be undone."),
    RESET_CAMERA("Reset camera settings", Page.CAMERA, OptionKind.ACTION, ask = "All camera settings go back to how they came."),

    BEGINNER("Beginner mode", Page.SAFETY, OptionKind.SWITCH, "Keeps the drone slow and within about 30 m of you."),
    LOW_BATTERY("Low battery warning", Page.SAFETY, OptionKind.CHOICE),
    SMART_RETURN("Return home when the battery is only enough for that", Page.SAFETY, OptionKind.SWITCH),
    FRONT_LIGHT("Drone lights", Page.SAFETY, OptionKind.SWITCH, "Turning them on can help you find the drone."),
    PROP_GUARD("Propeller guard fitted", Page.SAFETY, OptionKind.SWITCH, "Only for DJI's own guard. The drone flies slower and lands sooner.", "Turn this on only while the guard is fitted. The drone then stops checking its propellers and the wind.", true),
    LANDING_CHECK("Check the ground when landing", Page.SAFETY, OptionKind.SWITCH, "The drone looks for flat ground and asks you if it is not sure."),
    BEEP("Beep to help find the drone", Page.SAFETY, OptionKind.SWITCH, "The motors make a sound. Only works while the drone is on and in range.", onGround = true),
    COMPASS("Calibrate compass", Page.SAFETY, OptionKind.ACTION, "Only when Kite asks, or far from where you last flew.", "Go outside, away from metal and cars. After you start: hold the drone level and turn it all the way round, then point its nose down and turn it round again.", true),
    IMU("Calibrate IMU", Page.SAFETY, OptionKind.ACTION, "The sensors that keep the drone level.", "Take off the propellers. Put the drone on a flat, still table and do not touch it. It takes about 5 minutes. The drone may ask you to place it on each side.", true),

    GIMBAL_MODE("Camera movement", Page.CONTROL, OptionKind.CHOICE, "Follow keeps the horizon level. FPV tips with the drone, like looking out of a plane."),
    GIMBAL_UP("Let the camera tilt above level", Page.CONTROL, OptionKind.SWITCH, "Up to 20° up. The propellers may show in the picture."),
    GIMBAL_SPEED("Camera tilt speed", Page.CONTROL, OptionKind.CHOICE),
    GIMBAL_SMOOTH("Camera tilt smoothness", Page.CONTROL, OptionKind.CHOICE),
    GIMBAL_CALIBRATE("Calibrate camera gimbal", Page.CONTROL, OptionKind.ACTION, "If the horizon looks crooked.", "Put the drone on a flat, still table with the gimbal cover off. The camera will move by itself.", true),
    STICK_MODE("Stick layout", Page.CONTROL, OptionKind.CHOICE, "Mode 2 is the usual one: left stick for height and turning, right stick for moving.", "This changes what each stick does. Try it slowly, high above open ground.", true),
    CHARGE_PHONE("Charge the phone from the controller", Page.CONTROL, OptionKind.CHOICE),
    PAIR("Pair a controller", Page.CONTROL, OptionKind.ACTION, "Only for a new or repaired controller.", "Kite loses contact with the drone until pairing is done. Hold the drone's power button for 4 seconds until it beeps.", true),

    BAND("Radio band", Page.TRANSMISSION, OptionKind.CHOICE, "Automatic suits nearly every place."),
    CHANNEL_MODE("Channel", Page.TRANSMISSION, OptionKind.CHOICE),
    CHANNEL("Channel to stay on", Page.TRANSMISSION, OptionKind.CHOICE, "Used only when Channel is not automatic.");

    /** Ask first, because the change is hard to undo or alters how the aircraft flies. */
    val needsAsking: Boolean get() = ask != null
}

data class Choice(val id: String, val title: String)
/** What a setting is now, and what it could be. A switch is "on" or "off". */
data class SettingState(val value: String, val choices: List<Choice> = emptyList()) {
    val title: String get() = choices.firstOrNull { it.id == value }?.title ?: value
    val on: Boolean get() = value == "on"
}
data class Info(val name: String, val value: String)

enum class PhotoMode { SINGLE, BRACKET, TIMED }

/** The camera modes as DJI Fly groups them. */
enum class CaptureGroup(val title: String) { PHOTO("Photo"), VIDEO("Video"), QUICKSHOT("QuickShots"), HYPERLAPSE("Hyperlapse"), PANORAMA("Pano");
    val modes: List<Capture> get() = Capture.entries.filter { it.group == this }
}

/** What the shutter button does. */
enum class Capture(val title: String, val note: String, val group: CaptureGroup) {
    PHOTO("Single", "One photo each time you press the button", CaptureGroup.PHOTO),
    BRACKET("AEB", "Three photos from dark to bright, to combine later", CaptureGroup.PHOTO),
    TIMED("Timed", "A photo every few seconds until you stop it", CaptureGroup.PHOTO),
    VIDEO("Video", "Press to start and stop", CaptureGroup.VIDEO),
    QUICKSHOT("QuickShots", "The drone flies a short move by itself while filming", CaptureGroup.QUICKSHOT),
    HYPERLAPSE("Hyperlapse", "Many photos over a few minutes, made into a few seconds of video", CaptureGroup.HYPERLAPSE),
    PANORAMA("Pano", "The drone turns and takes a set of overlapping photos", CaptureGroup.PANORAMA);
    /** True when the drone flies the shot, so it is set up before it starts. */
    /** What the button that opens the modes says. */
    val button: String get() = if (this == PHOTO) "Photo" else title
    val flies: Boolean get() = this == QUICKSHOT || this == HYPERLAPSE || this == PANORAMA
}

/** A photo or video on the drone's memory card. */
data class CardFile(val id: String, val name: String, val date: String, val bytes: Long, val video: Boolean, val seconds: Int = 0)

fun interface FilesReply { fun reply(files: List<CardFile>, error: String?) }
fun interface PartDone { fun at(fraction: Double) }

/** The memory card in the aircraft. The live picture stops while it is open, so only open it after landing. Files are written to the paths given. */
interface Gallery {
    fun open(reply: FilesReply)
    fun thumbnail(file: CardFile, path: String, done: Done)
    fun preview(file: CardFile, path: String, done: Done)
    fun download(file: CardFile, path: String, progress: PartDone, done: Done)
    /** Plays a video straight from the card, in place of the live picture. */
    fun play(file: CardFile, done: Done)
    fun stopPlaying(done: Done)
    fun cancelDownload()
    fun delete(files: List<CardFile>, done: Done)
    fun close(done: Done)
}
