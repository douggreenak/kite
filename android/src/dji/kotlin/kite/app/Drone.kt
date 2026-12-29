package kite.app

import android.Manifest
import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dji.common.camera.SettingsDefinitions
import dji.common.error.DJIError
import dji.common.error.DJISDKError
import dji.common.flightcontroller.ConnectionFailSafeBehavior
import dji.common.flightcontroller.FlightMode
import dji.common.flightcontroller.FlightWindWarning
import dji.common.flightcontroller.GPSSignalLevel
import dji.common.flightcontroller.SmartRTHState
import dji.common.flightcontroller.imu.CalibrationState
import dji.common.flightcontroller.imu.SensorState
import dji.common.flightcontroller.virtualstick.*
import dji.common.gimbal.Rotation
import dji.common.gimbal.RotationMode
import dji.common.util.CommonCallbacks
import dji.sdk.base.BaseComponent
import dji.sdk.base.BaseProduct
import dji.sdk.camera.VideoFeeder
import dji.sdk.codec.DJICodecManager
import dji.sdk.products.Aircraft
import dji.sdk.sdkmanager.DJISDKInitEvent
import dji.sdk.sdkmanager.DJISDKManager
import kite.core.*
import kite.core.Limits
import kotlin.math.abs

/** Starts DJI's SDK and owns the one real aircraft. */
object Drone {
    const val REAL = true
    var status by mutableStateOf(Loader.problem ?: "Starting DJI's SDK…"); private set
    private val main = Handler(Looper.getMainLooper())
    private val loaded = Loader.problem == null
    private var started = false
    private val link by lazy { DjiLink() }

    fun permissions(): Array<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT <= 29) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }.toTypedArray()

    fun real(): DroneLink? = if (loaded) link else null

    /** Null when nothing is being streamed, otherwise how it is going. */
    var streaming by mutableStateOf<String?>(null); private set
    /** Sends the live picture to a streaming service. The address holds a private key, so it is never saved or logged. */
    fun stream(url: String, say: (String) -> Unit) {
        val m = DJISDKManager.getInstance().liveStreamManager ?: return say("Live streaming is not ready.")
        streaming = "Connecting…"
        kotlin.concurrent.thread {
            val r = try { if (m.isStreaming) m.stopStream(); m.liveUrl = url; m.setAudioStreamingEnabled(false); m.startStream().also { if (it == 0) m.setStartTime() } } catch (e: Throwable) { -1 }
            main.post { if (r == 0) streaming = "Live" else { streaming = null; say("The stream did not start (code $r). Check the address and the phone's internet.") } }
        }
    }
    /** The view that shows the live video, so the histogram and the saved copy can look at it. */
    internal var screen: java.lang.ref.WeakReference<TextureView>? = null
    fun picture(width: Int): android.graphics.Bitmap? = try { screen?.get()?.takeIf { it.isAvailable }?.getBitmap(width, width * 9 / 16) } catch (e: Throwable) { null }
    fun stopStream() { streaming = null; kotlin.concurrent.thread { try { DJISDKManager.getInstance().liveStreamManager?.stopStream() } catch (e: Throwable) { } } }

    /** True when there is no DJI key yet, or DJI turned it down. */
    var needsKey by mutableStateOf(false); private set
    var hasKey by mutableStateOf(false); private set
    private var used: String? = null
    private fun saved(c: Context) = c.getSharedPreferences("dji", 0).getString("key", null)?.takeIf { it.isNotBlank() }
        ?: c.packageManager.getApplicationInfo(c.packageName, 128).metaData?.get("com.dji.sdk.API_KEY")?.toString()?.takeIf { it.isNotBlank() }

    /** Keeps the pilot's own key on this phone and starts with it. Returns what is wrong with it, or null. */
    fun useKey(context: Context, key: String): String? {
        val k = key.filterNot { it.isWhitespace() }
        if (!Regex("[A-Za-z0-9]{16,64}").matches(k)) return "That does not look like a DJI key. It is a line of 24 letters and numbers."
        if (loaded && link.telemetry.motorsOn) return "Land first."
        context.getSharedPreferences("dji", 0).edit().putString("key", k).commit()
        // DJI's SDK takes one key each time the app starts, so a different one needs a fresh start.
        if (used != null && used != k) { context.startActivity(android.content.Intent.makeRestartActivityTask(android.content.ComponentName(context, MainActivity::class.java))); Runtime.getRuntime().exit(0) }
        start(context); return null
    }

    /** The controller was plugged in while Kite was open. DJI's SDK only looks for it when told. */
    fun plugged(context: Context, intent: android.content.Intent) {
        if (loaded && intent.action == android.hardware.usb.UsbManager.ACTION_USB_ACCESSORY_ATTACHED) context.sendBroadcast(android.content.Intent(DJISDKManager.USB_ACCESSORY_ATTACHED))
    }

    fun start(context: Context) {
        if (!loaded || started) return
        val k = saved(context); hasKey = k != null
        if (k == null) { needsKey = true; status = "Kite needs a free DJI key before it can connect to a drone."; return }
        started = true; needsKey = false; status = "Checking your DJI key…"
        if (used == null) { used = k; DJISDKManager.setAppKey(k) }
        try {
            DJISDKManager.getInstance().registerApp(context.applicationContext, object : DJISDKManager.SDKManagerCallback {
                override fun onRegister(e: DJIError?) { main.post {
                    if (e == DJISDKError.REGISTRATION_SUCCESS) { status = "Ready. Connect the controller."; DJISDKManager.getInstance().startConnectionToProduct() }
                    else { started = false; needsKey = true; status = when (e) {
                        // DJI answers with INVALID_METADATA when the key and the package name do not belong together.
                        DJISDKError.INVALID_METADATA, DJISDKError.INVALID_APP_KEY, DJISDKError.APP_KEY_NOT_EXIST, DJISDKError.APP_KEY_INVALID_PLATFORM -> "DJI did not accept this key. Check that you copied all of it, that it is for Android, and that its package name on DJI's site is ${context.packageName}"
                        else -> "Could not check your DJI key: ${e?.description?.trim()?.trimEnd('.') ?: "unknown error"}. The first start needs internet."
                    } }
                } }
                override fun onProductDisconnect() { main.post { link.detach(); status = "Drone disconnected." } }
                override fun onProductConnect(p: BaseProduct?) = connect(p)
                override fun onProductChanged(p: BaseProduct?) = connect(p)
                override fun onComponentChange(k: BaseProduct.ComponentKey?, old: BaseComponent?, new: BaseComponent?) = connect(DJISDKManager.getInstance().product)
                override fun onInitProcess(e: DJISDKInitEvent?, n: Int) = Unit
                override fun onDatabaseDownloadProgress(a: Long, b: Long) = Unit
            })
        } catch (e: Throwable) { status = "DJI's SDK failed to start: ${e.message}" }
    }

    private fun connect(p: BaseProduct?) { main.post {
        val a = p as? Aircraft
        if (a?.flightController != null && a.isConnected) { link.attach(a); status = "Connected to ${a.model?.displayName ?: "drone"}." }
        else if (p != null) status = "Controller connected. Turn on the drone."
    } }
}

/** Translates between Kite and DJI's SDK. DJI calls back on its own threads, so everything hops to the main one. */
class DjiLink : DroneLink {
    private val main = Handler(Looper.getMainLooper())
    private var craft: Aircraft? = null
    override var telemetry = Telemetry(); private set
    override var buttons: ButtonListener? = null
    private var warnings = emptyList<String>(); private var sensors = ""
    private val settings = DjiOptions { f -> main.post(f) }
    override val gallery: Gallery = DjiGallery({ craft?.camera }) { f -> main.post(f) }

    private fun update(change: Telemetry.() -> Telemetry) { main.post { if (craft != null) telemetry = telemetry.change() } }

    fun detach() { craft = null; telemetry = Telemetry(); sensors = ""; settings.clear() }

    fun attach(a: Aircraft) {
        craft = a
        // The parts of the aircraft wake up at different times, so ask more than once.
        for (wait in listOf(500L, 4000L, 10_000L)) main.postDelayed({ if (craft === a) settings.read(a) }, wait)
        val fc = a.flightController
        fc.setStateCallback { s ->
            val l = s.aircraftLocation; val h = s.homeLocation
            fun point(lat: Double, lon: Double) = if (lat.isFinite() && lon.isFinite() && abs(lat) <= 90 && abs(lon) <= 180 && (lat != 0.0 || lon != 0.0)) GeoPoint(lat, lon) else null
            val g = s.goHomeAssessment
            val sensor = if (a.flightController?.compass?.hasError() == true) "Compass error. Move away from metal, or calibrate it in Safety." else sensors
            val auto = s.isGoingHome || s.flightMode in AUTOMATIC
            update { copy(
                connected = true, updatedAt = Clock.now(), model = a.model?.displayName ?: "DJI drone",
                position = l?.let { point(it.latitude, it.longitude) }, home = if (s.isHomeLocationSet) h?.let { point(it.latitude, it.longitude) } else null,
                height = l?.altitude?.toDouble() ?: 0.0,
                // DJI reports north, east and down.
                north = s.velocityX.toDouble(), east = s.velocityY.toDouble(), up = -s.velocityZ.toDouble(),
                heading = s.attitude.yaw, satellites = s.satelliteCount, gpsGood = s.gpsSignalLevel in GOOD_GPS && s.satelliteCount >= 8,
                motorsOn = s.areMotorsOn(), flying = s.isFlying, automatic = auto, landingNeedsConfirm = s.isLandingConfirmationNeeded,
                mode = s.flightModeString ?: "", windWarning = s.flightWindWarning == FlightWindWarning.LEVEL_2, warnings = warnings, flightLeft = g?.remainingFlightTime?.takeIf { it in 1..7200 } ?: 0,
                roll = s.attitude.roll, pitch = s.attitude.pitch, returning = s.isGoingHome, sensorProblem = sensor, returnBattery = g?.batteryPercentageNeededToGoHome?.takeIf { it in 1..99 } ?: 0,
                returnCountdown = if (g?.smartRTHState == SmartRTHState.COUNTING_DOWN) g.smartRTHCountdown.coerceIn(1, 60) else 0) }
        }
        fc.setIMUStateCallback { i -> val bad = listOf(i.gyroscopeState, i.accelerometerState) + (i.subIMUState?.flatMap { listOf(it.gyroscopeState, it.accelerometerState) } ?: emptyList())
            val w = when {
                i.calibrationState == CalibrationState.CALIBRATING -> "Calibrating the motion sensors, ${i.calibrationProgress.coerceIn(0, 100)}%."
                bad.any { it == SensorState.CALIBRATION_FAILED || it == SensorState.DATA_EXCEPTION || it == SensorState.LARGE_BIAS } -> "The motion sensors need calibrating, in Safety."
                bad.any { it == SensorState.WARMING_UP } -> "The motion sensors are warming up. Wait before you take off."
                else -> "" }
            main.post { sensors = w } }
        a.battery?.setStateCallback { b -> update { copy(cycles = b.numberOfDischarges.coerceIn(0, 5000), battery = b.chargeRemainingInPercent, batteryTemp = b.temperature.toDouble(), volts = b.voltage / 1000.0) } }
        a.gimbal?.setStateCallback { g -> gimbalMode = g.mode; update { copy(gimbalPitch = g.attitudeInDegrees.pitch.toDouble()) } }
        a.airLink?.setDownlinkSignalQualityCallback { q -> update { copy(signal = q) } }
        a.airLink?.setUplinkSignalQualityCallback { q -> update { copy(uplink = q) } }
        var fnWas = false; var pauseWas = false
        a.remoteController?.setHardwareStateCallback { r ->
            // DJI reports the Mini 2 controller's Fn button as C1. The others are watched in case a firmware differs.
            val fn = listOf(r.c1Button, r.c2Button, r.c3Button, r.functionButton).any { it?.isClicked == true }
            val pause = r.pauseButton?.isClicked == true || r.goHomeButton?.isClicked == true
            // Ahead of everything else waiting on the main thread: this may be the pilot avoiding a tree.
            if (fn && !fnWas) main.postAtFrontOfQueue { buttons?.pressed(RcButton.FUNCTION) }
            if (pause && !pauseWas) main.postAtFrontOfQueue { buttons?.pressed(RcButton.PAUSE) }
            fnWas = fn; pauseWas = pause
            // Full travel is 660. Ignore the small offset of a stick at rest.
            val moved = listOfNotNull(r.leftStick, r.rightStick).any { abs(it.horizontalPosition) > 60 || abs(it.verticalPosition) > 60 }
            update { copy(sticksMoved = moved || pause) }
        }
        a.camera?.setSystemStateCallback { c -> update { copy(recording = c.isRecording, recordSeconds = c.currentVideoRecordingTimeInSeconds, shooting = c.isShootingIntervalPhoto,
            videoMode = c.mode == SettingsDefinitions.CameraMode.RECORD_VIDEO || c.flatMode == SettingsDefinitions.FlatCameraMode.VIDEO_NORMAL) } }
        a.camera?.setStorageStateCallBack { s -> update { copy(cardReady = s.isInserted && !s.isFull && !s.hasError() && !s.isReadOnly && !s.isInvalidFormat, photosLeft = s.availableCaptureCount.toInt(), videoLeft = s.availableRecordingTimeInSeconds) } }
        a.setDiagnosticsInformationCallback { d -> val w = d.mapNotNull { it.reason }.distinct(); main.post { warnings = w } }
    }

    override fun poll(now: Long) = Unit

    private inline fun with(done: Done, use: (Aircraft) -> Unit) { val a = craft; if (a == null) done.done("Not connected.") else use(a) }
    private fun cb(done: Done) = CommonCallbacks.CompletionCallback<DJIError> { e -> main.post { done.done(e?.description) } }

    override fun takeOff(done: Done) = with(done) { it.flightController.startTakeoff(cb(done)) }
    override fun land(done: Done) = with(done) { it.flightController.startLanding(cb(done)) }
    override fun confirmLanding(done: Done) = with(done) { it.flightController.confirmLanding(cb(done)) }
    override fun goHome(done: Done) = with(done) { it.flightController.startGoHome(cb(done)) }
    override fun cancelAutomatic(done: Done) = with(done) { a ->
        val fc = a.flightController
        when (fc.state?.flightMode) {
            FlightMode.AUTO_TAKEOFF, FlightMode.ASSISTED_TAKEOFF -> fc.cancelTakeoff(cb(done))
            FlightMode.AUTO_LANDING, FlightMode.CONFIRM_LANDING, FlightMode.ATTI_LANDING -> fc.cancelLanding(cb(done))
            else -> fc.cancelGoHome(cb(done))
        }
    }
    override fun setHomeHere(done: Done) = with(done) { it.flightController.setHomeLocationUsingAircraftCurrentLocation(cb(done)) }

    override fun setHome(place: GeoPoint, done: Done) = with(done) { it.flightController.setHomeLocation(dji.common.model.LocationCoordinate2D(place.lat, place.lon), cb(done)) }
    override fun answerReturn(yes: Boolean, done: Done) = with(done) { it.flightController.confirmSmartReturnToHomeRequest(yes, cb(done)) }

    override fun applyLimits(limits: Limits, done: Done) = with(done) { a ->
        val fc = a.flightController; val errors = ArrayList<String>(); var left = 5
        fun one(what: String) = CommonCallbacks.CompletionCallback<DJIError> { e -> main.post { e?.let { errors += "$what: ${it.description}" }; if (--left == 0) done.done(errors.firstOrNull()) } }
        fc.setMaxFlightHeight(limits.maxHeight.toInt().coerceIn(20, 500), one("Maximum height"))
        fc.setMaxFlightRadiusLimitationEnabled(true, one("Distance limit"))
        fc.setMaxFlightRadius(limits.maxDistance.toInt().coerceIn(15, 8000), one("Maximum distance"))
        fc.setGoHomeHeightInMeters(limits.returnHeight.toInt().coerceIn(20, 500), one("Return height"))
        fc.setConnectionFailSafeBehavior(when (limits.linkLoss) { LinkLossAction.HOVER -> ConnectionFailSafeBehavior.HOVER; LinkLossAction.LAND -> ConnectionFailSafeBehavior.LANDING; LinkLossAction.RETURN_HOME -> ConnectionFailSafeBehavior.GO_HOME }, one("Signal loss action"))
    }

    override fun setControl(enabled: Boolean, done: Done) = with(done) { a ->
        val fc = a.flightController
        if (enabled) {
            fc.rollPitchControlMode = RollPitchControlMode.VELOCITY
            fc.verticalControlMode = VerticalControlMode.VELOCITY
            fc.yawControlMode = YawControlMode.ANGLE
            fc.rollPitchCoordinateSystem = FlightCoordinateSystem.GROUND
        }
        fc.setVirtualStickModeEnabled(enabled, cb(done))
    }

    override fun send(command: StickCommand) {
        // DJI's naming: in ground coordinates "pitch" is speed along Y (east) and "roll" is speed along X (north).
        craft?.flightController?.sendVirtualStickFlightControlData(FlightControlData(command.east.toFloat(), command.north.toFloat(), command.heading.toFloat(), command.up.toFloat()), null)
    }

    override fun setGimbal(pitch: Double, seconds: Double) {
        craft?.gimbal?.rotate(Rotation.Builder().mode(RotationMode.ABSOLUTE_ANGLE).pitch(pitch.toFloat()).yaw(Rotation.NO_ROTATION).roll(Rotation.NO_ROTATION).time(seconds).build(), null)
    }

    override fun setVideoMode(video: Boolean, done: Done) = with(done) { a ->
        val c = a.camera
        if (c == null) done.done("The camera is not ready.")
        else if (c.isFlatCameraModeSupported) c.setFlatMode(if (video) SettingsDefinitions.FlatCameraMode.VIDEO_NORMAL else SettingsDefinitions.FlatCameraMode.PHOTO_SINGLE, cb(done))
        else c.setMode(if (video) SettingsDefinitions.CameraMode.RECORD_VIDEO else SettingsDefinitions.CameraMode.SHOOT_PHOTO, cb(done))
    }
    override fun takePhoto(done: Done) = with(done) { it.camera?.startShootPhoto(cb(done)) ?: done.done("The camera is not ready.") }
    override fun startVideo(done: Done) {
        if (telemetry.videoMode) with(done) { it.camera?.startRecordVideo(cb(done)) ?: done.done("The camera is not ready.") }
        else setVideoMode(true) { e -> if (e != null) done.done(e) else with(done) { it.camera?.startRecordVideo(cb(done)) ?: done.done("The camera is not ready.") } }
    }
    override fun stopVideo(done: Done) = with(done) { it.camera?.stopRecordVideo(cb(done)) ?: done.done("The camera is not ready.") }
    override fun lockExposure(locked: Boolean, done: Done) = with(done) { it.camera?.setAELock(locked, cb(done)) ?: done.done("The camera is not ready.") }

    override val options get() = settings.values
    override val info get() = settings.info
    override fun readOptions() { craft?.let(settings::read) }
    override fun change(setting: Setting, value: String, done: Done) = with(done) { settings.change(it, setting, value, done) }
    override fun setPhotoMode(mode: PhotoMode, done: Done) = with(done) { a -> a.camera?.let { photoMode(it, mode, cb(done)) } ?: done.done("The camera is not ready.") }
    override fun stopPhotos(done: Done) = with(done) { it.camera?.stopShootPhoto(cb(done)) ?: done.done("The camera is not ready.") }
    override fun meterAt(x: Double, y: Double, done: Done) = with(done) { a -> a.camera?.let { meter(it, x, y, cb(done)) } ?: done.done("The camera is not ready.") }

    private companion object {
        val AUTOMATIC = setOf(FlightMode.AUTO_TAKEOFF, FlightMode.ASSISTED_TAKEOFF, FlightMode.AUTO_LANDING, FlightMode.ATTI_LANDING, FlightMode.GO_HOME, FlightMode.CONFIRM_LANDING, FlightMode.MOTORS_JUST_STARTED)
        val GOOD_GPS = setOf(GPSSignalLevel.LEVEL_4, GPSSignalLevel.LEVEL_5, GPSSignalLevel.LEVEL_6, GPSSignalLevel.LEVEL_7, GPSSignalLevel.LEVEL_8, GPSSignalLevel.LEVEL_9, GPSSignalLevel.LEVEL_10)
    }
}

/** Picks the phone's video decoder. With DJI's SDK the usual one shows a black or frozen picture on Pixels and many newer Samsungs, and Android's own software one works. */
private object Decoder {
    val names: List<String?> by lazy { val all = try { android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).codecInfos.map { it.name } } catch (e: Throwable) { emptyList() }
        listOf(null) + listOf("OMX.google.h264.decoder", "c2.android.avc.decoder").filter { it in all } }
    private fun prefs(c: Context) = c.getSharedPreferences("dji", 0)
    fun first(c: Context) = prefs(c).getInt("decoder", if (Build.MANUFACTURER.equals("Google", true)) 1 else 0).coerceIn(names.indices)
    fun keep(c: Context, i: Int) = prefs(c).edit().putInt("decoder", i).apply()
    @Volatile var bytes = 0L
    @Volatile var frames = 0
}

@Composable
fun RealVideo(modifier: Modifier) {
    val c = androidx.compose.ui.platform.LocalContext.current
    var pick by remember { mutableIntStateOf(Decoder.first(c)) }
    // Data arriving without pictures appearing means this decoder does not work on this phone, so try the next.
    LaunchedEffect(Unit) {
        var bad = 0; var tries = 1; var b = Decoder.bytes; var f = Decoder.frames
        while (true) {
            kotlinx.coroutines.delay(4000)
            val db = Decoder.bytes - b; val df = Decoder.frames - f; b += db; f += df
            if (Drone.screen?.get()?.hasWindowFocus() != true) { bad = 0; continue }
            if (df >= 20) { bad = 0; tries = 1; Decoder.keep(c, pick) } else if (db > 150_000 && df < 8) bad++ else bad = 0
            if (bad >= 2 && tries < Decoder.names.size) { bad = 0; tries++; pick = (pick + 1) % Decoder.names.size }
        }
    }
    key(pick) { AndroidView(modifier = modifier, factory = { ctx ->
        TextureView(ctx).apply {
            Drone.screen = java.lang.ref.WeakReference(this)
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                @Volatile var codec: DJICodecManager? = null
                var feed: VideoFeeder.VideoFeed? = null
                val listener = VideoFeeder.VideoDataListener { data, size -> Decoder.bytes += size; codec?.sendDataToDecoder(data, size) }
                /** The feed can appear a little after the drone does. */
                fun listen() { if (codec == null || feed != null) return; feed = try { VideoFeeder.getInstance()?.primaryVideoFeed?.also { it.addVideoDataListener(listener) } } catch (e: Throwable) { null }; if (feed == null) postDelayed({ listen() }, 1000) }
                override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
                    try { codec = DJICodecManager(ctx, s, w, h).also { d -> Decoder.names[pick]?.let(d::setCodecName) } } catch (e: Throwable) { }
                    listen()
                }
                override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) { codec?.onSurfaceSizeChanged(w, h, 0) }
                override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
                    feed?.removeVideoDataListener(listener); feed = null
                    val d = codec; codec = null; d?.cleanSurface(); d?.destroyCodec(); return true
                }
                override fun onSurfaceTextureUpdated(s: SurfaceTexture) { Decoder.frames++ }
            }
        }
    }) }
}
