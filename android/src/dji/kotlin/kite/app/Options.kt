package kite.app

import android.graphics.Bitmap
import android.graphics.Point
import dji.common.airlink.ChannelSelectionMode
import dji.common.airlink.OcuSyncFrequencyBand
import dji.common.camera.ResolutionAndFrameRate
import dji.common.camera.SettingsDefinitions.*
import dji.common.camera.WhiteBalance
import dji.common.error.DJIError
import dji.common.flightcontroller.LEDsSettings
import dji.common.gimbal.Axis
import dji.common.remotecontroller.AircraftMappingStyle
import dji.common.remotecontroller.ChargeMobileMode
import dji.common.util.CommonCallbacks.*
import dji.sdk.camera.Camera
import dji.sdk.media.DownloadListener
import dji.sdk.media.MediaFile
import dji.sdk.media.MediaManager
import dji.sdk.products.Aircraft
import kite.core.*
import java.io.File

private typealias Reply = CompletionCallback<DJIError>

/** How to read, offer and change one setting through DJI's SDK. */
private class Item(val setting: Setting, val choices: (Aircraft) -> List<Choice> = { emptyList() }, val read: ((Aircraft, (String?) -> Unit) -> Unit)? = null, val write: (Aircraft, String, Reply) -> Unit)

private fun <T> answer(tell: (String?) -> Unit, id: (T) -> String?) = object : CompletionCallbackWith<T> {
    override fun onSuccess(v: T) = tell(v?.let(id)); override fun onFailure(e: DJIError?) = tell(null) }
private fun onOff(v: Boolean) = if (v) "on" else "off"

/** DJI's names are like SHUTTER_SPEED_1_2000 and N_0_3. These turn them into what a photographer expects. */
private fun shutterName(s: String): String { val t = s.removePrefix("SHUTTER_SPEED_"); val n = t.replace("_DOT_", "."); return if (t.startsWith("1_") && t.length > 2 && !t.startsWith("1_DOT")) "1/" + n.removePrefix("1_") else "${n.replace('_', '.')} s" }
private fun evName(s: String) = if (s == "N_0_0") "0.0" else (if (s.startsWith("N")) "−" else "+") + s.drop(2).replace('_', '.')
private fun videoName(v: ResolutionAndFrameRate): String {
    val r = v.resolution.name.removePrefix("RESOLUTION_"); val f = v.frameRate.name.removePrefix("FRAME_RATE_").removeSuffix("_FPS").replace("_DOT_", ".").toDoubleOrNull()?.let { Math.round(it) }
    return (when (r) { "3840x2160" -> "4K"; "2720x1530", "2704x1520", "2688x1512" -> "2.7K"; "1920x1080" -> "1080p"; "1280x720" -> "720p"; else -> r }) + " $f fps"
}
private fun videoId(v: ResolutionAndFrameRate) = "${v.resolution.name};${v.frameRate.name}"

@Volatile private var channels = emptyList<Int>()
@Volatile internal var gimbalMode: dji.common.gimbal.GimbalMode? = null

private val ITEMS: List<Item> = listOf(
    Item(Setting.EXPOSURE_MODE, { a -> (a.camera?.capabilities?.exposureModeRange()?.toList() ?: emptyList()).ifEmpty { listOf(ExposureMode.PROGRAM, ExposureMode.MANUAL) }.filter { it == ExposureMode.PROGRAM || it == ExposureMode.MANUAL }.map { Choice(it.name, if (it == ExposureMode.PROGRAM) "Auto" else "Manual") } },
        { a, t -> a.camera.getExposureMode(answer(t) { it.name }) }, { a, v, r -> a.camera.setExposureMode(ExposureMode.valueOf(v), r) }),
    Item(Setting.EXPOSURE_VALUE, { a -> a.camera?.capabilities?.exposureCompensationRange()?.filter { it != ExposureCompensation.UNKNOWN && it != ExposureCompensation.FIXED }?.map { Choice(it.name, evName(it.name)) } ?: emptyList() },
        { a, t -> a.camera.getExposureCompensation(answer(t) { it.name }) }, { a, v, r -> a.camera.setExposureCompensation(ExposureCompensation.valueOf(v), r) }),
    Item(Setting.ISO, { a -> a.camera?.capabilities?.ISORange()?.filter { it.name.startsWith("ISO_") }?.map { Choice(it.name, it.name.drop(4)) } ?: emptyList() },
        { a, t -> a.camera.getISO(answer(t) { it.name }) }, { a, v, r -> a.camera.setISO(ISO.valueOf(v), r) }),
    Item(Setting.SHUTTER, { a -> a.camera?.capabilities?.shutterSpeedRange()?.filter { it != ShutterSpeed.UNKNOWN }?.map { Choice(it.name, shutterName(it.name)) } ?: emptyList() },
        { a, t -> a.camera.getShutterSpeed(answer(t) { it.name }) }, { a, v, r -> a.camera.setShutterSpeed(ShutterSpeed.valueOf(v), r) }),
    Item(Setting.WHITE_BALANCE, { listOf(Choice("AUTO", "Auto"), Choice("SUNNY", "Sunny"), Choice("CLOUDY", "Cloudy"), Choice("INDOOR_INCANDESCENT", "Light bulb"), Choice("INDOOR_FLUORESCENT", "Fluorescent")) + (20..100 step 5).map { Choice("$it", "${it}00 K") } },
        // The camera counts colour in hundreds of kelvin.
        { a, t -> a.camera.getWhiteBalance(answer(t) { if (it.whiteBalancePreset == WhiteBalancePreset.CUSTOM) "${it.colorTemperature}" else it.whiteBalancePreset.name }) },
        { a, v, r -> a.camera.setWhiteBalance(v.toIntOrNull()?.let { WhiteBalance(WhiteBalancePreset.CUSTOM, it) } ?: WhiteBalance(WhiteBalancePreset.valueOf(v)), r) }),
    // The Mini 2 allows up to 2x in 4K, 3x in 2.7K and 4x in 1080p and photos. It says so itself when a step is too much.
    Item(Setting.ZOOM, { a -> if (a.camera?.isDigitalZoomSupported == true) listOf("1", "1.5", "2", "3", "4").map { Choice(it, "$it×") } else emptyList() },
        { a, t -> a.camera.getDigitalZoomFactor(answer(t) { "$it".removeSuffix(".0") }) }, { a, v, r -> a.camera.setDigitalZoomFactor(v.toFloat(), r) }),
    Item(Setting.VIDEO_SIZE, { a -> a.camera?.capabilities?.videoResolutionAndFrameRateRange()?.sortedDescending()?.map { Choice(videoId(it), videoName(it)) }?.distinctBy { it.title } ?: emptyList() },
        { a, t -> a.camera.getVideoResolutionAndFrameRate(answer(t) { videoId(it) }) },
        { a, v, r -> val (x, f) = v.split(';'); a.camera.setVideoResolutionAndFrameRate(ResolutionAndFrameRate(VideoResolution.valueOf(x), VideoFrameRate.valueOf(f)), r) }),
    Item(Setting.PHOTO_FORMAT, { listOf(Choice("JPEG", "JPEG"), Choice("RAW_AND_JPEG", "JPEG + RAW")) }, { a, t -> a.camera.getPhotoFileFormat(answer(t) { it.name }) }, { a, v, r -> a.camera.setPhotoFileFormat(PhotoFileFormat.valueOf(v), r) }),
    Item(Setting.PHOTO_SHAPE, { listOf(Choice("RATIO_4_3", "4:3"), Choice("RATIO_16_9", "16:9")) }, { a, t -> a.camera.getPhotoAspectRatio(answer(t) { it.name }) }, { a, v, r -> a.camera.setPhotoAspectRatio(PhotoAspectRatio.valueOf(v), r) }),
    // 255 means carry on until stopped.
    Item(Setting.INTERVAL, { listOf(2, 3, 5, 7, 10, 15, 20, 30, 60).map { Choice("$it", "$it s") } }, { a, t -> a.camera.getPhotoTimeIntervalSettings(answer(t) { "${it.timeIntervalInSeconds}" }) }, { a, v, r -> a.camera.setPhotoTimeIntervalSettings(PhotoTimeIntervalSettings(255, v.toInt()), r) }),
    Item(Setting.SUBTITLES, read = { a, t -> a.camera.getVideoCaptionEnabled(answer(t, ::onOff)) }) { a, v, r -> a.camera.setVideoCaptionEnabled(v == "on", r) },
    Item(Setting.ANTI_FLICKER, { listOf(Choice("AUTO", "Auto"), Choice("MANUAL_60HZ", "60 Hz"), Choice("MANUAL_50HZ", "50 Hz"), Choice("DISABLED", "Off")) }, { a, t -> a.camera.getAntiFlickerFrequency(answer(t) { it.name }) }, { a, v, r -> a.camera.setAntiFlickerFrequency(AntiFlickerFrequency.valueOf(v), r) }),
    Item(Setting.FORMAT_CARD) { a, _, r -> a.camera.formatStorage(StorageLocation.SDCARD, r) },
    Item(Setting.RESET_CAMERA) { a, _, r -> a.camera.restoreFactorySettings(r) },

    Item(Setting.BEGINNER, read = { a, t -> a.flightController.getNoviceModeEnabled(answer(t, ::onOff)) }) { a, v, r -> a.flightController.setNoviceModeEnabled(v == "on", r) },
    Item(Setting.LOW_BATTERY, { listOf(15, 20, 25, 30, 35, 40, 45, 50).map { Choice("$it", "$it%") } }, { a, t -> a.flightController.getLowBatteryWarningThreshold(answer(t) { "$it" }) }, { a, v, r -> a.flightController.setLowBatteryWarningThreshold(v.toInt(), r) }),
    Item(Setting.SMART_RETURN, read = { a, t -> a.flightController.getSmartReturnToHomeEnabled(answer(t, ::onOff)) }) { a, v, r -> a.flightController.setSmartReturnToHomeEnabled(v == "on", r) },
    Item(Setting.FRONT_LIGHT, read = { a, t -> a.flightController.getLEDsEnabledSettings(answer(t) { onOff(it.areFrontLEDsOn()) }) }) { a, v, r -> a.flightController.setLEDsEnabledSettings(LEDsSettings.Builder().frontLEDsOn(v == "on").rearLEDsOn(v == "on").statusIndicatorOn(true).build(), r) },
    Item(Setting.PROP_GUARD, read = { a, t -> a.flightController.getPropellerCageProtectionEnabled(answer(t, ::onOff)) }) { a, v, r -> a.flightController.setPropellerCageProtectionEnabled(v == "on", r) },
    Item(Setting.LANDING_CHECK, read = { a, t -> a.flightController.flightAssistant?.getLandingProtectionEnabled(answer(t, ::onOff)) }) { a, v, r -> a.flightController.flightAssistant!!.setLandingProtectionEnabled(v == "on", r) },
    Item(Setting.BEEP, read = { a, t -> a.flightController.getESCBeepEnabled(answer(t, ::onOff)) }) { a, v, r -> a.flightController.setESCBeepEnabled(v == "on", r) },
    Item(Setting.COMPASS) { a, _, r -> a.flightController.compass.startCalibration(r) },
    Item(Setting.IMU) { a, _, r -> a.flightController.startIMUCalibration(r) },

    // The gimbal has no way to ask for its mode, only to be told when it changes, so the first state it reports is used.
    Item(Setting.GIMBAL_MODE, { listOf(Choice("YAW_FOLLOW", "Follow"), Choice("FPV", "FPV")) }, { _, t -> t(gimbalMode?.name?.takeIf { it != "UNKNOWN" }) }, { a, v, r -> a.gimbal.setMode(dji.common.gimbal.GimbalMode.valueOf(v), r) }),
    Item(Setting.GIMBAL_UP, read = { a, t -> a.gimbal.getPitchRangeExtensionEnabled(answer(t, ::onOff)) }) { a, v, r -> a.gimbal.setPitchRangeExtensionEnabled(v == "on", r) },
    Item(Setting.GIMBAL_SPEED, { (10..100 step 10).map { Choice("$it", "$it") } }, { a, t -> a.gimbal.getControllerMaxSpeed(Axis.PITCH, answer(t) { "$it" }) }, { a, v, r -> a.gimbal.setControllerMaxSpeed(Axis.PITCH, v.toInt(), r) }),
    Item(Setting.GIMBAL_SMOOTH, { (0..30 step 5).map { Choice("$it", "$it") } }, { a, t -> a.gimbal.getControllerSmoothingFactor(Axis.PITCH, answer(t) { "$it" }) }, { a, v, r -> a.gimbal.setControllerSmoothingFactor(Axis.PITCH, v.toInt(), r) }),
    Item(Setting.GIMBAL_CALIBRATE) { a, _, r -> a.gimbal.startCalibration(r) },
    Item(Setting.STICK_MODE, { listOf(Choice("STYLE_1", "Mode 1"), Choice("STYLE_2", "Mode 2"), Choice("STYLE_3", "Mode 3")) }, { a, t -> a.remoteController.getAircraftMappingStyle(answer(t) { it.name }) }, { a, v, r -> a.remoteController.setAircraftMappingStyle(AircraftMappingStyle.valueOf(v), r) }),
    Item(Setting.CHARGE_PHONE, { listOf(Choice("ALWAYS", "Always"), Choice("INTELLIGENT", "When needed"), Choice("NEVER", "Never")) }, { a, t -> a.remoteController.getChargeMobileMode(answer(t) { it.name }) }, { a, v, r -> a.remoteController.setChargeMobileMode(ChargeMobileMode.valueOf(v), r) }),
    Item(Setting.PAIR) { a, _, r -> a.remoteController.startPairing(r) },

    Item(Setting.BAND, { a -> if (a.airLink?.isOcuSyncLinkSupported == true) listOf(Choice("FREQUENCY_BAND_DUAL", "Automatic"), Choice("FREQUENCY_BAND_2_DOT_4_GHZ", "2.4 GHz"), Choice("FREQUENCY_BAND_5_DOT_8_GHZ", "5.8 GHz")) else emptyList() },
        { a, t -> a.airLink.ocuSyncLink.getFrequencyBand(answer(t) { it.name }) }, { a, v, r -> a.airLink.ocuSyncLink.setFrequencyBand(OcuSyncFrequencyBand.valueOf(v), r) }),
    Item(Setting.CHANNEL_MODE, { a -> if (a.airLink?.isOcuSyncLinkSupported == true) listOf(Choice("AUTO", "Automatic"), Choice("MANUAL", "Stay on this one")) else emptyList() },
        { a, t -> a.airLink.ocuSyncLink.getChannelSelectionMode(answer(t) { it.name }) }, { a, v, r -> a.airLink.ocuSyncLink.setChannelSelectionMode(ChannelSelectionMode.valueOf(v), r) }),
    // Channels are half a megahertz below the middle of what they use. A few, evenly spread, are plenty to choose from.
    Item(Setting.CHANNEL, { channels.map { Choice("$it", "$it MHz") } }, { a, t -> val l = a.airLink.ocuSyncLink; l.getChannelNumberValidRange(object : CompletionCallbackWith<Array<Int>> {
        override fun onSuccess(v: Array<Int>?) { val lo = v?.minOrNull(); val hi = v?.maxOrNull(); channels = if (lo == null || hi == null || hi <= lo) emptyList() else (0..8).map { lo + (hi - lo) * it / 8 }.distinct(); l.getChannelNumber(answer(t) { "$it" }) }
        override fun onFailure(e: DJIError?) = t(null) }) }, { a, v, r -> a.airLink.ocuSyncLink.setChannelNumber(v.toInt(), r) }),
)

/** Reads every setting. One the aircraft does not have answers with an error, or not at all, and stays hidden. */
internal class DjiOptions(private val post: (() -> Unit) -> Unit) {
    var values: Map<Setting, SettingState> = emptyMap(); private set
    var info: List<Info> = emptyList(); private set
    private var turn = 0

    fun clear() { turn++; values = emptyMap(); info = emptyList() }

    fun read(a: Aircraft) {
        val mine = turn
        for (i in ITEMS) try {
            if (i.setting.kind == OptionKind.ACTION) { if (present(a, i.setting)) put(i, "", emptyList()); continue }
            i.read!!(a) { v -> if (v != null) { val c = try { i.choices(a) } catch (e: Throwable) { emptyList() }; post { if (mine == turn && (i.setting.kind == OptionKind.SWITCH || c.isNotEmpty())) put(i, v, c) } } }
        } catch (e: Throwable) { } // not on this aircraft
        val seen = LinkedHashMap<String, String>()
        fun note(n: String, v: String?) = post { if (mine == turn && !v.isNullOrBlank()) { seen[n] = v; info = seen.map { Info(it.key, it.value) } } }
        try {
            note("Aircraft", a.model?.displayName); note("Firmware", a.firmwarePackageVersion)
            a.flightController?.getSerialNumber(answer({ note("Aircraft serial number", it) }) { it }); a.remoteController?.getFirmwareVersion(answer({ note("Controller firmware", it) }) { it })
            a.battery?.getSerialNumber(answer({ note("Battery serial number", it) }) { it })
        } catch (e: Throwable) { }
    }
    private fun put(i: Item, v: String, c: List<Choice>) { values = values + (i.setting to SettingState(v, if (v.isEmpty() || c.isEmpty() || c.any { it.id == v }) c else listOf(Choice(v, v)) + c)) }
    private fun present(a: Aircraft, s: Setting) = when (s.page) { Page.CAMERA -> a.camera != null; Page.SAFETY -> a.flightController != null; else -> if (s == Setting.PAIR) a.remoteController != null else a.gimbal != null }

    fun change(a: Aircraft, s: Setting, value: String, done: Done) {
        val i = ITEMS.first { it.setting == s }
        try { i.write(a, value) { e -> post { if (e == null && s.kind != OptionKind.ACTION) values[s]?.let { values = values + (s to it.copy(value = value)) }; done.done(e?.description)
            // Some settings change what others allow, such as manual exposure and zoom.
            if (e == null && s.page == Page.CAMERA) read(a) } } }
        catch (e: Throwable) { done.done("This drone does not have it.") }
    }
}

/** The memory card in the drone. */
internal class DjiGallery(private val camera: () -> Camera?, private val post: (() -> Unit) -> Unit) : Gallery {
    private var files: Map<String, MediaFile> = emptyMap(); private var busy: MediaFile? = null
    private fun cb(done: Done) = CompletionCallback<DJIError> { e -> post { done.done(e?.description) } }

    override fun open(reply: FilesReply) {
        val c = camera(); val m = c?.mediaManager
        if (c == null || m == null) { reply.reply(emptyList(), "The camera is not ready."); return }
        val list = CompletionCallback<DJIError> { e -> if (e != null) post { reply.reply(emptyList(), e.description) } else m.refreshFileListOfStorageLocation(StorageLocation.SDCARD) { x -> post {
            if (x != null) reply.reply(emptyList(), x.description) else {
                val all = m.sdCardFileListSnapshot ?: emptyList(); files = all.associateBy { "${it.index}-${it.fileName}" }
                reply.reply(all.sortedByDescending { it.timeCreated }.map { CardFile("${it.index}-${it.fileName}", it.fileName ?: "", it.dateCreated ?: "", it.fileSize, it.mediaType == MediaFile.MediaType.MP4 || it.mediaType == MediaFile.MediaType.MOV, it.durationInSeconds.toInt()) }, null) }
        } } }
        if (c.isFlatCameraModeSupported) c.enterPlayback(list) else c.setMode(CameraMode.MEDIA_DOWNLOAD, list)
    }
    private fun save(b: Bitmap?, path: String): String? = if (b == null) "No picture." else try { File(path).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }; null } catch (e: Exception) { e.message ?: "Could not save it." }
    override fun thumbnail(file: CardFile, path: String, done: Done) { val f = files[file.id]; if (f == null) done.done("Not found.") else f.fetchThumbnail { e -> val x = e?.description ?: save(f.thumbnail, path); post { done.done(x) } } }
    override fun preview(file: CardFile, path: String, done: Done) { val f = files[file.id]; if (f == null) done.done("Not found.") else f.fetchPreview { e -> val x = e?.description ?: save(f.preview, path); post { done.done(x) } } }
    override fun download(file: CardFile, path: String, progress: PartDone, done: Done) {
        val f = files[file.id]; if (f == null) { done.done("Not found."); return }
        busy = f; val to = File(path); val stem = "kite-" + to.nameWithoutExtension
        f.fetchFileData(to.parentFile, stem, object : DownloadListener<String> {
            override fun onStart() = Unit; override fun onRateUpdate(total: Long, now: Long, rate: Long) = Unit; override fun onRealtimeDataUpdate(d: ByteArray?, p: Long, last: Boolean) = Unit
            override fun onProgress(total: Long, now: Long) { if (total > 0) post { progress.at(now.toDouble() / total) } }
            override fun onSuccess(p: String?) { val got = to.parentFile?.listFiles()?.firstOrNull { it.nameWithoutExtension == stem }
                val x = if (got == null) "The file did not arrive." else if (file.bytes > 0 && got.length() != file.bytes) "The download was not complete. Try again.".also { got.delete() } else { to.delete(); if (got.renameTo(to)) null else "Could not save it." }
                post { busy = null; done.done(x) } }
            override fun onFailure(e: DJIError?) { to.parentFile?.listFiles()?.filter { it.nameWithoutExtension == stem }?.forEach { it.delete() }; post { busy = null; done.done(e?.description ?: "The download stopped.") } }
        })
    }
    override fun play(file: CardFile, done: Done) { val f = files[file.id]; val c = camera(); val m = c?.mediaManager
        if (f == null || m == null) done.done("The camera is not ready.") else if (!m.isVideoPlaybackSupported) done.done("This drone cannot do it.") else m.playVideoMediaFile(f, cb(done)) }
    override fun stopPlaying(done: Done) { camera()?.mediaManager?.stop(cb(done)) ?: done.done(null) }
    override fun cancelDownload() { busy?.stopFetchingFileData(null); busy = null }
    override fun delete(files: List<CardFile>, done: Done) {
        val m = camera()?.mediaManager; val l = files.mapNotNull { this.files[it.id] }
        if (m == null || l.isEmpty()) { done.done("The camera is not ready."); return }
        m.deleteFiles(l, object : CompletionCallbackWithTwoParam<List<MediaFile>, dji.common.error.DJICameraError> {
            override fun onSuccess(a: List<MediaFile>?, e: dji.common.error.DJICameraError?) = post { done.done(null) }
            override fun onFailure(e: DJIError?) = post { done.done(e?.description ?: "Could not delete.") } })
    }
    override fun close(done: Done) { val c = camera(); files = emptyMap(); if (c == null) done.done(null) else if (c.isFlatCameraModeSupported) c.exitPlayback(cb(done)) else c.setMode(CameraMode.SHOOT_PHOTO, cb(done)) }
}

/** The camera measures light on a grid 12 wide and 8 high. */
internal fun meter(c: Camera, x: Double, y: Double, r: Reply) = c.setMeteringMode(MeteringMode.SPOT) { e -> if (e != null) r.onResult(e) else c.setSpotMeteringTarget(Point((x * 12).toInt().coerceIn(0, 11), (y * 8).toInt().coerceIn(0, 7)), r) }
internal fun photoMode(c: Camera, m: PhotoMode, r: Reply) {
    if (c.isFlatCameraModeSupported) { c.setFlatMode(when (m) { PhotoMode.SINGLE -> FlatCameraMode.PHOTO_SINGLE; PhotoMode.BRACKET -> FlatCameraMode.PHOTO_AEB; PhotoMode.TIMED -> FlatCameraMode.PHOTO_INTERVAL }, r); return }
    c.setMode(CameraMode.SHOOT_PHOTO) { e -> if (e != null) r.onResult(e) else c.setShootPhotoMode(when (m) { PhotoMode.SINGLE -> ShootPhotoMode.SINGLE; PhotoMode.BRACKET -> ShootPhotoMode.AEB; PhotoMode.TIMED -> ShootPhotoMode.INTERVAL }, r) }
}
